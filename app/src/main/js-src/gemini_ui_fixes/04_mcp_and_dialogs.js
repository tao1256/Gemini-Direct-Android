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
