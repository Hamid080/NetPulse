package com.netpulse.monitor;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class Prefs {
    private static final String NAME = "netpulse_prefs";

    public static final String MODE_FULL_HTTPS = "FULL_HTTPS";
    public static final String MODE_TCP_ONLY = "TCP_ONLY";

    public static final String ICON_REAL_MS = "REAL_MS";
    public static final String ICON_TCP_MS = "TCP_MS";
    public static final String ICON_SCORE = "SCORE";

    public static final String SPEED_TOTAL = "TOTAL";
    public static final String SPEED_SEPARATE = "SEPARATE";
    public static final String SPEED_OFF = "OFF";

    public static final String APP_MODE_NORMAL = "NORMAL";
    public static final String APP_MODE_PRO = "PRO";

    public static final String SCREEN_OFF_KEEP = "KEEP";
    public static final String SCREEN_OFF_30S = "30S";
    public static final String SCREEN_OFF_60S = "60S";
    public static final String SCREEN_OFF_OFF = "OFF";

    private static final String KEY_TARGET = "target";
    private static final String KEY_MODE = "mode";
    private static final String KEY_INTERVAL_SEC = "interval_sec";
    private static final String KEY_MOBILE_INTERVAL_SEC = "mobile_interval_sec";
    private static final String KEY_ICON_MODE = "icon_mode";
    private static final String KEY_SPEED_MODE = "notif_speed_mode";
    private static final String KEY_SPEED_AVG_SEC = "notif_speed_avg_sec";
    private static final String KEY_METRIC_AVG_COUNT = "notif_metric_avg_count";
    private static final String KEY_BURST_MB = "burst_mb";
    private static final String KEY_AUTO_START = "auto_start";
    private static final String KEY_RUNNING = "running";
    private static final String KEY_CUSTOM_TARGETS = "custom_targets";
    private static final String KEY_APP_MODE = "app_mode";
    private static final String KEY_FIRST_LAUNCH_DONE = "first_launch_done";
    private static final String KEY_PRO_SHOW_TCP = "pro_show_tcp";
    private static final String KEY_PRO_SHOW_RD = "pro_show_rd";
    private static final String KEY_PRO_SHOW_JITTER = "pro_show_jitter";
    private static final String KEY_PRO_SHOW_LOSS = "pro_show_loss";
    private static final String KEY_AUTO_REFRESH_NET = "auto_refresh_network";
    private static final String KEY_PRO_SCREEN_OFF_MODE = "pro_screen_off_mode";
    private static final String KEY_LAST_UPDATE_CHECK = "last_update_check_ms";

    private Prefs() {}

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static String getTarget(Context ctx) {
        return sp(ctx).getString(KEY_TARGET, "cp.cloudflare.com:443");
    }

    public static void setTarget(Context ctx, String target) {
        String clean = target == null ? "" : target.trim();
        if (clean.isEmpty()) clean = "cp.cloudflare.com:443";
        sp(ctx).edit().putString(KEY_TARGET, clean).apply();
        addCustomTarget(ctx, clean);
    }

    public static String getMode(Context ctx) {
        return sp(ctx).getString(KEY_MODE, MODE_FULL_HTTPS);
    }

    public static void setMode(Context ctx, String mode) {
        sp(ctx).edit().putString(KEY_MODE, mode).apply();
    }

    public static int getIntervalSec(Context ctx) {
        int val = sp(ctx).getInt(KEY_INTERVAL_SEC, 10);
        if (val < 1) return 2;
        if (val > 60) return 60;
        return val;
    }

    public static void setIntervalSec(Context ctx, int sec) {
        sp(ctx).edit().putInt(KEY_INTERVAL_SEC, sec).apply();
    }

    public static int getMobileIntervalSec(Context ctx) {
        int val = sp(ctx).getInt(KEY_MOBILE_INTERVAL_SEC, 15);
        if (val < 2) return 5;
        if (val > 60) return 60;
        return val;
    }

    public static void setMobileIntervalSec(Context ctx, int sec) {
        sp(ctx).edit().putInt(KEY_MOBILE_INTERVAL_SEC, sec).apply();
    }

    public static String getIconMode(Context ctx) {
        return sp(ctx).getString(KEY_ICON_MODE, ICON_SCORE);
    }

    public static void setIconMode(Context ctx, String iconMode) {
        sp(ctx).edit().putString(KEY_ICON_MODE, iconMode).apply();
    }

    public static String getNotifSpeedMode(Context ctx) {
        return sp(ctx).getString(KEY_SPEED_MODE, SPEED_TOTAL);
    }

    public static void setNotifSpeedMode(Context ctx, String mode) {
        sp(ctx).edit().putString(KEY_SPEED_MODE, mode).apply();
    }

    public static int getNotifSpeedAvgSec(Context ctx) {
        int v = sp(ctx).getInt(KEY_SPEED_AVG_SEC, 3);
        if (v == 1 || v == 2 || v == 3) return v;
        return 3;
    }

    public static void setNotifSpeedAvgSec(Context ctx, int sec) {
        int clean = (sec == 1 || sec == 2) ? sec : 3;
        sp(ctx).edit().putInt(KEY_SPEED_AVG_SEC, clean).apply();
    }

    public static int getNotifMetricAvgCount(Context ctx) {
        int v = sp(ctx).getInt(KEY_METRIC_AVG_COUNT, 2);
        if (v == 1 || v == 2 || v == 3) return v;
        return 2;
    }

    public static void setNotifMetricAvgCount(Context ctx, int count) {
        int clean = (count == 1 || count == 3) ? count : 2;
        sp(ctx).edit().putInt(KEY_METRIC_AVG_COUNT, clean).apply();
    }

    public static int getBurstMb(Context ctx) {
        int v = sp(ctx).getInt(KEY_BURST_MB, 3);
        return v < 1 ? 3 : Math.min(100, v);
    }

    public static void setBurstMb(Context ctx, int mb) {
        sp(ctx).edit().putInt(KEY_BURST_MB, mb).apply();
    }

    public static boolean isFirstLaunchDone(Context ctx) {
        return sp(ctx).getBoolean(KEY_FIRST_LAUNCH_DONE, false);
    }

    public static void setFirstLaunchDone(Context ctx, boolean done) {
        sp(ctx).edit().putBoolean(KEY_FIRST_LAUNCH_DONE, done).apply();
    }

    public static String getAppMode(Context ctx) {
        return sp(ctx).getString(KEY_APP_MODE, APP_MODE_PRO);
    }

    public static boolean isProMode(Context ctx) {
        return APP_MODE_PRO.equals(getAppMode(ctx));
    }

    public static void setAppMode(Context ctx, String mode) {
        String clean = APP_MODE_NORMAL.equals(mode) ? APP_MODE_NORMAL : APP_MODE_PRO;
        sp(ctx).edit().putString(KEY_APP_MODE, clean).apply();
    }

    public static boolean isSpeedEnabled(Context ctx) {
        return !SPEED_OFF.equals(getNotifSpeedMode(ctx));
    }

    public static void setSpeedEnabled(Context ctx, boolean enabled) {
        if (!enabled) {
            setNotifSpeedMode(ctx, SPEED_OFF);
        } else if (SPEED_OFF.equals(getNotifSpeedMode(ctx))) {
            setNotifSpeedMode(ctx, SPEED_TOTAL);
        }
    }

    public static boolean isProShowTcp(Context ctx) {
        return sp(ctx).getBoolean(KEY_PRO_SHOW_TCP, true);
    }

    public static void setProShowTcp(Context ctx, boolean show) {
        sp(ctx).edit().putBoolean(KEY_PRO_SHOW_TCP, show).apply();
    }

    public static boolean isProShowRd(Context ctx) {
        return sp(ctx).getBoolean(KEY_PRO_SHOW_RD, true);
    }

    public static void setProShowRd(Context ctx, boolean show) {
        sp(ctx).edit().putBoolean(KEY_PRO_SHOW_RD, show).apply();
    }

    public static boolean isProShowJitter(Context ctx) {
        return sp(ctx).getBoolean(KEY_PRO_SHOW_JITTER, true);
    }

    public static void setProShowJitter(Context ctx, boolean show) {
        sp(ctx).edit().putBoolean(KEY_PRO_SHOW_JITTER, show).apply();
    }

    public static boolean isProShowLoss(Context ctx) {
        return sp(ctx).getBoolean(KEY_PRO_SHOW_LOSS, true);
    }

    public static void setProShowLoss(Context ctx, boolean show) {
        sp(ctx).edit().putBoolean(KEY_PRO_SHOW_LOSS, show).apply();
    }

    public static boolean isAutoRefreshNetwork(Context ctx) {
        return sp(ctx).getBoolean(KEY_AUTO_REFRESH_NET, true);
    }

    public static void setAutoRefreshNetwork(Context ctx, boolean enabled) {
        sp(ctx).edit().putBoolean(KEY_AUTO_REFRESH_NET, enabled).apply();
    }

    public static boolean isEffectiveAutoRefreshNetwork(Context ctx) {
        return isAutoRefreshNetwork(ctx);
    }

    public static String getScreenOffMode(Context ctx) {
        String v = sp(ctx).getString(KEY_PRO_SCREEN_OFF_MODE, SCREEN_OFF_OFF);
        if (SCREEN_OFF_KEEP.equals(v) || SCREEN_OFF_30S.equals(v) || SCREEN_OFF_60S.equals(v) || SCREEN_OFF_OFF.equals(v)) {
            return v;
        }
        return SCREEN_OFF_OFF;
    }

    public static void setScreenOffMode(Context ctx, String mode) {
        String clean = (SCREEN_OFF_KEEP.equals(mode) || SCREEN_OFF_30S.equals(mode) || SCREEN_OFF_60S.equals(mode) || SCREEN_OFF_OFF.equals(mode))
                ? mode : SCREEN_OFF_OFF;
        sp(ctx).edit().putString(KEY_PRO_SCREEN_OFF_MODE, clean).apply();
    }

    public static String getEffectiveScreenOffMode(Context ctx) {
        return getScreenOffMode(ctx);
    }

    /** Resets all active monitoring & notification settings to defaults (preserves app mode & boot pref). */
    public static void resetToDefaults(Context ctx) {
        sp(ctx).edit()
                .putString(KEY_TARGET, "cp.cloudflare.com:443")
                .putString(KEY_MODE, MODE_FULL_HTTPS)
                .putInt(KEY_INTERVAL_SEC, 10)
                .putInt(KEY_MOBILE_INTERVAL_SEC, 15)
                .putString(KEY_ICON_MODE, ICON_SCORE)
                .putString(KEY_SPEED_MODE, SPEED_TOTAL)
                .putInt(KEY_SPEED_AVG_SEC, 3)
                .putInt(KEY_METRIC_AVG_COUNT, 2)
                .putInt(KEY_BURST_MB, 3)
                .putBoolean(KEY_PRO_SHOW_TCP, true)
                .putBoolean(KEY_PRO_SHOW_RD, true)
                .putBoolean(KEY_PRO_SHOW_JITTER, true)
                .putBoolean(KEY_PRO_SHOW_LOSS, true)
                .putBoolean(KEY_AUTO_REFRESH_NET, true)
                .putString(KEY_PRO_SCREEN_OFF_MODE, SCREEN_OFF_OFF)
                .apply();
    }

    public static boolean isAutoStart(Context ctx) {
        return sp(ctx).getBoolean(KEY_AUTO_START, true);
    }

    public static void setAutoStart(Context ctx, boolean enabled) {
        sp(ctx).edit().putBoolean(KEY_AUTO_START, enabled).apply();
    }

    public static boolean wasRunning(Context ctx) {
        return sp(ctx).getBoolean(KEY_RUNNING, false);
    }

    public static void setRunning(Context ctx, boolean running) {
        sp(ctx).edit().putBoolean(KEY_RUNNING, running).apply();
    }

    public static long getLastUpdateCheckMs(Context ctx) {
        return sp(ctx).getLong(KEY_LAST_UPDATE_CHECK, 0L);
    }

    public static void setLastUpdateCheckMs(Context ctx, long ms) {
        sp(ctx).edit().putLong(KEY_LAST_UPDATE_CHECK, ms).apply();
    }

    public static List<String> getSavedTargets(Context ctx) {
        String raw = sp(ctx).getString(KEY_CUSTOM_TARGETS, "");
        LinkedHashSet<String> set = new LinkedHashSet<>();
        if (raw != null && !raw.isEmpty()) {
            for (String item : raw.split("\n")) {
                String t = item.trim();
                if (!t.isEmpty()) set.add(t);
            }
        }
        return new ArrayList<>(set);
    }

    public static void addCustomTarget(Context ctx, String target) {
        List<String> presets = Arrays.asList(
                "cp.cloudflare.com:443",
                "www.gstatic.com:443",
                "am.i.mullvad.net:443",
                "1.1.1.1:443",
                "8.8.8.8:443",
                "github.com:443"
        );
        if (presets.contains(target)) return;
        LinkedHashSet<String> set = new LinkedHashSet<>();
        set.add(target);
        set.addAll(getSavedTargets(ctx));
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (String s : set) {
            if (count >= 8) break;
            if (sb.length() > 0) sb.append('\n');
            sb.append(s);
            count++;
        }
        sp(ctx).edit().putString(KEY_CUSTOM_TARGETS, sb.toString()).apply();
    }
}
