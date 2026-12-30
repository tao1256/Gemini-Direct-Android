  // ── 7. Lightweight Event-Driven Orchestration ────────────────────────────
  function checkRouteChange() {
    var cur = location.pathname || '';
    if (cur !== lastPath) {
      lastPath = cur;
      routeEnteredAt = Date.now();
      bannerScanCount = 0;
      clipScanCount = 0;
      resetFlattenBudget();
      markedComposer = null;
      markedDock = null;
      markedTopBtn = null;
      markedEditor = null;
      markedSwitcher = null;
      markedSidenav = null;
      resetModuleCircuitsOnRouteChange();
      return true;
    }
    return false;
  }

  function runDomPass(routeChanged) {
    try { injectStyle(); } catch (e) {}
    try { ensureAmbientLayer(); } catch (e) {}
    safeModuleRun('hidePlayBanner', function () { hidePlayBanner(); });
    var isChat = false;
    try { isChat = isConversationPage(); } catch (e) {}
    try { cachedIsGenerating = isChat && isCurrentlyGenerating(); } catch (e) { cachedIsGenerating = false; }
    try { markLastTurn(isChat); } catch (e) {}
    try { fixFirstBubbleClip(isChat); } catch (e) {}
    if (routeChanged || lastReportedDark === null) {
      try { reportPageTheme(); } catch (e) {}
    }
    safeModuleRun('flattenHarshHomeBlueBg', function () { flattenHarshHomeBlueBg(isChat); });
    safeModuleRun('tagComposerAndTopButtons', function () { tagComposerAndTopButtons(routeChanged); });
    try { syncAmbientClasses(isChat); } catch (e) {}
    safeModuleRun('syncMcpChip', function () { syncMcpChip(isChat, true); });
    try { reportChatMeta(isChat); } catch (e) {}
    var didDeferredRestore = false;
    if (pendingProbeRestoreAfterDialog) {
      try {
        if (!hasBlockingDialog()) {
          var restoreMode = pendingProbeRestoreMode;
          var restoreTab = pendingProbeRestoreTab;
          pendingProbeRestoreAfterDialog = false;
          pendingProbeRestoreTab = null;
          var restoreTarget = null;
          try {
            var curTabs = findModeTabs();
            if (curTabs && curTabs.hasTaskMode) {
              restoreTarget = restoreMode === 'task' ? curTabs.taskTab : curTabs.chatTab;
            }
          } catch (eRestoreTabs) {}
          if (!restoreTarget) restoreTarget = restoreTab;
          if (restoreTarget && restoreTarget.isConnected && !isModeTabSelected(restoreTarget)) {
            try {
              safeClick(restoreTarget);
              didDeferredRestore = true;
            } catch (eRestoreClick) {}
          }
        }
      } catch (ePendingRestore) {}
    }
    if (pendingMenuCloseAfterDialog) {
      try {
        if (!hasBlockingDialog()) {
          pendingMenuCloseAfterDialog = false;
          closeOpenModelMenu();
        }
      } catch (ePendingMenu) {}
    }
    if (!didDeferredRestore) {
      safeModuleRun('syncPassiveModelState', function () { syncPassiveModelState(); });
    }
    safeModuleRun('maybeAutoAllowMcpCard', function () { maybeAutoAllowMcpCard(); });
  }

  var MIN_PASS_INTERVAL_MS = 350;
  var BOOT_PASS_INTERVAL_MS = 520;
  var STREAMING_PASS_INTERVAL_MS = 700;
  var bootStartedAt = Date.now();
  var domPassPending = false;
  var lastPassAt = 0;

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
      var modalWasOn = document.documentElement && document.documentElement.getAttribute('data-gemini-ios-modal') === '1';
      for (var i = 0; i < mutations.length; i++) {
        if (mutations[i].addedNodes && mutations[i].addedNodes.length > 0) {
          // Immediately sync modal/drawer state on the same frame when a dialog or backdrop mounts so ambient/blur never flickers 350ms later.
          for (var an = 0; an < mutations[i].addedNodes.length; an++) {
            var nd = mutations[i].addedNodes[an];
            if (nd && nd.nodeType === 1 && nd.matches &&
                (nd.matches('[role="dialog"], [role="alertdialog"], mat-dialog-container, [data-base-ui-backdrop], .cdk-overlay-backdrop') ||
                 (nd.querySelector && nd.querySelector('[role="dialog"], [role="alertdialog"], mat-dialog-container, [data-base-ui-backdrop]')))) {
              try { syncAmbientClasses(); } catch (em) {}
              break;
            }
          }
          scheduleDomPass(false);
          return;
        }
        if (modalWasOn && mutations[i].removedNodes && mutations[i].removedNodes.length > 0) {
          try { syncAmbientClasses(); } catch (er) {}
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

  function clearPendingMenuCloseAfterDialogOnTrustedInput(ev) {
    try {
      if (!ev || ev.isTrusted !== true) return;
      if (!pendingMenuCloseAfterDialog && !pendingProbeRestoreAfterDialog) return;
      if (hasBlockingDialog()) return;
      if (pendingMenuCloseAfterDialog) pendingMenuCloseAfterDialog = false;
      if (pendingProbeRestoreAfterDialog) {
        var tabEl = ev.target && ev.target.closest ? ev.target.closest('[role="tab"]') : null;
        if (tabEl) {
          var tabs = findModeTabs();
          if (tabs && (tabEl === tabs.chatTab || tabEl === tabs.taskTab)) {
            pendingProbeRestoreAfterDialog = false;
            pendingProbeRestoreTab = null;
          }
        }
      }
    } catch (e) {}
  }
  document.addEventListener('pointerdown', clearPendingMenuCloseAfterDialogOnTrustedInput, true);
  document.addEventListener('keydown', clearPendingMenuCloseAfterDialogOnTrustedInput, true);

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
      setTimeout(function () { try { syncAmbientClasses(); } catch (e2) {} }, 320);
    }
  }, true);

  document.addEventListener('scroll', onScrollEvent, { passive: true, capture: true });
  window.addEventListener('scroll', onScrollEvent, { passive: true });
  document.addEventListener('touchmove', markScrolling, { passive: true, capture: true });

  var clickTimerA = 0;
  var clickTimerB = 0;
  document.addEventListener('click', function (ev) {
    wakeFromIdle();
    scheduleDomPass(false);
    var isTrustedUserClick = !!(ev && ev.isTrusted);
    clearTimeout(clickTimerA);
    clearTimeout(clickTimerB);
    clickTimerA = setTimeout(function () {
      clickTimerA = 0;
      raf(function () {
        try {
          if (document.querySelector('.cdk-overlay-pane')) safeModuleRun('fixOverlayPanes', fixOverlayPanes);
          unlockScroll();
          syncAmbientClasses();
        } catch (e) {}
      });
    }, 80);
    clickTimerB = setTimeout(function () {
      clickTimerB = 0;
      raf(function () {
        try {
          if (document.querySelector('.cdk-overlay-pane')) safeModuleRun('fixOverlayPanes', fixOverlayPanes);
          reportPageTheme();
          syncAmbientClasses();
          syncPassiveModelState(isTrustedUserClick);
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
    safeModuleRun('fixOverlayPanes', fixOverlayPanes);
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
