package com.netpulse.monitor;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

public final class SessionRecorder {

    private static final String LOGS_FILE = "session_logs.json";
    private static final int MAX_SAVED_LOGS = 50;
    private static final int MAX_SAMPLES_PER_LOG = 2000;

    public static final class SampleRow {
        public final long ts;
        public final int score;
        public final int tcpMs;
        public final int realMs;
        public final int jitterMs;
        public final int lossPct;
        public final String transport;

        public SampleRow(long ts, int score, int tcpMs, int realMs, int jitterMs, int lossPct, String transport) {
            this.ts = ts;
            this.score = score;
            this.tcpMs = tcpMs;
            this.realMs = realMs;
            this.jitterMs = jitterMs;
            this.lossPct = lossPct;
            this.transport = transport != null ? transport : "";
        }
    }

    public static final class SessionLog {
        public final String id;
        public final String label;
        public final long startTimeMs;
        public final long endTimeMs;
        public final long durationSec;
        public final String timezoneLabel;
        public final String target;
        public final int sampleCount;
        public final int avgScore;
        public final int avgTcpMs;
        public final int minTcpMs;
        public final int p95TcpMs;
        public final int maxTcpMs;
        public final int avgRealMs;
        public final int minRealMs;
        public final int p95RealMs;
        public final int maxRealMs;
        public final int avgJitterMs;
        public final int avgLossPct;
        public final List<SampleRow> rows;

        public SessionLog(String id, String label, long startTimeMs, long endTimeMs, long durationSec,
                          String timezoneLabel, String target, int sampleCount,
                          int avgScore, int avgTcpMs, int minTcpMs, int p95TcpMs, int maxTcpMs,
                          int avgRealMs, int minRealMs, int p95RealMs, int maxRealMs,
                          int avgJitterMs, int avgLossPct,
                          List<SampleRow> rows) {
            this.id = id;
            this.label = label != null ? label.trim() : "";
            this.startTimeMs = startTimeMs;
            this.endTimeMs = endTimeMs;
            this.durationSec = durationSec;
            this.timezoneLabel = timezoneLabel;
            this.target = target;
            this.sampleCount = sampleCount;
            this.avgScore = avgScore;
            this.avgTcpMs = avgTcpMs;
            this.minTcpMs = minTcpMs;
            this.p95TcpMs = p95TcpMs;
            this.maxTcpMs = maxTcpMs;
            this.avgRealMs = avgRealMs;
            this.minRealMs = minRealMs;
            this.p95RealMs = p95RealMs;
            this.maxRealMs = maxRealMs;
            this.avgJitterMs = avgJitterMs;
            this.avgLossPct = avgLossPct;
            this.rows = rows != null ? rows : new ArrayList<>();
        }

        public SessionLog withLabel(String newLabel) {
            return new SessionLog(id, newLabel, startTimeMs, endTimeMs, durationSec,
                    timezoneLabel, target, sampleCount, avgScore,
                    avgTcpMs, minTcpMs, p95TcpMs, maxTcpMs,
                    avgRealMs, minRealMs, p95RealMs, maxRealMs,
                    avgJitterMs, avgLossPct, rows);
        }
    }

    private static volatile boolean recording = false;
    private static volatile long startTimeMs = 0L;
    private static volatile String activeTarget = "";
    private static final List<SampleRow> activeRows = new ArrayList<>();

    private static long scoreSum = 0;
    private static long tcpSum = 0;
    private static int tcpCount = 0;
    private static long realSum = 0;
    private static int realCount = 0;
    private static long jitterSum = 0;
    private static int jitterCount = 0;
    private static int failedSamples = 0;
    private static int totalSamples = 0;

    private SessionRecorder() {}

    public static synchronized void startRecording(String target) {
        recording = true;
        startTimeMs = System.currentTimeMillis();
        activeTarget = target != null ? target : "";
        activeRows.clear();
        scoreSum = 0;
        tcpSum = 0;
        tcpCount = 0;
        realSum = 0;
        realCount = 0;
        jitterSum = 0;
        jitterCount = 0;
        failedSamples = 0;
        totalSamples = 0;
    }

    public static synchronized void recordSample(ProbeResult r) {
        if (!recording || r == null) return;
        totalSamples++;
        scoreSum += r.qualityScore;
        boolean failed = (!r.tcpSuccess) || (r.realAttempted && !r.realSuccess) || r.dnsPoisoned;
        if (failed) {
            failedSamples++;
        }
        if (r.tcpSuccess && r.tcpMs > 0) {
            tcpSum += r.tcpMs;
            tcpCount++;
        }
        if (r.realAttempted && r.realSuccess && r.realDelayMs > 0) {
            realSum += r.realDelayMs;
            realCount++;
        }
        if (r.jitterMs >= 0) {
            jitterSum += r.jitterMs;
            jitterCount++;
        }
        int recLossSoFar = (int) Math.round((failedSamples * 100.0) / totalSamples);

        if (activeRows.size() < MAX_SAMPLES_PER_LOG) {
            activeRows.add(new SampleRow(
                    r.timestampMs > 0 ? r.timestampMs : System.currentTimeMillis(),
                    r.qualityScore,
                    r.tcpSuccess ? r.tcpMs : -1,
                    (r.realAttempted && r.realSuccess) ? r.realDelayMs : -1,
                    r.jitterMs,
                    recLossSoFar,
                    r.transportLabel
            ));
        }
    }

    private static int[] computeStats(List<Integer> vals) {
        if (vals.isEmpty()) return new int[]{-1, -1, -1};
        Collections.sort(vals);
        int n = vals.size();
        int min = vals.get(0);
        int max = vals.get(n - 1);
        int p95Idx = Math.min(n - 1, Math.max(0, (int) Math.ceil(n * 0.95) - 1));
        int p95 = vals.get(p95Idx);
        return new int[]{min, p95, max};
    }

    public static synchronized SessionLog stopRecording(Context ctx) {
        if (!recording) return null;
        recording = false;
        long endMs = System.currentTimeMillis();
        long durSec = Math.max(1L, (endMs - startTimeMs) / 1000L);

        int avgScore = totalSamples > 0 ? (int) Math.round((double) scoreSum / totalSamples) : 0;
        int avgTcp = tcpCount > 0 ? (int) Math.round((double) tcpSum / tcpCount) : -1;
        int avgReal = realCount > 0 ? (int) Math.round((double) realSum / realCount) : -1;
        int avgJit = jitterCount > 0 ? (int) Math.round((double) jitterSum / jitterCount) : 0;
        int avgLoss = totalSamples > 0 ? (int) Math.round((failedSamples * 100.0) / totalSamples) : 0;

        List<Integer> tcpVals = new ArrayList<>();
        List<Integer> realVals = new ArrayList<>();
        for (SampleRow r : activeRows) {
            if (r.tcpMs > 0) tcpVals.add(r.tcpMs);
            if (r.realMs > 0) realVals.add(r.realMs);
        }
        int[] tcpSt = computeStats(tcpVals);
        int[] realSt = computeStats(realVals);

        SessionLog log = new SessionLog(
                String.valueOf(endMs),
                "",
                startTimeMs,
                endMs,
                durSec,
                getLocalTimezoneLabel(endMs),
                activeTarget,
                totalSamples,
                avgScore,
                avgTcp,
                tcpSt[0], tcpSt[1], tcpSt[2],
                avgReal,
                realSt[0], realSt[1], realSt[2],
                avgJit,
                avgLoss,
                new ArrayList<>(activeRows)
        );
        activeRows.clear();

        List<SessionLog> all = loadLogs(ctx);
        all.add(0, log);
        while (all.size() > MAX_SAVED_LOGS) {
            all.remove(all.size() - 1);
        }
        saveLogs(ctx, all);
        return log;
    }

    public static boolean isRecording() {
        return recording;
    }

    public static long getStartTimeMs() {
        return startTimeMs;
    }

    public static int getActiveSampleCount() {
        return totalSamples;
    }

    public static String getLocalTimezoneLabel(long atMs) {
        TimeZone tz = TimeZone.getDefault();
        int offsetMin = tz.getOffset(atMs) / 60000;
        String sign = offsetMin >= 0 ? "+" : "-";
        int absMin = Math.abs(offsetMin);
        String utcOff = String.format(Locale.US, "UTC%s%02d:%02d", sign, absMin / 60, absMin % 60);
        String id = tz.getID();
        return (id != null && !id.isEmpty()) ? (id + " (" + utcOff + ")") : utcOff;
    }

    public static String formatLocalDateTime(long ms) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        sdf.setTimeZone(TimeZone.getDefault());
        return sdf.format(new Date(ms));
    }

    public static String formatLocalTime(long ms) {
        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.US);
        sdf.setTimeZone(TimeZone.getDefault());
        return sdf.format(new Date(ms));
    }

    public static String formatDuration(long sec) {
        if (sec < 60) return sec + "s";
        long mins = sec / 60;
        long remSec = sec % 60;
        if (mins < 60) {
            return remSec == 0 ? (mins + "m") : (mins + "m " + remSec + "s");
        }
        long hrs = mins / 60;
        long remMin = mins % 60;
        return remMin == 0 ? (hrs + "h") : (hrs + "h " + remMin + "m");
    }

    public static synchronized List<SessionLog> loadLogs(Context ctx) {
        List<SessionLog> out = new ArrayList<>();
        try {
            File f = new File(ctx.getApplicationContext().getFilesDir(), LOGS_FILE);
            if (!f.exists()) return out;
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (FileInputStream fis = new FileInputStream(f)) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = fis.read(buf)) > 0) baos.write(buf, 0, n);
            }
            JSONArray arr = new JSONArray(baos.toString("UTF-8"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                List<SampleRow> rows = new ArrayList<>();
                JSONArray rArr = o.optJSONArray("rows");
                if (rArr != null) {
                    for (int j = 0; j < rArr.length(); j++) {
                        JSONObject ro = rArr.optJSONObject(j);
                        if (ro == null) continue;
                        rows.add(new SampleRow(
                                ro.optLong("ts", 0),
                                ro.optInt("s", 0),
                                ro.optInt("t", -1),
                                ro.optInt("r", -1),
                                ro.optInt("j", 0),
                                ro.optInt("l", 0),
                                ro.optString("n", "")
                        ));
                    }
                }
                int minTcp = o.optInt("minTcp", -1);
                int p95Tcp = o.optInt("p95Tcp", -1);
                int maxTcp = o.optInt("maxTcp", -1);
                int minRd = o.optInt("minRd", -1);
                int p95Rd = o.optInt("p95Rd", -1);
                int maxRd = o.optInt("maxRd", -1);
                if (minTcp < 0 && !rows.isEmpty()) {
                    List<Integer> tv = new ArrayList<>();
                    List<Integer> rv = new ArrayList<>();
                    for (SampleRow r : rows) {
                        if (r.tcpMs > 0) tv.add(r.tcpMs);
                        if (r.realMs > 0) rv.add(r.realMs);
                    }
                    int[] ts = computeStats(tv);
                    int[] rs = computeStats(rv);
                    minTcp = ts[0]; p95Tcp = ts[1]; maxTcp = ts[2];
                    minRd = rs[0]; p95Rd = rs[1]; maxRd = rs[2];
                }
                out.add(new SessionLog(
                        o.optString("id", ""),
                        o.optString("label", ""),
                        o.optLong("start", 0),
                        o.optLong("end", 0),
                        o.optLong("dur", 0),
                        o.optString("tz", ""),
                        o.optString("target", ""),
                        o.optInt("count", 0),
                        o.optInt("score", 0),
                        o.optInt("tcp", -1),
                        minTcp, p95Tcp, maxTcp,
                        o.optInt("rd", -1),
                        minRd, p95Rd, maxRd,
                        o.optInt("jit", 0),
                        o.optInt("loss", 0),
                        rows
                ));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static synchronized SessionLog updateLogLabel(Context ctx, String id, String label) {
        if (id == null) return null;
        String clean = label != null ? label.trim() : "";
        List<SessionLog> all = loadLogs(ctx);
        SessionLog updated = null;
        for (int i = 0; i < all.size(); i++) {
            if (id.equals(all.get(i).id)) {
                updated = all.get(i).withLabel(clean);
                all.set(i, updated);
                break;
            }
        }
        if (updated != null) {
            saveLogs(ctx, all);
        }
        return updated;
    }

    public static synchronized void deleteLog(Context ctx, String id) {
        if (id == null) return;
        List<SessionLog> all = loadLogs(ctx);
        for (int i = all.size() - 1; i >= 0; i--) {
            if (id.equals(all.get(i).id)) {
                all.remove(i);
            }
        }
        saveLogs(ctx, all);
    }

    private static synchronized void saveLogs(Context ctx, List<SessionLog> logs) {
        try {
            JSONArray arr = new JSONArray();
            for (SessionLog l : logs) {
                JSONObject o = new JSONObject();
                o.put("id", l.id);
                o.put("label", l.label);
                o.put("start", l.startTimeMs);
                o.put("end", l.endTimeMs);
                o.put("dur", l.durationSec);
                o.put("tz", l.timezoneLabel);
                o.put("target", l.target);
                o.put("count", l.sampleCount);
                o.put("score", l.avgScore);
                o.put("tcp", l.avgTcpMs);
                o.put("minTcp", l.minTcpMs);
                o.put("p95Tcp", l.p95TcpMs);
                o.put("maxTcp", l.maxTcpMs);
                o.put("rd", l.avgRealMs);
                o.put("minRd", l.minRealMs);
                o.put("p95Rd", l.p95RealMs);
                o.put("maxRd", l.maxRealMs);
                o.put("jit", l.avgJitterMs);
                o.put("loss", l.avgLossPct);
                JSONArray rArr = new JSONArray();
                for (SampleRow r : l.rows) {
                    JSONObject ro = new JSONObject();
                    ro.put("ts", r.ts);
                    ro.put("s", r.score);
                    ro.put("t", r.tcpMs);
                    ro.put("r", r.realMs);
                    ro.put("j", r.jitterMs);
                    ro.put("l", r.lossPct);
                    ro.put("n", r.transport);
                    rArr.put(ro);
                }
                o.put("rows", rArr);
                arr.put(o);
            }
            File dir = ctx.getApplicationContext().getFilesDir();
            File f = new File(dir, LOGS_FILE);
            File tmp = new File(dir, LOGS_FILE + ".tmp");
            byte[] data = arr.toString().getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(data);
                fos.flush();
                try { fos.getFD().sync(); } catch (Throwable ignored) {}
            }
            if (!tmp.renameTo(f)) {
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    fos.write(data);
                    fos.flush();
                }
                tmp.delete();
            }
        } catch (Throwable ignored) {}
    }

    private static String fmtMs(int ms) {
        return ms > 0 ? (ms + " ms") : "--";
    }

    public static String buildMarkdown(SessionLog log) {
        StringBuilder sb = new StringBuilder();
        sb.append("# NetPulse Session Log");
        if (!log.label.isEmpty()) {
            sb.append(" — ").append(log.label);
        }
        sb.append("\n\n");
        if (!log.label.isEmpty()) {
            sb.append("- **Label:** ").append(log.label).append('\n');
        }
        sb.append("- **Start:** ").append(formatLocalDateTime(log.startTimeMs)).append('\n');
        sb.append("- **End:** ").append(formatLocalDateTime(log.endTimeMs)).append('\n');
        sb.append("- **Timezone:** ").append(log.timezoneLabel).append('\n');
        sb.append("- **Duration:** ").append(formatDuration(log.durationSec)).append('\n');
        sb.append("- **Target:** `").append(log.target).append("`\n");
        sb.append("- **Samples:** ").append(log.sampleCount).append("\n\n");

        sb.append("## Summary\n\n");
        sb.append("| Metric | Min | Avg | P95 | Max |\n");
        sb.append("|---|---:|---:|---:|---:|\n");
        sb.append("| Real Delay | ").append(fmtMs(log.minRealMs))
                .append(" | **").append(fmtMs(log.avgRealMs)).append("**")
                .append(" | ").append(fmtMs(log.p95RealMs))
                .append(" | ").append(fmtMs(log.maxRealMs)).append(" |\n");
        sb.append("| TCPing | ").append(fmtMs(log.minTcpMs))
                .append(" | **").append(fmtMs(log.avgTcpMs)).append("**")
                .append(" | ").append(fmtMs(log.p95TcpMs))
                .append(" | ").append(fmtMs(log.maxTcpMs)).append(" |\n\n");

        sb.append("- **Avg Quality Score:** **").append(log.avgScore).append("%**\n");
        sb.append("- **Avg Jitter:** ").append(log.avgJitterMs).append(" ms\n");
        sb.append("- **Recording Probe Loss:** ").append(log.avgLossPct).append("%\n\n");

        if (!log.rows.isEmpty()) {
            sb.append("## Probe Samples\n\n");
            sb.append("| Time | Score | TCPing | Real Delay | Jitter | Loss | Network |\n");
            sb.append("|---|---:|---:|---:|---:|---:|---|\n");
            for (SampleRow r : log.rows) {
                sb.append("| ").append(formatLocalTime(r.ts))
                        .append(" | ").append(r.score).append('%')
                        .append(" | ").append(r.tcpMs > 0 ? (r.tcpMs + " ms") : "FAIL")
                        .append(" | ").append(r.realMs > 0 ? (r.realMs + " ms") : "--")
                        .append(" | ").append(r.jitterMs).append(" ms")
                        .append(" | ").append(r.lossPct).append('%')
                        .append(" | ").append(r.transport)
                        .append(" |\n");
            }
        }
        return sb.toString();
    }

    /** Writes .md directly into Android's Downloads folder. Returns saved filename or throws. */
    public static String exportMarkdownToDownloads(Context ctx, SessionLog log) throws Exception {
        SimpleDateFormat fnFmt = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US);
        fnFmt.setTimeZone(TimeZone.getDefault());
        String slug = log.label.replaceAll("[^a-zA-Z0-9._-]+", "-").replaceAll("^-+|-+$", "");
        if (slug.length() > 28) slug = slug.substring(0, 28);
        String filename = slug.isEmpty()
                ? ("NetPulse-log-" + fnFmt.format(new Date(log.startTimeMs)) + ".md")
                : ("NetPulse-log-" + slug + "-" + fnFmt.format(new Date(log.startTimeMs)) + ".md");
        byte[] bytes = buildMarkdown(log).getBytes(StandardCharsets.UTF_8);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, filename);
            cv.put(MediaStore.Downloads.MIME_TYPE, "text/markdown");
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            ContentResolver cr = ctx.getContentResolver();
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("Could not create file in Downloads");
            try (OutputStream os = cr.openOutputStream(uri)) {
                if (os == null) throw new Exception("Could not open Downloads stream");
                os.write(bytes);
                os.flush();
            }
            return "Downloads/" + filename;
        } else {
            File pubDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            try {
                if (!pubDir.exists()) pubDir.mkdirs();
                File out = new File(pubDir, filename);
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    fos.write(bytes);
                    fos.flush();
                }
                return "Downloads/" + filename;
            } catch (Exception permFallback) {
                File appDir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (appDir == null) appDir = ctx.getFilesDir();
                if (!appDir.exists()) appDir.mkdirs();
                File out = new File(appDir, filename);
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    fos.write(bytes);
                    fos.flush();
                }
                return out.getAbsolutePath();
            }
        }
    }
}
