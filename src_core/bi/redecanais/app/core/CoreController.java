package bi.redecanais.app.core;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import bi.redecanais.app.AppDelegate;
import bi.redecanais.app.OtaConfig;
import bi.redecanais.app.ShellHost;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

public class CoreController implements AppDelegate {

    private static final long LONG_PRESS_OK_MS = 550L;
    private static final long CURSOR_TICK_MS = 16L;
    private static final long PLAYER_CURSOR_AUTOHIDE_MS = 2500L;
    private static final long HOT_RELOAD_IDLE_MS = 2500L;
    private static final long TV_ZAP_DEBOUNCE_MS = 350L;

    private static final Pattern DIRECT_MEDIA_URL_PATTERN = Pattern.compile(
            "https?://[^\\s\"'<>\\\\]+\\.(?:mp4|m3u8)(?:[^\\s\"'<>\\\\]*)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ESCAPED_MEDIA_URL_PATTERN = Pattern.compile(
            "https?:\\\\/\\\\/[^\\s\"'<>]+\\.(?:mp4|m3u8)(?:[^\\s\"'<>]*)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern IFRAME_SRC_PATTERN = Pattern.compile(
            "<iframe[^>]+src=[\"']([^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern XV_PTOK_PATTERN = Pattern.compile(
            "[?&]p=([^&#]+)");
    private static final Pattern REDECANAIS_HOST_PATTERN = Pattern.compile(
            "^(?:www\\.)?redecanais\\.[a-z0-9-]{2,15}$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WATCH_PAGE_URL_PATTERN = Pattern.compile(
            "_[0-9a-fA-F]{6,16}\\.html?$",
            Pattern.CASE_INSENSITIVE);
    private static final String DOMAIN_PREFS_NAME = "rc_domain_prefs";
    private static final String KEY_SAVED_ORIGIN = "saved_origin";
    private static final String KEY_SAVED_OTA_START = "saved_ota_start_url";
    private static final String[] DEFAULT_MIRRORS = {
            "https://www.redecanais.am",
            "https://radar-do-litoral.pages.dev",
            "https://www.redecanais.ge",
            "https://www.redecanais.bi",
            "https://www.redecanais.to",
            "https://www.redecanais.la",
            "https://www.redecanais.gs",
            "https://www.redecanais.ps",
            "https://www.redecanais.ee",
            "https://www.redecanais.cz",
            "https://www.redecanais.vg",
            "https://www.redecanais.bz",
            "https://www.redecanais.fi"
    };

    private ShellHost host;
    private Activity activity;
    private volatile OtaConfig otaConfig;

    private FrameLayout rootLayout;
    private WebView webView;
    private ProgressBar progressBar;
    private FrameLayout fullscreenContainer;
    private NativeVideoOverlay nativeVideoOverlay;
    private LinearLayout errorOverlay;
    private TextView errorMessageView;
    private Button retryBtn;
    private Button googleSearchBtn;
    private int errorFocusedIndex = 0;
    private CursorOverlayView cursorOverlay;
    private TextView hudBanner;
    private LinearLayout tvZapCurtain;
    private TextView tvZapCounterView;
    private TextView tvZapNameView;
    private FrameLayout homeBootCurtain;
    private TextView homeBootTextView;
    private volatile boolean mediaTransitionActive = false;
    private volatile long mediaTransitionStartedMs = 0L;
    private volatile String mediaTransitionTitle = "";
    private final Runnable homeBootCurtainTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            mediaTransitionActive = false;
            hideHomeBootCurtain(true);
        }
    };
    private final Runnable mediaTransitionWebFallbackRunnable = new Runnable() {
        @Override
        public void run() {
            if (!compatLaunching && (nativeVideoOverlay == null || !nativeVideoOverlay.isActive())) {
                mediaTransitionActive = false;
                hideHomeBootCurtain(true);
            }
        }
    };

    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;

    private boolean isTvDevice = false;
    private boolean isFireTvDevice = false;
    private boolean cursorMode = false;
    private boolean playerFullscreen = false;
    private boolean dispatchingSyntheticTouch = false;
    private boolean verificationChallengeActive = false;
    private boolean httpChallengeDetected = false;
    private int pageInspectSeq = 0;
    private boolean userNavigatedOnCurrentPage = false;
    private boolean pageFinishedOnce = false;
    private boolean tvNavInstalledOnCurrentPage = false;
    private String tvViewportContent = "width=1280";
    private boolean earlyViewportApplied = false;
    private long lastEarlyViewportTryMs = 0L;
    private long lastMissingInjectMs = 0L;
    private long lastDpadVertKeyMs = 0L;
    private long lastDpadHorizKeyMs = 0L;
    private boolean dpadEvalInFlight = false;
    private long dpadEvalSentMs = 0L;
    private String pendingDpadDir = null;
    private int dpadDispatchSeq = 0;
    private long pageLoadStartMs = 0L;
    private long lastUserInputMs = 0L;
    private boolean pendingHotReload = false;
    private boolean pageHadLoadError = false;
    private volatile boolean autoRecoveringDomain = false;
    private volatile boolean domainRecoveryExhausted = false;
    private int domainRecoverySeq = 0;
    private WatchHistoryStore watchHistoryStore;
    private CatalogFetcher catalogFetcher;
    private SubtitleManager subtitleManager;
    private volatile String currentWatchUrl = "";
    private volatile String currentWatchTitle = "";
    private volatile String currentWatchPoster = "";
    private volatile String pendingWatchTitle = "";
    private volatile String pendingWatchPoster = "";
    private volatile String pendingWatchMediaId = "";
    private volatile String pendingWatchMediaType = "";
    private volatile String pendingWatchYear = "";
    private volatile String pendingWatchBaseTitle = "";
    private volatile long pendingWatchSetAtMs = 0L;

    private static final class TvChannelItem {
        final String url;
        final String name;

        TvChannelItem(String url, String name) {
            this.url = url;
            this.name = name;
        }
    }

    private static final class EpisodeItem {
        final String url;
        final String title;

        EpisodeItem(String url, String title) {
            this.url = url;
            this.title = title;
        }
    }

    private final ArrayList<String> pageHistory = new ArrayList<String>();
    private boolean navigatingBack = false;
    private boolean zappingTvChannel = false;
    private final List<TvChannelItem> tvChannelList = new ArrayList<TvChannelItem>();
    private int currentTvChannelIndex = -1;
    private final List<EpisodeItem> episodeQueue = new ArrayList<EpisodeItem>();
    private int currentEpisodeIndex = -1;
    private String nextEpisodeHintUrl = "";
    private String nextEpisodeHintTitle = "";
    private boolean tvZapModeActive = false;
    private boolean tvZapDebouncePending = false;
    private int tvZapSeq = 0;
    private int pendingFallbackZapDelta = 0;
    private long lastZapRepeatMs = 0L;
    private String cachedUserAgent = "";
    private volatile String lastInterceptedMediaUrl = null;
    private int compatLaunchSeq = 0;
    private boolean compatLaunching = false;
    private volatile String skipNativeCompatForUrl = null;
    private volatile int compatFailedPageSeq = -1;
    private boolean webViewSuspendedForPlayback = false;
    private boolean loadingBlankForPlayback = false;
    private ComponentCallbacks2 memoryCallback;
    private final Runnable finalizeSuspendWebViewRunnable = new Runnable() {
        @Override
        public void run() {
            finalizeSuspendWebViewNow();
        }
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean okKeyPressed = false;
    private boolean okLongPressTriggered = false;
    private final Runnable okLongPressRunnable = new Runnable() {
        @Override
        public void run() {
            if (okKeyPressed) {
                okLongPressTriggered = true;
                toggleCursorMode();
            }
        }
    };

    private final Runnable playerCursorAutoHideRunnable = new Runnable() {
        @Override
        public void run() {
            if (playerFullscreen && !cursorMode && cursorOverlay != null) {
                cursorOverlay.setCursorVisible(false);
            }
        }
    };

    private int moveDirX = 0;
    private int moveDirY = 0;
    private float cursorSpeed = 0f;
    private float density = 1f;
    private final Runnable cursorMoveRunnable = new Runnable() {
        @Override
        public void run() {
            boolean activeCursor = cursorMode || verificationChallengeActive
                    || (playerFullscreen && cursorOverlay != null && cursorOverlay.isCursorVisible());
            if (!activeCursor || (moveDirX == 0 && moveDirY == 0)) {
                cursorSpeed = 0f;
                return;
            }
            float minSpeed = 5.5f * density;
            float maxSpeed = 24f * density;
            cursorSpeed = (cursorSpeed <= 0f) ? minSpeed : Math.min(maxSpeed, cursorSpeed + 1.1f * density);

            cursorOverlay.moveBy(moveDirX * cursorSpeed, moveDirY * cursorSpeed);

            if (playerFullscreen || cursorMode || verificationChallengeActive) {
                dispatchSyntheticHover(cursorOverlay.getCursorX(), cursorOverlay.getCursorY());
            }
            if (playerFullscreen) {
                schedulePlayerCursorAutoHide();
            } else if (customView == null && webView != null) {
                float h = cursorOverlay.getHeight();
                float cy = cursorOverlay.getCursorY();
                int scrollStep = Math.round(14f * density);
                if (moveDirY < 0 && cy < h * 0.12f) {
                    scrollWebViewBy(0, -scrollStep);
                } else if (moveDirY > 0 && cy > h * 0.88f) {
                    scrollWebViewBy(0, scrollStep);
                }
            }
            handler.postDelayed(this, CURSOR_TICK_MS);
        }
    };

    private boolean springScrollRunning = false;
    private float springCamY = 0f;
    private float springCamVel = 0f;
    private float springTargetY = 0f;
    private float springMaxVel = 2200f;
    private long springLastFrameNanos = 0L;
    private int springPrevScrollY = -1;
    private int springStallFrames = 0;

    private final Choreographer.FrameCallback springFrameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!springScrollRunning || isHostFinishing() || webView == null) {
                cancelNativeSmoothScroll();
                return;
            }
            int actualScrollY = webView.getScrollY();
            if (springPrevScrollY >= 0 && actualScrollY == springPrevScrollY
                    && Math.abs(springTargetY - actualScrollY) > 4f) {
                springStallFrames++;
                if (springStallFrames >= 6) {
                    cancelNativeSmoothScroll();
                    return;
                }
            } else {
                springStallFrames = 0;
            }
            springPrevScrollY = actualScrollY;

            float dt = (springLastFrameNanos > 0L)
                    ? (frameTimeNanos - springLastFrameNanos) / 1_000_000_000f
                    : (1f / 60f);
            if (dt < 0.004f) dt = 0.004f;
            if (dt > 0.05f) dt = 0.05f;
            springLastFrameNanos = frameTimeNanos;

            float omega = 17.5f;
            float x = springCamY - springTargetY;
            float exp = (float) Math.exp(-omega * dt);
            float nextX = (x + (springCamVel + omega * x) * dt) * exp;
            float nextVel = (springCamVel - (springCamVel + omega * x) * omega * dt) * exp;

            float newCamY;
            if (nextVel > springMaxVel) {
                nextVel = springMaxVel;
                newCamY = Math.min(springTargetY, springCamY + nextVel * dt);
            } else if (nextVel < -springMaxVel) {
                nextVel = -springMaxVel;
                newCamY = Math.max(springTargetY, springCamY + nextVel * dt);
            } else {
                newCamY = springTargetY + nextX;
            }

            springCamY = newCamY;
            springCamVel = nextVel;

            if (Math.abs(springCamY - springTargetY) <= 0.75f && Math.abs(springCamVel) < 15f) {
                springCamY = springTargetY;
                webView.scrollTo(webView.getScrollX(), Math.max(0, Math.round(springTargetY)));
                cancelNativeSmoothScroll();
                return;
            }

            webView.scrollTo(webView.getScrollX(), Math.max(0, Math.round(springCamY)));
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private final Runnable hideHudRunnable = new Runnable() {
        @Override
        public void run() {
            if (hudBanner != null) {
                hudBanner.animate().alpha(0f).setDuration(350).withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        hudBanner.setVisibility(View.GONE);
                    }
                }).start();
            }
        }
    };

    private final Runnable tvZapCurtainTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            if (tvZapDebouncePending) {
                handler.postDelayed(this, 9000L);
                return;
            }
            hideTvZapCurtain(true);
        }
    };

    private final Runnable tvZapWebRevealRunnable = new Runnable() {
        @Override
        public void run() {
            String curUrl = (webView != null) ? webView.getUrl() : null;
            if (!tvZapDebouncePending && !zappingTvChannel && pendingFallbackZapDelta == 0
                    && (isTvChannelsUrl(curUrl) || tvZapModeActive)
                    && playerFullscreen && !compatLaunching
                    && (nativeVideoOverlay == null || !nativeVideoOverlay.isActive())) {
                hideTvZapCurtain(true);
            }
        }
    };

    private final Runnable tvZapNavigateRunnable = new Runnable() {
        @Override
        public void run() {
            tvZapDebouncePending = false;
            if (isHostFinishing() || webView == null
                    || currentTvChannelIndex < 0 || currentTvChannelIndex >= tvChannelList.size()) {
                return;
            }
            TvChannelItem target = tvChannelList.get(currentTvChannelIndex);
            if (target.url == null || target.url.isEmpty()) {
                return;
            }
            if (nativeVideoOverlay != null && nativeVideoOverlay.isActive()) {
                nativeVideoOverlay.cancelWithoutClosingPage();
            }
            zappingTvChannel = true;
            tvZapModeActive = true;
            compatLaunching = false;
            compatLaunchSeq++;
            lastInterceptedMediaUrl = null;
            Log.d("RcPerf", "zapNav idx=" + (currentTvChannelIndex + 1) + "/" + tvChannelList.size()
                    + " url=" + target.url + " name=" + target.name);
            webView.stopLoading();
            webView.loadUrl(target.url);
        }
    };

    private final Runnable hotReloadCheckRunnable = new Runnable() {
        @Override
        public void run() {
            scheduleHotReloadIfIdle();
        }
    };

    private final Runnable markHealthyRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isHostFinishing() && host != null) {
                host.markBootHealthy();
            }
        }
    };

    public CoreController() {}

    private boolean isHostFinishing() {
        return activity == null || activity.isFinishing();
    }

    private String getOtaStartUrl() {
        OtaConfig cfg = otaConfig;
        return (cfg != null && cfg.startUrl != null && !cfg.startUrl.isEmpty())
                ? cfg.startUrl
                : OtaConfig.DEFAULT_START_URL;
    }

    private String getStartUrl() {
        String otaStart = getOtaStartUrl();
        if (activity != null) {
            try {
                SharedPreferences sp = activity.getSharedPreferences(DOMAIN_PREFS_NAME, Context.MODE_PRIVATE);
                String savedOrigin = sp.getString(KEY_SAVED_ORIGIN, "");
                String savedOtaStart = sp.getString(KEY_SAVED_OTA_START, "");
                if (savedOrigin != null && !savedOrigin.isEmpty()
                        && (savedOtaStart == null || savedOtaStart.isEmpty() || savedOtaStart.equalsIgnoreCase(otaStart))) {
                    return savedOrigin;
                }
            } catch (Exception ignored) {
            }
        }
        return otaStart;
    }

    private String extractNormalizedRedeCanaisOrigin(String url) {
        if (url == null || url.isEmpty()) return null;
        try {
            Uri uri = Uri.parse(url.trim());
            String scheme = uri.getScheme();
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return null;
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return null;
            String lowerHost = host.toLowerCase();
            if ("radar-do-litoral.pages.dev".equals(lowerHost)) {
                return "https://" + lowerHost;
            }
            if (otaConfig != null && otaConfig.startUrl != null && !otaConfig.startUrl.isEmpty()) {
                Uri su = Uri.parse(otaConfig.startUrl.trim());
                String sh = su.getHost();
                if (sh != null && lowerHost.equalsIgnoreCase(sh) && !REDECANAIS_HOST_PATTERN.matcher(lowerHost).matches()) {
                    return "https://" + lowerHost;
                }
            }
            for (String m : DEFAULT_MIRRORS) {
                if (m == null) continue;
                Uri mu = Uri.parse(m.trim());
                String mh = mu.getHost();
                if (mh != null && lowerHost.equalsIgnoreCase(mh) && !REDECANAIS_HOST_PATTERN.matcher(lowerHost).matches()) {
                    return "https://" + lowerHost;
                }
            }
            if (!REDECANAIS_HOST_PATTERN.matcher(lowerHost).matches()) return null;
            if (!lowerHost.startsWith("www.")) {
                lowerHost = "www." + lowerHost;
            }
            return "https://" + lowerHost;
        } catch (Exception e) {
            return null;
        }
    }

    private void rememberRedeCanaisOrigin(String url) {
        if (activity == null) return;
        String origin = extractNormalizedRedeCanaisOrigin(url);
        if (origin == null) return;
        try {
            SharedPreferences sp = activity.getSharedPreferences(DOMAIN_PREFS_NAME, Context.MODE_PRIVATE);
            String prev = sp.getString(KEY_SAVED_ORIGIN, "");
            String otaStart = getOtaStartUrl();
            String prevOta = sp.getString(KEY_SAVED_OTA_START, "");
            if (!origin.equalsIgnoreCase(prev) || !otaStart.equalsIgnoreCase(prevOta)) {
                sp.edit()
                        .putString(KEY_SAVED_ORIGIN, origin)
                        .putString(KEY_SAVED_OTA_START, otaStart)
                        .apply();
                Log.i("RcDomain", "Saved active RedeCanais domain: " + origin + " (prev=" + prev + ")");
            }
        } catch (Exception ignored) {
        }
    }

    private List<String> collectMirrorCandidates(String failingUrl) {
        ArrayList<String> out = new ArrayList<String>();
        String failingOrigin = extractNormalizedRedeCanaisOrigin(failingUrl);
        String otaStart = extractNormalizedRedeCanaisOrigin(getOtaStartUrl());
        if (otaStart != null && !otaStart.equalsIgnoreCase(failingOrigin) && !out.contains(otaStart)) {
            out.add(otaStart);
        }
        OtaConfig cfg = otaConfig;
        if (cfg != null && cfg.rawConfigJson != null && !cfg.rawConfigJson.isEmpty()) {
            try {
                JSONObject obj = new JSONObject(cfg.rawConfigJson);
                JSONArray arr = obj.optJSONArray("knownMirrors");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        String norm = extractNormalizedRedeCanaisOrigin(arr.optString(i, ""));
                        if (norm != null && !norm.equalsIgnoreCase(failingOrigin) && !out.contains(norm)) {
                            out.add(norm);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        for (String def : DEFAULT_MIRRORS) {
            String norm = extractNormalizedRedeCanaisOrigin(def);
            if (norm != null && !norm.equalsIgnoreCase(failingOrigin) && !out.contains(norm)) {
                out.add(norm);
            }
        }
        return out;
    }

    private String probeMirrorOrigin(String candidateOrigin) {
        String current = candidateOrigin;
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection conn = null;
            try {
                URL u = new URL(current);
                conn = (HttpURLConnection) u.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(3500);
                conn.setReadTimeout(3500);
                conn.setInstanceFollowRedirects(false);
                if (cachedUserAgent != null && !cachedUserAgent.isEmpty()) {
                    conn.setRequestProperty("User-Agent", cachedUserAgent);
                }
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) return null;
                    current = loc.startsWith("http") ? loc : resolveAbsoluteUrl(current, loc);
                    continue;
                }
                boolean isCf = conn.getHeaderField("cf-ray") != null
                        || conn.getHeaderField("cf-mitigated") != null;
                if ((code >= 200 && code < 300) || (code == 403 && isCf)) {
                    String finalOrigin = extractNormalizedRedeCanaisOrigin(current);
                    return finalOrigin != null ? finalOrigin : candidateOrigin;
                }
                return null;
            } catch (Exception e) {
                return null;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }

    private boolean tryAutoRecoverDomain(final String failingUrl, final String fallbackErrorMessage) {
        if (isHostFinishing() || autoRecoveringDomain || domainRecoveryExhausted) {
            return false;
        }
        if (extractNormalizedRedeCanaisOrigin(failingUrl) == null && failingUrl != null && !failingUrl.isEmpty()) {
            return false;
        }
        final List<String> candidates = collectMirrorCandidates(failingUrl);
        if (candidates.isEmpty()) {
            return false;
        }
        autoRecoveringDomain = true;
        final int seq = ++domainRecoverySeq;
        if (isTvDevice) {
            showHud("Endereço fora do ar • Buscando novo endereço do RedeCanais...", 5000);
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                String foundOrigin = null;
                for (String cand : candidates) {
                    if (isHostFinishing() || seq != domainRecoverySeq) return;
                    String working = probeMirrorOrigin(cand);
                    if (working != null) {
                        foundOrigin = working;
                        break;
                    }
                }
                final String winner = foundOrigin;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isHostFinishing() || seq != domainRecoverySeq) return;
                        autoRecoveringDomain = false;
                        if (winner != null) {
                            domainRecoveryExhausted = false;
                            rememberRedeCanaisOrigin(winner);
                            Log.i("RcDomain", "Auto-recovered RedeCanais domain: " + winner);
                            if (isTvDevice) {
                                String hostOnly = Uri.parse(winner).getHost();
                                showHud("Novo endereço encontrado: " + (hostOnly != null ? hostOnly : winner), 4000);
                            }
                            if (errorOverlay != null) errorOverlay.setVisibility(View.GONE);
                            if (webView != null) {
                                webView.loadUrl(winner);
                            }
                        } else {
                            domainRecoveryExhausted = true;
                            showErrorOverlay(fallbackErrorMessage);
                        }
                    }
                });
            }
        }, "rc-domain-recovery");
        t.setDaemon(true);
        t.start();
        return true;
    }

    private String getGoogleFallbackUrl() {
        OtaConfig cfg = otaConfig;
        return (cfg != null && cfg.googleFallbackUrl != null && !cfg.googleFallbackUrl.isEmpty())
                ? cfg.googleFallbackUrl
                : OtaConfig.DEFAULT_GOOGLE_FALLBACK_URL;
    }

    @Override
    public void onCreate(ShellHost host, Bundle savedInstanceState) {
        this.host = host;
        this.activity = host.getActivity();
        this.otaConfig = host.getOtaConfig();
        this.lastUserInputMs = SystemClock.uptimeMillis();
        this.watchHistoryStore = new WatchHistoryStore(activity);
        this.catalogFetcher = new CatalogFetcher(activity);
        this.subtitleManager = new SubtitleManager();
        registerMemoryCallbacks();

        try {
            activity.requestWindowFeature(Window.FEATURE_NO_TITLE);
        } catch (Exception ignored) {
        }

        density = activity.getResources().getDisplayMetrics().density;
        isFireTvDevice = detectFireTvDevice();
        isTvDevice = detectTvDevice();
        if (!isTvDevice) {
            tvViewportContent = "width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no";
        }

        if (isTvDevice) {
            activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            enterImmersiveMode();
        }

        buildLayout();
        configureWebView();

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            String initialUrl = (activity.getIntent() != null) ? activity.getIntent().getStringExtra("url") : null;
            webView.loadUrl((initialUrl != null && !initialUrl.isEmpty()) ? initialUrl : getStartUrl());
        }

        handler.postDelayed(markHealthyRunnable, 3000L);
    }

    private void registerMemoryCallbacks() {
        if (activity == null || memoryCallback != null) return;
        try {
            memoryCallback = new ComponentCallbacks2() {
                @Override
                public void onTrimMemory(int level) {
                    if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                            || level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
                        handleLowMemoryTrim(level);
                    }
                }

                @Override
                public void onConfigurationChanged(Configuration newConfig) {
                }

                @Override
                public void onLowMemory() {
                    handleLowMemoryTrim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE);
                }
            };
            activity.getApplication().registerComponentCallbacks(memoryCallback);
        } catch (Throwable ignored) {
            memoryCallback = null;
        }
    }

    private void unregisterMemoryCallbacks() {
        if (activity == null || memoryCallback == null) return;
        try {
            activity.getApplication().unregisterComponentCallbacks(memoryCallback);
        } catch (Throwable ignored) {
        }
        memoryCallback = null;
    }

    private void handleLowMemoryTrim(final int level) {
        if (catalogFetcher != null) {
            catalogFetcher.cancelPendingAndTrimMemory();
        }
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (isHostFinishing() || webView == null) return;
                if (!verificationChallengeActive) {
                    try { webView.clearCache(false); } catch (Exception ignored) {}
                    if (!isPlaybackActive() && !webViewSuspendedForPlayback
                            && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                        webView.evaluateJavascript(
                                "if (window.__rcTvNav && window.__rcTvNav.trimMemory) window.__rcTvNav.trimMemory();",
                                null);
                    }
                }
            }
        });
    }

    private boolean detectFireTvDevice() {
        try {
            PackageManager pm = activity.getPackageManager();
            if (pm.hasSystemFeature("amazon.hardware.fire_tv")) {
                return true;
            }
        } catch (Exception ignored) {}
        String mfg = Build.MANUFACTURER != null ? Build.MANUFACTURER : "";
        String model = Build.MODEL != null ? Build.MODEL : "";
        return "Amazon".equalsIgnoreCase(mfg) && model.toUpperCase().startsWith("AFT");
    }

    private boolean detectTvDevice() {
        if (isFireTvDevice) return true;
        UiModeManager uiModeManager = (UiModeManager) activity.getSystemService(Context.UI_MODE_SERVICE);
        if (uiModeManager != null && uiModeManager.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) {
            return true;
        }
        PackageManager pm = activity.getPackageManager();
        return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
                || pm.hasSystemFeature("amazon.hardware.fire_tv")
                || !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
    }

    @Override
    public void onNewIntent(Intent intent) {
        if (intent == null || webView == null) return;
        String url = intent.getStringExtra("url");
        if (url != null && !url.isEmpty()) {
            webView.loadUrl(url);
        }
    }

    @Override
    public void onStart() {
    }

    private boolean isBlankWebViewUrl(String url) {
        if (url == null) return true;
        String trimmed = url.trim();
        return trimmed.isEmpty() || "about:blank".equalsIgnoreCase(trimmed);
    }

    @Override
    public void onResume() {
        boolean nativeActive = (nativeVideoOverlay != null && nativeVideoOverlay.isActive());
        if (!nativeActive) {
            resumeWebViewAfterNativePlayback();
        }
        if (webView != null && !nativeActive) {
            webView.onResume();
            if (!isPlaybackActive() && isBlankWebViewUrl(webView.getUrl())) {
                String fallback = getStartUrl();
                for (int i = pageHistory.size() - 1; i >= 0; i--) {
                    String h = pageHistory.get(i);
                    if (!isBlankWebViewUrl(h)) {
                        fallback = h;
                        break;
                    }
                }
                hideHomeBootCurtain(false);
                webView.loadUrl(fallback);
            } else if (!isPlaybackActive() && !mediaTransitionActive
                    && homeBootCurtain != null && homeBootCurtain.getVisibility() == View.VISIBLE) {
                hideHomeBootCurtain(false);
            }
        }
        if (isTvDevice || customView != null || nativeActive) {
            enterImmersiveMode();
        }
    }

    @Override
    public void onPause() {
        handler.removeCallbacks(tvZapNavigateRunnable);
        tvZapDebouncePending = false;
        pendingFallbackZapDelta = 0;
        hideTvZapCurtain(false);
        cancelNativeSmoothScroll();
        stopCursorMovement();
        handler.removeCallbacks(okLongPressRunnable);
        flushCookies();
        if (catalogFetcher != null) {
            catalogFetcher.cancelPendingAndTrimMemory();
        }
        if (nativeVideoOverlay != null && nativeVideoOverlay.isActive()) {
            nativeVideoOverlay.stopAndClose();
        }
        if (webView != null) {
            webView.onPause();
        }
    }

    @Override
    public void onStop() {
    }

    @Override
    public void onDestroy() {
        resetDpadQueue();
        cancelNativeSmoothScroll();
        stopCursorMovement();
        handler.removeCallbacksAndMessages(null);
        unregisterMemoryCallbacks();
        resumeWebViewAfterNativePlayback();
        if (catalogFetcher != null) {
            catalogFetcher.shutdown();
        }
        if (subtitleManager != null) {
            subtitleManager.shutdown();
        }
        if (watchHistoryStore != null) {
            watchHistoryStore.shutdown();
        }
        if (webView != null) {
            webView.destroy();
        }
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        if (webView != null) {
            webView.saveState(outState);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
    }

    private void suspendWebViewForNativePlayback() {
        if (catalogFetcher != null) {
            catalogFetcher.cancelPendingAndTrimMemory();
        }
        if (webView == null || webViewSuspendedForPlayback) return;
        webViewSuspendedForPlayback = true;
        loadingBlankForPlayback = true;
        cancelNativeSmoothScroll();
        resetDpadQueue();
        handler.removeCallbacks(finalizeSuspendWebViewRunnable);
        try { webView.stopLoading(); } catch (Exception ignored) {}
        try { webView.loadUrl("about:blank"); } catch (Exception ignored) {}
        handler.postDelayed(finalizeSuspendWebViewRunnable, 250L);
    }

    private void finalizeSuspendWebViewNow() {
        handler.removeCallbacks(finalizeSuspendWebViewRunnable);
        loadingBlankForPlayback = false;
        if (webView == null || !webViewSuspendedForPlayback) return;
        try { webView.clearHistory(); } catch (Exception ignored) {}
        try { webView.clearCache(false); } catch (Exception ignored) {}
        try { webView.setVisibility(View.GONE); } catch (Exception ignored) {}
        try { webView.onPause(); } catch (Exception ignored) {}
        try { webView.pauseTimers(); } catch (Exception ignored) {}
    }

    private boolean recreateWebViewIfNeeded() {
        if (webView != null || rootLayout == null || isHostFinishing()) return false;
        try {
            int stremioBg = Color.parseColor("#0E0C21");
            webView = new WebView(activity);
            webView.setBackgroundColor(stremioBg);
            webView.setFocusable(true);
            webView.setFocusableInTouchMode(true);
            rootLayout.addView(webView, 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            configureWebView();
            return true;
        } catch (Throwable t) {
            Log.e("RcWebView", "Failed to recreate WebView", t);
            return false;
        }
    }

    private void resumeWebViewAfterNativePlayback() {
        handler.removeCallbacks(finalizeSuspendWebViewRunnable);
        loadingBlankForPlayback = false;
        if (webView == null) {
            webViewSuspendedForPlayback = false;
            recreateWebViewIfNeeded();
            return;
        }
        if (!webViewSuspendedForPlayback) return;
        webViewSuspendedForPlayback = false;
        try { webView.resumeTimers(); } catch (Exception ignored) {}
        try { webView.onResume(); } catch (Exception ignored) {}
        if (customView == null) {
            try { webView.setVisibility(View.VISIBLE); } catch (Exception ignored) {}
        }
    }

    @Override
    public boolean isPlaybackActive() {
        return playerFullscreen
                || customView != null
                || (nativeVideoOverlay != null && nativeVideoOverlay.isActive())
                || tvZapModeActive
                || mediaTransitionActive;
    }

    @Override
    public void onWebOtaUpdated(OtaConfig newConfig) {
        if (newConfig == null) return;
        OtaConfig prevConfig = this.otaConfig;
        this.otaConfig = newConfig;
        boolean startChanged = prevConfig != null
                && newConfig.startUrl != null
                && !newConfig.startUrl.equalsIgnoreCase(prevConfig.startUrl);
        if (startChanged && errorOverlay != null && errorOverlay.getVisibility() == View.VISIBLE && webView != null) {
            domainRecoveryExhausted = false;
            errorOverlay.setVisibility(View.GONE);
            webView.loadUrl(newConfig.startUrl);
            return;
        }
        if (webView != null && !isPlaybackActive() && !verificationChallengeActive) {
            String cssLiteral = JSONObject.quote(newConfig.tvStyleCss != null ? newConfig.tvStyleCss : "");
            String patternsJson = buildChannelPatternsJson(newConfig);
            webView.evaluateJavascript(
                    "(function(){try{"
                    + "window.__rcTvStyleCss=" + cssLiteral + ";"
                    + "window.__rcTvChannelPatterns=" + patternsJson + ";"
                    + "var st=document.getElementById('rc-tv-nav-style');"
                    + "if(st)st.textContent=window.__rcTvStyleCss;"
                    + "if(window.__rcTvNav&&window.__rcTvNav.cleanup)window.__rcTvNav.cleanup(true);"
                    + "}catch(e){}})()", null);
        }
    }

    @Override
    public void onDexOtaReady(int newDexVersion) {
        Log.i("RcOta", "New core dex v" + newDexVersion + " staged, scheduling silent hot reload");
        pendingHotReload = true;
        scheduleHotReloadIfIdle();
    }

    private void scheduleHotReloadIfIdle() {
        handler.removeCallbacks(hotReloadCheckRunnable);
        if (!pendingHotReload || host == null || isHostFinishing()) return;
        if (isPlaybackActive()) return;
        long idleMs = SystemClock.uptimeMillis() - lastUserInputMs;
        if (idleMs >= HOT_RELOAD_IDLE_MS) {
            pendingHotReload = false;
            host.requestHotReload();
        } else {
            handler.postDelayed(hotReloadCheckRunnable, HOT_RELOAD_IDLE_MS - idleMs + 50L);
        }
    }

    private void startNativeSmoothScroll(float cssTargetY, float cssViewportWidth, float cssDocHeight) {
        if (webView == null || webView.getWidth() <= 0) return;
        float scale = (cssViewportWidth > 0f) ? (webView.getWidth() / cssViewportWidth) : density;
        if (scale <= 0.1f || scale > 8f) scale = density;
        int maxPx = Math.max(0, Math.round(cssDocHeight * scale) - webView.getHeight());
        float targetPx = Math.max(0f, Math.min(maxPx, cssTargetY * scale));
        springMaxVel = 3000f * scale;
        if (!springScrollRunning) {
            int curY = webView.getScrollY();
            if (Math.abs(targetPx - curY) <= 2f) return;
            springCamY = curY;
            springCamVel = 0f;
            springTargetY = targetPx;
            springLastFrameNanos = 0L;
            springPrevScrollY = -1;
            springStallFrames = 0;
            springScrollRunning = true;
            Choreographer.getInstance().postFrameCallback(springFrameCallback);
        } else {
            springTargetY = targetPx;
            springStallFrames = 0;
        }
    }

    private void cancelNativeSmoothScroll() {
        if (springScrollRunning) {
            springScrollRunning = false;
            Choreographer.getInstance().removeFrameCallback(springFrameCallback);
        }
        springCamVel = 0f;
        springLastFrameNanos = 0L;
        springPrevScrollY = -1;
        springStallFrames = 0;
    }

    private void buildLayout() {
        int stremioBg = Color.parseColor("#0E0C21");
        rootLayout = new FrameLayout(activity);
        rootLayout.setBackgroundColor(stremioBg);

        webView = new WebView(activity);
        webView.setBackgroundColor(stremioBg);
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        rootLayout.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        homeBootCurtain = new FrameLayout(activity);
        homeBootCurtain.setBackgroundColor(stremioBg);
        LinearLayout bootCenter = new LinearLayout(activity);
        bootCenter.setOrientation(LinearLayout.VERTICAL);
        bootCenter.setGravity(Gravity.CENTER);
        ProgressBar bootSpinner = new ProgressBar(activity);
        bootSpinner.setIndeterminate(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            bootSpinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#7B5BF5")));
        }
        int spSize = Math.round(44 * density);
        bootCenter.addView(bootSpinner, new LinearLayout.LayoutParams(spSize, spSize));
        homeBootTextView = new TextView(activity);
        homeBootTextView.setText("Carregando...");
        homeBootTextView.setTextColor(Color.parseColor("#8A87A8"));
        homeBootTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        homeBootTextView.setGravity(Gravity.CENTER);
        homeBootTextView.setMaxLines(2);
        homeBootTextView.setPadding(Math.round(32 * density), 0, Math.round(32 * density), 0);
        LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        btLp.topMargin = Math.round(14 * density);
        bootCenter.addView(homeBootTextView, btLp);
        homeBootCurtain.addView(bootCenter, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        homeBootCurtain.setVisibility(isTvDevice ? View.VISIBLE : View.GONE);
        if (isTvDevice) {
            handler.postDelayed(homeBootCurtainTimeoutRunnable, 4500L);
        }
        rootLayout.addView(homeBootCurtain, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        progressBar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.GONE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#E50914")));
        }
        FrameLayout.LayoutParams pbParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.round(3.5f * density));
        pbParams.gravity = Gravity.TOP;
        rootLayout.addView(progressBar, pbParams);

        errorOverlay = new LinearLayout(activity);
        errorOverlay.setOrientation(LinearLayout.VERTICAL);
        errorOverlay.setGravity(Gravity.CENTER);
        errorOverlay.setBackgroundColor(Color.parseColor("#111111"));
        int pad = Math.round(32 * density);
        errorOverlay.setPadding(pad, pad, pad, pad);
        errorOverlay.setVisibility(View.GONE);

        TextView titleView = new TextView(activity);
        titleView.setText("RedeCanais");
        titleView.setTextColor(Color.parseColor("#E50914"));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        titleView.setGravity(Gravity.CENTER);
        errorOverlay.addView(titleView);

        errorMessageView = new TextView(activity);
        errorMessageView.setText("Não foi possível carregar o RedeCanais.\nVerifique sua conexão com a internet ou busque o novo endereço.");
        errorMessageView.setTextColor(Color.parseColor("#DDDDDD"));
        errorMessageView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        errorMessageView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams msgParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        msgParams.topMargin = Math.round(14 * density);
        msgParams.bottomMargin = Math.round(24 * density);
        errorOverlay.addView(errorMessageView, msgParams);

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);

        retryBtn = new Button(activity);
        retryBtn.setText("Tentar novamente");
        retryBtn.setTextColor(Color.WHITE);
        retryBtn.setAllCaps(false);
        retryBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        retryBtn.setPadding(Math.round(28 * density), Math.round(14 * density),
                Math.round(28 * density), Math.round(14 * density));
        retryBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                reloadFromError();
            }
        });
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        retryParams.rightMargin = Math.round(16 * density);
        btnRow.addView(retryBtn, retryParams);

        googleSearchBtn = new Button(activity);
        googleSearchBtn.setText("Buscar RedeCanais no Google");
        googleSearchBtn.setTextColor(Color.WHITE);
        googleSearchBtn.setAllCaps(false);
        googleSearchBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        googleSearchBtn.setPadding(Math.round(28 * density), Math.round(14 * density),
                Math.round(28 * density), Math.round(14 * density));
        googleSearchBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openGoogleFallbackSearch();
            }
        });
        btnRow.addView(googleSearchBtn);

        errorOverlay.addView(btnRow);
        updateErrorButtonFocus();

        rootLayout.addView(errorOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        fullscreenContainer = new FrameLayout(activity);
        fullscreenContainer.setBackgroundColor(Color.BLACK);
        fullscreenContainer.setVisibility(View.GONE);
        rootLayout.addView(fullscreenContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        nativeVideoOverlay = new NativeVideoOverlay(activity);
        nativeVideoOverlay.setSubtitleManager(subtitleManager);
        nativeVideoOverlay.setListener(new NativeVideoOverlay.Listener() {
            @Override
            public void onCompatPlayerClosed() {
                compatLaunchSeq++;
                compatLaunching = false;
                playerFullscreen = false;
                mediaTransitionActive = false;
                handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
                hideTvZapCurtain(false);
                resumeWebViewAfterNativePlayback();
                if (isTvDevice && (pageHistory.size() > 1 || (webView != null && webView.canGoBack()))) {
                    showHomeBootCurtain("Voltando...", 4500L);
                }
                performBackOrExit();
                scheduleHotReloadIfIdle();
            }

            @Override
            public void onCompatFatalError() {
                compatLaunchSeq++;
                compatLaunching = false;
                compatFailedPageSeq = pageInspectSeq;
                mediaTransitionActive = false;
                handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
                hideTvZapCurtain(false);
                resumeWebViewAfterNativePlayback();
                hideHomeBootCurtain(false);
                String webUrl = (webView != null) ? webView.getUrl() : null;
                String targetWatch = (currentWatchUrl != null && !currentWatchUrl.isEmpty())
                        ? currentWatchUrl
                        : (!isBlankWebViewUrl(webUrl) ? webUrl : null);
                if (targetWatch != null) {
                    skipNativeCompatForUrl = targetWatch;
                }
                if (webView != null) {
                    if (isBlankWebViewUrl(webUrl)) {
                        webView.loadUrl(targetWatch != null ? targetWatch : getStartUrl());
                    } else {
                        webView.evaluateJavascript("if (window.__rcTvNav && window.__rcTvNav.onCompatAttemptFailed) window.__rcTvNav.onCompatAttemptFailed();", null);
                    }
                }
                showHud("Abrindo no player web...", 3200L);
            }

            @Override
            public void onVideoReadyToShow() {
                mediaTransitionActive = false;
                handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
                hideHomeBootCurtain(false);
                if (!tvZapDebouncePending && !zappingTvChannel && pendingFallbackZapDelta == 0) {
                    hideTvZapCurtain(true);
                }
                suspendWebViewForNativePlayback();
            }

            @Override
            public void onPlaybackProgress(long positionMs, long durationMs) {
                if (watchHistoryStore == null) return;
                String url = currentWatchUrl;
                if (url == null || url.isEmpty() || isTvChannelsUrl(url) || tvZapModeActive) return;
                String titleToSave = (currentWatchTitle != null && !currentWatchTitle.isEmpty())
                        ? currentWatchTitle : pendingWatchTitle;
                String posterToSave = (currentWatchPoster != null && !currentWatchPoster.isEmpty())
                        ? currentWatchPoster : pendingWatchPoster;
                if (watchHistoryStore.isCompleted(positionMs, durationMs)) {
                    EpisodeItem nextEp = resolveNextEpisodeForUrl(url);
                    if (nextEp != null && nextEp.url != null && !nextEp.url.isEmpty()) {
                        watchHistoryStore.advanceToNextEpisode(
                                url, nextEp.url, formatEpisodeDisplayTitle(nextEp.title), posterToSave);
                        return;
                    }
                }
                watchHistoryStore.recordProgress(url, titleToSave, posterToSave, positionMs, durationMs);
            }

            @Override
            public void onPlaybackCompleted() {
                if (watchHistoryStore == null) return;
                String url = currentWatchUrl;
                if (url != null && !url.isEmpty() && !isTvChannelsUrl(url) && !tvZapModeActive) {
                    EpisodeItem nextEp = resolveNextEpisodeForUrl(url);
                    if (nextEp != null && nextEp.url != null && !nextEp.url.isEmpty()) {
                        String posterToSave = (currentWatchPoster != null && !currentWatchPoster.isEmpty())
                                ? currentWatchPoster : pendingWatchPoster;
                        watchHistoryStore.advanceToNextEpisode(
                                url, nextEp.url, formatEpisodeDisplayTitle(nextEp.title), posterToSave);
                    } else {
                        watchHistoryStore.markCompleted(url);
                    }
                }
            }

            @Override
            public void onPlayNextEpisode() {
                playNextEpisodeNow();
            }
        });
        rootLayout.addView(nativeVideoOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        tvZapCurtain = new LinearLayout(activity);
        tvZapCurtain.setOrientation(LinearLayout.VERTICAL);
        tvZapCurtain.setGravity(Gravity.CENTER);
        tvZapCurtain.setBackgroundColor(Color.BLACK);
        tvZapCurtain.setVisibility(View.GONE);

        tvZapCounterView = new TextView(activity);
        tvZapCounterView.setTextColor(Color.parseColor("#9AA3B2"));
        tvZapCounterView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        tvZapCounterView.setGravity(Gravity.CENTER);
        tvZapCounterView.setTypeface(Typeface.DEFAULT_BOLD);
        tvZapCounterView.setVisibility(View.GONE);
        tvZapCurtain.addView(tvZapCounterView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        tvZapNameView = new TextView(activity);
        tvZapNameView.setTextColor(Color.WHITE);
        tvZapNameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        tvZapNameView.setGravity(Gravity.CENTER);
        tvZapNameView.setTypeface(Typeface.DEFAULT_BOLD);
        tvZapNameView.setPadding(Math.round(32 * density), 0, Math.round(32 * density), 0);
        LinearLayout.LayoutParams zapNameParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        zapNameParams.topMargin = Math.round(8 * density);
        tvZapCurtain.addView(tvZapNameView, zapNameParams);

        rootLayout.addView(tvZapCurtain, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        cursorOverlay = new CursorOverlayView(activity);
        rootLayout.addView(cursorOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        hudBanner = new TextView(activity);
        hudBanner.setTextColor(Color.WHITE);
        hudBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        hudBanner.setGravity(Gravity.CENTER);
        GradientDrawable hudBg = new GradientDrawable();
        hudBg.setColor(Color.argb(220, 18, 20, 26));
        hudBg.setCornerRadius(22 * density);
        hudBanner.setBackground(hudBg);
        hudBanner.setPadding(Math.round(20 * density), Math.round(10 * density),
                Math.round(20 * density), Math.round(10 * density));
        hudBanner.setVisibility(View.GONE);
        FrameLayout.LayoutParams hudParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        hudParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        hudParams.bottomMargin = Math.round(28 * density);
        hudParams.leftMargin = Math.round(20 * density);
        hudParams.rightMargin = Math.round(20 * density);
        rootLayout.addView(hudBanner, hudParams);

        activity.setContentView(rootLayout);
    }

    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(false);
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccess(false);
        settings.setLoadWithOverviewMode(isTvDevice);
        settings.setUseWideViewPort(true);
        settings.setTextZoom(100);
        settings.setBuiltInZoomControls(isTvDevice);
        settings.setDisplayZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);

        if (isTvDevice) {
            int screenW = activity.getResources().getDisplayMetrics().widthPixels;
            float dipW = (density > 0f) ? (screenW / density) : screenW;
            float tvScale = Math.max(0.4f, Math.min(1.5f, dipW / 1280f));
            tvViewportContent = String.format(java.util.Locale.US, "width=1280, initial-scale=%.4f", tvScale);
            int initialScalePct = Math.max(50, Math.min(150, Math.round((screenW * 100f) / 1280f)));
            webView.setInitialScale(initialScalePct);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        }

        String defaultUa = settings.getUserAgentString();
        if (defaultUa != null) {
            cachedUserAgent = defaultUa;
        }

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            cookieManager.setAcceptThirdPartyCookies(webView, true);
        }

        webView.addJavascriptInterface(new CompatBridge(), "AndroidCompat");

        webView.setWebViewClient(new WebViewClient() {
            private boolean isBlockedUrl(String url) {
                if (url == null) return false;
                String lower = url.toLowerCase();
                OtaConfig cfg = otaConfig;
                if (cfg != null) {
                    for (String pat : cfg.blockedUrlPatterns) {
                        if (lower.contains(pat)) return true;
                    }
                }
                return false;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && request != null && request.getUrl() != null) {
                    String reqUrl = request.getUrl().toString();
                    if (isBlockedUrl(reqUrl)) {
                        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                    }
                    if (!pageFinishedOnce) {
                        String hostName = request.getUrl().getHost();
                        String path = request.getUrl().getPath();
                        String lowerHost = hostName != null ? hostName.toLowerCase() : "";
                        String lowerPath = path != null ? path.toLowerCase() : "";
                        if ((!lowerHost.contains("redecanais")
                                && !lowerPath.endsWith(".jpg") && !lowerPath.endsWith(".jpeg")
                                && !lowerPath.endsWith(".png") && !lowerPath.endsWith(".webp")
                                && !lowerPath.endsWith(".gif") && !lowerPath.endsWith(".svg")
                                && !lowerPath.endsWith(".woff") && !lowerPath.endsWith(".woff2")
                                && !lowerPath.endsWith(".mp4") && !lowerPath.endsWith(".m3u8")
                                && !lowerPath.endsWith(".ts"))
                                || lowerPath.endsWith(".js")) {
                            Log.d("RcPerf", "res +" + (SystemClock.uptimeMillis() - pageLoadStartMs) + "ms " + reqUrl);
                        }
                    }
                    maybeCaptureDirectMediaUrl(reqUrl);
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUriOverride(request.getUrl());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUriOverride(Uri.parse(url));
            }

            private boolean handleUriOverride(Uri uri) {
                if (uri == null || uri.getScheme() == null) return false;
                String full = uri.toString();
                if (isBlockedUrl(full)) return true;
                String scheme = uri.getScheme().toLowerCase();
                if ("http".equals(scheme) || "https".equals(scheme)) {
                    String hostLower = uri.getHost() != null ? uri.getHost().toLowerCase() : "";
                    if (hostLower.startsWith("redecanais.") && REDECANAIS_HOST_PATTERN.matcher(hostLower).matches()) {
                        Uri fixed = uri.buildUpon().scheme("https").authority("www." + hostLower).build();
                        webView.loadUrl(fixed.toString());
                        return true;
                    }
                    return false;
                }
                if ("about".equals(scheme) || "data".equals(scheme) || "blob".equals(scheme)) {
                    return false;
                }
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                if ("about:blank".equalsIgnoreCase(url) && (loadingBlankForPlayback || webViewSuspendedForPlayback)) {
                    return;
                }
                resumeWebViewAfterNativePlayback();
                if (catalogFetcher != null) {
                    if (isHomePageUrl(url)) {
                        catalogFetcher.cancelPending();
                    } else {
                        catalogFetcher.cancelPendingAndTrimMemory();
                    }
                }
                if (!isHomePageUrl(url) && view != null) {
                    try { view.clearCache(false); } catch (Exception ignored) {}
                }
                playerFullscreen = false;
                lastInterceptedMediaUrl = null;
                compatLaunching = false;
                compatLaunchSeq++;
                if (skipNativeCompatForUrl != null && !normalizeUrl(url).equals(normalizeUrl(skipNativeCompatForUrl))) {
                    skipNativeCompatForUrl = null;
                }
                pageInspectSeq++;
                httpChallengeDetected = false;
                pageHadLoadError = false;
                userNavigatedOnCurrentPage = false;
                pageFinishedOnce = false;
                tvNavInstalledOnCurrentPage = false;
                earlyViewportApplied = false;
                lastEarlyViewportTryMs = 0L;
                cancelNativeSmoothScroll();
                resetDpadQueue();
                pageLoadStartMs = SystemClock.uptimeMillis();
                Log.d("RcPerf", "pageStarted url=" + url);
                verificationChallengeActive = isCloudflareChallengeUrl(url);
                stopCursorMovement();
                handler.removeCallbacks(playerCursorAutoHideRunnable);
                if (cursorOverlay != null) {
                    if (verificationChallengeActive) {
                        cursorOverlay.setCursorVisible(true);
                    } else if (!cursorMode) {
                        cursorOverlay.setCursorVisible(false);
                    }
                }
                boolean wasZapping = zappingTvChannel;
                boolean wasNavigatingBack = navigatingBack;
                handler.removeCallbacks(tvZapWebRevealRunnable);
                handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
                recordTopLevelUrl(url);
                errorOverlay.setVisibility(View.GONE);
                boolean isTvDirPage = isTvChannelsDirectoryUrl(url);
                boolean isTvPage = (isTvChannelsUrl(url) && !isTvDirPage) || wasZapping || tvZapDebouncePending;
                if (isTvDevice && isTvPage) {
                    mediaTransitionActive = false;
                    hideHomeBootCurtain(false);
                    tvZapModeActive = true;
                    if (tvZapCurtain != null && tvZapCurtain.getVisibility() != View.VISIBLE) {
                        String counter = "";
                        String name = extractChannelNameFromUrl(url);
                        if (!tvChannelList.isEmpty()) {
                            int matchIdx = -1;
                            String normKey = normalizeChannelKey(url);
                            if (currentTvChannelIndex >= 0 && currentTvChannelIndex < tvChannelList.size()
                                    && normalizeChannelKey(tvChannelList.get(currentTvChannelIndex).url).equals(normKey)) {
                                matchIdx = currentTvChannelIndex;
                            } else {
                                matchIdx = findTvChannelIndexByUrl(url);
                            }
                            if (matchIdx >= 0) {
                                TvChannelItem matched = tvChannelList.get(matchIdx);
                                counter = (matchIdx + 1) + "/" + tvChannelList.size();
                                if (matched.name != null && !matched.name.isEmpty()) {
                                    name = matched.name;
                                }
                            }
                        }
                        showTvZapCurtain(counter, name);
                    } else if (tvZapCurtain != null) {
                        handler.removeCallbacks(tvZapCurtainTimeoutRunnable);
                        handler.postDelayed(tvZapCurtainTimeoutRunnable, 9000L);
                    }
                    progressBar.setVisibility(View.GONE);
                } else {
                    tvZapModeActive = false;
                    tvZapDebouncePending = false;
                    pendingFallbackZapDelta = 0;
                    handler.removeCallbacks(tvZapNavigateRunnable);
                    hideTvZapCurtain(false);
                    if (verificationChallengeActive) {
                        mediaTransitionActive = false;
                        hideHomeBootCurtain(false);
                        progressBar.setVisibility(View.VISIBLE);
                    } else if (isTvDevice && isHomePageUrl(url)) {
                        mediaTransitionActive = false;
                        showHomeBootCurtain("Carregando...", 4500L);
                        progressBar.setVisibility(View.GONE);
                    } else if (mediaTransitionActive && (SystemClock.uptimeMillis() - mediaTransitionStartedMs) < 15000L) {
                        showHomeBootCurtain(
                                (mediaTransitionTitle == null || mediaTransitionTitle.isEmpty())
                                        ? "Abrindo vídeo..."
                                        : ("Carregando " + mediaTransitionTitle + "..."),
                                12000L);
                        progressBar.setVisibility(View.GONE);
                    } else if (!wasNavigatingBack && isTvDevice && isLikelyWatchPageUrl(url)) {
                        mediaTransitionActive = true;
                        mediaTransitionStartedMs = SystemClock.uptimeMillis();
                        mediaTransitionTitle = "";
                        showHomeBootCurtain("Abrindo vídeo...", 12000L);
                        progressBar.setVisibility(View.GONE);
                    } else if (!wasNavigatingBack && isTvDevice && isTvDirPage) {
                        mediaTransitionActive = true;
                        mediaTransitionStartedMs = SystemClock.uptimeMillis();
                        mediaTransitionTitle = "Canais TV";
                        showHomeBootCurtain("Carregando Canais TV...", 10000L);
                        progressBar.setVisibility(View.GONE);
                    } else if (wasNavigatingBack && isTvDevice
                            && homeBootCurtain != null && homeBootCurtain.getVisibility() == View.VISIBLE) {
                        mediaTransitionActive = false;
                        progressBar.setVisibility(View.GONE);
                    } else {
                        mediaTransitionActive = false;
                        hideHomeBootCurtain(false);
                        progressBar.setVisibility(View.VISIBLE);
                    }
                    scheduleHotReloadIfIdle();
                }
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                super.onPageCommitVisible(view, url);
                if ("about:blank".equalsIgnoreCase(url)) {
                    return;
                }
                Log.d("RcPerf", "pageCommitVisible +" + (SystemClock.uptimeMillis() - pageLoadStartMs) + "ms url=" + url);
                earlyViewportApplied = false;
                lastEarlyViewportTryMs = 0L;
                applyEarlyTvViewport(view, url);
                inspectPageAndSetupNavigation(view, url, false);
                if (!isHomePageUrl(url) && !mediaTransitionActive
                        && homeBootCurtain != null && homeBootCurtain.getVisibility() == View.VISIBLE) {
                    hideHomeBootCurtain(true);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if ("about:blank".equalsIgnoreCase(url)) {
                    if (webViewSuspendedForPlayback) {
                        handler.removeCallbacks(finalizeSuspendWebViewRunnable);
                        handler.post(finalizeSuspendWebViewRunnable);
                    }
                    return;
                }
                Log.d("RcPerf", "pageFinished +" + (SystemClock.uptimeMillis() - pageLoadStartMs) + "ms url=" + url);
                pageFinishedOnce = true;
                progressBar.setVisibility(View.GONE);
                if (isHomePageUrl(url)) {
                    if (view != null) {
                        try { view.clearHistory(); } catch (Exception ignored) {}
                    }
                    pageHistory.clear();
                    pageHistory.add(url);
                }
                if (!pageHadLoadError && !httpChallengeDetected && !verificationChallengeActive
                        && (errorOverlay == null || errorOverlay.getVisibility() != View.VISIBLE)
                        && !isCloudflareChallengeUrl(url)
                        && !isCloudflareChallengeTitle(view != null ? view.getTitle() : null)) {
                    String finishedOrigin = extractNormalizedRedeCanaisOrigin(url);
                    if (finishedOrigin != null) {
                        domainRecoveryExhausted = false;
                        rememberRedeCanaisOrigin(url);
                    }
                }
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        flushCookies();
                    }
                }, 1500L);
                if (!tvNavInstalledOnCurrentPage) {
                    inspectPageAndSetupNavigation(view, url, true);
                } else if (isTvDevice && !cursorMode && !userNavigatedOnCurrentPage
                        && !verificationChallengeActive && !httpChallengeDetected) {
                    final int seq = pageInspectSeq;
                    handler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (webView != null && !userNavigatedOnCurrentPage && !cursorMode
                                    && !verificationChallengeActive && !httpChallengeDetected
                                    && seq == pageInspectSeq) {
                                webView.evaluateJavascript("if (window.__rcTvNav) window.__rcTvNav.focusIfNone();", null);
                            }
                        }
                    }, 300L);
                }
                if (isTvDevice && (isTvChannelsUrl(url) || tvZapModeActive)) {
                    view.evaluateJavascript("if (window.__rcTvNav && window.__rcTvNav.syncChannels) window.__rcTvNav.syncChannels();", null);
                }
                view.evaluateJavascript("if (window.__rcTvNav && window.__rcTvNav.refreshContinueWatching) window.__rcTvNav.refreshContinueWatching();", null);
                boolean tvCurtainUp = (tvZapCurtain != null && tvZapCurtain.getVisibility() == View.VISIBLE);
                if ((isTvDevice || mediaTransitionActive) && !isHomePageUrl(url)) {
                    if (mediaTransitionActive || tvZapModeActive || tvCurtainUp) {
                        if (tvNavInstalledOnCurrentPage) {
                            checkPlayerFullscreen();
                        } else {
                            handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
                            handler.postDelayed(mediaTransitionWebFallbackRunnable, 1500L);
                        }
                    } else {
                        hideHomeBootCurtain(false);
                    }
                } else {
                    mediaTransitionActive = false;
                    handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
                    handler.postDelayed(homeBootCurtainTimeoutRunnable, 1200L);
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request != null && request.isForMainFrame()
                        && errorResponse != null) {
                    int statusCode = errorResponse.getStatusCode();
                    if (statusCode == 403 || statusCode == 503) {
                        Map<String, String> respHeaders = errorResponse.getResponseHeaders();
                        boolean isCloudflare = false;
                        if (respHeaders != null) {
                            for (Map.Entry<String, String> entry : respHeaders.entrySet()) {
                                String k = entry.getKey() != null ? entry.getKey().toLowerCase() : "";
                                String v = entry.getValue() != null ? entry.getValue().toLowerCase() : "";
                                if ("cf-mitigated".equals(k) || "cf-ray".equals(k)
                                        || ("server".equals(k) && v.contains("cloudflare"))) {
                                    isCloudflare = true;
                                    break;
                                }
                            }
                        }
                        if (isCloudflare) {
                            httpChallengeDetected = true;
                            enterVerificationMode();
                            return;
                        }
                    }
                    if (statusCode == 429) {
                        pageHadLoadError = true;
                        showErrorOverlay("Muitas requisições seguidas no servidor (Erro 1015 / HTTP 429).\nAguarde cerca de 30 segundos e toque em Tentar novamente.");
                        return;
                    }
                    if (statusCode >= 500) {
                        pageHadLoadError = true;
                        String errMsg = "O site parece fora do ar no momento (erro HTTP "
                                + statusCode + ").\nTente novamente ou busque o novo endereço no Google.";
                        String failUrl = request.getUrl() != null ? request.getUrl().toString() : null;
                        if (!tryAutoRecoverDomain(failUrl, errMsg)) {
                            showErrorOverlay(errMsg);
                        }
                    }
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request.isForMainFrame()) {
                    pageHadLoadError = true;
                    CharSequence desc = error != null ? error.getDescription() : "";
                    int code = error != null ? error.getErrorCode() : 0;
                    String errMsg = "Não foi possível carregar o site (" + desc + " / código " + code
                            + ").\nSe o site estiver fora do ar, busque o novo endereço no Google.";
                    String failUrl = request.getUrl() != null ? request.getUrl().toString() : null;
                    if (!tryAutoRecoverDomain(failUrl, errMsg)) {
                        showErrorOverlay(errMsg);
                    }
                }
            }

            @SuppressWarnings("deprecation")
            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                    pageHadLoadError = true;
                    String errMsg = "Não foi possível carregar o site (" + description + " / código " + errorCode
                            + ").\nSe o site estiver fora do ar, busque o novo endereço no Google.";
                    if (!tryAutoRecoverDomain(failingUrl, errMsg)) {
                        showErrorOverlay(errMsg);
                    }
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                Log.w("RcWebView", "WebView render process gone; recovering without crashing app");
                if (view != null && view == webView) {
                    webView = null;
                    webViewSuspendedForPlayback = false;
                    loadingBlankForPlayback = false;
                    try {
                        if (rootLayout != null) {
                            rootLayout.removeView(view);
                        }
                    } catch (Throwable ignored) {}
                    try { view.destroy(); } catch (Throwable ignored) {}
                    if (!isPlaybackActive() && !isHostFinishing()) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (recreateWebViewIfNeeded() && webView != null) {
                                    String target = !pageHistory.isEmpty()
                                            ? pageHistory.get(pageHistory.size() - 1)
                                            : getStartUrl();
                                    webView.loadUrl(target);
                                }
                            }
                        });
                    }
                }
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress >= 10 && !earlyViewportApplied) {
                    applyEarlyTvViewport(view, view != null ? view.getUrl() : null);
                }
                if (newProgress >= 100 || pageFinishedOnce
                        || tvZapModeActive
                        || mediaTransitionActive
                        || (tvZapCurtain != null && tvZapCurtain.getVisibility() == View.VISIBLE)
                        || (homeBootCurtain != null && homeBootCurtain.getVisibility() == View.VISIBLE)) {
                    progressBar.setVisibility(View.GONE);
                } else {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                }
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                if (catalogFetcher != null) {
                    catalogFetcher.cancelPendingAndTrimMemory();
                }
                if (webView != null) {
                    try { webView.clearCache(false); } catch (Exception ignored) {}
                }
                mediaTransitionActive = false;
                handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
                hideHomeBootCurtain(false);
                if (!tvZapDebouncePending) {
                    hideTvZapCurtain(true);
                }
                customView = view;
                customViewCallback = callback;
                fullscreenContainer.removeAllViews();
                fullscreenContainer.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                fullscreenContainer.setVisibility(View.VISIBLE);
                webView.setVisibility(View.INVISIBLE);
                activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                enterImmersiveMode();
            }

            @Override
            public void onHideCustomView() {
                exitFullscreenVideo();
            }

            @Override
            public Bitmap getDefaultVideoPoster() {
                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            }
        });
    }

    private boolean isValidDirectVideoSrc(String url) {
        if (url == null || url.isEmpty()) return false;
        String lower = url.toLowerCase();
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false;
        if (lower.contains("/x/s/") || lower.startsWith("blob:")) return false;
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                || lower.endsWith(".webp") || lower.endsWith(".gif") || lower.endsWith(".vtt")
                || lower.endsWith(".srt") || lower.endsWith(".js") || lower.endsWith(".css")) {
            return false;
        }
        return true;
    }

    private boolean isNativeCompatSkippedFor(String url) {
        if (compatFailedPageSeq == pageInspectSeq) return true;
        if (skipNativeCompatForUrl != null && url != null && !url.isEmpty()) {
            if (normalizeUrl(url).equals(normalizeUrl(skipNativeCompatForUrl))) return true;
        }
        return false;
    }

    private void maybeCaptureDirectMediaUrl(final String reqUrl) {
        if (compatFailedPageSeq == pageInspectSeq) return;
        if (!isValidDirectVideoSrc(reqUrl)) return;
        String lower = reqUrl.toLowerCase();
        int q = lower.indexOf('?');
        String pathPart = (q >= 0) ? lower.substring(0, q) : lower;
        if (!pathPart.endsWith(".mp4") && !pathPart.endsWith(".m3u8")) return;

        lastInterceptedMediaUrl = reqUrl;
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (isHostFinishing() || nativeVideoOverlay == null) return;
                if (!playerFullscreen || compatLaunching || nativeVideoOverlay.isActive()) return;
                String pageUrl = (webView != null && webView.getUrl() != null) ? webView.getUrl() : getStartUrl();
                if (isNativeCompatSkippedFor(pageUrl)) return;
                String title = (webView != null && webView.getTitle() != null) ? webView.getTitle() : "";
                String cookies = CookieManager.getInstance().getCookie(pageUrl);
                startResolvedCompatPlayback(reqUrl, null, pageUrl, title, cachedUserAgent, cookies);
            }
        });
    }

    private class CompatBridge {
        @JavascriptInterface
        public void smoothScrollTo(final float cssTargetY, final float cssViewportWidth, final float cssDocHeight) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (isHostFinishing() || webView == null || playerFullscreen || cursorMode || verificationChallengeActive) return;
                    startNativeSmoothScroll(cssTargetY, cssViewportWidth, cssDocHeight);
                }
            });
        }

        @JavascriptInterface
        public void cancelSmoothScroll() {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    cancelNativeSmoothScroll();
                }
            });
        }

        @JavascriptInterface
        public void syncTvChannels(final String jsonList, final int currentIdx) {
            if (jsonList == null || jsonList.isEmpty()) return;
            final ArrayList<TvChannelItem> parsed = new ArrayList<TvChannelItem>();
            try {
                JSONArray arr = new JSONArray(jsonList);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj == null) continue;
                    String href = obj.optString("href", "").trim();
                    if (!href.startsWith("http://") && !href.startsWith("https://")) continue;
                    String name = obj.optString("name", "").trim();
                    parsed.add(new TvChannelItem(href, name));
                }
            } catch (Exception e) {
                return;
            }
            if (parsed.size() < 2) return;
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (isHostFinishing()) return;
                    boolean replaced = false;
                    if (tvChannelList.isEmpty() || parsed.size() >= tvChannelList.size()) {
                        tvChannelList.clear();
                        tvChannelList.addAll(parsed);
                        replaced = true;
                    }
                    if (!tvZapDebouncePending && !zappingTvChannel) {
                        int resolvedIdx = (webView != null) ? findTvChannelIndexByUrl(webView.getUrl()) : -1;
                        if (resolvedIdx < 0 && replaced && currentIdx >= 0 && currentIdx < tvChannelList.size()) {
                            resolvedIdx = currentIdx;
                        }
                        if (resolvedIdx >= 0) {
                            currentTvChannelIndex = resolvedIdx;
                        }
                    }
                    if (pendingFallbackZapDelta != 0 && tvChannelList.size() >= 2) {
                        int delta = pendingFallbackZapDelta;
                        pendingFallbackZapDelta = 0;
                        zapTvChannel(delta);
                    }
                }
            });
        }

        @JavascriptInterface
        public void launchCompatPlayer(final String videoSrc, final String dataAntigoPath,
                                       final String iframeSrc, final String pageUrl, final String title) {
            final String ua = cachedUserAgent;
            final String cookies = CookieManager.getInstance().getCookie(pageUrl != null ? pageUrl : getStartUrl());
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (isHostFinishing() || nativeVideoOverlay == null || tvZapDebouncePending) return;
                    if (isNativeCompatSkippedFor(pageUrl)) {
                        compatLaunching = false;
                        mediaTransitionActive = false;
                        handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
                        hideHomeBootCurtain(false);
                        if (webView != null) {
                            webView.evaluateJavascript("if (window.__rcTvNav && window.__rcTvNav.onCompatAttemptFailed) window.__rcTvNav.onCompatAttemptFailed();", null);
                        }
                        return;
                    }
                    if (nativeVideoOverlay.isActive() && !compatLaunching) return;
                    handler.removeCallbacks(tvZapWebRevealRunnable);
                    handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
                    cancelNativeSmoothScroll();
                    final int seq = ++compatLaunchSeq;
                    compatLaunching = true;
                    stopCursorMovement();
                    handler.removeCallbacks(playerCursorAutoHideRunnable);
                    if (cursorOverlay != null) cursorOverlay.setCursorVisible(false);
                    activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    enterImmersiveMode();
                    boolean hasFastSource = (dataAntigoPath != null && !dataAntigoPath.isEmpty())
                            || (iframeSrc != null && (iframeSrc.contains("/x/v/") || iframeSrc.contains("/x/p/")))
                            || isValidDirectVideoSrc(videoSrc)
                            || isValidDirectVideoSrc(lastInterceptedMediaUrl);
                    if (hasFastSource) {
                        nativeVideoOverlay.beginLoading(title);
                    } else if (isTvDevice && !isTvChannelsUrl(pageUrl) && !tvZapModeActive
                            && (homeBootCurtain == null || homeBootCurtain.getVisibility() != View.VISIBLE)) {
                        mediaTransitionActive = true;
                        mediaTransitionStartedMs = SystemClock.uptimeMillis();
                        showHomeBootCurtain("Abrindo vídeo...", 12000L);
                    }
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            resolveAndStartNativeCompat(seq, videoSrc, dataAntigoPath, iframeSrc, pageUrl, title, ua, cookies);
                        }
                    }).start();
                }
            });
        }

        @JavascriptInterface
        public String getWatchHistoryJson() {
            return (watchHistoryStore != null) ? watchHistoryStore.toJsonString() : "[]";
        }

        @JavascriptInterface
        public int getResumePositionMs(final String pageUrl) {
            if (watchHistoryStore == null || pageUrl == null || pageUrl.isEmpty() || isTvChannelsUrl(pageUrl)) {
                return 0;
            }
            return watchHistoryStore.getResumePositionMs(pageUrl);
        }

        @JavascriptInterface
        public void removeWatchHistory(final String urlOrKey) {
            if (watchHistoryStore != null && urlOrKey != null) {
                watchHistoryStore.remove(urlOrKey);
            }
        }

        @JavascriptInterface
        public void setPendingWatchMeta(final String title, final String poster) {
            pendingWatchTitle = (title != null) ? title.trim() : "";
            pendingWatchPoster = (poster != null) ? poster.trim() : "";
            pendingWatchMediaId = "";
            pendingWatchMediaType = "";
            pendingWatchYear = "";
            pendingWatchBaseTitle = pendingWatchTitle;
            pendingWatchSetAtMs = SystemClock.uptimeMillis();
        }

        @JavascriptInterface
        public void setPendingWatchMetaEx(final String title, final String poster,
                                          final String mediaId, final String mediaType, final String year) {
            pendingWatchTitle = (title != null) ? title.trim() : "";
            pendingWatchPoster = (poster != null) ? poster.trim() : "";
            pendingWatchMediaId = (mediaId != null) ? mediaId.trim() : "";
            pendingWatchMediaType = (mediaType != null) ? mediaType.trim() : "";
            pendingWatchYear = (year != null) ? year.trim() : "";
            pendingWatchBaseTitle = pendingWatchTitle;
            pendingWatchSetAtMs = SystemClock.uptimeMillis();
        }

        @JavascriptInterface
        public void setEpisodeQueue(final String json, final int currentIndex) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    episodeQueue.clear();
                    currentEpisodeIndex = -1;
                    nextEpisodeHintUrl = "";
                    nextEpisodeHintTitle = "";
                    if (json == null || json.isEmpty()) return;
                    try {
                        org.json.JSONArray arr = new org.json.JSONArray(json);
                        for (int i = 0; i < arr.length(); i++) {
                            org.json.JSONObject o = arr.optJSONObject(i);
                            if (o == null) continue;
                            String u = o.optString("url", "").trim();
                            String t = o.optString("title", "").trim();
                            if (!u.isEmpty()) {
                                episodeQueue.add(new EpisodeItem(u, t.isEmpty() ? ("Episódio " + (episodeQueue.size() + 1)) : t));
                            }
                        }
                        if (currentIndex >= 0 && currentIndex < episodeQueue.size()) {
                            currentEpisodeIndex = currentIndex;
                        }
                        if (watchHistoryStore != null && arr.length() >= 2) {
                            String seriesName = (pendingWatchBaseTitle != null && !pendingWatchBaseTitle.isEmpty())
                                    ? pendingWatchBaseTitle : pendingWatchTitle;
                            String posterHint = (currentWatchPoster != null && !currentWatchPoster.isEmpty())
                                    ? currentWatchPoster : pendingWatchPoster;
                            watchHistoryStore.saveEpisodeQueue(arr, seriesName, posterHint);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        @JavascriptInterface
        public void setNextEpisodeHint(final String nextUrl, final String nextTitle) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    nextEpisodeHintUrl = (nextUrl != null) ? nextUrl.trim() : "";
                    nextEpisodeHintTitle = (nextTitle != null) ? nextTitle.trim() : "";
                    if (watchHistoryStore != null && !nextEpisodeHintUrl.isEmpty()
                            && currentWatchUrl != null && !currentWatchUrl.isEmpty()) {
                        String seriesName = (pendingWatchBaseTitle != null && !pendingWatchBaseTitle.isEmpty())
                                ? pendingWatchBaseTitle : pendingWatchTitle;
                        String posterHint = (currentWatchPoster != null && !currentWatchPoster.isEmpty())
                                ? currentWatchPoster : pendingWatchPoster;
                        watchHistoryStore.saveSingleNextEpisode(
                                currentWatchUrl, nextEpisodeHintUrl, nextEpisodeHintTitle, seriesName, posterHint);
                    }
                }
            });
        }

        @JavascriptInterface
        public void setCurrentPageMeta(final String pageUrl, final String title, final String poster, final boolean isHome) {
            if (isHome) {
                currentWatchUrl = "";
                currentWatchTitle = "";
                currentWatchPoster = "";
                pendingWatchMediaId = "";
                pendingWatchMediaType = "";
                pendingWatchYear = "";
                pendingWatchBaseTitle = "";
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        episodeQueue.clear();
                        currentEpisodeIndex = -1;
                        nextEpisodeHintUrl = "";
                        nextEpisodeHintTitle = "";
                    }
                });
                return;
            }
            currentWatchUrl = (pageUrl != null) ? pageUrl.trim() : "";
            String cleanTitle = (title != null) ? title.trim() : "";
            String cleanPoster = (poster != null) ? poster.trim() : "";
            boolean hasFreshPending = !pendingWatchTitle.isEmpty()
                    && (SystemClock.uptimeMillis() - pendingWatchSetAtMs) < 90000L;
            currentWatchTitle = !cleanTitle.isEmpty() ? cleanTitle : pendingWatchTitle;
            if (hasFreshPending && !pendingWatchPoster.isEmpty()) {
                currentWatchPoster = pendingWatchPoster;
            } else {
                currentWatchPoster = cleanPoster;
                if (!cleanPoster.isEmpty()) {
                    pendingWatchPoster = cleanPoster;
                }
            }
        }

        @JavascriptInterface
        public void reportWebVideoProgress(final String pageUrl, final String title, final String poster,
                                           final long positionMs, final long durationMs) {
            if (watchHistoryStore == null || pageUrl == null || pageUrl.isEmpty()
                    || isTvChannelsUrl(pageUrl) || tvZapModeActive) {
                return;
            }
            String safeTitle = (title != null && !title.trim().isEmpty()) ? title.trim() : currentWatchTitle;
            String safePoster = (poster != null && !poster.trim().isEmpty()) ? poster.trim() : currentWatchPoster;
            watchHistoryStore.recordProgress(pageUrl, safeTitle, safePoster, positionMs, durationMs);
        }

        @JavascriptInterface
        public void fetchStremioCatalog(final String rowId, final String primaryUrl, final String fallbackUrl) {
            if (catalogFetcher == null || rowId == null) return;
            if (isPlaybackActive() || webViewSuspendedForPlayback) return;
            final int reqPageSeq = pageInspectSeq;
            catalogFetcher.fetchAsync(rowId, primaryUrl, fallbackUrl, new CatalogFetcher.Callback() {
                @Override
                public void onResult(final String id, final String metasJson) {
                    handler.post(new Runnable() {
                        private int deferCount = 0;

                        @Override
                        public void run() {
                            if (isHostFinishing() || webView == null) return;
                            if (reqPageSeq != pageInspectSeq || isPlaybackActive() || webViewSuspendedForPlayback) return;
                            long sinceInput = SystemClock.uptimeMillis() - lastUserInputMs;
                            if ((dpadEvalInFlight || sinceInput < 120L) && deferCount < 4) {
                                deferCount++;
                                handler.postDelayed(this, 90L);
                                return;
                            }
                            String js = "if (window.__rcTvNav && window.__rcTvNav.onCatalogData) window.__rcTvNav.onCatalogData("
                                    + JSONObject.quote(id != null ? id : "")
                                    + ","
                                    + JSONObject.quote(metasJson != null ? metasJson : "[]")
                                    + ");";
                            webView.evaluateJavascript(js, null);
                        }
                    });
                }
            });
        }

        @JavascriptInterface
        public void releaseHomeResources() {
            if (catalogFetcher != null) {
                catalogFetcher.cancelPendingAndTrimMemory();
            }
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (!isHostFinishing() && webView != null) {
                        try { webView.clearCache(false); } catch (Exception ignored) {}
                    }
                }
            });
        }

        @JavascriptInterface
        public void beginMediaTransition(final String title) {
            if (catalogFetcher != null) {
                catalogFetcher.cancelPendingAndTrimMemory();
            }
            final String clean = (title != null) ? title.trim() : "";
            mediaTransitionTitle = clean;
            mediaTransitionStartedMs = SystemClock.uptimeMillis();
            mediaTransitionActive = true;
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (isHostFinishing()) return;
                    if (webView != null) {
                        try { webView.clearCache(false); } catch (Exception ignored) {}
                    }
                    handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
                    showHomeBootCurtain(
                            clean.isEmpty() ? "Abrindo vídeo..." : ("Carregando " + clean + "..."),
                            12000L);
                }
            });
        }

        @JavascriptInterface
        public void onStremioHomeReady() {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (!mediaTransitionActive) {
                        hideHomeBootCurtain(true);
                    }
                }
            });
        }

        @JavascriptInterface
        public String getWatchThresholdsJson() {
            return (watchHistoryStore != null)
                    ? watchHistoryStore.getThresholdsJson()
                    : "{\"minMinutes\":0,\"completePct\":0}";
        }

        @JavascriptInterface
        public void setWatchThresholds(final int minMinutes, final int completePct) {
            if (watchHistoryStore != null) {
                watchHistoryStore.setThresholds(minMinutes, completePct);
            }
        }

        @JavascriptInterface
        public void clearWatchHistory() {
            if (watchHistoryStore != null) {
                watchHistoryStore.clearAll();
            }
        }

        @JavascriptInterface
        public void clearCatalogCache() {
            if (catalogFetcher != null) {
                catalogFetcher.clearCache();
            }
        }

        @JavascriptInterface
        public String getOtaVersionLabel() {
            return "Web v" + (otaConfig != null ? otaConfig.webVersion : 0);
        }

        @JavascriptInterface
        public boolean isMobileDevice() {
            return !isTvDevice;
        }

        @JavascriptInterface
        public void showSoftKeyboard() {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (isHostFinishing() || webView == null) return;
                    try {
                        webView.requestFocus();
                        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (imm != null) {
                            imm.showSoftInput(webView, InputMethodManager.SHOW_IMPLICIT);
                        }
                    } catch (Exception ignored) {
                    }
                }
            });
        }

        @JavascriptInterface
        public void hideSoftKeyboard() {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (isHostFinishing() || webView == null) return;
                    try {
                        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (imm != null) {
                            imm.hideSoftInputFromWindow(webView.getWindowToken(), 0);
                        }
                    } catch (Exception ignored) {
                    }
                }
            });
        }
    }

    private void resolveAndStartNativeCompat(final int seq, String videoSrc, String dataAntigoPath,
                                             String iframeSrc, final String pageUrl, final String title,
                                             final String ua, final String cookies) {
        ArrayList<String> candidates = new ArrayList<String>();

        if (dataAntigoPath != null && !dataAntigoPath.isEmpty()) {
            try {
                String fullAntigo = dataAntigoPath.startsWith("http")
                        ? dataAntigoPath
                        : resolveAbsoluteUrl(pageUrl, dataAntigoPath);
                String direct = fetchDirectMediaUrlFromPlayerPage(fullAntigo, pageUrl, ua, cookies, 1);
                if (isValidDirectVideoSrc(direct)) {
                    candidates.add(direct);
                }
            } catch (Exception e) {
                Log.w("RedeCanaisCompat", "data-antigo fetch failed", e);
            }
        }

        if (iframeSrc != null && !iframeSrc.isEmpty() && !"about:blank".equalsIgnoreCase(iframeSrc)
                && !iframeSrc.equals(dataAntigoPath)) {
            try {
                String fullIframe = iframeSrc.startsWith("http")
                        ? iframeSrc
                        : resolveAbsoluteUrl(pageUrl, iframeSrc);
                String lowIframe = fullIframe.toLowerCase();
                if (lowIframe.contains("/x/v/") || lowIframe.contains("/x/p/")) {
                    if (candidates.isEmpty()) {
                        ArrayList<String> xvUrls = resolveXvMediaUrls(fullIframe, pageUrl, ua, cookies);
                        for (int xi = 0; xi < xvUrls.size(); xi++) {
                            String u = xvUrls.get(xi);
                            if (isValidDirectVideoSrc(u) && !candidates.contains(u)) {
                                candidates.add(u);
                            }
                        }
                    }
                } else {
                    String directIframe = fetchDirectMediaUrlFromPlayerPage(fullIframe, pageUrl, ua, cookies, 1);
                    if (isValidDirectVideoSrc(directIframe) && !candidates.contains(directIframe)) {
                        candidates.add(directIframe);
                    }
                }
            } catch (Exception e) {
                Log.w("RedeCanaisCompat", "iframeSrc fetch failed", e);
            }
        }

        if (isValidDirectVideoSrc(videoSrc) && !candidates.contains(videoSrc)) {
            candidates.add(videoSrc);
        }

        String intercepted = lastInterceptedMediaUrl;
        if (isValidDirectVideoSrc(intercepted) && !candidates.contains(intercepted)) {
            candidates.add(intercepted);
        }

        final String primary = candidates.size() > 0 ? candidates.get(0) : null;
        final String backup = candidates.size() > 1 ? candidates.get(1) : null;

        handler.post(new Runnable() {
            @Override
            public void run() {
                if (isHostFinishing() || nativeVideoOverlay == null || seq != compatLaunchSeq) return;
                compatLaunching = false;
                if (primary == null || primary.isEmpty()) {
                    compatFailedPageSeq = pageInspectSeq;
                    if (pageUrl != null && !pageUrl.isEmpty()) {
                        skipNativeCompatForUrl = pageUrl;
                    }
                    nativeVideoOverlay.cancelWithoutClosingPage();
                    resumeWebViewAfterNativePlayback();
                    if (mediaTransitionActive) {
                        handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
                        handler.postDelayed(mediaTransitionWebFallbackRunnable, 1200L);
                    }
                    if (webView != null) {
                        webView.evaluateJavascript("if (window.__rcTvNav && window.__rcTvNav.onCompatAttemptFailed) window.__rcTvNav.onCompatAttemptFailed();", null);
                    }
                    return;
                }
                startResolvedCompatPlayback(primary, backup, pageUrl, title, ua, cookies);
            }
        });
    }

    private void startResolvedCompatPlayback(String primary, String backup, String pageUrl,
                                             String title, String ua, String cookies) {
        if (isHostFinishing() || nativeVideoOverlay == null) return;
        handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
        if (catalogFetcher != null) {
            catalogFetcher.cancelPendingAndTrimMemory();
        }
        Map<String, String> headers = new HashMap<String, String>();
        if (ua != null && !ua.isEmpty()) headers.put("User-Agent", ua);
        String originRef = getStartUrl();
        if (!originRef.endsWith("/")) originRef = originRef + "/";
        String pageHost = "";
        String mediaHost = "";
        try {
            Uri u = Uri.parse(pageUrl);
            if (u.getScheme() != null && u.getHost() != null) {
                pageHost = u.getHost().toLowerCase();
                originRef = u.getScheme() + "://" + u.getHost() + "/";
            }
        } catch (Exception ignored) {}
        try {
            Uri mu = Uri.parse(primary);
            if (mu != null && mu.getHost() != null) {
                mediaHost = mu.getHost().toLowerCase();
            }
        } catch (Exception ignored) {}
        headers.put("Referer", originRef);
        // Never send redecanais.am Cloudflare cookies to a separate CDN host (e.g. cnn.redec.blog)
        if (cookies != null && !cookies.isEmpty() && !mediaHost.isEmpty() && mediaHost.equals(pageHost)) {
            headers.put("Cookie", cookies);
        }

        stopCursorMovement();
        handler.removeCallbacks(playerCursorAutoHideRunnable);
        if (cursorOverlay != null) cursorOverlay.setCursorVisible(false);
        activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        enterImmersiveMode();
        final int launchSeq = compatLaunchSeq;
        currentWatchUrl = (pageUrl != null) ? pageUrl : "";
        boolean hasFreshPending = !pendingWatchTitle.isEmpty()
                && (SystemClock.uptimeMillis() - pendingWatchSetAtMs) < 90000L;
        if (title != null && !title.trim().isEmpty()) {
            currentWatchTitle = title.trim();
        } else if (hasFreshPending) {
            currentWatchTitle = pendingWatchTitle;
        }
        if (hasFreshPending && !pendingWatchPoster.isEmpty()) {
            currentWatchPoster = pendingWatchPoster;
        }
        final boolean isLiveTv = tvZapModeActive || isTvChannelsUrl(pageUrl);
        final int resumeMs = (watchHistoryStore != null && pageUrl != null && !isLiveTv)
                ? watchHistoryStore.getResumePositionMs(pageUrl) : 0;

        String rawEffectiveSubTitle = !currentWatchTitle.isEmpty() ? currentWatchTitle : (title != null ? title : "");
        if (!isLiveTv && SubtitleManager.isGenericTitle(rawEffectiveSubTitle)
                && pendingWatchBaseTitle != null && !pendingWatchBaseTitle.trim().isEmpty()) {
            rawEffectiveSubTitle = pendingWatchBaseTitle.trim() + " \u2022 " + rawEffectiveSubTitle;
        }
        final String effectiveSubTitle = rawEffectiveSubTitle;
        String resolvedMediaIdTmp = "";
        String resolvedMediaTypeTmp = "";
        String resolvedYearTmp = "";
        if (!isLiveTv && !pendingWatchMediaId.isEmpty()) {
            boolean matchesBase = false;
            if (!pendingWatchBaseTitle.isEmpty() && !effectiveSubTitle.isEmpty()) {
                String lowBase = pendingWatchBaseTitle.toLowerCase(java.util.Locale.US);
                String lowCur = effectiveSubTitle.toLowerCase(java.util.Locale.US);
                matchesBase = lowCur.contains(lowBase) || lowBase.contains(lowCur);
            }
            boolean genericCurrent = SubtitleManager.isGenericTitle(currentWatchTitle.isEmpty() ? title : currentWatchTitle);
            boolean isEpUrlOrTitle = SubtitleManager.parseEpisode(pageUrl, effectiveSubTitle).isSeries;
            boolean typeConflict = isEpUrlOrTitle && "movie".equalsIgnoreCase(pendingWatchMediaType);
            if (!typeConflict && (hasFreshPending || matchesBase || genericCurrent)) {
                resolvedMediaIdTmp = pendingWatchMediaId;
                resolvedMediaTypeTmp = pendingWatchMediaType;
                resolvedYearTmp = pendingWatchYear;
            }
        }
        final String resolvedMediaId = resolvedMediaIdTmp;
        final String resolvedMediaType = resolvedMediaTypeTmp;
        final String resolvedYear = resolvedYearTmp;
        final String fPrimary = primary;
        final String fBackup = backup;
        final String fTitle = title;
        final String fPageUrl = pageUrl;
        final Map<String, String> fHeaders = headers;

        final boolean[] started = new boolean[]{false};
        final Runnable launchOverlayNow = new Runnable() {
            @Override
            public void run() {
                if (started[0] || isHostFinishing() || nativeVideoOverlay == null || launchSeq != compatLaunchSeq) {
                    return;
                }
                started[0] = true;
                EpisodeItem nextEp = isLiveTv ? null : resolveNextEpisodeForUrl(fPageUrl);
                nativeVideoOverlay.setNextEpisodeInfo(nextEp != null ? nextEp.title : null);
                if (!isLiveTv || tvChannelList.size() >= 2) {
                    suspendWebViewForNativePlayback();
                }
                nativeVideoOverlay.startPlayback(
                        fPrimary, fBackup, fTitle, fHeaders, resumeMs,
                        fPageUrl, effectiveSubTitle, resolvedMediaId, resolvedMediaType, resolvedYear, !isLiveTv);
            }
        };

        if (webView != null && !webViewSuspendedForPlayback) {
            handler.postDelayed(launchOverlayNow, 140L);
            webView.evaluateJavascript(
                    "if (window.__rcTvNav && window.__rcTvNav.stopWebPlayer) window.__rcTvNav.stopWebPlayer();",
                    new ValueCallback<String>() {
                        @Override
                        public void onReceiveValue(String value) {
                            handler.removeCallbacks(launchOverlayNow);
                            launchOverlayNow.run();
                        }
                    });
        } else {
            launchOverlayNow.run();
        }
    }

    private static String normalizeEpisodeUrl(String url) {
        if (url == null) return "";
        String s = url.trim().toLowerCase(java.util.Locale.US);
        int hash = s.indexOf('#');
        if (hash >= 0) s = s.substring(0, hash);
        int q = s.indexOf('?');
        if (q >= 0) s = s.substring(0, q);
        if (s.startsWith("https://")) s = s.substring(8);
        else if (s.startsWith("http://")) s = s.substring(7);
        if (s.startsWith("www.")) s = s.substring(4);
        int slash = s.indexOf('/');
        if (slash >= 0) s = s.substring(slash);
        while (s.endsWith("/") && s.length() > 1) s = s.substring(0, s.length() - 1);
        return s;
    }

    private EpisodeItem resolveNextEpisodeForUrl(String pageUrl) {
        String normCur = normalizeEpisodeUrl(pageUrl);
        if (!episodeQueue.isEmpty()) {
            if (!normCur.isEmpty()) {
                for (int i = 0; i < episodeQueue.size(); i++) {
                    if (normCur.equals(normalizeEpisodeUrl(episodeQueue.get(i).url))) {
                        currentEpisodeIndex = i;
                        break;
                    }
                }
            }
            if (currentEpisodeIndex >= 0 && currentEpisodeIndex + 1 < episodeQueue.size()) {
                return episodeQueue.get(currentEpisodeIndex + 1);
            }
        }
        if (nextEpisodeHintUrl != null && !nextEpisodeHintUrl.isEmpty()) {
            if (normCur.isEmpty() || !normCur.equals(normalizeEpisodeUrl(nextEpisodeHintUrl))) {
                String lbl = (nextEpisodeHintTitle != null && !nextEpisodeHintTitle.isEmpty())
                        ? nextEpisodeHintTitle : "Próximo Episódio";
                return new EpisodeItem(nextEpisodeHintUrl, lbl);
            }
        }
        if (watchHistoryStore != null && pageUrl != null && !pageUrl.isEmpty()) {
            org.json.JSONObject saved = watchHistoryStore.getNextEpisodeInfo(pageUrl);
            if (saved != null) {
                String savedNextUrl = saved.optString("nextUrl", "").trim();
                String savedNextTitle = saved.optString("nextTitle", "").trim();
                String savedSeries = saved.optString("seriesTitle", "").trim();
                String savedPoster = saved.optString("poster", "").trim();
                if (!savedSeries.isEmpty() && (pendingWatchBaseTitle == null || pendingWatchBaseTitle.isEmpty())) {
                    pendingWatchBaseTitle = savedSeries;
                }
                if (!savedPoster.isEmpty() && (currentWatchPoster == null || currentWatchPoster.isEmpty())) {
                    currentWatchPoster = savedPoster;
                }
                if (!savedNextUrl.isEmpty() && (normCur.isEmpty() || !normCur.equals(normalizeEpisodeUrl(savedNextUrl)))) {
                    return new EpisodeItem(savedNextUrl, savedNextTitle.isEmpty() ? "Próximo Episódio" : savedNextTitle);
                }
            }
        }
        return null;
    }

    private String formatEpisodeDisplayTitle(String epTitle) {
        String cleanEp = (epTitle != null) ? epTitle.trim() : "";
        String base = (pendingWatchBaseTitle != null) ? pendingWatchBaseTitle.trim() : "";
        if (!base.isEmpty() && !cleanEp.isEmpty()) {
            String lowEp = cleanEp.toLowerCase(java.util.Locale.US);
            String lowBase = base.toLowerCase(java.util.Locale.US);
            if (!lowEp.contains(lowBase)) {
                return base + " \u2022 " + cleanEp;
            }
        }
        return !cleanEp.isEmpty() ? cleanEp : base;
    }

    private void playNextEpisodeNow() {
        if (isHostFinishing() || nativeVideoOverlay == null) return;
        EpisodeItem next = resolveNextEpisodeForUrl(currentWatchUrl);
        if (next == null || next.url == null || next.url.isEmpty()) return;

        String displayNextTitle = formatEpisodeDisplayTitle(next.title);
        if (watchHistoryStore != null && currentWatchUrl != null && !currentWatchUrl.isEmpty()
                && !isTvChannelsUrl(currentWatchUrl) && !tvZapModeActive) {
            String posterToSave = (currentWatchPoster != null && !currentWatchPoster.isEmpty())
                    ? currentWatchPoster : pendingWatchPoster;
            watchHistoryStore.advanceToNextEpisode(currentWatchUrl, next.url, displayNextTitle, posterToSave);
        }

        if (!episodeQueue.isEmpty() && currentEpisodeIndex >= 0
                && currentEpisodeIndex + 1 < episodeQueue.size()
                && next == episodeQueue.get(currentEpisodeIndex + 1)) {
            currentEpisodeIndex++;
        } else {
            nextEpisodeHintUrl = "";
            nextEpisodeHintTitle = "";
        }

        compatLaunchSeq++;
        compatLaunching = true;
        mediaTransitionActive = true;
        mediaTransitionStartedMs = SystemClock.uptimeMillis();
        mediaTransitionTitle = next.title;
        lastInterceptedMediaUrl = null;
        pendingWatchTitle = next.title;
        pendingWatchSetAtMs = SystemClock.uptimeMillis();

        nativeVideoOverlay.setNextEpisodeInfo(null);
        nativeVideoOverlay.beginLoading(next.title);

        if (!pageHistory.isEmpty()) {
            pageHistory.set(pageHistory.size() - 1, next.url);
        } else {
            pageHistory.add(next.url);
        }

        resumeWebViewAfterNativePlayback();
        if (webView != null) {
            webView.loadUrl(next.url);
        }
    }

    private String resolveAbsoluteUrl(String baseUrl, String relPath) {
        String start = getStartUrl();
        try {
            Uri base = Uri.parse(baseUrl != null ? baseUrl : start);
            if (relPath.startsWith("//")) {
                return base.getScheme() + ":" + relPath;
            }
            String origin = base.getScheme() + "://" + base.getAuthority();
            return relPath.startsWith("/") ? (origin + relPath) : (origin + "/" + relPath);
        } catch (Exception e) {
            return start + (relPath.startsWith("/") ? relPath : ("/" + relPath));
        }
    }

    private String extractOrigin(String rawUrl) {
        try {
            Uri u = Uri.parse(rawUrl);
            if (u != null && u.getScheme() != null && u.getAuthority() != null) {
                return u.getScheme() + "://" + u.getAuthority();
            }
        } catch (Exception ignored) {
        }
        return getStartUrl();
    }

    private String extractPtokFromUrl(String url) {
        if (url == null || url.isEmpty()) return null;
        Matcher m = XV_PTOK_PATTERN.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    private String mergeCookieHeader(String baseCookies, List<String> setCookies) {
        if (setCookies == null || setCookies.isEmpty()) return baseCookies != null ? baseCookies : "";
        Map<String, String> map = new HashMap<String, String>();
        if (baseCookies != null && !baseCookies.isEmpty()) {
            String[] parts = baseCookies.split(";");
            for (int i = 0; i < parts.length; i++) {
                String p = parts[i].trim();
                int eq = p.indexOf('=');
                if (eq > 0) {
                    map.put(p.substring(0, eq).trim(), p.substring(eq + 1).trim());
                }
            }
        }
        for (int i = 0; i < setCookies.size(); i++) {
            String sc = setCookies.get(i);
            if (sc == null) continue;
            int semi = sc.indexOf(';');
            String pair = (semi >= 0 ? sc.substring(0, semi) : sc).trim();
            int eq = pair.indexOf('=');
            if (eq > 0) {
                map.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : map.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.toString();
    }

    private String fetchFreshRcSessionCookies(String origin, String referer, String ua, String existingCookies) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(origin + "/s.php");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setInstanceFollowRedirects(false);
            if (ua != null && !ua.isEmpty()) conn.setRequestProperty("User-Agent", ua);
            if (referer != null && !referer.isEmpty()) conn.setRequestProperty("Referer", referer);
            if (existingCookies != null && !existingCookies.isEmpty()) conn.setRequestProperty("Cookie", existingCookies);
            conn.getResponseCode();
            Map<String, List<String>> hdrs = conn.getHeaderFields();
            List<String> setCookies = null;
            if (hdrs != null) {
                for (Map.Entry<String, List<String>> e : hdrs.entrySet()) {
                    if (e.getKey() != null && "set-cookie".equalsIgnoreCase(e.getKey())) {
                        setCookies = e.getValue();
                        break;
                    }
                }
            }
            return mergeCookieHeader(existingCookies, setCookies);
        } catch (Exception e) {
            Log.w("RedeCanaisCompat", "Error fetching /s.php session cookie", e);
            return existingCookies != null ? existingCookies : "";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private ArrayList<String> resolveXvMediaUrls(String targetUrl, String referer, String ua, String cookies) {
        ArrayList<String> out = new ArrayList<String>();
        if (targetUrl == null || targetUrl.isEmpty()) return out;
        String origin = extractOrigin(targetUrl);
        String ptok = extractPtokFromUrl(targetUrl);
        String effCookies = cookies != null ? cookies : "";

        if (ptok == null || ptok.isEmpty()) {
            if (!effCookies.contains("rc_s=")) {
                effCookies = fetchFreshRcSessionCookies(origin, referer, ua, effCookies);
            }
            for (int attempt = 0; attempt < 2 && (ptok == null || ptok.isEmpty()); attempt++) {
                HttpURLConnection conn = null;
                try {
                    URL url = new URL(targetUrl);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    conn.setInstanceFollowRedirects(false);
                    if (ua != null && !ua.isEmpty()) conn.setRequestProperty("User-Agent", ua);
                    if (referer != null && !referer.isEmpty()) conn.setRequestProperty("Referer", referer);
                    if (effCookies != null && !effCookies.isEmpty()) conn.setRequestProperty("Cookie", effCookies);

                    int code = conn.getResponseCode();
                    if (code >= 300 && code < 400) {
                        String loc = conn.getHeaderField("Location");
                        ptok = extractPtokFromUrl(loc);
                    } else if ((code == 403 || code == 401) && attempt == 0) {
                        effCookies = fetchFreshRcSessionCookies(origin, referer, ua, effCookies);
                    } else if (code >= 200 && code < 300) {
                        ptok = extractPtokFromUrl(conn.getURL() != null ? conn.getURL().toString() : null);
                    }
                } catch (Exception e) {
                    Log.w("RedeCanaisCompat", "Error resolving /x/v/ redirect: " + targetUrl, e);
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }

        if (ptok == null || ptok.isEmpty()) return out;

        HttpURLConnection apiConn = null;
        try {
            URL apiUrl = new URL(origin + "/x/api/play/" + ptok);
            apiConn = (HttpURLConnection) apiUrl.openConnection();
            apiConn.setConnectTimeout(8000);
            apiConn.setReadTimeout(8000);
            apiConn.setInstanceFollowRedirects(true);
            if (ua != null && !ua.isEmpty()) apiConn.setRequestProperty("User-Agent", ua);
            apiConn.setRequestProperty("Referer", origin + "/");
            apiConn.setRequestProperty("Accept", "application/json, */*;q=0.8");
            if (effCookies != null && !effCookies.isEmpty()) apiConn.setRequestProperty("Cookie", effCookies);

            BufferedReader reader = new BufferedReader(new InputStreamReader(apiConn.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
            reader.close();
            String body = sb.toString();

            try {
                JSONObject json = new JSONObject(body);
                String topSrc = json.optString("src", "");
                if (isValidDirectVideoSrc(topSrc) && !out.contains(topSrc)) {
                    out.add(topSrc);
                }
                JSONArray sources = json.optJSONArray("sources");
                if (sources != null) {
                    // Add matching audio track's cc backup before alternate audio tracks
                    for (int i = 0; i < sources.length(); i++) {
                        JSONObject item = sources.optJSONObject(i);
                        if (item == null) continue;
                        String sUrl = item.optString("src", "");
                        String ccUrl = item.optString("cc", "");
                        boolean sameTrack = (topSrc != null && !topSrc.isEmpty() && topSrc.equals(sUrl))
                                || (out.isEmpty() && "DUB".equalsIgnoreCase(item.optString("audio", "")));
                        if (sameTrack) {
                            if (isValidDirectVideoSrc(sUrl) && !out.contains(sUrl)) out.add(sUrl);
                            if (isValidDirectVideoSrc(ccUrl) && !out.contains(ccUrl)) out.add(ccUrl);
                        }
                    }
                    for (int i = 0; i < sources.length(); i++) {
                        JSONObject item = sources.optJSONObject(i);
                        if (item == null) continue;
                        String sUrl = item.optString("src", "");
                        if (isValidDirectVideoSrc(sUrl) && !out.contains(sUrl)) out.add(sUrl);
                    }
                }
            } catch (Exception ignoredJson) {
                Matcher m = DIRECT_MEDIA_URL_PATTERN.matcher(body);
                while (m.find()) {
                    String cand = m.group(0).replace("&amp;", "&");
                    if (isValidDirectVideoSrc(cand) && !out.contains(cand)) out.add(cand);
                }
            }
        } catch (Exception e) {
            Log.w("RedeCanaisCompat", "Error fetching /x/api/play/" + ptok, e);
        } finally {
            if (apiConn != null) apiConn.disconnect();
        }
        return out;
    }

    private String fetchDirectMediaUrlFromPlayerPage(String targetUrl, String referer, String ua, String cookies, int depth) {
        if (targetUrl != null) {
            String low = targetUrl.toLowerCase();
            if (low.contains("/x/v/") || low.contains("/x/p/")) {
                ArrayList<String> xvUrls = resolveXvMediaUrls(targetUrl, referer, ua, cookies);
                return xvUrls.isEmpty() ? null : xvUrls.get(0);
            }
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(targetUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);
            if (ua != null && !ua.isEmpty()) conn.setRequestProperty("User-Agent", ua);
            if (referer != null && !referer.isEmpty()) conn.setRequestProperty("Referer", referer);
            if (cookies != null && !cookies.isEmpty()) conn.setRequestProperty("Cookie", cookies);

            BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
            reader.close();
            String html = sb.toString();

            Matcher m = DIRECT_MEDIA_URL_PATTERN.matcher(html);
            while (m.find()) {
                String candidate = m.group(0).replace("&amp;", "&");
                if (isValidDirectVideoSrc(candidate)) {
                    return candidate;
                }
            }

            Matcher mEsc = ESCAPED_MEDIA_URL_PATTERN.matcher(html);
            while (mEsc.find()) {
                String candidate = mEsc.group(0).replace("\\/", "/").replace("&amp;", "&");
                if (isValidDirectVideoSrc(candidate)) {
                    return candidate;
                }
            }

            if (depth > 0) {
                Matcher mFrame = IFRAME_SRC_PATTERN.matcher(html);
                while (mFrame.find()) {
                    String inner = mFrame.group(1);
                    if (inner == null || inner.isEmpty() || inner.startsWith("about:") || inner.startsWith("javascript:")) {
                        continue;
                    }
                    String innerAbs = inner.startsWith("http") ? inner : resolveAbsoluteUrl(targetUrl, inner);
                    if (!innerAbs.equals(targetUrl)) {
                        String nested = fetchDirectMediaUrlFromPlayerPage(innerAbs, targetUrl, ua, cookies, depth - 1);
                        if (isValidDirectVideoSrc(nested)) {
                            return nested;
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.w("RedeCanaisCompat", "Error resolving player page: " + targetUrl, e);
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private void flushCookies() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                CookieManager.getInstance().flush();
            } catch (Exception ignored) {
            }
        }
    }

    private boolean isCloudflareChallengeUrl(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase();
        return lower.contains("/cdn-cgi/challenge-platform")
                || lower.contains("__cf_chl_")
                || lower.contains("challenges.cloudflare.com");
    }

    private boolean isCloudflareChallengeTitle(String title) {
        if (title == null) return false;
        String lower = title.toLowerCase();
        return lower.contains("just a moment")
                || lower.contains("um momento")
                || lower.contains("attention required")
                || lower.contains("checking your browser")
                || lower.contains("verificando se você é humano");
    }

    private void enterVerificationMode() {
        if (verificationChallengeActive) {
            if (cursorOverlay != null && !cursorOverlay.isCursorVisible()) {
                cursorOverlay.setCursorVisible(true);
            }
            return;
        }
        verificationChallengeActive = true;
        playerFullscreen = false;
        mediaTransitionActive = false;
        handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
        hideTvZapCurtain(false);
        hideHomeBootCurtain(false);
        stopCursorMovement();
        if (cursorOverlay != null) {
            cursorOverlay.setCursorVisible(true);
        }
        if (isTvDevice) {
            showHud("Verificação Cloudflare: aguarde ou use Setas + OK para interagir", 6000);
        }
    }

    private void exitVerificationModeIfNeeded() {
        if (!verificationChallengeActive) return;
        verificationChallengeActive = false;
        if (!cursorMode && !playerFullscreen && cursorOverlay != null) {
            cursorOverlay.setCursorVisible(false);
        }
    }

    private void inspectPageAndSetupNavigation(final WebView view, final String url, final boolean isFinished) {
        if (view == null) return;
        final int seq = pageInspectSeq;
        if (httpChallengeDetected || isCloudflareChallengeUrl(url)
                || isCloudflareChallengeTitle(view.getTitle())) {
            enterVerificationMode();
            return;
        }
        view.evaluateJavascript(
                "(function(){try{var t=(document.title||'').toLowerCase();"
                + "if(t.indexOf('just a moment')!==-1||t.indexOf('um momento')!==-1||t.indexOf('attention required')!==-1)return 'cf';"
                + "if(document.querySelector('#challenge-form,#challenge-stage,#cf-wrapper,#turnstile-wrapper,iframe[src*=\"challenges.cloudflare.com\"],script[src*=\"/cdn-cgi/challenge-platform/\"]'))return 'cf';"
                + "return 'ok';}catch(e){return 'ok';}})()",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        if (isHostFinishing() || webView == null || seq != pageInspectSeq) return;
                        if (httpChallengeDetected || (value != null && value.contains("cf"))) {
                            enterVerificationMode();
                            return;
                        }
                        exitVerificationModeIfNeeded();
                        if (!isFinished) {
                            injectTvNavigationScript();
                            checkPlayerFullscreen();
                        } else {
                            ensureTvNavInstalledAndCheck();
                        }
                        if (isFinished && isTvDevice && !cursorMode && !userNavigatedOnCurrentPage) {
                            handler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (webView != null && !userNavigatedOnCurrentPage && !cursorMode
                                            && !verificationChallengeActive && !httpChallengeDetected
                                            && seq == pageInspectSeq) {
                                        checkPlayerFullscreen();
                                        webView.evaluateJavascript("if (window.__rcTvNav) window.__rcTvNav.focusIfNone();", null);
                                    }
                                }
                            }, 350);
                        }
                    }
                });
    }

    private void ensureTvNavInstalledAndCheck() {
        if (webView == null) return;
        webView.evaluateJavascript("window.__rcTvNavInstalled ? 'yes' : 'no'", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                if (isHostFinishing() || webView == null || verificationChallengeActive || httpChallengeDetected) return;
                if (value == null || !value.contains("yes")) {
                    injectTvNavigationScript();
                }
                checkPlayerFullscreen();
            }
        });
    }

    private void applyEarlyTvViewport(final WebView view, String url) {
        if (view == null || earlyViewportApplied
                || httpChallengeDetected || verificationChallengeActive
                || isCloudflareChallengeUrl(url)) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if ((now - lastEarlyViewportTryMs) < 50L) {
            return;
        }
        lastEarlyViewportTryMs = now;
        final int seq = pageInspectSeq;
        String vpVal = tvViewportContent;
        OtaConfig cfg = otaConfig;
        String cssLiteral = JSONObject.quote((cfg != null && cfg.tvStyleCss != null) ? cfg.tvStyleCss : "");
        String mobileFlag = !isTvDevice ? "true" : "false";
        view.evaluateJavascript(
                "(function(){try{"
                + "var t=(document.title||'').toLowerCase();"
                + "if(t.indexOf('just a moment')!==-1||t.indexOf('um momento')!==-1||t.indexOf('attention required')!==-1)return 'cf';"
                + "if(document.querySelector('#challenge-form,#challenge-stage,#cf-wrapper,#turnstile-wrapper'))return 'cf';"
                + "window.__rcTvViewport='" + vpVal + "';"
                + "window.__rcIsMobile=" + mobileFlag + ";"
                + "if(window.__rcIsMobile&&document.documentElement)document.documentElement.classList.add('rc-mobile');"
                + "var hasVp=false;"
                + "var vps=document.querySelectorAll('meta[name=\"viewport\"]');"
                + "if(vps.length>0){"
                + "  for(var i=1;i<vps.length;i++)vps[i].remove();"
                + "  vps[0].setAttribute('content',window.__rcTvViewport);"
                + "  hasVp=true;"
                + "}else if(document.head){"
                + "  var m=document.createElement('meta');m.name='viewport';m.content=window.__rcTvViewport;"
                + "  document.head.appendChild(m);hasVp=true;"
                + "}"
                + "var hasStyle=!!document.getElementById('rc-tv-nav-style');"
                + "if(!hasStyle){"
                + "  var target=document.head||document.documentElement;"
                + "  if(target){"
                + "    var st=document.createElement('style');st.id='rc-tv-nav-style';"
                + "    st.textContent=" + cssLiteral + ";"
                + "    target.appendChild(st);hasStyle=true;"
                + "  }"
                + "}"
                + "if(hasVp&&hasStyle)return (vps.length>0)?'applied':'created';"
                + "return 'wait';"
                + "}catch(e){return 'wait';}})()",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        if (seq != pageInspectSeq || value == null) return;
                        if (value.contains("applied") || value.contains("cf")) {
                            earlyViewportApplied = true;
                        }
                    }
                });
    }

    private String buildChannelPatternsJson(OtaConfig cfg) {
        JSONArray arr = new JSONArray();
        if (cfg != null && cfg.tvChannelUrlPatterns != null) {
            for (String p : cfg.tvChannelUrlPatterns) {
                arr.put(p);
            }
        }
        return arr.toString();
    }

    private void injectTvNavigationScript() {
        if (webView == null) return;
        OtaConfig cfg = otaConfig;
        if (cfg == null || cfg.tvNavJs == null || cfg.tvNavJs.isEmpty()) return;
        tvNavInstalledOnCurrentPage = true;
        String cssLiteral = JSONObject.quote(cfg.tvStyleCss != null ? cfg.tvStyleCss : "");
        String patternsJson = buildChannelPatternsJson(cfg);
        String prefix = "window.__rcTvViewport='" + tvViewportContent + "';"
                + "window.__rcIsMobile=" + (!isTvDevice ? "true" : "false") + ";"
                + "window.__rcTvStyleCss=" + cssLiteral + ";"
                + "window.__rcTvChannelPatterns=" + patternsJson + ";";
        webView.evaluateJavascript(prefix + cfg.tvNavJs, null);
    }

    private String normalizeUrl(String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.endsWith("/") && u.length() > 10) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    private void recordTopLevelUrl(String url) {
        if (url == null || (!url.startsWith("http://") && !url.startsWith("https://"))) return;
        if (isCloudflareChallengeUrl(url)) return;
        if (zappingTvChannel) {
            zappingTvChannel = false;
            if (pageHistory.isEmpty()) {
                pageHistory.add(url);
            } else {
                pageHistory.set(pageHistory.size() - 1, url);
            }
            return;
        }
        String norm = normalizeUrl(url);
        if (navigatingBack) {
            navigatingBack = false;
            if (pageHistory.isEmpty() || !normalizeUrl(pageHistory.get(pageHistory.size() - 1)).equals(norm)) {
                pageHistory.add(url);
            }
            return;
        }
        if (pageHistory.isEmpty() || !normalizeUrl(pageHistory.get(pageHistory.size() - 1)).equals(norm)) {
            pageHistory.add(url);
            if (pageHistory.size() > 60) {
                pageHistory.remove(0);
            }
        }
    }

    private void schedulePlayerCursorAutoHide() {
        handler.removeCallbacks(playerCursorAutoHideRunnable);
        if (playerFullscreen && !cursorMode) {
            handler.postDelayed(playerCursorAutoHideRunnable, PLAYER_CURSOR_AUTOHIDE_MS);
        }
    }

    private void dispatchSyntheticHover(float x, float y) {
        View target = (customView != null && fullscreenContainer.getVisibility() == View.VISIBLE)
                ? fullscreenContainer
                : webView;
        if (target == null) return;
        long now = SystemClock.uptimeMillis();
        MotionEvent hover = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, x, y, 0);
        hover.setSource(InputDevice.SOURCE_MOUSE);
        dispatchingSyntheticTouch = true;
        try {
            target.dispatchGenericMotionEvent(hover);
        } finally {
            dispatchingSyntheticTouch = false;
            hover.recycle();
        }
    }

    private void checkPlayerFullscreen() {
        if (webView == null) return;
        final int seq = pageInspectSeq;
        final int zSeq = tvZapSeq;
        webView.evaluateJavascript("window.__rcTvNav ? window.__rcTvNav.isPlayerFullscreen() : false",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        if (isHostFinishing() || seq != pageInspectSeq || zSeq != tvZapSeq || tvZapDebouncePending) {
                            return;
                        }
                        boolean active = "true".equals(value);
                        if (active) {
                            if (!playerFullscreen) {
                                playerFullscreen = true;
                                cursorMode = false;
                                cancelNativeSmoothScroll();
                                stopCursorMovement();
                                if (cursorOverlay != null) cursorOverlay.setCursorVisible(false);
                                activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                                enterImmersiveMode();
                                if (isTvDevice && !compatLaunching && (nativeVideoOverlay == null || !nativeVideoOverlay.isActive())) {
                                    String curUrl = (webView != null) ? webView.getUrl() : null;
                                    if (tvZapCurtain != null && tvZapCurtain.getVisibility() == View.VISIBLE) {
                                        handler.removeCallbacks(tvZapWebRevealRunnable);
                                        handler.postDelayed(tvZapWebRevealRunnable, 900L);
                                    } else if (isTvChannelsUrl(curUrl)) {
                                        String msg = isFireTvDevice
                                                ? "TV ao Vivo • Use Avançar / Voltar ou CH+ / CH- para trocar de canal"
                                                : "TV ao Vivo • Use CH+ / CH- para trocar de canal";
                                        showHud(msg, 3600);
                                    }
                                }
                            }
                            if (mediaTransitionActive && !compatLaunching
                                    && (nativeVideoOverlay == null || !nativeVideoOverlay.isActive())) {
                                handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
                                handler.postDelayed(mediaTransitionWebFallbackRunnable, 2500L);
                            }
                        } else {
                            playerFullscreen = false;
                            if (pageFinishedOnce && !compatLaunching && !tvZapDebouncePending
                                    && !zappingTvChannel && pendingFallbackZapDelta == 0
                                    && (nativeVideoOverlay == null || !nativeVideoOverlay.isActive())) {
                                hideTvZapCurtain(true);
                                String curUrl = (webView != null) ? webView.getUrl() : null;
                                if (mediaTransitionActive && !isHomePageUrl(curUrl)) {
                                    mediaTransitionActive = false;
                                    handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
                                    hideHomeBootCurtain(true);
                                }
                            }
                        }
                    }
                });
    }

    private void showErrorOverlay(String details) {
        mediaTransitionActive = false;
        handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
        hideTvZapCurtain(false);
        hideHomeBootCurtain(false);
        progressBar.setVisibility(View.GONE);
        if (errorMessageView != null && details != null) {
            errorMessageView.setText(details);
        }
        errorFocusedIndex = 1;
        updateErrorButtonFocus();
        errorOverlay.setVisibility(View.VISIBLE);
    }

    private void updateErrorButtonFocus() {
        if (retryBtn == null || googleSearchBtn == null) return;
        styleErrorButton(retryBtn, Color.parseColor("#1E90FF"), errorFocusedIndex == 0);
        styleErrorButton(googleSearchBtn, Color.parseColor("#2A7D3F"), errorFocusedIndex == 1);
    }

    private void styleErrorButton(Button btn, int baseColor, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(10 * density);
        if (focused) {
            bg.setColor(baseColor);
            btn.setScaleX(1.06f);
            btn.setScaleY(1.06f);
        } else {
            bg.setColor(Color.argb(190, 38, 42, 52));
            btn.setScaleX(1.0f);
            btn.setScaleY(1.0f);
        }
        btn.setBackground(bg);
    }

    private void openGoogleFallbackSearch() {
        errorOverlay.setVisibility(View.GONE);
        webView.loadUrl(getGoogleFallbackUrl());
    }

    private void reloadFromError() {
        domainRecoveryExhausted = false;
        autoRecoveringDomain = false;
        errorOverlay.setVisibility(View.GONE);
        String current = webView.getUrl();
        if (current == null || current.isEmpty() || "about:blank".equals(current)) {
            webView.loadUrl(getStartUrl());
        } else {
            webView.reload();
        }
    }

    private void exitFullscreenVideo() {
        if (customView == null) return;
        fullscreenContainer.setVisibility(View.GONE);
        fullscreenContainer.removeView(customView);
        customView = null;
        if (customViewCallback != null) {
            customViewCallback.onCustomViewHidden();
            customViewCallback = null;
        }
        webView.setVisibility(View.VISIBLE);
        if (!isTvDevice) {
            activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            exitImmersiveMode();
        }
        scheduleHotReloadIfIdle();
    }

    private void enterImmersiveMode() {
        View decor = activity.getWindow().getDecorView();
        decor.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    private void exitImmersiveMode() {
        activity.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
    }

    private void toggleCursorMode() {
        if (playerFullscreen || customView != null) {
            cursorMode = false;
            stopCursorMovement();
            if (cursorOverlay != null) {
                boolean next = !cursorOverlay.isCursorVisible();
                cursorOverlay.setCursorVisible(next);
                if (next) {
                    dispatchSyntheticHover(cursorOverlay.getCursorX(), cursorOverlay.getCursorY());
                    schedulePlayerCursorAutoHide();
                } else {
                    handler.removeCallbacks(playerCursorAutoHideRunnable);
                }
            }
            return;
        }
        cursorMode = !cursorMode;
        cancelNativeSmoothScroll();
        stopCursorMovement();
        cursorOverlay.setCursorVisible(cursorMode);
        if (cursorMode) {
            webView.evaluateJavascript("if (window.__rcTvNav) window.__rcTvNav.clearFocus();", null);
            showHud("Modo Mouse (Cursor) ativado • Setas movem • OK clica • Segure OK para voltar", 3500);
        } else {
            injectTvNavigationScript();
            webView.evaluateJavascript("if (window.__rcTvNav) window.__rcTvNav.focusFirst();", null);
            showHud("Modo Botões ativado • Setas pulam entre botões • Segure OK para Modo Mouse", 3000);
        }
    }

    private void showHud(String text, long durationMs) {
        handler.removeCallbacks(hideHudRunnable);
        hudBanner.animate().cancel();
        hudBanner.setText(text);
        hudBanner.setAlpha(1f);
        hudBanner.setVisibility(View.VISIBLE);
        handler.postDelayed(hideHudRunnable, durationMs);
    }

    private void scrollWebViewBy(int dx, int dy) {
        int targetY = Math.max(0, webView.getScrollY() + dy);
        webView.scrollTo(webView.getScrollX() + dx, targetY);
        if (dy != 0) {
            webView.evaluateJavascript("window.scrollBy(0, " + dy + ");", null);
        }
    }

    private void stopCursorMovement() {
        moveDirX = 0;
        moveDirY = 0;
        cursorSpeed = 0f;
        handler.removeCallbacks(cursorMoveRunnable);
    }

    private void dispatchSyntheticTap(final float x, final float y) {
        final View target = (customView != null && fullscreenContainer.getVisibility() == View.VISIBLE)
                ? fullscreenContainer
                : webView;
        if (target == null) return;

        final long downTime = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0);
        down.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        dispatchingSyntheticTouch = true;
        try {
            target.dispatchTouchEvent(down);
        } finally {
            dispatchingSyntheticTouch = false;
            down.recycle();
        }

        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (isHostFinishing()) return;
                long eventTime = SystemClock.uptimeMillis();
                MotionEvent up = MotionEvent.obtain(downTime, eventTime, MotionEvent.ACTION_UP, x, y, 0);
                up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                dispatchingSyntheticTouch = true;
                try {
                    target.dispatchTouchEvent(up);
                } finally {
                    dispatchingSyntheticTouch = false;
                    up.recycle();
                }
            }
        }, 55L);
    }

    private void togglePlayerPlayPauseOrTapCenter() {
        if (webView == null) return;
        webView.evaluateJavascript("window.__rcTvNav ? window.__rcTvNav.togglePlayPause() : 'no_video'",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String raw) {
                        if (raw != null && (raw.contains("paused") || raw.contains("played"))) {
                            dispatchSyntheticHover(webView.getWidth() / 2f, webView.getHeight() * 0.85f);
                        } else {
                            View target = (customView != null) ? fullscreenContainer : webView;
                            dispatchSyntheticTap(target.getWidth() / 2f, target.getHeight() / 2f);
                        }
                    }
                });
    }

    private void activateFocusedElement() {
        resetDpadQueue();
        if (customView != null || playerFullscreen) {
            if (cursorOverlay != null && cursorOverlay.isCursorVisible()) {
                float h = cursorOverlay.getHeight();
                float cy = cursorOverlay.getCursorY();
                if (h > 0 && cy > h * 0.16f && cy < h * 0.76f) {
                    cursorOverlay.setCursorVisible(false);
                    handler.removeCallbacks(playerCursorAutoHideRunnable);
                    togglePlayerPlayPauseOrTapCenter();
                } else {
                    cursorOverlay.showClickPulse();
                    dispatchSyntheticTap(cursorOverlay.getCursorX(), cursorOverlay.getCursorY());
                    schedulePlayerCursorAutoHide();
                }
            } else {
                togglePlayerPlayPauseOrTapCenter();
            }
            return;
        }
        injectTvNavigationScript();
        webView.evaluateJavascript("window.__rcTvNav ? window.__rcTvNav.activate() : '{\"action\":\"none\"}'",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String raw) {
                        if (raw == null || "null".equals(raw)) return;
                        try {
                            Object parsed = new JSONTokener(raw).nextValue();
                            JSONObject obj = (parsed instanceof String)
                                    ? new JSONObject((String) parsed)
                                    : (JSONObject) parsed;
                            String action = obj.optString("action", "");
                            if ("tap".equals(action) || "input".equals(action)) {
                                float rx = (float) obj.optDouble("rx", 0.5);
                                float ry = (float) obj.optDouble("ry", 0.5);
                                float tx = Math.max(4f, Math.min(webView.getWidth() - 4f, rx * webView.getWidth()));
                                float ty = Math.max(4f, Math.min(webView.getHeight() - 4f, ry * webView.getHeight()));
                                dispatchSyntheticTap(tx, ty);
                                if ("input".equals(action)) {
                                    showSoftKeyboard();
                                } else if ("IFRAME".equals(obj.optString("tag", ""))) {
                                    cursorOverlay.setCursorPosition(tx, ty);
                                }
                            }
                        } catch (Exception ignored) {
                        }
                    }
                });
    }

    private void showSoftKeyboard() {
        webView.requestFocus();
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(webView, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        lastUserInputMs = SystemClock.uptimeMillis();
        if (!dispatchingSyntheticTouch && ev.getAction() == MotionEvent.ACTION_DOWN) {
            cancelNativeSmoothScroll();
            if (cursorMode) {
                cursorMode = false;
                stopCursorMovement();
                cursorOverlay.setCursorVisible(false);
            }
            if (webView != null) {
                webView.evaluateJavascript("if (window.__rcTvNav) window.__rcTvNav.clearFocus();", null);
            }
        }
        return host.superDispatchTouchEvent(ev);
    }

    private boolean isTvChannelsUrl(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase();
        OtaConfig cfg = otaConfig;
        if (cfg != null) {
            for (String pat : cfg.tvChannelUrlPatterns) {
                if (lower.contains(pat)) return true;
            }
            return false;
        }
        return lower.contains("/canais-de-tv")
                || lower.contains("/tv-ao-vivo")
                || lower.contains("-ao-vivo")
                || lower.contains("ao-vivo_")
                || lower.contains("/canais/");
    }

    private boolean isTvChannelsDirectoryUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            String path = Uri.parse(url).getPath();
            if (path == null) return false;
            String lowPath = path.toLowerCase();
            String normPath = (lowPath.length() > 1) ? lowPath.replaceAll("/+$", "") : lowPath;
            if (WATCH_PAGE_URL_PATTERN.matcher(normPath).find()) return false;
            return "/canais-de-tv".equals(normPath)
                    || "/canais-de-tv.html".equals(normPath)
                    || "/canais-de-tv.php".equals(normPath)
                    || "/tv-ao-vivo".equals(normPath)
                    || "/tv-ao-vivo.html".equals(normPath)
                    || "/tv-ao-vivo.php".equals(normPath)
                    || "/canais".equals(normPath)
                    || "/canais.html".equals(normPath)
                    || "/canais-ao-vivo".equals(normPath)
                    || "/tv-online".equals(normPath)
                    || normPath.startsWith("/browse-canais")
                    || normPath.startsWith("/browse-tv");
        } catch (Exception ignored) {
            return false;
        }
    }

    private void showTvZapCurtain(String counter, String name) {
        if (tvZapCurtain == null) return;
        handler.removeCallbacks(tvZapCurtainTimeoutRunnable);
        handler.removeCallbacks(tvZapWebRevealRunnable);
        tvZapCurtain.animate().cancel();
        if (tvZapCounterView != null) {
            if (counter != null && !counter.isEmpty()) {
                tvZapCounterView.setText(counter);
                tvZapCounterView.setVisibility(View.VISIBLE);
            } else {
                tvZapCounterView.setText("");
                tvZapCounterView.setVisibility(View.GONE);
            }
        }
        if (tvZapNameView != null) {
            tvZapNameView.setText(name != null ? name : "");
        }
        tvZapCurtain.setAlpha(1f);
        tvZapCurtain.setVisibility(View.VISIBLE);
        if (progressBar != null) progressBar.setVisibility(View.GONE);
        if (hudBanner != null) {
            handler.removeCallbacks(hideHudRunnable);
            hudBanner.animate().cancel();
            hudBanner.setVisibility(View.GONE);
        }
        handler.postDelayed(tvZapCurtainTimeoutRunnable, 9000L);
    }

    private void hideTvZapCurtain(boolean animate) {
        handler.removeCallbacks(tvZapCurtainTimeoutRunnable);
        handler.removeCallbacks(tvZapWebRevealRunnable);
        if (tvZapCurtain == null || tvZapCurtain.getVisibility() != View.VISIBLE) return;
        tvZapCurtain.animate().cancel();
        if (animate) {
            tvZapCurtain.animate().alpha(0f).setDuration(220).withEndAction(new Runnable() {
                @Override
                public void run() {
                    if (tvZapCurtain != null) {
                        tvZapCurtain.setVisibility(View.GONE);
                        tvZapCurtain.setAlpha(1f);
                    }
                }
            }).start();
        } else {
            tvZapCurtain.setVisibility(View.GONE);
            tvZapCurtain.setAlpha(1f);
        }
    }

    private boolean isHomePageUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        if (extractNormalizedRedeCanaisOrigin(url) == null) return false;
        try {
            Uri u = Uri.parse(url);
            String path = u.getPath();
            String lowPath = (path != null) ? path.toLowerCase() : "";
            if (!lowPath.isEmpty() && !"/".equals(lowPath)
                    && !"/index.php".equals(lowPath) && !"/index.html".equals(lowPath)) {
                return false;
            }
            String q = u.getQuery();
            if (q != null) {
                String lowQ = q.toLowerCase();
                if (lowQ.contains("keywords=") || lowQ.contains("cat=") || lowQ.contains("vid=")) {
                    return false;
                }
            }
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean isLikelyWatchPageUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        if (extractNormalizedRedeCanaisOrigin(url) == null) return false;
        if (isHomePageUrl(url) || isTvChannelsUrl(url)) return false;
        try {
            String path = Uri.parse(url).getPath();
            return path != null && WATCH_PAGE_URL_PATTERN.matcher(path).find();
        } catch (Exception ignored) {
            return false;
        }
    }

    private void showHomeBootCurtain() {
        showHomeBootCurtain("Carregando...", 4500L);
    }

    private void showHomeBootCurtain(String message, long timeoutMs) {
        if (homeBootCurtain == null) return;
        handler.removeCallbacks(homeBootCurtainTimeoutRunnable);
        homeBootCurtain.animate().cancel();
        if (homeBootTextView != null) {
            String text = (message != null && !message.trim().isEmpty()) ? message.trim() : "Carregando...";
            homeBootTextView.setText(text);
        }
        if (progressBar != null) {
            progressBar.setVisibility(View.GONE);
        }
        homeBootCurtain.setAlpha(1f);
        homeBootCurtain.setVisibility(View.VISIBLE);
        handler.postDelayed(homeBootCurtainTimeoutRunnable, timeoutMs);
    }

    private void hideHomeBootCurtain(boolean animate) {
        handler.removeCallbacks(homeBootCurtainTimeoutRunnable);
        if (homeBootCurtain == null || homeBootCurtain.getVisibility() != View.VISIBLE) return;
        homeBootCurtain.animate().cancel();
        if (animate) {
            homeBootCurtain.animate().alpha(0f).setDuration(180).withEndAction(new Runnable() {
                @Override
                public void run() {
                    if (homeBootCurtain != null) {
                        homeBootCurtain.setVisibility(View.GONE);
                        homeBootCurtain.setAlpha(1f);
                    }
                }
            }).start();
        } else {
            homeBootCurtain.setVisibility(View.GONE);
            homeBootCurtain.setAlpha(1f);
        }
    }

    private String extractChannelNameFromUrl(String url) {
        if (url == null) return "";
        try {
            String path = Uri.parse(url).getPath();
            if (path == null) return "";
            String[] parts = path.split("/");
            String slug = "";
            for (int i = parts.length - 1; i >= 0; i--) {
                if (parts[i] != null && !parts[i].isEmpty()) {
                    slug = parts[i];
                    break;
                }
            }
            slug = slug.replaceAll("\\.html?$|\\.php$", "").replaceAll("[-_]+", " ").trim();
            if (slug.isEmpty()) return "";
            String[] words = slug.split("\\s+");
            StringBuilder sb = new StringBuilder();
            for (String w : words) {
                if (w.isEmpty()) continue;
                if (sb.length() > 0) sb.append(' ');
                sb.append(Character.toUpperCase(w.charAt(0)));
                if (w.length() > 1) sb.append(w.substring(1));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private String normalizeChannelKey(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            Uri uri = Uri.parse(url.trim());
            String path = uri.getPath();
            if (path == null) path = "";
            while (path.length() > 1 && path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }
            String query = uri.getEncodedQuery();
            String combined = (query != null && !query.isEmpty()) ? (path + "?" + query) : path;
            if (!combined.isEmpty()) {
                return combined.toLowerCase();
            }
        } catch (Exception ignored) {
        }
        String norm = normalizeUrl(url);
        int hash = norm.indexOf('#');
        if (hash >= 0) norm = norm.substring(0, hash);
        return norm.toLowerCase();
    }

    private int findTvChannelIndexByUrl(String url) {
        String key = normalizeChannelKey(url);
        if (key.isEmpty() || tvChannelList.isEmpty()) return -1;
        for (int i = 0; i < tvChannelList.size(); i++) {
            if (normalizeChannelKey(tvChannelList.get(i).url).equals(key)) {
                return i;
            }
        }
        return -1;
    }

    private void zapTvChannel(final int delta) {
        cancelNativeSmoothScroll();
        if (customView != null) {
            exitFullscreenVideo();
        }
        if (nativeVideoOverlay != null && nativeVideoOverlay.isActive()) {
            nativeVideoOverlay.cancelWithoutClosingPage();
        }
        resumeWebViewAfterNativePlayback();
        compatLaunching = false;
        compatLaunchSeq++;
        lastInterceptedMediaUrl = null;
        if (webView == null) return;
        final int zSeq = ++tvZapSeq;
        handler.removeCallbacks(tvZapCurtainTimeoutRunnable);
        handler.removeCallbacks(tvZapWebRevealRunnable);
        handler.removeCallbacks(tvZapNavigateRunnable);

        final String curUrl = webView.getUrl();
        boolean curtainVisible = (tvZapCurtain != null && tvZapCurtain.getVisibility() == View.VISIBLE);
        boolean inTvContext = tvZapModeActive || isTvChannelsUrl(curUrl) || curtainVisible;

        if (tvChannelList.size() >= 2 && inTvContext) {
            int size = tvChannelList.size();
            int baseIdx = currentTvChannelIndex;
            if (!tvZapDebouncePending && !curtainVisible) {
                int urlIdx = findTvChannelIndexByUrl(curUrl);
                if (urlIdx >= 0) baseIdx = urlIdx;
            }
            if (baseIdx < 0 || baseIdx >= size) {
                baseIdx = findTvChannelIndexByUrl(curUrl);
            }
            if (baseIdx < 0) baseIdx = 0;
            currentTvChannelIndex = ((baseIdx + delta) % size + size) % size;
            TvChannelItem target = tvChannelList.get(currentTvChannelIndex);
            tvZapModeActive = true;
            tvZapDebouncePending = true;
            zappingTvChannel = true;
            showTvZapCurtain((currentTvChannelIndex + 1) + "/" + size, target.name);
            handler.postDelayed(tvZapNavigateRunnable, TV_ZAP_DEBOUNCE_MS);
            return;
        }

        if (!curtainVisible) {
            showTvZapCurtain("", isTvChannelsUrl(curUrl) ? extractChannelNameFromUrl(curUrl) : "");
        } else {
            handler.postDelayed(tvZapCurtainTimeoutRunnable, 9000L);
        }
        zappingTvChannel = true;
        webView.evaluateJavascript(
                "window.__rcTvNav ? window.__rcTvNav.switchChannel(" + delta + ") : '{\"ok\":false,\"reason\":\"not_ready\"}'",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String raw) {
                        Log.d("RcPerf", "zap delta=" + delta + " url="
                                + (webView != null ? webView.getUrl() : "") + " raw=" + raw);
                        if (isHostFinishing() || zSeq != tvZapSeq || tvZapDebouncePending) {
                            return;
                        }
                        boolean handled = false;
                        if (raw != null && !"null".equals(raw)) {
                            try {
                                Object parsed = new JSONTokener(raw).nextValue();
                                JSONObject obj = (parsed instanceof String)
                                        ? new JSONObject((String) parsed)
                                        : (JSONObject) parsed;
                                if (obj.optBoolean("ok", false)) {
                                    int idx = obj.optInt("index", 1);
                                    int total = obj.optInt("total", 1);
                                    String name = obj.optString("name", "");
                                    showTvZapCurtain(idx + "/" + total, name);
                                    handled = true;
                                }
                            } catch (Exception ignored) {
                            }
                        }
                        if (!handled) {
                            boolean stillInTv = tvZapModeActive
                                    || isTvChannelsUrl(webView != null ? webView.getUrl() : null);
                            if (stillInTv) {
                                pendingFallbackZapDelta += delta;
                                if (webView != null && tvNavInstalledOnCurrentPage) {
                                    handler.postDelayed(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (!isHostFinishing() && webView != null && pendingFallbackZapDelta != 0) {
                                                webView.evaluateJavascript(
                                                        "if (window.__rcTvNav && window.__rcTvNav.syncChannels) window.__rcTvNav.syncChannels();",
                                                        null);
                                            }
                                        }
                                    }, 300L);
                                }
                            } else {
                                zappingTvChannel = false;
                                hideTvZapCurtain(false);
                            }
                        }
                    }
                });
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        lastUserInputMs = SystemClock.uptimeMillis();
        int keyCode = event.getKeyCode();
        int action = event.getAction();
        String curUrl = (webView != null) ? webView.getUrl() : null;
        boolean curtainVisible = (tvZapCurtain != null && tvZapCurtain.getVisibility() == View.VISIBLE);
        boolean inLiveTvContext = tvZapModeActive || curtainVisible || isTvChannelsUrl(curUrl);
        boolean inPlayerOrTvChannels = playerFullscreen || customView != null
                || (nativeVideoOverlay != null && nativeVideoOverlay.isActive())
                || inLiveTvContext;

        if (inPlayerOrTvChannels && (keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_PAGE_UP)) {
            if (action == KeyEvent.ACTION_DOWN) {
                long now = SystemClock.uptimeMillis();
                if (event.getRepeatCount() == 0 || (now - lastZapRepeatMs) >= 180L) {
                    lastZapRepeatMs = now;
                    zapTvChannel(1);
                }
            }
            return true;
        }
        if (inPlayerOrTvChannels && (keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN || keyCode == KeyEvent.KEYCODE_PAGE_DOWN)) {
            if (action == KeyEvent.ACTION_DOWN) {
                long now = SystemClock.uptimeMillis();
                if (event.getRepeatCount() == 0 || (now - lastZapRepeatMs) >= 180L) {
                    lastZapRepeatMs = now;
                    zapTvChannel(-1);
                }
            }
            return true;
        }

        // Fire TV Stick remote: Fast-Forward / Next and Rewind / Previous zap channels in Live TV
        if (inLiveTvContext && (keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || keyCode == KeyEvent.KEYCODE_MEDIA_NEXT)) {
            if (action == KeyEvent.ACTION_DOWN) {
                long now = SystemClock.uptimeMillis();
                if (event.getRepeatCount() == 0 || (now - lastZapRepeatMs) >= 180L) {
                    lastZapRepeatMs = now;
                    zapTvChannel(1);
                }
            }
            return true;
        }
        if (inLiveTvContext && (keyCode == KeyEvent.KEYCODE_MEDIA_REWIND || keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS)) {
            if (action == KeyEvent.ACTION_DOWN) {
                long now = SystemClock.uptimeMillis();
                if (event.getRepeatCount() == 0 || (now - lastZapRepeatMs) >= 180L) {
                    lastZapRepeatMs = now;
                    zapTvChannel(-1);
                }
            }
            return true;
        }

        if (curtainVisible && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            return true;
        }

        if (nativeVideoOverlay != null && nativeVideoOverlay.isActive()) {
            return nativeVideoOverlay.handleKeyEvent(event);
        }

        if (errorOverlay != null && errorOverlay.getVisibility() == View.VISIBLE) {
            if ((keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_UP) && action == KeyEvent.ACTION_DOWN) {
                errorFocusedIndex = 0;
                updateErrorButtonFocus();
                return true;
            }
            if ((keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) && action == KeyEvent.ACTION_DOWN) {
                errorFocusedIndex = 1;
                updateErrorButtonFocus();
                return true;
            }
            if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                    || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) && action == KeyEvent.ACTION_UP) {
                if (errorFocusedIndex == 1) {
                    openGoogleFallbackSearch();
                } else {
                    reloadFromError();
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_BACK && action == KeyEvent.ACTION_UP) {
                handleBackNavigation();
                return true;
            }
            return host.superDispatchKeyEvent(event);
        }

        boolean bootCurtainVisible = (homeBootCurtain != null && homeBootCurtain.getVisibility() == View.VISIBLE);
        if (bootCurtainVisible && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            return true;
        }

        if ((playerFullscreen || customView != null)
                && (keyCode == KeyEvent.KEYCODE_INFO || keyCode == KeyEvent.KEYCODE_PROG_YELLOW)) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                webView.evaluateJavascript("if (window.__rcTvNav) window.__rcTvNav.forceCompatPlayer();", null);
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_INFO
                || keyCode == KeyEvent.KEYCODE_PROG_YELLOW) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                toggleCursorMode();
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_PAGE_UP) {
            if (action == KeyEvent.ACTION_DOWN) {
                webView.evaluateJavascript("if (window.__rcTvNav) window.__rcTvNav.scrollPage(-0.75);", null);
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN || keyCode == KeyEvent.KEYCODE_PAGE_DOWN) {
            if (action == KeyEvent.ACTION_DOWN) {
                webView.evaluateJavascript("if (window.__rcTvNav) window.__rcTvNav.scrollPage(0.75);", null);
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
                || keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                togglePlayerPlayPauseOrTapCenter();
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) {
                    okKeyPressed = true;
                    okLongPressTriggered = false;
                    handler.removeCallbacks(okLongPressRunnable);
                    handler.postDelayed(okLongPressRunnable, LONG_PRESS_OK_MS);
                }
                return true;
            } else if (action == KeyEvent.ACTION_UP) {
                handler.removeCallbacks(okLongPressRunnable);
                boolean wasLongPress = okLongPressTriggered;
                okKeyPressed = false;
                okLongPressTriggered = false;
                if (!wasLongPress) {
                    if (cursorMode || verificationChallengeActive) {
                        if (cursorOverlay != null) {
                            cursorOverlay.showClickPulse();
                            dispatchSyntheticTap(cursorOverlay.getCursorX(), cursorOverlay.getCursorY());
                        }
                    } else {
                        activateFocusedElement();
                    }
                }
                return true;
            }
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (cursorMode || verificationChallengeActive) {
                if (cursorOverlay != null && !cursorOverlay.isCursorVisible()) {
                    cursorOverlay.setCursorVisible(true);
                }
                return handleCursorDpad(keyCode, action);
            }
            if (playerFullscreen || customView != null) {
                if (action == KeyEvent.ACTION_DOWN && cursorOverlay != null && !cursorOverlay.isCursorVisible()) {
                    cursorOverlay.setCursorVisible(true);
                    dispatchSyntheticHover(cursorOverlay.getCursorX(), cursorOverlay.getCursorY());
                }
                schedulePlayerCursorAutoHide();
                return handleCursorDpad(keyCode, action);
            }
            if (action == KeyEvent.ACTION_UP) {
                pendingDpadDir = null;
                return true;
            }
            if (action == KeyEvent.ACTION_DOWN) {
                userNavigatedOnCurrentPage = true;
                long nowKey = SystemClock.uptimeMillis();
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (event.getRepeatCount() > 0 && (nowKey - lastDpadVertKeyMs) < 130L) {
                        return true;
                    }
                    lastDpadVertKeyMs = nowKey;
                } else {
                    if (event.getRepeatCount() > 0 && (nowKey - lastDpadHorizKeyMs) < 85L) {
                        return true;
                    }
                    lastDpadHorizKeyMs = nowKey;
                }

                final String dir;
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) dir = "up";
                else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) dir = "down";
                else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) dir = "left";
                else dir = "right";

                if (dpadEvalInFlight && (nowKey - dpadEvalSentMs) > 350L) {
                    dpadEvalInFlight = false;
                }
                if (dpadEvalInFlight) {
                    if (event.getRepeatCount() == 0) {
                        pendingDpadDir = dir;
                    }
                    return true;
                }
                dispatchDpadMoveToWeb(dir);
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (action == KeyEvent.ACTION_UP) {
                handleBackNavigation();
            }
            return true;
        }

        return host.superDispatchKeyEvent(event);
    }

    private void resetDpadQueue() {
        dpadEvalInFlight = false;
        pendingDpadDir = null;
        dpadDispatchSeq++;
    }

    private void dispatchDpadMoveToWeb(final String dir) {
        if (webView == null || isHostFinishing()) return;
        dpadEvalInFlight = true;
        dpadEvalSentMs = SystemClock.uptimeMillis();
        final int seq = ++dpadDispatchSeq;
        webView.evaluateJavascript(
                "window.__rcTvNav ? window.__rcTvNav.move('" + dir + "') : 'missing'",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        if (seq == dpadDispatchSeq) {
                            dpadEvalInFlight = false;
                        }
                        if (value != null && value.contains("missing") && !verificationChallengeActive && webView != null) {
                            long now = SystemClock.uptimeMillis();
                            if ((now - lastMissingInjectMs) > 400L) {
                                lastMissingInjectMs = now;
                                injectTvNavigationScript();
                                webView.evaluateJavascript(
                                        "window.__rcTvNav ? window.__rcTvNav.move('" + dir + "') : 'none'",
                                        null);
                            }
                        }
                        if (seq == dpadDispatchSeq && pendingDpadDir != null && !isHostFinishing() && webView != null) {
                            String nextDir = pendingDpadDir;
                            pendingDpadDir = null;
                            dispatchDpadMoveToWeb(nextDir);
                        }
                    }
                });
    }

    private boolean handleCursorDpad(int keyCode, int action) {
        if (action == KeyEvent.ACTION_DOWN) {
            boolean wasStopped = (moveDirX == 0 && moveDirY == 0);
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) moveDirX = -1;
            else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) moveDirX = 1;
            else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) moveDirY = -1;
            else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) moveDirY = 1;

            if (wasStopped) {
                handler.removeCallbacks(cursorMoveRunnable);
                handler.post(cursorMoveRunnable);
            }
            return true;
        } else if (action == KeyEvent.ACTION_UP) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && moveDirX < 0) moveDirX = 0;
            else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && moveDirX > 0) moveDirX = 0;
            else if (keyCode == KeyEvent.KEYCODE_DPAD_UP && moveDirY < 0) moveDirY = 0;
            else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && moveDirY > 0) moveDirY = 0;

            if (moveDirX == 0 && moveDirY == 0) {
                stopCursorMovement();
            }
            return true;
        }
        return false;
    }

    private void handleBackNavigation() {
        resetDpadQueue();
        stopCursorMovement();
        handler.removeCallbacks(playerCursorAutoHideRunnable);
        if (customView != null) {
            exitFullscreenVideo();
            if (!playerFullscreen) {
                return;
            }
        }
        if (mediaTransitionActive) {
            mediaTransitionActive = false;
            handler.removeCallbacks(mediaTransitionWebFallbackRunnable);
            compatLaunchSeq++;
            compatLaunching = false;
            playerFullscreen = false;
            if (nativeVideoOverlay != null && nativeVideoOverlay.isActive()) {
                nativeVideoOverlay.cancelWithoutClosingPage();
            }
            resumeWebViewAfterNativePlayback();
            if (webView != null) {
                webView.stopLoading();
            }
            if (pageHistory.size() > 1 || (webView != null && webView.canGoBack())) {
                if (isTvDevice) {
                    showHomeBootCurtain("Voltando...", 4500L);
                } else {
                    hideHomeBootCurtain(false);
                }
                performBackOrExit();
            } else if (webView != null) {
                showHomeBootCurtain("Voltando...", 4500L);
                webView.reload();
            } else {
                hideHomeBootCurtain(false);
            }
            scheduleHotReloadIfIdle();
            return;
        }
        if (playerFullscreen || tvZapModeActive || (tvZapCurtain != null && tvZapCurtain.getVisibility() == View.VISIBLE)) {
            boolean wasTvZap = tvZapModeActive;
            handler.removeCallbacks(tvZapNavigateRunnable);
            tvZapModeActive = false;
            tvZapDebouncePending = false;
            zappingTvChannel = false;
            pendingFallbackZapDelta = 0;
            tvZapSeq++;
            playerFullscreen = false;
            cursorMode = false;
            hideTvZapCurtain(false);
            if (cursorOverlay != null) cursorOverlay.setCursorVisible(false);
            if (isTvDevice && !wasTvZap && (pageHistory.size() > 1 || (webView != null && webView.canGoBack()))) {
                showHomeBootCurtain("Voltando...", 4500L);
            }
            performBackOrExit();
            scheduleHotReloadIfIdle();
            return;
        }
        if (errorOverlay != null && errorOverlay.getVisibility() == View.VISIBLE) {
            errorOverlay.setVisibility(View.GONE);
            performBackOrExit();
            return;
        }
        if (webView != null) {
            webView.evaluateJavascript("window.__rcTvNav ? window.__rcTvNav.closeOverlay() : false",
                    new ValueCallback<String>() {
                        @Override
                        public void onReceiveValue(String value) {
                            if ("true".equals(value)) {
                                handler.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (webView != null && !cursorMode) {
                                            webView.evaluateJavascript("if (window.__rcTvNav) window.__rcTvNav.focusFirst();", null);
                                        }
                                    }
                                }, 220);
                                return;
                            }
                            performBackOrExit();
                        }
                    });
            return;
        }
        performBackOrExit();
    }

    private void performBackOrExit() {
        resumeWebViewAfterNativePlayback();
        if (webView == null) return;
        while (pageHistory.size() > 1) {
            pageHistory.remove(pageHistory.size() - 1);
            String prevUrl = pageHistory.get(pageHistory.size() - 1);
            if (!isBlankWebViewUrl(prevUrl)) {
                navigatingBack = true;
                webView.loadUrl(prevUrl);
                return;
            }
        }
        if (webView.canGoBack()) {
            webView.goBack();
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!isHostFinishing() && webView != null && !isPlaybackActive() && isBlankWebViewUrl(webView.getUrl())) {
                        hideHomeBootCurtain(false);
                        webView.loadUrl(getStartUrl());
                    }
                }
            }, 350L);
            return;
        }
        String curUrl = webView.getUrl();
        if (isBlankWebViewUrl(curUrl)) {
            hideHomeBootCurtain(false);
            webView.loadUrl(getStartUrl());
        }
    }
}
