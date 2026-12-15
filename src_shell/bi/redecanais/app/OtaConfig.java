package bi.redecanais.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class OtaConfig {

    public static final String DEFAULT_START_URL = "https://www.redecanais.bi";
    public static final String DEFAULT_GOOGLE_FALLBACK_URL = "https://www.google.com/search?q=redecanais";

    public final int webVersion;
    public final String startUrl;
    public final String googleFallbackUrl;
    public final List<String> blockedUrlPatterns;
    public final List<String> tvChannelUrlPatterns;
    public final String tvStyleCss;
    public final String tvNavJs;
    public final String rawConfigJson;

    public OtaConfig(
            int webVersion,
            String startUrl,
            String googleFallbackUrl,
            List<String> blockedUrlPatterns,
            List<String> tvChannelUrlPatterns,
            String tvStyleCss,
            String tvNavJs,
            String rawConfigJson) {
        this.webVersion = webVersion;
        this.startUrl = startUrl;
        this.googleFallbackUrl = googleFallbackUrl;
        this.blockedUrlPatterns = Collections.unmodifiableList(new ArrayList<String>(blockedUrlPatterns));
        this.tvChannelUrlPatterns = Collections.unmodifiableList(new ArrayList<String>(tvChannelUrlPatterns));
        this.tvStyleCss = tvStyleCss != null ? tvStyleCss : "";
        this.tvNavJs = tvNavJs != null ? tvNavJs : "";
        this.rawConfigJson = rawConfigJson != null ? rawConfigJson : "{}";
    }

    public static OtaConfig fromFiles(String configJson, String styleCss, String navJs) {
        int webVer = 1;
        String start = DEFAULT_START_URL;
        String fallback = DEFAULT_GOOGLE_FALLBACK_URL;
        List<String> blocked = new ArrayList<String>();
        List<String> tvPatterns = new ArrayList<String>();
        String raw = (configJson != null && !configJson.trim().isEmpty()) ? configJson : "{}";

        try {
            JSONObject obj = new JSONObject(raw);
            webVer = obj.optInt("webVersion", 1);
            String s = obj.optString("startUrl", "").trim();
            if (!s.isEmpty()) start = s;
            String g = obj.optString("googleFallbackUrl", "").trim();
            if (!g.isEmpty()) fallback = g;

            JSONArray blockedArr = obj.optJSONArray("blockedUrlPatterns");
            if (blockedArr != null) {
                for (int i = 0; i < blockedArr.length(); i++) {
                    String pat = blockedArr.optString(i, "").trim().toLowerCase();
                    if (!pat.isEmpty()) blocked.add(pat);
                }
            }

            JSONArray tvArr = obj.optJSONArray("tvChannelUrlPatterns");
            if (tvArr != null) {
                for (int i = 0; i < tvArr.length(); i++) {
                    String pat = tvArr.optString(i, "").trim().toLowerCase();
                    if (!pat.isEmpty()) tvPatterns.add(pat);
                }
            }
        } catch (Exception ignored) {
        }

        if (tvPatterns.isEmpty()) {
            tvPatterns.add("/canais-de-tv");
            tvPatterns.add("/tv-ao-vivo");
            tvPatterns.add("-ao-vivo");
            tvPatterns.add("ao-vivo_");
            tvPatterns.add("/canais/");
        }

        return new OtaConfig(
                webVer,
                start,
                fallback,
                blocked,
                tvPatterns,
                styleCss != null ? styleCss : "",
                navJs != null ? navJs : "",
                raw);
    }
}
