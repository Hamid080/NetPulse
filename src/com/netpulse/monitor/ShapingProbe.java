package com.netpulse.monitor;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 250ms time-series throughput & burst/plateau shaping detector.
 * Identifies token-bucket shaping (fast burst followed by hard flat ceiling),
 * policed low ceilings, and high-variance radio/congestion instability.
 */
public final class ShapingProbe {

    public static final int DEFAULT_MAX_BYTES = 6 * 1024 * 1024; // 6 MB cap (~4-8 MB budget)
    public static final int DEFAULT_MAX_MS = 10_000;             // 10s max
    public static final int BUCKET_MS = 250;

    public static final String PATTERN_SHAPING = "SHAPING";
    public static final String PATTERN_POLICED = "POLICED";
    public static final String PATTERN_CONGESTION = "CONGESTION";
    public static final String PATTERN_STEADY = "STEADY";
    public static final String PATTERN_FAIL = "FAIL";

    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int READ_TIMEOUT_MS = 5000;

    public static final class Result {
        public final boolean ok;
        public final String sourceLabel;
        public final String pattern;      // SHAPING, POLICED, CONGESTION, STEADY, FAIL
        public final double[] bucketMbps; // 250ms bucket throughput samples
        public final int burstEndIdx;     // inclusive index where burst phase ends
        public final int plateauStartIdx; // inclusive index where plateau phase begins
        public final double burstMbps;
        public final double plateauMbps;
        public final double avgMbps;
        public final double dropRatio;    // plateau / burst
        public final double steadyCv;     // stddev / mean on plateau window
        public final int ttfbMs;
        public final long totalBytes;
        public final long durationMs;
        public final String error;

        public Result(boolean ok, String sourceLabel, String pattern,
                      double[] bucketMbps, int burstEndIdx, int plateauStartIdx,
                      double burstMbps, double plateauMbps, double avgMbps,
                      double dropRatio, double steadyCv, int ttfbMs,
                      long totalBytes, long durationMs, String error) {
            this.ok = ok;
            this.sourceLabel = sourceLabel != null ? sourceLabel : "";
            this.pattern = pattern != null ? pattern : PATTERN_FAIL;
            this.bucketMbps = bucketMbps != null ? bucketMbps : new double[0];
            this.burstEndIdx = burstEndIdx;
            this.plateauStartIdx = plateauStartIdx;
            this.burstMbps = burstMbps;
            this.plateauMbps = plateauMbps;
            this.avgMbps = avgMbps;
            this.dropRatio = dropRatio;
            this.steadyCv = steadyCv;
            this.ttfbMs = ttfbMs;
            this.totalBytes = totalBytes;
            this.durationMs = durationMs;
            this.error = error != null ? error : "";
        }

        public DiagnosticEngine.ModuleResult toModuleResult() {
            String status;
            String headline;
            if (!ok) {
                status = "FAIL";
                headline = "Shaping curve failed" + (error.isEmpty() ? "" : (": " + error));
            } else if (PATTERN_SHAPING.equals(pattern)) {
                status = "WARN";
                headline = String.format(Locale.US,
                        "Token-bucket shaping signature (%.1f → %.1f Mbps, CV %.0f%%)",
                        burstMbps, plateauMbps, steadyCv * 100.0);
            } else if (PATTERN_POLICED.equals(pattern)) {
                status = "WARN";
                headline = String.format(Locale.US,
                        "Flat policed ceiling (~%.1f Mbps, CV %.0f%%)",
                        plateauMbps, steadyCv * 100.0);
            } else if (PATTERN_CONGESTION.equals(pattern)) {
                status = "WARN";
                headline = String.format(Locale.US,
                        "High-variance flow (congestion/radio, avg %.1f Mbps, CV %.0f%%)",
                        avgMbps, steadyCv * 100.0);
            } else {
                status = "OK";
                headline = String.format(Locale.US,
                        "Steady / clean flow (avg %.1f Mbps, plateau %.1f Mbps)",
                        avgMbps, plateauMbps);
            }

            StringBuilder sb = new StringBuilder();
            sb.append("Source          : ").append(sourceLabel).append('\n');
            if (ok) {
                sb.append(String.format(Locale.US, "Pattern         : %s\n", pattern));
                sb.append(String.format(Locale.US, "TTFB            : %d ms\n", ttfbMs));
                sb.append(String.format(Locale.US, "Burst (peak)    : %.2f Mbps\n", burstMbps));
                sb.append(String.format(Locale.US, "Plateau (med)   : %.2f Mbps\n", plateauMbps));
                sb.append(String.format(Locale.US, "Average         : %.2f Mbps\n", avgMbps));
                sb.append(String.format(Locale.US, "Drop Ratio      : %.0f%%\n", dropRatio * 100.0));
                sb.append(String.format(Locale.US, "Steady CV       : %.0f%%\n", steadyCv * 100.0));
                sb.append(String.format(Locale.US, "Transferred     : %.2f MB in %.1fs (%d buckets)\n",
                        totalBytes / (1024.0 * 1024.0), durationMs / 1000.0, bucketMbps.length));
                if (PATTERN_SHAPING.equals(pattern)) {
                    sb.append("\nNote: Fast initial burst followed by a flat cap matches a token-bucket rate limiter (shaping signature — client probes cannot prove ISP intent).");
                } else if (PATTERN_POLICED.equals(pattern)) {
                    sb.append("\nNote: Very flat low ceiling with low variance suggests a hard rate cap somewhere on the path (ISP or VPN server).");
                } else if (PATTERN_CONGESTION.equals(pattern)) {
                    sb.append("\nNote: Large swings between buckets point to congestion or radio instability rather than a fixed rate limiter.");
                }
            } else {
                sb.append("Error           : ").append(error.isEmpty() ? "Download failed" : error).append('\n');
            }
            return new DiagnosticEngine.ModuleResult(
                    "shaping",
                    "Shaping / Plateau Curve (10s)",
                    status,
                    headline,
                    sb.toString().trim(),
                    Math.max(1L, durationMs)
            );
        }
    }

    private ShapingProbe() {}

    public static Result run(AtomicBoolean cancel) {
        return run(DEFAULT_MAX_BYTES, DEFAULT_MAX_MS, cancel);
    }

    public static Result run(int maxBytes, int maxMs, AtomicBoolean cancel) {
        int clampedBytes = Math.max(512 * 1024, Math.min(20 * 1024 * 1024, maxBytes));
        int clampedMs = Math.max(2000, Math.min(20_000, maxMs));
        String[][] sources = new String[][]{
                {"Cloudflare (10 MB)", "https://speed.cloudflare.com/__down?bytes=10485760"},
                {"OVH Proof (10 MB)", "https://proof.ovh.net/files/10Mb.dat"}
        };
        Result lastFail = null;
        for (String[] src : sources) {
            if (isCancelled(cancel)) {
                return new Result(false, src[0], PATTERN_FAIL, new double[0], 0, 0,
                        0, 0, 0, 0, 0, -1, 0, 1, "Cancelled by user");
            }
            Result r = runSingle(src[0], src[1], clampedBytes, clampedMs, cancel);
            if (r.ok && r.totalBytes >= 64 * 1024) {
                return r;
            }
            lastFail = r;
        }
        return lastFail != null ? lastFail : new Result(false, "None", PATTERN_FAIL, new double[0],
                0, 0, 0, 0, 0, 0, 0, -1, 0, 1, "All sources failed");
    }

    private static Result runSingle(String label, String urlStr, int maxBytes, int maxMs, AtomicBoolean cancel) {
        long tWall0 = System.nanoTime();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", DiagnosticEngine.USER_AGENT);
            conn.setRequestProperty("Accept-Encoding", "identity");

            int code = conn.getResponseCode();
            if (code != 200 && code != 206) {
                long ms = elapsedMs(tWall0);
                return new Result(false, label, PATTERN_FAIL, new double[0], 0, 0,
                        0, 0, 0, 0, 0, -1, 0, ms, "HTTP " + code);
            }

            int maxBuckets = Math.max(4, (maxMs / BUCKET_MS) + 2);
            long[] bucketBytes = new long[maxBuckets];
            long[] bucketDurNs = new long[maxBuckets];
            long totalBytes = 0;
            long firstByteNs = 0;
            int ttfbMs = -1;
            int curBucket = 0;
            long bucketStartNs = 0;
            long lastByteNs = 0;
            long maxNs = maxMs * 1_000_000L;
            long bucketNs = BUCKET_MS * 1_000_000L;

            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    long now = System.nanoTime();
                    if (firstByteNs == 0) {
                        firstByteNs = now;
                        bucketStartNs = now;
                        ttfbMs = (int) Math.max(1, (firstByteNs - tWall0) / 1_000_000L);
                    }
                    lastByteNs = now;
                    totalBytes += n;

                    long elapsedFromFirst = now - firstByteNs;
                    int targetBucket = (int) (elapsedFromFirst / bucketNs);
                    if (targetBucket >= maxBuckets) {
                        break;
                    }
                    while (curBucket < targetBucket) {
                        bucketDurNs[curBucket] = bucketNs;
                        curBucket++;
                        bucketStartNs = firstByteNs + curBucket * bucketNs;
                    }
                    bucketBytes[curBucket] += n;

                    if (totalBytes >= maxBytes || elapsedFromFirst >= maxNs || isCancelled(cancel)) {
                        break;
                    }
                }
            }

            if (isCancelled(cancel)) {
                return new Result(false, label, PATTERN_FAIL, new double[0], 0, 0,
                        0, 0, 0, 0, 0, ttfbMs, totalBytes, elapsedMs(tWall0), "Cancelled by user");
            }
            if (totalBytes <= 0 || firstByteNs == 0) {
                return new Result(false, label, PATTERN_FAIL, new double[0], 0, 0,
                        0, 0, 0, 0, 0, ttfbMs, 0, elapsedMs(tWall0), "Empty stream");
            }

            long endNs = Math.max(lastByteNs, firstByteNs + 50_000_000L);
            long lastBucketDur = Math.max(50_000_000L, endNs - bucketStartNs);
            bucketDurNs[curBucket] = Math.min(bucketNs * 2L, lastBucketDur);
            int activeCount = Math.min(maxBuckets, curBucket + 1);

            double[] rates = new double[activeCount];
            for (int i = 0; i < activeCount; i++) {
                double sec = bucketDurNs[i] > 0 ? (bucketDurNs[i] / 1_000_000_000.0) : (BUCKET_MS / 1000.0);
                rates[i] = (bucketBytes[i] * 8.0) / (sec * 1_000_000.0);
            }

            double activeSec = Math.max(0.05, (endNs - firstByteNs) / 1_000_000_000.0);
            double avgMbps = (totalBytes * 8.0) / (activeSec * 1_000_000.0);

            // Burst: peak 2-bucket (0.5s) to 6-bucket (1.5s) rolling average in first 60% of trace
            int burstEndSearch = Math.max(1, Math.min(activeCount, Math.max(6, (int) Math.ceil(activeCount * 0.6))));
            double burstMbps = rates[0];
            int burstEndIdx = 0;
            int winMin = Math.min(2, burstEndSearch);
            int winMax = Math.min(6, burstEndSearch);
            for (int w = winMin; w <= winMax; w++) {
                for (int i = 0; i + w <= burstEndSearch; i++) {
                    double sum = 0;
                    for (int k = 0; k < w; k++) sum += rates[i + k];
                    double avg = sum / w;
                    if (avg > burstMbps) {
                        burstMbps = avg;
                        burstEndIdx = i + w - 1;
                    }
                }
            }
            if (burstMbps <= 0) burstMbps = avgMbps;

            // Plateau: final 50% of active buckets (preferring t >= 4s when trace is long enough)
            int halfIdx = activeCount / 2;
            int fourSecIdx = (4000 / BUCKET_MS); // index 16
            int plateauStartIdx;
            if (activeCount >= fourSecIdx + 4) {
                plateauStartIdx = Math.max(halfIdx, fourSecIdx);
            } else {
                plateauStartIdx = Math.max(0, Math.min(activeCount - 1, halfIdx));
            }
            List<Double> plateauSamples = new ArrayList<>();
            double pSum = 0;
            for (int i = plateauStartIdx; i < activeCount; i++) {
                plateauSamples.add(rates[i]);
                pSum += rates[i];
            }
            double plateauMbps = median(plateauSamples);
            double pMean = plateauSamples.isEmpty() ? plateauMbps : (pSum / plateauSamples.size());
            double varSum = 0;
            for (double v : plateauSamples) {
                double d = v - pMean;
                varSum += d * d;
            }
            double pStd = plateauSamples.size() > 1 ? Math.sqrt(varSum / plateauSamples.size()) : 0.0;
            double steadyCv = pMean > 0.01 ? (pStd / pMean) : 0.0;
            double dropRatio = burstMbps > 0.01 ? Math.min(1.5, plateauMbps / burstMbps) : 1.0;

            String pattern;
            if (activeCount < 4) {
                pattern = PATTERN_STEADY;
            } else if (dropRatio < 0.55 && steadyCv < 0.22 && plateauMbps > 0.05) {
                pattern = PATTERN_SHAPING;
            } else if (steadyCv < 0.15 && plateauMbps > 0.05 && plateauMbps < 2.5) {
                pattern = PATTERN_POLICED;
            } else if (steadyCv >= 0.35) {
                pattern = PATTERN_CONGESTION;
            } else {
                pattern = PATTERN_STEADY;
            }

            long durMs = Math.max(1L, (endNs - firstByteNs) / 1_000_000L);
            return new Result(true, label, pattern, rates, burstEndIdx, plateauStartIdx,
                    burstMbps, plateauMbps, avgMbps, dropRatio, steadyCv,
                    ttfbMs, totalBytes, durMs, "");
        } catch (Exception e) {
            return new Result(false, label, PATTERN_FAIL, new double[0], 0, 0,
                    0, 0, 0, 0, 0, -1, 0, elapsedMs(tWall0), shortErr(e));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static double median(List<Double> vals) {
        if (vals.isEmpty()) return 0.0;
        List<Double> copy = new ArrayList<>(vals);
        Collections.sort(copy);
        int n = copy.size();
        if (n % 2 == 1) return copy.get(n / 2);
        return (copy.get(n / 2 - 1) + copy.get(n / 2)) * 0.5;
    }

    private static boolean isCancelled(AtomicBoolean cancel) {
        return cancel != null && cancel.get();
    }

    private static long elapsedMs(long t0) {
        return Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
    }

    private static String shortErr(Exception e) {
        String m = e.getMessage();
        if (m == null || m.trim().isEmpty()) return e.getClass().getSimpleName();
        m = m.trim();
        return m.length() > 42 ? m.substring(0, 42) + "…" : m;
    }
}
