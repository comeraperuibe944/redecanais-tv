package bi.redecanais.app.core;

import android.content.Context;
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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fetches and caches Stremio addon catalog JSON feeds off-thread (bypasses WebView CORS)
 * and trims/prioritizes results with posters and solid IMDb ratings for TV rendering.
 */
public final class CatalogFetcher {
    private static final String TAG = "RcCatalogFetcher";
    private static final long CACHE_TTL_MS = 6L * 60L * 60L * 1000L; // 6 hours
    private static final int MAX_ITEMS_PER_ROW = 24;
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 10000;

    public interface Callback {
        void onResult(String rowId, String metasJson);
    }

    private final File cacheDir;
    private final ExecutorService executor = Executors.newFixedThreadPool(3);

    public CatalogFetcher(Context context) {
        this.cacheDir = new File(context.getCacheDir(), "catalog_cache");
        if (!this.cacheDir.exists()) {
            this.cacheDir.mkdirs();
        }
    }

    public void clearCache() {
        try {
            File[] files = cacheDir.listFiles();
            if (files != null) {
                for (int i = 0; i < files.length; i++) {
                    if (files[i] != null && files[i].getName().endsWith(".json")) {
                        files[i].delete();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public void fetchAsync(final String rowId, final String primaryUrl, final String fallbackUrl, final Callback callback) {
        executor.execute(new Runnable() {
            @Override
            public void run() {
                String result = fetchSync(rowId, primaryUrl, fallbackUrl);
                if (callback != null) {
                    callback.onResult(rowId, result);
                }
            }
        });
    }

    public String fetchSync(String rowId, String primaryUrl, String fallbackUrl) {
        String cacheKey = sha256Hex((rowId != null ? rowId : "") + "|" + (primaryUrl != null ? primaryUrl : ""));
        File cacheFile = new File(cacheDir, cacheKey + ".json");

        String cached = readFreshCache(cacheFile, CACHE_TTL_MS);
        if (cached != null) {
            return cached;
        }

        String normalized = tryFetchAndNormalize(primaryUrl);
        if (normalized == null && fallbackUrl != null && !fallbackUrl.trim().isEmpty()) {
            normalized = tryFetchAndNormalize(fallbackUrl);
        }

        if (normalized != null) {
            writeCache(cacheFile, normalized);
            return normalized;
        }

        String stale = readFreshCache(cacheFile, Long.MAX_VALUE);
        return stale != null ? stale : "[]";
    }

    private String tryFetchAndNormalize(String urlStr) {
        if (urlStr == null || urlStr.trim().isEmpty()) return null;
        HttpURLConnection conn = null;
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
            if (code < 200 || code >= 300) {
                Log.w(TAG, "HTTP " + code + " for " + urlStr);
                return null;
            }
            InputStream is = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            is.close();
            String raw = new String(bos.toByteArray(), "UTF-8");
            return normalizeMetasJson(raw);
        } catch (Throwable t) {
            Log.w(TAG, "Fetch failed for " + urlStr + ": " + t.getMessage());
            return null;
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }

    private String normalizeMetasJson(String rawJson) {
        try {
            JSONObject root = new JSONObject(rawJson);
            JSONArray metas = root.optJSONArray("metas");
            if (metas == null || metas.length() == 0) return null;

            List<JSONObject> preferred = new ArrayList<JSONObject>();
            List<JSONObject> secondary = new ArrayList<JSONObject>();

            for (int i = 0; i < metas.length(); i++) {
                JSONObject item = metas.optJSONObject(i);
                if (item == null) continue;
                String name = item.optString("name", "").trim();
                String poster = item.optString("poster", "").trim();
                if (name.isEmpty() || poster.isEmpty()) continue;

                double rating = parseRating(item.optString("imdbRating", ""));
                JSONObject compact = compactMeta(item);
                if (rating >= 5.8d) {
                    preferred.add(compact);
                } else if (rating == 0.0d || rating >= 5.0d) {
                    secondary.add(compact);
                }
            }

            JSONArray out = new JSONArray();
            for (int i = 0; i < preferred.size() && out.length() < MAX_ITEMS_PER_ROW; i++) {
                out.put(preferred.get(i));
            }
            if (out.length() < 12) {
                for (int i = 0; i < secondary.size() && out.length() < MAX_ITEMS_PER_ROW; i++) {
                    out.put(secondary.get(i));
                }
            }
            if (out.length() == 0) {
                for (int i = 0; i < metas.length() && out.length() < MAX_ITEMS_PER_ROW; i++) {
                    JSONObject item = metas.optJSONObject(i);
                    if (item != null && !item.optString("name", "").trim().isEmpty()) {
                        out.put(compactMeta(item));
                    }
                }
            }
            return out.toString();
        } catch (Throwable t) {
            Log.w(TAG, "Parse error normalizing catalog JSON", t);
            return null;
        }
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

        String desc = item.optString("description", "").trim().replaceAll("\\s+", " ");
        if (desc.length() > 260) {
            desc = desc.substring(0, 257) + "...";
        }
        out.put("description", desc);

        JSONArray genres = item.optJSONArray("genres");
        JSONArray shortGenres = new JSONArray();
        if (genres != null) {
            for (int g = 0; g < genres.length() && shortGenres.length() < 3; g++) {
                String gv = genres.optString(g, "").trim();
                if (!gv.isEmpty()) shortGenres.put(gv);
            }
        }
        out.put("genres", shortGenres);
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

    private String readFreshCache(File file, long ttlMs) {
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
            return s.startsWith("[") ? s : null;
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
