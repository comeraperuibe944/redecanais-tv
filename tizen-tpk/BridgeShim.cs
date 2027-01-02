using System;
using System.Collections.Generic;
using System.Text;

namespace RedeCanaisTV
{
    public static class BridgeShim
    {
        public static string JsEscape(string s)
        {
            if (string.IsNullOrEmpty(s)) return "";
            var sb = new StringBuilder(s.Length + 16);
            for (int i = 0; i < s.Length; i++)
            {
                char c = s[i];
                switch (c)
                {
                    case '\\': sb.Append("\\\\"); break;
                    case '\'': sb.Append("\\'"); break;
                    case '"': sb.Append("\\\""); break;
                    case '\r': sb.Append("\\r"); break;
                    case '\n': sb.Append("\\n"); break;
                    case '\t': sb.Append("\\t"); break;
                    case '\u2028': sb.Append("\\u2028"); break;
                    case '\u2029': sb.Append("\\u2029"); break;
                    default: sb.Append(c); break;
                }
            }
            return sb.ToString();
        }

        public static string BuildInjectCssJs(string cssText)
        {
            var esc = JsEscape(cssText ?? "");
            return "(function(){try{" +
                   "var el=document.getElementById('rc-tv-style');" +
                   "if(!el){el=document.createElement('style');el.id='rc-tv-style';(document.head||document.documentElement).appendChild(el);}" +
                   "el.textContent='" + esc + "';" +
                   "}catch(e){}})();";
        }

        public static string BuildTpkThemeCss()
        {
            return
                "html,body{background:#0e0c21!important;color:#fff!important;}" +
                "html.rc-tpk-series-page header,html.rc-tpk-series-page .pm-top-head,html.rc-tpk-series-page nav," +
                "html.rc-tpk-series-page footer,html.rc-tpk-series-page .container-footer,html.rc-tpk-series-page .pm-video-watch-sidebar," +
                "html.rc-tpk-series-page .pm-ul-sidelist-videos,html.rc-tpk-series-page #pm-related,html.rc-tpk-series-page .related-videos," +
                "html.rc-tpk-series-page .chat-container,html.rc-tpk-series-page .rc-watch-taxonomy,html.rc-tpk-series-page #chat-iframe," +
                "html.rc-tpk-series-page .pm-user-header,html.rc-tpk-series-page .col-md-4,html.rc-tpk-series-page #secondary," +
                "html.rc-tpk-series-page .pm-video-share{display:none!important;}" +
                "html.rc-tpk-series-page body{padding:40px 64px 96px!important;background:#0e0c21!important;overflow-x:hidden!important;}" +
                "html.rc-tpk-series-page .pm-video-watch-main{width:100%!important;max-width:100%!important;float:none!important;margin:0 auto!important;padding:0!important;}" +
                "html.rc-tpk-series-page [itemprop='description']{font-size:36px!important;line-height:2.0!important;color:#e8e6ff!important;background:#151230!important;padding:38px 48px!important;border-radius:20px!important;border:1px solid rgba(123,91,245,0.32)!important;}" +
                "html.rc-tpk-series-page [itemprop='description'] a[href]{display:inline-block!important;margin:8px 0 8px 16px!important;padding:14px 32px!important;border-radius:12px!important;background:#2a2357!important;color:#fff!important;font-size:34px!important;font-weight:700!important;text-decoration:none!important;border:4px solid transparent!important;}" +
                "html.rc-tpk-series-page [itemprop='description'] a[href][data-rc-focus='1']{background:#7b5bf5!important;border-color:#fff!important;box-shadow:0 0 22px rgba(123,91,245,0.9)!important;outline:none!important;}" +
                "html.rc-tpk-series-page .rc-backdrop-frame{display:block!important;margin:0 auto 28px!important;border-radius:16px!important;}" +
                "html.rc-tpk-series-page .rc-tpk-hide-raw body{visibility:hidden!important;}" +
                // True 1920x1080 1x-DPR living-room Extra Grande (XL) UI & Typography
                "html.rc-scale-xl #rc-st-rail{width:112px!important;padding-top:28px!important;}" +
                "html.rc-scale-xl .rc-st-rail-btn{width:74px!important;height:74px!important;margin-bottom:20px!important;border-radius:18px!important;}" +
                "html.rc-scale-xl .rc-st-rail-btn svg{width:38px!important;height:38px!important;}" +
                "html.rc-scale-xl .rc-st-rail-tip{left:84px!important;font-size:26px!important;padding:12px 20px!important;}" +
                "html.rc-scale-xl #rc-st-main{margin-left:122px!important;padding:22px 40px 48px 14px!important;}" +
                "html.rc-scale-xl .rc-st-topbar{height:94px!important;margin-bottom:28px!important;}" +
                "html.rc-scale-xl .rc-st-search-pill{width:1020px!important;height:86px!important;padding:0 30px 0 36px!important;}" +
                "html.rc-scale-xl .rc-st-section{margin-bottom:36px!important;}" +
                "html.rc-scale-xl .rc-st-card{flex:0 0 340px!important;width:340px!important;margin-right:32px!important;}" +
                "html.rc-scale-xl .rc-st-poster-wrap,html.rc-scale-xl .rc-st-poster,html.rc-scale-xl .rc-st-skeleton{width:340px!important;height:506px!important;border-radius:14px!important;}" +
                "html.rc-scale-xl .rc-st-skeleton{flex:0 0 340px!important;margin-right:32px!important;}" +
                "html.rc-scale-xl .rc-st-picker-item{padding:18px 24px!important;margin-bottom:14px!important;}" +
                "html.rc-scale-xl .rc-st-picker-thumb{width:96px!important;height:142px!important;flex:0 0 96px!important;margin-right:24px!important;}" +
                "html.rc-scale-xl .rc-st-set-row{padding:20px 24px!important;margin-bottom:14px!important;}" +
                "html.rc-scale-xl .rc-st-key{min-width:82px!important;padding:16px 18px!important;font-size:28px!important;}" +
                "html.rc-font-xl .rc-st-sec-title{font-size:52px!important;margin:0 0 14px 10px!important;}" +
                "html.rc-font-xl .rc-st-card-title{font-size:34px!important;line-height:1.24!important;max-height:90px!important;margin-top:12px!important;}" +
                "html.rc-font-xl .rc-st-poster-fallback{font-size:24px!important;}" +
                "html.rc-font-xl .rc-st-search-pill{font-size:34px!important;}" +
                "html.rc-font-xl .rc-st-btn{font-size:32px!important;padding:18px 34px!important;}" +
                "html.rc-font-xl .rc-st-modal-title{font-size:46px!important;}" +
                "html.rc-font-xl .rc-st-modal-sub{font-size:30px!important;}" +
                "html.rc-font-xl .rc-st-picker-name{font-size:36px!important;}" +
                "html.rc-font-xl .rc-st-picker-meta{font-size:26px!important;}" +
                "html.rc-font-xl .rc-st-set-label{font-size:36px!important;}" +
                "html.rc-font-xl .rc-st-set-desc{font-size:26px!important;}" +
                "html.rc-font-xl .rc-st-set-val{font-size:28px!important;padding:10px 22px!important;}" +
                "html.rc-font-xl .rc-st-set-footer{font-size:22px!important;}" +
                "html.rc-font-xl #rc-st-search-input,html.rc-font-xl .rc-st-search-input{font-size:34px!important;min-height:76px!important;}" +
                "#rc-tpk-fs-loader{position:fixed;inset:0;background:#0e0c21;color:#fff;display:flex;flex-direction:column;align-items:center;justify-content:center;z-index:2147483647;font-family:sans-serif;}" +
                "#rc-tpk-fs-loader .t{font-size:48px;font-weight:700;margin-bottom:14px;}" +
                "#rc-tpk-fs-loader .s{font-size:30px;color:#b2ace0;}";
        }

        public static string BuildBridgeJs(int otaVersion, List<string> tvPatterns, string tpkThemeCss)
        {
            var patsSb = new StringBuilder("[");
            if (tvPatterns != null)
            {
                for (int i = 0; i < tvPatterns.Count; i++)
                {
                    if (i > 0) patsSb.Append(',');
                    patsSb.Append('\'').Append(JsEscape(tvPatterns[i])).Append('\'');
                }
            }
            patsSb.Append(']');
            var escTheme = JsEscape(tpkThemeCss ?? "");

            return @"(function(){
  // Always ensure TPK purple theme CSS is present
  try {
    var tel = document.getElementById('rc-tpk-theme');
    if (!tel) {
      tel = document.createElement('style');
      tel.id = 'rc-tpk-theme';
      (document.head || document.documentElement).appendChild(tel);
    }
    tel.textContent = '" + escTheme + @"';
  } catch (eTheme) {}

  // Default Extra Grande (XL) UI & text scale on first TPK launch
  try {
    if (!localStorage.getItem('rc_tpk_xl_seeded_v2')) {
      localStorage.setItem('rc_tpk_xl_seeded_v2', '1');
      localStorage.setItem('rc_tpk_xl_seeded_v1', '1');
      var prevS = null;
      try { prevS = JSON.parse(localStorage.getItem('rc_st_settings_v2') || 'null'); } catch (eP) {}
      localStorage.setItem('rc_st_settings_v2', JSON.stringify({
        uiScale: 'xl',
        fontScale: 'xl',
        showImdb: !!(prevS && prevS.showImdb),
        defaultHome: (prevS && prevS.defaultHome) || 'stremio',
        autoPlaySingle: prevS && typeof prevS.autoPlaySingle === 'boolean' ? prevS.autoPlaySingle : true
      }));
    }
    var rawSet = localStorage.getItem('rc_st_settings_v2');
    var parsedSet = rawSet ? JSON.parse(rawSet) : null;
    var uSc = (parsedSet && parsedSet.uiScale) || 'xl';
    var fSc = (parsedSet && parsedSet.fontScale) || 'xl';
    document.documentElement.classList.remove('rc-scale-sm','rc-scale-md','rc-scale-lg','rc-scale-xl','rc-font-sm','rc-font-md','rc-font-lg','rc-font-xl');
    document.documentElement.classList.add('rc-scale-' + uSc, 'rc-font-' + fSc);
  } catch (eSc) {}

  // Apply purple series-list page styling immediately so user never sees raw RedeCanais HTML
  var curLow = String(location.href || '').toLowerCase();
  if (curLow.indexOf('lista-de-episodios') !== -1) {
    try { document.documentElement.classList.add('rc-tpk-series-page'); } catch (eSp) {}
  }

  if (window.__rcTizenTpkShimInstalled) return;
  window.__rcTizenTpkShimInstalled = true;

  var HIST_KEY = 'rc_tpk_watch_history_v1';
  var OTA_LABEL = 'Tizen Nativo (.TPK) • OTA v" + otaVersion + @" • Bridge v2';
  window.__rcTvChannelPatterns = " + patsSb + @";
  window.__rcTpkNextEp = null;
  window.__rcTpkPendingMeta = null;
  window.__rcTpkExiting = false;

  function postNative(payload) {
    try {
      if (window.rcNative && typeof window.rcNative.postMessage === 'function') {
        window.rcNative.postMessage(JSON.stringify(payload));
        return true;
      }
    } catch (e) {}
    return false;
  }

  function readJson(k, fb) {
    try { var r = localStorage.getItem(k); return r ? JSON.parse(r) : fb; } catch (e) { return fb; }
  }
  function writeJson(k, v) {
    try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) {}
  }
  function normKey(u) {
    var s = String(u || '').replace(/^\s+|\s+$/g, '');
    if (!s) return '';
    var m = s.match(/^https?:\/\/[^\/]+(\/[^?#]*)?(\?[^#]*)?/i);
    if (m) return ((m[1] || '/').replace(/\/+$/, '') || '/') + (m[2] || '');
    return s;
  }

  function getDocScrollTopNow() {
    return window.pageYOffset || window.scrollY ||
      (document.documentElement && document.documentElement.scrollTop) ||
      (document.body && document.body.scrollTop) || 0;
  }

  // Strip heavy unused DOM nodes (chat iframe, ads, sidebars, related thumbs) to save 1GB TV RAM
  function cleanPageMemory(keepPlayer) {
    try {
      var junkSels = [
        '#chat-iframe', '.chat-container', '.pm-video-watch-sidebar',
        '.pm-ul-sidelist-videos', '#pm-related', '.related-videos',
        '.pm-video-share', '.rc-watch-taxonomy', '#secondary',
        'ins.adsbygoogle', 'iframe[src*=""doubleclick""]', 'iframe[src*=""googlesyndication""]'
      ];
      for (var i = 0; i < junkSels.length; i++) {
        var nodes = document.querySelectorAll(junkSels[i]);
        for (var j = 0; j < nodes.length; j++) {
          var n = nodes[j];
          if (keepPlayer && (n.id === 'rcPlayer' || (n.querySelector && n.querySelector('#rcPlayer, iframe[name=""Player""]')))) continue;
          try {
            if (n.tagName === 'IFRAME') n.src = 'about:blank';
            var subIfs = n.querySelectorAll ? n.querySelectorAll('iframe') : [];
            for (var k = 0; k < subIfs.length; k++) {
              try { subIfs[k].src = 'about:blank'; } catch (eS) {}
            }
            if (n.parentNode) n.parentNode.removeChild(n);
          } catch (eRm) {}
        }
      }
      if (keepPlayer) {
        var allIfs = document.querySelectorAll('iframe');
        for (var fi = 0; fi < allIfs.length; fi++) {
          var f = allIfs[fi];
          if (f.id === 'rcPlayer' || f.name === 'Player') continue;
          try { f.src = 'about:blank'; if (f.parentNode) f.parentNode.removeChild(f); } catch (eF) {}
        }
      }
    } catch (e) {}
  }

  if (curLow.indexOf('lista-de-episodios') !== -1) {
    setTimeout(function() { cleanPageMemory(false); }, 150);
  }

  function isSeriesOrWebOnly(vSrc, antigo, iframeSrc, pageUrl) {
    var lowPage = String(pageUrl || location.href || '').toLowerCase();
    var lowIf = String(iframeSrc || '').toLowerCase();
    var lowV = String(vSrc || '').toLowerCase();
    if (lowIf.indexOf('/x/v/') !== -1 || lowIf.indexOf('/x/p/') !== -1) return true;
    if (lowV.indexOf('pages.dev') !== -1 || lowV.indexOf('/x/s/') !== -1 || lowV.indexOf('/x/v/') !== -1) return true;
    if (/episodio|epis%c3%b3dio|temporada|capitulo|cap-?\d|ep-?\d|s\d+e\d+|\d+x\d+/i.test(lowPage)) return true;
    if (!antigo && !lowV) return true;
    return false;
  }

  window.AndroidCompat = {
    getOtaVersionLabel: function() { return OTA_LABEL; },
    getWatchHistoryJson: function() {
      return JSON.stringify(readJson(HIST_KEY, []));
    },
    // Guaranteed vertical scrolling on Tizen NUI WebView (direct DOM scroll + native ScrollBy fallback)
    smoothScrollTo: function(targetY, vw, docH) {
      var clamped = Math.max(0, Math.round(targetY || 0));
      var before = getDocScrollTopNow();
      var dy = clamped - before;
      try { window.scrollTo(0, clamped); } catch (e1) {}
      try { if (document.documentElement) document.documentElement.scrollTop = clamped; } catch (e2) {}
      try { if (document.body) document.body.scrollTop = clamped; } catch (e3) {}
      var after = getDocScrollTopNow();
      if (Math.abs(after - before) < 4 && Math.abs(dy) >= 8) {
        postNative({ type: 'scrollBy', dy: String(dy) });
      }
    },
    cancelSmoothScroll: function() {},
    reportWebVideoProgress: function(url, title, poster, posMs, durMs) {
      var key = normKey(url);
      if (!key || typeof posMs !== 'number' || !isFinite(posMs) || posMs < 0) return;
      var list = readJson(HIST_KEY, []);
      if (!Array.isArray(list)) list = [];
      var prev = null;
      var nextList = [];
      for (var i = 0; i < list.length; i++) {
        var it = list[i];
        if (!it) continue;
        if (it.url === url || normKey(it.url) === key || (it.key && normKey(it.key) === key)) {
          if (!prev) prev = it;
        } else {
          nextList.push(it);
        }
      }
      var safeDur = (typeof durMs === 'number' && isFinite(durMs) && durMs > 0) ? durMs : 0;
      var savePos = posMs;
      var saveDur = safeDur;
      if (prev && (prev.positionMs || 0) > 5000 && posMs < 5000 && (safeDur <= 0 || posMs < safeDur - 5000)) {
        savePos = prev.positionMs;
        if (safeDur <= 0) saveDur = prev.durationMs || 0;
      }
      var meta = window.__rcTpkPendingMeta || {};
      var ratio = saveDur > 0 ? (savePos / saveDur) : 0;
      nextList.unshift({
        key: key,
        url: url,
        title: String(title || '').trim() || (prev && prev.title) || meta.title || 'Continuar',
        poster: String(poster || '').trim() || (prev && prev.poster) || meta.poster || '',
        positionMs: savePos,
        durationMs: saveDur,
        progressPct: saveDur > 0 ? Math.min(99, Math.round(ratio * 100)) : 0,
        updatedAt: Date.now()
      });
      if (nextList.length > 200) nextList.length = 200;
      writeJson(HIST_KEY, nextList);
    },
    getResumePositionMs: function(url) {
      var key = normKey(url);
      if (!key) return 0;
      var list = readJson(HIST_KEY, []);
      if (!Array.isArray(list)) return 0;
      for (var i = 0; i < list.length; i++) {
        var it = list[i];
        if (it && (it.url === url || normKey(it.url) === key)) {
          var pos = it.positionMs || 0;
          var dur = it.durationMs || 0;
          if (dur > 0 && pos >= dur - 5000) return 0;
          return pos > 5000 ? Math.max(0, pos - 5000) : 0;
        }
      }
      return 0;
    },
    clearWatchHistory: function() {
      try { localStorage.removeItem(HIST_KEY); } catch (e) {}
    },
    getWatchThresholdsJson: function() {
      return JSON.stringify({ minMinutes: 0, completePct: 0 });
    },
    setWatchThresholds: function() {},
    clearCatalogCache: function() {
      postNative({ type: 'clearCatalogCache' });
    },
    fetchStremioCatalog: function(rowId, primary, fallback) {
      postNative({ type: 'fetchCatalog', rowId: String(rowId || ''), primary: String(primary || ''), fallback: String(fallback || '') });
    },
    launchCompatPlayer: function(vSrc, antigo, iframeSrc, pageUrl, title) {
      cleanPageMemory(true);
      var hasSafeNative = !!(window.__rcTpkNativeVersion && window.__rcTpkNativeVersion >= 104);
      var useWebFsDirectly = !hasSafeNative || isSeriesOrWebOnly(vSrc, antigo, iframeSrc, pageUrl);
      if (useWebFsDirectly) {
        try {
          if (window.__rcTvNav && window.__rcTvNav.onCompatAttemptFailed) {
            window.__rcTvNav.onCompatAttemptFailed('webview_fs');
          }
        } catch (eFail) {}
        if (window.__rcTpkActivateWebViewFullscreen) {
          window.__rcTpkActivateWebViewFullscreen();
        }
        postNative({ type: 'homeReady' });
        return;
      }
      postNative({
        type: 'launchPlayer',
        vSrc: String(vSrc || ''),
        antigo: String(antigo || ''),
        iframeSrc: String(iframeSrc || ''),
        pageUrl: String(pageUrl || location.href || ''),
        title: String(title || document.title || '')
      });
    },
    onStremioHomeReady: function() {
      postNative({ type: 'homeReady' });
    },
    releaseHomeResources: function() {
      postNative({ type: 'freeMemory' });
    },
    beginMediaTransition: function(title) {
      postNative({ type: 'mediaTransition', title: String(title || '') });
    },
    setCurrentPageMeta: function(url, title, poster, isHome) {
      window.__rcTpkPendingMeta = { url: url || '', title: title || '', poster: poster || '', isHome: !!isHome };
    },
    setPendingWatchMeta: function(title, poster) {
      window.__rcTpkPendingMeta = { title: title || '', poster: poster || '' };
    },
    setPendingWatchMetaEx: function(title, poster, id, type, year) {
      window.__rcTpkPendingMeta = { title: title || '', poster: poster || '', id: id || '', type: type || '', year: year || '' };
    },
    setEpisodeQueue: function() {},
    setNextEpisodeHint: function(nextUrl, nextTitle) {
      window.__rcTpkNextEp = nextUrl ? { url: nextUrl, title: nextTitle || '' } : null;
    },
    syncTvChannels: function() {}
  };

  function collectDocs() {
    var docs = [document];
    try {
      var frames = document.querySelectorAll('#rcPlayer, iframe[name=""Player""], iframe');
      for (var i = 0; i < frames.length; i++) {
        try {
          var d = frames[i].contentDocument;
          if (!d) continue;
          docs.push(d);
          var sub = d.querySelectorAll('iframe');
          for (var j = 0; j < sub.length; j++) {
            try {
              var sd = sub[j].contentDocument;
              if (sd) docs.push(sd);
            } catch (e2) {}
          }
        } catch (e1) {}
      }
    } catch (e0) {}
    return docs;
  }

  function findInnerVideo() {
    var docs = collectDocs();
    for (var i = 0; i < docs.length; i++) {
      try {
        var v = docs[i].querySelector('video');
        if (v) return v;
      } catch (e) {}
    }
    return null;
  }

  function tryClickPlayGates() {
    var docs = collectDocs();
    for (var i = 0; i < docs.length; i++) {
      try {
        var d = docs[i];
        var btn = d.querySelector('#bp-pplay, .vjs-big-play-button, button[aria-label*=""Play"" i], .bp-play-btn');
        if (btn && btn.offsetParent !== null && typeof btn.click === 'function') {
          btn.click();
        }
      } catch (e) {}
    }
  }

  function showFsLoader(msg) {
    try {
      var el = document.getElementById('rc-tpk-fs-loader');
      if (!el) {
        el = document.createElement('div');
        el.id = 'rc-tpk-fs-loader';
        el.innerHTML = '<div class=""t"">RedeCanais TV</div><div class=""s"">' + (msg || 'Carregando vídeo...') + '</div>';
        (document.documentElement || document.body).appendChild(el);
      } else {
        var s = el.querySelector('.s');
        if (s && msg) s.textContent = msg;
        el.style.display = 'flex';
      }
    } catch (e) {}
  }

  function hideFsLoader() {
    try {
      var el = document.getElementById('rc-tpk-fs-loader');
      if (el) el.style.display = 'none';
    } catch (e) {}
  }

  function hasCrossOriginPlayerIframe(fr) {
    try {
      if (!fr) return false;
      var doc = fr.contentDocument || (fr.contentWindow && fr.contentWindow.document);
      return !doc;
    } catch (e) {
      return true;
    }
  }

  var __rcLastGateClickAt = 0;
  var __rcTriedMutedPlay = false;

  function applyWebViewFullscreenNow() {
    if (window.__rcTpkExiting) return false;
    var fr = document.getElementById('rcPlayer') || document.querySelector('iframe[name=""Player""]');
    if (!fr) return false;
    try {
      document.documentElement.classList.add('rc-jc');
      if (document.body) document.body.classList.add('rc-player-fullscreen');
      fr.style.setProperty('position', 'fixed', 'important');
      fr.style.setProperty('top', '0', 'important');
      fr.style.setProperty('left', '0', 'important');
      fr.style.setProperty('width', '100vw', 'important');
      fr.style.setProperty('height', '100vh', 'important');
      fr.style.setProperty('max-width', 'none', 'important');
      fr.style.setProperty('max-height', 'none', 'important');
      fr.style.setProperty('z-index', '2147483645', 'important');
      fr.style.setProperty('visibility', 'visible', 'important');
      fr.style.setProperty('background', '#000', 'important');
    } catch (e) {}
    try {
      var v = findInnerVideo();
      if (v) {
        if (v.readyState >= 2 || v.currentTime > 0 || !v.paused) {
          if (v.muted && !__rcTriedMutedPlay) { try { v.muted = false; } catch (eM) {} }
          hideFsLoader();
          return true;
        }
        var p = v.play();
        if (p && typeof p.catch === 'function') {
          p.catch(function() {
            if (!__rcTriedMutedPlay) {
              __rcTriedMutedPlay = true;
              try { v.muted = true; v.play(); } catch (eM2) {}
            }
            var now = Date.now();
            if (now - __rcLastGateClickAt > 2500) {
              __rcLastGateClickAt = now;
              tryClickPlayGates();
            }
          });
        }
      } else {
        if (hasCrossOriginPlayerIframe(fr)) {
          return 'cross_origin';
        }
        var now2 = Date.now();
        if (now2 - __rcLastGateClickAt > 2500) {
          __rcLastGateClickAt = now2;
          tryClickPlayGates();
        }
      }
    } catch (eV) {}
    return false;
  }

  window.__rcTpkActivateWebViewFullscreen = function() {
    window.__rcTpkExiting = false;
    __rcTriedMutedPlay = false;
    __rcLastGateClickAt = 0;
    cleanPageMemory(true);
    var okNow = applyWebViewFullscreenNow();
    if (okNow === true) {
      hideFsLoader();
      return;
    }
    showFsLoader('Carregando vídeo...');
    if (window.__rcTpkFsTimer) clearInterval(window.__rcTpkFsTimer);
    var ticks = 0;
    var crossOriginTicks = 0;
    window.__rcTpkFsTimer = setInterval(function() {
      if (window.__rcTpkExiting) {
        clearInterval(window.__rcTpkFsTimer);
        window.__rcTpkFsTimer = 0;
        return;
      }
      ticks++;
      var res = applyWebViewFullscreenNow();
      if (res === 'cross_origin') crossOriginTicks++;
      // Never block user behind 'Carregando vídeo...' for long:
      // cross-origin iframes hide loader after ~2s (3 ticks), max total wait ~7s (10 ticks).
      if (res === true || crossOriginTicks >= 3 || ticks >= 10) {
        hideFsLoader();
        clearInterval(window.__rcTpkFsTimer);
        window.__rcTpkFsTimer = 0;
      }
    }, 700);
  };

  window.__rcTpkTeardownAndBack = function(targetUrl) {
    window.__rcTpkExiting = true;
    if (window.__rcTpkFsTimer) {
      clearInterval(window.__rcTpkFsTimer);
      window.__rcTpkFsTimer = 0;
    }
    try {
      var v = findInnerVideo();
      if (v && isFinite(v.currentTime) && isFinite(v.duration) && v.duration > 30) {
        window.AndroidCompat.reportWebVideoProgress(location.href, document.title || '', '', Math.round(v.currentTime * 1000), Math.round(v.duration * 1000));
      }
    } catch (eSave) {}
    try {
      var docs = collectDocs();
      for (var i = 0; i < docs.length; i++) {
        var vids = docs[i].querySelectorAll('video');
        for (var vi = 0; vi < vids.length; vi++) {
          try {
            vids[vi].pause();
            vids[vi].muted = true;
            vids[vi].removeAttribute('src');
            vids[vi].load();
          } catch (eV) {}
        }
      }
    } catch (eStop) {}
    try {
      var frs = document.querySelectorAll('#rcPlayer, iframe[name=""Player""]');
      for (var fi = 0; fi < frs.length; fi++) {
        try { frs[fi].src = 'about:blank'; } catch (eF) {}
      }
    } catch (eFr) {}
    try {
      document.documentElement.classList.remove('rc-jc', 'rc-player-fullscreen');
      if (document.body) document.body.classList.remove('rc-jc', 'rc-player-fullscreen');
    } catch (eCl) {}
    hideFsLoader();
    postNative({ type: 'navigateSafe', url: String(targetUrl || '') });
  };

  window.__rcTpkHandleKey = function(key) {
    var fr = document.getElementById('rcPlayer') || document.querySelector('iframe[name=""Player""]');
    var inFs = !!(fr && (document.documentElement.classList.contains('rc-jc') || (document.body && document.body.classList.contains('rc-player-fullscreen'))));

    if (inFs) {
      var v = findInnerVideo();
      if (key === 'enter' || key === 'playpause') {
        hideFsLoader();
        if (v) {
          if (v.paused) { try { v.muted = false; v.play(); } catch (e) {} }
          else { try { v.pause(); } catch (e) {} }
          return;
        }
        tryClickPlayGates();
        if (window.__rcTvNav && window.__rcTvNav.togglePlayPause) window.__rcTvNav.togglePlayPause();
        return;
      }
      if (key === 'left' || key === 'rewind') {
        if (v && isFinite(v.currentTime)) { try { v.currentTime = Math.max(0, v.currentTime - 10); } catch (e) {} }
        return;
      }
      if (key === 'right' || key === 'fastforward') {
        if (v && isFinite(v.currentTime)) { try { v.currentTime = Math.min((v.duration || 99999), v.currentTime + 10); } catch (e) {} }
        return;
      }
      if (key === 'back') {
        window.__rcTpkTeardownAndBack('');
        return;
      }
      return;
    }

    if (key === 'back') {
      try {
        if (window.__rcTvNav && window.__rcTvNav.handleBack && window.__rcTvNav.handleBack() === 'handled') {
          return;
        }
      } catch (eB) {}
      if (fr) {
        window.__rcTpkTeardownAndBack('');
      } else {
        postNative({ type: 'goBack' });
      }
      return;
    }

    if (window.__rcTvNav) {
      if (key === 'up' || key === 'down' || key === 'left' || key === 'right') {
        if (window.__rcTvNav.move) window.__rcTvNav.move(key);
        return;
      }
      if (key === 'enter') {
        if (window.__rcTvNav.activate) window.__rcTvNav.activate();
        return;
      }
      if (key === 'playpause') {
        if (window.__rcTvNav.togglePlayPause) window.__rcTvNav.togglePlayPause();
        return;
      }
    }
  };
})();";
        }
    }
}
