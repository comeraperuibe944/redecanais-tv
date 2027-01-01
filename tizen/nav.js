(function() {
  if (window.__rcTvNavInstalled) return;
  window.__rcTvNavInstalled = true;

  try {
    var vpContent = window.__rcTvViewport || 'width=1280';
    var vps = document.querySelectorAll('meta[name="viewport"]');
    var vp = vps.length > 0 ? vps[0] : null;
    for (var vi = 1; vi < vps.length; vi++) { vps[vi].remove(); }
    if (!vp) {
      vp = document.createElement('meta');
      vp.name = 'viewport';
      (document.head || document.documentElement).appendChild(vp);
    }
    vp.setAttribute('content', vpContent);
  } catch (e) {}

  try { window.open = function() { return null; }; } catch (e) {}

  var styleId = 'rc-tv-nav-style';
  if (!document.getElementById(styleId) && typeof window.__rcTvStyleCss === 'string' && window.__rcTvStyleCss.length > 0) {
    var style = document.createElement('style');
    style.id = styleId;
    style.textContent = window.__rcTvStyleCss;
    (document.head || document.documentElement).appendChild(style);
  }

  var currentEl = null;
  var pendingScrollY = null;
  var pendingScrollContainer = null;
  var scrollInFlight = false;
  var scrollFlightTimer = 0;
  var scrollActiveTarget = null;
  var queuedVertDir = null;
  var nativeTargetY = null;
  var nativeTargetTs = 0;
  var smoothCoalesceTimer = 0;
  var smoothCoalesceTarget = null;
  var lastSmoothFireTs = 0;
  var tzHomeCamY = 0;
  var currentTvChannelIdx = -1;
  var candCache = null;
  var candCacheTs = 0;
  var candCacheMenu = false;
  var lastCleanupTs = 0;
  var stGeomEpoch = 1;
  var stLastMoveTs = 0;

  try {
    window.addEventListener('touchstart', function() { cancelCamera(); }, { passive: true });
    window.addEventListener('wheel', function() { cancelCamera(); }, { passive: true });
    window.addEventListener('scrollend', function() { onScrollFlightDone(); }, { passive: true });
    window.addEventListener('resize', function() { candCache = null; stGeomEpoch++; }, { passive: true });
  } catch (e) {}

  var slidingCarousel = false;
  var playerFullscreenActive = false;
  var compatTriggered = false;
  var compatConfirmed = false;
  var lastTriedSig = '';

  function extractVideoSrc(v) {
    if (!v) return '';
    try {
      var s = v.currentSrc || v.src || '';
      if (!s) {
        var srcEl = v.querySelector('source[src]');
        if (srcEl) s = srcEl.getAttribute('src') || '';
      }
      return s || '';
    } catch (e) { return ''; }
  }

  function isUsableDirectSrc(s) {
    if (!s) return false;
    return (s.indexOf('http://') === 0 || s.indexOf('https://') === 0) && s.indexOf('blob:') !== 0 && s.indexOf('/x/s/') === -1;
  }

  function silenceWebVideos() {
    try {
      var v = findVideoRecursive(document, 0);
      if (v) { v.pause(); v.muted = true; }
    } catch (e) {}
  }

  function stopWebPlayer() {
    compatConfirmed = true;
    compatTriggered = true;
    if (window.__rcCompatPoll) { clearInterval(window.__rcCompatPoll); window.__rcCompatPoll = null; }
    if (window.__rcStWebProgressTimer) { clearInterval(window.__rcStWebProgressTimer); window.__rcStWebProgressTimer = null; }
    try {
      var v = findVideoRecursive(document, 0);
      if (v) { v.pause(); v.muted = true; v.removeAttribute('src'); v.load(); }
      var vids = document.querySelectorAll('video');
      for (var vi = 0; vi < vids.length; vi++) {
        vids[vi].pause();
        vids[vi].muted = true;
        vids[vi].removeAttribute('src');
        vids[vi].load();
      }
    } catch (e) {}
    try {
      var player = document.getElementById('rcPlayer');
      if (player) { player.src = 'about:blank'; }
      var pFrames = document.querySelectorAll('iframe[name="Player"]');
      for (var fi = 0; fi < pFrames.length; fi++) {
        pFrames[fi].src = 'about:blank';
      }
    } catch (e) {}
  }

  function onCompatAttemptFailed() {
    if (!compatConfirmed) { compatTriggered = false; }
  }

  function triggerCompatFallback(reason) {
    if (compatConfirmed) return true;
    if (compatTriggered && reason !== 'manual') return false;
    if (!window.AndroidCompat || !window.AndroidCompat.launchCompatPlayer) return false;
    var player = document.getElementById('rcPlayer') || document.querySelector('iframe[name="Player"]');
    if (!player) return false;
    var v = findVideoRecursive(document, 0);
    var vSrc = extractVideoSrc(v);
    var antigo = player.getAttribute('data-antigo') || '';
    var iframeSrc = player.getAttribute('src') || '';
    if (iframeSrc === 'about:blank') iframeSrc = '';
    if (reason !== 'manual' && !antigo && !iframeSrc && !isUsableDirectSrc(vSrc)) return false;
    var sig = vSrc + '|' + antigo + '|' + iframeSrc;
    if (reason !== 'manual' && sig === lastTriedSig) return false;
    lastTriedSig = sig;
    compatTriggered = true;
    silenceWebVideos();
    reportNextEpisodeHintFromWatchPage();
    try {
      window.AndroidCompat.launchCompatPlayer(vSrc, antigo, iframeSrc, location.href, document.title || '');
      return true;
    } catch (e) {
      compatTriggered = false;
      return false;
    }
  }

  function attachCompatWatchers() {
    if (compatConfirmed) return;
    triggerCompatFallback('always-compat-immediate');
    if (window.__rcCompatPoll) return;
    var ticks = 0;
    window.__rcCompatPoll = setInterval(function() {
      if (compatConfirmed || !playerFullscreenActive) { clearInterval(window.__rcCompatPoll); window.__rcCompatPoll = null; return; }
      ticks++;
      if (compatTriggered) {
        silenceWebVideos();
      } else {
        triggerCompatFallback('always-compat-poll');
      }
      if (ticks > 80) { clearInterval(window.__rcCompatPoll); window.__rcCompatPoll = null; }
    }, 300);
  }

  function isTvChannelsListPage() {
    try {
      var path = (location.pathname || '').toLowerCase();
      var href = (location.href || '').toLowerCase();
      var title = (document.title || '').toLowerCase();
      var patterns = window.__rcTvChannelPatterns;
      if (Array.isArray(patterns) && patterns.length > 0) {
        for (var pi = 0; pi < patterns.length; pi++) {
          var pat = String(patterns[pi] || '').toLowerCase();
          if (pat && (path.indexOf(pat) !== -1 || href.indexOf(pat) !== -1)) {
            return true;
          }
        }
      }
      return path.indexOf('/canais-de-tv') !== -1
          || path.indexOf('/tv-ao-vivo') !== -1
          || path.indexOf('-ao-vivo') !== -1
          || path.indexOf('ao-vivo_') !== -1
          || path.indexOf('/canais/') !== -1
          || href.indexOf('/canais-de-tv') !== -1
          || title.indexOf('ao vivo') !== -1
          || title.indexOf('canais de tv') !== -1;
    } catch (e) { return false; }
  }

  function applyAutoFullscreenIfPlayer() {
    var player = document.getElementById('rcPlayer') || document.querySelector('iframe[name="Player"]');
    if (player) {
      if (!playerFullscreenActive) {
        playerFullscreenActive = true;
        cancelCamera();
        document.documentElement.classList.add('rc-tv-fullscreen');
        clearFocus();
        try { player.focus(); } catch (e) {}
        attachCompatWatchers();
        syncTvChannelsToNative();
      }
      return true;
    }
    return false;
  }

  function findVideoRecursive(doc, depth) {
    if (!doc || depth > 4) return null;
    try {
      var v = doc.querySelector('video');
      if (v) return v;
      var frames = doc.querySelectorAll('iframe');
      for (var i = 0; i < frames.length; i++) {
        if (frames[i].id === 'chat-iframe') continue;
        try {
          var sub = frames[i].contentDocument || (frames[i].contentWindow && frames[i].contentWindow.document);
          var found = findVideoRecursive(sub, depth + 1);
          if (found) return found;
        } catch (e2) {}
      }
    } catch (e) {}
    return null;
  }

  function togglePlayPause() {
    var v = findVideoRecursive(document, 0);
    if (!v) return 'no_video';
    try {
      if (v.paused) { v.play(); return 'played'; }
      else { v.pause(); return 'paused'; }
    } catch (e) { return 'error'; }
  }

  function isSexPromoLink(a) {
    if (!a) return false;
    var href = (a.getAttribute('href') || '').toLowerCase();
    var title = (a.getAttribute('title') || '').toLowerCase();
    if (href.indexOf('redisex') !== -1 || href.indexOf('redesex') !== -1 ||
        title.indexOf('redisex') !== -1 || title.indexOf('redesex') !== -1) {
      return true;
    }
    var inHeader = !!(a.closest && a.closest('header, .pm-top-head'));
    if (inHeader && href.indexOf('sex') !== -1) return true;
    var imgs = a.querySelectorAll ? a.querySelectorAll('img') : [];
    for (var i = 0; i < imgs.length; i++) {
      var src = (imgs[i].getAttribute('src') || '').toLowerCase();
      var alt = (imgs[i].getAttribute('alt') || '').toLowerCase();
      if (src.indexOf('redisex') !== -1 || src.indexOf('redesex') !== -1 ||
          alt.indexOf('redisex') !== -1 || alt.indexOf('redesex') !== -1) {
        return true;
      }
      if (inHeader && (src.indexOf('sex') !== -1 || alt.indexOf('sex') !== -1)) {
        return true;
      }
    }
    return false;
  }

  function cleanupDom(force) {
    if (document.documentElement && document.documentElement.classList && document.documentElement.classList.contains('rc-stremio-active')) {
      return;
    }
    if (!force && (Date.now() - lastCleanupTs) < 800) {
      applyAutoFullscreenIfPlayer();
      return;
    }
    lastCleanupTs = Date.now();
    candCache = null;
    try {
      var trash = document.querySelectorAll('#chat-iframe, #rcFitaInstant, [id^="rt-aviso"], .rt-aviso, .swal2-container, .rc-modal-ui');
      for (var i = 0; i < trash.length; i++) { trash[i].remove(); }

      var allLinks = document.querySelectorAll('a');
      for (var li = 0; li < allLinks.length; li++) {
        if (isSexPromoLink(allLinks[li])) {
          allLinks[li].remove();
        }
      }

      var highlights = document.querySelectorAll('.pm-section-highlighted');
      for (var hi = 0; hi < highlights.length; hi++) {
        var sec = highlights[hi];
        if (!sec.querySelector('#rcPlayer') && !sec.querySelector('iframe[name="Player"]')) {
          sec.style.display = 'none';
        }
      }

      var fixed = document.querySelectorAll('.scroll-to-fixed-fixed');
      for (var j = 0; j < fixed.length; j++) {
        fixed[j].classList.remove('scroll-to-fixed-fixed');
        fixed[j].style.position = 'relative';
        fixed[j].style.top = '0';
      }

      var bodyChildren = document.body ? document.body.children : [];
      var toHide = [];
      for (var k = 0; k < bodyChildren.length; k++) {
        var ch = bodyChildren[k];
        if (ch.id === 'myNavmenu' || ch.id === 'content' || ch.id === 'rcPw' || ch.id === 'rc-stremio-home' || ch.id === 'rc-st-search-modal' || ch.id === 'rc-st-picker-modal' || ch.id === 'rc-st-settings-modal' || ch.tagName === 'HEADER' || ch.tagName === 'SCRIPT' || ch.tagName === 'STYLE') continue;
        var cs = window.getComputedStyle(ch);
        if (cs && cs.position === 'fixed' && parseInt(cs.zIndex || '0', 10) >= 9999) {
          var r = ch.getBoundingClientRect();
          if ((r.width >= window.innerWidth * 0.7 && r.height >= window.innerHeight * 0.7) || r.bottom >= window.innerHeight - 10) {
            if (!ch.querySelector('video') && !ch.querySelector('#rcPlayer') && !ch.classList.contains('modal')) {
              toHide.push(ch);
            }
          }
        }
      }
      for (var h = 0; h < toHide.length; h++) { toHide[h].style.display = 'none'; }
      try {
        if (window.jQuery) {
          window.jQuery(window).off('.ScrollToFixed');
          window.jQuery('header, .pm-top-head').trigger('detach.ScrollToFixed');
        }
      } catch (eSq) {}
      var imgs = document.querySelectorAll('img:not([decoding])');
      for (var im = 0; im < imgs.length; im++) { imgs[im].decoding = 'async'; }
    } catch (e) {}
    applyAutoFullscreenIfPlayer();
  }

  cleanupDom(true);
  setTimeout(function() { cleanupDom(false); if (!playerFullscreenActive && !currentEl) focusInitial(); }, 450);
  setTimeout(function() { cleanupDom(true); if (!playerFullscreenActive && !currentEl) focusInitial(); }, 1300);

  function isMenuOpen() {
    var nav = document.getElementById('myNavmenu');
    if (!nav) return false;
    var cs = window.getComputedStyle(nav);
    if (!cs || cs.display === 'none' || cs.visibility === 'hidden') return false;
    var r = nav.getBoundingClientRect();
    return r.right > 30 && r.left >= -20 && r.width > 50;
  }

  function closeOpenOverlays() {
    candCache = null;
    if (window.__rcStremioCloseModal && window.__rcStremioCloseModal()) {
      return true;
    }
    if (isMenuOpen()) {
      var toggle = document.getElementById('navslide-toggle');
      if (toggle) { toggle.click(); return true; }
      var nav = document.getElementById('myNavmenu');
      if (nav) { nav.classList.remove('in'); nav.style.display = 'none'; return true; }
    }
    var openModal = document.querySelector('.modal.in, .modal.show');
    if (openModal) {
      var closeBtn = openModal.querySelector('[data-dismiss="modal"], .close');
      if (closeBtn) closeBtn.click();
      else openModal.style.display = 'none';
      return true;
    }
    return false;
  }

  function isVisible(el) {
    if (!el || !el.isConnected) return false;
    if (el.closest('.slick-cloned, .container-footer, footer, #rcFitaInstant, [id^="rt-aviso"], .pm-watch-later-add, .pm-section-head .btn-group-sort, .modal:not(.in):not(.show)')) return false;
    var elId = el.id || '';
    if (elId.indexOf('pm-slide-prev') === 0 || elId.indexOf('pm-slide-next') === 0) return false;
    var r = el.getBoundingClientRect();
    if (r.width < 12 || r.height < 12) return false;
    var vw = window.innerWidth || document.documentElement.clientWidth;
    var inStTrack = el.closest && el.closest('.rc-st-row-track');
    if (!inStTrack && (r.right < 12 || r.left > vw - 12)) return false;
    var cs = window.getComputedStyle(el);
    if (!cs || cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity) < 0.1) return false;
    return true;
  }

  function isTextEditable(el) {
    if (!el) return false;
    var tag = el.tagName;
    if (tag === 'TEXTAREA') return true;
    if (tag === 'INPUT') {
      var t = (el.type || 'text').toLowerCase();
      return t === 'text' || t === 'search' || t === 'email' || t === 'password' || t === 'url' || t === 'tel' || t === 'number';
    }
    return !!el.isContentEditable;
  }

  function getCardLink(card) {
    return card.querySelector('.pm-video-thumb a[href]:not(.pm-watch-later-add)') || card.querySelector('.caption a[href]') || card.querySelector('a[href]:not(.pm-watch-later-add)');
  }

  function getCandidates() {
    var menuOpen = isMenuOpen();
    var curScrollY = getDocScrollTop();
    if (!menuOpen && candCache && !candCacheMenu && (Date.now() - candCacheTs) < 400) {
      var cachedList = [];
      for (var ci = 0; ci < candCache.length; ci++) {
        var it = candCache[ci];
        if (!it.el || !it.el.isConnected) continue;
        var top = it.docTop - curScrollY;
        var bottom = it.docBottom - curScrollY;
        var cy = it.docCy - curScrollY;
        cachedList.push({
          el: it.el,
          rect: { top: top, bottom: bottom, left: it.left, right: it.right, width: it.width, height: it.height },
          cx: it.cx,
          cy: cy
        });
      }
      return cachedList;
    }
    var root = menuOpen ? document.getElementById('myNavmenu') : document;
    var list = [];
    var seen = new Set();
    var vw = window.innerWidth || document.documentElement.clientWidth;
    var vh = window.innerHeight || document.documentElement.clientHeight;

    function add(el) {
      if (!el || seen.has(el)) return;
      if (!menuOpen && el.closest('#myNavmenu')) return;
      if (!isVisible(el)) return;
      var r = el.getBoundingClientRect();
      if (r.width > vw * 0.96 && r.height > vh * 0.85 && el.tagName !== 'IFRAME' && el.tagName !== 'VIDEO') return;
      seen.add(el);
      list.push({ el: el, rect: r, cx: r.left + r.width / 2, cy: r.top + r.height / 2 });
    }

    if (menuOpen) {
      var menuLinks = root.querySelectorAll('a[href], button');
      for (var m = 0; m < menuLinks.length; m++) add(menuLinks[m]);
      return list;
    }

    var pickerModal = document.getElementById('rc-st-picker-modal');
    if (pickerModal && pickerModal.style.display !== 'none') {
      var pItems = pickerModal.querySelectorAll('.rc-st-picker-item, .rc-st-btn');
      for (var pi = 0; pi < pItems.length; pi++) add(pItems[pi]);
      return list;
    }

    var searchModal = document.getElementById('rc-st-search-modal');
    if (searchModal && searchModal.style.display !== 'none') {
      var sItems = searchModal.querySelectorAll('.rc-st-btn, .rc-st-key');
      for (var si = 0; si < sItems.length; si++) add(sItems[si]);
      return list;
    }

    var settingsModal = document.getElementById('rc-st-settings-modal');
    if (settingsModal && settingsModal.style.display !== 'none') {
      var stgItems = settingsModal.querySelectorAll('.rc-st-set-row, .rc-st-btn');
      for (var sgi = 0; sgi < stgItems.length; sgi++) add(stgItems[sgi]);
      return list;
    }

    if (document.documentElement.classList.contains('rc-stremio-active')) {
      var stMain = document.getElementById('rc-st-main');
      if (stMain) {
        var stPills = stMain.querySelectorAll('.rc-st-search-pill');
        for (var sp = 0; sp < stPills.length; sp++) add(stPills[sp]);
        var stCards = stMain.querySelectorAll('.rc-st-card');
        for (var sc = 0; sc < stCards.length; sc++) add(stCards[sc]);
        return list;
      }
    }

    var header = document.querySelector('header.pm-top-head, header');
    if (header) {
      var hItems = header.querySelectorAll('#navslide-toggle, input:not([type="hidden"]), button, a[href]');
      for (var h = 0; h < hItems.length; h++) {
        var hi = hItems[h];
        if (hi.getAttribute('href') === '#' || hi.getAttribute('href') === '#modal-login-form') continue;
        if (hi.closest('.pm-search-suggestions.hide-me')) continue;
        add(hi);
      }
    }

    var cards = document.querySelectorAll('.thumbnail');
    for (var c = 0; c < cards.length; c++) {
      if (getCardLink(cards[c])) add(cards[c]);
    }

    var players = document.querySelectorAll('#rcPlayer, iframe[name="Player"], iframe[src*="embed"], iframe[src*="player"], iframe[allowfullscreen], video');
    for (var p = 0; p < players.length; p++) {
      if (players[p].id === 'chat-iframe') continue;
      add(players[p]);
    }

    var others = document.querySelectorAll('#content a[href], #content button, #content input:not([type="hidden"]), #content select, #content [role="button"], .pagination a[href], ul.nav-tabs a, .pm-search-suggestions:not(.hide-me) a');
    if (others.length === 0 && list.length < 4) {
      others = document.querySelectorAll('#search a[href], #rso a[href], main a[href], a[href], button, input:not([type="hidden"]), select, [role="button"]');
    }
    for (var o = 0; o < others.length; o++) {
      var el = others[o];
      if (el.closest('.thumbnail')) continue;
      if (el.closest('header.pm-top-head')) continue;
      if (el.classList.contains('btn-car-prev') || el.classList.contains('btn-car-next')) continue;
      if (el.closest('.pm-section-head .btn-group-sort')) continue;
      var oId = el.id || '';
      if (oId.indexOf('pm-slide-prev') === 0 || oId.indexOf('pm-slide-next') === 0) continue;
      var href = el.getAttribute('href') || '';
      if (href === '#' || href.indexOf('#modal-') === 0 || href.indexOf('javascript:') === 0) continue;
      add(el);
    }

    var cacheArr = [];
    for (var li = 0; li < list.length; li++) {
      var item = list[li];
      var ir = item.rect;
      cacheArr.push({
        el: item.el,
        left: ir.left,
        right: ir.right,
        width: ir.width,
        height: ir.height,
        cx: item.cx,
        docTop: ir.top + curScrollY,
        docBottom: ir.bottom + curScrollY,
        docCy: item.cy + curScrollY
      });
    }
    candCache = cacheArr;
    candCacheTs = Date.now();
    candCacheMenu = false;
    return list;
  }

  function clearFocus(forceScan) {
    var hadCurrent = false;
    if (currentEl) {
      hadCurrent = true;
      currentEl.removeAttribute('data-rc-focus');
      currentEl.removeAttribute('data-rc-click');
      currentEl = null;
    }
    if (forceScan === true || !hadCurrent) {
      var prev = document.querySelectorAll('[data-rc-focus="1"]');
      for (var i = 0; i < prev.length; i++) prev[i].removeAttribute('data-rc-focus');
    }
  }

  function getViewportHeight() {
    return (window.visualViewport && window.visualViewport.height) || window.innerHeight || document.documentElement.clientHeight || 720;
  }

  function tzIsGpuHomeActive() {
    var de = document.documentElement;
    return !!(de && de.classList && de.classList.contains('rc-tz-gpu-home') && de.classList.contains('rc-stremio-active'));
  }

  function tzGetHomeMain() {
    return document.getElementById('rc-st-main');
  }

  function tzGetHomeMaxY() {
    var main = tzGetHomeMain();
    if (!main) return 0;
    return Math.max(0, (main.scrollHeight || main.offsetHeight || 0) - getViewportHeight());
  }

  function tzGetOffsetTopInMain(el, main) {
    var sum = 0;
    var node = el;
    var guard = 0;
    while (node && node !== main && node !== document.body && guard < 16) {
      sum += node.offsetTop || 0;
      node = node.offsetParent;
      guard++;
    }
    return sum;
  }

  function tzSetHomeCamY(targetY, instant) {
    var main = tzGetHomeMain();
    if (!main) return;
    var maxY = tzGetHomeMaxY();
    var y = Math.max(0, Math.min(maxY, Math.round(targetY)));
    tzHomeCamY = y;
    window.__rcTzCamY = y;
    nativeTargetY = y;
    nativeTargetTs = Date.now();
    scrollInFlight = false;
    scrollActiveTarget = null;
    pendingScrollContainer = null;
    pendingScrollY = null;
    queuedVertDir = null;
    if (instant) {
      var prevTrans = main.style.transition;
      main.style.transition = 'none';
      main.style.transform = 'translate3d(0, ' + (-y) + 'px, 0)';
      try { void main.offsetHeight; } catch (eF) {}
      main.style.transition = prevTrans || '';
    } else {
      main.style.transform = 'translate3d(0, ' + (-y) + 'px, 0)';
    }
  }

  function getDocScrollTop() {
    if (tzIsGpuHomeActive()) return tzHomeCamY;
    var se = document.scrollingElement || document.documentElement || document.body;
    return Math.max(
      window.scrollY || 0,
      window.pageYOffset || 0,
      se ? (se.scrollTop || 0) : 0,
      document.documentElement ? (document.documentElement.scrollTop || 0) : 0,
      document.body ? (document.body.scrollTop || 0) : 0
    );
  }

  function findScrollParent(el) {
    var p = el ? el.parentElement : null;
    while (p && p !== document.body && p !== document.documentElement) {
      try {
        var cs = window.getComputedStyle(p);
        var oy = cs ? (cs.overflowY || '') : '';
        if ((oy === 'auto' || oy === 'scroll' || oy === 'overlay') && p.scrollHeight > p.clientHeight + 8) {
          return p;
        }
      } catch (e) {}
      p = p.parentElement;
    }
    return null;
  }

  function getChannelLabel(el, href) {
    var raw = '';
    try {
      raw = el.getAttribute('title') || el.getAttribute('data-title') || el.getAttribute('data-name') || el.textContent || '';
      raw = raw.replace(/\s+/g, ' ').trim();
      var cleaned = raw.replace(/^\d+\s*assistindo\s*/i, '').replace(/^assistindo\s*/i, '').trim();
      if (cleaned) raw = cleaned;
      if (!raw) {
        var img = el.querySelector('img[alt], img[title]');
        if (img) raw = (img.getAttribute('alt') || img.getAttribute('title') || '').replace(/\s+/g, ' ').trim();
      }
      if (!raw && href) {
        var clean = href.split('?')[0].split('#')[0];
        var parts = clean.split('/');
        for (var pi = parts.length - 1; pi >= 0; pi--) {
          if (parts[pi]) { raw = parts[pi].replace(/[-_]+/g, ' ').replace(/\.html?$/i, '').trim(); break; }
        }
      }
    } catch (e) {}
    if (raw.length > 42) raw = raw.substring(0, 39) + '...';
    return raw;
  }

  function normChUrl(u) {
    if (!u) return '';
    try {
      var parsed = new URL(u, location.href);
      return (parsed.pathname + parsed.search).replace(/\/+$/, '').toLowerCase();
    } catch (e) {
      return String(u).split('#')[0].replace(/\/+$/, '').toLowerCase();
    }
  }

  function isSameSiteHost(a) {
    try {
      var h1 = (location.hostname || '').toLowerCase();
      var h2 = (a.hostname || '').toLowerCase();
      if (!h2) return true;
      if (h1 === h2) return true;
      if (h1.indexOf('redecanais') !== -1 && h2.indexOf('redecanais') !== -1) return true;
      var p1 = h1.split('.').slice(-2).join('.');
      var p2 = h2.split('.').slice(-2).join('.');
      return !!(p1 && p1 === p2);
    } catch (e) { return false; }
  }

  function isExcludedNavLink(a) {
    try {
      if (a.closest('header, .pm-top-head, footer, .container-footer, #myNavmenu, .pagination, #rcFitaInstant, [id^="rt-aviso"], .rt-aviso, .pm-watch-later-add')) return true;
      var rawHref = (a.getAttribute('href') || '').trim();
      var absHref = (a.href || '').trim();
      var low = (absHref || rawHref).toLowerCase();
      if (!rawHref || rawHref === '#' || low.indexOf('javascript:') === 0 || low.indexOf('mailto:') === 0) return true;
      if (low.indexOf('t.me/') !== -1 || low.indexOf('/iptv') !== -1 || low.indexOf('redisex') !== -1 || low.indexOf('redesex') !== -1 || low.indexOf('/filmes') !== -1
          || low.indexOf('/series') !== -1 || low.indexOf('/animes') !== -1 || low.indexOf('/desenhos') !== -1
          || low.indexOf('/novelas') !== -1 || low.indexOf('/categorias') !== -1 || low.indexOf('/browse-') !== -1
          || low.indexOf('/busca') !== -1 || low.indexOf('/search') !== -1 || low.indexOf('/login') !== -1
          || low.indexOf('/register') !== -1 || low.indexOf('/contato') !== -1 || low.indexOf('/dmca') !== -1
          || low.indexOf('/topvideos') !== -1 || low.indexOf('/newvideos') !== -1
          || low.indexOf('?page=') !== -1 || low.indexOf('/page/') !== -1) return true;
      var pathname = (a.pathname || '/').toLowerCase();
      if (pathname === '/' || pathname === '/index.html' || pathname === '/index.php') return true;
    } catch (e) { return true; }
    return false;
  }

  function collectTvChannels() {
    var list = [];
    var seenEl = new Set();
    var seenKey = new Set();

    function addEl(el, isTargetPlayer) {
      if (!el || seenEl.has(el) || el.id === 'rcPlayer' || el.id === 'chat-iframe') return;
      var href = (el.getAttribute('href') || '').trim();
      var absHref = (el.href || '').trim();
      var low = (absHref || href).toLowerCase();
      if (el.tagName === 'A') {
        if (isTargetPlayer) {
          if (!href || href === '#' || low.indexOf('javascript:') === 0 || low.indexOf('t.me/') !== -1 || low.indexOf('/iptv') !== -1) return;
        } else {
          if (!isSameSiteHost(el) || isExcludedNavLink(el)) return;
        }
      }
      var dataUrl = el.getAttribute('data-src') || el.getAttribute('data-url') || el.getAttribute('data-player') || '';
      var key = absHref ? normChUrl(absHref) : dataUrl;
      if (key && seenKey.has(key)) return;
      seenEl.add(el);
      if (key) seenKey.add(key);
      list.push({
        type: 'el',
        el: el,
        href: absHref,
        dataUrl: dataUrl,
        targetPlayer: !!isTargetPlayer,
        name: getChannelLabel(el, absHref || dataUrl)
      });
    }

    var playerLinks = document.querySelectorAll('a[target="Player"], a[target="player"]');
    for (var i = 0; i < playerLinks.length; i++) addEl(playerLinks[i], true);

    var lateralLinks = document.querySelectorAll('aside a[href], .pm-ul-sidelist-videos a[href], .pm-video-playlist a[href], .pm-ul-browse-videos a[href], .list-group a[href], [class*="sidebar"] a[href], [id*="sidebar"] a[href], [class*="canal"] a[href], [id*="canal"] a[href], [class*="canais"] a[href], [id*="canais"] a[href], [class*="channel"] a[href], [id*="channel"] a[href], .col-md-4 a[href], .col-md-3 a[href], .col-sm-4 a[href], .col-lg-4 a[href], .col-lg-3 a[href]');
    for (var l = 0; l < lateralLinks.length; l++) addEl(lateralLinks[l], false);

    var clickables = document.querySelectorAll('[data-src], [data-url], [data-player], [data-canal], [data-channel], [onclick*="Player"], [onclick*="rcPlayer"], [onclick*="canal"], [onclick*="channel"]');
    for (var j = 0; j < clickables.length; j++) addEl(clickables[j], false);

    var selects = document.querySelectorAll('#content select, main select, select');
    for (var s = 0; s < selects.length; s++) {
      var sel = selects[s];
      if (sel.options && sel.options.length >= 3) {
        for (var oi = 0; oi < sel.options.length; oi++) {
          var opt = sel.options[oi];
          if (!opt.value && oi === 0) continue;
          list.push({
            type: 'select',
            select: sel,
            optionIndex: oi,
            href: opt.value || '',
            name: (opt.text || '').replace(/\s+/g, ' ').trim()
          });
        }
        break;
      }
    }

    if (list.length < 2 && (isTvChannelsListPage() || playerFullscreenActive)) {
      var allLinks = document.body ? document.body.querySelectorAll('a[href]') : [];
      for (var k = 0; k < allLinks.length; k++) addEl(allLinks[k], false);
    }

    var locNorm = normChUrl(location.href);
    var savedList = null;
    try {
      var rawSaved = sessionStorage.getItem('__rcTvChannelList');
      if (rawSaved) savedList = JSON.parse(rawSaved);
    } catch (e) {}

    function fromSaved(arr) {
      var out = [];
      for (var si = 0; si < arr.length; si++) {
        if (arr[si] && arr[si].href) {
          out.push({ type: 'url', href: arr[si].href, dataUrl: '', targetPlayer: false, name: arr[si].name || '' });
        }
      }
      return out;
    }

    function hasLoc(arr) {
      for (var hi = 0; hi < arr.length; hi++) {
        if (arr[hi] && arr[hi].href && normChUrl(arr[hi].href) === locNorm) return true;
      }
      return false;
    }

    if (list.length < 2 && savedList && savedList.length >= 2) {
      return fromSaved(savedList);
    }

    if (list.length >= 2 && list[0].href) {
      if (!hasLoc(list)) {
        if (savedList && savedList.length >= list.length && hasLoc(savedList)) {
          return fromSaved(savedList);
        }
        var locPath = (location.pathname || '').replace(/\/+$/, '').toLowerCase();
        if (isTvChannelsListPage() && locPath !== '/canais-de-tv' && locPath !== '/tv-ao-vivo' && locPath !== '/canais') {
          var selfTitle = (document.title || '').replace(/\s*[-|].*$/, '').trim();
          list.unshift({ type: 'url', href: location.href.split('#')[0], dataUrl: '', targetPlayer: false, name: selfTitle });
        }
      }
      try {
        var toSave = [];
        for (var ti = 0; ti < list.length && ti < 300; ti++) {
          if (list[ti].href) toSave.push({ href: list[ti].href, name: list[ti].name || '' });
        }
        if (toSave.length >= 2) sessionStorage.setItem('__rcTvChannelList', JSON.stringify(toSave));
      } catch (e) {}
    }

    return list;
  }

  function syncTvChannelsToNative() {
    if (!window.AndroidCompat || !window.AndroidCompat.syncTvChannels) return 0;
    if (!isTvChannelsListPage() && !playerFullscreenActive) return 0;
    var channels = collectTvChannels();
    if (!channels || channels.length < 2) return 0;
    var payload = [];
    for (var i = 0; i < channels.length; i++) {
      var c = channels[i];
      if (!c || c.type === 'select' || c.targetPlayer || c.dataUrl) continue;
      var h = c.href || '';
      if (h.indexOf('http://') !== 0 && h.indexOf('https://') !== 0) continue;
      payload.push({ href: h, name: c.name || '' });
    }
    if (payload.length < 2) return 0;
    var curIdx = -1;
    var locNorm = normChUrl(location.href);
    for (var j = 0; j < payload.length; j++) {
      if (normChUrl(payload[j].href) === locNorm) { curIdx = j; break; }
    }
    if (curIdx < 0 && currentTvChannelIdx >= 0 && currentTvChannelIdx < payload.length) {
      curIdx = currentTvChannelIdx;
    }
    if (curIdx < 0) {
      try {
        var saved = parseInt(sessionStorage.getItem('__rcTvChIdx') || '-1', 10);
        if (!isNaN(saved) && saved >= 0 && saved < payload.length) curIdx = saved;
      } catch (e) {}
    }
    if (curIdx < 0) curIdx = 0;
    try { window.AndroidCompat.syncTvChannels(JSON.stringify(payload), curIdx); } catch (e) {}
    return payload.length;
  }

  function switchTvChannel(delta) {
    var channels = collectTvChannels();
    if (!channels || channels.length === 0) {
      return JSON.stringify({ ok: false, reason: 'no_channels' });
    }
    var player = document.getElementById('rcPlayer') || document.querySelector('iframe[name="Player"]');
    var curIdx = currentTvChannelIdx;
    if (curIdx < 0 || curIdx >= channels.length) {
      var pSrc = '';
      try { pSrc = player ? (player.getAttribute('data-antigo') || player.getAttribute('src') || '') : ''; } catch (e) {}
      var locNorm = normChUrl(location.href);
      for (var i = 0; i < channels.length; i++) {
        var c = channels[i];
        if (c.type === 'select') {
          if (c.select.selectedIndex === c.optionIndex) { curIdx = i; break; }
        } else {
          if (pSrc && ((c.href && c.href.indexOf(pSrc) !== -1) || (c.dataUrl && c.dataUrl.indexOf(pSrc) !== -1))) { curIdx = i; break; }
          if (c.href && normChUrl(c.href) === locNorm) { curIdx = i; break; }
          if (c.el && c.el.classList && (c.el.classList.contains('active') || c.el.classList.contains('selected'))) { curIdx = i; break; }
        }
      }
    }
    if (curIdx < 0) {
      try {
        var saved = parseInt(sessionStorage.getItem('__rcTvChIdx') || '-1', 10);
        if (!isNaN(saved) && saved >= 0 && saved < channels.length) curIdx = saved;
      } catch (e) {}
    }
    if (curIdx < 0) curIdx = 0;
    var nextIdx = (curIdx + delta + channels.length) % channels.length;
    currentTvChannelIdx = nextIdx;
    try { sessionStorage.setItem('__rcTvChIdx', String(nextIdx)); } catch (e) {}
    var ch = channels[nextIdx];
    compatConfirmed = false;
    compatTriggered = false;
    lastTriedSig = '';
    if (window.__rcCompatPoll) { clearInterval(window.__rcCompatPoll); window.__rcCompatPoll = null; }
    try {
      if (ch.type === 'select') {
        ch.select.selectedIndex = ch.optionIndex;
        ch.select.dispatchEvent(new Event('change', { bubbles: true }));
        setTimeout(function() { attachCompatWatchers(); }, 150);
      } else if (ch.type === 'url') {
        window.location.href = ch.href;
      } else if (ch.targetPlayer && ch.href) {
        var prevP = player ? (player.src || '') : '';
        try { ch.el.click(); } catch (eClick) {}
        setTimeout(function() {
          var pNow = document.getElementById('rcPlayer') || document.querySelector('iframe[name="Player"]');
          if (pNow && (pNow.src === 'about:blank' || pNow.src === prevP)) {
            pNow.src = ch.href;
          }
          attachCompatWatchers();
        }, 60);
      } else if (ch.dataUrl) {
        var prevP2 = player ? (player.src || '') : '';
        try { ch.el.click(); } catch (eClick2) {}
        setTimeout(function() {
          var pNow2 = document.getElementById('rcPlayer') || document.querySelector('iframe[name="Player"]');
          if (pNow2 && (pNow2.src === 'about:blank' || pNow2.src === prevP2)) {
            pNow2.src = ch.dataUrl;
          }
          attachCompatWatchers();
        }, 60);
      } else if (ch.el && ch.el.tagName === 'A' && ch.href) {
        window.location.href = ch.href;
      } else if (ch.el) {
        ch.el.click();
        setTimeout(function() { attachCompatWatchers(); }, 150);
      }
    } catch (e) {}
    return JSON.stringify({ ok: true, index: nextIdx + 1, total: channels.length, name: ch.name || '' });
  }

  function cancelCamera() {
    if (smoothCoalesceTimer) {
      clearTimeout(smoothCoalesceTimer);
      smoothCoalesceTimer = 0;
    }
    smoothCoalesceTarget = null;
    if (scrollFlightTimer) {
      clearTimeout(scrollFlightTimer);
      scrollFlightTimer = 0;
    }
    scrollInFlight = false;
    scrollActiveTarget = null;
    queuedVertDir = null;
    pendingScrollY = null;
    pendingScrollContainer = null;
    nativeTargetY = null;
    try {
      if (!tzIsGpuHomeActive()) {
        var curTop = getDocScrollTop();
        window.scrollTo({ top: curTop, left: 0, behavior: 'auto' });
      }
    } catch (eSc) {}
    nativeTargetTs = 0;
    try {
      if (window.AndroidCompat && window.AndroidCompat.cancelSmoothScroll) {
        window.AndroidCompat.cancelSmoothScroll();
      }
    } catch (e) {}
  }

  function getDocMaxScroll() {
    if (tzIsGpuHomeActive()) return tzGetHomeMaxY();
    var se = document.scrollingElement || document.documentElement || document.body;
    var sh = Math.max(
      se ? (se.scrollHeight || 0) : 0,
      document.documentElement ? (document.documentElement.scrollHeight || 0) : 0,
      document.body ? (document.body.scrollHeight || 0) : 0
    );
    return Math.max(0, sh - getViewportHeight());
  }

  function onScrollFlightDone() {
    if (scrollFlightTimer) {
      clearTimeout(scrollFlightTimer);
      scrollFlightTimer = 0;
    }
    scrollInFlight = false;
    scrollActiveTarget = null;
    if (queuedVertDir && !playerFullscreenActive) {
      var nextDir = queuedVertDir;
      queuedVertDir = null;
      findNext(nextDir);
      return;
    }
    if (pendingScrollY !== null && !playerFullscreenActive) {
      var nextC = pendingScrollContainer;
      var nextY = pendingScrollY;
      pendingScrollY = null;
      pendingScrollContainer = null;
      var maxS = nextC ? Math.max(0, nextC.scrollHeight - nextC.clientHeight) : getDocMaxScroll();
      var clampedNext = Math.max(0, Math.min(maxS, Math.round(nextY)));
      var curPos = nextC ? nextC.scrollTop : getDocScrollTop();
      if (Math.abs(clampedNext - curPos) > 10) {
        fireSmoothScroll(nextC, clampedNext);
      }
    }
  }

  function fireSmoothScroll(container, y) {
    if (!container && tzIsGpuHomeActive()) {
      tzSetHomeCamY(y, false);
      return;
    }
    var maxS = container ? Math.max(0, container.scrollHeight - container.clientHeight) : getDocMaxScroll();
    var clamped = Math.max(0, Math.min(maxS, Math.round(y)));
    var curPos = container ? container.scrollTop : getDocScrollTop();
    var dist = Math.abs(clamped - curPos);
    if (dist <= 4) {
      scrollInFlight = false;
      scrollActiveTarget = null;
      return;
    }
    scrollInFlight = true;
    scrollActiveTarget = clamped;
    if (scrollFlightTimer) { clearTimeout(scrollFlightTimer); }
    var safeMs = Math.min(600, Math.max(260, Math.round(dist * 0.5 + 220)));
    scrollFlightTimer = setTimeout(onScrollFlightDone, safeMs);
    if (container) {
      try { container.addEventListener('scrollend', onScrollFlightDone, { once: true, passive: true }); } catch (eEv) {}
      try { container.scrollTo({ top: clamped, behavior: 'smooth' }); }
      catch (eC) { container.scrollTop = clamped; onScrollFlightDone(); }
      return;
    }
    try { window.scrollTo({ top: clamped, left: 0, behavior: 'smooth' }); }
    catch (eW) { try { window.scrollTo(0, clamped); } catch (eW2) {} onScrollFlightDone(); }
  }

  function isStremioModalOpen() {
    var ids = ['rc-st-picker-modal', 'rc-st-search-modal', 'rc-st-settings-modal'];
    for (var i = 0; i < ids.length; i++) {
      var m = document.getElementById(ids[i]);
      if (m && m.style.display !== 'none') return true;
    }
    return false;
  }

  function animateCameraTo(container, targetY) {
    if (!container && isStremioModalOpen()) {
      return;
    }
    if (!container && tzIsGpuHomeActive()) {
      tzSetHomeCamY(targetY, false);
      return;
    }
    if (!container && window.AndroidCompat && window.AndroidCompat.smoothScrollTo) {
      var maxS = getDocMaxScroll();
      var clamped = Math.max(0, Math.min(maxS, Math.round(targetY)));
      var vw = window.innerWidth || document.documentElement.clientWidth || 1280;
      var se = document.scrollingElement || document.documentElement || document.body;
      var docH = Math.max(
        se ? (se.scrollHeight || 0) : 0,
        document.documentElement ? (document.documentElement.scrollHeight || 0) : 0,
        document.body ? (document.body.scrollHeight || 0) : 0
      );
      nativeTargetY = clamped;
      nativeTargetTs = Date.now();
      window.AndroidCompat.smoothScrollTo(clamped, vw, docH);
      return;
    }
    if (!container) {
      var maxW = getDocMaxScroll();
      var clampedW = Math.max(0, Math.min(maxW, Math.round(targetY)));
      scrollInFlight = false;
      scrollActiveTarget = null;
      pendingScrollContainer = null;
      pendingScrollY = null;
      queuedVertDir = null;
      nativeTargetY = clampedW;
      nativeTargetTs = Date.now();
      if (Math.abs(clampedW - getDocScrollTop()) <= 4) {
        if (smoothCoalesceTimer) { clearTimeout(smoothCoalesceTimer); smoothCoalesceTimer = 0; }
        smoothCoalesceTarget = null;
        return;
      }
      var nowTs = Date.now();
      smoothCoalesceTarget = clampedW;
      if (smoothCoalesceTimer) {
        clearTimeout(smoothCoalesceTimer);
        smoothCoalesceTimer = 0;
      }
      if ((nowTs - lastSmoothFireTs) >= 260) {
        lastSmoothFireTs = nowTs;
        smoothCoalesceTarget = null;
        try { window.scrollTo({ top: clampedW, left: 0, behavior: 'smooth' }); }
        catch (eW) { try { window.scrollTo(0, clampedW); } catch (eW2) {} }
      } else {
        smoothCoalesceTimer = setTimeout(function() {
          smoothCoalesceTimer = 0;
          if (smoothCoalesceTarget === null || isStremioModalOpen() || playerFullscreenActive) {
            smoothCoalesceTarget = null;
            return;
          }
          var destY = Math.max(0, Math.min(getDocMaxScroll(), smoothCoalesceTarget));
          smoothCoalesceTarget = null;
          lastSmoothFireTs = Date.now();
          nativeTargetY = destY;
          nativeTargetTs = lastSmoothFireTs;
          if (Math.abs(destY - getDocScrollTop()) <= 4) return;
          try { window.scrollTo({ top: destY, left: 0, behavior: 'smooth' }); }
          catch (eW3) { try { window.scrollTo(0, destY); } catch (eW4) {} }
        }, 140);
      }
      return;
    }
    if (scrollInFlight) {
      pendingScrollContainer = container;
      pendingScrollY = targetY;
      return;
    }
    pendingScrollContainer = null;
    pendingScrollY = null;
    fireSmoothScroll(container, targetY);
  }

  function scrollElementComfortably(el, moveDir) {
    if (!el || !el.isConnected) return;
    if (el.closest && el.closest('#rc-st-rail')) return;
    try {
      var isStHomeFast = document.documentElement.classList.contains('rc-stremio-active')
        && el.classList
        && (el.classList.contains('rc-st-card') || el.classList.contains('rc-st-search-pill'));
      if (isStHomeFast) {
        var vhF = getViewportHeight();
        var useGpuCam = tzIsGpuHomeActive();
        var mainEl = useGpuCam ? tzGetHomeMain() : null;
        var curYF = useGpuCam ? tzHomeCamY : getDocScrollTop();
        var elDocTopF;
        var elH;
        if (useGpuCam && mainEl) {
          elDocTopF = tzGetOffsetTopInMain(el, mainEl);
          elH = el.offsetHeight || 420;
        } else {
          var rF = el.getBoundingClientRect();
          elDocTopF = curYF + rF.top;
          elH = rF.height;
        }
        var centerTarget = elDocTopF - (vhF - elH) / 2;
        if (moveDir === 'up' || moveDir === 'down') {
          animateCameraTo(null, centerTarget);
        } else if (moveDir === 'init') {
          if (elDocTopF < vhF) {
            animateCameraTo(null, 0);
          } else if (elDocTopF - curYF < 0 || (elDocTopF + elH) - curYF > vhF) {
            animateCameraTo(null, centerTarget);
          }
        } else if (moveDir === 'restore') {
          var visTopR = elDocTopF - curYF;
          if (visTopR < 24 || (visTopR + elH) > vhF - 24) {
            if (useGpuCam) {
              tzSetHomeCamY(centerTarget, true);
            } else {
              var restY = Math.max(0, Math.round(centerTarget));
              try { window.scrollTo({ top: restY, left: 0, behavior: 'auto' }); }
              catch (eRf) { try { window.scrollTo(0, restY); } catch (eRf2) {} }
            }
          }
        } else {
          var refYF = useGpuCam ? tzHomeCamY : ((nativeTargetY !== null && (Date.now() - nativeTargetTs) < 600) ? nativeTargetY : curYF);
          var projTopF = elDocTopF - refYF;
          var marginF = Math.min(140, vhF * 0.22);
          if (projTopF < marginF || (projTopF + elH) > vhF - marginF) {
            animateCameraTo(null, centerTarget);
          }
        }
        return;
      }

      var nav = el.closest('#myNavmenu');
      if (nav) {
        if (nav.scrollHeight > nav.clientHeight + 8) {
          var nr = nav.getBoundingClientRect();
          var er = el.getBoundingClientRect();
          var navTarget = nav.scrollTop + (er.top - nr.top) - (nr.height - er.height) / 2;
          animateCameraTo(nav, navTarget);
        }
        return;
      }
      var modalEl = el.closest && el.closest('.rc-st-modal-backdrop, .modal.in, .modal.show');
      if (modalEl) {
        if (window.__rcScrollGuardTimer) {
          clearTimeout(window.__rcScrollGuardTimer);
          window.__rcScrollGuardTimer = null;
        }
        var msp = findScrollParent(el);
        if (msp && modalEl.contains(msp)) {
          var msr = msp.getBoundingClientRect();
          var mer = el.getBoundingClientRect();
          var mTarget = msp.scrollTop + (mer.top - msr.top) - (msr.height - mer.height) / 2;
          animateCameraTo(msp, mTarget);
        }
        return;
      }
      var sp = findScrollParent(el);
      if (sp) {
        var sr = sp.getBoundingClientRect();
        var er2 = el.getBoundingClientRect();
        var spTarget = sp.scrollTop + (er2.top - sr.top) - (sr.height - er2.height) / 2;
        animateCameraTo(sp, spTarget);
        return;
      }
      if (el.closest('header.pm-top-head, header')) {
        animateCameraTo(null, 0);
      } else {
        var vh = getViewportHeight();
        var curY = getDocScrollTop();
        var r = el.getBoundingClientRect();
        var elDocTop = curY + r.top;
        if (moveDir === 'init') {
          if (document.documentElement.classList.contains('rc-stremio-active') && el.closest && el.closest('#rc-stremio-home') && elDocTop < vh) {
            animateCameraTo(null, 0);
            return;
          }
          if (r.top < 0 || r.bottom > vh) {
            animateCameraTo(null, elDocTop - (vh - r.height) / 2);
          }
        } else if (moveDir === 'restore') {
          if (r.top < 24 || r.bottom > vh - 24) {
            try { window.scrollTo({ top: Math.max(0, elDocTop - (vh - r.height) / 2), left: 0, behavior: 'auto' }); }
            catch (eR) { try { window.scrollTo(0, Math.max(0, elDocTop - (vh - r.height) / 2)); } catch (eR2) {} }
          }
        } else if (moveDir === 'up' || moveDir === 'down') {
          animateCameraTo(null, elDocTop - (vh - r.height) / 2);
        } else {
          var refY = (nativeTargetY !== null && (Date.now() - nativeTargetTs) < 600)
            ? nativeTargetY
            : ((pendingScrollY !== null && pendingScrollContainer === null)
              ? pendingScrollY
              : ((scrollInFlight && scrollActiveTarget !== null) ? scrollActiveTarget : curY));
          var projTop = elDocTop - refY;
          var projBottom = projTop + r.height;
          var margin = Math.min(140, vh * 0.22);
          if (projTop < margin || projBottom > vh - margin) {
            animateCameraTo(null, elDocTop - (vh - r.height) / 2);
          }
        }
      }
    } catch (e) {}

    if (window.__rcScrollGuardTimer) {
      clearTimeout(window.__rcScrollGuardTimer);
      window.__rcScrollGuardTimer = null;
    }
    window.__rcScrollGuardTimer = setTimeout(function() {
      window.__rcScrollGuardTimer = null;
      if (scrollInFlight || pendingScrollY !== null || (nativeTargetY !== null && (Date.now() - nativeTargetTs) < 650) || !currentEl || !currentEl.isConnected || playerFullscreenActive || isStremioModalOpen() || (currentEl.closest && currentEl.closest('.rc-st-modal-backdrop, #rc-st-rail, #myNavmenu'))) return;
      try {
        var vh2 = getViewportHeight();
        var r2 = currentEl.getBoundingClientRect();
        if (r2.top < 20 || r2.bottom > vh2 - 20) {
          animateCameraTo(null, getDocScrollTop() + r2.top - (vh2 - r2.height) / 2);
        }
      } catch (e) {}
    }, 480);
  }

  function tzSyncDomFocus(el) {
    if (!el || !el.focus || el === document.body || el === document.documentElement) return;
    try {
      var tag = String(el.tagName || '').toUpperCase();
      if (tag !== 'BUTTON' && tag !== 'A' && tag !== 'INPUT' && tag !== 'TEXTAREA' && tag !== 'SELECT') {
        if (!el.hasAttribute || !el.hasAttribute('tabindex')) {
          el.setAttribute('tabindex', '0');
        }
      }
      if (document.activeElement === el) return;
      var gpuHome = tzIsGpuHomeActive();
      try {
        el.focus({ preventScroll: true });
      } catch (eF1) {
        try { el.focus(); } catch (eF2) {}
      }
      if (gpuHome) {
        if ((window.scrollY || window.pageYOffset || 0) !== 0 || (window.scrollX || window.pageXOffset || 0) !== 0) {
          window.scrollTo(0, 0);
        }
        var stHome = document.getElementById('rc-stremio-home');
        if (stHome && (stHome.scrollTop !== 0 || stHome.scrollLeft !== 0)) {
          stHome.scrollTop = 0;
          stHome.scrollLeft = 0;
        }
      }
    } catch (eSync) {}
  }
  window.__rcTzSyncDomFocus = tzSyncDomFocus;

  function setFocus(el, moveDir) {
    if (!el) return;
    var isStCard = !!(el.classList && el.classList.contains('rc-st-card'));
    if (isStCard && typeof stEnsureTrackGeom === 'function') {
      var trkPre = el.closest ? el.closest('.rc-st-row-track') : null;
      if (trkPre) {
        stEnsureTrackGeom(trkPre, trkPre.firstElementChild, null);
      }
    }
    clearFocus();
    currentEl = el;
    el.setAttribute('data-rc-focus', '1');
    try {
      if (!isTextEditable(el) && document.activeElement && isTextEditable(document.activeElement)) {
        document.activeElement.blur();
      }
    } catch (e) {}
    // Keep real DOM activeElement synced so Samsung Tizen external BT/HID remotes
    // (which may bypass JS keydown and fire native click on activeElement) work.
    if (!isTextEditable(el)) {
      tzSyncDomFocus(el);
    }
    var isStHorizCard = (moveDir === 'left' || moveDir === 'right')
      && isStCard
      && document.documentElement.classList.contains('rc-stremio-active');
    if (isStCard && window.__rcStremioOnCardFocus) {
      window.__rcStremioOnCardFocus(el, moveDir);
    }
    if (!isStHorizCard) {
      scrollElementComfortably(el, moveDir);
    }
  }

  function focusInitial() {
    cleanupDom();
    if (playerFullscreenActive) return false;
    if (document.documentElement.classList.contains('rc-stremio-active') && !isStremioModalOpen() && !isMenuOpen()) {
      var pickSt = null;
      if (stLastBoardCard && stLastBoardCard.isConnected) {
        var lastSec = stLastBoardCard.closest ? stLastBoardCard.closest('.rc-st-section') : null;
        if (!lastSec || lastSec.style.display !== 'none') {
          pickSt = stLastBoardCard;
        }
      }
      if (!pickSt) {
        pickSt = document.querySelector('#rc-st-cw-track .rc-st-card')
          || document.querySelector('#rc-st-main .rc-st-card')
          || document.querySelector('#rc-st-main .rc-st-search-pill');
      }
      if (pickSt) {
        setFocus(pickSt, 'init');
        return true;
      }
    }
    var list = getCandidates();
    if (list.length === 0) return false;
    var vh = window.innerHeight || 720;
    var player = document.getElementById('rcPlayer') || document.querySelector('iframe[name="Player"]');
    if (player && isVisible(player)) { setFocus(player, 'init'); return true; }
    var bestStCard = null;
    for (var si = 0; si < list.length; si++) {
      if (list[si].el.classList && list[si].el.classList.contains('rc-st-card')) {
        bestStCard = list[si].el;
        break;
      }
    }
    if (bestStCard) { setFocus(bestStCard, 'init'); return true; }
    var bestCard = null;
    var bestCardScore = Infinity;
    for (var i = 0; i < list.length; i++) {
      var it = list[i];
      if (it.rect.bottom <= 0 || it.rect.top >= vh) continue;
      if (it.el.classList.contains('thumbnail')) {
        var s = it.rect.top * 2 + it.rect.left;
        if (s < bestCardScore) { bestCardScore = s; bestCard = it.el; }
      }
    }
    if (bestCard) { setFocus(bestCard, 'init'); return true; }
    var best = null;
    var bestScore = Infinity;
    for (var j = 0; j < list.length; j++) {
      var it2 = list[j];
      if (it2.rect.bottom <= 0 || it2.rect.top >= vh) continue;
      var s2 = Math.max(0, it2.rect.top) * 2 + Math.max(0, it2.rect.left);
      if (s2 < bestScore) { bestScore = s2; best = it2.el; }
    }
    setFocus(best || list[0].el, 'init');
    return true;
  }

  function sameRow(a, b) {
    var overlap = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
    var minH = Math.min(a.height, b.height);
    var maxH = Math.max(a.height, b.height);
    var cyA = a.top + a.height / 2;
    var cyB = b.top + b.height / 2;
    if (minH > 0 && overlap >= minH * 0.5) {
      if (maxH > minH * 2.5) {
        return Math.abs(cyA - cyB) < maxH * 0.35;
      }
      return true;
    }
    return Math.abs(cyA - cyB) < Math.max(24, minH * 0.45);
  }

  function getVisibleCarouselCards(carousel) {
    var cards = carousel.querySelectorAll('.thumbnail');
    var vis = [];
    for (var i = 0; i < cards.length; i++) {
      if (!isVisible(cards[i])) continue;
      var r = cards[i].getBoundingClientRect();
      vis.push({ el: cards[i], rect: r });
    }
    vis.sort(function(a, b) { return a.rect.left - b.rect.left; });
    return vis;
  }

  function trySlideCarousel(dir) {
    if (!currentEl || slidingCarousel) return false;
    var carousel = currentEl.closest('.pm-ul-carousel-videos, .slick-slider');
    if (!carousel) return false;
    var beforeVis = getVisibleCarouselCards(carousel);
    var prevFirstEl = beforeVis.length > 0 ? beforeVis[0].el : null;
    var handled = false;
    try {
      if (window.jQuery && window.jQuery(carousel).hasClass('slick-initialized')) {
        window.jQuery(carousel).slick(dir === 'right' ? 'slickNext' : 'slickPrev');
        handled = true;
      }
    } catch (e) {}
    if (!handled) {
      var sliderId = carousel.getAttribute('data-slider-id');
      if (sliderId) {
        var idBtn = document.getElementById((dir === 'right' ? 'pm-slide-next_' : 'pm-slide-prev_') + sliderId);
        if (idBtn) { idBtn.click(); handled = true; }
      }
    }
    if (!handled) {
      var wrap = carousel.closest('.pm-carousel-sidebuttons') || carousel.closest('.col-md-12') || carousel.parentElement;
      if (wrap) {
        var btn = wrap.querySelector(dir === 'right' ? '.btn-car-next, .slick-next, [id^="pm-slide-next"]' : '.btn-car-prev, .slick-prev, [id^="pm-slide-prev"]');
        if (btn) { btn.click(); handled = true; }
      }
    }
    if (!handled) return false;
    slidingCarousel = true;
    setTimeout(function() {
      slidingCarousel = false;
      candCache = null;
      var afterVis = getVisibleCarouselCards(carousel);
      if (afterVis.length === 0) return;
      var prevStillVisible = false;
      for (var i = 0; i < afterVis.length; i++) {
        if (afterVis[i].el === prevFirstEl) { prevStillVisible = true; break; }
      }
      var pick;
      if (prevStillVisible) {
        pick = (dir === 'right') ? afterVis[afterVis.length - 1].el : afterVis[0].el;
      } else {
        pick = (dir === 'right') ? afterVis[0].el : afterVis[afterVis.length - 1].el;
      }
      if (pick) setFocus(pick, dir);
    }, 280);
    return true;
  }

  function buildVisualRows(list) {
    var rows = [];
    var headerItems = [];
    var carouselMap = [];
    var headItems = [];
    var otherItems = [];

    for (var i = 0; i < list.length; i++) {
      var it = list[i];
      var el = it.el;
      if (el.closest('header.pm-top-head, header, .rc-st-topbar')) {
        headerItems.push(it);
        continue;
      }
      var stHead = el.closest('.rc-st-hero, .rc-st-search-bar, .rc-st-modal-actions');
      if (stHead) {
        headItems.push(it);
        continue;
      }
      var car = el.closest('.pm-ul-carousel-videos, .slick-slider, .rc-st-row-track, .rc-st-kbd-row');
      if (car) {
        var foundCar = null;
        for (var ci = 0; ci < carouselMap.length; ci++) {
          if (carouselMap[ci].car === car) { foundCar = carouselMap[ci]; break; }
        }
        if (!foundCar) {
          foundCar = { car: car, items: [] };
          carouselMap.push(foundCar);
        }
        foundCar.items.push(it);
        continue;
      }
      if (el.closest('.pm-section-head')) {
        headItems.push(it);
        continue;
      }
      otherItems.push(it);
    }

    function finalizeRow(kind, items, car) {
      if (!items || items.length === 0) return;
      items.sort(function(a, b) { return a.rect.left - b.rect.left; });
      var minTop = Infinity;
      var maxBottom = -Infinity;
      var minLeft = Infinity;
      var maxRight = -Infinity;
      for (var k = 0; k < items.length; k++) {
        var r = items[k].rect;
        if (r.top < minTop) minTop = r.top;
        if (r.bottom > maxBottom) maxBottom = r.bottom;
        if (r.left < minLeft) minLeft = r.left;
        if (r.right > maxRight) maxRight = r.right;
      }
      rows.push({
        kind: kind,
        car: car || null,
        items: items,
        top: minTop,
        bottom: maxBottom,
        left: minLeft,
        right: maxRight
      });
    }

    if (headerItems.length > 0) {
      finalizeRow('header', headerItems, null);
    }

    for (var cm = 0; cm < carouselMap.length; cm++) {
      finalizeRow('carousel', carouselMap[cm].items, carouselMap[cm].car);
    }

    headItems.sort(function(a, b) { return a.rect.top - b.rect.top; });
    for (var hi = 0; hi < headItems.length; hi++) {
      var hItem = headItems[hi];
      var placedHead = false;
      for (var hr = 0; hr < rows.length; hr++) {
        if (rows[hr].kind === 'head' && Math.abs(rows[hr].top - hItem.rect.top) < 28) {
          rows[hr].items.push(hItem);
          rows[hr].items.sort(function(a, b) { return a.rect.left - b.rect.left; });
          rows[hr].left = Math.min(rows[hr].left, hItem.rect.left);
          rows[hr].right = Math.max(rows[hr].right, hItem.rect.right);
          placedHead = true;
          break;
        }
      }
      if (!placedHead) {
        finalizeRow('head', [hItem], null);
      }
    }

    otherItems.sort(function(a, b) { return a.rect.top - b.rect.top; });
    var otherRows = [];
    for (var oi = 0; oi < otherItems.length; oi++) {
      var oItem = otherItems[oi];
      var placedOther = false;
      for (var orIdx = 0; orIdx < otherRows.length; orIdx++) {
        var refItem = otherRows[orIdx][0];
        if (sameRow(refItem.rect, oItem.rect)) {
          otherRows[orIdx].push(oItem);
          placedOther = true;
          break;
        }
      }
      if (!placedOther) {
        otherRows.push([oItem]);
      }
    }
    for (var ori = 0; ori < otherRows.length; ori++) {
      finalizeRow('other', otherRows[ori], null);
    }

    rows.sort(function(a, b) {
      if (Math.abs(a.top - b.top) > 6) return a.top - b.top;
      if (a.kind === 'head' && b.kind !== 'head') return -1;
      if (b.kind === 'head' && a.kind !== 'head') return 1;
      return a.left - b.left;
    });
    return rows;
  }

  function pickBestItemInRow(targetRow, curRect, cx, fromSingleHead, fromHeader) {
    var items = targetRow.items;
    if (items.length === 1) return items[0].el;
    if (fromSingleHead && targetRow.kind === 'carousel') {
      return items[0].el;
    }
    var pool = items;
    if (targetRow.kind === 'carousel' && targetRow.car && targetRow.car.classList && targetRow.car.classList.contains('rc-st-row-track')) {
      var remembered = targetRow.car.__rcLastFocusCard;
      if (remembered && remembered.isConnected) {
        for (var rIdx = 0; rIdx < items.length; rIdx++) {
          if (items[rIdx].el === remembered) {
            return remembered;
          }
        }
      }
      var tr = targetRow.car.getBoundingClientRect();
      var fullVisPool = [];
      var partVisPool = [];
      for (var vi = 0; vi < items.length; vi++) {
        var vr = items[vi].rect;
        if (vr.left >= tr.left + 2 && vr.right <= tr.right - 2) {
          fullVisPool.push(items[vi]);
        } else if (vr.right > tr.left + 8 && vr.left < tr.right - 8) {
          partVisPool.push(items[vi]);
        }
      }
      if (fullVisPool.length > 0) {
        pool = fullVisPool;
      } else if (partVisPool.length > 0) {
        pool = partVisPool;
      }
      if (fromHeader) {
        return pool[0].el;
      }
    }
    var bestEl = pool[0].el;
    var bestH = Infinity;
    for (var i = 0; i < pool.length; i++) {
      var cand = pool[i];
      var hOverlap = Math.min(curRect.right, cand.rect.right) - Math.max(curRect.left, cand.rect.left);
      var hDist = (hOverlap > 0) ? (Math.abs(cand.cx - cx) * 0.3) : Math.abs(cand.cx - cx);
      if (hDist < bestH) {
        bestH = hDist;
        bestEl = cand.el;
      }
    }
    return bestEl;
  }

  function findNext(dir) {
    if (slidingCarousel) return 'sliding';
    if (dir === 'up' || dir === 'down' || dir === 'left' || dir === 'right') {
      stUserHasNavigated = true;
      stLastMoveTs = Date.now();
    }
    if (currentEl && currentEl.classList && currentEl.classList.contains('rc-st-rail-btn')) {
      var railBtns = document.querySelectorAll('#rc-st-rail .rc-st-rail-btn');
      var rIdx = -1;
      for (var rbi = 0; rbi < railBtns.length; rbi++) {
        if (railBtns[rbi] === currentEl) { rIdx = rbi; break; }
      }
      if (dir === 'up' || dir === 'down') {
        var nextRi = rIdx + (dir === 'down' ? 1 : -1);
        if (nextRi >= 0 && nextRi < railBtns.length) {
          setFocus(railBtns[nextRi], dir);
          return 'moved';
        }
        return 'edge';
      }
      if (dir === 'left') return 'edge';
      if (dir === 'right') {
        var targetRight = (stLastBoardCard && stLastBoardCard.isConnected && isVisible(stLastBoardCard))
          ? stLastBoardCard
          : (document.querySelector('#rc-st-main .rc-st-card') || document.querySelector('#rc-st-main .rc-st-search-pill'));
        if (targetRight) {
          setFocus(targetRight, 'right');
          return 'moved';
        }
        return 'edge';
      }
    }
    var hasNativeSpring = !!(window.AndroidCompat && window.AndroidCompat.smoothScrollTo);
    if ((dir === 'up' || dir === 'down') && scrollInFlight && !hasNativeSpring) {
      queuedVertDir = dir;
      return 'queued';
    }
    if (dir === 'left' || dir === 'right') {
      queuedVertDir = null;
    }
    var active = document.activeElement;
    if (isTextEditable(active) && active === currentEl && (dir === 'left' || dir === 'right')) {
      return 'input';
    }

    if (document.documentElement.classList.contains('rc-stremio-active')
        && currentEl && currentEl.isConnected
        && (currentEl.classList.contains('rc-st-card') || currentEl.classList.contains('rc-st-search-pill'))
        && !isStremioModalOpen() && !isMenuOpen()) {
      var secCheck = currentEl.classList.contains('rc-st-card') && currentEl.closest ? currentEl.closest('.rc-st-section') : null;
      if (secCheck && secCheck.style.display === 'none') {
        return focusInitial() ? 'focused' : 'none';
      }
      if (dir === 'left' || dir === 'right') {
        if (currentEl.classList.contains('rc-st-card')) {
          var sib = (dir === 'right') ? currentEl.nextElementSibling : currentEl.previousElementSibling;
          while (sib && (!sib.classList || !sib.classList.contains('rc-st-card'))) {
            sib = (dir === 'right') ? sib.nextElementSibling : sib.previousElementSibling;
          }
          if (sib) {
            setFocus(sib, dir);
            return 'moved';
          }
          if (dir === 'left') {
            stLastBoardCard = currentEl;
            var rBtn = document.querySelector('#rc-st-rail .rc-st-rail-btn.is-active') || document.querySelector('#rc-st-rail .rc-st-rail-btn');
            if (rBtn) {
              setFocus(rBtn, 'left');
              return 'moved';
            }
          }
          return 'edge';
        }
        if (currentEl.classList.contains('rc-st-search-pill')) {
          if (dir === 'left') {
            var rBtn2 = document.querySelector('#rc-st-rail .rc-st-rail-btn.is-active') || document.querySelector('#rc-st-rail .rc-st-rail-btn');
            if (rBtn2) {
              setFocus(rBtn2, 'left');
              return 'moved';
            }
          }
          return 'edge';
        }
      }
      if (dir === 'up' || dir === 'down') {
        var stMainEl = document.getElementById('rc-st-main');
        if (stMainEl) {
          function stSectionCards(sec) {
            if (!sec || !sec.classList || !sec.classList.contains('rc-st-section')) return null;
            if (sec.style.display === 'none') return null;
            var trk = (sec.lastElementChild && sec.lastElementChild.classList && sec.lastElementChild.classList.contains('rc-st-row-track'))
              ? sec.lastElementChild
              : sec.querySelector('.rc-st-row-track');
            if (!trk) return null;
            var innerEl = trk.firstElementChild;
            var host = (innerEl && innerEl.classList && innerEl.classList.contains('rc-st-row-inner')) ? innerEl : trk;
            var firstEl = host.firstElementChild;
            if (!firstEl || !firstEl.classList || !firstEl.classList.contains('rc-st-card')) return null;
            return { sec: sec, track: trk, host: host, cards: host.getElementsByClassName('rc-st-card') };
          }

          function stFocusTrackRow(dstInfo, curTrackRef, fromPill) {
            var dstTrack = dstInfo.track;
            var rem = dstTrack.__rcLastFocusCard;
            if (rem && rem.isConnected && rem.parentElement === dstInfo.host) {
              setFocus(rem, dir);
              return 'moved';
            }
            var dstCards = dstInfo.cards;
            if (!dstCards || dstCards.length === 0) return 'edge';
            stEnsureTrackGeom(dstTrack, dstInfo.host, dstCards[0]);
            var dstX = dstTrack.__rcScrollX || 0;
            var stepW = dstTrack.__rcCardStep || 256;
            var firstIdx = dstX > 2
              ? Math.max(0, Math.min(dstCards.length - 1, Math.ceil((dstX - 2) / stepW)))
              : 0;
            setFocus(dstCards[firstIdx], dir);
            return 'moved';
          }

          if (currentEl.classList.contains('rc-st-search-pill')) {
            if (dir === 'up') return 'edge';
            var topbarEl = currentEl.closest ? currentEl.closest('.rc-st-topbar') : stMainEl.firstElementChild;
            var pProbe = topbarEl ? topbarEl.nextElementSibling : stMainEl.firstElementChild;
            while (pProbe) {
              var dstFromPill = stSectionCards(pProbe);
              if (dstFromPill) {
                stPendingDownSec = null;
                var resPill = stFocusTrackRow(dstFromPill, null, true);
                stScheduleEnsureRows(0);
                return resPill;
              }
              pProbe = pProbe.nextElementSibling;
            }
            stScheduleEnsureRows(0);
            return 'edge';
          }

          if (currentEl.classList.contains('rc-st-card')) {
            var curSec = secCheck || (currentEl.closest ? currentEl.closest('.rc-st-section') : null);
            var curTrackRef = currentEl.closest ? currentEl.closest('.rc-st-row-track') : null;
            var curCatIdx = (curSec && typeof curSec.__rcCatIdx === 'number') ? curSec.__rcCatIdx : -1;

            if (dir === 'up') {
              var prev = curSec ? curSec.previousElementSibling : null;
              while (prev) {
                if (prev.classList && prev.classList.contains('rc-st-topbar')) {
                  var pillEl2 = prev.querySelector('.rc-st-search-pill');
                  if (pillEl2) {
                    stPendingDownSec = null;
                    setFocus(pillEl2, dir);
                    stScheduleEnsureRows(0);
                    return 'moved';
                  }
                }
                var dstUp = stSectionCards(prev);
                if (dstUp) {
                  stPendingDownSec = null;
                  var resUp = stFocusTrackRow(dstUp, curTrackRef, false);
                  stScheduleEnsureRows(prev.__rcCatIdx >= 0 ? prev.__rcCatIdx : 0);
                  return resUp;
                }
                prev = prev.previousElementSibling;
              }
              return 'edge';
            }

            var nxt = curSec ? curSec.nextElementSibling : null;
            while (nxt) {
              var dstDown = stSectionCards(nxt);
              if (dstDown) {
                stPendingDownSec = null;
                var resDown = stFocusTrackRow(dstDown, curTrackRef, false);
                stScheduleEnsureRows(nxt.__rcCatIdx >= 0 ? (nxt.__rcCatIdx + 1) : Math.max(0, curCatIdx + 1));
                return resDown;
              }
              nxt = nxt.nextElementSibling;
            }
            if (typeof stMountRowsUpTo === 'function') {
              stMountRowsUpTo((curCatIdx >= 0 ? curCatIdx : 0) + 12);
            }
            stPendingDownSec = curSec;
            stPendingDownAt = Date.now();
            if (window.__rcStremioEnsureRows) {
              window.__rcStremioEnsureRows((curCatIdx >= 0 ? curCatIdx : 0) + 1);
            } else {
              stScheduleEnsureRows((curCatIdx >= 0 ? curCatIdx : 0) + 1);
            }
            return 'edge';
          }
        }
      }
    }

    if (!currentEl || !isVisible(currentEl)) {
      return focusInitial() ? 'focused' : 'none';
    }

    var curRect = currentEl.getBoundingClientRect();
    var cx = curRect.left + curRect.width / 2;
    var list = getCandidates();
    var rows = buildVisualRows(list);

    var curRowIdx = -1;
    var curColIdx = -1;
    for (var ri = 0; ri < rows.length; ri++) {
      var rItems = rows[ri].items;
      for (var ci = 0; ci < rItems.length; ci++) {
        if (rItems[ci].el === currentEl) {
          curRowIdx = ri;
          curColIdx = ci;
          break;
        }
      }
      if (curRowIdx >= 0) break;
    }

    if (curRowIdx < 0) {
      return focusInitial() ? 'focused' : 'none';
    }

    var curRow = rows[curRowIdx];

    if (dir === 'left' || dir === 'right') {
      if (currentEl && currentEl.classList && currentEl.classList.contains('rc-st-set-row')) {
        if (window.__rcStremioCycleSetting) {
          window.__rcStremioCycleSetting(currentEl, dir === 'right' ? 1 : -1);
        }
        return 'moved';
      }
      var nextCol = curColIdx + (dir === 'right' ? 1 : -1);
      if (nextCol >= 0 && nextCol < curRow.items.length) {
        setFocus(curRow.items[nextCol].el, dir);
        return 'moved';
      }
      if (dir === 'left' && document.documentElement.classList.contains('rc-stremio-active')
          && (currentEl.classList.contains('rc-st-card') || currentEl.classList.contains('rc-st-search-pill'))) {
        if (currentEl.classList.contains('rc-st-card')) {
          stLastBoardCard = currentEl;
        }
        var railFocus = document.querySelector('#rc-st-rail .rc-st-rail-btn.is-active') || document.querySelector('#rc-st-rail .rc-st-rail-btn');
        if (railFocus) {
          setFocus(railFocus, 'left');
          return 'moved';
        }
      }
      if (curRow.kind === 'carousel') {
        if (trySlideCarousel(dir)) return 'carousel';
      }
      return 'edge';
    }

    var stepDir = (dir === 'down') ? 1 : -1;
    var fromSingleHead = (curRow.kind === 'head' && curRow.items.length === 1);
    var targetRow = null;

    for (var nextIdx = curRowIdx + stepDir; nextIdx >= 0 && nextIdx < rows.length; nextIdx += stepDir) {
      var candRow = rows[nextIdx];
      if (candRow.kind === 'header' || candRow.kind === 'carousel' || candRow.kind === 'head') {
        targetRow = candRow;
        break;
      }
      if (candRow.kind === 'other' && Math.abs(candRow.top - curRow.top) > 6) {
        targetRow = candRow;
        break;
      }
      var rowOverlap = Math.min(curRect.right, candRow.right) - Math.max(curRect.left, candRow.left);
      if (rowOverlap > 0 || curRow.kind === 'header' || curRow.kind === 'head' || curRow.kind === 'carousel') {
        targetRow = candRow;
        break;
      }
    }

    if (!targetRow && curRowIdx + stepDir >= 0 && curRowIdx + stepDir < rows.length) {
      targetRow = rows[curRowIdx + stepDir];
    }

    if (targetRow) {
      var pick = pickBestItemInRow(targetRow, curRect, cx, fromSingleHead, curRow.kind === 'header');
      if (pick) {
        setFocus(pick, dir);
        return 'moved';
      }
    }

    if (isStremioModalOpen() || (currentEl && currentEl.closest && currentEl.closest('.rc-st-modal-backdrop, .modal.in, .modal.show, #myNavmenu'))) {
      return 'edge';
    }

    var step = Math.round(getViewportHeight() * 0.5);
    var baseY = (nativeTargetY !== null && (Date.now() - nativeTargetTs) < 600)
      ? nativeTargetY
      : ((pendingScrollY !== null && pendingScrollContainer === null)
        ? pendingScrollY
        : ((scrollInFlight && scrollActiveTarget !== null) ? scrollActiveTarget : getDocScrollTop()));
    animateCameraTo(null, baseY + (dir === 'down' ? step : -step));
    return 'scrolled';
  }

  function extractEpisodeLabelForAnchor(a) {
    if (!a) return '';
    var parts = [];
    var node = a.previousSibling;
    var steps = 0;
    while (node && steps < 18) {
      steps++;
      if (node.nodeType === 3) {
        var txt = (node.nodeValue || '').replace(/\s+/g, ' ');
        if (txt) parts.unshift(txt);
      } else if (node.nodeType === 1) {
        var tag = (node.tagName || '').toUpperCase();
        if (tag === 'BR' || tag === 'P' || tag === 'DIV' || tag === 'HR' || tag === 'LI' || /^H[1-6]$/.test(tag)) {
          break;
        }
        if (tag !== 'A') {
          var t2 = (node.textContent || '').replace(/\s+/g, ' ');
          if (t2) parts.unshift(t2);
        }
      }
      node = node.previousSibling;
    }
    var joined = parts.join('').replace(/\s+/g, ' ').replace(/^[\s\-\u2013\u2014\/|:]+|[\s\-\u2013\u2014\/|:]+$/g, '');
    if (!joined) {
      var aText = (a.textContent || '').replace(/\s+/g, ' ').trim();
      if (aText && !/^(assistir|dublado|legendado|player)$/i.test(aText)) {
        joined = aText;
      }
    }
    if (joined.length > 96) {
      joined = joined.slice(0, 93) + '...';
    }
    return joined;
  }

  function classifyEpisodeAnchorVariant(a) {
    var txt = ((a && a.textContent) || '').replace(/\s+/g, ' ').trim().toLowerCase();
    if (txt.indexOf('legendad') >= 0) return 'legendado';
    if (txt.indexOf('dublad') >= 0) return 'dublado';
    if (txt.indexOf('assistir') >= 0) return 'assistir';
    return 'other';
  }

  function isLikelyEpisodeLink(a) {
    if (!a || !a.href) return false;
    var rawHref = a.getAttribute('href') || '';
    if (!rawHref || rawHref.charAt(0) === '#' || rawHref.indexOf('javascript:') === 0) return false;
    var lowHref = a.href.toLowerCase();
    if (lowHref.indexOf('/browse-') >= 0 || lowHref.indexOf('/mapafilmes') >= 0 || lowHref.indexOf('/mapaseries') >= 0 || lowHref.indexOf('/search') >= 0) return false;
    var variant = classifyEpisodeAnchorVariant(a);
    if (variant !== 'other') {
      try {
        var u = new URL(a.href, location.href);
        if (u.host && location.host && u.host !== location.host) return false;
      } catch (e) {}
      return true;
    }
    return lowHref.indexOf('.html') >= 0 && /episodio|epis%c3%b3dio|temporada|ep-?\d|s\d+e\d+/i.test(lowHref);
  }

  function syncEpisodeQueueForLink(clickedAnchor) {
    try {
      if (document.documentElement.classList.contains('rc-stremio-active')) return;
      var anchor = clickedAnchor;
      if (anchor && anchor.tagName !== 'A' && anchor.closest) {
        anchor = anchor.closest('a[href]');
      }
      if (!anchor || !isLikelyEpisodeLink(anchor)) return;
      var clickedVariant = classifyEpisodeAnchorVariant(anchor);
      var allAnchors = document.querySelectorAll('a[href]');
      var queue = [];
      var seen = {};
      var clickedIdx = -1;
      for (var i = 0; i < allAnchors.length; i++) {
        var a = allAnchors[i];
        if (!isLikelyEpisodeLink(a)) continue;
        var v = classifyEpisodeAnchorVariant(a);
        if (clickedVariant === 'legendado' && v === 'dublado') continue;
        if (clickedVariant === 'dublado' && v === 'legendado') continue;
        if (clickedVariant === 'assistir' && v === 'other') continue;
        var href = a.href;
        if (!href || seen[href]) continue;
        seen[href] = true;
        var lbl = extractEpisodeLabelForAnchor(a) || ('Episódio ' + (queue.length + 1));
        if (a === anchor || href === anchor.href) {
          clickedIdx = queue.length;
        }
        queue.push({ url: href, title: lbl });
      }
      if (clickedIdx >= 0 && queue.length >= 2 && window.AndroidCompat && window.AndroidCompat.setEpisodeQueue) {
        window.AndroidCompat.setEpisodeQueue(JSON.stringify(queue), clickedIdx);
      }
      if (clickedIdx >= 0 && queue[clickedIdx] && window.AndroidCompat && window.AndroidCompat.beginMediaTransition) {
        window.AndroidCompat.beginMediaTransition(queue[clickedIdx].title || '');
      }
    } catch (e) {}
  }

  function autoSyncSeriesPageQueue() {
    try {
      if (document.documentElement.classList.contains('rc-stremio-active')) return;
      if (!window.AndroidCompat || !window.AndroidCompat.setEpisodeQueue) return;
      var allAnchors = document.querySelectorAll('a[href]');
      var dubQueue = [];
      var legQueue = [];
      var seenDub = {};
      var seenLeg = {};
      for (var i = 0; i < allAnchors.length; i++) {
        var a = allAnchors[i];
        if (!isLikelyEpisodeLink(a)) continue;
        var v = classifyEpisodeAnchorVariant(a);
        var href = a.href;
        if (!href) continue;
        var lbl = extractEpisodeLabelForAnchor(a);
        if (v === 'legendado') {
          if (!seenLeg[href]) {
            seenLeg[href] = true;
            legQueue.push({ url: href, title: lbl || ('Episódio ' + (legQueue.length + 1)) });
          }
        } else if (v === 'dublado' || v === 'assistir') {
          if (!seenDub[href]) {
            seenDub[href] = true;
            dubQueue.push({ url: href, title: lbl || ('Episódio ' + (dubQueue.length + 1)) });
          }
        }
      }
      if (dubQueue.length >= 2) {
        window.AndroidCompat.setEpisodeQueue(JSON.stringify(dubQueue), -1);
      }
      if (legQueue.length >= 2) {
        window.AndroidCompat.setEpisodeQueue(JSON.stringify(legQueue), -1);
      }
    } catch (e) {}
  }

  if (!window.__rcEpClickHooked) {
    window.__rcEpClickHooked = true;
    document.addEventListener('click', function(ev) {
      try {
        var t = ev && ev.target;
        if (t) syncEpisodeQueueForLink(t);
      } catch (e) {}
    }, true);
    setTimeout(autoSyncSeriesPageQueue, 500);
  }

  function reportNextEpisodeHintFromWatchPage() {
    try {
      if (!window.AndroidCompat || !window.AndroidCompat.setNextEpisodeHint) return;
      var links = document.querySelectorAll('a[href]');
      for (var i = 0; i < links.length; i++) {
        var a = links[i];
        var txt = (a.textContent || '').replace(/\s+/g, ' ').trim();
        if (!txt) continue;
        if (/pr[oó]ximo(\s+epis[oó]dio)?|ep\.?\s*seguinte/i.test(txt) && a.href && a.href !== location.href) {
          window.AndroidCompat.setNextEpisodeHint(a.href, txt);
          return;
        }
      }
    } catch (e) {}
  }

  function activate() {
    window.__rcTzLastOkAt = Date.now();
    stUserHasNavigated = true;
    if (!currentEl || !isVisible(currentEl)) {
      if (!focusInitial()) return JSON.stringify({ action: 'none' });
    }
    var el = currentEl;
    el.setAttribute('data-rc-click', '1');
    setTimeout(function() { if (el) el.removeAttribute('data-rc-click'); }, 180);

    if (el.getAttribute && el.getAttribute('data-rc-st-action')) {
      if (window.__rcStremioActivate && window.__rcStremioActivate(el)) {
        return JSON.stringify({ action: 'clicked', tag: el.tagName });
      }
    }

    if (el.classList.contains('thumbnail')) {
      var link = getCardLink(el);
      if (link && link.href) {
        if (window.__rcTizenOpenUrl) {
          window.__rcTizenOpenUrl(link.href, (link.textContent || '').trim(), '', '');
          return JSON.stringify({ action: 'navigated', url: link.href });
        }
        window.location.href = link.href;
        return JSON.stringify({ action: 'navigated', url: link.href });
      }
    }

    if (el.id === 'navslide-toggle') {
      candCache = null;
      el.click();
      setTimeout(function() { focusInitial(); }, 250);
      return JSON.stringify({ action: 'menu' });
    }

    var rect = el.getBoundingClientRect();
    var cx = rect.left + rect.width / 2;
    var cy = rect.top + rect.height / 2;
    var vw = window.innerWidth || document.documentElement.clientWidth || 1;
    var vh = window.innerHeight || document.documentElement.clientHeight || 1;

    if (el.tagName === 'IFRAME' || el.tagName === 'VIDEO' || el.tagName === 'SELECT') {
      return JSON.stringify({ action: 'tap', rx: cx / vw, ry: cy / vh, tag: el.tagName });
    }

    if (isTextEditable(el)) {
      try { el.focus(); } catch (e) {}
      return JSON.stringify({ action: 'input', rx: cx / vw, ry: cy / vh });
    }

    if (el.tagName === 'A' && el.href && el.getAttribute('href') && el.getAttribute('href').charAt(0) !== '#') {
      syncEpisodeQueueForLink(el);
      if (window.__rcTizenOpenUrl) {
        window.__rcTizenOpenUrl(el.href, (el.textContent || '').trim(), '', '');
        return JSON.stringify({ action: 'navigated', url: el.href });
      }
      window.location.href = el.href;
      return JSON.stringify({ action: 'navigated', url: el.href });
    }

    try { el.focus(); el.click(); } catch (e) {
      return JSON.stringify({ action: 'tap', rx: cx / vw, ry: cy / vh, tag: el.tagName });
    }
    return JSON.stringify({ action: 'clicked', tag: el.tagName });
  }

  window.__rcTvNav = {
    move: findNext,
    activate: activate,
    isPlayerFullscreen: function() { return applyAutoFullscreenIfPlayer(); },
    togglePlayPause: togglePlayPause,
    forceCompatPlayer: function() { return triggerCompatFallback('manual'); },
    stopWebPlayer: stopWebPlayer,
    onCompatAttemptFailed: onCompatAttemptFailed,
    clearFocus: function() { clearFocus(true); },
    focusFirst: function() {
      if (stModalClosedAt && (Date.now() - stModalClosedAt) < 600 && currentEl && currentEl.isConnected && isVisible(currentEl)) {
        return true;
      }
      return focusInitial();
    },
    focusIfNone: function() {
      if (!playerFullscreenActive && (!currentEl || !currentEl.isConnected)) {
        return focusInitial();
      }
      return false;
    },
    cleanup: cleanupDom,
    closeOverlay: closeOpenOverlays,
    switchChannel: switchTvChannel,
    syncChannels: syncTvChannelsToNative,
    isTvChannelsPage: isTvChannelsListPage,
    onCatalogData: function(rowId, jsonStr) {
      if (window.__rcStremioOnCatalogData) window.__rcStremioOnCatalogData(rowId, jsonStr);
    },
    refreshContinueWatching: function() {
      if (window.__rcStremioRefreshCw) window.__rcStremioRefreshCw();
    },
    trimMemory: function() {
      if (window.__rcStremioTrimMemory) window.__rcStremioTrimMemory();
    },
    invalidateCandCache: function() { candCache = null; },
    getFocusEl: function() { return currentEl; },
    isElVisible: isVisible,
    setFocusEl: function(el, dir) { setFocus(el, typeof dir === 'string' ? dir : 'init'); },
    scrollPage: function(factor) {
      if (playerFullscreenActive) return;
      if (isStremioModalOpen()) {
        var openIds = ['rc-st-picker-modal', 'rc-st-search-modal', 'rc-st-settings-modal'];
        for (var oi = 0; oi < openIds.length; oi++) {
          var om = document.getElementById(openIds[oi]);
          if (om && om.style.display !== 'none') {
            var mbox = om.querySelector('.rc-st-modal-box');
            if (mbox && mbox.scrollHeight > mbox.clientHeight + 8) {
              animateCameraTo(mbox, (mbox.scrollTop || 0) + Math.round(mbox.clientHeight * factor));
            }
            break;
          }
        }
        return;
      }
      var baseY = (nativeTargetY !== null && (Date.now() - nativeTargetTs) < 600)
        ? nativeTargetY
        : ((pendingScrollY !== null && pendingScrollContainer === null)
          ? pendingScrollY
          : ((scrollInFlight && scrollActiveTarget !== null) ? scrollActiveTarget : getDocScrollTop()));
      animateCameraTo(null, baseY + Math.round(getViewportHeight() * factor));
    }
  };

  if (isTvChannelsListPage()) {
    if (syncTvChannelsToNative() < 2) {
      setTimeout(syncTvChannelsToNative, 350);
      setTimeout(syncTvChannelsToNative, 900);
    }
  }

  // ==== Stremio-inspired Home & Watch Metadata Module (Strict ES5) ====
  var ST_TMDB_PT = 'https://tmdb.elfhosted.com/%7B%22language%22%3A%22pt-BR%22%7D/catalog/';
  var ST_TMDB_BR = 'https://tmdb.elfhosted.com/%7B%22language%22%3A%22pt-BR%22%2C%22strictRegionFilter%22%3A%22true%22%7D/catalog/';
  var ST_CINEMETA = 'https://v3-cinemeta.strem.io/catalog/';
  var ST_KITSU = 'https://anime-kitsu.strem.fun/catalog/anime/';
  var ST_SC_BASE = 'https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club/catalog/';

  var ST_CATALOGS = [];
  var stCatIdSet = {};

  function stAddCat(id, title, type, primary, fallback) {
    if (!id || stCatIdSet[id]) return;
    stCatIdSet[id] = true;
    ST_CATALOGS.push({
      id: id,
      title: title,
      type: type || 'movie',
      primary: primary,
      fallback: fallback || ''
    });
  }

  function stTmdbUrl(useBr, type, catId, genre, rcSuffix) {
    var base = (useBr ? ST_TMDB_BR : ST_TMDB_PT) + type + '/' + catId;
    var url = genre ? (base + '/genre=' + encodeURIComponent(genre) + '.json') : (base + '.json');
    return rcSuffix ? (url + '#rc=' + rcSuffix) : url;
  }

  // 1. Destaques Globais, Tendencias & Rankings (16 rows)
  stAddCat('trending_movies', 'Populares Hoje - Filmes', 'movie',
    stTmdbUrl(false, 'movie', 'tmdb.trending', 'Day', 'mode=default&pages=2'),
    ST_CINEMETA + 'movie/top.json');
  stAddCat('trending_series', 'Populares Hoje - S\u00e9ries', 'series',
    stTmdbUrl(false, 'series', 'tmdb.trending', 'Day', 'mode=default&pages=2'),
    ST_CINEMETA + 'series/top.json');
  stAddCat('week_movies', 'Top da Semana - Filmes', 'movie',
    stTmdbUrl(false, 'movie', 'tmdb.trending', 'Week', 'mode=default&pages=2'),
    ST_CINEMETA + 'movie/top/skip=20.json');
  stAddCat('week_series', 'Top da Semana - S\u00e9ries', 'series',
    stTmdbUrl(false, 'series', 'tmdb.trending', 'Week', 'mode=default&pages=2'),
    ST_CINEMETA + 'series/top/skip=20.json');
  stAddCat('month_movies', 'Lan\u00e7amentos do M\u00eas - Filmes', 'movie',
    stTmdbUrl(false, 'movie', 'tmdb.latest', '', 'mode=raw&pages=2'),
    stTmdbUrl(true, 'movie', 'tmdb.year', '2026', ''));
  stAddCat('month_series', 'Lan\u00e7amentos do M\u00eas - S\u00e9ries', 'series',
    stTmdbUrl(false, 'series', 'tmdb.latest', '', 'mode=raw&pages=2'),
    stTmdbUrl(false, 'series', 'tmdb.year', '2026', ''));
  stAddCat('year_2026_movies', 'Top do Ano (2026) - Filmes', 'movie',
    stTmdbUrl(true, 'movie', 'tmdb.year', '2026', ''),
    ST_CINEMETA + 'movie/year/genre=2026.json');
  stAddCat('year_2026_series', 'Top do Ano (2026) - S\u00e9ries', 'series',
    stTmdbUrl(false, 'series', 'tmdb.year', '2026', ''),
    ST_CINEMETA + 'series/year/genre=2026.json');
  stAddCat('top_movies', 'Imperd\u00edveis e Mais Avaliados - Filmes', 'movie',
    stTmdbUrl(true, 'movie', 'tmdb.top', '', 'mode=top_rated&pages=4'),
    ST_CINEMETA + 'movie/imdbRating.json#rc=mode=top_rated&pages=1');
  stAddCat('top_series', 'Imperd\u00edveis e Mais Avaliadas - S\u00e9ries', 'series',
    stTmdbUrl(false, 'series', 'tmdb.top', '', 'mode=top_rated&pages=4'),
    ST_CINEMETA + 'series/imdbRating.json#rc=mode=top_rated&pages=1');
  stAddCat('most_viewed_movies', 'Mais Visualiza\u00e7\u00f5es - Filmes', 'movie',
    stTmdbUrl(true, 'movie', 'tmdb.top', '', 'mode=default&start=20&pages=2'),
    ST_CINEMETA + 'movie/top/skip=20.json');
  stAddCat('most_viewed_series', 'Mais Visualiza\u00e7\u00f5es - S\u00e9ries', 'series',
    stTmdbUrl(false, 'series', 'tmdb.top', '', 'mode=default&start=20&pages=2'),
    ST_CINEMETA + 'series/top/skip=20.json');
  stAddCat('buzz_movies', 'Mais Repercuss\u00e3o do Momento - Filmes', 'movie',
    stTmdbUrl(true, 'movie', 'tmdb.top', '', 'mode=buzz&pages=3'),
    ST_CINEMETA + 'movie/top.json');
  stAddCat('buzz_series', 'Mais Repercuss\u00e3o do Momento - S\u00e9ries', 'series',
    stTmdbUrl(false, 'series', 'tmdb.top', '', 'mode=buzz&pages=3'),
    ST_CINEMETA + 'series/top.json');
  stAddCat('trash_movies', 'Pol\u00eamicos e Trash - Filmes', 'movie',
    stTmdbUrl(true, 'movie', 'tmdb.top', '', 'mode=trash&start=40&pages=4'),
    ST_CINEMETA + 'movie/top/skip=40.json#rc=mode=trash&pages=1');
  stAddCat('trash_horror', 'Terror Trash, Bizarro e Cult', 'movie',
    stTmdbUrl(true, 'movie', 'tmdb.top', 'Terror', 'mode=trash&start=40&pages=4'),
    ST_CINEMETA + 'movie/top/genre=Horror.json#rc=mode=trash&pages=1');

  // Helper para gerar fileiras ricas por plataforma de streaming
  function stAddStreamingBlock(code, label, scFallback, config) {
    var movFb = scFallback ? (ST_SC_BASE + 'movie/' + scFallback + '.json') : stTmdbUrl(true, 'movie', 'tmdb.top', '', '');
    var serFb = scFallback ? (ST_SC_BASE + 'series/' + scFallback + '.json') : stTmdbUrl(false, 'series', 'tmdb.top', '', '');

    stAddCat(code + '_pop_mov', label + ': ' + (config.popMovTitle || 'Populares Hoje - Filmes'), 'movie',
      stTmdbUrl(true, 'movie', 'streaming.' + code, '', 'mode=default&pages=2'), config.top10MovFb || movFb);
    stAddCat(code + '_pop_ser', label + ': ' + (config.popSerTitle || 'Populares Hoje - S\u00e9ries'), 'series',
      stTmdbUrl(true, 'series', 'streaming.' + code, '', 'mode=default&pages=2'), config.top10SerFb || serFb);

    if (config.topRatedMov) {
      stAddCat(code + '_top_mov', label + ': ' + config.topRatedMov, 'movie',
        stTmdbUrl(true, 'movie', 'streaming.' + code, '', 'mode=top_rated&pages=4'), movFb);
    }
    if (config.topRatedSer) {
      stAddCat(code + '_top_ser', label + ': ' + config.topRatedSer, 'series',
        stTmdbUrl(true, 'series', 'streaming.' + code, '', 'mode=top_rated&pages=4'), serFb);
    }
    if (config.recentMov) {
      stAddCat(code + '_rec_mov', label + ': ' + config.recentMov, 'movie',
        stTmdbUrl(true, 'movie', 'streaming.' + code, '', 'mode=recent&pages=4'), movFb);
    }
    if (config.recentSer) {
      stAddCat(code + '_rec_ser', label + ': ' + config.recentSer, 'series',
        stTmdbUrl(true, 'series', 'streaming.' + code, '', 'mode=recent&pages=4'), serFb);
    }
    if (config.mostViewedMov) {
      stAddCat(code + '_mv_mov', label + ': ' + config.mostViewedMov, 'movie',
        stTmdbUrl(true, 'movie', 'streaming.' + code, '', 'mode=default&start=' + (config.mvStart || 40) + '&pages=2'), movFb);
    }
    if (config.buzzSer) {
      stAddCat(code + '_buzz_ser', label + ': ' + config.buzzSer, 'series',
        stTmdbUrl(true, 'series', 'streaming.' + code, '', 'mode=buzz&pages=3'), serFb);
    }
    if (config.trashMov) {
      stAddCat(code + '_trash_mov', label + ': ' + config.trashMov, 'movie',
        stTmdbUrl(true, 'movie', 'streaming.' + code, '', 'mode=trash&start=20&pages=4'), movFb);
    }
    if (config.classicMov) {
      stAddCat(code + '_cls_mov', label + ': ' + config.classicMov, 'movie',
        stTmdbUrl(true, 'movie', 'streaming.' + code, '', 'mode=classic&pages=4'), movFb);
    }
    if (config.genres) {
      for (var gi = 0; gi < config.genres.length; gi++) {
        var g = config.genres[gi];
        var gType = g.type || 'movie';
        stAddCat(code + '_g_' + g.id, label + ': ' + g.title, gType,
          stTmdbUrl(true, gType, 'streaming.' + code, g.genre, 'mode=default&pages=2'),
          gType === 'series' ? serFb : movFb);
      }
    }
  }

  // 2. Netflix (18 rows)
  stAddStreamingBlock('nfx', 'Netflix', 'nfx', {
    popMovTitle: 'Top 10 e Em Alta - Filmes',
    popSerTitle: 'Top 10 e Em Alta - S\u00e9ries',
    top10MovFb: ST_SC_BASE + 'movie/netflix-top10-global.json#rc=mode=raw&pages=1',
    top10SerFb: ST_SC_BASE + 'series/netflix-top10-global.json#rc=mode=raw&pages=1',
    topRatedMov: 'Melhores Avaliados e Imperd\u00edveis',
    topRatedSer: 'S\u00e9ries Imperd\u00edveis (Nota Alta)',
    recentMov: 'Top do Ano e Novidades - Filmes',
    recentSer: 'Lan\u00e7amentos e Novidades - S\u00e9ries',
    mostViewedMov: 'Mais Visualiza\u00e7\u00f5es e Populares',
    buzzSer: 'Mais Repercuss\u00e3o - S\u00e9ries',
    trashMov: 'Pol\u00eamicos e Trash',
    classicMov: 'Cl\u00e1ssicos Inesquec\u00edveis',
    genres: [
      { id: 'acao', title: 'A\u00e7\u00e3o e Adrenalina', genre: 'A\u00e7\u00e3o', type: 'movie' },
      { id: 'terror', title: 'Terror e Sobrenatural', genre: 'Terror', type: 'movie' },
      { id: 'thriller', title: 'Suspense e Tens\u00e3o', genre: 'Thriller', type: 'movie' },
      { id: 'comedia', title: 'Com\u00e9dias Para Maratonar', genre: 'Com\u00e9dia', type: 'movie' },
      { id: 'scifi', title: 'Fic\u00e7\u00e3o Cient\u00edfica', genre: 'Fic\u00e7\u00e3o cient\u00edfica', type: 'movie' },
      { id: 'drama', title: 'Dramas Envolventes', genre: 'Drama', type: 'movie' },
      { id: 'ser_crime', title: 'S\u00e9ries Policiais e Crime', genre: 'Crime', type: 'series' },
      { id: 'ser_drama', title: 'S\u00e9ries de Drama', genre: 'Drama', type: 'series' }
    ]
  });

  // 3. Prime Video (16 rows)
  stAddStreamingBlock('amp', 'Prime Video', 'amp', {
    popMovTitle: 'Em Alta Agora - Filmes',
    popSerTitle: 'Em Alta Agora - S\u00e9ries',
    topRatedMov: 'Melhores Avaliados e Imperd\u00edveis',
    topRatedSer: 'S\u00e9ries Imperd\u00edveis (Nota Alta)',
    recentMov: 'Top do Ano e Novidades - Filmes',
    recentSer: 'Lan\u00e7amentos e Novidades - S\u00e9ries',
    mostViewedMov: 'Mais Assistidos na Plataforma',
    trashMov: 'Pol\u00eamicos, Trash e Lado B',
    classicMov: 'Cl\u00e1ssicos do Prime Video',
    genres: [
      { id: 'acao', title: 'A\u00e7\u00e3o Explosiva', genre: 'A\u00e7\u00e3o', type: 'movie' },
      { id: 'terror', title: 'Terror e Suspense', genre: 'Terror', type: 'movie' },
      { id: 'comedia', title: 'Com\u00e9dia e Divers\u00e3o', genre: 'Com\u00e9dia', type: 'movie' },
      { id: 'thriller', title: 'Thrillers e Investiga\u00e7\u00e3o', genre: 'Thriller', type: 'movie' },
      { id: 'scifi', title: 'Fic\u00e7\u00e3o Cient\u00edfica', genre: 'Fic\u00e7\u00e3o cient\u00edfica', type: 'movie' },
      { id: 'drama', title: 'Filmes de Drama', genre: 'Drama', type: 'movie' },
      { id: 'ser_drama', title: 'S\u00e9ries de Drama', genre: 'Drama', type: 'series' }
    ]
  });

  // 4. Disney+ (14 rows)
  stAddStreamingBlock('dnp', 'Disney+', 'dnp', {
    popMovTitle: 'Sucessos e Em Alta - Filmes',
    popSerTitle: 'S\u00e9ries em Alta',
    topRatedMov: 'Melhores Avaliados do Disney+',
    topRatedSer: 'S\u00e9ries Imperd\u00edveis',
    recentMov: 'Lan\u00e7amentos e Novidades - Filmes',
    recentSer: 'Novas Temporadas e S\u00e9ries',
    mostViewedMov: 'Mais Assistidos para Toda Casa',
    classicMov: 'Cl\u00e1ssicos e Nostalgia',
    genres: [
      { id: 'anim', title: 'Anima\u00e7\u00f5es Inesquec\u00edveis', genre: 'Anima\u00e7\u00e3o', type: 'movie' },
      { id: 'acao', title: 'A\u00e7\u00e3o e Super-Her\u00f3is', genre: 'A\u00e7\u00e3o', type: 'movie' },
      { id: 'scifi', title: 'Gal\u00e1xias e Fic\u00e7\u00e3o Cient\u00edfica', genre: 'Fic\u00e7\u00e3o cient\u00edfica', type: 'movie' },
      { id: 'fam', title: 'Para Assistir em Fam\u00edlia', genre: 'Fam\u00edlia', type: 'movie' },
      { id: 'ser_anim', title: 'Anima\u00e7\u00f5es em S\u00e9rie', genre: 'Anima\u00e7\u00e3o', type: 'series' },
      { id: 'ser_sci', title: 'S\u00e9ries de Fic\u00e7\u00e3o e Fantasia', genre: 'Sci-Fi & Fantasy', type: 'series' }
    ]
  });

  // 5. Max / HBO (16 rows)
  stAddStreamingBlock('hbm', 'Max', 'hbm', {
    popMovTitle: 'Sucessos de Bilheteria - Filmes',
    popSerTitle: 'S\u00e9ries Originais e Em Alta',
    topRatedMov: 'Melhores Avaliados da Max',
    topRatedSer: 'S\u00e9ries Aclamadas HBO / Max',
    recentMov: 'Estreias Recentes - Filmes',
    recentSer: 'Novidades e S\u00e9ries do Ano',
    mostViewedMov: 'Mais Assistidos na Max',
    trashMov: 'Pol\u00eamicos e Controversos',
    classicMov: 'Cl\u00e1ssicos do Cinema na Max',
    genres: [
      { id: 'acao', title: 'A\u00e7\u00e3o e Aventura', genre: 'A\u00e7\u00e3o', type: 'movie' },
      { id: 'terror', title: 'Terror e Sombrio', genre: 'Terror', type: 'movie' },
      { id: 'scifi', title: 'Fic\u00e7\u00e3o Cient\u00edfica', genre: 'Fic\u00e7\u00e3o cient\u00edfica', type: 'movie' },
      { id: 'drama', title: 'Grandes Dramas', genre: 'Drama', type: 'movie' },
      { id: 'ser_drama', title: 'S\u00e9ries de Drama HBO', genre: 'Drama', type: 'series' },
      { id: 'ser_crime', title: 'S\u00e9ries de Crime e Mist\u00e9rio', genre: 'Crime', type: 'series' },
      { id: 'ser_com', title: 'S\u00e9ries de Com\u00e9dia', genre: 'Com\u00e9dia', type: 'series' }
    ]
  });

  // 6. Apple TV+ (10 rows)
  stAddStreamingBlock('atp', 'Apple TV+', 'atp', {
    popMovTitle: 'Filmes em Alta',
    popSerTitle: 'S\u00e9ries Originais em Alta',
    topRatedMov: 'Melhores Avaliados Apple TV+',
    topRatedSer: 'S\u00e9ries Imperd\u00edveis e Premiadas',
    recentMov: 'Novidades - Filmes',
    recentSer: 'Novidades - S\u00e9ries',
    genres: [
      { id: 'scifi', title: 'Fic\u00e7\u00e3o Cient\u00edfica', genre: 'Fic\u00e7\u00e3o cient\u00edfica', type: 'movie' },
      { id: 'comedia', title: 'Com\u00e9dia e Aventura', genre: 'Com\u00e9dia', type: 'movie' },
      { id: 'ser_drama', title: 'S\u00e9ries de Drama', genre: 'Drama', type: 'series' },
      { id: 'ser_sci', title: 'S\u00e9ries de Fic\u00e7\u00e3o e Mist\u00e9rio', genre: 'Sci-Fi & Fantasy', type: 'series' }
    ]
  });

  // 7. Paramount+ (11 rows)
  stAddStreamingBlock('pmp', 'Paramount+', 'pmp', {
    popMovTitle: 'Populares - Filmes',
    popSerTitle: 'Populares - S\u00e9ries',
    topRatedMov: 'Melhores Avaliados',
    topRatedSer: 'S\u00e9ries Imperd\u00edveis',
    recentMov: 'Lan\u00e7amentos Recentes - Filmes',
    classicMov: 'Cl\u00e1ssicos Inesquec\u00edveis',
    genres: [
      { id: 'acao', title: 'A\u00e7\u00e3o e Franquias', genre: 'A\u00e7\u00e3o', type: 'movie' },
      { id: 'terror', title: 'Terror e Franquias Slasher', genre: 'Terror', type: 'movie' },
      { id: 'comedia', title: 'Com\u00e9dia', genre: 'Com\u00e9dia', type: 'movie' },
      { id: 'drama', title: 'Dramas Marcantes', genre: 'Drama', type: 'movie' },
      { id: 'ser_crime', title: 'S\u00e9ries Policiais', genre: 'Crime', type: 'series' }
    ]
  });

  // 8. Globoplay (9 rows)
  stAddStreamingBlock('gop', 'Globoplay', 'gop', {
    popMovTitle: 'Destaques - Filmes',
    popSerTitle: 'S\u00e9ries e Novelas em Alta',
    topRatedMov: 'Melhores Avaliados',
    recentMov: 'Novidades e Sucessos Recentes',
    genres: [
      { id: 'comedia', title: 'Com\u00e9dia Nacional e Mundial', genre: 'Com\u00e9dia', type: 'movie' },
      { id: 'terror', title: 'Terror e Suspense', genre: 'Terror', type: 'movie' },
      { id: 'drama', title: 'Drama e Emo\u00e7\u00e3o', genre: 'Drama', type: 'movie' },
      { id: 'acao', title: 'A\u00e7\u00e3o', genre: 'A\u00e7\u00e3o', type: 'movie' },
      { id: 'ser_com', title: 'S\u00e9ries de Humor', genre: 'Com\u00e9dia', type: 'series' }
    ]
  });

  // 9. Claro tv+, Hulu / Star & Infantil (8 rows)
  stAddCat('clv_mov', 'Claro tv+: Filmes em Destaque', 'movie',
    stTmdbUrl(true, 'movie', 'streaming.clv', '', 'mode=default&pages=2'), ST_CINEMETA + 'movie/top.json');
  stAddCat('clv_ser', 'Claro tv+: S\u00e9ries em Destaque', 'series',
    stTmdbUrl(true, 'series', 'streaming.clv', '', 'mode=default&pages=2'), ST_CINEMETA + 'series/top.json');
  stAddCat('clv_top', 'Claro tv+: Melhores Avaliados', 'movie',
    stTmdbUrl(true, 'movie', 'streaming.clv', '', 'mode=top_rated&pages=4'), ST_CINEMETA + 'movie/imdbRating.json');
  stAddCat('hlu_mov', 'Hulu & Star: Filmes Populares', 'movie',
    stTmdbUrl(true, 'movie', 'streaming.hlu', '', 'mode=default&pages=2'), ST_SC_BASE + 'movie/hlu.json');
  stAddCat('hlu_ser', 'Hulu & Star: S\u00e9ries Populares', 'series',
    stTmdbUrl(true, 'series', 'streaming.hlu', '', 'mode=default&pages=2'), ST_SC_BASE + 'series/hlu.json');
  stAddCat('hlu_top', 'Hulu & Star: Imperd\u00edveis', 'series',
    stTmdbUrl(true, 'series', 'streaming.hlu', '', 'mode=top_rated&pages=4'), ST_SC_BASE + 'series/hlu.json');
  stAddCat('kids_mov', 'Infantil e Kids: Filmes para Crian\u00e7as', 'movie',
    stTmdbUrl(true, 'movie', 'streaming.nfk', '', 'mode=default&pages=2'), stTmdbUrl(true, 'movie', 'tmdb.top', 'Fam\u00edlia', ''));
  stAddCat('kids_ser', 'Infantil e Kids: Desenhos e S\u00e9ries', 'series',
    stTmdbUrl(true, 'series', 'streaming.nfk', '', 'mode=default&pages=2'), stTmdbUrl(false, 'series', 'tmdb.top', 'Kids', ''));

  // 10. Animes & Crunchyroll (12 rows)
  stAddCat('cru_ser', 'Crunchyroll: Animes em Alta - S\u00e9ries', 'series',
    stTmdbUrl(true, 'series', 'streaming.cru', '', 'mode=default&pages=2'), ST_KITSU + 'kitsu-anime-trending.json#rc=mode=raw&pages=1');
  stAddCat('cru_mov', 'Crunchyroll: Filmes de Anime em Alta', 'movie',
    stTmdbUrl(true, 'movie', 'streaming.cru', '', 'mode=default&pages=2'), stTmdbUrl(false, 'movie', 'tmdb.language', 'Japanese', ''));
  stAddCat('cru_top', 'Crunchyroll: Animes Nota M\u00e1xima', 'series',
    stTmdbUrl(true, 'series', 'streaming.cru', '', 'mode=top_rated&pages=4'), ST_KITSU + 'kitsu-anime-rating.json#rc=mode=raw&pages=2');
  stAddCat('cru_act', 'Crunchyroll: A\u00e7\u00e3o e Aventura', 'series',
    stTmdbUrl(true, 'series', 'streaming.cru', 'Action & Adventure', 'mode=default&pages=2'), ST_KITSU + 'kitsu-anime-popular/genre=Action.json#rc=mode=raw&pages=2');
  stAddCat('cru_com', 'Crunchyroll: Com\u00e9dia e Slice of Life', 'series',
    stTmdbUrl(true, 'series', 'streaming.cru', 'Com\u00e9dia', 'mode=default&pages=2'), ST_KITSU + 'kitsu-anime-popular/genre=Comedy.json#rc=mode=raw&pages=2');
  stAddCat('kitsu_trend', 'Animes em Tend\u00eancia Mundial', 'series',
    ST_KITSU + 'kitsu-anime-trending.json#rc=mode=raw&pages=1', stTmdbUrl(true, 'series', 'streaming.cru', '', ''));
  stAddCat('kitsu_airing', 'Animes: Lan\u00e7amentos em Exibi\u00e7\u00e3o', 'series',
    ST_KITSU + 'kitsu-anime-airing.json#rc=mode=raw&pages=2', stTmdbUrl(true, 'series', 'streaming.cru', '', ''));
  stAddCat('kitsu_rating', 'Animes: Os Mais Bem Avaliados de Todos', 'series',
    ST_KITSU + 'kitsu-anime-rating.json#rc=mode=raw&pages=2', stTmdbUrl(true, 'series', 'streaming.cru', '', 'mode=top_rated'));
  stAddCat('kitsu_act', 'Animes Shonen e Lutas', 'series',
    ST_KITSU + 'kitsu-anime-popular/genre=Action.json#rc=mode=raw&pages=2', stTmdbUrl(true, 'series', 'streaming.cru', 'Action & Adventure', ''));
  stAddCat('kitsu_fan', 'Animes de Fantasia e Isekai', 'series',
    ST_KITSU + 'kitsu-anime-popular/genre=Fantasy.json#rc=mode=raw&pages=2', stTmdbUrl(true, 'series', 'streaming.cru', 'Sci-Fi & Fantasy', ''));
  stAddCat('kitsu_sci', 'Animes de Fic\u00e7\u00e3o Cient\u00edfica e Mecha', 'series',
    ST_KITSU + 'kitsu-anime-popular/genre=Sci-Fi.json#rc=mode=raw&pages=2', stTmdbUrl(true, 'series', 'streaming.cru', 'Sci-Fi & Fantasy', ''));
  stAddCat('kitsu_hor', 'Animes de Terror e Sobrenatural', 'series',
    ST_KITSU + 'kitsu-anime-popular/genre=Horror.json#rc=mode=raw&pages=2', stTmdbUrl(true, 'series', 'streaming.cru', '', ''));

  // 11. Todos os Generos - Filmes + Recortes Tematicos (26 rows)
  var stMovieGenres = [
    { id: 'action', title: 'Filmes de A\u00e7\u00e3o', tmdb: 'A\u00e7\u00e3o', cm: 'Action' },
    { id: 'thriller', title: 'Suspense e Tens\u00e3o', tmdb: 'Thriller', cm: 'Thriller' },
    { id: 'scifi', title: 'Fic\u00e7\u00e3o Cient\u00edfica', tmdb: 'Fic\u00e7\u00e3o cient\u00edfica', cm: 'Sci-Fi' },
    { id: 'adventure', title: 'Aventura', tmdb: 'Aventura', cm: 'Adventure' },
    { id: 'horror', title: 'Terror e Medo', tmdb: 'Terror', cm: 'Horror' },
    { id: 'comedy', title: 'Com\u00e9dia', tmdb: 'Com\u00e9dia', cm: 'Comedy' },
    { id: 'crime', title: 'Crime e M\u00e1fia', tmdb: 'Crime', cm: 'Crime' },
    { id: 'drama', title: 'Drama', tmdb: 'Drama', cm: 'Drama' },
    { id: 'animation', title: 'Anima\u00e7\u00e3o - Filmes', tmdb: 'Anima\u00e7\u00e3o', cm: 'Animation' },
    { id: 'fantasy', title: 'Fantasia e Magia', tmdb: 'Fantasia', cm: 'Fantasy' },
    { id: 'mystery', title: 'Mist\u00e9rio e Enigmas', tmdb: 'Mist\u00e9rio', cm: 'Mystery' },
    { id: 'romance', title: 'Romance e Paix\u00e3o', tmdb: 'Romance', cm: 'Romance' },
    { id: 'family', title: 'Para Assistir em Fam\u00edlia', tmdb: 'Fam\u00edlia', cm: 'Family' },
    { id: 'war', title: 'Guerra e Batalhas \u00c9picas', tmdb: 'Guerra', cm: 'War' },
    { id: 'history', title: 'Baseados em Hist\u00f3ria Real', tmdb: 'Hist\u00f3ria', cm: 'History' },
    { id: 'documentary', title: 'Document\u00e1rios - Filmes', tmdb: 'Document\u00e1rio', cm: 'Documentary' },
    { id: 'western', title: 'Faroeste e Velho Oeste', tmdb: 'Faroeste', cm: 'Western' },
    { id: 'music', title: 'Musicais e M\u00fasica', tmdb: 'M\u00fasica', cm: 'Music' },
    { id: 'tvmovie', title: 'Especiais e Telefilmes', tmdb: 'Cinema TV', cm: 'Drama' }
  ];
  for (var mgi = 0; mgi < stMovieGenres.length; mgi++) {
    var mg = stMovieGenres[mgi];
    stAddCat(mg.id, mg.title, 'movie',
      stTmdbUrl(true, 'movie', 'tmdb.top', mg.tmdb, 'mode=default&pages=2'),
      ST_CINEMETA + 'movie/top/genre=' + encodeURIComponent(mg.cm) + '.json');
  }
  stAddCat('action_top', 'A\u00e7\u00e3o Imperd\u00edvel (Nota Alta)', 'movie',
    stTmdbUrl(true, 'movie', 'tmdb.top', 'A\u00e7\u00e3o', 'mode=top_rated&pages=4'), ST_CINEMETA + 'movie/imdbRating/genre=Action.json');
  stAddCat('scifi_top', 'Fic\u00e7\u00e3o Cient\u00edfica Obra-Prima', 'movie',
    stTmdbUrl(true, 'movie', 'tmdb.top', 'Fic\u00e7\u00e3o cient\u00edfica', 'mode=top_rated&pages=4'), ST_CINEMETA + 'movie/imdbRating/genre=Sci-Fi.json');
  stAddCat('thriller_top', 'Suspense Psicol\u00f3gico (Nota Alta)', 'movie',
    stTmdbUrl(true, 'movie', 'tmdb.top', 'Thriller', 'mode=top_rated&pages=4'), ST_CINEMETA + 'movie/imdbRating/genre=Thriller.json');
  stAddCat('horror_top', 'Terror Aclamado pela Cr\u00edtica', 'movie',
    stTmdbUrl(true, 'movie', 'tmdb.top', 'Terror', 'mode=top_rated&pages=4'), ST_CINEMETA + 'movie/imdbRating/genre=Horror.json');
  stAddCat('drama_classic', 'Cl\u00e1ssicos Inesquec\u00edveis do Drama', 'movie',
    stTmdbUrl(true, 'movie', 'tmdb.top', 'Drama', 'mode=classic&pages=4'), ST_CINEMETA + 'movie/imdbRating/genre=Drama.json');
  stAddCat('comedy_trash', 'Com\u00e9dia Trash, Besteirol e Pol\u00eamicos', 'movie',
    stTmdbUrl(true, 'movie', 'tmdb.top', 'Com\u00e9dia', 'mode=trash&start=40&pages=4'), ST_CINEMETA + 'movie/top/genre=Comedy.json#rc=mode=trash&pages=1');
  stAddCat('scifi_trash', 'Fic\u00e7\u00e3o Cient\u00edfica Bizarra e Trash', 'movie',
    stTmdbUrl(true, 'movie', 'tmdb.top', 'Fic\u00e7\u00e3o cient\u00edfica', 'mode=trash&start=40&pages=4'), ST_CINEMETA + 'movie/top/genre=Sci-Fi.json#rc=mode=trash&pages=1');

  // 12. Todos os Generos - Series (16 rows)
  var stSeriesGenres = [
    { id: 'series_action', title: 'S\u00e9ries de A\u00e7\u00e3o e Aventura', tmdb: 'Action & Adventure', cm: 'Action' },
    { id: 'series_scifi', title: 'S\u00e9ries de Fic\u00e7\u00e3o e Fantasia', tmdb: 'Sci-Fi & Fantasy', cm: 'Sci-Fi' },
    { id: 'series_crime', title: 'S\u00e9ries Policiais e Crime', tmdb: 'Crime', cm: 'Crime' },
    { id: 'series_drama', title: 'S\u00e9ries de Drama', tmdb: 'Drama', cm: 'Drama' },
    { id: 'series_comedy', title: 'S\u00e9ries de Com\u00e9dia', tmdb: 'Com\u00e9dia', cm: 'Comedy' },
    { id: 'series_mystery', title: 'S\u00e9ries de Mist\u00e9rio e Suspense', tmdb: 'Mist\u00e9rio', cm: 'Mystery' },
    { id: 'series_animation', title: 'Animes e Anima\u00e7\u00f5es - S\u00e9ries', tmdb: 'Anima\u00e7\u00e3o', cm: 'Animation' },
    { id: 'series_doc', title: 'S\u00e9ries Documentais', tmdb: 'Document\u00e1rio', cm: 'Documentary' },
    { id: 'series_family', title: 'S\u00e9ries para Toda Fam\u00edlia', tmdb: 'Fam\u00edlia', cm: 'Family' },
    { id: 'series_kids', title: 'S\u00e9ries Infantis e Desenhos', tmdb: 'Kids', cm: 'Animation' },
    { id: 'series_reality', title: 'Reality Shows e Competi\u00e7\u00f5es', tmdb: 'Reality', cm: 'Reality-TV' },
    { id: 'series_war', title: 'S\u00e9ries de Guerra e Pol\u00edtica', tmdb: 'War & Politics', cm: 'War' },
    { id: 'series_western', title: 'S\u00e9ries de Faroeste', tmdb: 'Faroeste', cm: 'Western' },
    { id: 'series_soap', title: 'Novelas e Dramalh\u00f5es', tmdb: 'Soap', cm: 'Drama' }
  ];
  for (var sgi = 0; sgi < stSeriesGenres.length; sgi++) {
    var sg = stSeriesGenres[sgi];
    stAddCat(sg.id, sg.title, 'series',
      stTmdbUrl(false, 'series', 'tmdb.top', sg.tmdb, 'mode=default&pages=2'),
      ST_CINEMETA + 'series/top/genre=' + encodeURIComponent(sg.cm) + '.json');
  }
  stAddCat('series_drama_top', 'S\u00e9ries de Drama Imperd\u00edveis', 'series',
    stTmdbUrl(false, 'series', 'tmdb.top', 'Drama', 'mode=top_rated&pages=4'), ST_CINEMETA + 'series/imdbRating/genre=Drama.json');
  stAddCat('series_crime_top', 'S\u00e9ries Policiais Imperd\u00edveis', 'series',
    stTmdbUrl(false, 'series', 'tmdb.top', 'Crime', 'mode=top_rated&pages=4'), ST_CINEMETA + 'series/imdbRating/genre=Crime.json');

  // 13. Cinema & Series pelo Mundo (17 rows)
  var stLangCatalogs = [
    { id: 'lang_pt_mov', title: 'Cinema Brasileiro e Portugu\u00eas', type: 'movie', lang: 'Portuguese', rc: 'mode=default&pages=2' },
    { id: 'lang_pt_ser', title: 'S\u00e9ries e Novelas Brasileiras', type: 'series', lang: 'Portuguese', rc: 'mode=default&pages=2' },
    { id: 'lang_pt_top', title: 'Cinema Brasileiro: Melhores Avaliados', type: 'movie', lang: 'Portuguese', rc: 'mode=top_rated&pages=4' },
    { id: 'lang_ko_mov', title: 'Cinema Coreano: Sucessos e Thrillers', type: 'movie', lang: 'Korean', rc: 'mode=default&pages=2' },
    { id: 'lang_ko_ser', title: 'Doramas e S\u00e9ries Coreanas (K-Dramas)', type: 'series', lang: 'Korean', rc: 'mode=default&pages=2' },
    { id: 'lang_ja_mov', title: 'Cinema Japon\u00eas e Animes Longa-Metragem', type: 'movie', lang: 'Japanese', rc: 'mode=default&pages=2' },
    { id: 'lang_ja_ser', title: 'S\u00e9ries Japonesas e Tokusatsu', type: 'series', lang: 'Japanese', rc: 'mode=default&pages=2' },
    { id: 'lang_es_mov', title: 'Cinema Espanhol e Latino', type: 'movie', lang: 'Spanish', rc: 'mode=default&pages=2' },
    { id: 'lang_es_ser', title: 'S\u00e9ries Espanholas e Latinas', type: 'series', lang: 'Spanish', rc: 'mode=default&pages=2' },
    { id: 'lang_fr_mov', title: 'Cinema Franc\u00eas', type: 'movie', lang: 'French', rc: 'mode=default&pages=2' },
    { id: 'lang_it_mov', title: 'Cinema Italiano e Cl\u00e1ssicos', type: 'movie', lang: 'Italian', rc: 'mode=default&pages=2' },
    { id: 'lang_de_mov', title: 'Cinema Alem\u00e3o', type: 'movie', lang: 'German', rc: 'mode=default&pages=2' },
    { id: 'lang_zh_mov', title: 'Cinema Chin\u00eas e Artes Marciais', type: 'movie', lang: 'Chinese', rc: 'mode=default&pages=2' },
    { id: 'lang_hi_mov', title: 'Cinema Indiano e Bollywood', type: 'movie', lang: 'Hindi', rc: 'mode=default&pages=2' },
    { id: 'lang_tr_ser', title: 'S\u00e9ries e Novelas Turcas', type: 'series', lang: 'Turkish', rc: 'mode=default&pages=2' },
    { id: 'lang_sv_mov', title: 'Cinema N\u00f3rdico e Suspense Sueco', type: 'movie', lang: 'Swedish', rc: 'mode=default&pages=2' },
    { id: 'lang_th_mov', title: 'Cinema Tailand\u00eas', type: 'movie', lang: 'Thai', rc: 'mode=default&pages=2' }
  ];
  for (var lci = 0; lci < stLangCatalogs.length; lci++) {
    var lc = stLangCatalogs[lci];
    stAddCat(lc.id, lc.title, lc.type,
      stTmdbUrl(false, lc.type, 'tmdb.language', lc.lang, lc.rc),
      ST_CINEMETA + lc.type + '/top.json');
  }

  // 14. Viagem no Tempo - Por Ano 2025..2006 (24 rows)
  for (var yr = 2025; yr >= 2006; yr--) {
    var yrStr = String(yr);
    stAddCat('year_' + yrStr + '_mov', 'Melhores Filmes de ' + yrStr, 'movie',
      stTmdbUrl(true, 'movie', 'tmdb.year', yrStr, 'mode=default&pages=2'),
      ST_CINEMETA + 'movie/year/genre=' + yrStr + '.json#rc=mode=raw&pages=1');
    if (yr >= 2023) {
      stAddCat('year_' + yrStr + '_ser', 'Melhores S\u00e9ries de ' + yrStr, 'series',
        stTmdbUrl(false, 'series', 'tmdb.year', yrStr, 'mode=default&pages=2'),
        ST_CINEMETA + 'series/year/genre=' + yrStr + '.json#rc=mode=raw&pages=1');
    }
  }
  stAddCat('year_2015_ser', 'S\u00e9ries Marcantes de 2015', 'series',
    stTmdbUrl(false, 'series', 'tmdb.year', '2015', 'mode=default&pages=2'),
    ST_CINEMETA + 'series/year/genre=2015.json#rc=mode=raw&pages=1');

  // ==== Infinite Endless Scroll Generator ====
  var stInfiniteStep = 0;
  var stInfiniteRetroYear = 2005;
  var stInfiniteDeepRound = 0;
  var stInfinitePlatforms = [
    { code: 'nfx', name: 'Netflix' },
    { code: 'amp', name: 'Prime Video' },
    { code: 'dnp', name: 'Disney+' },
    { code: 'hbm', name: 'Max' },
    { code: 'pmp', name: 'Paramount+' },
    { code: 'gop', name: 'Globoplay' },
    { code: 'atp', name: 'Apple TV+' },
    { code: 'cru', name: 'Crunchyroll' }
  ];
  var stInfiniteGenres = [
    { title: 'A\u00e7\u00e3o', genre: 'A\u00e7\u00e3o', type: 'movie' },
    { title: 'Terror', genre: 'Terror', type: 'movie' },
    { title: 'Com\u00e9dia', genre: 'Com\u00e9dia', type: 'movie' },
    { title: 'Suspense', genre: 'Thriller', type: 'movie' },
    { title: 'Fic\u00e7\u00e3o Cient\u00edfica', genre: 'Fic\u00e7\u00e3o cient\u00edfica', type: 'movie' },
    { title: 'Drama', genre: 'Drama', type: 'movie' },
    { title: 'Crime', genre: 'Crime', type: 'movie' },
    { title: 'Anima\u00e7\u00e3o', genre: 'Anima\u00e7\u00e3o', type: 'movie' },
    { title: 'Romance', genre: 'Romance', type: 'movie' },
    { title: 'Aventura', genre: 'Aventura', type: 'movie' },
    { title: 'Fantasia', genre: 'Fantasia', type: 'movie' },
    { title: 'Mist\u00e9rio', genre: 'Mist\u00e9rio', type: 'movie' }
  ];

  function stAppendInfiniteBatch() {
    var targetAdded = 16;
    var added = 0;
    while (added < targetAdded) {
      var step = stInfiniteStep++;
      if (stInfiniteRetroYear >= 1970 && (step % 3 === 1)) {
        var rYr = stInfiniteRetroYear;
        var yrTxt = String(rYr);
        stAddCat('inf_retro_' + yrTxt + '_mov', 'Cl\u00e1ssicos e Sucessos de ' + yrTxt + ' - Filmes', 'movie',
          ST_CINEMETA + 'movie/year/genre=' + yrTxt + '.json#rc=mode=raw&pages=1', '');
        added++;
        if (rYr >= 1985 && added < targetAdded) {
          stAddCat('inf_retro_' + yrTxt + '_ser', 'S\u00e9ries de ' + yrTxt, 'series',
            ST_CINEMETA + 'series/year/genre=' + yrTxt + '.json#rc=mode=raw&pages=1', '');
          added++;
        }
        stInfiniteRetroYear--;
      } else if (step % 3 === 0) {
        var pIdx = stInfiniteDeepRound % stInfinitePlatforms.length;
        var plat = stInfinitePlatforms[pIdx];
        var pRound = Math.floor(stInfiniteDeepRound / stInfinitePlatforms.length);
        var pSkip = 60 + pRound * 40;
        var pType = (pRound % 2 === 0) ? 'movie' : 'series';
        var pTypeLbl = pType === 'series' ? 'S\u00e9ries' : 'Filmes';
        var colNum = pRound + 2;
        stAddCat('inf_plat_' + plat.code + '_' + step,
          plat.name + ': Mais Op\u00e7\u00f5es Vol. ' + colNum + ' - ' + pTypeLbl,
          pType,
          stTmdbUrl(true, pType, 'streaming.' + plat.code, '', 'mode=default&start=' + pSkip + '&pages=2'),
          '');
        stInfiniteDeepRound++;
        added++;
      } else {
        var gIdx = step % stInfiniteGenres.length;
        var gObj = stInfiniteGenres[gIdx];
        var gRound = Math.floor(step / stInfiniteGenres.length) + 1;
        var gSkip = 40 + gRound * 40;
        stAddCat('inf_genre_' + gIdx + '_' + step,
          'Mais de ' + gObj.title + ' (Cole\u00e7\u00e3o ' + (gRound + 1) + ')',
          gObj.type,
          stTmdbUrl(true, gObj.type, 'tmdb.top', gObj.genre, 'mode=default&start=' + gSkip + '&pages=2'),
          ST_CINEMETA + 'movie/top/skip=' + gSkip + '.json');
        added++;
      }
    }
  }

  var stCatalogData = {};
  var stCatalogFetched = {};
  var stMountedCount = 0;
  var stWindowTimer = 0;
  var stEnsureTimer = 0;
  var stPendingEnsureIdx = 0;
  var stRenderQueue = [];
  var stRenderDrainTimer = 0;
  var stPendingDownSec = null;
  var stPendingDownAt = 0;
  var stActiveRowSec = null;
  var stUserHasNavigated = false;
  var stSearchQuery = '';
  var stPrevFocusEl = null;
  var stLastBoardCard = null;
  var stResolveSeq = 0;
  var stModalClosedAt = 0;
  var stSettings = null;
  var stActionFeedback = {};
  var stTvNavPending = false;

  function stEnsureTrackGeom(track, inner, firstCard) {
    if (!track) return;
    if (track.__rcGeomEpoch === stGeomEpoch && track.__rcCardStep > 0 && track.__rcViewW > 0) {
      return;
    }
    var fc = firstCard || (inner ? inner.firstElementChild : null);
    if (!fc || !fc.classList || !fc.classList.contains('rc-st-card')) return;
    var cardW = fc.offsetWidth || 232;
    var sc = fc.nextElementSibling;
    var stepW = (sc && sc.classList && sc.classList.contains('rc-st-card')) ? (sc.offsetLeft - fc.offsetLeft) : (cardW + 24);
    if (!(stepW > 0)) stepW = cardW + 24;
    var viewW = Math.max(120, track.clientWidth - 18);
    track.__rcCardW = cardW;
    track.__rcCardStep = stepW;
    track.__rcViewW = viewW;
    track.__rcGeomEpoch = stGeomEpoch;
  }

  function stHydrateRowRange(track, fromIdx, toIdx, pruneOutside) {
    if (!track) return;
    var inner = track.firstElementChild;
    if (!inner || !inner.classList || !inner.classList.contains('rc-st-row-inner')) return;
    var cards = inner.children;
    if (!cards || cards.length === 0) return;
    var a = Math.max(0, fromIdx);
    var b = Math.min(cards.length - 1, toIdx);
    for (var i = a; i <= b; i++) {
      var img = cards[i].querySelector('img.rc-st-poster');
      if (img && !img.getAttribute('src')) {
        var realSrc = img.getAttribute('data-rc-src');
        if (realSrc) {
          img.style.display = '';
          img.src = realSrc;
        }
      }
    }
    if (pruneOutside && cards.length > 14) {
      var keepFrom = Math.max(0, fromIdx - 4);
      var keepTo = Math.min(cards.length - 1, toIdx + 3);
      for (var j = 0; j < cards.length; j++) {
        if (j >= keepFrom && j <= keepTo) continue;
        var pImg = cards[j].querySelector('img.rc-st-poster');
        if (pImg) {
          var curSrc = pImg.getAttribute('src');
          if (curSrc) {
            if (!pImg.getAttribute('data-rc-src')) {
              pImg.setAttribute('data-rc-src', curSrc);
            }
            pImg.removeAttribute('src');
          }
        }
      }
    }
  }

  function stHydrateSection(sec) {
    if (!sec || !sec.__rcParked) return;
    sec.__rcParked = false;
    var trk = (sec.lastElementChild && sec.lastElementChild.classList && sec.lastElementChild.classList.contains('rc-st-row-track'))
      ? sec.lastElementChild
      : sec.querySelector('.rc-st-row-track');
    if (!trk) return;
    var scrollX = trk.__rcScrollX || 0;
    var stepW = trk.__rcCardStep || 256;
    var startIdx = Math.max(0, Math.floor(scrollX / stepW) - 1);
    stHydrateRowRange(trk, startIdx, startIdx + 9);
  }

  function stDehydrateSection(sec) {
    if (!sec || sec.__rcParked) return;
    sec.__rcParked = true;
    var imgs = sec.getElementsByClassName('rc-st-poster');
    for (var i = 0; i < imgs.length; i++) {
      var img = imgs[i];
      var s = img.getAttribute('src');
      if (s && !img.getAttribute('data-rc-src')) {
        img.setAttribute('data-rc-src', s);
      }
      if (s) {
        img.removeAttribute('src');
      }
    }
    var trk = (sec.lastElementChild && sec.lastElementChild.classList && sec.lastElementChild.classList.contains('rc-st-row-track'))
      ? sec.lastElementChild
      : (sec.querySelector ? sec.querySelector('.rc-st-row-track') : null);
    var innerEl = trk ? trk.firstElementChild : null;
    if (trk && !trk.__rcScrollX && innerEl && innerEl.classList && innerEl.classList.contains('rc-st-row-inner')) {
      innerEl.style.transform = '';
    }
  }

  function stVirtualizeSection(sec, idx) {
    if (!sec || sec === stActiveRowSec) return;
    if (currentEl && sec.contains(currentEl)) return;
    var trk = (sec.lastElementChild && sec.lastElementChild.classList && sec.lastElementChild.classList.contains('rc-st-row-track'))
      ? sec.lastElementChild
      : (sec.querySelector ? sec.querySelector('.rc-st-row-track') : null);
    if (!trk || !trk.__rcRendered) return;
    var innerEl = trk.firstElementChild;
    if (!innerEl || !innerEl.classList || !innerEl.classList.contains('rc-st-row-inner')) return;
    if (!sec.style.minHeight && sec.offsetHeight > 100) {
      sec.style.minHeight = sec.offsetHeight + 'px';
    }
    var imgs = sec.getElementsByClassName('rc-st-poster');
    for (var i = 0; i < imgs.length; i++) {
      imgs[i].removeAttribute('src');
    }
    innerEl.innerHTML = '';
    innerEl.style.transform = '';
    trk.__rcScrollX = 0;
    trk.__rcLastFocusCard = null;
    trk.__rcRendered = false;
    sec.__rcParked = true;
    if (typeof idx === 'number' && idx >= 0 && idx < ST_CATALOGS.length && ST_CATALOGS[idx]) {
      var catId = ST_CATALOGS[idx].id;
      if (catId) {
        delete stCatalogData[catId];
        delete stCatalogFetched[catId];
      }
    }
  }

  function stScheduleWindowMaintenance(centerIdx) {
    if (stWindowTimer) {
      clearTimeout(stWindowTimer);
      stWindowTimer = 0;
    }
    stWindowTimer = setTimeout(function() {
      stWindowTimer = 0;
      var main = document.getElementById('rc-st-main');
      if (!main) return;
      var secs = main.getElementsByClassName('rc-st-section');
      var cIdx = Math.max(0, centerIdx || 0);
      for (var i = 0; i < secs.length; i++) {
        var sec = secs[i];
        if (sec.id === 'rc-st-cw-sec') continue;
        var idx = sec.__rcCatIdx;
        if (typeof idx !== 'number' || idx < 0) continue;
        var dist = Math.abs(idx - cIdx);
        if (idx >= cIdx - 5 && idx <= cIdx + 8) {
          if (sec.__rcParked) stHydrateSection(sec);
        } else if (dist > 18) {
          stVirtualizeSection(sec, idx);
        } else if (idx < cIdx - 6 || idx > cIdx + 9) {
          if (!sec.__rcParked) stDehydrateSection(sec);
        }
      }
    }, 180);
  }

  window.__rcStremioTrimMemory = function() {
    var main = document.getElementById('rc-st-main');
    if (!main) return;
    var activeIdx = (stActiveRowSec && typeof stActiveRowSec.__rcCatIdx === 'number') ? stActiveRowSec.__rcCatIdx : 0;
    var secs = main.getElementsByClassName('rc-st-section');
    for (var i = 0; i < secs.length; i++) {
      var sec = secs[i];
      if (sec.id === 'rc-st-cw-sec') continue;
      var idx = sec.__rcCatIdx;
      if (typeof idx !== 'number' || idx < 0) continue;
      var dist = Math.abs(idx - activeIdx);
      if (dist > 6) {
        stVirtualizeSection(sec, idx);
      } else if (dist > 1) {
        if (!sec.__rcParked) stDehydrateSection(sec);
      }
    }
    candCache = null;
  };

  function stMountRowsUpTo(targetCount) {
    var main = document.getElementById('rc-st-main');
    if (!main) return;
    while (ST_CATALOGS.length < targetCount) {
      stAppendInfiniteBatch();
    }
    var limit = Math.min(targetCount, ST_CATALOGS.length);
    if (stMountedCount >= limit) return;

    var skelHtml = '';
    for (var s = 0; s < 6; s++) skelHtml += '<div class="rc-st-skeleton"></div>';
    var frag = document.createDocumentFragment();
    for (var i = stMountedCount; i < limit; i++) {
      var cat = ST_CATALOGS[i];
      var sec = document.createElement('div');
      sec.className = 'rc-st-section';
      sec.__rcCatIdx = i;
      sec.setAttribute('data-rc-cat-idx', String(i));
      sec.innerHTML =
        '<div class="rc-st-sec-title">' + stEscapeHtml(cat.title) + '</div>' +
        '<div id="rc-st-track-' + cat.id + '" class="rc-st-row-track"><div class="rc-st-row-inner">' + skelHtml + '</div></div>';
      frag.appendChild(sec);
    }
    var footer = document.getElementById('rc-st-footer-loader');
    if (footer && footer.parentNode === main) {
      main.insertBefore(frag, footer);
    } else {
      main.appendChild(frag);
    }
    stMountedCount = limit;
  }

  function stRequestCatalogIndex(idx) {
    if (idx < 0 || idx >= ST_CATALOGS.length) return;
    var c = ST_CATALOGS[idx];
    if (!c) return;
    if (stCatalogData[c.id]) {
      var existingTrack = document.getElementById('rc-st-track-' + c.id);
      if (existingTrack && !existingTrack.__rcRendered) {
        stRenderCatalogRow(c.id, stCatalogData[c.id]);
      }
      return;
    }
    if (stCatalogFetched[c.id]) return;
    stCatalogFetched[c.id] = true;
    if (window.AndroidCompat && window.AndroidCompat.fetchStremioCatalog) {
      window.AndroidCompat.fetchStremioCatalog(c.id, c.primary, c.fallback);
    }
  }

  function stScheduleEnsureRows(nearCatIdx) {
    stPendingEnsureIdx = Math.max(0, nearCatIdx || 0);
    if (stEnsureTimer) {
      clearTimeout(stEnsureTimer);
    }
    stEnsureTimer = setTimeout(function() {
      stEnsureTimer = 0;
      if (window.__rcStremioEnsureRows) {
        window.__rcStremioEnsureRows(stPendingEnsureIdx);
      }
    }, 55);
  }

  window.__rcStremioEnsureRows = function(nearCatIdx) {
    var idx = Math.max(0, nearCatIdx || 0);
    stMountRowsUpTo(idx + 8);
    var base = Math.max(0, idx - 3);
    for (var k = base; k < idx + 6 && k < ST_CATALOGS.length; k++) {
      stRequestCatalogIndex(k);
    }
    stScheduleWindowMaintenance(idx);
  };

  function stLoadSettings() {
    var defs = {
      uiScale: 'md',
      fontScale: 'md',
      showImdb: false,
      defaultHome: 'stremio',
      autoPlaySingle: true
    };
    function isValidScale(v) {
      return v === 'sm' || v === 'md' || v === 'lg' || v === 'xl';
    }
    try {
      var raw = localStorage.getItem('rc_st_settings_v2');
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object') {
          if (isValidScale(parsed.uiScale)) defs.uiScale = parsed.uiScale;
          if (isValidScale(parsed.fontScale)) defs.fontScale = parsed.fontScale;
          if (typeof parsed.showImdb === 'boolean') defs.showImdb = parsed.showImdb;
          if (parsed.defaultHome) defs.defaultHome = parsed.defaultHome;
          if (typeof parsed.autoPlaySingle === 'boolean') defs.autoPlaySingle = parsed.autoPlaySingle;
        }
      } else {
        var legacyRaw = localStorage.getItem('rc_st_settings_v1');
        if (legacyRaw) {
          var legacy = JSON.parse(legacyRaw);
          if (legacy && typeof legacy === 'object') {
            if (typeof legacy.showImdb === 'boolean') defs.showImdb = legacy.showImdb;
            if (legacy.defaultHome) defs.defaultHome = legacy.defaultHome;
            if (typeof legacy.autoPlaySingle === 'boolean') defs.autoPlaySingle = legacy.autoPlaySingle;
          }
        }
        try {
          localStorage.setItem('rc_st_settings_v2', JSON.stringify(defs));
        } catch (eSave) {}
      }
    } catch (e) {}
    stSettings = defs;
    return defs;
  }

  function stSaveSettings() {
    if (!stSettings) return;
    try {
      localStorage.setItem('rc_st_settings_v2', JSON.stringify(stSettings));
    } catch (e) {}
  }

  function stApplySettings() {
    if (!stSettings) stLoadSettings();
    var docEl = document.documentElement;
    if (!docEl) return;
    docEl.classList.remove('rc-scale-sm', 'rc-scale-md', 'rc-scale-lg', 'rc-scale-xl');
    docEl.classList.remove('rc-font-sm', 'rc-font-md', 'rc-font-lg', 'rc-font-xl');
    docEl.classList.add('rc-scale-' + (stSettings.uiScale || 'md'));
    docEl.classList.add('rc-font-' + (stSettings.fontScale || 'md'));
    if (stSettings.showImdb) {
      docEl.classList.add('rc-show-imdb');
    } else {
      docEl.classList.remove('rc-show-imdb');
    }
    candCache = null;
    stGeomEpoch++;
  }

  function stClassicForced() {
    if (location.protocol === 'file:') return false;
    try {
      var sess = sessionStorage.getItem('rc_classic_home');
      if (sess === '1') return true;
      if (sess === '0') return false;
    } catch (e) {}
    if (!stSettings) stLoadSettings();
    return stSettings.defaultHome === 'classic';
  }

  function rcOrigin() { return (location.protocol === 'file:' && window.__rcTizenOrigin) ? window.__rcTizenOrigin : (location.origin || ''); }
  function stIsHomePage() {
    try {
      if (document.getElementById('rcPlayer') || document.querySelector('iframe[name="Player"]')) return false;
      var path = (location.pathname || '/').toLowerCase();
      var search = (location.search || '').toLowerCase();
      if (path !== '/' && path !== '/index.php' && path !== '/index.html' && path.slice(-11) !== '/index.html') return false;
      if (search.indexOf('keywords=') !== -1 || search.indexOf('cat=') !== -1 || search.indexOf('vid=') !== -1) return false;
      return true;
    } catch (e) { return false; }
  }

  function stEscapeHtml(s) {
    return String(s || '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function stNormalizeText(str) {
    var s = String(str || '').toLowerCase();
    var from = '\u00e0\u00e1\u00e2\u00e3\u00e4\u00e7\u00e8\u00e9\u00ea\u00eb\u00ec\u00ed\u00ee\u00ef\u00f1\u00f2\u00f3\u00f4\u00f5\u00f6\u00f9\u00fa\u00fb\u00fc\u00fd\u00ff';
    var to = 'aaaaaceeeeiiiinooooouuuuyy';
    var out = '';
    for (var i = 0; i < s.length; i++) {
      var ch = s.charAt(i);
      var idx = from.indexOf(ch);
      out += (idx >= 0) ? to.charAt(idx) : ch;
    }
    return out
      .replace(/\b(dublado|legendado|nacional|dual|audio|4k|hd|full\s*hd|completo|online|assistir|gratis|1080p|720p|480p|2160p|iptv|web[\s\-]*dl|hdcam|cam|leg|dub)\b/g, ' ')
      .replace(/\(?\b(19\d\d|20\d\d)\b\)?/g, ' ')
      .replace(/[^a-z0-9]+/g, ' ')
      .replace(/\s+/g, ' ')
      .trim();
  }

  function stFormatDurationSec(sec) {
    sec = Math.max(0, Math.floor(sec || 0));
    var h = Math.floor(sec / 3600);
    var m = Math.floor((sec % 3600) / 60);
    var s = sec % 60;
    var mm = (m < 10 ? '0' : '') + m;
    var ss = (s < 10 ? '0' : '') + s;
    return h > 0 ? (h + ':' + mm + ':' + ss) : (mm + ':' + ss);
  }

  function stRebaseWatchUrl(rawUrl) {
    if (!rawUrl) return '';
    try {
      var m = String(rawUrl).match(/^https?:\/\/[^\/]+(\/.*)$/i);
      if (m && m[1]) {
        return rcOrigin() + m[1];
      }
    } catch (e) {}
    return rawUrl;
  }

  function stFindTvChannelUrl() {
    var selectors = ['#myNavmenu a[href]', 'header a[href]', 'a[href]'];
    var bestPathMatch = '';
    var bestTextMatch = '';
    for (var si = 0; si < selectors.length; si++) {
      var links = document.querySelectorAll(selectors[si]);
      for (var li = 0; li < links.length; li++) {
        var a = links[li];
        if (!a || (a.closest && a.closest('#rc-stremio-home, #rc-st-search-modal, #rc-st-picker-modal, #rc-st-settings-modal'))) {
          continue;
        }
        var rawHref = (a.getAttribute('href') || '').trim();
        var lowRaw = rawHref.toLowerCase();
        if (!rawHref || rawHref === '#' || lowRaw.indexOf('javascript:') === 0 || lowRaw.indexOf('mailto:') === 0) {
          continue;
        }
        if (lowRaw.indexOf('t.me/') !== -1 || lowRaw.indexOf('/iptv') !== -1 ||
            lowRaw.indexOf('redisex') !== -1 || lowRaw.indexOf('redesex') !== -1) {
          continue;
        }
        var u;
        try {
          u = new URL(rawHref, rcOrigin());
        } catch (eU) {
          continue;
        }
        if (u.protocol !== 'http:' && u.protocol !== 'https:') continue;
        var pathLow = (u.pathname || '/').toLowerCase();
        var normPath = pathLow.length > 1 ? pathLow.replace(/\/+$/, '') : pathLow;
        if (!normPath || normPath === '/' || normPath === '/index.html' || normPath === '/index.php') {
          continue;
        }
        if (normPath.indexOf('sex') !== -1) continue;

        if (normPath === '/canais-de-tv' || normPath === '/canais-de-tv.html' || normPath === '/canais-de-tv.php' ||
            normPath === '/tv-ao-vivo' || normPath === '/tv-ao-vivo.html' || normPath === '/tv-ao-vivo.php' ||
            normPath === '/canais' || normPath === '/canais.html' ||
            normPath === '/canais-ao-vivo' || normPath === '/tv-online' ||
            normPath.indexOf('/browse-canais') === 0 || normPath.indexOf('/browse-tv') === 0 ||
            (pathLow.indexOf('/canais/') === 0 && !/_[0-9a-f]{6,16}\.html?$/i.test(normPath))) {
          return u.href;
        }

        if (!bestPathMatch && (normPath.indexOf('canais') !== -1 || normPath.indexOf('tv-ao-vivo') !== -1 || normPath.indexOf('tv-online') !== -1)) {
          bestPathMatch = u.href;
        }

        if (!bestTextMatch && si <= 1) {
          var txt = ((a.textContent || '') + ' ' + (a.getAttribute('title') || '')).toLowerCase().replace(/\s+/g, ' ').trim();
          if (txt && (txt.indexOf('canais') !== -1 || txt.indexOf('tv ao vivo') !== -1 || txt.indexOf('ao vivo') !== -1 || txt.indexOf('tv online') !== -1)) {
            bestTextMatch = u.href;
          }
        }
      }
    }
    return bestPathMatch || bestTextMatch || (rcOrigin() + '/canais-de-tv/');
  }

  function stCreateCardEl(item, isResume, eagerImg) {
    var card = document.createElement('div');
    card.className = 'rc-st-card';
    if (isResume) {
      card.setAttribute('data-rc-st-action', 'resume-watch');
      card.setAttribute('data-st-url', item.url || '');
      card.setAttribute('data-st-title', item.title || '');
      card.setAttribute('data-st-poster', item.poster || '');
    } else {
      card.setAttribute('data-rc-st-action', 'open-catalog-item');
      card.setAttribute('data-st-id', item.id || '');
      card.setAttribute('data-st-title', item.name || '');
      card.setAttribute('data-st-type', item.type || 'movie');
      card.setAttribute('data-st-poster', item.poster || '');
      card.setAttribute('data-st-bg', item.background || '');
      card.setAttribute('data-st-year', item.releaseInfo || '');
    }

    var wrap = document.createElement('div');
    wrap.className = 'rc-st-poster-wrap';

    var displayTitle = isResume ? (item.title || 'Continuar') : (item.name || '');
    var posterUrl = item.poster || '';

    var fallback = document.createElement('div');
    fallback.className = 'rc-st-poster-fallback';
    fallback.textContent = displayTitle;
    wrap.appendChild(fallback);

    if (posterUrl) {
      var img = document.createElement('img');
      img.className = 'rc-st-poster';
      img.decoding = 'auto';
      // eager on Tizen
      img.setAttribute('data-rc-src', posterUrl);
      if (eagerImg !== false) {
        img.src = posterUrl;
      }
      img.onerror = function() {
        if (!this.getAttribute('src')) return;
        this.style.display = 'none';
      };
      wrap.appendChild(img);
    }

    if (isResume) {
      var pct = Math.max(2, Math.min(99, parseInt(item.progressPct || 0, 10) || 0));
      var progBg = document.createElement('div');
      progBg.className = 'rc-st-prog-bg';
      var progFill = document.createElement('div');
      progFill.className = 'rc-st-prog-fill';
      progFill.style.width = pct + '%';
      progBg.appendChild(progFill);
      wrap.appendChild(progBg);
    } else if (item.imdbRating) {
      var imdbTag = document.createElement('div');
      imdbTag.className = 'rc-st-imdb-tag';
      imdbTag.textContent = 'IMDb ' + item.imdbRating;
      wrap.appendChild(imdbTag);
    }

    card.appendChild(wrap);

    var titleDiv = document.createElement('div');
    titleDiv.className = 'rc-st-card-title';
    titleDiv.textContent = displayTitle;
    card.appendChild(titleDiv);
    return card;
  }

  function stEnsureTrackInner(track) {
    var inner = track.firstElementChild;
    if (!inner || !inner.classList || !inner.classList.contains('rc-st-row-inner')) {
      track.innerHTML = '';
      inner = document.createElement('div');
      inner.className = 'rc-st-row-inner';
      track.appendChild(inner);
    }
    return inner;
  }

  function stRenderContinueWatching() {
    var sec = document.getElementById('rc-st-cw-sec');
    var track = document.getElementById('rc-st-cw-track');
    if (!sec || !track) return;
    var raw = '[]';
    try {
      if (window.AndroidCompat && window.AndroidCompat.getWatchHistoryJson) {
        raw = window.AndroidCompat.getWatchHistoryJson() || '[]';
      }
    } catch (e) {}
    var arr = [];
    try { arr = JSON.parse(raw); } catch (e2) { arr = []; }
    var hadCurFocus = !!(currentEl && track.contains(currentEl));
    var curFocusIdx = (hadCurFocus && typeof currentEl.__rcIdx === 'number') ? currentEl.__rcIdx : 0;
    var hadLastBoard = !!(stLastBoardCard && track.contains(stLastBoardCard));
    var lastBoardIdx = (hadLastBoard && typeof stLastBoardCard.__rcIdx === 'number') ? stLastBoardCard.__rcIdx : 0;
    var hadPrevFocus = !!(stPrevFocusEl && track.contains(stPrevFocusEl));
    var prevFocusIdx = (hadPrevFocus && typeof stPrevFocusEl.__rcIdx === 'number') ? stPrevFocusEl.__rcIdx : 0;
    var inner = stEnsureTrackInner(track);
    if (!Array.isArray(arr) || arr.length === 0) {
      sec.style.display = 'none';
      inner.innerHTML = '';
      track.__rcScrollX = 0;
      track.__rcLastFocusCard = null;
      track.__rcGeomEpoch = 0;
      track.__rcCardCount = 0;
      inner.style.transform = '';
      if (hadLastBoard) stLastBoardCard = null;
      if (hadPrevFocus) stPrevFocusEl = null;
      candCache = null;
      if (hadCurFocus && !isStremioModalOpen()) {
        focusInitial();
      }
      return;
    }
    var frag = document.createDocumentFragment();
    for (var i = 0; i < arr.length; i++) {
      var cwCard = stCreateCardEl(arr[i], true, i < 7);
      cwCard.__rcIdx = i;
      frag.appendChild(cwCard);
    }
    inner.innerHTML = '';
    inner.appendChild(frag);
    track.__rcScrollX = 0;
    track.__rcLastFocusCard = null;
    track.__rcGeomEpoch = 0;
    track.__rcCardCount = arr.length;
    inner.style.transform = '';
    sec.style.display = 'block';
    candCache = null;
    if (hadCurFocus || hadLastBoard || hadPrevFocus) {
      var newCards = inner.children;
      if (newCards && newCards.length > 0) {
        if (hadCurFocus) {
          var restoredCur = newCards[Math.max(0, Math.min(newCards.length - 1, curFocusIdx))];
          if (restoredCur) {
            currentEl = restoredCur;
            restoredCur.setAttribute('data-rc-focus', '1');
            stLastBoardCard = restoredCur;
            track.__rcLastFocusCard = restoredCur;
            if (window.__rcStremioOnCardFocus) {
              window.__rcStremioOnCardFocus(restoredCur, '');
            }
          }
        } else if (hadLastBoard) {
          var restoredLast = newCards[Math.max(0, Math.min(newCards.length - 1, lastBoardIdx))];
          if (restoredLast) {
            stLastBoardCard = restoredLast;
            track.__rcLastFocusCard = restoredLast;
          }
        }
        if (hadPrevFocus) {
          var restoredPrev = newCards[Math.max(0, Math.min(newCards.length - 1, prevFocusIdx))];
          stPrevFocusEl = restoredPrev || null;
        }
      }
    }
  }

  function stRenderCatalogRow(rowId, metas) {
    var track = document.getElementById('rc-st-track-' + rowId);
    if (!track) return;
    var sec = track.closest('.rc-st-section');
    var hadCurFocus = !!(currentEl && track.contains(currentEl));
    var curFocusIdx = (hadCurFocus && typeof currentEl.__rcIdx === 'number') ? currentEl.__rcIdx : 0;
    var hadLastBoard = !!(stLastBoardCard && track.contains(stLastBoardCard));
    var lastBoardIdx = (hadLastBoard && typeof stLastBoardCard.__rcIdx === 'number') ? stLastBoardCard.__rcIdx : 0;
    var hadPrevFocus = !!(stPrevFocusEl && track.contains(stPrevFocusEl));
    var prevFocusIdx = (hadPrevFocus && typeof stPrevFocusEl.__rcIdx === 'number') ? stPrevFocusEl.__rcIdx : 0;
    var inner = stEnsureTrackInner(track);
    if (!Array.isArray(metas) || metas.length === 0) {
      track.__rcRendered = true;
      if (hadPrevFocus) stPrevFocusEl = null;
      if (hadLastBoard) stLastBoardCard = null;
      window.__rcEmptyRowStreak = (window.__rcEmptyRowStreak || 0) + 1;
      if (sec) {
        sec.style.display = 'none';
        if (window.__rcEmptyRowStreak <= 8 && typeof sec.__rcCatIdx === 'number' && sec.__rcCatIdx >= 0 && window.__rcStremioEnsureRows) {
          window.__rcStremioEnsureRows(sec.__rcCatIdx + 4);
        }
      }
      candCache = null;
      if (hadCurFocus && !isStremioModalOpen()) {
        focusInitial();
      }
      return;
    }
    window.__rcEmptyRowStreak = 0;
    var frag = document.createDocumentFragment();
    for (var i = 0; i < metas.length; i++) {
      var cardEl = stCreateCardEl(metas[i], false, i < 7);
      cardEl.__rcIdx = i;
      frag.appendChild(cardEl);
    }
    inner.innerHTML = '';
    inner.appendChild(frag);
    track.__rcScrollX = 0;
    track.__rcLastFocusCard = null;
    track.__rcGeomEpoch = 0;
    track.__rcCardCount = metas.length;
    track.__rcRendered = true;
    inner.style.transform = '';
    if (sec) {
      sec.__rcParked = false;
      sec.style.display = 'block';
    }
    candCache = null;

    if (hadCurFocus || hadLastBoard || hadPrevFocus) {
      var newCards = inner.children;
      if (newCards && newCards.length > 0) {
        if (hadCurFocus) {
          var restoredCur = newCards[Math.max(0, Math.min(newCards.length - 1, curFocusIdx))];
          if (restoredCur) {
            currentEl = restoredCur;
            restoredCur.setAttribute('data-rc-focus', '1');
            stLastBoardCard = restoredCur;
            track.__rcLastFocusCard = restoredCur;
            if (window.__rcStremioOnCardFocus) {
              window.__rcStremioOnCardFocus(restoredCur, '');
            }
          }
        } else if (hadLastBoard) {
          var restoredLast = newCards[Math.max(0, Math.min(newCards.length - 1, lastBoardIdx))];
          if (restoredLast) {
            stLastBoardCard = restoredLast;
            track.__rcLastFocusCard = restoredLast;
          }
        }
        if (hadPrevFocus) {
          var restoredPrev = newCards[Math.max(0, Math.min(newCards.length - 1, prevFocusIdx))];
          stPrevFocusEl = restoredPrev || null;
        }
      }
    }

    if (stPendingDownSec && (Date.now() - stPendingDownAt) < 2500
        && currentEl && currentEl.closest && currentEl.closest('.rc-st-section') === stPendingDownSec) {
      var probe = stPendingDownSec.nextElementSibling;
      while (probe) {
        if (probe.classList && probe.classList.contains('rc-st-section') && probe.style.display !== 'none') {
          var pCards = probe.getElementsByClassName('rc-st-card');
          if (pCards.length > 0) {
            if (probe === sec) {
              stPendingDownSec = null;
              setFocus(pCards[0], 'down');
              if (typeof sec.__rcCatIdx === 'number' && window.__rcStremioEnsureRows) {
                window.__rcStremioEnsureRows(sec.__rcCatIdx + 1);
              }
            }
            break;
          }
        }
        probe = probe.nextElementSibling;
      }
    }

    if (!stUserHasNavigated && document.documentElement.classList.contains('rc-stremio-active')) {
      var cwCard = document.querySelector('#rc-st-cw-track .rc-st-card');
      var topMovieCard = document.querySelector('#rc-st-track-trending_movies .rc-st-card');
      var anyCard = document.querySelector('#rc-stremio-home .rc-st-card');
      var topCard = cwCard || topMovieCard || anyCard;
      if (topCard) {
        setFocus(topCard, 'init');
      }
    }
  }

  function stTeardownHomeForNavigation() {
    if (stEnsureTimer) {
      clearTimeout(stEnsureTimer);
      stEnsureTimer = 0;
    }
    if (stWindowTimer) {
      clearTimeout(stWindowTimer);
      stWindowTimer = 0;
    }
    if (stRenderDrainTimer) {
      clearTimeout(stRenderDrainTimer);
      stRenderDrainTimer = 0;
    }
    if (window.__rcScrollGuardTimer) {
      clearTimeout(window.__rcScrollGuardTimer);
      window.__rcScrollGuardTimer = null;
    }
    stRenderQueue = [];
    stCatalogData = {};
    stCatalogFetched = {};
    stActiveRowSec = null;
    stPendingDownSec = null;
    stLastBoardCard = null;
    stPrevFocusEl = null;
    candCache = null;
    stMountedCount = 0;
    var root = document.getElementById('rc-stremio-home');
    if (root) {
      var imgs = root.getElementsByClassName('rc-st-poster');
      for (var i = 0; i < imgs.length; i++) {
        imgs[i].removeAttribute('src');
      }
      var main = document.getElementById('rc-st-main');
      if (main) {
        main.innerHTML = '';
      }
    }
    try {
      if (window.AndroidCompat && window.AndroidCompat.releaseHomeResources) {
        window.AndroidCompat.releaseHomeResources();
      }
    } catch (eRel) {}
  }

  function stBuildHomeDom() {
    if (document.getElementById('rc-stremio-home')) return;
    stApplySettings();
    stMountedCount = 0;
    stActiveRowSec = null;
    stPendingDownSec = null;
    stRenderQueue = [];
    if (stWindowTimer) {
      clearTimeout(stWindowTimer);
      stWindowTimer = 0;
    }
    if (stEnsureTimer) {
      clearTimeout(stEnsureTimer);
      stEnsureTimer = 0;
    }
    if (stRenderDrainTimer) {
      clearTimeout(stRenderDrainTimer);
      stRenderDrainTimer = 0;
    }

    var root = document.createElement('div');
    root.id = 'rc-stremio-home';

    var rail = document.createElement('div');
    rail.id = 'rc-st-rail';
    rail.innerHTML =
      '<button type="button" class="rc-st-rail-btn is-active" data-rc-st-action="rail-home">' +
        '<svg width="26" height="26" viewBox="0 0 24 24" fill="currentColor"><path d="M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z"/></svg>' +
        '<span class="rc-st-rail-tip">In\u00edcio</span>' +
      '</button>' +
      '<button type="button" class="rc-st-rail-btn" data-rc-st-action="open-search">' +
        '<svg width="25" height="25" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="11" cy="11" r="7"/><line x1="21" y1="21" x2="16.65" y2="16.65"/></svg>' +
        '<span class="rc-st-rail-tip">Buscar</span>' +
      '</button>' +
      '<button type="button" class="rc-st-rail-btn" data-rc-st-action="open-tv">' +
        '<svg width="25" height="25" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="7" width="20" height="14" rx="2" ry="2"/><polyline points="17 2 12 7 7 2"/></svg>' +
        '<span class="rc-st-rail-tip">Canais TV</span>' +
      '</button>' +
      '<button type="button" class="rc-st-rail-btn" data-rc-st-action="classic-home">' +
        '<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="3" width="7" height="7"/><rect x="14" y="3" width="7" height="7"/><rect x="14" y="14" width="7" height="7"/><rect x="3" y="14" width="7" height="7"/></svg>' +
        '<span class="rc-st-rail-tip">Site Original</span>' +
      '</button>' +
      '<button type="button" class="rc-st-rail-btn" data-rc-st-action="open-settings">' +
        '<svg width="25" height="25" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1 0 2.83 2 2 0 0 1-2.83 0l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-2 2 2 2 0 0 1-2-2v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83 0 2 2 0 0 1 0-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1-2-2 2 2 0 0 1 2-2h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 0-2.83 2 2 0 0 1 2.83 0l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 2-2 2 2 0 0 1 2 2v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 0 2 2 0 0 1 0 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 2 2 2 2 0 0 1-2 2h-.09a1.65 1.65 0 0 0-1.51 1z"/></svg>' +
        '<span class="rc-st-rail-tip">Configura\u00e7\u00f5es</span>' +
      '</button>';
    root.appendChild(rail);

    var main = document.createElement('div');
    main.id = 'rc-st-main';

    var topbar = document.createElement('div');
    topbar.className = 'rc-st-topbar';
    topbar.innerHTML =
      '<div role="button" class="rc-st-search-pill" data-rc-st-action="open-search">' +
        '<span class="rc-st-search-pill-text">Buscar filmes ou s\u00e9ries...</span>' +
        '<span class="rc-st-search-pill-icon">' +
          '<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="11" cy="11" r="7"/><line x1="21" y1="21" x2="16.65" y2="16.65"/></svg>' +
        '</span>' +
      '</div>';
    main.appendChild(topbar);

    var cwSec = document.createElement('div');
    cwSec.id = 'rc-st-cw-sec';
    cwSec.className = 'rc-st-section';
    cwSec.__rcCatIdx = -1;
    cwSec.style.display = 'none';
    cwSec.innerHTML =
      '<div class="rc-st-sec-title">Continuar Assistindo</div>' +
      '<div id="rc-st-cw-track" class="rc-st-row-track"><div class="rc-st-row-inner"></div></div>';
    main.appendChild(cwSec);

    var footer = document.createElement('div');
    footer.id = 'rc-st-footer-loader';
    footer.className = 'rc-st-footer-loader';
    footer.textContent = 'Carregando mais categorias...';
    main.appendChild(footer);

    root.appendChild(main);
    document.body.appendChild(root);
    document.documentElement.classList.add('rc-stremio-active');
    try {
      var hiddenImgs = document.querySelectorAll('img');
      for (var hi = 0; hi < hiddenImgs.length; hi++) {
        var hImg = hiddenImgs[hi];
        if (!hImg.closest || !hImg.closest('#rc-stremio-home, #rc-st-search-modal, #rc-st-picker-modal, #rc-st-settings-modal')) {
          hImg.removeAttribute('src');
          hImg.removeAttribute('srcset');
          hImg.removeAttribute('data-echo');
        }
      }
      var hiddenFrames = document.querySelectorAll('iframe');
      for (var hf = 0; hf < hiddenFrames.length; hf++) {
        var hFr = hiddenFrames[hf];
        if (!hFr.closest || !hFr.closest('#rc-stremio-home, #rc-st-search-modal, #rc-st-picker-modal, #rc-st-settings-modal')) {
          hFr.src = 'about:blank';
          hFr.remove();
        }
      }
      var hiddenVids = document.querySelectorAll('video');
      for (var hv = 0; hv < hiddenVids.length; hv++) {
        hiddenVids[hv].pause();
        hiddenVids[hv].removeAttribute('src');
        hiddenVids[hv].load();
      }
    } catch (eStrip) {}
    if (window.AndroidCompat && window.AndroidCompat.setCurrentPageMeta) {
      window.AndroidCompat.setCurrentPageMeta(location.href, '', '', true);
    }

    stRenderContinueWatching();
    stMountRowsUpTo(12);
    for (var j = 0; j < 6 && j < ST_CATALOGS.length; j++) {
      stRequestCatalogIndex(j);
    }

    candCache = null;
    try {
      if (window.AndroidCompat && window.AndroidCompat.onStremioHomeReady) {
        window.AndroidCompat.onStremioHomeReady();
      }
    } catch (eR) {}
    setTimeout(function() {
      if (document.documentElement.classList.contains('rc-stremio-active')) {
        focusInitial();
      }
    }, 80);
  }

  function stIsJunkNavResult(fullUrl, titleText) {
    var u = String(fullUrl || '').toLowerCase();
    var t = String(titleText || '').trim().toLowerCase();
    if (!u || !t || t.length < 2) return true;
    if (u.indexOf('/search.php') !== -1 || u.indexOf('ajax_search') !== -1 || u.indexOf('/login') !== -1 ||
        u.indexOf('/register') !== -1 || u.indexOf('/browse-') !== -1 || u.indexOf('/topvideos') !== -1 ||
        u.indexOf('/newvideos') !== -1 || u.indexOf('/category') !== -1 || u.indexOf('politica') !== -1 ||
        u.indexOf('dmca') !== -1 || u.indexOf('contato') !== -1) {
      return true;
    }
    if (/^(letra\s*-|n[u\u00fa]meros\s*&\s*s[i\u00ed]mbolos|s[e\u00e9]ries|filmes|novos\s*v[i\u00ed]deos|desenhos|animes|especiais)/.test(t)) {
      return true;
    }
    return false;
  }

  function stPickImgSrc(img, baseOrigin) {
    if (!img) return '';
    var cands = [
      img.getAttribute('data-echo') || '',
      img.getAttribute('data-src') || '',
      img.getAttribute('src') || ''
    ];
    for (var i = 0; i < cands.length; i++) {
      var s = String(cands[i] || '').trim();
      if (!s || s.indexOf('data:image/') === 0 || s.indexOf('blank.gif') !== -1 || s.indexOf('spacer') !== -1) continue;
      if (s.indexOf('http') !== 0) {
        try { s = new URL(s, baseOrigin || rcOrigin()).href; } catch (eImg) {}
      }
      return s;
    }
    return '';
  }

  function stParseRedeCanaisSearchHtml(html, isFullPage, baseOrigin) {
    var results = [];
    if (!html || html.length < 15) return results;
    var orig = baseOrigin || rcOrigin();
    try {
      var parser = new DOMParser();
      var doc = parser.parseFromString(html, 'text/html');
      var seenUrl = {};

      if (isFullPage) {
        var cards = doc.querySelectorAll('#content .thumbnail, .pm-ul-browse-videos .thumbnail, .pm-ul-grid-videos .thumbnail, .thumbnail');
        for (var ci = 0; ci < cards.length; ci++) {
          var card = cards[ci];
          if (card.closest && card.closest('header, nav, #myNavmenu, footer, .container-footer')) continue;
          var link = getCardLink(card);
          if (!link) continue;
          var hrefRaw = (link.getAttribute('href') || '').trim();
          if (!hrefRaw || hrefRaw.charAt(0) === '#' || hrefRaw.indexOf('javascript:') === 0) continue;
          var fullUrl = '';
          try { fullUrl = new URL(hrefRaw, orig).href; } catch (eU1) { continue; }
          if (fullUrl.indexOf(orig) !== 0 && fullUrl.indexOf('redecanais') === -1 && fullUrl.indexOf('radar-do-litoral') === -1) continue;
          if (seenUrl[fullUrl]) continue;

          var cap = card.querySelector('.caption a, h3 a, h3, .ellipsis');
          var titleText = ((cap && (cap.getAttribute('title') || cap.textContent)) || link.getAttribute('title') || link.textContent || '').replace(/\s+/g, ' ').trim();
          if (stIsJunkNavResult(fullUrl, titleText)) continue;

          var imgSrc = stPickImgSrc(card.querySelector('img'), orig);
          seenUrl[fullUrl] = true;
          results.push({ url: fullUrl, title: titleText, poster: imgSrc });
        }
        return results;
      }

      var links = doc.querySelectorAll('li a[href], a[href]');
      for (var i = 0; i < links.length; i++) {
        var a = links[i];
        if (a.closest && a.closest('header, nav, #myNavmenu, footer, .container-footer')) continue;
        var hrefRaw2 = (a.getAttribute('href') || '').trim();
        if (!hrefRaw2 || hrefRaw2.charAt(0) === '#' || hrefRaw2.indexOf('javascript:') === 0) continue;
        var fullUrl2 = '';
        try { fullUrl2 = new URL(hrefRaw2, orig).href; } catch (eU2) { continue; }
        if (fullUrl2.indexOf(orig) !== 0 && fullUrl2.indexOf('redecanais') === -1 && fullUrl2.indexOf('radar-do-litoral') === -1) continue;
        if (seenUrl[fullUrl2]) continue;

        var titleText2 = (a.getAttribute('title') || a.textContent || '').replace(/\s+/g, ' ').trim();
        if (!titleText2) {
          var cardParent = a.closest('.thumbnail, li, .pm-li-video');
          if (cardParent) {
            var cap2 = cardParent.querySelector('.caption a, h3 a, h3, .ellipsis');
            if (cap2) titleText2 = (cap2.getAttribute('title') || cap2.textContent || '').replace(/\s+/g, ' ').trim();
          }
        }
        if (stIsJunkNavResult(fullUrl2, titleText2)) continue;

        var img2 = a.querySelector('img') || (a.closest('.thumbnail, li') && a.closest('.thumbnail, li').querySelector('img'));
        var imgSrc2 = stPickImgSrc(img2, orig);

        seenUrl[fullUrl2] = true;
        results.push({ url: fullUrl2, title: titleText2, poster: imgSrc2 });
      }
    } catch (e) {}
    return results;
  }

  function stNoteXhrMirror(xhr) {
    try {
      var ru = xhr && xhr.responseURL ? String(xhr.responseURL) : '';
      var m = ru.match(/^(https?:\/\/(?:www\.)?redecanais\.[a-z0-9-]{2,15})(?:\/|$)/i);
      if (m && m[1]) {
        var orig = m[1].toLowerCase().replace(/^http:\/\//, 'https://');
        if (orig.indexOf('://redecanais.') !== -1) orig = orig.replace('://redecanais.', '://www.redecanais.');
        if (orig.indexOf('.cz') === -1 && orig.indexOf('.to') === -1 && orig.indexOf('.ge') === -1 && orig.indexOf('.bi') === -1) {
          window.__rcTizenOrigin = orig;
        }
      }
    } catch (e) {}
  }

  function stHasCfTitleOrMarker(html) {
    var low = String(html || '').toLowerCase();
    var tm = low.match(/<title[^>]*>([\s\S]{0,160}?)<\/title>/i);
    if (tm && tm[1]) {
      var t = tm[1];
      if (t.indexOf('redecanais') !== -1) return false;
      if (t.indexOf('just a moment') !== -1 ||
          t.indexOf('um momento') !== -1 ||
          t.indexOf('attention required') !== -1 ||
          t.indexOf('checking your browser') !== -1 ||
          t.indexOf('verificando se voc\u00ea \u00e9 humano') !== -1) {
        return true;
      }
    }
    if (low.indexOf('cf-mitigated') !== -1 ||
        low.indexOf('challenges.cloudflare.com/turnstile') !== -1 ||
        low.indexOf('_cf_chl_opt') !== -1) {
      return true;
    }
    return false;
  }

  function stIsCfBlock(status, body) {
    var s = String(body || '');
    if (s.indexOf('pm-video') !== -1 || s.indexOf('thumbnail') !== -1 || s.indexOf('rcPlayer') !== -1) {
      return false;
    }
    if (stHasCfTitleOrMarker(s)) return true;
    if ((status === 403 || status === 503) && s.length < 12000) return true;
    return false;
  }

  function stRecordXhrFail(status, body, kind) {
    window.__rcLastSearchBlocked = true;
    window.__rcLastSearchStatus = status || 0;
    if (kind === 'timeout') {
      window.__rcLastSearchKind = 'timeout';
    } else if (stIsCfBlock(status, body)) {
      window.__rcLastSearchKind = 'cf';
    } else if (!status) {
      window.__rcLastSearchKind = 'cors';
    } else {
      window.__rcLastSearchKind = 'http';
    }
  }

  function stXhrGet(url, cb) {
    var settled = false;
    function done(body, meta) {
      if (settled) return;
      settled = true;
      cb(body, meta || { ok: false, status: 0 });
    }
    try {
      var xhr = new XMLHttpRequest();
      xhr.open('GET', url, true);
      xhr.timeout = 10000;
      try { xhr.setRequestHeader('Accept', 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8'); } catch (eH) {}
      xhr.onreadystatechange = function() {
        if (xhr.readyState === 4) {
          var body = xhr.responseText || '';
          var cf = stIsCfBlock(xhr.status, body);
          var hasRcHtml = !cf && body.length > 40 && (
            body.indexOf('thumbnail') !== -1 ||
            body.indexOf('pm-video') !== -1 ||
            body.indexOf('<li') !== -1 ||
            body.indexOf('.html"') !== -1 ||
            body.indexOf(".html'") !== -1
          );
          if (!cf && ((xhr.status >= 200 && xhr.status < 300) || (xhr.status >= 500 && xhr.status < 600 && hasRcHtml))) {
            stNoteXhrMirror(xhr);
            done(body, { ok: true, status: xhr.status, cf: false });
          } else {
            if (cf || xhr.status === 403 || xhr.status === 503 || xhr.status === 0 || xhr.status >= 500) {
              stRecordXhrFail(xhr.status, body, cf ? 'cf' : '');
            }
            done('', { ok: false, status: xhr.status || 0, cf: cf });
          }
        }
      };
      xhr.onerror = function() { stRecordXhrFail(0, '', 'cors'); done('', { ok: false, status: 0, cf: false }); };
      xhr.ontimeout = function() { stRecordXhrFail(0, '', 'timeout'); done('', { ok: false, status: 0, cf: false, timeout: true }); };
      xhr.send();
    } catch (e) { stRecordXhrFail(0, '', 'cors'); done('', { ok: false, status: 0, cf: false }); }
  }

  function stXhrPostForm(url, formBody, cb) {
    var settled = false;
    function done(body, meta) {
      if (settled) return;
      settled = true;
      cb(body, meta || { ok: false, status: 0 });
    }
    try {
      var xhr = new XMLHttpRequest();
      xhr.open('POST', url, true);
      xhr.timeout = 10000;
      xhr.setRequestHeader('Content-Type', 'application/x-www-form-urlencoded; charset=UTF-8');
      xhr.onreadystatechange = function() {
        if (xhr.readyState === 4) {
          var body = xhr.responseText || '';
          if (xhr.status >= 200 && xhr.status < 300) {
            if (stIsCfBlock(xhr.status, body)) {
              stRecordXhrFail(xhr.status, body, 'cf');
              done('', { ok: false, status: xhr.status, cf: true });
              return;
            }
            stNoteXhrMirror(xhr);
            done(body, { ok: true, status: xhr.status, cf: false });
          } else {
            if (xhr.status === 403 || xhr.status === 503 || xhr.status === 0) {
              stRecordXhrFail(xhr.status, body, '');
            }
            done('', { ok: false, status: xhr.status || 0, cf: stIsCfBlock(xhr.status, body) });
          }
        }
      };
      xhr.onerror = function() { stRecordXhrFail(0, '', 'cors'); done('', { ok: false, status: 0, cf: false }); };
      xhr.ontimeout = function() { stRecordXhrFail(0, '', 'timeout'); done('', { ok: false, status: 0, cf: false, timeout: true }); };
      xhr.send(formBody);
    } catch (e) { stRecordXhrFail(0, '', 'cors'); done('', { ok: false, status: 0, cf: false }); }
  }

  function stScoreCandidate(resTitle, resUrl, targetNorm, yearHint, preferType) {
    var rNorm = stNormalizeText(resTitle);
    if (!rNorm) return 0;
    var score = 0;
    if (rNorm === targetNorm) score += 120;
    else if (rNorm.indexOf(targetNorm) === 0) score += 85;
    else if (rNorm.indexOf(targetNorm) !== -1) score += 60;
    else {
      var words = targetNorm.split(' ');
      var matched = 0;
      for (var w = 0; w < words.length; w++) {
        if (words[w].length >= 2 && rNorm.indexOf(words[w]) !== -1) matched++;
      }
      if (words.length > 0) score += Math.round((matched / words.length) * 55);
    }
    if (yearHint && (resTitle.indexOf(yearHint) !== -1 || resUrl.indexOf(yearHint) !== -1)) {
      score += 20;
    }
    var lowUrl = (resUrl || '').toLowerCase();
    var isSeriesUrl = lowUrl.indexOf('lista-de-episodios') !== -1 || lowUrl.indexOf('temporada') !== -1 || lowUrl.indexOf('serie') !== -1;
    if (preferType === 'series' && (isSeriesUrl || rNorm.indexOf('serie') !== -1)) {
      score += 14;
    } else if (preferType === 'movie' && isSeriesUrl) {
      score -= 30;
    }
    if ((resTitle || '').toLowerCase().indexOf('dublado') !== -1) {
      score += 6;
    }
    return score;
  }

  function stClosePickerModal() {
    var m = document.getElementById('rc-st-picker-modal');
    if (m) m.style.display = 'none';
    stModalClosedAt = Date.now();
    candCache = null;
    if (stPrevFocusEl && stPrevFocusEl.isConnected && isVisible(stPrevFocusEl)) {
      setFocus(stPrevFocusEl, '');
    } else {
      focusInitial();
    }
  }

  function stShowPickerModal(title, statusText, items, queryUsed, posterHint, mediaIdHint, typeHint, yearHint, browserUrl) {
    cancelCamera();
    var modal = document.getElementById('rc-st-picker-modal');
    if (!modal) {
      modal = document.createElement('div');
      modal.id = 'rc-st-picker-modal';
      modal.className = 'rc-st-modal-backdrop';
      document.body.appendChild(modal);
    }
    if (currentEl && currentEl.classList && (currentEl.classList.contains('rc-st-card') || currentEl.classList.contains('rc-st-search-pill') || currentEl.classList.contains('rc-st-rail-btn'))) {
      stPrevFocusEl = currentEl;
    }
    window.__rcStPrevFocusEl = stPrevFocusEl;
    var listHtml = '';
    if (items && items.length > 0) {
      listHtml += '<div class="rc-st-picker-list">';
      for (var i = 0; i < items.length && i < 10; i++) {
        var it = items[i];
        var thumbSrc = it.poster || posterHint || '';
        listHtml +=
          '<div class="rc-st-picker-item" data-rc-st-action="pick-result" data-st-url="' + stEscapeHtml(it.url) + '" data-st-title="' + stEscapeHtml(it.title) + '" data-st-poster="' + stEscapeHtml(thumbSrc) + '" data-st-id="' + stEscapeHtml(mediaIdHint || '') + '" data-st-type="' + stEscapeHtml(typeHint || '') + '" data-st-year="' + stEscapeHtml(yearHint || '') + '">' +
            (thumbSrc ? '<img class="rc-st-picker-thumb" src="' + stEscapeHtml(thumbSrc) + '" />' : '') +
            '<div class="rc-st-picker-info">' +
              '<div class="rc-st-picker-name">' + stEscapeHtml(it.title) + '</div>' +
              '<div class="rc-st-picker-meta">Pressione OK para abrir no RedeCanais</div>' +
            '</div>' +
          '</div>';
      }
      listHtml += '</div>';
    }
    var extraBtn = browserUrl
      ? '<button type="button" class="rc-st-btn rc-st-btn-primary" style="margin-right:10px;" data-rc-st-action="open-url-direct" data-st-url="' + stEscapeHtml(browserUrl) + '">Abrir p\u00e1gina na tela</button>' +
        '<button type="button" class="rc-st-btn" style="margin-right:10px;" data-rc-st-action="open-url-browser" data-st-url="' + stEscapeHtml(browserUrl) + '">Abrir no Navegador da TV</button>'
      : '';
    modal.innerHTML =
      '<div class="rc-st-modal-box">' +
        '<h2 class="rc-st-modal-title">' + stEscapeHtml(title) + '</h2>' +
        '<p class="rc-st-modal-sub">' + stEscapeHtml(statusText) + '</p>' +
        listHtml +
        '<div class="rc-st-modal-actions" style="margin-top:12px;">' +
          extraBtn +
          '<button type="button" class="rc-st-btn' + (browserUrl ? '' : ' rc-st-btn-primary') + '" data-rc-st-action="close-picker">Fechar</button>' +
        '</div>' +
      '</div>';
    modal.style.display = 'flex';
    candCache = null;
    var firstItem = modal.querySelector('.rc-st-picker-item') || modal.querySelector('.rc-st-btn');
    if (firstItem) setFocus(firstItem, 'init');
  }

  function stResolveAndPlay(title, type, posterHint, yearHint, autoJumpSingle, mediaIdHint) {
    var seq = ++stResolveSeq;
    window.__rcLastSearchBlocked = false;
    window.__rcLastSearchStatus = 0;
    window.__rcLastSearchKind = '';
    window.__rcTzPendingMeta = {
      title: title || '',
      poster: posterHint || '',
      id: mediaIdHint || '',
      type: type || '',
      year: yearHint || '',
      ts: Date.now()
    };
    try {
      if (window.AndroidCompat && window.AndroidCompat.setPendingWatchMetaEx) {
        window.AndroidCompat.setPendingWatchMetaEx(title || '', posterHint || '', mediaIdHint || '', type || '', yearHint || '');
      } else if (window.AndroidCompat && window.AndroidCompat.setPendingWatchMeta) {
        window.AndroidCompat.setPendingWatchMeta(title || '', posterHint || '');
      }
    } catch (e) {}

    stShowPickerModal(title, 'Buscando op\u00e7\u00f5es no RedeCanais...', [], title, posterHint, mediaIdHint, type, yearHint);

    var baseClean = String(title || '').replace(/\s*[:\-]\s+.*$/, '').trim();
    var queries = [title];
    if (baseClean && baseClean.length >= 3 && baseClean !== title) {
      queries.push(baseClean);
    }

    var primaryOrig = rcOrigin();
    var mirrors = [primaryOrig];
    if (location.protocol === 'file:') {
      var altOrig = (primaryOrig.indexOf('radar-do-litoral.pages.dev') !== -1)
        ? 'https://www.redecanais.am'
        : 'https://radar-do-litoral.pages.dev';
      if (mirrors.indexOf(altOrig) === -1) mirrors.push(altOrig);
    }

    function finalizeResults(results) {
      if (seq !== stResolveSeq) return;
      if (!results || results.length === 0) {
        var searchFallbackUrl = rcOrigin() + '/search.php?keywords=' + encodeURIComponent(queries[0] || title || '');
        var notFoundMsg;
        if (window.__rcLastSearchBlocked) {
          var kind = window.__rcLastSearchKind || '';
          var stCode = window.__rcLastSearchStatus || 0;
          if (kind === 'cf') {
            notFoundMsg = 'O servidor pediu verifica\u00e7\u00e3o (HTTP ' + (stCode || 403) + ') para a busca direta. Pressione OK para abrir a p\u00e1gina na tela.';
          } else if (kind === 'timeout') {
            notFoundMsg = 'A busca demorou demais para responder. Pressione OK para abrir a p\u00e1gina na tela.';
          } else if (kind === 'cors' || stCode === 0) {
            notFoundMsg = 'A busca direta n\u00e3o conseguiu conex\u00e3o (status 0). Pressione OK para abrir na tela.';
          } else {
            notFoundMsg = 'A busca direta falhou (HTTP ' + stCode + '). Pressione OK para abrir a p\u00e1gina diretamente na tela.';
          }
        } else {
          notFoundMsg = (type === 'series')
            ? 'Esta s\u00e9rie ainda n\u00e3o foi lan\u00e7ada nos streamings, n\u00e3o \u00e9 poss\u00edvel assistir no momento.'
            : ((type === 'search')
              ? 'Este t\u00edtulo ainda n\u00e3o foi lan\u00e7ado nos streamings, n\u00e3o \u00e9 poss\u00edvel assistir no momento.'
              : 'Este filme ainda n\u00e3o foi lan\u00e7ado nos streamings, n\u00e3o \u00e9 poss\u00edvel assistir no momento.');
        }
        stShowPickerModal(
          title,
          notFoundMsg,
          [],
          title,
          posterHint,
          mediaIdHint,
          type,
          yearHint,
          window.__rcLastSearchBlocked ? searchFallbackUrl : ''
        );
        return;
      }
      var targetNorm = stNormalizeText(title);
      for (var r = 0; r < results.length; r++) {
        results[r].score = stScoreCandidate(results[r].title, results[r].url, targetNorm, yearHint, type);
      }
      results.sort(function(a, b) { return b.score - a.score; });

      var top = results[0];
      var second = results.length > 1 ? results[1] : null;
      if (autoJumpSingle && top.score >= 120 && (!second || second.score < 95)) {
        window.__rcTzPendingMeta = {
          title: top.title || title || '',
          poster: posterHint || top.poster || '',
          id: mediaIdHint || '',
          type: type || '',
          year: yearHint || '',
          ts: Date.now()
        };
        try {
          if (window.AndroidCompat && window.AndroidCompat.setPendingWatchMetaEx) {
            window.AndroidCompat.setPendingWatchMetaEx(top.title || title, posterHint || top.poster || '', mediaIdHint || '', type || '', yearHint || '');
          } else if (window.AndroidCompat && window.AndroidCompat.setPendingWatchMeta) {
            window.AndroidCompat.setPendingWatchMeta(top.title || title, posterHint || top.poster || '');
          }
          if (window.AndroidCompat && window.AndroidCompat.beginMediaTransition) {
            window.AndroidCompat.beginMediaTransition(top.title || title || '');
          }
        } catch (eM) {}
        if (window.__rcTizenOpenUrl) {
          window.__rcTizenOpenUrl(top.url, top.title || title, posterHint || top.poster || '', type || '');
          return;
        }
        stTeardownHomeForNavigation();
        window.location.href = top.url;
        return;
      }
      stShowPickerModal(
        title,
        results.length + ' resultado(s) encontrado(s). Escolha a op\u00e7\u00e3o desejada:',
        results,
        title,
        posterHint,
        mediaIdHint,
        type,
        yearHint
      );
    }

    function searchWithMirror(mIdx, qIdx) {
      if (seq !== stResolveSeq) return;
      if (mIdx >= mirrors.length) {
        finalizeResults([]);
        return;
      }
      var orig = mirrors[mIdx];
      if (qIdx >= queries.length) {
        var qAjax = String(queries[0] || '').trim().toLowerCase().replace(/\s+/g, ' ');
        stXhrGet(orig + '/ajax_search.php?queryString=' + encodeURIComponent(qAjax), function(htmlA) {
          var parsedA = stParseRedeCanaisSearchHtml(htmlA, false, orig);
          if (parsedA.length > 0) {
            finalizeResults(parsedA);
          } else {
            finalizeResults([]);
          }
        });
        return;
      }
      var qStr = String(queries[qIdx] || '').trim().replace(/\s+/g, ' ');
      stXhrGet(orig + '/search.php?keywords=' + encodeURIComponent(qStr), function(html, meta) {
        if (seq !== stResolveSeq) return;
        if (meta && meta.ok) {
          window.__rcLastSearchBlocked = false;
          var parsed = stParseRedeCanaisSearchHtml(html, true, orig);
          if (parsed.length > 0) {
            if (location.protocol === 'file:' && orig !== window.__rcTizenOrigin) {
              window.__rcTizenOrigin = orig;
            }
            finalizeResults(parsed);
            return;
          }
          searchWithMirror(mIdx, qIdx + 1);
          return;
        }
        // Mirror failed/blocked -> try fallback mirror before giving up
        searchWithMirror(mIdx + 1, 0);
      });
    }

    searchWithMirror(0, 0);
  }

  function stUpdateSearchDisplay() {
    var inp = document.getElementById('rc-st-search-input');
    if (inp && inp.value !== stSearchQuery) {
      inp.value = stSearchQuery || '';
    }
    var disp = document.getElementById('rc-st-search-display');
    if (disp) {
      disp.textContent = stSearchQuery ? stSearchQuery : 'Digite o nome do filme ou s\u00e9rie...';
      disp.style.color = stSearchQuery ? '#ffffff' : '#64748b';
    }
  }

  function stOpenSearchModal(prefill) {
    cancelCamera();
    if (currentEl && currentEl.classList && (currentEl.classList.contains('rc-st-card') || currentEl.classList.contains('rc-st-search-pill') || currentEl.classList.contains('rc-st-rail-btn'))) {
      stPrevFocusEl = currentEl;
    }
    var picker = document.getElementById('rc-st-picker-modal');
    if (picker) picker.style.display = 'none';
    stSearchQuery = String(prefill || '');

    var modal = document.getElementById('rc-st-search-modal');
    if (!modal) {
      modal = document.createElement('div');
      modal.id = 'rc-st-search-modal';
      modal.className = 'rc-st-modal-backdrop';
      modal.innerHTML =
        '<div class="rc-st-modal-box rc-st-search-box">' +
          '<h2 class="rc-st-modal-title">Buscar no RedeCanais</h2>' +
          '<div class="rc-st-search-bar">' +
            '<input id="rc-st-search-input" class="rc-st-search-input" type="search" ' +
              'data-rc-st-action="search-input" ' +
              'placeholder="Digite o nome do filme ou s\u00e9rie..." ' +
              'autocomplete="off" autocorrect="off" autocapitalize="none" spellcheck="false">' +
          '</div>' +
          '<div class="rc-st-modal-actions rc-st-search-actions">' +
            '<button type="button" class="rc-st-btn rc-st-btn-primary" data-rc-st-action="search-submit">Buscar Agora</button>' +
            '<button type="button" class="rc-st-btn" data-rc-st-action="search-clear">Limpar</button>' +
            '<button type="button" class="rc-st-btn" data-rc-st-action="close-search">Fechar</button>' +
          '</div>' +
          '<div class="rc-st-search-hint">Pressione OK no campo para abrir o teclado da TV e \u25bc para ir em Buscar Agora</div>' +
        '</div>';
      document.body.appendChild(modal);

      var inpEl = document.getElementById('rc-st-search-input');
      if (inpEl) {
        inpEl.addEventListener('input', function() {
          stSearchQuery = inpEl.value || '';
        });
        inpEl.addEventListener('keydown', function(ev) {
          var code = ev.keyCode || ev.which;
          // Samsung Tizen native IME Done (65376) submits search immediately
          if (code === 65376) {
            ev.preventDefault();
            stSearchQuery = inpEl.value || '';
            try { inpEl.blur(); } catch (eB1) {}
            var qDone = String(stSearchQuery || '').trim();
            if (qDone.length >= 2) {
              var smDone = document.getElementById('rc-st-search-modal');
              if (smDone) smDone.style.display = 'none';
              stResolveAndPlay(qDone, 'search', '', '', false);
            } else {
              var subBtn = modal.querySelector('[data-rc-st-action="search-submit"]');
              if (subBtn) setFocus(subBtn, '');
            }
          } else if (code === 65385) {
            // Samsung Tizen native IME Cancel (65385) dismisses keyboard to buttons
            ev.preventDefault();
            try { inpEl.blur(); } catch (eB2) {}
            var subBtn2 = modal.querySelector('[data-rc-st-action="search-submit"]');
            if (subBtn2) setFocus(subBtn2, '');
          }
        });
      }
    }
    stUpdateSearchDisplay();
    modal.style.display = 'flex';
    candCache = null;
    var inputEl = document.getElementById('rc-st-search-input');
    if (inputEl) {
      setFocus(inputEl, 'init');
      setTimeout(function() {
        if (modal.style.display !== 'none') {
          try { inputEl.focus(); } catch (eF) {}
        }
      }, 60);
    } else {
      var submitFallback = modal.querySelector('[data-rc-st-action="search-submit"]');
      if (submitFallback) setFocus(submitFallback, 'init');
    }
  }

  function stCloseSearchModal() {
    var inp = document.getElementById('rc-st-search-input');
    if (inp) {
      try { inp.blur(); } catch (eBl) {}
    }
    var modal = document.getElementById('rc-st-search-modal');
    if (modal) modal.style.display = 'none';
    stModalClosedAt = Date.now();
    candCache = null;
    if (stPrevFocusEl && stPrevFocusEl.isConnected && isVisible(stPrevFocusEl)) {
      setFocus(stPrevFocusEl, '');
    } else {
      focusInitial();
    }
  }

  function stGetNativeThresholds() {
    return { minMinutes: 0, completePct: 0 };
  }

  function stLabelForScale(val) {
    if (val === 'sm') return 'Compacto';
    if (val === 'lg') return 'Grande';
    if (val === 'xl') return 'Extra Grande';
    return 'Padr\u00e3o';
  }

  function stLabelForFont(val) {
    if (val === 'sm') return 'Compacto';
    if (val === 'lg') return 'Grande';
    if (val === 'xl') return 'Extra Grande';
    return 'Padr\u00e3o';
  }

  function stRenderSettingsRows(focusKey) {
    var modal = document.getElementById('rc-st-settings-modal');
    if (!modal) return;
    if (!stSettings) stLoadSettings();

    var rows = [
      {
        key: 'uiScale',
        label: 'Tamanho da Interface',
        desc: 'Ajusta o tamanho dos p\u00f4steres, barras e espa\u00e7amentos na tela',
        val: stLabelForScale(stSettings.uiScale)
      },
      {
        key: 'fontScale',
        label: 'Tamanho das Letras',
        desc: 'Aumenta os t\u00edtulos dos filmes, fileiras e menus',
        val: stLabelForFont(stSettings.fontScale)
      },
      (location.protocol === 'file:' ? {
        key: 'subtitleSize',
        label: 'Tamanho das Legendas',
        desc: 'Ajusta o tamanho das legendas exibidas nos filmes e s\u00e9ries',
        val: (window.__rcTzGetSubSizeLabel ? window.__rcTzGetSubSizeLabel() : 'Grande (34px)')
      } : null),
      {
        key: 'showImdb',
        label: 'Nota IMDb nos P\u00f4steres',
        desc: 'Exibe a nota do IMDb discretamente no canto do p\u00f4ster',
        val: stSettings.showImdb ? 'Ativado' : 'Desativado'
      },
      (location.protocol === 'file:' ? {
        key: 'mirrorMode',
        label: 'Servidor do RedeCanais',
        desc: 'Escolhe o espelho principal usado para buscar filmes, s\u00e9ries e TV',
        val: (rcOrigin().indexOf('radar-do-litoral.pages.dev') !== -1) ? 'Radar (Espelho)' : 'RedeCanais.am (Padr\u00e3o)'
      } : {
        key: 'defaultHome',
        label: 'Tela Inicial Padr\u00e3o',
        desc: 'Define qual tela abre ao iniciar o aplicativo',
        val: stSettings.defaultHome === 'classic' ? 'Site Original' : 'Cat\u00e1logo Stremio'
      }),
      {
        key: 'autoPlaySingle',
        label: 'Abrir Resultado \u00danico Automaticamente',
        desc: 'Pula a lista quando houver apenas uma correspond\u00eancia exata',
        val: stSettings.autoPlaySingle !== false ? 'Ativado' : 'Sempre perguntar'
      },
      {
        key: 'clearHistory',
        label: 'Limpar "Continuar Assistindo"',
        desc: 'Remove todos os itens salvos na sua fila de retomada',
        val: stActionFeedback.clearHistory || 'Limpar'
      },
      {
        key: 'refreshCatalogs',
        label: 'Atualizar Cat\u00e1logos Agora',
        desc: 'Limpa o cache e baixa as recomenda\u00e7\u00f5es mais recentes',
        val: stActionFeedback.refreshCatalogs || 'Atualizar'
      }
    ];

    var rowsHtml = '<div class="rc-st-set-list">';
    for (var i = 0; i < rows.length; i++) {
      var r = rows[i];
      if (!r) continue;
      rowsHtml +=
        '<div class="rc-st-set-row" data-rc-st-action="setting-row" data-st-setting="' + r.key + '">' +
          '<div class="rc-st-set-info">' +
            '<div class="rc-st-set-label">' + stEscapeHtml(r.label) + '</div>' +
            '<div class="rc-st-set-desc">' + stEscapeHtml(r.desc) + '</div>' +
          '</div>' +
          '<div class="rc-st-set-val">' + stEscapeHtml(r.val) + '</div>' +
        '</div>';
    }
    rowsHtml += '</div>';

    var otaLabel = '';
    try {
      if (window.AndroidCompat && window.AndroidCompat.getOtaVersionLabel) {
        otaLabel = window.AndroidCompat.getOtaVersionLabel() || '';
      }
    } catch (eOta) {}
    var activeHost = location.host || String(rcOrigin() || '').replace(/^https?:\/\//i, '').replace(/\/.*$/, '') || 'redecanais';
    var footerText = 'Dom\u00ednio ativo: ' + activeHost + (otaLabel ? ('   |   Vers\u00e3o: ' + otaLabel) : '');

    modal.innerHTML =
      '<div class="rc-st-modal-box">' +
        '<h2 class="rc-st-modal-title">Configura\u00e7\u00f5es</h2>' +
        '<p class="rc-st-modal-sub">Use OK ou as setas Esquerda/Direita para alterar as op\u00e7\u00f5es.</p>' +
        rowsHtml +
        '<div class="rc-st-modal-actions" style="margin-top:16px;">' +
          '<button type="button" class="rc-st-btn rc-st-btn-primary" data-rc-st-action="close-settings">Fechar</button>' +
        '</div>' +
        '<div class="rc-st-set-footer">' + stEscapeHtml(footerText) + '</div>' +
      '</div>';

    candCache = null;
    var target = focusKey ? modal.querySelector('.rc-st-set-row[data-st-setting="' + focusKey + '"]') : null;
    if (!target) target = modal.querySelector('.rc-st-set-row');
    if (target) setFocus(target, '');
  }

  function stCycleSettingRow(rowEl, step) {
    var key = rowEl ? rowEl.getAttribute('data-st-setting') : '';
    if (!key) return;
    if (!stSettings) stLoadSettings();
    step = step || 1;

    function nextInArray(arr, cur) {
      var idx = arr.indexOf(cur);
      if (idx < 0) idx = 0;
      return arr[(idx + step + arr.length) % arr.length];
    }

    if (key === 'uiScale') {
      stSettings.uiScale = nextInArray(['sm', 'md', 'lg', 'xl'], stSettings.uiScale);
      stSaveSettings();
      stApplySettings();
    } else if (key === 'fontScale') {
      stSettings.fontScale = nextInArray(['sm', 'md', 'lg', 'xl'], stSettings.fontScale);
      stSaveSettings();
      stApplySettings();
    } else if (key === 'subtitleSize') {
      if (window.__rcTzCycleSubSize) window.__rcTzCycleSubSize(step);
    } else if (key === 'showImdb') {
      stSettings.showImdb = !stSettings.showImdb;
      stSaveSettings();
      stApplySettings();
    } else if (key === 'mirrorMode') {
      var useRadar = (rcOrigin().indexOf('radar-do-litoral.pages.dev') === -1);
      window.__rcTizenOrigin = useRadar ? 'https://radar-do-litoral.pages.dev' : 'https://www.redecanais.am';
      try { localStorage.setItem('rc_tz_mirror_pref', useRadar ? 'radar' : 'am'); } catch (eMp) {}
    } else if (key === 'defaultHome') {
      stSettings.defaultHome = (stSettings.defaultHome === 'classic') ? 'stremio' : 'classic';
      stSaveSettings();
    } else if (key === 'autoPlaySingle') {
      stSettings.autoPlaySingle = !(stSettings.autoPlaySingle !== false);
      stSaveSettings();
    } else if (key === 'clearHistory') {
      try {
        if (window.AndroidCompat && window.AndroidCompat.clearWatchHistory) {
          window.AndroidCompat.clearWatchHistory();
        }
      } catch (e3) {}
      stRenderContinueWatching();
      stActionFeedback.clearHistory = 'Limpo!';
    } else if (key === 'refreshCatalogs') {
      try {
        if (window.AndroidCompat && window.AndroidCompat.clearCatalogCache) {
          window.AndroidCompat.clearCatalogCache();
        }
      } catch (e4) {}
      stCatalogData = {};
      stCatalogFetched = {};
      var anchorIdx = 0;
      if (stPrevFocusEl && stPrevFocusEl.closest) {
        var pSec = stPrevFocusEl.closest('.rc-st-section');
        if (pSec && typeof pSec.__rcCatIdx === 'number' && pSec.__rcCatIdx >= 0) {
          anchorIdx = pSec.__rcCatIdx;
        }
      }
      if (window.__rcStremioEnsureRows) {
        window.__rcStremioEnsureRows(0);
        if (anchorIdx > 0) window.__rcStremioEnsureRows(anchorIdx);
      }
      stActionFeedback.refreshCatalogs = 'Atualizando...';
    }

    stRenderSettingsRows(key);
  }

  window.__rcStremioCycleSetting = stCycleSettingRow;

  function stOpenSettingsModal() {
    cancelCamera();
    if (currentEl && currentEl.classList && (currentEl.classList.contains('rc-st-card') || currentEl.classList.contains('rc-st-search-pill') || currentEl.classList.contains('rc-st-rail-btn'))) {
      stPrevFocusEl = currentEl;
    }
    stActionFeedback = {};
    var modal = document.getElementById('rc-st-settings-modal');
    if (!modal) {
      modal = document.createElement('div');
      modal.id = 'rc-st-settings-modal';
      modal.className = 'rc-st-modal-backdrop';
      document.body.appendChild(modal);
    }
    modal.style.display = 'flex';
    stRenderSettingsRows(null);
  }

  function stCloseSettingsModal() {
    var modal = document.getElementById('rc-st-settings-modal');
    if (modal) modal.style.display = 'none';
    stModalClosedAt = Date.now();
    candCache = null;
    if (stPrevFocusEl && stPrevFocusEl.isConnected && isVisible(stPrevFocusEl)) {
      setFocus(stPrevFocusEl, '');
    } else {
      focusInitial();
    }
  }

  function stInjectClassicRestoreButton() {
    if (document.getElementById('rc-st-restore-btn')) return;
    var hdr = document.querySelector('header.pm-top-head, header, #content .pm-section-head');
    if (!hdr) return;
    var btn = document.createElement('button');
    btn.id = 'rc-st-restore-btn';
    btn.type = 'button';
    btn.className = 'rc-st-btn rc-st-btn-primary';
    btn.style.margin = '8px 12px';
    btn.setAttribute('data-rc-st-action', 'stremio-home');
    btn.textContent = 'Voltar para Cat\u00e1logo Stremio';
    hdr.insertBefore(btn, hdr.firstChild);
    candCache = null;
    try {
      if (window.AndroidCompat && window.AndroidCompat.onStremioHomeReady) {
        window.AndroidCompat.onStremioHomeReady();
      }
    } catch (eR2) {}
  }

  function stSyncWatchPageMeta() {
    if (stIsHomePage() || isTvChannelsListPage()) return;
    try {
      if (!window.AndroidCompat || !window.AndroidCompat.setCurrentPageMeta) return;
      var h1 = document.querySelector('h1, .pm-video-heading h1');
      var title = (h1 && h1.textContent) ? h1.textContent.trim() : (document.title || '');
      title = title.replace(/\s*[-|]\s*RedeCanais.*$/i, '').replace(/^\s*Assistir\s+/i, '').trim();
      var poster = '';
      var og = document.querySelector('meta[property="og:image"]');
      if (og) poster = og.getAttribute('content') || '';
      if (!poster) {
        var pImg = document.querySelector('.pm-video-thumb img, #content img.img-responsive');
        if (pImg) poster = pImg.getAttribute('src') || '';
      }
      if (poster && poster.indexOf('http') !== 0) {
        try { poster = new URL(poster, rcOrigin()).href; } catch (eU) {}
      }
      window.AndroidCompat.setCurrentPageMeta(location.href, title, poster, false);
    } catch (e) {}
  }

  function stAttachWebVideoProgressLoop() {
    if (window.__rcStWebProgressTimer) return;
    window.__rcStWebProgressTimer = setInterval(function() {
      if (compatConfirmed) return;
      try {
        var v = findVideoRecursive(document, 0);
        if (!v || !v.duration || isNaN(v.duration) || v.duration <= 0) return;
        if (!v.dataset.rcResumeChecked) {
          v.dataset.rcResumeChecked = '1';
          if (window.AndroidCompat && window.AndroidCompat.getResumePositionMs) {
            var rMs = window.AndroidCompat.getResumePositionMs(location.href);
            if (rMs > 0 && (rMs / 1000) < (v.duration - 5)) {
              v.currentTime = rMs / 1000;
            }
          }
        }
        if (!v.paused && window.AndroidCompat && window.AndroidCompat.reportWebVideoProgress) {
          window.AndroidCompat.reportWebVideoProgress(
            location.href,
            '',
            '',
            Math.round(v.currentTime * 1000),
            Math.round(v.duration * 1000)
          );
        }
      } catch (e) {}
    }, 5000);
  }

  window.__rcStremioOnCardFocus = function(card, moveDir) {
    if (!card) return;
    stLastBoardCard = card;
    var sec = card.closest ? card.closest('.rc-st-section') : null;
    if (sec !== stActiveRowSec) {
      if (stActiveRowSec && stActiveRowSec.classList) {
        stActiveRowSec.classList.remove('rc-st-row-active');
        var prevTrack = stActiveRowSec.querySelector ? stActiveRowSec.querySelector('.rc-st-row-track') : null;
        var prevInner = prevTrack ? prevTrack.firstElementChild : null;
        if (prevTrack && !prevTrack.__rcScrollX && prevInner && prevInner.classList && prevInner.classList.contains('rc-st-row-inner')) {
          prevInner.style.transform = '';
        }
      }
      stActiveRowSec = sec;
      if (sec && sec.classList) {
        sec.classList.add('rc-st-row-active');
      }
    }
    if (sec && sec.__rcParked && typeof stHydrateSection === 'function') {
      stHydrateSection(sec);
    }
    if (sec && typeof stHydrateSection === 'function') {
      var hPrev = sec.previousElementSibling;
      if (hPrev && hPrev.__rcParked) stHydrateSection(hPrev);
      var hNext = sec.nextElementSibling;
      for (var hn = 0; hn < 3 && hNext; hn++) {
        if (hNext.__rcParked) stHydrateSection(hNext);
        hNext = hNext.nextElementSibling;
      }
    }
    var track = card.closest('.rc-st-row-track');
    if (track) {
      track.__rcLastFocusCard = card;
      var inner = track.firstElementChild;
      var useGpu = !!(inner && inner.classList && inner.classList.contains('rc-st-row-inner'));
      var curX = useGpu ? (track.__rcScrollX || 0) : track.scrollLeft;
      var idx = card.__rcIdx;
      if (typeof stEnsureTrackGeom === 'function') {
        stEnsureTrackGeom(track, inner, inner ? inner.firstElementChild : null);
      }
      var stepW = track.__rcCardStep || 256;
      var cardW = track.__rcCardW || 232;
      var viewW = track.__rcViewW || 1100;
      var cardLeft = (typeof idx === 'number' && track.__rcCardStep > 0) ? (idx * stepW) : card.offsetLeft;
      var cardWidth = (typeof idx === 'number' && cardW > 0) ? cardW : (card.offsetWidth || 232);
      var cardRight = cardLeft + cardWidth;

      if (typeof idx === 'number' && typeof stHydrateRowRange === 'function') {
        stHydrateRowRange(track, idx - 1, idx + 6, true);
      }

      var relLeft = cardLeft - curX;
      var relRight = cardRight - curX;
      var isVertOrInit = (moveDir === 'up' || moveDir === 'down' || moveDir === 'init');
      if (isVertOrInit && relLeft >= 0 && relRight <= viewW) {
        return;
      }
      var totalCards = track.__rcCardCount || (inner ? inner.children.length : 0);
      var contentW = (totalCards > 0 && track.__rcCardStep > 0)
        ? ((totalCards - 1) * stepW + cardWidth)
        : (useGpu ? inner.scrollWidth : track.scrollWidth);
      var maxX = Math.max(0, contentW - viewW);
      var newX = curX;
      if (relLeft < 0) {
        newX = Math.max(0, cardLeft);
      } else if (relRight > viewW) {
        newX = Math.min(maxX, cardRight - viewW);
      }
      newX = Math.round(newX);
      if (Math.abs(newX - curX) > 1) {
        if (useGpu) {
          track.__rcScrollX = newX;
          inner.style.transform = 'translate3d(' + (-newX) + 'px, 0, 0)';
        } else {
          track.scrollLeft = newX;
        }
        candCache = null;
      }
    }
  };

  window.__rcStremioCloseModal = function() {
    var picker = document.getElementById('rc-st-picker-modal');
    if (picker && picker.style.display !== 'none') {
      stResolveSeq++;
      stClosePickerModal();
      return true;
    }
    var search = document.getElementById('rc-st-search-modal');
    if (search && search.style.display !== 'none') {
      stCloseSearchModal();
      return true;
    }
    var settings = document.getElementById('rc-st-settings-modal');
    if (settings && settings.style.display !== 'none') {
      stCloseSettingsModal();
      return true;
    }
    return false;
  };

  window.__rcStremioActivate = function(el) {
    if (!el || !el.getAttribute) return false;
    var action = el.getAttribute('data-rc-st-action');
    if (!action) return false;

    if (action === 'open-catalog-item') {
      if (!stSettings) stLoadSettings();
      stResolveAndPlay(
        el.getAttribute('data-st-title') || '',
        el.getAttribute('data-st-type') || 'movie',
        el.getAttribute('data-st-bg') || el.getAttribute('data-st-poster') || '',
        el.getAttribute('data-st-year') || '',
        stSettings.autoPlaySingle !== false,
        el.getAttribute('data-st-id') || ''
      );
      return true;
    }
    if (action === 'resume-watch') {
      var url = stRebaseWatchUrl(el.getAttribute('data-st-url') || '');
      if (url) {
        window.__rcTzPendingMeta = {
          title: el.getAttribute('data-st-title') || '',
          poster: el.getAttribute('data-st-poster') || '',
          id: '',
          type: '',
          year: '',
          ts: Date.now()
        };
        try {
          if (window.AndroidCompat && window.AndroidCompat.setPendingWatchMeta) {
            window.AndroidCompat.setPendingWatchMeta(
              el.getAttribute('data-st-title') || '',
              el.getAttribute('data-st-poster') || ''
            );
          }
          if (window.AndroidCompat && window.AndroidCompat.beginMediaTransition) {
            window.AndroidCompat.beginMediaTransition(el.getAttribute('data-st-title') || '');
          }
        } catch (eM) {}
        if (window.__rcTizenOpenUrl) {
          window.__rcTizenOpenUrl(url, el.getAttribute('data-st-title') || '', el.getAttribute('data-st-poster') || '', '');
          return true;
        }
        stTeardownHomeForNavigation();
        window.location.href = url;
      }
      return true;
    }
    if (action === 'pick-result') {
      var pickUrl = el.getAttribute('data-st-url') || '';
      if (pickUrl) {
        try {
          var pickTitle = el.getAttribute('data-st-title') || '';
          var pickPoster = el.getAttribute('data-st-poster') || '';
          var pickId = el.getAttribute('data-st-id') || '';
          var pickType = el.getAttribute('data-st-type') || '';
          var pickYear = el.getAttribute('data-st-year') || '';
          window.__rcTzPendingMeta = {
            title: pickTitle,
            poster: pickPoster,
            id: pickId,
            type: pickType,
            year: pickYear,
            ts: Date.now()
          };
          if (window.AndroidCompat && window.AndroidCompat.setPendingWatchMetaEx) {
            window.AndroidCompat.setPendingWatchMetaEx(pickTitle, pickPoster, pickId, pickType, pickYear);
          } else if (window.AndroidCompat && window.AndroidCompat.setPendingWatchMeta) {
            window.AndroidCompat.setPendingWatchMeta(pickTitle, pickPoster);
          }
          if (window.AndroidCompat && window.AndroidCompat.beginMediaTransition) {
            window.AndroidCompat.beginMediaTransition(pickTitle);
          }
        } catch (eM2) {}
        if (window.__rcTizenOpenUrl) {
          window.__rcTizenOpenUrl(pickUrl, pickTitle, pickPoster, pickType);
          return true;
        }
        stTeardownHomeForNavigation();
        window.location.href = pickUrl;
      }
      return true;
    }
    if (action === 'open-search') {
      stOpenSearchModal('');
      return true;
    }
    if (action === 'close-search') {
      stCloseSearchModal();
      return true;
    }
    if (action === 'open-url-browser') {
      var bUrl = el.getAttribute('data-st-url') || '';
      if (bUrl && window.__rcTizenOpenInBrowser) {
        window.__rcTizenOpenInBrowser(bUrl);
      }
      return true;
    }
    if (action === 'open-url-direct') {
      var dUrl = el.getAttribute('data-st-url') || '';
      if (dUrl) {
        stTeardownHomeForNavigation();
        window.location.href = dUrl;
      }
      return true;
    }
    if (action === 'close-picker') {
      stResolveSeq++;
      stClosePickerModal();
      return true;
    }
    if (action === 'kbd-key') {
      var k = el.getAttribute('data-st-key') || '';
      if (k === 'ESPACO') {
        if (stSearchQuery.length > 0 && stSearchQuery.charAt(stSearchQuery.length - 1) !== ' ') stSearchQuery += ' ';
      } else if (k === 'APAGAR') {
        stSearchQuery = stSearchQuery.slice(0, -1);
      } else {
        stSearchQuery += k.toLowerCase();
      }
      stUpdateSearchDisplay();
      return true;
    }
    if (action === 'search-input') {
      var inpAct = document.getElementById('rc-st-search-input');
      if (inpAct) {
        stSearchQuery = inpAct.value || '';
        var qInp = String(stSearchQuery || '').trim();
        if (document.activeElement === inpAct && qInp.length >= 2) {
          try { inpAct.blur(); } catch (eB) {}
          var smInp = document.getElementById('rc-st-search-modal');
          if (smInp) smInp.style.display = 'none';
          stResolveAndPlay(qInp, 'search', '', '', false);
        } else {
          try { inpAct.focus(); } catch (eF) {}
        }
      }
      return true;
    }
    if (action === 'search-clear') {
      stSearchQuery = '';
      stUpdateSearchDisplay();
      var inpClr = document.getElementById('rc-st-search-input');
      if (inpClr) {
        setFocus(inpClr, '');
        try { inpClr.focus(); } catch (eFc) {}
      }
      return true;
    }
    if (action === 'search-submit') {
      var inpSub = document.getElementById('rc-st-search-input');
      if (inpSub) {
        stSearchQuery = inpSub.value || stSearchQuery || '';
        try { inpSub.blur(); } catch (eBs) {}
      }
      var q = String(stSearchQuery || '').trim();
      if (q.length >= 2) {
        var sm = document.getElementById('rc-st-search-modal');
        if (sm) sm.style.display = 'none';
        stResolveAndPlay(q, 'search', '', '', false);
      } else if (inpSub) {
        setFocus(inpSub, '');
        try { inpSub.focus(); } catch (eFs) {}
      }
      return true;
    }
    if (action === 'open-tv') {
      if (stTvNavPending) return true;
      var tvUrl = stFindTvChannelUrl();
      stTvNavPending = true;
      setTimeout(function() { stTvNavPending = false; }, 5000);
      try {
        if (window.AndroidCompat && window.AndroidCompat.beginMediaTransition) {
          window.AndroidCompat.beginMediaTransition('Canais TV');
        }
      } catch (eTv) {}
      if (window.__rcTizenOpenUrl) {
        stTvNavPending = false;
        window.__rcTizenOpenUrl(tvUrl, 'Canais TV', '', 'tv');
        return true;
      }
      stTeardownHomeForNavigation();
      window.location.href = tvUrl;
      return true;
    }
    if (action === 'rail-home') {
      animateCameraTo(null, 0);
      var firstCard = document.querySelector('#rc-st-cw-track .rc-st-card') || document.querySelector('#rc-st-main .rc-st-card');
      if (firstCard) setFocus(firstCard, 'init');
      return true;
    }
    if (action === 'open-settings') {
      stOpenSettingsModal();
      return true;
    }
    if (action === 'close-settings') {
      stCloseSettingsModal();
      return true;
    }
    if (action === 'setting-row') {
      stCycleSettingRow(el, 1);
      return true;
    }
    if (action === 'classic-home') {
      if (location.protocol === 'file:') {
        var siteUrl = rcOrigin() + '/';
        if (window.__rcTizenOpenInBrowser) {
          window.__rcTizenOpenInBrowser(siteUrl);
        } else {
          window.location.href = siteUrl;
        }
        return true;
      }
      try { sessionStorage.setItem('rc_classic_home', '1'); } catch (eS) {}
      stTeardownHomeForNavigation();
      location.reload();
      return true;
    }
    if (action === 'stremio-home') {
      try { sessionStorage.setItem('rc_classic_home', '0'); } catch (eS2) {}
      var rb = document.getElementById('rc-st-restore-btn');
      if (rb) rb.remove();
      stBuildHomeDom();
      return true;
    }
    return false;
  };

  function stDrainRenderQueue() {
    stRenderDrainTimer = 0;
    if (stRenderQueue.length === 0) return;
    var head = stRenderQueue[0];
    var now = Date.now();
    if ((now - stLastMoveTs) < 40 && (now - head.enqAt) < 120) {
      stRenderDrainTimer = setTimeout(stDrainRenderQueue, 40);
      return;
    }
    var item = stRenderQueue.shift();
    try {
      var metas = JSON.parse(item.json || '[]');
      if (!Array.isArray(metas) && metas && Array.isArray(metas.metas)) {
        metas = metas.metas;
      }
      stCatalogData[item.id] = Array.isArray(metas) ? metas : [];
      stRenderCatalogRow(item.id, stCatalogData[item.id]);
    } catch (e) {
      stRenderCatalogRow(item.id, []);
    }
    if (stRenderQueue.length > 0) {
      stRenderDrainTimer = setTimeout(stDrainRenderQueue, 24);
    }
  }

  function stScheduleRenderDrain() {
    if (!stRenderDrainTimer) {
      stRenderDrainTimer = setTimeout(stDrainRenderQueue, 16);
    }
  }

  window.__rcStremioOnCatalogData = function(rowId, jsonStr) {
    stRenderQueue.push({ id: rowId, json: jsonStr, enqAt: Date.now() });
    stScheduleRenderDrain();
  };

  window.__rcStremioRefreshCw = function() {
    if (document.getElementById('rc-stremio-home')) {
      stRenderContinueWatching();
    }
  };

  document.addEventListener('click', function(ev) {
    var tgt = ev.target && ev.target.closest ? ev.target.closest('[data-rc-st-action]') : null;
    if (tgt && window.__rcStremioActivate) {
      ev.preventDefault();
      var nowCk = Date.now();
      if (window.__rcTzLastOkAt && (nowCk - window.__rcTzLastOkAt) < 150) return;
      window.__rcTzLastOkAt = nowCk;
      window.__rcStremioActivate(tgt);
    }
  }, true);

  try {
    window.addEventListener('pagehide', function() {
      if (document.getElementById('rc-stremio-home')) {
        stTeardownHomeForNavigation();
      }
    });
  } catch (ePh) {}

  try {
    window.addEventListener('pageshow', function() {
      stTvNavPending = false;
      if (stIsHomePage() && !stClassicForced()) {
        var stRoot = document.getElementById('rc-stremio-home');
        if (stRoot && stMountedCount === 0) {
          stRoot.remove();
          stBuildHomeDom();
        } else if (stRoot) {
          stRenderContinueWatching();
        }
      } else {
        stSyncWatchPageMeta();
      }
    });
  } catch (ePs) {}

  if (stIsHomePage()) {
    try { window.addEventListener('unload', function() {}); } catch (eUnl) {}
    if (stClassicForced()) {
      stInjectClassicRestoreButton();
    } else {
      stBuildHomeDom();
    }
  } else {
    stSyncWatchPageMeta();
    stAttachWebVideoProgressLoop();
  }
})();

/* ===== Tizen In-App Episode Picker, TV Channels, Subtitles & Fullscreen Player (OTA v30) ===== */
(function() {
  if (window.__rcTzAppInstalled) return;
  window.__rcTzAppInstalled = true;

  var TZ_OTA_VER = 39;
  window.__rcTizenOtaVersion = TZ_OTA_VER;
  var TZ_PRIMARY_ORIGIN = 'https://www.redecanais.am';
  var TZ_FALLBACK_ORIGIN = 'https://radar-do-litoral.pages.dev';
  var TZ_DEFAULT_ORIGIN = TZ_PRIMARY_ORIGIN;
  var TZ_DEAD_HOSTS = [
    'redecanais.ng', 'redecanais.ge', 'redecanais.bi', 'redecanais.to', 'redecanais.la',
    'redecanais.gs', 'redecanais.ps', 'redecanais.ee', 'redecanais.cz',
    'redecanais.vg', 'redecanais.bz', 'redecanais.fi'
  ];

  function tzIsDeadOrigin(url) {
    var low = String(url || '').toLowerCase();
    for (var i = 0; i < TZ_DEAD_HOSTS.length; i++) {
      if (low.indexOf(TZ_DEAD_HOSTS[i]) !== -1) return true;
    }
    return false;
  }

  function tzRebaseIfDead(url) {
    var s = String(url || '').trim();
    if (!s) return s;
    var live = window.__rcTizenOrigin || TZ_DEFAULT_ORIGIN;
    if (tzIsDeadOrigin(s)) {
      var m = s.match(/^https?:\/\/[^\/]+(\/.*)?$/i);
      return live + (m && m[1] ? m[1] : '/');
    }
    return s;
  }

  function tzSwapMirror(url) {
    var s = String(url || '').trim();
    if (!s) return '';
    var m = s.match(/^https?:\/\/([^\/]+)(\/.*)?$/i);
    if (!m) return '';
    var host = m[1].toLowerCase();
    var path = m[2] || '/';
    if (host.indexOf('radar-do-litoral.pages.dev') !== -1) {
      return TZ_PRIMARY_ORIGIN + path;
    }
    if (host.indexOf('redecanais.') !== -1) {
      return TZ_FALLBACK_ORIGIN + path;
    }
    return '';
  }

  function tzSaveLiveMirror(url) {
    try {
      var s = String(url || '');
      if (s.toLowerCase().indexOf('https://radar-do-litoral.pages.dev') === 0) {
        window.__rcTizenOrigin = TZ_PRIMARY_ORIGIN;
        return;
      }
      var m = s.match(/^(https?:\/\/(?:www\.)?redecanais\.[a-z0-9-]{2,15})(?:\/|$)/i);
      if (m && m[1]) {
        var orig = m[1].toLowerCase().replace(/^http:\/\//, 'https://');
        if (orig.indexOf('://redecanais.') !== -1) {
          orig = orig.replace('://redecanais.', '://www.redecanais.');
        }
        if (!tzIsDeadOrigin(orig)) {
          window.__rcTizenOrigin = orig;
        }
      }
    } catch (e) {}
  }

  var TZ_HIST_KEY = 'rc_tz_watch_history';
  var TZ_TH_KEY = 'rc_tz_thresholds';
  var TZ_EP_MAP_KEY = 'rc_tz_ep_next_map_v1';
  var TZ_EP_MAP_MAX = 300;
  var tzCurPageNextEp = null;
  var tzPrefetchSeq = 0;
  var tzPrefetchedEp = null;
  var tzPrefetchStartedForKey = '';

  function tzReadJsonLocal(k, fb) {
    try {
      var r = localStorage.getItem(k);
      return r ? JSON.parse(r) : fb;
    } catch (e) { return fb; }
  }
  function tzWriteJsonLocal(k, v) {
    try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) {}
  }
  function tzNormHistKey(u) {
    var s = String(u || '').replace(/^\s+|\s+$/g, '');
    if (!s) return '';
    var m = s.match(/^https?:\/\/[^\/]+(\/[^?#]*)?(\?[^#]*)?/i);
    if (m) {
      var p = (m[1] || '/').replace(/\/+$/, '') || '/';
      var q = m[2] || '';
      return p + q;
    }
    return s;
  }
  function tzAdvanceHistoryToNext(completedUrl, nextUrl, nextTitle, poster) {
    var nextKey = tzNormHistKey(nextUrl);
    if (!nextKey) return;
    var oldKey = tzNormHistKey(completedUrl);
    var list = tzReadJsonLocal(TZ_HIST_KEY, []);
    if (!Array.isArray(list)) list = [];
    var inheritedPoster = String(poster || '').replace(/^\s+|\s+$/g, '');
    var existingNext = null;
    var nextList = [];
    for (var i = 0; i < list.length; i++) {
      var it = list[i];
      if (!it) continue;
      var ik = it.key ? tzNormHistKey(it.key) : tzNormHistKey(it.url);
      if (oldKey && (it.url === completedUrl || ik === oldKey)) {
        if (!inheritedPoster && it.poster) inheritedPoster = it.poster;
        continue;
      }
      if (it.url === nextUrl || ik === nextKey) {
        if (!existingNext) existingNext = it;
        continue;
      }
      nextList.push(it);
    }
    if (!inheritedPoster && existingNext && existingNext.poster) inheritedPoster = existingNext.poster;
    var cleanNextTitle = String(nextTitle || '').replace(/^\s+|\s+$/g, '');
    nextList.unshift({
      key: nextKey,
      url: nextUrl,
      title: cleanNextTitle || (existingNext && existingNext.title) || 'Pr\u00f3ximo epis\u00f3dio',
      poster: inheritedPoster,
      positionMs: (existingNext && existingNext.positionMs) ? existingNext.positionMs : 0,
      durationMs: (existingNext && existingNext.durationMs) ? existingNext.durationMs : 0,
      progressPct: (existingNext && existingNext.progressPct) ? existingNext.progressPct : 0,
      updatedAt: Date.now()
    });
    if (nextList.length > 200) nextList.length = 200;
    tzWriteJsonLocal(TZ_HIST_KEY, nextList);
  }
  function tzSaveEpNextMap(items, seriesTitle, poster, listUrl) {
    if (!items || items.length < 2) return;
    var map = tzReadJsonLocal(TZ_EP_MAP_KEY, {}) || {};
    var cleanSeries = String(seriesTitle || '').replace(/^\s+|\s+$/g, '');
    var cleanPoster = String(poster || '').replace(/^\s+|\s+$/g, '');
    var cleanList = String(listUrl || '').replace(/^\s+|\s+$/g, '');
    for (var i = 0; i < items.length - 1; i++) {
      var cur = items[i];
      var nxt = items[i + 1];
      if (!cur || !nxt || !cur.url || !nxt.url) continue;
      var ck = tzNormHistKey(cur.url);
      if (!ck) continue;
      delete map[ck];
      map[ck] = {
        nextUrl: nxt.url,
        nextTitle: nxt.title || ('Epis\u00f3dio ' + (i + 2)),
        seriesTitle: cleanSeries,
        poster: cleanPoster,
        listUrl: cleanList,
        nextIdx: i + 1
      };
    }
    var keys = Object.keys(map);
    if (keys.length > TZ_EP_MAP_MAX) {
      for (var d = 0; d < keys.length - TZ_EP_MAP_MAX; d++) {
        delete map[keys[d]];
      }
    }
    tzWriteJsonLocal(TZ_EP_MAP_KEY, map);
  }
  function tzBuildNextEpFromWatchDoc(doc, pageUrl, fallbackTitle, fallbackPoster) {
    if (!doc || !pageUrl) return null;
    var curKey = tzNormHistKey(pageUrl);
    var curPath = curKey.toLowerCase();
    var cm = curPath.match(/^\/([a-z0-9-]+?)-(?:(\d+)a?-temporada|temporada-(\d+)|s(\d+))-(?:episodio-|ep-?|e)(\d+)/i);
    if (!cm) return null;
    var slug = cm[1];
    var curSeason = parseInt(cm[2] || cm[3] || cm[4] || '1', 10) || 1;
    var curEp = parseInt(cm[5] || '0', 10) || 0;
    if (!curEp) return null;
    var wantLeg = curPath.indexOf('legendad') !== -1;
    var wantDub = curPath.indexOf('dublad') !== -1;
    var anchors = doc.querySelectorAll('a[href]');
    var byKey = {};
    for (var i = 0; i < anchors.length; i++) {
      var a = anchors[i];
      var rawHref = a.getAttribute('href') || '';
      if (!rawHref || rawHref.charAt(0) === '#' || rawHref.indexOf('javascript:') === 0) continue;
      var abs = tzRebaseIfDead(tzAbsUrl(rawHref, pageUrl));
      var p = tzNormHistKey(abs).toLowerCase();
      if (wantLeg && p.indexOf('dublad') !== -1) continue;
      if (wantDub && p.indexOf('legendad') !== -1) continue;
      var em = p.match(/^\/([a-z0-9-]+?)-(?:(\d+)a?-temporada|temporada-(\d+)|s(\d+))-(?:episodio-|ep-?|e)(\d+)/i);
      if (!em || em[1] !== slug) continue;
      var sn = parseInt(em[2] || em[3] || em[4] || '1', 10) || 1;
      var epn = parseInt(em[5] || '0', 10) || 0;
      if (!epn) continue;
      var sk = sn + ':' + epn;
      var lbl = (a.textContent || a.getAttribute('title') || '').replace(/\s+/g, ' ').trim();
      if (!byKey[sk] || (lbl && !byKey[sk].title)) {
        byKey[sk] = {
          url: abs,
          season: sn,
          ep: epn,
          title: lbl || (sn + '\u00aa Temp \u2022 Epis\u00f3dio ' + (epn < 10 ? '0' : '') + epn)
        };
      }
    }
    var eps = [];
    for (var k in byKey) {
      if (Object.prototype.hasOwnProperty.call(byKey, k)) eps.push(byKey[k]);
    }
    if (eps.length < 2) return null;
    eps.sort(function(x, y) { return x.season !== y.season ? x.season - y.season : x.ep - y.ep; });
    var seriesHint = String(fallbackTitle || '').split(/\s*[-\u2022]\s*(?:\d+\s*[\u00aa\u00ba\u00b0]?\s*temp|temporada|epis[o\u00f3]dio|ep\b)/i)[0].replace(/^\s+|\s+$/g, '');
    tzSaveEpNextMap(eps, seriesHint, fallbackPoster || '', '');
    for (var ei = 0; ei < eps.length; ei++) {
      if (eps[ei].season === curSeason && eps[ei].ep === curEp && ei + 1 < eps.length) {
        return {
          url: eps[ei + 1].url,
          title: eps[ei + 1].title,
          seriesTitle: seriesHint,
          poster: fallbackPoster || '',
          listUrl: '',
          nextIdx: -1
        };
      }
    }
    return null;
  }

  // Upgrade origin to radar-do-litoral.pages.dev (unless user explicitly selected redecanais.ng),
  // register TV remote keys via OTA, enable JS vertical scrolling, disable start/end CW removal,
  // and free old catalog caches
  try {
    var mirrorPref = '';
    try { mirrorPref = localStorage.getItem('rc_tz_mirror_pref') || ''; } catch (eMp) {}
    window.__rcTizenOrigin = (mirrorPref === 'radar') ? TZ_FALLBACK_ORIGIN : TZ_PRIMARY_ORIGIN;
    if (window.tizen && window.tizen.tvinputdevice) {
      var tzKeys = ['ChannelUp', 'ChannelDown', 'MediaRewind', 'MediaFastForward', 'MediaStop', 'MediaPlay', 'MediaPause', 'MediaPlayPause', 'ColorF0Red', 'ColorF1Green', 'ColorF2Yellow', 'ColorF3Blue'];
      for (var tk = 0; tk < tzKeys.length; tk++) {
        try { window.tizen.tvinputdevice.registerKey(tzKeys[tk]); } catch (eRk) {}
      }
    }
    if (window.AndroidCompat) {
      delete window.AndroidCompat.smoothScrollTo;
      delete window.AndroidCompat.cancelSmoothScroll;
      window.AndroidCompat.getOtaVersionLabel = function() {
        return 'Tizen (OTA v' + TZ_OTA_VER + ')';
      };
      // Override bundled index.html shim so legacy .wgt installs never remove items (no start/end tolerance)
      window.AndroidCompat.reportWebVideoProgress = function(url, title, poster, posMs, durMs) {
        var key = tzNormHistKey(url);
        if (!key || typeof posMs !== 'number' || !isFinite(posMs) || posMs < 0) return;
        var list = tzReadJsonLocal(TZ_HIST_KEY, []);
        if (!Array.isArray(list)) list = [];
        var prev = null;
        var nextList = [];
        for (var hi = 0; hi < list.length; hi++) {
          var it = list[hi];
          if (!it) continue;
          if (it.url === url || (it.key && (it.key === key || tzNormHistKey(it.key) === key)) || tzNormHistKey(it.url) === key) {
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
        var ratio = saveDur > 0 ? (savePos / saveDur) : 0;
        var cleanTitle = String(title || '').replace(/^\s+|\s+$/g, '');
        var cleanPoster = String(poster || '').replace(/^\s+|\s+$/g, '');
        nextList.unshift({
          key: key,
          url: url,
          title: cleanTitle || (prev && prev.title) || 'Continuar',
          poster: cleanPoster || (prev && prev.poster) || '',
          positionMs: savePos,
          durationMs: saveDur,
          progressPct: saveDur > 0 ? Math.min(99, Math.round(ratio * 100)) : 0,
          updatedAt: Date.now()
        });
        if (nextList.length > 200) nextList.length = 200;
        tzWriteJsonLocal(TZ_HIST_KEY, nextList);
      };
      window.AndroidCompat.getResumePositionMs = function(url) {
        var key = tzNormHistKey(url);
        if (!key) return 0;
        var list = tzReadJsonLocal(TZ_HIST_KEY, []);
        if (!Array.isArray(list)) return 0;
        for (var hi = 0; hi < list.length; hi++) {
          var it = list[hi];
          if (!it) continue;
          if (it.url === url || (it.key && (it.key === key || tzNormHistKey(it.key) === key)) || tzNormHistKey(it.url) === key) {
            var pos = it.positionMs || 0;
            var dur = it.durationMs || 0;
            if (dur > 0 && pos >= dur - 5000) return 0;
            return pos > 5000 ? Math.max(0, pos - 5000) : 0;
          }
        }
        return 0;
      };
      window.AndroidCompat.getWatchThresholdsJson = function() {
        return JSON.stringify({ minMinutes: 0, completePct: 0 });
      };
      window.AndroidCompat.setWatchThresholds = function() {
        tzWriteJsonLocal(TZ_TH_KEY, { minMinutes: 0, completePct: 0 });
      };
    }
    if (document.documentElement) {
      document.documentElement.classList.add('rc-tz-gpu-home');
      document.documentElement.style.overflowX = 'hidden';
      document.documentElement.style.overflowY = 'hidden';
      document.documentElement.style.height = '100vh';
    }
    if (document.body) {
      document.body.style.overflowX = 'hidden';
      document.body.style.overflowY = 'hidden';
      document.body.style.height = '100vh';
    }
    try { window.scrollTo(0, 0); } catch (eZ) {}
    var toDel = [];
    for (var kIdx = 0; kIdx < localStorage.length; kIdx++) {
      var kName = localStorage.key(kIdx);
      if (kName && kName.indexOf('rc_tz_cat_') === 0) toDel.push(kName);
    }
    for (var dIdx = 0; dIdx < toDel.length; dIdx++) {
      localStorage.removeItem(toDel[dIdx]);
    }
  } catch (eInit) {}

  function tzSetVisible(el, displayMode) {
    if (!el) return;
    if (displayMode && displayMode !== 'none') {
      el.classList.add('rc-tz-open');
      try { el.style.setProperty('display', displayMode, 'important'); } catch (e) { el.style.display = displayMode; }
    } else {
      el.classList.remove('rc-tz-open');
      try { el.style.setProperty('display', 'none', 'important'); } catch (e) { el.style.display = 'none'; }
    }
  }

  function tzInjectStyle() {
    if (document.getElementById('rc-tz-runtime-style')) return;
    var css = '' +
      'html.rc-tz-gpu-home.rc-stremio-active,html.rc-tz-gpu-home.rc-stremio-active body{overflow:hidden !important;height:100vh !important;background:#0e0c21 !important;}' +
      'html.rc-tz-gpu-home.rc-stremio-active #rc-stremio-home{position:relative !important;height:100vh !important;min-height:100vh !important;overflow:hidden !important;background:#0e0c21 !important;padding-bottom:0 !important;}' +
      'html.rc-tz-gpu-home.rc-stremio-active #rc-st-main{position:relative !important;will-change:transform;transform:translate3d(0,0,0);transition:transform 0.22s cubic-bezier(0.22,1,0.36,1);padding-bottom:140px !important;backface-visibility:hidden;-webkit-backface-visibility:hidden;}' +
      'html.rc-tz-gpu-home.rc-stremio-active .rc-st-section{contain:layout style;}' +
      'html.rc-tz-gpu-home.rc-stremio-active .rc-st-row-track{contain:layout style;}' +
      'html.rc-tz-gpu-home.rc-stremio-active .rc-st-poster-wrap,html.rc-tz-gpu-home.rc-stremio-active .rc-st-poster{backface-visibility:hidden;-webkit-backface-visibility:hidden;}' +
      '[tabindex="0"]:focus,[data-rc-focus="1"]:focus,.rc-tz-ep-item:focus,.rc-tz-sub-p-item:focus,.rc-tz-err-btn:focus,#rc-tz-player-overlay:focus{outline:none !important;}' +
      '.rc-st-search-input{flex:1;width:100%;box-sizing:border-box;background:rgba(255,255,255,0.10);border:3px solid rgba(255,255,255,0.18);border-radius:999px;padding:15px 24px;font-size:22px;font-weight:500;color:#fff;outline:none;min-height:58px;}' +
      '.rc-st-search-input[data-rc-focus="1"],.rc-st-search-input:focus{border-color:#fff !important;background:rgba(255,255,255,0.16) !important;}' +
      '.rc-st-search-actions{margin-top:16px;margin-bottom:10px;}' +
      '.rc-st-search-hint{margin-top:8px;font-size:16px;color:rgba(255,255,255,0.56);}' +
      'html.rc-stremio-active body > #rc-tz-loading-overlay,' +
      'html.rc-stremio-active body > #rc-tz-ep-overlay,' +
      'html.rc-stremio-active body > #rc-tz-error-overlay,' +
      'html.rc-stremio-active body > #rc-tz-player-overlay,' +
      'html.rc-stremio-active body > #rc-tizen-toast{display:none !important;}' +
      'html.rc-stremio-active body > #rc-tz-loading-overlay.rc-tz-open#rc-tz-loading-overlay#rc-tz-loading-overlay#rc-tz-loading-overlay#rc-tz-loading-overlay#rc-tz-loading-overlay#rc-tz-loading-overlay,' +
      'html.rc-stremio-active body > #rc-tz-ep-overlay.rc-tz-open#rc-tz-ep-overlay#rc-tz-ep-overlay#rc-tz-ep-overlay#rc-tz-ep-overlay#rc-tz-ep-overlay#rc-tz-ep-overlay,' +
      'html.rc-stremio-active body > #rc-tz-error-overlay.rc-tz-open#rc-tz-error-overlay#rc-tz-error-overlay#rc-tz-error-overlay#rc-tz-error-overlay#rc-tz-error-overlay#rc-tz-error-overlay{display:flex !important;}' +
      'html.rc-stremio-active body > #rc-tz-player-overlay.rc-tz-open#rc-tz-player-overlay#rc-tz-player-overlay#rc-tz-player-overlay#rc-tz-player-overlay#rc-tz-player-overlay#rc-tz-player-overlay,' +
      'html.rc-stremio-active body > #rc-tizen-toast.rc-tz-open#rc-tizen-toast#rc-tizen-toast#rc-tizen-toast#rc-tizen-toast#rc-tizen-toast#rc-tizen-toast{display:block !important;}' +
      '#rc-tizen-toast{z-index:2147483645 !important;}' +
      '#rc-tz-loading-overlay,#rc-tz-ep-overlay,#rc-tz-error-overlay,#rc-tz-player-overlay{' +
        'position:fixed;top:0;left:0;right:0;bottom:0;width:100%;height:100%;' +
        'box-sizing:border-box;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Arial,sans-serif;' +
        'color:#fff;margin:0;padding:0;display:none;}' +
      '#rc-tz-loading-overlay{background:rgba(14,12,33,0.98);z-index:2147483600;' +
        'align-items:center;justify-content:center;flex-direction:column;text-align:center;padding:32px;}' +
      '.rc-tz-spinner{width:56px;height:56px;border:5px solid rgba(123,91,245,0.28);' +
        'border-top-color:#7b5bf5;border-radius:50%;animation:rcTzSpin 0.85s linear infinite;margin-bottom:20px;}' +
      '@keyframes rcTzSpin{from{transform:rotate(0deg);}to{transform:rotate(360deg);}}' +
      '.rc-tz-load-title{font-size:28px;font-weight:700;color:#fff;margin-bottom:8px;}' +
      '.rc-tz-load-sub{font-size:19px;color:#b8b3d8;max-width:78%;}' +
      '.rc-tz-load-hint{font-size:15px;color:#7e79a3;margin-top:22px;}' +
      '#rc-tz-ep-overlay{background:#0e0c21;z-index:2147483610;flex-direction:column;padding:36px 56px 28px 56px;}' +
      '.rc-tz-ep-header{display:flex;align-items:center;justify-content:space-between;' +
        'margin-bottom:18px;border-bottom:1px solid rgba(255,255,255,0.14);padding-bottom:14px;}' +
      '.rc-tz-ep-title{font-size:30px;font-weight:700;color:#fff;overflow:hidden;' +
        'text-overflow:ellipsis;white-space:nowrap;max-width:65%;}' +
      '.rc-tz-ep-hint{font-size:16px;color:#9c98c2;white-space:nowrap;margin-left:20px;}' +
      '.rc-tz-ep-list{flex:1;overflow-y:auto;padding-right:8px;}' +
      '.rc-tz-ep-item{display:flex;align-items:center;justify-content:space-between;' +
        'padding:16px 22px;margin-bottom:8px;background:rgba(255,255,255,0.06);' +
        'border:2px solid transparent;border-radius:10px;font-size:21px;color:#e6e4f5;cursor:pointer;}' +
      '.rc-tz-ep-item.is-focused{background:#7b5bf5;border-color:#fff;color:#fff;font-weight:700;}' +
      '.rc-tz-ep-badge{font-size:14px;padding:4px 12px;border-radius:6px;' +
        'background:rgba(0,0,0,0.38);color:#fff;margin-left:16px;white-space:nowrap;}' +
      '#rc-tz-error-overlay{background:rgba(14,12,33,0.98);z-index:2147483640;' +
        'align-items:center;justify-content:center;flex-direction:column;text-align:center;padding:48px;}' +
      '.rc-tz-err-box{max-width:760px;background:#181534;border:1px solid #7b5bf5;' +
        'border-radius:14px;padding:34px 40px;box-sizing:border-box;}' +
      '.rc-tz-err-title{font-size:28px;font-weight:700;color:#fff;margin-bottom:12px;}' +
      '.rc-tz-err-msg{font-size:19px;line-height:1.45;color:#cbc7e6;margin-bottom:26px;}' +
      '.rc-tz-err-btns{display:flex;align-items:center;justify-content:center;flex-wrap:wrap;}' +
      '.rc-tz-err-btn{font-size:19px;font-weight:600;padding:13px 26px;margin:6px 8px;' +
        'border-radius:10px;background:rgba(255,255,255,0.10);border:2px solid transparent;color:#fff;cursor:pointer;}' +
      '.rc-tz-err-btn.is-focused{background:#7b5bf5;border-color:#fff;transform:scale(1.04);}' +
      '#rc-tz-player-overlay{background:#000;z-index:2147483630;}' +
      '#rc-tz-player-media{position:absolute;top:0;left:0;right:0;bottom:0;width:100%;height:100%;background:#000;}' +
      '#rc-tz-player-video,#rc-tz-player-frame{position:absolute;top:0;left:0;width:100%;height:100%;border:0;background:#000;}' +
      '#rc-tz-player-video{object-fit:contain;}' +
      '#rc-tz-player-spinner{position:absolute;top:50%;left:50%;margin:-28px 0 0 -28px;display:none;z-index:2147483635;}' +
      '#rc-tz-player-hud-top{position:absolute;top:0;left:0;right:0;padding:20px 28px;' +
        'background:linear-gradient(to bottom,rgba(0,0,0,0.82),rgba(0,0,0,0));' +
        'display:flex;align-items:center;justify-content:space-between;z-index:2147483636;' +
        'pointer-events:none;transition:opacity 0.25s ease;}' +
      '#rc-tz-player-hud-bot{position:absolute;bottom:0;left:0;right:0;padding:24px 28px 22px 28px;' +
        'background:linear-gradient(to top,rgba(0,0,0,0.88),rgba(0,0,0,0));' +
        'z-index:2147483636;pointer-events:none;transition:opacity 0.25s ease;}' +
      '.rc-tz-hud-hidden{opacity:0 !important;}' +
      '.rc-tz-hud-title{font-size:22px;font-weight:700;color:#fff;max-width:65%;' +
        'overflow:hidden;text-overflow:ellipsis;white-space:nowrap;}' +
      '.rc-tz-hud-badge{font-size:15px;padding:6px 14px;border-radius:7px;' +
        'background:rgba(14,12,33,0.85);border:1px solid #7b5bf5;color:#fff;white-space:nowrap;}' +
      '.rc-tz-prog-bg{width:100%;height:7px;background:rgba(255,255,255,0.22);border-radius:4px;overflow:hidden;margin-bottom:10px;}' +
      '.rc-tz-prog-fill{height:100%;width:0%;background:#7b5bf5;border-radius:4px;}' +
      '.rc-tz-hud-row{display:flex;align-items:center;justify-content:space-between;font-size:16px;color:#e6e4f5;}' +
      '.rc-tz-hud-toast{position:absolute;top:50%;left:50%;transform:translate(-50%,-50%);' +
        'background:rgba(14,12,33,0.92);border:1px solid #7b5bf5;color:#fff;' +
        'padding:14px 28px;border-radius:10px;font-size:22px;font-weight:700;display:none;z-index:2147483638;pointer-events:none;}' +
      '.rc-tz-hud-badges{display:flex;align-items:center;flex-shrink:0;}' +
      '.rc-tz-hud-badges .rc-tz-hud-badge{margin-left:10px;}' +
      '#rc-tz-sub-layer{position:absolute;left:4%;right:4%;bottom:40px;text-align:center;' +
        'z-index:2147483634;pointer-events:none;transition:bottom 0.2s ease;}' +
      '#rc-tz-player-overlay.rc-tz-hud-open #rc-tz-sub-layer{bottom:112px;}' +
      '#rc-tz-sub-text{display:none;background:rgba(0,0,0,0.84);color:#fff;' +
        'font-size:34px;font-weight:700;line-height:1.38;padding:8px 18px;' +
        'border-radius:0 !important;box-sizing:border-box;' +
        'text-shadow:0 2px 4px rgba(0,0,0,0.95);white-space:pre-line;max-width:94%;}' +
      '#rc-tz-sub-picker{position:absolute;right:28px;bottom:108px;width:360px;max-height:460px;' +
        'background:rgba(14,12,33,0.96);border:1px solid #7b5bf5;border-radius:10px;' +
        'padding:16px 16px 12px 16px;box-sizing:border-box;display:none;flex-direction:column;z-index:2147483639;}' +
      '.rc-tz-sub-p-title{font-size:19px;font-weight:700;color:#fff;margin-bottom:10px;' +
        'padding-bottom:8px;border-bottom:1px solid rgba(255,255,255,0.14);display:flex;justify-content:space-between;align-items:center;}' +
      '.rc-tz-sub-p-list{overflow-y:auto;max-height:360px;}' +
      '.rc-tz-sub-p-item{padding:10px 14px;margin-bottom:5px;border-radius:7px;' +
        'font-size:17px;color:#e6e4f5;background:rgba(255,255,255,0.06);border:2px solid transparent;' +
        'display:flex;align-items:center;justify-content:space-between;cursor:pointer;}' +
      '.rc-tz-sub-p-item.is-focused{background:#7b5bf5;border-color:#fff;color:#fff;font-weight:700;}' +
      '.rc-tz-sub-p-item.is-active .rc-tz-sub-p-mark{color:#a7ff83;font-weight:700;}' +
      '.rc-tz-sub-p-hint{font-size:13px;color:#9c98c2;margin-top:6px;text-align:center;}' +
      '#rc-tz-intro-popup{position:absolute;right:44px;bottom:44px;width:330px;' +
        'background:rgba(14,12,33,0.94);border:1px solid rgba(255,255,255,0.28);border-radius:10px;' +
        'padding:14px 16px 14px 16px;box-sizing:border-box;display:none;flex-direction:column;' +
        'z-index:2147483637;box-shadow:0 10px 28px rgba(0,0,0,0.65);transition:bottom 0.2s ease;}' +
      '#rc-tz-player-overlay.rc-tz-hud-open #rc-tz-intro-popup{bottom:120px;}' +
      '.rc-tz-intro-kicker{font-size:11px;font-weight:800;letter-spacing:1.4px;color:#b4a2ff;text-transform:uppercase;margin-bottom:4px;}' +
      '.rc-tz-intro-title{font-size:18px;font-weight:700;color:#fff;margin-bottom:10px;}' +
      '.rc-tz-intro-bar-bg{width:100%;height:5px;background:rgba(255,255,255,0.2);border-radius:3px;overflow:hidden;margin-bottom:12px;}' +
      '.rc-tz-intro-bar-fill{height:100%;width:100%;background:#7b5bf5;border-radius:3px;transition:width 0.95s linear;}' +
      '.rc-tz-intro-btns{display:flex;align-items:center;}' +
      '.rc-tz-intro-btn{flex:1;padding:10px 10px;border-radius:7px;font-size:15px;font-weight:700;' +
        'color:#fff;background:rgba(42,40,68,0.92);border:2px solid rgba(255,255,255,0.16);' +
        'text-align:center;cursor:pointer;outline:none !important;transition:transform 0.12s ease,background 0.12s ease;}' +
      '.rc-tz-intro-btn:first-child{margin-right:10px;}' +
      '.rc-tz-intro-btn.is-focused{background:#7b5bf5;border-color:#fff;transform:scale(1.04);}';
    var st = document.createElement('style');
    st.id = 'rc-tz-runtime-style';
    st.textContent = css;
    (document.head || document.documentElement).appendChild(st);
  }

  function tzToast(msg, ms) {
    try {
      var el = document.getElementById('rc-tizen-toast');
      if (!el) return;
      el.textContent = msg;
      tzSetVisible(el, 'block');
      clearTimeout(el.__t);
      el.__t = setTimeout(function() { tzSetVisible(el, 'none'); }, ms || 3000);
    } catch (e) {}
  }

  tzInjectStyle();
  tzToast('RedeCanais TV \u2022 OTA v' + TZ_OTA_VER + ' ativa', 2600);

  var tzReqSeq = 0;
  var tzActiveXhrs = [];
  var tzEpisodes = [];
  var tzEpIdx = 0;
  var tzEpVisible = false;
  var tzEpKind = 'episodes';
  var tzLoadVisible = false;
  var tzErrVisible = false;
  var tzErrBtns = [];
  var tzErrFocusIdx = 0;
  var tzPlayerVisible = false;
  var tzPlayerMode = ''; // 'video' or 'iframe'
  var tzVideoCandidates = [];
  var tzVideoCandIdx = 0;
  var tzSeriesTitle = '';
  var tzSeriesPoster = '';
  var tzCurUrl = '';
  var tzCurTitle = '';
  var tzCurType = '';
  var tzLastOpenUrl = '';
  var tzLastOpenTitle = '';
  var tzLastOpenPoster = '';
  var tzLastOpenType = '';
  var tzPrevFocusEl = null;
  var tzHudTimer = 0;
  var tzSaveTimer = 0;
  var tzWatchdogTimer = 0;
  var tzCenterToastTimer = 0;
  var tzLastPosSec = -1;
  var tzLastAdvanceAt = 0;
  var tzUserPaused = false;
  var tzAspectModes = ['contain', 'cover', 'fill'];
  var tzAspectLabels = ['Ajustar', 'Preencher', 'Esticar'];
  var tzAspectIdx = 0;

  function tzAbortPending() {
    tzReqSeq++;
    while (tzActiveXhrs.length > 0) {
      var x = tzActiveXhrs.pop();
      try { x.abort(); } catch (e) {}
    }
  }

  function tzEnsureOverlays() {
    tzInjectStyle();
    if (!document.getElementById('rc-tz-loading-overlay')) {
      var ld = document.createElement('div');
      ld.id = 'rc-tz-loading-overlay';
      ld.innerHTML =
        '<div class="rc-tz-spinner"></div>' +
        '<div class="rc-tz-load-title" id="rc-tz-loading-title">RedeCanais TV</div>' +
        '<div class="rc-tz-load-sub" id="rc-tz-loading-text">Carregando...</div>' +
        '<div class="rc-tz-load-hint">Pressione Voltar para cancelar</div>';
      document.body.appendChild(ld);
    }
    if (!document.getElementById('rc-tz-ep-overlay')) {
      var ep = document.createElement('div');
      ep.id = 'rc-tz-ep-overlay';
      ep.innerHTML =
        '<div class="rc-tz-ep-header">' +
          '<div class="rc-tz-ep-title" id="rc-tz-ep-title">Epis\u00f3dios</div>' +
          '<div class="rc-tz-ep-hint">\u25b2\u25bc Selecionar \u2022 \u25c0\u25b6 Pular 5 \u2022 OK Assistir \u2022 Voltar Sair</div>' +
        '</div>' +
        '<div class="rc-tz-ep-list" id="rc-tz-ep-list"></div>';
      document.body.appendChild(ep);
    }
    if (!document.getElementById('rc-tz-error-overlay')) {
      var er = document.createElement('div');
      er.id = 'rc-tz-error-overlay';
      er.innerHTML =
        '<div class="rc-tz-err-box">' +
          '<div class="rc-tz-err-title" id="rc-tz-err-title">N\u00e3o foi poss\u00edvel abrir o v\u00eddeo</div>' +
          '<div class="rc-tz-err-msg" id="rc-tz-err-msg"></div>' +
          '<div class="rc-tz-err-btns" id="rc-tz-err-btns"></div>' +
        '</div>';
      document.body.appendChild(er);
    }
    if (!document.getElementById('rc-tz-player-overlay')) {
      var pl = document.createElement('div');
      pl.id = 'rc-tz-player-overlay';
      pl.className = 'rc-tz-hud-open';
      pl.setAttribute('tabindex', '0');
      pl.innerHTML =
        '<div id="rc-tz-player-media"></div>' +
        '<div id="rc-tz-sub-layer"><span id="rc-tz-sub-text"></span></div>' +
        '<div class="rc-tz-spinner" id="rc-tz-player-spinner"></div>' +
        '<div class="rc-tz-hud-toast" id="rc-tz-hud-toast"></div>' +
        '<div id="rc-tz-player-hud-top">' +
          '<div class="rc-tz-hud-title" id="rc-tz-hud-title"></div>' +
          '<div class="rc-tz-hud-badges">' +
            '<div class="rc-tz-hud-badge" id="rc-tz-hud-sub-badge" style="display:none;">CC</div>' +
            '<div class="rc-tz-hud-badge" id="rc-tz-hud-badge">Ajustar</div>' +
          '</div>' +
        '</div>' +
        '<div id="rc-tz-sub-picker">' +
          '<div class="rc-tz-sub-p-title"><span>Legendas (PT-BR)</span><span id="rc-tz-sub-p-offset">0.0s</span></div>' +
          '<div class="rc-tz-sub-p-list" id="rc-tz-sub-p-list"></div>' +
          '<div class="rc-tz-sub-p-hint">\u25b2\u25bc Selecionar \u2022 OK Aplicar \u2022 Voltar Fechar</div>' +
        '</div>' +
        '<div id="rc-tz-intro-popup">' +
          '<div class="rc-tz-intro-kicker">ABERTURA</div>' +
          '<div class="rc-tz-intro-title" id="rc-tz-intro-title">Pulando intro em 5s...</div>' +
          '<div class="rc-tz-intro-bar-bg"><div class="rc-tz-intro-bar-fill" id="rc-tz-intro-bar-fill"></div></div>' +
          '<div class="rc-tz-intro-btns">' +
            '<button type="button" class="rc-tz-intro-btn is-focused" id="rc-tz-intro-cancel" tabindex="0">Cancelar</button>' +
            '<button type="button" class="rc-tz-intro-btn" id="rc-tz-intro-skip" tabindex="0">Pular agora</button>' +
          '</div>' +
        '</div>' +
        '<div id="rc-tz-player-hud-bot">' +
          '<div class="rc-tz-prog-bg"><div class="rc-tz-prog-fill" id="rc-tz-prog-fill"></div></div>' +
          '<div class="rc-tz-hud-row">' +
            '<span id="rc-tz-hud-time">00:00 / 00:00</span>' +
            '<span id="rc-tz-hud-hint">OK Play/Pause \u2022 \u25c0\u25b6 -/+10s \u2022 \u25b2 Tela \u2022 \u25bc Legendas \u2022 Voltar Sair</span>' +
          '</div>' +
        '</div>';
      pl.addEventListener('click', function(ev) {
        if (!tzPlayerVisible || tzSubPickerVisible) return;
        if (ev.target && ev.target.closest && (ev.target.closest('#rc-tz-sub-picker') || ev.target.closest('#rc-tz-intro-popup'))) return;
        var nowClk = Date.now();
        if (window.__rcTzLastOkAt && (nowClk - window.__rcTzLastOkAt) < 150) return;
        window.__rcTzLastOkAt = nowClk;
        if (window.__rcTvNav && window.__rcTvNav.activate) {
          window.__rcTvNav.activate();
        }
      }, false);
      document.body.appendChild(pl);
      var iCancel = document.getElementById('rc-tz-intro-cancel');
      var iSkip = document.getElementById('rc-tz-intro-skip');
      if (iCancel) {
        iCancel.addEventListener('click', function(ev) {
          ev.stopPropagation();
          ev.preventDefault();
          var nowIc = Date.now();
          if (window.__rcTzLastOkAt && (nowIc - window.__rcTzLastOkAt) < 150) return;
          window.__rcTzLastOkAt = nowIc;
          tzIntroCancel();
        }, false);
      }
      if (iSkip) {
        iSkip.addEventListener('click', function(ev) {
          ev.stopPropagation();
          ev.preventDefault();
          var nowIs = Date.now();
          if (window.__rcTzLastOkAt && (nowIs - window.__rcTzLastOkAt) < 150) return;
          window.__rcTzLastOkAt = nowIs;
          tzIntroExecuteSkip();
        }, false);
      }
    }
  }

  function tzOpenInBrowser(url) {
    var safeUrl = tzRebaseIfDead(url || tzCurUrl || tzLastOpenUrl || (window.__rcTizenOrigin || TZ_DEFAULT_ORIGIN));
    try {
      if (window.tizen && window.tizen.application && window.tizen.ApplicationControl) {
        var ctrl = new window.tizen.ApplicationControl(
          'http://tizen.org/appcontrol/operation/view',
          safeUrl,
          null,
          null,
          null
        );
        window.tizen.application.launchAppControl(
          ctrl,
          'org.tizen.browser',
          function() {
            tzToast('Abrindo no Navegador da TV...', 3500);
          },
          function() {
            try {
              window.tizen.application.launchAppControl(
                ctrl,
                null,
                function() { tzToast('Abrindo no Navegador da TV...', 3500); },
                function(err2) {
                  tzToast('N\u00e3o foi poss\u00edvel abrir o Navegador da TV (' + ((err2 && (err2.name || err2.message)) || 'erro') + '). Use "Abrir p\u00e1gina na tela".', 6000);
                }
              );
            } catch (e2) {
              tzToast('N\u00e3o foi poss\u00edvel abrir o Navegador da TV. Use "Abrir p\u00e1gina na tela".', 6000);
            }
          }
        );
        return true;
      }
    } catch (e) {}
    tzToast('Navegador externo indispon\u00edvel. Use "Abrir p\u00e1gina na tela".', 5000);
    return false;
  }
  window.__rcTizenOpenInBrowser = tzOpenInBrowser;

  function tzShowLoading(title, msg) {
    tzEnsureOverlays();
    tzHideError();
    var el = document.getElementById('rc-tz-loading-overlay');
    var ti = document.getElementById('rc-tz-loading-title');
    var tx = document.getElementById('rc-tz-loading-text');
    if (ti) ti.textContent = title || 'RedeCanais TV';
    if (tx) tx.textContent = msg || 'Carregando...';
    tzSetVisible(el, 'flex');
    tzLoadVisible = true;
  }

  function tzHideLoading() {
    var el = document.getElementById('rc-tz-loading-overlay');
    tzSetVisible(el, 'none');
    tzLoadVisible = false;
  }

  function tzUpdateErrorFocus() {
    var row = document.getElementById('rc-tz-err-btns');
    if (!row) return;
    var kids = row.children;
    for (var i = 0; i < kids.length; i++) {
      kids[i].className = (i === tzErrFocusIdx) ? 'rc-tz-err-btn is-focused' : 'rc-tz-err-btn';
    }
    if (kids[tzErrFocusIdx] && window.__rcTzSyncDomFocus) {
      window.__rcTzSyncDomFocus(kids[tzErrFocusIdx]);
    }
  }

  function tzHideError() {
    var el = document.getElementById('rc-tz-error-overlay');
    tzSetVisible(el, 'none');
    tzErrVisible = false;
    tzErrBtns = [];
  }

  function tzShowError(title, msg, targetUrl, allowRetry, preferBrowser) {
    tzEnsureOverlays();
    tzHideLoading();
    tzErrBtns = [];
    tzErrFocusIdx = 0;
    var ti = document.getElementById('rc-tz-err-title');
    var ms = document.getElementById('rc-tz-err-msg');
    var row = document.getElementById('rc-tz-err-btns');
    if (ti) ti.textContent = title || 'Erro ao carregar';
    if (ms) ms.textContent = msg || 'N\u00e3o foi poss\u00edvel reproduzir este conte\u00fado.';
    if (row) {
      row.innerHTML = '';
      if (targetUrl) {
        var btnBrowser = {
          label: 'Abrir no Navegador da TV',
          onClick: function() { tzOpenInBrowser(targetUrl); }
        };
        var btnPage = {
          label: 'Abrir p\u00e1gina na tela',
          onClick: function() {
            window.location.href = tzRebaseIfDead(targetUrl);
          }
        };
        if (preferBrowser) {
          tzErrBtns.push(btnBrowser);
          tzErrBtns.push(btnPage);
        } else {
          tzErrBtns.push(btnPage);
          tzErrBtns.push(btnBrowser);
        }
      }
      if (allowRetry && tzLastOpenUrl) {
        tzErrBtns.push({
          label: 'Tentar novamente',
          onClick: function() {
            tzHideError();
            window.__rcTizenOpenUrl(tzLastOpenUrl, tzLastOpenTitle, tzLastOpenPoster, tzLastOpenType);
          }
        });
      }
      tzErrBtns.push({
        label: 'Voltar',
        onClick: function() {
          tzHideError();
          if (!tzEpVisible) tzRestoreHomeFocus();
        }
      });
      for (var i = 0; i < tzErrBtns.length; i++) {
        (function(idx, def) {
          var b = document.createElement('button');
          b.type = 'button';
          b.className = 'rc-tz-err-btn';
          b.textContent = def.label;
          b.onclick = def.onClick;
          row.appendChild(b);
        })(i, tzErrBtns[i]);
      }
    }
    var el = document.getElementById('rc-tz-error-overlay');
    tzSetVisible(el, 'flex');
    tzErrVisible = true;
    tzUpdateErrorFocus();
  }

  function tzRestoreHomeFocus() {
    var target = tzPrevFocusEl;
    if ((!target || !target.isConnected || (target.closest && target.closest('.rc-st-modal-backdrop'))) && window.__rcStPrevFocusEl) {
      target = window.__rcStPrevFocusEl;
    }
    if (target && target.isConnected && target !== document.body && target !== document.documentElement) {
      var visOk = true;
      try {
        if (window.__rcTvNav && window.__rcTvNav.isElVisible) {
          visOk = window.__rcTvNav.isElVisible(target);
        }
      } catch (eV) {}
      if (visOk && window.__rcTvNav && window.__rcTvNav.setFocusEl) {
        window.__rcTvNav.invalidateCandCache();
        window.__rcTvNav.setFocusEl(target, 'restore');
        return;
      }
    }
    if (window.__rcTvNav && window.__rcTvNav.invalidateCandCache) {
      window.__rcTvNav.invalidateCandCache();
    }
    if (window.__rcTvNav && window.__rcTvNav.focusFirst) {
      window.__rcTvNav.focusFirst();
    } else if (window.__rcTvNav && window.__rcTvNav.focusIfNone) {
      window.__rcTvNav.focusIfNone();
    }
  }

  function tzGetOrigin(url) {
    try {
      var m = String(url || '').match(/^(https?:\/\/[^\/]+)/i);
      if (m) return m[1];
    } catch (e) {}
    return window.__rcTizenOrigin || TZ_DEFAULT_ORIGIN;
  }

  function tzAbsUrl(raw, baseUrl) {
    var s = String(raw || '').trim().replace(/&amp;/g, '&');
    if (!s || s.indexOf('javascript:') === 0 || s.indexOf('data:') === 0 || s.indexOf('about:') === 0) return '';
    if (/^https?:\/\//i.test(s)) return s;
    if (s.indexOf('//') === 0) return 'https:' + s;
    var orig = tzGetOrigin(baseUrl);
    if (s.charAt(0) === '/') return orig + s;
    return orig + '/' + s;
  }

  function tzIsFrameBlockedUrl(url) {
    var low = String(url || '').toLowerCase();
    return low.indexOf('redecanais.') !== -1 ||
           low.indexOf('agenda-cultural-sul.pages.dev') !== -1 ||
           low.indexOf('regbu.com') !== -1 ||
           low.indexOf('challenges.cloudflare.com') !== -1;
  }

  function tzIsValidMediaUrl(url) {
    if (!url) return false;
    var low = String(url).toLowerCase();
    if (low.indexOf('http://') !== 0 && low.indexOf('https://') !== 0) return false;
    if (low.indexOf('/x/s/') !== -1 || low.indexOf('blob:') === 0) return false;
    if (low.indexOf('preview') !== -1 || low.indexOf('/ads') !== -1 || low.indexOf('banner') !== -1) return false;
    var q = low.indexOf('?');
    var p = q >= 0 ? low.substring(0, q) : low;
    if (/\.(jpg|jpeg|png|webp|gif|svg|css|js|ico|woff2?)$/i.test(p)) return false;
    return true;
  }

  function tzIsCfHtml(status, html, finalUrl) {
    var lowUrl = String(finalUrl || '').toLowerCase();
    if (lowUrl.indexOf('/cdn-cgi/challenge') !== -1 || lowUrl.indexOf('__cf_chl_') !== -1 ||
        lowUrl.indexOf('challenges.cloudflare.com') !== -1 || lowUrl.indexOf('regbu.com') !== -1) {
      return true;
    }
    var low = String(html || '').toLowerCase();
    var tm = low.match(/<title[^>]*>([\s\S]{0,160}?)<\/title>/i);
    if (tm && tm[1]) {
      var t = tm[1].replace(/\s+/g, ' ').trim();
      if (t === '403' || t === '403 forbidden' || t === '503' || t === 'access denied' ||
          t.indexOf('just a moment') !== -1 ||
          t.indexOf('um momento') !== -1 ||
          t.indexOf('attention required') !== -1 ||
          t.indexOf('checking your browser') !== -1 ||
          t.indexOf('verificando se voc\u00ea \u00e9 humano') !== -1) {
        return true;
      }
    }
    if (tzHasUsablePageHtml(html)) {
      return false;
    }
    if (low.indexOf('cf-mitigated') !== -1 ||
        low.indexOf('challenges.cloudflare.com/turnstile') !== -1 ||
        low.indexOf('_cf_chl_opt') !== -1) {
      return true;
    }
    if ((status === 403 || status === 503) && low.length < 40000) return true;
    return false;
  }

  function tzHasUsablePageHtml(html) {
    if (!html || html.length < 40) return false;
    var tm = String(html).match(/<title[^>]*>([\s\S]{0,80}?)<\/title>/i);
    if (tm && /^\s*(403|404|502|503|504|access denied|forbidden)\s*$/i.test(tm[1])) return false;
    return html.indexOf('rcPlayer') !== -1 ||
           html.indexOf('name="Player"') !== -1 ||
           html.indexOf("name='Player'") !== -1 ||
           html.indexOf('<video') !== -1 ||
           html.indexOf('.mp4') !== -1 ||
           html.indexOf('.m3u8') !== -1 ||
           html.indexOf('Assistir') !== -1 ||
           html.indexOf('thumbnail') !== -1 ||
           html.indexOf('pm-video') !== -1 ||
           html.indexOf('player3/server.php') !== -1 ||
           html.indexOf('player3/live.php') !== -1;
  }

  function tzReadFrameBlocked(xhr, url) {
    try {
      var xfo = String(xhr.getResponseHeader('x-frame-options') || '').toLowerCase();
      if (xfo.indexOf('deny') !== -1 || xfo.indexOf('sameorigin') !== -1) return true;
      var csp = String(xhr.getResponseHeader('content-security-policy') || '').toLowerCase();
      if (csp.indexOf('frame-ancestors') !== -1 && csp.indexOf('frame-ancestors *') === -1) return true;
      var allH = String(xhr.getAllResponseHeaders() || '').toLowerCase();
      if (allH.indexOf('content-type') !== -1 || xfo || csp) {
        if (allH.indexOf('x-frame-options:') === -1 || xfo === 'allowall') return false;
      }
    } catch (e) {}
    return tzIsFrameBlockedUrl(url);
  }

  function tzXhr(url, seq, cb, timeoutMs, withCreds) {
    if (seq !== tzReqSeq) return;
    var safeUrl = tzRebaseIfDead(url);
    var done = false;
    function finish(res) {
      if (done) return;
      done = true;
      var i = tzActiveXhrs.indexOf(xhr);
      if (i >= 0) tzActiveXhrs.splice(i, 1);
      if (seq !== tzReqSeq) return;
      cb(res);
    }
    var xhr = new XMLHttpRequest();
    tzActiveXhrs.push(xhr);
    try {
      xhr.open('GET', safeUrl, true);
      xhr.timeout = timeoutMs || 10000;
      if (withCreds) xhr.withCredentials = true;
      try { xhr.setRequestHeader('Accept', 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8'); } catch (eH) {}
    } catch (eOpen) {
      finish({ ok: false, status: 0, html: '', finalUrl: safeUrl, cf: false, frameBlocked: true, err: 'invalid_url' });
      return;
    }
    xhr.onreadystatechange = function() {
      if (xhr.readyState === 4) {
        var finalUrl = xhr.responseURL || safeUrl;
        var html = xhr.responseText || '';
        var status = xhr.status || 0;
        var cf = tzIsCfHtml(status, html, finalUrl);
        var frameBlocked = tzReadFrameBlocked(xhr, finalUrl);
        var usable = !cf && html && (
          (status >= 200 && status < 300) ||
          (status >= 400 && status < 600 && tzHasUsablePageHtml(html))
        );
        if (usable) {
          tzSaveLiveMirror(finalUrl);
          finish({ ok: true, status: status, html: html, finalUrl: finalUrl, cf: false, frameBlocked: frameBlocked, err: '' });
        } else if (!withCreds && (status === 500 || status === 502 || status === 503 || status === 403 || status === 401)) {
          done = true;
          var idx = tzActiveXhrs.indexOf(xhr);
          if (idx >= 0) tzActiveXhrs.splice(idx, 1);
          tzXhr(safeUrl, seq, cb, timeoutMs, true);
        } else {
          finish({ ok: false, status: status, html: html, finalUrl: finalUrl, cf: cf, frameBlocked: frameBlocked, err: status === 0 ? 'network' : ('http_' + status) });
        }
      }
    };
    xhr.onerror = function() {
      finish({ ok: false, status: 0, html: '', finalUrl: safeUrl, cf: false, frameBlocked: true, err: 'network' });
    };
    xhr.ontimeout = function() {
      finish({ ok: false, status: 0, html: '', finalUrl: safeUrl, cf: false, frameBlocked: true, err: 'timeout' });
    };
    try { xhr.send(); } catch (eS) {
      finish({ ok: false, status: 0, html: '', finalUrl: safeUrl, cf: false, frameBlocked: true, err: 'send' });
    }
  }

  function tzFetchWithMirror(url, seq, cb, timeoutMs) {
    tzXhr(url, seq, function(res) {
      if (seq !== tzReqSeq) return;
      if (res && res.ok) {
        cb(res);
        return;
      }
      var alt = tzSwapMirror(url);
      if (alt && alt !== url) {
        tzXhr(alt, seq, function(res2) {
          if (seq !== tzReqSeq) return;
          cb((res2 && res2.ok) ? res2 : (res || res2));
        }, timeoutMs);
        return;
      }
      cb(res);
    }, timeoutMs);
  }

  function tzExtractDirectMediaAll(html, baseUrl) {
    var out = [];
    var seen = {};
    if (!html) return out;
    function pushCand(u) {
      var clean = String(u || '').replace(/\\u0026/g, '&').replace(/\\\//g, '/').replace(/&amp;/g, '&').trim();
      if (clean.indexOf('//') === 0) clean = 'https:' + clean;
      if (!tzIsValidMediaUrl(clean)) return;
      if (seen[clean]) return;
      seen[clean] = true;
      out.push(clean);
    }
    var m1 = html.match(/https?:\/\/[^\s"'<>\\]+\.(?:m3u8|mp4)(?:[^\s"'<>\\]*)/ig) || [];
    for (var i = 0; i < m1.length; i++) pushCand(m1[i]);
    var m2 = html.match(/https?:\\\/\\\/[^\s"'<>]+\.(?:m3u8|mp4)(?:[^\s"'<>]*)/ig) || [];
    for (var j = 0; j < m2.length; j++) pushCand(m2[j]);
    var m3 = html.match(/["'](\/\/[^\s"'<>]+\.(?:m3u8|mp4)(?:[^\s"'<>]*))["']/ig) || [];
    for (var k = 0; k < m3.length; k++) pushCand(m3[k].replace(/^["']|["']$/g, ''));
    if (typeof atob === 'function') {
      var b64s = html.match(/aHR0c[A-Za-z0-9+\/_=-]{16,320}/g) || [];
      for (var b = 0; b < b64s.length && b < 20; b++) {
        try {
          var dec = atob(b64s[b].replace(/-/g, '+').replace(/_/g, '/'));
          if (/\.(?:m3u8|mp4)(?:\?|$|&|#)/i.test(dec)) pushCand(dec);
        } catch (eB) {}
      }
    }
    return out;
  }

  function tzCollectIframeUrls(doc, baseUrl, rawHtml) {
    var priority = [];
    var normal = [];
    var seen = {};
    function addTo(arr, raw) {
      var clean = String(raw || '').replace(/&amp;/g, '&').replace(/\\\//g, '/').replace(/\\u0026/g, '&').trim();
      var abs = tzRebaseIfDead(tzAbsUrl(clean, baseUrl));
      if (!abs || seen[abs]) return;
      var low = abs.toLowerCase();
      // Skip embed/chat frames; keep /player3/ (priority) and /x/v/ (fallback when server.php SRC is empty)
      if (low.indexOf('/embed.php') !== -1 || low.indexOf('chat') !== -1) return;
      seen[abs] = true;
      arr.push(abs);
    }
    if (doc) {
      // 1. Prioritize #rcPlayer data-antigo (/player3/server.php?...), then /x/v/ player src
      var rcP = doc.getElementById('rcPlayer') || doc.querySelector('iframe[name="Player"]');
      if (rcP) {
        var antigo = rcP.getAttribute('data-antigo') || '';
        var src = rcP.getAttribute('src') || '';
        var ds0 = rcP.getAttribute('data-src') || '';
        if (antigo) addTo(priority, antigo);
        if (src && src !== 'about:blank') addTo(src.indexOf('player3') !== -1 ? priority : normal, src);
        if (ds0 && ds0 !== 'about:blank') addTo(ds0.indexOf('player3') !== -1 ? priority : normal, ds0);
      }
      var iframes = doc.querySelectorAll('iframe');
      for (var i = 0; i < iframes.length; i++) {
        var f = iframes[i];
        if (f.id === 'chat-iframe') continue;
        var da = f.getAttribute('data-antigo') || '';
        var s = f.getAttribute('src') || '';
        var ds = f.getAttribute('data-src') || '';
        if (da) addTo(priority, da);
        if (s && s !== 'about:blank') addTo(s.indexOf('player3') !== -1 ? priority : normal, s);
        if (ds && ds !== 'about:blank') addTo(ds.indexOf('player3') !== -1 ? priority : normal, ds);
      }
    }
    if (rawHtml) {
      // Regex fallbacks (legacy Tizen WebKit can drop attrs after malformed `=""` on #rcPlayer iframe)
      var daRe = /data-antigo=["']([^"']+)["']/ig;
      var dm;
      while ((dm = daRe.exec(rawHtml)) !== null) {
        if (dm[1]) addTo(priority, dm[1]);
      }
      var p3 = rawHtml.match(/(?:https?:\/\/[^\s"'<>\\]+)?(?:\/canais-de-tv)?\/player3\/(?:server|live)\.php[^\s"'<>\\]*/ig) || [];
      for (var p = 0; p < p3.length; p++) addTo(priority, p3[p]);
      var xvRe = /src=["']([^"']*\/x\/(?:v|p)\/[^"']+)["']/ig;
      var xm;
      while ((xm = xvRe.exec(rawHtml)) !== null) {
        if (xm[1]) addTo(normal, xm[1]);
      }
      var xvRaw = rawHtml.match(/(?:https?:\/\/[^\s"'<>\\]+)?\/x\/v\/[A-Za-z0-9_-]{12,}/g) || [];
      for (var xr = 0; xr < xvRaw.length; xr++) addTo(normal, xvRaw[xr]);
    }
    return priority.concat(normal);
  }

  function tzExtractOrigin(u) {
    var m = String(u || '').match(/^(https?:\/\/[^\/]+)/i);
    return m ? m[1] : (window.__rcTizenOrigin || TZ_DEFAULT_ORIGIN);
  }

  function tzExtractPtok(u) {
    var m = String(u || '').match(/[?&]p=([^&#"'<>\\\s]+)/);
    return m ? m[1] : '';
  }

  function tzExtractXvPlayUrls(jsonText, apiUrl) {
    var out = [];
    function pushU(cand) {
      var clean = String(cand || '').replace(/\\u0026/g, '&').replace(/\\\//g, '/').replace(/&amp;/g, '&').trim();
      if (clean.indexOf('//') === 0) clean = 'https:' + clean;
      if (!tzIsValidMediaUrl(clean)) return;
      if (out.indexOf(clean) === -1) out.push(clean);
    }
    try {
      var data = JSON.parse(jsonText);
      if (data) {
        var topSrc = data.src || '';
        if (topSrc) pushU(topSrc);
        if (data.sources && data.sources.length) {
          for (var i = 0; i < data.sources.length; i++) {
            var it = data.sources[i];
            if (!it) continue;
            var sameTrack = (topSrc && it.src === topSrc) || (!topSrc && String(it.audio || '').toUpperCase() === 'DUB');
            if (sameTrack) {
              if (it.src) pushU(it.src);
              if (it.cc) pushU(it.cc);
            }
          }
          for (var j = 0; j < data.sources.length; j++) {
            var it2 = data.sources[j];
            if (it2 && it2.src) pushU(it2.src);
          }
        }
      }
    } catch (eJson) {}
    if (out.length === 0) {
      var fallback = tzExtractDirectMediaAll(jsonText, apiUrl);
      for (var k = 0; k < fallback.length; k++) pushU(fallback[k]);
    }
    return out;
  }

  function tzFetchXvPlayApi(origin, ptok, seq, cb) {
    if (seq !== tzReqSeq) return;
    var apiUrl = origin + '/x/api/play/' + encodeURIComponent(ptok);
    tzFetchWithMirror(apiUrl, seq, function(res) {
      if (seq !== tzReqSeq) return;
      if (res && res.ok && res.html) {
        var urls = tzExtractXvPlayUrls(res.html, res.finalUrl || apiUrl);
        if (urls.length > 0) {
          cb({ ok: true, urls: urls, cf: false, sameSiteDeny: false, diag: '' });
          return;
        }
        cb({ ok: false, urls: [], cf: false, sameSiteDeny: false, diag: 'play=empty' });
        return;
      }
      cb({
        ok: false,
        urls: [],
        cf: !!(res && res.cf),
        sameSiteDeny: false,
        diag: 'play=' + ((res && res.status) || 0)
      });
    }, 9000);
  }

  function tzRawCredXhr(url, seq, timeoutMs, cb) {
    if (seq !== tzReqSeq) return;
    var done = false;
    var xhr = new XMLHttpRequest();
    tzActiveXhrs.push(xhr);
    function finish(status, body, finalUrl, err) {
      if (done) return;
      done = true;
      var idx = tzActiveXhrs.indexOf(xhr);
      if (idx >= 0) tzActiveXhrs.splice(idx, 1);
      if (seq !== tzReqSeq) return;
      cb({ status: status || 0, body: body || '', finalUrl: finalUrl || url, err: err || '' });
    }
    try {
      xhr.open('GET', url, true);
      xhr.timeout = timeoutMs || 8000;
      xhr.withCredentials = true;
    } catch (eO) {
      finish(0, '', url, 'open');
      return;
    }
    xhr.onreadystatechange = function() {
      if (xhr.readyState === 4) {
        finish(xhr.status || 0, xhr.responseText || '', xhr.responseURL || url, '');
      }
    };
    xhr.onerror = function() { finish(0, '', url, 'network'); };
    xhr.ontimeout = function() { finish(0, '', url, 'timeout'); };
    try { xhr.send(); } catch (eS) { finish(0, '', url, 'send'); }
  }

  function tzPrimeSessionAndFetchXv(targetXvUrl, seq, cb) {
    if (seq !== tzReqSeq) return;
    var orig = tzExtractOrigin(targetXvUrl);
    tzRawCredXhr(orig + '/s.php', seq, 6000, function() {
      if (seq !== tzReqSeq) return;
      tzRawCredXhr(targetXvUrl, seq, 9000, function(r) {
        if (seq !== tzReqSeq) return;
        var ptok = tzExtractPtok(r.finalUrl) || tzExtractPtok(r.body);
        if (ptok) {
          tzFetchXvPlayApi(tzExtractOrigin(r.finalUrl || targetXvUrl), ptok, seq, cb);
          return;
        }
        var foundDirect = tzExtractDirectMediaAll(r.body, r.finalUrl || targetXvUrl);
        if (foundDirect.length > 0) {
          cb({ ok: true, urls: foundDirect, cf: false, sameSiteDeny: false, diag: '' });
          return;
        }
        var sameSiteDeny = (r.status === 403 && /acesso negado/i.test(r.body));
        var cf = !sameSiteDeny && tzIsCfHtml(r.status, r.body, r.finalUrl);
        var dStr = 'xv=' + (r.status || 0) + (sameSiteDeny ? '(cookie)' : (cf ? '(cf)' : (r.err ? (':' + r.err) : '')));
        cb({ ok: false, urls: [], cf: cf, sameSiteDeny: sameSiteDeny, diag: dStr });
      });
    });
  }

  function tzResolveXvUrl(xvUrl, seq, cb) {
    if (seq !== tzReqSeq) return;
    var directPtok = tzExtractPtok(xvUrl);
    if (directPtok) {
      tzFetchXvPlayApi(tzExtractOrigin(xvUrl), directPtok, seq, cb);
      return;
    }
    tzPrimeSessionAndFetchXv(xvUrl, seq, function(r1) {
      if (seq !== tzReqSeq) return;
      if (r1 && r1.ok) {
        cb(r1);
        return;
      }
      var altXv = tzSwapMirror(xvUrl);
      if (altXv && altXv !== xvUrl) {
        tzPrimeSessionAndFetchXv(altXv, seq, function(r2) {
          if (seq !== tzReqSeq) return;
          if (r2 && r2.ok) {
            cb(r2);
          } else {
            cb((r2 && r2.sameSiteDeny) ? r2 : (r1 || r2));
          }
        });
        return;
      }
      cb(r1);
    });
  }

  function tzExtractBaixarUrl(doc, baseUrl, rawHtml) {
    var raw = '';
    if (doc) {
      try {
        var a = doc.querySelector('a[href*="baixar.php"]');
        if (a) raw = a.getAttribute('href') || '';
      } catch (eB) {}
    }
    if (!raw && rawHtml) {
      var bm = String(rawHtml).match(/href=["']([^"']*\/baixar\.php\?[^"']+)["']/i);
      if (bm && bm[1]) raw = bm[1];
    }
    if (!raw && baseUrl) {
      var sm = String(baseUrl).match(/_([0-9a-f]{6,16})\.html?(?:[?#].*)?$/i);
      if (sm && sm[1]) raw = tzExtractOrigin(baseUrl) + '/baixar.php?v=' + sm[1];
    }
    if (!raw) return '';
    raw = raw.replace(/&amp;/g, '&').trim();
    return tzRebaseIfDead(tzAbsUrl(raw, baseUrl));
  }

  function tzProbeBaixarOnce(targetUrl, seq, cb) {
    if (seq !== tzReqSeq) return;
    var done = false;
    var xhr = new XMLHttpRequest();
    tzActiveXhrs.push(xhr);
    function finish(res) {
      if (done) return;
      done = true;
      var idx = tzActiveXhrs.indexOf(xhr);
      if (idx >= 0) tzActiveXhrs.splice(idx, 1);
      if (seq !== tzReqSeq) return;
      cb(res);
    }
    try {
      xhr.open('GET', targetUrl, true);
      xhr.timeout = 9000;
      xhr.withCredentials = false;
    } catch (eO) {
      finish({ ok: false, urls: [], status: 0, diag: 'dl=open' });
      return;
    }
    xhr.onreadystatechange = function() {
      if (done) return;
      if (xhr.readyState === 2) {
        var st2 = xhr.status || 0;
        var ct2 = '';
        var cd2 = '';
        try { ct2 = (xhr.getResponseHeader('Content-Type') || '').toLowerCase(); } catch (eC) {}
        try { cd2 = (xhr.getResponseHeader('Content-Disposition') || '').toLowerCase(); } catch (eD) {}
        var fu2 = xhr.responseURL || targetUrl;
        var isDirectStream = (st2 >= 200 && st2 < 300) && (
          ct2.indexOf('video/') !== -1 ||
          ct2.indexOf('application/octet-stream') !== -1 ||
          ct2.indexOf('mpegurl') !== -1 ||
          cd2.indexOf('.mp4') !== -1 ||
          /\.(?:mp4|m3u8)(?:$|\?|&)/i.test(fu2)
        );
        if (isDirectStream) {
          var streamList = [];
          if (fu2 && /^https?:\/\//i.test(fu2)) streamList.push(fu2);
          if (targetUrl && streamList.indexOf(targetUrl) === -1) streamList.push(targetUrl);
          finish({ ok: true, urls: streamList, status: st2, diag: '' });
          try { xhr.abort(); } catch (eA) {}
          return;
        }
        if (st2 >= 200 && st2 < 300 && ct2 && ct2.indexOf('text/') === -1 && ct2.indexOf('json') === -1 && ct2.indexOf('xml') === -1) {
          finish({ ok: false, urls: [], status: st2, diag: 'dl=' + st2 + '(' + ct2.split(';')[0].slice(0, 20) + ')' });
          try { xhr.abort(); } catch (eA2) {}
          return;
        }
      } else if (xhr.readyState === 3) {
        try {
          if (xhr.responseText && xhr.responseText.length > 524288) {
            finish({ ok: false, urls: [], status: xhr.status || 200, diag: 'dl=too-large' });
            xhr.abort();
          }
        } catch (e3) {}
      } else if (xhr.readyState === 4) {
        var st4 = xhr.status || 0;
        var fu4 = xhr.responseURL || targetUrl;
        var body4 = xhr.responseText || '';
        var ct4 = '';
        try { ct4 = (xhr.getResponseHeader('Content-Type') || '').toLowerCase().split(';')[0]; } catch (eC4) {}
        if (st4 >= 200 && st4 < 300 && body4) {
          var found4 = tzExtractDirectMediaAll(body4, fu4);
          if (found4.length > 0) {
            finish({ ok: true, urls: found4, status: st4, diag: '' });
            return;
          }
          // Check for direct download anchor on linkdireto / mirror pages (e.g. href="https://...download...")
          var aRe = /href=["'](https?:\/\/[^"']+(?:\.mp4|\/download|\/dl\/|redec\.blog|linkdireto)[^"']*)["']/ig;
          var am;
          var dlLinks = [];
          while ((am = aRe.exec(body4)) !== null) {
            var cand = String(am[1] || '').replace(/&amp;/g, '&').trim();
            if (cand && cand !== fu4 && cand !== targetUrl && dlLinks.indexOf(cand) === -1) {
              dlLinks.push(cand);
            }
          }
          if (dlLinks.length > 0) {
            finish({ ok: false, urls: [], nextLink: dlLinks[0], status: st4, diag: 'dl=' + st4 + '(link)' });
            return;
          }
        }
        var dHost = '';
        try { var hm = String(fu4).match(/^https?:\/\/([^\/]+)/i); dHost = hm ? hm[1] : ''; } catch (eH) {}
        finish({
          ok: false,
          urls: [],
          status: st4,
          diag: 'dl=' + st4 + (dHost ? (' ' + dHost) : '') + (ct4 ? (' ' + ct4.slice(0, 16)) : '')
        });
      }
    };
    xhr.onerror = function() { finish({ ok: false, urls: [], status: 0, diag: 'dl=net' }); };
    xhr.ontimeout = function() { finish({ ok: false, urls: [], status: 0, diag: 'dl=timeout' }); };
    try { xhr.send(); } catch (eS) { finish({ ok: false, urls: [], status: 0, diag: 'dl=send' }); }
  }

  function tzProbeBaixarMedia(baixarUrl, seq, cb) {
    if (seq !== tzReqSeq) return;
    tzProbeBaixarOnce(baixarUrl, seq, function(r1) {
      if (seq !== tzReqSeq) return;
      if (r1 && r1.ok && r1.urls && r1.urls.length > 0) {
        cb(r1);
        return;
      }
      if (r1 && r1.nextLink) {
        tzProbeBaixarOnce(r1.nextLink, seq, function(rNext) {
          if (seq !== tzReqSeq) return;
          cb((rNext && rNext.ok) ? rNext : (rNext || r1));
        });
        return;
      }
      var altB = tzSwapMirror(baixarUrl);
      if (altB && altB !== baixarUrl && (!r1 || r1.status === 0 || r1.status >= 400)) {
        tzProbeBaixarOnce(altB, seq, function(r2) {
          if (seq !== tzReqSeq) return;
          if (r2 && r2.ok && r2.urls && r2.urls.length > 0) {
            cb(r2);
          } else if (r2 && r2.nextLink) {
            tzProbeBaixarOnce(r2.nextLink, seq, function(r2n) {
              if (seq !== tzReqSeq) return;
              cb((r2n && r2n.ok) ? r2n : (r1 || r2n || r2));
            });
          } else {
            cb(r1 || r2);
          }
        });
        return;
      }
      cb(r1);
    });
  }

  function tzResolvePlayerCandidates(url, html, doc, seq, cb) {
    var direct = tzExtractDirectMediaAll(html, url);
    var frameUrls = tzCollectIframeUrls(doc, url, html);
    var baixarUrl = tzExtractBaixarUrl(doc, url, html);
    var triedBaixar = false;
    var embeddableFrames = [];
    var visited = {};
    var lastFail = '';
    var xvFail = '';
    var dlFail = '';
    var sawCf = false;
    var sawSameSiteDeny = false;
    visited[url] = true;

    function addDirects(list) {
      for (var i = 0; i < list.length; i++) {
        if (direct.indexOf(list[i]) === -1) direct.push(list[i]);
      }
    }
    function addFrame(u) {
      if (u && embeddableFrames.indexOf(u) === -1) embeddableFrames.push(u);
    }

    if (doc) {
      var vTags = doc.querySelectorAll('video[src], video source[src]');
      for (var vi = 0; vi < vTags.length; vi++) {
        var vs = tzAbsUrl(vTags[vi].getAttribute('src') || '', url);
        if (tzIsValidMediaUrl(vs) && direct.indexOf(vs) === -1) direct.push(vs);
      }
    }

    var queue = [];
    for (var fi = 0; fi < frameUrls.length; fi++) {
      queue.push({ url: frameUrls[fi], depth: 2 });
    }

    function step() {
      if (seq !== tzReqSeq) return;
      if (direct.length === 0 && queue.length === 0 && !triedBaixar && baixarUrl) {
        triedBaixar = true;
        var txDl = document.getElementById('rc-tz-loading-text');
        if (txDl) txDl.textContent = 'Buscando servidor alternativo...';
        tzProbeBaixarMedia(baixarUrl, seq, function(bres) {
          if (seq !== tzReqSeq) return;
          if (bres && bres.ok && bres.urls && bres.urls.length > 0) {
            addDirects(bres.urls);
          } else if (bres && bres.diag) {
            dlFail = bres.diag;
          }
          step();
        });
        return;
      }
      if (direct.length > 0 || queue.length === 0) {
        var diagParts = [];
        if (xvFail) diagParts.push(xvFail);
        else if (lastFail) diagParts.push(lastFail);
        if (dlFail) diagParts.push(dlFail);
        var diagDetail = diagParts.join(', ');
        cb({
          direct: direct,
          frames: embeddableFrames,
          rawFrames: frameUrls,
          cfBlocked: sawCf && direct.length === 0 && embeddableFrames.length === 0,
          sameSiteDeny: sawSameSiteDeny && direct.length === 0 && embeddableFrames.length === 0,
          diag: 'v' + TZ_OTA_VER + ' frames=' + frameUrls.length + (diagDetail ? (', ' + diagDetail) : '')
        });
        return;
      }
      var next = queue.shift();
      if (!next || !next.url || visited[next.url]) { step(); return; }
      visited[next.url] = true;

      var lowNext = next.url.toLowerCase();
      if (lowNext.indexOf('/x/v/') !== -1 || lowNext.indexOf('/x/p/') !== -1) {
        var txXv = document.getElementById('rc-tz-loading-text');
        if (txXv) txXv.textContent = 'Autenticando player de v\u00eddeo...';
        tzResolveXvUrl(next.url, seq, function(xres) {
          if (seq !== tzReqSeq) return;
          if (xres && xres.ok && xres.urls && xres.urls.length > 0) {
            addDirects(xres.urls);
          } else if (xres) {
            if (xres.diag) xvFail = xres.diag;
            if (xres.cf) sawCf = true;
            if (xres.sameSiteDeny) sawSameSiteDeny = true;
          }
          step();
        });
        return;
      }

      if (!tzIsFrameBlockedUrl(next.url) && lowNext.indexOf('radar-do-litoral.pages.dev') === -1) {
        addFrame(next.url);
      }
      var tx = document.getElementById('rc-tz-loading-text');
      if (tx) tx.textContent = 'Buscando stream de v\u00eddeo...';
      tzFetchWithMirror(next.url, seq, function(res) {
        if (seq !== tzReqSeq) return;
        if (res.ok && res.html) {
          if (res.frameBlocked === false && (res.finalUrl || next.url).toLowerCase().indexOf('radar-do-litoral.pages.dev') === -1) {
            addFrame(res.finalUrl || next.url);
          }
          var foundHere = tzExtractDirectMediaAll(res.html, res.finalUrl);
          addDirects(foundHere);
          if (foundHere.length === 0) {
            var hHost = '';
            try { var hm = String(res.finalUrl || next.url).match(/^https?:\/\/([^\/]+)/i); hHost = hm ? hm[1] : ''; } catch (eHm) {}
            var hTitle = '';
            try { var tm = String(res.html).match(/<title[^>]*>([\s\S]{0,40}?)<\/title>/i); hTitle = tm ? tm[1].replace(/\s+/g, ' ').trim().slice(0, 24) : ''; } catch (eTm) {}
            lastFail = 's=' + (res.status || 0) + ' len=' + res.html.length + (hHost ? (' ' + hHost) : '') + (hTitle ? (' "' + hTitle + '"') : '');
            var altFrame = tzSwapMirror(res.finalUrl || next.url);
            if (altFrame && !visited[altFrame]) {
              queue.push({ url: altFrame, depth: next.depth });
            }
          }
          if (direct.length === 0 && next.depth > 0) {
            var subDoc = null;
            try { subDoc = new DOMParser().parseFromString(res.html, 'text/html'); } catch (eD) {}
            var subs = tzCollectIframeUrls(subDoc, res.finalUrl, res.html);
            for (var si = 0; si < subs.length; si++) {
              if (!visited[subs[si]]) queue.push({ url: subs[si], depth: next.depth - 1 });
            }
          }
          step();
        } else {
          lastFail = 'http=' + (res.status || 0) + (res.cf ? '(cf)' : '') + (res.err ? (':' + res.err) : '');
          if (res.cf) sawCf = true;
          step();
        }
      }, 9000);
    }

    step();
  }

  function tzIsInlineWrap(el) {
    if (!el || el.nodeType !== 1) return false;
    var tag = (el.tagName || '').toUpperCase();
    return tag === 'STRONG' || tag === 'B' || tag === 'SPAN' || tag === 'EM' || tag === 'I' || tag === 'FONT' || tag === 'U' || tag === 'SMALL';
  }

  function tzExtractLabel(a) {
    function collectBefore(startNode) {
      var parts = [];
      var node = startNode ? startNode.previousSibling : null;
      var steps = 0;
      while (node && steps < 18) {
        steps++;
        if (node.nodeType === 3) {
          var t = (node.nodeValue || '').replace(/\s+/g, ' ');
          if (t) parts.unshift(t);
        } else if (node.nodeType === 1) {
          var tag = (node.tagName || '').toUpperCase();
          if (tag === 'BR' || tag === 'P' || tag === 'DIV' || tag === 'HR' || tag === 'LI' || /^H[1-6]$/.test(tag)) break;
          if (tag !== 'A') {
            var t2 = (node.textContent || '').replace(/\s+/g, ' ');
            if (t2) parts.unshift(t2);
          }
        }
        node = node.previousSibling;
      }
      return parts.join('').replace(/\s+/g, ' ').replace(/^[\s\-\u2013\u2014\/|:]+|[\s\-\u2013\u2014\/|:]+$/g, '');
    }

    var joined = collectBefore(a);
    // RedeCanais wraps <a>Assistir</a> inside <strong><a>Assistir</a></strong>; walk up inline wrappers!
    var cur = a;
    var up = 0;
    while (!joined && cur && tzIsInlineWrap(cur.parentNode) && up < 3) {
      cur = cur.parentNode;
      up++;
      joined = collectBefore(cur);
    }
    if (!joined) {
      joined = (a.getAttribute('title') || a.textContent || '').replace(/\s+/g, ' ').trim();
    }
    if (joined.length > 96) joined = joined.slice(0, 93) + '...';
    return joined;
  }

  function tzFindSeasonForAnchor(a) {
    var node = a;
    var up = 0;
    while (node && tzIsInlineWrap(node.parentNode) && up < 3) {
      node = node.parentNode;
      up++;
    }
    var cur = node ? node.previousSibling : null;
    var guard = 0;
    while (cur && guard < 250) {
      guard++;
      var txt = (cur.textContent || '').replace(/\s+/g, ' ').trim();
      if (txt && txt.length <= 40) {
        var m = txt.match(/^(\d+\s*[\u00aa\u00ba\u00b0]?\s*temporada|temporada\s*\d+)/i);
        if (m) return m[1].replace(/\s+/g, ' ');
      }
      cur = cur.previousSibling;
    }
    return '';
  }

  function tzParseEpisodes(doc, baseUrl) {
    if (!doc) return [];
    var anchors = doc.querySelectorAll('a[href]');
    var out = [];
    var seen = {};
    for (var i = 0; i < anchors.length; i++) {
      var a = anchors[i];
      if (a.closest && a.closest('header, nav, #myNavmenu, footer, .container-footer')) continue;
      var rawHref = a.getAttribute('href') || '';
      if (!rawHref || rawHref.charAt(0) === '#' || rawHref.indexOf('javascript:') === 0) continue;
      var txt = (a.textContent || '').replace(/\s+/g, ' ').trim();
      var lowTxt = txt.toLowerCase();
      var abs = tzRebaseIfDead(tzAbsUrl(rawHref, baseUrl));
      var lowUrl = abs.toLowerCase();
      if (lowUrl.indexOf('/browse-') >= 0 || lowUrl.indexOf('/mapafilmes') >= 0 ||
          lowUrl.indexOf('/mapaseries') >= 0 || lowUrl.indexOf('/search.php') >= 0) continue;
      var isEpText = (lowTxt === 'assistir' || lowTxt.indexOf('dublad') >= 0 || lowTxt.indexOf('legendad') >= 0);
      var isEpUrl = /episodio|epis%c3%b3dio|temporada|ep-?\d|s\d+e\d+/i.test(lowUrl);
      if (!isEpText && !isEpUrl) continue;
      if (seen[abs]) continue;
      seen[abs] = true;
      var badge = (lowTxt.indexOf('legendad') >= 0 || lowUrl.indexOf('legendad') >= 0)
        ? 'LEG'
        : ((lowTxt.indexOf('dublad') >= 0 || lowUrl.indexOf('dublad') >= 0) ? 'DUB' : 'PLAY');
      var lbl = tzExtractLabel(a);
      if (!lbl || /^(assistir|dublado|legendado)$/i.test(lbl)) {
        lbl = 'Epis\u00f3dio ' + (out.length + 1);
      }
      var season = tzFindSeasonForAnchor(a);
      if (season && lbl.toLowerCase().indexOf('temporada') === -1) {
        lbl = season.replace(/temporada/i, 'Temp') + ' \u2022 ' + lbl;
      }
      out.push({ url: abs, title: lbl, badge: badge });
    }
    return out;
  }

  function tzParseChannelCards(doc, baseUrl) {
    if (!doc) return [];
    var anchors = doc.querySelectorAll('a[href*="/canais-de-tv/"], .thumbnail a[href], .pm-video-thumb a[href], h3 a[href], a[href]');
    var out = [];
    var seen = {};
    for (var i = 0; i < anchors.length; i++) {
      var a = anchors[i];
      var rawHref = (a.getAttribute('href') || '').trim();
      if (!rawHref || rawHref.charAt(0) === '#' || rawHref.indexOf('javascript:') === 0) continue;
      var abs = tzRebaseIfDead(tzAbsUrl(rawHref, baseUrl));
      var low = abs.toLowerCase();
      if (!abs || seen[abs]) continue;
      if (low.indexOf('/browse-') >= 0 || low.indexOf('/user/') >= 0 || low.indexOf('/login') >= 0 ||
          low.indexOf('/register') >= 0 || low.indexOf('/contact') >= 0 || low.indexOf('/search') >= 0 ||
          low.indexOf('/player3/') >= 0 || low.indexOf('/assets/') >= 0 ||
          low.indexOf('t.me/') >= 0 || low.indexOf('sex') >= 0 || /\/canais-de-tv\/?(index\.html)?$/i.test(low)) continue;
      if (!/_[0-9a-f]{6,16}\.html?$/i.test(low) && low.indexOf('ao-vivo') === -1) continue;

      var numEl = a.querySelector ? a.querySelector('.number') : null;
      var numTxt = numEl ? (numEl.textContent || '').replace(/\s+/g, '').trim() : '';
      var img = a.querySelector ? a.querySelector('img') : null;
      var lbl = (img && (img.getAttribute('alt') || img.getAttribute('title'))) || a.getAttribute('title') || '';
      lbl = String(lbl || '').replace(/\s+/g, ' ').trim();
      if (!lbl || lbl.length < 2) {
        lbl = (a.textContent || '').replace(/\s+/g, ' ').replace(/^\d{2,4}\s+/, '').replace(/\bAssistindo\b/ig, '').replace(/\s+/g, ' ').trim();
      }
      if (!lbl || lbl.length < 2) continue;
      if (numTxt && lbl.indexOf(numTxt) !== 0) {
        lbl = numTxt + ' \u2022 ' + lbl;
      }
      seen[abs] = true;
      out.push({ url: abs, title: lbl, badge: 'AO VIVO' });
      if (out.length >= 400) break;
    }
    return out;
  }

  function tzSeriesKey(url) {
    return 'rc_tz_ep_' + String(url || '').replace(/^https?:\/\/[^\/]+/i, '').slice(0, 80);
  }

  function tzFocusEp(idx) {
    var list = document.getElementById('rc-tz-ep-list');
    if (!list || tzEpisodes.length === 0) return;
    tzEpIdx = Math.max(0, Math.min(tzEpisodes.length - 1, idx));
    var items = list.children;
    for (var i = 0; i < items.length; i++) {
      if (i === tzEpIdx) {
        items[i].className = 'rc-tz-ep-item is-focused';
        try { items[i].scrollIntoView({ block: 'nearest' }); } catch (e) {
          try { items[i].scrollIntoView(false); } catch (e2) {}
        }
        if (window.__rcTzSyncDomFocus) window.__rcTzSyncDomFocus(items[i]);
      } else {
        items[i].className = 'rc-tz-ep-item';
      }
    }
  }

  var tzSeriesListUrl = '';

  function tzShowEpisodePicker(title, items, kind, sourceUrl) {
    tzEnsureOverlays();
    tzHideLoading();
    tzHideError();
    tzEpisodes = items;
    tzEpKind = kind || 'episodes';
    tzSeriesTitle = title || 'Epis\u00f3dios';
    tzSeriesListUrl = sourceUrl || '';
    if (tzEpKind === 'episodes' && items && items.length >= 2) {
      tzSaveEpNextMap(items, tzSeriesTitle, tzSeriesPoster, tzSeriesListUrl);
    }
    var titleEl = document.getElementById('rc-tz-ep-title');
    if (titleEl) titleEl.textContent = tzSeriesTitle + ' (' + items.length + ')';
    var list = document.getElementById('rc-tz-ep-list');
    if (list) {
      list.innerHTML = '';
      for (var i = 0; i < items.length; i++) {
        (function(epIdx, ep) {
          var row = document.createElement('div');
          row.className = 'rc-tz-ep-item';
          var spanT = document.createElement('span');
          spanT.textContent = ep.title;
          var spanB = document.createElement('span');
          spanB.className = 'rc-tz-ep-badge';
          spanB.textContent = ep.badge || 'PLAY';
          row.appendChild(spanT);
          row.appendChild(spanB);
          row.onclick = function() {
            tzFocusEp(epIdx);
            if (tzEpKind === 'episodes' && tzSeriesListUrl) {
              try { localStorage.setItem(tzSeriesKey(tzSeriesListUrl), String(epIdx)); } catch (eS) {}
            }
            var fullT = tzEpKind === 'tv' ? ep.title : (tzSeriesTitle + ' \u2022 ' + ep.title);
            window.__rcTizenOpenUrl(ep.url, fullT, tzSeriesPoster, tzEpKind === 'tv' ? 'tv' : 'episode');
          };
          list.appendChild(row);
        })(i, items[i]);
      }
    }
    var overlay = document.getElementById('rc-tz-ep-overlay');
    tzSetVisible(overlay, 'flex');
    tzEpVisible = true;
    var startIdx = 0;
    if (tzEpKind === 'episodes' && tzSeriesListUrl) {
      try {
        var savedI = parseInt(localStorage.getItem(tzSeriesKey(tzSeriesListUrl)) || '0', 10);
        if (savedI > 0 && savedI < items.length) startIdx = savedI;
      } catch (eR) {}
    }
    tzFocusEp(startIdx);
  }

  function tzCloseEpisodePicker() {
    var overlay = document.getElementById('rc-tz-ep-overlay');
    tzSetVisible(overlay, 'none');
    tzEpVisible = false;
    tzEpisodes = [];
    try {
      if (window.__rcTvNav && window.__rcTvNav.refreshContinueWatching) {
        window.__rcTvNav.refreshContinueWatching();
      }
    } catch (eCw) {}
    tzRestoreHomeFocus();
  }

  function tzFmtTime(sec) {
    sec = Math.max(0, Math.floor(sec || 0));
    var h = Math.floor(sec / 3600);
    var m = Math.floor((sec % 3600) / 60);
    var s = sec % 60;
    var mm = (m < 10 ? '0' : '') + m;
    var ss = (s < 10 ? '0' : '') + s;
    return h > 0 ? (h + ':' + mm + ':' + ss) : (mm + ':' + ss);
  }

  function tzHideHud() {
    clearTimeout(tzHudTimer);
    tzHudTimer = 0;
    if (tzSubPickerVisible) {
      tzCloseSubPicker(true);
    }
    var t2 = document.getElementById('rc-tz-player-hud-top');
    var b2 = document.getElementById('rc-tz-player-hud-bot');
    var o2 = document.getElementById('rc-tz-player-overlay');
    if (t2) t2.className = 'rc-tz-hud-hidden';
    if (b2) b2.className = 'rc-tz-hud-hidden';
    if (o2 && o2.classList) o2.classList.remove('rc-tz-hud-open');
  }

  function tzScheduleHudHide(customDelayMs) {
    clearTimeout(tzHudTimer);
    tzHudTimer = 0;
    if (!tzPlayerVisible) return;
    var v = document.getElementById('rc-tz-player-video');
    if (v && v.ended) return;
    if (v && !v.paused && tzUserPaused) {
      tzUserPaused = false;
    }
    if (tzUserPaused && (!v || v.paused)) return;
    var delay = customDelayMs || (tzSubPickerVisible ? 6000 : 4000);
    tzHudTimer = setTimeout(function() {
      tzHudTimer = 0;
      if (!tzPlayerVisible) return;
      var v2 = document.getElementById('rc-tz-player-video');
      if (v2 && v2.ended) return;
      if (tzUserPaused && (!v2 || v2.paused)) return;
      tzHideHud();
    }, delay);
  }

  function tzShowHud(customDelayMs) {
    var top = document.getElementById('rc-tz-player-hud-top');
    var bot = document.getElementById('rc-tz-player-hud-bot');
    var overlay = document.getElementById('rc-tz-player-overlay');
    if (top) top.className = '';
    if (bot) bot.className = '';
    if (overlay && overlay.classList) overlay.classList.add('rc-tz-hud-open');
    tzScheduleHudHide(customDelayMs);
  }

  function tzCenterToast(msg, keep) {
    var el = document.getElementById('rc-tz-hud-toast');
    if (!el) return;
    el.textContent = msg;
    el.style.display = 'block';
    clearTimeout(tzCenterToastTimer);
    if (!keep) {
      tzCenterToastTimer = setTimeout(function() {
        el.style.display = 'none';
      }, 1600);
    }
  }

  /* ===== Tizen PT-BR Subtitle Engine (OpenSubtitles v3 + Cinemeta + TMDB PT-BR) ===== */
  var tzSubSeq = 0;
  var tzSubXhrs = [];
  var tzSubCandidates = [];
  var tzSubSelectedIdx = -1; // -1 = disabled/none
  var tzSubTrack = null;
  var tzSubCueHint = -1;
  var tzSubLastRendered = '';
  var tzSubOffsetMs = 0;
  var tzSubRenderTimer = 0;
  var tzSubRetryTimer = 0;
  var tzSubRetried = false;
  var tzSubStatus = 'idle'; // idle | searching | ready | empty | off
  var tzSubEnabled = true;
  var tzSubPickerVisible = false;
  var tzSubPickerItems = [];
  var tzSubPickerIdx = 0;
  var tzSubImdbCache = {};
  var tzSubImdbKeys = [];
  var tzSubSizes = [
    { key: 'xs', label: 'Pequena (24px)', px: 24, padV: 6, padH: 14 },
    { key: 'sm', label: 'M\u00e9dia (28px)', px: 28, padV: 7, padH: 16 },
    { key: 'md', label: 'Grande (34px)', px: 34, padV: 8, padH: 18 },
    { key: 'lg', label: 'Muito Grande (40px)', px: 40, padV: 9, padH: 20 },
    { key: 'xl', label: 'Extra Grande (46px)', px: 46, padV: 10, padH: 22 }
  ];
  var tzSubSizeIdx = 2; // Default: Grande (34px)
  try {
    var savedSubPref = localStorage.getItem('rc_tz_sub_enabled');
    if (savedSubPref === '0') tzSubEnabled = false;
    var savedSubSize = localStorage.getItem('rc_tz_sub_size');
    if (savedSubSize) {
      for (var si = 0; si < tzSubSizes.length; si++) {
        if (tzSubSizes[si].key === savedSubSize) { tzSubSizeIdx = si; break; }
      }
    }
  } catch (eSubP) {}

  function tzApplySubSize() {
    var cfg = tzSubSizes[tzSubSizeIdx] || tzSubSizes[2];
    var el = document.getElementById('rc-tz-sub-text');
    if (el) {
      el.style.fontSize = cfg.px + 'px';
      el.style.padding = cfg.padV + 'px ' + cfg.padH + 'px';
      el.style.lineHeight = '1.38';
      el.style.borderRadius = '0';
    }
  }

  window.__rcTzGetSubSizeLabel = function() {
    var cfg = tzSubSizes[tzSubSizeIdx] || tzSubSizes[2];
    return cfg.label;
  };

  window.__rcTzCycleSubSize = function(step) {
    var d = step || 1;
    tzSubSizeIdx = (tzSubSizeIdx + d + tzSubSizes.length) % tzSubSizes.length;
    var cfg = tzSubSizes[tzSubSizeIdx];
    try { localStorage.setItem('rc_tz_sub_size', cfg.key); } catch (eSz) {}
    tzApplySubSize();
    return cfg;
  };

  function tzSubUpdateBadge() {
    var b = document.getElementById('rc-tz-hud-sub-badge');
    if (!b) return;
    if (tzCurType === 'tv') {
      b.style.display = 'none';
      return;
    }
    b.style.display = 'block';
    if (!tzSubEnabled || (tzSubStatus === 'off')) {
      b.textContent = 'CC: Off';
    } else if (tzSubStatus === 'searching') {
      b.textContent = 'CC: Buscando...';
    } else if (tzSubStatus === 'ready' && tzSubSelectedIdx >= 0 && tzSubCandidates[tzSubSelectedIdx]) {
      var lbl = tzSubCandidates[tzSubSelectedIdx].label || 'PT-BR';
      var offStr = tzSubOffsetMs !== 0 ? (' ' + (tzSubOffsetMs > 0 ? '+' : '') + (tzSubOffsetMs / 1000).toFixed(1) + 's') : '';
      b.textContent = 'CC: ' + lbl + offStr;
    } else if (tzSubStatus === 'empty') {
      b.textContent = 'CC: N/D';
    } else {
      b.textContent = 'CC';
    }
  }

  function tzSubAbortAll() {
    tzSubSeq++;
    clearTimeout(tzSubRetryTimer);
    tzSubRetryTimer = 0;
    while (tzSubXhrs.length > 0) {
      var x = tzSubXhrs.pop();
      try { x.abort(); } catch (e) {}
    }
  }

  function tzSubClearText() {
    tzSubLastRendered = '';
    var el = document.getElementById('rc-tz-sub-text');
    if (el) {
      el.textContent = '';
      el.style.display = 'none';
    }
  }

  function tzSubStopLoop() {
    clearInterval(tzSubRenderTimer);
    tzSubRenderTimer = 0;
    tzSubClearText();
  }

  function tzSubResetState() {
    tzSubAbortAll();
    tzSubStopLoop();
    tzCloseSubPicker();
    tzSubCandidates = [];
    tzSubSelectedIdx = -1;
    tzSubTrack = null;
    tzSubCueHint = -1;
    tzSubOffsetMs = 0;
    tzSubRetried = false;
    tzSubStatus = tzSubEnabled ? 'idle' : 'off';
    tzSubUpdateBadge();
  }

  function tzSubGetJson(url, seq, cb, timeoutMs) {
    if (seq !== tzSubSeq) return;
    var done = false;
    var xhr = new XMLHttpRequest();
    tzSubXhrs.push(xhr);
    function finish(text) {
      if (done) return;
      done = true;
      var i = tzSubXhrs.indexOf(xhr);
      if (i >= 0) tzSubXhrs.splice(i, 1);
      if (seq !== tzSubSeq) return;
      cb(text);
    }
    try {
      xhr.open('GET', url, true);
      xhr.timeout = timeoutMs || 9000;
    } catch (eO) {
      finish('');
      return;
    }
    xhr.onreadystatechange = function() {
      if (xhr.readyState === 4) {
        if (xhr.status >= 200 && xhr.status < 300) {
          finish(xhr.responseText || '');
        } else {
          finish('');
        }
      }
    };
    xhr.onerror = function() { finish(''); };
    xhr.ontimeout = function() { finish(''); };
    try { xhr.send(); } catch (eS) { finish(''); }
  }

  function tzSubNormCompare(s) {
    var low = String(s || '').toLowerCase();
    var from = '\u00e0\u00e1\u00e2\u00e3\u00e4\u00e7\u00e8\u00e9\u00ea\u00eb\u00ec\u00ed\u00ee\u00ef\u00f1\u00f2\u00f3\u00f4\u00f5\u00f6\u00f9\u00fa\u00fb\u00fc\u00fd\u00ff';
    var to = 'aaaaaceeeeiiiinooooouuuuyy';
    var out = '';
    for (var i = 0; i < low.length; i++) {
      var ch = low.charAt(i);
      var idx = from.indexOf(ch);
      out += idx >= 0 ? to.charAt(idx) : ch;
    }
    return out.replace(/[^a-z0-9]+/g, ' ').replace(/^\s+|\s+$/g, '');
  }

  function tzSubExtractYear(s) {
    var str = String(s || '');
    var re = /\b(19\d{2}|20\d{2})\b/g;
    var m;
    var y = 0;
    while ((m = re.exec(str)) !== null) {
      var n = parseInt(m[1], 10);
      if (n >= 1920 && n <= 2030) y = n;
    }
    return y;
  }

  function tzSubParseEpisode(pageUrl, title) {
    var combined = (String(title || '') + ' ' + String(pageUrl || '')).trim();
    if (!combined) return { isSeries: false, season: 0, episode: 0 };
    var m = combined.match(/(?:^|[^a-z0-9])s(\d{1,2})\s*[ex](\d{1,3})(?:[^0-9]|$)/i);
    if (m) return { isSeries: true, season: parseInt(m[1], 10) || 1, episode: parseInt(m[2], 10) || 1 };
    m = combined.match(/(\d{1,2})[a\u00aa\u00b0]?\s*[-_ ]*temp(?:orada)?.*?ep(?:is[o\u00f3]dio)?\.?\s*[-_ ]*(\d{1,3})/i);
    if (m) return { isSeries: true, season: parseInt(m[1], 10) || 1, episode: parseInt(m[2], 10) || 1 };
    m = combined.match(/temp(?:orada)?\s*[-_ ]*(\d{1,2}).*?ep(?:is[o\u00f3]dio)?\.?\s*[-_ ]*(\d{1,3})/i);
    if (m) return { isSeries: true, season: parseInt(m[1], 10) || 1, episode: parseInt(m[2], 10) || 1 };
    m = combined.match(/(?:^|[^a-z0-9])t(\d{1,2})\s*[-_ ]*e(?:p)?(\d{1,3})(?:[^0-9]|$)/i);
    if (m) return { isSeries: true, season: parseInt(m[1], 10) || 1, episode: parseInt(m[2], 10) || 1 };
    m = combined.match(/(?:^|[^0-9])(\d{1,2})\s*[xX]\s*(\d{1,3})(?:[^0-9]|$)/);
    if (m) {
      var s = parseInt(m[1], 10) || 0;
      var e = parseInt(m[2], 10) || 0;
      if (s >= 1 && s <= 40 && e >= 1 && e <= 500) return { isSeries: true, season: s, episode: e };
    }
    m = combined.match(/(?:epis[o\u00f3]dio|\bep\.?)\s*[-_ ]*(\d{1,3})(?:[^0-9]|$)/i);
    if (m) return { isSeries: true, season: 1, episode: parseInt(m[1], 10) || 1 };
    return { isSeries: false, season: 0, episode: 0 };
  }

  function tzSubCleanTitleChunk(raw) {
    var s = String(raw || '').trim();
    if (!s) return '';
    s = s.replace(/\s*\u2022.*$/, '');
    s = s.replace(/\s*[-|]\s*redecanais.*$/i, '');
    s = s.replace(/^\s*assistir\s+/i, '');
    s = s.replace(/\blista\s+de\s+epis[o\u00f3]dios\b.*$/i, '');
    s = s.replace(/\bdublado\s+e\s+legendado\b/gi, ' ');
    s = s.replace(/\blegendado\s+e\s+dublado\b/gi, ' ');
    s = s.replace(/\b\d{1,2}\s*[a\u00aa\u00ba\u00b0]?\s*temp(?:orada)?\.?\b.*$/i, '');
    s = s.replace(/\btemp(?:orada)?\.?\s*\d{1,2}\b.*$/i, '');
    s = s.replace(/\bt\d{1,2}\s*[-_ ]*e(?:p)?\d{1,3}\b.*$/i, '');
    s = s.replace(/\bs\d{1,2}\s*[ex]\d{1,3}\b.*$/i, '');
    s = s.replace(/\b\d{1,2}\s*[xX]\s*\d{1,3}\b.*$/i, '');
    s = s.replace(/\b(?:epis[o\u00f3]dio|ep\.?)\s*\d{1,3}\b.*$/i, '');
    s = s.replace(/\b(dublado|legendado|dual\s*[a\u00e1]udio|nacional|online|gr[a\u00e1]tis|completo|full\s*hd|1080p|720p|480p|2160p|4k|hd|bluray|web-dl|iptv|hdcam|cam|oficial)\b/gi, ' ');
    s = s.replace(/\(?\b(19\d{2}|20\d{2})\b\)?/g, ' ');
    s = s.replace(/[\(\)\[\]]/g, ' ');
    s = s.replace(/(?:[\s\-\u2013\u2014:|\/\u2022])+$/g, '');
    s = s.replace(/^[\s\-\u2013\u2014:|\/\u2022]+/g, '');
    s = s.replace(/\s+/g, ' ').replace(/^\s+|\s+$/g, '');
    return s;
  }

  function tzSubCleanTitle(rawTitle, pageUrl, fallbackTitle) {
    var s = tzSubCleanTitleChunk(rawTitle);
    if (s.length < 2 && pageUrl) {
      var slug = String(pageUrl).replace(/^https?:\/\/[^\/]+/i, '');
      var sl = slug.lastIndexOf('/');
      if (sl >= 0) slug = slug.substring(sl + 1);
      slug = slug.replace(/\?.*$/, '').replace(/_[0-9a-f]{6,16}\.html?$/i, '').replace(/\.html?$/i, '');
      s = tzSubCleanTitleChunk(slug.replace(/[-_]+/g, ' '));
    }
    if (s.length < 2 && fallbackTitle) {
      s = tzSubCleanTitleChunk(fallbackTitle);
    }
    return s;
  }

  function tzSubScoreTitleMatch(normQuery, normCand, targetYear, candYear, rankIdx) {
    if (!normQuery || !normCand) return 0;
    var score = 0;
    if (normQuery === normCand) score += 90;
    else if (normCand.indexOf(normQuery) === 0 || normQuery.indexOf(normCand) === 0) score += 65;
    else if (normCand.indexOf(normQuery) !== -1 || normQuery.indexOf(normCand) !== -1) score += 45;
    else {
      var qWords = normQuery.split(' ');
      var hits = 0;
      for (var i = 0; i < qWords.length; i++) {
        if (qWords[i].length >= 2 && normCand.indexOf(qWords[i]) !== -1) hits++;
      }
      if (qWords.length > 0 && hits > 0) score += Math.floor((hits * 40) / qWords.length);
    }
    if (targetYear > 0 && candYear > 0) {
      var diff = Math.abs(targetYear - candYear);
      if (diff === 0) {
        score += 45;
        if (rankIdx === 0) score += 25;
      } else if (diff === 1) {
        score += 20;
      } else if (diff >= 4) {
        score -= 30;
      }
    }
    score -= rankIdx * 10;
    return score;
  }

  function tzSubCachePut(k, v) {
    if (!k || !v) return;
    tzSubImdbCache[k] = v;
    var pos = tzSubImdbKeys.indexOf(k);
    if (pos >= 0) tzSubImdbKeys.splice(pos, 1);
    tzSubImdbKeys.push(k);
    while (tzSubImdbKeys.length > 20) {
      var old = tzSubImdbKeys.shift();
      delete tzSubImdbCache[old];
    }
  }

  function tzSubFetchTmdbMetaImdb(type, tmdbId, seq, cb) {
    var url = 'https://tmdb.elfhosted.com/meta/' + type + '/' + encodeURIComponent(tmdbId) + '.json';
    tzSubGetJson(url, seq, function(txt) {
      if (!txt) { cb(''); return; }
      try {
        var root = JSON.parse(txt);
        var meta = root && root.meta;
        if (meta) {
          var im = String(meta.imdb_id || '').trim().toLowerCase();
          if (/^tt\d{5,10}$/.test(im)) { cb(im); return; }
          var id2 = String(meta.id || '').trim().toLowerCase();
          if (/^tt\d{5,10}$/.test(id2)) { cb(id2); return; }
        }
      } catch (e) {}
      cb('');
    }, 8000);
  }

  function tzSubSearchCinemetaList(type, query, targetYear, seq, cb) {
    var url = 'https://v3-cinemeta.strem.io/catalog/' + type + '/top/search=' + encodeURIComponent(query) + '.json';
    tzSubGetJson(url, seq, function(txt) {
      if (!txt) { cb([]); return; }
      try {
        var root = JSON.parse(txt);
        var metas = (root && root.metas) || [];
        var normQ = tzSubNormCompare(query);
        var ranked = [];
        for (var i = 0; i < metas.length && i < 8; i++) {
          var m = metas[i];
          if (!m) continue;
          var id = String(m.id || m.imdb_id || '').trim().toLowerCase();
          if (!/^tt\d{5,10}$/.test(id)) continue;
          var sc = tzSubScoreTitleMatch(normQ, tzSubNormCompare(m.name || ''), targetYear, tzSubExtractYear(m.releaseInfo || ''), i);
          if (sc >= 20) ranked.push({ id: id, score: sc, rankIdx: i });
        }
        ranked.sort(function(a, b) {
          if (b.score !== a.score) return b.score - a.score;
          return a.rankIdx - b.rankIdx;
        });
        cb(ranked);
      } catch (e) { cb([]); }
    }, 8000);
  }

  function tzSubSearchTmdbPtList(type, query, targetYear, seq, cb) {
    var url = 'https://tmdb.elfhosted.com/%7B%22language%22%3A%22pt-BR%22%7D/catalog/' + type + '/tmdb.top/search=' + encodeURIComponent(query) + '.json';
    tzSubGetJson(url, seq, function(txt) {
      if (!txt) { cb([]); return; }
      try {
        var root = JSON.parse(txt);
        var metas = (root && root.metas) || [];
        var normQ = tzSubNormCompare(query);
        var ranked = [];
        var firstTmdbFallback = '';
        var firstTmdbScore = -1;
        for (var i = 0; i < metas.length && i < 8; i++) {
          var m = metas[i];
          if (!m) continue;
          var imdb = String(m.imdb_id || '').trim().toLowerCase();
          var mid = String(m.id || '').trim();
          var sc = tzSubScoreTitleMatch(normQ, tzSubNormCompare(m.name || ''), targetYear, tzSubExtractYear(m.releaseInfo || m.year || ''), i);
          if (sc < 15) continue;
          if (/^tt\d{5,10}$/.test(imdb)) {
            ranked.push({ id: imdb, score: sc, rankIdx: i });
          } else if (mid.indexOf('tmdb:') === 0 && !firstTmdbFallback) {
            firstTmdbFallback = mid;
            firstTmdbScore = sc;
          }
        }
        ranked.sort(function(a, b) {
          if (b.score !== a.score) return b.score - a.score;
          return a.rankIdx - b.rankIdx;
        });
        if (ranked.length === 0 && firstTmdbFallback) {
          tzSubFetchTmdbMetaImdb(type, firstTmdbFallback, seq, function(imResolved) {
            if (seq !== tzSubSeq) return;
            cb(imResolved ? [{ id: imResolved, score: firstTmdbScore, rankIdx: 0 }] : []);
          });
          return;
        }
        cb(ranked);
      } catch (e) { cb([]); }
    }, 9000);
  }

  function tzSubResolveImdbCandidates(mediaId, type, rawTitle, pageUrl, yearHint, seq, cb, fallbackTitle) {
    var out = [];
    var seen = {};
    function pushId(id) {
      var s = String(id || '').trim().toLowerCase();
      if (!/^tt\d{5,10}$/.test(s) || seen[s]) return;
      seen[s] = true;
      out.push(s);
    }

    var cleaned = tzSubCleanTitle(rawTitle, pageUrl, fallbackTitle);
    var targetYear = tzSubExtractYear(yearHint) || tzSubExtractYear(rawTitle) || tzSubExtractYear(pageUrl);
    var cacheKey = cleaned.length >= 2 ? (type + '|' + cleaned.toLowerCase() + '|' + targetYear) : '';

    function afterSeed() {
      if (seq !== tzSubSeq) return;
      if (cleaned.length < 2) { cb(out); return; }
      if (cacheKey && tzSubImdbCache[cacheKey]) pushId(tzSubImdbCache[cacheKey]);
      // 1. Query TMDB PT-BR FIRST (RedeCanais titles are Brazilian Portuguese, e.g. "Duna" -> tt1160419)
      tzSubSearchTmdbPtList(type, cleaned, targetYear, seq, function(tmdbList) {
        if (seq !== tzSubSeq) return;
        for (var i = 0; i < tmdbList.length && out.length < 4; i++) {
          pushId(tmdbList[i].id);
        }
        if (out.length >= 2) {
          if (cacheKey && !tzSubImdbCache[cacheKey]) tzSubCachePut(cacheKey, out[0]);
          cb(out);
          return;
        }
        // 2. Supplement/fallback with Cinemeta (handles English titles & rare PT misses)
        tzSubSearchCinemetaList(type, cleaned, targetYear, seq, function(cmList) {
          if (seq !== tzSubSeq) return;
          for (var j = 0; j < cmList.length && out.length < 5; j++) {
            pushId(cmList[j].id);
          }
          if (cacheKey && out.length > 0 && !tzSubImdbCache[cacheKey]) tzSubCachePut(cacheKey, out[0]);
          cb(out);
        });
      });
    }

    var mid = String(mediaId || '').trim();
    if (/^tt\d{5,10}$/i.test(mid)) {
      pushId(mid);
      afterSeed();
      return;
    }
    if (mid.indexOf('tmdb:') === 0) {
      if (tzSubImdbCache[mid]) {
        pushId(tzSubImdbCache[mid]);
        afterSeed();
        return;
      }
      tzSubFetchTmdbMetaImdb(type, mid, seq, function(im) {
        if (seq !== tzSubSeq) return;
        if (im) { tzSubCachePut(mid, im); pushId(im); }
        afterSeed();
      });
      return;
    }
    afterSeed();
  }

  function tzSubMapLangPriority(lang) {
    var l = String(lang || '').trim().toLowerCase();
    if (l === 'pob' || l === 'pb' || l === 'pt-br' || l === 'pt_br' || l === 'brazilian') return 0;
    if (l === 'por' || l === 'pt' || l === 'portuguese') return 1;
    return -1;
  }

  function tzSubScoreDubMeta(fileName, relName) {
    var meta = (String(fileName || '') + ' ' + String(relName || '')).toLowerCase();
    var score = 0;
    var tag = '';
    if (meta.indexOf('dublado') !== -1 || meta.indexOf('.dub.') !== -1 || meta.indexOf('_dub_') !== -1 ||
        meta.indexOf('[dub') !== -1 || meta.indexOf('closed caption') !== -1 || meta.indexOf('.cc.') !== -1 ||
        meta.indexOf('_cc_') !== -1 || meta.indexOf('[cc]') !== -1 || meta.indexOf('(cc)') !== -1 ||
        meta.indexOf('sdh') !== -1 || meta.indexOf('para surdos') !== -1) {
      score += 95;
      tag = 'CC';
    }
    if (meta.indexOf('netflix') !== -1 || meta.indexOf('.nf.') !== -1 || meta.indexOf('amzn') !== -1 ||
        meta.indexOf('amazon') !== -1 || meta.indexOf('prime') !== -1 || meta.indexOf('dsnp') !== -1 ||
        meta.indexOf('disney') !== -1 || meta.indexOf('hmax') !== -1 || meta.indexOf('hbomax') !== -1 ||
        meta.indexOf('atvp') !== -1 || meta.indexOf('globoplay') !== -1 || meta.indexOf('pmtp') !== -1 ||
        meta.indexOf('oficial') !== -1) {
      score += 55;
      if (!tag) tag = 'WEB';
    } else if (meta.indexOf('web-dl') !== -1 || meta.indexOf('webdl') !== -1 || meta.indexOf('webrip') !== -1 || meta.indexOf('web.') !== -1) {
      score += 30;
      if (!tag) tag = 'WEB';
    } else if (meta.indexOf('bluray') !== -1 || meta.indexOf('bdrip') !== -1 || meta.indexOf('brrip') !== -1) {
      score += 12;
    }
    if (meta.indexOf('cd2') !== -1 || meta.indexOf('2 of 2') !== -1) score -= 90;
    if (meta.indexOf('cd1') !== -1 || meta.indexOf('1 of 2') !== -1) score -= 50;
    if (meta.indexOf('cam') !== -1 || meta.indexOf('hdts') !== -1 || meta.indexOf('telesync') !== -1 || meta.indexOf('dvdrip') !== -1) score -= 18;
    if (meta.indexOf('google') !== -1 || meta.indexOf('traduzido') !== -1 || meta.indexOf('machine') !== -1) score -= 35;
    return { score: score, tag: tag };
  }

  function tzSubParseTsMs(hStr, mStr, sStr, msStr) {
    var h = hStr ? parseInt(hStr, 10) : 0;
    var m = parseInt(mStr, 10);
    var s = parseInt(sStr, 10);
    var ms = parseInt(msStr, 10);
    if (msStr.length === 1) ms *= 100;
    else if (msStr.length === 2) ms *= 10;
    return ((h * 3600) + (m * 60) + s) * 1000 + ms;
  }

  function tzSubCleanCueLine(raw) {
    var s = String(raw || '');
    s = s.replace(/\{\\[^}]*\}/g, '');
    s = s.replace(/<[^>]+>/g, '');
    s = s.replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#39;/g, "'")
         .replace(/&apos;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>')
         .replace(/&nbsp;/g, ' ').replace(/^\s+|\s+$/g, '');
    return s;
  }

  function tzSubIsPromoCue(txt) {
    var low = String(txt || '').toLowerCase();
    return low.indexOf('opensubtitles.org') !== -1 ||
           low.indexOf('opensubtitles.com') !== -1 ||
           low.indexOf('legendas.tv') !== -1 ||
           low.indexOf('subscene.com') !== -1 ||
           low.indexOf('advertise your product') !== -1;
  }

  function tzSubParseText(rawText) {
    if (!rawText) return null;
    if (rawText.length > 524288) rawText = rawText.substring(0, 524288);
    if (rawText.charCodeAt(0) === 0xFEFF) rawText = rawText.substring(1);
    var lines = rawText.replace(/\r\n/g, '\n').replace(/\r/g, '\n').split('\n');
    var starts = [];
    var ends = [];
    var texts = [];
    var tsRe = /(?:(\d{1,2}):)?(\d{2}):(\d{2})[.,](\d{1,3})\s*-->\s*(?:(\d{1,2}):)?(\d{2}):(\d{2})[.,](\d{1,3})/;
    var i = 0;
    var n = lines.length;
    while (i < n) {
      var line = lines[i].trim();
      i++;
      if (line.indexOf('-->') === -1) continue;
      var m = tsRe.exec(line);
      if (!m) continue;
      var sMs = tzSubParseTsMs(m[1], m[2], m[3], m[4]);
      var eMs = tzSubParseTsMs(m[5], m[6], m[7], m[8]);
      if (eMs <= sMs) eMs = sMs + 1500;
      var buf = [];
      while (i < n) {
        var tl = lines[i];
        if (!tl.trim()) { i++; break; }
        if (tl.indexOf('-->') !== -1 && tsRe.test(tl)) break;
        var cl = tzSubCleanCueLine(tl);
        if (cl) buf.push(cl);
        i++;
      }
      if (buf.length === 0) continue;
      var cue = buf.join('\n');
      if (tzSubIsPromoCue(cue)) continue;
      starts.push(sMs);
      ends.push(eMs);
      texts.push(cue);
    }
    var count = starts.length;
    if (count === 0) return null;
    // Insertion sort only if out-of-order
    var sorted = true;
    for (var k = 1; k < count; k++) {
      if (starts[k] < starts[k - 1]) { sorted = false; break; }
    }
    if (!sorted) {
      for (var a = 1; a < count; a++) {
        var sv = starts[a], ev = ends[a], tv = texts[a], j = a - 1;
        while (j >= 0 && starts[j] > sv) {
          starts[j + 1] = starts[j];
          ends[j + 1] = ends[j];
          texts[j + 1] = texts[j];
          j--;
        }
        starts[j + 1] = sv;
        ends[j + 1] = ev;
        texts[j + 1] = tv;
      }
    }
    var maxEnd = 0;
    for (var z = 0; z < count; z++) { if (ends[z] > maxEnd) maxEnd = ends[z]; }
    return { starts: starts, ends: ends, texts: texts, count: count, lastEndMs: maxEnd };
  }

  function tzSubFindCue(track, timeMs, hint) {
    if (!track || track.count <= 0 || timeMs < 0) return -1;
    var s = track.starts, e = track.ends, cnt = track.count;
    if (hint >= 0 && hint < cnt) {
      if (timeMs >= s[hint] && timeMs <= e[hint]) return hint;
      var nxt = hint + 1;
      if (nxt < cnt) {
        if (timeMs > e[hint] && timeMs < s[nxt]) return -1;
        if (timeMs >= s[nxt] && timeMs <= e[nxt]) return nxt;
      }
    }
    var lo = 0, hi = cnt - 1, cand = -1;
    while (lo <= hi) {
      var mid = (lo + hi) >>> 1;
      if (s[mid] <= timeMs) { cand = mid; lo = mid + 1; }
      else hi = mid - 1;
    }
    if (cand >= 0 && timeMs <= e[cand]) return cand;
    for (var b = cand - 1; b >= 0 && b >= cand - 2; b--) {
      if (timeMs >= s[b] && timeMs <= e[b]) return b;
    }
    return -1;
  }

  function tzSubTick() {
    if (!tzPlayerVisible || !tzSubEnabled || !tzSubTrack) {
      if (tzSubLastRendered) tzSubClearText();
      return;
    }
    var v = document.getElementById('rc-tz-player-video');
    if (!v) return;
    var tMs = Math.round((v.currentTime || 0) * 1000) + tzSubOffsetMs;
    var idx = tzSubFindCue(tzSubTrack, tMs, tzSubCueHint);
    tzSubCueHint = idx;
    var nextTxt = (idx >= 0) ? tzSubTrack.texts[idx] : '';
    if (nextTxt !== tzSubLastRendered) {
      tzSubLastRendered = nextTxt;
      var el = document.getElementById('rc-tz-sub-text');
      if (el) {
        if (nextTxt) {
          el.textContent = nextTxt;
          el.style.display = 'inline-block';
        } else {
          el.textContent = '';
          el.style.display = 'none';
        }
      }
    }
  }

  function tzSubStartLoop() {
    if (tzSubRenderTimer) clearInterval(tzSubRenderTimer);
    tzSubCueHint = -1;
    tzSubLastRendered = '';
    tzSubRenderTimer = setInterval(tzSubTick, 200);
    tzSubTick();
  }

  function tzSubScoreFit(track, cand, durMs) {
    var sc = (cand.langPriority === 0 ? 16 : 6) + (cand.qualityScore * 0.6) + (cand.hashMatched ? 60 : 0);
    if (track.count >= 80) sc += 10;
    else if (track.count >= 30) sc += 5;
    else sc -= 15;
    if (durMs > 60000 && track.lastEndMs > 0) {
      var ratio = track.lastEndMs / durMs;
      if (ratio >= 0.82 && ratio <= 1.005) sc += 80;
      else if (ratio >= 0.72 && ratio <= 1.02) sc += 55;
      else if (ratio > 1.02 && ratio <= 1.06) sc -= 20;
      else if (ratio > 1.06) sc -= 60;
      else if (ratio < 0.60) sc -= 55;
    }
    return sc;
  }

  function tzSubSelectTrackAt(idx, announce) {
    if (idx < 0 || idx >= tzSubCandidates.length) {
      tzSubEnabled = false;
      tzSubSelectedIdx = -1;
      tzSubTrack = null;
      tzSubStatus = 'off';
      try { localStorage.setItem('rc_tz_sub_enabled', '0'); } catch (e) {}
      tzSubStopLoop();
      tzSubUpdateBadge();
      if (announce) tzCenterToast('Legendas desativadas', false);
      return;
    }
    tzSubEnabled = true;
    try { localStorage.setItem('rc_tz_sub_enabled', '1'); } catch (e2) {}
    var cand = tzSubCandidates[idx];
    if (cand._track) {
      tzSubSelectedIdx = idx;
      tzSubTrack = cand._track;
      tzSubStatus = 'ready';
      tzSubStartLoop();
      tzSubUpdateBadge();
      if (announce) tzCenterToast('Legenda: ' + cand.label, false);
      return;
    }
    var seq = tzSubSeq;
    tzSubStatus = 'searching';
    tzSubUpdateBadge();
    tzSubGetJson(cand.url, seq, function(srtText) {
      if (seq !== tzSubSeq) return;
      var parsed = tzSubParseText(srtText);
      if (parsed && parsed.count >= 5) {
        cand._track = parsed;
        tzSubSelectedIdx = idx;
        tzSubTrack = parsed;
        tzSubStatus = 'ready';
        tzSubStartLoop();
        tzSubUpdateBadge();
        if (announce) tzCenterToast('Legenda: ' + cand.label, false);
      } else {
        tzSubStatus = tzSubTrack ? 'ready' : 'empty';
        tzSubUpdateBadge();
        if (announce) tzCenterToast('Falha ao baixar legenda', false);
      }
    }, 10000);
  }

  function tzSubStartSearch(isRetry) {
    if (tzCurType === 'tv' || !tzPlayerVisible) return;
    if (!tzSubEnabled && !isRetry) {
      tzSubStatus = 'off';
      tzSubUpdateBadge();
      return;
    }
    tzSubAbortAll();
    var seq = tzSubSeq;
    tzSubStatus = 'searching';
    tzSubUpdateBadge();

    var pMeta = window.__rcTzPendingMeta || {};
    var pageUrl = tzCurUrl || '';
    var title = tzCurTitle || pMeta.title || '';
    var fallbackTitle = pMeta.title || tzSeriesTitle || '';
    var ep = tzSubParseEpisode(pageUrl, title);
    var isSeries = ep.isSeries || tzCurType === 'episode' || pMeta.type === 'series';
    var resolvedType = isSeries ? 'series' : 'movie';
    var season = ep.season > 0 ? ep.season : 1;
    var episode = ep.episode > 0 ? ep.episode : 1;
    var yearHint = pMeta.year || '';
    var normTitle = tzSubNormCompare(title);
    var normPending = tzSubNormCompare(pMeta.title || '');
    var cleanedCur = tzSubCleanTitleChunk(title);
    var cleanedSlug = tzSubCleanTitle('', pageUrl, '');
    var normSlug = tzSubNormCompare(cleanedSlug);
    var isGenericCur = cleanedCur.length < 2;
    var freshMeta = !!(pMeta.ts && (Date.now() - pMeta.ts) < 300000);
    var compatibleType = (isSeries && pMeta.type === 'series') || (!isSeries && pMeta.type === 'movie');
    var matchesTitleOrSlug = !!(normPending && (
      (normTitle && (normTitle.indexOf(normPending.slice(0, 6)) !== -1 || normPending.indexOf(normTitle.slice(0, 6)) !== -1)) ||
      (normSlug && (normSlug.indexOf(normPending.slice(0, 6)) !== -1 || normPending.indexOf(normSlug.slice(0, 6)) !== -1))
    ));
    var mediaIdHint = (pMeta.id && (matchesTitleOrSlug || isGenericCur || (freshMeta && compatibleType)))
      ? pMeta.id
      : '';
    // If watching a series episode, never reuse a stale movie mediaId
    if (isSeries && pMeta.type === 'movie') mediaIdHint = '';

    function tryCandidates(typeToUse, imdbList, ci, allowAltFallback, firstNonEmpty) {
      if (seq !== tzSubSeq) return;
      if (!imdbList || ci >= imdbList.length || ci >= 4) {
        if (firstNonEmpty) {
          applyWinner(firstNonEmpty.list, firstNonEmpty.bestIdx);
          return;
        }
        if (allowAltFallback) {
          var altT = (typeToUse === 'series') ? 'movie' : 'series';
          tzSubResolveImdbCandidates('', altT, title, pageUrl, yearHint, seq, function(altList) {
            if (seq !== tzSubSeq) return;
            if (altList && altList.length > 0) tryCandidates(altT, altList, 0, false, null);
            else finishEmpty();
          }, fallbackTitle);
          return;
        }
        finishEmpty();
        return;
      }

      var imdbId = imdbList[ci];
      if (ci === 0 && typeToUse === 'series' && typeof tzIntroStartLookup === 'function') {
        tzIntroStartLookup(imdbId, true, season, episode);
      }
      var qId = (typeToUse === 'series') ? (imdbId + ':' + season + ':' + episode) : imdbId;
      var subUrl = 'https://opensubtitles-v3.strem.io/subtitles/' + typeToUse + '/' + qId + '.json';
      tzSubGetJson(subUrl, seq, function(rawJson) {
        if (seq !== tzSubSeq) return;
        var out = [];
        var seen = {};
        try {
          var root = JSON.parse(rawJson || '{}');
          var arr = (root && root.subtitles) || [];
          for (var i = 0; i < arr.length; i++) {
            var o = arr[i];
            if (!o || !o.url || seen[o.url]) continue;
            var prio = tzSubMapLangPriority(o.lang);
            if (prio < 0) continue;
            seen[o.url] = true;
            var scored = tzSubScoreDubMeta(o.subtitleFileName || '', o.movieReleaseName || '');
            out.push({
              id: o.id || String(i),
              url: o.url,
              lang: o.lang,
              langPriority: prio,
              qualityScore: scored.score,
              tag: scored.tag,
              hashMatched: o.m === 'h',
              _track: null
            });
          }
        } catch (eJ) {}
        if (out.length === 0) {
          tryCandidates(typeToUse, imdbList, ci + 1, allowAltFallback, firstNonEmpty);
          return;
        }
        out.sort(function(a, b) {
          if (a.langPriority !== b.langPriority) return a.langPriority - b.langPriority;
          var ar = a.qualityScore + (a.hashMatched ? 70 : 0);
          var br = b.qualityScore + (b.hashMatched ? 70 : 0);
          if (ar !== br) return br - ar;
          return 0;
        });
        var finalList = [];
        var counts = [0, 0];
        var limits = [8, 2];
        for (var k = 0; k < out.length; k++) {
          var c = out[k];
          if (counts[c.langPriority] >= limits[c.langPriority]) continue;
          counts[c.langPriority]++;
          var baseLbl = c.langPriority === 0 ? 'PT-BR' : 'PT';
          c.label = baseLbl + (c.tag ? (' ' + c.tag) : '') + ' ' + counts[c.langPriority] + (c.hashMatched ? ' \u2605' : '');
          finalList.push(c);
        }
        var vEl = document.getElementById('rc-tz-player-video');
        var durMs = (vEl && vEl.duration && isFinite(vEl.duration)) ? Math.round(vEl.duration * 1000) : 0;
        var tryMax = Math.min(3, finalList.length);
        var bestIdx = -1;
        var bestScore = -1e9;
        function evalCand(ei) {
          if (seq !== tzSubSeq) return;
          if (ei >= tryMax) {
            if (bestIdx >= 0 && finalList[bestIdx]._track) {
              var tr = finalList[bestIdx]._track;
              var runtimeMismatch = false;
              if (durMs > 60000 && tr.lastEndMs > 0) {
                var ratio = tr.lastEndMs / durMs;
                if (ratio < 0.55 || ratio > 1.15) runtimeMismatch = true;
              }
              var savedPack = firstNonEmpty || { list: finalList, bestIdx: bestIdx };
              if (runtimeMismatch && ci + 1 < imdbList.length && ci + 1 < 4) {
                tryCandidates(typeToUse, imdbList, ci + 1, allowAltFallback, savedPack);
                return;
              }
              applyWinner(finalList, bestIdx);
            } else {
              tryCandidates(typeToUse, imdbList, ci + 1, allowAltFallback, firstNonEmpty);
            }
            return;
          }
          var cand = finalList[ei];
          tzSubGetJson(cand.url, seq, function(srtText) {
            if (seq !== tzSubSeq) return;
            var parsed = tzSubParseText(srtText);
            if (parsed && parsed.count >= 5) {
              cand._track = parsed;
              var fit = tzSubScoreFit(parsed, cand, durMs);
              if (fit > bestScore) { bestScore = fit; bestIdx = ei; }
              if (fit >= 135 && cand.langPriority === 0 && (cand.hashMatched || cand.qualityScore >= 55)) {
                evalCand(tryMax);
                return;
              }
            }
            evalCand(ei + 1);
          }, 10000);
        }
        evalCand(0);
      }, 9000);
    }

    function applyWinner(list, idx) {
      if (seq !== tzSubSeq) return;
      tzSubCandidates = list;
      tzSubSelectedIdx = idx;
      tzSubTrack = list[idx]._track;
      tzSubStatus = 'ready';
      tzSubStartLoop();
      tzSubUpdateBadge();
      tzCenterToast('Legenda: ' + list[idx].label, false);
    }

    function finishEmpty() {
      if (seq !== tzSubSeq) return;
      tzSubStatus = 'empty';
      tzSubUpdateBadge();
      if (!tzSubRetried && tzPlayerVisible && tzCurType !== 'tv') {
        tzSubRetried = true;
        tzSubRetryTimer = setTimeout(function() {
          if (tzPlayerVisible && tzCurType !== 'tv' && tzSubEnabled && !tzSubTrack) {
            tzSubStartSearch(true);
          }
        }, 4500);
      }
    }

    tzSubResolveImdbCandidates(mediaIdHint, resolvedType, title, pageUrl, yearHint, seq, function(imList) {
      if (seq !== tzSubSeq) return;
      if (imList && imList.length > 0) {
        tryCandidates(resolvedType, imList, 0, true, null);
      } else {
        var altType = (resolvedType === 'series') ? 'movie' : 'series';
        tzSubResolveImdbCandidates('', altType, title, pageUrl, yearHint, seq, function(altList) {
          if (seq !== tzSubSeq) return;
          if (altList && altList.length > 0) tryCandidates(altType, altList, 0, false, null);
          else finishEmpty();
        }, fallbackTitle);
      }
    }, fallbackTitle);
  }

  function tzBuildSubPickerItems() {
    var items = [];
    items.push({
      label: tzSubEnabled && tzSubSelectedIdx >= 0 ? 'Desativar legendas' : 'Legendas desativadas',
      active: !tzSubEnabled || tzSubSelectedIdx < 0,
      onClick: function() { tzSubSelectTrackAt(-1, true); tzCloseSubPicker(); }
    });
    for (var i = 0; i < tzSubCandidates.length; i++) {
      (function(idx, cand) {
        items.push({
          label: cand.label,
          active: tzSubEnabled && tzSubSelectedIdx === idx,
          onClick: function() { tzSubSelectTrackAt(idx, true); tzCloseSubPicker(); }
        });
      })(i, tzSubCandidates[i]);
    }
    items.push({
      label: 'Atrasar legenda (-0.5s)',
      active: false,
      onClick: function() {
        tzSubOffsetMs -= 500;
        tzSubCueHint = -1;
        tzSubUpdateBadge();
        tzSubTick();
        tzRenderSubPicker();
      }
    });
    items.push({
      label: 'Adiantar legenda (+0.5s)',
      active: false,
      onClick: function() {
        tzSubOffsetMs += 500;
        tzSubCueHint = -1;
        tzSubUpdateBadge();
        tzSubTick();
        tzRenderSubPicker();
      }
    });
    items.push({
      kind: 'size',
      label: 'Tamanho: ' + (tzSubSizes[tzSubSizeIdx] || tzSubSizes[2]).label,
      active: false,
      onClick: function() {
        var cfg = window.__rcTzCycleSubSize(1);
        tzCenterToast('Legenda: ' + cfg.label, false);
        tzRenderSubPicker();
      }
    });
    items.push({
      label: 'Buscar legendas novamente',
      active: false,
      onClick: function() {
        tzSubEnabled = true;
        try { localStorage.setItem('rc_tz_sub_enabled', '1'); } catch (e) {}
        tzSubRetried = false;
        tzSubStartSearch(true);
        tzCloseSubPicker();
      }
    });
    tzSubPickerItems = items;
  }

  function tzFocusSubPicker(idx) {
    var list = document.getElementById('rc-tz-sub-p-list');
    if (!list || tzSubPickerItems.length === 0) return;
    tzSubPickerIdx = (idx + tzSubPickerItems.length) % tzSubPickerItems.length;
    var rows = list.children;
    for (var i = 0; i < rows.length; i++) {
      var cls = 'rc-tz-sub-p-item' + (tzSubPickerItems[i].active ? ' is-active' : '');
      if (i === tzSubPickerIdx) {
        rows[i].className = cls + ' is-focused';
        try { rows[i].scrollIntoView({ block: 'nearest' }); } catch (e) {}
        if (window.__rcTzSyncDomFocus) window.__rcTzSyncDomFocus(rows[i]);
      } else {
        rows[i].className = cls;
      }
    }
  }

  function tzRenderSubPicker() {
    var list = document.getElementById('rc-tz-sub-p-list');
    var offEl = document.getElementById('rc-tz-sub-p-offset');
    if (offEl) offEl.textContent = (tzSubOffsetMs > 0 ? '+' : '') + (tzSubOffsetMs / 1000).toFixed(1) + 's';
    if (!list) return;
    tzBuildSubPickerItems();
    list.innerHTML = '';
    for (var i = 0; i < tzSubPickerItems.length; i++) {
      (function(idx, it) {
        var row = document.createElement('div');
        row.className = 'rc-tz-sub-p-item' + (it.active ? ' is-active' : '');
        var spL = document.createElement('span');
        spL.textContent = it.label;
        var spM = document.createElement('span');
        spM.className = 'rc-tz-sub-p-mark';
        spM.textContent = it.active ? '\u2713' : (it.kind === 'size' ? '\u25c0\u25b6' : '');
        row.appendChild(spL);
        row.appendChild(spM);
        row.onclick = it.onClick;
        list.appendChild(row);
      })(i, tzSubPickerItems[i]);
    }
    var defIdx = 0;
    for (var j = 0; j < tzSubPickerItems.length; j++) {
      if (tzSubPickerItems[j].active) { defIdx = j; break; }
    }
    tzFocusSubPicker(Math.min(tzSubPickerIdx, tzSubPickerItems.length - 1) >= 0 && tzSubPickerVisible ? tzSubPickerIdx : defIdx);
  }

  function tzOpenSubPicker() {
    if (!tzPlayerVisible || tzCurType === 'tv' || tzPlayerMode !== 'video') return;
    var el = document.getElementById('rc-tz-sub-picker');
    if (!el) return;
    tzApplySubSize();
    tzSubPickerIdx = 0;
    tzSubPickerVisible = false;
    tzRenderSubPicker();
    el.style.display = 'flex';
    tzSubPickerVisible = true;
    tzShowHud(6000);
  }

  function tzCloseSubPicker(skipHudRefresh) {
    var el = document.getElementById('rc-tz-sub-picker');
    if (el) el.style.display = 'none';
    tzSubPickerVisible = false;
    if (!skipHudRefresh && tzPlayerVisible) {
      tzScheduleHudHide(4000);
      var plEl = document.getElementById('rc-tz-player-overlay');
      if (plEl && window.__rcTzSyncDomFocus) window.__rcTzSyncDomFocus(plEl);
    }
  }

  function tzToggleSubPicker() {
    if (tzSubPickerVisible) tzCloseSubPicker();
    else tzOpenSubPicker();
  }

  var tzHlsInstance = null;
  var tzHlsLoadCbs = null;

  function tzIsHlsUrl(url) {
    return /\.m3u8(\?|$|#)/i.test(String(url || ''));
  }

  function tzDestroyHls() {
    if (tzHlsInstance) {
      try { tzHlsInstance.destroy(); } catch (e) {}
      tzHlsInstance = null;
    }
  }

  function tzEnsureHlsJs(cb) {
    if (window.Hls) {
      cb(true);
      return;
    }
    if (tzHlsLoadCbs) {
      tzHlsLoadCbs.push(cb);
      return;
    }
    tzHlsLoadCbs = [cb];
    var done = false;
    function finish(ok) {
      if (done) return;
      done = true;
      var cbs = tzHlsLoadCbs || [];
      tzHlsLoadCbs = null;
      for (var i = 0; i < cbs.length; i++) {
        try { cbs[i](ok); } catch (e) {}
      }
    }
    var sc = document.createElement('script');
    sc.src = 'https://cdn.jsdelivr.net/npm/hls.js@1.5.20/dist/hls.min.js';
    sc.async = true;
    var timer = setTimeout(function() { finish(!!window.Hls); }, 8000);
    sc.onload = function() {
      clearTimeout(timer);
      finish(!!window.Hls);
    };
    sc.onerror = function() {
      clearTimeout(timer);
      finish(false);
    };
    (document.head || document.documentElement).appendChild(sc);
  }

  // ---- Netflix-style Auto-Skip Intro (Series ONLY, Episode >= 2 ONLY) ----
  var tzIntroCache = {};
  var tzIntroCacheKeys = [];
  var tzIntroSeq = 0;
  var tzIntroXhr = null;
  var tzIntroSeg = null;
  var tzIntroVisible = false;
  var tzIntroHandled = false;
  var tzIntroCancelled = false;
  var tzIntroFocusIdx = 0;
  var tzIntroSecLeft = 5;
  var tzIntroTimer = 0;
  var tzIntroStartedKey = '';

  function tzIntroCachePut(k, v) {
    if (!k) return;
    tzIntroCache[k] = v;
    var pos = tzIntroCacheKeys.indexOf(k);
    if (pos >= 0) tzIntroCacheKeys.splice(pos, 1);
    tzIntroCacheKeys.push(k);
    while (tzIntroCacheKeys.length > 30) {
      var old = tzIntroCacheKeys.shift();
      delete tzIntroCache[old];
    }
  }

  function tzIntroUpdateFocus() {
    var cBtn = document.getElementById('rc-tz-intro-cancel');
    var sBtn = document.getElementById('rc-tz-intro-skip');
    if (cBtn) cBtn.className = 'rc-tz-intro-btn' + (tzIntroFocusIdx === 0 ? ' is-focused' : '');
    if (sBtn) sBtn.className = 'rc-tz-intro-btn' + (tzIntroFocusIdx === 1 ? ' is-focused' : '');
    var target = (tzIntroFocusIdx === 0) ? cBtn : sBtn;
    if (target && tzIntroVisible && window.__rcTzSyncDomFocus) {
      window.__rcTzSyncDomFocus(target);
    }
  }

  function tzIntroHidePopup() {
    clearInterval(tzIntroTimer);
    tzIntroTimer = 0;
    tzIntroVisible = false;
    var pop = document.getElementById('rc-tz-intro-popup');
    if (pop) pop.style.display = 'none';
    if (tzPlayerVisible && !tzSubPickerVisible) {
      var plEl = document.getElementById('rc-tz-player-overlay');
      if (plEl && window.__rcTzSyncDomFocus) window.__rcTzSyncDomFocus(plEl);
    }
  }

  function tzIntroReset() {
    tzIntroSeq++;
    if (tzIntroXhr) {
      try { tzIntroXhr.abort(); } catch (eA) {}
      tzIntroXhr = null;
    }
    tzIntroSeg = null;
    tzIntroHandled = false;
    tzIntroCancelled = false;
    tzIntroFocusIdx = 0;
    tzIntroSecLeft = 5;
    tzIntroStartedKey = '';
    tzIntroHidePopup();
  }

  function tzIntroCancel() {
    tzIntroCancelled = true;
    tzIntroHidePopup();
    tzCenterToast('Abertura mantida', false);
  }

  function tzIntroExecuteSkip() {
    var seg = tzIntroSeg;
    tzIntroHandled = true;
    tzIntroHidePopup();
    var v = document.getElementById('rc-tz-player-video');
    if (v && seg && seg.endMs > 0) {
      try {
        var dur = (v.duration && isFinite(v.duration)) ? v.duration : 999999;
        var dest = Math.min(dur - 2, seg.endMs / 1000);
        if (dest > (v.currentTime || 0)) {
          v.currentTime = dest;
          tzLastAdvanceAt = Date.now();
          tzUpdateProgressUi(v);
        }
      } catch (eSk) {}
      tzCenterToast('Intro pulada', false);
    }
  }

  function tzIntroRenderCountdown() {
    var tEl = document.getElementById('rc-tz-intro-title');
    if (tEl) tEl.textContent = 'Pulando intro em ' + tzIntroSecLeft + 's...';
    var bar = document.getElementById('rc-tz-intro-bar-fill');
    if (bar) {
      var pct = Math.max(0, Math.min(100, Math.round((tzIntroSecLeft / 5) * 100)));
      bar.style.width = pct + '%';
    }
  }

  function tzIntroShowPopup() {
    if (tzIntroVisible || tzIntroHandled || tzIntroCancelled || !tzIntroSeg) return;
    tzEnsureOverlays();
    var pop = document.getElementById('rc-tz-intro-popup');
    if (!pop) return;
    tzIntroVisible = true;
    tzIntroFocusIdx = 0;
    tzIntroSecLeft = 5;
    var bar = document.getElementById('rc-tz-intro-bar-fill');
    if (bar) {
      bar.style.transition = 'none';
      bar.style.width = '100%';
      void bar.offsetWidth;
      bar.style.transition = 'width 0.95s linear';
    }
    tzIntroRenderCountdown();
    pop.style.display = 'flex';
    tzIntroUpdateFocus();
    setTimeout(function() {
      if (tzIntroVisible && bar) {
        bar.style.width = '80%';
      }
    }, 30);
    clearInterval(tzIntroTimer);
    tzIntroTimer = setInterval(function() {
      if (!tzPlayerVisible || !tzIntroVisible || tzIntroHandled || tzIntroCancelled) {
        tzIntroHidePopup();
        return;
      }
      var v = document.getElementById('rc-tz-player-video');
      if (!v || v.paused) {
        tzIntroHidePopup();
        return;
      }
      tzIntroSecLeft--;
      if (tzIntroSecLeft <= 0) {
        if ((v.currentTime || 0) * 1000 < tzIntroSeg.endMs - 1500) {
          tzIntroExecuteSkip();
        } else {
          tzIntroHandled = true;
          tzIntroHidePopup();
        }
        return;
      }
      tzIntroRenderCountdown();
    }, 1000);
  }

  function tzIntroGetJson(url, seq, cb) {
    var done = false;
    var xhr = new XMLHttpRequest();
    tzIntroXhr = xhr;
    function finish(text) {
      if (done) return;
      done = true;
      if (tzIntroXhr === xhr) tzIntroXhr = null;
      if (seq !== tzIntroSeq) return;
      cb(text);
    }
    try {
      xhr.open('GET', url, true);
      xhr.timeout = 8000;
    } catch (eO) { finish(''); return; }
    xhr.onreadystatechange = function() {
      if (xhr.readyState === 4) {
        finish((xhr.status >= 200 && xhr.status < 300) ? (xhr.responseText || '') : '');
      }
    };
    xhr.onerror = function() { finish(''); };
    xhr.ontimeout = function() { finish(''); };
    try { xhr.send(); } catch (eS) { finish(''); }
  }

  function tzIntroFetchSegment(imdbId, season, episode, seq) {
    var key = imdbId + ':' + season + ':' + episode;
    if (Object.prototype.hasOwnProperty.call(tzIntroCache, key)) {
      tzIntroSeg = tzIntroCache[key];
      return;
    }
    var primaryUrl = 'https://api.theintrodb.org/v4/media?imdb_id=' + encodeURIComponent(imdbId) + '&season=' + season + '&episode=' + episode;
    tzIntroGetJson(primaryUrl, seq, function(txt) {
      if (seq !== tzIntroSeq) return;
      try {
        if (txt) {
          var d = JSON.parse(txt);
          var arr = d && d.intro;
          if (arr && arr.length > 0 && arr[0]) {
            var sMs = Number(arr[0].start_ms);
            var eMs = Number(arr[0].end_ms);
            if (isFinite(sMs) && isFinite(eMs) && sMs >= 0 && eMs > sMs + 5000) {
              var seg = { startMs: Math.round(sMs), endMs: Math.round(eMs) };
              tzIntroCachePut(key, seg);
              tzIntroSeg = seg;
              return;
            }
          }
        }
      } catch (eP1) {}
      var fbUrl = 'https://api.introdb.app/segments?imdb_id=' + encodeURIComponent(imdbId) + '&season=' + season + '&episode=' + episode;
      tzIntroGetJson(fbUrl, seq, function(txt2) {
        if (seq !== tzIntroSeq) return;
        try {
          if (txt2) {
            var d2 = JSON.parse(txt2);
            var obj = d2 && d2.intro;
            if (obj) {
              var s2 = (typeof obj.start_ms === 'number') ? obj.start_ms : (Number(obj.start_sec) * 1000);
              var e2 = (typeof obj.end_ms === 'number') ? obj.end_ms : (Number(obj.end_sec) * 1000);
              if (isFinite(s2) && isFinite(e2) && s2 >= 0 && e2 > s2 + 5000) {
                var seg2 = { startMs: Math.round(s2), endMs: Math.round(e2) };
                tzIntroCachePut(key, seg2);
                tzIntroSeg = seg2;
                return;
              }
            }
          }
        } catch (eP2) {}
        tzIntroCachePut(key, null);
      });
    });
  }

  function tzIntroStartLookup(imdbId, isSeries, season, episode) {
    // STRICT: Series ONLY, Episode 2+ ONLY (never Episode 1, never movies, never live TV)
    if (!tzPlayerVisible || tzCurType === 'tv' || !isSeries || episode < 2) return;
    var im = String(imdbId || '').trim().toLowerCase();
    if (!/^tt\d{5,10}$/.test(im)) return;
    var key = im + ':' + season + ':' + episode;
    if (tzIntroStartedKey === key) return;
    tzIntroStartedKey = key;
    var seq = ++tzIntroSeq;
    tzIntroFetchSegment(im, season, episode, seq);
  }

  function tzIntroStartForCurrent() {
    if (!tzPlayerVisible || tzCurType === 'tv') return;
    var pMeta = window.__rcTzPendingMeta || {};
    var ep = tzSubParseEpisode(tzCurUrl || '', tzCurTitle || pMeta.title || '');
    var isSeries = ep.isSeries || tzCurType === 'episode' || pMeta.type === 'series';
    if (!isSeries || ep.episode < 2) return;
    var season = ep.season > 0 ? ep.season : 1;
    if (pMeta.id && /^tt\d{5,10}$/i.test(String(pMeta.id).trim())) {
      tzIntroStartLookup(pMeta.id, true, season, ep.episode);
      return;
    }
    var cleaned = tzSubCleanTitle(tzCurTitle || '', tzCurUrl || '', pMeta.title || tzSeriesTitle || '');
    var targetYear = tzSubExtractYear(pMeta.year || '') || tzSubExtractYear(tzCurTitle || '') || tzSubExtractYear(tzCurUrl || '');
    var cacheKey = cleaned.length >= 2 ? ('series|' + cleaned.toLowerCase() + '|' + targetYear) : '';
    if (cacheKey && tzSubImdbCache[cacheKey]) {
      tzIntroStartLookup(tzSubImdbCache[cacheKey], true, season, ep.episode);
    }
    // Otherwise tzSubStartSearch will invoke tzIntroStartLookup as soon as it resolves the IMDb ID.
  }

  function tzIntroCheckPlayback(v) {
    if (!v || !tzPlayerVisible || tzCurType === 'tv' || !tzIntroSeg || tzIntroHandled || tzIntroCancelled || tzSubPickerVisible) return;
    var posMs = Math.round((v.currentTime || 0) * 1000);
    var durMs = (v.duration && isFinite(v.duration)) ? Math.round(v.duration * 1000) : 0;
    if (durMs > 0 && tzIntroSeg.endMs >= durMs - 15000) return;
    if (tzIntroVisible) {
      if (v.paused || posMs >= tzIntroSeg.endMs - 1000 || posMs < tzIntroSeg.startMs - 2000) {
        tzIntroHidePopup();
      }
      return;
    }
    if (!v.paused && posMs >= tzIntroSeg.startMs - 500 && posMs < tzIntroSeg.endMs - 4000) {
      tzIntroShowPopup();
    }
  }

  // Expose helpers for automated verification
  window.__rcTzIntroTest = {
    cleanTitle: tzSubCleanTitle,
    cleanTitleChunk: tzSubCleanTitleChunk,
    parseEpisode: tzSubParseEpisode,
    setSegment: function(seg, url, title) {
      if (url !== undefined) tzCurUrl = url;
      if (title !== undefined) tzCurTitle = title;
      tzIntroReset();
      tzIntroSeg = seg;
    },
    check: function() { tzIntroCheckPlayback(document.getElementById('rc-tz-player-video')); },
    cancel: tzIntroCancel,
    skipNow: tzIntroExecuteSkip,
    startForCurrent: tzIntroStartForCurrent,
    getState: function() {
      return {
        visible: tzIntroVisible,
        handled: tzIntroHandled,
        cancelled: tzIntroCancelled,
        focusIdx: tzIntroFocusIdx,
        secLeft: tzIntroSecLeft,
        seg: tzIntroSeg,
        startedKey: tzIntroStartedKey
      };
    }
  };

  function tzUpdateProgressUi(v) {
    if (!v) return;
    var fill = document.getElementById('rc-tz-prog-fill');
    var tm = document.getElementById('rc-tz-hud-time');
    if (tzCurType === 'tv') {
      if (fill) fill.style.width = '100%';
      if (tm) tm.textContent = 'AO VIVO';
      return;
    }
    var cur = v.currentTime || 0;
    var dur = (v.duration && isFinite(v.duration)) ? v.duration : 0;
    if (fill) {
      fill.style.width = dur > 0 ? Math.min(100, (cur / dur) * 100).toFixed(1) + '%' : '0%';
    }
    if (tm) {
      tm.textContent = dur > 0 ? (tzFmtTime(cur) + ' / ' + tzFmtTime(dur)) : tzFmtTime(cur);
    }
    tzIntroCheckPlayback(v);
  }

  function tzSaveProgress(v) {
    if (!v || tzCurType === 'tv') return;
    try {
      if (window.AndroidCompat && window.AndroidCompat.reportWebVideoProgress && v.duration > 0 && isFinite(v.duration)) {
        window.AndroidCompat.reportWebVideoProgress(
          tzCurUrl, tzCurTitle, tzSeriesPoster,
          Math.round((v.currentTime || 0) * 1000),
          Math.round(v.duration * 1000)
        );
      }
    } catch (e) {}
  }

  function tzResolveNextEpisodeForCurrent() {
    var curUrlNow = tzCurUrl;
    var curKeyNow = tzNormHistKey(curUrlNow);
    if (!curKeyNow || tzCurType === 'tv') return null;
    if (tzEpVisible && tzEpKind === 'episodes' && tzEpisodes && tzEpisodes.length > 0) {
      var liveIdx = -1;
      for (var li = 0; li < tzEpisodes.length; li++) {
        if (tzNormHistKey(tzEpisodes[li].url) === curKeyNow) { liveIdx = li; break; }
      }
      if (liveIdx < 0 && tzEpIdx >= 0 && tzEpIdx < tzEpisodes.length) {
        if (tzNormHistKey(tzEpisodes[tzEpIdx].url) !== curKeyNow) {
          // Only trust tzEpIdx if current URL is clearly NOT in tzEpisodes at all and doesn't match
          liveIdx = -1;
        } else {
          liveIdx = tzEpIdx;
        }
      }
      if (liveIdx >= 0 && liveIdx + 1 < tzEpisodes.length) {
        var candEp = tzEpisodes[liveIdx + 1];
        if (candEp && candEp.url && tzNormHistKey(candEp.url) !== curKeyNow) {
          return {
            url: tzRebaseIfDead(candEp.url),
            title: candEp.title,
            seriesTitle: tzSeriesTitle,
            poster: tzSeriesPoster,
            listUrl: tzSeriesListUrl,
            nextIdx: liveIdx + 1
          };
        }
      }
    }
    var mapNow = tzReadJsonLocal(TZ_EP_MAP_KEY, {}) || {};
    var saved = mapNow[curKeyNow];
    if (saved && saved.nextUrl && tzNormHistKey(saved.nextUrl) !== curKeyNow) {
      return {
        url: tzRebaseIfDead(saved.nextUrl),
        title: saved.nextTitle || 'Pr\u00f3ximo epis\u00f3dio',
        seriesTitle: saved.seriesTitle || '',
        poster: saved.poster || tzSeriesPoster || '',
        listUrl: saved.listUrl || '',
        nextIdx: typeof saved.nextIdx === 'number' ? saved.nextIdx : -1
      };
    }
    if (tzCurPageNextEp && tzCurPageNextEp.url && tzNormHistKey(tzCurPageNextEp.url) !== curKeyNow) {
      return tzCurPageNextEp;
    }
    return null;
  }

  function tzBgXhr(url, pfSeq, cb, timeoutMs) {
    if (pfSeq !== tzPrefetchSeq) return;
    var safeUrl = tzRebaseIfDead(url);
    var done = false;
    var xhr = new XMLHttpRequest();
    function fin(ok, html, finalUrl) {
      if (done) return;
      done = true;
      if (pfSeq !== tzPrefetchSeq) return;
      cb(ok, html, finalUrl);
    }
    try {
      xhr.open('GET', safeUrl, true);
      xhr.timeout = timeoutMs || 10000;
      try { xhr.setRequestHeader('Accept', 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8'); } catch (eH) {}
    } catch (eO) {
      fin(false, '', safeUrl);
      return;
    }
    xhr.onreadystatechange = function() {
      if (xhr.readyState === 4) {
        var html = xhr.responseText || '';
        var fUrl = xhr.responseURL || safeUrl;
        var st = xhr.status || 0;
        var cf = tzIsCfHtml(st, html, fUrl);
        var usable = !cf && html && ((st >= 200 && st < 300) || (st >= 400 && st < 600 && tzHasUsablePageHtml(html)));
        fin(!!usable, usable ? html : '', fUrl);
      }
    };
    xhr.onerror = function() { fin(false, '', safeUrl); };
    xhr.ontimeout = function() { fin(false, '', safeUrl); };
    try { xhr.send(); } catch (eS) { fin(false, '', safeUrl); }
  }

  function tzPrefetchNextEpisode(nxt) {
    if (!nxt || !nxt.url) return;
    var nextKey = tzNormHistKey(nxt.url);
    if (!nextKey) return;
    if (tzPrefetchedEp && tzPrefetchedEp.key === nextKey && (Date.now() - tzPrefetchedEp.atMs) < 2700000) {
      return;
    }
    var myPf = ++tzPrefetchSeq;
    var curKeyNow = tzNormHistKey(tzCurUrl);
    tzPrefetchStartedForKey = curKeyNow;
    tzBgXhr(nxt.url, myPf, function(ok, html, finalUrl) {
      if (!ok || !html || myPf !== tzPrefetchSeq) return;
      var doc = null;
      try { doc = new DOMParser().parseFromString(html, 'text/html'); } catch (eD) {}
      var pTitle = (nxt.title || (doc && doc.title ? doc.title.replace(/\s*[-|]\s*RedeCanais.*$/i, '') : '')).trim();
      var nextAfter = doc ? tzBuildNextEpFromWatchDoc(doc, finalUrl, pTitle, nxt.poster || tzSeriesPoster) : null;
      var direct = tzExtractDirectMediaAll(html, finalUrl);
      if (direct.length > 0) {
        tzPrefetchedEp = {
          key: nextKey,
          url: finalUrl,
          direct: direct,
          pageTitle: pTitle,
          nextEp: nextAfter,
          atMs: Date.now()
        };
        return;
      }
      var frames = tzCollectIframeUrls(doc, finalUrl, html);
      if (!frames || frames.length === 0) return;
      tzBgXhr(frames[0], myPf, function(ok2, html2, finalUrl2) {
        if (!ok2 || !html2 || myPf !== tzPrefetchSeq) return;
        var direct2 = tzExtractDirectMediaAll(html2, finalUrl2);
        if (direct2.length > 0) {
          tzPrefetchedEp = {
            key: nextKey,
            url: finalUrl,
            direct: direct2,
            pageTitle: pTitle,
            nextEp: nextAfter,
            atMs: Date.now()
          };
        }
      }, 9000);
    }, 10000);
  }

  function tzMaybePrefetchNextEpisode(v) {
    if (!v || tzCurType === 'tv') return;
    var dur = (v.duration && isFinite(v.duration)) ? v.duration : 0;
    var cur = v.currentTime || 0;
    if (dur < 30) return;
    var curKeyNow = tzNormHistKey(tzCurUrl);
    if (!curKeyNow || tzPrefetchStartedForKey === curKeyNow) return;
    if ((dur - cur) <= 150 || (cur / dur) >= 0.72) {
      var nxt = tzResolveNextEpisodeForCurrent();
      if (nxt && nxt.url) {
        tzPrefetchNextEpisode(nxt);
      } else {
        tzPrefetchStartedForKey = curKeyNow;
      }
    }
  }

  function tzTransitionToEpisode(curUrlNow, nxt) {
    if (!nxt || !nxt.url) return false;
    var sTitle = String(nxt.seriesTitle || '').replace(/^\s+|\s+$/g, '');
    var eTitle = String(nxt.title || 'Pr\u00f3ximo epis\u00f3dio').replace(/^\s+|\s+$/g, '');
    var fullNextTitle = (sTitle && eTitle.toLowerCase().indexOf(sTitle.toLowerCase()) === -1)
      ? (sTitle + ' \u2022 ' + eTitle) : eTitle;
    var nextPoster = nxt.poster || tzSeriesPoster || '';
    if (tzEpVisible && tzEpKind === 'episodes' && nxt.nextIdx >= 0 && nxt.nextIdx < tzEpisodes.length) {
      tzFocusEp(nxt.nextIdx);
    }
    var listKeyUrl = nxt.listUrl || tzSeriesListUrl || '';
    if (listKeyUrl && nxt.nextIdx >= 0) {
      try { localStorage.setItem(tzSeriesKey(listKeyUrl), String(nxt.nextIdx)); } catch (eS) {}
    }
    tzAdvanceHistoryToNext(curUrlNow, nxt.url, fullNextTitle, nextPoster);

    var nextKey = tzNormHistKey(nxt.url);
    var pf = tzPrefetchedEp;
    if (pf && pf.key === nextKey && pf.direct && pf.direct.length > 0 && (Date.now() - pf.atMs) < 2700000) {
      tzPrefetchedEp = null;
      tzPrefetchStartedForKey = '';
      tzAbortPending();
      clearTimeout(tzHudTimer);
      clearTimeout(tzCenterToastTimer);
      clearInterval(tzSaveTimer);
      clearInterval(tzWatchdogTimer);
      tzSaveTimer = 0;
      tzWatchdogTimer = 0;
      tzSubResetState();
      tzDestroyHls();
      var media = document.getElementById('rc-tz-player-media');
      if (media) {
        var oldV = media.querySelector('video');
        if (oldV) {
          try { oldV.pause(); oldV.removeAttribute('src'); oldV.load(); } catch (eOld) {}
        }
        media.innerHTML = '';
      }
      tzLastOpenUrl = nxt.url;
      tzLastOpenTitle = fullNextTitle;
      tzLastOpenPoster = nextPoster;
      tzLastOpenType = 'episode';
      tzCurUrl = nxt.url;
      tzCurType = 'episode';
      tzCurPageNextEp = pf.nextEp || null;
      tzOpenDirectPlayer(pf.direct, fullNextTitle);
      return true;
    }

    // No prefetched direct stream yet: transition with keepOverlay=true (no Home flash/DOM thrash!)
    tzClosePlayer(true, true);
    window.__rcTizenOpenUrl(nxt.url, fullNextTitle, nextPoster, 'episode');
    return true;
  }

  function tzClosePlayer(skipSave, keepOverlay) {
    tzPlayerVisible = false;
    tzPlayerMode = '';
    tzUserPaused = false;
    clearTimeout(tzHudTimer);
    clearTimeout(tzCenterToastTimer);
    clearInterval(tzSaveTimer);
    clearInterval(tzWatchdogTimer);
    tzSaveTimer = 0;
    tzWatchdogTimer = 0;
    tzSubResetState();
    tzIntroReset();
    tzDestroyHls();
    var media = document.getElementById('rc-tz-player-media');
    if (media) {
      var v = media.querySelector('video');
      if (v) {
        if (!skipSave) tzSaveProgress(v);
        try {
          v.pause();
          v.removeAttribute('src');
          v.load();
        } catch (e) {}
      }
      media.innerHTML = '';
    }
    var sp = document.getElementById('rc-tz-player-spinner');
    if (sp) sp.style.display = 'none';
    var tst = document.getElementById('rc-tz-hud-toast');
    if (tst) tst.style.display = 'none';
    if (!keepOverlay) {
      var overlay = document.getElementById('rc-tz-player-overlay');
      tzSetVisible(overlay, 'none');
      if (!tzEpVisible) {
        try {
          if (window.__rcTvNav && window.__rcTvNav.refreshContinueWatching) {
            window.__rcTvNav.refreshContinueWatching();
          }
        } catch (eCw) {}
        tzRestoreHomeFocus();
      }
    }
  }

  function tzTryNextVideoOrError(reason, lastPosSec) {
    tzDestroyHls();
    if (tzVideoCandIdx + 1 < tzVideoCandidates.length) {
      tzVideoCandIdx++;
      tzStartVideoSrc(tzVideoCandidates[tzVideoCandIdx], lastPosSec);
      return;
    }
    tzClosePlayer();
    tzShowError(
      'N\u00e3o foi poss\u00edvel reproduzir no player interno',
      reason || 'O servidor recusou o streaming direto ou o formato n\u00e3o \u00e9 suportado pela TV. Pressione OK em "Abrir p\u00e1gina na tela".',
      tzCurUrl,
      true
    );
  }

  function tzStartVideoSrc(srcUrl, forcedResumeSec, reconnectCount) {
    var media = document.getElementById('rc-tz-player-media');
    var sp = document.getElementById('rc-tz-player-spinner');
    if (!media) return;
    tzDestroyHls();
    media.innerHTML = '';
    if (sp) sp.style.display = 'block';
    tzPlayerMode = 'video';
    tzUserPaused = false;
    tzLastPosSec = -1;
    tzLastAdvanceAt = Date.now();
    var myPlaySeq = tzReqSeq;
    var endedHandled = false;
    var stallStage = 0;
    var stallAnchorPos = -1;
    var lastRecoveryAt = 0;
    var recCount = (typeof reconnectCount === 'number' && reconnectCount > 0) ? reconnectCount : 0;

    var v = document.createElement('video');
    v.id = 'rc-tz-player-video';
    v.setAttribute('referrerpolicy', (tzVideoCandIdx === 0 && recCount === 0) ? 'strict-origin-when-cross-origin' : 'no-referrer');
    v.autoplay = true;
    v.preload = 'auto';
    v.setAttribute('playsinline', '');
    v.style.objectFit = tzAspectModes[tzAspectIdx];
    media.appendChild(v);

    var resumeMs = 0;
    if (typeof forcedResumeSec === 'number' && isFinite(forcedResumeSec) && forcedResumeSec > 5) {
      resumeMs = Math.round(forcedResumeSec * 1000);
    } else {
      try {
        if (tzCurType !== 'tv' && window.AndroidCompat && window.AndroidCompat.getResumePositionMs) {
          resumeMs = window.AndroidCompat.getResumePositionMs(tzCurUrl) || 0;
        }
      } catch (eR) {}
    }

    function isActiveVideo() {
      return tzPlayerVisible && myPlaySeq === tzReqSeq && document.getElementById('rc-tz-player-video') === v;
    }

    function triggerEndedOnce() {
      if (endedHandled) return;
      endedHandled = true;
      var curUrlNow = tzCurUrl;
      var nxt = tzResolveNextEpisodeForCurrent();
      if (nxt && nxt.url) {
        tzTransitionToEpisode(curUrlNow, nxt);
      } else {
        tzSaveProgress(v);
        tzCenterToast('Fim do v\u00eddeo', true);
        tzShowHud();
      }
    }

    function tryPlay() {
      if (!isActiveVideo()) return;
      try {
        var p = v.play();
        if (p && p.catch) {
          p.catch(function() {
            if (!isActiveVideo()) return;
            tzUserPaused = true;
            tzCenterToast('Pressione OK para reproduzir', true);
            tzShowHud();
          });
        }
      } catch (eP) {}
    }

    v.addEventListener('loadedmetadata', function() {
      if (!isActiveVideo()) return;
      if (resumeMs > 5000 && v.duration && isFinite(v.duration) && (resumeMs / 1000) < v.duration - 5) {
        try { v.currentTime = resumeMs / 1000; } catch (eS) {}
        if (!(typeof forcedResumeSec === 'number' && forcedResumeSec > 5)) {
          tzCenterToast('Retomando em ' + tzFmtTime(resumeMs / 1000), false);
        }
      }
      tzUpdateProgressUi(v);
      tzSaveProgress(v);
      if (tzCurType !== 'tv' && tzSubEnabled && !tzSubTrack && tzSubStatus === 'empty' && !tzSubRetried) {
        tzSubRetried = true;
        tzSubStartSearch(true);
      }
    });
    v.addEventListener('playing', function() {
      if (!isActiveVideo()) return;
      if (sp) sp.style.display = 'none';
      tzUserPaused = false;
      tzLastAdvanceAt = Date.now();
      tzScheduleHudHide();
    });
    v.addEventListener('waiting', function() {
      if (!isActiveVideo()) return;
      if (sp) sp.style.display = 'block';
    });
    v.addEventListener('timeupdate', function() {
      if (!isActiveVideo()) return;
      var nowPos = v.currentTime || 0;
      if (nowPos !== tzLastPosSec) {
        tzLastPosSec = nowPos;
        tzLastAdvanceAt = Date.now();
        if (sp) sp.style.display = 'none';
        if (stallStage > 0 && stallAnchorPos >= 0 && nowPos >= stallAnchorPos + 1.5) {
          stallStage = 0;
          stallAnchorPos = -1;
          recCount = 0;
        }
      }
      tzUpdateProgressUi(v);
      tzMaybePrefetchNextEpisode(v);
    });
    v.addEventListener('error', function() {
      if (!isActiveVideo()) return;
      var curDur = (v.duration && isFinite(v.duration)) ? v.duration : 0;
      var curPos = v.currentTime || (tzLastPosSec > 0 ? tzLastPosSec : 0);
      // If a stream errors out near the end (last 15s) of an episode, advance to next instead of replaying from 00:00!
      if (tzCurType !== 'tv' && curDur > 30 && curPos >= curDur - 15) {
        triggerEndedOnce();
        return;
      }
      tzSaveProgress(v);
      tzTryNextVideoOrError('Erro ao carregar o arquivo de v\u00eddeo (codec ou servidor recusou o streaming direto).', curPos);
    });
    v.addEventListener('ended', function() {
      if (!isActiveVideo()) return;
      triggerEndedOnce();
    });

    if (tzIsHlsUrl(srcUrl)) {
      tzEnsureHlsJs(function(ok) {
        if (!isActiveVideo()) return;
        if (ok && window.Hls && window.Hls.isSupported && window.Hls.isSupported()) {
          var hls = new window.Hls({
            enableWorker: true,
            maxBufferLength: 20,
            maxMaxBufferLength: 35,
            backBufferLength: 10
          });
          tzHlsInstance = hls;
          var hlsRetried = false;
          hls.on(window.Hls.Events.MANIFEST_PARSED, function() {
            if (!isActiveVideo()) return;
            tryPlay();
          });
          hls.on(window.Hls.Events.ERROR, function(evName, data) {
            if (!isActiveVideo()) return;
            if (data && data.fatal) {
              if (!hlsRetried) {
                hlsRetried = true;
                if (data.type === window.Hls.ErrorTypes.MEDIA_ERROR) {
                  try { hls.recoverMediaError(); } catch (eM) {}
                } else {
                  try { hls.startLoad(); } catch (eN) {}
                }
              } else {
                tzDestroyHls();
                var curDurH = (v.duration && isFinite(v.duration)) ? v.duration : 0;
                var curPosH = v.currentTime || (tzLastPosSec > 0 ? tzLastPosSec : 0);
                if (tzCurType !== 'tv' && curDurH > 30 && curPosH >= curDurH - 15) {
                  triggerEndedOnce();
                } else {
                  tzSaveProgress(v);
                  tzTryNextVideoOrError('Erro no streaming ao vivo (HLS). Tente outro canal ou abrir no Navegador.', curPosH);
                }
              }
            }
          });
          hls.loadSource(srcUrl);
          hls.attachMedia(v);
        } else {
          v.src = srcUrl;
          tryPlay();
        }
      });
    } else {
      v.src = srcUrl;
      tryPlay();
    }

    clearInterval(tzSaveTimer);
    tzSaveTimer = setInterval(function() {
      if (!isActiveVideo() || v.paused) return;
      tzSaveProgress(v);
    }, 15000);

    clearInterval(tzWatchdogTimer);
    tzWatchdogTimer = setInterval(function() {
      if (!isActiveVideo() || tzPlayerMode !== 'video' || tzUserPaused) return;
      var nowMs = Date.now();
      var stalledMs = nowMs - tzLastAdvanceAt;
      var curDurW = (v.duration && isFinite(v.duration)) ? v.duration : 0;
      var curPosW = v.currentTime || (tzLastPosSec > 0 ? tzLastPosSec : 0);
      var isVod = (tzCurType !== 'tv' && curDurW > 30);

      // EOF recovery: if stuck within the last 15s of an episode, advance cleanly
      if (isVod && curPosW >= curDurW - 15 && stalledMs >= 10000) {
        triggerEndedOnce();
        return;
      }

      // Smart corrupt-frame / GOP freeze recovery for VOD playback (e.g. Batman 2022 on Tizen)
      if (isVod && curPosW > 1) {
        if (stallStage === 0 && stalledMs >= 3500) {
          stallStage = 1;
          stallAnchorPos = curPosW;
          lastRecoveryAt = nowMs;
          try {
            v.currentTime = Math.min(curDurW - 1, curPosW + 1.2);
          } catch (eN1) {}
          tzLastAdvanceAt = nowMs;
          tryPlay();
          tzCenterToast('Pulando quadro travado...', false);
          return;
        }
        if (stallStage === 1 && (nowMs - lastRecoveryAt) >= 5000 && curPosW < stallAnchorPos + 1.5) {
          stallStage = 2;
          lastRecoveryAt = nowMs;
          var jumpTo2 = Math.min(curDurW - 1, Math.max(curPosW, stallAnchorPos) + 3.0);
          try {
            v.currentTime = jumpTo2;
          } catch (eN2) {}
          tzLastAdvanceAt = nowMs;
          tryPlay();
          tzCenterToast('Reconectando reprodu\u00e7\u00e3o...', false);
          return;
        }
        if (stallStage === 2 && (nowMs - lastRecoveryAt) >= 7000 && curPosW < stallAnchorPos + 1.5) {
          var resumeAt = Math.min(curDurW - 1, Math.max(curPosW, stallAnchorPos) + 2.0);
          tzSaveProgress(v);
          if (tzVideoCandIdx + 1 < tzVideoCandidates.length) {
            tzTryNextVideoOrError('O v\u00eddeo travou e foi trocado para o servidor reserva.', resumeAt);
            return;
          }
          if (recCount < 2) {
            tzCenterToast('Reconectando v\u00eddeo...', false);
            tzStartVideoSrc(srcUrl, resumeAt, recCount + 1);
            return;
          }
          tzTryNextVideoOrError('O v\u00eddeo demorou demais para iniciar ou travou. Tente abrir no Navegador da TV.', resumeAt);
          return;
        }
        return;
      }

      // Initial startup or live TV: generous 20s timeout before switching candidate / error
      if (stalledMs > 20000) {
        tzSaveProgress(v);
        tzTryNextVideoOrError('O v\u00eddeo demorou demais para iniciar ou travou. Tente abrir no Navegador da TV.', curPosW);
      }
    }, 1000);
  }

  function tzOpenDirectPlayer(candidates, title) {
    tzEnsureOverlays();
    tzHideLoading();
    tzHideError();
    tzCurTitle = title || 'Reproduzindo...';
    tzVideoCandidates = candidates || [];
    tzVideoCandIdx = 0;
    tzAspectIdx = 0;
    var hudTitle = document.getElementById('rc-tz-hud-title');
    var hudBadge = document.getElementById('rc-tz-hud-badge');
    var hudHint = document.getElementById('rc-tz-hud-hint');
    var fill = document.getElementById('rc-tz-prog-fill');
    var tm = document.getElementById('rc-tz-hud-time');
    if (hudTitle) hudTitle.textContent = tzCurTitle;
    if (tzCurType === 'tv') {
      if (hudBadge) hudBadge.textContent = 'AO VIVO';
      if (hudHint) hudHint.textContent = 'OK Play/Pause \u2022 \u25b2\u25bc Trocar Canal \u2022 Voltar Lista';
      if (fill) fill.style.width = '100%';
      if (tm) tm.textContent = 'AO VIVO';
      tzSubResetState();
      tzIntroReset();
    } else {
      if (hudBadge) hudBadge.textContent = tzAspectLabels[tzAspectIdx];
      if (hudHint) hudHint.textContent = 'OK Play/Pause \u2022 \u25c0\u25b6 -/+10s \u2022 \u25b2 Tela \u2022 \u25bc Legendas \u2022 Voltar Sair';
      if (fill) fill.style.width = '0%';
      if (tm) tm.textContent = '00:00';
      tzSubResetState();
      tzIntroReset();
    }
    var overlay = document.getElementById('rc-tz-player-overlay');
    tzSetVisible(overlay, 'block');
    tzPlayerVisible = true;
    if (overlay && window.__rcTzSyncDomFocus) window.__rcTzSyncDomFocus(overlay);
    tzShowHud();
    tzStartVideoSrc(tzVideoCandidates[0]);
    if (tzCurType !== 'tv') {
      tzApplySubSize();
      tzSubStartSearch(false);
      tzIntroStartForCurrent();
    }
  }

  var tzIframeCandidates = [];
  var tzIframeCandIdx = 0;

  function tzLoadIframeAt(idx) {
    if (!tzIframeCandidates || tzIframeCandidates.length === 0) return;
    tzIframeCandIdx = (idx + tzIframeCandidates.length) % tzIframeCandidates.length;
    var embedUrl = tzIframeCandidates[tzIframeCandIdx];
    var media = document.getElementById('rc-tz-player-media');
    var hudBadge = document.getElementById('rc-tz-hud-badge');
    var hudHint = document.getElementById('rc-tz-hud-hint');
    if (hudBadge) {
      hudBadge.textContent = tzIframeCandidates.length > 1
        ? ('Player ' + (tzIframeCandIdx + 1) + '/' + tzIframeCandidates.length)
        : 'Tela Cheia';
    }
    if (hudHint) {
      hudHint.textContent = tzIframeCandidates.length > 1
        ? '\u25b2/Vermelho Trocar Servidor \u2022 Azul P\u00e1gina do Filme \u2022 Voltar Sair'
        : 'Voltar Sair \u2022 Bot\u00e3o Azul Abrir P\u00e1gina do Filme';
    }
    if (media) {
      media.innerHTML = '';
      var ifr = document.createElement('iframe');
      ifr.id = 'rc-tz-player-frame';
      ifr.src = embedUrl;
      ifr.setAttribute('allowfullscreen', 'true');
      ifr.setAttribute('allow', 'autoplay; fullscreen; encrypted-media');
      media.appendChild(ifr);
    }
    tzShowHud();
  }

  function tzOpenThirdPartyIframe(embedUrls, title) {
    tzEnsureOverlays();
    tzHideLoading();
    tzHideError();
    tzCurTitle = title || 'Reproduzindo...';
    tzPlayerMode = 'iframe';
    tzIframeCandidates = Array.isArray(embedUrls) ? embedUrls.slice() : (embedUrls ? [embedUrls] : []);
    tzIframeCandIdx = 0;
    var hudTitle = document.getElementById('rc-tz-hud-title');
    if (hudTitle) hudTitle.textContent = tzCurTitle;
    var overlay = document.getElementById('rc-tz-player-overlay');
    tzSetVisible(overlay, 'block');
    tzPlayerVisible = true;
    if (overlay && window.__rcTzSyncDomFocus) window.__rcTzSyncDomFocus(overlay);
    tzLoadIframeAt(0);
  }

  function tzHandleFetchedPage(url, html, res, titleHint, posterHint, mediaTypeHint, seq) {
    if (seq !== tzReqSeq) return;
    var finalUrl = (res && res.finalUrl) ? res.finalUrl : url;
    if (!res.ok || !html) {
      if (res.cf) {
        tzShowError(
          'Acesso direto recusado (HTTP ' + (res.status || 403) + ')',
          'O servidor recusou a leitura em segundo plano deste v\u00eddeo. Pressione OK em "Abrir p\u00e1gina na tela" para assistir diretamente.',
          finalUrl,
          true
        );
      } else {
        tzShowError(
          'N\u00e3o carregou em segundo plano',
          'N\u00e3o foi poss\u00edvel ler a p\u00e1gina dentro do player interno (' + (res.err || 'status 0 / CORS') + '). Pressione OK em "Abrir p\u00e1gina na tela".',
          finalUrl,
          true
        );
      }
      return;
    }

    var doc = null;
    try { doc = new DOMParser().parseFromString(html, 'text/html'); } catch (eD) {}
    var pageTitle = (titleHint || (doc && doc.title ? doc.title.replace(/\s*[-|]\s*RedeCanais.*$/i, '') : 'RedeCanais')).trim();

    // CRITICAL: /canais-de-tv/ index page has BOTH an embedded <iframe name="Player"> AND 313+ channel links.
    // Always detect the live TV index page BEFORE checking hasPlayer!
    var isTvIndexUrl = /\/canais-de-tv\/?(index\.html)?(\?.*)?$/i.test(String(finalUrl)) ||
                       /\/canais-de-tv\/?(index\.html)?(\?.*)?$/i.test(String(url));
    if (isTvIndexUrl && doc) {
      var idxChans = tzParseChannelCards(doc, finalUrl);
      if (idxChans.length >= 1) {
        tzSeriesPoster = '';
        tzShowEpisodePicker('Canais de TV ao Vivo', idxChans, 'tv', finalUrl);
        return;
      }
    }

    // Check if page is a series episode list or live TV channels browse page
    var hasPlayer = !!(doc && (doc.getElementById('rcPlayer') || doc.querySelector('iframe[name="Player"]')));
    var hasDirectMedia = tzExtractDirectMediaAll(html, finalUrl).length > 0;
    if (!hasPlayer && !hasDirectMedia && doc) {
      var eps = tzParseEpisodes(doc, finalUrl);
      if (eps.length >= 2) {
        tzSeriesPoster = posterHint || tzSeriesPoster;
        tzShowEpisodePicker(pageTitle, eps, 'episodes', finalUrl);
        return;
      }
      var isTvBrowseUrl = String(finalUrl).toLowerCase().indexOf('canais-de-tv') !== -1;
      if (mediaTypeHint === 'tv' || isTvBrowseUrl) {
        var chans = tzParseChannelCards(doc, finalUrl);
        if (chans.length >= 2 || (isTvBrowseUrl && chans.length >= 1)) {
          tzSeriesPoster = '';
          tzShowEpisodePicker('Canais de TV ao Vivo', chans, 'tv', finalUrl);
          return;
        }
      }
    }

    // Parse same-series episode links sorted by (season, ep) so auto-next works even from Continue Watching
    tzCurPageNextEp = (mediaTypeHint !== 'tv' && doc)
      ? tzBuildNextEpFromWatchDoc(doc, finalUrl, pageTitle, posterHint || tzSeriesPoster)
      : null;

    // Resolve direct MP4/M3U8 (via data-antigo /player3/server.php or live.php) or third-party embeddable iframe
    tzResolvePlayerCandidates(finalUrl, html, doc, seq, function(resolved) {
      if (seq !== tzReqSeq) return;
      if (resolved.direct && resolved.direct.length > 0) {
        tzOpenDirectPlayer(resolved.direct, pageTitle);
        return;
      }
      if (resolved.frames && resolved.frames.length > 0) {
        tzOpenThirdPartyIframe(resolved.frames, pageTitle);
        return;
      }
      var pageUrl = tzRebaseIfDead(finalUrl);
      var diagTxt = resolved.diag ? (' [' + resolved.diag + ']') : '';
      if (resolved.sameSiteDeny) {
        tzShowError(
          'Novo player protegido pelo servidor',
          'O RedeCanais migrou este t\u00edtulo para o novo player (/x/v/) que exige mesma origem no Tizen. Pressione OK em "Abrir no Navegador da TV" (tem cursor para tela cheia).' + diagTxt,
          pageUrl,
          true,
          true
        );
      } else if (resolved.cfBlocked) {
        tzShowError(
          'Player interno indispon\u00edvel',
          'O servidor do v\u00eddeo recusou a leitura em segundo plano. Pressione OK em "Abrir p\u00e1gina na tela" para assistir.' + diagTxt,
          pageUrl,
          true
        );
      } else {
        tzShowError(
          'Player n\u00e3o encontrado nesta p\u00e1gina',
          'N\u00e3o foi encontrado fluxo de v\u00eddeo direto nesta p\u00e1gina. Pressione OK em "Abrir p\u00e1gina na tela".' + diagTxt,
          pageUrl,
          true
        );
      }
    });
  }

  window.__rcTizenOpenUrl = function(url, titleHint, posterHint, mediaTypeHint) {
    if (!url) return;
    tzAbortPending();
    tzCurPageNextEp = null;
    tzPrefetchStartedForKey = '';
    var seq = tzReqSeq;
    var targetUrl = tzRebaseIfDead(url);

    // Save real D-pad Home focus (never document.body or a hidden modal button)
    if (!tzEpVisible && !tzPlayerVisible && !tzLoadVisible && !tzErrVisible) {
      var curF = (window.__rcTvNav && window.__rcTvNav.getFocusEl) ? window.__rcTvNav.getFocusEl() : null;
      if (curF && curF.closest && curF.closest('.rc-st-modal-backdrop')) {
        tzPrevFocusEl = window.__rcStPrevFocusEl || null;
      } else if (curF && curF !== document.body && curF !== document.documentElement) {
        tzPrevFocusEl = curF;
      } else {
        tzPrevFocusEl = window.__rcStPrevFocusEl || null;
      }
    }

    // Close Home modals cleanly
    try {
      var pModal = document.getElementById('rc-st-picker-modal');
      if (pModal) pModal.style.display = 'none';
      var sModal = document.getElementById('rc-st-search-modal');
      if (sModal) sModal.style.display = 'none';
      if (window.__rcTvNav && window.__rcTvNav.invalidateCandCache) {
        window.__rcTvNav.invalidateCandCache();
      }
    } catch (eM) {}

    tzLastOpenUrl = targetUrl;
    tzLastOpenTitle = titleHint || '';
    tzLastOpenPoster = posterHint || '';
    tzLastOpenType = mediaTypeHint || '';
    tzCurUrl = targetUrl;
    tzCurType = mediaTypeHint || '';
    if (mediaTypeHint !== 'episode' && mediaTypeHint !== 'tv') {
      tzSeriesPoster = posterHint || '';
    }

    tzShowLoading(titleHint || 'RedeCanais TV', 'Carregando p\u00e1gina...');
    tzFetchWithMirror(targetUrl, seq, function(res) {
      tzHandleFetchedPage(targetUrl, res.html, res, titleHint, posterHint, mediaTypeHint, seq);
    }, 10000);
  };

  function tzSeekVideo(delta) {
    if (tzCurType === 'tv') return;
    var v = document.getElementById('rc-tz-player-video');
    if (!v) return;
    try {
      var dur = (v.duration && isFinite(v.duration)) ? v.duration : 999999;
      v.currentTime = Math.max(0, Math.min(dur, (v.currentTime || 0) + delta));
      tzLastAdvanceAt = Date.now();
      tzUpdateProgressUi(v);
      tzCenterToast((delta > 0 ? '+' : '') + delta + 's', false);
      tzShowHud(4000);
    } catch (e) {}
  }

  function tzZapEpisodeOrChannel(delta) {
    if (!tzPlayerVisible || !tzEpVisible || !tzEpisodes || tzEpisodes.length <= 1) return false;
    var nextIdx;
    if (tzEpKind === 'tv') {
      nextIdx = (tzEpIdx + delta + tzEpisodes.length) % tzEpisodes.length;
    } else {
      nextIdx = Math.max(0, Math.min(tzEpisodes.length - 1, tzEpIdx + delta));
      if (nextIdx === tzEpIdx) return false;
      var epCand = tzEpisodes[nextIdx];
      if (epCand && epCand.url) {
        return tzTransitionToEpisode(tzCurUrl, {
          url: tzRebaseIfDead(epCand.url),
          title: epCand.title,
          seriesTitle: tzSeriesTitle,
          poster: tzSeriesPoster,
          listUrl: tzSeriesListUrl,
          nextIdx: nextIdx
        });
      }
    }
    tzFocusEp(nextIdx);
    var item = tzEpisodes[tzEpIdx];
    tzClosePlayer(true, true);
    window.__rcTizenOpenUrl(item.url, item.title, tzSeriesPoster, 'tv');
    return true;
  }

  // Override close modal so Return/Back always unwinds cleanly without trapping the user
  var origCloseModal = window.__rcStremioCloseModal;
  window.__rcStremioCloseModal = function() {
    if (tzErrVisible) {
      tzHideError();
      if (!tzEpVisible) tzRestoreHomeFocus();
      return true;
    }
    if (tzSubPickerVisible) {
      tzCloseSubPicker();
      tzShowHud(4000);
      return true;
    }
    if (tzPlayerVisible && tzIntroVisible) {
      tzIntroCancel();
      return true;
    }
    if (tzPlayerVisible) {
      tzClosePlayer();
      return true;
    }
    if (tzLoadVisible) {
      tzAbortPending();
      tzHideLoading();
      if (!tzEpVisible) tzRestoreHomeFocus();
      return true;
    }
    if (tzEpVisible) {
      tzCloseEpisodePicker();
      return true;
    }
    return origCloseModal ? origCloseModal() : false;
  };

  // Support external Bluetooth remotes/controllers (e.g. Fire TV Stick remote paired via BT to Samsung TV)
  // whose OK/Select button may emit keyCode 23/66/10/29443/32/65376, key='Select'/'OK'/'Enter',
  // or bypass keydown and fire keypress/keyup or native click on document.activeElement.
  function tzIsExtOkEvent(ev, inTextInput) {
    var code = ev.keyCode || ev.which || 0;
    var keyName = String(ev.key || '');
    var evCode = String(ev.code || '');
    return (
      code === 23 || code === 66 || code === 10 || code === 29443 ||
      (!inTextInput && (code === 32 || code === 65376 || evCode === 'Space' || keyName === ' ' || keyName === 'Spacebar')) ||
      keyName === 'Enter' || keyName === 'Select' || keyName === 'OK' || keyName === 'Ok' || keyName === 'Accept' ||
      evCode === 'Enter' || evCode === 'NumpadEnter' || evCode === 'Select'
    );
  }

  document.addEventListener('keydown', function(ev) {
    if (!window.__rcTvNav || ev.defaultPrevented || ev.__rcTzHandled) return;
    var code = ev.keyCode || ev.which || 0;
    var keyName = String(ev.key || '');
    var actEl = document.activeElement;
    var inTextInput = !!(actEl && (actEl.tagName === 'INPUT' || actEl.tagName === 'TEXTAREA'));

    // Standard Enter (13) is already handled by tizen/index.html — record timestamp to dedupe click/keyup only
    if (code === 13) {
      window.__rcTzLastOkAt = Date.now();
      return;
    }

    if (tzIsExtOkEvent(ev, inTextInput)) {
      ev.__rcTzHandled = true;
      ev.preventDefault();
      var nowOk = Date.now();
      if (window.__rcTzLastOkAt && (nowOk - window.__rcTzLastOkAt) < 150) return;
      window.__rcTzLastOkAt = nowOk;
      window.__rcTvNav.activate();
      return;
    }

    if (code === 4 || code === 461 || keyName === 'Back' || keyName === 'GoBack' || keyName === 'BrowserBack') {
      ev.__rcTzHandled = true;
      ev.preventDefault();
      if (window.__rcStremioCloseModal) window.__rcStremioCloseModal();
      return;
    }

    if (code !== 38 && keyName === 'ArrowUp') { ev.__rcTzHandled = true; ev.preventDefault(); window.__rcTvNav.move('up'); return; }
    if (code !== 40 && keyName === 'ArrowDown') { ev.__rcTzHandled = true; ev.preventDefault(); window.__rcTvNav.move('down'); return; }
    if (code !== 37 && keyName === 'ArrowLeft') { ev.__rcTzHandled = true; ev.preventDefault(); window.__rcTvNav.move('left'); return; }
    if (code !== 39 && keyName === 'ArrowRight') { ev.__rcTzHandled = true; ev.preventDefault(); window.__rcTvNav.move('right'); return; }
  }, true);

  function tzExtOkFallback(ev) {
    if (!window.__rcTvNav || ev.defaultPrevented || ev.__rcTzHandled) return;
    var code = ev.keyCode || ev.which || 0;
    if (code === 13) return;
    var actEl = document.activeElement;
    var inTextInput = !!(actEl && (actEl.tagName === 'INPUT' || actEl.tagName === 'TEXTAREA'));
    if (!tzIsExtOkEvent(ev, inTextInput)) return;
    var nowFb = Date.now();
    if (window.__rcTzLastOkAt && (nowFb - window.__rcTzLastOkAt) < 180) return;
    ev.__rcTzHandled = true;
    ev.preventDefault();
    window.__rcTzLastOkAt = nowFb;
    window.__rcTvNav.activate();
  }
  document.addEventListener('keypress', tzExtOkFallback, true);
  document.addEventListener('keyup', tzExtOkFallback, true);

  // Support Samsung TV Media keys (RW 412, FF 417, Stop 413), CH+/CH- (427/428), Green/Caption subtitles (404/460), and Color keys (Red 403, Yellow 405, Blue 406)
  document.addEventListener('keydown', function(ev) {
    var code = ev.keyCode || ev.which;
    if (!tzPlayerVisible) return;
    if (code === 404 || code === 460) {
      if (tzCurType !== 'tv' && tzPlayerMode === 'video') {
        ev.preventDefault();
        tzToggleSubPicker();
      }
      return;
    }
    if (code === 412) {
      ev.preventDefault();
      tzShowHud(4000);
      tzSeekVideo(-30);
    } else if (code === 417) {
      ev.preventDefault();
      tzShowHud(4000);
      tzSeekVideo(30);
    } else if (code === 413) {
      ev.preventDefault();
      tzClosePlayer();
    } else if (code === 427) {
      if (tzZapEpisodeOrChannel(1)) ev.preventDefault();
    } else if (code === 428) {
      if (tzZapEpisodeOrChannel(-1)) ev.preventDefault();
    } else if (tzPlayerMode === 'iframe' && code === 403 && tzIframeCandidates.length > 1) {
      ev.preventDefault();
      tzLoadIframeAt(tzIframeCandIdx + 1);
      tzCenterToast('Servidor ' + (tzIframeCandIdx + 1) + '/' + tzIframeCandidates.length, false);
      tzShowHud(4000);
    } else if (code === 406 && tzCurUrl) {
      ev.preventDefault();
      window.location.href = tzRebaseIfDead(tzCurUrl);
    } else if (code === 405) {
      ev.preventDefault();
      tzOpenInBrowser(tzCurUrl);
    }
  }, true);

  if (window.__rcTvNav) {
    var origMove = window.__rcTvNav.move;
    window.__rcTvNav.move = function(dir) {
      if (tzErrVisible) {
        if (dir === 'left' || dir === 'up') {
          tzErrFocusIdx = (tzErrFocusIdx - 1 + tzErrBtns.length) % tzErrBtns.length;
          tzUpdateErrorFocus();
        } else if (dir === 'right' || dir === 'down') {
          tzErrFocusIdx = (tzErrFocusIdx + 1) % tzErrBtns.length;
          tzUpdateErrorFocus();
        }
        return 'err';
      }
      if (tzLoadVisible) {
        return 'loading';
      }
      if (tzPlayerVisible && tzSubPickerVisible) {
        tzShowHud(6000);
        var curSubIt = tzSubPickerItems[tzSubPickerIdx];
        if (dir === 'down') tzFocusSubPicker(tzSubPickerIdx + 1);
        else if (dir === 'up') tzFocusSubPicker(tzSubPickerIdx - 1);
        else if (dir === 'left' || dir === 'right') {
          var stepDir = dir === 'right' ? 1 : -1;
          if (curSubIt && curSubIt.kind === 'size') {
            var cfgSz = window.__rcTzCycleSubSize(stepDir);
            tzCenterToast('Legenda: ' + cfgSz.label, false);
            tzRenderSubPicker();
          } else {
            tzSubOffsetMs += stepDir * 500;
            tzSubCueHint = -1;
            tzSubUpdateBadge();
            tzSubTick();
            tzRenderSubPicker();
          }
        }
        return 'sub-picker';
      }
      if (tzPlayerVisible && tzIntroVisible && !tzSubPickerVisible) {
        if (dir === 'left' || dir === 'right') {
          tzIntroFocusIdx = tzIntroFocusIdx === 0 ? 1 : 0;
          tzIntroUpdateFocus();
        }
        return 'intro-popup';
      }
      if (tzPlayerVisible) {
        tzShowHud(4000);
        if (tzCurType === 'tv' && tzEpVisible && tzEpKind === 'tv' && tzEpisodes.length > 1 && (dir === 'up' || dir === 'down')) {
          tzZapEpisodeOrChannel(dir === 'up' ? 1 : -1);
          return 'player';
        }
        var v = document.getElementById('rc-tz-player-video');
        if (v) {
          if ((dir === 'left' || dir === 'right') && tzCurType !== 'tv') {
            tzSeekVideo(dir === 'right' ? 10 : -10);
          } else if (dir === 'up') {
            tzAspectIdx = (tzAspectIdx + 1) % tzAspectModes.length;
            v.style.objectFit = tzAspectModes[tzAspectIdx];
            var badge = document.getElementById('rc-tz-hud-badge');
            if (badge) badge.textContent = tzAspectLabels[tzAspectIdx];
            tzCenterToast('Tela: ' + tzAspectLabels[tzAspectIdx], false);
          } else if (dir === 'down' && tzCurType !== 'tv') {
            tzOpenSubPicker();
          }
        } else if (tzPlayerMode === 'iframe' && dir === 'up' && tzIframeCandidates.length > 1) {
          tzLoadIframeAt(tzIframeCandIdx + 1);
          tzCenterToast('Servidor ' + (tzIframeCandIdx + 1) + '/' + tzIframeCandidates.length, false);
        }
        return 'player';
      }
      if (tzEpVisible) {
        if (dir === 'down') tzFocusEp(tzEpIdx + 1);
        else if (dir === 'up') tzFocusEp(tzEpIdx - 1);
        else if (dir === 'right') tzFocusEp(tzEpIdx + 5);
        else if (dir === 'left') tzFocusEp(tzEpIdx - 5);
        return 'ep';
      }
      var sMod = document.getElementById('rc-st-search-modal');
      if (sMod && sMod.style.display && sMod.style.display !== 'none') {
        var sInp = document.getElementById('rc-st-search-input');
        var curF = (window.__rcTvNav && window.__rcTvNav.getFocusEl) ? window.__rcTvNav.getFocusEl() : null;
        var onInput = !!(sInp && (document.activeElement === sInp || curF === sInp));
        if (onInput && sInp) {
          if (dir === 'down') {
            try { sInp.blur(); } catch (eB) {}
            var firstBtn = sMod.querySelector('[data-rc-st-action="search-submit"]');
            if (firstBtn && window.__rcTvNav && window.__rcTvNav.setFocusEl) {
              window.__rcTvNav.setFocusEl(firstBtn, '');
            } else if (firstBtn) {
              firstBtn.focus();
            }
            return 'search-btn';
          }
          if (dir === 'left' || dir === 'right') {
            try {
              var pos = (typeof sInp.selectionStart === 'number') ? sInp.selectionStart : (sInp.value || '').length;
              var nextPos = Math.max(0, Math.min((sInp.value || '').length, pos + (dir === 'right' ? 1 : -1)));
              sInp.setSelectionRange(nextPos, nextPos);
            } catch (eSel) {}
            return 'search-input';
          }
          if (dir === 'up') {
            return 'search-input';
          }
        } else if (dir === 'up' && sInp) {
          if (window.__rcTvNav && window.__rcTvNav.setFocusEl) {
            window.__rcTvNav.setFocusEl(sInp, '');
          }
          try { sInp.focus(); } catch (eFi) {}
          return 'search-input';
        }
      }
      return origMove(dir);
    };

    var origActivate = window.__rcTvNav.activate;
    window.__rcTvNav.activate = function() {
      if (tzErrVisible && tzErrBtns[tzErrFocusIdx]) {
        tzErrBtns[tzErrFocusIdx].onClick();
        return JSON.stringify({ action: 'err-btn' });
      }
      if (tzLoadVisible) {
        return JSON.stringify({ action: 'loading' });
      }
      if (tzPlayerVisible && tzSubPickerVisible) {
        if (tzSubPickerItems[tzSubPickerIdx] && tzSubPickerItems[tzSubPickerIdx].onClick) {
          tzSubPickerItems[tzSubPickerIdx].onClick();
        }
        if (tzPlayerVisible) {
          tzShowHud(tzSubPickerVisible ? 6000 : 4000);
        }
        return JSON.stringify({ action: 'sub-picker' });
      }
      if (tzPlayerVisible && tzIntroVisible) {
        if (tzIntroFocusIdx === 0) tzIntroCancel();
        else tzIntroExecuteSkip();
        return JSON.stringify({ action: 'intro-popup' });
      }
      if (tzPlayerVisible) {
        var v = document.getElementById('rc-tz-player-video');
        if (v) {
          try {
            if (v.paused) {
              tzUserPaused = false;
              tzLastAdvanceAt = Date.now();
              var p2 = v.play();
              if (p2 && p2.catch) p2.catch(function() {});
              tzCenterToast('Continuando', false);
            } else {
              tzUserPaused = true;
              v.pause();
              tzSaveProgress(v);
              tzCenterToast('Pausado', true);
            }
          } catch (e) {}
        }
        tzShowHud(4000);
        return JSON.stringify({ action: 'player' });
      }
      if (tzEpVisible && tzEpisodes[tzEpIdx]) {
        if (tzEpKind === 'episodes' && tzSeriesListUrl) {
          try { localStorage.setItem(tzSeriesKey(tzSeriesListUrl), String(tzEpIdx)); } catch (eS) {}
        }
        var ep = tzEpisodes[tzEpIdx];
        var fullT = tzEpKind === 'tv' ? ep.title : (tzSeriesTitle + ' \u2022 ' + ep.title);
        window.__rcTizenOpenUrl(ep.url, fullT, tzSeriesPoster, tzEpKind === 'tv' ? 'tv' : 'episode');
        return JSON.stringify({ action: 'ep-play' });
      }
      return origActivate();
    };

    var origToggle = window.__rcTvNav.togglePlayPause;
    window.__rcTvNav.togglePlayPause = function() {
      if (tzPlayerVisible) {
        window.__rcTvNav.activate();
        return;
      }
      if (origToggle) origToggle();
    };
  }
})();
