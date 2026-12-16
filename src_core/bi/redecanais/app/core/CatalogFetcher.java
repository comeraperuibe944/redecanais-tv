package bi.redecanais.app.core;

import android.content.Context;
import android.os.Process;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fetches and caches Stremio addon catalog JSON feeds off-thread (bypasses WebView CORS),
 * caches raw paginated pages across slices of the same provider, and applies mode-based
 * curation/filtering (#rc=mode=...&start=...&pages=...) for TV rendering.
 */
public final class CatalogFetcher {
    private static final String TAG = "RcCatalogFetcher";
    private static final long CACHE_TTL_MS = 6L * 60L * 60L * 1000L; // 6 hours
    private static final long RAW_PAGE_TTL_MS = 6L * 60L * 60L * 1000L; // 6 hours
    private static final long STALE_CLEANUP_AGE_MS = 24L * 60L * 60L * 1000L; // 24 hours
    private static final int MAX_ITEMS_PER_ROW = 40;
    private static final int RAW_MEM_CACHE_MAX = 12;
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 10000;

    public interface Callback {
        void onResult(String rowId, String metasJson);
    }

    private static final class FetchSpec {
        final String cleanUrl;
        final String mode;
        final int startSkip;
        final int pages;

        FetchSpec(String cleanUrl, String mode, int startSkip, int pages) {
            this.cleanUrl = cleanUrl;
            this.mode = mode;
            this.startSkip = startSkip;
            this.pages = pages;
        }
    }

    private static final class MetaEntry {
        final JSONObject compact;
        final double rating;
        final int year;
        final int originalIndex;

        MetaEntry(JSONObject compact, double rating, int year, int originalIndex) {
            this.compact = compact;
            this.rating = rating;
            this.year = year;
            this.originalIndex = originalIndex;
        }
    }

    private final File cacheDir;
    private final File rawPageDir;
    private final AtomicInteger generation = new AtomicInteger(0);
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            2,
            2,
            15L,
            TimeUnit.SECONDS,
            new LinkedBlockingQueue<Runnable>(),
            new ThreadFactory() {
                private final AtomicInteger seq = new AtomicInteger(1);

                @Override
                public Thread newThread(final Runnable r) {
                    Thread t = new Thread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                            } catch (Throwable ignored) {
                            }
                            if (r != null) {
                                r.run();
                            }
                        }
                    }, "rc-catalog-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                }
            });
    private final Object rawMemLock = new Object();
    private final LinkedHashMap<String, String> rawMemCache =
            new LinkedHashMap<String, String>(RAW_MEM_CACHE_MAX, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > RAW_MEM_CACHE_MAX;
                }
            };
    private final Object[] fetchStripes = new Object[32];

    public CatalogFetcher(Context context) {
        for (int i = 0; i < this.fetchStripes.length; i++) {
            this.fetchStripes[i] = new Object();
        }
        try {
            this.executor.allowCoreThreadTimeOut(true);
        } catch (Throwable ignored) {
        }
        this.cacheDir = new File(context.getCacheDir(), "catalog_cache");
        if (!this.cacheDir.exists()) {
            this.cacheDir.mkdirs();
        }
        this.rawPageDir = new File(this.cacheDir, "raw_pages");
        if (!this.rawPageDir.exists()) {
            this.rawPageDir.mkdirs();
        }
        scheduleStaleCleanup();
    }

    private void scheduleStaleCleanup() {
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    cleanupOldJsonFiles(cacheDir);
                    cleanupOldJsonFiles(rawPageDir);
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static void cleanupOldJsonFiles(File dir) {
        try {
            if (dir == null || !dir.exists()) return;
            File[] files = dir.listFiles();
            if (files == null) return;
            long now = System.currentTimeMillis();
            for (int i = 0; i < files.length; i++) {
                File f = files[i];
                if (f != null && f.isFile() && f.getName().endsWith(".json")) {
                    long age = now - f.lastModified();
                    if (age > STALE_CLEANUP_AGE_MS || age < 0) {
                        f.delete();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public void cancelPending() {
        generation.incrementAndGet();
        try {
            executor.getQueue().clear();
        } catch (Throwable ignored) {
        }
    }

    public void cancelPendingAndTrimMemory() {
        cancelPending();
        try {
            synchronized (rawMemLock) {
                rawMemCache.clear();
            }
        } catch (Throwable ignored) {
        }
    }

    public void shutdown() {
        cancelPendingAndTrimMemory();
        try {
            executor.shutdownNow();
        } catch (Throwable ignored) {
        }
    }

    public void clearCache() {
        try {
            synchronized (rawMemLock) {
                rawMemCache.clear();
            }
            deleteJsonFilesIn(cacheDir);
            deleteJsonFilesIn(rawPageDir);
        } catch (Throwable ignored) {
        }
    }

    private static void deleteJsonFilesIn(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files != null) {
            for (int i = 0; i < files.length; i++) {
                if (files[i] != null && files[i].isFile() && files[i].getName().endsWith(".json")) {
                    files[i].delete();
                }
            }
        }
    }

    public void fetchAsync(final String rowId, final String primaryUrl, final String fallbackUrl, final Callback callback) {
        final int taskGen = generation.get();
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    if (taskGen != generation.get()) return;
                    String result = fetchSyncInternal(rowId, primaryUrl, fallbackUrl, taskGen);
                    if (taskGen == generation.get() && result != null && callback != null) {
                        callback.onResult(rowId, result);
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    public String fetchSync(String rowId, String primaryUrl, String fallbackUrl) {
        return fetchSyncInternal(rowId, primaryUrl, fallbackUrl, generation.get());
    }

    private String fetchSyncInternal(String rowId, String primaryUrl, String fallbackUrl, int taskGen) {
        if (taskGen != generation.get()) return null;
        String cacheKey = sha256Hex("v3|" + (rowId != null ? rowId : "") + "|" + (primaryUrl != null ? primaryUrl : ""));
        File cacheFile = new File(cacheDir, cacheKey + ".json");

        String cached = readFreshCache(cacheFile, CACHE_TTL_MS, "[");
        if (cached != null) {
            return cached;
        }
        if (taskGen != generation.get()) return null;

        String normalized = fetchCatalog(primaryUrl, taskGen);
        if (taskGen != generation.get()) return null;
        if ((normalized == null || "[]".equals(normalized)) && fallbackUrl != null && !fallbackUrl.trim().isEmpty()) {
            normalized = fetchCatalog(fallbackUrl, taskGen);
            if (taskGen != generation.get()) return null;
        }

        if (normalized != null && !"[]".equals(normalized)) {
            writeCache(cacheFile, normalized);
            return normalized;
        }

        String stale = readFreshCache(cacheFile, Long.MAX_VALUE, "[");
        return stale != null ? stale : "[]";
    }

    private static FetchSpec parseSpec(String urlStr) {
        if (urlStr == null) {
            return new FetchSpec("", "default", 0, 2);
        }
        String trimmed = urlStr.trim();
        String cleanUrl = trimmed;
        String mode = "default";
        int startSkip = 0;
        boolean startExplicit = false;
        int pages = 2;
        boolean pagesExplicit = false;

        int rcIdx = trimmed.indexOf("#rc=");
        if (rcIdx >= 0) {
            cleanUrl = trimmed.substring(0, rcIdx).trim();
            String frag = trimmed.substring(rcIdx + 4).trim();
            if (!frag.isEmpty()) {
                String[] parts = frag.split("&");
                for (int i = 0; i < parts.length; i++) {
                    String part = parts[i].trim();
                    if (part.isEmpty()) continue;
                    int eq = part.indexOf('=');
                    if (eq < 0) {
                        String m = normalizeMode(part);
                        if (m != null) mode = m;
                    } else {
                        String k = part.substring(0, eq).trim().toLowerCase(Locale.US);
                        String v = part.substring(eq + 1).trim();
                        if ("mode".equals(k)) {
                            String m = normalizeMode(v);
                            if (m != null) mode = m;
                        } else if ("start".equals(k)) {
                            try {
                                int parsedStart = Integer.parseInt(v);
                                if (parsedStart >= 0) {
                                    startSkip = parsedStart;
                                    startExplicit = true;
                                }
                            } catch (Throwable ignored) {}
                        } else if ("pages".equals(k)) {
                            try {
                                pages = Integer.parseInt(v);
                                pagesExplicit = true;
                            } catch (Throwable ignored) {}
                        }
                    }
                }
            }
        } else {
            int hashIdx = trimmed.indexOf('#');
            if (hashIdx >= 0) {
                cleanUrl = trimmed.substring(0, hashIdx).trim();
            }
        }

        if (!startExplicit && "trash".equals(mode)) {
            startSkip = 40;
        }
        if (!pagesExplicit) {
            if ("top_rated".equals(mode) || "recent".equals(mode) || "classic".equals(mode) || "trash".equals(mode)) {
                pages = 4;
            } else if ("buzz".equals(mode)) {
                pages = 3;
            } else {
                pages = 2;
            }
        }
        if (pages < 1) pages = 1;
        if (pages > 5) pages = 5;

        return new FetchSpec(cleanUrl, mode, startSkip, pages);
    }

    private static String normalizeMode(String raw) {
        if (raw == null) return null;
        String m = raw.trim().toLowerCase(Locale.US);
        if ("top_rated".equals(m) || "recent".equals(m) || "classic".equals(m)
                || "trash".equals(m) || "buzz".equals(m) || "raw".equals(m) || "default".equals(m)) {
            return m;
        }
        return null;
    }

    private String fetchCatalog(String urlStr, int taskGen) {
        if (taskGen != generation.get()) return null;
        FetchSpec spec = parseSpec(urlStr);
        if (spec.cleanUrl.isEmpty()) return null;

        JSONArray combined = new JSONArray();
        for (int p = 0; p < spec.pages; p++) {
            if (taskGen != generation.get()) return null;
            int skip = spec.startSkip + p * 20;
            String pageUrl = buildPageUrl(spec.cleanUrl, skip);
            if (p > 0 && (pageUrl == null || pageUrl.equals(spec.cleanUrl))) {
                break;
            }
            if (pageUrl == null) {
                pageUrl = spec.cleanUrl;
            }

            String raw = fetchRawPageCached(pageUrl, taskGen);
            if (taskGen != generation.get()) return null;
            JSONArray pageMetas = (raw != null) ? extractRawMetas(raw) : null;
            if (pageMetas == null || pageMetas.length() == 0) {
                break;
            }

            for (int i = 0; i < pageMetas.length(); i++) {
                JSONObject item = pageMetas.optJSONObject(i);
                if (item == null || isSentinelMeta(item)) continue;
                combined.put(item);
            }

            if (pageMetas.length() < 10) {
                break;
            }
        }

        if (taskGen != generation.get() || combined.length() == 0) {
            return null;
        }
        return processMetas(combined, spec.mode);
    }

    private String fetchRawPageCached(String pageUrl, int taskGen) {
        if (pageUrl == null || pageUrl.isEmpty() || taskGen != generation.get()) return null;

        synchronized (rawMemLock) {
            String mem = rawMemCache.get(pageUrl);
            if (mem != null) return mem;
        }

        Object lockObj = fetchStripes[(pageUrl.hashCode() & 0x7fffffff) % fetchStripes.length];

        synchronized (lockObj) {
            if (taskGen != generation.get()) return null;
            synchronized (rawMemLock) {
                String mem = rawMemCache.get(pageUrl);
                if (mem != null) return mem;
            }

            File rawFile = new File(rawPageDir, sha256Hex(pageUrl) + ".json");
            String disk = readFreshCache(rawFile, RAW_PAGE_TTL_MS, "{");
            if (disk != null) {
                synchronized (rawMemLock) {
                    rawMemCache.put(pageUrl, disk);
                }
                return disk;
            }

            if (taskGen != generation.get()) return null;
            String net = fetchRawJson(pageUrl, taskGen);
            if (taskGen != generation.get()) return null;
            if (net != null) {
                String trimmed = net.trim();
                if (trimmed.startsWith("{")) {
                    writeCache(rawFile, trimmed);
                    synchronized (rawMemLock) {
                        rawMemCache.put(pageUrl, trimmed);
                    }
                    return trimmed;
                }
            }
            return null;
        }
    }

    private static String buildPageUrl(String cleanBaseUrl, int skip) {
        if (cleanBaseUrl == null || cleanBaseUrl.isEmpty()) return null;
        if (skip <= 0) return cleanBaseUrl;

        String trimmed = cleanBaseUrl.trim();
        if (!trimmed.endsWith(".json") || trimmed.contains("skip=")) {
            return null;
        }

        boolean supportsPagination = trimmed.contains("tmdb.elfhosted.com")
                || trimmed.contains("v3-cinemeta.strem.io")
                || (trimmed.contains("anime-kitsu.strem.fun") && !trimmed.contains("kitsu-anime-trending"));
        if (!supportsPagination) {
            return null;
        }

        String base = trimmed.substring(0, trimmed.length() - 5);
        if (base.contains("/genre=")) {
            return base + "&skip=" + skip + ".json";
        }
        return base + "/skip=" + skip + ".json";
    }

    private String fetchRawJson(String urlStr, int taskGen) {
        if (urlStr == null || urlStr.trim().isEmpty() || taskGen != generation.get()) return null;
        HttpURLConnection conn = null;
        InputStream is = null;
        try {
            URL url = new URL(urlStr.trim());
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14; SmartTV) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300 || taskGen != generation.get()) {
                if (code < 200 || code >= 300) {
                    Log.w(TAG, "HTTP " + code + " for " + urlStr);
                }
                return null;
            }
            is = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                if (taskGen != generation.get()) {
                    return null;
                }
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            Log.w(TAG, "Fetch failed for " + urlStr + ": " + t.getMessage());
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

    private static JSONArray extractRawMetas(String rawJson) {
        try {
            JSONObject root = new JSONObject(rawJson);
            return root.optJSONArray("metas");
        } catch (Throwable t) {
            Log.w(TAG, "Parse error reading catalog JSON", t);
            return null;
        }
    }

    private static boolean isSentinelMeta(JSONObject item) {
        String id = item.optString("id", "").trim();
        if ("tmdb:no-content".equals(id)) return true;
        String name = item.optString("name", "").trim();
        return "No Content Available".equalsIgnoreCase(name)
                || "Error Loading Content".equalsIgnoreCase(name);
    }

    private static String processMetas(JSONArray metas, String mode) {
        try {
            if (metas == null || metas.length() == 0) return null;

            List<MetaEntry> entries = new ArrayList<MetaEntry>();
            HashSet<String> seenKeys = new HashSet<String>();

            for (int i = 0; i < metas.length(); i++) {
                JSONObject item = metas.optJSONObject(i);
                if (item == null || isSentinelMeta(item)) continue;
                String name = item.optString("name", "").trim();
                String poster = item.optString("poster", "").trim();
                if (name.isEmpty() || poster.isEmpty()) continue;

                String id = item.optString("id", "").trim();
                String dedupeKey = !id.isEmpty() ? id : name.toLowerCase(Locale.US);
                if (!seenKeys.add(dedupeKey)) continue;

                double rating = parseRating(item.optString("imdbRating", ""));
                int year = parseYear(item.optString("releaseInfo", ""), item.optString("year", ""));
                JSONObject compact = compactMeta(item);
                entries.add(new MetaEntry(compact, rating, year, entries.size()));
            }

            if (entries.isEmpty()) {
                return null;
            }

            List<JSONObject> selected = new ArrayList<JSONObject>();
            HashSet<Integer> used = new HashSet<Integer>();

            if ("top_rated".equals(mode)) {
                List<MetaEntry> tier1 = new ArrayList<MetaEntry>();
                for (int i = 0; i < entries.size(); i++) {
                    if (entries.get(i).rating >= 7.3d) tier1.add(entries.get(i));
                }
                sortRatingDesc(tier1);
                appendUnique(selected, used, tier1);

                if (selected.size() < 12) {
                    List<MetaEntry> tier2 = new ArrayList<MetaEntry>();
                    for (int i = 0; i < entries.size(); i++) {
                        MetaEntry e = entries.get(i);
                        if (!used.contains(e.originalIndex) && e.rating >= 6.8d) tier2.add(e);
                    }
                    sortRatingDesc(tier2);
                    appendUnique(selected, used, tier2);
                }
                if (selected.size() < 8) {
                    List<MetaEntry> tier3 = new ArrayList<MetaEntry>();
                    for (int i = 0; i < entries.size(); i++) {
                        MetaEntry e = entries.get(i);
                        if (!used.contains(e.originalIndex) && e.rating > 0.0d) tier3.add(e);
                    }
                    sortRatingDesc(tier3);
                    appendUnique(selected, used, tier3);
                }
                if (selected.size() < 8) {
                    appendUnique(selected, used, entries);
                }
            } else if ("recent".equals(mode)) {
                List<MetaEntry> y25 = new ArrayList<MetaEntry>();
                for (int i = 0; i < entries.size(); i++) {
                    if (entries.get(i).year >= 2025) y25.add(entries.get(i));
                }
                sortYearDescOrigAsc(y25);
                appendUnique(selected, used, y25);

                if (selected.size() < 12) {
                    List<MetaEntry> y24 = new ArrayList<MetaEntry>();
                    for (int i = 0; i < entries.size(); i++) {
                        MetaEntry e = entries.get(i);
                        if (!used.contains(e.originalIndex) && e.year >= 2024) y24.add(e);
                    }
                    sortYearDescOrigAsc(y24);
                    appendUnique(selected, used, y24);
                }
                if (selected.size() < 8) {
                    List<MetaEntry> y23 = new ArrayList<MetaEntry>();
                    for (int i = 0; i < entries.size(); i++) {
                        MetaEntry e = entries.get(i);
                        if (!used.contains(e.originalIndex) && e.year >= 2023) y23.add(e);
                    }
                    sortYearDescOrigAsc(y23);
                    appendUnique(selected, used, y23);
                }
                if (selected.size() < 8) {
                    List<MetaEntry> rest = new ArrayList<MetaEntry>(entries);
                    sortYearDescOrigAsc(rest);
                    appendUnique(selected, used, rest);
                }
            } else if ("classic".equals(mode)) {
                List<MetaEntry> c1 = new ArrayList<MetaEntry>();
                for (int i = 0; i < entries.size(); i++) {
                    MetaEntry e = entries.get(i);
                    if (e.year >= 1920 && e.year <= 2012) c1.add(e);
                }
                sortRatingDesc(c1);
                appendUnique(selected, used, c1);

                if (selected.size() < 12) {
                    List<MetaEntry> c2 = new ArrayList<MetaEntry>();
                    for (int i = 0; i < entries.size(); i++) {
                        MetaEntry e = entries.get(i);
                        if (!used.contains(e.originalIndex) && e.year >= 1920 && e.year <= 2016) c2.add(e);
                    }
                    sortRatingDesc(c2);
                    appendUnique(selected, used, c2);
                }
                if (selected.size() < 8) {
                    List<MetaEntry> c3 = new ArrayList<MetaEntry>();
                    for (int i = 0; i < entries.size(); i++) {
                        MetaEntry e = entries.get(i);
                        if (!used.contains(e.originalIndex) && e.year > 0) c3.add(e);
                    }
                    Collections.sort(c3, new Comparator<MetaEntry>() {
                        @Override
                        public int compare(MetaEntry a, MetaEntry b) {
                            if (a.year != b.year) return (a.year < b.year) ? -1 : 1;
                            if (b.rating != a.rating) return Double.compare(b.rating, a.rating);
                            return a.originalIndex - b.originalIndex;
                        }
                    });
                    appendUnique(selected, used, c3);
                }
                if (selected.size() < 8) {
                    appendUnique(selected, used, entries);
                }
            } else if ("trash".equals(mode)) {
                List<MetaEntry> t1 = new ArrayList<MetaEntry>();
                for (int i = 0; i < entries.size(); i++) {
                    MetaEntry e = entries.get(i);
                    if (e.rating >= 1.0d && e.rating <= 6.3d) t1.add(e);
                }
                sortRatingAsc(t1);
                appendUnique(selected, used, t1);

                if (selected.size() < 12) {
                    List<MetaEntry> t2 = new ArrayList<MetaEntry>();
                    for (int i = 0; i < entries.size(); i++) {
                        MetaEntry e = entries.get(i);
                        if (!used.contains(e.originalIndex) && e.rating >= 1.0d && e.rating <= 6.8d) t2.add(e);
                    }
                    sortRatingAsc(t2);
                    appendUnique(selected, used, t2);
                }
                if (selected.size() < 8) {
                    List<MetaEntry> t3 = new ArrayList<MetaEntry>();
                    for (int i = 0; i < entries.size(); i++) {
                        MetaEntry e = entries.get(i);
                        if (!used.contains(e.originalIndex) && e.rating > 0.0d) t3.add(e);
                    }
                    sortRatingAsc(t3);
                    appendUnique(selected, used, t3);
                }
                if (selected.isEmpty()) {
                    appendUnique(selected, used, entries);
                }
            } else if ("buzz".equals(mode)) {
                for (int i = 0; i < entries.size() && selected.size() < MAX_ITEMS_PER_ROW; i++) {
                    MetaEntry e = entries.get(i);
                    if (e.year >= 2023 || e.rating >= 7.0d) {
                        used.add(e.originalIndex);
                        selected.add(e.compact);
                    }
                }
                if (selected.size() < MAX_ITEMS_PER_ROW) {
                    appendUnique(selected, used, entries);
                }
            } else if ("raw".equals(mode)) {
                appendUnique(selected, used, entries);
            } else {
                for (int i = 0; i < entries.size() && selected.size() < MAX_ITEMS_PER_ROW; i++) {
                    MetaEntry e = entries.get(i);
                    if (e.rating >= 5.6d) {
                        used.add(e.originalIndex);
                        selected.add(e.compact);
                    }
                }
                if (selected.size() < 32) {
                    for (int i = 0; i < entries.size() && selected.size() < MAX_ITEMS_PER_ROW; i++) {
                        MetaEntry e = entries.get(i);
                        if (!used.contains(e.originalIndex) && (e.rating == 0.0d || e.rating >= 4.8d)) {
                            used.add(e.originalIndex);
                            selected.add(e.compact);
                        }
                    }
                }
                if (selected.size() < 12) {
                    appendUnique(selected, used, entries);
                }
            }

            if (selected.isEmpty()) {
                return null;
            }
            JSONArray out = new JSONArray();
            for (int i = 0; i < selected.size() && i < MAX_ITEMS_PER_ROW; i++) {
                out.put(selected.get(i));
            }
            return out.toString();
        } catch (Throwable t) {
            Log.w(TAG, "Parse error normalizing catalog JSON", t);
            return null;
        }
    }

    private static void appendUnique(List<JSONObject> out, HashSet<Integer> used, List<MetaEntry> source) {
        for (int i = 0; i < source.size() && out.size() < MAX_ITEMS_PER_ROW; i++) {
            MetaEntry e = source.get(i);
            if (used.add(e.originalIndex)) {
                out.add(e.compact);
            }
        }
    }

    private static void sortRatingDesc(List<MetaEntry> list) {
        Collections.sort(list, new Comparator<MetaEntry>() {
            @Override
            public int compare(MetaEntry a, MetaEntry b) {
                int c = Double.compare(b.rating, a.rating);
                return (c != 0) ? c : (a.originalIndex - b.originalIndex);
            }
        });
    }

    private static void sortRatingAsc(List<MetaEntry> list) {
        Collections.sort(list, new Comparator<MetaEntry>() {
            @Override
            public int compare(MetaEntry a, MetaEntry b) {
                int c = Double.compare(a.rating, b.rating);
                return (c != 0) ? c : (a.originalIndex - b.originalIndex);
            }
        });
    }

    private static void sortYearDescOrigAsc(List<MetaEntry> list) {
        Collections.sort(list, new Comparator<MetaEntry>() {
            @Override
            public int compare(MetaEntry a, MetaEntry b) {
                if (b.year != a.year) return (b.year > a.year) ? 1 : -1;
                return a.originalIndex - b.originalIndex;
            }
        });
    }

    private static JSONObject compactMeta(JSONObject item) throws Exception {
        JSONObject out = new JSONObject();
        out.put("id", item.optString("id", ""));
        out.put("type", item.optString("type", "movie"));
        out.put("name", item.optString("name", "").trim());
        out.put("poster", item.optString("poster", "").trim());
        out.put("background", item.optString("background", "").trim());
        out.put("imdbRating", item.optString("imdbRating", "").trim());
        out.put("releaseInfo", item.optString("releaseInfo", "").trim());
        return out;
    }

    private static double parseRating(String raw) {
        if (raw == null) return 0.0d;
        String cleaned = raw.trim().replace(',', '.');
        if (cleaned.isEmpty()) return 0.0d;
        try {
            return Double.parseDouble(cleaned);
        } catch (Throwable ignored) {
            return 0.0d;
        }
    }

    private static int parseYear(String releaseInfo, String yearFallback) {
        int y = extractFirstYear(releaseInfo);
        if (y > 0) return y;
        return extractFirstYear(yearFallback);
    }

    private static int extractFirstYear(String s) {
        if (s == null || s.length() < 4) return 0;
        int len = s.length();
        int run = 0;
        for (int i = 0; i < len; i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') {
                run++;
                if (run == 4) {
                    int val = ((s.charAt(i - 3) - '0') * 1000)
                            + ((s.charAt(i - 2) - '0') * 100)
                            + ((s.charAt(i - 1) - '0') * 10)
                            + (ch - '0');
                    if (val >= 1900 && val <= 2035) {
                        return val;
                    }
                    run = 3;
                }
            } else {
                run = 0;
            }
        }
        return 0;
    }

    private String readFreshCache(File file, long ttlMs, String requiredPrefix) {
        if (!file.exists()) return null;
        long age = System.currentTimeMillis() - file.lastModified();
        if (age < 0 || age > ttlMs) return null;
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(file);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            String s = new String(bos.toByteArray(), "UTF-8").trim();
            return s.startsWith(requiredPrefix) ? s : null;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (fis != null) {
                try { fis.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private void writeCache(File file, String content) {
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(file);
            fos.write(content.getBytes("UTF-8"));
        } catch (Throwable ignored) {
        } finally {
            if (fos != null) {
                try { fos.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                if (v < 16) sb.append('0');
                sb.append(Integer.toHexString(v));
            }
            return sb.toString();
        } catch (Throwable t) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
