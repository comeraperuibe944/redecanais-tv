package bi.redecanais.app.core;

import android.os.Process;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Lightweight native subtitle resolver, downloader, parser, and auto-sync selector
 * designed for 1 GB RAM Android TV / Fire TV devices.
 *
 * Prioritizes Portuguese-only (PT-BR) subtitles matching Brazilian dubbing (Closed Captions /
 * SDH / official streaming WEB-DL releases from Netflix, Prime, Disney+, Max, Globoplay)
 * via OpenSubtitles REST API (with Stremio OpenSubtitles v3 as PT-BR fallback).
 */
public final class SubtitleManager {

    private static final String TAG = "RcSubtitles";
    private static final String OPENSUBTITLES_REST_BASE = "https://rest.opensubtitles.org/search/";
    private static final String OS_REST_USER_AGENT = "VLSub 0.11.1";
    private static final String OPENSUBTITLES_V3_BASE = "https://opensubtitles-v3.strem.io/subtitles/";
    private static final String CINEMETA_SEARCH_BASE = "https://v3-cinemeta.strem.io/catalog/";
    private static final String TMDB_META_BASE = "https://tmdb.elfhosted.com/meta/";
    private static final String TMDB_PT_SEARCH_BASE = "https://tmdb.elfhosted.com/%7B%22language%22%3A%22pt-BR%22%7D/catalog/";
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 14; SmartTV) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36";

    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 12000;
    private static final int HASH_CONNECT_TIMEOUT_MS = 3500;
    private static final int HASH_READ_TIMEOUT_MS = 4500;
    private static final int HASH_CHUNK_BYTES = 65536;
    private static final int MAX_SUBTITLE_BYTES = 512 * 1024; // 512 KB cap for 1 GB RAM safety
    private static final int IMDB_CACHE_MAX = 16;

    private static final Pattern IMDB_ID_PATTERN = Pattern.compile("^(tt\\d{5,10})$", Pattern.CASE_INSENSITIVE);
    private static final Pattern EP_SXE_PATTERN = Pattern.compile("(?:^|[^a-z0-9])s(\\d{1,2})\\s*[ex](\\d{1,3})(?:[^0-9]|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern EP_NXN_PATTERN = Pattern.compile("(?:^|[^0-9])(\\d{1,2})\\s*[xX]\\s*(\\d{1,3})(?:[^0-9]|$)");
    private static final Pattern EP_TXE_PATTERN = Pattern.compile("(?:^|[^a-z0-9])t(\\d{1,2})\\s*[-_ ]*e(?:p)?(\\d{1,3})(?:[^0-9]|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern EP_PT_TEMP_FIRST = Pattern.compile("(\\d{1,2})[a\\u00aa\\u00b0]?\\s*[-_ ]*temp(?:orada)?.*?ep(?:is[o\\u00f3]dio)?\\.?\\s*[-_ ]*(\\d{1,3})", Pattern.CASE_INSENSITIVE);
    private static final Pattern EP_PT_TEMP_WORD = Pattern.compile("temp(?:orada)?\\s*[-_ ]*(\\d{1,2}).*?ep(?:is[o\\u00f3]dio)?\\.?\\s*[-_ ]*(\\d{1,3})", Pattern.CASE_INSENSITIVE);
    private static final Pattern EP_ONLY_PATTERN = Pattern.compile("(?:epis[o\\u00f3]dio|\\bep\\.?)\\s*[-_ ]*(\\d{1,3})(?:[^0-9]|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern YEAR_PATTERN = Pattern.compile("\\b(19\\d{2}|20\\d{2})\\b");
    private static final Pattern CONTENT_RANGE_TOTAL = Pattern.compile("/(\\d+)\\s*$");
    private static final Pattern TIME_RANGE_PATTERN = Pattern.compile(
            "(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})[.,](\\d{1,3})\\s*-->\\s*(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})[.,](\\d{1,3})");
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern SSA_TAG_PATTERN = Pattern.compile("\\{\\\\[^}]*\\}");

    public static final class SubtitleCandidate {
        public final String id;
        public final String url;
        public final String langCode;
        public final String label;
        public final boolean hashMatched;
        public final int langPriority;
        public final int qualityScore;
        public final String tag;

        SubtitleCandidate(String id, String url, String langCode, String label,
                          boolean hashMatched, int langPriority, int qualityScore, String tag) {
            this.id = id;
            this.url = url;
            this.langCode = langCode;
            this.label = label;
            this.hashMatched = hashMatched;
            this.langPriority = langPriority;
            this.qualityScore = qualityScore;
            this.tag = (tag != null) ? tag : "";
        }
    }

    public static final class SubtitleTrack {
        public final int[] startMs;
        public final int[] endMs;
        public final String[] texts;
        public final int count;
        public final int lastEndMs;

        SubtitleTrack(int[] startMs, int[] endMs, String[] texts, int count) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.texts = texts;
            this.count = count;
            int maxEnd = 0;
            for (int i = 0; i < count; i++) {
                if (endMs[i] > maxEnd) maxEnd = endMs[i];
            }
            this.lastEndMs = maxEnd;
        }

        /**
         * O(1) amortized lookup using hintIdx (previous cue), falling back to O(log N) binary search.
         * Returns -1 if no cue is active at timeMs.
         */
        public int findCueIndex(int timeMs, int hintIdx) {
            if (count <= 0 || timeMs < 0) return -1;
            if (hintIdx >= 0 && hintIdx < count) {
                if (timeMs >= startMs[hintIdx] && timeMs <= endMs[hintIdx]) {
                    return hintIdx;
                }
                int next = hintIdx + 1;
                if (next < count) {
                    if (timeMs > endMs[hintIdx] && timeMs < startMs[next]) {
                        return -1;
                    }
                    if (timeMs >= startMs[next] && timeMs <= endMs[next]) {
                        return next;
                    }
                }
            }

            int lo = 0;
            int hi = count - 1;
            int cand = -1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (startMs[mid] <= timeMs) {
                    cand = mid;
                    lo = mid + 1;
                } else {
                    hi = mid - 1;
                }
            }
            if (cand >= 0 && timeMs <= endMs[cand]) {
                return cand;
            }
            // Check 2 preceding cues in case of slightly overlapping timestamps
            for (int back = cand - 1; back >= 0 && back >= cand - 2; back--) {
                if (timeMs >= startMs[back] && timeMs <= endMs[back]) {
                    return back;
                }
            }
            return -1;
        }
    }

    public static final class SearchResult {
        public final List<SubtitleCandidate> candidates;
        public final int selectedIndex;
        public final SubtitleTrack selectedTrack;

        SearchResult(List<SubtitleCandidate> candidates, int selectedIndex, SubtitleTrack selectedTrack) {
            this.candidates = candidates;
            this.selectedIndex = selectedIndex;
            this.selectedTrack = selectedTrack;
        }
    }

    public interface SearchCallback {
        void onSubtitlesReady(int requestSeq, SearchResult result);
    }

    public interface LoadCallback {
        void onTrackLoaded(int requestSeq, int candidateIndex, SubtitleTrack track);
    }

    private static final class EpisodeInfo {
        final boolean isSeries;
        final int season;
        final int episode;

        EpisodeInfo(boolean isSeries, int season, int episode) {
            this.isSeries = isSeries;
            this.season = season;
            this.episode = episode;
        }
    }

    private static final class VideoHashInfo {
        final String hashHex;
        final long fileSize;

        VideoHashInfo(String hashHex, long fileSize) {
            this.hashHex = hashHex;
            this.fileSize = fileSize;
        }
    }

    private final AtomicInteger activeSeq = new AtomicInteger(0);
    private final ExecutorService executor = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(final Runnable r) {
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                    } catch (Throwable ignored) {
                    }
                    if (r != null) r.run();
                }
            }, "rc-subtitles");
            t.setDaemon(true);
            return t;
        }
    });

    public static final class IntroSegment {
        public final int startMs;
        public final int endMs;

        public IntroSegment(int startMs, int endMs) {
            this.startMs = startMs;
            this.endMs = endMs;
        }
    }

    public interface IntroCallback {
        void onIntroReady(int requestSeq, IntroSegment segment);
    }

    private static final int INTRO_CACHE_MAX = 30;
    private static final String THEINTRODB_V4_BASE = "https://api.theintrodb.org/v4/media";
    private static final String INTRODB_SEGMENTS_BASE = "https://api.introdb.app/segments";
    private final AtomicInteger activeIntroSeq = new AtomicInteger(0);
    private final Object introCacheLock = new Object();
    private final LinkedHashMap<String, IntroSegment> introCache =
            new LinkedHashMap<String, IntroSegment>(INTRO_CACHE_MAX, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, IntroSegment> eldest) {
                    return size() > INTRO_CACHE_MAX;
                }
            };

    private final Object cacheLock = new Object();
    private final LinkedHashMap<String, String> imdbIdCache =
            new LinkedHashMap<String, String>(IMDB_CACHE_MAX, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > IMDB_CACHE_MAX;
                }
            };

    public int cancelAll() {
        return activeSeq.incrementAndGet();
    }

    public int cancelIntro() {
        return activeIntroSeq.incrementAndGet();
    }

    public void shutdown() {
        cancelAll();
        cancelIntro();
        try {
            executor.shutdownNow();
        } catch (Throwable ignored) {
        }
    }

    public int lookupIntroAsync(final String pageUrl,
                                final String title,
                                final String mediaId,
                                final String mediaType,
                                final String yearHint,
                                final IntroCallback callback) {
        final int seq = activeIntroSeq.incrementAndGet();
        final EpisodeInfo ep = parseEpisode(pageUrl, title);
        final boolean isSeries = ep.isSeries || "series".equalsIgnoreCase(mediaType);
        // STRICT: Series ONLY, Episode 2+ ONLY (never Episode 1, never movies, never live TV)
        if (!isSeries || ep.episode < 2) {
            if (callback != null) {
                callback.onIntroReady(seq, null);
            }
            return seq;
        }
        final int season = ep.season > 0 ? ep.season : 1;
        final int episode = ep.episode;
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    if (seq != activeIntroSeq.get()) return;
                    IntroSegment seg = runIntroLookup(seq, pageUrl, title, mediaId, yearHint, season, episode);
                    if (seq == activeIntroSeq.get() && callback != null) {
                        callback.onIntroReady(seq, seg);
                    }
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "Failed to schedule intro lookup", t);
        }
        return seq;
    }

    private IntroSegment runIntroLookup(int introSeq, String pageUrl, String title,
                                        String mediaId, String yearHint, int season, int episode) {
        int subSeqSnapshot = activeSeq.get();
        List<String> imdbCandidates = resolveImdbCandidates(subSeqSnapshot, mediaId, "series", title, pageUrl, yearHint);
        if (introSeq != activeIntroSeq.get() || imdbCandidates == null || imdbCandidates.isEmpty()) {
            return null;
        }
        String imdbId = imdbCandidates.get(0);
        if (imdbId == null || imdbId.isEmpty()) return null;

        String cacheKey = imdbId + ":" + season + ":" + episode;
        synchronized (introCacheLock) {
            if (introCache.containsKey(cacheKey)) {
                return introCache.get(cacheKey);
            }
        }

        IntroSegment seg = fetchIntroFromTheIntroDb(introSeq, imdbId, season, episode);
        if (seg == null && introSeq == activeIntroSeq.get()) {
            seg = fetchIntroFromIntroDbApp(introSeq, imdbId, season, episode);
        }
        if (introSeq == activeIntroSeq.get()) {
            synchronized (introCacheLock) {
                introCache.put(cacheKey, seg);
            }
        }
        return seg;
    }

    private IntroSegment fetchIntroFromTheIntroDb(int introSeq, String imdbId, int season, int episode) {
        try {
            String url = THEINTRODB_V4_BASE + "?imdb_id=" + URLEncoder.encode(imdbId, "UTF-8")
                    + "&season=" + season + "&episode=" + episode;
            String json = fetchTextIntro(url, introSeq);
            if (json == null || json.isEmpty()) return null;
            JSONObject root = new JSONObject(json);
            JSONArray introArr = root.optJSONArray("intro");
            if (introArr != null && introArr.length() > 0) {
                JSONObject first = introArr.optJSONObject(0);
                if (first != null) {
                    long sMs = first.optLong("start_ms", -1L);
                    long eMs = first.optLong("end_ms", -1L);
                    if (sMs >= 0L && eMs > sMs + 5000L && eMs < Integer.MAX_VALUE) {
                        return new IntroSegment((int) sMs, (int) eMs);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "TheIntroDB lookup failed for " + imdbId, t);
        }
        return null;
    }

    private IntroSegment fetchIntroFromIntroDbApp(int introSeq, String imdbId, int season, int episode) {
        try {
            String url = INTRODB_SEGMENTS_BASE + "?imdb_id=" + URLEncoder.encode(imdbId, "UTF-8")
                    + "&season=" + season + "&episode=" + episode;
            String json = fetchTextIntro(url, introSeq);
            if (json == null || json.isEmpty()) return null;
            JSONObject root = new JSONObject(json);
            JSONObject intro = root.optJSONObject("intro");
            if (intro != null) {
                long sMs = intro.has("start_ms") && !intro.isNull("start_ms")
                        ? Math.round(intro.optDouble("start_ms", -1))
                        : Math.round(intro.optDouble("start_sec", -1) * 1000.0);
                long eMs = intro.has("end_ms") && !intro.isNull("end_ms")
                        ? Math.round(intro.optDouble("end_ms", -1))
                        : Math.round(intro.optDouble("end_sec", -1) * 1000.0);
                if (sMs >= 0L && eMs > sMs + 5000L && eMs < Integer.MAX_VALUE) {
                    return new IntroSegment((int) sMs, (int) eMs);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "IntroDB lookup failed for " + imdbId, t);
        }
        return null;
    }

    private String fetchTextIntro(String urlStr, int introSeq) {
        HttpURLConnection conn = null;
        InputStream is = null;
        try {
            if (introSeq != activeIntroSeq.get()) return null;
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            is = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = is.read(buf)) > 0) {
                if (introSeq != activeIntroSeq.get()) return null;
                int w = Math.min(n, 65536 - total);
                if (w > 0) {
                    bos.write(buf, 0, w);
                    total += w;
                }
                if (total >= 65536) break;
            }
            return new String(bos.toByteArray(), Charset.forName("UTF-8"));
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (is != null) {
                try { is.close(); } catch (Throwable ignored) {}
            }
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }

    public int searchAndSelectAsync(final String videoUrl,
                                    final Map<String, String> headers,
                                    final String pageUrl,
                                    final String title,
                                    final String mediaId,
                                    final String mediaType,
                                    final String yearHint,
                                    final int videoDurationMs,
                                    final SearchCallback callback) {
        final int seq = activeSeq.incrementAndGet();
        final Map<String, String> safeHeaders = (headers != null)
                ? new LinkedHashMap<String, String>(headers)
                : Collections.<String, String>emptyMap();
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    if (seq != activeSeq.get()) return;
                    SearchResult result = runSearchAndSelect(
                            seq, videoUrl, safeHeaders, pageUrl, title, mediaId, mediaType, yearHint, videoDurationMs);
                    if (seq == activeSeq.get() && callback != null) {
                        callback.onSubtitlesReady(seq, result);
                    }
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "Failed to schedule subtitle search", t);
        }
        return seq;
    }

    public void loadCandidateAsync(final int expectedSeq,
                                   final int candidateIndex,
                                   final SubtitleCandidate candidate,
                                   final LoadCallback callback) {
        if (candidate == null || candidate.url == null || candidate.url.isEmpty()) return;
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    if (expectedSeq != activeSeq.get()) return;
                    SubtitleTrack track = downloadAndParseTrack(candidate.url, expectedSeq);
                    if (expectedSeq == activeSeq.get() && callback != null) {
                        callback.onTrackLoaded(expectedSeq, candidateIndex, track);
                    }
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "Failed to schedule subtitle track load", t);
        }
    }

    private SearchResult runSearchAndSelect(int seq,
                                            String videoUrl,
                                            Map<String, String> headers,
                                            String pageUrl,
                                            String title,
                                            String mediaId,
                                            String mediaType,
                                            String yearHint,
                                            int videoDurationMs) {
        EpisodeInfo ep = parseEpisode(pageUrl, title);
        boolean isSeries = ep.isSeries || "series".equalsIgnoreCase(mediaType);
        String resolvedType = isSeries ? "series" : "movie";
        int season = ep.season > 0 ? ep.season : 1;
        int episode = ep.episode > 0 ? ep.episode : 1;

        List<String> imdbCandidates = resolveImdbCandidates(seq, mediaId, resolvedType, title, pageUrl, yearHint);
        if (seq != activeSeq.get()) {
            return new SearchResult(Collections.<SubtitleCandidate>emptyList(), -1, null);
        }

        // Layer 1: compute OpenSubtitles 64-bit video hash via two 64 KB Range requests
        VideoHashInfo hashInfo = computeOpenSubtitlesHash(videoUrl, headers, seq);
        if (seq != activeSeq.get()) {
            return new SearchResult(Collections.<SubtitleCandidate>emptyList(), -1, null);
        }

        SearchResult bestOverall = tryCandidatesForType(
                seq, resolvedType, isSeries, season, episode, imdbCandidates, hashInfo, videoDurationMs);
        if (seq != activeSeq.get()) {
            return new SearchResult(Collections.<SubtitleCandidate>emptyList(), -1, null);
        }
        if (bestOverall != null && bestOverall.selectedTrack != null) {
            return bestOverall;
        }

        // Try opposite type as fallback in case movie/series classification differed
        String altType = "series".equals(resolvedType) ? "movie" : "series";
        boolean altIsSeries = "series".equals(altType);
        List<String> altImdbCandidates = resolveImdbCandidates(seq, "", altType, title, pageUrl, yearHint);
        if (seq != activeSeq.get()) {
            return new SearchResult(Collections.<SubtitleCandidate>emptyList(), -1, null);
        }
        SearchResult altResult = tryCandidatesForType(
                seq, altType, altIsSeries, season, episode, altImdbCandidates, hashInfo, videoDurationMs);
        if (altResult != null && altResult.selectedTrack != null) {
            return altResult;
        }
        if (bestOverall != null && !bestOverall.candidates.isEmpty()) {
            return bestOverall;
        }
        if (altResult != null) {
            return altResult;
        }
        return new SearchResult(Collections.<SubtitleCandidate>emptyList(), -1, null);
    }

    private SearchResult tryCandidatesForType(int seq, String type, boolean isSeries,
                                              int season, int episode, List<String> imdbCandidates,
                                              VideoHashInfo hashInfo, int videoDurationMs) {
        if (imdbCandidates == null || imdbCandidates.isEmpty()) return null;
        SearchResult firstNonEmpty = null;
        for (int ci = 0; ci < imdbCandidates.size() && ci < 4; ci++) {
            if (seq != activeSeq.get()) return null;
            String imdbId = imdbCandidates.get(ci);
            if (imdbId == null || imdbId.isEmpty()) continue;

            String queryId = isSeries ? (imdbId + ":" + season + ":" + episode) : imdbId;
            // Only use videoHash on the very first candidate to avoid duplicate hash calls
            VideoHashInfo useHash = (ci == 0) ? hashInfo : null;
            List<SubtitleCandidate> candidates = fetchCandidates(type, imdbId, isSeries, season, episode, queryId, useHash, seq);
            if (seq != activeSeq.get()) return null;
            if (candidates.isEmpty()) continue;

            // Layer 2: Auto-select best synced PT-BR candidate (dubbing/CC/official streaming + runtime fit)
            int bestIdx = -1;
            SubtitleTrack bestTrack = null;
            double bestScore = -1e9;
            int evaluated = 0;
            for (int i = 0; i < candidates.size() && evaluated < 4; i++) {
                SubtitleCandidate c = candidates.get(i);
                evaluated++;
                SubtitleTrack parsed = downloadAndParseTrack(c.url, seq);
                if (seq != activeSeq.get()) return null;
                if (parsed == null || parsed.count < 5) continue;

                double score = scoreTrackFit(parsed, c, videoDurationMs);
                if (score > bestScore) {
                    bestScore = score;
                    bestIdx = i;
                    bestTrack = parsed;
                }
                if (score >= 150.0d && c.langPriority == 0 && (c.hashMatched || c.qualityScore >= 80)) {
                    break;
                }
            }

            if (bestTrack != null) {
                boolean runtimeMismatch = false;
                if (videoDurationMs > 60000 && bestTrack.lastEndMs > 0) {
                    double ratio = (double) bestTrack.lastEndMs / (double) videoDurationMs;
                    if (ratio < 0.55d || ratio > 1.15d) {
                        runtimeMismatch = true;
                    }
                }
                SearchResult res = new SearchResult(candidates, bestIdx, bestTrack);
                if (firstNonEmpty == null) firstNonEmpty = res;
                if (!runtimeMismatch) {
                    // Cache the verified winning IMDb ID for this title
                    return res;
                }
            }
        }
        return firstNonEmpty;
    }

    private static double scoreTrackFit(SubtitleTrack track, SubtitleCandidate cand, int videoDurationMs) {
        double score = 0.0d;
        if (cand.hashMatched) score += 60.0d;
        if (cand.langPriority == 0) score += 16.0d; // PT-BR
        else if (cand.langPriority == 1) score += 6.0d; // PT
        score += cand.qualityScore * 0.6d;

        if (track.count >= 80) score += 10.0d;
        else if (track.count >= 30) score += 5.0d;
        else score -= 15.0d;

        if (videoDurationMs > 60000 && track.lastEndMs > 0) {
            double ratio = (double) track.lastEndMs / (double) videoDurationMs;
            if (ratio >= 0.82d && ratio <= 1.005d) {
                score += 80.0d;
            } else if (ratio >= 0.72d && ratio <= 1.02d) {
                score += 55.0d;
            } else if (ratio > 1.02d && ratio <= 1.06d) {
                score -= 20.0d;
            } else if (ratio > 1.06d) {
                score -= 60.0d;
            } else if (ratio < 0.60d) {
                score -= 55.0d;
            }
        }
        return score;
    }

    private List<SubtitleCandidate> fetchCandidates(String type, String imdbId, boolean isSeries,
                                                    int season, int episode, String queryId,
                                                    VideoHashInfo hashInfo, int seq) {
        List<SubtitleCandidate> list = new ArrayList<SubtitleCandidate>();
        HashSet<String> seenUrls = new HashSet<String>();
        Map<String, String> restHeaders = new HashMap<String, String>();
        restHeaders.put("User-Agent", OS_REST_USER_AGENT);

        // 1) Primary: OpenSubtitles REST API (Portuguese only, full release/CC/SDH/auto-translation metadata)
        String numImdb = stripImdbPrefix(imdbId);
        if (hashInfo != null && seq == activeSeq.get()) {
            String restHashUrl = OPENSUBTITLES_REST_BASE
                    + "moviebytesize-" + hashInfo.fileSize
                    + "/moviehash-" + hashInfo.hashHex
                    + "/sublanguageid-pob,por";
            parseOpenSubtitlesRestJson(
                    fetchText(restHashUrl, restHeaders, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, seq),
                    list, seenUrls, true);
        }

        if (!numImdb.isEmpty() && seq == activeSeq.get()) {
            // OpenSubtitles REST requires query path params in alphabetical order
            String restUrl = isSeries
                    ? (OPENSUBTITLES_REST_BASE + "episode-" + episode + "/imdbid-" + numImdb + "/season-" + season + "/sublanguageid-pob,por")
                    : (OPENSUBTITLES_REST_BASE + "imdbid-" + numImdb + "/sublanguageid-pob,por");
            parseOpenSubtitlesRestJson(
                    fetchText(restUrl, restHeaders, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, seq),
                    list, seenUrls, false);
        }

        // 2) Fallback: Stremio OpenSubtitles v3 (still strictly PT-BR / PT only)
        if (list.size() < 2 && seq == activeSeq.get()) {
            if (hashInfo != null) {
                String hashUrl = OPENSUBTITLES_V3_BASE + type + "/" + queryId
                        + "/videoHash=" + hashInfo.hashHex + "&videoSize=" + hashInfo.fileSize + ".json";
                parseOpenSubtitlesJson(fetchText(hashUrl, null, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, seq), list, seenUrls);
            }
            if (list.size() < 2 && seq == activeSeq.get()) {
                String plainUrl = OPENSUBTITLES_V3_BASE + type + "/" + queryId + ".json";
                parseOpenSubtitlesJson(fetchText(plainUrl, null, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, seq), list, seenUrls);
            }
        }

        if (list.isEmpty()) return list;

        Collections.sort(list, new Comparator<SubtitleCandidate>() {
            @Override
            public int compare(SubtitleCandidate a, SubtitleCandidate b) {
                if (a.langPriority != b.langPriority) return a.langPriority - b.langPriority;
                int aRank = a.qualityScore + (a.hashMatched ? 70 : 0);
                int bRank = b.qualityScore + (b.hashMatched ? 70 : 0);
                if (aRank != bRank) return bRank - aRank;
                if (a.hashMatched != b.hashMatched) return a.hashMatched ? -1 : 1;
                return 0;
            }
        });

        // Portuguese-only picker: up to 8 PT-BR + 2 PT
        int[] limits = new int[]{8, 2};
        int[] counts = new int[]{0, 0};
        List<SubtitleCandidate> finalList = new ArrayList<SubtitleCandidate>();
        for (int i = 0; i < list.size(); i++) {
            SubtitleCandidate c = list.get(i);
            int p = c.langPriority;
            if (p < 0 || p >= limits.length) continue;
            if (counts[p] >= limits[p]) continue;
            counts[p]++;
            String baseLabel = (p == 0) ? "PT-BR" : "PT";
            String tagPart = (c.tag != null && !c.tag.isEmpty()) ? (" " + c.tag) : "";
            String numbered = baseLabel + tagPart + " " + counts[p] + (c.hashMatched ? " \u2605" : "");
            finalList.add(new SubtitleCandidate(c.id, c.url, c.langCode, numbered, c.hashMatched, p, c.qualityScore, c.tag));
        }
        return finalList;
    }

    private static String stripImdbPrefix(String imdbId) {
        if (imdbId == null) return "";
        String s = imdbId.trim().toLowerCase(Locale.US);
        if (s.startsWith("tt")) s = s.substring(2);
        return s.replaceAll("[^0-9]", "");
    }

    private static void parseOpenSubtitlesRestJson(String json, List<SubtitleCandidate> out,
                                                   HashSet<String> seenUrls, boolean fromHashQuery) {
        if (json == null || json.isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String lang = obj.optString("SubLanguageID", obj.optString("ISO639", "")).trim().toLowerCase(Locale.US);
                int prio = mapLangPriority(lang);
                if (prio < 0) continue;
                if ("1".equals(obj.optString("SubAutoTranslation", "0"))) continue;
                if ("1".equals(obj.optString("SubForeignPartsOnly", "0"))) continue;
                if ("1".equals(obj.optString("SubBad", "0"))) continue;
                int sumCd = obj.optInt("SubSumCD", 1);
                if (sumCd > 1) continue;

                String url = obj.optString("SubDownloadLink", "").trim();
                if (url.isEmpty() || !seenUrls.add(url)) continue;

                String fileName = obj.optString("SubFileName", "");
                String relName = obj.optString("MovieReleaseName", "");
                String comment = obj.optString("SubAuthorComment", "");
                boolean isHi = "1".equals(obj.optString("SubHearingImpaired", "0"));
                boolean isTrusted = "1".equals(obj.optString("SubFromTrusted", "0"));
                int downloads = 0;
                try { downloads = Integer.parseInt(obj.optString("SubDownloadsCnt", "0")); } catch (Exception ignored) {}
                boolean hashMatched = fromHashQuery || "moviehash".equalsIgnoreCase(obj.optString("MatchedBy", ""));

                int[] qOut = new int[1];
                String tag = scoreDubbingMetadata(fileName, relName, comment, isHi, isTrusted, downloads, qOut);
                String id = obj.optString("IDSubtitleFile", String.valueOf(i));
                out.add(new SubtitleCandidate(id, url, lang, lang, hashMatched, prio, qOut[0], tag));
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to parse OpenSubtitles REST JSON", t);
        }
    }

    private static String scoreDubbingMetadata(String fileName, String relName, String comment,
                                               boolean isHi, boolean isTrusted, int downloads, int[] scoreOut) {
        String meta = ((fileName != null ? fileName : "") + " "
                + (relName != null ? relName : "") + " "
                + (comment != null ? comment : "")).toLowerCase(Locale.US);
        int score = 0;
        String tag = "";

        // Strongest signal for subtitles that match Brazilian Portuguese dubbing:
        // Closed Captions (CC) / SDH / explicit Dublado / Dubbing transcription
        boolean isDubOrCc = isHi
                || meta.contains("dublado") || meta.contains(".dub.") || meta.contains("_dub_") || meta.contains("[dub")
                || meta.contains("closed caption") || meta.contains(".cc.") || meta.contains("_cc_") || meta.contains("[cc]") || meta.contains("(cc)")
                || meta.contains("sdh") || meta.contains("para surdos") || meta.contains("deficientes auditivos");
        if (isDubOrCc) {
            score += 95;
            tag = "CC";
        }

        // Official Brazilian streaming releases (Netflix, Prime, Disney+, Max, Globoplay, Apple TV+)
        boolean isOfficialStream = meta.contains("netflix") || meta.contains(".nf.") || meta.contains("_nf_")
                || meta.contains("amzn") || meta.contains("amazon") || meta.contains("prime")
                || meta.contains("dsnp") || meta.contains("disney")
                || meta.contains("hmax") || meta.contains("hbomax") || meta.contains(".max.")
                || meta.contains("atvp") || meta.contains("globoplay") || meta.contains("paramount") || meta.contains("pmtp")
                || meta.contains("oficial") || meta.contains("official");
        if (isOfficialStream) {
            score += 55;
            if (tag.isEmpty()) tag = "WEB";
        } else if (meta.contains("web-dl") || meta.contains("webdl") || meta.contains("webrip") || meta.contains("web.")) {
            score += 30;
            if (tag.isEmpty()) tag = "WEB";
        } else if (meta.contains("bluray") || meta.contains("bdrip") || meta.contains("brrip")) {
            score += 12;
        }

        // Penalize amateur fan-subs / literal translations / cam rips
        if (meta.contains("insubs") || meta.contains("legendas.tv") || meta.contains("traduzido")
                || meta.contains("google") || meta.contains("auto") || meta.contains("machine")) {
            score -= 35;
        }
        if (meta.contains("cam") || meta.contains("hdts") || meta.contains("telesync") || meta.contains("dvdrip")) {
            score -= 20;
        }

        if (isTrusted) score += 18;
        if (downloads > 0) {
            score += Math.min(24, (int) (Math.log10(downloads + 1) * 5.0d));
        }
        scoreOut[0] = score;
        return tag;
    }

    private static void parseOpenSubtitlesJson(String json, List<SubtitleCandidate> out, HashSet<String> seenUrls) {
        if (json == null || json.isEmpty()) return;
        try {
            JSONObject root = new JSONObject(json);
            JSONArray arr = root.optJSONArray("subtitles");
            if (arr == null) return;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String url = obj.optString("url", "").trim();
                if (url.isEmpty() || !seenUrls.add(url)) continue;
                String lang = obj.optString("lang", "").trim().toLowerCase(Locale.US);
                int prio = mapLangPriority(lang);
                if (prio < 0) continue;
                String id = obj.optString("id", String.valueOf(i));
                boolean hashMatched = "h".equalsIgnoreCase(obj.optString("m", ""));
                String fName = obj.optString("subtitleFileName", "");
                String rName = obj.optString("movieReleaseName", "");
                int[] qOut = new int[1];
                String tag = scoreDubbingMetadata(fName, rName, "", false, false, 0, qOut);
                out.add(new SubtitleCandidate(id, url, lang, lang, hashMatched, prio, qOut[0], tag));
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to parse OpenSubtitles JSON", t);
        }
    }

    private static int mapLangPriority(String lang) {
        if ("pob".equals(lang) || "pb".equals(lang) || "pt-br".equals(lang) || "pt_br".equals(lang) || "brazilian".equals(lang)) {
            return 0;
        }
        if ("por".equals(lang) || "pt".equals(lang) || "portuguese".equals(lang)) {
            return 1;
        }
        return -1;
    }

    private static final class ScoredImdb {
        final String id;
        final int score;
        final int rankIdx;

        ScoredImdb(String id, int score, int rankIdx) {
            this.id = id;
            this.score = score;
            this.rankIdx = rankIdx;
        }
    }

    private List<String> resolveImdbCandidates(int seq, String mediaId, String type, String rawTitle, String pageUrl, String yearHint) {
        List<String> out = new ArrayList<String>();
        HashSet<String> seen = new HashSet<String>();
        if (seq != activeSeq.get()) return out;

        if (mediaId != null) {
            String trimmedId = mediaId.trim();
            if (IMDB_ID_PATTERN.matcher(trimmedId).matches()) {
                String low = trimmedId.toLowerCase(Locale.US);
                if (seen.add(low)) out.add(low);
            } else if (trimmedId.startsWith("tmdb:")) {
                String cached = getCachedImdb(trimmedId);
                if (cached != null) {
                    if (seen.add(cached)) out.add(cached);
                } else {
                    String fromTmdb = fetchImdbFromTmdbMeta(type, trimmedId, seq);
                    if (fromTmdb != null) {
                        putCachedImdb(trimmedId, fromTmdb);
                        if (seen.add(fromTmdb)) out.add(fromTmdb);
                    }
                }
            }
        }

        String cleanedTitle = cleanTitleForSearch(rawTitle, pageUrl);
        if (cleanedTitle.length() < 2) return out;

        int targetYear = extractYear(yearHint);
        if (targetYear == 0) targetYear = extractYear(rawTitle);
        if (targetYear == 0) targetYear = extractYear(pageUrl);

        String cacheKey = type + "|" + cleanedTitle.toLowerCase(Locale.US) + "|" + targetYear;
        String cached = getCachedImdb(cacheKey);
        if (cached != null && seen.add(cached)) {
            out.add(cached);
        }

        // 1. Query TMDB PT-BR FIRST (RedeCanais titles are Brazilian Portuguese, e.g., "Duna" -> tt1160419)
        List<ScoredImdb> tmdbHits = searchTmdbPtCandidates(type, cleanedTitle, targetYear, seq);
        for (int i = 0; i < tmdbHits.size() && out.size() < 4; i++) {
            String id = tmdbHits.get(i).id;
            if (id != null && !id.isEmpty() && seen.add(id)) {
                out.add(id);
            }
        }
        if (seq != activeSeq.get()) return out;

        // 2. Also query Cinemeta as fallback/supplement (handles original English titles & rare PT misses)
        if (out.size() < 2) {
            List<ScoredImdb> cmHits = searchCinemetaCandidates(type, cleanedTitle, targetYear, seq);
            for (int i = 0; i < cmHits.size() && out.size() < 5; i++) {
                String id = cmHits.get(i).id;
                if (id != null && !id.isEmpty() && seen.add(id)) {
                    out.add(id);
                }
            }
        }

        if (!out.isEmpty() && cached == null) {
            putCachedImdb(cacheKey, out.get(0));
        }
        return out;
    }

    private String fetchImdbFromTmdbMeta(String type, String tmdbId, int seq) {
        try {
            String encodedId = URLEncoder.encode(tmdbId, "UTF-8");
            String url = TMDB_META_BASE + type + "/" + encodedId + ".json";
            String json = fetchText(url, null, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, seq);
            if (json == null || json.isEmpty()) return null;
            JSONObject root = new JSONObject(json);
            JSONObject meta = root.optJSONObject("meta");
            if (meta == null) return null;
            String imdb = meta.optString("imdb_id", "").trim();
            if (IMDB_ID_PATTERN.matcher(imdb).matches()) return imdb.toLowerCase(Locale.US);
            String id = meta.optString("id", "").trim();
            if (IMDB_ID_PATTERN.matcher(id).matches()) return id.toLowerCase(Locale.US);
        } catch (Throwable t) {
            Log.w(TAG, "TMDB meta lookup failed for " + tmdbId, t);
        }
        return null;
    }

    private List<ScoredImdb> searchCinemetaCandidates(String type, String query, int targetYear, int seq) {
        List<ScoredImdb> ranked = new ArrayList<ScoredImdb>();
        try {
            String encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20");
            String url = CINEMETA_SEARCH_BASE + type + "/top/search=" + encoded + ".json";
            String json = fetchText(url, null, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, seq);
            if (json == null || json.isEmpty()) return ranked;
            JSONObject root = new JSONObject(json);
            JSONArray metas = root.optJSONArray("metas");
            if (metas == null || metas.length() == 0) return ranked;

            String normQuery = normalizeForCompare(query);
            int limit = Math.min(metas.length(), 8);
            for (int i = 0; i < limit; i++) {
                JSONObject m = metas.optJSONObject(i);
                if (m == null) continue;
                String id = m.optString("id", "").trim();
                if (!IMDB_ID_PATTERN.matcher(id).matches()) continue;
                String name = m.optString("name", "").trim();
                int y = extractYear(m.optString("releaseInfo", ""));
                int score = scoreTitleMatch(normQuery, normalizeForCompare(name), targetYear, y, i);
                if (score >= 20) {
                    ranked.add(new ScoredImdb(id.toLowerCase(Locale.US), score, i));
                }
            }
            Collections.sort(ranked, new Comparator<ScoredImdb>() {
                @Override
                public int compare(ScoredImdb a, ScoredImdb b) {
                    if (b.score != a.score) return b.score - a.score;
                    return a.rankIdx - b.rankIdx;
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "Cinemeta search failed for " + query, t);
        }
        return ranked;
    }

    private List<ScoredImdb> searchTmdbPtCandidates(String type, String query, int targetYear, int seq) {
        List<ScoredImdb> ranked = new ArrayList<ScoredImdb>();
        try {
            String encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20");
            String url = TMDB_PT_SEARCH_BASE + type + "/tmdb.top/search=" + encoded + ".json";
            String json = fetchText(url, null, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, seq);
            if (json == null || json.isEmpty()) return ranked;
            JSONObject root = new JSONObject(json);
            JSONArray metas = root.optJSONArray("metas");
            if (metas == null || metas.length() == 0) return ranked;

            String normQuery = normalizeForCompare(query);
            int limit = Math.min(metas.length(), 8);
            for (int i = 0; i < limit; i++) {
                JSONObject m = metas.optJSONObject(i);
                if (m == null) continue;
                String imdb = m.optString("imdb_id", "").trim();
                String id = m.optString("id", "").trim();
                String chosenId = IMDB_ID_PATTERN.matcher(imdb).matches() ? imdb : id;
                if (chosenId.isEmpty()) continue;
                String name = m.optString("name", "").trim();
                int y = extractYear(m.optString("releaseInfo", ""));
                int score = scoreTitleMatch(normQuery, normalizeForCompare(name), targetYear, y, i);
                if (score >= 15) {
                    if (IMDB_ID_PATTERN.matcher(chosenId).matches()) {
                        ranked.add(new ScoredImdb(chosenId.toLowerCase(Locale.US), score, i));
                    } else if (chosenId.startsWith("tmdb:") && ranked.size() < 2) {
                        String resolved = fetchImdbFromTmdbMeta(type, chosenId, seq);
                        if (resolved != null && !resolved.isEmpty()) {
                            ranked.add(new ScoredImdb(resolved, score, i));
                        }
                    }
                }
            }
            Collections.sort(ranked, new Comparator<ScoredImdb>() {
                @Override
                public int compare(ScoredImdb a, ScoredImdb b) {
                    if (b.score != a.score) return b.score - a.score;
                    return a.rankIdx - b.rankIdx;
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "TMDB PT-BR search failed for " + query, t);
        }
        return ranked;
    }

    private static int scoreTitleMatch(String normQuery, String normCand, int targetYear, int candYear, int rankIdx) {
        if (normQuery.isEmpty() || normCand.isEmpty()) return 0;
        int score = 0;
        if (normQuery.equals(normCand)) {
            score += 90;
        } else if (normCand.startsWith(normQuery) || normQuery.startsWith(normCand)) {
            score += 65;
        } else if (normCand.contains(normQuery) || normQuery.contains(normCand)) {
            score += 45;
        } else {
            String[] qWords = normQuery.split(" ");
            int hits = 0;
            for (int i = 0; i < qWords.length; i++) {
                if (qWords[i].length() >= 2 && normCand.contains(qWords[i])) hits++;
            }
            if (qWords.length > 0 && hits > 0) {
                score += (hits * 40) / qWords.length;
            }
        }
        if (targetYear > 0 && candYear > 0) {
            int diff = Math.abs(targetYear - candYear);
            if (diff == 0) {
                score += 45;
                if (rankIdx == 0) score += 25;
            } else if (diff == 1) {
                score += 20;
            } else if (diff >= 4) {
                score -= 30;
            }
        }
        // Favor higher-ranked (more popular) matches strongly so obscure titles don't beat blockbusters
        score -= rankIdx * 10;
        return score;
    }

    /**
     * Standard OpenSubtitles 64-bit hash: fileSize + sumLE64(first 64 KB) + sumLE64(last 64 KB).
     * Uses only two 64 KB Range requests (~128 KB total) for instant exact-release sync.
     */
    private VideoHashInfo computeOpenSubtitlesHash(String videoUrl, Map<String, String> headers, int seq) {
        if (videoUrl == null || videoUrl.isEmpty() || seq != activeSeq.get()) return null;
        String lower = videoUrl.toLowerCase(Locale.US);
        if (lower.contains(".m3u8") || (!lower.startsWith("http://") && !lower.startsWith("https://"))) {
            return null;
        }

        byte[] head = new byte[HASH_CHUNK_BYTES];
        long[] totalOut = new long[]{-1L};
        int headRead = fetchRangeBytes(videoUrl, headers, 0L, HASH_CHUNK_BYTES - 1L, head, totalOut, seq);
        long fileSize = totalOut[0];
        if (headRead < HASH_CHUNK_BYTES || fileSize < (HASH_CHUNK_BYTES * 2L) || seq != activeSeq.get()) {
            return null;
        }

        long hash = fileSize + sumLittleEndianLongs(head, HASH_CHUNK_BYTES);
        // Reuse the same 64 KB buffer for the tail to minimize RAM allocations
        long tailStart = fileSize - HASH_CHUNK_BYTES;
        int tailRead = fetchRangeBytes(videoUrl, headers, tailStart, fileSize - 1L, head, null, seq);
        if (tailRead < HASH_CHUNK_BYTES || seq != activeSeq.get()) {
            return null;
        }

        hash += sumLittleEndianLongs(head, HASH_CHUNK_BYTES);
        String hex = String.format(Locale.US, "%016x", hash);
        return new VideoHashInfo(hex, fileSize);
    }

    private int fetchRangeBytes(String urlStr, Map<String, String> headers, long start, long end,
                                byte[] dst, long[] totalSizeOut, int seq) {
        HttpURLConnection conn = null;
        InputStream is = null;
        try {
            if (seq != activeSeq.get()) return -1;
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(HASH_CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(HASH_READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        conn.setRequestProperty(entry.getKey(), entry.getValue());
                    }
                }
            }
            conn.setRequestProperty("Range", "bytes=" + start + "-" + end);
            int code = conn.getResponseCode();
            if (code != 206) {
                return -1;
            }
            if (totalSizeOut != null) {
                String cr = conn.getHeaderField("Content-Range");
                if (cr != null) {
                    Matcher m = CONTENT_RANGE_TOTAL.matcher(cr);
                    if (m.find()) {
                        totalSizeOut[0] = Long.parseLong(m.group(1));
                    }
                }
            }
            is = conn.getInputStream();
            int offset = 0;
            while (offset < dst.length) {
                if (seq != activeSeq.get()) return -1;
                int n = is.read(dst, offset, dst.length - offset);
                if (n <= 0) break;
                offset += n;
            }
            return offset;
        } catch (Throwable ignored) {
            return -1;
        } finally {
            if (is != null) {
                try { is.close(); } catch (Throwable ignored) {}
            }
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }

    private static long sumLittleEndianLongs(byte[] buf, int len) {
        ByteBuffer bb = ByteBuffer.wrap(buf, 0, len).order(ByteOrder.LITTLE_ENDIAN);
        long sum = 0L;
        int longs = len / 8;
        for (int i = 0; i < longs; i++) {
            sum += bb.getLong();
        }
        return sum;
    }

    private SubtitleTrack downloadAndParseTrack(String urlStr, int seq) {
        Map<String, String> headers = null;
        if (urlStr != null && urlStr.toLowerCase(Locale.US).contains("opensubtitles.org")) {
            headers = new HashMap<String, String>();
            headers.put("User-Agent", OS_REST_USER_AGENT);
        }
        byte[] raw = fetchBytes(urlStr, headers, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, MAX_SUBTITLE_BYTES, seq);
        if (raw == null || raw.length == 0 || seq != activeSeq.get()) return null;
        if (raw.length >= 2 && (raw[0] & 0xFF) == 0x1F && (raw[1] & 0xFF) == 0x8B) {
            raw = gunzipBytes(raw);
            if (raw == null || raw.length == 0) return null;
        }
        return parseSubtitleBytes(raw);
    }

    private static byte[] gunzipBytes(byte[] gz) {
        GZIPInputStream gis = null;
        try {
            gis = new GZIPInputStream(new ByteArrayInputStream(gz));
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = gis.read(buf)) > 0) {
                int toWrite = Math.min(n, MAX_SUBTITLE_BYTES - total);
                if (toWrite > 0) {
                    bos.write(buf, 0, toWrite);
                    total += toWrite;
                }
                if (total >= MAX_SUBTITLE_BYTES) break;
            }
            return bos.toByteArray();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to gunzip subtitle", t);
            return null;
        } finally {
            if (gis != null) {
                try { gis.close(); } catch (Throwable ignored) {}
            }
        }
    }

    static SubtitleTrack parseSubtitleBytes(byte[] raw) {
        if (raw == null || raw.length == 0) return null;
        String text = decodeSubtitleBytes(raw);
        if (text == null || text.isEmpty()) return null;

        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n");

        int cap = 256;
        int[] starts = new int[cap];
        int[] ends = new int[cap];
        String[] texts = new String[cap];
        int count = 0;

        int i = 0;
        int n = lines.length;
        StringBuilder cueBuf = new StringBuilder(128);

        while (i < n) {
            String line = lines[i].trim();
            i++;
            if (line.indexOf("-->") < 0) continue;

            Matcher m = TIME_RANGE_PATTERN.matcher(line);
            if (!m.find()) continue;

            int sMs = parseTimestampMs(m.group(1), m.group(2), m.group(3), m.group(4));
            int eMs = parseTimestampMs(m.group(5), m.group(6), m.group(7), m.group(8));
            if (eMs <= sMs) eMs = sMs + 1500;

            cueBuf.setLength(0);
            while (i < n) {
                String tl = lines[i];
                if (tl.trim().isEmpty()) {
                    i++;
                    break;
                }
                if (tl.indexOf("-->") >= 0 && TIME_RANGE_PATTERN.matcher(tl).find()) {
                    break;
                }
                String cleaned = cleanCueLine(tl);
                if (!cleaned.isEmpty()) {
                    if (cueBuf.length() > 0) cueBuf.append('\n');
                    cueBuf.append(cleaned);
                }
                i++;
            }

            if (cueBuf.length() == 0) continue;
            String cueText = cueBuf.toString();
            if (isPromoCue(cueText)) continue;

            if (count >= cap) {
                cap = cap * 2;
                starts = Arrays.copyOf(starts, cap);
                ends = Arrays.copyOf(ends, cap);
                texts = Arrays.copyOf(texts, cap);
            }
            starts[count] = sMs;
            ends[count] = eMs;
            texts[count] = cueText;
            count++;
        }

        if (count == 0) return null;

        // Shrink arrays to exact size to avoid wasting RAM
        if (count < starts.length) {
            starts = Arrays.copyOf(starts, count);
            ends = Arrays.copyOf(ends, count);
            texts = Arrays.copyOf(texts, count);
        }

        // Ensure cues are sorted by startMs (rare SRTs can be slightly out of order)
        boolean sorted = true;
        for (int k = 1; k < count; k++) {
            if (starts[k] < starts[k - 1]) {
                sorted = false;
                break;
            }
        }
        if (!sorted) {
            sortCuesByStart(starts, ends, texts, count);
        }

        return new SubtitleTrack(starts, ends, texts, count);
    }

    private static void sortCuesByStart(int[] starts, int[] ends, String[] texts, int count) {
        // Simple insertion sort: O(N) on nearly-sorted subtitle lists, zero object allocations
        for (int i = 1; i < count; i++) {
            int s = starts[i];
            int e = ends[i];
            String t = texts[i];
            int j = i - 1;
            while (j >= 0 && starts[j] > s) {
                starts[j + 1] = starts[j];
                ends[j + 1] = ends[j];
                texts[j + 1] = texts[j];
                j--;
            }
            starts[j + 1] = s;
            ends[j + 1] = e;
            texts[j + 1] = t;
        }
    }

    private static String decodeSubtitleBytes(byte[] raw) {
        int offset = 0;
        if (raw.length >= 3 && (raw[0] & 0xFF) == 0xEF && (raw[1] & 0xFF) == 0xBB && (raw[2] & 0xFF) == 0xBF) {
            offset = 3;
            return new String(raw, offset, raw.length - offset, Charset.forName("UTF-8"));
        }
        if (isValidUtf8(raw)) {
            return new String(raw, Charset.forName("UTF-8"));
        }
        try {
            return new String(raw, Charset.forName("windows-1252"));
        } catch (Throwable ignored) {
            return new String(raw, Charset.forName("ISO-8859-1"));
        }
    }

    private static boolean isValidUtf8(byte[] bytes) {
        int i = 0;
        int len = bytes.length;
        while (i < len) {
            int b = bytes[i] & 0xFF;
            if (b < 0x80) {
                i++;
            } else if ((b & 0xE0) == 0xC0) {
                if (i + 1 >= len || (bytes[i + 1] & 0xC0) != 0x80 || b < 0xC2) return false;
                i += 2;
            } else if ((b & 0xF0) == 0xE0) {
                if (i + 2 >= len || (bytes[i + 1] & 0xC0) != 0x80 || (bytes[i + 2] & 0xC0) != 0x80) return false;
                i += 3;
            } else if ((b & 0xF8) == 0xF0) {
                if (i + 3 >= len || (bytes[i + 1] & 0xC0) != 0x80 || (bytes[i + 2] & 0xC0) != 0x80 || (bytes[i + 3] & 0xC0) != 0x80) return false;
                i += 4;
            } else {
                return false;
            }
        }
        return true;
    }

    private static int parseTimestampMs(String hStr, String mStr, String sStr, String msStr) {
        int h = (hStr != null && !hStr.isEmpty()) ? Integer.parseInt(hStr) : 0;
        int m = Integer.parseInt(mStr);
        int s = Integer.parseInt(sStr);
        int ms = Integer.parseInt(msStr);
        if (msStr.length() == 1) ms *= 100;
        else if (msStr.length() == 2) ms *= 10;
        return ((h * 3600) + (m * 60) + s) * 1000 + ms;
    }

    private static String cleanCueLine(String raw) {
        if (raw == null) return "";
        String s = SSA_TAG_PATTERN.matcher(raw).replaceAll("");
        s = HTML_TAG_PATTERN.matcher(s).replaceAll("");
        s = s.replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ")
                .trim();
        return s;
    }

    private static boolean isPromoCue(String text) {
        String low = text.toLowerCase(Locale.US);
        return low.contains("opensubtitles.org")
                || low.contains("opensubtitles.com")
                || low.contains("legendas.tv")
                || low.contains("subscene.com")
                || low.contains("advertise your product or brand here");
    }

    static EpisodeInfo parseEpisode(String pageUrl, String title) {
        String combined = ((title != null ? title : "") + " " + (pageUrl != null ? pageUrl : "")).trim();
        if (combined.isEmpty()) return new EpisodeInfo(false, 0, 0);

        Matcher m = EP_SXE_PATTERN.matcher(combined);
        if (m.find()) {
            return new EpisodeInfo(true, safeInt(m.group(1), 1), safeInt(m.group(2), 1));
        }
        m = EP_PT_TEMP_FIRST.matcher(combined);
        if (m.find()) {
            return new EpisodeInfo(true, safeInt(m.group(1), 1), safeInt(m.group(2), 1));
        }
        m = EP_PT_TEMP_WORD.matcher(combined);
        if (m.find()) {
            return new EpisodeInfo(true, safeInt(m.group(1), 1), safeInt(m.group(2), 1));
        }
        m = EP_TXE_PATTERN.matcher(combined);
        if (m.find()) {
            return new EpisodeInfo(true, safeInt(m.group(1), 1), safeInt(m.group(2), 1));
        }
        m = EP_NXN_PATTERN.matcher(combined);
        if (m.find()) {
            int s = safeInt(m.group(1), 0);
            int e = safeInt(m.group(2), 0);
            if (s >= 1 && s <= 40 && e >= 1 && e <= 500) {
                return new EpisodeInfo(true, s, e);
            }
        }
        m = EP_ONLY_PATTERN.matcher(combined);
        if (m.find()) {
            return new EpisodeInfo(true, 1, safeInt(m.group(1), 1));
        }
        return new EpisodeInfo(false, 0, 0);
    }

    private static String cleanTitleForSearch(String rawTitle, String pageUrl) {
        String s = cleanTitleChunk(rawTitle);
        if (s.length() < 2 && pageUrl != null && !pageUrl.isEmpty()) {
            int slash = pageUrl.lastIndexOf('/');
            String slug = (slash >= 0) ? pageUrl.substring(slash + 1) : pageUrl;
            int q = slug.indexOf('?');
            if (q >= 0) slug = slug.substring(0, q);
            slug = slug.replaceAll("_[0-9a-fA-F]{6,16}\\.html?$", "");
            slug = slug.replaceAll("\\.html?$", "");
            s = cleanTitleChunk(slug.replace('-', ' ').replace('_', ' '));
        }
        return s;
    }

    public static boolean isGenericTitle(String raw) {
        return cleanTitleChunk(raw).length() < 2;
    }

    private static String cleanTitleChunk(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        s = s.replaceAll("(?i)\\s*\\u2022.*$", "");
        s = s.replaceAll("(?i)\\s*[-|]\\s*redecanais.*$", "");
        s = s.replaceAll("(?i)^\\s*assistir\\s+", "");
        s = s.replaceAll("(?i)\\blista\\s+de\\s+epis[o\\u00f3]dios\\b.*$", "");
        s = s.replaceAll("(?i)\\bdublado\\s+e\\s+legendado\\b", " ");
        s = s.replaceAll("(?i)\\blegendado\\s+e\\s+dublado\\b", " ");
        s = s.replaceAll("(?i)\\b\\d{1,2}\\s*[a\\u00aa\\u00ba\\u00b0]?\\s*temp(?:orada)?\\.?\\b.*$", "");
        s = s.replaceAll("(?i)\\btemp(?:orada)?\\.?\\s*\\d{1,2}\\b.*$", "");
        s = s.replaceAll("(?i)\\bt\\d{1,2}\\s*[-_ ]*e(?:p)?\\d{1,3}\\b.*$", "");
        s = s.replaceAll("(?i)\\bs\\d{1,2}\\s*[ex]\\d{1,3}\\b.*$", "");
        s = s.replaceAll("(?i)\\b\\d{1,2}\\s*[xX]\\s*\\d{1,3}\\b.*$", "");
        s = s.replaceAll("(?i)\\b(?:epis[o\\u00f3]dio|ep\\.?)\\s*\\d{1,3}\\b.*$", "");
        s = s.replaceAll("(?i)\\b(dublado|legendado|dual\\s*[a\\u00e1]udio|nacional|online|gr[a\\u00e1]tis|completo|full\\s*hd|1080p|720p|480p|2160p|4k|hd|bluray|web-dl|iptv|hdcam|cam|oficial)\\b", " ");
        s = s.replaceAll("\\(?\\b(19\\d{2}|20\\d{2})\\b\\)?", " ");
        s = s.replaceAll("[\\(\\)\\[\\]]", " ");
        s = s.replaceAll("[\\s\\-–—:|/\\u2022]+$", "");
        s = s.replaceAll("^[\\s\\-–—:|/\\u2022]+", "");
        s = s.replaceAll("\\s+", " ").trim();
        return s;
    }

    private static int extractYear(String s) {
        if (s == null || s.isEmpty()) return 0;
        Matcher m = YEAR_PATTERN.matcher(s);
        int year = 0;
        while (m.find()) {
            int y = safeInt(m.group(1), 0);
            if (y >= 1920 && y <= 2030) {
                year = y;
            }
        }
        return year;
    }

    private static int safeInt(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static String normalizeForCompare(String s) {
        if (s == null) return "";
        String low = s.toLowerCase(Locale.US);
        String from = "\u00e0\u00e1\u00e2\u00e3\u00e4\u00e7\u00e8\u00e9\u00ea\u00eb\u00ec\u00ed\u00ee\u00ef\u00f1\u00f2\u00f3\u00f4\u00f5\u00f6\u00f9\u00fa\u00fb\u00fc\u00fd\u00ff";
        String to = "aaaaaceeeeiiiinooooouuuuyy";
        StringBuilder sb = new StringBuilder(low.length());
        for (int i = 0; i < low.length(); i++) {
            char ch = low.charAt(i);
            int idx = from.indexOf(ch);
            sb.append(idx >= 0 ? to.charAt(idx) : ch);
        }
        return sb.toString().replaceAll("[^a-z0-9]+", " ").trim();
    }

    private String getCachedImdb(String key) {
        synchronized (cacheLock) {
            return imdbIdCache.get(key);
        }
    }

    private void putCachedImdb(String key, String imdbId) {
        synchronized (cacheLock) {
            imdbIdCache.put(key, imdbId);
        }
    }

    private String fetchText(String urlStr, Map<String, String> headers, int connectMs, int readMs, int seq) {
        byte[] bytes = fetchBytes(urlStr, headers, connectMs, readMs, 512 * 1024, seq);
        if (bytes == null) return null;
        return new String(bytes, Charset.forName("UTF-8"));
    }

    private byte[] fetchBytes(String urlStr, Map<String, String> headers, int connectMs, int readMs, int maxBytes, int seq) {
        if (urlStr == null || urlStr.isEmpty() || seq != activeSeq.get()) return null;
        HttpURLConnection conn = null;
        InputStream is = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        conn.setRequestProperty(entry.getKey(), entry.getValue());
                    }
                }
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300 || seq != activeSeq.get()) return null;
            is = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = is.read(buf)) > 0) {
                if (seq != activeSeq.get()) return null;
                int toWrite = Math.min(n, maxBytes - total);
                if (toWrite > 0) {
                    bos.write(buf, 0, toWrite);
                    total += toWrite;
                }
                if (total >= maxBytes) break;
            }
            return bos.toByteArray();
        } catch (Throwable t) {
            Log.w(TAG, "HTTP fetch failed: " + urlStr + " (" + t.getMessage() + ")");
            return null;
        } finally {
            if (is != null) {
                try { is.close(); } catch (Throwable ignored) {}
            }
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }
}
