package com.example.engine

import org.json.JSONObject

internal object ExtensionJsShims {

    fun buildDnrHookJs(dnrRulesJson: String): String {
        return """
      if (!window.__atDnrHooksInstalled) {
        window.__atDnrHooksInstalled = true;
        var __dnrRules = $dnrRulesJson;
        var __applyDnr = function(rawUrl, resType) {
          try {
            if (!rawUrl || typeof rawUrl !== 'string') return rawUrl;
            if (!/^https?:\/\//i.test(rawUrl)) return rawUrl;
            var cur = rawUrl;
            for (var i = 0; i < __dnrRules.length; i++) {
              var r = __dnrRules[i];
              if (r.resourceTypes && r.resourceTypes.length > 0 && r.resourceTypes.indexOf(resType) === -1) continue;
              var re;
              try { re = new RegExp(r.regexFilter, 'i'); } catch(_) { continue; }
              if (!re.test(cur)) continue;
              var u = new URL(cur);
              var qp = r.queryParams || {};
              var keys = Object.keys(qp);
              var changed = false;
              for (var j = 0; j < keys.length; j++) {
                var k = keys[j];
                var v = String(qp[k]);
                if (u.searchParams.get(k) !== v) {
                  u.searchParams.set(k, v);
                  changed = true;
                }
              }
              if (changed) cur = u.toString();
            }
            return cur;
          } catch(e) { return rawUrl; }
        };

        if (window !== window.top) {
          var rewrittenSelf = __applyDnr(String(window.location.href || ''), 'sub_frame');
          if (rewrittenSelf && rewrittenSelf !== window.location.href) {
            var __didRedir = false;
            try { __didRedir = sessionStorage.getItem('__atDnrDone') === rewrittenSelf; } catch(_){}
            if (!__didRedir) {
              try { sessionStorage.setItem('__atDnrDone', rewrittenSelf); } catch(_){}
              try { window.location.replace(rewrittenSelf); return; } catch(e){}
            }
          }
        }

        try {
          var srcDesc = Object.getOwnPropertyDescriptor(HTMLIFrameElement.prototype, 'src');
          if (srcDesc && srcDesc.set) {
            var origSet = srcDesc.set;
            Object.defineProperty(HTMLIFrameElement.prototype, 'src', {
              configurable: true,
              enumerable: srcDesc.enumerable,
              get: srcDesc.get,
              set: function(val) {
                return origSet.call(this, __applyDnr(String(val || ''), 'sub_frame'));
              }
            });
          }
        } catch(e){}

        try {
          var origSetAttr = Element.prototype.setAttribute;
          Element.prototype.setAttribute = function(name, value) {
            if (this instanceof HTMLIFrameElement && String(name).toLowerCase() === 'src') {
              value = __applyDnr(String(value || ''), 'sub_frame');
            }
            return origSetAttr.call(this, name, value);
          };
        } catch(e){}
      }
        """.trimIndent()
    }

    fun buildFetchAndWorkerFallbackJs(isBackground: Boolean = false, bgExtId: String = ""): String {
        val bgFlag = if (isBackground) "true" else "false"
        val bgExtQuoted = JSONObject.quote(bgExtId)
        return """
      if (!window.__atReadExtAssetBytes) {
        window.__atReadExtAssetBytes = function(urlStr) {
          var B = window.__AT_EXT_BRIDGE__;
          if (!B || !B.readAssetMeta || !B.readAssetChunk) return null;
          var m = /^https:\/\/ext-assets\.local\/([^\/]+)\/(.+)${'$'}/i.exec(urlStr);
          if (!m) return null;
          var extId = m[1];
          var relPath = m[2].split('?')[0].split('#')[0];
          var meta = JSON.parse(B.readAssetMeta(extId, relPath) || '{}');
          if (!meta.ok) return null;
          var total = Number(meta.size || 0);
          var chunkSize = Number(meta.chunkSize || 262144);
          var out = new Uint8Array(total);
          var offset = 0;
          while (offset < total) {
            var b64 = B.readAssetChunk(extId, relPath, offset, chunkSize);
            if (!b64) break;
            var bin = atob(b64);
            for (var i = 0; i < bin.length && (offset + i) < total; i++) {
              out[offset + i] = bin.charCodeAt(i);
            }
            offset += bin.length;
            if (bin.length === 0) break;
          }
          return { bytes: out, mime: meta.mimeType || 'application/octet-stream' };
        };
      }

      if (!window.__atScopedWorker && typeof window.Worker === 'function') {
        var __OrigWorker = window.Worker;
        var __AtWorker = function(scriptURL, options) {
          try {
            var u = typeof scriptURL === 'string' ? scriptURL : ((scriptURL && (scriptURL.href || scriptURL.url)) || String(scriptURL || ''));
            var m = /^https:\/\/ext-assets\.local\/([^\/]+)\/(.+)${'$'}/i.exec(u);
            var B = window.__AT_EXT_BRIDGE__;
            if (m && B && B.readTextAsset && location.origin !== 'https://ext-assets.local') {
              var relRaw = m[2].split('?')[0].split('#')[0];
              var code = B.readTextAsset(m[1], relRaw);
              if (code) {
                var slashPos = relRaw.lastIndexOf('/');
                var dirRel = slashPos >= 0 ? relRaw.slice(0, slashPos + 1) : '';
                var baseDir = 'https://ext-assets.local/' + m[1] + '/' + dirRel;
                var rewritten = code;
                if (options && options.type === 'module') {
                  rewritten = rewritten.replace(/(\bfrom\s*|import\s*\(\s*)(['"])(\.{1,2}\/[^'"]+)\2/g, function(all, prefix, q, rel) {
                    try { return prefix + q + new URL(rel, baseDir).href + q; } catch(_) { return all; }
                  });
                }
                var workerBoot =
                  "(function(){\n" +
                  "  var __b = " + JSON.stringify(baseDir) + ";\n" +
                  "  var __res = function(x){ if (typeof x !== 'string') return x; if (/^(https?:|blob:|data:)/i.test(x)) return x; try { return new URL(x, __b).href; } catch(_){ return x; } };\n" +
                  "  if (typeof self.importScripts === 'function') {\n" +
                  "    var __oi = self.importScripts;\n" +
                  "    self.importScripts = function(){ var a = []; for (var i = 0; i < arguments.length; i++) a.push(__res(arguments[i])); return __oi.apply(self, a); };\n" +
                  "  }\n" +
                  "  if (typeof self.fetch === 'function') {\n" +
                  "    var __of = self.fetch;\n" +
                  "    self.fetch = function(inp, init){ if (typeof inp === 'string') inp = __res(inp); else if (inp && inp.href) inp = __res(inp.href); return __of.call(self, inp, init); };\n" +
                  "  }\n" +
                  "  if (typeof self.XMLHttpRequest === 'function') {\n" +
                  "    var __ox = self.XMLHttpRequest.prototype.open;\n" +
                  "    self.XMLHttpRequest.prototype.open = function(m, url){ var args = Array.prototype.slice.call(arguments); if (typeof url === 'string') args[1] = __res(url); return __ox.apply(this, args); };\n" +
                  "  }\n" +
                  "})();\n";
                var blobUrl = URL.createObjectURL(new Blob([workerBoot + rewritten], { type: 'application/javascript' }));
                return new __OrigWorker(blobUrl, options);
              }
            }
          } catch(e){}
          return new __OrigWorker(scriptURL, options);
        };
        __AtWorker.prototype = __OrigWorker.prototype;
        window.__atScopedWorker = __AtWorker;
        if ($bgFlag) {
          window.Worker = __AtWorker;
        }
      }

      if ($bgFlag && !window.__atScriptCspFallback) {
        window.__atScriptCspFallback = true;
        window.addEventListener('error', function(ev) {
          var t = ev && ev.target;
          if (!t || t.tagName !== 'SCRIPT') return;
          var s = String(t.src || '');
          var m = /^https:\/\/ext-assets\.local\/([^\/]+)\/(.+)${'$'}/i.exec(s);
          if (!m) return;
          if (window === window.top && window.__AT_EXT_BRIDGE__ && window.__AT_EXT_BRIDGE__.requestMainFrameEval) {
            try {
              window.__AT_EXT_BRIDGE__.requestMainFrameEval(m[1], m[2].split('?')[0].split('#')[0]);
              setTimeout(function(){ try { t.dispatchEvent(new Event('load')); } catch(_){} }, 20);
            } catch(_){}
          }
        }, true);
      }

      if ($bgFlag && !window.__atXhrWrapped && typeof window.XMLHttpRequest === 'function') {
        window.__atXhrWrapped = true;
        var __OrigXhrOpen = XMLHttpRequest.prototype.open;
        var __OrigXhrSend = XMLHttpRequest.prototype.send;
        XMLHttpRequest.prototype.open = function(method, url) {
          this.__atUrl = typeof url === 'string' ? url : ((url && (url.href || url.url)) || String(url || ''));
          this.__atAsync = arguments.length >= 3 ? Boolean(arguments[2]) : true;
          return __OrigXhrOpen.apply(this, arguments);
        };
        XMLHttpRequest.prototype.send = function(body) {
          var xhr = this;
          var u = String(xhr.__atUrl || '');
          if (/^https:\/\/ext-assets\.local\//i.test(u)) {
            var fulfillFromBridge = function() {
              try {
                var asset = window.__atReadExtAssetBytes && window.__atReadExtAssetBytes(u);
                if (!asset) return false;
                var rt = String(xhr.responseType || '').toLowerCase();
                var textVal = '';
                try { textVal = new TextDecoder('utf-8').decode(asset.bytes); } catch(_){}
                var respVal = textVal;
                if (rt === 'arraybuffer') respVal = asset.bytes.buffer;
                else if (rt === 'blob') respVal = new Blob([asset.bytes], { type: asset.mime });
                else if (rt === 'json') { try { respVal = JSON.parse(textVal); } catch(_) { respVal = null; } }
                Object.defineProperty(xhr, 'readyState', { configurable: true, get: function(){ return 4; } });
                Object.defineProperty(xhr, 'status', { configurable: true, get: function(){ return 200; } });
                Object.defineProperty(xhr, 'statusText', { configurable: true, get: function(){ return 'OK'; } });
                Object.defineProperty(xhr, 'responseURL', { configurable: true, get: function(){ return u; } });
                Object.defineProperty(xhr, 'response', { configurable: true, get: function(){ return respVal; } });
                if (rt === '' || rt === 'text') {
                  Object.defineProperty(xhr, 'responseText', { configurable: true, get: function(){ return textVal; } });
                }
                if (typeof xhr.onreadystatechange === 'function') try { xhr.onreadystatechange(); } catch(_){}
                if (typeof xhr.onload === 'function') try { xhr.onload(); } catch(_){}
                xhr.dispatchEvent(new Event('load'));
                xhr.dispatchEvent(new Event('loadend'));
                return true;
              } catch(_) { return false; }
            };
            xhr.addEventListener('error', function(ev) {
              if (fulfillFromBridge()) {
                try { ev.stopImmediatePropagation(); } catch(_){}
              }
            }, true);
          }
          return __OrigXhrSend.apply(this, arguments);
        };
      }

      if (!window.__atScopedFetch && typeof window.fetch === 'function') {
        var __origFetch = window.fetch.bind(window);
        var __pendingNativeFetch = {};
        var __nativeFetchSeq = 1;
        window.__atResolveNativeFetch = function(reqId, resultJson) {
          var cb = __pendingNativeFetch[reqId];
          if (!cb) return;
          delete __pendingNativeFetch[reqId];
          try {
            var r = JSON.parse(resultJson);
            if (r.error) cb.reject(new Error(r.error));
            else cb.resolve(r);
          } catch(e) { cb.reject(e); }
        };

        var __readViaBridge = function(urlStr) {
          var asset = window.__atReadExtAssetBytes && window.__atReadExtAssetBytes(urlStr);
          if (!asset) return null;
          return new Response(asset.bytes.buffer, {
            status: 200,
            statusText: 'OK',
            headers: {
              'Content-Type': asset.mime,
              'Access-Control-Allow-Origin': '*',
              'Cross-Origin-Resource-Policy': 'cross-origin'
            }
          });
        };

        var __extractHeaders = function(hdrs) {
          var out = {};
          if (!hdrs) return out;
          try {
            if (typeof Headers !== 'undefined' && hdrs instanceof Headers) {
              hdrs.forEach(function(v, k){ out[k] = v; });
            } else if (Array.isArray(hdrs)) {
              for (var i = 0; i < hdrs.length; i++) {
                if (hdrs[i] && hdrs[i].length >= 2) out[hdrs[i][0]] = hdrs[i][1];
              }
            } else if (typeof hdrs === 'object') {
              Object.keys(hdrs).forEach(function(k){ out[k] = hdrs[k]; });
            }
          } catch(e){}
          return out;
        };

        var __atFetchFn = function(input, init) {
          var isReq = typeof Request !== 'undefined' && input instanceof Request;
          var urlStr = typeof input === 'string' ? input : ((input && (input.href || input.url)) || '');
          if (!urlStr && input && typeof input.toString === 'function') {
            var s = input.toString();
            if (/^https?:\/\//i.test(s)) urlStr = s;
          }
          if (/^https:\/\/ext-assets\.local\//i.test(urlStr)) {
            return __origFetch(input, init).then(function(resp) {
              if (resp && resp.ok) return resp;
              var fb = __readViaBridge(urlStr);
              return fb || resp;
            }).catch(function(err) {
              var fb = __readViaBridge(urlStr);
              if (fb) return fb;
              throw err;
            });
          }
          if ($bgFlag && /^https?:\/\//i.test(urlStr)) {
            var B = window.__AT_EXT_BRIDGE__;
            if (B && B.nativeFetchAsync) {
              return new Promise(function(res, rej) {
                var id = 'nf_' + (__nativeFetchSeq++) + '_' + Date.now();
                var done = false;
                var timer = null;
                var finish = function(fn, val) {
                  if (done) return;
                  done = true;
                  if (timer !== null) { clearInterval(timer); timer = null; }
                  delete __pendingNativeFetch[id];
                  fn(val);
                };
                __pendingNativeFetch[id] = {
                  resolve: function(r) {
                    var toBytes = function() {
                      var bin = atob(r.bodyBase64 || '');
                      var arr = new Uint8Array(bin.length);
                      for (var i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
                      return arr;
                    };
                    var hdrs = r.headers || {};
                    var headersObj = null;
                    try { headersObj = typeof Headers === 'function' ? new Headers(hdrs) : null; } catch(_){}
                    if (!headersObj) {
                      headersObj = {
                        get: function(n){ return hdrs[String(n || '').toLowerCase()] || null; },
                        has: function(n){ return String(n || '').toLowerCase() in hdrs; },
                        forEach: function(cb){ Object.keys(hdrs).forEach(function(k){ cb(hdrs[k], k, headersObj); }); }
                      };
                    }
                    var respObj = {
                      ok: r.status >= 200 && r.status < 300,
                      status: r.status,
                      statusText: r.statusText || '',
                      url: urlStr,
                      headers: headersObj,
                      clone: function(){ return respObj; },
                      text: function(){
                        if (r.bodyText) return Promise.resolve(r.bodyText);
                        try { return Promise.resolve(new TextDecoder('utf-8').decode(toBytes())); } catch(e){ return Promise.resolve(''); }
                      },
                      json: function(){
                        var txt = r.bodyText || new TextDecoder('utf-8').decode(toBytes());
                        return Promise.resolve(JSON.parse(txt));
                      },
                      arrayBuffer: function(){ return Promise.resolve(toBytes().buffer); },
                      blob: function(){ return Promise.resolve(new Blob([toBytes()], { type: r.contentType || 'application/octet-stream' })); }
                    };
                    finish(res, respObj);
                  },
                  reject: function(e){ finish(rej, e); }
                };
                if (B.takeFetchReply) {
                  timer = setInterval(function(){
                    if (done) return;
                    try {
                      var rep = B.takeFetchReply(id);
                      if (rep) window.__atResolveNativeFetch(id, String(rep));
                    } catch(e){}
                  }, 40);
                }
                var reqMethod = (init && init.method) || (isReq && input.method) || 'GET';
                var reqHdrs = __extractHeaders((init && init.headers) || (isReq && input.headers));
                var rawBody = init && init.body;
                if (rawBody !== undefined && rawBody !== null && (rawBody instanceof ArrayBuffer || ArrayBuffer.isView(rawBody)) && B.nativeFetchBinaryAsync) {
                  var u8 = rawBody instanceof ArrayBuffer ? new Uint8Array(rawBody) : new Uint8Array(rawBody.buffer, rawBody.byteOffset, rawBody.byteLength);
                  var chs = [];
                  for (var bi = 0; bi < u8.length; bi += 16384) {
                    chs.push(String.fromCharCode.apply(null, u8.subarray(bi, Math.min(u8.length, bi + 16384))));
                  }
                  B.nativeFetchBinaryAsync($bgExtQuoted, id, urlStr, reqMethod, JSON.stringify(reqHdrs), btoa(chs.join('')));
                } else {
                  var bodyStr = '';
                  if (rawBody !== undefined && rawBody !== null) {
                    bodyStr = typeof rawBody === 'string' ? rawBody : String(rawBody);
                  }
                  B.nativeFetchAsync($bgExtQuoted, id, urlStr, reqMethod, JSON.stringify(reqHdrs), bodyStr);
                }
              });
            }
          }
          return __origFetch(input, init);
        };
        window.__atScopedFetch = __atFetchFn;
        if ($bgFlag) {
          window.fetch = __atFetchFn;
        }
      }
        """.trimIndent()
    }

    fun buildSharedShimFactoryJs(): String {
        return """
if (typeof window.__atFrameId === 'undefined') {
  if (window === window.top) {
    window.__atFrameId = 0;
  } else {
    var __fh = 1;
    var __fSrc = String(window.location.href || '') + '_' + String(Math.random());
    for (var __fi = 0; __fi < __fSrc.length; __fi++) {
      __fh = ((__fh * 31) + __fSrc.charCodeAt(__fi)) & 0x7fffffff;
    }
    window.__atFrameId = (__fh % 900000) + 100;
  }
  try {
    var __rfB = window.__AT_EXT_BRIDGE__;
    if (__rfB && __rfB.registerFrame && /^https?:\/\//i.test(String(location.href || ''))) {
      __rfB.registerFrame(Number(window.__atFrameId || 0), String(location.href || ''), (window === window.top) ? -1 : 0);
    }
  } catch(_){}
}

if (!window.__atMatchesRule) {
  var __patternToRegex = function(pat) {
    pat = String(pat || '').trim();
    if (pat === '<all_urls>' || pat === '*') return /^https?:\/\/.+${'$'}/i;
    var sep = pat.indexOf('://');
    if (sep <= 0) return null;
    var scheme = pat.slice(0, sep);
    var rest = pat.slice(sep + 3);
    var slash = rest.indexOf('/');
    var host = slash >= 0 ? rest.slice(0, slash) : rest;
    var path = slash >= 0 ? rest.slice(slash) : '/*';
    var esc = function(s) { return s.replace(/[.*+?^${'$'}()|[\]\\]/g, '\\${'$'}&'); };
    var sRx = scheme === '*' ? 'https?' : esc(scheme);
    var hRx = host === '*' ? '[^/]+' : (host.indexOf('*.') === 0 ? '(?:[^/]+\.)?' + esc(host.slice(2)) : esc(host));
    var pRx = '';
    for (var i = 0; i < path.length; i++) {
      pRx += (path[i] === '*') ? '.*' : esc(path[i]);
    }
    try { return new RegExp('^' + sRx + '://' + hRx + pRx + '${'$'}', 'i'); } catch(e) { return null; }
  };
  var __globToRegex = function(g) {
    var esc = function(s) { return s.replace(/[.+^${'$'}()|[\]\\]/g, '\\${'$'}&'); };
    var out = '^';
    for (var i = 0; i < g.length; i++) {
      if (g[i] === '*') out += '.*';
      else if (g[i] === '?') out += '.';
      else out += esc(g[i]);
    }
    try { return new RegExp(out + '${'$'}', 'i'); } catch(_) { return null; }
  };
  window.__atGlobToRegex = __globToRegex;
  window.__atPatternToRegex = __patternToRegex;
  window.__atMatchesRule = function(url, matches, excludes, matchAboutBlank, incGlobs, excGlobs) {
    var effUrl = String(url || '');
    if (!/^https?:\/\//i.test(effUrl)) {
      if (matchAboutBlank && document.referrer && /^https?:\/\//i.test(document.referrer)) {
        effUrl = document.referrer;
      } else {
        return false;
      }
    }
    var ok = false;
    for (var i = 0; i < matches.length; i++) {
      var pat = String(matches[i] || '');
      var rx = __patternToRegex(pat);
      if (rx && rx.test(effUrl)) { ok = true; break; }
      var patLower = pat.toLowerCase();
      if (patLower.indexOf('/recaptcha/') >= 0) {
        var variants = [
          pat.replace(/\/recaptcha\/api2/i, '/recaptcha/enterprise'),
          pat.replace(/google\.com\/recaptcha/i, 'recaptcha.net/recaptcha'),
          pat.replace(/recaptcha\.net\/recaptcha/i, 'google.com/recaptcha'),
          pat.replace(/google\.com\/recaptcha\/api2/i, 'recaptcha.net/recaptcha/enterprise'),
          pat.replace(/recaptcha\.net\/recaptcha\/api2/i, 'google.com/recaptcha/enterprise')
        ];
        for (var v = 0; v < variants.length; v++) {
          var vRx = __patternToRegex(variants[v]);
          if (vRx && vRx.test(effUrl)) { ok = true; break; }
        }
        if (ok) break;
      }
    }
    if (!ok) return false;
    for (var j = 0; j < excludes.length; j++) {
      var ex = __patternToRegex(excludes[j]);
      if (ex && ex.test(effUrl)) return false;
    }
    if (Array.isArray(incGlobs) && incGlobs.length > 0) {
      var gOk = false;
      for (var gi = 0; gi < incGlobs.length; gi++) {
        var gr = __globToRegex(incGlobs[gi]);
        if (gr && gr.test(effUrl)) { gOk = true; break; }
      }
      if (!gOk) return false;
    }
    if (Array.isArray(excGlobs) && excGlobs.length > 0) {
      for (var ge = 0; ge < excGlobs.length; ge++) {
        var ger = __globToRegex(excGlobs[ge]);
        if (ger && ger.test(effUrl)) return false;
      }
    }
    return true;
  };
}

if (!window.__atStorageListenersByExt) {
  window.__atStorageListenersByExt = {};
  window.__atMsgListenersByExt = {};
  window.__atPortListenersByExt = {};
  window.__atTabUpdatedListenersByExt = {};
  window.__atWebNavCommittedByExt = {};
  window.__atWebNavCompletedByExt = {};
  window.__atPortsById = {};
  window.__atPendingRuntimeReplies = {};
  window.__atSeenRelays = {};
  window.__atNotifyStorageChanged = function(extId, changesJson) {
    var list = window.__atStorageListenersByExt[extId];
    if (list && list.length) {
      try {
        var ch = JSON.parse(changesJson || '{}');
        for (var i = 0; i < list.length; i++) {
          try { list[i](ch, 'local'); } catch(e){}
        }
      } catch(e){}
    }
  };
  window.__atNotifyTabEvent = function(tabId, slotIndex, status, url, isActive) {
    var tabObj = { id: tabId, index: slotIndex, windowId: 1, active: Boolean(isActive), status: status, url: url };
    var chInfo = status === 'loading' ? { status: 'loading', url: url } : { status: 'complete' };
    Object.keys(window.__atTabUpdatedListenersByExt).forEach(function(eid) {
      var ls = window.__atTabUpdatedListenersByExt[eid] || [];
      for (var i = 0; i < ls.length; i++) {
        try { ls[i](tabId, chInfo, tabObj); } catch(_){}
      }
    });
    if (status === 'loading') {
      Object.keys(window.__atWebNavCommittedByExt).forEach(function(eid) {
        var ls = window.__atWebNavCommittedByExt[eid] || [];
        for (var i = 0; i < ls.length; i++) {
          try { ls[i]({ tabId: tabId, frameId: 0, url: url, timeStamp: Date.now() }); } catch(_){}
        }
      });
    } else if (status === 'complete') {
      Object.keys(window.__atWebNavCompletedByExt).forEach(function(eid) {
        var ls = window.__atWebNavCompletedByExt[eid] || [];
        for (var i = 0; i < ls.length; i++) {
          try { ls[i]({ tabId: tabId, frameId: 0, url: url, timeStamp: Date.now() }); } catch(_){}
        }
      });
    }
  };
  window.__atResolveRuntimeReply = function(extId, reqId, replyJson) {
    var map = window.__atPendingRuntimeReplies[extId];
    if (map && map[reqId]) {
      var fn = map[reqId];
      delete map[reqId];
      try {
        var parsed = (replyJson === undefined || replyJson === '' || replyJson === 'null') ? undefined : JSON.parse(replyJson);
        fn(parsed);
      } catch(e) { fn(undefined); }
    }
  };
  window.__atDispatchToContent = function(extId, reqId, msgJson, targetFrameId) {
    var B = window.__AT_EXT_BRIDGE__;
    if (typeof msgJson === 'undefined' && typeof reqId === 'string' && reqId.indexOf('{') === 0) {
      msgJson = reqId;
      reqId = '';
    }
    if (typeof targetFrameId === 'number' && targetFrameId >= 0 && window.__atFrameId !== targetFrameId) {
      return;
    }
    var msg = {};
    try { msg = JSON.parse(msgJson || '{}'); } catch(e){}
    if (msg && msg.__atPortOp) {
      var port = window.__atPortsById[msg.portId];
      if (msg.__atPortOp === 'post' && port && port.__msgListeners) {
        for (var p = 0; p < port.__msgListeners.length; p++) {
          try { port.__msgListeners[p](msg.payload, port); } catch(e){}
        }
      }
      return;
    }
    var list = window.__atMsgListenersByExt[extId];
    if (list && list.length) {
      var replied = false;
      var sendResp = function(rep) {
        if (replied || !reqId) return;
        replied = true;
        try {
          if (B && B.replyRuntimeMessage) {
            B.replyRuntimeMessage(extId, -1, String(reqId), rep === undefined ? 'null' : JSON.stringify(rep));
          }
        } catch(_){}
      };
      for (var i = 0; i < list.length; i++) {
        try {
          var r = list[i](msg, { id: extId }, sendResp);
          if (r && typeof r.then === 'function') {
            r.then(function(val){ if (val !== undefined) sendResp(val); }, function(){});
          }
        } catch(e){}
      }
    }
  };
  window.__atExecRelayScript = function(extId, jsCode, targetFrameId) {
    if (typeof targetFrameId === 'number' && targetFrameId > 0 && window.__atFrameId !== targetFrameId) {
      return;
    }
    try {
      (0, eval)(jsCode);
    } catch(e) {
      try {
        var B = window.__AT_EXT_BRIDGE__;
        B && B.logEvent && B.logEvent(extId, 'ERROR', 'Subframe scripting err: ' + (e && e.message || e));
      } catch(_){}
    }
  };
  window.addEventListener('message', function(ev) {
    var d = ev && ev.data;
    if (!d || !d.__atExtRelay) return;
    if (d.uid) {
      if (window.__atSeenRelays[d.uid]) return;
      window.__atSeenRelays[d.uid] = 1;
    }
    if (d.__atExtRelay === 'storage') window.__atNotifyStorageChanged(d.extId, d.a);
    else if (d.__atExtRelay === 'resolve') window.__atResolveRuntimeReply(d.extId, d.a, d.b);
    else if (d.__atExtRelay === 'contentMsg') window.__atDispatchToContent(d.extId, d.a, d.b, typeof d.f === 'number' ? d.f : -1);
    else if (d.__atExtRelay === 'execScript') window.__atExecRelayScript(d.extId, d.a, typeof d.f === 'number' ? d.f : -1);
    for (var i = 0; i < window.frames.length; i++) {
      try { window.frames[i].postMessage(d, '*'); } catch(e){}
    }
  });
}

if (!window.__atBuildChromeShim) {
  window.__atBuildChromeShim = function(extId, manifestObj, i18nMap, isBg) {
    var getB = function() { return window.__AT_EXT_BRIDGE__; };
    var msgListeners = window.__atMsgListenersByExt[extId] || (window.__atMsgListenersByExt[extId] = []);
    var portListeners = window.__atPortListenersByExt[extId] || (window.__atPortListenersByExt[extId] = []);
    var tabUpdListeners = window.__atTabUpdatedListenersByExt[extId] || (window.__atTabUpdatedListenersByExt[extId] = []);
    var wnCommittedListeners = window.__atWebNavCommittedByExt[extId] || (window.__atWebNavCommittedByExt[extId] = []);
    var wnCompletedListeners = window.__atWebNavCompletedByExt[extId] || (window.__atWebNavCompletedByExt[extId] = []);
    var installedListeners = [];
    var startupListeners = [];
    var installedFiredReason = null;
    var startupFired = false;
    var offscreenWaiters = [];
    var alarmListeners = [];
    var memSessionStore = {};
    var storageListeners = window.__atStorageListenersByExt[extId] || (window.__atStorageListenersByExt[extId] = []);
    var pendingReplies = window.__atPendingRuntimeReplies[extId] || (window.__atPendingRuntimeReplies[extId] = {});
    var reqSeq = 1;
    var portSeq = 1;

    var makeStorageArea = function() {
      return {
        get: function(keys, cb) {
          if (typeof keys === 'function') { cb = keys; keys = null; }
          if (keys === undefined) keys = null;
          var B = getB();
          var r = {};
          try {
            var kArg = keys === null ? 'null' : JSON.stringify(keys);
            r = JSON.parse((B && B.storageGet) ? B.storageGet(extId, kArg) : '{}');
          } catch(e){}
          if (typeof cb === 'function') setTimeout(function(){ try { cb(r); } catch(_){} }, 0);
          return Promise.resolve(r);
        },
        set: function(items, cb) {
          var B = getB();
          try {
            if (B && B.storageSet) B.storageSet(extId, JSON.stringify(items || {}));
          } catch(e){}
          if (typeof cb === 'function') setTimeout(function(){ try { cb(); } catch(_){} }, 0);
          return Promise.resolve();
        },
        remove: function(keys, cb) {
          var B = getB();
          try {
            var arr = Array.isArray(keys) ? keys : [keys];
            if (B && B.storageRemove) B.storageRemove(extId, JSON.stringify(arr));
          } catch(e){}
          if (typeof cb === 'function') setTimeout(function(){ try { cb(); } catch(_){} }, 0);
          return Promise.resolve();
        },
        clear: function(cb) {
          var B = getB();
          try {
            if (B && B.storageClear) B.storageClear(extId);
          } catch(e){}
          if (typeof cb === 'function') setTimeout(function(){ try { cb(); } catch(_){} }, 0);
          return Promise.resolve();
        },
        getBytesInUse: function(keys, cb) {
          if (typeof keys === 'function') cb = keys;
          if (typeof cb === 'function') setTimeout(function(){ try { cb(0); } catch(_){} }, 0);
          return Promise.resolve(0);
        }
      };
    };

    var sessionArea = {
      get: function(keys, cb) {
        if (typeof keys === 'function') { cb = keys; keys = null; }
        var r = {};
        if (keys == null) r = Object.assign({}, memSessionStore);
        else if (typeof keys === 'string') { if (keys in memSessionStore) r[keys] = memSessionStore[keys]; }
        else if (Array.isArray(keys)) keys.forEach(function(k){ if (k in memSessionStore) r[k] = memSessionStore[k]; });
        else if (typeof keys === 'object') Object.keys(keys).forEach(function(k){ r[k] = (k in memSessionStore) ? memSessionStore[k] : keys[k]; });
        if (typeof cb === 'function') setTimeout(function(){ try { cb(r); } catch(_){} }, 0);
        return Promise.resolve(r);
      },
      set: function(obj, cb) {
        Object.assign(memSessionStore, obj || {});
        if (typeof cb === 'function') setTimeout(function(){ try { cb(); } catch(_){} }, 0);
        return Promise.resolve();
      },
      remove: function(keys, cb) {
        (Array.isArray(keys) ? keys : [keys]).forEach(function(k){ delete memSessionStore[k]; });
        if (typeof cb === 'function') setTimeout(function(){ try { cb(); } catch(_){} }, 0);
        return Promise.resolve();
      },
      clear: function(cb) { memSessionStore = {}; if (typeof cb === 'function') cb(); return Promise.resolve(); }
    };

    var localArea = makeStorageArea();
    var syncArea = makeStorageArea();

    var sendMsg = function(a, b, c) {
      var B = getB();
      var msg = a;
      var cb = typeof b === 'function' ? b : (typeof c === 'function' ? c : undefined);
      if (typeof a === 'string' && arguments.length >= 2 && typeof b !== 'function') {
        msg = b;
        cb = typeof c === 'function' ? c : undefined;
      }
      var op = msg && (msg.type || msg.action || msg.cmd || '');
      var opUp = String(op).toUpperCase();
      if (opUp === 'KV_SET' || opUp === 'KV_GET') {
        var syncRes = undefined;
        try {
          var raw = (B && B.sendRuntimeMessage) ? B.sendRuntimeMessage(extId, JSON.stringify(msg || {})) : '{}';
          syncRes = JSON.parse(raw || '{}');
        } catch(e){}
        if (typeof cb === 'function') setTimeout(function(){ cb(syncRes); }, 0);
        return Promise.resolve(syncRes);
      }

      if (B && (B.dispatchRuntimeMessageFromFrame || B.dispatchRuntimeMessageAsync)) {
        var reqId = 'rm_' + extId + '_' + (reqSeq++) + '_' + Date.now();
        return new Promise(function(resolve) {
          var done = false;
          var pollTimer = null;
          var finish = function(val) {
            if (done) return;
            done = true;
            if (pollTimer !== null) { clearInterval(pollTimer); pollTimer = null; }
            delete pendingReplies[reqId];
            resolve(val);
            if (typeof cb === 'function') { try { cb(val); } catch(e){} }
          };
          pendingReplies[reqId] = finish;
          if (B.takeRuntimeReply) {
            pollTimer = setInterval(function(){
              if (done) return;
              try {
                var rep = B.takeRuntimeReply(reqId);
                if (rep !== null && rep !== undefined) {
                  window.__atResolveRuntimeReply(extId, reqId, String(rep));
                }
              } catch(e){}
            }, 40);
          }
          setTimeout(function(){ if (!done) finish(undefined); }, 45000);
          var payloadStr = JSON.stringify(msg === undefined ? {} : msg);
          if (B.dispatchRuntimeMessageFromFrame) {
            B.dispatchRuntimeMessageFromFrame(extId, reqId, Number(window.__atFrameId || 0), String(location.href || ''), payloadStr);
          } else {
            B.dispatchRuntimeMessageAsync(extId, reqId, payloadStr);
          }
        });
      }

      var res = undefined;
      try {
        var rawFallback = (B && B.sendRuntimeMessage) ? B.sendRuntimeMessage(extId, JSON.stringify(msg === undefined ? {} : msg)) : '{}';
        res = JSON.parse(rawFallback || '{}');
      } catch(e){}
      if (typeof cb === 'function') setTimeout(function(){ cb(res); }, 0);
      return Promise.resolve(res);
    };

    var dispatchMsgToBridge = function(B, id, payload) {
      if (B && B.dispatchRuntimeMessageFromFrame) {
        B.dispatchRuntimeMessageFromFrame(extId, id, Number(window.__atFrameId || 0), String(location.href || ''), payload);
      } else if (B && B.dispatchRuntimeMessageAsync) {
        B.dispatchRuntimeMessageAsync(extId, id, payload);
      }
    };

    var makeClientPort = function(opts) {
      var pId = 'port_' + extId + '_' + (portSeq++) + '_' + Date.now();
      var pName = (opts && opts.name) || 'port';
      var pListeners = [];
      var discListeners = [];
      var portObj = {
        name: pName,
        __msgListeners: pListeners,
        postMessage: function(m) {
          dispatchMsgToBridge(getB(), 'pm_' + (reqSeq++), JSON.stringify({ __atPortOp: 'post', portId: pId, portName: pName, payload: m }));
        },
        onMessage: { addListener: function(fn){ if (typeof fn === 'function') pListeners.push(fn); }, removeListener: function(fn){ var i = pListeners.indexOf(fn); if (i >= 0) pListeners.splice(i, 1); }, hasListener: function(fn){ return pListeners.indexOf(fn) >= 0; } },
        onDisconnect: { addListener: function(fn){ if (typeof fn === 'function') discListeners.push(fn); }, removeListener: function(){} },
        disconnect: function(){ delete window.__atPortsById[pId]; }
      };
      window.__atPortsById[pId] = portObj;
      dispatchMsgToBridge(getB(), 'pc_' + (reqSeq++), JSON.stringify({ __atPortOp: 'connect', portId: pId, portName: pName }));
      return portObj;
    };

    if (isBg) {
      window.__atFireOnInstalled = function(reason) {
        installedFiredReason = reason || 'install';
        for (var i = 0; i < installedListeners.length; i++) {
          try { installedListeners[i]({ reason: installedFiredReason }); } catch(e){}
        }
      };
      window.__atFireOnStartup = function() {
        startupFired = true;
        for (var i = 0; i < startupListeners.length; i++) {
          try { startupListeners[i](); } catch(e){}
        }
      };
      window.__atDispatchBgMessage = function(reqId, fromSlot, msgJson, fromFrameId, fromUrl, topUrl, activeSlotIdx, retryAttempt) {
        if (typeof fromFrameId === 'undefined') fromFrameId = 0;
        if (typeof fromUrl === 'undefined') fromUrl = '';
        if (typeof topUrl === 'undefined') topUrl = 'about:blank';
        if (typeof activeSlotIdx === 'undefined') activeSlotIdx = 0;
        var B = getB();
        var msg = JSON.parse(msgJson || '{}');
        var slotNum = Number(fromSlot) >= 0 ? Number(fromSlot) : Number(activeSlotIdx || 0);
        var frameOrigin = '';
        try { if (fromUrl) frameOrigin = new URL(fromUrl).origin; } catch(_){}
        var sender = {
          id: extId,
          frameId: Number(fromFrameId || 0),
          url: fromUrl || topUrl || undefined,
          origin: frameOrigin || undefined,
          tab: { id: 1000 + slotNum, index: slotNum, windowId: 1, active: slotNum === Number(activeSlotIdx), url: topUrl }
        };

        if (msg && msg.__atPortOp === 'connect') {
          if (portListeners.length === 0 && (retryAttempt || 0) < 15) {
            setTimeout(function(){ window.__atDispatchBgMessage(reqId, fromSlot, msgJson, fromFrameId, fromUrl, topUrl, activeSlotIdx, (retryAttempt || 0) + 1); }, 100);
            return;
          }
          var srvListeners = [];
          var srvPort = {
            name: msg.portName || 'port',
            sender: sender,
            __msgListeners: srvListeners,
            postMessage: function(m) {
              var payloadStr = JSON.stringify({ __atPortOp: 'post', portId: msg.portId, payload: m });
              if (B && B.sendTabMessageToFrameAsync && Number(fromSlot) >= 0) {
                B.sendTabMessageToFrameAsync(extId, Number(fromSlot), Number(fromFrameId || 0), '', payloadStr);
              } else if (B && B.sendTabMessage && Number(fromSlot) >= 0) {
                B.sendTabMessage(extId, Number(fromSlot), payloadStr);
              } else {
                window.__atDispatchToContent(extId, '', payloadStr, -1);
              }
            },
            onMessage: { addListener: function(fn){ if (typeof fn === 'function') srvListeners.push(fn); }, removeListener: function(){} },
            onDisconnect: { addListener: function(){}, removeListener: function(){} },
            disconnect: function(){ delete window.__atPortsById[msg.portId]; }
          };
          window.__atPortsById[msg.portId] = srvPort;
          for (var pi = 0; pi < portListeners.length; pi++) {
            try { portListeners[pi](srvPort); } catch(e){}
          }
          if (B && B.replyRuntimeMessage) B.replyRuntimeMessage(extId, Number(fromSlot), String(reqId), 'null');
          return;
        }

        if (msg && msg.__atPortOp === 'post') {
          var pObj = window.__atPortsById[msg.portId];
          if (pObj && pObj.__msgListeners) {
            for (var li = 0; li < pObj.__msgListeners.length; li++) {
              try { pObj.__msgListeners[li](msg.payload, pObj); } catch(e){}
            }
          }
          if (B && B.replyRuntimeMessage) B.replyRuntimeMessage(extId, Number(fromSlot), String(reqId), 'null');
          return;
        }

        var replied = false;
        var sendResponse = function(reply) {
          if (replied) return;
          replied = true;
          if (B && B.replyRuntimeMessage) {
            var outJson = reply === undefined ? 'null' : JSON.stringify(reply);
            B.replyRuntimeMessage(extId, Number(fromSlot), String(reqId), outJson);
          }
        };
        if (msgListeners.length === 0 && (retryAttempt || 0) < 20) {
          setTimeout(function(){ window.__atDispatchBgMessage(reqId, fromSlot, msgJson, fromFrameId, fromUrl, topUrl, activeSlotIdx, (retryAttempt || 0) + 1); }, 100);
          return;
        }
        var anyAsync = false;
        var promises = [];
        for (var i = 0; i < msgListeners.length; i++) {
          try {
            var r = msgListeners[i](msg, sender, sendResponse);
            if (r === true) anyAsync = true;
            else if (r && typeof r.then === 'function') {
              anyAsync = true;
              promises.push(Promise.resolve(r).then(function(val){
                if (val !== undefined && !replied) sendResponse(val);
              }, function(){}));
            }
          } catch(e) {
            if (B && B.logEvent) B.logEvent(extId, 'ERROR', 'onMessage err: ' + (e && e.message || e));
          }
        }
        if (promises.length > 0) {
          Promise.all(promises).then(function(){
            if (!replied) {
              replied = true;
              if (B && B.replyRuntimeMessage) B.replyRuntimeMessage(extId, Number(fromSlot), String(reqId), '__NO_HANDLER__');
            }
          });
        } else if (!anyAsync && !replied) {
          replied = true;
          if (B && B.replyRuntimeMessage) B.replyRuntimeMessage(extId, Number(fromSlot), String(reqId), '__NO_HANDLER__');
        }
      };
    }

    var noopEv = function() {
      return { addListener: function(){}, removeListener: function(){}, hasListener: function(){ return false; } };
    };

    var getTabsList = function() {
      var B = getB();
      try {
        if (B && B.queryTabsJson) {
          var parsed = JSON.parse(B.queryTabsJson() || '[]');
          if (Array.isArray(parsed) && parsed.length > 0) return parsed;
        }
      } catch(_){}
      return [{ id: 1000, windowId: 1, index: 0, active: true, highlighted: true, status: 'complete', url: location.href }];
    };

    var getActiveTabId = function() {
      var arr = getTabsList();
      for (var i = 0; i < arr.length; i++) {
        if (arr[i].active) return arr[i].id;
      }
      return 1000;
    };

    var shim = {
      extension: {
        getURL: function(p) { return 'https://ext-assets.local/' + extId + '/' + String(p || '').replace(/^\/+/, ''); },
        inIncognitoContext: false,
        lastError: null
      },
      runtime: {
        id: extId,
        lastError: null,
        getURL: function(p) {
          return 'https://ext-assets.local/' + extId + '/' + String(p || '').replace(/^\/+/, '');
        },
        getManifest: function() { return manifestObj; },
        getContexts: function(filter, cb) {
          if (typeof filter === 'function') { cb = filter; filter = {}; }
          var B = getB();
          var res = [];
          try {
            if (B && B.getContextsJson) res = JSON.parse(B.getContextsJson(extId, JSON.stringify(filter || {})) || '[]');
          } catch(_){}
          if (typeof cb === 'function') setTimeout(function(){ cb(res); }, 0);
          return Promise.resolve(res);
        },
        sendMessage: sendMsg,
        connect: makeClientPort,
        onConnect: { addListener: function(fn){ if (typeof fn === 'function') portListeners.push(fn); }, removeListener: function(){} },
        onConnectExternal: noopEv(),
        onMessage: {
          addListener: function(fn) { if (typeof fn === 'function' && msgListeners.indexOf(fn) === -1) msgListeners.push(fn); },
          removeListener: function(fn) { var i = msgListeners.indexOf(fn); if (i >= 0) msgListeners.splice(i, 1); },
          hasListener: function(fn) { return msgListeners.indexOf(fn) >= 0; }
        },
        onMessageExternal: noopEv(),
        onInstalled: {
          addListener: function(fn) {
            if (typeof fn === 'function' && installedListeners.indexOf(fn) === -1) {
              installedListeners.push(fn);
              if (installedFiredReason) {
                var reasonNow = installedFiredReason;
                setTimeout(function(){ try { fn({ reason: reasonNow }); } catch(_){} }, 0);
              }
            }
          },
          removeListener: function(fn) { var i = installedListeners.indexOf(fn); if (i >= 0) installedListeners.splice(i, 1); },
          hasListener: function(fn) { return installedListeners.indexOf(fn) >= 0; }
        },
        onStartup: {
          addListener: function(fn) {
            if (typeof fn === 'function' && startupListeners.indexOf(fn) === -1) {
              startupListeners.push(fn);
              if (startupFired) setTimeout(function(){ try { fn(); } catch(_){} }, 0);
            }
          },
          removeListener: function(fn) { var i = startupListeners.indexOf(fn); if (i >= 0) startupListeners.splice(i, 1); },
          hasListener: function(fn) { return startupListeners.indexOf(fn) >= 0; }
        },
        onSuspend: noopEv(),
        onUpdateAvailable: noopEv(),
        getPlatformInfo: function(cb){ var r = { os: 'android', arch: 'arm', nacl_arch: 'arm' }; if (cb) cb(r); return Promise.resolve(r); },
        setUninstallURL: function(u, cb){ if (cb) cb(); return Promise.resolve(); },
        openOptionsPage: function(cb){ if (cb) cb(); return Promise.resolve(); },
        requestUpdateCheck: function(cb){ var r = { status: 'no_update' }; if (cb) cb('no_update'); return Promise.resolve(r); }
      },
      storage: {
        local: localArea,
        sync: syncArea,
        managed: localArea,
        session: sessionArea,
        onChanged: {
          addListener: function(fn) { if (typeof fn === 'function' && storageListeners.indexOf(fn) === -1) storageListeners.push(fn); },
          removeListener: function(fn) { var i = storageListeners.indexOf(fn); if (i >= 0) storageListeners.splice(i, 1); },
          hasListener: function(fn) { return storageListeners.indexOf(fn) >= 0; }
        }
      },
      offscreen: {
        Reason: { DOM_PARSER: 'DOM_PARSER', DOM_SCRAPING: 'DOM_SCRAPING', AUDIO_PLAYBACK: 'AUDIO_PLAYBACK', BLOBS: 'BLOBS', WORKERS: 'WORKERS', CLIPBOARD: 'CLIPBOARD', TESTING: 'TESTING' },
        hasDocument: function(cb) {
          var B = getB();
          var has = (B && B.hasOffscreen) ? Boolean(B.hasOffscreen(extId)) : false;
          if (typeof cb === 'function') cb(has);
          return Promise.resolve(has);
        },
        createDocument: function(opts, cb) {
          var B = getB();
          if (B && B.createOffscreen && opts && opts.url) B.createOffscreen(extId, String(opts.url));
          return new Promise(function(resolve){
            setTimeout(function(){ if (typeof cb === 'function') cb(); resolve(); }, 450);
          });
        },
        closeDocument: function(cb) {
          var B = getB();
          if (B && B.closeOffscreen) B.closeOffscreen(extId);
          if (typeof cb === 'function') cb();
          return Promise.resolve();
        }
      },
      scripting: {
        executeScript: function(opts, cb) {
          var B = getB();
          var reqId = 'sc_' + extId + '_' + (reqSeq++) + '_' + Date.now();
          var tId = (opts && opts.target && opts.target.tabId) || getActiveTabId();
          var allF = Boolean(opts && opts.target && opts.target.allFrames);
          var frameIdsJ = JSON.stringify((opts && opts.target && opts.target.frameIds) || []);
          var fStr = (opts && typeof opts.func === 'function') ? opts.func.toString() : '';
          var argsJ = JSON.stringify((opts && opts.args) || []);
          var filesJ = JSON.stringify((opts && opts.files) || []);
          if (B && (B.executeScriptingTargeted || B.executeScripting)) {
            return new Promise(function(resolve) {
              var done = false;
              var poll = null;
              var finish = function(val) {
                if (done) return;
                done = true;
                if (poll !== null) { clearInterval(poll); poll = null; }
                delete pendingReplies[reqId];
                var outArr = Array.isArray(val) ? val : [{ frameId: 0, result: val === undefined ? null : val }];
                resolve(outArr);
                if (typeof cb === 'function') try { cb(outArr); } catch(_){}
              };
              pendingReplies[reqId] = finish;
              if (B.takeRuntimeReply) {
                poll = setInterval(function(){
                  if (done) return;
                  try {
                    var rep = B.takeRuntimeReply(reqId);
                    if (rep !== null && rep !== undefined) {
                      window.__atResolveRuntimeReply(extId, reqId, String(rep));
                    }
                  } catch(_){}
                }, 35);
              }
              setTimeout(function(){ if (!done) finish([{ frameId: 0, result: null }]); }, 4000);
              if (B.executeScriptingTargeted) {
                B.executeScriptingTargeted(extId, reqId, Number(tId), allF, frameIdsJ, fStr, argsJ, filesJ);
              } else {
                B.executeScripting(extId, reqId, Number(tId), allF, fStr, argsJ, filesJ);
              }
            });
          }
          var out = [{ frameId: 0, result: null }];
          if (typeof cb === 'function') cb(out);
          return Promise.resolve(out);
        },
        insertCSS: function(o, cb){
          var B = getB();
          var tId = (o && o.target && o.target.tabId) || getActiveTabId();
          var allF = Boolean(o && o.target && o.target.allFrames);
          var frameIdsJ = JSON.stringify((o && o.target && o.target.frameIds) || []);
          var cssStr = (o && o.css) ? String(o.css) : '';
          var filesJ = JSON.stringify((o && o.files) || []);
          if (B && B.scriptingInsertCss) {
            B.scriptingInsertCss(extId, Number(tId), allF, frameIdsJ, cssStr, filesJ);
          }
          if (typeof cb === 'function') cb();
          return Promise.resolve();
        },
        removeCSS: function(o, cb){ if (typeof cb === 'function') cb(); return Promise.resolve(); },
        registerContentScripts: function(scripts, cb){
          var B = getB();
          if (B && B.scriptingManageContentScripts) B.scriptingManageContentScripts(extId, 'register', JSON.stringify(scripts || []));
          if (cb) cb();
          return Promise.resolve();
        },
        updateContentScripts: function(scripts, cb){
          var B = getB();
          if (B && B.scriptingManageContentScripts) B.scriptingManageContentScripts(extId, 'update', JSON.stringify(scripts || []));
          if (cb) cb();
          return Promise.resolve();
        },
        getRegisteredContentScripts: function(filter, cb){
          if (typeof filter === 'function') { cb = filter; filter = {}; }
          var B = getB();
          var arr = [];
          try {
            if (B && B.scriptingManageContentScripts) arr = JSON.parse(B.scriptingManageContentScripts(extId, 'get', JSON.stringify(filter || {})) || '[]');
          } catch(_){}
          if (cb) cb(arr);
          return Promise.resolve(arr);
        },
        unregisterContentScripts: function(filter, cb){
          if (typeof filter === 'function') { cb = filter; filter = {}; }
          var B = getB();
          if (B && B.scriptingManageContentScripts) B.scriptingManageContentScripts(extId, 'unregister', JSON.stringify(filter || {}));
          if (cb) cb();
          return Promise.resolve();
        }
      },
      alarms: {
        create: function(name, info){
          if (typeof name === 'object') { info = name; name = ''; }
          var delayMs = ((info && (info.delayInMinutes || info.periodInMinutes)) || 1) * 60000;
          if (delayMs > 0 && delayMs <= 60000) {
            setTimeout(function(){
              for (var i = 0; i < alarmListeners.length; i++) {
                try { alarmListeners[i]({ name: name || 'alarm', scheduledTime: Date.now() }); } catch(e){}
              }
            }, Math.min(delayMs, 5000));
          }
        },
        get: function(n, cb){ if (typeof n === 'function') cb = n; if (cb) cb(null); return Promise.resolve(null); },
        getAll: function(cb){ if (cb) cb([]); return Promise.resolve([]); },
        clear: function(n, cb){ if (typeof n === 'function') cb = n; if (cb) cb(true); return Promise.resolve(true); },
        clearAll: function(cb){ if (cb) cb(true); return Promise.resolve(true); },
        onAlarm: { addListener: function(fn){ if (typeof fn === 'function') alarmListeners.push(fn); }, removeListener: function(){} }
      },
      permissions: {
        contains: function(p, cb) { if (typeof cb === 'function') cb(true); return Promise.resolve(true); },
        request: function(p, cb) { if (typeof cb === 'function') cb(true); return Promise.resolve(true); },
        getAll: function(cb) { var r = { origins: ['<all_urls>'], permissions: ['storage'] }; if (typeof cb === 'function') cb(r); return Promise.resolve(r); },
        remove: function(p, cb) { if (typeof cb === 'function') cb(true); return Promise.resolve(true); },
        onAdded: noopEv(),
        onRemoved: noopEv()
      },
      i18n: {
        getMessage: function(k, subs) {
          var val = (i18nMap && i18nMap[k]) || k;
          if (typeof subs === 'string' || typeof subs === 'number') {
            val = val.replace('${'$'}1', String(subs));
          } else if (Array.isArray(subs)) {
            for (var i = 0; i < subs.length; i++) {
              val = val.replace('${'$'}' + (i + 1), String(subs[i]));
            }
          }
          return val;
        },
        getUILanguage: function() { return (navigator.language || 'en-US'); },
        getAcceptLanguages: function(cb){ var r = [navigator.language || 'en-US', 'en']; if (cb) cb(r); return Promise.resolve(r); }
      },
      action: {
        setBadgeText: function(o, cb){ if (typeof o === 'function') cb = o; if (typeof cb === 'function') cb(); return Promise.resolve(); },
        setBadgeBackgroundColor: function(o, cb){ if (typeof o === 'function') cb = o; if (typeof cb === 'function') cb(); return Promise.resolve(); },
        setBadgeTextColor: function(o, cb){ if (typeof o === 'function') cb = o; if (typeof cb === 'function') cb(); return Promise.resolve(); },
        setIcon: function(o, cb){ if (typeof o === 'function') cb = o; if (typeof cb === 'function') cb(); return Promise.resolve(); },
        setTitle: function(o, cb){ if (typeof o === 'function') cb = o; if (typeof cb === 'function') cb(); return Promise.resolve(); },
        setPopup: function(o, cb){ if (typeof o === 'function') cb = o; if (typeof cb === 'function') cb(); return Promise.resolve(); },
        getPopup: function(o, cb){ if (typeof o === 'function') cb = o; if (typeof cb === 'function') cb(''); return Promise.resolve(''); },
        openPopup: function(o, cb){ if (typeof o === 'function') cb = o; if (typeof cb === 'function') cb(); return Promise.resolve(); },
        getBadgeText: function(o, cb){ if (typeof o === 'function') cb = o; if (typeof cb === 'function') cb(''); return Promise.resolve(''); },
        enable: function(id, cb){ if (typeof id === 'function') cb = id; if (typeof cb === 'function') cb(); return Promise.resolve(); },
        disable: function(id, cb){ if (typeof id === 'function') cb = id; if (typeof cb === 'function') cb(); return Promise.resolve(); },
        onClicked: noopEv()
      },
      tabs: {
        query: function(q, cb){
          if (typeof q === 'function') { cb = q; q = {}; }
          var arr = getTabsList();
          if (q && typeof q === 'object' && !Array.isArray(q)) {
            arr = arr.filter(function(t) {
              if (typeof q.active === 'boolean' && Boolean(t.active) !== q.active) return false;
              if (typeof q.index === 'number' && t.index !== q.index) return false;
              if (typeof q.status === 'string' && t.status !== q.status) return false;
              if (q.url) {
                var pats = Array.isArray(q.url) ? q.url : [q.url];
                if (!window.__atMatchesRule(t.url, pats, [], false, [], [])) return false;
              }
              return true;
            });
          }
          if (typeof cb === 'function') cb(arr);
          return Promise.resolve(arr);
        },
        get: function(tabId, cb){
          var arr = getTabsList();
          var found = null;
          for (var i = 0; i < arr.length; i++) {
            if (arr[i].id === Number(tabId)) { found = arr[i]; break; }
          }
          var t = found || { id: Number(tabId) || 1000, active: true, url: location.href };
          if (typeof cb === 'function') cb(t);
          return Promise.resolve(t);
        },
        captureVisibleTab: function(winId, opts, cb) {
          if (typeof winId === 'function') { cb = winId; opts = {}; winId = 1; }
          else if (typeof opts === 'function') { cb = opts; opts = typeof winId === 'object' ? winId : {}; }
          var B = getB();
          var reqId = 'cap_' + extId + '_' + (reqSeq++) + '_' + Date.now();
          var tId = getActiveTabId();
          var fmt = (opts && opts.format) || 'png';
          var qual = (opts && typeof opts.quality === 'number') ? opts.quality : 92;
          if (B && B.captureVisibleTab) {
            return new Promise(function(resolve) {
              var done = false;
              var poll = null;
              var finish = function(val) {
                if (done) return;
                done = true;
                if (poll !== null) { clearInterval(poll); poll = null; }
                delete pendingReplies[reqId];
                resolve(val || '');
                if (cb) try { cb(val || ''); } catch(_){}
              };
              pendingReplies[reqId] = finish;
              if (B.takeRuntimeReply) {
                poll = setInterval(function(){
                  if (done) return;
                  try {
                    var rep = B.takeRuntimeReply(reqId);
                    if (rep !== null && rep !== undefined) {
                      window.__atResolveRuntimeReply(extId, reqId, String(rep));
                    }
                  } catch(_){}
                }, 40);
              }
              setTimeout(function(){ if (!done) finish(''); }, 5000);
              B.captureVisibleTab(extId, reqId, tId, fmt, qual);
            });
          }
          if (cb) cb('');
          return Promise.resolve('');
        },
        sendMessage: function(tabId, msg, optsOrCb, maybeCb){
          var B = getB();
          var sIdx = Number(tabId) >= 1000 ? (Number(tabId) - 1000) % 4 : 0;
          var cb = typeof optsOrCb === 'function' ? optsOrCb : (typeof maybeCb === 'function' ? maybeCb : null);
          var frameId = (optsOrCb && typeof optsOrCb === 'object' && typeof optsOrCb.frameId === 'number') ? optsOrCb.frameId : -1;
          var reqId = 'tm_' + extId + '_' + (reqSeq++) + '_' + Date.now();
          if (B && (B.sendTabMessageToFrameAsync || B.sendTabMessageAsync)) {
            return new Promise(function(resolve) {
              var done = false;
              var poll = null;
              var finish = function(val) {
                if (done) return;
                done = true;
                if (poll !== null) { clearInterval(poll); poll = null; }
                delete pendingReplies[reqId];
                resolve(val);
                if (cb) try { cb(val); } catch(_){}
              };
              pendingReplies[reqId] = finish;
              if (B.takeRuntimeReply) {
                poll = setInterval(function(){
                  if (done) return;
                  try {
                    var rep = B.takeRuntimeReply(reqId);
                    if (rep !== null && rep !== undefined) {
                      window.__atResolveRuntimeReply(extId, reqId, String(rep));
                    }
                  } catch(_){}
                }, 40);
              }
              setTimeout(function(){ if (!done) finish(undefined); }, 6000);
              var mStr = JSON.stringify(msg === undefined ? {} : msg);
              if (B.sendTabMessageToFrameAsync) {
                B.sendTabMessageToFrameAsync(extId, sIdx, frameId, reqId, mStr);
              } else {
                B.sendTabMessageAsync(extId, sIdx, reqId, mStr);
              }
            });
          }
          if (B && B.sendTabMessage) B.sendTabMessage(extId, sIdx, JSON.stringify(msg || {}));
          if (cb) cb({});
          return Promise.resolve({});
        },
        executeScript: function(tabId, details, cb){
          var B = getB();
          if (typeof tabId === 'object') { cb = details; details = tabId; tabId = getActiveTabId(); }
          var filesJ = details && details.file ? JSON.stringify([details.file]) : '[]';
          var funcStr = details && details.code ? ('function(){ ' + details.code + ' }') : '';
          if (B && B.executeScriptingTargeted) {
            var fIds = (details && typeof details.frameId === 'number') ? JSON.stringify([details.frameId]) : '[]';
            B.executeScriptingTargeted(extId, 'ts_' + (reqSeq++), Number(tabId) || 1000, Boolean(details && details.allFrames), fIds, funcStr, '[]', filesJ);
          } else if (B && B.executeScripting) {
            B.executeScripting(extId, 'ts_' + (reqSeq++), Number(tabId) || 1000, Boolean(details && details.allFrames), funcStr, '[]', filesJ);
          }
          var out = [null];
          if (typeof cb === 'function') cb(out);
          return Promise.resolve(out);
        },
        insertCSS: function(a, b, cb){
          if (typeof a === 'object') { cb = b; b = a; a = getActiveTabId(); }
          if (typeof b === 'function') { cb = b; b = {}; }
          var B = getB();
          if (B && B.scriptingInsertCss && b) {
            var fIds = typeof b.frameId === 'number' ? JSON.stringify([b.frameId]) : '[]';
            var fFiles = b.file ? JSON.stringify([b.file]) : '[]';
            B.scriptingInsertCss(extId, Number(a) || getActiveTabId(), Boolean(b.allFrames), fIds, String(b.code || ''), fFiles);
          }
          if (typeof cb === 'function') cb();
          return Promise.resolve();
        },
        create: function(opts, cb){ var t = { id: 1000, url: (opts && opts.url) || 'about:blank', active: true }; if (typeof cb === 'function') cb(t); return Promise.resolve(t); },
        update: function(id, opts, cb){ if (typeof id === 'object') { cb = opts; opts = id; id = 1000; } var t = { id: id || 1000, url: (opts && opts.url) || location.href, active: true }; if (typeof cb === 'function') cb(t); return Promise.resolve(t); },
        remove: function(id, cb){ if (typeof cb === 'function') cb(); return Promise.resolve(); },
        reload: function(id, opts, cb){ if (typeof id === 'function') cb = id; else if (typeof opts === 'function') cb = opts; if (typeof cb === 'function') cb(); return Promise.resolve(); },
        onUpdated: {
          addListener: function(fn){ if (typeof fn === 'function' && tabUpdListeners.indexOf(fn) === -1) tabUpdListeners.push(fn); },
          removeListener: function(fn){ var i = tabUpdListeners.indexOf(fn); if (i >= 0) tabUpdListeners.splice(i, 1); },
          hasListener: function(fn){ return tabUpdListeners.indexOf(fn) >= 0; }
        },
        onRemoved: noopEv(),
        onCreated: noopEv(),
        onActivated: noopEv(),
        onReplaced: noopEv()
      },
      windows: {
        getCurrent: function(o, cb){ if (typeof o === 'function') cb = o; var w = { id: 1, focused: true }; if (typeof cb === 'function') cb(w); return Promise.resolve(w); },
        getLastFocused: function(o, cb){ if (typeof o === 'function') cb = o; var w = { id: 1, focused: true }; if (typeof cb === 'function') cb(w); return Promise.resolve(w); },
        getAll: function(o, cb){ if (typeof o === 'function') cb = o; var a = [{ id: 1, focused: true }]; if (typeof cb === 'function') cb(a); return Promise.resolve(a); },
        onFocusChanged: noopEv()
      },
      notifications: {
        create: function(a, b, c){ var cb = typeof b === 'function' ? b : (typeof c === 'function' ? c : null); if (typeof cb === 'function') cb('n1'); return Promise.resolve('n1'); },
        clear: function(id, cb){ if (typeof cb === 'function') cb(true); return Promise.resolve(true); },
        onClicked: noopEv()
      },
      contextMenus: {
        create: function(o, cb){ if (typeof cb === 'function') cb(); return 'm1'; },
        update: function(id, p, cb){ if (typeof cb === 'function') cb(); return Promise.resolve(); },
        remove: function(id, cb){ if (typeof cb === 'function') cb(); return Promise.resolve(); },
        removeAll: function(cb){ if (typeof cb === 'function') cb(); return Promise.resolve(); },
        onClicked: noopEv()
      },
      cookies: {
        get: function(d, cb){ if (typeof cb === 'function') cb(null); return Promise.resolve(null); },
        getAll: function(d, cb){ if (typeof cb === 'function') cb([]); return Promise.resolve([]); },
        set: function(d, cb){ if (typeof cb === 'function') cb(null); return Promise.resolve(null); },
        remove: function(d, cb){ if (typeof cb === 'function') cb(null); return Promise.resolve(null); },
        onChanged: noopEv()
      },
      management: {
        getSelf: function(cb){ var m = { id: extId, name: manifestObj.name || 'Extension', version: manifestObj.version || '1.0', enabled: true, installType: 'normal' }; if (typeof cb === 'function') cb(m); return Promise.resolve(m); },
        getAll: function(cb){ if (typeof cb === 'function') cb([]); return Promise.resolve([]); }
      },
      webRequest: {
        onBeforeRequest: noopEv(),
        onBeforeSendHeaders: noopEv(),
        onHeadersReceived: noopEv(),
        onCompleted: noopEv(),
        onErrorOccurred: noopEv()
      },
      webNavigation: {
        onBeforeNavigate: noopEv(),
        onCommitted: {
          addListener: function(fn){ if (typeof fn === 'function' && wnCommittedListeners.indexOf(fn) === -1) wnCommittedListeners.push(fn); },
          removeListener: function(fn){ var i = wnCommittedListeners.indexOf(fn); if (i >= 0) wnCommittedListeners.splice(i, 1); },
          hasListener: function(fn){ return wnCommittedListeners.indexOf(fn) >= 0; }
        },
        onCompleted: {
          addListener: function(fn){ if (typeof fn === 'function' && wnCompletedListeners.indexOf(fn) === -1) wnCompletedListeners.push(fn); },
          removeListener: function(fn){ var i = wnCompletedListeners.indexOf(fn); if (i >= 0) wnCompletedListeners.splice(i, 1); },
          hasListener: function(fn){ return wnCompletedListeners.indexOf(fn) >= 0; }
        },
        onDOMContentLoaded: noopEv(),
        getAllFrames: function(d, cb){
          var B = getB();
          var tId = (d && d.tabId) ? Number(d.tabId) : getActiveTabId();
          var res = [];
          try {
            if (B && B.getTabFramesJson) res = JSON.parse(B.getTabFramesJson(tId) || '[]');
          } catch(_){}
          if (!Array.isArray(res) || res.length === 0) res = [{ frameId: 0, parentFrameId: -1, url: location.href, errorOccurred: false }];
          if (typeof cb === 'function') cb(res);
          return Promise.resolve(res);
        }
      },
      declarativeNetRequest: {
        RuleActionType: { BLOCK: 'block', REDIRECT: 'redirect', ALLOW: 'allow', UPGRADE_SCHEME: 'upgradeScheme', MODIFY_HEADERS: 'modifyHeaders', ALLOW_ALL_REQUESTS: 'allowAllRequests' },
        ResourceType: { MAIN_FRAME: 'main_frame', SUB_FRAME: 'sub_frame', STYLESHEET: 'stylesheet', SCRIPT: 'script', IMAGE: 'image', FONT: 'font', OBJECT: 'object', XMLHTTPREQUEST: 'xmlhttprequest', PING: 'ping', MEDIA: 'media', WEBSOCKET: 'websocket', OTHER: 'other' },
        updateDynamicRules: function(o, cb){
          var B = getB();
          if (B && B.dnrManageRules) B.dnrManageRules(extId, 'dynamic', 'update', JSON.stringify(o || {}));
          if (typeof cb === 'function') cb();
          return Promise.resolve();
        },
        getDynamicRules: function(f, cb){
          if (typeof f === 'function') cb = f;
          var B = getB();
          var res = [];
          try { if (B && B.dnrManageRules) res = JSON.parse(B.dnrManageRules(extId, 'dynamic', 'get', '{}') || '[]'); } catch(_){}
          if (typeof cb === 'function') cb(res);
          return Promise.resolve(res);
        },
        updateSessionRules: function(o, cb){
          var B = getB();
          if (B && B.dnrManageRules) B.dnrManageRules(extId, 'session', 'update', JSON.stringify(o || {}));
          if (typeof cb === 'function') cb();
          return Promise.resolve();
        },
        getSessionRules: function(f, cb){
          if (typeof f === 'function') cb = f;
          var B = getB();
          var res = [];
          try { if (B && B.dnrManageRules) res = JSON.parse(B.dnrManageRules(extId, 'session', 'get', '{}') || '[]'); } catch(_){}
          if (typeof cb === 'function') cb(res);
          return Promise.resolve(res);
        },
        updateEnabledRulesets: function(o, cb){ if (typeof cb === 'function') cb(); return Promise.resolve(); },
        getEnabledRulesets: function(cb){ if (typeof cb === 'function') cb([]); return Promise.resolve([]); },
        isRegexSupported: function(o, cb){ var r = { isSupported: true }; if (typeof cb === 'function') cb(r); return Promise.resolve(r); }
      }
    };
    shim.browserAction = shim.action;
    if (isBg || location.origin === 'https://ext-assets.local') {
      if (!window.chrome || typeof window.chrome !== 'object') window.chrome = {};
      try { Object.assign(window.chrome, shim); } catch(_) { window.chrome = shim; }
      if (!window.browser || typeof window.browser !== 'object') window.browser = {};
      try { Object.assign(window.browser, shim); } catch(_) { window.browser = shim; }
    }
    return shim;
  };
}
        """.trimIndent()
    }
}
