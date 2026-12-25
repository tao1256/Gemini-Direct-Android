package com.webmini.app

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView

/**
 * Full-screen minimalist dark video preview dialog matching [QuickImageEditorDialog], launched
 * when tapping a video thumbnail in [QuickAskOverlayActivity]. Supports tap-to-pause, seek bar,
 * time display, lifecycle pause/resume, transient audio focus, and one-tap Delete.
 */
internal object QuickVideoPreviewDialog {

    data class PreviewHandle(
        val dialog: Dialog,
        val pauseForBackground: () -> Unit,
        val resumeFromBackground: () -> Unit,
    )

    fun show(
        activity: Activity,
        videoUri: Uri,
        onDeleted: () -> Unit,
        onDismissed: () -> Unit = {},
    ): PreviewHandle {
        val d = activity.resources.displayMetrics.density
        val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0xF507090F.toInt()))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            statusBarColor = 0xFF07090F.toInt()
            navigationBarColor = 0xFF07090F.toInt()
        }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xF507090F.toInt())
            fitsSystemWindows = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        // Top Bar: Back | Title | Delete
        val topBar = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (56 * d).toInt(),
            )
            setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)
        }

        val backBtn = makePillButton(activity, "返回", 0xFFD0D6E4.toInt(), null, d).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                (36 * d).toInt(),
                Gravity.START or Gravity.CENTER_VERTICAL,
            )
        }

        val titleView = TextView(activity).apply {
            text = "视频预览"
            textSize = 15.5f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            )
        }

        val deleteBtn = makePillButton(activity, "删除", 0xFFFF7B7B.toInt(), 0x26FF5252, d).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                (36 * d).toInt(),
                Gravity.END or Gravity.CENTER_VERTICAL,
            )
        }

        topBar.addView(backBtn)
        topBar.addView(titleView)
        topBar.addView(deleteBtn)
        root.addView(topBar)

        // Video stage
        val stage = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }

        val videoView = VideoView(activity).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setAudioFocusRequest(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER,
            )
        }

        val spinner = ProgressBar(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                (40 * d).toInt(),
                (40 * d).toInt(),
                Gravity.CENTER,
            )
        }

        val centerPlayOverlay = TextView(activity).apply {
            text = "▶"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding((4 * d).toInt(), 0, 0, 0)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x9910141E.toInt())
                setStroke((1.5f * d).toInt().coerceAtLeast(1), 0x44FFFFFF)
            }
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                (62 * d).toInt(),
                (62 * d).toInt(),
                Gravity.CENTER,
            )
        }

        stage.addView(videoView)
        stage.addView(spinner)
        stage.addView(centerPlayOverlay)
        root.addView(stage)

        // Bottom playback controls bar
        val controls = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (18 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        val playToggle = TextView(activity).apply {
            text = "❚❚"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x28FFFFFF)
            }
            layoutParams = LinearLayout.LayoutParams((36 * d).toInt(), (36 * d).toInt())
        }

        val timeCur = TextView(activity).apply {
            text = "00:00"
            textSize = 12f
            setTextColor(0xFFD0D6E4.toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = (10 * d).toInt()
            }
        }

        val seekBar = SeekBar(activity).apply {
            max = 1000
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            ).apply {
                marginStart = (6 * d).toInt()
                marginEnd = (6 * d).toInt()
            }
        }

        val timeTotal = TextView(activity).apply {
            text = "00:00"
            textSize = 12f
            setTextColor(0xFF9AA3B8.toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        controls.addView(playToggle)
        controls.addView(timeCur)
        controls.addView(seekBar)
        controls.addView(timeTotal)
        root.addView(controls)

        dialog.setContentView(root)

        val uiHandler = Handler(Looper.getMainLooper())
        var isPrepared = false
        var isDragging = false
        var isCompleted = false
        var totalDurationMs = 0
        var savedPositionMs = 0
        var wantPlaying = true
        var isPausedForBg = false
        var handledDelete = false

        fun updatePlayIcons(playing: Boolean) {
            playToggle.text = if (playing) "❚❚" else "▶"
            centerPlayOverlay.visibility = if (playing || !isPrepared) View.GONE else View.VISIBLE
        }

        val progressTicker = object : Runnable {
            override fun run() {
                if (!dialog.isShowing || !isPrepared || isCompleted) return
                val playing = runCatching { videoView.isPlaying }.getOrDefault(false)
                if (!isDragging) {
                    val pos = runCatching { videoView.currentPosition }.getOrDefault(0).coerceAtLeast(0)
                    savedPositionMs = pos
                    timeCur.text = formatTime(pos)
                    if (totalDurationMs > 0) {
                        seekBar.progress = ((pos.toLong() * 1000L) / totalDurationMs.toLong()).toInt().coerceIn(0, 1000)
                    }
                    updatePlayIcons(playing)
                }
                if (playing) {
                    uiHandler.postDelayed(this, 200L)
                }
            }
        }

        fun startTicker() {
            uiHandler.removeCallbacks(progressTicker)
            uiHandler.post(progressTicker)
        }

        fun stopTicker() {
            uiHandler.removeCallbacks(progressTicker)
        }

        fun togglePlayback() {
            if (!isPrepared) return
            if (runCatching { videoView.isPlaying }.getOrDefault(false)) {
                wantPlaying = false
                savedPositionMs = runCatching { videoView.currentPosition }.getOrDefault(savedPositionMs).coerceAtLeast(0)
                runCatching { videoView.pause() }
                stopTicker()
                updatePlayIcons(false)
            } else {
                wantPlaying = true
                val curPos = runCatching { videoView.currentPosition }.getOrDefault(0)
                if (isCompleted || (totalDurationMs > 0 && curPos >= totalDurationMs - 250)) {
                    isCompleted = false
                    savedPositionMs = 0
                    runCatching { videoView.seekTo(0) }
                    timeCur.text = formatTime(0)
                    seekBar.progress = 0
                }
                runCatching { videoView.start() }
                updatePlayIcons(true)
                startTicker()
            }
        }

        stage.setOnClickListener { togglePlayback() }
        playToggle.setOnClickListener { togglePlayback() }
        backBtn.setOnClickListener { dialog.dismiss() }
        deleteBtn.setOnClickListener {
            if (handledDelete) return@setOnClickListener
            handledDelete = true
            dialog.dismiss()
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && totalDurationMs > 0) {
                    val targetMs = ((progress.toLong() * totalDurationMs.toLong()) / 1000L).toInt()
                    timeCur.text = formatTime(targetMs)
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                isDragging = true
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                isDragging = false
                if (isPrepared && totalDurationMs > 0 && sb != null) {
                    val targetMs = ((sb.progress.toLong() * totalDurationMs.toLong()) / 1000L).toInt()
                    isCompleted = false
                    savedPositionMs = targetMs
                    runCatching { videoView.seekTo(targetMs) }
                }
            }
        })

        videoView.setOnPreparedListener { mp ->
            isPrepared = true
            spinner.visibility = View.GONE
            totalDurationMs = runCatching { mp.duration }.getOrDefault(0).coerceAtLeast(0)
            timeTotal.text = formatTime(totalDurationMs)
            if (savedPositionMs > 0 && savedPositionMs < totalDurationMs) {
                runCatching { videoView.seekTo(savedPositionMs) }
                timeCur.text = formatTime(savedPositionMs)
                if (totalDurationMs > 0) {
                    seekBar.progress = ((savedPositionMs.toLong() * 1000L) / totalDurationMs.toLong()).toInt().coerceIn(0, 1000)
                }
            }
            if (wantPlaying && !isCompleted && !isPausedForBg) {
                runCatching { videoView.start() }
                updatePlayIcons(true)
                startTicker()
            } else {
                updatePlayIcons(false)
                stopTicker()
            }
        }

        videoView.setOnCompletionListener {
            isCompleted = true
            wantPlaying = false
            stopTicker()
            if (totalDurationMs > 0) {
                savedPositionMs = totalDurationMs
                timeCur.text = formatTime(totalDurationMs)
                seekBar.progress = 1000
            }
            updatePlayIcons(false)
        }

        videoView.setOnErrorListener { _, _, _ ->
            spinner.visibility = View.GONE
            stopTicker()
            Toast.makeText(activity, "无法播放该视频格式", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
            true
        }

        dialog.setOnDismissListener {
            stopTicker()
            runCatching { videoView.stopPlayback() }
            if (handledDelete) {
                onDeleted()
            } else {
                onDismissed()
            }
        }

        val pauseForBackground = {
            if (dialog.isShowing) {
                isPausedForBg = true
                if (isPrepared) {
                    val playing = runCatching { videoView.isPlaying }.getOrDefault(false)
                    wantPlaying = playing
                    if (!isCompleted) {
                        savedPositionMs = runCatching { videoView.currentPosition }.getOrDefault(savedPositionMs).coerceAtLeast(0)
                    }
                    if (playing) {
                        runCatching { videoView.pause() }
                    }
                    stopTicker()
                    updatePlayIcons(false)
                }
            }
        }

        val resumeFromBackground = {
            isPausedForBg = false
            if (dialog.isShowing && isPrepared && wantPlaying && !isCompleted) {
                if (savedPositionMs > 0 && savedPositionMs < totalDurationMs) {
                    runCatching { videoView.seekTo(savedPositionMs) }
                }
                runCatching { videoView.start() }
                updatePlayIcons(true)
                startTicker()
            }
        }

        dialog.show()
        runCatching { videoView.setVideoURI(videoUri) }.onFailure {
            Toast.makeText(activity, "无法读取视频文件", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }
        return PreviewHandle(dialog, pauseForBackground, resumeFromBackground)
    }

    private fun formatTime(ms: Int): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val min = totalSec / 60
        val sec = totalSec % 60
        return String.format("%02d:%02d", min, sec)
    }

    private fun makePillButton(
        activity: Activity,
        label: String,
        textColor: Int,
        bgColor: Int?,
        d: Float,
    ): TextView = TextView(activity).apply {
        text = label
        textSize = 14f
        setTextColor(textColor)
        gravity = Gravity.CENTER
        setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)
        if (bgColor != null) {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * d
                setColor(bgColor)
            }
        }
    }
}
