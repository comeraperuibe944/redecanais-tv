package bi.redecanais.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import dalvik.system.DexClassLoader;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

public final class OtaManager {

    private static final String TAG = "RcOta";
    public static final int SHELL_VERSION = 1;
    private static final String CORE_CLASS_NAME = "bi.redecanais.app.core.CoreController";

    private static final String PRIMARY_OTA_BASE = "https://raw.githubusercontent.com/comeraperuibe944/redecanais-tv/main/ota/";
    private static final String FALLBACK_OTA_BASE = "https://cdn.jsdelivr.net/gh/comeraperuibe944/redecanais-tv@main/ota/";

    private static final String PREFS_NAME = "rc_ota_prefs";
    private static final String KEY_ACTIVE_DEX = "active_dex_version";
    private static final String KEY_PREV_GOOD_DEX = "prev_good_dex_version";
    private static final String KEY_PENDING_DEX = "pending_dex_version";
    private static final String KEY_BOOT_STRIKES = "boot_strikes";
    private static final String KEY_BAD_DEX = "bad_dex_version";
    private static final String KEY_ACTIVE_WEB = "active_web_version";
    private static final String KEY_LAST_CHECK_MS = "last_check_ms";
    private static final String KEY_TRIGGERED_APK_VER = "triggered_apk_min_shell";

    private static final long CHECK_INTERVAL_MS = 30L * 60L * 1000L;

    public interface UpdateCallback {
        void onWebUpdated(OtaConfig newConfig);
        void onDexReady(int newDexVersion);
    }

    private final Context appContext;
    private final SharedPreferences prefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean checking = new AtomicBoolean(false);

    private int bundledWebVersion = 1;
    private int bundledDexVersion = 1;
    private volatile int loadedDexVersion = 1;
    private volatile OtaConfig currentConfig;

    public OtaManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        readBundledManifestMeta();
        this.currentConfig = loadInitialWebConfig();
    }

    private void readBundledManifestMeta() {
        try {
            String raw = readAssetString("ota/manifest.json");
            if (raw != null && !raw.isEmpty()) {
                JSONObject obj = new JSONObject(raw);
                bundledWebVersion = obj.optInt("webVersion", 1);
                bundledDexVersion = obj.optInt("dexVersion", 1);
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed reading bundled manifest", e);
        }
    }

    public OtaConfig getCurrentConfig() {
        return currentConfig;
    }

    public int getLoadedDexVersion() {
        return loadedDexVersion;
    }

    public int getActiveWebVersion() {
        return currentConfig != null ? currentConfig.webVersion : bundledWebVersion;
    }

    private File getWebDir() {
        File dir = new File(appContext.getFilesDir(), "ota_web");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private File getDexDir() {
        File dir = new File(appContext.getCodeCacheDir(), "ota_dex");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private File getDexOptDir() {
        File dir = new File(getDexDir(), "opt");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private File getApkDir() {
        File dir = new File(appContext.getFilesDir(), "ota_apk");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private OtaConfig loadInitialWebConfig() {
        int cachedWebVer = prefs.getInt(KEY_ACTIVE_WEB, 0);
        if (cachedWebVer > bundledWebVersion) {
            File webDir = getWebDir();
            File cfgFile = new File(webDir, "config.json");
            File cssFile = new File(webDir, "style.css");
            File jsFile = new File(webDir, "nav.js");
            if (cfgFile.isFile() && cssFile.isFile() && jsFile.isFile()) {
                try {
                    String cfg = readFileString(cfgFile);
                    String css = readFileString(cssFile);
                    String js = readFileString(jsFile);
                    if (!cfg.isEmpty() && !js.isEmpty()) {
                        Log.i(TAG, "Loaded cached web OTA v" + cachedWebVer);
                        return OtaConfig.fromFiles(cfg, css, js);
                    }
                } catch (Exception e) {
                    Log.w(TAG, "Failed reading cached web OTA, falling back to assets", e);
                }
            }
        }
        String cfg = readAssetString("ota/config.json");
        String css = readAssetString("ota/style.css");
        String js = readAssetString("ota/nav.js");
        Log.i(TAG, "Loaded bundled web config v" + bundledWebVersion);
        return OtaConfig.fromFiles(cfg, css, js);
    }

    public AppDelegate loadDelegate() {
        int activeDex = prefs.getInt(KEY_ACTIVE_DEX, 0);
        int prevGoodDex = prefs.getInt(KEY_PREV_GOOD_DEX, 0);
        int pendingDex = prefs.getInt(KEY_PENDING_DEX, 0);
        int badDex = prefs.getInt(KEY_BAD_DEX, 0);
        int strikes = prefs.getInt(KEY_BOOT_STRIKES, 0);

        if (pendingDex > activeDex && pendingDex > bundledDexVersion && pendingDex != badDex) {
            File pendingJar = new File(getDexDir(), "core_v" + pendingDex + ".jar");
            if (pendingJar.isFile() && pendingJar.length() > 0) {
                if (activeDex > bundledDexVersion && strikes == 0) {
                    prevGoodDex = activeDex;
                }
                activeDex = pendingDex;
                strikes = 0;
                prefs.edit()
                        .putInt(KEY_PREV_GOOD_DEX, prevGoodDex)
                        .putInt(KEY_ACTIVE_DEX, activeDex)
                        .putInt(KEY_PENDING_DEX, 0)
                        .putInt(KEY_BOOT_STRIKES, 0)
                        .commit();
                Log.i(TAG, "Promoted pending OTA dex v" + activeDex);
            }
        }

        if (activeDex > bundledDexVersion && strikes >= 2) {
            Log.e(TAG, "Crash loop detected on dex v" + activeDex + ", rolling back to v"
                    + (prevGoodDex > bundledDexVersion ? prevGoodDex : bundledDexVersion));
            badDex = activeDex;
            activeDex = (prevGoodDex > bundledDexVersion && prevGoodDex != badDex) ? prevGoodDex : 0;
            strikes = 0;
            prefs.edit()
                    .putInt(KEY_BAD_DEX, badDex)
                    .putInt(KEY_ACTIVE_DEX, activeDex)
                    .putInt(KEY_BOOT_STRIKES, 0)
                    .commit();
        }

        if (activeDex > bundledDexVersion && activeDex != badDex) {
            File otaJar = new File(getDexDir(), "core_v" + activeDex + ".jar");
            if (otaJar.isFile() && otaJar.length() > 0) {
                prefs.edit().putInt(KEY_BOOT_STRIKES, strikes + 1).commit();
                try {
                    AppDelegate del = instantiateDelegateFromJar(otaJar);
                    loadedDexVersion = activeDex;
                    Log.i(TAG, "Loaded OTA CoreController dex v" + activeDex);
                    return del;
                } catch (Throwable t) {
                    Log.e(TAG, "Failed loading OTA dex v" + activeDex + ", rolling back", t);
                    prefs.edit()
                            .putInt(KEY_BAD_DEX, activeDex)
                            .putInt(KEY_ACTIVE_DEX, (prevGoodDex > bundledDexVersion && prevGoodDex != activeDex) ? prevGoodDex : 0)
                            .putInt(KEY_BOOT_STRIKES, 0)
                            .commit();
                }
            } else {
                prefs.edit().putInt(KEY_ACTIVE_DEX, 0).putInt(KEY_BOOT_STRIKES, 0).commit();
            }
        }

        if (prevGoodDex > bundledDexVersion && prevGoodDex != badDex && prevGoodDex != activeDex) {
            File prevJar = new File(getDexDir(), "core_v" + prevGoodDex + ".jar");
            if (prevJar.isFile() && prevJar.length() > 0) {
                try {
                    AppDelegate del = instantiateDelegateFromJar(prevJar);
                    loadedDexVersion = prevGoodDex;
                    Log.i(TAG, "Loaded previous good OTA dex v" + prevGoodDex);
                    return del;
                } catch (Throwable t) {
                    Log.e(TAG, "Failed loading prev good OTA dex v" + prevGoodDex, t);
                }
            }
        }

        return loadBundledDelegate();
    }

    public AppDelegate fallbackToBundledDelegate() {
        int currentLoaded = loadedDexVersion;
        if (currentLoaded > bundledDexVersion) {
            int prevGood = prefs.getInt(KEY_PREV_GOOD_DEX, 0);
            prefs.edit()
                    .putInt(KEY_BAD_DEX, currentLoaded)
                    .putInt(KEY_ACTIVE_DEX, (prevGood > bundledDexVersion && prevGood != currentLoaded) ? prevGood : 0)
                    .putInt(KEY_BOOT_STRIKES, 0)
                    .commit();
        }
        return loadBundledDelegate();
    }

    private AppDelegate loadBundledDelegate() {
        File bundledJar = ensureBundledCoreJar();
        try {
            AppDelegate del = instantiateDelegateFromJar(bundledJar);
            loadedDexVersion = bundledDexVersion;
            Log.i(TAG, "Loaded bundled CoreController dex v" + bundledDexVersion);
            return del;
        } catch (Throwable t) {
            throw new RuntimeException("Fatal: could not load bundled CoreController", t);
        }
    }

    private File ensureBundledCoreJar() {
        File dexDir = getDexDir();
        File target = new File(dexDir, "bundled_v" + bundledDexVersion + ".jar");
        if (target.isFile() && target.length() > 0) {
            target.setReadOnly();
            return target;
        }
        File tmp = new File(dexDir, "bundled_v" + bundledDexVersion + ".jar.tmp");
        if (tmp.exists()) tmp.delete();
        try (InputStream is = appContext.getAssets().open("ota/core.jar");
             FileOutputStream fos = new FileOutputStream(tmp)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) {
                fos.write(buf, 0, n);
            }
            fos.flush();
        } catch (Exception e) {
            throw new RuntimeException("Failed extracting bundled core.jar", e);
        }
        tmp.setReadOnly();
        if (target.exists()) target.delete();
        if (!tmp.renameTo(target)) {
            target = tmp;
        }
        target.setReadOnly();
        return target;
    }

    private AppDelegate instantiateDelegateFromJar(File jarFile) throws Exception {
        if (jarFile == null || !jarFile.isFile()) {
            throw new IllegalStateException("Missing jar: " + jarFile);
        }
        jarFile.setReadOnly();
        File optDir = getDexOptDir();
        DexClassLoader loader = new DexClassLoader(
                jarFile.getAbsolutePath(),
                optDir.getAbsolutePath(),
                null,
                MainActivity.class.getClassLoader());
        Class<?> cls = loader.loadClass(CORE_CLASS_NAME);
        Object instance = cls.getDeclaredConstructor().newInstance();
        return (AppDelegate) instance;
    }

    public void markBootHealthy() {
        int curLoaded = loadedDexVersion;
        int prevGood = prefs.getInt(KEY_PREV_GOOD_DEX, 0);
        SharedPreferences.Editor ed = prefs.edit().putInt(KEY_BOOT_STRIKES, 0);
        if (curLoaded > bundledDexVersion) {
            ed.putInt(KEY_PREV_GOOD_DEX, curLoaded);
            prevGood = curLoaded;
        }
        ed.apply();
        cleanupOldJars(curLoaded, prevGood);
    }

    private void cleanupOldJars(int keepActive, int keepPrev) {
        try {
            File[] files = getDexDir().listFiles();
            if (files == null) return;
            String activeName = "core_v" + keepActive + ".jar";
            String prevName = "core_v" + keepPrev + ".jar";
            String bundledName = "bundled_v" + bundledDexVersion + ".jar";
            for (File f : files) {
                if (!f.isFile()) continue;
                String name = f.getName();
                if (name.equals(activeName) || name.equals(prevName) || name.equals(bundledName)) continue;
                if (name.endsWith(".jar") || name.endsWith(".tmp")) {
                    f.delete();
                }
            }
        } catch (Exception ignored) {
        }
    }

    public void checkForUpdatesAsync(final boolean force, final UpdateCallback callback) {
        long now = System.currentTimeMillis();
        long lastCheck = prefs.getLong(KEY_LAST_CHECK_MS, 0L);
        if (!force && (now - lastCheck) < CHECK_INTERVAL_MS) {
            return;
        }
        if (!checking.compareAndSet(false, true)) {
            return;
        }

        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    performUpdateCheck(callback);
                } catch (Throwable tr) {
                    Log.w(TAG, "OTA update check error", tr);
                } finally {
                    checking.set(false);
                }
            }
        }, "rc-ota-check");
        t.setDaemon(true);
        t.start();
    }

    private void performUpdateCheck(final UpdateCallback callback) {
        String q = "?t=" + System.currentTimeMillis();
        byte[] manifestBytes = downloadWithFallback("manifest.json" + q, "manifest.json" + q);
        if (manifestBytes == null || manifestBytes.length == 0) {
            Log.d(TAG, "Manifest download failed or offline");
            return;
        }

        final JSONObject manifest;
        try {
            manifest = new JSONObject(new String(manifestBytes, StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.w(TAG, "Invalid manifest JSON", e);
            return;
        }

        if (!OtaVerifier.verifyManifestSignature(manifest)) {
            Log.e(TAG, "Manifest RSA signature verification FAILED! Ignoring update.");
            return;
        }

        prefs.edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply();

        int minShell = manifest.optInt("minShellVersion", 1);
        if (minShell > SHELL_VERSION) {
            handleMandatoryShellApkUpdate(manifest, minShell);
            return;
        }

        int remoteWebVer = manifest.optInt("webVersion", 0);
        int localWebVer = Math.max(bundledWebVersion, prefs.getInt(KEY_ACTIVE_WEB, 0));
        if (remoteWebVer > localWebVer) {
            OtaConfig updatedWeb = downloadAndApplyWebOta(manifest, remoteWebVer);
            if (updatedWeb != null && callback != null) {
                final OtaConfig cfg = updatedWeb;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        callback.onWebUpdated(cfg);
                    }
                });
            }
        }

        final int remoteDexVer = manifest.optInt("dexVersion", 0);
        int pendingDex = prefs.getInt(KEY_PENDING_DEX, 0);
        int badDex = prefs.getInt(KEY_BAD_DEX, 0);
        int highestKnownDex = Math.max(loadedDexVersion, Math.max(bundledDexVersion, pendingDex));
        if (remoteDexVer > highestKnownDex && remoteDexVer != badDex) {
            if (downloadAndStageDexOta(manifest, remoteDexVer) && callback != null) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        callback.onDexReady(remoteDexVer);
                    }
                });
            }
        }
    }

    private OtaConfig downloadAndApplyWebOta(JSONObject manifest, int remoteWebVer) {
        String expCfgSha = manifest.optString("configSha256", "");
        String expCssSha = manifest.optString("cssSha256", "");
        String expJsSha = manifest.optString("jsSha256", "");
        String q = "?v=" + remoteWebVer;

        byte[] cfgBytes = downloadWithFallback("config.json" + q, "config.json" + q);
        byte[] cssBytes = downloadWithFallback("style.css" + q, "style.css" + q);
        byte[] jsBytes = downloadWithFallback("nav.js" + q, "nav.js" + q);

        if (cfgBytes == null || cssBytes == null || jsBytes == null) return null;
        if (!expCfgSha.equalsIgnoreCase(OtaVerifier.sha256Hex(cfgBytes))) {
            Log.e(TAG, "config.json SHA-256 mismatch");
            return null;
        }
        if (!expCssSha.equalsIgnoreCase(OtaVerifier.sha256Hex(cssBytes))) {
            Log.e(TAG, "style.css SHA-256 mismatch");
            return null;
        }
        if (!expJsSha.equalsIgnoreCase(OtaVerifier.sha256Hex(jsBytes))) {
            Log.e(TAG, "nav.js SHA-256 mismatch");
            return null;
        }

        File webDir = getWebDir();
        if (!atomicWriteBytes(new File(webDir, "config.json"), cfgBytes)
                || !atomicWriteBytes(new File(webDir, "style.css"), cssBytes)
                || !atomicWriteBytes(new File(webDir, "nav.js"), jsBytes)) {
            return null;
        }

        OtaConfig newCfg = OtaConfig.fromFiles(
                new String(cfgBytes, StandardCharsets.UTF_8),
                new String(cssBytes, StandardCharsets.UTF_8),
                new String(jsBytes, StandardCharsets.UTF_8));
        this.currentConfig = newCfg;
        prefs.edit().putInt(KEY_ACTIVE_WEB, remoteWebVer).apply();
        Log.i(TAG, "Applied web OTA v" + remoteWebVer);
        return newCfg;
    }

    private boolean downloadAndStageDexOta(JSONObject manifest, int remoteDexVer) {
        String expDexSha = manifest.optString("dexSha256", "");
        String dexSig = manifest.optString("dexSig", "");
        if (expDexSha.isEmpty() || dexSig.isEmpty()) return false;

        String q = "?v=" + remoteDexVer;
        byte[] jarBytes = downloadWithFallback("core.jar" + q, "core.jar" + q);
        if (jarBytes == null || jarBytes.length == 0) return false;

        if (!expDexSha.equalsIgnoreCase(OtaVerifier.sha256Hex(jarBytes))) {
            Log.e(TAG, "core.jar SHA-256 mismatch");
            return false;
        }
        if (!OtaVerifier.verifyRsaSha256(jarBytes, dexSig)) {
            Log.e(TAG, "core.jar RSA signature mismatch");
            return false;
        }

        File dexDir = getDexDir();
        File tmpFile = new File(dexDir, "core_v" + remoteDexVer + ".jar.tmp");
        File finalFile = new File(dexDir, "core_v" + remoteDexVer + ".jar");
        if (tmpFile.exists()) tmpFile.delete();

        try (FileOutputStream fos = new FileOutputStream(tmpFile)) {
            fos.write(jarBytes);
            fos.flush();
        } catch (Exception e) {
            Log.e(TAG, "Failed writing staged core.jar", e);
            return false;
        }

        tmpFile.setReadOnly();
        if (finalFile.exists()) finalFile.delete();
        if (!tmpFile.renameTo(finalFile)) {
            Log.e(TAG, "Failed renaming staged core.jar");
            return false;
        }
        finalFile.setReadOnly();

        prefs.edit().putInt(KEY_PENDING_DEX, remoteDexVer).commit();
        Log.i(TAG, "Staged verified OTA dex v" + remoteDexVer);
        return true;
    }

    private void handleMandatoryShellApkUpdate(JSONObject manifest, int minShell) {
        int alreadyTriggered = prefs.getInt(KEY_TRIGGERED_APK_VER, 0);
        if (alreadyTriggered >= minShell) return;

        String apkUrl = manifest.optString("apkUrl", "").trim();
        String apkSha256 = manifest.optString("apkSha256", "").trim();
        if (apkUrl.isEmpty() || apkSha256.isEmpty()) return;

        byte[] apkBytes = downloadBytes(apkUrl);
        if (apkBytes == null || apkBytes.length == 0) return;
        if (!apkSha256.equalsIgnoreCase(OtaVerifier.sha256Hex(apkBytes))) {
            Log.e(TAG, "Mandatory APK SHA-256 mismatch");
            return;
        }

        File targetApk;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            targetApk = new File(getApkDir(), "update.apk");
        } else {
            File extCache = appContext.getExternalCacheDir();
            if (extCache == null) extCache = getApkDir();
            targetApk = new File(extCache, "update.apk");
        }
        if (!atomicWriteBytes(targetApk, apkBytes)) return;

        prefs.edit().putInt(KEY_TRIGGERED_APK_VER, minShell).apply();
        final File installFile = targetApk;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                launchApkInstaller(installFile);
            }
        });
    }

    private void launchApkInstaller(File apkFile) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            Uri uri;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                uri = Uri.parse("content://" + ApkFileProvider.AUTHORITY + "/update.apk");
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else {
                uri = Uri.fromFile(apkFile);
            }
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appContext.startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "Failed launching APK installer", e);
        }
    }

    private byte[] downloadWithFallback(String primaryPath, String fallbackPath) {
        byte[] data = downloadBytes(PRIMARY_OTA_BASE + primaryPath);
        if (data != null && data.length > 0) return data;
        return downloadBytes(FALLBACK_OTA_BASE + fallbackPath);
    }

    private byte[] downloadBytes(String urlStr) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(true);
            conn.setUseCaches(false);
            conn.setRequestProperty("Cache-Control", "no-cache");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return null;
            }
            try (InputStream is = conn.getInputStream();
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                return bos.toByteArray();
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private boolean atomicWriteBytes(File target, byte[] data) {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        if (tmp.exists()) tmp.delete();
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(data);
            fos.flush();
        } catch (Exception e) {
            return false;
        }
        if (target.exists()) target.delete();
        return tmp.renameTo(target);
    }

    private String readAssetString(String assetPath) {
        AssetManager am = appContext.getAssets();
        try (InputStream is = am.open(assetPath);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private String readFileString(File f) {
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
