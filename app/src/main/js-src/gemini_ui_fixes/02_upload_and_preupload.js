  // Module-top shared helpers (MF-06: hoisted from implPrefillPrompt while keeping 5 attachment helpers' thresholds separate)
  function getComposerDockScope() {
    var area = document.querySelector(DOM_REG.COMPOSER_SCOPE);
    if (area && area.isConnected) return area;
    if (markedDock && markedDock.isConnected) return markedDock;
    if (markedComposer && markedComposer.isConnected) return markedComposer.parentElement || markedComposer;
    return document;
  }

  function countAttachmentMarkers() {
    var scope = getComposerDockScope();
    var seen = [];
    function addUnique(nodes) {
      for (var i = 0; i < nodes.length; i++) {
        var n = nodes[i];
        if (!n || isInsideHistory(n) || seen.indexOf(n) !== -1) continue;
        var r = n.getBoundingClientRect();
        if (r.width < 8 || r.height < 8) continue;
        seen.push(n);
      }
    }
    var scopedSel = DOM_REG.ATTACHMENT_PREVIEW_BASE + ', ' +
      DOM_REG.ATTACHMENT_REMOVE_BTN + ', ' +
      DOM_REG.ATTACHMENT_CANCEL_EXTRA + ', ' +
      DOM_REG.ATTACHMENT_CONTAINER_EXTRA + ', ' +
      'img[src*="googleusercontent"]';
    addUnique(scope.querySelectorAll(scopedSel));
    if (scope !== document) {
      // Also catch file-preview trays & blob thumbnails rendered as a sibling directly above input-area
      var globalChips = document.querySelectorAll(DOM_REG.ATTACHMENT_PREVIEW_BASE);
      addUnique(globalChips);
    }
    return seen.length;
  }

  function isUploadInProgress() {
    var sel = DOM_REG.PROGRESS_SPINNER;
    var bars = document.querySelectorAll(sel);
    for (var i = 0; i < bars.length; i++) {
      var b = bars[i];
      if (!b || isInsideHistory(b)) continue;
      var r = b.getBoundingClientRect();
      if (r.width > 4 && r.height > 4) return true;
    }
    return false;
  }

  function closeOpenAttachMenu() {
    if (typeof hasBlockingDialog === 'function' && hasBlockingDialog()) return;
    var menuSel = DOM_REG.OVERLAY_PANE + ' [role="menu"], ' + DOM_REG.OVERLAY_PANE + ' [role="menuitem"], [role="menu"] [role="menuitem"]';
    var panes = document.querySelectorAll(menuSel);
    if (!panes || !panes.length) return;
    try {
      var target = document.activeElement || document.body;
      target.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true }));
    } catch (e) {}
    setTimeout(function () {
      // MF-07: Re-verify hasBlockingDialog() inside 80ms delayed callback before touching backdrop!
      if (typeof hasBlockingDialog === 'function' && hasBlockingDialog()) return;
      if (document.querySelector(DOM_REG.BLOCKING_DIALOG)) return;
      var stillOpen = document.querySelectorAll(menuSel);
      if (!stillOpen || !stillOpen.length) return;
      var bd = document.querySelector('.cdk-overlay-backdrop.cdk-overlay-backdrop-showing, [data-base-ui-backdrop]');
      if (bd && !bd.closest(DOM_REG.BLOCKING_DIALOG)) {
        try { bd.click(); } catch (e2) {}
      }
    }, 80);
  }
  window.__geminiCloseOpenAttachMenu = closeOpenAttachMenu;
  window.__geminiCloseAttachMenu = closeOpenAttachMenu;

  /** Prefills a prompt (and optional staged file attachments) from Quick-Ask overlay; auto-sends ONLY when user explicitly submitted non-empty text AND attachment (if any) confirmed present. */
  function implPrefillPrompt(text, mountMcp, autoFocus, autoSend, hasAttach, hasInjectedFiles, preuploadedCount, targetModel, targetThinking, targetMode, expectedNewAttachCount) {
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
    var newAttachCount = (typeof expectedNewAttachCount === 'number' && expectedNewAttachCount > 0)
      ? expectedNewAttachCount
      : (wantsAttach ? 1 : 0);
    var wantModel = typeof targetModel === 'string' ? targetModel.trim() : '';
    var wantThinking = typeof targetThinking === 'string' ? targetThinking.trim() : '';
    var wantMode = (targetMode === 'chat' || targetMode === 'task') ? targetMode : '';
    if (!promptText && !wantsMcp && !wantsFocus && !wantsAttach && preuploaded <= 0) return;

    function findComposerSendButton() {
      var scope = (markedComposer && markedComposer.isConnected) ? markedComposer : document;
      var btns = scope.querySelectorAll('button, [role="button"]');
      var fallbackRight = null;
      var compRect = (markedComposer && markedComposer.isConnected) ? markedComposer.getBoundingClientRect() : null;
      for (var i = 0; i < btns.length; i++) {
        var b = btns[i];
        if (!b || b.id === MCP_CHIP_ID) continue;
        // Strict safety redline: never touch permission/consent dialogs
        if (b.closest(DOM_REG.DIALOG_EXCLUDE_MCP)) continue;
        if (b.disabled || b.getAttribute('aria-disabled') === 'true') continue;
        var r = b.getBoundingClientRect();
        if (r.width < 24 || r.height < 24) continue;
        var label = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('mattooltip') || '') + ' ' + (b.getAttribute('data-test-id') || '') + ' ' + (b.textContent || '')).trim();
        if (I18N_REG.NON_SEND_BTN.test(label)) continue;
        if (I18N_REG.SEND_HINT.test(label)) return b;
        if (compRect && r.right >= compRect.right - 72 && r.width <= 64 && r.height <= 64) {
          fallbackRight = b;
        }
      }
      return fallbackRight;
    }

    function scheduleAutoSend(editor, requireAttachmentReady, baselineMarkers, expectedTotalMarkers) {
      if (!wantsSend) return;
      var startedAt = Date.now();
      var APPEAR_TIMEOUT_MS = 20000;        // Max wait for attachment chip/spinner to appear at all
      var UPLOAD_TIMEOUT_MS = 10 * 60000;   // Up to 10 minutes for 100MB+ / multi-file uploads
      var TEXT_ONLY_TIMEOUT_MS = 3000;
      var stepMs = requireAttachmentReady ? 350 : 130;
      var initMs = requireAttachmentReady ? 650 : 180;
      var targetCount = wantsAttach
        ? Math.max(baselineMarkers + newAttachCount, expectedTotalMarkers || 0)
        : ((typeof expectedTotalMarkers === 'number' && expectedTotalMarkers > 0) ? expectedTotalMarkers : 1);
      var sawAttachment = false;
      var missingAfterSeenAt = 0;
      var sendClicked = false;

      function trySend() {
        // Abort cleanly if already sent, a newer quick-ask started, or user navigated to another chat
        if (sendClicked || myRunToken !== prefillRunToken || (location.pathname || '') !== startPath) return;
        var elapsed = Date.now() - startedAt;

        if (requireAttachmentReady) {
          var curCount = countAttachmentMarkers();
          var attached = curCount >= targetCount;
          var uploading = isUploadInProgress();
          // MF-02: When waiting for newly attached files (wantsAttach), sawAny MUST only trigger
          // on curCount > baselineMarkers or an active upload spinner (never shorted by pre-existing baseline markers).
          var sawAny = wantsAttach
            ? (curCount > baselineMarkers || uploading)
            : (curCount > baselineMarkers || (preuploaded > 0 && curCount > 0) || uploading);
          if (sawAny || (!wantsAttach && attached)) {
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

          // Still uploading (spinner active) or not all expected attachments ready -> wait up to 10 minutes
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
      if (typeof hasBlockingDialog === 'function' && hasBlockingDialog()) {
        doneCb(false);
        return;
      }
      window.__geminiTriggerComposerAction('attach');
      var pickTries = 0;
      function clickUploadFilesItem() {
        if (isAborted()) return;
        if (typeof hasBlockingDialog === 'function' && hasBlockingDialog()) {
          doneCb(false);
          return;
        }
        pickTries++;
        var items = document.querySelectorAll(DOM_REG.MENU_ITEM);
        var chosen = null;
        for (var i = 0; i < items.length; i++) {
          var el = items[i];
          if (isLocalFileUploadMenuItem(el)) {
            chosen = el;
            break;
          }
        }
        if (chosen) {
          var tapAttempts = 0;
          function fireNativeOrClick() {
            if (isAborted()) return;
            if (typeof hasBlockingDialog === 'function' && hasBlockingDialog()) {
              doneCb(false);
              return;
            }
            var cur = findVisibleUploadFilesMenuItem();
            if (!cur) {
              // Menu already closed (upload triggered)
              setTimeout(function () { doneCb(true); }, 450);
              return;
            }
            tapAttempts++;
            var tappedNatively = false;
            try {
              if (window.AndroidBridge && typeof window.AndroidBridge.onRequestNativeTapAt === 'function') {
                var rect = cur.getBoundingClientRect();
                if (rect && rect.width > 1 && rect.height > 1) {
                  var cx = rect.left + rect.width / 2;
                  var cy = rect.top + rect.height / 2;
                  if (isFinite(cx) && isFinite(cy) && cx > 0 && cy > 0) {
                    window.AndroidBridge.onRequestNativeTapAt(cx, cy);
                    tappedNatively = true;
                  }
                }
              }
            } catch (e) {}
            if (!tappedNatively) {
              try { cur.click(); } catch (e) {}
            }
            setTimeout(function () {
              if (isAborted()) return;
              // If menu is still open after first tap (e.g. IME animation shifted rect), re-measure & retry once
              if (tapAttempts < 2 && findVisibleUploadFilesMenuItem()) {
                fireNativeOrClick();
              } else {
                setTimeout(function () { doneCb(true); }, 450);
              }
            }, 320);
          }
          // Wait 180ms so Base UI popover open/translate animation fully settles before measuring rect
          setTimeout(fireNativeOrClick, 180);
          return;
        }
        if (pickTries < 12) {
          setTimeout(clickUploadFilesItem, 120);
        } else {
          // Auto-dismiss leftover '+' menu so it never obstructs MCP '@' panel or pollutes draft!
          closeOpenAttachMenu();
          setTimeout(function () { doneCb(false); }, 120);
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
          if (isInsideHistory(inp)) return false;
          if (inp.closest(DOM_REG.FILE_INPUT_EXCLUDE)) return false;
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
            doneCb(true);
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
              doneCb(true);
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
            doneCb(true);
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

    function runTextAndSend(requireAttachmentReady, baselineMarkers, expectedTotalMarkers) {
      if (isAborted()) return;
      var editor = findComposerEditor();
      if (!editor) return;

      if (wantsMcp && !isMcpAlreadyMounted(editor)) {
        // MF-08: Strictly serialize after mountMcpConnector(onDone, isAborted) to eliminate concurrent write races.
        mountMcpConnector(function (mounted) {
          if (isAborted()) return;
          var ed2 = findComposerEditor();
          if (!ed2) return;
          if (!mounted) {
            try {
              if (window.AndroidBridge && typeof window.AndroidBridge.onMcpMountDegraded === 'function') {
                window.AndroidBridge.onMcpMountDegraded();
              }
            } catch (e) {}
            // Abort auto-send so we never fire a broken prompt without MCP; keep promptText ready if empty draft.
            if (promptText) {
              try { ed2.focus(); } catch (e2) {}
              var curFail = (ed2.value !== undefined ? ed2.value : ed2.textContent) || '';
              if (curFail.indexOf(promptText) === -1) {
                var sepFail = curFail.length > 0 && !/[\s\u00A0]$/.test(curFail) ? ' ' : '';
                insertTextIntoEditor(ed2, sepFail + promptText);
              }
            }
            syncMcpChip();
            return;
          }
          if (!promptText) {
            syncMcpChip();
            return;
          }
          setTimeout(function () {
            if (isAborted()) return;
            var ed3 = findComposerEditor();
            if (!ed3) return;
            try { ed3.focus(); } catch (e3) {}
            var cur = (ed3.value !== undefined ? ed3.value : ed3.textContent) || '';
            var sep = cur.length > 0 && !/[\s\u00A0]$/.test(cur) ? ' ' : '';
            insertTextIntoEditor(ed3, sep + promptText);
            syncMcpChip();
            scheduleAutoSend(ed3, requireAttachmentReady, baselineMarkers, expectedTotalMarkers);
          }, 180);
        }, isAborted);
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
      scheduleAutoSend(editor, requireAttachmentReady, baselineMarkers, expectedTotalMarkers);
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
      var expectedTotal = preuploaded + newAttachCount;
      if (wantsAttach) {
        var baseline = countAttachmentMarkers();
        triggerStagedUpload(editor, baseline, function (uploadTriggeredOk) {
          if (!uploadTriggeredOk) {
            try {
              if (window.AndroidBridge && typeof window.AndroidBridge.onOverlayUploadFailed === 'function') {
                window.AndroidBridge.onOverlayUploadFailed('menu_fallback_not_found');
              }
            } catch (e) {}
            return;
          }
          runTextAndSend(true, baseline, expectedTotal);
        });
      } else if (preuploaded > 0) {
        // Attachments were ALREADY pre-uploaded silently while the user typed in the widget!
        // Skip upload injection and go straight to text fill + auto-send (still waits for upload completion if mid-flight).
        runTextAndSend(true, 0, expectedTotal);
      } else {
        runTextAndSend(false, 0, 0);
      }
    }

    if ((wantMode || wantModel || wantThinking) && typeof window.__geminiSelectModelAndThinking === 'function') {
      if (typeof window.__geminiAbortModelProbe === 'function') {
        try { window.__geminiAbortModelProbe(); } catch (e) {}
      }
      window.__geminiSelectModelAndThinking(wantModel, wantThinking, 0, function () {
        if (!isAborted()) tryFill();
      }, wantMode);
    } else {
      if (typeof window.__geminiAbortModelProbe === 'function') {
        try { window.__geminiAbortModelProbe(); } catch (e) {}
      }
      tryFill();
    }
  }
  function guardedPrefillPrompt() {
    try {
      return implPrefillPrompt.apply(null, arguments);
    } catch (e) {}
  }
  window.__geminiPrefillPrompt = guardedPrefillPrompt;

  /**
   * Silently pre-uploads staged file(s) from `window.__webminiPreuploadBuffers[uploadToken]` into Gemini's composer
   * while the user is still typing in QuickAskOverlayActivity, reporting deterministic completion
   * via `window.AndroidBridge.onPreuploadResult(token, ok)`.
   */
  function implPreuploadFiles(uploadToken) {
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

    function countPreuploadMarkers() {
      var sel = DOM_REG.ATTACHMENT_PREVIEW_BASE + ', ' + DOM_REG.ATTACHMENT_REMOVE_BTN;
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
      var bars = document.querySelectorAll(DOM_REG.PROGRESS_SPINNER);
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
        if (inp.closest(DOM_REG.FILE_INPUT_EXCLUDE)) return false;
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
      var area = document.querySelector(DOM_REG.COMPOSER_SCOPE);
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
  }
  function guardedPreuploadFiles(uploadToken) {
    try {
      return implPreuploadFiles(uploadToken);
    } catch (e) {
      try {
        if (window.AndroidBridge && window.AndroidBridge.onPreuploadResult) {
          window.AndroidBridge.onPreuploadResult(uploadToken, false);
        }
      } catch (e2) {}
    }
  }
  window.__geminiPreuploadFiles = guardedPreuploadFiles;

  /**
   * Cancels / removes a previously pre-uploaded attachment from Gemini's composer when the user
   * taps to edit or delete it in QuickAskOverlayActivity, confirming removal via
   * `window.AndroidBridge.onPreuploadRemoved(removeToken, ok)`.
   */
  function implRemovePreuploadedFile(removeToken, fileName, clearAll) {
    function notify(ok) {
      try {
        if (window.AndroidBridge && window.AndroidBridge.onPreuploadRemoved) {
          window.AndroidBridge.onPreuploadRemoved(removeToken, !!ok);
        }
      } catch (e) {}
    }

    function findRemoveButtons() {
      var sel = DOM_REG.ATTACHMENT_REMOVE_BTN;
      var nodes = document.querySelectorAll(sel);
      var out = [];
      for (var i = 0; i < nodes.length; i++) {
        var b = nodes[i];
        if (!b || b.id === MCP_CHIP_ID || isInsideHistory(b)) continue;
        if (b.closest(DOM_REG.DIALOG_EXCLUDE)) continue;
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
      var sel = DOM_REG.ATTACHMENT_PREVIEW_BASE + ', ' + DOM_REG.PROGRESS_SPINNER;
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
  }
  function guardedRemovePreuploadedFile(removeToken, fileName, clearAll) {
    try {
      return implRemovePreuploadedFile(removeToken, fileName, clearAll);
    } catch (e) {
      try {
        if (window.AndroidBridge && window.AndroidBridge.onPreuploadRemoved) {
          window.AndroidBridge.onPreuploadRemoved(removeToken, false);
        }
      } catch (e2) {}
    }
  }
  window.__geminiRemovePreuploadedFile = guardedRemovePreuploadedFile;

  /**
   * Track A offscreen streaming chooser helper (pure ES5):
   * Finds a visible "Upload files" menu item (opening the composer "+" menu if needed)
   * and returns its viewport center coordinates `"x,y"` for native synthetic MotionEvent,
   * or `"fallback"` so Kotlin deterministically routes to Track B instant handoff.
   */
  function findVisibleUploadFilesMenuItem() {
    var items = document.querySelectorAll(DOM_REG.MENU_ITEM);
    for (var i = 0; i < items.length; i++) {
      var el = items[i];
      if (!el || el.disabled || el.getAttribute('aria-disabled') === 'true') continue;
      var r = el.getBoundingClientRect();
      if (r.width < 12 || r.height < 12) continue;
      if (typeof isLocalFileUploadMenuItem === 'function' && isLocalFileUploadMenuItem(el)) {
        return el;
      }
    }
    return null;
  }

  function queryVisibleUploadFilesCoords() {
    if (typeof hasBlockingDialog === 'function' && hasBlockingDialog()) return 'fallback';
    var item = findVisibleUploadFilesMenuItem();
    if (!item) return 'fallback';
    var rect = item.getBoundingClientRect();
    if (!rect || rect.width < 8 || rect.height < 8) return 'fallback';
    var cx = Math.round(rect.left + rect.width / 2);
    var cy = Math.round(rect.top + rect.height / 2);
    return cx + ',' + cy;
  }

  function implPrepareChooserTrigger(uploadKey) {
    if (typeof hasBlockingDialog === 'function' && hasBlockingDialog()) return 'fallback';
    var already = queryVisibleUploadFilesCoords();
    if (already !== 'fallback') return already;
    // SF-01: Click "+" to open Angular Material CDK Overlay menu, then return 'opening'
    // so Kotlin waits ~240ms before polling __geminiQueryChooserTriggerCoords() (avoids sync DOM race).
    var scope = getComposerDockScope();
    var btns = scope.querySelectorAll('button, [role="button"]');
    var plusBtn = null;
    for (var i = 0; i < btns.length; i++) {
      var b = btns[i];
      if (!b || b.id === MCP_CHIP_ID || b.disabled || b.getAttribute('aria-disabled') === 'true') continue;
      if (b.closest(DOM_REG.DIALOG_EXCLUDE_MCP)) continue;
      var br = b.getBoundingClientRect();
      if (br.width < 22 || br.height < 22 || br.width > 80) continue;
      var lbl = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('mattooltip') || '') + ' ' + (b.getAttribute('data-test-id') || '') + ' ' + (b.textContent || '')).trim();
      if (I18N_REG.NON_COMPOSER_ACTION.test(lbl)) continue;
      if (I18N_REG.ACTION_ATTACH.test(lbl)) { plusBtn = b; break; }
    }
    if (!plusBtn) return 'fallback';
    try { plusBtn.click(); } catch (e) { return 'fallback'; }
    var immediate = queryVisibleUploadFilesCoords();
    return immediate !== 'fallback' ? immediate : 'opening';
  }
  window.__geminiPrepareChooserTrigger = function (uploadKey) {
    try { return implPrepareChooserTrigger(uploadKey); } catch (e) { return 'fallback'; }
  };
  window.__geminiQueryChooserTriggerCoords = function () {
    try { return queryVisibleUploadFilesCoords(); } catch (e) { return 'fallback'; }
  };

  /**
   * Watches an offscreen Track A streaming file upload (up to 10 min) and reports completion
   * via `window.AndroidBridge.onPreuploadStreamDone(uploadKey, ok, detail)`.
   */
  function implWatchStreamPreupload(uploadKey, fileName) {
    function report(ok, detail) {
      try {
        if (window.AndroidBridge && typeof window.AndroidBridge.onPreuploadStreamDone === 'function') {
          window.AndroidBridge.onPreuploadStreamDone(uploadKey, !!ok, String(detail || ''));
        }
      } catch (e) {}
    }
    var baseline = countAttachmentMarkers();
    var startedAt = Date.now();
    var APPEAR_TIMEOUT_MS = 20000;
    var MAX_WATCH_MS = 10 * 60000;
    var sawAppearance = false;
    var settledTicks = 0;

    function poll() {
      var elapsed = Date.now() - startedAt;
      var markers = countAttachmentMarkers();
      var spinning = isUploadInProgress();
      if (markers > baseline || spinning) {
        sawAppearance = true;
      }
      if (sawAppearance && !spinning && markers > baseline) {
        settledTicks++;
        if (settledTicks >= 3) {
          report(true, 'attached');
          return;
        }
      } else {
        settledTicks = 0;
      }
      if (!sawAppearance && elapsed >= APPEAR_TIMEOUT_MS) {
        report(false, 'appear_timeout');
        return;
      }
      if (elapsed >= MAX_WATCH_MS) {
        report(false, 'stream_timeout');
        return;
      }
      setTimeout(poll, 250);
    }
    setTimeout(poll, 250);
  }
  window.__geminiWatchStreamPreupload = function (uploadKey, fileName) {
    try { implWatchStreamPreupload(uploadKey, fileName); } catch (e) {
      try {
        if (window.AndroidBridge && typeof window.AndroidBridge.onPreuploadStreamDone === 'function') {
          window.AndroidBridge.onPreuploadStreamDone(uploadKey, false, 'js_error');
        }
      } catch (e2) {}
    }
  };

  /** Triggers Gemini's official composer "+" (attach) or "🎤" (voice) button from the Home-Screen Widget. */
  function implTriggerComposerAction(action) {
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
        if (b.closest(DOM_REG.DIALOG_EXCLUDE_MCP)) continue;
        if (b.disabled || b.getAttribute('aria-disabled') === 'true') continue;
        var r = b.getBoundingClientRect();
        if (r.width < 22 || r.height < 22 || r.width > 80) continue;
        var label = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('mattooltip') || '') + ' ' + (b.getAttribute('data-test-id') || '') + ' ' + (b.textContent || '')).trim();
        if (I18N_REG.NON_COMPOSER_ACTION.test(label)) continue;

        if (action === 'attach') {
          if (I18N_REG.ACTION_ATTACH.test(label)) {
            matched = b;
            break;
          }
          if (compRect && r.left <= compRect.left + 84 && !fallbackLeft) {
            fallbackLeft = b;
          }
        } else if (action === 'voice') {
          if (I18N_REG.ACTION_VOICE.test(label)) {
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
  }
  function guardedTriggerComposerAction(action) {
    try {
      return implTriggerComposerAction(action);
    } catch (e) {}
  }
  window.__geminiTriggerComposerAction = guardedTriggerComposerAction;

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
