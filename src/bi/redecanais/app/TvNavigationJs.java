package bi.redecanais.app;

import org.json.JSONObject;

/**
 * Streaming-app style (Netflix / Prime Video) TV remote navigation & ad/overlay cleaner
 * keeping the site's original video player intact.
 */
public final class TvNavigationJs {

    private TvNavigationJs() {}

    public static final String TV_STYLE_CSS =
        "#rcFitaInstant, [id^=\"rt-aviso\"], .rt-aviso, [class*=\"rt-aviso\"], " +
        ".pm-watch-later-add, .swal2-container, .rc-modal-ui, " +
        ".container-footer, footer, #chat-iframe, .btn-car-prev, .btn-car-next, " +
        ".slick-prev, .slick-next, a[href*=\"t.me/\"], a[href*=\"/iptv\"], " +
        "a[href*=\"redisex\" i], a[href*=\"redesex\" i], a[title*=\"redisex\" i], a[title*=\"redesex\" i], " +
        "a:has(img[src*=\"redisex\" i]), a:has(img[src*=\"redesex\" i]), " +
        "a:has(img[alt*=\"redisex\" i]), a:has(img[alt*=\"redesex\" i]), " +
        "header a[href*=\"sex\" i], header a:has(img[src*=\"sex\" i]), header a:has(img[alt*=\"sex\" i]), " +
        ".pm-top-head a[href*=\"sex\" i], .pm-top-head a:has(img[src*=\"sex\" i]), .pm-top-head a:has(img[alt*=\"sex\" i]) {" +
          "display: none !important; visibility: hidden !important; pointer-events: none !important;" +
        "}" +

        "header.pm-top-head, .pm-top-head, .scroll-to-fixed-fixed {" +
          "position: relative !important; top: 0 !important; left: 0 !important; width: 100% !important; z-index: 40 !important;" +
        "}" +
        "body { padding-top: 0 !important; padding-bottom: 48px !important; background-color: #141414 !important; overflow-x: hidden; overflow-x: clip !important; }" +
        ".pm-section-highlighted:not(:has(#rcPlayer)):not(:has(iframe[name=\"Player\"])) { display: none !important; }" +

        ".slick-list { padding: 18px 16px !important; overflow-y: visible !important; }" +
        ".pm-ul-carousel-videos { padding: 8px 0 !important; }" +
        ".thumbnail { border-radius: 6px !important; overflow: hidden !important; background: #1c1c1c !important; border: 3px solid transparent !important; padding: 0 !important; height: auto !important; min-height: 0 !important; max-height: none !important; }" +
        ".thumbnail .pm-video-thumb { overflow: hidden !important; border-radius: 4px 4px 0 0 !important; }" +
        "body { font-size: 17px !important; }" +
        "#content p, #content li:not(.slick-slide):not([class*=\"col-\"]) { font-size: 17px !important; line-height: 1.45 !important; }" +
        "#content a:not(.btn) { font-size: 17px !important; line-height: 1.4 !important; }" +
        ".thumbnail .caption { padding: 10px 10px 12px !important; margin: 0 !important; height: auto !important; min-height: 58px !important; max-height: none !important; overflow: visible !important; }" +
        ".thumbnail .caption h3 { font-size: 17px !important; font-weight: 600 !important; line-height: 1.3 !important; margin: 0 !important; padding: 0 !important; height: auto !important; min-height: 44px !important; max-height: none !important; overflow: visible !important; }" +
        "#content .thumbnail .caption h3 a, .thumbnail .caption h3 a, .thumbnail .caption a.ellipsis { font-size: 17px !important; font-weight: 600 !important; white-space: normal !important; display: -webkit-box !important; -webkit-line-clamp: 2 !important; -webkit-box-orient: vertical !important; overflow: hidden !important; text-overflow: ellipsis !important; color: #ffffff !important; height: auto !important; max-height: none !important; line-height: 1.3 !important; }" +
        "#content .pm-section-head h2, #content .pm-section-head h3, #content .pm-section-head h4, #content .pm-section-head h2 a, #content .pm-section-head h3 a, #content .pm-section-head h4 a, .pm-section-head h2, .pm-section-head h3, .pm-section-head h4, .pm-section-head h2 a, .pm-section-head h3 a, .pm-section-head h4 a { font-size: 22px !important; font-weight: 700 !important; color: #ffffff !important; line-height: 1.3 !important; }" +
        ".pm-video-attr, .pm-video-attr span, .pm-video-attr time, .pm-label-duration { font-size: 13px !important; }" +
        "#content .pagination > li > a, .pagination > li > a, .pagination > li > span { font-size: 16px !important; padding: 8px 14px !important; }" +
        "#pm-search, header input, .pm-top-head input { font-size: 17px !important; }" +
        "#content .pm-section-head .btn, .pm-section-head .btn, #content .dropdown-menu > li > a, .dropdown-menu > li > a { font-size: 16px !important; }" +

        ".thumbnail[data-rc-focus=\"1\"] {" +
          "border: 3px solid #ffffff !important;" +
          "outline: 4px solid #1e90ff !important;" +
          "outline-offset: 1px !important;" +
          "position: relative !important;" +
          "z-index: 900 !important;" +
        "}" +

        "[data-rc-focus=\"1\"]:not(.thumbnail) {" +
          "outline: 4px solid #1e90ff !important;" +
          "outline-offset: 2px !important;" +
          "border-radius: 6px !important;" +
          "position: relative !important;" +
          "z-index: 900 !important;" +
        "}" +

        "[data-rc-click=\"1\"] { outline: 5px solid #ffffff !important; }" +

        "#myNavmenu { z-index: 2000 !important; background: #181818 !important; }" +
        "#myNavmenu a { color: #f5f5f5 !important; font-size: 20px !important; padding: 12px 18px !important; display: block !important; }" +
        "#myNavmenu a[data-rc-focus=\"1\"] { background: #1e90ff !important; color: #ffffff !important; }" +
        "html.rc-tv-fullscreen, html.rc-tv-fullscreen body { overflow: hidden !important; background: #000 !important; margin: 0 !important; padding: 0 !important; width: 100vw !important; height: 100vh !important; }" +
        "html.rc-tv-fullscreen #rcPw { position: fixed !important; inset: 0 !important; width: 100vw !important; height: 100vh !important; max-width: none !important; max-height: none !important; z-index: 2147483600 !important; background: #000 !important; margin: 0 !important; padding: 0 !important; }" +
        "html.rc-tv-fullscreen iframe#rcPlayer, html.rc-tv-fullscreen iframe[name=\"Player\"] { position: fixed !important; inset: 0 !important; width: 100vw !important; height: 100vh !important; max-width: none !important; max-height: none !important; border: 0 !important; z-index: 2147483605 !important; background: #000 !important; display: block !important; visibility: visible !important; }";

    public static final String INJECT_SCRIPT =
        "(function() {" +
        "  if (window.__rcTvNavInstalled) return;" +
        "  window.__rcTvNavInstalled = true;" +
        "  try {" +
        "    var vpContent = window.__rcTvViewport || 'width=1280';" +
        "    var vps = document.querySelectorAll('meta[name=\"viewport\"]');" +
        "    var vp = vps.length > 0 ? vps[0] : null;" +
        "    for (var vi = 1; vi < vps.length; vi++) { vps[vi].remove(); }" +
        "    if (!vp) {" +
        "      vp = document.createElement('meta');" +
        "      vp.name = 'viewport';" +
        "      (document.head || document.documentElement).appendChild(vp);" +
        "    }" +
        "    vp.setAttribute('content', vpContent);" +
        "  } catch (e) {}" +

        "  try { window.open = function() { return null; }; } catch(e) {}" +

        "  var styleId = 'rc-tv-nav-style';" +
        "  if (!document.getElementById(styleId)) {" +
        "    var style = document.createElement('style');" +
        "    style.id = styleId;" +
        "    style.textContent = " + JSONObject.quote(TV_STYLE_CSS) + ";" +
        "    (document.head || document.documentElement).appendChild(style);" +
        "  }" +

        "  var currentEl = null;" +
        "  var pendingScrollY = null;" +
        "  var pendingScrollContainer = null;" +
        "  var scrollInFlight = false;" +
        "  var scrollFlightTimer = 0;" +
        "  var scrollActiveTarget = null;" +
        "  var queuedVertDir = null;" +
        "  var nativeTargetY = null;" +
        "  var nativeTargetTs = 0;" +
        "  var currentTvChannelIdx = -1;" +
        "  var candCache = null;" +
        "  var candCacheTs = 0;" +
        "  var candCacheMenu = false;" +
        "  var lastCleanupTs = 0;" +
        "  try {" +
        "    window.addEventListener('touchstart', function() { cancelCamera(); }, { passive: true });" +
        "    window.addEventListener('wheel', function() { cancelCamera(); }, { passive: true });" +
        "    window.addEventListener('scrollend', function() { onScrollFlightDone(); }, { passive: true });" +
        "    window.addEventListener('resize', function() { candCache = null; }, { passive: true });" +
        "  } catch (e) {}" +
        "  var slidingCarousel = false;" +
        "  var playerFullscreenActive = false;" +
        "  var compatTriggered = false;" +
        "  var compatConfirmed = false;" +
        "  var lastTriedSig = '';" +

        "  function extractVideoSrc(v) {" +
        "    if (!v) return '';" +
        "    try {" +
        "      var s = v.currentSrc || v.src || '';" +
        "      if (!s) {" +
        "        var srcEl = v.querySelector('source[src]');" +
        "        if (srcEl) s = srcEl.getAttribute('src') || '';" +
        "      }" +
        "      return s || '';" +
        "    } catch (e) { return ''; }" +
        "  }" +

        "  function isUsableDirectSrc(s) {" +
        "    if (!s) return false;" +
        "    return (s.indexOf('http://') === 0 || s.indexOf('https://') === 0) && s.indexOf('blob:') !== 0 && s.indexOf('/x/s/') === -1;" +
        "  }" +

        "  function silenceWebVideos() {" +
        "    try {" +
        "      var v = findVideoRecursive(document, 0);" +
        "      if (v) { v.pause(); v.muted = true; }" +
        "    } catch (e) {}" +
        "  }" +

        "  function stopWebPlayer() {" +
        "    compatConfirmed = true;" +
        "    compatTriggered = true;" +
        "    if (window.__rcCompatPoll) { clearInterval(window.__rcCompatPoll); window.__rcCompatPoll = null; }" +
        "    try {" +
        "      var v = findVideoRecursive(document, 0);" +
        "      if (v) { v.pause(); v.muted = true; v.removeAttribute('src'); v.load(); }" +
        "    } catch (e) {}" +
        "    try {" +
        "      var player = document.getElementById('rcPlayer') || document.querySelector('iframe[name=\"Player\"]');" +
        "      if (player) { player.src = 'about:blank'; }" +
        "    } catch (e) {}" +
        "  }" +

        "  function onCompatAttemptFailed() {" +
        "    if (!compatConfirmed) { compatTriggered = false; }" +
        "  }" +

        "  function triggerCompatFallback(reason) {" +
        "    if (compatConfirmed) return true;" +
        "    if (compatTriggered && reason !== 'manual') return false;" +
        "    if (!window.AndroidCompat || !window.AndroidCompat.launchCompatPlayer) return false;" +
        "    var player = document.getElementById('rcPlayer') || document.querySelector('iframe[name=\"Player\"]');" +
        "    if (!player) return false;" +
        "    var v = findVideoRecursive(document, 0);" +
        "    var vSrc = extractVideoSrc(v);" +
        "    var antigo = player.getAttribute('data-antigo') || '';" +
        "    var iframeSrc = player.getAttribute('src') || '';" +
        "    if (iframeSrc === 'about:blank') iframeSrc = '';" +
        "    if (reason !== 'manual' && !antigo && !iframeSrc && !isUsableDirectSrc(vSrc)) return false;" +
        "    var sig = vSrc + '|' + antigo + '|' + iframeSrc;" +
        "    if (reason !== 'manual' && sig === lastTriedSig) return false;" +
        "    lastTriedSig = sig;" +
        "    compatTriggered = true;" +
        "    silenceWebVideos();" +
        "    try {" +
        "      window.AndroidCompat.launchCompatPlayer(vSrc, antigo, iframeSrc, location.href, document.title || '');" +
        "      return true;" +
        "    } catch (e) {" +
        "      compatTriggered = false;" +
        "      return false;" +
        "    }" +
        "  }" +

        "  function attachCompatWatchers() {" +
        "    if (compatConfirmed) return;" +
        "    triggerCompatFallback('always-compat-immediate');" +
        "    if (window.__rcCompatPoll) return;" +
        "    var ticks = 0;" +
        "    window.__rcCompatPoll = setInterval(function() {" +
        "      if (compatConfirmed || !playerFullscreenActive) { clearInterval(window.__rcCompatPoll); window.__rcCompatPoll = null; return; }" +
        "      ticks++;" +
        "      if (compatTriggered) {" +
        "        silenceWebVideos();" +
        "      } else {" +
        "        triggerCompatFallback('always-compat-poll');" +
        "      }" +
        "      if (ticks > 80) { clearInterval(window.__rcCompatPoll); window.__rcCompatPoll = null; }" +
        "    }, 300);" +
        "  }" +

        "  function isTvChannelsListPage() {" +
        "    try {" +
        "      var path = (location.pathname || '').toLowerCase();" +
        "      var href = (location.href || '').toLowerCase();" +
        "      var title = (document.title || '').toLowerCase();" +
        "      return path.indexOf('/canais-de-tv') !== -1" +
        "          || path.indexOf('/tv-ao-vivo') !== -1" +
        "          || path.indexOf('-ao-vivo') !== -1" +
        "          || path.indexOf('ao-vivo_') !== -1" +
        "          || path.indexOf('/canais/') !== -1" +
        "          || href.indexOf('/canais-de-tv') !== -1" +
        "          || title.indexOf('ao vivo') !== -1" +
        "          || title.indexOf('canais de tv') !== -1;" +
        "    } catch (e) { return false; }" +
        "  }" +

        "  function applyAutoFullscreenIfPlayer() {" +
        "    var player = document.getElementById('rcPlayer') || document.querySelector('iframe[name=\"Player\"]');" +
        "    if (player) {" +
        "      if (!playerFullscreenActive) {" +
        "        playerFullscreenActive = true;" +
        "        cancelCamera();" +
        "        document.documentElement.classList.add('rc-tv-fullscreen');" +
        "        clearFocus();" +
        "        try { player.focus(); } catch (e) {}" +
        "        attachCompatWatchers();" +
        "        syncTvChannelsToNative();" +
        "      }" +
        "      return true;" +
        "    }" +
        "    return false;" +
        "  }" +

        "  function findVideoRecursive(doc, depth) {" +
        "    if (!doc || depth > 4) return null;" +
        "    try {" +
        "      var v = doc.querySelector('video');" +
        "      if (v) return v;" +
        "      var frames = doc.querySelectorAll('iframe');" +
        "      for (var i = 0; i < frames.length; i++) {" +
        "        if (frames[i].id === 'chat-iframe') continue;" +
        "        try {" +
        "          var sub = frames[i].contentDocument || (frames[i].contentWindow && frames[i].contentWindow.document);" +
        "          var found = findVideoRecursive(sub, depth + 1);" +
        "          if (found) return found;" +
        "        } catch (e2) {}" +
        "      }" +
        "    } catch (e) {}" +
        "    return null;" +
        "  }" +

        "  function togglePlayPause() {" +
        "    var v = findVideoRecursive(document, 0);" +
        "    if (!v) return 'no_video';" +
        "    try {" +
        "      if (v.paused) { v.play(); return 'played'; }" +
        "      else { v.pause(); return 'paused'; }" +
        "    } catch (e) { return 'error'; }" +
        "  }" +

        "  function cleanupDom(force) {" +
        "    if (!force && (Date.now() - lastCleanupTs) < 800) {" +
        "      applyAutoFullscreenIfPlayer();" +
        "      return;" +
        "    }" +
        "    lastCleanupTs = Date.now();" +
        "    candCache = null;" +
        "    try {" +
        "      var trash = document.querySelectorAll('#chat-iframe, #rcFitaInstant, [id^=\"rt-aviso\"], .rt-aviso, .swal2-container, .rc-modal-ui, a[href*=\"redisex\" i], a[href*=\"redesex\" i], header a[href*=\"sex\" i], .pm-top-head a[href*=\"sex\" i]');" +
        "      for (var i = 0; i < trash.length; i++) { trash[i].remove(); }" +
        "      var fixed = document.querySelectorAll('.scroll-to-fixed-fixed');" +
        "      for (var j = 0; j < fixed.length; j++) { fixed[j].classList.remove('scroll-to-fixed-fixed'); fixed[j].style.position = 'relative'; fixed[j].style.top = '0'; }" +
        "      var bodyChildren = document.body ? document.body.children : [];" +
        "      var toHide = [];" +
        "      for (var k = 0; k < bodyChildren.length; k++) {" +
        "        var ch = bodyChildren[k];" +
        "        if (ch.id === 'myNavmenu' || ch.id === 'content' || ch.id === 'rcPw' || ch.tagName === 'HEADER' || ch.tagName === 'SCRIPT' || ch.tagName === 'STYLE') continue;" +
        "        var cs = window.getComputedStyle(ch);" +
        "        if (cs && cs.position === 'fixed' && parseInt(cs.zIndex || '0', 10) >= 9999) {" +
        "          var r = ch.getBoundingClientRect();" +
        "          if ((r.width >= window.innerWidth * 0.7 && r.height >= window.innerHeight * 0.7) || r.bottom >= window.innerHeight - 10) {" +
        "            if (!ch.querySelector('video') && !ch.querySelector('#rcPlayer') && !ch.classList.contains('modal')) {" +
        "              toHide.push(ch);" +
        "            }" +
        "          }" +
        "        }" +
        "      }" +
        "      for (var h = 0; h < toHide.length; h++) { toHide[h].style.display = 'none'; }" +
        "      try {" +
        "        if (window.jQuery) {" +
        "          window.jQuery(window).off('.ScrollToFixed');" +
        "          window.jQuery('header, .pm-top-head').trigger('detach.ScrollToFixed');" +
        "        }" +
        "      } catch (eSq) {}" +
        "      var imgs = document.querySelectorAll('img:not([decoding])');" +
        "      for (var im = 0; im < imgs.length; im++) { imgs[im].decoding = 'async'; }" +
        "    } catch (e) {}" +
        "    applyAutoFullscreenIfPlayer();" +
        "  }" +

        "  cleanupDom(true);" +
        "  setTimeout(function() { cleanupDom(false); if (!playerFullscreenActive && !currentEl) focusInitial(); }, 450);" +
        "  setTimeout(function() { cleanupDom(true); if (!playerFullscreenActive && !currentEl) focusInitial(); }, 1300);" +

        "  function isMenuOpen() {" +
        "    var nav = document.getElementById('myNavmenu');" +
        "    if (!nav) return false;" +
        "    var cs = window.getComputedStyle(nav);" +
        "    if (!cs || cs.display === 'none' || cs.visibility === 'hidden') return false;" +
        "    var r = nav.getBoundingClientRect();" +
        "    return r.right > 30 && r.left >= -20 && r.width > 50;" +
        "  }" +

        "  function closeOpenOverlays() {" +
        "    candCache = null;" +
        "    if (isMenuOpen()) {" +
        "      var toggle = document.getElementById('navslide-toggle');" +
        "      if (toggle) { toggle.click(); return true; }" +
        "      var nav = document.getElementById('myNavmenu');" +
        "      if (nav) { nav.classList.remove('in'); nav.style.display = 'none'; return true; }" +
        "    }" +
        "    var openModal = document.querySelector('.modal.in, .modal.show');" +
        "    if (openModal) {" +
        "      var closeBtn = openModal.querySelector('[data-dismiss=\"modal\"], .close');" +
        "      if (closeBtn) closeBtn.click();" +
        "      else openModal.style.display = 'none';" +
        "      return true;" +
        "    }" +
        "    return false;" +
        "  }" +

        "  function isVisible(el) {" +
        "    if (!el || !el.isConnected) return false;" +
        "    if (el.closest('.slick-cloned, .container-footer, footer, #rcFitaInstant, [id^=\"rt-aviso\"], .pm-watch-later-add, .modal:not(.in):not(.show)')) return false;" +
        "    var r = el.getBoundingClientRect();" +
        "    if (r.width < 12 || r.height < 12) return false;" +
        "    var vw = window.innerWidth || document.documentElement.clientWidth;" +
        "    if (r.right < 12 || r.left > vw - 12) return false;" +
        "    var cs = window.getComputedStyle(el);" +
        "    if (!cs || cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity) < 0.1) return false;" +
        "    return true;" +
        "  }" +

        "  function isTextEditable(el) {" +
        "    if (!el) return false;" +
        "    var tag = el.tagName;" +
        "    if (tag === 'TEXTAREA') return true;" +
        "    if (tag === 'INPUT') {" +
        "      var t = (el.type || 'text').toLowerCase();" +
        "      return t === 'text' || t === 'search' || t === 'email' || t === 'password' || t === 'url' || t === 'tel' || t === 'number';" +
        "    }" +
        "    return !!el.isContentEditable;" +
        "  }" +

        "  function getCardLink(card) {" +
        "    return card.querySelector('.pm-video-thumb a[href]:not(.pm-watch-later-add)') || card.querySelector('.caption a[href]') || card.querySelector('a[href]:not(.pm-watch-later-add)');" +
        "  }" +

        "  function getCandidates() {" +
        "    var menuOpen = isMenuOpen();" +
        "    var curScrollY = getDocScrollTop();" +
        "    if (!menuOpen && candCache && !candCacheMenu && (Date.now() - candCacheTs) < 400) {" +
        "      var cachedList = [];" +
        "      for (var ci = 0; ci < candCache.length; ci++) {" +
        "        var it = candCache[ci];" +
        "        if (!it.el || !it.el.isConnected) continue;" +
        "        var top = it.docTop - curScrollY;" +
        "        var bottom = it.docBottom - curScrollY;" +
        "        var cy = it.docCy - curScrollY;" +
        "        cachedList.push({" +
        "          el: it.el," +
        "          rect: { top: top, bottom: bottom, left: it.left, right: it.right, width: it.width, height: it.height }," +
        "          cx: it.cx," +
        "          cy: cy" +
        "        });" +
        "      }" +
        "      return cachedList;" +
        "    }" +
        "    var root = menuOpen ? document.getElementById('myNavmenu') : document;" +
        "    var list = [];" +
        "    var seen = new Set();" +
        "    var vw = window.innerWidth || document.documentElement.clientWidth;" +
        "    var vh = window.innerHeight || document.documentElement.clientHeight;" +

        "    function add(el) {" +
        "      if (!el || seen.has(el)) return;" +
        "      if (!menuOpen && el.closest('#myNavmenu')) return;" +
        "      if (!isVisible(el)) return;" +
        "      var r = el.getBoundingClientRect();" +
        "      if (r.width > vw * 0.96 && r.height > vh * 0.85 && el.tagName !== 'IFRAME' && el.tagName !== 'VIDEO') return;" +
        "      seen.add(el);" +
        "      list.push({ el: el, rect: r, cx: r.left + r.width / 2, cy: r.top + r.height / 2 });" +
        "    }" +

        "    if (menuOpen) {" +
        "      var menuLinks = root.querySelectorAll('a[href], button');" +
        "      for (var m = 0; m < menuLinks.length; m++) add(menuLinks[m]);" +
        "      return list;" +
        "    }" +

        "    var header = document.querySelector('header.pm-top-head, header');" +
        "    if (header) {" +
        "      var hItems = header.querySelectorAll('#navslide-toggle, input:not([type=\"hidden\"]), button, a[href]');" +
        "      for (var h = 0; h < hItems.length; h++) {" +
        "        var hi = hItems[h];" +
        "        if (hi.getAttribute('href') === '#' || hi.getAttribute('href') === '#modal-login-form') continue;" +
        "        if (hi.closest('.pm-search-suggestions.hide-me')) continue;" +
        "        add(hi);" +
        "      }" +
        "    }" +

        "    var cards = document.querySelectorAll('.thumbnail');" +
        "    for (var c = 0; c < cards.length; c++) {" +
        "      if (getCardLink(cards[c])) add(cards[c]);" +
        "    }" +

        "    var players = document.querySelectorAll('#rcPlayer, iframe[name=\"Player\"], iframe[src*=\"embed\"], iframe[src*=\"player\"], iframe[allowfullscreen], video');" +
        "    for (var p = 0; p < players.length; p++) {" +
        "      if (players[p].id === 'chat-iframe') continue;" +
        "      add(players[p]);" +
        "    }" +

        "    var others = document.querySelectorAll('#content a[href], #content button, #content input:not([type=\"hidden\"]), #content select, #content [role=\"button\"], .pagination a[href], ul.nav-tabs a, .pm-search-suggestions:not(.hide-me) a');" +
        "    if (others.length === 0 && list.length < 4) {" +
        "      others = document.querySelectorAll('#search a[href], #rso a[href], main a[href], a[href], button, input:not([type=\"hidden\"]), select, [role=\"button\"]');" +
        "    }" +
        "    for (var o = 0; o < others.length; o++) {" +
        "      var el = others[o];" +
        "      if (el.closest('.thumbnail')) continue;" +
        "      if (el.closest('header.pm-top-head')) continue;" +
        "      if (el.classList.contains('btn-car-prev') || el.classList.contains('btn-car-next')) continue;" +
        "      var href = el.getAttribute('href') || '';" +
        "      if (href === '#' || href.indexOf('#modal-') === 0 || href.indexOf('javascript:') === 0) continue;" +
        "      add(el);" +
        "    }" +

        "    var cacheArr = [];" +
        "    for (var li = 0; li < list.length; li++) {" +
        "      var item = list[li];" +
        "      var ir = item.rect;" +
        "      cacheArr.push({" +
        "        el: item.el," +
        "        left: ir.left," +
        "        right: ir.right," +
        "        width: ir.width," +
        "        height: ir.height," +
        "        cx: item.cx," +
        "        docTop: ir.top + curScrollY," +
        "        docBottom: ir.bottom + curScrollY," +
        "        docCy: item.cy + curScrollY" +
        "      });" +
        "    }" +
        "    candCache = cacheArr;" +
        "    candCacheTs = Date.now();" +
        "    candCacheMenu = false;" +
        "    return list;" +
        "  }" +

        "  function syncTvChannelsToNative() {" +
        "    if (!window.AndroidCompat || !window.AndroidCompat.syncTvChannels) return 0;" +
        "    if (!isTvChannelsListPage() && !playerFullscreenActive) return 0;" +
        "    var channels = collectTvChannels();" +
        "    if (!channels || channels.length < 2) return 0;" +
        "    var payload = [];" +
        "    for (var i = 0; i < channels.length; i++) {" +
        "      var c = channels[i];" +
        "      if (!c || c.type === 'select' || c.targetPlayer || c.dataUrl) continue;" +
        "      var h = c.href || '';" +
        "      if (h.indexOf('http://') !== 0 && h.indexOf('https://') !== 0) continue;" +
        "      payload.push({ href: h, name: c.name || '' });" +
        "    }" +
        "    if (payload.length < 2) return 0;" +
        "    var curIdx = -1;" +
        "    var locNorm = normChUrl(location.href);" +
        "    for (var j = 0; j < payload.length; j++) {" +
        "      if (normChUrl(payload[j].href) === locNorm) { curIdx = j; break; }" +
        "    }" +
        "    if (curIdx < 0 && currentTvChannelIdx >= 0 && currentTvChannelIdx < payload.length) {" +
        "      curIdx = currentTvChannelIdx;" +
        "    }" +
        "    if (curIdx < 0) {" +
        "      try {" +
        "        var saved = parseInt(sessionStorage.getItem('__rcTvChIdx') || '-1', 10);" +
        "        if (!isNaN(saved) && saved >= 0 && saved < payload.length) curIdx = saved;" +
        "      } catch (e) {}" +
        "    }" +
        "    if (curIdx < 0) curIdx = 0;" +
        "    try { window.AndroidCompat.syncTvChannels(JSON.stringify(payload), curIdx); } catch (e) {}" +
        "    return payload.length;" +
        "  }" +

        "  function clearFocus() {" +
        "    if (currentEl) {" +
        "      currentEl.removeAttribute('data-rc-focus');" +
        "      currentEl.removeAttribute('data-rc-click');" +
        "    }" +
        "    var prev = document.querySelectorAll('[data-rc-focus=\"1\"]');" +
        "    for (var i = 0; i < prev.length; i++) prev[i].removeAttribute('data-rc-focus');" +
        "    currentEl = null;" +
        "  }" +

        "  function getViewportHeight() {" +
        "    return (window.visualViewport && window.visualViewport.height) || window.innerHeight || document.documentElement.clientHeight || 720;" +
        "  }" +

        "  function getDocScrollTop() {" +
        "    var se = document.scrollingElement || document.documentElement || document.body;" +
        "    return Math.max(" +
        "      window.scrollY || 0," +
        "      window.pageYOffset || 0," +
        "      se ? (se.scrollTop || 0) : 0," +
        "      document.documentElement ? (document.documentElement.scrollTop || 0) : 0," +
        "      document.body ? (document.body.scrollTop || 0) : 0" +
        "    );" +
        "  }" +

        "  function findScrollParent(el) {" +
        "    var p = el ? el.parentElement : null;" +
        "    while (p && p !== document.body && p !== document.documentElement) {" +
        "      try {" +
        "        var cs = window.getComputedStyle(p);" +
        "        var oy = cs ? (cs.overflowY || '') : '';" +
        "        if ((oy === 'auto' || oy === 'scroll' || oy === 'overlay') && p.scrollHeight > p.clientHeight + 8) {" +
        "          return p;" +
        "        }" +
        "      } catch (e) {}" +
        "      p = p.parentElement;" +
        "    }" +
        "    return null;" +
        "  }" +

        "  function getChannelLabel(el, href) {" +
        "    var raw = '';" +
        "    try {" +
        "      raw = el.getAttribute('title') || el.getAttribute('data-title') || el.getAttribute('data-name') || el.textContent || '';" +
        "      raw = raw.replace(/\\s+/g, ' ').trim();" +
        "      var cleaned = raw.replace(/^\\d+\\s*assistindo\\s*/i, '').replace(/^assistindo\\s*/i, '').trim();" +
        "      if (cleaned) raw = cleaned;" +
        "      if (!raw) {" +
        "        var img = el.querySelector('img[alt], img[title]');" +
        "        if (img) raw = (img.getAttribute('alt') || img.getAttribute('title') || '').replace(/\\s+/g, ' ').trim();" +
        "      }" +
        "      if (!raw && href) {" +
        "        var clean = href.split('?')[0].split('#')[0];" +
        "        var parts = clean.split('/');" +
        "        for (var pi = parts.length - 1; pi >= 0; pi--) {" +
        "          if (parts[pi]) { raw = parts[pi].replace(/[-_]+/g, ' ').replace(/\\.html?$/i, '').trim(); break; }" +
        "        }" +
        "      }" +
        "    } catch (e) {}" +
        "    if (raw.length > 42) raw = raw.substring(0, 39) + '...';" +
        "    return raw;" +
        "  }" +

        "  function normChUrl(u) {" +
        "    if (!u) return '';" +
        "    try {" +
        "      var parsed = new URL(u, location.href);" +
        "      return (parsed.pathname + parsed.search).replace(/\\/+$/, '').toLowerCase();" +
        "    } catch (e) {" +
        "      return String(u).split('#')[0].replace(/\\/+$/, '').toLowerCase();" +
        "    }" +
        "  }" +

        "  function isSameSiteHost(a) {" +
        "    try {" +
        "      var h1 = (location.hostname || '').toLowerCase();" +
        "      var h2 = (a.hostname || '').toLowerCase();" +
        "      if (!h2) return true;" +
        "      if (h1 === h2) return true;" +
        "      if (h1.indexOf('redecanais') !== -1 && h2.indexOf('redecanais') !== -1) return true;" +
        "      var p1 = h1.split('.').slice(-2).join('.');" +
        "      var p2 = h2.split('.').slice(-2).join('.');" +
        "      return !!(p1 && p1 === p2);" +
        "    } catch (e) { return false; }" +
        "  }" +

        "  function isExcludedNavLink(a) {" +
        "    try {" +
        "      if (a.closest('header, .pm-top-head, footer, .container-footer, #myNavmenu, .pagination, #rcFitaInstant, [id^=\"rt-aviso\"], .rt-aviso, .pm-watch-later-add')) return true;" +
        "      var rawHref = (a.getAttribute('href') || '').trim();" +
        "      var absHref = (a.href || '').trim();" +
        "      var low = (absHref || rawHref).toLowerCase();" +
        "      if (!rawHref || rawHref === '#' || low.indexOf('javascript:') === 0 || low.indexOf('mailto:') === 0) return true;" +
        "      if (low.indexOf('t.me/') !== -1 || low.indexOf('/iptv') !== -1 || low.indexOf('redisex') !== -1 || low.indexOf('redesex') !== -1 || low.indexOf('/filmes') !== -1" +
        "          || low.indexOf('/series') !== -1 || low.indexOf('/animes') !== -1 || low.indexOf('/desenhos') !== -1" +
        "          || low.indexOf('/novelas') !== -1 || low.indexOf('/categorias') !== -1 || low.indexOf('/browse-') !== -1" +
        "          || low.indexOf('/busca') !== -1 || low.indexOf('/search') !== -1 || low.indexOf('/login') !== -1" +
        "          || low.indexOf('/register') !== -1 || low.indexOf('/contato') !== -1 || low.indexOf('/dmca') !== -1" +
        "          || low.indexOf('/topvideos') !== -1 || low.indexOf('/newvideos') !== -1" +
        "          || low.indexOf('?page=') !== -1 || low.indexOf('/page/') !== -1) return true;" +
        "      var pathname = (a.pathname || '/').toLowerCase();" +
        "      if (pathname === '/' || pathname === '/index.html' || pathname === '/index.php') return true;" +
        "    } catch (e) { return true; }" +
        "    return false;" +
        "  }" +

        "  function collectTvChannels() {" +
        "    var list = [];" +
        "    var seenEl = new Set();" +
        "    var seenKey = new Set();" +
        "    function addEl(el, isTargetPlayer) {" +
        "      if (!el || seenEl.has(el) || el.id === 'rcPlayer' || el.id === 'chat-iframe') return;" +
        "      var href = (el.getAttribute('href') || '').trim();" +
        "      var absHref = (el.href || '').trim();" +
        "      var low = (absHref || href).toLowerCase();" +
        "      if (el.tagName === 'A') {" +
        "        if (isTargetPlayer) {" +
        "          if (!href || href === '#' || low.indexOf('javascript:') === 0 || low.indexOf('t.me/') !== -1 || low.indexOf('/iptv') !== -1) return;" +
        "        } else {" +
        "          if (!isSameSiteHost(el) || isExcludedNavLink(el)) return;" +
        "        }" +
        "      }" +
        "      var dataUrl = el.getAttribute('data-src') || el.getAttribute('data-url') || el.getAttribute('data-player') || '';" +
        "      var key = absHref ? normChUrl(absHref) : dataUrl;" +
        "      if (key && seenKey.has(key)) return;" +
        "      seenEl.add(el);" +
        "      if (key) seenKey.add(key);" +
        "      list.push({" +
        "        type: 'el'," +
        "        el: el," +
        "        href: absHref," +
        "        dataUrl: dataUrl," +
        "        targetPlayer: !!isTargetPlayer," +
        "        name: getChannelLabel(el, absHref || dataUrl)" +
        "      });" +
        "    }" +
        "    var playerLinks = document.querySelectorAll('a[target=\"Player\"], a[target=\"player\"]');" +
        "    for (var i = 0; i < playerLinks.length; i++) addEl(playerLinks[i], true);" +
        "    var lateralLinks = document.querySelectorAll('aside a[href], .pm-ul-sidelist-videos a[href], .pm-video-playlist a[href], .pm-ul-browse-videos a[href], .list-group a[href], [class*=\"sidebar\"] a[href], [id*=\"sidebar\"] a[href], [class*=\"canal\"] a[href], [id*=\"canal\"] a[href], [class*=\"canais\"] a[href], [id*=\"canais\"] a[href], [class*=\"channel\"] a[href], [id*=\"channel\"] a[href], .col-md-4 a[href], .col-md-3 a[href], .col-sm-4 a[href], .col-lg-4 a[href], .col-lg-3 a[href]');" +
        "    for (var l = 0; l < lateralLinks.length; l++) addEl(lateralLinks[l], false);" +
        "    var clickables = document.querySelectorAll('[data-src], [data-url], [data-player], [data-canal], [data-channel], [onclick*=\"Player\"], [onclick*=\"rcPlayer\"], [onclick*=\"canal\"], [onclick*=\"channel\"]');" +
        "    for (var j = 0; j < clickables.length; j++) addEl(clickables[j], false);" +
        "    var selects = document.querySelectorAll('#content select, main select, select');" +
        "    for (var s = 0; s < selects.length; s++) {" +
        "      var sel = selects[s];" +
        "      if (sel.options && sel.options.length >= 3) {" +
        "        for (var oi = 0; oi < sel.options.length; oi++) {" +
        "          var opt = sel.options[oi];" +
        "          if (!opt.value && oi === 0) continue;" +
        "          list.push({" +
        "            type: 'select'," +
        "            select: sel," +
        "            optionIndex: oi," +
        "            href: opt.value || ''," +
        "            name: (opt.text || '').replace(/\\s+/g, ' ').trim()" +
        "          });" +
        "        }" +
        "        break;" +
        "      }" +
        "    }" +
        "    if (list.length < 2 && (isTvChannelsListPage() || playerFullscreenActive)) {" +
        "      var allLinks = document.body ? document.body.querySelectorAll('a[href]') : [];" +
        "      for (var k = 0; k < allLinks.length; k++) addEl(allLinks[k], false);" +
        "    }" +
        "    var locNorm = normChUrl(location.href);" +
        "    var savedList = null;" +
        "    try {" +
        "      var rawSaved = sessionStorage.getItem('__rcTvChannelList');" +
        "      if (rawSaved) savedList = JSON.parse(rawSaved);" +
        "    } catch (e) {}" +
        "    function fromSaved(arr) {" +
        "      var out = [];" +
        "      for (var si = 0; si < arr.length; si++) {" +
        "        if (arr[si] && arr[si].href) {" +
        "          out.push({ type: 'url', href: arr[si].href, dataUrl: '', targetPlayer: false, name: arr[si].name || '' });" +
        "        }" +
        "      }" +
        "      return out;" +
        "    }" +
        "    function hasLoc(arr) {" +
        "      for (var hi = 0; hi < arr.length; hi++) {" +
        "        if (arr[hi] && arr[hi].href && normChUrl(arr[hi].href) === locNorm) return true;" +
        "      }" +
        "      return false;" +
        "    }" +
        "    if (list.length < 2 && savedList && savedList.length >= 2) {" +
        "      return fromSaved(savedList);" +
        "    }" +
        "    if (list.length >= 2 && list[0].href) {" +
        "      if (!hasLoc(list)) {" +
        "        if (savedList && savedList.length >= list.length && hasLoc(savedList)) {" +
        "          return fromSaved(savedList);" +
        "        }" +
        "        var locPath = (location.pathname || '').replace(/\\/+$/, '').toLowerCase();" +
        "        if (isTvChannelsListPage() && locPath !== '/canais-de-tv' && locPath !== '/tv-ao-vivo' && locPath !== '/canais') {" +
        "          var selfTitle = (document.title || '').replace(/\\s*[-|].*$/, '').trim();" +
        "          list.unshift({ type: 'url', href: location.href.split('#')[0], dataUrl: '', targetPlayer: false, name: selfTitle });" +
        "        }" +
        "      }" +
        "      try {" +
        "        var toSave = [];" +
        "        for (var ti = 0; ti < list.length && ti < 300; ti++) {" +
        "          if (list[ti].href) toSave.push({ href: list[ti].href, name: list[ti].name || '' });" +
        "        }" +
        "        if (toSave.length >= 2) sessionStorage.setItem('__rcTvChannelList', JSON.stringify(toSave));" +
        "      } catch (e) {}" +
        "    }" +
        "    return list;" +
        "  }" +

        "  function syncTvChannelsToNative() {" +
        "    if (!window.AndroidCompat || !window.AndroidCompat.syncTvChannels) return 0;" +
        "    if (!isTvChannelsListPage() && !playerFullscreenActive) return 0;" +
        "    var channels = collectTvChannels();" +
        "    if (!channels || channels.length < 2) return 0;" +
        "    var payload = [];" +
        "    for (var i = 0; i < channels.length; i++) {" +
        "      var c = channels[i];" +
        "      if (!c || c.type === 'select' || c.targetPlayer || c.dataUrl) continue;" +
        "      var h = c.href || '';" +
        "      if (h.indexOf('http://') !== 0 && h.indexOf('https://') !== 0) continue;" +
        "      payload.push({ href: h, name: c.name || '' });" +
        "    }" +
        "    if (payload.length < 2) return 0;" +
        "    var curIdx = -1;" +
        "    var locNorm = normChUrl(location.href);" +
        "    for (var j = 0; j < payload.length; j++) {" +
        "      if (normChUrl(payload[j].href) === locNorm) { curIdx = j; break; }" +
        "    }" +
        "    if (curIdx < 0 && currentTvChannelIdx >= 0 && currentTvChannelIdx < payload.length) {" +
        "      curIdx = currentTvChannelIdx;" +
        "    }" +
        "    if (curIdx < 0) {" +
        "      try {" +
        "        var saved = parseInt(sessionStorage.getItem('__rcTvChIdx') || '-1', 10);" +
        "        if (!isNaN(saved) && saved >= 0 && saved < payload.length) curIdx = saved;" +
        "      } catch (e) {}" +
        "    }" +
        "    if (curIdx < 0) curIdx = 0;" +
        "    try { window.AndroidCompat.syncTvChannels(JSON.stringify(payload), curIdx); } catch (e) {}" +
        "    return payload.length;" +
        "  }" +

        "  function switchTvChannel(delta) {" +
        "    var channels = collectTvChannels();" +
        "    if (!channels || channels.length === 0) {" +
        "      return JSON.stringify({ ok: false, reason: 'no_channels' });" +
        "    }" +
        "    var player = document.getElementById('rcPlayer') || document.querySelector('iframe[name=\"Player\"]');" +
        "    var curIdx = currentTvChannelIdx;" +
        "    if (curIdx < 0 || curIdx >= channels.length) {" +
        "      var pSrc = '';" +
        "      try { pSrc = player ? (player.getAttribute('data-antigo') || player.getAttribute('src') || '') : ''; } catch (e) {}" +
        "      var locNorm = normChUrl(location.href);" +
        "      for (var i = 0; i < channels.length; i++) {" +
        "        var c = channels[i];" +
        "        if (c.type === 'select') {" +
        "          if (c.select.selectedIndex === c.optionIndex) { curIdx = i; break; }" +
        "        } else {" +
        "          if (pSrc && ((c.href && c.href.indexOf(pSrc) !== -1) || (c.dataUrl && c.dataUrl.indexOf(pSrc) !== -1))) { curIdx = i; break; }" +
        "          if (c.href && normChUrl(c.href) === locNorm) { curIdx = i; break; }" +
        "          if (c.el && c.el.classList && (c.el.classList.contains('active') || c.el.classList.contains('selected'))) { curIdx = i; break; }" +
        "        }" +
        "      }" +
        "    }" +
        "    if (curIdx < 0) {" +
        "      try {" +
        "        var saved = parseInt(sessionStorage.getItem('__rcTvChIdx') || '-1', 10);" +
        "        if (!isNaN(saved) && saved >= 0 && saved < channels.length) curIdx = saved;" +
        "      } catch (e) {}" +
        "    }" +
        "    if (curIdx < 0) curIdx = 0;" +
        "    var nextIdx = (curIdx + delta + channels.length) % channels.length;" +
        "    currentTvChannelIdx = nextIdx;" +
        "    try { sessionStorage.setItem('__rcTvChIdx', String(nextIdx)); } catch (e) {}" +
        "    var ch = channels[nextIdx];" +
        "    compatConfirmed = false;" +
        "    compatTriggered = false;" +
        "    lastTriedSig = '';" +
        "    if (window.__rcCompatPoll) { clearInterval(window.__rcCompatPoll); window.__rcCompatPoll = null; }" +
        "    try {" +
        "      if (ch.type === 'select') {" +
        "        ch.select.selectedIndex = ch.optionIndex;" +
        "        ch.select.dispatchEvent(new Event('change', { bubbles: true }));" +
        "        setTimeout(function() { attachCompatWatchers(); }, 150);" +
        "      } else if (ch.type === 'url') {" +
        "        window.location.href = ch.href;" +
        "      } else if (ch.targetPlayer && ch.href) {" +
        "        var prevP = player ? (player.src || '') : '';" +
        "        try { ch.el.click(); } catch (eClick) {}" +
        "        setTimeout(function() {" +
        "          var pNow = document.getElementById('rcPlayer') || document.querySelector('iframe[name=\"Player\"]');" +
        "          if (pNow && (pNow.src === 'about:blank' || pNow.src === prevP)) {" +
        "            pNow.src = ch.href;" +
        "          }" +
        "          attachCompatWatchers();" +
        "        }, 60);" +
        "      } else if (ch.dataUrl) {" +
        "        var prevP2 = player ? (player.src || '') : '';" +
        "        try { ch.el.click(); } catch (eClick2) {}" +
        "        setTimeout(function() {" +
        "          var pNow2 = document.getElementById('rcPlayer') || document.querySelector('iframe[name=\"Player\"]');" +
        "          if (pNow2 && (pNow2.src === 'about:blank' || pNow2.src === prevP2)) {" +
        "            pNow2.src = ch.dataUrl;" +
        "          }" +
        "          attachCompatWatchers();" +
        "        }, 60);" +
        "      } else if (ch.el && ch.el.tagName === 'A' && ch.href) {" +
        "        window.location.href = ch.href;" +
        "      } else if (ch.el) {" +
        "        ch.el.click();" +
        "        setTimeout(function() { attachCompatWatchers(); }, 150);" +
        "      }" +
        "    } catch (e) {}" +
        "    return JSON.stringify({ ok: true, index: nextIdx + 1, total: channels.length, name: ch.name || '' });" +
        "  }" +

        "  function cancelCamera() {" +
        "    if (scrollFlightTimer) {" +
        "      clearTimeout(scrollFlightTimer);" +
        "      scrollFlightTimer = 0;" +
        "    }" +
        "    scrollInFlight = false;" +
        "    scrollActiveTarget = null;" +
        "    queuedVertDir = null;" +
        "    pendingScrollY = null;" +
        "    pendingScrollContainer = null;" +
        "    nativeTargetY = null;" +
        "    nativeTargetTs = 0;" +
        "    try {" +
        "      if (window.AndroidCompat && window.AndroidCompat.cancelSmoothScroll) {" +
        "        window.AndroidCompat.cancelSmoothScroll();" +
        "      }" +
        "    } catch (e) {}" +
        "  }" +

        "  function getDocMaxScroll() {" +
        "    var se = document.scrollingElement || document.documentElement || document.body;" +
        "    var sh = Math.max(" +
        "      se ? (se.scrollHeight || 0) : 0," +
        "      document.documentElement ? (document.documentElement.scrollHeight || 0) : 0," +
        "      document.body ? (document.body.scrollHeight || 0) : 0" +
        "    );" +
        "    return Math.max(0, sh - getViewportHeight());" +
        "  }" +

        "  function onScrollFlightDone() {" +
        "    if (scrollFlightTimer) {" +
        "      clearTimeout(scrollFlightTimer);" +
        "      scrollFlightTimer = 0;" +
        "    }" +
        "    scrollInFlight = false;" +
        "    scrollActiveTarget = null;" +
        "    if (queuedVertDir && !playerFullscreenActive) {" +
        "      var nextDir = queuedVertDir;" +
        "      queuedVertDir = null;" +
        "      findNext(nextDir);" +
        "      return;" +
        "    }" +
        "    if (pendingScrollY !== null && !playerFullscreenActive) {" +
        "      var nextC = pendingScrollContainer;" +
        "      var nextY = pendingScrollY;" +
        "      pendingScrollY = null;" +
        "      pendingScrollContainer = null;" +
        "      var maxS = nextC ? Math.max(0, nextC.scrollHeight - nextC.clientHeight) : getDocMaxScroll();" +
        "      var clampedNext = Math.max(0, Math.min(maxS, Math.round(nextY)));" +
        "      var curPos = nextC ? nextC.scrollTop : getDocScrollTop();" +
        "      if (Math.abs(clampedNext - curPos) > 10) {" +
        "        fireSmoothScroll(nextC, clampedNext);" +
        "      }" +
        "    }" +
        "  }" +

        "  function fireSmoothScroll(container, y) {" +
        "    var maxS = container ? Math.max(0, container.scrollHeight - container.clientHeight) : getDocMaxScroll();" +
        "    var clamped = Math.max(0, Math.min(maxS, Math.round(y)));" +
        "    var curPos = container ? container.scrollTop : getDocScrollTop();" +
        "    var dist = Math.abs(clamped - curPos);" +
        "    if (dist <= 4) {" +
        "      scrollInFlight = false;" +
        "      scrollActiveTarget = null;" +
        "      return;" +
        "    }" +
        "    scrollInFlight = true;" +
        "    scrollActiveTarget = clamped;" +
        "    if (scrollFlightTimer) { clearTimeout(scrollFlightTimer); }" +
        "    var safeMs = Math.min(600, Math.max(260, Math.round(dist * 0.5 + 220)));" +
        "    scrollFlightTimer = setTimeout(onScrollFlightDone, safeMs);" +
        "    if (container) {" +
        "      try { container.addEventListener('scrollend', onScrollFlightDone, { once: true, passive: true }); } catch (eEv) {}" +
        "      try { container.scrollTo({ top: clamped, behavior: 'smooth' }); }" +
        "      catch (eC) { container.scrollTop = clamped; onScrollFlightDone(); }" +
        "      return;" +
        "    }" +
        "    try { window.scrollTo({ top: clamped, left: 0, behavior: 'smooth' }); }" +
        "    catch (eW) { try { window.scrollTo(0, clamped); } catch (eW2) {} onScrollFlightDone(); }" +
        "  }" +

        "  function animateCameraTo(container, targetY) {" +
        "    if (!container && window.AndroidCompat && window.AndroidCompat.smoothScrollTo) {" +
        "      var maxS = getDocMaxScroll();" +
        "      var clamped = Math.max(0, Math.min(maxS, Math.round(targetY)));" +
        "      var vw = window.innerWidth || document.documentElement.clientWidth || 1280;" +
        "      var se = document.scrollingElement || document.documentElement || document.body;" +
        "      var docH = Math.max(" +
        "        se ? (se.scrollHeight || 0) : 0," +
        "        document.documentElement ? (document.documentElement.scrollHeight || 0) : 0," +
        "        document.body ? (document.body.scrollHeight || 0) : 0" +
        "      );" +
        "      nativeTargetY = clamped;" +
        "      nativeTargetTs = Date.now();" +
        "      window.AndroidCompat.smoothScrollTo(clamped, vw, docH);" +
        "      return;" +
        "    }" +
        "    if (scrollInFlight) {" +
        "      pendingScrollContainer = container;" +
        "      pendingScrollY = targetY;" +
        "      return;" +
        "    }" +
        "    pendingScrollContainer = null;" +
        "    pendingScrollY = null;" +
        "    fireSmoothScroll(container, targetY);" +
        "  }" +

        "  function scrollElementComfortably(el, moveDir) {" +
        "    if (!el || !el.isConnected) return;" +
        "    try {" +
        "      var nav = el.closest('#myNavmenu');" +
        "      if (nav) {" +
        "        if (nav.scrollHeight > nav.clientHeight + 8) {" +
        "          var nr = nav.getBoundingClientRect();" +
        "          var er = el.getBoundingClientRect();" +
        "          var navTarget = nav.scrollTop + (er.top - nr.top) - (nr.height - er.height) / 2;" +
        "          animateCameraTo(nav, navTarget);" +
        "        }" +
        "        return;" +
        "      }" +
        "      var sp = findScrollParent(el);" +
        "      if (sp) {" +
        "        var sr = sp.getBoundingClientRect();" +
        "        var er2 = el.getBoundingClientRect();" +
        "        var spTarget = sp.scrollTop + (er2.top - sr.top) - (sr.height - er2.height) / 2;" +
        "        animateCameraTo(sp, spTarget);" +
        "        return;" +
        "      }" +
        "      if (el.closest('header.pm-top-head, header')) {" +
        "        animateCameraTo(null, 0);" +
        "      } else {" +
        "        var vh = getViewportHeight();" +
        "        var curY = getDocScrollTop();" +
        "        var r = el.getBoundingClientRect();" +
        "        var elDocTop = curY + r.top;" +
        "        if (moveDir === 'init') {" +
        "          if (r.top < 0 || r.bottom > vh) {" +
        "            animateCameraTo(null, elDocTop - (vh - r.height) / 2);" +
        "          }" +
        "        } else if (moveDir === 'up' || moveDir === 'down') {" +
        "          animateCameraTo(null, elDocTop - (vh - r.height) / 2);" +
        "        } else {" +
        "          var refY = (nativeTargetY !== null && (Date.now() - nativeTargetTs) < 600) ? nativeTargetY : ((pendingScrollY !== null && pendingScrollContainer === null) ? pendingScrollY : ((scrollInFlight && scrollActiveTarget !== null) ? scrollActiveTarget : curY));" +
        "          var projTop = elDocTop - refY;" +
        "          var projBottom = projTop + r.height;" +
        "          var margin = Math.min(140, vh * 0.22);" +
        "          if (projTop < margin || projBottom > vh - margin) {" +
        "            animateCameraTo(null, elDocTop - (vh - r.height) / 2);" +
        "          }" +
        "        }" +
        "      }" +
        "    } catch (e) {}" +
        "    if (window.__rcScrollGuardTimer) {" +
        "      clearTimeout(window.__rcScrollGuardTimer);" +
        "      window.__rcScrollGuardTimer = null;" +
        "    }" +
        "    window.__rcScrollGuardTimer = setTimeout(function() {" +
        "      window.__rcScrollGuardTimer = null;" +
        "      if (scrollInFlight || pendingScrollY !== null || (nativeTargetY !== null && (Date.now() - nativeTargetTs) < 650) || !currentEl || !currentEl.isConnected || playerFullscreenActive) return;" +
        "      try {" +
        "        var vh2 = getViewportHeight();" +
        "        var r2 = currentEl.getBoundingClientRect();" +
        "        if (r2.top < 20 || r2.bottom > vh2 - 20) {" +
        "          animateCameraTo(null, getDocScrollTop() + r2.top - (vh2 - r2.height) / 2);" +
        "        }" +
        "      } catch (e) {}" +
        "    }, 480);" +
        "  }" +

        "  function setFocus(el, moveDir) {" +
        "    if (!el) return;" +
        "    clearFocus();" +
        "    currentEl = el;" +
        "    el.setAttribute('data-rc-focus', '1');" +
        "    try {" +
        "      if (!isTextEditable(el) && document.activeElement && isTextEditable(document.activeElement)) {" +
        "        document.activeElement.blur();" +
        "      }" +
        "    } catch (e) {}" +
        "    scrollElementComfortably(el, moveDir);" +
        "  }" +

        "  function focusInitial() {" +
        "    cleanupDom();" +
        "    if (playerFullscreenActive) return false;" +
        "    var list = getCandidates();" +
        "    if (list.length === 0) return false;" +
        "    var vh = window.innerHeight || 720;" +
        "    var player = document.getElementById('rcPlayer') || document.querySelector('iframe[name=\"Player\"]');" +
        "    if (player && isVisible(player)) { setFocus(player, 'init'); return true; }" +
        "    var bestCard = null;" +
        "    var bestCardScore = Infinity;" +
        "    for (var i = 0; i < list.length; i++) {" +
        "      var it = list[i];" +
        "      if (it.rect.bottom <= 0 || it.rect.top >= vh) continue;" +
        "      if (it.el.classList.contains('thumbnail')) {" +
        "        var s = it.rect.top * 2 + it.rect.left;" +
        "        if (s < bestCardScore) { bestCardScore = s; bestCard = it.el; }" +
        "      }" +
        "    }" +
        "    if (bestCard) { setFocus(bestCard, 'init'); return true; }" +
        "    var best = null;" +
        "    var bestScore = Infinity;" +
        "    for (var j = 0; j < list.length; j++) {" +
        "      var it2 = list[j];" +
        "      if (it2.rect.bottom <= 0 || it2.rect.top >= vh) continue;" +
        "      var s2 = Math.max(0, it2.rect.top) * 2 + Math.max(0, it2.rect.left);" +
        "      if (s2 < bestScore) { bestScore = s2; best = it2.el; }" +
        "    }" +
        "    setFocus(best || list[0].el, 'init');" +
        "    return true;" +
        "  }" +

        "  function sameRow(a, b) {" +
        "    var overlap = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);" +
        "    var minH = Math.min(a.height, b.height);" +
        "    if (minH > 0 && overlap >= minH * 0.35) return true;" +
        "    return Math.abs((a.top + a.height / 2) - (b.top + b.height / 2)) < Math.max(28, minH * 0.45);" +
        "  }" +

        "  function trySlideCarousel(dir) {" +
        "    if (!currentEl || slidingCarousel) return false;" +
        "    var carousel = currentEl.closest('.pm-ul-carousel-videos, .slick-slider');" +
        "    if (!carousel) return false;" +
        "    var handled = false;" +
        "    try {" +
        "      if (window.jQuery && window.jQuery(carousel).hasClass('slick-initialized')) {" +
        "        window.jQuery(carousel).slick(dir === 'right' ? 'slickNext' : 'slickPrev');" +
        "        handled = true;" +
        "      }" +
        "    } catch (e) {}" +
        "    if (!handled) {" +
        "      var wrap = carousel.closest('.pm-carousel-sidebuttons') || carousel.parentElement;" +
        "      if (wrap) {" +
        "        var btn = wrap.querySelector(dir === 'right' ? '.btn-car-next, .slick-next' : '.btn-car-prev, .slick-prev');" +
        "        if (btn) { btn.click(); handled = true; }" +
        "      }" +
        "    }" +
        "    if (!handled) return false;" +
        "    slidingCarousel = true;" +
        "    setTimeout(function() {" +
        "      slidingCarousel = false;" +
        "      candCache = null;" +
        "      var cards = carousel.querySelectorAll('.thumbnail');" +
        "      var pick = null;" +
        "      var bestX = (dir === 'right') ? -Infinity : Infinity;" +
        "      for (var i = 0; i < cards.length; i++) {" +
        "        if (!isVisible(cards[i])) continue;" +
        "        var r = cards[i].getBoundingClientRect();" +
        "        if (dir === 'right' && r.left > bestX) { bestX = r.left; pick = cards[i]; }" +
        "        if (dir === 'left' && r.left < bestX) { bestX = r.left; pick = cards[i]; }" +
        "      }" +
        "      if (pick) setFocus(pick);" +
        "    }, 260);" +
        "    return true;" +
        "  }" +

        "  function findNext(dir) {" +
        "    if (slidingCarousel) return 'sliding';" +
        "    var hasNativeSpring = !!(window.AndroidCompat && window.AndroidCompat.smoothScrollTo);" +
        "    if ((dir === 'up' || dir === 'down') && scrollInFlight && !hasNativeSpring) {" +
        "      queuedVertDir = dir;" +
        "      return 'queued';" +
        "    }" +
        "    if (dir === 'left' || dir === 'right') {" +
        "      queuedVertDir = null;" +
        "    }" +
        "    var active = document.activeElement;" +
        "    if (isTextEditable(active) && active === currentEl && (dir === 'left' || dir === 'right')) {" +
        "      return 'input';" +
        "    }" +
        "    if (!currentEl || !isVisible(currentEl)) {" +
        "      return focusInitial() ? 'focused' : 'none';" +
        "    }" +

        "    var curRect = currentEl.getBoundingClientRect();" +
        "    var cx = curRect.left + curRect.width / 2;" +
        "    var cy = curRect.top + curRect.height / 2;" +
        "    var list = getCandidates();" +
        "    var best = null;" +
        "    var bestScore = Infinity;" +

        "    if (dir === 'left' || dir === 'right') {" +
        "      for (var i = 0; i < list.length; i++) {" +
        "        var c = list[i];" +
        "        if (c.el === currentEl) continue;" +
        "        if (!sameRow(curRect, c.rect)) continue;" +
        "        var dx = c.cx - cx;" +
        "        if (dir === 'right' && dx <= 8) continue;" +
        "        if (dir === 'left' && dx >= -8) continue;" +
        "        var dist = Math.abs(dx) + Math.abs(c.cy - cy) * 0.5;" +
        "        if (dist < bestScore) { bestScore = dist; best = c.el; }" +
        "      }" +
        "      if (best) { setFocus(best, dir); return 'moved'; }" +
        "      if (trySlideCarousel(dir)) return 'carousel';" +
        "      return 'edge';" +
        "    }" +

        "    var curCarousel = currentEl.closest('.pm-ul-carousel-videos, .slick-slider');" +
        "    var rowCandidates = [];" +
        "    for (var j = 0; j < list.length; j++) {" +
        "      var c2 = list[j];" +
        "      if (c2.el === currentEl) continue;" +
        "      if (sameRow(curRect, c2.rect)) continue;" +
        "      if (curCarousel && c2.el.closest('.pm-ul-carousel-videos, .slick-slider') === curCarousel) continue;" +
        "      var dy = c2.cy - cy;" +
        "      if (dir === 'down' && dy <= 12) continue;" +
        "      if (dir === 'up' && dy >= -12) continue;" +
        "      var vGap = (dir === 'down') ? Math.max(0, c2.rect.top - curRect.bottom) : Math.max(0, curRect.top - c2.rect.bottom);" +
        "      rowCandidates.push({ item: c2, vDist: vGap + Math.abs(dy) * 0.15 });" +
        "    }" +

        "    if (rowCandidates.length > 0) {" +
        "      rowCandidates.sort(function(a, b) { return a.vDist - b.vDist; });" +
        "      var nearestRowY = rowCandidates[0].item.cy;" +
        "      var nearestRowRect = rowCandidates[0].item.rect;" +
        "      var bestH = Infinity;" +
        "      for (var k = 0; k < rowCandidates.length; k++) {" +
        "        var cand = rowCandidates[k].item;" +
        "        if (!sameRow(nearestRowRect, cand.rect) && Math.abs(cand.cy - nearestRowY) > 65) continue;" +
        "        var hOverlap = Math.min(curRect.right, cand.rect.right) - Math.max(curRect.left, cand.rect.left);" +
        "        var hDist = (hOverlap > 0) ? (Math.abs(cand.cx - cx) * 0.3) : Math.abs(cand.cx - cx);" +
        "        if (hDist < bestH) { bestH = hDist; best = cand.el; }" +
        "      }" +
        "    }" +

        "    if (best) {" +
        "      setFocus(best, dir);" +
        "      return 'moved';" +
        "    }" +

        "    var step = Math.round(getViewportHeight() * 0.5);" +
        "    var baseY = (nativeTargetY !== null && (Date.now() - nativeTargetTs) < 600) ? nativeTargetY : ((pendingScrollY !== null && pendingScrollContainer === null) ? pendingScrollY : ((scrollInFlight && scrollActiveTarget !== null) ? scrollActiveTarget : getDocScrollTop()));" +
        "    animateCameraTo(null, baseY + (dir === 'down' ? step : -step));" +
        "    return 'scrolled';" +
        "  }" +

        "  function activate() {" +
        "    if (!currentEl || !isVisible(currentEl)) {" +
        "      if (!focusInitial()) return JSON.stringify({ action: 'none' });" +
        "    }" +
        "    var el = currentEl;" +
        "    el.setAttribute('data-rc-click', '1');" +
        "    setTimeout(function() { if (el) el.removeAttribute('data-rc-click'); }, 180);" +

        "    if (el.classList.contains('thumbnail')) {" +
        "      var link = getCardLink(el);" +
        "      if (link && link.href) {" +
        "        window.location.href = link.href;" +
        "        return JSON.stringify({ action: 'navigated', url: link.href });" +
        "      }" +
        "    }" +

        "    if (el.id === 'navslide-toggle') {" +
        "      candCache = null;" +
        "      el.click();" +
        "      setTimeout(function() { focusInitial(); }, 250);" +
        "      return JSON.stringify({ action: 'menu' });" +
        "    }" +

        "    var rect = el.getBoundingClientRect();" +
        "    var cx = rect.left + rect.width / 2;" +
        "    var cy = rect.top + rect.height / 2;" +
        "    var vw = window.innerWidth || document.documentElement.clientWidth || 1;" +
        "    var vh = window.innerHeight || document.documentElement.clientHeight || 1;" +

        "    if (el.tagName === 'IFRAME' || el.tagName === 'VIDEO' || el.tagName === 'SELECT') {" +
        "      return JSON.stringify({ action: 'tap', rx: cx / vw, ry: cy / vh, tag: el.tagName });" +
        "    }" +

        "    if (isTextEditable(el)) {" +
        "      try { el.focus(); } catch (e) {}" +
        "      return JSON.stringify({ action: 'input', rx: cx / vw, ry: cy / vh });" +
        "    }" +

        "    if (el.tagName === 'A' && el.href && el.getAttribute('href') && el.getAttribute('href').charAt(0) !== '#') {" +
        "      window.location.href = el.href;" +
        "      return JSON.stringify({ action: 'navigated', url: el.href });" +
        "    }" +

        "    try { el.focus(); el.click(); } catch (e) {" +
        "      return JSON.stringify({ action: 'tap', rx: cx / vw, ry: cy / vh, tag: el.tagName });" +
        "    }" +
        "    return JSON.stringify({ action: 'clicked', tag: el.tagName });" +
        "  }" +

        "  window.__rcTvNav = {" +
        "    move: findNext," +
        "    activate: activate," +
        "    isPlayerFullscreen: function() { return applyAutoFullscreenIfPlayer(); }," +
        "    togglePlayPause: togglePlayPause," +
        "    forceCompatPlayer: function() { return triggerCompatFallback('manual'); }," +
        "    stopWebPlayer: stopWebPlayer," +
        "    onCompatAttemptFailed: onCompatAttemptFailed," +
        "    clearFocus: clearFocus," +
        "    focusFirst: focusInitial," +
        "    focusIfNone: function() {" +
        "      if (!playerFullscreenActive && (!currentEl || !currentEl.isConnected)) {" +
        "        return focusInitial();" +
        "      }" +
        "      return false;" +
        "    }," +
        "    cleanup: cleanupDom," +
        "    closeOverlay: closeOpenOverlays," +
        "    switchChannel: switchTvChannel," +
        "    syncChannels: syncTvChannelsToNative," +
        "    isTvChannelsPage: isTvChannelsListPage," +
        "    scrollPage: function(factor) {" +
        "      if (playerFullscreenActive) return;" +
        "      var baseY = (nativeTargetY !== null && (Date.now() - nativeTargetTs) < 600) ? nativeTargetY : ((pendingScrollY !== null && pendingScrollContainer === null) ? pendingScrollY : ((scrollInFlight && scrollActiveTarget !== null) ? scrollActiveTarget : getDocScrollTop()));" +
        "      animateCameraTo(null, baseY + Math.round(getViewportHeight() * factor));" +
        "    }" +
        "  };" +
        "  if (isTvChannelsListPage()) {" +
        "    if (syncTvChannelsToNative() < 2) {" +
        "      setTimeout(syncTvChannelsToNative, 350);" +
        "      setTimeout(syncTvChannelsToNative, 900);" +
        "    }" +
        "  }" +
        "})();";
}
