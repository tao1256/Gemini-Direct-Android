(function () {
  try {
    if (window.top !== window) return;
    /* Gemini only. The app's other pages (Google sign-in) never report ready. */
    var hst = (location.hostname || '').toLowerCase();
    if (hst !== 'gemini.google.com' && !/\.gemini\.google\.com$/.test(hst)) return;
    if (window._webminiReadyWatch) return;
    window._webminiReadyWatch = true;
    var sent = false,
      started = Date.now(),
      composerSince = 0,
      mo = null,
      iv = 0,
      rafPending = false;
    function fire() {
      if (sent) return;
      sent = true;
      if (iv) {
        clearInterval(iv);
        iv = 0;
      }
      if (mo) {
        try { mo.disconnect(); } catch (e) {}
        mo = null;
      }
      try {
        if (window.__geminiRunDomPass) window.__geminiRunDomPass();
      } catch (e) {}
      try {
        if (window.AndroidBridge && window.AndroidBridge.pageReady) window.AndroidBridge.pageReady();
      } catch (e) {}
    }
    function vis(el) {
      try {
        var r = el && el.getClientRects();
        /* rendered AND non-zero size: a hidden or collapsed element still has a node. */
        return !!(r && r.length && r[0].height > 0 && r[0].width > 0);
      } catch (e) {
        return false;
      }
    }
    function composer() {
      /* Gemini's prompt box is a Quill editor inside <rich-textarea>. */
      return (
        document.querySelector('rich-textarea .ql-editor[contenteditable="true"]') ||
        document.querySelector('div[contenteditable="true"][role="textbox"]') ||
        document.querySelector('rich-textarea')
      );
    }
    function tick() {
      if (sent) return true;
      var now = Date.now();
      if (now - started > 8000) {
        fire();
        return true;
      }
      try {
        if (vis(composer())) {
          /* Two painted frames (~60ms) let the page's own theme settle before the
             loading screen dissolves out — eliminates ~300ms of artificial waiting. */
          if (!composerSince) composerSince = now;
          if (now - composerSince >= 60) {
            fire();
            return true;
          }
        } else {
          composerSince = 0;
        }
      } catch (e) {}
      return false;
    }
    if (typeof MutationObserver !== 'undefined') {
      try {
        mo = new MutationObserver(function () {
          if (sent || rafPending) return;
          rafPending = true;
          var sched = window.requestAnimationFrame || function (fn) { setTimeout(fn, 16); };
          sched(function () {
            rafPending = false;
            tick();
          });
        });
        mo.observe(document.documentElement || document, { childList: true, subtree: true });
      } catch (e) {}
    }
    iv = setInterval(function () {
      if (tick() && iv) {
        clearInterval(iv);
        iv = 0;
      }
    }, 50);
  } catch (e) {}
})();
