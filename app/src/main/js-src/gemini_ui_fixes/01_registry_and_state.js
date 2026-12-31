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
