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

        public static string BuildBridgeJs(int otaVersion, List<string> tvPatterns)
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

            return @"(function(){
  if (window.__rcTizenTpkShimInstalled) return;
  window.__rcTizenTpkShimInstalled = true;

  var HIST_KEY = 'rc_tpk_watch_history_v1';
  var OTA_LABEL = 'Tizen Nativo (.TPK) • OTA v" + otaVersion + @"';
  window.__rcTvChannelPatterns = " + patsSb + @";
  window.__rcTpkNextEp = null;
  window.__rcTpkPendingMeta = null;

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

  window.AndroidCompat = {
    getOtaVersionLabel: function() { return OTA_LABEL; },
    getWatchHistoryJson: function() {
      return JSON.stringify(readJson(HIST_KEY, []));
    },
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
    releaseHomeResources: function() {},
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

  // Auto-fullscreen & remote control helper for RedeCanais same-origin watch pages (Series /x/v/ + Live TV)
  function findInnerVideo() {
    try {
      var v = document.querySelector('video');
      if (v) return v;
      var frames = document.querySelectorAll('#rcPlayer, iframe[name=""Player""], iframe');
      for (var i = 0; i < frames.length; i++) {
        try {
          var d = frames[i].contentDocument;
          if (!d) continue;
          var iv = d.querySelector('video');
          if (iv) return iv;
          var sub = d.querySelectorAll('iframe');
          for (var j = 0; j < sub.length; j++) {
            try {
              var sd = sub[j].contentDocument;
              var sv = sd && sd.querySelector('video');
              if (sv) return sv;
            } catch (e2) {}
          }
        } catch (e1) {}
      }
    } catch (e0) {}
    return null;
  }

  function applyWebViewFullscreenNow() {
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
      fr.style.setProperty('z-index', '2147483647', 'important');
      fr.style.setProperty('visibility', 'visible', 'important');
      fr.style.setProperty('background', '#000', 'important');
    } catch (e) {}
    try {
      var v = findInnerVideo();
      if (v) {
        v.muted = false;
        if (v.paused) {
          var p = v.play();
          if (p && p.catch) p.catch(function(){});
        }
      }
    } catch (eV) {}
    return true;
  }

  window.__rcTpkActivateWebViewFullscreen = function() {
    applyWebViewFullscreenNow();
    if (window.__rcTpkFsTimer) clearInterval(window.__rcTpkFsTimer);
    var ticks = 0;
    window.__rcTpkFsTimer = setInterval(function() {
      ticks++;
      var ok = applyWebViewFullscreenNow();
      if (!ok || ticks > 25) {
        clearInterval(window.__rcTpkFsTimer);
        window.__rcTpkFsTimer = 0;
      }
    }, 600);
  };

  window.__rcTpkHandleKey = function(key) {
    var fr = document.getElementById('rcPlayer') || document.querySelector('iframe[name=""Player""]');
    var inFs = !!(fr && (document.documentElement.classList.contains('rc-jc') || (document.body && document.body.classList.contains('rc-player-fullscreen'))));

    if (inFs) {
      var v = findInnerVideo();
      if (key === 'enter' || key === 'playpause') {
        if (v) {
          if (v.paused) { try { v.muted = false; v.play(); } catch (e) {} }
          else { try { v.pause(); } catch (e) {} }
          return;
        }
        if (window.__rcTvNav && window.__rcTvNav.togglePlayPause) window.__rcTvNav.togglePlayPause();
        return;
      }
      if (key === 'left' || key === 'rewind') {
        if (v && isFinite(v.currentTime)) { try { v.currentTime = Math.max(0, v.currentTime - 10); } catch (e) {} }
        return;
      }
      if (key === 'right' || key === 'fastforward') {
        if (v && isFinite(v.currentTime)) {
          var dur = isFinite(v.duration) ? v.duration : (v.currentTime + 60);
          try { v.currentTime = Math.min(dur - 1, v.currentTime + 10); } catch (e) {}
        }
        return;
      }
      if (key === 'back') {
        try {
          if (v && isFinite(v.currentTime) && isFinite(v.duration) && v.duration > 30) {
            window.AndroidCompat.reportWebVideoProgress(location.href, document.title || '', '', Math.round(v.currentTime * 1000), Math.round(v.duration * 1000));
          }
        } catch (eSave) {}
        postNative({ type: 'goBack' });
        return;
      }
    }

    if (key === 'up' || key === 'down' || key === 'left' || key === 'right') {
      if (window.__rcTvNav && window.__rcTvNav.move) window.__rcTvNav.move(key);
    } else if (key === 'enter') {
      if (window.__rcTvNav && window.__rcTvNav.activate) window.__rcTvNav.activate();
    } else if (key === 'playpause') {
      if (window.__rcTvNav && window.__rcTvNav.togglePlayPause) window.__rcTvNav.togglePlayPause();
    } else if (key === 'back') {
      if (window.__rcStremioCloseModal && window.__rcStremioCloseModal()) return;
      if (window.__rcTvNav && window.__rcTvNav.closeOverlay && window.__rcTvNav.closeOverlay()) return;
      postNative({ type: 'goBack' });
    }
  };
})();";
        }
    }
}
