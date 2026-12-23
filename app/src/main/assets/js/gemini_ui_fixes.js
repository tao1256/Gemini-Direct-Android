(function () {
  'use strict';

  // Only the top-level Gemini page. Never runs in iframes, popups, or sign-in/consent pages.
  if (window.top !== window) return;
  if (location.hostname !== 'gemini.google.com') return;
  if (window.__geminiUiFixesInstalled) return;
  window.__geminiUiFixesInstalled = true;

  var STYLE_ID = 'gemini-ui-fixes-style';
  var AMBIENT_ID = 'gemini-ios-ambient-layer';
  var MCP_CHIP_ID = 'gemini-mcp-quick-chip';
  var MCP_CONNECTOR_NAME = '我的电脑';
  function escapeRegex(s) {
    return String(s).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  }
  function buildMcpInlineRegex(globalFlag) {
    // Require leading "@" in plain-text fallback so short names like "助手" never delete normal prose!
    return new RegExp('[\\u00A0 ]?@' + escapeRegex(MCP_CONNECTOR_NAME) + '[\\u200B\\u00A0 ]?', globalFlag ? 'g' : '');
  }
  function buildMcpTextareaRegex() {
    return new RegExp('(?:^|\\s)@' + escapeRegex(MCP_CONNECTOR_NAME) + '(?:\\s|$)', 'g');
  }
  var IDLE_SLEEP_MS = 10000;
  var SCROLL_SETTLE_MS = 160;

  var ambientEnabled = true;
  var powerSaverEnabled = false;
  var mcpChipEnabled = true;
  var appActive = true;
  var isIdle = false;
  var isScrolling = false;
  var composerFocused = false;
  var lastReportedDark = null;
  var lastReportedChatKey = '';
  var bgWatchTimer = 0;
  var mcpPickTimers = [];
  var prefillRunToken = 0;

  var idleTimer = 0;
  var idleDeadline = 0;
  var scrollTimer = 0;
  var scrollDeadline = 0;
  var lastPath = location.pathname || '';
  var routeEnteredAt = Date.now();
  var bannerScanCount = 0;
  var clipScanCount = 0;
  var homeFlattenedPath = '';
  var flattenedBlueNodes = [];
  var markedComposer = null;
  var markedDock = null;
  var markedTopBtn = null;
  var markedEditor = null;
  var markedSwitcher = null;
  var markedSidenav = null;
  var markedLast = null;
  var cachedIsGenerating = false;
  var appliedTopTargets = [];
  var clipState = { status: 'init' };

  function resetFlattenBudget() {
    homeFlattenedPath = '';
    flattenMissCount = 0;
    flattenHitCount = 0;
    routeEnteredAt = Date.now();
  }

  var reducedMotionQuery = window.matchMedia ? window.matchMedia('(prefers-reduced-motion: reduce)') : null;
  var prefersReducedMotion = !!(reducedMotionQuery && reducedMotionQuery.matches);

  window.__geminiSetAmbient = function (enabled) {
    ambientEnabled = !!enabled;
    syncAmbientClasses();
    if (!ambientEnabled) restoreFlattenedBlueBg();
    else if (!isConversationPage()) {
      resetFlattenBudget();
      flattenHarshHomeBlueBg(false);
    }
  };

  window.__geminiSetPowerSaver = function (enabled) {
    powerSaverEnabled = !!enabled;
    syncAmbientClasses();
    if (powerSaverEnabled) restoreFlattenedBlueBg();
    else if (ambientEnabled && !isConversationPage()) {
      resetFlattenBudget();
      flattenHarshHomeBlueBg(false);
    }
  };

  window.__geminiSetActive = function (active) {
    appActive = !!active;
    if (appActive) {
      stopBgWatcher();
      wakeFromIdle();
      scheduleDomPass(true);
    } else {
      clearTimeout(idleTimer);
      idleTimer = 0;
      idleDeadline = 0;
      isIdle = true;
      syncAmbientClasses();
    }
  };

  window.__geminiSetMcpChip = function (enabled) {
    mcpChipEnabled = !!enabled;
    syncMcpChip();
  };

  window.__geminiSetMcpName = function (name) {
    var clean = typeof name === 'string'
      ? name.replace(/[\r\n\t\u0000-\u001F]/g, '').trim().replace(/^[@＠]+/, '').trim().slice(0, 32)
      : '';
    MCP_CONNECTOR_NAME = clean || '我的电脑';
    lastChipLabel = '';
    syncMcpChip();
  };

  /** Prefills a prompt (and optional staged file attachments) from Quick-Ask overlay; auto-sends ONLY when user explicitly submitted non-empty text AND attachment (if any) confirmed present. */
  window.__geminiPrefillPrompt = function (text, mountMcp, autoFocus, autoSend, hasAttach, hasInjectedFiles, preuploadedCount) {
    wakeFromIdle();
    var myRunToken = ++prefillRunToken;
    var startPath = location.pathname || '';
    function isAborted() {
      return myRunToken !== prefillRunToken || (location.pathname || '') !== startPath;
    }
    var promptText = typeof text === 'string' ? text.trim() : '';
    var wantsMcp = !!mountMcp;
    var wantsFocus = !!autoFocus;
    var wantsSend = !!autoSend && promptText.length > 0;
    var wantsAttach = !!hasAttach;
    var useInjected = !!hasInjectedFiles;
    var preuploaded = typeof preuploadedCount === 'number' && preuploadedCount > 0 ? preuploadedCount : 0;
    if (!promptText && !wantsMcp && !wantsFocus && !wantsAttach && preuploaded <= 0) return;

    function getComposerDockScope() {
      var area = document.querySelector('input-area-v2, .input-area, [data-gemini-ios-dock="1"], [data-gemini-ios-composer="1"]');
      if (area && area.isConnected) return area;
      if (markedDock && markedDock.isConnected) return markedDock;
      if (markedComposer && markedComposer.isConnected) return markedComposer.parentElement || markedComposer;
      return document;
    }

    function isInsideChatHistory(el) {
      return !!(el && el.closest && el.closest('user-query, model-response, .conversation-container, header, nav, mat-sidenav'));
    }

    function countAttachmentMarkers() {
      var scope = getComposerDockScope();
      var seen = [];
      function addUnique(nodes) {
        for (var i = 0; i < nodes.length; i++) {
          var n = nodes[i];
          if (!n || isInsideChatHistory(n) || seen.indexOf(n) !== -1) continue;
          var r = n.getBoundingClientRect();
          if (r.width < 8 || r.height < 8) continue;
          seen.push(n);
        }
      }
      var scopedSel = 'img[src^="blob:"], img[src^="data:"], img[src*="googleusercontent"], ' +
        'button[aria-label*="移除"], button[aria-label*="删除"], button[aria-label*="Remove"], button[aria-label*="Delete"], ' +
        'button[aria-label*="取消"], [data-test-id*="file-preview"], [data-test-id*="image-preview"], ' +
        '[data-test-id*="attachment"], [class*="file-preview"], [class*="upload-preview"], ' +
        'file-preview, file-preview-container, uploader-file-preview, uploader-file-preview-container, xap-file-preview';
      addUnique(scope.querySelectorAll(scopedSel));
      if (scope !== document) {
        // Also catch file-preview trays & blob thumbnails rendered as a sibling directly above input-area
        var globalChips = document.querySelectorAll(
          'uploader-file-preview, uploader-file-preview-container, file-preview, file-preview-container, xap-file-preview, ' +
          '[data-test-id*="file-preview"], [data-test-id*="image-preview"], [class*="file-preview"], [class*="upload-preview"], ' +
          'img[src^="blob:"], img[src^="data:"]'
        );
        addUnique(globalChips);
      }
      return seen.length;
    }

    function isUploadInProgress() {
      var sel = '[role="progressbar"], mat-progress-spinner, mat-spinner, mat-progress-bar, [aria-busy="true"], [data-test-id*="uploading"], [data-test-id*="spinner"]';
      var bars = document.querySelectorAll(sel);
      for (var i = 0; i < bars.length; i++) {
        var b = bars[i];
        if (!b || isInsideChatHistory(b)) continue;
        var r = b.getBoundingClientRect();
        if (r.width > 4 && r.height > 4) return true;
      }
      return false;
    }

    function findComposerSendButton() {
      var scope = (markedComposer && markedComposer.isConnected) ? markedComposer : document;
      var btns = scope.querySelectorAll('button, [role="button"]');
      var fallbackRight = null;
      var compRect = (markedComposer && markedComposer.isConnected) ? markedComposer.getBoundingClientRect() : null;
      for (var i = 0; i < btns.length; i++) {
        var b = btns[i];
        if (!b || b.id === MCP_CHIP_ID) continue;
        // Strict safety redline: never touch permission/consent dialogs
        if (b.closest('[role="dialog"], [role="alertdialog"], mat-dialog-container, mcp-permission, [data-test-id*="mcp"]')) continue;
        if (b.disabled || b.getAttribute('aria-disabled') === 'true') continue;
        var r = b.getBoundingClientRect();
        if (r.width < 24 || r.height < 24) continue;
        var label = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('mattooltip') || '') + ' ' + (b.getAttribute('data-test-id') || '') + ' ' + (b.textContent || '')).trim();
        if (/(允许|拒绝|Allow|Deny|停止|Stop|麦克风|语音|Mic|Voice|上传|添加|输入菜单|Upload|Add|Attach)/i.test(label)) continue;
        if (/(发送|提交|Send|Submit)/i.test(label)) return b;
        if (compRect && r.right >= compRect.right - 72 && r.width <= 64 && r.height <= 64) {
          fallbackRight = b;
        }
      }
      return fallbackRight;
    }

    function scheduleAutoSend(editor, requireAttachmentReady, baselineMarkers) {
      if (!wantsSend) return;
      var startedAt = Date.now();
      var APPEAR_TIMEOUT_MS = 20000;        // Max wait for attachment chip/spinner to appear at all
      var UPLOAD_TIMEOUT_MS = 10 * 60000;   // Up to 10 minutes for 100MB+ / multi-file uploads
      var TEXT_ONLY_TIMEOUT_MS = 3000;
      var stepMs = requireAttachmentReady ? 350 : 130;
      var initMs = requireAttachmentReady ? 650 : 180;
      var sawAttachment = false;
      var missingAfterSeenAt = 0;
      var sendClicked = false;

      function trySend() {
        // Abort cleanly if already sent, a newer quick-ask started, or user navigated to another chat
        if (sendClicked || myRunToken !== prefillRunToken || (location.pathname || '') !== startPath) return;
        var elapsed = Date.now() - startedAt;

        if (requireAttachmentReady) {
          var attached = countAttachmentMarkers() > baselineMarkers;
          var uploading = isUploadInProgress();
          if (attached || uploading) {
            sawAttachment = true;
            missingAfterSeenAt = 0;
          } else if (sawAttachment) {
            // If user manually deleted the attachment mid-upload, cancel auto-send cleanly
            if (!missingAfterSeenAt) missingAfterSeenAt = Date.now();
            if (Date.now() - missingAfterSeenAt > 2000) return;
            setTimeout(trySend, stepMs);
            return;
          } else {
            // Attachment hasn't appeared yet — stop after 20s so we never send text without the file
            if (elapsed < APPEAR_TIMEOUT_MS) setTimeout(trySend, stepMs);
            return;
          }

          // Still uploading (spinner active) -> keep waiting gently up to 10 minutes
          if (uploading || !attached) {
            if (elapsed < UPLOAD_TIMEOUT_MS) setTimeout(trySend, stepMs);
            return;
          }
        }

        // Only clicks when Send button is actually enabled (Gemini disables it while large files finalize)
        var btn = findComposerSendButton();
        if (btn) {
          sendClicked = true;
          try { btn.click(); } catch (e) {}
          setTimeout(function () {
            if (isAborted()) return;
            try { if (editor && editor.blur) editor.blur(); } catch (e) {}
            composerFocused = false;
            syncAmbientClasses();
            syncMcpChip();
          }, 120);
          return;
        }
        var maxWait = requireAttachmentReady ? UPLOAD_TIMEOUT_MS : TEXT_ONLY_TIMEOUT_MS;
        if (elapsed < maxWait) setTimeout(trySend, stepMs);
      }
      setTimeout(trySend, initMs);
    }

    function buildInjectedDataTransfer() {
      var list = window.__webminiPendingFiles;
      window.__webminiPendingFiles = null;
      if (!list || !list.length) return null;
      try {
        var dt = new DataTransfer();
        for (var i = 0; i < list.length; i++) {
          var item = list[i];
          if (!item || !item.b64) continue;
          var bin = atob(item.b64);
          var n = bin.length;
          var bytes = new Uint8Array(n);
          for (var j = 0; j < n; j++) bytes[j] = bin.charCodeAt(j);
          var f = new File([bytes], item.name || ('file_' + i), { type: item.mime || 'application/octet-stream' });
          dt.items.add(f);
        }
        return dt.files && dt.files.length > 0 ? dt : null;
      } catch (e) {
        return null;
      }
    }

    function tryMenuFallbackUpload(doneCb) {
      window.__geminiTriggerComposerAction('attach');
      var pickTries = 0;
      function clickUploadFilesItem() {
        if (isAborted()) return;
        pickTries++;
        var items = document.querySelectorAll('[role="menuitem"], .cdk-overlay-pane button, [role="menu"] button');
        var filesTarget = null;
        var galleryTarget = null;
        for (var i = 0; i < items.length; i++) {
          var el = items[i];
          if (!el || el.id === MCP_CHIP_ID) continue;
          if (el.closest('[role="dialog"], [role="alertdialog"], mat-dialog-container, mcp-permission')) continue;
          var r = el.getBoundingClientRect();
          if (r.width < 40 || r.height < 18) continue;
          var t = (el.textContent || '').replace(/\s+/g, ' ').trim();
          if (!t || t.length > 90) continue;
          if (/(允许|拒绝|Allow|Deny|云端硬盘|Drive|Google 相册|Google Photos|生成图片|相机|Camera|Notebook)/i.test(t)) continue;
          if (/^(Files\b|文件\b|上传文件|Upload files|Upload)/i.test(t)) {
            filesTarget = el;
            break;
          }
          if (!galleryTarget && /^(相册|上传图片|上传照片|Gallery|Photos)/i.test(t)) {
            galleryTarget = el;
          }
        }
        var chosen = filesTarget || galleryTarget;
        if (chosen) {
          try { chosen.click(); } catch (e) {}
          setTimeout(doneCb, 700);
          return;
        }
        if (pickTries < 12) {
          setTimeout(clickUploadFilesItem, 120);
        } else {
          doneCb();
        }
      }
      setTimeout(clickUploadFilesItem, 220);
    }

    function triggerStagedUpload(editor, baselineMarkers, doneCb) {
      var dt = useInjected ? buildInjectedDataTransfer() : null;
      if (dt) {
        var wasSpinning = isUploadInProgress();
        function hasUploadedOrStarted() {
          return countAttachmentMarkers() > baselineMarkers || (!wasSpinning && isUploadInProgress());
        }

        function notifyInjectedConsumed(method) {
          try {
            if (window.AndroidBridge && window.AndroidBridge.onFileDropResult) {
              window.AndroidBridge.onFileDropResult(true, 'overlay-' + (method || 'drop'));
            }
          } catch (e) {}
        }

        // Fast-polling watcher (150ms ticks): resolves immediately once a thumbnail/chip/spinner
        // appears, while giving heavy camera photos/multi-file uploads plenty of decode headroom
        // so Path 2 (paste) NEVER fires prematurely on top of an already-accepted drop!
        function waitForAttachment(maxWaitMs, onDetected, onTimeout) {
          var deadline = Date.now() + maxWaitMs;
          function tick() {
            if (isAborted()) return;
            if (hasUploadedOrStarted()) {
              onDetected();
              return;
            }
            if (Date.now() < deadline) {
              setTimeout(tick, 150);
            } else {
              onTimeout();
            }
          }
          setTimeout(tick, 150);
        }

        function isCompatibleFileInput(inp, files) {
          if (!inp || inp.disabled) return false;
          if (isInsideChatHistory(inp)) return false;
          if (inp.closest('header, nav, #gb, [role="dialog"], [role="alertdialog"], mat-dialog-container')) return false;
          if (files.length > 1 && !inp.multiple) return false;
          var hasNonImage = false;
          for (var k = 0; k < files.length; k++) {
            var ft = (files[k].type || '').toLowerCase();
            var fn = (files[k].name || '').toLowerCase();
            var isImg = ft.indexOf('image/') === 0 || /\.(jpe?g|png|webp|gif|heic|bmp)$/.test(fn);
            if (!isImg) { hasNonImage = true; break; }
          }
          var acc = (inp.getAttribute('accept') || '').trim().toLowerCase();
          if (hasNonImage && acc && acc.indexOf('*/*') === -1) {
            // Skip image-only file inputs when batch contains PDF/Word/Excel/other documents.
            var tokens = acc.split(',');
            var allImageOnly = true;
            for (var t = 0; t < tokens.length; t++) {
              var tok = tokens[t].trim();
              if (!tok) continue;
              if (tok.indexOf('image/') !== 0 && !/^\.(jpe?g|png|webp|gif|heic|bmp)$/.test(tok)) {
                allImageOnly = false;
                break;
              }
            }
            if (allImageOnly) return false;
          }
          return true;
        }

        function findComposerFileInput(files) {
          var scope = getComposerDockScope();
          if (scope && scope !== document) {
            var scopedAll = scope.querySelectorAll('input[type="file"]');
            for (var s = 0; s < scopedAll.length; s++) {
              if (isCompatibleFileInput(scopedAll[s], files)) return scopedAll[s];
            }
          }
          var all = document.querySelectorAll('input[type="file"]');
          var fallback = null;
          for (var i = 0; i < all.length; i++) {
            var inp = all[i];
            if (!isCompatibleFileInput(inp, files)) continue;
            if (inp.multiple) return inp;
            if (!fallback) fallback = inp;
          }
          return fallback;
        }

        function dispatchDropAndFallback() {
          // Path 2: Single bubbling DragEvent('drop') on `editor` (supports images + Office/PDF).
          var dropAccepted = false;
          try {
            editor.dispatchEvent(new DragEvent('dragenter', { bubbles: true, cancelable: true, dataTransfer: dt }));
            editor.dispatchEvent(new DragEvent('dragover', { bubbles: true, cancelable: true, dataTransfer: dt }));
            var dropEv = new DragEvent('drop', { bubbles: true, cancelable: true, dataTransfer: dt });
            editor.dispatchEvent(dropEv);
            dropAccepted = !!dropEv.defaultPrevented;
            document.dispatchEvent(new DragEvent('dragend', { bubbles: true, cancelable: true }));
          } catch (e) {}

          waitForAttachment(dropAccepted ? 2600 : 1800, function () {
            notifyInjectedConsumed('drop');
            doneCb();
          }, function () {
            // Path 3: Paste fallback
            try {
              editor.focus();
              var pasteEv = new ClipboardEvent('paste', {
                bubbles: true,
                cancelable: true,
                clipboardData: dt
              });
              editor.dispatchEvent(pasteEv);
            } catch (e) {}

            waitForAttachment(1800, function () {
              notifyInjectedConsumed('paste');
              doneCb();
            }, function () {
              // Path 4: Final fallback via "+" menu -> Files -> FileChooser handoff
              tryMenuFallbackUpload(doneCb);
            });
          });
        }

        // Path 1 (Fastest on Gemini 2026): Directly populate composer's <input type="file"> when compatible (~150ms vs 9s!).
        var directInput = findComposerFileInput(dt.files);
        if (directInput) {
          var inputConsumed = false;
          try {
            try { directInput.value = ''; } catch (e0) {}
            try {
              directInput.files = dt.files;
            } catch (e1) {
              var desc = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'files');
              if (desc && desc.set) desc.set.call(directInput, dt.files);
            }
            directInput.dispatchEvent(new Event('input', { bubbles: true }));
            directInput.dispatchEvent(new Event('change', { bubbles: true }));
            // Many frameworks clear input.value / input.files immediately inside their change handler once accepted.
            inputConsumed = !directInput.files || directInput.files.length === 0 || directInput.value === '';
          } catch (e) {}

          waitForAttachment(inputConsumed ? 3500 : 1800, function () {
            notifyInjectedConsumed('input');
            doneCb();
          }, function () {
            dispatchDropAndFallback();
          });
        } else {
          dispatchDropAndFallback();
        }
        return;
      }

      // Large file fallback (>20MB): go straight to "+" menu -> Files -> FileChooser handoff
      tryMenuFallbackUpload(doneCb);
    }

    function runTextAndSend(requireAttachmentReady, baselineMarkers) {
      if (isAborted()) return;
      var editor = findComposerEditor();
      if (!editor) return;

      if (wantsMcp && !isMcpAlreadyMounted(editor)) {
        mountMcpConnector();
        if (!promptText) return;
        var waitTicks = 0;
        function waitForMountAndInsert() {
          if (isAborted()) return;
          waitTicks++;
          var ed = findComposerEditor();
          if (ed && (isMcpAlreadyMounted(ed) || waitTicks >= 12)) {
            var delayMs = waitTicks < 12 ? 220 : 0;
            setTimeout(function () {
              if (isAborted()) return;
              var ed2 = findComposerEditor();
              if (!ed2) return;
              try { ed2.focus(); } catch (e) {}
              var cur = (ed2.value !== undefined ? ed2.value : ed2.textContent) || '';
              var sep = cur.length > 0 && !/[\s\u00A0]$/.test(cur) ? ' ' : '';
              insertTextIntoEditor(ed2, sep + promptText);
              syncMcpChip();
              scheduleAutoSend(ed2, requireAttachmentReady, baselineMarkers);
            }, delayMs);
            return;
          }
          setTimeout(waitForMountAndInsert, 110);
        }
        setTimeout(waitForMountAndInsert, 300);
        return;
      }

      try {
        editor.click();
        editor.focus();
      } catch (e) {}
      if (promptText) {
        var existing = (editor.value !== undefined ? editor.value : editor.textContent) || '';
        var prefix = existing.length > 0 && !/[\s\u00A0]$/.test(existing) ? ' ' : '';
        insertTextIntoEditor(editor, prefix + promptText);
      }
      if (wantsSend) {
        try { editor.blur(); } catch (e) {}
      }
      composerFocused = !wantsSend;
      syncAmbientClasses();
      syncMcpChip();
      scheduleAutoSend(editor, requireAttachmentReady, baselineMarkers);
    }

    var attempts = 0;
    function tryFill() {
      if (isAborted()) return;
      attempts++;
      var editor = findComposerEditor();
      if (!editor || editor.getBoundingClientRect().height < 12) {
        if (attempts < 28) setTimeout(tryFill, 180);
        return;
      }
      if (wantsAttach) {
        var baseline = countAttachmentMarkers();
        triggerStagedUpload(editor, baseline, function () {
          runTextAndSend(true, baseline);
        });
      } else if (preuploaded > 0) {
        // Attachments were ALREADY pre-uploaded silently while the user typed in the widget!
        // Skip upload injection and go straight to text fill + auto-send (still waits for upload completion if mid-flight).
        runTextAndSend(true, 0);
      } else {
        runTextAndSend(false, 0);
      }
    }

    tryFill();
  };

  /**
   * Silently pre-uploads staged file(s) from `window.__webminiPreuploadBuffers[uploadToken]` into Gemini's composer
   * while the user is still typing in QuickAskOverlayActivity, reporting deterministic completion
   * via `window.AndroidBridge.onPreuploadResult(token, ok)`.
   */
  window.__geminiPreuploadFiles = function (uploadToken) {
    function notify(ok) {
      try {
        if (window.AndroidBridge && window.AndroidBridge.onPreuploadResult) {
          window.AndroidBridge.onPreuploadResult(uploadToken, !!ok);
        }
      } catch (e) {}
    }
    var cancelledMap = window.__webminiCancelledPreuploads;
    if (cancelledMap && cancelledMap[uploadToken]) {
      try { delete cancelledMap[uploadToken]; } catch (e) {}
      if (window.__webminiPreuploadBuffers) {
        try { delete window.__webminiPreuploadBuffers[uploadToken]; } catch (e) {}
      }
      notify(false);
      return;
    }
    var list = null;
    if (window.__webminiPreuploadBuffers && window.__webminiPreuploadBuffers[uploadToken]) {
      list = [window.__webminiPreuploadBuffers[uploadToken]];
      try { delete window.__webminiPreuploadBuffers[uploadToken]; } catch (e) {}
    } else if (window.__webminiPreuploadFiles) {
      list = window.__webminiPreuploadFiles;
      window.__webminiPreuploadFiles = null;
    }
    if (!list || !list.length) { notify(false); return; }

    var dt;
    try {
      dt = new DataTransfer();
      for (var i = 0; i < list.length; i++) {
        var item = list[i];
        if (!item || !item.b64) continue;
        var bin = atob(item.b64);
        var n = bin.length;
        var bytes = new Uint8Array(n);
        for (var j = 0; j < n; j++) bytes[j] = bin.charCodeAt(j);
        dt.items.add(new File([bytes], item.name || ('file_' + i), { type: item.mime || 'application/octet-stream' }));
      }
      if (!dt.files || !dt.files.length) { notify(false); return; }
    } catch (e) {
      notify(false);
      return;
    }

    function isInsideHistory(el) {
      return !!(el && el.closest && el.closest('user-query, model-response, .conversation-container, header, nav, mat-sidenav'));
    }

    function countPreuploadMarkers() {
      var sel = 'img[src^="blob:"], img[src^="data:"], ' +
        'button[aria-label*="移除"], button[aria-label*="删除"], button[aria-label*="Remove"], button[aria-label*="Delete"], ' +
        'file-preview, file-preview-container, uploader-file-preview, uploader-file-preview-container, xap-file-preview, ' +
        '[data-test-id*="file-preview"], [data-test-id*="image-preview"], [class*="file-preview"], [class*="upload-preview"]';
      var nodes = document.querySelectorAll(sel);
      var count = 0;
      for (var k = 0; k < nodes.length; k++) {
        var nd = nodes[k];
        if (!nd || isInsideHistory(nd)) continue;
        var r = nd.getBoundingClientRect();
        if (r.width >= 8 && r.height >= 8) count++;
      }
      return count;
    }

    function isPreuploadSpinning() {
      var bars = document.querySelectorAll('[role="progressbar"], mat-progress-spinner, mat-spinner, mat-progress-bar, [aria-busy="true"]');
      for (var k = 0; k < bars.length; k++) {
        var b = bars[k];
        if (!b || isInsideHistory(b)) continue;
        var r = b.getBoundingClientRect();
        if (r.width > 4 && r.height > 4) return true;
      }
      return false;
    }

    function pickFileInput(files) {
      var hasNonImage = false;
      for (var k = 0; k < files.length; k++) {
        var ft = (files[k].type || '').toLowerCase();
        var fn = (files[k].name || '').toLowerCase();
        if (ft.indexOf('image/') !== 0 && !/\.(jpe?g|png|webp|gif|heic|bmp)$/.test(fn)) {
          hasNonImage = true;
          break;
        }
      }
      function isOk(inp) {
        if (!inp || inp.disabled || isInsideHistory(inp)) return false;
        if (inp.closest('header, nav, #gb, [role="dialog"], [role="alertdialog"], mat-dialog-container')) return false;
        if (files.length > 1 && !inp.multiple) return false;
        var acc = (inp.getAttribute('accept') || '').trim().toLowerCase();
        if (hasNonImage && acc && acc.indexOf('*/*') === -1) {
          var toks = acc.split(',');
          var imgOnly = true;
          for (var t = 0; t < toks.length; t++) {
            var tk = toks[t].trim();
            if (tk && tk.indexOf('image/') !== 0 && !/^\.(jpe?g|png|webp|gif|heic|bmp)$/.test(tk)) {
              imgOnly = false;
              break;
            }
          }
          if (imgOnly) return false;
        }
        return true;
      }
      var area = document.querySelector('input-area-v2, .input-area, [data-gemini-ios-dock="1"], [data-gemini-ios-composer="1"]');
      if (area && area.isConnected) {
        var scoped = area.querySelectorAll('input[type="file"]');
        for (var s = 0; s < scoped.length; s++) {
          if (isOk(scoped[s])) return scoped[s];
        }
      }
      var all = document.querySelectorAll('input[type="file"]');
      var fallback = null;
      for (var i = 0; i < all.length; i++) {
        var inp = all[i];
        if (!isOk(inp)) continue;
        if (inp.multiple) return inp;
        if (!fallback) fallback = inp;
      }
      return fallback;
    }

    var tries = 0;
    function tryStart() {
      tries++;
      var editor = findComposerEditor();
      if (!editor || editor.getBoundingClientRect().height < 12) {
        if (tries < 36) setTimeout(tryStart, 160);
        else notify(false);
        return;
      }
      var baseline = countPreuploadMarkers();
      var wasSpinning = isPreuploadSpinning();
      var inp = pickFileInput(dt.files);
      var consumed = false;
      if (inp) {
        try {
          try { inp.value = ''; } catch (e0) {}
          try {
            inp.files = dt.files;
          } catch (e1) {
            var desc = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'files');
            if (desc && desc.set) desc.set.call(inp, dt.files);
          }
          inp.dispatchEvent(new Event('input', { bubbles: true }));
          inp.dispatchEvent(new Event('change', { bubbles: true }));
          consumed = !inp.files || inp.files.length === 0 || inp.value === '';
        } catch (e) {}
      } else {
        try {
          editor.dispatchEvent(new DragEvent('dragenter', { bubbles: true, cancelable: true, dataTransfer: dt }));
          editor.dispatchEvent(new DragEvent('dragover', { bubbles: true, cancelable: true, dataTransfer: dt }));
          var dropEv = new DragEvent('drop', { bubbles: true, cancelable: true, dataTransfer: dt });
          editor.dispatchEvent(dropEv);
          consumed = !!dropEv.defaultPrevented;
          document.dispatchEvent(new DragEvent('dragend', { bubbles: true, cancelable: true }));
        } catch (e) {}
      }

      var deadline = Date.now() + (consumed ? 4500 : 2500);
      function checkAttach() {
        // Require an actual rendered attachment chip/marker (not just a transient spinner) before confirming INJECTED.
        if (countPreuploadMarkers() > baseline) {
          notify(true);
          return;
        }
        if (Date.now() < deadline) setTimeout(checkAttach, 140);
        else notify(false);
      }
      setTimeout(checkAttach, 140);
    }
    tryStart();
  };

  /**
   * Cancels / removes a previously pre-uploaded attachment from Gemini's composer when the user
   * taps to edit or delete it in QuickAskOverlayActivity, confirming removal via
   * `window.AndroidBridge.onPreuploadRemoved(removeToken, ok)`.
   */
  window.__geminiRemovePreuploadedFile = function (removeToken, fileName, clearAll) {
    function notify(ok) {
      try {
        if (window.AndroidBridge && window.AndroidBridge.onPreuploadRemoved) {
          window.AndroidBridge.onPreuploadRemoved(removeToken, !!ok);
        }
      } catch (e) {}
    }

    function isInsideHistory(el) {
      return !!(el && el.closest && el.closest('user-query, model-response, .conversation-container, header, nav, mat-sidenav'));
    }

    function findRemoveButtons() {
      var sel = 'button[aria-label*="移除"], button[aria-label*="删除"], button[aria-label*="Remove"], button[aria-label*="Delete"], button[aria-label*="取消上传"], button[aria-label*="Cancel upload"]';
      var nodes = document.querySelectorAll(sel);
      var out = [];
      for (var i = 0; i < nodes.length; i++) {
        var b = nodes[i];
        if (!b || b.id === MCP_CHIP_ID || isInsideHistory(b)) continue;
        if (b.closest('[role="dialog"], [role="alertdialog"], mat-dialog-container, mcp-permission')) continue;
        var r = b.getBoundingClientRect();
        if (r.width < 12 || r.height < 12) continue;
        out.push(b);
      }
      return out;
    }

    function matchesFile(btn, targetName) {
      if (!targetName) return false;
      var label = (btn.getAttribute('aria-label') || '') + ' ' + (btn.getAttribute('title') || '') + ' ' + (btn.textContent || '');
      if (label.indexOf(targetName) !== -1) return true;
      var p = btn.parentElement;
      for (var d = 0; d < 3 && p && p !== document.body; d++, p = p.parentElement) {
        if ((p.textContent || '').indexOf(targetName) !== -1) return true;
      }
      return false;
    }

    function hasAnyPreviewOrSpinner() {
      var sel = '[role="progressbar"], mat-progress-spinner, mat-spinner, mat-progress-bar, [aria-busy="true"], ' +
        'img[src^="blob:"], img[src^="data:"], ' +
        'file-preview, file-preview-container, uploader-file-preview, uploader-file-preview-container, xap-file-preview, ' +
        '[data-test-id*="file-preview"], [data-test-id*="image-preview"], [class*="file-preview"], [class*="upload-preview"]';
      var nodes = document.querySelectorAll(sel);
      for (var i = 0; i < nodes.length; i++) {
        var nd = nodes[i];
        if (!nd || isInsideHistory(nd)) continue;
        var r = nd.getBoundingClientRect();
        if (r.width >= 4 && r.height >= 4) return true;
      }
      return false;
    }

    var btns = findRemoveButtons();
    if (!btns.length) {
      // Fail-closed: if any upload spinner or preview chip is present without a clickable remove button,
      // report false so native reloads the headless page cleanly rather than leaking an old image.
      notify(!hasAnyPreviewOrSpinner());
      return;
    }

    var clicked = 0;
    if (clearAll) {
      for (var j = 0; j < btns.length; j++) {
        try { btns[j].click(); clicked++; } catch (e) {}
      }
    } else {
      for (var k = 0; k < btns.length; k++) {
        if (matchesFile(btns[k], fileName)) {
          try { btns[k].click(); clicked++; } catch (e) {}
          break;
        }
      }
      // Do NOT blindly click btns[0] when filename did not match (could delete a different valid image!).
    }

    if (clicked === 0) {
      notify(false);
      return;
    }

    var beforeCount = btns.length;
    var deadline = Date.now() + 1600;
    function verifyGone() {
      var remaining = findRemoveButtons();
      if (clearAll) {
        if (remaining.length === 0 && !hasAnyPreviewOrSpinner()) { notify(true); return; }
      } else {
        var stillThere = false;
        for (var m = 0; m < remaining.length; m++) {
          if (matchesFile(remaining[m], fileName)) { stillThere = true; break; }
        }
        if (!stillThere && remaining.length < beforeCount) { notify(true); return; }
      }
      if (Date.now() < deadline) setTimeout(verifyGone, 120);
      else notify(false);
    }
    setTimeout(verifyGone, 120);
  };

  /** Triggers Gemini's official composer "+" (attach) or "🎤" (voice) button from the Home-Screen Widget. */
  window.__geminiTriggerComposerAction = function (action) {
    wakeFromIdle();
    if (action !== 'attach' && action !== 'voice') return;
    var tries = 0;
    function tryTrigger() {
      tries++;
      try { tagComposerAndTopButtons(false); } catch (e) {}
      var scope = (markedComposer && markedComposer.isConnected) ? markedComposer : document;
      var compRect = (markedComposer && markedComposer.isConnected) ? markedComposer.getBoundingClientRect() : null;
      var btns = scope.querySelectorAll('button, [role="button"]');
      var matched = null;
      var fallbackLeft = null;
      var fallbackRight = null;

      for (var i = 0; i < btns.length; i++) {
        var b = btns[i];
        if (!b || b.id === MCP_CHIP_ID) continue;
        if (b.closest('[role="dialog"], [role="alertdialog"], mat-dialog-container, mcp-permission, [data-test-id*="mcp"]')) continue;
        if (b.disabled || b.getAttribute('aria-disabled') === 'true') continue;
        var r = b.getBoundingClientRect();
        if (r.width < 22 || r.height < 22 || r.width > 80) continue;
        var label = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('mattooltip') || '') + ' ' + (b.getAttribute('data-test-id') || '') + ' ' + (b.textContent || '')).trim();
        if (/(允许|拒绝|Allow|Deny|发送|Send|停止|Stop)/i.test(label)) continue;

        if (action === 'attach') {
          if (/(上传|添加|文件|附件|图片|Upload|Add|Attach|file|plus)/i.test(label)) {
            matched = b;
            break;
          }
          if (compRect && r.left <= compRect.left + 84 && !fallbackLeft) {
            fallbackLeft = b;
          }
        } else if (action === 'voice') {
          if (/(麦克风|语音|说话|Microphone|Voice|Dictat|Mic)/i.test(label)) {
            matched = b;
            break;
          }
          if (compRect && r.right >= compRect.right - 96) {
            fallbackRight = b;
          }
        }
      }

      var target = matched || (action === 'attach' ? fallbackLeft : fallbackRight);
      if (target) {
        try { target.click(); } catch (e) {}
        return;
      }
      if (tries < 25) setTimeout(tryTrigger, 200);
    }
    tryTrigger();
  };

  /**
   * Called by MainActivity.onStop() when background local reminders are enabled.
   * Returns true ONLY if Gemini is currently streaming a response so MainActivity
   * can grant a short bounded watch window (<=25s) before freezing WebView.
   */
  window.__geminiOnBackground = function () {
    appActive = false;
    clearTimeout(idleTimer);
    idleTimer = 0;
    idleDeadline = 0;
    isIdle = true;
    syncAmbientClasses();
    if (!isCurrentlyGenerating()) {
      stopBgWatcher();
      return false;
    }
    startBgWatcher();
    return true;
  };

  var PROTECTED_SELECTORS = [
    'model-response',
    'user-query',
    '.conversation-container',
    '.query-text',
    'rich-textarea',
    '.input-area',
    'input-area-v2',
    '.text-input-field',
    '.mdc-dialog',
    '[role="dialog"]',
    '[role="alertdialog"]',
    'mat-dialog-container',
    '.cdk-overlay-pane',
    'tool-select-button',
    'model-selector',
    'bard-sidenav',
    'side-navigation',
    'mcp-permission',
    '[data-test-id*="mcp"]',
    '[class*="mcp-"]'
  ];

  var PROTECTED_SELECTOR_STR = PROTECTED_SELECTORS.join(', ');
  var PROTECTED_TEXT = /(允许|拒绝|MCP|Allow|Deny|permission|mcp)/i;

  function isProtected(el) {
    if (!el || el.nodeType !== 1) return true;
    try {
      if (el.matches(PROTECTED_SELECTOR_STR) || el.closest(PROTECTED_SELECTOR_STR)) {
        return true;
      }
    } catch (e) {
      for (var i = 0; i < PROTECTED_SELECTORS.length; i++) {
        try {
          if (el.matches(PROTECTED_SELECTORS[i]) || el.closest(PROTECTED_SELECTORS[i])) {
            return true;
          }
        } catch (e2) {}
      }
    }
    var text = el.textContent || '';
    if (PROTECTED_TEXT.test(text)) return true;
    return false;
  }

  function isConversationPage() {
    var p = location.pathname || '';
    if (/^\/(app|gem\/[^/]+)\/[^/]+/.test(p)) return true;
    if (document.querySelector('[aria-label="你"], [aria-label="You"], user-query, model-response, .conversation-container')) return true;
    return false;
  }

  function effectivePowerSaver() {
    return powerSaverEnabled || prefersReducedMotion;
  }

  // ── 0. Idle & Scroll Power-Saving Controllers (Deadline Self-Rearming: 0 GC Churn at 120Hz) ──
  function onIdleTimer() {
    idleTimer = 0;
    if (!appActive || document.hidden) {
      idleDeadline = 0;
      return;
    }
    var remaining = idleDeadline - Date.now();
    if (isScrolling) {
      idleDeadline = Date.now() + IDLE_SLEEP_MS;
      idleTimer = setTimeout(onIdleTimer, IDLE_SLEEP_MS);
      return;
    }
    if (remaining > 50) {
      idleTimer = setTimeout(onIdleTimer, remaining);
      return;
    }
    idleDeadline = 0;
    isIdle = true;
    syncAmbientClasses();
  }

  function wakeFromIdle() {
    if (!appActive || document.hidden) return;
    if (isIdle) {
      isIdle = false;
      syncAmbientClasses();
    }
    idleDeadline = Date.now() + IDLE_SLEEP_MS;
    if (!idleTimer) {
      idleTimer = setTimeout(onIdleTimer, IDLE_SLEEP_MS);
    }
  }

  /** Writes an <html> attribute only on change: same-value writes still invalidate style and queue mutation records. */
  function setRootAttr(name, value) {
    var root = document.documentElement;
    if (root && root.getAttribute(name) !== value) root.setAttribute(name, value);
  }

  var touchActive = false;

  /**
   * Only user-driven scrolls (finger down, and the fling that continues from it)
   * count. Streaming auto-scroll used to flip the composer blur off/on with every
   * chunk, rebuilding compositor layers each time.
   */
  function onScrollEvent() {
    if (!isScrolling && !touchActive) return;
    markScrolling();
  }

  function onScrollTimer() {
    scrollTimer = 0;
    var remaining = scrollDeadline - Date.now();
    if (remaining > 4) {
      scrollTimer = setTimeout(onScrollTimer, remaining);
      return;
    }
    scrollDeadline = 0;
    isScrolling = false;
    setRootAttr('data-gemini-ios-scrolling', '0');
    if (domPassDeferred) {
      domPassDeferred = false;
      scheduleDomPass(false);
    }
  }

  function markScrolling() {
    if (!isScrolling) {
      isScrolling = true;
      setRootAttr('data-gemini-ios-scrolling', '1');
    }
    scrollDeadline = Date.now() + SCROLL_SETTLE_MS;
    if (!scrollTimer) {
      scrollTimer = setTimeout(onScrollTimer, SCROLL_SETTLE_MS);
    }
  }

  // ── 1. Hide Google Play download promo banner (bounded scans per route) ──
  function hidePlayBanner() {
    if (bannerScanCount >= 4) return;
    bannerScanCount++;

    var candidates = [];
    var links = document.querySelectorAll('a[href*="play.google.com"]');
    for (var i = 0; i < links.length; i++) candidates.push(links[i]);

    var bannerNodes = document.querySelectorAll(
      'header a, header button, [role="banner"] *, [class*="banner"], [class*="promo"], [class*="upsell"]'
    );
    for (var j = 0; j < bannerNodes.length; j++) {
      var node = bannerNodes[j];
      var text = node.textContent || '';
      if (text.length > 140) continue;
      if (text.indexOf('前往 Google Play') === -1 && text.indexOf('在应用中与 Gemini') === -1) continue;
      candidates.push(node);
    }

    for (var k = 0; k < candidates.length; k++) {
      var anchor = candidates[k];
      if (!anchor || anchor.nodeType !== 1) continue;
      if (anchor.getAttribute('data-gemini-ui-fix-hidden') === '1') continue;

      var container = anchor;
      for (var depth = 0; depth < 6 && container && container.parentElement; depth++) {
        var parent = container.parentElement;
        if (!parent || parent === document.body || parent === document.documentElement) break;
        if (isProtected(parent)) break;
        if ((parent.textContent || '').length > 200) break;
        container = parent;
      }
      if (!container || isProtected(container)) continue;
      if ((container.textContent || '').length > 200) continue;

      container.setAttribute('data-gemini-ui-fix-hidden', '1');
      container.style.setProperty('display', 'none', 'important');
      bannerScanCount = 4; // Found and hidden; stop future scans on this route.
    }
  }

  // ── 2. Keep floating menus strictly inside the viewport (event-driven) ───
  function fixOverlayPanes() {
    var vw = window.innerWidth;
    if (!vw) return;
    var nodes = document.querySelectorAll('.cdk-overlay-pane, [role="menu"], .mat-mdc-menu-panel, mat-menu-panel');
    if (!nodes.length) return;
    var seen = [];
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      if (!el || el.nodeType !== 1 || el.getAttribute('aria-hidden') === 'true') continue;
      if (el.closest('bard-sidenav, side-navigation, mat-sidenav')) continue;

      var box = el.closest('.cdk-overlay-pane') || el;
      if (seen.indexOf(box) !== -1) continue;
      seen.push(box);

      if (box.querySelector('[role="dialog"], [role="alertdialog"], mat-dialog-container')) continue;
      var rect = box.getBoundingClientRect();
      if (!rect.width || !rect.height || rect.width >= vw * 0.92) continue;

      if (rect.right > vw - 8) {
        box.style.setProperty('position', 'fixed', 'important');
        box.style.setProperty('right', '12px', 'important');
        box.style.setProperty('left', 'auto', 'important');
        box.style.setProperty('max-width', 'calc(100vw - 24px)', 'important');
      } else if (rect.left < 8) {
        box.style.setProperty('position', 'fixed', 'important');
        box.style.setProperty('left', '12px', 'important');
        box.style.setProperty('right', 'auto', 'important');
        box.style.setProperty('max-width', 'calc(100vw - 24px)', 'important');
      }
    }
  }

  // ── 3. Clear leftover scroll lock when no modal/drawer is open ───────────
  var MAIN_SCROLL_CONTAINERS = [
    'html', 'body', 'infinite-scroller', '.main-content', '.conversation-container', 'chat-window'
  ];

  var MODAL_FAST_SELECTOR =
    '[role="dialog"], [role="alertdialog"], .cdk-overlay-backdrop-showing, .mat-drawer-backdrop.mat-drawer-shown';

  function hasOpenModal() {
    // Fast O(1) negative path: 99% of passes have zero dialogs or backdrops in the DOM.
    if (!document.querySelector(MODAL_FAST_SELECTOR)) return false;
    var dialogs = document.querySelectorAll('[role="dialog"], [role="alertdialog"]');
    for (var i = 0; i < dialogs.length; i++) {
      var d = dialogs[i];
      if (!d) continue;
      var style = window.getComputedStyle(d);
      if (style.display === 'none' || style.visibility === 'hidden') continue;
      var rect = d.getBoundingClientRect();
      if (rect.width > 0 && rect.height > 0) return true;
    }
    var backdrops = document.querySelectorAll('.cdk-overlay-backdrop-showing, .mat-drawer-backdrop.mat-drawer-shown');
    for (var j = 0; j < backdrops.length; j++) {
      var b = backdrops[j];
      if (!b) continue;
      var bStyle = window.getComputedStyle(b);
      if (bStyle.display === 'none' || bStyle.visibility === 'hidden') continue;
      return true;
    }
    return false;
  }

  function unlockScroll() {
    if (hasOpenModal()) return;
    for (var i = 0; i < MAIN_SCROLL_CONTAINERS.length; i++) {
      var el = document.querySelector(MAIN_SCROLL_CONTAINERS[i]);
      if (!el) continue;
      var inlineOverflow = (el.style.overflow || '').toLowerCase();
      var inlineOverflowY = (el.style.overflowY || '').toLowerCase();
      var inlineTouch = (el.style.touchAction || '').toLowerCase();
      if (inlineOverflow === 'hidden' || inlineOverflowY === 'hidden') {
        el.style.removeProperty('overflow');
        el.style.removeProperty('overflow-y');
        if (el === document.documentElement || el === document.body) {
          el.style.setProperty('overflow-y', 'auto');
        }
      }
      if (inlineTouch === 'none') el.style.removeProperty('touch-action');
    }
  }

  // ── 4. First-bubble top clipping fix (bounded per conversation route) ────
  var MAX_EXTRA_PAD = 240;

  function setMark(prev, next, attr) {
    if (prev === next) return next;
    if (prev) prev.removeAttribute(attr);
    if (next) next.setAttribute(attr, '1');
    return next;
  }

  function clearAppliedTopFixes() {
    for (var i = 0; i < appliedTopTargets.length; i++) {
      var t = appliedTopTargets[i];
      if (!t || !t.style) continue;
      t.style.removeProperty('padding-top');
      t.style.removeProperty('margin-top');
      t.removeAttribute('data-gemini-ui-pad-extra');
      t.removeAttribute('data-gemini-ui-pad-mode');
      t.removeAttribute('data-gemini-ui-pad-bubble');
      t.removeAttribute('data-gemini-ui-pad-needed');
      t.removeAttribute('data-gemini-ui-base-padding-top');
      t.removeAttribute('data-gemini-ui-base-margin-top');
      t.removeAttribute('data-gemini-ui-first-turn');
    }
    appliedTopTargets = [];
  }

  function inFixedLayer(el) {
    for (var n = el; n && n !== document.documentElement; n = n.parentElement) {
      var p = window.getComputedStyle(n).position;
      if (p === 'fixed' || p === 'sticky') return true;
    }
    return false;
  }

  function findFirstBubble() {
    var known = document.querySelector(
      '[aria-label="你"], [aria-label="You"], user-query, .user-query-container, .conversation-container'
    );
    if (known) {
      var kr = known.getBoundingClientRect();
      if (kr.height > 10 && kr.bottom > 20) return known;
    }
    var chatBox = document.querySelector('[aria-label="对话"], [aria-label="Chat"]');
    if (chatBox) {
      var turn = chatBox.querySelector('div[id]');
      if (turn && turn.getBoundingClientRect().height > 20) return turn;
    }
    return null;
  }

  function scrollParentOf(el) {
    for (var n = el.parentElement; n && n !== document.body && n !== document.documentElement; n = n.parentElement) {
      if (/(auto|scroll|overlay)/.test(window.getComputedStyle(n).overflowY)) return n;
    }
    return document.scrollingElement || document.documentElement;
  }

  function isAtTop(sc) {
    var top = sc.scrollTop;
    if (window.getComputedStyle(sc).flexDirection === 'column-reverse') {
      return Math.abs(top) >= sc.scrollHeight - sc.clientHeight - 1;
    }
    return top <= 1;
  }

  function coveringBottom(bubble, br, scroller) {
    var vw = window.innerWidth;
    var vh = window.innerHeight;
    var rootScroller = scroller === document.scrollingElement || scroller === document.documentElement;
    var bx = Math.min(Math.max(br.left + br.width / 2, 1), vw - 1);
    var bottom = 0;
    for (var y = Math.max(1, br.top); y <= br.top + 80 && y < vh; y += 14) {
      var hits = document.elementsFromPoint(bx, y);
      for (var i = 0; i < hits.length; i++) {
        var el = hits[i];
        if (!el || el.id === AMBIENT_ID) continue;
        if (el === bubble || el.contains(bubble)) break;
        if (bubble.contains(el)) continue;
        if (rootScroller ? !inFixedLayer(el) : scroller.contains(el)) continue;
        var r = el.getBoundingClientRect();
        if (r.height >= vh * 0.5 || r.bottom <= br.top) continue;
        if (r.bottom > bottom) bottom = r.bottom;
      }
    }
    return bottom;
  }

  function fixFirstBubbleClip(isChatArg) {
    var isChat = isChatArg === undefined ? isConversationPage() : isChatArg;
    if (!isChat) {
      if (appliedTopTargets.length) clearAppliedTopFixes();
      clipState = { status: 'home-skipped', path: location.pathname };
      return;
    }
    if (clipScanCount >= 3 || document.hidden || isScrolling) return;

    var bubble = findFirstBubble();
    if (!bubble) { clipState.status = 'no-bubble'; return; }

    var turnHost = bubble.closest('div[id]') || bubble;
    if (turnHost && turnHost !== document.body && turnHost !== document.documentElement) {
      var thRect = turnHost.getBoundingClientRect();
      if (thRect.top < 150 && turnHost.getAttribute('data-gemini-ui-first-turn') !== '1') {
        turnHost.setAttribute('data-gemini-ui-first-turn', '1');
        var curPt = parseFloat(window.getComputedStyle(turnHost).paddingTop) || 0;
        if (curPt < 44) {
          turnHost.style.setProperty('padding-top', '44px', 'important');
          if (appliedTopTargets.indexOf(turnHost) === -1) appliedTopTargets.push(turnHost);
        }
      }
    }

    var scroller = scrollParentOf(bubble);
    if (!isAtTop(scroller)) { clipState.status = 'scrolled'; return; }

    clipScanCount++;

    var br = bubble.getBoundingClientRect();
    var clipLine = 0;
    var clipEl = null;
    for (var n = bubble.parentElement; n && n !== document.documentElement; n = n.parentElement) {
      var s = window.getComputedStyle(n);
      if (s.overflowY !== 'visible') {
        var nr = n.getBoundingClientRect();
        if (nr.top > clipLine) { clipLine = nr.top; clipEl = n; }
      }
    }
    var cover = coveringBottom(bubble, br, scroller);
    var safeTop = Math.max(clipLine, cover) + 12;
    var needed = Math.ceil(safeTop - br.top);
    clipState = {
      status: 'measured',
      bubbleTop: Math.round(br.top),
      clipLine: Math.round(clipLine),
      cover: Math.round(cover),
      needed: needed
    };
    if (needed <= 0) { clipState.status = 'clear'; return; }

    var target = null;
    if (clipEl && clipEl.contains(bubble)) {
      target = bubble;
      while (target.parentElement && target.parentElement !== clipEl) target = target.parentElement;
    } else {
      target = scroller;
    }
    if (!target || target === document.body || target === document.documentElement) return;

    var prevExtra = parseFloat(target.getAttribute('data-gemini-ui-pad-extra') || '0') || 0;
    var prevTop = parseFloat(target.getAttribute('data-gemini-ui-pad-bubble') || 'NaN');
    var mode = target.getAttribute('data-gemini-ui-pad-mode') || 'padding';
    if (prevExtra > 0 && !isNaN(prevTop) && Math.abs(br.top - prevTop) < 2) {
      if (mode === 'padding') {
        target.style.removeProperty('padding-top');
        mode = 'margin';
        prevExtra = 0;
        target.setAttribute('data-gemini-ui-pad-mode', mode);
      } else {
        clipState.status = 'stuck';
        return;
      }
    }

    var prop = mode === 'margin' ? 'margin-top' : 'padding-top';
    var baseAttr = 'data-gemini-ui-base-' + prop;
    var base = target.getAttribute(baseAttr);
    if (base === null) {
      base = String(parseFloat(window.getComputedStyle(target).getPropertyValue(prop)) || 0);
      target.setAttribute(baseAttr, base);
    }
    var extra = Math.min(prevExtra + needed, MAX_EXTRA_PAD);
    if (extra === prevExtra) return;
    target.setAttribute('data-gemini-ui-pad-extra', String(extra));
    target.setAttribute('data-gemini-ui-pad-bubble', String(br.top));
    target.setAttribute('data-gemini-ui-pad-needed', String(needed));
    target.style.setProperty(prop, (parseFloat(base) + extra) + 'px', 'important');
    if (appliedTopTargets.indexOf(target) === -1) appliedTopTargets.push(target);
    clipState.extra = extra;
    clipState.status = 'applied-' + prop;
  }

  function markLastTurn(isChatArg) {
    var isChat = isChatArg === undefined ? isConversationPage() : isChatArg;
    if (!isChat) {
      if (markedLast) markedLast = setMark(markedLast, null, 'data-gemini-ui-last');
      return;
    }
    var turns = document.querySelectorAll('.conversation-container');
    if (!turns.length) return;
    markedLast = setMark(markedLast, turns[turns.length - 1], 'data-gemini-ui-last');
  }

  // ── 5. Report real page light/dark theme to Android system bars ──────────
  function parseRgb(c) {
    var m = /rgba?\(\s*([\d.]+)[,\s]+([\d.]+)[,\s]+([\d.]+)(?:[,\s\/]+([\d.]+%?))?/.exec(c || '');
    if (!m) return null;
    var a = m[4] === undefined ? 1 : (m[4].indexOf('%') >= 0 ? parseFloat(m[4]) / 100 : parseFloat(m[4]));
    if (!(a >= 0.5)) return null;
    return [+m[1], +m[2], +m[3]];
  }

  function pageBackgroundRgb() {
    var nodes = [document.body, document.documentElement];
    for (var i = 0; i < nodes.length; i++) {
      if (!nodes[i]) continue;
      var rgb = parseRgb(window.getComputedStyle(nodes[i]).backgroundColor);
      if (rgb) return rgb;
    }
    if (!document.elementsFromPoint) return null;
    var hits = document.elementsFromPoint(window.innerWidth / 2, Math.min(window.innerHeight - 1, 120));
    for (var j = 0; j < hits.length; j++) {
      if (hits[j].id === AMBIENT_ID) continue;
      var c = parseRgb(window.getComputedStyle(hits[j]).backgroundColor);
      if (c) return c;
    }
    return null;
  }

  function reportPageTheme() {
    var rgb = pageBackgroundRgb();
    if (!rgb) return;
    var dark = (0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]) < 128;
    if (dark !== lastReportedDark) {
      lastReportedDark = dark;
      var isChat = isConversationPage();
      syncAmbientClasses(isChat);
      if (dark && !isChat) {
        resetFlattenBudget();
        flattenHarshHomeBlueBg(false);
      } else if (!dark) {
        restoreFlattenedBlueBg();
      }
      var bridge = window.AndroidBridge;
      if (bridge && typeof bridge.onPageTheme === 'function') {
        try { bridge.onPageTheme(dark); } catch (e) {}
      }
    }
  }

  // ── 6. iOS Gemini Ambient Layer (100% Trusted-Types safe: NO innerHTML!) ──
  function ensureAmbientLayer() {
    if (!document.body) return;
    if (document.getElementById(AMBIENT_ID)) return;
    var layer = document.createElement('div');
    layer.id = AMBIENT_ID;
    layer.setAttribute('aria-hidden', 'true');

    var auroraA = document.createElement('div');
    auroraA.className = 'g-ios-aurora-a';
    var auroraB = document.createElement('div');
    auroraB.className = 'g-ios-aurora-b';
    var focusGlow = document.createElement('div');
    focusGlow.className = 'g-ios-focus-glow';

    layer.appendChild(auroraA);
    layer.appendChild(auroraB);
    layer.appendChild(focusGlow);
    document.body.appendChild(layer);
  }

  /**
   * Flattens Gemini's harsh navy home backdrop slab to pure OLED black with 2-stage convergence:
   * allows at most 1 follow-up rescan within 2.5s of route entry to catch late-mounted slabs,
   * then stops scanning completely on this route (0% ongoing DOM/layout cost).
   */
  var lastFlattenAt = 0;
  var flattenMissCount = 0;
  var flattenHitCount = 0;
  function flattenHarshHomeBlueBg(isChatArg) {
    var isChat = isChatArg === undefined ? isConversationPage() : isChatArg;
    var isDark = lastReportedDark !== false;
    if (!ambientEnabled || effectivePowerSaver() || !isDark || isChat) {
      if (flattenedBlueNodes.length) restoreFlattenedBlueBg();
      return;
    }
    var curPath = location.pathname || '/';
    var now = Date.now();
    if (homeFlattenedPath === curPath) {
      if (flattenHitCount >= 2 || now - routeEnteredAt > 2500) return;
      if (now - lastFlattenAt < 1000) return;
    }
    if (flattenMissCount >= 4) return;
    lastFlattenAt = now;

    var vw = window.innerWidth;
    var vh = window.innerHeight;
    if (!vw || !vh) return;

    var found = 0;
    var toHideMedia = [];
    var toFlattenBg = [];
    var all = document.querySelectorAll('div, section, main, canvas, svg, img');
    for (var i = 0; i < all.length; i++) {
      var el = all[i];
      if (!el || el.nodeType !== 1 || el.id === AMBIENT_ID) continue;
      if (el.getAttribute('data-gemini-ios-flat') === '1') { found++; continue; }
      if (el.closest('#' + AMBIENT_ID + ', [data-gemini-ios-composer="1"], rich-textarea, button')) continue;

      var r = el.getBoundingClientRect();
      if (r.width < vw * 0.55 || r.height < vh * 0.16) continue;

      var tag = el.tagName.toLowerCase();
      if (tag === 'canvas' || tag === 'svg' || tag === 'img') {
        toHideMedia.push(el);
        found++;
        continue;
      }

      var s = window.getComputedStyle(el);
      var rgb = parseRgb(s.backgroundColor);
      var hasBgImg = s.backgroundImage && s.backgroundImage !== 'none';
      var isNavySlab = rgb && rgb[2] >= 25 && rgb[2] > rgb[0] + 10 && rgb[0] < 70 && rgb[1] < 90;
      var isBgGrad = hasBgImg && /gradient|url\(/i.test(s.backgroundImage);

      if (isNavySlab || isBgGrad) {
        toFlattenBg.push(el);
        found++;
      }
    }
    if (toHideMedia.length || toFlattenBg.length) {
      flattenMissCount = 0;
      raf(function () {
        if (!ambientEnabled || effectivePowerSaver() || lastReportedDark === false || isConversationPage()) return;
        if ((location.pathname || '/') !== curPath) return;
        for (var j = 0; j < toHideMedia.length; j++) {
          var m = toHideMedia[j];
          if (!m || !m.isConnected) continue;
          m.setAttribute('data-gemini-ios-flat', '1');
          m.style.setProperty('opacity', '0', 'important');
          flattenedBlueNodes.push(m);
        }
        for (var k = 0; k < toFlattenBg.length; k++) {
          var n = toFlattenBg[k];
          if (!n || !n.isConnected) continue;
          n.setAttribute('data-gemini-ios-flat', '1');
          n.style.setProperty('background', '#000000', 'important');
          n.style.setProperty('background-color', '#000000', 'important');
          n.style.setProperty('background-image', 'none', 'important');
          flattenedBlueNodes.push(n);
        }
      });
    }
    if (found > 0) {
      homeFlattenedPath = curPath;
      flattenHitCount++;
      flattenMissCount = 0;
    } else {
      flattenMissCount++;
    }
  }

  function restoreFlattenedBlueBg() {
    for (var i = 0; i < flattenedBlueNodes.length; i++) {
      var el = flattenedBlueNodes[i];
      if (!el || !el.style) continue;
      el.removeAttribute('data-gemini-ios-flat');
      el.style.removeProperty('background');
      el.style.removeProperty('background-color');
      el.style.removeProperty('background-image');
      el.style.removeProperty('opacity');
    }
    flattenedBlueNodes = [];
    resetFlattenBudget();
  }

  var CHAT_BUTTON_EXCLUDE =
    'bard-sidenav, side-navigation, .cdk-overlay-pane, [aria-label="对话"], [aria-label="Chat"], model-response, user-query, .conversation-container';

  /**
   * Tags composer pill, bottom dock, and ONLY top-bar circular buttons.
   * Uses connection caching to avoid repeated full-page button layout scans while scrolling.
   */
  function tagComposerAndTopButtons(forceRescan) {
    if (!forceRescan && markedComposer && markedComposer.isConnected && markedDock && markedDock.isConnected && markedTopBtn && markedTopBtn.isConnected) {
      return;
    }

    var editor = document.querySelector('rich-textarea, div[contenteditable="true"][role="textbox"]');
    if (editor) {
      var pill = null;
      var vw = window.innerWidth;
      for (var n = editor.parentElement, d = 0; n && d < 7; n = n.parentElement, d++) {
        if (n === document.body || n === document.documentElement) break;
        var r = n.getBoundingClientRect();
        var s = window.getComputedStyle(n);
        var br = parseFloat(s.borderTopLeftRadius) || 0;
        if (br >= 18 && r.width >= vw * 0.65 && r.height >= 40 && r.height <= 220) {
          pill = n;
          if (n.querySelector('button')) break;
        }
      }
      if (pill && pill !== markedComposer) {
        if (markedComposer) markedComposer.removeAttribute('data-gemini-ios-composer');
        pill.setAttribute('data-gemini-ios-composer', '1');
        markedComposer = pill;
      }
      if (pill && pill.parentElement && pill.parentElement !== document.body) {
        var dock = pill.parentElement;
        if (dock.parentElement && dock.parentElement !== document.body &&
            dock.parentElement.getBoundingClientRect().height < window.innerHeight * 0.35) {
          dock = dock.parentElement;
        }
        if (dock !== markedDock) {
          if (markedDock) markedDock.removeAttribute('data-gemini-ios-dock');
          dock.setAttribute('data-gemini-ios-dock', '1');
          markedDock = dock;
        }
      }
    }

    var tabs = document.querySelectorAll('[role="tablist"], [role="radiogroup"], mat-button-toggle-group');
    for (var t = 0; t < tabs.length; t++) {
      var tb = tabs[t];
      if (!tb || tb.closest('bard-sidenav, side-navigation')) continue;
      tb.setAttribute('data-gemini-ios-dock', '1');
    }

    var buttons = document.querySelectorAll('button');
    for (var i = 0; i < buttons.length; i++) {
      var b = buttons[i];
      if (b.id === MCP_CHIP_ID) continue;
      if (b.closest(CHAT_BUTTON_EXCLUDE)) {
        if (b.getAttribute('data-gemini-ios-topbtn') === '1') {
          b.removeAttribute('data-gemini-ios-topbtn');
        }
        continue;
      }
      if (b.getAttribute('data-gemini-ios-topbtn') === '1') {
        if (!markedTopBtn || !markedTopBtn.isConnected) markedTopBtn = b;
        continue;
      }
      var rect = b.getBoundingClientRect();
      if (rect.top >= 0 && rect.top <= 42 && rect.width >= 30 && rect.width <= 56 && rect.height >= 30 && rect.height <= 56) {
        b.setAttribute('data-gemini-ios-topbtn', '1');
        markedTopBtn = b;
      }
    }
  }

  function isComposerNode(el) {
    if (!el || el.nodeType !== 1) return false;
    try {
      return !!(
        el.closest('rich-textarea, [data-gemini-ios-composer="1"], .input-area, input-area-v2, .text-input-field') ||
        el.matches('div[contenteditable="true"], textarea')
      );
    } catch (e) {
      return false;
    }
  }

  var supportsAllowDiscrete = typeof CSS !== 'undefined' && typeof CSS.supports === 'function' && CSS.supports('transition-behavior', 'allow-discrete');
  var ambientTransitionToken = 0;
  var ambientHideTimer = 0;
  var ambientTargetVisible = false;
  var ambientListenerBound = false;

  function syncLegacyAmbientVisibility(shouldShow) {
    if (supportsAllowDiscrete) return;
    var el = document.getElementById(AMBIENT_ID);
    if (!el) return;
    if (!ambientListenerBound) {
      ambientListenerBound = true;
      el.addEventListener('transitionend', function (ev) {
        if (ev && ev.target === el && ev.propertyName === 'opacity' && !ambientTargetVisible) {
          if (ambientHideTimer) { clearTimeout(ambientHideTimer); ambientHideTimer = 0; }
          el.style.removeProperty('display');
        }
      });
    }
    if (shouldShow === ambientTargetVisible) return;
    ambientTargetVisible = shouldShow;
    var token = ++ambientTransitionToken;
    if (ambientHideTimer) { clearTimeout(ambientHideTimer); ambientHideTimer = 0; }
    if (shouldShow) {
      el.style.removeProperty('display');
    } else {
      el.style.display = 'block';
      ambientHideTimer = setTimeout(function () {
        ambientHideTimer = 0;
        if (token === ambientTransitionToken && !ambientTargetVisible) {
          el.style.removeProperty('display');
        }
      }, 460);
    }
  }

  function syncAmbientClasses(isChatArg) {
    var root = document.documentElement;
    if (!root) return;
    var isDark = lastReportedDark !== false;
    var isHome = isChatArg === undefined ? !isConversationPage() : !isChatArg;
    var saver = effectivePowerSaver();
    var paused = document.hidden || !appActive || isIdle || isScrolling || saver;
    var shouldShow = ambientEnabled && !saver && (isHome || composerFocused);

    syncLegacyAmbientVisibility(shouldShow);

    setRootAttr('data-gemini-ios-ambient', ambientEnabled ? '1' : '0');
    setRootAttr('data-gemini-ios-powersaver', saver ? '1' : '0');
    setRootAttr('data-gemini-ios-theme', isDark ? 'dark' : 'light');
    setRootAttr('data-gemini-ios-home', isHome ? '1' : '0');
    setRootAttr('data-gemini-ios-focused', composerFocused ? '1' : '0');
    setRootAttr('data-gemini-ios-paused', paused ? '1' : '0');
    setRootAttr('data-gemini-ios-scrolling', isScrolling ? '1' : '0');
  }

  // ── Layout diagnostics ───────────────────────────────────────────────────
  function describe(el, full) {
    if (!el || el.nodeType !== 1) return null;
    var r = el.getBoundingClientRect();
    var s = window.getComputedStyle(el);
    var o = {
      tag: el.tagName.toLowerCase() + (el.id ? '#' + el.id : ''),
      cls: String(el.getAttribute('class') || '').slice(0, 120),
      rect: [r.left, r.top, r.width, r.height].map(Math.round).join(','),
      pos: s.position,
      ovf: s.overflowX + '/' + s.overflowY,
      bg: s.backgroundColor
    };
    if (full) {
      o.scrollTop = el.scrollTop;
      o.scroll = el.scrollHeight + '/' + el.clientHeight;
      o.margin = s.marginTop + ' ' + s.marginBottom;
      o.padding = s.paddingTop + ' ' + s.paddingBottom;
      o.mask = s.webkitMaskImage || s.maskImage;
    }
    return o;
  }

  window.__geminiUiDiag = function () {
    var vw = window.innerWidth;
    var out = {
      v: 'gemini_ui_fixes 2.0', path: location.pathname, isChat: isConversationPage(),
      ambientAttached: !!document.getElementById(AMBIENT_ID),
      powerSaver: effectivePowerSaver(), isIdle: isIdle, isScrolling: isScrolling,
      composerTagged: !!markedComposer, flattenedCount: flattenedBlueNodes.length,
      vw: vw, vh: window.innerHeight, themeDark: lastReportedDark, clip: clipState,
      bubble: null, ancestors: []
    };
    var b = findFirstBubble();
    if (b) {
      out.bubble = describe(b, true);
      for (var n = b.parentElement, i = 0; n && i < 6; n = n.parentElement, i++) out.ancestors.push(describe(n, true));
    }
    return JSON.stringify(out, null, 1);
  };

  // ── Injected CSS ─────────────────────────────────────────────────────────
  function injectStyle() {
    if (document.getElementById(STYLE_ID)) return;
    var style = document.createElement('style');
    style.id = STYLE_ID;
    style.textContent = [
      /* Kill ugly Android WebView blue tap highlight without universal `*` selector overhead */
      'html, body, a, button, [role="button"], input, textarea, [tabindex] {',
      '  -webkit-tap-highlight-color: transparent !important;',
      '}',
      'button:focus, a:focus {',
      '  outline: none !important;',
      '}',
      /* Smooth native scroll inertia and overscroll containment */
      'html, body {',
      '  overscroll-behavior-y: contain;',
      '}',
      /* Isolate per-turn layout/style recalc in long conversations for buttery 120Hz scrolling */
      '[aria-label="对话"] > div[id], [aria-label="Chat"] > div[id], user-query, model-response {',
      '  contain: layout style;',
      '}',
      '.cdk-overlay-pane, mat-menu-panel, .mat-mdc-menu-panel, [role="menu"] {',
      '  max-width: calc(100vw - 24px) !important;',
      '}',
      '[data-gemini-ui-last] {',
      '  padding-bottom: 24px !important;',
      '  box-sizing: border-box !important;',
      '}',
      /* Polyfill Gemini 2026 StyleX `grid-template-columns: subgrid` lists on WebView < Chrome 117 */
      '@supports not (grid-template-columns: subgrid) {',
      '  [aria-label="对话"] ul, [aria-label="Chat"] ul,',
      '  [aria-label="对话"] ol, [aria-label="Chat"] ol {',
      '    grid-template-columns: minmax(0, 1fr) !important;',
      '    padding-inline-start: 4px !important;',
      '    margin-inline-start: 0 !important;',
      '  }',
      '  [aria-label="对话"] ul > li:has(> div + div),',
      '  [aria-label="Chat"] ul > li:has(> div + div) {',
      '    grid-column: 1 !important;',
      '    display: grid !important;',
      '    grid-template-columns: 16px minmax(0, 1fr) !important;',
      '    column-gap: 10px !important;',
      '    align-items: start !important;',
      '    padding-inline-start: 0 !important;',
      '  }',
      '  [aria-label="对话"] ol > li:has(> div + div),',
      '  [aria-label="Chat"] ol > li:has(> div + div) {',
      '    grid-column: 1 !important;',
      '    display: grid !important;',
      '    grid-template-columns: 1.9em minmax(0, 1fr) !important;',
      '    column-gap: 8px !important;',
      '    align-items: start !important;',
      '    padding-inline-start: 0 !important;',
      '  }',
      '  [aria-label="对话"] li:has(> div + div) > div:first-child,',
      '  [aria-label="Chat"] li:has(> div + div) > div:first-child {',
      '    grid-column: 1 !important;',
      '    width: auto !important;',
      '    max-width: 100% !important;',
      '  }',
      '  [aria-label="对话"] li:has(> div + div) > *:not(:first-child),',
      '  [aria-label="Chat"] li:has(> div + div) > *:not(:first-child) {',
      '    grid-column: 2 !important;',
      '    min-width: 0 !important;',
      '  }',
      '}',
      /* Ensure first turn in StyleX conversation clears top bar + gradient fade */
      '[aria-label="对话"] > div[id]:first-of-type,',
      '[aria-label="Chat"] > div[id]:first-of-type {',
      '  padding-top: 44px !important;',
      '}',

      /* Neutralize pseudo-element navy slabs on flattened dark home containers */
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="0"][data-gemini-ios-theme="dark"][data-gemini-ios-home="1"] [data-gemini-ios-flat="1"]::before,',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="0"][data-gemini-ios-theme="dark"][data-gemini-ios-home="1"] [data-gemini-ios-flat="1"]::after {',
      '  background: transparent !important;',
      '  background-image: none !important;',
      '}',

      /* ── GPU-composited Dual-Blob Fluid iOS Aurora (display:none when inactive = 0% GPU cost!) ── */
      '#' + AMBIENT_ID + ' {',
      '  display: none;',
      '  position: fixed !important;',
      '  inset: 0 !important;',
      '  pointer-events: none !important;',
      '  z-index: 5 !important;',
      '  mix-blend-mode: screen !important;',
      '  overflow: hidden !important;',
      '  contain: strict !important;',
      '  opacity: 0;',
      '  transition: opacity 420ms cubic-bezier(0.22, 1, 0.36, 1);',
      '}',
      '@supports (transition-behavior: allow-discrete) {',
      '  #' + AMBIENT_ID + ' {',
      '    transition: opacity 420ms cubic-bezier(0.22, 1, 0.36, 1), display 420ms allow-discrete;',
      '  }',
      '}',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="0"][data-gemini-ios-theme="light"] #' + AMBIENT_ID + ' {',
      '  mix-blend-mode: multiply !important;',
      '}',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="0"][data-gemini-ios-home="1"] #' + AMBIENT_ID + ',',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="0"][data-gemini-ios-focused="1"] #' + AMBIENT_ID + ' {',
      '  display: block;',
      '  opacity: 1;',
      '  @starting-style { opacity: 0; }',
      '}',
      /* Inside conversations (non-home), completely detach idle aurora blobs from GPU compositor */
      'html[data-gemini-ios-home="0"] #' + AMBIENT_ID + ' .g-ios-aurora-a,',
      'html[data-gemini-ios-home="0"] #' + AMBIENT_ID + ' .g-ios-aurora-b {',
      '  display: none !important;',
      '}',
      'html[data-gemini-ios-home="0"] #' + AMBIENT_ID + ' .g-ios-focus-glow {',
      '  height: 28vh;',
      '  bottom: -10%;',
      '}',
      '#' + AMBIENT_ID + ' .g-ios-aurora-a,',
      '#' + AMBIENT_ID + ' .g-ios-aurora-b,',
      '#' + AMBIENT_ID + ' .g-ios-focus-glow {',
      '  contain: strict;',
      '  will-change: transform, opacity;',
      '  backface-visibility: hidden;',
      '  -webkit-backface-visibility: hidden;',
      '}',
      /* Primary deep-ocean sapphire aurora drifting gently left-to-center (Dark Mode) */
      '#' + AMBIENT_ID + ' .g-ios-aurora-a {',
      '  position: absolute;',
      '  left: -28%;',
      '  right: -12%;',
      '  bottom: -10%;',
      '  height: 64vh;',
      '  background: radial-gradient(ellipse 76% 64% at 36% 94%, rgba(36, 104, 255, 0.80) 0%, rgba(24, 66, 206, 0.46) 40%, rgba(12, 30, 108, 0.16) 68%, transparent 90%);',
      '  transform-origin: 45% 100%;',
      '  opacity: 1;',
      '  transition: opacity 420ms ease;',
      '  animation: geminiAuroraDriftA 7.4s steps(15, end) infinite;',
      '}',
      /* Secondary luminous indigo-cobalt wave drifting counter-phase right-to-center (Dark Mode) */
      '#' + AMBIENT_ID + ' .g-ios-aurora-b {',
      '  position: absolute;',
      '  left: -12%;',
      '  right: -28%;',
      '  bottom: -12%;',
      '  height: 60vh;',
      '  background: radial-gradient(ellipse 72% 60% at 68% 96%, rgba(92, 138, 255, 0.62) 0%, rgba(56, 78, 224, 0.34) 44%, rgba(22, 34, 118, 0.10) 70%, transparent 88%);',
      '  transform-origin: 60% 100%;',
      '  opacity: 0.94;',
      '  transition: opacity 420ms ease;',
      '  animation: geminiAuroraDriftB 9.2s steps(19, end) infinite;',
      '}',
      'html[data-gemini-ios-focused="1"] #' + AMBIENT_ID + ' .g-ios-aurora-a {',
      '  opacity: 0.46;',
      '}',
      'html[data-gemini-ios-focused="1"] #' + AMBIENT_ID + ' .g-ios-aurora-b {',
      '  opacity: 0.38;',
      '}',
      /* Composer-focused velvety violet-indigo breathing bloom (Dark Mode) */
      '#' + AMBIENT_ID + ' .g-ios-focus-glow {',
      '  position: absolute;',
      '  left: -20%;',
      '  right: -20%;',
      '  bottom: -10%;',
      '  height: 56vh;',
      '  background: radial-gradient(ellipse 80% 64% at 50% 92%, rgba(182, 86, 255, 0.74) 0%, rgba(108, 92, 255, 0.44) 42%, rgba(44, 78, 220, 0.15) 70%, transparent 88%);',
      '  opacity: 0;',
      '  transform: translate3d(0, 22px, 0) scale(0.92);',
      '  transition: opacity 380ms cubic-bezier(0.22, 1, 0.36, 1), transform 460ms cubic-bezier(0.22, 1, 0.36, 1);',
      '  animation: geminiFocusBloom 5.4s steps(15, end) infinite;',
      '}',
      'html[data-gemini-ios-focused="1"] #' + AMBIENT_ID + ' .g-ios-focus-glow {',
      '  opacity: 1;',
      '  transform: translate3d(0, 0, 0) scale(1);',
      '}',

      /* ── Light Mode Airy Pastel Sky-Sapphire & Lavender Silk Aurora ── */
      'html[data-gemini-ios-theme="light"] #' + AMBIENT_ID + ' .g-ios-aurora-a {',
      '  background: radial-gradient(ellipse 78% 64% at 36% 94%, rgba(112, 168, 255, 0.40) 0%, rgba(148, 192, 255, 0.22) 44%, rgba(206, 224, 255, 0.08) 70%, rgba(255, 255, 255, 0) 90%);',
      '}',
      'html[data-gemini-ios-theme="light"] #' + AMBIENT_ID + ' .g-ios-aurora-b {',
      '  background: radial-gradient(ellipse 72% 60% at 68% 96%, rgba(174, 142, 255, 0.34) 0%, rgba(126, 196, 255, 0.20) 46%, rgba(255, 255, 255, 0) 88%);',
      '}',
      'html[data-gemini-ios-theme="light"] #' + AMBIENT_ID + ' .g-ios-focus-glow {',
      '  background: radial-gradient(ellipse 80% 64% at 50% 92%, rgba(182, 126, 255, 0.42) 0%, rgba(118, 150, 255, 0.26) 44%, rgba(255, 255, 255, 0) 88%);',
      '}',

      /* Pause aurora keyframes cleanly when idle (10s), scrolling, backgrounded, or power saver */
      'html[data-gemini-ios-paused="1"] #' + AMBIENT_ID + ' * {',
      '  animation-play-state: paused !important;',
      '}',

      /* ── Frosted Glass Composer strictly ABOVE ambient glow (Dark + Light + Zero-Jank Scroll Offload) ── */
      'html[data-gemini-ios-ambient="1"] [data-gemini-ios-dock="1"] {',
      '  position: relative !important;',
      '  z-index: 12 !important;',
      '}',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-theme="dark"] [data-gemini-ios-composer="1"] {',
      '  position: relative !important;',
      '  z-index: 15 !important;',
      '  background: rgba(18, 20, 32, 0.78) !important;',
      '  -webkit-backdrop-filter: blur(18px) saturate(142%) !important;',
      '  backdrop-filter: blur(18px) saturate(142%) !important;',
      '  border: 1px solid rgba(255, 255, 255, 0.14) !important;',
      '  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.42), inset 0 1px 0 rgba(255, 255, 255, 0.10) !important;',
      '  transition: border-color 220ms ease, box-shadow 240ms ease, background 220ms ease !important;',
      '}',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-theme="dark"][data-gemini-ios-focused="1"] [data-gemini-ios-composer="1"] {',
      '  border-color: rgba(176, 144, 255, 0.52) !important;',
      '  box-shadow: 0 0 24px rgba(132, 96, 255, 0.34), 0 10px 26px rgba(0, 0, 0, 0.46), inset 0 1px 0 rgba(255, 255, 255, 0.16) !important;',
      '}',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-theme="dark"][data-gemini-ios-focused="1"]:not([data-gemini-ios-scrolling="1"]):not([data-gemini-ios-powersaver="1"]) [data-gemini-ios-composer="1"] {',
      '  background: rgba(24, 22, 42, 0.84) !important;',
      '}',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-theme="light"] [data-gemini-ios-composer="1"] {',
      '  position: relative !important;',
      '  z-index: 15 !important;',
      '  background: rgba(255, 255, 255, 0.78) !important;',
      '  -webkit-backdrop-filter: blur(18px) saturate(155%) !important;',
      '  backdrop-filter: blur(18px) saturate(155%) !important;',
      '  border: 1px solid rgba(84, 112, 214, 0.16) !important;',
      '  box-shadow: 0 8px 24px rgba(72, 96, 184, 0.12), inset 0 1px 0 rgba(255, 255, 255, 0.92) !important;',
      '  transition: border-color 220ms ease, box-shadow 240ms ease, background 220ms ease !important;',
      '}',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-theme="light"][data-gemini-ios-focused="1"] [data-gemini-ios-composer="1"] {',
      '  border-color: rgba(134, 96, 255, 0.46) !important;',
      '  box-shadow: 0 0 22px rgba(132, 98, 255, 0.22), 0 10px 26px rgba(72, 96, 184, 0.14), inset 0 1px 0 rgba(255, 255, 255, 0.96) !important;',
      '}',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-theme="light"][data-gemini-ios-focused="1"]:not([data-gemini-ios-scrolling="1"]):not([data-gemini-ios-powersaver="1"]) [data-gemini-ios-composer="1"] {',
      '  background: rgba(255, 255, 255, 0.88) !important;',
      '}',

      /* During active scroll OR Power Saver: skip expensive per-frame backdrop-filter GPU readback for locked 120Hz! */
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-scrolling="1"][data-gemini-ios-theme="dark"] [data-gemini-ios-composer="1"],',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="1"][data-gemini-ios-theme="dark"] [data-gemini-ios-composer="1"] {',
      '  -webkit-backdrop-filter: none !important;',
      '  backdrop-filter: none !important;',
      '  background: rgba(18, 20, 30, 0.94) !important;',
      '}',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-scrolling="1"][data-gemini-ios-theme="light"] [data-gemini-ios-composer="1"],',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="1"][data-gemini-ios-theme="light"] [data-gemini-ios-composer="1"] {',
      '  -webkit-backdrop-filter: none !important;',
      '  backdrop-filter: none !important;',
      '  background: rgba(255, 255, 255, 0.95) !important;',
      '}',
      'html[data-gemini-ios-scrolling="1"] [data-gemini-ios-topbtn="1"],',
      'html[data-gemini-ios-powersaver="1"] [data-gemini-ios-topbtn="1"] {',
      '  -webkit-backdrop-filter: none !important;',
      '  backdrop-filter: none !important;',
      '}',

      /* ── iOS Circular Glass Top Buttons + Snappy Spring Press Feedback ── */
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-theme="dark"] [data-gemini-ios-topbtn="1"] {',
      '  background: rgba(255, 255, 255, 0.08) !important;',
      '  border: 1px solid rgba(255, 255, 255, 0.10) !important;',
      '  border-radius: 999px !important;',
      '  transition: transform 120ms cubic-bezier(0.22, 1, 0.36, 1), background-color 160ms ease !important;',
      '}',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-theme="light"] [data-gemini-ios-topbtn="1"] {',
      '  background: rgba(255, 255, 255, 0.78) !important;',
      '  -webkit-backdrop-filter: blur(12px) !important;',
      '  backdrop-filter: blur(12px) !important;',
      '  border: 1px solid rgba(0, 0, 0, 0.08) !important;',
      '  box-shadow: 0 2px 10px rgba(0, 0, 0, 0.06) !important;',
      '  border-radius: 999px !important;',
      '  transition: transform 120ms cubic-bezier(0.22, 1, 0.36, 1), background-color 160ms ease !important;',
      '}',
      'html[data-gemini-ios-ambient="1"] [data-gemini-ios-topbtn="1"]:active,',
      'html[data-gemini-ios-ambient="1"] [data-gemini-ios-composer="1"] button:active {',
      '  transform: scale(0.92) !important;',
      '}',

      /* ── Crisp GPU-Only Entrances for Replies & Menus (skipped in Power Saver) ── */
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="0"] user-query,',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="0"] model-response,',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="0"] [aria-label="对话"] > div[id],',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="0"] [aria-label="Chat"] > div[id] {',
      '  animation: geminiFadeUp 220ms cubic-bezier(0.22, 1, 0.36, 1) backwards;',
      '}',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="0"] .cdk-overlay-pane .mat-mdc-menu-panel,',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="0"] .cdk-overlay-pane [role="menu"] {',
      '  animation: geminiPopIn 150ms cubic-bezier(0.22, 1, 0.36, 1) backwards;',
      '  -webkit-backdrop-filter: blur(16px) !important;',
      '  backdrop-filter: blur(16px) !important;',
      '}',

      /* Keep official Gemini @-mentions popup strictly above dock/tabs & our chip */
      '#at-mentions-v2-panel {',
      '  z-index: 30 !important;',
      '}',
      /* ── Click-to-Mount "@我的电脑" Minimal Icon Button (38px, Aligned with Mode Switcher at Top-Left of Composer) ── */
      '#' + MCP_CHIP_ID + ' {',
      '  position: fixed !important;',
      '  z-index: 18 !important;',
      '  display: none;',
      '  align-items: center;',
      '  justify-content: center;',
      '  width: 38px;',
      '  height: 38px;',
      '  padding: 0;',
      '  margin: 0;',
      '  border-radius: 999px;',
      '  cursor: pointer;',
      '  user-select: none;',
      '  -webkit-user-select: none;',
      '  background: rgba(24, 28, 44, 0.80);',
      '  color: rgba(232, 238, 255, 0.90);',
      '  border: 1px solid rgba(164, 182, 255, 0.24);',
      '  box-shadow: 0 4px 16px rgba(0, 0, 0, 0.32), inset 0 1px 0 rgba(255, 255, 255, 0.10);',
      '  -webkit-backdrop-filter: blur(14px) saturate(145%);',
      '  backdrop-filter: blur(14px) saturate(145%);',
      '  transition: transform 110ms cubic-bezier(0.22, 1, 0.36, 1), background-color 180ms ease, border-color 180ms ease, color 180ms ease, box-shadow 200ms ease;',
      '}',
      '#' + MCP_CHIP_ID + '[data-visible="1"] {',
      '  display: inline-flex !important;',
      '}',
      '#' + MCP_CHIP_ID + ':active {',
      '  transform: scale(0.88) !important;',
      '}',
      '#' + MCP_CHIP_ID + ' svg {',
      '  width: 19px;',
      '  height: 19px;',
      '  flex-shrink: 0;',
      '}',
      '#' + MCP_CHIP_ID + '[data-mounted="1"] {',
      '  background: rgba(16, 62, 42, 0.88);',
      '  border-color: rgba(52, 211, 153, 0.68);',
      '  color: #34D399;',
      '  box-shadow: 0 0 16px rgba(52, 211, 153, 0.32), 0 4px 12px rgba(0, 0, 0, 0.32);',
      '}',
      'html[data-gemini-ios-theme="light"] #' + MCP_CHIP_ID + ' {',
      '  background: rgba(255, 255, 255, 0.86);',
      '  color: rgba(44, 62, 114, 0.86);',
      '  border: 1px solid rgba(72, 104, 214, 0.20);',
      '  box-shadow: 0 3px 12px rgba(68, 92, 180, 0.12), inset 0 1px 0 rgba(255, 255, 255, 0.95);',
      '}',
      'html[data-gemini-ios-theme="light"] #' + MCP_CHIP_ID + '[data-mounted="1"] {',
      '  background: rgba(232, 252, 242, 0.95);',
      '  border-color: rgba(16, 185, 129, 0.56);',
      '  color: #059669;',
      '  box-shadow: 0 0 12px rgba(16, 185, 129, 0.20), 0 3px 10px rgba(16, 185, 129, 0.12);',
      '}',
      'html[data-gemini-ios-scrolling="1"] #' + MCP_CHIP_ID + ',',
      'html[data-gemini-ios-powersaver="1"] #' + MCP_CHIP_ID + ' {',
      '  -webkit-backdrop-filter: none !important;',
      '  backdrop-filter: none !important;',
      '}',

      /* Equidistant keyframes with cosine-eased values for smooth ~16.5fps stepping */
      '@keyframes geminiAuroraDriftA {',
      '  0%, 100% { transform: translate3d(-4%, 2px, 0) scale(1.0, 0.96); opacity: 0.84; }',
      '  12.5%, 87.5% { transform: translate3d(-2.39%, -0.34px, 0) scale(1.015, 0.983); opacity: 0.863; }',
      '  25%, 75% { transform: translate3d(1.5%, -6px, 0) scale(1.05, 1.04); opacity: 0.92; }',
      '  37.5%, 62.5% { transform: translate3d(5.39%, -11.66px, 0) scale(1.085, 1.097); opacity: 0.977; }',
      '  50% { transform: translate3d(7%, -14px, 0) scale(1.10, 1.12); opacity: 1; }',
      '}',
      '@keyframes geminiAuroraDriftB {',
      '  0%, 100% { transform: translate3d(5%, -4px, 0) scale(1.04, 1.0); opacity: 0.78; }',
      '  12.5%, 87.5% { transform: translate3d(3.39%, -5.76px, 0) scale(1.052, 1.021); opacity: 0.812; }',
      '  25%, 75% { transform: translate3d(-0.5%, -10px, 0) scale(1.08, 1.07); opacity: 0.89; }',
      '  37.5%, 62.5% { transform: translate3d(-4.39%, -14.24px, 0) scale(1.108, 1.119); opacity: 0.968; }',
      '  50% { transform: translate3d(-6%, -16px, 0) scale(1.12, 1.14); opacity: 1; }',
      '}',
      '@keyframes geminiFocusBloom {',
      '  0%, 100% { transform: translate3d(0, 0, 0) scale(1.0); opacity: 0.88; }',
      '  16.67%, 83.33% { transform: translate3d(0, -2.5px, 0) scale(1.015, 1.025); opacity: 0.91; }',
      '  33.33%, 66.67% { transform: translate3d(0, -7.5px, 0) scale(1.045, 1.075); opacity: 0.97; }',
      '  50% { transform: translate3d(0, -10px, 0) scale(1.06, 1.10); opacity: 1; }',
      '}',
      '@keyframes geminiFadeUp {',
      '  from { opacity: 0; transform: translate3d(0, 8px, 0); }',
      '  to { opacity: 1; transform: translate3d(0, 0, 0); }',
      '}',
      '@keyframes geminiPopIn {',
      '  from { opacity: 0; transform: scale(0.95); }',
      '  to { opacity: 1; transform: scale(1); }',
      '}'
    ].join('\n');
    (document.head || document.documentElement).appendChild(style);
  }

  // ── 6b. Click-to-Mount "@我的电脑" Minimal Pill + Background Event Watcher ──
  function findComposerEditor() {
    if (markedEditor && markedEditor.isConnected) return markedEditor;
    markedEditor = document.querySelector(
      'rich-textarea div[contenteditable="true"], div[contenteditable="true"][role="textbox"], textarea[aria-label*="Gemini"], textarea'
    );
    return markedEditor;
  }

  function isMcpAlreadyMounted(editor) {
    if (!editor) return false;
    var text = (editor.value !== undefined ? editor.value : editor.textContent) || '';
    if (text.indexOf('@' + MCP_CONNECTOR_NAME) !== -1) return true;
    // Detect rendered official mention element (which may omit leading "@") without false-matching prose.
    if (editor.tagName && editor.tagName.toLowerCase() !== 'textarea' && findExactMentionElement(editor)) {
      return true;
    }
    // Also check external mention chip elements inside the composer pill
    if (markedComposer && markedComposer.isConnected) {
      var cText = markedComposer.textContent || '';
      if (cText.indexOf('@' + MCP_CONNECTOR_NAME) !== -1) return true;
    }
    return false;
  }

  function isDrawerOrMenuOpen() {
    if (document.getElementById('at-mentions-v2-panel')) return true;
    if (hasOpenModal()) return true;
    var nav = (markedSidenav && markedSidenav.isConnected)
      ? markedSidenav
      : (markedSidenav = document.querySelector('bard-sidenav, side-navigation, mat-sidenav'));
    if (nav) {
      var r = nav.getBoundingClientRect();
      if (r.width > 120 && r.left >= -10 && r.left < window.innerWidth * 0.5) {
        var st = window.getComputedStyle(nav);
        if (st.display !== 'none' && st.visibility !== 'hidden') return true;
      }
    }
    if (!document.querySelector('.cdk-overlay-pane')) return false;
    var menus = document.querySelectorAll('.cdk-overlay-pane [role="menu"], .cdk-overlay-pane [role="listbox"]');
    for (var j = 0; j < menus.length; j++) {
      var m = menus[j];
      if (m && m.getBoundingClientRect().height > 20) return true;
    }
    return false;
  }

  function clearMcpPickTimers() {
    for (var i = 0; i < mcpPickTimers.length; i++) clearTimeout(mcpPickTimers[i]);
    mcpPickTimers = [];
  }

  /** Finds and clicks ONLY Gemini's official mention item for "我的电脑" inside #at-mentions-v2-panel or overlay menu. */
  function trySelectOfficialMcpMention() {
    var selectors = [
      '#at-mentions-v2-panel [id^="at-mentions-v2-item-"]',
      '#at-mentions-v2-panel [role="menuitem"]',
      '#at-mentions-v2-panel [role="option"]',
      '[role="listbox"] [role="option"]',
      '[role="menu"] [role="menuitem"]',
      '.cdk-overlay-pane [role="option"]',
      '.cdk-overlay-pane [role="menuitem"]'
    ].join(', ');
    var items = document.querySelectorAll(selectors);
    var exactMatch = null;
    var fallbackMatch = null;
    for (var i = 0; i < items.length; i++) {
      var el = items[i];
      if (!el || el.id === MCP_CHIP_ID) continue;
      if (el.closest('[role="dialog"], [role="alertdialog"], mat-dialog-container, mcp-permission, [data-test-id*="mcp"]')) continue;
      var rect = el.getBoundingClientRect();
      if (rect.width < 40 || rect.height < 18) continue;
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
      if (!txt || txt.length > 180) continue;
      // Strict safety redline: never touch permission/consent/send buttons
      if (/(允许|拒绝|始终|Allow|Deny|Always|Send|发送)/i.test(txt)) continue;
      var firstToken = txt.split(/\s+/)[0];
      if (txt === MCP_CONNECTOR_NAME || txt === '@' + MCP_CONNECTOR_NAME ||
          firstToken === MCP_CONNECTOR_NAME || firstToken === '@' + MCP_CONNECTOR_NAME) {
        exactMatch = el;
        break;
      }
      if (!fallbackMatch && txt.indexOf(MCP_CONNECTOR_NAME) !== -1) {
        fallbackMatch = el;
      }
    }
    var picked = exactMatch || fallbackMatch;
    if (picked) {
      try {
        picked.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true }));
      } catch (e) {}
      try {
        picked.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true }));
      } catch (e) {}
      try { picked.click(); } catch (e) {}
      setTimeout(syncMcpChip, 120);
      return true;
    }
    return false;
  }

  function insertTextIntoEditor(editor, text) {
    if (editor.tagName && editor.tagName.toLowerCase() === 'textarea') {
      try {
        var pos = editor.selectionStart || editor.value.length;
        editor.value = editor.value.slice(0, pos) + text + editor.value.slice(pos);
        editor.dispatchEvent(new Event('input', { bubbles: true }));
        return true;
      } catch (e) {
        return false;
      }
    }
    try {
      var sel = window.getSelection();
      var range = document.createRange();
      range.selectNodeContents(editor);
      range.collapse(false);
      sel.removeAllRanges();
      sel.addRange(range);
    } catch (e) {}
    try {
      if (document.execCommand('insertText', false, text)) return true;
    } catch (e) {}
    try {
      editor.appendChild(document.createTextNode(text));
      editor.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: text }));
      return true;
    } catch (e) {
      return false;
    }
  }

  function normalizeMentionText(s) {
    return (s || '').replace(/[\u200B-\u200D\uFEFF\u00A0]/g, ' ').replace(/\s+/g, ' ').trim();
  }

  function findExactMentionElement(editor) {
    var nodes = editor.querySelectorAll('*');
    var best = null;
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      if (!el || el === editor) continue;
      var norm = normalizeMentionText(el.textContent);
      if (norm === MCP_CONNECTOR_NAME || norm === '@' + MCP_CONNECTOR_NAME) {
        // Keep the outermost inline wrapper whose parent is editor or holds extra text
        var parentNorm = el.parentElement && el.parentElement !== editor
          ? normalizeMentionText(el.parentElement.textContent)
          : '';
        if (!best || (parentNorm !== norm && best.contains(el) === false)) {
          best = el;
          break;
        }
      }
    }
    return best;
  }

  function findMentionTextRange(editor) {
    try {
      var walker = document.createTreeWalker(editor, NodeFilter.SHOW_TEXT, null, false);
      var tn;
      while ((tn = walker.nextNode())) {
        var raw = tn.nodeValue || '';
        var m = raw.match(buildMcpInlineRegex(false));
        if (m && m.index !== undefined) {
          var r = document.createRange();
          r.setStart(tn, m.index);
          r.setEnd(tn, m.index + m[0].length);
          return r;
        }
      }
    } catch (e) {}
    return null;
  }

  function selectAndNotify(range) {
    try {
      var sel = window.getSelection();
      sel.removeAllRanges();
      sel.addRange(range);
      document.dispatchEvent(new Event('selectionchange'));
      return true;
    } catch (e) {
      return false;
    }
  }

  function unmountMcpConnector(editor) {
    clearMcpPickTimers();
    if (!editor) return;

    var wasFocused = document.activeElement === editor || editor.contains(document.activeElement);

    // 1. Plain textarea fallback
    if (editor.tagName && editor.tagName.toLowerCase() === 'textarea') {
      try {
        var v = editor.value || '';
        editor.value = v.replace(buildMcpTextareaRegex(), ' ').replace(/^\s+/, '');
        editor.dispatchEvent(new Event('input', { bubbles: true }));
      } catch (e) {}
      setTimeout(syncMcpChip, 60);
      return;
    }

    // 2. External mention chip with a dismiss button inside composer (outside editor)
    if (markedComposer && markedComposer.isConnected) {
      var extNodes = markedComposer.querySelectorAll('[role="button"], button, [data-test-id*="chip"], [class*="chip"]');
      for (var k = 0; k < extNodes.length; k++) {
        var en = extNodes[k];
        if (!en || en.id === MCP_CHIP_ID || editor.contains(en)) continue;
        var eTxt = normalizeMentionText(en.textContent);
        if (eTxt.indexOf(MCP_CONNECTOR_NAME) === -1 || eTxt.length > 40) continue;
        if (/(允许|拒绝|始终|Allow|Deny|Always|Send|发送)/i.test(eTxt)) continue;
        var closeBtn = en.querySelector('button[aria-label*="移除"], button[aria-label*="删除"], button[aria-label*="取消"], button[aria-label*="Remove"], button[aria-label*="Clear"], button');
        if (closeBtn && !/(允许|拒绝|Allow|Deny|Send|发送)/i.test(closeBtn.getAttribute('aria-label') || closeBtn.textContent || '')) {
          try { closeBtn.click(); } catch (e) {}
          setTimeout(syncMcpChip, 80);
          return;
        }
      }
    }

    // 3. Contenteditable / Lexical / Quill unmount:
    //    Focus + select mention + notify selectionchange, THEN wait 35ms so Lexical/Quill syncs
    //    its internal selection state before dispatching delete/beforeinput/Backspace!
    var rawFull = editor.textContent || '';
    var cleanedFull = normalizeMentionText(rawFull.replace(buildMcpInlineRegex(true), ' '));
    var isOnlyMention = !cleanedFull;

    function buildTargetRange() {
      if (isOnlyMention) {
        var allR = document.createRange();
        allR.selectNodeContents(editor);
        return allR;
      }
      var el = findExactMentionElement(editor);
      if (el) {
        var er = document.createRange();
        er.selectNode(el);
        var ns = el.nextSibling;
        if (ns && ns.nodeType === 3 && /^[\u00A0\u200B ]/.test(ns.nodeValue || '')) {
          try { er.setEnd(ns, 1); } catch (e) {}
        }
        return er;
      }
      return findMentionTextRange(editor);
    }

    function finishUnmountCleanup() {
      if (!wasFocused) {
        try { editor.blur(); } catch (e) {}
        composerFocused = false;
        syncAmbientClasses();
      }
      syncMcpChip();
      setTimeout(syncMcpChip, 100);
    }

    try { editor.focus(); } catch (e) {}
    var r1 = buildTargetRange();
    if (r1) selectAndNotify(r1);

    // Step A (+35ms): Let Lexical/Quill sync selection, then fire native delete + Backspace
    mcpPickTimers.push(setTimeout(function () {
      var r2 = buildTargetRange();
      if (r2) selectAndNotify(r2);

      // Try native execCommand delete on synced selection
      try { document.execCommand('delete', false, null); } catch (e) {}

      // If Lexical/Quill intercepted or ignored execCommand, fire beforeinput + keydown Backspace
      if (isMcpAlreadyMounted(editor)) {
        try {
          editor.dispatchEvent(new InputEvent('beforeinput', {
            bubbles: true,
            cancelable: true,
            inputType: 'deleteContentBackward'
          }));
        } catch (e) {}
      }
      if (isMcpAlreadyMounted(editor)) {
        try {
          editor.dispatchEvent(new KeyboardEvent('keydown', {
            key: 'Backspace',
            code: 'Backspace',
            keyCode: 8,
            which: 8,
            bubbles: true,
            cancelable: true
          }));
          editor.dispatchEvent(new KeyboardEvent('keyup', {
            key: 'Backspace',
            code: 'Backspace',
            keyCode: 8,
            which: 8,
            bubbles: true
          }));
        } catch (e) {}
      }

      // Step B (+70ms): Verify & fallback via selectAll + insertText (proven working on Gemini 2026!)
      mcpPickTimers.push(setTimeout(function () {
        if (isMcpAlreadyMounted(editor)) {
          try {
            var allR = document.createRange();
            allR.selectNodeContents(editor);
            selectAndNotify(allR);
            document.execCommand('selectAll', false, null);
          } catch (e) {}

          mcpPickTimers.push(setTimeout(function () {
            if (isOnlyMention) {
              try { document.execCommand('delete', false, null); } catch (e) {}
              if (isMcpAlreadyMounted(editor)) {
                try {
                  editor.dispatchEvent(new InputEvent('beforeinput', {
                    bubbles: true,
                    cancelable: true,
                    inputType: 'deleteByCut'
                  }));
                } catch (e) {}
              }
              if (isMcpAlreadyMounted(editor)) {
                try {
                  while (editor.firstChild) editor.removeChild(editor.firstChild);
                  editor.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'deleteContentBackward' }));
                } catch (e) {}
              }
            } else {
              try { document.execCommand('insertText', false, cleanedFull); } catch (e) {}
              if (isMcpAlreadyMounted(editor)) {
                var stale = findExactMentionElement(editor);
                if (stale && stale.parentNode) {
                  try {
                    stale.parentNode.removeChild(stale);
                    editor.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'deleteContentBackward' }));
                  } catch (e) {}
                }
              }
            }
            finishUnmountCleanup();
          }, 50));
        } else {
          finishUnmountCleanup();
        }
      }, 70));
    }, 50));
  }

  function mountMcpConnector() {
    wakeFromIdle();
    var editor = findComposerEditor();
    if (!editor) return;

    if (isMcpAlreadyMounted(editor)) {
      unmountMcpConnector(editor);
      return;
    }

    try { editor.focus(); } catch (e) {}
    var existing = (editor.value !== undefined ? editor.value : editor.textContent) || '';
    var prefix = existing.length > 0 && !/\s$/.test(existing) ? ' ' : '';

    // Step 1: Insert "@" alone first so Gemini 2026 reliably opens #at-mentions-v2-panel!
    insertTextIntoEditor(editor, prefix + '@');
    clearMcpPickTimers();

    // Step 2: Once panel opens (or after 120ms), try matching directly OR type connector name to filter and select!
    mcpPickTimers.push(setTimeout(function () {
      if (trySelectOfficialMcpMention()) {
        clearMcpPickTimers();
        return;
      }
      // Filter the open @-mentions panel by inserting the connector name
      insertTextIntoEditor(editor, MCP_CONNECTOR_NAME);
      syncMcpChip();
      var delays = [90, 200, 360, 560];
      for (var i = 0; i < delays.length; i++) {
        mcpPickTimers.push(setTimeout(function () {
          if (trySelectOfficialMcpMention()) {
            clearMcpPickTimers();
          }
        }, delays[i]));
      }
    }, 120));
  }

  function ensureMcpChip() {
    if (!document.body) return null;
    var chip = document.getElementById(MCP_CHIP_ID);
    if (chip) return chip;

    chip = document.createElement('button');
    chip.id = MCP_CHIP_ID;
    chip.type = 'button';
    chip.setAttribute('aria-label', '挂载 @' + MCP_CONNECTOR_NAME);

    // Pure SVG DOM (Trusted-Types CSP safe, zero innerHTML)
    var svgNS = 'http://www.w3.org/2000/svg';
    var svg = document.createElementNS(svgNS, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '2');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    var rect = document.createElementNS(svgNS, 'rect');
    rect.setAttribute('x', '3');
    rect.setAttribute('y', '4');
    rect.setAttribute('width', '18');
    rect.setAttribute('height', '12');
    rect.setAttribute('rx', '2');
    var line = document.createElementNS(svgNS, 'path');
    line.setAttribute('d', 'M2 20h20');
    svg.appendChild(rect);
    svg.appendChild(line);
    chip.appendChild(svg);

    chip.addEventListener('pointerdown', function (ev) {
      ev.stopPropagation();
    }, { passive: true });
    chip.addEventListener('click', function (ev) {
      ev.preventDefault();
      ev.stopPropagation();
      mountMcpConnector();
    });

    document.body.appendChild(chip);
    return chip;
  }

  var lastChipVis = '';
  var lastChipMounted = '';
  var lastChipLeft = '';
  var lastChipBottom = '';
  var lastChipLabel = '';

  function syncMcpChip(isChatArg, fromDomPass) {
    if (isScrolling) return;
    var chip = ensureMcpChip();
    if (!chip) return;
    if (!mcpChipEnabled || !markedComposer || !markedComposer.isConnected || isDrawerOrMenuOpen()) {
      if (lastChipVis !== '0') {
        lastChipVis = '0';
        chip.setAttribute('data-visible', '0');
      }
      return;
    }
    var isChat = isChatArg === undefined ? isConversationPage() : isChatArg;
    // Fast streaming guard applies ONLY to periodic MutationObserver DOM passes; explicit user clicks / resizes always sync immediately.
    if (fromDomPass === true && cachedIsGenerating && isChat && !composerFocused && lastChipVis === '1') {
      return;
    }
    var r = markedComposer.getBoundingClientRect();
    var vh = window.visualViewport ? window.visualViewport.height : window.innerHeight;
    if (r.width < 120 || r.height < 30 || r.top < 80 || r.top > vh) {
      if (lastChipVis !== '0') {
        lastChipVis = '0';
        chip.setAttribute('data-visible', '0');
      }
      return;
    }

    var leftPx = Math.max(14, Math.round(r.left) + 6);
    var bottomPx = Math.max(14, Math.round(window.innerHeight - r.top) + 14);
    // Align exact vertical center with the Home "对话 / 任务" switcher row (Home page only; cached).
    if (!isChat) {
      var switcher = (markedSwitcher && markedSwitcher.isConnected)
        ? markedSwitcher
        : (markedSwitcher = document.querySelector('[role="tablist"], [role="radiogroup"], mat-button-toggle-group'));
      if (switcher && !switcher.closest('bard-sidenav, side-navigation')) {
        var sr = switcher.getBoundingClientRect();
        if (sr.height >= 24 && sr.height <= 64 && sr.bottom <= r.top + 8 && sr.top >= r.top - 96) {
          var centerY = (sr.top + sr.bottom) / 2;
          bottomPx = Math.max(10, Math.round(window.innerHeight - (centerY + 19)));
        }
      }
    }
    var leftStr = leftPx + 'px';
    var bottomStr = bottomPx + 'px';
    if (lastChipLeft !== leftStr) {
      lastChipLeft = leftStr;
      chip.style.left = leftStr;
    }
    if (lastChipBottom !== bottomStr) {
      lastChipBottom = bottomStr;
      chip.style.bottom = bottomStr;
    }

    var mounted = isMcpAlreadyMounted(findComposerEditor());
    var mountedStr = mounted ? '1' : '0';
    var labelStr = mounted ? ('取消挂载 @' + MCP_CONNECTOR_NAME) : ('挂载 @' + MCP_CONNECTOR_NAME);
    if (lastChipMounted !== mountedStr) {
      lastChipMounted = mountedStr;
      chip.setAttribute('data-mounted', mountedStr);
    }
    if (lastChipLabel !== labelStr) {
      lastChipLabel = labelStr;
      chip.setAttribute('aria-label', labelStr);
    }
    if (lastChipVis !== '1') {
      lastChipVis = '1';
      chip.setAttribute('data-visible', '1');
    }
  }

  function isCurrentlyGenerating() {
    var stopBtn = document.querySelector(
      'button[aria-label*="停止"], button[aria-label*="Stop"], [data-test-id*="stop"]'
    );
    if (stopBtn) {
      var r = stopBtn.getBoundingClientRect();
      if (r.width > 10 && r.height > 10) return true;
    }
    return false;
  }

  function hasMcpApprovalPrompt() {
    var dialogs = document.querySelectorAll('[role="dialog"], [role="alertdialog"], mcp-permission, [data-test-id*="mcp"]');
    for (var i = 0; i < dialogs.length; i++) {
      var d = dialogs[i];
      if (!d || d.getBoundingClientRect().height < 20) continue;
      var t = d.textContent || '';
      if (/(允许|拒绝|Allow|Deny)/i.test(t) && (/(MCP|工具|连接器|tool|connector)/i.test(t) || t.indexOf(MCP_CONNECTOR_NAME) !== -1)) {
        return true;
      }
    }
    return false;
  }

  function stopBgWatcher() {
    if (bgWatchTimer) {
      clearInterval(bgWatchTimer);
      bgWatchTimer = 0;
    }
  }

  function startBgWatcher() {
    stopBgWatcher();
    var ticks = 0;
    bgWatchTimer = setInterval(function () {
      ticks++;
      if (appActive || ticks > 26) {
        stopBgWatcher();
        return;
      }
      var bridge = window.AndroidBridge;
      if (!bridge || typeof bridge.onBackgroundEvent !== 'function') {
        stopBgWatcher();
        return;
      }
      if (hasMcpApprovalPrompt()) {
        stopBgWatcher();
        try { bridge.onBackgroundEvent('mcp'); } catch (e) {}
        return;
      }
      if (!isCurrentlyGenerating()) {
        stopBgWatcher();
        try { bridge.onBackgroundEvent('done'); } catch (e) {}
      }
    }, 900);
  }

  function reportChatMeta(isChatArg) {
    var isChat = isChatArg === undefined ? isConversationPage() : isChatArg;
    if (!isChat) return;
    var title = (document.title || '').trim();
    var url = location.href || '';
    if (!title || /^(Google\s+Gemini|Gemini)$/i.test(title)) return;
    var key = url + '|' + title;
    if (key === lastReportedChatKey) return;
    lastReportedChatKey = key;
    var bridge = window.AndroidBridge;
    if (bridge && typeof bridge.onChatMeta === 'function') {
      try { bridge.onChatMeta(title, url); } catch (e) {}
    }
  }

  // ── 7. Lightweight Event-Driven Orchestration ────────────────────────────
  function checkRouteChange() {
    var cur = location.pathname || '';
    if (cur !== lastPath) {
      lastPath = cur;
      bannerScanCount = 0;
      clipScanCount = 0;
      resetFlattenBudget();
      markedComposer = null;
      markedDock = null;
      markedTopBtn = null;
      markedEditor = null;
      markedSwitcher = null;
      markedSidenav = null;
      return true;
    }
    return false;
  }

  function runDomPass(routeChanged) {
    try { injectStyle(); } catch (e) {}
    try { ensureAmbientLayer(); } catch (e) {}
    try { hidePlayBanner(); } catch (e) {}
    var isChat = false;
    try { isChat = isConversationPage(); } catch (e) {}
    try { cachedIsGenerating = isChat && isCurrentlyGenerating(); } catch (e) { cachedIsGenerating = false; }
    try { markLastTurn(isChat); } catch (e) {}
    try { fixFirstBubbleClip(isChat); } catch (e) {}
    if (routeChanged || lastReportedDark === null) {
      try { reportPageTheme(); } catch (e) {}
    }
    try { flattenHarshHomeBlueBg(isChat); } catch (e) {}
    try { tagComposerAndTopButtons(routeChanged); } catch (e) {}
    try { syncAmbientClasses(isChat); } catch (e) {}
    try { syncMcpChip(isChat, true); } catch (e) {}
    try { reportChatMeta(isChat); } catch (e) {}
  }

  var MIN_PASS_INTERVAL_MS = 350;
  var BOOT_PASS_INTERVAL_MS = 520;
  var STREAMING_PASS_INTERVAL_MS = 700;
  var bootStartedAt = Date.now();
  var domPassPending = false;
  var domPassDeferred = false;
  var lastPassAt = 0;
  var raf = window.requestAnimationFrame
    ? window.requestAnimationFrame.bind(window)
    : function (cb) { return setTimeout(cb, 16); };

  function scheduleDomPass(urgent) {
    if (isScrolling && !urgent) {
      domPassDeferred = true;
      return;
    }
    if (domPassPending) return;
    domPassPending = true;
    // Read rAF-cached streaming state to avoid forced synchronous layout inside MutationObserver callbacks.
    // During initial Angular hydration (before composer mounts), use a calmer interval so SPA boots uncontested.
    var isBooting = !markedComposer && (Date.now() - bootStartedAt < 2000);
    var interval = cachedIsGenerating ? STREAMING_PASS_INTERVAL_MS : (isBooting ? BOOT_PASS_INTERVAL_MS : MIN_PASS_INTERVAL_MS);
    var wait = urgent === true
      ? 0
      : Math.max(0, interval - (Date.now() - lastPassAt));
    setTimeout(function () {
      raf(function () {
        domPassPending = false;
        if (document.hidden || !appActive) return;
        if (isScrolling && !urgent) {
          domPassDeferred = true;
          return;
        }
        lastPassAt = Date.now();
        var changed = checkRouteChange();
        runDomPass(changed);
      });
    }, wait);
  }

  function startObserver() {
    var root = document.body || document.documentElement;
    if (!root || typeof MutationObserver === 'undefined') return;
    // Observe ONLY structural childList additions/removals — never attributes (avoids 100+ Hz layout thrash during streaming/animations!)
    var observer = new MutationObserver(function (mutations) {
      for (var i = 0; i < mutations.length; i++) {
        if (mutations[i].addedNodes && mutations[i].addedNodes.length > 0) {
          scheduleDomPass(false);
          return;
        }
      }
      if ((location.pathname || '') !== lastPath) {
        scheduleDomPass(true);
      }
    });
    observer.observe(root, { childList: true, subtree: true });
  }

  // Event listeners (all scroll/touch listeners passive for zero input latency!)
  document.addEventListener('focusin', function (ev) {
    wakeFromIdle();
    if (isComposerNode(ev && ev.target)) {
      composerFocused = true;
      syncAmbientClasses();
    }
  }, true);

  document.addEventListener('focusout', function (ev) {
    if (isComposerNode(ev && ev.target)) {
      setTimeout(function () {
        composerFocused = isComposerNode(document.activeElement);
        syncAmbientClasses();
        if (!composerFocused) wakeFromIdle();
      }, 80);
    }
  }, true);

  var lastViewportH = window.visualViewport ? window.visualViewport.height : window.innerHeight;
  if (window.visualViewport) {
    window.visualViewport.addEventListener('resize', function () {
      var h = window.visualViewport.height;
      if (h > lastViewportH + 120 && composerFocused) {
        composerFocused = false;
        try { if (document.activeElement && document.activeElement.blur) document.activeElement.blur(); } catch (e) {}
        syncAmbientClasses();
        wakeFromIdle();
      }
      lastViewportH = h;
      try { syncMcpChip(); } catch (e) {}
    });
  }

  document.addEventListener('pointerdown', wakeFromIdle, { passive: true, capture: true });
  document.addEventListener('touchstart', function () {
    touchActive = true;
    wakeFromIdle();
  }, { passive: true, capture: true });
  document.addEventListener('touchend', function () { touchActive = false; }, { passive: true, capture: true });
  document.addEventListener('touchcancel', function () { touchActive = false; }, { passive: true, capture: true });
  // Soft keyboards often send no usable keydown; typing still has to keep the glow awake.
  // Debounce syncMcpChip during rapid typing (except immediate O(1) hide if @-mentions panel opened).
  var mcpInputSyncTimer = 0;
  document.addEventListener('input', function () {
    wakeFromIdle();
    if (document.getElementById('at-mentions-v2-panel')) {
      try { syncMcpChip(); } catch (e) {}
      return;
    }
    if (!mcpInputSyncTimer) {
      mcpInputSyncTimer = setTimeout(function () {
        mcpInputSyncTimer = 0;
        try { syncMcpChip(); } catch (e) {}
      }, 95);
    }
  }, { passive: true, capture: true });
  document.addEventListener('keydown', function (ev) {
    wakeFromIdle();
    if (ev && (ev.key === 'Escape' || ev.key === 'Esc')) {
      try { unlockScroll(); } catch (e) {}
      scheduleDomPass(true);
    }
  }, true);

  document.addEventListener('scroll', onScrollEvent, { passive: true, capture: true });
  window.addEventListener('scroll', onScrollEvent, { passive: true });
  document.addEventListener('touchmove', markScrolling, { passive: true, capture: true });

  var clickTimerA = 0;
  var clickTimerB = 0;
  document.addEventListener('click', function () {
    wakeFromIdle();
    scheduleDomPass(false);
    clearTimeout(clickTimerA);
    clearTimeout(clickTimerB);
    clickTimerA = setTimeout(function () {
      clickTimerA = 0;
      raf(function () {
        try {
          if (document.querySelector('.cdk-overlay-pane')) fixOverlayPanes();
          unlockScroll();
        } catch (e) {}
      });
    }, 80);
    clickTimerB = setTimeout(function () {
      clickTimerB = 0;
      raf(function () {
        try {
          if (document.querySelector('.cdk-overlay-pane')) fixOverlayPanes();
          reportPageTheme();
        } catch (e) {}
      });
    }, 320);
  }, true);

  window.addEventListener('popstate', function () {
    wakeFromIdle();
    try { unlockScroll(); } catch (e) {}
    scheduleDomPass(true);
  });

  window.addEventListener('resize', function () {
    try { fixOverlayPanes(); } catch (e) {}
    scheduleDomPass(false);
  }, { passive: true });

  document.addEventListener('visibilitychange', function () {
    if (document.hidden) {
      clearTimeout(idleTimer);
      idleTimer = 0;
      idleDeadline = 0;
      syncAmbientClasses();
    } else {
      wakeFromIdle();
      try { reportPageTheme(); } catch (e) {}
      scheduleDomPass(true);
    }
  });

  if (reducedMotionQuery && typeof reducedMotionQuery.addEventListener === 'function') {
    reducedMotionQuery.addEventListener('change', function (e) {
      prefersReducedMotion = !!(e && e.matches);
      syncAmbientClasses();
    });
  }

  // Expose synchronous pre-reveal DOM pass for page_ready_watcher so the very first revealed frame
  // already has frosted composer, MCP chip, and OLED darkening applied (zero unstyled flash).
  window.__geminiRunDomPass = function () {
    try {
      lastPassAt = Date.now();
      runDomPass(true);
    } catch (e) {}
  };

  // Inject pure CSS immediately at DOCUMENT_START (zero JS reflow), deferring heavy DOM scans until body exists.
  try { injectStyle(); } catch (e) {}
  wakeFromIdle();
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', function () {
      lastPassAt = Date.now();
      runDomPass(true);
      startObserver();
    });
  } else {
    lastPassAt = Date.now();
    runDomPass(true);
    startObserver();
  }
})();
