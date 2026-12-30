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
