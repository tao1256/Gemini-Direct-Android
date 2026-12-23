(function () {
  /* 0. Early TLS/H2 preconnect for Gemini critical companion origins at DOCUMENT_START */
  try {
    if (window.top === window && /(^|\.)gemini\.google\.com$/i.test(location.hostname || '')) {
      var insertPreconnect = function () {
        if (window.__webminiPreconnected) return true;
        var targetHead = document.head || document.documentElement;
        if (!targetHead) return false;
        window.__webminiPreconnected = true;
        var pcHosts = [
          'https://www.gstatic.com',
          'https://lh3.googleusercontent.com',
          'https://signaler-pa.clients6.google.com',
        ];
        for (var p = 0; p < pcHosts.length; p++) {
          var l = document.createElement('link');
          l.rel = 'preconnect';
          l.href = pcHosts[p];
          l.crossOrigin = 'anonymous';
          targetHead.appendChild(l);
        }
        return true;
      };
      if (!insertPreconnect()) {
        var onReadyPc = function () {
          if (insertPreconnect()) {
            document.removeEventListener('readystatechange', onReadyPc);
            document.removeEventListener('DOMContentLoaded', onReadyPc);
          }
        };
        document.addEventListener('readystatechange', onReadyPc);
        document.addEventListener('DOMContentLoaded', onReadyPc);
      }
    }
  } catch (e) {}
  function dbg(m) {
    try {
      var b = window.AndroidBridge;
      if (b && b.debugLog) b.debugLog(String(m));
    } catch (e) {}
  }
  /* 1. navigator.share -> system share sheet / clipboard */ try {
    if (!window._shareOverridden) {
      window._shareOverridden = true;
      navigator.share = function (data) {
        try {
          var b = window.AndroidBridge;
          var d = data || {};
          var files = d.files && d.files.length ? d.files : null;
          var bm = b
            ? (b.shareText ? 'S' : '') +
              (b.shareFile ? 'F' : '') +
              (b.copyToClipboard ? 'C' : '') +
              (b.debugLog ? 'D' : '')
            : 'none';
          dbg(
            'share called: files=' +
              (files ? files.length : 0) +
              ' text=' +
              (d.text ? 'yes' : 'no') +
              ' url=' +
              (d.url ? 'yes' : 'no') +
              ' bridge=' +
              bm,
          );
          if (!b) return Promise.reject(new Error('No share support'));
          if (files && files.length === 1 && b.shareFile) {
            dbg('dispatching shareFile');
            var f = files[0];
            var fr = new FileReader();
            fr.onloadend = function () {
              try {
                b.shareFile(
                  String(d.title || d.text || f.name || ''),
                  String(fr.result),
                  String(f.name || 'file'),
                  String(f.type || ''),
                );
              } catch (e) {}
            };
            fr.onerror = function () {
              try {
                dbg('share: file read failed');
              } catch (e) {}
              try {
                if (d.text) b.copyToClipboard(String(d.text));
              } catch (e) {}
            };
            fr.readAsDataURL(f);
            return Promise.resolve();
          }
          if (files && files.length > 1)
            return Promise.reject(new Error('Multiple files not supported'));
          if ((d.text || d.url) && b.shareText) {
            dbg('dispatching shareText');
            b.shareText(String(d.text || ''), String(d.url || ''));
            return Promise.resolve();
          }
          if (d.text && b.copyToClipboard) {
            b.copyToClipboard(String(d.text));
            return Promise.resolve();
          }
          return Promise.reject(new Error('Nothing to share'));
        } catch (e) {
          return Promise.reject(e);
        }
      };
      navigator.canShare = function (data) {
        try {
          var d = data || {};
          if (d.files && d.files.length) return d.files.length === 1;
          return !!(d.text || d.url || d.title);
        } catch (e) {
          return false;
        }
      };
      try {
        navigator.share.toString = function () {
          return 'function share() { [native code] }';
        };
      } catch (e) {}
      try {
        navigator.canShare.toString = function () {
          return 'function canShare() { [native code] }';
        };
      } catch (e) {}
    }
  } catch (e) {}
  /* 2. document.execCommand('copy') fallback */ try {
    if (!window._execOverridden) {
      window._execOverridden = true;
      var origExec = document.execCommand.bind(document);
      document.execCommand = function (cmd, showUI, value) {
        if (cmd === 'copy') {
          var sel = window.getSelection();
          if (sel && sel.toString()) {
            try {
              if (window.AndroidBridge) window.AndroidBridge.copyToClipboard(sel.toString());
            } catch (e) {}
            return true;
          }
        }
        return origExec(cmd, showUI, value);
      };
    }
  } catch (e) {}
  /* 3. blob lifetime keeper (capped: 16 blobs / 128MB; NEVER revokes an active URL the page hasn't revoked) */ try {
    if (!window._blobKeep) {
      window._blobKeep = true;
      var origCreate = URL.createObjectURL;
      var origRevoke = URL.revokeObjectURL;
      var store = {};
      var revokedPending = {};
      var order = [];
      var total = 0;
      function evict() {
        try {
          while (order.length > 16 || total > 134217728) {
            var u = order.shift();
            if (u === undefined) break;
            var blob = store[u];
            if (blob && blob.size) total = Math.max(0, total - blob.size);
            delete store[u];
            if (revokedPending[u]) {
              delete revokedPending[u];
              try {
                origRevoke.call(URL, u);
              } catch (e) {}
            }
          }
        } catch (e) {}
      }
      URL.createObjectURL = function (blob) {
        var u = origCreate.call(URL, blob);
        try {
          // Do not cache blobs >128MB in the bounded keeper (and never revoke active blobs).
          if (!blob || !(blob.size > 134217728)) {
            store[u] = blob;
            order.push(u);
            if (blob && blob.size) total += blob.size;
            evict();
          }
        } catch (e) {}
        webminiRelayUp(u, blob);
        return u;
      };
      URL.revokeObjectURL = function (u) {
        if (!store[u]) {
          try { origRevoke.call(URL, u); } catch (e) {}
          return;
        }
        revokedPending[u] = true;
        setTimeout(function () {
          try {
            var blob = store[u];
            if (blob) {
              if (blob.size) total = Math.max(0, total - blob.size);
              delete store[u];
            }
            var i = order.indexOf(u);
            if (i >= 0) order.splice(i, 1);
            if (revokedPending[u]) {
              delete revokedPending[u];
              origRevoke.call(URL, u);
            }
          } catch (e) {}
        }, 120000);
      };
      window.__webminiBlobs = store;
    }
  } catch (e) {}
  /* 4. blob download interception: prototype click + capture listener */ function webminiMakeTransferId() {
    return Date.now().toString(36) + '_' + Math.random().toString(36).slice(2, 10);
  }
  function webminiSendChunks(
    name,
    mime,
    b64,
  ) {
    try {
      var b = window.AndroidBridge;
      if (!b) return false;
      if (!b.onBlobChunk) {
        if (b.onBlobDownload) b.onBlobDownload(String(name), 'data:' + mime + ';base64,' + b64);
        return true;
      }
      var transferId = webminiMakeTransferId();
      var CH = 262144;
      var total = Math.ceil(b64.length / CH);
      if (total < 1) total = 1;
      for (var i = 0; i < total; i++) {
        b.onBlobChunk(
          transferId,
          String(name),
          String(mime),
          i,
          total,
          b64.substring(i * CH, Math.min((i + 1) * CH, b64.length)),
        );
      }
      return true;
    } catch (e) {
      return false;
    }
  }
  function webminiFindBlob(href) {
    try {
      var st = window.__webminiBlobs;
      if (st && st[href]) return st[href];
      var rl = window.__webminiRelay;
      if (rl && rl[href]) return rl[href];
      for (var i = 0; i < window.frames.length; i++) {
        try {
          var fs = window.frames[i].__webminiBlobs;
          if (fs && fs[href]) return fs[href];
        } catch (e) {}
      }
      try {
        var ps = window.parent.__webminiBlobs;
        if (ps && ps[href]) return ps[href];
      } catch (e) {}
      return null;
    } catch (e) {
      return null;
    }
  }
  function webminiSendDataUrl(name, dataUrl) {
    try {
      var b = window.AndroidBridge;
      if (!b) return false;
      var comma = dataUrl.indexOf(',');
      if (comma < 0) return false;
      var meta = dataUrl.substring(5, comma);
      var semi = meta.indexOf(';');
      var mime = semi > 0 ? meta.substring(0, semi) : 'application/octet-stream';
      return webminiSendChunks(name, mime, dataUrl.substring(comma + 1));
    } catch (e) {
      return false;
    }
  }
  /* 4a. Gemini: blobs made in sandboxed (null-origin) frames.
   * Gemini builds its exports and generated files inside sandboxed iframes, so
   * the blob URL is blob:null/<id> and only a frame with a null origin can
   * fetch it. Every frame therefore passes each new Blob object up to the top
   * frame (postMessage clones a Blob by reference, not by copying the bytes).
   * The top frame keeps the clones in window.__webminiRelay (capped like the
   * keeper store), so a download started from the top page, or from the native
   * download listener, can still read a blob it could never fetch. Without the
   * relay such a download ends in a failed fetch. */
  function webminiIsTop() {
    try {
      return window.top === window;
    } catch (e) {
      return false;
    }
  }
  function webminiRelayUp(u, blob) {
    try {
      if (webminiIsTop() || !blob || typeof blob.size !== 'number') return;
      window.parent.postMessage({ __webminiBlob: 1, url: String(u), blob: blob }, '*');
    } catch (e) {}
  }
  function webminiRelayPut(u, blob) {
    try {
      var rl = window.__webminiRelay;
      var ord = window.__webminiRelayOrder;
      if (!rl || !ord) return;
      if (rl[u]) return;
      rl[u] = blob;
      ord.push(u);
      window.__webminiRelayTotal = (window.__webminiRelayTotal || 0) + (blob.size || 0);
      while (ord.length > 16 || window.__webminiRelayTotal > 134217728) {
        var old = ord.shift();
        if (old === undefined) break;
        if (rl[old] && rl[old].size) window.__webminiRelayTotal -= rl[old].size;
        delete rl[old];
      }
    } catch (e) {}
  }
  /* Last resort for a blob nobody could read: fetch it from a sandboxed frame of our
   * own. All null origins may read each other's blob: URLs. cb gets a data URL or null.
   * A page whose policy blocks the frame's inline script never answers, so the wait is short. */
  function webminiSandboxFetch(url, cb, timeoutMs) {
    var finished = false;
    var booted = false;
    var frame = null;
    var timer = null;
    var bootTimer = null;
    function done(v) {
      if (finished) return;
      finished = true;
      try {
        window.removeEventListener('message', onMsg);
      } catch (e) {}
      try {
        document.removeEventListener('securitypolicyviolation', onCsp);
      } catch (e) {}
      try {
        if (timer) clearTimeout(timer);
      } catch (e) {}
      try {
        if (bootTimer) clearTimeout(bootTimer);
      } catch (e) {}
      try {
        if (frame && frame.parentNode) frame.parentNode.removeChild(frame);
      } catch (e) {}
      try {
        cb(v);
      } catch (e) {}
    }
    function onCsp(ev) {
      try {
        if (frame && ev && ev.target === frame) done(null);
      } catch (e) {}
    }
    function onMsg(ev) {
      try {
        var d = ev.data;
        if (!d || d.__webminiSandboxRead !== 1 || !frame || !frame.contentWindow || ev.source !== frame.contentWindow) return;
        if (d.booted === 1) {
          booted = true;
          if (bootTimer) {
            clearTimeout(bootTimer);
            bootTimer = null;
          }
          return;
        }
        done(typeof d.dataUrl === 'string' && d.dataUrl.indexOf('data:') === 0 ? d.dataUrl : null);
      } catch (e) {
        done(null);
      }
    }
    try {
      window.addEventListener('message', onMsg);
      document.addEventListener('securitypolicyviolation', onCsp);
      frame = document.createElement('iframe');
      frame.setAttribute('sandbox', 'allow-scripts');
      frame.style.display = 'none';
      frame.onload = function () {
        if (!booted && !finished) {
          bootTimer = setTimeout(function () {
            if (!booted) done(null);
          }, 200);
        }
      };
      var code =
        'try{parent.postMessage({__webminiSandboxRead:1,booted:1},"*");}catch(e){}' +
        'function send(v){try{parent.postMessage({__webminiSandboxRead:1,dataUrl:v},"*");}catch(e){}}' +
        'try{fetch(' +
        JSON.stringify(String(url)) +
        ').then(function(r){return r.blob();}).then(function(b){' +
        'var fr=new FileReader();fr.onloadend=function(){send(String(fr.result||""));};' +
        'fr.onerror=function(){send("");};fr.readAsDataURL(b);}).catch(function(){send("");});}' +
        'catch(e){send("");}';
      frame.srcdoc = '<scr' + 'ipt>' + code.replace(/</g, '\\u003c') + '</scr' + 'ipt>';
      (document.body || document.documentElement).appendChild(frame);
      timer = setTimeout(function () {
        done(null);
      }, timeoutMs || 5000);
    } catch (e) {
      done(null);
    }
  }
  /* Reads a blob: URL into a data URL for the app: the keeper store and the relay
   * first, then a plain fetch, then the sandboxed frame. cb gets the data URL or null.
   * Used by the app's native download listener and the image menu. */
  function webminiReadBlob(url, cb) {
    var finished = false;
    function finish(v) {
      if (finished) return;
      finished = true;
      try {
        cb(v);
      } catch (e) {}
    }
    function read(b) {
      try {
        var fr = new FileReader();
        fr.onloadend = function () {
          finish(typeof fr.result === 'string' && fr.result ? fr.result : null);
        };
        fr.onerror = function () {
          finish(null);
        };
        fr.readAsDataURL(b);
      } catch (e) {
        finish(null);
      }
    }
    function viaSandbox() {
      webminiSandboxFetch(url, finish);
    }
    try {
      var kept = webminiFindBlob(url);
      if (kept) return read(kept);
      fetch(url)
        .then(function (r) {
          return r.blob();
        })
        .then(read)
        .catch(viaSandbox);
    } catch (e) {
      viaSandbox();
    }
  }
  try {
    if (!window.__webminiRelayInstalled) {
      window.__webminiRelayInstalled = true;
      window.__webminiReadBlob = webminiReadBlob;
      if (webminiIsTop()) {
        window.__webminiRelay = {};
        window.__webminiRelayOrder = [];
        window.__webminiRelayTotal = 0;
      }
      var lastMsgDlAt = 0;
      var lastMsgPrintAt = 0;
      function isAllowedFrameOrigin(origin) {
        if (origin === 'null') return true; // Gemini sandboxed export/Canvas iframes have opaque origin
        if (typeof origin !== 'string' || origin.indexOf('https://') !== 0) return false;
        var host = origin.slice(8).split('/')[0].split(':')[0].toLowerCase();
        return (
          host === 'google.com' ||
          host.slice(-11) === '.google.com' ||
          host === 'googleusercontent.com' ||
          host.slice(-22) === '.googleusercontent.com' ||
          host === 'gstatic.com' ||
          host.slice(-12) === '.gstatic.com'
        );
      }
      window.addEventListener('message', function (ev) {
        try {
          if (!ev || !ev.source || ev.source === window) return;
          if (!isAllowedFrameOrigin(ev.origin)) return;
          var d = ev.data;
          if (!d || typeof d !== 'object') return;
          if (d.__webminiBlob === 1) {
            if (typeof d.url !== 'string' || d.url.indexOf('blob:') !== 0) return;
            if (!(d.blob instanceof Blob) || d.blob.size > 125829120) return;
            if (webminiIsTop()) webminiRelayPut(d.url, d.blob);
            else window.parent.postMessage(d, '*');
          } else if (d.__webminiDownload === 1) {
            /* A download from a frame without the bridge: the top frame sends it (throttled, size-capped & gesture-gated for null origin). */
            if (typeof d.name !== 'string' || !(d.blob instanceof Blob) || d.blob.size > 125829120) return;
            if (ev.origin === 'null' && navigator.userActivation && !navigator.userActivation.isActive) return;
            if (!webminiIsTop()) {
              window.parent.postMessage(d, '*');
              return;
            }
            var nowDl = Date.now();
            if (nowDl - lastMsgDlAt < 800) return;
            lastMsgDlAt = nowDl;
            var fr = new FileReader();
            fr.onloadend = function () {
              try {
                webminiSendDataUrl(d.name || 'download', String(fr.result));
              } catch (e) {}
            };
            fr.readAsDataURL(d.blob);
          } else if (d.__webminiPrint === 1) {
            /* window.print() from a frame without the bridge: the top frame asks the app. */
            if (ev.origin === 'null' && navigator.userActivation && !navigator.userActivation.isActive) return;
            if (!webminiIsTop()) {
              window.parent.postMessage(d, '*');
              return;
            }
            var nowPr = Date.now();
            if (nowPr - lastMsgPrintAt < 1500) return;
            lastMsgPrintAt = nowPr;
            var pb = window.AndroidBridge;
            if (pb && pb.onPrintRequested) pb.onPrintRequested();
          }
        } catch (e) {}
      });
    }
  } catch (e) {}
  function webminiFetchBlob(href, name, retry, retries) {
    try {
      dbg('blob download: ' + name);
      var blobObj = webminiFindBlob(href);
      if (!blobObj && href.indexOf('blob:null') === 0 && (retries || 0) < 4) {
        /* An opaque-origin blob from a sandboxed frame may still be on its way up. */
        setTimeout(function () {
          webminiFetchBlob(href, name, retry, (retries || 0) + 1);
        }, 250);
        return;
      }
      if (blobObj && !window.AndroidBridge && !webminiIsTop()) {
        dbg('blob download relayed to the top frame');
        try {
          window.parent.postMessage({ __webminiDownload: 1, name: String(name || 'download'), blob: blobObj }, '*');
          return;
        } catch (e) {}
      }
      if (blobObj) {
        dbg('blob from store: ' + (blobObj.size || '?') + ' bytes');
        var fr = new FileReader();
        fr.onloadend = function () {
          try {
            dbg('blob read ok');
            if (!webminiSendDataUrl(name || 'download', String(fr.result)) && retry) retry();
          } catch (e) {}
        };
        fr.onerror = function () {
          dbg('blob read failed');
          if (retry) retry();
        };
        fr.readAsDataURL(blobObj);
        return;
      }
      dbg('blob store miss -> async fetch');
      fetch(href)
        .then(function (r) {
          return r.blob();
        })
        .then(function (b) {
          dbg('blob fetch ok: ' + b.size + ' bytes');
          if (!window.AndroidBridge && !webminiIsTop()) {
            try {
              window.parent.postMessage({ __webminiDownload: 1, name: String(name || 'download'), blob: b }, '*');
              return;
            } catch (e) {}
          }
          var fr = new FileReader();
          fr.onloadend = function () {
            try {
              dbg('blob read ok');
              if (!webminiSendDataUrl(name || 'download', String(fr.result)) && retry) retry();
            } catch (e) {}
          };
          fr.onerror = function () {
            dbg('blob read failed');
            if (retry) retry();
          };
          fr.readAsDataURL(b);
        })
        .catch(function (e) {
          dbg('blob fetch failed');
          webminiSandboxFetch(href, function (dataUrl) {
            if (dataUrl && webminiSendDataUrl(name || 'download', dataUrl)) {
              dbg('blob sandbox ok');
            } else if (retry) {
              retry();
            }
          });
        });
    } catch (e) {
      dbg('blob hook error');
      if (retry) retry();
    }
  }
  try {
    if (!window._dlHook) {
      window._dlHook = true;
      var origClick = HTMLAnchorElement.prototype.click;
      var clickBypass = typeof WeakSet === 'function' ? new WeakSet() : null;
      HTMLAnchorElement.prototype.click = function () {
        try {
          if (clickBypass && clickBypass.has(this)) {
            return origClick.apply(this, arguments);
          }
          var href = this.href || '';
          if (href.indexOf('blob:') === 0 && this.hasAttribute('download')) {
            var self = this,
              args = arguments;
            webminiFetchBlob(href, this.getAttribute('download') || 'download', function () {
              if (clickBypass) clickBypass.add(self);
              try {
                origClick.apply(self, args);
              } catch (e) {
              } finally {
                if (clickBypass) clickBypass.delete(self);
              }
            });
            return;
          }
        } catch (e) {}
        return origClick.apply(this, arguments);
      };
      document.addEventListener(
        'click',
        function (ev) {
          try {
            var t = ev && ev.target && ev.target.closest ? ev.target.closest('a[download]') : null;
            if (t) {
              if (clickBypass && clickBypass.has(t)) return;
              var href = t.href || '';
              if (href.indexOf('blob:') === 0) {
                var b3 = window.AndroidBridge;
                if (b3 && b3.onBlobChunk) {
                  try {
                    ev.preventDefault();
                    ev.stopPropagation();
                  } catch (e2) {}
                }
                webminiFetchBlob(href, t.getAttribute('download') || 'download', null);
              }
            }
          } catch (e) {}
        },
        true,
      );
    }
  } catch (e) {}
  /* 4b. window.print(): the WebView ignores it. Gemini's "Download PDF" (conversation menu)
   * ends in window.print(), so it is routed to the app, which opens the system print
   * dialog ("Save as PDF"). A frame without the bridge asks the top frame by postMessage. */
  try {
    if (!window.__webminiPrintHooked) {
      window.__webminiPrintHooked = true;
      window.print = function () {
        var pb = window.AndroidBridge;
        if (pb && pb.onPrintRequested) {
          try {
            pb.onPrintRequested();
            return;
          } catch (e) {}
        }
        try {
          window.parent.postMessage({ __webminiPrint: 1 }, '*');
        } catch (e) {}
      };
    }
  } catch (e) {}
  /* 4c. Gemini's "Download PDF" builds the document in an iframe that the page creates itself
   * (no src, appended right after the tap) and prints from that frame. The WebView ignores
   * print() and the frame never got this script (a script-made about:blank frame is not
   * matched by the document-start rule), so nothing happened. The top frame hooks the
   * iframe's contentWindow / contentDocument getters: the first time the page reaches into
   * a same-origin iframe, that frame's print() is replaced. The replacement sends the
   * frame's HTML to the app (chunked, like a download), which prints it from an off-screen
   * WebView. A frame that cannot be read falls back to printing the main page. */
  function webminiPrintFrame(w) {
    try {
      var doc = w.document;
      var root = doc && doc.documentElement;
      var html = root ? root.outerHTML : '';
      var css = '';
      try {
        var sheets = doc.adoptedStyleSheets || [];
        for (var i = 0; i < sheets.length; i++) {
          var rules = sheets[i].cssRules;
          for (var j = 0; j < rules.length; j++) css += rules[j].cssText + '\n';
        }
      } catch (e) {}
      if (css) {
        var safeCss = css.replace(/<\/style/gi, '<\\/style');
        html = html.replace(/<\/head>/i, function () {
          return '<style>' + safeCss + '</style></head>';
        });
      }
      var dt = '';
      try {
        if (doc.doctype) dt = new XMLSerializer().serializeToString(doc.doctype);
      } catch (e) {}
      var pb = window.AndroidBridge;
      if (html.length < 50 || !pb) {
        if (pb && pb.onPrintRequested) pb.onPrintRequested();
        return;
      }
      var fr = new FileReader();
      fr.onloadend = function () {
        try {
          var ok = typeof fr.result === 'string' && webminiSendDataUrl('__webmini_print__.html', fr.result);
          if (!ok && window.AndroidBridge && window.AndroidBridge.onPrintRequested) {
            window.AndroidBridge.onPrintRequested();
          }
        } catch (e) {}
      };
      fr.readAsDataURL(new Blob([dt + html], { type: 'text/html' }));
    } catch (e) {
      try {
        var b = window.AndroidBridge;
        if (b && b.onPrintRequested) b.onPrintRequested();
      } catch (e2) {}
    }
  }
  try {
    if (window.top === window && !window.__webminiFramePrintHooked && window.HTMLIFrameElement) {
      window.__webminiFramePrintHooked = true;
      var webminiHookFrame = function (w) {
        try {
          if (!w || w === window || w.__webminiFramePrintHooked) return;
          w.__webminiFramePrintHooked = true;
          w.print = function () {
            webminiPrintFrame(w);
          };
        } catch (e) {
          /* a cross-origin frame cannot be touched */
        }
      };
      ['contentWindow', 'contentDocument'].forEach(function (prop) {
        var d = Object.getOwnPropertyDescriptor(HTMLIFrameElement.prototype, prop);
        if (!d || !d.get) return;
        Object.defineProperty(HTMLIFrameElement.prototype, prop, {
          configurable: true,
          enumerable: d.enumerable,
          get: function () {
            var v = d.get.call(this);
            try {
              webminiHookFrame(prop === 'contentWindow' ? v : v && v.defaultView);
            } catch (e) {}
            return v;
          },
        });
      });
    }
  } catch (e) {}
  /* 5. window.open — NO HOOK. An earlier debug-only hook here     * (dbg('window.open: '+url) before origOpen.apply) broke the     * user-gesture context that WebView needs for onCreateWindow     * to fire. The toast appeared but the popup was never     * created, so external links (X, Reddit, LinkedIn) never     * reached the user's default browser. Routing now happens     * entirely in the popup's shouldOverrideUrlLoading via     * openUrlInBrowser — same as the official release. */ /* 6. beacon: proves the script is running (main frame, once per load) */ try {
    if (window.top === window && !window.__webminiBeacon) {
      window.__webminiBeacon = true;
      dbg('overrides active (main frame)');
    }
  } catch (e) {}
  try {
    /* Top frame only: ShareHandler reads it there. A subtree observer with attributes and
     * characterData in every iframe only cost CPU during streaming. */
    if (window.top === window && !window.__webminiLoad) {
      var L = { lastMut: Date.now(), lastStart: Date.now(), n: 0 };
      window.__webminiLoad = L;
      var origFetch = window.fetch;
      if (origFetch) {
        window.fetch = function () {
          L.lastStart = Date.now();
          return origFetch.apply(window, arguments);
        };
      }
      var origOpen = XMLHttpRequest.prototype.open;
      XMLHttpRequest.prototype.open = function () {
        L.lastStart = Date.now();
        return origOpen.apply(this, arguments);
      };
      var mo = new MutationObserver(function (muts) {
        L.n += muts.length;
        L.lastMut = Date.now();
      });
      mo.observe(document, {
        childList: true,
        subtree: true,
      });
      // Only needed during initial cold-start share settle window; disconnect after 30s for 0% ongoing overhead.
      setTimeout(function () {
        try { mo.disconnect(); } catch (e) {}
      }, 30000);
    }
  } catch (e) {}
})();
