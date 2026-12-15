package bi.redecanais.app.core;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Thread-safe persistent store for "Continuar Assistindo" (Continue Watching).
 * Applies minimum watch tolerance (~3 min, scaled down to 90s for short episodes)
 * and removes entries automatically once >= 80% of the video has been watched.
 */
public final class WatchHistoryStore {
    private static final String TAG = "RcWatchHistory";
    private static final String FILE_NAME = "watch_history.json";
    private static final int MAX_ITEMS = 30;
    private static final double COMPLETION_RATIO = 0.80d;
    private static final long RESUME_REWIND_MS = 5000L;

    private final File storageFile;
    private final Object lock = new Object();
    private final List<JSONObject> items = new ArrayList<JSONObject>();

    public WatchHistoryStore(Context context) {
        this.storageFile = new File(context.getFilesDir(), FILE_NAME);
        loadFromDisk();
    }

    public static long computeMinSaveThresholdMs(long durationMs) {
        if (durationMs <= 0L) {
            return 180000L;
        }
        long tenPercent = Math.round(durationMs * 0.10d);
        return Math.min(180000L, Math.max(90000L, tenPercent));
    }

    public static String normalizeKey(String url) {
        if (url == null) return "";
        String trimmed = url.trim();
        if (trimmed.isEmpty()) return "";
        try {
            Uri uri = Uri.parse(trimmed);
            String path = uri.getPath();
            String query = uri.getQuery();
            if (path != null && !path.isEmpty()) {
                String normalizedPath = path.replaceAll("/+$", "");
                if (normalizedPath.isEmpty()) normalizedPath = "/";
                if (query != null && !query.isEmpty()) {
                    return normalizedPath + "?" + query;
                }
                return normalizedPath;
            }
        } catch (Throwable ignored) {
        }
        return trimmed;
    }

    public void recordProgress(String url, String title, String poster, long positionMs, long durationMs) {
        String key = normalizeKey(url);
        if (key.isEmpty() || positionMs < 0L) return;

        synchronized (lock) {
            int existingIdx = findIndexByKey(key);
            if (durationMs > 0L && ((double) positionMs / (double) durationMs) >= COMPLETION_RATIO) {
                if (existingIdx >= 0) {
                    items.remove(existingIdx);
                    saveToDiskLocked();
                    Log.i(TAG, "Removed completed item (>=80%): " + key);
                }
                return;
            }

            long minSaveMs = computeMinSaveThresholdMs(durationMs);
            if (positionMs < minSaveMs) {
                return;
            }

            JSONObject prev = (existingIdx >= 0) ? items.remove(existingIdx) : null;
            JSONObject entry = (prev != null) ? prev : new JSONObject();
            try {
                entry.put("key", key);
                entry.put("url", url);
                String safeTitle = (title != null) ? title.trim() : "";
                if (!safeTitle.isEmpty()) {
                    entry.put("title", safeTitle);
                } else if (!entry.has("title")) {
                    entry.put("title", "Continuar assistindo");
                }
                String safePoster = (poster != null) ? poster.trim() : "";
                if (!safePoster.isEmpty()) {
                    entry.put("poster", safePoster);
                } else if (!entry.has("poster")) {
                    entry.put("poster", "");
                }
                entry.put("positionMs", positionMs);
                entry.put("durationMs", Math.max(0L, durationMs));
                entry.put("progressPct", durationMs > 0L ? (int) Math.min(99L, Math.round((positionMs * 100.0d) / durationMs)) : 0);
                entry.put("updatedAt", System.currentTimeMillis());
                items.add(0, entry);
                while (items.size() > MAX_ITEMS) {
                    items.remove(items.size() - 1);
                }
                saveToDiskLocked();
            } catch (Throwable t) {
                Log.w(TAG, "Failed to record watch progress", t);
            }
        }
    }

    public void markCompleted(String url) {
        remove(url);
    }

    public boolean remove(String urlOrKey) {
        String key = normalizeKey(urlOrKey);
        if (key.isEmpty()) return false;
        synchronized (lock) {
            int idx = findIndexByKey(key);
            if (idx < 0 && urlOrKey != null) {
                idx = findIndexByExactUrl(urlOrKey.trim());
            }
            if (idx >= 0) {
                items.remove(idx);
                saveToDiskLocked();
                return true;
            }
        }
        return false;
    }

    public int getResumePositionMs(String url) {
        String key = normalizeKey(url);
        if (key.isEmpty()) return 0;
        synchronized (lock) {
            int idx = findIndexByKey(key);
            if (idx < 0) return 0;
            JSONObject obj = items.get(idx);
            long pos = obj.optLong("positionMs", 0L);
            long dur = obj.optLong("durationMs", 0L);
            if (dur > 0L && ((double) pos / (double) dur) >= COMPLETION_RATIO) {
                return 0;
            }
            long minSaveMs = computeMinSaveThresholdMs(dur);
            if (pos < minSaveMs) {
                return 0;
            }
            long resume = Math.max(0L, pos - RESUME_REWIND_MS);
            if (resume > Integer.MAX_VALUE) {
                return Integer.MAX_VALUE;
            }
            return (int) resume;
        }
    }

    public String toJsonString() {
        synchronized (lock) {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < items.size(); i++) {
                arr.put(items.get(i));
            }
            return arr.toString();
        }
    }

    private int findIndexByKey(String key) {
        for (int i = 0; i < items.size(); i++) {
            if (key.equals(items.get(i).optString("key", ""))) {
                return i;
            }
        }
        return -1;
    }

    private int findIndexByExactUrl(String url) {
        for (int i = 0; i < items.size(); i++) {
            if (url.equals(items.get(i).optString("url", ""))) {
                return i;
            }
        }
        return -1;
    }

    private void loadFromDisk() {
        synchronized (lock) {
            items.clear();
            if (!storageFile.exists()) return;
            FileInputStream fis = null;
            try {
                fis = new FileInputStream(storageFile);
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = fis.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                JSONArray arr = new JSONArray(new String(bos.toByteArray(), "UTF-8"));
                for (int i = 0; i < arr.length() && items.size() < MAX_ITEMS; i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj != null && !obj.optString("url", "").isEmpty()) {
                        items.add(obj);
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "Failed to load watch history", t);
            } finally {
                if (fis != null) {
                    try { fis.close(); } catch (Throwable ignored) {}
                }
            }
        }
    }

    private void saveToDiskLocked() {
        File tmp = new File(storageFile.getParentFile(), FILE_NAME + ".tmp");
        FileOutputStream fos = null;
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < items.size(); i++) {
                arr.put(items.get(i));
            }
            byte[] data = arr.toString().getBytes("UTF-8");
            fos = new FileOutputStream(tmp);
            fos.write(data);
            fos.getFD().sync();
            fos.close();
            fos = null;
            if (!tmp.renameTo(storageFile)) {
                if (storageFile.exists()) storageFile.delete();
                tmp.renameTo(storageFile);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to save watch history", t);
        } finally {
            if (fos != null) {
                try { fos.close(); } catch (Throwable ignored) {}
            }
        }
    }
}
