package com.netpulse.monitor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

public final class UpdateChecker {

    private static final String LATEST_RELEASE_API = "https://api.github.com/repos/Hamid080/NetPulse/releases/latest";
    public static final String RELEASES_PAGE = "https://github.com/Hamid080/NetPulse/releases/latest";

    private UpdateChecker() {}

    public static final class UpdateInfo {
        public final boolean ok;
        public final boolean hasUpdate;
        public final String latestTag;
        public final String downloadUrl;
        public final String releaseUrl;
        public final String notes;
        public final String error;

        public UpdateInfo(boolean ok, boolean hasUpdate, String latestTag,
                          String downloadUrl, String releaseUrl, String notes, String error) {
            this.ok = ok;
            this.hasUpdate = hasUpdate;
            this.latestTag = latestTag;
            this.downloadUrl = downloadUrl;
            this.releaseUrl = releaseUrl;
            this.notes = notes;
            this.error = error;
        }
    }

    public static UpdateInfo checkLatest(String currentVersion) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(LATEST_RELEASE_API);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "NetPulse-Android/" + (currentVersion != null ? currentVersion : "1.0"));

            int code = conn.getResponseCode();
            if (code == 404) {
                return new UpdateInfo(true, false, currentVersion, RELEASES_PAGE, RELEASES_PAGE, "", "No releases published yet");
            }
            if (code < 200 || code >= 300) {
                return new UpdateInfo(false, false, "", RELEASES_PAGE, RELEASES_PAGE, "", "GitHub HTTP " + code);
            }

            InputStream is = conn.getInputStream();
            BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
            br.close();

            JSONObject json = new JSONObject(sb.toString());
            String tag = json.optString("tag_name", "").trim();
            String htmlUrl = json.optString("html_url", RELEASES_PAGE).trim();
            if (htmlUrl.isEmpty()) htmlUrl = RELEASES_PAGE;
            String body = json.optString("body", "").trim();
            if (body.length() > 280) {
                body = body.substring(0, 277).trim() + "…";
            }

            String apkUrl = htmlUrl;
            JSONArray assets = json.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String name = a.optString("name", "");
                    String dl = a.optString("browser_download_url", "");
                    if (name.toLowerCase(java.util.Locale.US).endsWith(".apk") && !dl.isEmpty()) {
                        apkUrl = dl;
                        if (name.equalsIgnoreCase("NetPulse.apk")) break;
                    }
                }
            }

            boolean newer = !tag.isEmpty() && isNewerVersion(tag, currentVersion);
            return new UpdateInfo(true, newer, tag, apkUrl, htmlUrl, body, "");
        } catch (Exception e) {
            return new UpdateInfo(false, false, "", RELEASES_PAGE, RELEASES_PAGE, "",
                    e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static boolean isNewerVersion(String remote, String local) {
        int[] r = parseVersion(remote);
        int[] l = parseVersion(local);
        int len = Math.max(r.length, l.length);
        for (int i = 0; i < len; i++) {
            int rv = i < r.length ? r[i] : 0;
            int lv = i < l.length ? l[i] : 0;
            if (rv != lv) return rv > lv;
        }
        return false;
    }

    private static int[] parseVersion(String raw) {
        if (raw == null) return new int[]{0};
        String s = raw.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        int dash = s.indexOf('-');
        if (dash >= 0) s = s.substring(0, dash);
        String[] parts = s.split("\\.");
        int[] nums = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                nums[i] = Integer.parseInt(parts[i].replaceAll("[^0-9]", ""));
            } catch (Exception ignored) {
                nums[i] = 0;
            }
        }
        return nums;
    }
}
