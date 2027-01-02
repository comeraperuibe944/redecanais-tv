using System;
using System.Collections.Concurrent;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using Tizen.Applications;
using Tizen.NUI;
using Tizen.NUI.BaseComponents;

namespace RedeCanaisTV
{
    public sealed class RedeCanaisApp : NUIApplication
    {
        private const string TvUserAgent = "Mozilla/5.0 (SMART-TV; LINUX; Tizen 6.5) AppleWebKit/537.36 (KHTML, like Gecko) 85.0.4183.93/6.5 TV Safari/537.36";

        private static readonly Color BgColor = new Color(0.055f, 0.047f, 0.129f, 1f);
        private static readonly Color TransparentBg = new Color(0f, 0f, 0f, 0f);

        private readonly ConcurrentQueue<Action> _uiQueue = new ConcurrentQueue<Action>();

        private Window _window;
        private View _bootOverlay;
        private TextLabel _bootTitle;
        private TextLabel _bootStatus;
        private Tizen.NUI.Timer _uiPumpTimer;
        private Tizen.NUI.Timer _bootTimer;
        private Tizen.NUI.Timer _curtainSafetyTimer;
        private Tizen.NUI.Timer _navDelayTimer;
        private Tizen.NUI.Timer _playerStartTimer;

        private WebView _webView;
        // Pin native callback delegate so GC never frees the native function pointer
        private WebView.JavaScriptMessageHandler _pinnedJsHandler;
        private OtaManager _ota;
        private NativePlayerOverlay _nativePlayer;

        private string _dataDir = "";
        private bool _triedFallbackOrigin;
        private bool _bootFailed;
        private string _lastInjectedUrl = "";
        private string _currentUrl = "";
        private string _lastSeriesListUrl = "";
        private int _launchSeq;

        protected override void OnCreate()
        {
            base.OnCreate();

            _window = GetDefaultWindow();
            _window.BackgroundColor = BgColor;
            _window.KeyEvent += OnWindowKeyEvent;
            _window.Resized += OnWindowResized;

            BuildBootOverlay();

            // Drain background callbacks safely on the NUI main loop (SynchronizationContext.Current is null in NUI!)
            _uiPumpTimer = new Tizen.NUI.Timer(33);
            _uiPumpTimer.Tick += OnUiPumpTick;
            _uiPumpTimer.Start();

            // Defer WebView creation off OnCreate so Tizen dismisses the TV splash screen immediately (<50ms)
            _bootTimer = new Tizen.NUI.Timer(120);
            _bootTimer.Tick += OnBootTimerTick;
            _bootTimer.Start();
        }

        private void BuildBootOverlay()
        {
            var sz = _window.Size;
            int w = (sz != null && sz.Width > 0) ? sz.Width : 1920;
            int h = (sz != null && sz.Height > 0) ? sz.Height : 1080;

            _bootOverlay = new View
            {
                Size2D = new Size2D(w, h),
                Position2D = new Position2D(0, 0),
                BackgroundColor = BgColor
            };

            _bootTitle = new TextLabel
            {
                Text = "RedeCanais TV",
                PointSize = 48f,
                TextColor = Color.White,
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
                Position2D = new Position2D(80, (h / 2) - 105),
                Size2D = new Size2D(w - 160, 88)
            };

            _bootStatus = new TextLabel
            {
                Text = "Carregando catálogo...",
                PointSize = 26f,
                MultiLine = true,
                TextColor = new Color(0.72f, 0.69f, 0.90f, 1f),
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Top,
                Position2D = new Position2D(120, (h / 2) + 8),
                Size2D = new Size2D(w - 240, 280)
            };

            _bootOverlay.Add(_bootTitle);
            _bootOverlay.Add(_bootStatus);
            _window.Add(_bootOverlay);
        }

        private void ShowBootCurtain(string text, int safetyMs = 10000)
        {
            try
            {
                if (_bootStatus != null && text != null) _bootStatus.Text = text;
                if (_bootOverlay != null)
                {
                    _bootOverlay.Show();
                    _bootOverlay.RaiseToTop();
                }
            }
            catch { }

            try { _curtainSafetyTimer?.Stop(); _curtainSafetyTimer?.Dispose(); } catch { }
            _curtainSafetyTimer = null;
            if (safetyMs > 0)
            {
                _curtainSafetyTimer = new Tizen.NUI.Timer((uint)safetyMs);
                _curtainSafetyTimer.Tick += (s, e) =>
                {
                    HideBootOverlay();
                    return false;
                };
                _curtainSafetyTimer.Start();
            }
        }

        private void SetBootStatus(string text)
        {
            try
            {
                if (_bootStatus != null) _bootStatus.Text = text ?? "";
            }
            catch { }
        }

        private void HideBootOverlay()
        {
            try { _curtainSafetyTimer?.Stop(); _curtainSafetyTimer?.Dispose(); } catch { }
            _curtainSafetyTimer = null;
            try { _bootOverlay?.Hide(); } catch { }
        }

        private void PostUi(Action action)
        {
            if (action != null) _uiQueue.Enqueue(action);
        }

        private bool OnUiPumpTick(object sender, Tizen.NUI.Timer.TickEventArgs e)
        {
            for (int i = 0; i < 24 && _uiQueue.TryDequeue(out var action); i++)
            {
                try { action(); } catch { }
            }
            return true;
        }

        private bool OnBootTimerTick(object sender, Tizen.NUI.Timer.TickEventArgs e)
        {
            try { _bootTimer?.Stop(); _bootTimer?.Dispose(); } catch { }
            _bootTimer = null;

            StartAppSafe();
            return false;
        }

        private void StartAppSafe()
        {
            string step = "init";
            try
            {
                step = "dirs";
                string resDir = "";
                try
                {
                    resDir = Application.Current.DirectoryInfo.Resource;
                    _dataDir = Application.Current.DirectoryInfo.Data;
                }
                catch { }

                step = "ota";
                ShowBootCurtain("Carregando catálogo...", 14000);
                _ota = new OtaManager(resDir, _dataDir);

                step = "webview-new";
                var sz = _window.Size;
                int w = (sz != null && sz.Width > 0) ? sz.Width : 1920;
                int h = (sz != null && sz.Height > 0) ? sz.Height : 1080;

                _webView = new WebView();
                _webView.Size2D = new Size2D(w, h);
                _webView.Position2D = new Position2D(0, 0);
                _webView.Focusable = true;

                step = "webview-add";
                _window.Add(_webView);
                _bootOverlay?.RaiseToTop();

                step = "webview-settings";
                try { _webView.UserAgent = TvUserAgent; } catch { }
                try { _webView.EnableJavaScript = true; } catch { }
                try { _webView.LoadImagesAutomatically = true; } catch { }
                try { _webView.MouseEventsEnabled = true; } catch { }
                try { _webView.KeyEventsEnabled = false; } catch { }

                try
                {
                    if (_webView.Settings != null)
                    {
                        _webView.Settings.JavaScriptEnabled = true;
                        _webView.Settings.MixedContentsAllowed = true;
                        _webView.Settings.AutomaticImageLoadingAllowed = true;
                        _webView.Settings.ImePanelEnabled = true;
                        _webView.Settings.ScriptsOpenWindowsAllowed = false;
                    }
                }
                catch { }

                try
                {
                    if (_webView.Context != null)
                    {
                        _webView.Context.CacheModel = WebContext.CacheModelType.DocumentViewer;
                    }
                }
                catch { }

                try
                {
                    if (_webView.CookieManager != null && !string.IsNullOrEmpty(_dataDir))
                    {
                        _webView.CookieManager.CookieAcceptPolicy = WebCookieManager.CookieAcceptPolicyType.Always;
                        _webView.CookieManager.SetPersistentStorage(
                            System.IO.Path.Combine(_dataDir, "cookies.db"),
                            WebCookieManager.CookiePersistentStorageType.SqlLite);
                    }
                }
                catch { }

                step = "webview-events";
                _pinnedJsHandler = OnJsMessage;
                try { _webView.AddJavaScriptMessageHandler("rcNative", _pinnedJsHandler); } catch { }
                _webView.PageLoadStarted += OnPageLoadStarted;
                _webView.PageLoadFinished += OnPageLoadFinished;
                _webView.PageLoadError += OnPageLoadError;

                step = "webview-load";
                _currentUrl = _ota.StartUrl;
                _webView.LoadUrl(_ota.StartUrl);

                // Background OTA check (never blocks boot)
                Task.Run(async () =>
                {
                    try { await _ota.CheckAndUpdateOtaAsync(); } catch { }
                });
            }
            catch (Exception ex)
            {
                ShowBootCurtain("Erro na etapa [" + step + "]:\n" + ex.GetType().Name + ": " + ex.Message + "\n\nPressione Voltar para sair.", 0);
            }
        }

        private void OnWindowResized(object sender, Window.ResizedEventArgs e)
        {
            try
            {
                var sz = _window?.Size;
                if (sz == null || sz.Width <= 0 || sz.Height <= 0) return;
                if (_webView != null) _webView.Size2D = sz;
                if (_bootOverlay != null) _bootOverlay.Size2D = sz;
            }
            catch { }
        }

        private void EnsureNativePlayer()
        {
            if (_nativePlayer != null) return;
            _nativePlayer = new NativePlayerOverlay(
                _window,
                PostUi,
                (pageUrl, title, posMs, durMs) =>
                {
                    if (_webView == null || string.IsNullOrEmpty(pageUrl)) return;
                    var js = "try{if(window.AndroidCompat&&window.AndroidCompat.reportWebVideoProgress){" +
                             "window.AndroidCompat.reportWebVideoProgress('" + BridgeShim.JsEscape(pageUrl) + "','" +
                             BridgeShim.JsEscape(title) + "',''," + posMs + "," + durMs + ");}}catch(e){}";
                    SafeEval(js);
                },
                completed =>
                {
                    try { _window.BackgroundColor = BgColor; } catch { }
                    try { _webView?.Show(); } catch { }
                    if (completed)
                    {
                        SafeEval("try{if(window.__rcTpkNextEp&&window.__rcTpkNextEp.url){location.href=window.__rcTpkNextEp.url;}}catch(e){}");
                    }
                    else
                    {
                        NavigateAfterWatchClosed();
                    }
                });
        }

        private static bool IsHomeUrl(string url)
        {
            if (string.IsNullOrEmpty(url)) return true;
            try
            {
                var uri = new Uri(url);
                var p = (uri.AbsolutePath ?? "/").TrimEnd('/').ToLowerInvariant();
                return p == "" || p == "/index.html" || p == "/index.php";
            }
            catch
            {
                return false;
            }
        }

        private static bool IsSeriesListUrl(string url)
        {
            return !string.IsNullOrEmpty(url) &&
                   url.IndexOf("lista-de-episodios", StringComparison.OrdinalIgnoreCase) >= 0;
        }

        private static bool IsSeriesEpisodeUrl(string url)
        {
            if (string.IsNullOrEmpty(url)) return false;
            return Regex.IsMatch(url, "episodio|epis%c3%b3dio|temporada|capitulo|cap-?\\d|ep-?\\d|s\\d+e\\d+|\\d+x\\d+", RegexOptions.IgnoreCase);
        }

        private void FreeWebViewMemory()
        {
            try { _webView?.ClearAllTilesResources(); } catch { }
            try { _webView?.Context?.FreeUnusedMemory(); } catch { }
        }

        private void CancelPendingPlayerLaunch()
        {
            _launchSeq++;
            try { _playerStartTimer?.Stop(); _playerStartTimer?.Dispose(); } catch { }
            _playerStartTimer = null;
            try { _nativePlayer?.CancelSilent(); } catch { }
        }

        private void OnPageLoadStarted(object sender, WebViewPageLoadEventArgs e)
        {
            CancelPendingPlayerLaunch();
            FreeWebViewMemory();
            _lastInjectedUrl = "";
            var u = e?.PageUrl ?? "";
            if (!string.IsNullOrEmpty(u) && u != "about:blank")
            {
                _currentUrl = u;
                if (IsSeriesListUrl(u)) _lastSeriesListUrl = u;
            }

            if (IsHomeUrl(u)) ShowBootCurtain("Carregando catálogo...", 14000);
            else if (IsSeriesListUrl(u)) ShowBootCurtain("Carregando episódios...", 10000);
            else ShowBootCurtain("Carregando vídeo...", 10000);
        }

        private void OnPageLoadFinished(object sender, WebViewPageLoadEventArgs e)
        {
            var url = e?.PageUrl ?? _webView?.Url ?? "";
            if (string.IsNullOrEmpty(url) || url == "about:blank") return;
            _bootFailed = false;
            _currentUrl = url;
            if (IsSeriesListUrl(url)) _lastSeriesListUrl = url;

            if (url != _lastInjectedUrl)
            {
                _lastInjectedUrl = url;
                InjectOverlayScripts();
            }

            // NEVER hide curtain on Home inside OnPageLoadFinished — wait for homeReady so raw RedeCanais never flashes!
            if (IsHomeUrl(url))
            {
                ShowBootCurtain("Montando tela inicial...", 9000);
            }
            else if (IsSeriesListUrl(url))
            {
                ScheduleCurtainHide(320);
            }
            else
            {
                ScheduleCurtainHide(600);
            }
        }

        private void ScheduleCurtainHide(int delayMs)
        {
            try { _curtainSafetyTimer?.Stop(); _curtainSafetyTimer?.Dispose(); } catch { }
            _curtainSafetyTimer = new Tizen.NUI.Timer((uint)Math.Max(100, delayMs));
            _curtainSafetyTimer.Tick += (s, e) =>
            {
                HideBootOverlay();
                return false;
            };
            _curtainSafetyTimer.Start();
        }

        private void OnPageLoadError(object sender, WebViewPageLoadErrorEventArgs e)
        {
            if (!_triedFallbackOrigin && _ota != null && !string.IsNullOrEmpty(_ota.FallbackUrl))
            {
                _triedFallbackOrigin = true;
                ShowBootCurtain("Tentando espelho reserva...", 14000);
                try { _webView?.LoadUrl(_ota.FallbackUrl); } catch { }
                return;
            }
            _bootFailed = true;
            string desc = "";
            try { desc = e?.PageLoadError?.Description ?? ""; } catch { }
            ShowBootCurtain("Falha ao carregar RedeCanais (" + desc + ").\nPressione OK para tentar novamente ou Voltar para sair.", 0);
        }

        private void InjectOverlayScripts()
        {
            if (_webView == null || _ota == null) return;

            var css = _ota.ReadAsset("style.css");
            var navJs = _ota.ReadAsset("nav.js");

            if (!string.IsNullOrEmpty(css))
            {
                SafeEval(BridgeShim.BuildInjectCssJs(css));
            }

            SafeEval("window.__rcTpkNativeVersion=104;");
            var otaBridgeJs = _ota.ReadBridgeJs();
            if (!string.IsNullOrEmpty(otaBridgeJs) &&
                otaBridgeJs.IndexOf("__rcTpkHandleKey", StringComparison.Ordinal) >= 0)
            {
                SafeEval(otaBridgeJs);
            }
            else
            {
                SafeEval(BridgeShim.BuildBridgeJs(_ota.WebVersion, _ota.TvChannelUrlPatterns, BridgeShim.BuildTpkThemeCss()));
            }

            if (!string.IsNullOrEmpty(navJs))
            {
                SafeEval(navJs);
            }
        }

        private void OnJsMessage(string message)
        {
            if (string.IsNullOrWhiteSpace(message)) return;
            string type = ExtractJsonString(message, "type");

            if (type == "homeReady")
            {
                PostUi(() => ScheduleCurtainHide(120));
            }
            else if (type == "freeMemory")
            {
                PostUi(FreeWebViewMemory);
            }
            else if (type == "scrollBy")
            {
                string dyStr = ExtractJsonString(message, "dy");
                if (int.TryParse(dyStr, out int dy) && dy != 0)
                {
                    PostUi(() =>
                    {
                        try { _webView?.ScrollBy(0, dy); } catch { }
                    });
                }
            }
            else if (type == "fetchCatalog")
            {
                string rowId = ExtractJsonString(message, "rowId");
                string primary = ExtractJsonString(message, "primary");
                string fallback = ExtractJsonString(message, "fallback");

                Task.Run(async () =>
                {
                    string jsonArr = await _ota.FetchCatalogAsync(rowId, primary, fallback);
                    PostUi(() =>
                    {
                        var js = "try{if(window.__rcTvNav&&window.__rcTvNav.onCatalogData){" +
                                 "window.__rcTvNav.onCatalogData('" + BridgeShim.JsEscape(rowId) + "','" +
                                 BridgeShim.JsEscape(jsonArr) + "');}}catch(e){}";
                        SafeEval(js);
                    });
                });
            }
            else if (type == "clearCatalogCache")
            {
                _ota?.ClearCatalogCache();
            }
            else if (type == "mediaTransition")
            {
                PostUi(() =>
                {
                    FreeWebViewMemory();
                    ShowBootCurtain("Abrindo título...", 10000);
                });
            }
            else if (type == "launchPlayer")
            {
                string vSrc = ExtractJsonString(message, "vSrc");
                string antigo = ExtractJsonString(message, "antigo");
                string iframeSrc = ExtractJsonString(message, "iframeSrc");
                string pageUrl = ExtractJsonString(message, "pageUrl");
                string title = ExtractJsonString(message, "title");

                PostUi(() =>
                {
                    int seq = ++_launchSeq;
                    Task.Run(async () =>
                    {
                        string directUrl = await _ota.ResolveDirectMediaFromAntigoAsync(vSrc, antigo, iframeSrc, pageUrl);
                        PostUi(() => StartResolvedPlayerOnUi(seq, directUrl, pageUrl, title));
                    });
                });
            }
            else if (type == "navigateSafe")
            {
                string target = ExtractJsonString(message, "url");
                PostUi(() => NavigateBackSafely(target));
            }
            else if (type == "goBack")
            {
                PostUi(() => NavigateBackSafely(""));
            }
        }

        private void ActivateWebViewFullscreenOnUi()
        {
            try { _window.BackgroundColor = BgColor; } catch { }
            try { _webView?.Show(); } catch { }
            HideBootOverlay();
            SafeEval(
                "try{" +
                "if(window.__rcTvNav&&window.__rcTvNav.onCompatAttemptFailed){window.__rcTvNav.onCompatAttemptFailed('webview_fs');}" +
                "if(window.__rcTpkActivateWebViewFullscreen){window.__rcTpkActivateWebViewFullscreen();}" +
                "}catch(e){}");
        }

        private void StartResolvedPlayerOnUi(int seq, string directUrl, string pageUrl, string title)
        {
            if (seq != _launchSeq) return;

            if (string.IsNullOrEmpty(directUrl))
            {
                ActivateWebViewFullscreenOnUi();
                return;
            }

            // First unload WebView <video> so Chromium releases the TV's single HW decoder before Tizen.Multimedia.Player opens it
            SafeEval("try{if(window.__rcTvNav&&window.__rcTvNav.stopWebPlayer){window.__rcTvNav.stopWebPlayer();}}catch(e){}");
            FreeWebViewMemory();

            try { _playerStartTimer?.Stop(); _playerStartTimer?.Dispose(); } catch { }
            _playerStartTimer = new Tizen.NUI.Timer(180);
            _playerStartTimer.Tick += (s, e) =>
            {
                if (seq != _launchSeq) return false;
                try
                {
                    HideBootOverlay();
                    EnsureNativePlayer();
                    _window.BackgroundColor = TransparentBg;
                    _webView?.Hide();
                    _nativePlayer.Start(directUrl, pageUrl, title, 0, started =>
                    {
                        if (seq != _launchSeq) return;
                        if (!started)
                        {
                            ActivateWebViewFullscreenOnUi();
                        }
                    });
                }
                catch
                {
                    ActivateWebViewFullscreenOnUi();
                }
                return false;
            };
            _playerStartTimer.Start();
        }

        private void NavigateAfterWatchClosed()
        {
            NavigateBackSafely("");
        }

        private void NavigateBackSafely(string explicitTarget)
        {
            CancelPendingPlayerLaunch();
            FreeWebViewMemory();
            string target = explicitTarget;
            if (string.IsNullOrEmpty(target))
            {
                if (IsHomeUrl(_currentUrl))
                {
                    Exit();
                    return;
                }
                if (IsSeriesListUrl(_currentUrl))
                {
                    target = _ota != null ? _ota.StartUrl : "https://www.redecanais.am";
                }
                else if (IsSeriesEpisodeUrl(_currentUrl) && !string.IsNullOrEmpty(_lastSeriesListUrl))
                {
                    target = _lastSeriesListUrl;
                }
                else
                {
                    target = _ota != null ? _ota.StartUrl : "https://www.redecanais.am";
                }
            }

            ShowBootCurtain(IsHomeUrl(target) ? "Voltando ao início..." : "Voltando aos episódios...", 10000);
            try { _window.BackgroundColor = BgColor; } catch { }
            try { _webView?.Show(); } catch { }

            // Delay LoadUrl slightly after JS stops/unloads <video> & iframe to prevent Tizen WebView black-screen crash
            try { _navDelayTimer?.Stop(); _navDelayTimer?.Dispose(); } catch { }
            _navDelayTimer = new Tizen.NUI.Timer(180);
            _navDelayTimer.Tick += (s, e) =>
            {
                try
                {
                    _currentUrl = target;
                    _webView?.LoadUrl(target);
                }
                catch { }
                return false;
            };
            _navDelayTimer.Start();
        }

        private void OnWindowKeyEvent(object sender, Window.KeyEventArgs e)
        {
            if (e?.Key == null || e.Key.State != Key.StateType.Down) return;

            var name = e.Key.KeyPressedName ?? "";
            if (_nativePlayer != null && _nativePlayer.IsVisible)
            {
                _nativePlayer.HandleKey(name);
                return;
            }

            if (_webView == null)
            {
                if (name == "XF86Back" || name == "BackSpace" || name == "Escape") Exit();
                return;
            }

            if (_bootFailed)
            {
                if (name == "Return" || name == "Enter" || name == "KP_Enter" || name == "Select")
                {
                    _bootFailed = false;
                    _triedFallbackOrigin = false;
                    ShowBootCurtain("Reconectando...", 14000);
                    try { _webView.LoadUrl(_ota.StartUrl); } catch { }
                    return;
                }
                if (name == "XF86Back" || name == "BackSpace" || name == "Escape")
                {
                    Exit();
                    return;
                }
            }

            string mapped = MapRemoteKey(name);
            if (!string.IsNullOrEmpty(mapped))
            {
                SafeEval("try{if(window.__rcTpkHandleKey){window.__rcTpkHandleKey('" + mapped + "');}}catch(e){}");
            }
        }

        private static string MapRemoteKey(string name)
        {
            switch (name)
            {
                case "Up": return "up";
                case "Down": return "down";
                case "Left": return "left";
                case "Right": return "right";
                case "Return":
                case "Enter":
                case "KP_Enter":
                case "Select":
                    return "enter";
                case "XF86Back":
                case "BackSpace":
                case "Escape":
                    return "back";
                case "XF86Play":
                case "XF86Pause":
                case "XF86PlayPause":
                    return "playpause";
                case "XF86Rewind":
                    return "rewind";
                case "XF86FastForward":
                    return "fastforward";
                default:
                    return "";
            }
        }

        private void SafeEval(string script)
        {
            if (_webView == null || string.IsNullOrEmpty(script)) return;
            try
            {
                _webView.EvaluateJavaScript(script);
            }
            catch { }
        }

        private static string ExtractJsonString(string json, string key)
        {
            if (string.IsNullOrEmpty(json) || string.IsNullOrEmpty(key)) return "";
            var m = Regex.Match(json, "\"" + Regex.Escape(key) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
            if (!m.Success) return "";
            return Regex.Unescape(m.Groups[1].Value);
        }

        protected override void OnTerminate()
        {
            try { _bootTimer?.Stop(); _bootTimer?.Dispose(); } catch { }
            try { _uiPumpTimer?.Stop(); _uiPumpTimer?.Dispose(); } catch { }
            try { _curtainSafetyTimer?.Stop(); _curtainSafetyTimer?.Dispose(); } catch { }
            try { _navDelayTimer?.Stop(); _navDelayTimer?.Dispose(); } catch { }
            try { _playerStartTimer?.Stop(); _playerStartTimer?.Dispose(); } catch { }
            try { _nativePlayer?.CancelSilent(); } catch { }
            base.OnTerminate();
        }

        public static void Main(string[] args)
        {
            using (var app = new RedeCanaisApp())
            {
                app.Run(args);
            }
        }
    }
}
