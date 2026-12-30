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
