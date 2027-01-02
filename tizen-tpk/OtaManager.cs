using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Net.Http;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace RedeCanaisTV
{
    public sealed class OtaManager
    {
        private const string OtaBaseUrl = "https://raw.githubusercontent.com/comeraperuibe944/redecanais-tv/main/ota/";
        private const string TpkOtaBaseUrl = "https://raw.githubusercontent.com/comeraperuibe944/redecanais-tv/main/tizen-tpk-ota/";
        private const string DefaultUserAgent = "Mozilla/5.0 (SMART-TV; LINUX; Tizen 6.5) AppleWebKit/537.36 (KHTML, like Gecko) 85.0.4183.93/6.5 TV Safari/537.36";

        private readonly string _resDir;
        private readonly string _otaDir;
        private readonly HttpClient _http;
        private readonly ConcurrentDictionary<string, string> _catalogCache = new ConcurrentDictionary<string, string>();

        public string StartUrl { get; private set; } = "https://www.redecanais.am";
        public string FallbackUrl { get; private set; } = "https://radar-do-litoral.pages.dev";
        public int WebVersion { get; private set; } = 41;
        public int TpkBridgeVersion { get; private set; } = 0;
        public List<string> BlockedUrlPatterns { get; private set; } = new List<string>();
        public List<string> TvChannelUrlPatterns { get; private set; } = new List<string>
        {
            "/canais-de-tv", "/tv-ao-vivo", "-ao-vivo", "ao-vivo_", "/canais/"
        };

        public OtaManager(string resDir, string dataDir)
        {
            _resDir = resDir ?? "";
            _otaDir = Path.Combine(dataDir ?? "/tmp", "ota_cache");
            try { Directory.CreateDirectory(_otaDir); } catch { }

            var handler = new HttpClientHandler
            {
                AllowAutoRedirect = true,
                AutomaticDecompression = System.Net.DecompressionMethods.GZip | System.Net.DecompressionMethods.Deflate
            };
            _http = new HttpClient(handler)
            {
                Timeout = TimeSpan.FromSeconds(10)
            };
            _http.DefaultRequestHeaders.TryAddWithoutValidation("User-Agent", DefaultUserAgent);

            LoadConfig();
        }

        public string ReadAsset(string fileName)
        {
            try
            {
                var cached = Path.Combine(_otaDir, fileName);
                if (File.Exists(cached))
                {
                    var txt = File.ReadAllText(cached);
                    if (!string.IsNullOrEmpty(txt)) return txt;
                }
            }
            catch { }

            try
            {
                var bundled = Path.Combine(_resDir, fileName);
                if (File.Exists(bundled))
                {
                    return File.ReadAllText(bundled);
                }
            }
            catch { }

            return "";
        }

        private void LoadConfig()
        {
            var raw = ReadAsset("config.json");
            if (string.IsNullOrEmpty(raw)) return;

            try
            {
                var vm = Regex.Match(raw, "\"webVersion\"\\s*:\\s*(\\d+)");
                if (vm.Success && int.TryParse(vm.Groups[1].Value, out var v) && v > 0)
                {
                    WebVersion = v;
                }

                var sm = Regex.Match(raw, "\"startUrl\"\\s*:\\s*\"([^\"]+)\"");
                if (sm.Success && sm.Groups[1].Value.StartsWith("http", StringComparison.OrdinalIgnoreCase))
                {
                    StartUrl = sm.Groups[1].Value;
                }

                BlockedUrlPatterns = ExtractStringArray(raw, "blockedUrlPatterns");
                var tvPats = ExtractStringArray(raw, "tvChannelUrlPatterns");
                if (tvPats.Count > 0) TvChannelUrlPatterns = tvPats;
            }
            catch { }
        }

        private static List<string> ExtractStringArray(string json, string key)
        {
            var list = new List<string>();
            var m = Regex.Match(json, "\"" + Regex.Escape(key) + "\"\\s*:\\s*\\[([\\s\\S]*?)\\]");
            if (!m.Success) return list;
            foreach (Match item in Regex.Matches(m.Groups[1].Value, "\"([^\"]+)\""))
            {
                var val = item.Groups[1].Value.Trim().ToLowerInvariant();
                if (!string.IsNullOrEmpty(val)) list.Add(val);
            }
            return list;
        }

        public bool IsBlockedUrl(string url)
        {
            if (string.IsNullOrEmpty(url)) return false;
            var low = url.ToLowerInvariant();
            for (int i = 0; i < BlockedUrlPatterns.Count; i++)
            {
                if (low.IndexOf(BlockedUrlPatterns[i], StringComparison.Ordinal) >= 0)
                {
                    return true;
                }
            }
            return false;
        }

        public string ReadBridgeJs()
        {
            return ReadAsset("tpk_bridge.js");
        }

        private void LoadTpkBridgeMeta()
        {
            try
            {
                var verPath = Path.Combine(_otaDir, "tpk_bridge.ver");
                if (File.Exists(verPath) && int.TryParse(File.ReadAllText(verPath).Trim(), out var bv) && bv > 0)
                {
                    TpkBridgeVersion = bv;
                }
            }
            catch { }
        }

        public async Task<bool> CheckAndUpdateOtaAsync()
        {
            bool updated = false;

            // 1. Check shared Android OTA catalog/nav/style assets (ota/)
            try
            {
                var mfRaw = await _http.GetStringAsync(OtaBaseUrl + "manifest.json?t=" + DateTimeOffset.UtcNow.ToUnixTimeSeconds());
                if (!string.IsNullOrEmpty(mfRaw))
                {
                    var vm = Regex.Match(mfRaw, "\"webVersion\"\\s*:\\s*(\\d+)");
                    if (vm.Success && int.TryParse(vm.Groups[1].Value, out var remoteVer) && remoteVer > WebVersion)
                    {
                        var navJs = await _http.GetStringAsync(OtaBaseUrl + "nav.js?t=" + remoteVer);
                        if (!string.IsNullOrEmpty(navJs) && navJs.IndexOf("__rcTvNavInstalled", StringComparison.Ordinal) >= 0)
                        {
                            var styleCss = await _http.GetStringAsync(OtaBaseUrl + "style.css?t=" + remoteVer);
                            var cfgJson = await _http.GetStringAsync(OtaBaseUrl + "config.json?t=" + remoteVer);

                            File.WriteAllText(Path.Combine(_otaDir, "nav.js"), navJs);
                            if (!string.IsNullOrEmpty(styleCss))
                            {
                                File.WriteAllText(Path.Combine(_otaDir, "style.css"), styleCss);
                            }
                            if (!string.IsNullOrEmpty(cfgJson))
                            {
                                File.WriteAllText(Path.Combine(_otaDir, "config.json"), cfgJson);
                            }

                            WebVersion = remoteVer;
                            LoadConfig();
                            updated = true;
                        }
                    }
                }
            }
            catch { }

            // 2. Check dedicated TPK bridge OTA channel (tizen-tpk-ota/) — updates theme, scroll, XL scale,
            //    fullscreen loader, autoplay, and safe Back teardown without ever reinstalling the .tpk!
            try
            {
                LoadTpkBridgeMeta();
                var tpkMfRaw = await _http.GetStringAsync(TpkOtaBaseUrl + "manifest.json?t=" + DateTimeOffset.UtcNow.ToUnixTimeSeconds());
                if (!string.IsNullOrEmpty(tpkMfRaw))
                {
                    var bm = Regex.Match(tpkMfRaw, "\"bridgeVersion\"\\s*:\\s*(\\d+)");
                    if (bm.Success && int.TryParse(bm.Groups[1].Value, out var remoteBridgeVer) && remoteBridgeVer > TpkBridgeVersion)
                    {
                        var bridgeJs = await _http.GetStringAsync(TpkOtaBaseUrl + "bridge.js?t=" + remoteBridgeVer);
                        if (!string.IsNullOrEmpty(bridgeJs) &&
                            bridgeJs.IndexOf("__rcTpkHandleKey", StringComparison.Ordinal) >= 0 &&
                            bridgeJs.IndexOf("__rcTpkTeardownAndBack", StringComparison.Ordinal) >= 0)
                        {
                            File.WriteAllText(Path.Combine(_otaDir, "tpk_bridge.js"), bridgeJs);
                            File.WriteAllText(Path.Combine(_otaDir, "tpk_bridge.ver"), remoteBridgeVer.ToString());
                            TpkBridgeVersion = remoteBridgeVer;
                            updated = true;
                        }
                    }
                }
            }
            catch { }

            return updated;
        }

        public void ClearCatalogCache()
        {
            _catalogCache.Clear();
        }

        public async Task<string> FetchCatalogAsync(string rowId, string primary, string fallback)
        {
            if (!string.IsNullOrEmpty(rowId) && _catalogCache.TryGetValue(rowId, out var cached))
            {
                return cached;
            }

            var data = await TryFetchCatalogUrlAsync(primary);
            if (string.IsNullOrEmpty(data) && !string.IsNullOrEmpty(fallback))
            {
                data = await TryFetchCatalogUrlAsync(fallback);
            }

            if (string.IsNullOrEmpty(data)) return "[]";

            var metasArray = ExtractMetasJson(data);
            if (!string.IsNullOrEmpty(rowId) && metasArray.Length > 4)
            {
                _catalogCache[rowId] = metasArray;
            }
            return metasArray;
        }

        private async Task<string> TryFetchCatalogUrlAsync(string url)
        {
            if (string.IsNullOrEmpty(url)) return "";
            try
            {
                var body = await _http.GetStringAsync(url);
                if (!string.IsNullOrEmpty(body) && body.IndexOf("\"metas\"", StringComparison.Ordinal) >= 0)
                {
                    return body;
                }
            }
            catch { }
            return "";
        }

        private static string ExtractMetasJson(string raw)
        {
            try
            {
                var idx = raw.IndexOf("\"metas\"", StringComparison.Ordinal);
                if (idx < 0) return raw.TrimStart().StartsWith("[") ? raw : "[]";
                var start = raw.IndexOf('[', idx);
                if (start < 0) return "[]";
                int depth = 0;
                bool inStr = false;
                bool esc = false;
                for (int i = start; i < raw.Length; i++)
                {
                    char c = raw[i];
                    if (inStr)
                    {
                        if (esc) esc = false;
                        else if (c == '\\') esc = true;
                        else if (c == '"') inStr = false;
                    }
                    else
                    {
                        if (c == '"') inStr = true;
                        else if (c == '[') depth++;
                        else if (c == ']')
                        {
                            depth--;
                            if (depth == 0)
                            {
                                return raw.Substring(start, i - start + 1);
                            }
                        }
                    }
                }
            }
            catch { }
            return "[]";
        }

        /// <summary>
        /// Resolves direct MP4/M3U8 from a RedeCanais /player3/server.php (data-antigo) URL.
        /// Fails fast (4s timeout, immediate empty on var SRC = "") so series episodes using /x/v/
        /// launch straight into the same-origin WebView fullscreen player without hanging.
        /// </summary>
        public async Task<string> ResolveDirectMediaFromAntigoAsync(string directSrc, string antigoUrl, string iframeSrc, string pageUrl)
        {
            string lowPage = (pageUrl ?? "").ToLowerInvariant();
            string lowIframe = (iframeSrc ?? "").ToLowerInvariant();
            string lowDirect = (directSrc ?? "").ToLowerInvariant();

            // Fast-path: series episodes, /x/v/, /x/p/, and tokenized pages.dev streams must play in WebView fullscreen
            // (Tizen.Multimedia.Player lacks Referer/session cookies and would contend with Chromium's HW decoder).
            bool isWebOnly =
                lowIframe.IndexOf("/x/v/", StringComparison.Ordinal) >= 0 ||
                lowIframe.IndexOf("/x/p/", StringComparison.Ordinal) >= 0 ||
                lowDirect.IndexOf("pages.dev", StringComparison.Ordinal) >= 0 ||
                Regex.IsMatch(lowPage, "episodio|epis%c3%b3dio|temporada|capitulo|cap-?\\d|ep-?\\d|s\\d+e\\d+|\\d+x\\d+");
            if (isWebOnly)
            {
                return "";
            }

            if (IsPlayableDirectUrl(directSrc)) return directSrc;

            if (string.IsNullOrEmpty(antigoUrl)) return "";

            try
            {
                string absUrl = antigoUrl;
                if (!absUrl.StartsWith("http", StringComparison.OrdinalIgnoreCase))
                {
                    var baseUri = new Uri(string.IsNullOrEmpty(pageUrl) ? StartUrl : pageUrl);
                    absUrl = new Uri(baseUri, antigoUrl).ToString();
                }

                using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(4));
                using var req = new HttpRequestMessage(HttpMethod.Get, absUrl);
                if (!string.IsNullOrEmpty(pageUrl))
                {
                    req.Headers.TryAddWithoutValidation("Referer", pageUrl);
                }

                using var resp = await _http.SendAsync(req, cts.Token);
                if (!resp.IsSuccessStatusCode) return "";

                var html = await resp.Content.ReadAsStringAsync();
                if (string.IsNullOrEmpty(html)) return "";

                var m = Regex.Match(html, "var\\s+SRC\\s*=\\s*\"([^\"]*)\"");
                if (m.Success)
                {
                    var cand = m.Groups[1].Value.Replace("\\/", "/").Replace("\\u0026", "&").Trim();
                    if (string.IsNullOrEmpty(cand)) return "";
                    if (IsPlayableDirectUrl(cand)) return cand;
                    return "";
                }

                var m2 = Regex.Match(html, "https?://[^\\s\"'<>\\\\]+\\.(?:mp4|m3u8)(?:[^\\s\"'<>\\\\]*)", RegexOptions.IgnoreCase);
                if (m2.Success)
                {
                    var cand2 = m2.Value.Replace("\\/", "/").Trim();
                    if (IsPlayableDirectUrl(cand2)) return cand2;
                }
            }
            catch { }

            return "";
        }

        public static bool IsPlayableDirectUrl(string url)
        {
            if (string.IsNullOrEmpty(url)) return false;
            var low = url.Trim().ToLowerInvariant();
            if (!low.StartsWith("http://") && !low.StartsWith("https://")) return false;
            if (low.IndexOf("/x/s/", StringComparison.Ordinal) >= 0) return false;
            if (low.IndexOf("/_cc/", StringComparison.Ordinal) >= 0) return false;
            if (low.IndexOf("preview", StringComparison.Ordinal) >= 0) return false;
            return low.IndexOf(".mp4", StringComparison.Ordinal) >= 0 ||
                   low.IndexOf(".m3u8", StringComparison.Ordinal) >= 0;
        }
    }
}
