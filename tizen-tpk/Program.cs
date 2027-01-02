using System;
using System.IO;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using Tizen.Applications;
using Tizen.NUI;
using Tizen.NUI.BaseComponents;

namespace RedeCanaisTV
{
    public sealed class RedeCanaisApp : NUIApplication
    {
        private const string TvUserAgent = "Mozilla/5.0 (SMART-TV; LINUX; Tizen 6.5) AppleWebKit/537.36 (KHTML, like Gecko) 85.0.4183.93/6.5 TV Safari/537.36";

        private Window _window;
        private WebView _webView;
        private OtaManager _ota;
        private NativePlayerOverlay _nativePlayer;
        private SynchronizationContext _uiCtx;

        private bool _triedFallbackOrigin;
        private string _lastInjectedUrl = "";

        protected override void OnCreate()
        {
            base.OnCreate();

            _uiCtx = SynchronizationContext.Current ?? new SynchronizationContext();
            _window = GetDefaultWindow();
            _window.BackgroundColor = new Color(0.055f, 0.047f, 0.129f, 1f);
            _window.KeyEvent += OnWindowKeyEvent;

            string resDir = "";
            string dataDir = "";
            try
            {
                resDir = Application.Current.DirectoryInfo.Resource;
                dataDir = Application.Current.DirectoryInfo.Data;
            }
            catch { }

            _ota = new OtaManager(resDir, dataDir);

            InitWebView(dataDir);
            InitNativePlayer();

            _webView.LoadUrl(_ota.StartUrl);

            // Background OTA update check from GitHub main (applied on next page load / relaunch)
            Task.Run(async () =>
            {
                await _ota.CheckAndUpdateOtaAsync();
            });
        }

        private void InitWebView(string dataDir)
        {
            _webView = new WebView
            {
                WidthResizePolicy = ResizePolicyType.FillToParent,
                HeightResizePolicy = ResizePolicyType.FillToParent,
                UserAgent = TvUserAgent,
                EnableJavaScript = true,
                LoadImagesAutomatically = true,
                VideoHoleEnabled = true,
                MouseEventsEnabled = true,
                KeyEventsEnabled = false
            };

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
                if (_webView.CookieManager != null && !string.IsNullOrEmpty(dataDir))
                {
                    _webView.CookieManager.CookieAcceptPolicy = WebCookieManager.CookieAcceptPolicyType.Always;
                    _webView.CookieManager.SetPersistentStorage(
                        System.IO.Path.Combine(dataDir, "cookies.db"),
                        WebCookieManager.CookiePersistentStorageType.SqlLite);
                }
            }
            catch { }

            try
            {
                _webView.Context?.RegisterHttpRequestInterceptedCallback(OnHttpRequestIntercepted);
            }
            catch { }

            _webView.AddJavaScriptMessageHandler("rcNative", OnJsMessage);
            _webView.PageLoadStarted += OnPageLoadStarted;
            _webView.PageLoadFinished += OnPageLoadFinished;
            _webView.PageLoadError += OnPageLoadError;
            _webView.ResponsePolicyDecided += OnResponsePolicyDecided;

            _window.Add(_webView);
        }

        private void InitNativePlayer()
        {
            _nativePlayer = new NativePlayerOverlay(
                _window,
                _uiCtx,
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
                    _webView?.Show();
                    if (completed)
                    {
                        SafeEval("try{if(window.__rcTpkNextEp&&window.__rcTpkNextEp.url){location.href=window.__rcTpkNextEp.url;}}catch(e){}");
                    }
                    else
                    {
                        SafeEval("try{if(window.__rcTvNav&&window.__rcTvNav.refreshContinueWatching){window.__rcTvNav.refreshContinueWatching();}}catch(e){}");
                    }
                });
        }

        private void OnHttpRequestIntercepted(WebHttpRequestInterceptor interceptor)
        {
            if (interceptor == null) return;
            try
            {
                var url = interceptor.Url;
                if (_ota != null && _ota.IsBlockedUrl(url))
                {
                    interceptor.SetResponseStatus(204, "No Content");
                    interceptor.SetResponse("", "");
                    return;
                }
                interceptor.Ignore();
            }
            catch { }
        }

        private void OnResponsePolicyDecided(object sender, WebViewResponsePolicyDecidedEventArgs e)
        {
            try
            {
                var dm = e?.ResponsePolicyDecisionMaker;
                if (dm == null) return;
                if (_ota != null && _ota.IsBlockedUrl(dm.Url))
                {
                    dm.Ignore();
                    return;
                }
                dm.Use();
            }
            catch { }
        }

        private void OnPageLoadStarted(object sender, WebViewPageLoadEventArgs e)
        {
            _lastInjectedUrl = "";
        }

        private void OnPageLoadFinished(object sender, WebViewPageLoadEventArgs e)
        {
            var url = e?.PageUrl ?? _webView?.Url ?? "";
            if (string.IsNullOrEmpty(url) || url == "about:blank") return;
            if (url == _lastInjectedUrl) return;
            _lastInjectedUrl = url;

            InjectOverlayScripts();
        }

        private void OnPageLoadError(object sender, WebViewPageLoadErrorEventArgs e)
        {
            if (!_triedFallbackOrigin && !string.IsNullOrEmpty(_ota.FallbackUrl))
            {
                _triedFallbackOrigin = true;
                _webView?.LoadUrl(_ota.FallbackUrl);
            }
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

            SafeEval(BridgeShim.BuildBridgeJs(_ota.WebVersion, _ota.TvChannelUrlPatterns));

            if (!string.IsNullOrEmpty(navJs))
            {
                SafeEval(navJs);
            }
        }

        private void OnJsMessage(string message)
        {
            if (string.IsNullOrWhiteSpace(message)) return;
            string type = ExtractJsonString(message, "type");

            if (type == "fetchCatalog")
            {
                string rowId = ExtractJsonString(message, "rowId");
                string primary = ExtractJsonString(message, "primary");
                string fallback = ExtractJsonString(message, "fallback");

                Task.Run(async () =>
                {
                    string jsonArr = await _ota.FetchCatalogAsync(rowId, primary, fallback);
                    _uiCtx.Post(_ =>
                    {
                        var js = "try{if(window.__rcTvNav&&window.__rcTvNav.onCatalogData){" +
                                 "window.__rcTvNav.onCatalogData('" + BridgeShim.JsEscape(rowId) + "','" +
                                 BridgeShim.JsEscape(jsonArr) + "');}}catch(e){}";
                        SafeEval(js);
                    }, null);
                });
            }
            else if (type == "clearCatalogCache")
            {
                _ota.ClearCatalogCache();
            }
            else if (type == "launchPlayer")
            {
                string vSrc = ExtractJsonString(message, "vSrc");
                string antigo = ExtractJsonString(message, "antigo");
                string pageUrl = ExtractJsonString(message, "pageUrl");
                string title = ExtractJsonString(message, "title");

                Task.Run(async () =>
                {
                    // Movies expose direct MP4 in data-antigo -> play in hardware Tizen.Multimedia.Player!
                    // Series use /x/v/ (same-origin) -> activate automatic WebView fullscreen (rc-jc) directly!
                    string directUrl = await _ota.ResolveDirectMediaFromAntigoAsync(vSrc, antigo, pageUrl);
                    _uiCtx.Post(async _ =>
                    {
                        if (!string.IsNullOrEmpty(directUrl))
                        {
                            _webView?.Hide();
                            bool started = await _nativePlayer.StartAsync(directUrl, pageUrl, title, 0);
                            if (started) return;
                            _webView?.Show();
                        }

                        // Fallback to same-origin WebView player with automatic fullscreen (Series /x/v/ & Live TV)
                        SafeEval(
                            "try{" +
                            "if(window.__rcTvNav&&window.__rcTvNav.onCompatAttemptFailed){window.__rcTvNav.onCompatAttemptFailed('webview_fs');}" +
                            "if(window.__rcTpkActivateWebViewFullscreen){window.__rcTpkActivateWebViewFullscreen();}" +
                            "}catch(e){}");
                    }, null);
                });
            }
            else if (type == "goBack")
            {
                _uiCtx.Post(_ => HandleBackNavigation(), null);
            }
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

        private void HandleBackNavigation()
        {
            try
            {
                if (_webView != null && _webView.CanGoBack())
                {
                    _webView.GoBack();
                    return;
                }
            }
            catch { }
            Exit();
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
            try { _nativePlayer?.Close(false); } catch { }
            base.OnTerminate();
        }

        public static void Main(string[] args)
        {
            var app = new RedeCanaisApp();
            app.Run(args);
        }
    }
}
