/* AUTO-GENERATED FILE — DO NOT EDIT DIRECTLY!
 * Source modules: app/src/main/js-src/gemini_ui_fixes/*.js
 * Rebuild with:   python3 scripts/build-js.py
 * Verify with:    python3 scripts/build-js.py --check
 */
(function () {
  'use strict';

// === MODULE: 01_registry_and_state.js ===
  // Only the top-level Gemini page. Never runs in iframes, popups, or sign-in/consent pages.
  if (window.top !== window) return;
  if (location.hostname !== 'gemini.google.com') return;
  if (window.__geminiUiFixesInstalled) return;
  window.__geminiUiFixesInstalled = true;

  // ── Semantic DOM selector registry (read-only by convention, ES5 only) ──
  var DOM_REG = {
    // 1. History messages & excluded containers
    HISTORY_EXCLUDE: 'user-query, model-response, .conversation-container, header, nav, mat-sidenav',
    CHAT_BUTTON_EXCLUDE: 'bard-sidenav, side-navigation, .cdk-overlay-pane, [role="dialog"], [role="alertdialog"], mat-dialog-container, dialog, [aria-label="对话"], [aria-label="Chat"], model-response, user-query, .conversation-container',

    // 2. Dialogs & backdrops (MF-06: two red lines, never mix!)
    // 2a. For hasBlockingDialog() only: NEVER add backdrops; MUST include dialog[open] and mcp-permission
    BLOCKING_DIALOG: '[role="dialog"], [role="alertdialog"], mat-dialog-container, dialog[open], mcp-permission',
    // 2b. For hasOpenModal() only
    MODAL_FAST_SELECTOR: '[role="dialog"], [role="alertdialog"], mat-dialog-container, dialog[open], [data-base-ui-backdrop], .cdk-overlay-backdrop-showing, .mat-drawer-backdrop.mat-drawer-shown',
    MODAL_DIALOG: '[role="dialog"], [role="alertdialog"], mat-dialog-container, dialog[open]',
    MODAL_BACKDROP: '[data-base-ui-backdrop], .cdk-overlay-backdrop-showing, .mat-drawer-backdrop.mat-drawer-shown',
    OVERLAY_PANE: '.cdk-overlay-pane',

    // 3. Conversation, composer & scroll containers
    CONVERSATION_MARKER: '[aria-label="你"], [aria-label="You"], user-query, model-response, .conversation-container',
    FIRST_BUBBLE: '[aria-label="你"], [aria-label="You"], user-query, .user-query-container, .conversation-container',
    CHAT_CONTAINER: '[aria-label="对话"], [aria-label="Chat"]',
    COMPOSER_SCOPE: 'input-area-v2, .input-area, [data-gemini-ios-dock="1"], [data-gemini-ios-composer="1"]',
    COMPOSER_SCOPE_NO_DOCK: 'input-area-v2, .input-area, [data-gemini-ios-composer="1"]',
    COMPOSER_EDITOR: 'rich-textarea div[contenteditable="true"], div[contenteditable="true"][role="textbox"], textarea[aria-label*="Gemini"], textarea',
    COMPOSER_NODE: 'rich-textarea, [data-gemini-ios-composer="1"], .input-area, input-area-v2, .text-input-field',
    COMPOSER_NODE_EDITABLE: 'div[contenteditable="true"], textarea',
    MAIN_SCROLL_CONTAINERS: [
      'infinite-scroller',
      '[data-test-id="chat-history-container"]',
      'main',
      'chat-window-content'
    ],

    // 4. Attachment detection (SF-02: semantic layers; never merge the 5 different thresholds)
    // 4a. Base preview nodes
    ATTACHMENT_PREVIEW_BASE: [
      'img[src^="blob:"]',
      'img[src^="data:"]',
      'file-preview',
      'file-preview-container',
      'uploader-file-preview',
      'uploader-file-preview-container',
      'xap-file-preview',
      '[data-test-id*="file-preview"]',
      '[data-test-id*="image-preview"]',
      '[class*="file-preview"]',
      '[class*="upload-preview"]'
    ].join(', '),
    // 4b. Container extra (only countAttachmentMarkers uses this)
    ATTACHMENT_CONTAINER_EXTRA: '[data-test-id*="attachment"]',
    // 4c. Remove buttons
    ATTACHMENT_REMOVE_BTN: [
      'button[aria-label*="移除"]',
      'button[aria-label*="删除"]',
      'button[aria-label*="Remove"]',
      'button[aria-label*="Delete"]',
      'button[aria-label*="取消上传"]',
      'button[aria-label*="Cancel upload"]'
    ].join(', '),
    ATTACHMENT_CANCEL_EXTRA: 'button[aria-label*="取消"]',
    // 4d. Upload progress indicators
    PROGRESS_SPINNER: '[role="progressbar"], mat-progress-spinner, mat-spinner, mat-progress-bar, [aria-busy="true"], [data-test-id*="uploading"], [data-test-id*="spinner"]',

    // 5. Generating & protected nodes (MF-07: 20/20 identical to original)
    STOP_GENERATING_BTN: 'button[aria-label*="停止"], button[aria-label*="Stop"], [data-test-id*="stop"]',
    PROTECTED_NODES: [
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
    ],

    // 6. Shared guard/dialog exclusion helpers
    DIALOG_EXCLUDE: '[role="dialog"], [role="alertdialog"], mat-dialog-container, mcp-permission',
    DIALOG_EXCLUDE_MCP: '[role="dialog"], [role="alertdialog"], mat-dialog-container, mcp-permission, [data-test-id*="mcp"]',
    FILE_INPUT_EXCLUDE: 'header, nav, #gb, [role="dialog"], [role="alertdialog"], mat-dialog-container',
    MENU_ITEM: '[role="menuitem"], .cdk-overlay-pane button, [role="menu"] button',
    // 7. Local file upload menu trigger test-ids
    UPLOAD_FILE_MENU_TEST_IDS: [
      'local-images-files-uploader-button',
      'upload-file-button',
      'upload-files-button',
      'file-upload-button'
    ]
  };

  var I18N_REG = {
    PROTECTED_TEXT: /(允许|拒绝|MCP|Allow|Deny|permission|mcp)/i,
    NON_SEND_BTN: /(允许|拒绝|Allow|Deny|停止|Stop|麦克风|语音|Mic|Voice|上传|添加|输入菜单|Upload|Add|Attach)/i,
    ACTION_ATTACH: /(上传|添加|文件|附件|图片|Upload|Add|Attach|file|plus)/i,
    ACTION_VOICE: /(麦克风|语音|录音|口述|Mic|Voice|Microphone|Dictate)/i,
    MCP_CLOSE_EXCLUDE: /(允许|拒绝|Allow|Deny|Send|发送)/i,
    MODEL_ICON_WORDS: /^(expand_more|expand_less|keyboard_arrow_down|keyboard_arrow_up|arrow_drop_down|arrow_back|chevron_right|chevron_left|check|auto_awesome|bolt|psychology|sparkles|neurology|code|workspace_premium|memory|speed|tune)$/i,
    MODEL_BADGE_WORDS: /^(新|New|Beta|Preview|实验|Experimental)$/i,
    KNOWN_MODEL_NAME: /^(自动|快速|思考|推理|极速|Auto|Fast|Thinking|Pro|Ultra|Flash|Helium|Neon|Carbon|Hydrogen|Deep\s*Research|Gemini\s*[\d.]+[\w\s.-]*)$/i,
    KNOWN_THINKING_NAME: /^(最小|极低|低|中|高|极高|Minimal|Low|Medium|High|Max)$/i,
    SEND_HINT: /(发送|提交|Send|Submit)/i,
    NON_COMPOSER_ACTION: /(允许|拒绝|Allow|Deny|发送|Send|停止|Stop)/i,
    MCP_MENTION_EXCLUDE: /(允许|拒绝|始终|Allow|Deny|Always|Send|发送)/i,
    UPLOAD_FILE_MENU_EXACT_LABELS: [
      '文件', '上传文件', '从设备上传', '从电脑上传', '本地文件',
      '檔案', '上傳檔案', '從裝置上傳', '從電腦上傳', '本機檔案',
      'files', 'file', 'upload files', 'upload file', 'upload from device', 'upload from computer'
    ],
    UPLOAD_FILE_MENU_EXCLUDE_KEYWORDS: [
      '相机', '拍照', '相册', '图片库', 'google 相册', '云端硬盘', '云盘', '导入代码', '代码库', '连接器', '生成图片', 'notebook',
      '相機', '相簿', 'google 相簿', '雲端硬碟', '匯入程式碼', '程式碼庫', '連接器',
      'camera', 'gallery', 'photos', 'google photos', 'drive', 'google drive', 'github', 'import code', 'repository', 'mcp', 'connector',
      '允许', '拒绝', 'allow', 'deny'
    ]
  };

  // Unique history-node predicate (replaces four duplicated copies).
  function isInsideHistory(el) {
    return !!(el && el.closest && el.closest(DOM_REG.HISTORY_EXCLUDE));
  }

  function isVisibleElement(el) {
    if (!el || !el.getBoundingClientRect) return false;
    try {
      var st = window.getComputedStyle(el);
      if (!st || st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
      var r = el.getBoundingClientRect();
      return r.width > 1 && r.height > 1;
    } catch (e) {
      return false;
    }
  }

  function isInsideBlockingDialog(el) {
    if (!el || !el.closest) return false;
    return !!(el.closest(DOM_REG.BLOCKING_DIALOG) || el.closest(DOM_REG.DIALOG_EXCLUDE_MCP));
  }

  // Strip <mat-icon> ligatures (e.g. "attach_file 文件" -> "文件") in pure ES5.
  function getSanitizedControlText(el) {
    if (!el) return '';
    try {
      var clone = el.cloneNode(true);
      var icons = clone.querySelectorAll('mat-icon, .mat-icon, .material-icons, .material-symbols-outlined, .google-symbols, svg, [aria-hidden="true"]');
      for (var i = 0; i < icons.length; i++) {
        if (icons[i] && icons[i].parentNode) {
          icons[i].parentNode.removeChild(icons[i]);
        }
      }
      var raw = (clone.textContent || clone.innerText || '');
      return raw.replace(/\s+/g, ' ').replace(/^\s+|\s+$/g, '');
    } catch (e) {
      return (el.textContent || '').replace(/\s+/g, ' ').replace(/^\s+|\s+$/g, '');
    }
  }

  function isExcludedUploadMenuLabel(normalizedLower) {
    if (!normalizedLower) return true;
    var list = I18N_REG.UPLOAD_FILE_MENU_EXCLUDE_KEYWORDS;
    for (var i = 0; i < list.length; i++) {
      if (normalizedLower.indexOf(list[i]) !== -1) return true;
    }
    if (typeof MCP_CONNECTOR_NAME === 'string' && MCP_CONNECTOR_NAME) {
      var mcpLower = MCP_CONNECTOR_NAME.replace(/^\s+|\s+$/g, '').toLowerCase();
      if (mcpLower && normalizedLower.indexOf(mcpLower) !== -1) return true;
    }
    return false;
  }

  function isLocalFileUploadMenuItem(el) {
    if (!el || !isVisibleElement(el)) return false;
    if (el.id === MCP_CHIP_ID) return false;
    if (isInsideHistory(el) || isInsideBlockingDialog(el)) return false;
    var inMenuContainer = !!(el.closest && (el.closest(DOM_REG.OVERLAY_PANE) || el.closest('[role="menu"]'))) ||
      el.getAttribute('role') === 'menuitem';
    if (!inMenuContainer) return false;

    var testId = (el.getAttribute('data-test-id') || '').toLowerCase();
    var aria = (el.getAttribute('aria-label') || '').replace(/\s+/g, ' ').replace(/^\s+|\s+$/g, '').toLowerCase();
    var cleanText = getSanitizedControlText(el).toLowerCase();

    if (cleanText.length > 90) return false;
    if (isExcludedUploadMenuLabel(cleanText) || (aria && isExcludedUploadMenuLabel(aria))) {
      return false;
    }
    for (var i = 0; i < DOM_REG.UPLOAD_FILE_MENU_TEST_IDS.length; i++) {
      if (testId === DOM_REG.UPLOAD_FILE_MENU_TEST_IDS[i]) return true;
    }
    for (var j = 0; j < I18N_REG.UPLOAD_FILE_MENU_EXACT_LABELS.length; j++) {
      var lbl = I18N_REG.UPLOAD_FILE_MENU_EXACT_LABELS[j];
      if (cleanText === lbl || aria === lbl) return true;
    }
    if (cleanText.indexOf('上传文件') === 0 || cleanText.indexOf('上傳檔案') === 0 || cleanText.indexOf('upload file') === 0 ||
        aria.indexOf('上传文件') === 0 || aria.indexOf('上傳檔案') === 0 || aria.indexOf('upload file') === 0 ||
        aria.indexOf('files.') === 0 || aria.indexOf('files,') === 0 || aria.indexOf('files ') === 0) {
      return true;
    }
    return false;
  }

  // ── Minimal route-level self-healing circuit breaker (MF-08 + SF-07) ──
  var MODULE_HEALTH = {}; // { [key]: { fails: 0, pausedUntil: 0, lastErr: '' } }
  var moduleHealth = MODULE_HEALTH;
  var MODULE_TRIP_THRESHOLD = 5;
  var MODULE_COOLDOWN_MS = 60000;

  function safeModuleRun(key, fn, fallbackVal) {
    var st = MODULE_HEALTH[key];
    var now = Date.now();
    if (st && st.pausedUntil > now) return fallbackVal;
    try {
      var res = fn();
      if (st && (st.fails > 0 || st.pausedUntil > 0)) {
        st.fails = 0;
        st.pausedUntil = 0;
      }
      return res;
    } catch (e) {
      if (!st) {
        st = { fails: 0, pausedUntil: 0, lastErr: '' };
        MODULE_HEALTH[key] = st;
      }
      st.fails += 1;
      st.lastErr = String((e && e.message) || e).slice(0, 120);
      if (st.fails >= MODULE_TRIP_THRESHOLD) {
        st.pausedUntil = now + MODULE_COOLDOWN_MS;
      }
      return fallbackVal;
    }
  }

  function runGuarded(name, fn, fallbackVal) {
    return safeModuleRun(name, fn, fallbackVal);
  }

  function resetModuleCircuitsOnRouteChange() {
    for (var k in MODULE_HEALTH) {
      if (Object.prototype.hasOwnProperty.call(MODULE_HEALTH, k)) {
        MODULE_HEALTH[k].fails = 0;
        MODULE_HEALTH[k].pausedUntil = 0;
        MODULE_HEALTH[k].lastErr = '';
      }
    }
  }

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
  var mcpAutoAllowEnabled = false;
  var lastMcpAutoAllowAt = 0;
  var lastMcpAutoScanAt = 0;
  var appActive = true;
  var isIdle = false;
  var isScrolling = false;
  var composerFocused = false;
  var lastReportedDark = null;
  var lastReportedChatKey = '';
  var lastReportedModelKey = '';
  var lastVerifiedThinking = '';
  var lastVerifiedThinkingModel = '';
  var lastVerifiedThinkingMode = '';
  var lastVerifiedThinkingAt = 0;
  var THINKING_CACHE_TTL_MS = 30000;
  var modelSwitchRunToken = 0;
  var modelSwitchInFlight = false;
  var modelCatalogProbing = false;
  var modelProbeRunToken = 0;
  var pendingMenuCloseAfterDialog = false;
  var pendingProbeRestoreAfterDialog = false;
  var pendingProbeRestoreMode = 'chat';
  var pendingProbeRestoreTab = null;
  var probeModeSwitched = false;
  var probeOrigTabRef = null;
  var probeOrigModeRef = 'chat';
  var bgWatchTimer = 0;
  var mcpPickTimers = [];
  var prefillRunToken = 0;

  var idleTimer = 0;
  var idleDeadline = 0;
  var scrollTimer = 0;
  var scrollDeadline = 0;
  var lastPath = location.pathname || '';
  var routeEnteredAt = Date.now();
  var flattenBudgetAt = Date.now();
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
  // Cross-module shared state (single declaration shared by all split modules).
  var touchActive = false;
  var flattenMissCount = 0;
  var flattenHitCount = 0;
  var lastChipLabel = '';
  var modalWatchTimer = 0;
  var domPassDeferred = false;
  var raf = window.requestAnimationFrame
    ? window.requestAnimationFrame.bind(window)
    : function (cb) { return setTimeout(cb, 16); };

  function resetFlattenBudget() {
    homeFlattenedPath = '';
    flattenMissCount = 0;
    flattenHitCount = 0;
    flattenBudgetAt = Date.now();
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

  window.__geminiSetMcpAutoAllow = function (enabled) {
    mcpAutoAllowEnabled = !!enabled;
    if (mcpAutoAllowEnabled) {
      try { maybeAutoAllowMcpCard(); } catch (e) {}
    }
  };

  window.__geminiSetMcpName = function (name) {
    var clean = typeof name === 'string'
      ? name.replace(/[\r\n\t\u0000-\u001F]/g, '').trim().replace(/^[@＠]+/, '').trim().slice(0, 32)
      : '';
    MCP_CONNECTOR_NAME = clean || '我的电脑';
    lastChipLabel = '';
    syncMcpChip();
  };
// === MODULE: 02_upload_and_preupload.js ===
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
// === MODULE: 03_theme_and_layout.js ===
  /* module-local aliases into DOM_REG / I18N_REG */
  var PROTECTED_SELECTORS = DOM_REG.PROTECTED_NODES;

  var PROTECTED_SELECTOR_STR = PROTECTED_SELECTORS.join(', ');
  var PROTECTED_TEXT = I18N_REG.PROTECTED_TEXT;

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
    if (/^\/(?:u\/\d+\/)?(?:app|gem\/[^/]+)\/[^/]+/i.test(p)) return true;
    if (document.querySelector(DOM_REG.CONVERSATION_MARKER)) return true;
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
    if (hasBlockingDialog()) return;
    var vw = window.innerWidth;
    if (!vw) return;
    var nodes = document.querySelectorAll(DOM_REG.OVERLAY_PANE + ', [role="menu"], .mat-mdc-menu-panel, mat-menu-panel');
    if (!nodes.length) return;
    var seen = [];
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      if (!el || el.nodeType !== 1 || el.getAttribute('aria-hidden') === 'true') continue;
      if (el.closest('bard-sidenav, side-navigation, mat-sidenav, [role="dialog"], [role="alertdialog"], mat-dialog-container, dialog')) continue;

      var box = el.closest('.cdk-overlay-pane') || el;
      if (seen.indexOf(box) !== -1) continue;
      seen.push(box);

      if (box.matches && box.matches('[role="dialog"], [role="alertdialog"], mat-dialog-container, dialog')) continue;
      if (box.querySelector('[role="dialog"], [role="alertdialog"], mat-dialog-container, dialog')) continue;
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
  var MAIN_SCROLL_CONTAINERS = DOM_REG.MAIN_SCROLL_CONTAINERS.concat([
    'html', 'body', '.main-content', '.conversation-container', 'chat-window'
  ]);

  var MODAL_FAST_SELECTOR = DOM_REG.MODAL_FAST_SELECTOR;

  function isSidenavOpen() {
    var nav = (markedSidenav && markedSidenav.isConnected)
      ? markedSidenav
      : (markedSidenav = document.querySelector('bard-sidenav, side-navigation, mat-sidenav'));
    if (!nav) return false;
    if (nav.closest && nav.closest('[hidden], [aria-hidden="true"], [inert]')) return false;
    var st = window.getComputedStyle(nav);
    if (!st || st.display === 'none' || st.visibility === 'hidden') return false;
    var op = parseFloat(st.opacity);
    if (!isNaN(op) && op < 0.05) return false;
    var r = nav.getBoundingClientRect();
    if (r.width <= 120 || r.left < -10 || r.left >= window.innerWidth * 0.5) return false;
    // On tablets/foldables (>=960px), permanent docked sidenav is NOT a modal overlay drawer.
    var hasDrawerBackdrop = !!document.querySelector('.mat-drawer-backdrop.mat-drawer-shown');
    return st.position === 'fixed' || hasDrawerBackdrop || window.innerWidth < 960;
  }

  function hasVisibleMenuInDom() {
    var menus = document.querySelectorAll('[role="menu"], [role="listbox"]');
    for (var i = 0; i < menus.length; i++) {
      var m = menus[i];
      if (!m || (m.closest && m.closest('[hidden], [aria-hidden="true"], [data-closed]'))) continue;
      var mr = m.getBoundingClientRect();
      if (mr.width >= 40 && mr.height >= 24) return true;
    }
    return false;
  }

  function isDarkDimmedBackdrop(el) {
    if (!el) return false;
    if (el.classList && el.classList.contains('cdk-overlay-transparent-backdrop')) return false;
    var st = window.getComputedStyle(el);
    if (!st || st.display === 'none' || st.visibility === 'hidden') return false;
    var op = parseFloat(st.opacity);
    if (!isNaN(op) && op < 0.05) return false;
    var bg = st.backgroundColor || '';
    var m = /rgba?\(\s*([\d.]+)[,\s]+([\d.]+)[,\s]+([\d.]+)(?:[,\s\/]+([\d.]+%?))?/.exec(bg);
    if (!m) return false;
    var a = m[4] === undefined ? 1 : (m[4].indexOf('%') >= 0 ? parseFloat(m[4]) / 100 : parseFloat(m[4]));
    return a >= 0.08;
  }

  function hasOpenModal() {
    // Fast O(1) negative path: 99% of passes have zero dialogs or backdrops in the DOM.
    if (!document.querySelector(MODAL_FAST_SELECTOR)) return false;
    var dialogs = document.querySelectorAll(DOM_REG.MODAL_DIALOG);
    for (var i = 0; i < dialogs.length; i++) {
      var d = dialogs[i];
      if (!d || (d.closest && d.closest('[hidden], [aria-hidden="true"], [data-closed]'))) continue;
      var style = window.getComputedStyle(d);
      if (style.display === 'none' || style.visibility === 'hidden') continue;
      var rect = d.getBoundingClientRect();
      if (rect.width > 0 && rect.height > 0) return true;
    }
    // Never treat automated model-switching backdrops or transparent dropdown menu backdrops as modal dialogs.
    if (document.documentElement && document.documentElement.getAttribute('data-gemini-model-switching') === '1') {
      return false;
    }
    var menuVisible = hasVisibleMenuInDom();
    var backdrops = document.querySelectorAll(DOM_REG.MODAL_BACKDROP);
    for (var j = 0; j < backdrops.length; j++) {
      var b = backdrops[j];
      if (!b || (b.closest && b.closest('[hidden], [aria-hidden="true"], [data-closed]'))) continue;
      var br = b.getBoundingClientRect();
      if (br.width <= 20 || br.height <= 20) continue;
      if (b.classList && b.classList.contains('mat-drawer-backdrop')) return true;
      if (isDarkDimmedBackdrop(b) && !menuVisible) return true;
    }
    return false;
  }

  function unlockScroll() {
    if (hasOpenModal() || isSidenavOpen()) return;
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
    var known = document.querySelector(DOM_REG.FIRST_BUBBLE);
    if (known) {
      var kr = known.getBoundingClientRect();
      if (kr.height > 10 && kr.bottom > 20) return known;
    }
    var chatBox = document.querySelector(DOM_REG.CHAT_CONTAINER);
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
    if (hasOpenModal()) return;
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
      if (flattenHitCount >= 2 || now - flattenBudgetAt > 2500) return;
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

  var CHAT_BUTTON_EXCLUDE = DOM_REG.CHAT_BUTTON_EXCLUDE;

  /**
   * Tags composer pill, bottom dock, and ONLY top-bar circular buttons.
   * Uses connection caching to avoid repeated full-page button layout scans while scrolling.
   */
  function isElementLayoutVisible(el) {
    if (!el || !el.isConnected) return false;
    if (el.closest && el.closest('[hidden], [inert], [aria-hidden="true"]')) return false;
    var cur = el;
    var depth = 0;
    while (cur && cur !== document.body && cur !== document.documentElement && depth < 5) {
      try {
        var cs = window.getComputedStyle(cur);
        if (cs && (cs.display === 'none' || cs.visibility === 'hidden' || cs.visibility === 'collapse')) return false;
      } catch (e) {}
      cur = cur.parentElement;
      depth++;
    }
    try {
      var r = el.getBoundingClientRect();
      return r.width >= 16 && r.height >= 12;
    } catch (e) {
      return false;
    }
  }

  function tagComposerAndTopButtons(forceRescan) {
    if (!forceRescan && isElementLayoutVisible(markedComposer) && markedDock && markedDock.isConnected && markedTopBtn && markedTopBtn.isConnected) {
      return;
    }

    var editorCandidates = document.querySelectorAll('rich-textarea, div[contenteditable="true"][role="textbox"]');
    var editor = null;
    for (var ei = 0; ei < editorCandidates.length; ei++) {
      if (isElementLayoutVisible(editorCandidates[ei])) {
        editor = editorCandidates[ei];
        break;
      }
    }
    if (!editor && editorCandidates.length > 0) editor = editorCandidates[0];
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
        el.closest(DOM_REG.COMPOSER_NODE) ||
        el.matches(DOM_REG.COMPOSER_NODE_EDITABLE)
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
    var modalOrDrawer = false;
    try { modalOrDrawer = hasOpenModal() || isSidenavOpen(); } catch (e) {}
    var paused = document.hidden || !appActive || isIdle || isScrolling || saver || modalOrDrawer;
    var shouldShow = ambientEnabled && !saver && !modalOrDrawer && (isHome || composerFocused);

    syncLegacyAmbientVisibility(shouldShow);

    setRootAttr('data-gemini-ios-ambient', ambientEnabled ? '1' : '0');
    setRootAttr('data-gemini-ios-powersaver', saver ? '1' : '0');
    setRootAttr('data-gemini-ios-theme', isDark ? 'dark' : 'light');
    setRootAttr('data-gemini-ios-home', isHome ? '1' : '0');
    setRootAttr('data-gemini-ios-focused', composerFocused ? '1' : '0');
    setRootAttr('data-gemini-ios-paused', paused ? '1' : '0');
    setRootAttr('data-gemini-ios-scrolling', isScrolling ? '1' : '0');
    setRootAttr('data-gemini-ios-modal', modalOrDrawer ? '1' : '0');

    // Bounded self-clearing watcher while a modal/sidenav is open so closing via swipe, Escape,
    // removedNodes, or CSS-only class hide ALWAYS restores data-gemini-ios-modal="0" (0 idle cost once closed).
    if (modalOrDrawer && !document.hidden && appActive) {
      if (!modalWatchTimer) {
        modalWatchTimer = setTimeout(function () {
          modalWatchTimer = 0;
          syncAmbientClasses();
        }, 350);
      }
    } else if (modalWatchTimer) {
      clearTimeout(modalWatchTimer);
      modalWatchTimer = 0;
    }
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
      moduleHealth: MODULE_HEALTH,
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
      '/* Keep automated model/thinking switching completely invisible and zero-animation */',
      'html[data-gemini-model-switching="1"] [role="menu"],',
      'html[data-gemini-model-switching="1"] [role="menu"] *,',
      'html[data-gemini-model-switching="1"] [data-base-ui-backdrop],',
      'html[data-gemini-model-switching="1"] .cdk-overlay-container,',
      'html[data-gemini-model-switching="1"] .cdk-overlay-backdrop,',
      'html[data-gemini-model-switching="1"] .cdk-overlay-pane:has(> [role="menu"]),',
      'html[data-gemini-model-switching="1"] [data-base-ui-positioner]:has(> [role="menu"]),',
      'html[data-gemini-model-switching="1"] div:not(#app-root):not([role="main"]):not([data-gemini-ios-dock="1"]):has(> [role="menu"]) {',
      '  opacity: 0.001 !important;',
      '  transition: none !important;',
      '  animation: none !important;',
      '  box-shadow: none !important;',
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
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="0"][data-gemini-ios-home="1"]:not([data-gemini-ios-modal="1"]) #' + AMBIENT_ID + ',',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-powersaver="0"][data-gemini-ios-focused="1"]:not([data-gemini-ios-modal="1"]) #' + AMBIENT_ID + ' {',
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

      /* ── Frosted Glass Composer strictly ABOVE ambient glow (yield z-index & blur whenever modal/sidenav is open!) ── */
      'html[data-gemini-ios-ambient="1"]:not([data-gemini-ios-modal="1"]) [data-gemini-ios-dock="1"] {',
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
      /* Whenever a modal dialog or sidenav drawer is open, yield composer z-index & backdrop-filter immediately */
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-theme="dark"][data-gemini-ios-modal="1"] [data-gemini-ios-composer="1"],',
      'html[data-gemini-ios-ambient="1"][data-gemini-ios-theme="light"][data-gemini-ios-modal="1"] [data-gemini-ios-composer="1"] {',
      '  z-index: auto !important;',
      '  -webkit-backdrop-filter: none !important;',
      '  backdrop-filter: none !important;',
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
      'html[data-gemini-ios-powersaver="1"] [data-gemini-ios-topbtn="1"],',
      'html[data-gemini-ios-modal="1"] [data-gemini-ios-topbtn="1"] {',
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
// === MODULE: 04_mcp_and_dialogs.js ===
  function findComposerEditor() {
    if (markedEditor && isElementLayoutVisible(markedEditor)) return markedEditor;
    var candidates = document.querySelectorAll(DOM_REG.COMPOSER_EDITOR);
    var picked = null;
    for (var i = 0; i < candidates.length; i++) {
      if (isElementLayoutVisible(candidates[i])) {
        picked = candidates[i];
        break;
      }
    }
    markedEditor = picked || (candidates.length > 0 ? candidates[0] : null);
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
    if (hasOpenModal() || isSidenavOpen()) return true;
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
      if (el.closest(DOM_REG.DIALOG_EXCLUDE_MCP)) continue;
      var rect = el.getBoundingClientRect();
      if (rect.width < 40 || rect.height < 18) continue;
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
      if (!txt || txt.length > 180) continue;
      // Strict safety redline: never touch permission/consent/send buttons
      if (I18N_REG.MCP_MENTION_EXCLUDE.test(txt)) continue;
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
        if (I18N_REG.MCP_MENTION_EXCLUDE.test(eTxt)) continue;
        var closeBtn = en.querySelector('button[aria-label*="移除"], button[aria-label*="删除"], button[aria-label*="取消"], button[aria-label*="Remove"], button[aria-label*="Clear"], button');
        if (closeBtn && !I18N_REG.MCP_CLOSE_EXCLUDE.test(closeBtn.getAttribute('aria-label') || closeBtn.textContent || '')) {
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

  function stripDegradedMcpTail(editor, beforeText, insertedSuffix) {
    if (!editor || !insertedSuffix) return;
    try {
      var curText = (editor.value !== undefined ? editor.value : (editor.innerText || editor.textContent)) || '';
      var beforeLen = typeof beforeText === 'string' ? beforeText.length : 0;
      if (curText.length <= beforeLen) return;
      var tail = curText.slice(beforeLen);
      var candidates = [insertedSuffix, insertedSuffix.replace(/^\s+/, ''), '@' + MCP_CONNECTOR_NAME, '@'];
      var matchedSuffix = null;
      for (var i = 0; i < candidates.length; i++) {
        var c = candidates[i];
        if (c && tail.length >= c.length && tail.slice(tail.length - c.length) === c) {
          matchedSuffix = c;
          break;
        }
      }
      if (!matchedSuffix) return;

      if (editor.value !== undefined) {
        editor.value = curText.slice(0, curText.length - matchedSuffix.length);
        editor.dispatchEvent(new Event('input', { bubbles: true }));
        return;
      }
      // Walk trailing text nodes in contenteditable and remove only matchedSuffix without clobbering prior draft.
      var remaining = matchedSuffix.length;
      var walker = document.createTreeWalker(editor, NodeFilter.SHOW_TEXT, null, false);
      var textNodes = [];
      var node = walker.nextNode();
      while (node) {
        textNodes.push(node);
        node = walker.nextNode();
      }
      for (var k = textNodes.length - 1; k >= 0 && remaining > 0; k--) {
        var tn = textNodes[k];
        var val = tn.nodeValue || '';
        if (!val.length) continue;
        if (val.length <= remaining) {
          remaining -= val.length;
          tn.nodeValue = '';
        } else {
          tn.nodeValue = val.slice(0, val.length - remaining);
          remaining = 0;
        }
      }
      editor.dispatchEvent(new Event('input', { bubbles: true }));
    } catch (e) {}
  }

  function mountMcpConnector(onDone, isAbortedFn) {
    wakeFromIdle();
    var hasCallback = typeof onDone === 'function';
    var finished = false;
    function finish(ok) {
      if (finished) return;
      finished = true;
      if (hasCallback) {
        try { onDone(!!ok); } catch (e) {}
      }
    }
    function aborted() {
      return typeof isAbortedFn === 'function' && !!isAbortedFn();
    }

    var editor = findComposerEditor();
    if (!editor) {
      finish(false);
      return;
    }

    if (isMcpAlreadyMounted(editor)) {
      if (hasCallback) {
        finish(true);
      } else {
        unmountMcpConnector(editor);
      }
      return;
    }

    if (typeof hasBlockingDialog === 'function' && hasBlockingDialog()) {
      finish(false);
      return;
    }

    function startMountFlow() {
      if (aborted()) {
        finish(false);
        return;
      }
      if (typeof hasBlockingDialog === 'function' && hasBlockingDialog()) {
        finish(false);
        return;
      }
      var ed = findComposerEditor();
      if (!ed) {
        finish(false);
        return;
      }
      try { ed.focus(); } catch (e) {}
      var beforeText = (ed.value !== undefined ? ed.value : (ed.innerText || ed.textContent)) || '';
      var prefix = beforeText.length > 0 && !/\s$/.test(beforeText) ? ' ' : '';

      // Step 1: Insert "@" alone first so Gemini 2026 reliably opens #at-mentions-v2-panel!
      insertTextIntoEditor(ed, prefix + '@');
      clearMcpPickTimers();

      // Step 2: Once panel opens (or after 120ms), try matching directly OR type connector name to filter and select!
      mcpPickTimers.push(setTimeout(function () {
        if (aborted()) {
          clearMcpPickTimers();
          finish(false);
          return;
        }
        if (typeof hasBlockingDialog === 'function' && hasBlockingDialog()) {
          clearMcpPickTimers();
          stripDegradedMcpTail(ed, beforeText, prefix + '@');
          finish(false);
          return;
        }
        if (trySelectOfficialMcpMention()) {
          clearMcpPickTimers();
          syncMcpChip();
          finish(true);
          return;
        }
        // Filter the open @-mentions panel by inserting the connector name
        insertTextIntoEditor(ed, MCP_CONNECTOR_NAME);
        syncMcpChip();
        var delays = [90, 200, 360, 560];
        for (var i = 0; i < delays.length; i++) {
          (function (idx) {
            mcpPickTimers.push(setTimeout(function () {
              if (finished || aborted()) {
                clearMcpPickTimers();
                finish(false);
                return;
              }
              if (typeof hasBlockingDialog === 'function' && hasBlockingDialog()) {
                clearMcpPickTimers();
                stripDegradedMcpTail(ed, beforeText, prefix + '@' + MCP_CONNECTOR_NAME);
                finish(false);
                return;
              }
              if (trySelectOfficialMcpMention()) {
                clearMcpPickTimers();
                syncMcpChip();
                finish(true);
                return;
              }
              if (idx === delays.length - 1) {
                clearMcpPickTimers();
                var mountedNow = isMcpAlreadyMounted(ed);
                if (!mountedNow) {
                  // MF-08: Strip ONLY the newly appended tail without wiping pre-existing draft!
                  stripDegradedMcpTail(ed, beforeText, prefix + '@' + MCP_CONNECTOR_NAME);
                }
                syncMcpChip();
                finish(mountedNow);
              }
            }, delays[idx]));
          })(i);
        }
      }, 120));
    }

    // MF-08: Clear any leftover open attach menu overlay before typing '@' so #at-mentions-v2-panel is not obstructed.
    var openMenu = document.querySelector(DOM_REG.OVERLAY_PANE + ' [role="menu"], ' + DOM_REG.OVERLAY_PANE + ' [role="menuitem"]');
    if (openMenu && typeof closeOpenAttachMenu === 'function') {
      closeOpenAttachMenu();
      clearMcpPickTimers();
      mcpPickTimers.push(setTimeout(startMountFlow, 120));
    } else {
      startMountFlow();
    }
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
    var stopBtn = document.querySelector(DOM_REG.STOP_GENERATING_BTN);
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

  var MCP_THIRD_PARTY_APP_NAMES = [
    'Gmail',
    'Google 云端硬盘',
    'Google Drive',
    'Google Keep',
    'Google Docs',
    'Google 文档',
    'Google 日历',
    'Google Calendar',
    'Google Workspace',
    'YouTube',
    'Google Maps',
    'Google 地图',
    'Google 航班',
    'Google 酒店',
    'NotebookLM',
    'Google Photos',
    'Google 相册',
    'Google Sheets',
    'Google 表格',
    'Google Slides',
    'Google 幻灯片',
    'Google 通讯录',
    'Google Contacts',
    'Google Tasks',
    'Google 任务',
    'Google 搜索',
    'Google Search',
    'Chrome',
    'GitHub',
    'Notion',
    'Slack',
    'Figma',
    'Linear',
    'WhatsApp',
    'Spotify'
  ];

  var MCP_GENERIC_FORBIDDEN_NAMES = [
    '允许', '拒绝', '确认', '取消', '工具', '文件', '电脑',
    'gemini', 'google', 'allow', 'deny', 'tool', 'file', 'mcp'
  ];

  function isGenericForbiddenMcpName(lowerTarget) {
    for (var i = 0; i < MCP_GENERIC_FORBIDDEN_NAMES.length; i++) {
      if (lowerTarget === MCP_GENERIC_FORBIDDEN_NAMES[i]) return true;
    }
    return false;
  }

  function normalizeMcpButtonText(el) {
    if (!el) return '';
    var txt = '';
    try {
      var blocks = collectCleanTextBlocks(el);
      if (blocks.length > 0) {
        var parts = [];
        for (var i = 0; i < blocks.length; i++) {
          if (blocks[i] && blocks[i].text) parts.push(blocks[i].text);
        }
        txt = parts.join(' ').replace(/\s+/g, ' ').trim();
      }
    } catch (e) {}
    if (!txt) {
      txt = String(el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
    }
    if (!txt && el.getAttribute) {
      txt = String(el.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim();
    }
    return txt;
  }

  function isMcpAlwaysAllowLabel(label) {
    return label === '始终允许' || /^always\s+allow$/i.test(label);
  }

  function isMcpAllowOnceLabel(label) {
    return label === '允许一次' || /^allow\s+once$/i.test(label);
  }

  function isMcpDenyLabel(label) {
    var t = String(label || '').replace(/[’‘]/g, "'").replace(/\s+/g, ' ').trim().toLowerCase();
    return t === '不允许' || t === '拒绝' || t === 'deny' || t === 'decline' ||
      t === "don't allow" || t === 'do not allow';
  }

  function isMcpButtonDisabled(btn) {
    if (!btn) return true;
    if (btn.disabled === true) return true;
    if (btn.hasAttribute && btn.hasAttribute('disabled')) return true;
    if (btn.getAttribute && btn.getAttribute('aria-disabled') === 'true') return true;
    return false;
  }

  function cardHasMcpDenyButton(card) {
    if (!card || !card.querySelectorAll) return false;
    var btns = card.querySelectorAll('button, [role="button"]');
    for (var i = 0; i < btns.length; i++) {
      var b = btns[i];
      if (!b || isMcpButtonDisabled(b)) continue;
      if (!isMcpDenyLabel(normalizeMcpButtonText(b))) continue;
      if (!isElementLayoutVisible(b)) continue;
      return true;
    }
    return false;
  }

  function isThirdPartyMcpOwner(headerBlocks, targetName) {
    var lowerTarget = String(targetName || '').toLowerCase();
    if (!lowerTarget || !headerBlocks || headerBlocks.length === 0) return false;
    var firstBlock = String((headerBlocks[0] && headerBlocks[0].text) || '').toLowerCase();
    var joined = '';
    for (var k = 0; k < headerBlocks.length; k++) {
      if (headerBlocks[k] && headerBlocks[k].text) {
        joined += (joined ? '\n' : '') + String(headerBlocks[k].text).toLowerCase();
      }
    }
    var targetIdx = joined.indexOf(lowerTarget);
    var beforeTarget = targetIdx >= 0 ? joined.slice(0, targetIdx) : joined;
    for (var i = 0; i < MCP_THIRD_PARTY_APP_NAMES.length; i++) {
      var appName = String(MCP_THIRD_PARTY_APP_NAMES[i] || '').toLowerCase();
      if (!appName) continue;
      if (lowerTarget === appName) return true;
      if (firstBlock.indexOf(appName) !== -1) return true;
      if (beforeTarget.indexOf(appName) !== -1) return true;
    }
    return false;
  }

  function headerBlocksMatchMcpOwner(headerBlocks, targetName) {
    var lowerTarget = String(targetName || '').toLowerCase();
    if (!lowerTarget || !headerBlocks || headerBlocks.length === 0) return false;
    for (var i = 0; i < headerBlocks.length; i++) {
      var raw = String((headerBlocks[i] && headerBlocks[i].text) || '').trim();
      if (!raw) continue;
      var cleaned = raw.replace(/^[@＠「『"'\[\(]+/, '').replace(/[」』"'\]\):：]+$/, '').replace(/\s+/g, ' ').trim().toLowerCase();
      if (cleaned === lowerTarget) return true;
    }
    var qText = String((headerBlocks[headerBlocks.length - 1] && headerBlocks[headerBlocks.length - 1].text) || '').replace(/\s+/g, ' ').trim();
    var esc = escapeRegex(targetName);
    var prefixRe = new RegExp('^[@＠「『"\'\\[\\(]?' + esc + '[」』"\'\\]\\)]?(?:\\s|$|[：:])', 'i');
    if (prefixRe.test(qText)) return true;
    var inlineRe = new RegExp('(?:要允许|允许\\s*Gemini|Allow\\s+Gemini)\\s*(?:使用|to\\s+use)?\\s*[@＠「『"\'\\[\\(]?' + esc + '(?:[」』"\'\\]\\)]|\\s|$|执行|访问|操作|to\\b)', 'i');
    return inlineRe.test(qText);
  }

  /**
   * Auto-confirms ONLY the permission card that belongs to the configured MCP connector name.
   * Disabled by default; enabled exclusively through window.__geminiSetMcpAutoAllow.
   * Returns true if a card was clicked in this pass, false otherwise.
   */
  function maybeAutoAllowMcpCard() {
    // Guardrail 1: opt-in switch, top-level Gemini host, and never race model probing/switching.
    if (!mcpAutoAllowEnabled) return false;
    if (location.hostname !== 'gemini.google.com') return false;
    if (modelSwitchInFlight || modelCatalogProbing) return false;

    // Guardrail 2: throttle scans (450ms) separately from post-click cooldown (600ms).
    var now = Date.now();
    if (now - lastMcpAutoScanAt < 450) return false;
    if (now - lastMcpAutoAllowAt < 600) return false;
    lastMcpAutoScanAt = now;

    // Guardrail 3: require a non-empty, non-generic configured connector name (>= 2 chars).
    var targetName = String(MCP_CONNECTOR_NAME || '').replace(/[@＠]/g, '').replace(/\s+/g, ' ').trim();
    var lowerTarget = targetName.toLowerCase();
    if (targetName.length < 2 || isGenericForbiddenMcpName(lowerTarget)) return false;
    for (var a = 0; a < MCP_THIRD_PARTY_APP_NAMES.length; a++) {
      if (lowerTarget === String(MCP_THIRD_PARTY_APP_NAMES[a] || '').toLowerCase()) return false;
    }

    var MCP_PROMPT_RE = /(要允许|允许\s*Gemini|Allow\s+Gemini|permission\s+to)/i;
    var STOP_BOUNDARY_SEL = 'body, html, main, chat-window, infinite-scroller, .conversation-container, user-query, model-response';
    var FORBIDDEN_CHILD_SEL = 'user-query, model-response, rich-textarea, [data-gemini-ios-composer="1"]';

    // Guardrail 4: filter buttons by cheap exact label FIRST, then check layout visibility to avoid reflows.
    var buttons = document.querySelectorAll('button, [role="button"]');
    for (var i = 0; i < buttons.length; i++) {
      var el = buttons[i];
      if (!el || isMcpButtonDisabled(el)) continue;
      if (el.getAttribute && el.getAttribute('data-gemini-mcp-auto-clicked') === '1') continue;
      if (el.closest && el.closest('header, nav, mat-sidenav, [role="menu"]')) continue;
      var label = normalizeMcpButtonText(el);
      var isAlways = isMcpAlwaysAllowLabel(label);
      var isOnce = isMcpAllowOnceLabel(label);
      if (!isAlways && !isOnce) continue;
      if (!isElementLayoutVisible(el)) continue;

      // Guardrail 5: walk up to the minimal complete permission card with strict boundary stops.
      var card = null;
      var cur = el.parentElement;
      for (var depth = 0; cur && depth < 8; depth++, cur = cur.parentElement) {
        if (!cur || cur.nodeType !== 1) break;
        if (cur.matches && cur.matches(STOP_BOUNDARY_SEL)) break;
        if (cur.closest && cur.closest('user-query')) break;
        if (cur.querySelector && cur.querySelector(FORBIDDEN_CHILD_SEL)) break;
        var rawCardText = cur.textContent || '';
        if (rawCardText.length > 1200) break;
        if (cur.querySelectorAll && cur.querySelectorAll('button, [role="button"]').length > 10) break;
        if (!cardHasMcpDenyButton(cur)) continue;
        var blocks = collectCleanTextBlocks(cur);
        var qIdx = -1;
        for (var bi = 0; bi < blocks.length; bi++) {
          if (blocks[bi] && blocks[bi].text && MCP_PROMPT_RE.test(blocks[bi].text)) {
            qIdx = bi;
            break;
          }
        }
        if (qIdx === -1) continue;
        var headerBlocks = blocks.slice(0, qIdx + 1);
        if (isThirdPartyMcpOwner(headerBlocks, targetName)) {
          card = null;
          break;
        }
        if (!headerBlocksMatchMcpOwner(headerBlocks, targetName)) continue;
        card = cur;
        break;
      }
      if (!card) continue;
      if (card.getAttribute && card.getAttribute('data-gemini-mcp-auto-card-clicked') === '1') continue;

      // Same-card priority: always prefer an enabled "Always allow" over "Allow once".
      var cardButtons = card.querySelectorAll('button, [role="button"]');
      var alwaysBtn = null;
      var onceBtn = null;
      for (var j = 0; j < cardButtons.length; j++) {
        var cb = cardButtons[j];
        if (!cb || isMcpButtonDisabled(cb)) continue;
        if (cb.getAttribute && cb.getAttribute('data-gemini-mcp-auto-clicked') === '1') continue;
        if (cb.closest && cb.closest('header, nav, mat-sidenav, [role="menu"]')) continue;
        var cLabel = normalizeMcpButtonText(cb);
        var cAlways = isMcpAlwaysAllowLabel(cLabel);
        var cOnce = isMcpAllowOnceLabel(cLabel);
        if (!cAlways && !cOnce) continue;
        if (!isElementLayoutVisible(cb)) continue;
        if (cAlways) {
          if (!alwaysBtn) alwaysBtn = cb;
        } else if (!onceBtn) {
          onceBtn = cb;
        }
      }
      var chosen = alwaysBtn || onceBtn;
      if (!chosen) continue;

      // Guardrail 6: single click per pass, tag both button and card to prevent double clicks.
      chosen.setAttribute('data-gemini-mcp-auto-clicked', '1');
      card.setAttribute('data-gemini-mcp-auto-card-clicked', '1');
      lastMcpAutoAllowAt = Date.now();
      try { chosen.click(); } catch (e) {}
      return true;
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
    var autoAllowGraceUntil = 0;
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
      if (mcpAutoAllowEnabled) {
        var autoClicked = false;
        try { autoClicked = maybeAutoAllowMcpCard() === true; } catch (e) {}
        if (autoClicked) {
          autoAllowGraceUntil = Date.now() + 1800;
          return;
        }
      }
      if (Date.now() < autoAllowGraceUntil) {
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

  // ── 6b. Dynamic Model & Thinking-Level Catalog Sync & Switching ──────────
// === MODULE: 05_model_catalog_and_switcher.js ===
  /* module-local aliases into I18N_REG */
  var MODEL_ICON_WORDS_RE = I18N_REG.MODEL_ICON_WORDS;
  var MODEL_BADGE_WORDS_RE = I18N_REG.MODEL_BADGE_WORDS;
  var KNOWN_MODEL_NAME_RE = I18N_REG.KNOWN_MODEL_NAME;
  var KNOWN_THINKING_NAME_RE = I18N_REG.KNOWN_THINKING_NAME;

  function normalizeModelLabel(s) {
    return String(s || '').replace(/[\r\n\t\u0000-\u001F]+/g, ' ').replace(/\s+/g, ' ').trim();
  }

  function sameModelLabel(a, b) {
    var na = normalizeModelLabel(a).toLowerCase();
    var nb = normalizeModelLabel(b).toLowerCase();
    return !!na && na === nb;
  }

  function findModelTriggerButton() {
    var btns = document.querySelectorAll('button, [role="button"]');
    var fallback = null;
    for (var i = 0; i < btns.length; i++) {
      var b = btns[i];
      if (!b || b.id === MCP_CHIP_ID) continue;
      if (b.closest('mat-sidenav, bard-sidenav, side-navigation, [role="dialog"], [role="alertdialog"], mat-dialog-container, mcp-permission, .cdk-overlay-pane')) continue;
      var r = b.getBoundingClientRect();
      if (r.width < 36 || r.height < 24 || r.top < 0 || r.top > 170) continue;
      var aria = normalizeModelLabel(b.getAttribute('aria-label') || '');
      if (/(已选模型|Selected model|选择模型|Choose.*model|Switch.*model)/i.test(aria)) {
        return b;
      }
      var txt = normalizeModelLabel(b.textContent || '');
      if (!fallback && /Gemini/i.test(txt) && !/(主菜单|Main menu|临时对话|Google\s*账号|Account)/i.test(aria + ' ' + txt)) {
        var stripped = txt.replace(/\bGemini\b/gi, '').replace(/\b(expand_more|keyboard_arrow_down|arrow_drop_down)\b/gi, '').trim();
        if (stripped.length >= 1 && stripped.length <= 28) fallback = b;
      }
    }
    return fallback;
  }

  function collectCleanTextBlocks(rootEl) {
    var blocks = [];
    if (!rootEl) return blocks;
    var skipSel = 'mat-icon, .material-icons, .material-symbols-outlined, .google-symbols, svg, [aria-hidden="true"]';
    function walk(node) {
      if (!node) return;
      if (node.nodeType === 3) {
        var t = normalizeModelLabel(node.nodeValue || '');
        if (!t || MODEL_ICON_WORDS_RE.test(t) || MODEL_BADGE_WORDS_RE.test(t)) return;
        blocks.push({ text: t, el: node.parentElement || rootEl });
        return;
      }
      if (node.nodeType !== 1) return;
      if (node.matches && node.matches(skipSel)) return;
      var children = node.childNodes;
      for (var c = 0; c < children.length; c++) {
        walk(children[c]);
      }
    }
    walk(rootEl);
    // Merge adjacent text fragments belonging to the same exact leaf element
    var merged = [];
    for (var i = 0; i < blocks.length; i++) {
      var cur = blocks[i];
      if (merged.length > 0 && merged[merged.length - 1].el === cur.el) {
        merged[merged.length - 1].text = normalizeModelLabel(merged[merged.length - 1].text + ' ' + cur.text);
      } else {
        merged.push(cur);
      }
    }
    return merged;
  }

  var maskOwnerProbe = false;
  var maskOwnerSelect = false;
  var maskProbeTimer = 0;
  var maskSelectTimer = 0;
  var maskReleaseTimer = 0;
  var maskReleaseToken = 0;

  function hasBlockingDialog() {
    try {
      if (hasMcpApprovalPrompt()) return true;
    } catch (e) {}
    var dlgs = document.querySelectorAll(DOM_REG.BLOCKING_DIALOG);
    for (var i = 0; i < dlgs.length; i++) {
      var d = dlgs[i];
      if (!d || !d.isConnected) continue;
      if (d.closest && d.closest('[hidden], [aria-hidden="true"], [data-closed], [inert]')) continue;
      var st = window.getComputedStyle(d);
      if (st && (st.display === 'none' || st.visibility === 'hidden')) continue;
      var r = d.getBoundingClientRect();
      if (r.width >= 40 && r.height >= 40) return true;
    }
    return false;
  }

  function clearThinkingCache() {
    lastVerifiedThinking = '';
    lastVerifiedThinkingModel = '';
    lastVerifiedThinkingMode = '';
    lastVerifiedThinkingAt = 0;
  }

  function setThinkingCache(mode, model, thinking) {
    lastVerifiedThinkingMode = mode || 'chat';
    lastVerifiedThinkingModel = model || '';
    lastVerifiedThinking = thinking || '';
    lastVerifiedThinkingAt = thinking ? Date.now() : 0;
  }

  function isThinkingCacheValid(mode, model, targetThinking) {
    if (!lastVerifiedThinking || !lastVerifiedThinkingAt) return false;
    if (Date.now() - lastVerifiedThinkingAt > THINKING_CACHE_TTL_MS) return false;
    if ((lastVerifiedThinkingMode || 'chat') !== (mode || 'chat')) return false;
    if (!sameModelLabel(lastVerifiedThinkingModel, model)) return false;
    return sameModelLabel(lastVerifiedThinking, targetThinking);
  }

  function setModelSwitchingVisualMask(owner, active, timeoutMs) {
    var root = document.documentElement;
    if (!root) return;
    var isProbe = owner === 'probe';
    if (active) {
      if (maskReleaseTimer) {
        clearTimeout(maskReleaseTimer);
        maskReleaseTimer = 0;
      }
      maskReleaseToken++;
      if (isProbe) {
        maskOwnerProbe = true;
        if (maskProbeTimer) { clearTimeout(maskProbeTimer); maskProbeTimer = 0; }
        maskProbeTimer = setTimeout(function () {
          maskProbeTimer = 0;
          setModelSwitchingVisualMask('probe', false);
        }, timeoutMs || 10500);
      } else {
        maskOwnerSelect = true;
        if (maskSelectTimer) { clearTimeout(maskSelectTimer); maskSelectTimer = 0; }
        maskSelectTimer = setTimeout(function () {
          maskSelectTimer = 0;
          setModelSwitchingVisualMask('select', false);
        }, timeoutMs || 6500);
      }
      root.setAttribute('data-gemini-model-switching', '1');
    } else {
      if (isProbe) {
        maskOwnerProbe = false;
        if (maskProbeTimer) { clearTimeout(maskProbeTimer); maskProbeTimer = 0; }
      } else {
        maskOwnerSelect = false;
        if (maskSelectTimer) { clearTimeout(maskSelectTimer); maskSelectTimer = 0; }
      }
      if (!maskOwnerProbe && !maskOwnerSelect) {
        if (maskReleaseTimer) { clearTimeout(maskReleaseTimer); maskReleaseTimer = 0; }
        var myRelease = ++maskReleaseToken;
        maskReleaseTimer = setTimeout(function () {
          maskReleaseTimer = 0;
          if (myRelease === maskReleaseToken && !maskOwnerProbe && !maskOwnerSelect) {
            root.removeAttribute('data-gemini-model-switching');
          }
        }, 80);
      }
    }
  }

  function splitModelAndThinkingSuffix(rawLabel) {
    var cleaned = normalizeModelLabel(rawLabel);
    if (!cleaned) return { model: '', thinking: '' };
    var m = cleaned.match(/^(.+?)\s+(最小|极低|低|中|高|极高|Minimal|Low|Medium|High)$/i);
    if (m && m[1] && m[1].trim().length > 0) {
      return { model: m[1].trim().slice(0, 32), thinking: m[2].trim().slice(0, 32) };
    }
    return { model: cleaned.slice(0, 32), thinking: '' };
  }

  function readCurrentModelPartsFromButton(btn) {
    if (!btn) return { model: '', thinking: '' };
    var aria = normalizeModelLabel(btn.getAttribute('aria-label') || '');
    var m = aria.match(/(?:已选模型|Selected model)\s*[：:]\s*(.+)$/i);
    if (m && m[1]) {
      return splitModelAndThinkingSuffix(m[1]);
    }
    var blocks = collectCleanTextBlocks(btn);
    var parts = [];
    for (var i = 0; i < blocks.length; i++) {
      var t = blocks[i].text.replace(/\bGemini\b/gi, '').trim();
      if (t && !MODEL_ICON_WORDS_RE.test(t)) parts.push(t);
    }
    return splitModelAndThinkingSuffix(parts.join(' '));
  }

  function readCurrentModelFromButton(btn) {
    return readCurrentModelPartsFromButton(btn).model;
  }

  function extractMenuItemParts(el) {
    var blocks = collectCleanTextBlocks(el);
    if (blocks.length === 0) return { name: '', subtitle: '', raw: '' };
    var raw = normalizeModelLabel(blocks.map(function (b) { return b.text; }).join(' '));
    if (blocks.length === 1) {
      var single = blocks[0].text;
      if (KNOWN_MODEL_NAME_RE.test(single) || KNOWN_THINKING_NAME_RE.test(single)) {
        return { name: single.slice(0, 32), subtitle: '', raw: raw };
      }
      var tokens = single.split(' ');
      if (tokens.length >= 2) {
        for (var k = 0; k < tokens.length; k++) {
          if (KNOWN_MODEL_NAME_RE.test(tokens[k]) || KNOWN_THINKING_NAME_RE.test(tokens[k])) {
            var rest = tokens.slice(0, k).concat(tokens.slice(k + 1)).join(' ');
            return { name: tokens[k].slice(0, 32), subtitle: rest.slice(0, 48), raw: raw };
          }
        }
        return { name: tokens[0].slice(0, 32), subtitle: tokens.slice(1).join(' ').slice(0, 48), raw: raw };
      }
      return { name: single.slice(0, 32), subtitle: '', raw: raw };
    }

    var pickedIdx = -1;
    for (var i = 0; i < blocks.length; i++) {
      if (KNOWN_MODEL_NAME_RE.test(blocks[i].text) || KNOWN_THINKING_NAME_RE.test(blocks[i].text)) {
        pickedIdx = i;
        break;
      }
    }
    if (pickedIdx === -1) {
      var bestScore = -1;
      for (var j = 0; j < blocks.length; j++) {
        var b = blocks[j];
        var score = 0;
        try {
          var cs = window.getComputedStyle(b.el);
          var fw = parseInt(cs.fontWeight, 10) || 400;
          var fs = parseFloat(cs.fontSize) || 14;
          if (fw >= 500) score += 20;
          score += fs;
        } catch (e) {}
        if (b.text.length <= 12) score += 10;
        score -= b.text.length * 0.2;
        if (score > bestScore) {
          bestScore = score;
          pickedIdx = j;
        }
      }
    }
    var name = blocks[pickedIdx].text.slice(0, 32);
    var subParts = [];
    for (var s = 0; s < blocks.length; s++) {
      if (s !== pickedIdx) subParts.push(blocks[s].text);
    }
    return { name: name, subtitle: normalizeModelLabel(subParts.join(' ')).slice(0, 48), raw: raw };
  }

  function getAccessibleItemText(el) {
    if (!el) return '';
    var parts = [];
    var selfAria = el.getAttribute && el.getAttribute('aria-label');
    if (selfAria) parts.push(selfAria);
    if (el.querySelectorAll) {
      var labelled = el.querySelectorAll('[aria-label]');
      for (var i = 0; i < labelled.length; i++) {
        var al = labelled[i].getAttribute('aria-label');
        if (al) parts.push(al);
      }
    }
    if (el.textContent) parts.push(el.textContent);
    return normalizeModelLabel(parts.join(' '));
  }

  function isModelItemLocked(el, itemName, curModel) {
    if (!el) return false;
    if (el.disabled || el.getAttribute('aria-disabled') === 'true') return true;
    var lockRe = /\block(?:_outline|_clock|_open_right)?\b|locked|upgrade|upsell|paywall|unavailable/i;
    var selfMeta = normalizeModelLabel([
      el.getAttribute('aria-label') || '',
      el.getAttribute('data-test-id') || '',
      el.getAttribute('data-mat-icon-name') || '',
      el.getAttribute('fonticon') || '',
      String(el.className || ''),
    ].join(' '));
    if (lockRe.test(selfMeta)) return true;

    var iconSel = 'mat-icon, .material-icons, .material-symbols-outlined, .google-symbols, [fonticon], [data-mat-icon-name], [data-test-id], svg';
    var icons = el.querySelectorAll ? el.querySelectorAll(iconSel) : [];
    for (var i = 0; i < icons.length; i++) {
      var ic = icons[i];
      if (!ic) continue;
      var meta = normalizeModelLabel([
        ic.getAttribute('fonticon') || '',
        ic.getAttribute('data-mat-icon-name') || '',
        ic.getAttribute('data-test-id') || '',
        ic.getAttribute('aria-label') || '',
        String(ic.className && ic.className.baseVal !== undefined ? ic.className.baseVal : (ic.className || '')),
        ic.textContent || '',
      ].join(' '));
      if (lockRe.test(meta)) return true;
    }

    // Left-slot icon fallback for locked tiers rendered with a plain unnamed <svg> padlock
    // (on Gemini mobile web: selected model shows a left checkmark; locked model shows a left unnamed svg lock; unlocked unselected has no left icon).
    if (!sameModelLabel(itemName, curModel) && !isItemSelected(el) && el.getBoundingClientRect) {
      var elRect = el.getBoundingClientRect();
      if (elRect.width > 0) {
        var checkIcons = el.querySelectorAll('mat-icon, svg, .material-icons, .material-symbols-outlined, .google-symbols');
        var nonLockRe = /\b(check|done|check_circle|radio_button_checked|chevron_right|arrow_forward|navigate_next|bolt|sparkles|auto_awesome|psychology|neurology|code|memory|speed|tune|flash_on|star|workspace_premium|diamond|rocket|smart_toy|science|lightbulb|search|travel_explore)\b/i;
        for (var j = 0; j < checkIcons.length; j++) {
          var ci = checkIcons[j];
          if (!ci || !ci.getBoundingClientRect) continue;
          var r = ci.getBoundingClientRect();
          if (r.width < 10 || r.height < 10 || r.width > 28 || r.height > 28) continue;
          if (r.left < elRect.left + elRect.width * 0.35) {
            var ciMeta = normalizeModelLabel([
              ci.getAttribute('fonticon') || '',
              ci.getAttribute('data-mat-icon-name') || '',
              ci.getAttribute('aria-label') || '',
              String(ci.className && ci.className.baseVal !== undefined ? ci.className.baseVal : (ci.className || '')),
              ci.textContent || '',
            ].join(' '));
            if (lockRe.test(ciMeta)) return true;
            if (nonLockRe.test(ciMeta)) continue;
            // Only treat an unnamed plain <svg> (no decorative icon keyword) as a padlock fallback.
            if (ci.tagName && ci.tagName.toLowerCase() === 'svg' && !ci.getAttribute('fonticon') && !ci.getAttribute('data-mat-icon-name')) {
              return true;
            }
          }
        }
      }
    }
    return false;
  }

  function isBackToMainMenuItem(text) {
    var t = normalizeModelLabel(text || '');
    if (!t) return false;
    if (/(返回主菜单|Back to main menu)/i.test(t)) return true;
    return /(返回|Back|arrow_back)/i.test(t) && /(思考等级|思考强度|Thinking level)/i.test(t);
  }

  function isThinkingEntryItem(text) {
    var t = normalizeModelLabel(text);
    if (!t || isBackToMainMenuItem(t)) return false;
    return /^(思考等级|思考强度|Thinking level|Thinking budget)\b/i.test(t) ||
      /(思考等级|思考强度|Thinking level)/i.test(t);
  }

  function parseThinkingEntryValue(el, rawText) {
    var cleaned = normalizeModelLabel(rawText || (el ? el.textContent : ''));
    cleaned = cleaned
      .replace(/(思考等级|思考强度|Thinking level|Thinking budget)\s*[：:]?/gi, '')
      .replace(/\b(chevron_right|arrow_forward_ios|expand_more|keyboard_arrow_right|navigate_next)\b/gi, '')
      .trim();
    return cleaned.slice(0, 32);
  }

  function isElementTrulyVisible(el) {
    if (!el || !el.isConnected) return false;
    if (el.closest && el.closest('[hidden], [inert], [aria-hidden="true"], [data-closed], [data-ending-style]')) {
      return false;
    }
    var cur = el;
    var depth = 0;
    var maskActive = document.documentElement && document.documentElement.getAttribute('data-gemini-model-switching') === '1';
    while (cur && cur !== document.body && cur !== document.documentElement && depth < 8) {
      try {
        var cs = window.getComputedStyle(cur);
        if (cs) {
          if (cs.display === 'none' || cs.visibility === 'hidden' || cs.visibility === 'collapse') return false;
          if (!maskActive) {
            var op = parseFloat(cs.opacity);
            if (!isNaN(op) && op < 0.05) return false;
          }
          // Only reject pointer-events:none on outer overlay/menu containers, NOT on item itself or an immediate presentation wrapper (locked items like Carbon may be wrapped in a disabled container).
          if (cur !== el && cs.pointerEvents === 'none') {
            var role = cur.getAttribute ? (cur.getAttribute('role') || '') : '';
            var isOverlayShell = role === 'menu' ||
              (cur.matches && cur.matches('.cdk-overlay-pane, [data-base-ui-positioner], [data-base-ui-backdrop]'));
            if (isOverlayShell) return false;
          }
        }
      } catch (e) {}
      cur = cur.parentElement;
      depth++;
    }
    var r = el.getBoundingClientRect();
    return r.width >= 60 && r.height >= 24;
  }

  function findVisibleMenuItems() {
    var nodes = document.querySelectorAll(
      '[role="menu"] [role="menuitem"], [role="menu"] [role="menuitemradio"], [role="menu"] button, ' +
      '.cdk-overlay-pane [role="menuitem"], .cdk-overlay-pane [role="menuitemradio"], .cdk-overlay-pane button'
    );
    var out = [];
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      if (!el || el.id === MCP_CHIP_ID) continue;
      if (out.indexOf(el) !== -1) continue;
      if (el.closest('[role="dialog"], [role="alertdialog"], mat-dialog-container, mcp-permission')) continue;
      var pane = el.closest && el.closest('.cdk-overlay-pane');
      if (pane && !(el.closest && el.closest('[role="menu"]')) && !pane.querySelector('[role="menu"], .mat-mdc-menu-panel, mat-menu-panel')) continue;
      // Skip nested inner buttons inside an already-captured menuitem to avoid duplicate entries.
      var parentItem = el.parentElement && el.parentElement.closest ? el.parentElement.closest('[role="menuitem"], [role="menuitemradio"]') : null;
      if (parentItem && parentItem !== el && out.indexOf(parentItem) !== -1) continue;
      if (!isElementTrulyVisible(el)) continue;
      out.push(el);
    }
    return out;
  }

  function isItemSelected(el) {
    if (!el) return false;
    if (el.getAttribute('aria-checked') === 'true' || el.getAttribute('aria-selected') === 'true') return true;
    var cls = String(el.className || '');
    return /\b(selected|active|is-selected|mdc-list-item--selected|mdc-list-item--activated)\b/i.test(cls);
  }

  function safeClick(el) {
    if (!el) return;
    try { el.click(); } catch (e) {}
  }

  function closeOpenModelMenu() {
    try {
      // Strict security redline: never dismiss or send Escape while any modal / MCP permission dialog is open.
      if (hasBlockingDialog()) {
        if (findVisibleMenuItems().length > 0) pendingMenuCloseAfterDialog = true;
        return;
      }
      if (findVisibleMenuItems().length === 0) return;

      var snapSwitch = modelSwitchRunToken;
      var snapProbe = modelProbeRunToken;
      var closedByMenuEsc = false;
      var menus = document.querySelectorAll('[role="menu"]');
      for (var m = 0; m < menus.length; m++) {
        var menuEl = menus[m];
        if (!menuEl || menuEl.closest('[role="dialog"], [role="alertdialog"], mat-dialog-container, mcp-permission')) continue;
        if (!isElementTrulyVisible(menuEl)) continue;
        try {
          menuEl.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true, cancelable: true }));
          closedByMenuEsc = true;
        } catch (e1) {}
      }
      if (!closedByMenuEsc) {
        var backdrops = document.querySelectorAll('.cdk-overlay-backdrop, [data-base-ui-backdrop]');
        for (var i = backdrops.length - 1; i >= 0; i--) {
          var bd = backdrops[i];
          if (bd.closest && bd.closest('[role="dialog"], [role="alertdialog"], mat-dialog-container, mcp-permission')) continue;
          var br = bd.getBoundingClientRect();
          if (br.width > 20 && br.height > 20) {
            safeClick(bd);
            break;
          }
        }
      }
      // Async single fallback ONLY if no newer switch/probe generation has started (never close a freshly reopened menu!).
      setTimeout(function () {
        try {
          if (snapSwitch !== modelSwitchRunToken || snapProbe !== modelProbeRunToken) return;
          if (hasBlockingDialog()) {
            if (findVisibleMenuItems().length > 0) pendingMenuCloseAfterDialog = true;
            return;
          }
          if (findVisibleMenuItems().length === 0) return;
          var btn = findModelTriggerButton();
          if (btn && btn.getAttribute('aria-expanded') === 'true') {
            safeClick(btn);
          }
        } catch (e2) {}
      }, 45);
    } catch (e) {}
  }

  function stripCatalogSubtitleEntries(list) {
    if (!list || typeof list.length !== 'number') return list;
    var out = [];
    for (var i = 0; i < list.length; i++) {
      var item = list[i];
      if (item && typeof item === 'object') {
        var copy = {};
        for (var k in item) {
          if (Object.prototype.hasOwnProperty.call(item, k) && k !== 'subtitle') {
            copy[k] = item[k];
          }
        }
        out.push(copy);
      } else {
        out.push(item);
      }
    }
    return out;
  }

  function buildCompactModelCatalogPayload(payload) {
    var compact = {};
    for (var k in payload) {
      if (Object.prototype.hasOwnProperty.call(payload, k)) {
        compact[k] = payload[k];
      }
    }
    function compactCatalog(cat) {
      if (!cat || typeof cat !== 'object') return cat;
      var catCopy = {};
      for (var ck in cat) {
        if (Object.prototype.hasOwnProperty.call(cat, ck)) {
          catCopy[ck] = cat[ck];
        }
      }
      if (catCopy.models) catCopy.models = stripCatalogSubtitleEntries(catCopy.models);
      if (catCopy.thinkingLevels) catCopy.thinkingLevels = stripCatalogSubtitleEntries(catCopy.thinkingLevels);
      return catCopy;
    }
    if (compact.chatCatalog) compact.chatCatalog = compactCatalog(compact.chatCatalog);
    if (compact.taskCatalog) compact.taskCatalog = compactCatalog(compact.taskCatalog);
    if (compact.models) compact.models = stripCatalogSubtitleEntries(compact.models);
    if (compact.thinkingLevels) compact.thinkingLevels = stripCatalogSubtitleEntries(compact.thinkingLevels);
    return compact;
  }

  function reportModelCatalog(payload, force) {
    if (!payload) return;
    var bridge = window.AndroidBridge;
    if (!bridge || typeof bridge.onModelCatalogSynced !== 'function') return;
    var jsonStr;
    try {
      jsonStr = JSON.stringify(payload);
    } catch (e) {
      return;
    }
    if (jsonStr && jsonStr.length > 12000) {
      try {
        var compactPayload = buildCompactModelCatalogPayload(payload);
        var compactJson = JSON.stringify(compactPayload);
        if (compactJson) jsonStr = compactJson;
      } catch (eCompact) {}
    }
    if (jsonStr && jsonStr.length > 12000) {
      if (payload && payload.source === 'offscreen_probe' && payload.probeComplete === true) {
        try {
          jsonStr = JSON.stringify({
            source: 'offscreen_probe',
            probeComplete: true,
            restored: payload.restored !== false
          });
        } catch (eMin) {}
      }
    }
    if (!jsonStr || jsonStr.length > 12000) return;
    if (!force && jsonStr === lastReportedModelKey) return;
    lastReportedModelKey = jsonStr;
    try { bridge.onModelCatalogSynced(jsonStr); } catch (e) {}
  }

  function findModeTabs() {
    var empty = { hasTaskMode: false, activeMode: 'chat', chatTab: null, taskTab: null, chatLabel: '对话', taskLabel: '任务' };
    var lists = document.querySelectorAll('[role="tablist"]');
    for (var i = 0; i < lists.length; i++) {
      var list = lists[i];
      if (!list || !list.isConnected) continue;
      if (list.closest('mat-sidenav, bard-sidenav, side-navigation, [role="dialog"], [role="alertdialog"], mat-dialog-container, mcp-permission')) continue;
      var lr = list.getBoundingClientRect();
      if (lr.width < 60 || lr.height < 20 || lr.height > 84) continue;
      var tabs = list.querySelectorAll('[role="tab"]');
      if (!tabs || tabs.length < 2) continue;
      var chatTab = null;
      var taskTab = null;
      var chatLabel = '对话';
      var taskLabel = '任务';
      for (var t = 0; t < tabs.length; t++) {
        var el = tabs[t];
        var blocks = collectCleanTextBlocks(el);
        var cleanLabel = blocks.length > 0
          ? normalizeModelLabel(blocks.map(function (b) { return b.text; }).join(' '))
          : normalizeModelLabel(el.textContent || el.getAttribute('aria-label') || '');
        if (!chatTab && /^(对话|聊天|Chat)$/i.test(cleanLabel)) {
          chatTab = el;
          chatLabel = cleanLabel;
        } else if (!taskTab && /^(任务|Tasks?|Agent)$/i.test(cleanLabel)) {
          taskTab = el;
          taskLabel = cleanLabel;
        }
      }
      if (chatTab && taskTab) {
        var taskSelected = isModeTabSelected(taskTab);
        return {
          hasTaskMode: true,
          activeMode: taskSelected ? 'task' : 'chat',
          chatTab: chatTab,
          taskTab: taskTab,
          chatLabel: chatLabel.slice(0, 12),
          taskLabel: taskLabel.slice(0, 12),
        };
      }
    }
    return empty;
  }

  function isModeTabSelected(tab) {
    if (!tab) return false;
    if (tab.getAttribute && tab.getAttribute('aria-selected') === 'true') return true;
    return /\b(selected|active|is-selected)\b/i.test(String(tab.className || ''));
  }

  function inspectOpenModelMenuState(curModel) {
    var items = findVisibleMenuItems();
    if (items.length === 0) return { mode: 'closed', items: items };
    var hasBack = false;
    var hasThinkingEntry = false;
    var thinkingEntryEl = null;
    var thinkingEntryVal = '';
    var thinkingOptionHits = 0;
    var models = [];
    var thinkingLevels = [];
    var selectedThinking = '';

    for (var i = 0; i < items.length; i++) {
      var el = items[i];
      var accText = getAccessibleItemText(el);
      var rawText = normalizeModelLabel(el.textContent || '');
      if (isBackToMainMenuItem(accText)) {
        hasBack = true;
        continue;
      }
      if (isThinkingEntryItem(rawText)) {
        hasThinkingEntry = true;
        thinkingEntryEl = el;
        thinkingEntryVal = parseThinkingEntryValue(el, rawText);
        continue;
      }
      var probeParts = extractMenuItemParts(el);
      if (probeParts.name && KNOWN_THINKING_NAME_RE.test(probeParts.name)) {
        thinkingOptionHits++;
      }
    }

    if (hasBack || thinkingOptionHits >= 2) {
      for (var t = 0; t < items.length; t++) {
        var tEl = items[t];
        if (tEl.disabled || tEl.getAttribute('aria-disabled') === 'true') continue;
        var tAcc = getAccessibleItemText(tEl);
        var tRaw = normalizeModelLabel(tEl.textContent || '');
        if (isBackToMainMenuItem(tAcc) || isThinkingEntryItem(tRaw)) continue;
        var tParts = extractMenuItemParts(tEl);
        if (!tParts.name) continue;
        thinkingLevels.push({ name: tParts.name, subtitle: tParts.subtitle });
        if (isItemSelected(tEl)) selectedThinking = tParts.name;
      }
      return {
        mode: 'thinking',
        items: items,
        thinkingLevels: thinkingLevels,
        selectedThinking: selectedThinking,
      };
    }

    if (hasThinkingEntry || items.length >= 2) {
      for (var m = 0; m < items.length; m++) {
        var mEl = items[m];
        var mAcc = getAccessibleItemText(mEl);
        var mRaw = normalizeModelLabel(mEl.textContent || '');
        if (isBackToMainMenuItem(mAcc) || isThinkingEntryItem(mRaw)) continue;
        var mParts = extractMenuItemParts(mEl);
        if (!mParts.name) continue;
        // Skip non-model menus (e.g. attach/settings/copy menus)
        if (/^(上传|添加|相机|相册|文件|Google 云端硬盘|Drive|Notebook|分享|复制|编辑|删除|重命名|置顶|Upload|Add|Camera|Photos|Files|Share|Copy|Edit|Delete|Rename|Pin)/i.test(mParts.name)) {
          return { mode: 'other', items: items };
        }
        models.push({
          name: mParts.name,
          subtitle: mParts.subtitle,
          locked: isModelItemLocked(mEl, mParts.name, curModel || ''),
        });
      }
      // Require either explicit thinking entry, >=2 known model words, or >=1 known model word when the model trigger button is explicitly aria-expanded="true".
      var looksLikeModelMenu = hasThinkingEntry;
      if (!looksLikeModelMenu && models.length >= 2) {
        var knownHits = 0;
        for (var k = 0; k < models.length; k++) {
          if (KNOWN_MODEL_NAME_RE.test(models[k].name)) knownHits++;
        }
        var trigBtn = findModelTriggerButton();
        var trigExpanded = !!(trigBtn && trigBtn.getAttribute('aria-expanded') === 'true');
        looksLikeModelMenu = knownHits >= 2 || (trigExpanded && knownHits >= 1);
      }
      if (!looksLikeModelMenu) return { mode: 'other', items: items };
      return {
        mode: 'main',
        items: items,
        models: models,
        hasThinkingMenu: hasThinkingEntry,
        thinkingEntryEl: thinkingEntryEl,
        currentThinking: thinkingEntryVal,
      };
    }
    return { mode: 'other', items: items };
  }

  function syncPassiveModelState(fromUserClick) {
    if (modelCatalogProbing || modelSwitchInFlight || hasBlockingDialog() || pendingProbeRestoreAfterDialog || pendingMenuCloseAfterDialog) return;
    var btn = findModelTriggerButton();
    var btnParts = readCurrentModelPartsFromButton(btn);
    var curModel = btnParts.model;
    var curBtnThinking = btnParts.thinking;
    var tabs = findModeTabs();
    var isChatPage = false;
    try { isChatPage = isConversationPage(); } catch (e) {}
    var activeMode = tabs.hasTaskMode ? tabs.activeMode : 'chat';
    var menuState = inspectOpenModelMenuState(curModel);

    function attachModeMeta(obj) {
      if (tabs.hasTaskMode) {
        obj.hasTaskMode = true;
        obj.mode = activeMode;
        obj.chatTabLabel = tabs.chatLabel;
        obj.taskTabLabel = tabs.taskLabel;
      } else if (!isChatPage && (btn || markedComposer) && (Date.now() - routeEnteredAt > 1500)) {
        // Wait for progressive home hydration (>1.5s) before concluding Task mode does not exist.
        obj.hasTaskMode = false;
        obj.mode = 'chat';
      }
      return obj;
    }

    if (menuState.mode === 'thinking' && menuState.thinkingLevels.length > 0) {
      var payloadT = attachModeMeta({
        currentModel: curModel,
        hasThinkingMenu: true,
        thinkingLevels: menuState.thinkingLevels,
      });
      var chosenT = menuState.selectedThinking || curBtnThinking;
      if (chosenT) {
        payloadT.currentThinking = chosenT;
        setThinkingCache(activeMode, curModel, chosenT);
      }
      reportModelCatalog(payloadT, false);
      return;
    }
    if (menuState.mode === 'main' && menuState.models.length > 0) {
      var payloadM = attachModeMeta({
        currentModel: curModel,
        models: menuState.models,
        hasThinkingMenu: !!menuState.hasThinkingMenu,
      });
      var chosenMThink = menuState.currentThinking || curBtnThinking;
      if (menuState.hasThinkingMenu && chosenMThink) {
        payloadM.currentThinking = chosenMThink;
        setThinkingCache(activeMode, curModel, chosenMThink);
      } else if (!menuState.hasThinkingMenu) {
        payloadM.currentThinking = '';
        payloadM.thinkingLevels = [];
        clearThinkingCache();
      }
      reportModelCatalog(payloadM, false);
      return;
    }
    if (curModel) {
      var payloadBasic = attachModeMeta({ currentModel: curModel });
      if (curBtnThinking) {
        payloadBasic.currentThinking = curBtnThinking;
        setThinkingCache(activeMode, curModel, curBtnThinking);
      } else if (fromUserClick === true) {
        // User may have manually switched thinking level or tab to one whose label omits suffix; invalidate cache.
        clearThinkingCache();
      }
      reportModelCatalog(payloadBasic, false);
    }
  }

  /**
   * Aborts any in-flight automated model/thinking switch immediately, closing any open menu
   * and releasing the select visual mask so MainActivity handoffs never leave stale overlays.
   */
  window.__geminiAbortModelSwitch = function () {
    modelSwitchRunToken++;
    modelSwitchInFlight = false;
    if (maskOwnerSelect) {
      try { closeOpenModelMenu(); } catch (e) {}
      setModelSwitchingVisualMask('select', false);
    }
  };

  var modelProbeUserInputWatcher = null;

  function handleModelProbeUserInputEvent(e) {
    if (!e || e.isTrusted !== true) return;
    var clickedModeTab = false;
    try {
      var tabEl = e.target && e.target.closest ? e.target.closest('[role="tab"]') : null;
      if (tabEl) {
        var tabs = findModeTabs();
        if (tabs && (tabEl === tabs.chatTab || tabEl === tabs.taskTab)) {
          clickedModeTab = true;
        }
      }
    } catch (errTab) {}
    if (clickedModeTab) {
      pendingProbeRestoreAfterDialog = false;
      pendingProbeRestoreTab = null;
    }
    try { window.__geminiAbortModelProbe(!clickedModeTab); } catch (err) {}
  }

  function installModelProbeUserInputWatchers() {
    clearModelProbeUserInputWatchers();
    modelProbeUserInputWatcher = handleModelProbeUserInputEvent;
    try { document.addEventListener('pointerdown', modelProbeUserInputWatcher, true); } catch (e1) {}
    try { document.addEventListener('keydown', modelProbeUserInputWatcher, true); } catch (e2) {}
    try { document.addEventListener('input', modelProbeUserInputWatcher, true); } catch (e3) {}
  }

  function clearModelProbeUserInputWatchers() {
    if (!modelProbeUserInputWatcher) return;
    var handler = modelProbeUserInputWatcher;
    modelProbeUserInputWatcher = null;
    try { document.removeEventListener('pointerdown', handler, true); } catch (e1) {}
    try { document.removeEventListener('keydown', handler, true); } catch (e2) {}
    try { document.removeEventListener('input', handler, true); } catch (e3) {}
  }

  function resetProbeTabRestoreState() {
    probeModeSwitched = false;
    probeOrigTabRef = null;
    probeOrigModeRef = 'chat';
  }

  function tryRestoreOrigModeTabSync() {
    try {
      if (probeModeSwitched) {
        if (hasBlockingDialog()) {
          pendingProbeRestoreAfterDialog = true;
          pendingProbeRestoreMode = probeOrigModeRef;
          pendingProbeRestoreTab = probeOrigTabRef;
        } else {
          var restoreTarget = null;
          try {
            var tabs = findModeTabs();
            if (tabs && tabs.hasTaskMode) {
              restoreTarget = probeOrigModeRef === 'task' ? tabs.taskTab : tabs.chatTab;
            }
          } catch (eTabs) {}
          if (!restoreTarget) restoreTarget = probeOrigTabRef;
          if (restoreTarget && restoreTarget.isConnected) {
            try { safeClick(restoreTarget); } catch (eClick) {}
          }
        }
      }
    } catch (eOuter) {}
    resetProbeTabRestoreState();
  }

  /**
   * Aborts any in-flight offscreen dual-mode probe immediately; restores the original
   * mode tab when restoreIfSwitched === true (deferring until any blocking dialog closes).
   */
  window.__geminiAbortModelProbe = function (restoreIfSwitched) {
    modelProbeRunToken++;
    clearModelProbeUserInputWatchers();
    if (restoreIfSwitched === true && probeModeSwitched) {
      tryRestoreOrigModeTabSync();
    } else {
      resetProbeTabRestoreState();
    }
    if (modelCatalogProbing) {
      modelCatalogProbing = false;
      setModelSwitchingVisualMask('probe', false);
      try { closeOpenModelMenu(); } catch (e) {}
    }
  };

  /**
   * Silently probes Gemini's live dual-mode (Chat + Task) model & thinking-level catalogs
   * ONLY inside the offscreen headless WebViewPrewarmer (invisible, zero-animation).
   */
  function implProbeModelCatalog(silentOffscreen, opts) {
    if (silentOffscreen !== true) return;
    var probeOpts = (opts && typeof opts === 'object') ? opts : {};
    var forceProbe = probeOpts.force === true;
    var allowCrossTab = probeOpts.allowCrossTab !== false;
    var abortOnUserInput = probeOpts.abortOnUserInput === true;
    if (modelCatalogProbing) return;
    if (modelSwitchInFlight || hasBlockingDialog() || (!forceProbe && modelSwitchRunToken > 0)) {
      try {
        reportModelCatalog({ source: 'offscreen_probe', probeComplete: true, restored: true }, true);
      } catch (eEarly) {}
      return;
    }
    clearModelProbeUserInputWatchers();
    var myProbeTok = ++modelProbeRunToken;
    modelCatalogProbing = true;
    resetProbeTabRestoreState();
    if (abortOnUserInput) installModelProbeUserInputWatchers();
    setModelSwitchingVisualMask('probe', true, 10500);
    var startedAt = Date.now();
    var startPath = location.pathname || '';
    var origMode = 'chat';
    var tabsSnap = { hasTaskMode: false, activeMode: 'chat', chatLabel: '对话', taskLabel: '任务' };
    var chatCatalog = null;
    var taskCatalog = null;
    var finished = false;

    function isAborted() {
      return finished || myProbeTok !== modelProbeRunToken || (location.pathname || '') !== startPath || hasBlockingDialog();
    }

    function finishProbe(publish) {
      if (finished) return;
      finished = true;
      if (myProbeTok !== modelProbeRunToken) return;
      clearModelProbeUserInputWatchers();
      try { closeOpenModelMenu(); } catch (e) {}
      var wasRestored = !probeModeSwitched;
      if (probeModeSwitched) {
        tryRestoreOrigModeTabSync();
      }
      modelCatalogProbing = false;
      setModelSwitchingVisualMask('probe', false);
      var finalPayload;
      if (publish !== false && (chatCatalog || taskCatalog)) {
        finalPayload = {
          source: 'offscreen_probe',
          probeComplete: true,
          restored: wasRestored,
          mode: origMode,
          chatTabLabel: tabsSnap.chatLabel,
          taskTabLabel: tabsSnap.taskLabel,
        };
        if (tabsSnap.hasTaskMode || (Date.now() - routeEnteredAt >= 1500)) {
          finalPayload.hasTaskMode = !!tabsSnap.hasTaskMode;
        }
        if (chatCatalog) finalPayload.chatCatalog = chatCatalog;
        if (taskCatalog) finalPayload.taskCatalog = taskCatalog;
      } else {
        // Always release WebViewPrewarmer's probe mutex even on internal abort or empty discovery.
        finalPayload = { source: 'offscreen_probe', probeComplete: true, restored: wasRestored };
      }
      reportModelCatalog(finalPayload, true);
    }
    // Hard safety cap matching probe mask TTL so an offscreen dual-mode probe never leaks menus or mask.
    setTimeout(function () { finishProbe(true); }, 10000);

    function waitModeActive(targetTab, maxMs, cb) {
      var deadline = Date.now() + maxMs;
      function tick() {
        if (isAborted()) { finishProbe(false); return; }
        var sel = isModeTabSelected(targetTab);
        if (sel || Date.now() >= deadline) {
          setTimeout(function () {
            if (isAborted()) { finishProbe(false); return; }
            var finalSel = isModeTabSelected(targetTab);
            cb(!!finalSel);
          }, 120);
          return;
        }
        setTimeout(tick, 30);
      }
      setTimeout(tick, 30);
    }

    function composerDockHasAttachmentsForProbe() {
      var scope = null;
      try {
        scope = document.querySelector(DOM_REG.COMPOSER_SCOPE_NO_DOCK);
      } catch (e0) { scope = null; }
      if (!scope || !scope.isConnected) {
        if (markedDock && markedDock.isConnected) scope = markedDock;
        else if (markedComposer && markedComposer.isConnected) scope = markedComposer.parentElement || markedComposer;
      }
      var root = scope || document;
      var sel = DOM_REG.ATTACHMENT_PREVIEW_BASE + ', ' +
        DOM_REG.ATTACHMENT_REMOVE_BTN + ', ' +
        DOM_REG.ATTACHMENT_CONTAINER_EXTRA;
      var nodes = root.querySelectorAll(sel);
      for (var i = 0; i < nodes.length; i++) {
        var n = nodes[i];
        if (!n || isInsideHistory(n)) continue;
        var r = n.getBoundingClientRect();
        if (r.width >= 8 && r.height >= 8) return true;
      }
      var globalNodes = document.querySelectorAll(DOM_REG.ATTACHMENT_PREVIEW_BASE);
      for (var k = 0; k < globalNodes.length; k++) {
        var gn = globalNodes[k];
        if (!gn || isInsideHistory(gn)) continue;
        var gr = gn.getBoundingClientRect();
        if (gr.width >= 8 && gr.height >= 8) return true;
      }
      return false;
    }

    function canSafelySwitchModeTab() {
      if (allowCrossTab === false) return false;
      try {
        if (/^\/(?:u\/\d+\/)?(?:app|gem\/[^/]+)\/[^/]+/i.test(location.pathname || '') || isConversationPage()) return false;
      } catch (ePath) { return false; }
      try {
        var editor = findComposerEditor();
        if (!editor) return false;
        var rawText = (typeof editor.innerText === 'string' ? editor.innerText : '') ||
          (typeof editor.textContent === 'string' ? editor.textContent : '') || '';
        if (!rawText && typeof editor.value === 'string') rawText = editor.value;
        var cleaned = rawText.replace(/[\u200B-\u200D\u2060\uFEFF\u00A0\s]/g, '');
        if (cleaned.length > 0) return false;
      } catch (eEditor) { return false; }
      try {
        if (composerDockHasAttachmentsForProbe()) return false;
      } catch (eAttach) { return false; }
      return true;
    }

    function probeCurrentModeMenu(modeName, onDone) {
      if (isAborted()) { finishProbe(false); return; }
      var btn = findModelTriggerButton();
      if (!btn) { onDone(null); return; }
      var btnParts = readCurrentModelPartsFromButton(btn);
      var modeObj = {
        currentModel: btnParts.model,
        currentThinking: btnParts.thinking || '',
        hasThinkingMenu: false,
        models: [],
        thinkingLevels: [],
      };
      try { btn.click(); } catch (e) { onDone(modeObj); return; }
      var menuDeadline = Date.now() + 2200;
      var firstSeenAt = 0;
      var lastSig = '';
      var stableCount = 0;
      function waitForMainMenu() {
        if (isAborted()) { finishProbe(false); return; }
        var st = inspectOpenModelMenuState(modeObj.currentModel);
        if (st.mode === 'main' && st.models.length > 0) {
          var now = Date.now();
          if (!firstSeenAt) firstSeenAt = now;
          var lockedCnt = 0;
          for (var lc = 0; lc < st.models.length; lc++) {
            if (st.models[lc].locked) lockedCnt++;
          }
          var sig = st.models.length + ':' + lockedCnt + ':' + (st.hasThinkingMenu ? 1 : 0);
          if (sig === lastSig) {
            stableCount++;
          } else {
            lastSig = sig;
            stableCount = 1;
          }
          // Wait for two consecutive identical samples (>=280ms) or up to 650ms so late-hydrated locked tiers (e.g. Carbon) settle in headless WebView.
          if ((stableCount < 2 || now - firstSeenAt < 280) && now - firstSeenAt < 650 && now < menuDeadline) {
            setTimeout(waitForMainMenu, 140);
            return;
          }
          modeObj.models = st.models;
          modeObj.hasThinkingMenu = !!st.hasThinkingMenu;
          modeObj.currentThinking = st.currentThinking || modeObj.currentThinking;
          if (st.hasThinkingMenu && st.currentThinking) {
            setThinkingCache(modeName, modeObj.currentModel, st.currentThinking);
          }
          if (st.hasThinkingMenu && st.thinkingEntryEl) {
            try { st.thinkingEntryEl.click(); } catch (e) {
              try { closeOpenModelMenu(); } catch (ec) {}
              onDone(modeObj);
              return;
            }
            var subDeadline = Date.now() + 1800;
            function waitForThinkingMenu() {
              if (isAborted()) { finishProbe(false); return; }
              var sub = inspectOpenModelMenuState(modeObj.currentModel);
              if (sub.mode === 'thinking' && sub.thinkingLevels.length > 0) {
                modeObj.thinkingLevels = sub.thinkingLevels;
                if (sub.selectedThinking) {
                  modeObj.currentThinking = sub.selectedThinking;
                  setThinkingCache(modeName, modeObj.currentModel, sub.selectedThinking);
                }
                try { closeOpenModelMenu(); } catch (ec) {}
                onDone(modeObj);
                return;
              }
              if (Date.now() < subDeadline) setTimeout(waitForThinkingMenu, 35);
              else {
                try { closeOpenModelMenu(); } catch (ec) {}
                onDone(modeObj);
              }
            }
            setTimeout(waitForThinkingMenu, 35);
          } else {
            try { closeOpenModelMenu(); } catch (ec) {}
            onDone(modeObj);
          }
          return;
        }
        if (Date.now() < menuDeadline) setTimeout(waitForMainMenu, 40);
        else {
          try { closeOpenModelMenu(); } catch (ec) {}
          onDone(modeObj);
        }
      }
      setTimeout(waitForMainMenu, 40);
    }

    function waitForTrigger() {
      if (isAborted()) { finishProbe(false); return; }
      var btn = findModelTriggerButton();
      if (!btn) {
        if (Date.now() - startedAt < 5500) {
          setTimeout(waitForTrigger, 200);
        } else {
          finishProbe(true);
        }
        return;
      }
      tabsSnap = findModeTabs();
      origMode = tabsSnap.hasTaskMode ? tabsSnap.activeMode : 'chat';
      probeCurrentModeMenu(origMode, function (firstObj) {
        if (isAborted()) { finishProbe(false); return; }
        if (origMode === 'task') taskCatalog = firstObj;
        else chatCatalog = firstObj;

        var liveTabs = findModeTabs();
        if (!liveTabs.hasTaskMode) {
          finishProbe(true);
          return;
        }
        tabsSnap = liveTabs;
        if (!canSafelySwitchModeTab()) {
          finishProbe(true);
          return;
        }
        // Progressive first-mode report ONLY when we are actually about to cross tabs.
        // probeComplete:false keeps WebViewPrewarmer's catalogProbeInFlight mutex held.
        if (firstObj && firstObj.models && firstObj.models.length > 0) {
          var firstPayload = {
            source: 'offscreen_probe',
            probeComplete: false,
            hasTaskMode: !!tabsSnap.hasTaskMode,
            mode: origMode,
            chatTabLabel: tabsSnap.chatLabel,
            taskTabLabel: tabsSnap.taskLabel,
          };
          if (origMode === 'task') firstPayload.taskCatalog = firstObj;
          else firstPayload.chatCatalog = firstObj;
          reportModelCatalog(firstPayload, true);
        }
        var otherMode = origMode === 'task' ? 'chat' : 'task';
        var otherTab = otherMode === 'task' ? liveTabs.taskTab : liveTabs.chatTab;
        var origTab = origMode === 'task' ? liveTabs.taskTab : liveTabs.chatTab;
        // Let the first menu finish unmounting before switching to the second tab.
        setTimeout(function () {
          if (isAborted()) { finishProbe(false); return; }
          probeModeSwitched = true;
          probeOrigTabRef = origTab;
          probeOrigModeRef = origMode;
          safeClick(otherTab);
          waitModeActive(otherTab, 1200, function (ok) {
            if (isAborted()) { finishProbe(false); return; }
            if (!ok) { finishProbe(true); return; }
            probeCurrentModeMenu(otherMode, function (secondObj) {
              if (isAborted()) { finishProbe(false); return; }
              if (otherMode === 'task') taskCatalog = secondObj;
              else chatCatalog = secondObj;
              setTimeout(function () {
                if (isAborted()) { finishProbe(false); return; }
                var restoreTabs = findModeTabs();
                var restoreTab = origMode === 'task' ? (restoreTabs.taskTab || origTab) : (restoreTabs.chatTab || origTab);
                safeClick(restoreTab);
                waitModeActive(restoreTab, 800, function (restoredOk) {
                  if (restoredOk === true) resetProbeTabRestoreState();
                  finishProbe(true);
                });
              }, 90);
            });
          });
        }, 90);
      });
    }
    waitForTrigger();
  }
  function guardedProbeModelCatalog(silentOffscreen, opts) {
    try {
      return implProbeModelCatalog(silentOffscreen, opts);
    } catch (e) {
      modelCatalogProbing = false;
      try { setModelSwitchingVisualMask('probe', false); } catch (e2) {}
      try { reportModelCatalog({ source: 'offscreen_probe', probeComplete: true, restored: false }, true); } catch (e3) {}
    }
  }
  window.__geminiProbeModelCatalog = guardedProbeModelCatalog;

  /**
   * Deterministically switches Gemini's mode (chat/task), model, and/or thinking level before sending.
   * Performs 0 clicks when the active state already matches the requested targets.
   */
  function implSelectModelAndThinking(targetModel, targetThinking, callbackToken, onDoneCb, targetMode) {
    // Immediately abort any running offscreen probe so its restoreTab / mask can never race with user switches.
    try { window.__geminiAbortModelProbe(); } catch (e) {}
    var myRun = ++modelSwitchRunToken;
    var switchStartMs = Date.now();
    var startPath = location.pathname || '';
    var wantMode = (targetMode === 'chat' || targetMode === 'task') ? targetMode : '';
    var wantModel = normalizeModelLabel(targetModel);
    var wantThinking = normalizeModelLabel(targetThinking);
    var tokenNum = typeof callbackToken === 'number' ? callbackToken : 0;
    var done = false;
    var finalMode = '';
    var finalModel = '';
    var finalThinking = '';
    var usedVisualMask = false;
    modelSwitchInFlight = true;

    function enableMaskIfNeeded() {
      if (!usedVisualMask) {
        usedVisualMask = true;
        setModelSwitchingVisualMask('select', true, 6500);
      }
    }

    function finish(ok, reason) {
      if (done) return;
      done = true;
      if (myRun === modelSwitchRunToken) {
        modelSwitchInFlight = false;
        // Release select mask even if this run took a fast-path after preempting an earlier masked run.
        if (usedVisualMask || maskOwnerSelect) {
          try { closeOpenModelMenu(); } catch (e) {}
          setModelSwitchingVisualMask('select', false);
        }
      }
      if (!finalMode) {
        try {
          var tf = findModeTabs();
          finalMode = tf.hasTaskMode ? tf.activeMode : (wantMode || 'chat');
        } catch (e) { finalMode = wantMode || 'chat'; }
      }
      if (!finalModel) {
        try { finalModel = readCurrentModelFromButton(findModelTriggerButton()); } catch (e) {}
      }
      var timedDetail = String(reason || '') + ':' + (Date.now() - switchStartMs) + 'ms';
      if (tokenNum > 0 && window.AndroidBridge && typeof window.AndroidBridge.onModelSwitchResult === 'function') {
        try { window.AndroidBridge.onModelSwitchResult(tokenNum, !!ok, finalMode || '', finalModel || '', finalThinking || '', timedDetail); } catch (e) {}
      }
      if (typeof onDoneCb === 'function') {
        try { onDoneCb(!!ok); } catch (e) {}
      }
    }

    function isStale() {
      if (done || myRun !== modelSwitchRunToken) return true;
      if ((location.pathname || '') !== startPath) {
        finish(false, 'route-changed');
        return true;
      }
      if (hasBlockingDialog()) {
        finish(false, 'blocked-by-dialog');
        return true;
      }
      return false;
    }

    if (hasBlockingDialog()) {
      finish(false, 'blocked-by-dialog');
      return;
    }

    if (!wantMode && !wantModel && !wantThinking) {
      finish(true, 'noop');
      return;
    }

    // Safety cap guarantees sending never hangs even if Gemini web changes its DOM.
    setTimeout(function () {
      if (!done && myRun === modelSwitchRunToken) finish(false, 'global-timeout');
    }, 6000);

    function findMatchingOption(items, target, skipThinkingEntry) {
      var partial = null;
      var lowerTarget = target.toLowerCase();
      for (var i = 0; i < items.length; i++) {
        var el = items[i];
        if (!el) continue;
        var acc = getAccessibleItemText(el);
        var raw = normalizeModelLabel(el.textContent || '');
        if (isBackToMainMenuItem(acc)) continue;
        if (skipThinkingEntry && isThinkingEntryItem(raw)) continue;
        var parts = extractMenuItemParts(el);
        if (!parts.name) continue;
        if (sameModelLabel(parts.name, target)) return el;
        if (!partial && target.length >= 2) {
          var lowerName = parts.name.toLowerCase();
          if (lowerName.indexOf(lowerTarget) !== -1) partial = el;
        }
      }
      return partial;
    }

    function ensureMainMenuOpen(btn, cb) {
      if (isStale()) return;
      enableMaskIfNeeded();
      var curModelName = readCurrentModelFromButton(btn);
      var btnClosed = btn && btn.getAttribute && btn.getAttribute('aria-expanded') === 'false';
      var st = btnClosed ? { mode: 'closed', items: [] } : inspectOpenModelMenuState(curModelName);
      if (st.mode === 'main') {
        cb(st, '');
        return;
      }
      var retriedReopen = false;
      var startedAt = Date.now();
      var deadline = startedAt + 1800;

      if (st.mode === 'thinking') {
        var backBtn = null;
        for (var i = 0; i < st.items.length; i++) {
          if (isBackToMainMenuItem(getAccessibleItemText(st.items[i]))) {
            backBtn = st.items[i];
            break;
          }
        }
        if (backBtn) {
          var innerBack = backBtn.querySelector ? (backBtn.querySelector('button, [role="button"]') || backBtn) : backBtn;
          safeClick(innerBack);
        } else {
          closeOpenModelMenu();
          setTimeout(function () {
            if (!isStale()) safeClick(btn);
          }, 90);
          retriedReopen = true;
        }
      } else {
        safeClick(btn);
      }

      function poll() {
        if (isStale()) return;
        var stillClosed = btn && btn.getAttribute && btn.getAttribute('aria-expanded') === 'false';
        var cur = stillClosed ? { mode: 'closed', items: [] } : inspectOpenModelMenuState(curModelName);
        if (cur.mode === 'main') {
          cb(cur, '');
          return;
        }
        var elapsed = Date.now() - startedAt;
        if (!retriedReopen && elapsed >= 280) {
          retriedReopen = true;
          if (cur.mode === 'thinking') {
            closeOpenModelMenu();
            setTimeout(function () {
              if (!isStale()) safeClick(btn);
            }, 90);
          } else if (cur.mode === 'closed') {
            safeClick(btn);
          }
        }
        if (Date.now() < deadline) {
          setTimeout(poll, 25);
        } else {
          var firstTxt = cur.items && cur.items[0] ? normalizeModelLabel(cur.items[0].textContent || '').slice(0, 24) : '';
          cb(null, 'main-timeout:mode=' + cur.mode + ',items=' + (cur.items ? cur.items.length : 0) + ',first=' + firstTxt);
        }
      }
      setTimeout(poll, 25);
    }

    function pickThinkingFromSubmenu(subState, curModel) {
      enableMaskIfNeeded();
      var targetEl = findMatchingOption(subState.items, wantThinking, false);
      if (!targetEl || targetEl.disabled || targetEl.getAttribute('aria-disabled') === 'true') {
        finish(false, 'think-not-found:' + wantThinking);
        return;
      }
      safeClick(targetEl);
      var modeNow = finalMode || 'chat';
      setThinkingCache(modeNow, curModel, wantThinking);
      finalThinking = wantThinking;
      setTimeout(function () {
        if (isStale()) return;
        reportModelCatalog({
          mode: modeNow,
          currentModel: curModel,
          currentThinking: wantThinking,
          hasThinkingMenu: true,
          thinkingLevels: subState.thinkingLevels,
        }, true);
        finish(true, 'switched-thinking');
      }, 50);
    }

    function stepThinking(btn, curModel) {
      if (isStale()) return;
      finalModel = curModel;
      var modeNow = finalMode || 'chat';
      if (!wantThinking) {
        finish(true, 'model-only');
        return;
      }
      if (isThinkingCacheValid(modeNow, curModel, wantThinking)) {
        finalThinking = lastVerifiedThinking;
        finish(true, 'already-matched-thinking');
        return;
      }
      var btnClosed = btn && btn.getAttribute && btn.getAttribute('aria-expanded') === 'false';
      var liveMenu = btnClosed ? { mode: 'closed', items: [] } : inspectOpenModelMenuState(curModel);
      if (liveMenu.mode === 'thinking' && liveMenu.thinkingLevels.length > 0) {
        pickThinkingFromSubmenu(liveMenu, curModel);
        return;
      }
      ensureMainMenuOpen(btn, function (mainState, errDetail) {
        if (isStale()) return;
        if (!mainState) {
          finish(false, errDetail || 'main-menu-null');
          return;
        }
        if (!mainState.hasThinkingMenu || !mainState.thinkingEntryEl) {
          clearThinkingCache();
          finalThinking = '';
          reportModelCatalog({
            mode: modeNow,
            currentModel: curModel,
            currentThinking: '',
            hasThinkingMenu: false,
            thinkingLevels: [],
          }, true);
          finish(true, 'no-thinking-menu');
          return;
        }
        if (mainState.currentThinking && sameModelLabel(mainState.currentThinking, wantThinking)) {
          setThinkingCache(modeNow, curModel, mainState.currentThinking);
          finalThinking = mainState.currentThinking;
          reportModelCatalog({
            mode: modeNow,
            currentModel: curModel,
            currentThinking: finalThinking,
            hasThinkingMenu: true,
          }, false);
          finish(true, 'thinking-already-selected');
          return;
        }
        var subStartedAt = Date.now();
        var subRetriedKey = false;
        var subRetriedChild = false;
        safeClick(mainState.thinkingEntryEl);
        var subDeadline = subStartedAt + 1800;
        function pollSub() {
          if (isStale()) return;
          var sub = inspectOpenModelMenuState(curModel);
          if (sub.mode === 'thinking' && sub.thinkingLevels.length > 0) {
            pickThinkingFromSubmenu(sub, curModel);
            return;
          }
          var subElapsed = Date.now() - subStartedAt;
          if (!subRetriedKey && subElapsed >= 450 && sub.mode === 'main') {
            subRetriedKey = true;
            try {
              var entry = mainState.thinkingEntryEl;
              if (entry && entry.focus) entry.focus();
              entry.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, bubbles: true, cancelable: true }));
              entry.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', code: 'ArrowRight', keyCode: 39, bubbles: true, cancelable: true }));
            } catch (ek) {}
          } else if (!subRetriedChild && subElapsed >= 900 && sub.mode === 'main') {
            subRetriedChild = true;
            try {
              var liveMain = inspectOpenModelMenuState(curModel);
              var liveEntry = (liveMain && liveMain.thinkingEntryEl) || mainState.thinkingEntryEl;
              if (liveEntry) {
                var childTarget = liveEntry.querySelector ? (liveEntry.querySelector('button, [role="button"], span, div') || liveEntry) : liveEntry;
                safeClick(childTarget);
              }
            } catch (ec) {}
          }
          if (Date.now() < subDeadline) setTimeout(pollSub, 25);
          else {
            var entryMeta = '';
            try {
              var e0 = mainState.thinkingEntryEl;
              entryMeta = (e0.tagName || '') + '#' + (e0.id || '') + ' role=' + (e0.getAttribute('role') || '') + ' exp=' + (e0.getAttribute('aria-expanded') || '');
            } catch (em) {}
            finish(false, 'sub-timeout:mode=' + sub.mode + ',items=' + (sub.items ? sub.items.length : 0) + ',entry=' + entryMeta);
          }
        }
        setTimeout(pollSub, 25);
      });
    }

    function proceedWithModelAndThinking(btn) {
      if (isStale()) return;
      var curParts = readCurrentModelPartsFromButton(btn);
      var curModel = curParts.model;
      var modeNow = finalMode || 'chat';
      finalModel = curModel;
      if (curParts.thinking) {
        setThinkingCache(modeNow, curModel, curParts.thinking);
      }
      var modelMatches = !wantModel || sameModelLabel(curModel, wantModel);
      var thinkingMatches = !wantThinking || isThinkingCacheValid(modeNow, curModel, wantThinking);
      if (modelMatches && thinkingMatches) {
        finalThinking = wantThinking ? lastVerifiedThinking : '';
        finish(true, 'already-matched-both');
        return;
      }
      if (modelMatches) {
        stepThinking(btn, curModel);
        return;
      }
      ensureMainMenuOpen(btn, function (mainState, errDetail) {
        if (isStale()) return;
        if (!mainState) {
          finish(false, errDetail || 'main-menu-null-model');
          return;
        }
        var targetEl = findMatchingOption(mainState.items, wantModel, true);
        if (!targetEl || isModelItemLocked(targetEl, wantModel, curModel)) {
          // Account catalog changed, model not found, or tier is locked (never trigger upsell popup).
          finish(false, !targetEl ? ('model-not-found:' + wantModel) : ('model-locked:' + wantModel));
          return;
        }
        safeClick(targetEl);
        var settleDeadline = Date.now() + 1800;
        function waitModelSettled() {
          if (isStale()) return;
          var updatedBtn = findModelTriggerButton() || btn;
          var updatedModel = readCurrentModelFromButton(updatedBtn);
          if (sameModelLabel(updatedModel, wantModel)) {
            if (!sameModelLabel(lastVerifiedThinkingModel, updatedModel) || lastVerifiedThinkingMode !== modeNow) {
              clearThinkingCache();
            }
            reportModelCatalog({ mode: modeNow, currentModel: updatedModel }, true);
            stepThinking(updatedBtn, updatedModel);
            return;
          }
          if (Date.now() < settleDeadline) setTimeout(waitModelSettled, 25);
          else {
            clearThinkingCache();
            stepThinking(updatedBtn, updatedModel || wantModel);
          }
        }
        setTimeout(waitModelSettled, 35);
      });
    }

    var btnStart = Date.now();
    function waitBtn() {
      if (isStale()) return;
      var btn = findModelTriggerButton();
      if (!btn) {
        if (Date.now() - btnStart < 2500) setTimeout(waitBtn, 35);
        else finish(false, 'no-btn');
        return;
      }
      var tabs = findModeTabs();
      finalMode = tabs.hasTaskMode ? tabs.activeMode : (wantMode || 'chat');
      if (wantMode && tabs.hasTaskMode && tabs.activeMode !== wantMode) {
        enableMaskIfNeeded();
        var targetTab = wantMode === 'task' ? tabs.taskTab : tabs.chatTab;
        safeClick(targetTab);
        var tabDeadline = Date.now() + 1500;
        function waitTabSwitched() {
          if (isStale()) return;
          var sel = targetTab && targetTab.getAttribute && targetTab.getAttribute('aria-selected') === 'true';
          if (sel) {
            finalMode = wantMode;
            clearThinkingCache();
            // Clear stale cached composer/editor handles when switching between Chat and Task tabs.
            markedEditor = null;
            markedComposer = null;
            setTimeout(function () {
              if (!isStale()) proceedWithModelAndThinking(findModelTriggerButton() || btn);
            }, 40);
            return;
          }
          if (Date.now() < tabDeadline) setTimeout(waitTabSwitched, 25);
          else {
            clearThinkingCache();
            proceedWithModelAndThinking(findModelTriggerButton() || btn);
          }
        }
        setTimeout(waitTabSwitched, 25);
        return;
      }
      proceedWithModelAndThinking(btn);
    }
    waitBtn();
  }
  function guardedSelectModelAndThinking(targetModel, targetThinking, callbackToken, onDoneCb, targetMode) {
    try {
      return implSelectModelAndThinking(targetModel, targetThinking, callbackToken, onDoneCb, targetMode);
    } catch (e) {
      modelSwitchInFlight = false;
      var tokenNum = typeof callbackToken === 'number' ? callbackToken : 0;
      try {
        if (tokenNum > 0 && window.AndroidBridge && typeof window.AndroidBridge.onModelSwitchResult === 'function') {
          window.AndroidBridge.onModelSwitchResult(tokenNum, false, '', '', '', 'js-error');
        }
      } catch (e2) {}
      try {
        if (typeof onDoneCb === 'function') onDoneCb(false);
      } catch (e3) {}
    }
  }
  window.__geminiSelectModelAndThinking = guardedSelectModelAndThinking;
// === MODULE: 06_bootstrap_and_observer.js ===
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
})();
