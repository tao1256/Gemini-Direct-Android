package com.webmini.app

import android.content.Context
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Process-wide staged media & compression cache shared across [WebViewPrewarmer],
 * [ShareHandler], [FileChooser], and [QuickAskOverlayActivity].
 *
 * Architectural invariants (API 21 safe — zero CompletableFuture / updateAndGet / java.nio.file):
 * 1. Sole physical deletion owner for `cacheDir/staged_media/`: callers must NEVER call
 *    `deleteQuietly()` on [StagedEntry.file]; they only call [release] with `entry.leaseId`.
 * 2. Reference-counted leases: while `activeLeases > 0`, files are immune to TTL and `onTrimMemory`.
 *    Idle grace TTL after `activeLeases == 0` is [IDLE_TTL_MS] (12 min > JS 10 min upload timeout).
 * 3. Waiter-counted [InFlightLatchTask]: cancelling one caller decrements `activeWaiters`; the
 *    underlying compressor only cancels when `activeWaiters <= 0` (SF-01).
 * 4. Anti-stale cache key: cross-request reuse requires `queriedSize > 0 && (lastModified > 0 || immutableInternal)`.
 * 5. P0-1 security boundary: external callers pass `allowInternalFileProvider = false`, rejecting
 *    non-content schemes and own-UID providers.
 */
internal object StagedMediaCache {

    private const val TAG = SiteConfig.LOG_TAG
    internal const val CACHE_SUBDIR = "staged_media"
    internal const val SMALL_PREUPLOAD_MAX_BYTES = 16L * 1024L * 1024L
    internal const val GEMINI_MAX_UPLOAD_BYTES = 100L * 1024L * 1024L
    internal const val MAX_COMPRESSIBLE_SOURCE_BYTES = 250L * 1024L * 1024L
    internal const val IDLE_TTL_MS = 12L * 60_000L

    enum class StagedFileStatus {
        READY_SMALL,
        READY_LARGE_STREAM,
        OVER_GEMINI_LIMIT,
        OVER_LOCAL_SOURCE_LIMIT,
        BLOCKED_SECURITY,
        FAILED,
        CANCELLED,
    }

    data class PrecheckResult(
        val status: StagedFileStatus?, // null means OK to proceed
        val displayName: String,
        val mimeType: String,
        val originalBytes: Long,
        val isCompressible: Boolean,
    )

    data class StagedEntry(
        val leaseId: String,
        val cacheKey: String?,
        val sourceUri: Uri,
        val file: File?,
        val contentUri: Uri?,
        val displayName: String,
        val mimeType: String,
        val originalBytes: Long,
        val finalBytes: Long,
        val status: StagedFileStatus,
        val createdAtElapsedMs: Long,
    )

    internal class CacheRecord(
        val recordKey: String,
        val file: File,
        val contentUri: Uri?,
        val displayName: String,
        val mimeType: String,
        val originalBytes: Long,
        val finalBytes: Long,
        val status: StagedFileStatus,
        val createdAtElapsedMs: Long,
    ) {
        val activeLeases = AtomicInteger(0)
        val lastReleasedAtMs = AtomicLong(createdAtElapsedMs)
        @Volatile var evicted: Boolean = false
    }

    /** API 21 compatible in-flight dedup task with waiter ref-counting (SF-01). */
    internal class InFlightLatchTask<T>(val key: String) {
        val latch = CountDownLatch(1)
        val result = AtomicReference<T?>(null)
        val activeWaiters = AtomicInteger(0)
        val started = AtomicBoolean(false)

        fun joinWaiter(): Int = activeWaiters.incrementAndGet()
        fun leaveWaiter(): Int = activeWaiters.decrementAndGet()
        fun isFullyCancelled(): Boolean = activeWaiters.get() <= 0

        fun complete(value: T) {
            result.set(value)
            latch.countDown()
        }

        fun awaitWithCancel(isWaiterCancelled: () -> Boolean): T? {
            while (true) {
                if (latch.await(120L, TimeUnit.MILLISECONDS)) {
                    return result.get()
                }
                if (isWaiterCancelled()) {
                    return null
                }
            }
        }
    }

    private val leaseSeq = AtomicLong(1L)
    private val leaseLock = Any()
    private val recordsByKey = ConcurrentHashMap<String, CacheRecord>()
    private val recordsByLease = ConcurrentHashMap<String, CacheRecord>()
    private val inFlightTasks = ConcurrentHashMap<String, InFlightLatchTask<CacheRecord?>>()

    @Volatile
    internal var clockMsProvider: () -> Long = { SystemClock.elapsedRealtime() }

    /** Pure helper: cross-request cache key (null when size or mtime is unreliable). */
    internal fun computeCrossRequestCacheKey(
        uriString: String,
        queriedSize: Long,
        lastModified: Long,
        isImmutableInternalUri: Boolean,
    ): String? {
        if (queriedSize <= 0L) return null
        if (lastModified <= 0L && !isImmutableInternalUri) return null
        return "$uriString|$queriedSize|$lastModified"
    }

    /** Pure helper: P0-1 own-UID security boundary check. */
    internal fun isBlockedSecurityUri(
        scheme: String?,
        authority: String?,
        appPackageName: String,
        isOwnUidProvider: Boolean,
        allowInternalFileProvider: Boolean,
    ): Boolean {
        if (!"content".equals(scheme, ignoreCase = true)) return true
        val cleanAuth = authority?.substringAfterLast('@')?.trim().orEmpty()
        if (cleanAuth.isEmpty()) return true
        val isOwnFileProvider = cleanAuth.equals("$appPackageName.fileprovider", ignoreCase = true)
        return (isOwnFileProvider || isOwnUidProvider) && !allowInternalFileProvider
    }

    /** Pure helper: classify post-compression size into final status. */
    internal fun classifyFinalSize(finalBytes: Long): StagedFileStatus = when {
        finalBytes <= 0L -> StagedFileStatus.FAILED
        finalBytes > GEMINI_MAX_UPLOAD_BYTES -> StagedFileStatus.OVER_GEMINI_LIMIT
        finalBytes <= SMALL_PREUPLOAD_MAX_BYTES -> StagedFileStatus.READY_SMALL
        else -> StagedFileStatus.READY_LARGE_STREAM
    }

    /** Returns true if [file] resides inside `cacheDir/staged_media/` and must only be deleted by this cache. */
    fun isManagedFile(context: Context, file: File?): Boolean {
        if (file == null) return false
        return runCatching {
            val root = File(context.applicationContext.cacheDir, CACHE_SUBDIR).canonicalPath
            val path = file.canonicalPath
            path == root || path.startsWith(root + File.separator)
        }.getOrDefault(false)
    }

    /** Fast (<100ms, zero-copy) L1 precheck safe to run even in Safe Mode. */
    fun precheckUri(
        context: Context,
        uri: Uri,
        allowInternalFileProvider: Boolean,
    ): PrecheckResult {
        val appCtx = context.applicationContext
        val authority = uri.authority?.substringAfterLast('@')?.trim().orEmpty()
        val isOwnUid = authority.isNotEmpty() && runCatching {
            appCtx.packageManager.resolveContentProvider(authority, 0)?.applicationInfo?.uid == Process.myUid()
        }.getOrDefault(false)
        if (isBlockedSecurityUri(uri.scheme, uri.authority, appCtx.packageName, isOwnUid, allowInternalFileProvider)) {
            return PrecheckResult(StagedFileStatus.BLOCKED_SECURITY, "", "", -1L, false)
        }
        val meta = queryUriMeta(appCtx, uri)
        val isCompressible = isCompressibleCandidate(meta.mimeType, meta.displayName)
        val status = when {
            !isCompressible && meta.sizeBytes > GEMINI_MAX_UPLOAD_BYTES -> StagedFileStatus.OVER_GEMINI_LIMIT
            isCompressible && meta.sizeBytes > MAX_COMPRESSIBLE_SOURCE_BYTES -> StagedFileStatus.OVER_LOCAL_SOURCE_LIMIT
            else -> null
        }
        return PrecheckResult(status, meta.displayName, meta.mimeType, meta.sizeBytes, isCompressible)
    }

    /**
     * Copies (bounded) and compresses [uri] into `cacheDir/staged_media/`, deduplicating both
     * concurrent in-flight callers (via waiter-counted [InFlightLatchTask]) and eligible repeat requests.
     */
    fun acquireOrCompress(
        context: Context,
        uri: Uri,
        sessionNonce: String = "",
        allowInternalFileProvider: Boolean,
        isCancelled: () -> Boolean = { false },
        allowCompression: Boolean = true,
    ): StagedEntry {
        val appCtx = context.applicationContext
        val now = clockMsProvider()
        val pre = precheckUri(appCtx, uri, allowInternalFileProvider)
        if (pre.status != null) {
            return StagedEntry(
                leaseId = "",
                cacheKey = null,
                sourceUri = uri,
                file = null,
                contentUri = null,
                displayName = pre.displayName,
                mimeType = pre.mimeType,
                originalBytes = pre.originalBytes.coerceAtLeast(0L),
                finalBytes = pre.originalBytes.coerceAtLeast(0L),
                status = pre.status,
                createdAtElapsedMs = now,
            )
        }
        if (isCancelled()) {
            return cancelledEntry(uri, pre.displayName, pre.mimeType, pre.originalBytes, now)
        }

        val meta = queryUriMeta(appCtx, uri)
        val isImmutableInternal = allowInternalFileProvider &&
            uri.authority.orEmpty().equals("${appCtx.packageName}.fileprovider", ignoreCase = true)
        val crossKey = computeCrossRequestCacheKey(
            uriString = uri.toString(),
            queriedSize = meta.sizeBytes,
            lastModified = meta.lastModifiedMs,
            isImmutableInternalUri = isImmutableInternal,
        )
        val dedupKey = crossKey ?: if (sessionNonce.isNotEmpty()) {
            "session:$sessionNonce|$uri"
        } else {
            "oneshot:${leaseSeq.getAndIncrement()}|$uri"
        }

        val leased = acquireRecordWithLeaseCore(
            dedupKey = dedupKey,
            allowCrossReuse = crossKey != null,
            isWaiterCancelled = isCancelled,
            producer = { fullyCancelled ->
                produceRecordOnWorker(
                    appCtx = appCtx,
                    uri = uri,
                    meta = meta,
                    isCompressible = pre.isCompressible,
                    allowCompression = allowCompression && appCtx.isSmartImageCompressEnabled(),
                    dedupKey = dedupKey,
                    isCancelled = fullyCancelled,
                )
            },
        ) ?: return if (isCancelled()) {
            cancelledEntry(uri, meta.displayName, meta.mimeType, meta.sizeBytes, clockMsProvider())
        } else {
            StagedEntry(
                leaseId = "",
                cacheKey = crossKey,
                sourceUri = uri,
                file = null,
                contentUri = null,
                displayName = meta.displayName,
                mimeType = meta.mimeType,
                originalBytes = meta.sizeBytes.coerceAtLeast(0L),
                finalBytes = 0L,
                status = StagedFileStatus.FAILED,
                createdAtElapsedMs = clockMsProvider(),
            )
        }

        val record = leased.first
        val leaseId = leased.second
        if (record.status == StagedFileStatus.OVER_GEMINI_LIMIT ||
            record.status == StagedFileStatus.OVER_LOCAL_SOURCE_LIMIT ||
            record.status == StagedFileStatus.FAILED ||
            record.status == StagedFileStatus.CANCELLED
        ) {
            if (leaseId.isNotEmpty()) release(leaseId)
            return StagedEntry(
                leaseId = "",
                cacheKey = crossKey,
                sourceUri = uri,
                file = null,
                contentUri = null,
                displayName = record.displayName,
                mimeType = record.mimeType,
                originalBytes = record.originalBytes,
                finalBytes = record.finalBytes,
                status = record.status,
                createdAtElapsedMs = record.createdAtElapsedMs,
            )
        }

        return StagedEntry(
            leaseId = leaseId,
            cacheKey = crossKey,
            sourceUri = uri,
            file = record.file,
            contentUri = record.contentUri,
            displayName = record.displayName,
            mimeType = record.mimeType,
            originalBytes = record.originalBytes,
            finalBytes = record.finalBytes,
            status = record.status,
            createdAtElapsedMs = record.createdAtElapsedMs,
        )
    }

    /**
     * Atomic cache-hit + lease-increment engine (MF-01): guarantees a returned ready record
     * ALREADY holds an active lease under [leaseLock] before [sweepStaleCacheDir] can evict it.
     */
    internal fun acquireRecordWithLeaseCore(
        dedupKey: String,
        allowCrossReuse: Boolean,
        isWaiterCancelled: () -> Boolean,
        producer: (isFullyCancelled: () -> Boolean) -> CacheRecord?,
    ): Pair<CacheRecord, String>? {
        if (allowCrossReuse) {
            val hit = synchronized(leaseLock) {
                val existing = recordsByKey[dedupKey]
                if (existing != null && !existing.evicted && existing.file.isFile && existing.file.length() > 0L) {
                    val leaseId = grantLeaseLocked(existing)
                    existing to leaseId
                } else {
                    null
                }
            }
            if (hit != null) return hit
        }

        val record = acquireRecordCore(
            dedupKey = dedupKey,
            allowCrossReuse = allowCrossReuse,
            isWaiterCancelled = isWaiterCancelled,
            producer = producer,
        ) ?: return null

        val isReady = record.status == StagedFileStatus.READY_SMALL || record.status == StagedFileStatus.READY_LARGE_STREAM
        if (!isReady) return record to ""

        val leaseId = tryGrantLease(record) ?: return null
        return record to leaseId
    }

    /** Core dedup + waiter-counted InFlightLatchTask engine (pure JVM testable). */
    internal fun acquireRecordCore(
        dedupKey: String,
        allowCrossReuse: Boolean,
        isWaiterCancelled: () -> Boolean,
        producer: (isFullyCancelled: () -> Boolean) -> CacheRecord?,
    ): CacheRecord? {
        if (allowCrossReuse) {
            val existing = synchronized(leaseLock) {
                val rec = recordsByKey[dedupKey]
                if (rec != null && !rec.evicted && rec.file.isFile && rec.file.length() > 0L) rec else null
            }
            if (existing != null) return existing
        }

        val created = InFlightLatchTask<CacheRecord?>(dedupKey)
        val task = inFlightTasks.putIfAbsent(dedupKey, created) ?: created
        task.joinWaiter()
        try {
            if (task.started.compareAndSet(false, true)) {
                var produced: CacheRecord? = null
                try {
                    produced = producer { task.isFullyCancelled() }
                    if (produced != null && allowCrossReuse &&
                        (produced.status == StagedFileStatus.READY_SMALL || produced.status == StagedFileStatus.READY_LARGE_STREAM) &&
                        produced.file.isFile
                    ) {
                        synchronized(leaseLock) {
                            produced.lastReleasedAtMs.set(clockMsProvider())
                            recordsByKey[dedupKey] = produced
                        }
                    }
                } finally {
                    task.complete(produced)
                    inFlightTasks.remove(dedupKey, task)
                }
                return if (isWaiterCancelled()) null else produced
            } else {
                return task.awaitWithCancel(isWaiterCancelled)
            }
        } finally {
            task.leaveWaiter()
        }
    }

    private fun grantLeaseLocked(record: CacheRecord): String {
        record.activeLeases.incrementAndGet()
        val id = "lease_${leaseSeq.getAndIncrement()}"
        recordsByLease[id] = record
        return id
    }

    /** Atomically verifies `!evicted && file exists` and increments `activeLeases` under [leaseLock]. */
    internal fun tryGrantLease(record: CacheRecord): String? = synchronized(leaseLock) {
        if (record.evicted || !record.file.isFile || record.file.length() <= 0L) return null
        grantLeaseLocked(record)
    }

    internal fun grantLease(record: CacheRecord): String = synchronized(leaseLock) {
        grantLeaseLocked(record)
    }

    /** Releases a lease obtained from [acquireOrCompress] atomically under [leaseLock] (MF-01). */
    fun release(leaseId: String?) {
        if (leaseId.isNullOrEmpty()) return
        synchronized(leaseLock) {
            val record = recordsByLease.remove(leaseId) ?: return
            val left = record.activeLeases.decrementAndGet().coerceAtLeast(0)
            if (left == 0) {
                record.lastReleasedAtMs.set(clockMsProvider())
            }
        }
    }

    /** Sweeps only idle records (`activeLeases == 0`) past [IDLE_TTL_MS] + orphan disk files. */
    fun sweepStaleCache(context: Context) {
        sweepStaleCacheDir(File(context.applicationContext.cacheDir, CACHE_SUBDIR))
    }

    internal fun sweepStaleCacheDir(stagedDir: File) {
        val now = clockMsProvider()
        val activeFiles = HashSet<String>()
        val filesToDelete = ArrayList<File>()
        synchronized(leaseLock) {
            val it = recordsByKey.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                val rec = entry.value
                val idleMs = now - rec.lastReleasedAtMs.get()
                if (rec.activeLeases.get() <= 0 && !rec.evicted && idleMs >= IDLE_TTL_MS) {
                    rec.evicted = true
                    it.remove()
                    filesToDelete.add(rec.file)
                } else if (!rec.evicted) {
                    runCatching { activeFiles.add(rec.file.canonicalPath) }
                }
            }
            // Also protect any non-cross-cached records that still have active leases
            for (rec in recordsByLease.values) {
                if (rec.activeLeases.get() > 0 && !rec.evicted) {
                    runCatching { activeFiles.add(rec.file.canonicalPath) }
                }
            }
        }
        // Perform physical disk deletion OUTSIDE leaseLock (MF-01).
        for (f in filesToDelete) {
            runCatching {
                f.delete()
                f.parentFile?.takeIf { p -> p != stagedDir }?.delete()
            }
        }
        if (!stagedDir.isDirectory) return
        val wallCutoff = System.currentTimeMillis() - IDLE_TTL_MS
        runCatching {
            stagedDir.listFiles()?.forEach { child ->
                if (child.isDirectory) {
                    var anyKept = false
                    child.listFiles().orEmpty().forEach { f ->
                        val canon = runCatching { f.canonicalPath }.getOrNull()
                        if (canon != null && canon in activeFiles) {
                            anyKept = true
                        } else if (f.lastModified() < wallCutoff) {
                            f.delete()
                        } else {
                            anyKept = true
                        }
                    }
                    if (!anyKept && child.lastModified() < wallCutoff) child.delete()
                } else {
                    val canon = runCatching { child.canonicalPath }.getOrNull()
                    if ((canon == null || canon !in activeFiles) && child.lastModified() < wallCutoff) {
                        child.delete()
                    }
                }
            }
        }
    }

    internal fun resetForTesting() {
        recordsByKey.clear()
        recordsByLease.clear()
        inFlightTasks.clear()
        clockMsProvider = { SystemClock.elapsedRealtime() }
    }

    internal fun isCompressibleCandidate(mime: String, name: String): Boolean =
        ImageCompressor.isCandidateImage(mime, name) ||
            VideoCompressor.isCandidateVideo(mime, name) ||
            OfficeCompressor.isCandidateOffice(mime, name)

    private data class UriMeta(
        val displayName: String,
        val mimeType: String,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
    )

    private fun queryUriMeta(appCtx: Context, uri: Uri): UriMeta {
        var name = ""
        var size = -1L
        var lastMod = 0L
        runCatching {
            appCtx.contentResolver.query(
                uri,
                arrayOf(
                    OpenableColumns.DISPLAY_NAME,
                    OpenableColumns.SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                ),
                null,
                null,
                null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nIdx >= 0 && !c.isNull(nIdx)) name = c.getString(nIdx).orEmpty()
                    val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (sIdx >= 0 && !c.isNull(sIdx)) size = c.getLong(sIdx)
                    val mIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    if (mIdx >= 0 && !c.isNull(mIdx)) lastMod = c.getLong(mIdx)
                }
            }
        }
        if (name.isBlank()) {
            name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null }
                ?: "attachment_${System.currentTimeMillis()}"
        }
        var mime = runCatching { appCtx.contentResolver.getType(uri) }.getOrNull().orEmpty()
        if (mime.isBlank() || mime == "*/*") {
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: FileNames.DEFAULT_MIME
        }
        if (size <= 0L) {
            runCatching {
                appCtx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0L) size = afd.length
                }
            }
        }
        return UriMeta(
            displayName = FileNames.sanitizeShared(name).ifBlank { "attachment_${System.currentTimeMillis()}" },
            mimeType = mime,
            sizeBytes = size,
            lastModifiedMs = lastMod,
        )
    }

    private fun produceRecordOnWorker(
        appCtx: Context,
        uri: Uri,
        meta: UriMeta,
        isCompressible: Boolean,
        allowCompression: Boolean,
        dedupKey: String,
        isCancelled: () -> Boolean,
    ): CacheRecord? {
        val maxCopy = if (isCompressible) MAX_COMPRESSIBLE_SOURCE_BYTES else GEMINI_MAX_UPLOAD_BYTES
        val stagedDir = File(appCtx.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
        val slotDir = File(stagedDir, "${System.currentTimeMillis()}_${leaseSeq.getAndIncrement()}").apply { mkdirs() }
        val rawFile = File(slotDir, meta.displayName)
        var copied = 0L
        var exceededLimit = false
        try {
            appCtx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(rawFile).buffered(64 * 1024).use { fos ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        if (isCancelled()) return null
                        val n = input.read(buf)
                        if (n <= 0) break
                        copied += n
                        if (copied > maxCopy) {
                            exceededLimit = true
                            break
                        }
                        fos.write(buf, 0, n)
                    }
                }
            } ?: return null
        } catch (t: Throwable) {
            Log.w(TAG, "StagedMediaCache copy failed", t)
            runCatching { rawFile.delete(); slotDir.delete() }
            return null
        }

        if (exceededLimit) {
            runCatching { rawFile.delete(); slotDir.delete() }
            val overStatus = if (isCompressible) StagedFileStatus.OVER_LOCAL_SOURCE_LIMIT else StagedFileStatus.OVER_GEMINI_LIMIT
            return CacheRecord(
                recordKey = dedupKey,
                file = rawFile,
                contentUri = null,
                displayName = meta.displayName,
                mimeType = meta.mimeType,
                originalBytes = copied,
                finalBytes = copied,
                status = overStatus,
                createdAtElapsedMs = clockMsProvider(),
            )
        }

        var workingFile = rawFile
        var workingName = meta.displayName
        var workingMime = meta.mimeType
        var tempProducedFile: File? = null

        if (allowCompression && isCompressible && !isCancelled()) {
            val img = ImageCompressor.compressFileIfNeeded(appCtx, workingFile, workingName, workingMime)
            if (img.wasCompressed && img.file !== workingFile && img.file.isFile) {
                tempProducedFile = img.file
                workingFile = img.file
                workingName = img.name
                workingMime = img.mime
            } else {
                val vid = VideoCompressor.compressFileIfNeeded(
                    context = appCtx,
                    file = workingFile,
                    name = workingName,
                    mime = workingMime,
                    showToast = false,
                    isCancelled = isCancelled,
                )
                if (vid.wasCompressed && vid.file !== workingFile && vid.file.isFile) {
                    tempProducedFile = vid.file
                    workingFile = vid.file
                    workingName = vid.name
                    workingMime = vid.mime
                } else {
                    val off = OfficeCompressor.compressFileIfNeeded(
                        context = appCtx,
                        file = workingFile,
                        name = workingName,
                        mime = workingMime,
                        isCancelled = isCancelled,
                    )
                    if (off.wasCompressed && off.file !== workingFile && off.file.isFile) {
                        tempProducedFile = off.file
                        workingFile = off.file
                        workingName = off.name
                        workingMime = off.mime
                    }
                }
            }
        }

        if (isCancelled()) {
            runCatching {
                rawFile.delete()
                val tmpParent = tempProducedFile?.parentFile
                tempProducedFile?.delete()
                deleteEmptyCompressorParent(appCtx, tmpParent, slotDir)
                slotDir.delete()
            }
            return null
        }

        // Move/consolidate final artifact into slotDir under cacheDir/staged_media/ so StagedMediaCache is sole owner.
        val finalFile: File = if (tempProducedFile != null && tempProducedFile !== rawFile) {
            val dest = File(slotDir, FileNames.sanitizeShared(workingName).ifBlank { meta.displayName })
            val tmpParent = tempProducedFile.parentFile
            runCatching { rawFile.delete() }
            val moved = tempProducedFile.renameTo(dest)
            if (!moved) {
                runCatching {
                    tempProducedFile.inputStream().use { ins ->
                        FileOutputStream(dest).use { outs -> ins.copyTo(outs, 64 * 1024) }
                    }
                    tempProducedFile.delete()
                }
            }
            deleteEmptyCompressorParent(appCtx, tmpParent, slotDir)
            dest
        } else {
            rawFile
        }

        val finalBytes = finalFile.length()
        val finalStatus = classifyFinalSize(finalBytes)
        if (finalStatus == StagedFileStatus.OVER_GEMINI_LIMIT || finalStatus == StagedFileStatus.FAILED) {
            runCatching { finalFile.delete(); slotDir.delete() }
            return CacheRecord(
                recordKey = dedupKey,
                file = finalFile,
                contentUri = null,
                displayName = workingName,
                mimeType = workingMime,
                originalBytes = copied,
                finalBytes = finalBytes,
                status = finalStatus,
                createdAtElapsedMs = clockMsProvider(),
            )
        }

        val contentUri = runCatching {
            FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", finalFile)
        }.getOrNull()
        return CacheRecord(
            recordKey = dedupKey,
            file = finalFile,
            contentUri = contentUri,
            displayName = workingName,
            mimeType = workingMime,
            originalBytes = copied,
            finalBytes = finalBytes,
            status = finalStatus,
            createdAtElapsedMs = clockMsProvider(),
        )
    }

    private fun deleteEmptyCompressorParent(appCtx: Context, parent: File?, slotDir: File) {
        if (parent == null || parent == slotDir) return
        runCatching {
            val cacheCanon = appCtx.cacheDir.canonicalPath
            val parentCanon = parent.canonicalPath
            if (parentCanon != cacheCanon &&
                parentCanon.startsWith(cacheCanon + File.separator) &&
                parent.name != CACHE_SUBDIR &&
                parent.name != CacheFiles.SHARED_DIR
            ) {
                parent.delete()
            }
        }
    }

    private fun cancelledEntry(
        uri: Uri,
        name: String,
        mime: String,
        origBytes: Long,
        now: Long,
    ): StagedEntry = StagedEntry(
        leaseId = "",
        cacheKey = null,
        sourceUri = uri,
        file = null,
        contentUri = null,
        displayName = name,
        mimeType = mime,
        originalBytes = origBytes.coerceAtLeast(0L),
        finalBytes = origBytes.coerceAtLeast(0L),
        status = StagedFileStatus.CANCELLED,
        createdAtElapsedMs = now,
    )
}
