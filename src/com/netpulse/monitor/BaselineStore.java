package com.netpulse.monitor;

import android.content.Context;
import android.telephony.TelephonyManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 100% local-only bucketed network baseline store (baselines.json).
 * Tracks rolling ring buffers (last 30 samples per bucket) for latency & throughput,
 * computes median & IQR to resist outliers, and checks passive real-delay deviations
 * with ZERO extra background data usage.
 */
public final class BaselineStore {

    private static final String FILE_NAME = "baselines.json";
    private static final int MAX_SAMPLES = 30;
    private static final int MIN_PASSIVE_SAMPLES = 10;
    private static final int SAVE_EVERY_N_WRITES = 8;

    public static final String STATUS_NONE = "NONE";
    public static final String STATUS_NORMAL = "NORMAL";
    public static final String STATUS_SHARP_DROP = "SHARP_DROP";
    public static final String STATUS_PERSISTENT_OFFPEAK_CHOKE = "PERSISTENT_OFFPEAK_CHOKE";
    public static final double SHARP_DROP_RATIO = 0.45; // >=55% drop from baseline
    public static final double MIN_FAST_BASELINE_MBPS = 3.0;
    public static final double OFFPEAK_LOW_CAP_MBPS = 3.5;

    private static JSONObject cache = null;
    private static int dirtyCount = 0;
    private static int consecutiveSlowCount = 0;
    private static String lastPassiveBucket = "";
    private static String lastPassiveDelta = "";

    public static final class Comparison {
        public final String status; // NONE, NORMAL, SHARP_DROP, PERSISTENT_OFFPEAK_CHOKE
        public final String currentBucketKey;
        public final String timeBucket; // Night, Morning, Day, Evening
        public final boolean isOffPeakNow;
        public final boolean vpnOn;
        public final double currentMbps;
        public final String metricLabel; // e.g. "1-stream" or "4-stream"
        public final double sameHourMedianMbps;
        public final int sameHourSamples;
        public final double sameHourRatio; // current / sameHour (-1 if N/A)
        public final double nightMedianMbps;
        public final int nightSamples;
        public final double nightRatio; // current / night (-1 if N/A)
        public final double nightBurstMbps;
        public final double nightPlateauMbps;
        public final boolean sharpDropVsSameHour;
        public final boolean sharpDropVsNight;
        public final boolean persistentOffPeakChoke;
        public final String summary;

        public Comparison(String status, String currentBucketKey, String timeBucket,
                          boolean isOffPeakNow, boolean vpnOn, double currentMbps, String metricLabel,
                          double sameHourMedianMbps, int sameHourSamples, double sameHourRatio,
                          double nightMedianMbps, int nightSamples, double nightRatio,
                          double nightBurstMbps, double nightPlateauMbps,
                          boolean sharpDropVsSameHour, boolean sharpDropVsNight,
                          boolean persistentOffPeakChoke, String summary) {
            this.status = status;
            this.currentBucketKey = currentBucketKey != null ? currentBucketKey : "";
            this.timeBucket = timeBucket != null ? timeBucket : "";
            this.isOffPeakNow = isOffPeakNow;
            this.vpnOn = vpnOn;
            this.currentMbps = currentMbps;
            this.metricLabel = metricLabel != null ? metricLabel : "DL";
            this.sameHourMedianMbps = sameHourMedianMbps;
            this.sameHourSamples = sameHourSamples;
            this.sameHourRatio = sameHourRatio;
            this.nightMedianMbps = nightMedianMbps;
            this.nightSamples = nightSamples;
            this.nightRatio = nightRatio;
            this.nightBurstMbps = nightBurstMbps;
            this.nightPlateauMbps = nightPlateauMbps;
            this.sharpDropVsSameHour = sharpDropVsSameHour;
            this.sharpDropVsNight = sharpDropVsNight;
            this.persistentOffPeakChoke = persistentOffPeakChoke;
            this.summary = summary != null ? summary : "";
        }

        public boolean isAlert() {
            return STATUS_SHARP_DROP.equals(status) || STATUS_PERSISTENT_OFFPEAK_CHOKE.equals(status);
        }
    }

    public static final class BucketSummary {
        public final String key;
        public final int sampleCount;
        public final double medianTcpMs;
        public final double medianRealMs;
        public final double iqrRealMs;
        public final double medianJitterMs;
        public final double medianLossPct;
        public final double medianSingleMbps;
        public final double medianMultiMbps;
        public final double medianPlateauMbps;
        public final double medianBurstMbps;
        public final double medianIntlSingleMbps;
        public final double medianDomesticMbps;
        public final int singleSampleCount;
        public final int multiSampleCount;

        public BucketSummary(String key, int sampleCount, double medianTcpMs, double medianRealMs,
                             double iqrRealMs, double medianJitterMs, double medianLossPct,
                             double medianSingleMbps, double medianMultiMbps,
                             double medianPlateauMbps, double medianBurstMbps) {
            this(key, sampleCount, medianTcpMs, medianRealMs, iqrRealMs, medianJitterMs, medianLossPct,
                    medianSingleMbps, medianMultiMbps, medianPlateauMbps, medianBurstMbps,
                    -1, -1, 0, 0);
        }

        public BucketSummary(String key, int sampleCount, double medianTcpMs, double medianRealMs,
                             double iqrRealMs, double medianJitterMs, double medianLossPct,
                             double medianSingleMbps, double medianMultiMbps,
                             double medianPlateauMbps, double medianBurstMbps,
                             double medianIntlSingleMbps, double medianDomesticMbps,
                             int singleSampleCount, int multiSampleCount) {
            this.key = key;
            this.sampleCount = sampleCount;
            this.medianTcpMs = medianTcpMs;
            this.medianRealMs = medianRealMs;
            this.iqrRealMs = iqrRealMs;
            this.medianJitterMs = medianJitterMs;
            this.medianLossPct = medianLossPct;
            this.medianSingleMbps = medianSingleMbps;
            this.medianMultiMbps = medianMultiMbps;
            this.medianPlateauMbps = medianPlateauMbps;
            this.medianBurstMbps = medianBurstMbps;
            this.medianIntlSingleMbps = medianIntlSingleMbps;
            this.medianDomesticMbps = medianDomesticMbps;
            this.singleSampleCount = singleSampleCount;
            this.multiSampleCount = multiSampleCount;
        }
    }

    private BaselineStore() {}

    public static String detectDetailedTransport(Context ctx, String transportLabel) {
        String tr = transportLabel != null ? transportLabel : NetworkProber.detectTransport(ctx);
        boolean vpn = tr.contains("VPN");
        String base = tr.replace("VPN + ", "").trim();
        if ("Mobile".equals(base)) {
            base = detectMobileGeneration(ctx);
        }
        return base + "|" + (vpn ? "VPN" : "DIRECT");
    }

    private static String detectMobileGeneration(Context ctx) {
        try {
            TelephonyManager tm = (TelephonyManager) ctx.getApplicationContext().getSystemService(Context.TELEPHONY_SERVICE);
            if (tm != null) {
                int type = tm.getDataNetworkType();
                if (type == 20 /* TelephonyManager.NETWORK_TYPE_NR */) return "5G";
                if (type == TelephonyManager.NETWORK_TYPE_LTE) return "4G";
            }
        } catch (Throwable ignored) {
            // Permission or vendor restriction: gracefully fall back to "Mobile"
        }
        return "Mobile";
    }

    public static String getCurrentTimeBucket() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (hour < 6) return "Night";
        if (hour < 12) return "Morning";
        if (hour < 18) return "Day";
        return "Evening";
    }

    public static String buildBucketKey(Context ctx, String transportLabel) {
        return detectDetailedTransport(ctx, transportLabel) + "|" + getCurrentTimeBucket();
    }

    /** Records a lightweight passive probe sample (zero extra network traffic). */
    public static synchronized void recordProbeSample(Context ctx, ProbeResult r) {
        if (ctx == null || r == null) return;
        if ("No Network".equals(r.transportLabel) || "OFFLINE".equals(r.qualityGrade)) return;
        String key = buildBucketKey(ctx, r.transportLabel);
        JSONObject root = ensureLoaded(ctx);
        JSONObject bucket = getOrCreateBucket(root, key);
        if (r.tcpSuccess && r.tcpMs > 0) appendCapped(bucket, "tcp", r.tcpMs);
        if (r.realAttempted && r.realSuccess && r.realDelayMs > 0) appendCapped(bucket, "rd", r.realDelayMs);
        if (r.jitterMs >= 0) appendCapped(bucket, "jit", r.jitterMs);
        appendCapped(bucket, "loss", r.lossPercent);
        dirtyCount++;
        if (dirtyCount >= SAVE_EVERY_N_WRITES) {
            flushLocked(ctx);
        }
    }

    public static synchronized void recordThroughput(Context ctx, String transportLabel,
                                                     double singleMbps, double multiMbps,
                                                     double burstMbps, double plateauMbps) {
        if (ctx == null) return;
        String key = buildBucketKey(ctx, transportLabel);
        JSONObject root = ensureLoaded(ctx);
        JSONObject bucket = getOrCreateBucket(root, key);
        if (singleMbps > 0) appendCapped(bucket, "sMbps", round2(singleMbps));
        if (multiMbps > 0) appendCapped(bucket, "mMbps", round2(multiMbps));
        if (burstMbps > 0) appendCapped(bucket, "bMbps", round2(burstMbps));
        if (plateauMbps > 0) appendCapped(bucket, "pMbps", round2(plateauMbps));
        flushLocked(ctx);
    }

    /** Records Domestic IR DL and single-stream intl best DL separately so 1v4 buckets stay apples-to-apples. */
    public static synchronized void recordDomesticIntl(Context ctx, String transportLabel,
                                                       double domesticMbps, double intlSingleBestMbps) {
        if (ctx == null) return;
        String key = buildBucketKey(ctx, transportLabel);
        JSONObject root = ensureLoaded(ctx);
        JSONObject bucket = getOrCreateBucket(root, key);
        boolean vpn = transportLabel != null && transportLabel.contains("VPN");
        if (!vpn && domesticMbps > 0) appendCapped(bucket, "dMbps", round2(domesticMbps));
        if (intlSingleBestMbps > 0) appendCapped(bucket, "iMbps", round2(intlSingleBestMbps));
        flushLocked(ctx);
    }

    public static String getNightBucketKey(String bucketKey) {
        if (bucketKey == null || bucketKey.isEmpty()) return "Unknown|DIRECT|Night";
        int lastBar = bucketKey.lastIndexOf('|');
        if (lastBar < 0) return bucketKey + "|Night";
        return bucketKey.substring(0, lastBar) + "|Night";
    }

    public static String extractTimeBucket(String bucketKey) {
        if (bucketKey == null || bucketKey.isEmpty()) return "";
        int lastBar = bucketKey.lastIndexOf('|');
        return lastBar >= 0 ? bucketKey.substring(lastBar + 1) : bucketKey;
    }

    /**
     * Compares current international throughput against the user's own same-hour AND off-peak (Night 00–06)
     * baselines, keeping single-stream vs multi-stream comparisons strictly apples-to-apples.
     */
    public static synchronized Comparison evaluateComparison(Context ctx, String transportLabel,
                                                           double currentSingleMbps, double currentMultiMbps,
                                                           double domesticMbps) {
        return evaluateComparison(ctx, transportLabel, currentSingleMbps, currentMultiMbps, -1, domesticMbps);
    }

    /**
     * Strictly apples-to-apples overload separating speed/shaping 1-stream ({@code sMbps}),
     * 4-stream ({@code mMbps}), and dom_intl best-of-3 single-stream ({@code iMbps}) baselines.
     */
    public static synchronized Comparison evaluateComparison(Context ctx, String transportLabel,
                                                           double currentSingleMbps, double currentMultiMbps,
                                                           double currentDomIntlMbps, double domesticMbps) {
        if (ctx == null) {
            return compareThroughput("", "Day", false, -1, "DL", -1, 0, -1, 0, -1, -1, -1);
        }
        String key = buildBucketKey(ctx, transportLabel);
        String timeBucket = extractTimeBucket(key);
        boolean vpnOn = transportLabel != null && transportLabel.contains("VPN");
        JSONObject root = ensureLoaded(ctx);
        JSONObject sameBucket = root.optJSONObject(key);
        JSONObject nightBucket = root.optJSONObject(getNightBucketKey(key));
        double nightBurst = nightBucket != null ? medianAndIqr(readList(nightBucket, "bMbps"))[0] : -1;
        double nightPlateau = nightBucket != null ? medianAndIqr(readList(nightBucket, "pMbps"))[0] : -1;

        List<Comparison> candidates = new ArrayList<>();
        if (currentMultiMbps > 0) {
            candidates.add(evalMetricPair(key, timeBucket, vpnOn, currentMultiMbps, "4-stream",
                    sameBucket, nightBucket, "mMbps", nightBurst, nightPlateau, domesticMbps));
        }
        if (currentSingleMbps > 0) {
            candidates.add(evalMetricPair(key, timeBucket, vpnOn, currentSingleMbps, "1-stream",
                    sameBucket, nightBucket, "sMbps", nightBurst, nightPlateau, domesticMbps));
        }
        if (currentDomIntlMbps > 0) {
            candidates.add(evalMetricPair(key, timeBucket, vpnOn, currentDomIntlMbps, "IR/Intl",
                    sameBucket, nightBucket, "iMbps", nightBurst, nightPlateau, domesticMbps));
        }
        if (candidates.isEmpty()) {
            return compareThroughput(key, timeBucket, vpnOn, -1, "DL", -1, 0, -1, 0,
                    nightBurst, nightPlateau, domesticMbps);
        }

        Comparison best = candidates.get(0);
        for (int i = 1; i < candidates.size(); i++) {
            Comparison c = candidates.get(i);
            if (comparisonRank(c) > comparisonRank(best)) {
                best = c;
            }
        }
        return best;
    }

    private static Comparison evalMetricPair(String key, String timeBucket, boolean vpnOn,
                                             double curMbps, String metricLabel,
                                             JSONObject sameBucket, JSONObject nightBucket,
                                             String metricField, double nightBurst, double nightPlateau,
                                             double domesticMbps) {
        List<Double> sameList = sameBucket != null ? readList(sameBucket, metricField) : Collections.emptyList();
        List<Double> nightList = nightBucket != null ? readList(nightBucket, metricField) : Collections.emptyList();
        double sameMed = medianAndIqr(sameList)[0];
        double nightMed = medianAndIqr(nightList)[0];
        return compareThroughput(
                key, timeBucket, vpnOn, curMbps, metricLabel,
                sameMed, sameList.size(),
                nightMed, nightList.size(),
                nightBurst, nightPlateau,
                domesticMbps
        );
    }

    private static int comparisonRank(Comparison c) {
        if (c == null) return -1;
        if (STATUS_PERSISTENT_OFFPEAK_CHOKE.equals(c.status)) return 400;
        if (STATUS_SHARP_DROP.equals(c.status)) return 300 + (c.sharpDropVsNight ? 20 : 0);
        if (STATUS_NORMAL.equals(c.status)) return 200 + (c.nightSamples >= 2 ? 20 : 0) + (c.sameHourSamples >= 2 ? 5 : 0);
        return 100;
    }

    /**
     * Pure baseline comparison helper (unit-testable with zero Android dependencies).
     */
    public static Comparison compareThroughput(String currentBucketKey, String timeBucket, boolean vpnOn,
                                               double currentMbps, String metricLabel,
                                               double sameHourMedianMbps, int sameHourSamples,
                                               double nightMedianMbps, int nightSamples,
                                               double nightBurstMbps, double nightPlateauMbps,
                                               double domesticMbps) {
        boolean isOffPeakNow = "Night".equals(timeBucket);
        double sameRatio = (currentMbps > 0 && sameHourSamples >= 2 && sameHourMedianMbps > 0)
                ? (currentMbps / sameHourMedianMbps) : -1;
        double nightRatio = (currentMbps > 0 && nightSamples >= 2 && nightMedianMbps > 0)
                ? (currentMbps / nightMedianMbps) : -1;

        boolean hasAnyBaseline = (sameHourSamples >= 2 && sameHourMedianMbps > 0)
                || (nightSamples >= 2 && nightMedianMbps > 0);

        if (currentMbps <= 0) {
            return new Comparison(STATUS_NONE, currentBucketKey, timeBucket, isOffPeakNow, vpnOn,
                    currentMbps, metricLabel, sameHourMedianMbps, sameHourSamples, sameRatio,
                    nightMedianMbps, nightSamples, nightRatio, nightBurstMbps, nightPlateauMbps,
                    false, false, false, "");
        }

        boolean sharpDropSame = !isOffPeakNow
                && sameHourSamples >= 2
                && sameHourMedianMbps >= MIN_FAST_BASELINE_MBPS
                && sameRatio > 0 && sameRatio <= SHARP_DROP_RATIO;

        boolean sharpDropNight = nightSamples >= 2
                && nightMedianMbps >= MIN_FAST_BASELINE_MBPS
                && nightRatio > 0 && nightRatio <= SHARP_DROP_RATIO;

        boolean nightBurstCollapsed = nightBurstMbps > 0 && nightPlateauMbps > 0
                && (nightPlateauMbps / nightBurstMbps) < 0.60;
        boolean domGapVsNight = !vpnOn && domesticMbps >= 4.0
                && nightMedianMbps > 0 && (domesticMbps / nightMedianMbps) >= 3.0;
        boolean domGapNowOffPeak = !vpnOn && isOffPeakNow && domesticMbps >= 4.0
                && currentMbps <= OFFPEAK_LOW_CAP_MBPS && (domesticMbps / currentMbps) >= 3.0;

        boolean currentStillLow = currentMbps <= (OFFPEAK_LOW_CAP_MBPS * 1.5)
                || (!vpnOn && domesticMbps >= 4.0 && (currentMbps / domesticMbps) < 0.45);
        boolean persistentOffPeak = !vpnOn && (
                (currentStillLow && nightSamples >= 3 && nightMedianMbps > 0 && nightMedianMbps <= OFFPEAK_LOW_CAP_MBPS
                        && (nightBurstCollapsed || domGapVsNight))
                        || domGapNowOffPeak
        );

        String status;
        String summary;
        if (persistentOffPeak) {
            status = STATUS_PERSISTENT_OFFPEAK_CHOKE;
            if (isOffPeakNow) {
                summary = String.format(Locale.US,
                        "Off-peak Night (00–06) intl still low (%.1f Mbps%s) — persistent choke beyond peak hours",
                        currentMbps,
                        (!vpnOn && domesticMbps >= 4.0) ? String.format(Locale.US, " vs IR %.1fM", domesticMbps) : "");
            } else {
                summary = String.format(Locale.US,
                        "Even off-peak Night (00–06) baseline is low (med %.1f Mbps, %dn) — persistent choke",
                        nightMedianMbps, nightSamples);
            }
        } else if (sharpDropSame || sharpDropNight) {
            status = STATUS_SHARP_DROP;
            List<String> parts = new ArrayList<>();
            if (sharpDropSame) {
                parts.add(String.format(Locale.US, "%s %.0f%% below %s baseline (%.1f vs %.1fM)",
                        metricLabel, (1.0 - sameRatio) * 100.0, timeBucket, currentMbps, sameHourMedianMbps));
            }
            if (sharpDropNight) {
                parts.add(String.format(Locale.US, "%.0f%% below off-peak Night (%.1f vs %.1fM)",
                        (1.0 - nightRatio) * 100.0, currentMbps, nightMedianMbps));
            }
            StringBuilder sb = new StringBuilder();
            for (String p : parts) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(p);
            }
            if (vpnOn) sb.append(" (VPN active — check server)");
            summary = sb.toString();
        } else if (hasAnyBaseline) {
            status = STATUS_NORMAL;
            if (nightRatio > 0 && !isOffPeakNow) {
                summary = String.format(Locale.US, "%s %.1fM is %.0f%% of off-peak Night baseline (%.1fM)",
                        metricLabel, currentMbps, Math.min(200.0, nightRatio * 100.0), nightMedianMbps);
            } else if (sameRatio > 0) {
                summary = String.format(Locale.US, "%s %.1fM matches %s baseline (%.1fM)",
                        metricLabel, currentMbps, timeBucket, sameHourMedianMbps);
            } else {
                summary = String.format(Locale.US, "%s %.1fM within off-peak baseline (%.1fM)",
                        metricLabel, currentMbps, nightMedianMbps);
            }
        } else {
            status = STATUS_NONE;
            summary = "";
        }

        return new Comparison(status, currentBucketKey, timeBucket, isOffPeakNow, vpnOn,
                currentMbps, metricLabel, sameHourMedianMbps, sameHourSamples, sameRatio,
                nightMedianMbps, nightSamples, nightRatio, nightBurstMbps, nightPlateauMbps,
                sharpDropSame, sharpDropNight, persistentOffPeak, summary);
    }

    /** Returns a subtle passive delta string if real delay is >2.0× baseline for 3 consecutive probes. */
    public static synchronized String checkPassiveDelta(Context ctx, ProbeResult r) {
        if (ctx == null || r == null || !r.realAttempted || !r.realSuccess || r.realDelayMs <= 0) {
            return "";
        }
        String key = buildBucketKey(ctx, r.transportLabel);
        if (!key.equals(lastPassiveBucket)) {
            lastPassiveBucket = key;
            consecutiveSlowCount = 0;
            lastPassiveDelta = "";
        }
        JSONObject root = ensureLoaded(ctx);
        JSONObject bucket = root.optJSONObject(key);
        if (bucket == null) return "";
        List<Double> rdVals = readList(bucket, "rd");
        if (rdVals.size() < MIN_PASSIVE_SAMPLES) return "";

        double[] stats = medianAndIqr(rdVals);
        double med = stats[0];
        if (med <= 1.0) return "";
        double ratio = r.realDelayMs / med;
        if (ratio > 2.0) {
            consecutiveSlowCount++;
            if (consecutiveSlowCount >= 3) {
                String niceKey = key.replace("|", "+");
                lastPassiveDelta = String.format(Locale.US, "RD %.1f× slower than usual %s (med %.0fms)", ratio, niceKey, med);
                return lastPassiveDelta;
            }
        } else {
            consecutiveSlowCount = 0;
            lastPassiveDelta = "";
        }
        return lastPassiveDelta;
    }

    public static synchronized double getBaselineThroughputMbps(Context ctx, String transportLabel) {
        JSONObject root = ensureLoaded(ctx);
        String key = buildBucketKey(ctx, transportLabel);
        JSONObject bucket = root.optJSONObject(key);
        if (bucket == null) return -1;
        List<Double> m = readList(bucket, "mMbps");
        if (m.size() >= 2) return medianAndIqr(m)[0];
        List<Double> s = readList(bucket, "sMbps");
        if (s.size() >= 2) return medianAndIqr(s)[0];
        return -1;
    }

    public static synchronized List<BucketSummary> getAllSummaries(Context ctx) {
        JSONObject root = ensureLoaded(ctx);
        Map<String, BucketSummary> map = new LinkedHashMap<>();
        Iterator<String> keys = root.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            JSONObject b = root.optJSONObject(k);
            if (b == null) continue;
            List<Double> tcp = readList(b, "tcp");
            List<Double> rd = readList(b, "rd");
            List<Double> jit = readList(b, "jit");
            List<Double> loss = readList(b, "loss");
            List<Double> s = readList(b, "sMbps");
            List<Double> m = readList(b, "mMbps");
            List<Double> p = readList(b, "pMbps");
            List<Double> br = readList(b, "bMbps");
            List<Double> i = readList(b, "iMbps");
            List<Double> d = readList(b, "dMbps");
            double[] rdSt = medianAndIqr(rd);
            int count = Math.max(Math.max(rd.size(), tcp.size()), Math.max(s.size(), Math.max(m.size(), Math.max(i.size(), d.size()))));
            map.put(k, new BucketSummary(
                    k, count,
                    medianAndIqr(tcp)[0],
                    rdSt[0], rdSt[1],
                    medianAndIqr(jit)[0],
                    medianAndIqr(loss)[0],
                    medianAndIqr(s)[0],
                    medianAndIqr(m)[0],
                    medianAndIqr(p)[0],
                    medianAndIqr(br)[0],
                    medianAndIqr(i)[0],
                    medianAndIqr(d)[0],
                    s.size(),
                    m.size()
            ));
        }
        List<BucketSummary> list = new ArrayList<>(map.values());
        Collections.sort(list, (a, b) -> a.key.compareTo(b.key));
        return list;
    }

    public static synchronized void deleteBucket(Context ctx, String key) {
        JSONObject root = ensureLoaded(ctx);
        root.remove(key);
        flushLocked(ctx);
    }

    public static synchronized void clearAll(Context ctx) {
        cache = new JSONObject();
        dirtyCount = 0;
        consecutiveSlowCount = 0;
        lastPassiveDelta = "";
        flushLocked(ctx);
    }

    public static synchronized void flushIfDirty(Context ctx) {
        if (dirtyCount > 0 && ctx != null) {
            flushLocked(ctx);
        }
    }

    private static JSONObject ensureLoaded(Context ctx) {
        if (cache != null) return cache;
        try {
            File f = new File(ctx.getApplicationContext().getFilesDir(), FILE_NAME);
            if (!f.exists()) {
                cache = new JSONObject();
                return cache;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (FileInputStream fis = new FileInputStream(f)) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            }
            cache = new JSONObject(bos.toString("UTF-8"));
        } catch (Throwable ignored) {
            cache = new JSONObject();
        }
        return cache;
    }

    private static void flushLocked(Context ctx) {
        dirtyCount = 0;
        try {
            File dir = ctx.getApplicationContext().getFilesDir();
            File f = new File(dir, FILE_NAME);
            File tmp = new File(dir, FILE_NAME + ".tmp");
            byte[] data = ensureLoaded(ctx).toString().getBytes(StandardCharsets.UTF_8);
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

    private static JSONObject getOrCreateBucket(JSONObject root, String key) {
        JSONObject b = root.optJSONObject(key);
        if (b == null) {
            b = new JSONObject();
            try { root.put(key, b); } catch (Throwable ignored) {}
        }
        return b;
    }

    private static void appendCapped(JSONObject bucket, String field, double val) {
        try {
            JSONArray arr = bucket.optJSONArray(field);
            if (arr == null) arr = new JSONArray();
            arr.put(val);
            while (arr.length() > MAX_SAMPLES) {
                arr.remove(0);
            }
            bucket.put(field, arr);
        } catch (Throwable ignored) {}
    }

    private static List<Double> readList(JSONObject bucket, String field) {
        List<Double> out = new ArrayList<>();
        JSONArray arr = bucket.optJSONArray(field);
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            double v = arr.optDouble(i, Double.NaN);
            if (!Double.isNaN(v)) out.add(v);
        }
        return out;
    }

    private static double[] medianAndIqr(List<Double> vals) {
        if (vals.isEmpty()) return new double[]{-1, 0};
        List<Double> c = new ArrayList<>(vals);
        Collections.sort(c);
        double med = percentile(c, 50);
        double p25 = percentile(c, 25);
        double p75 = percentile(c, 75);
        return new double[]{med, Math.max(0, p75 - p25)};
    }

    private static double percentile(List<Double> sorted, double pct) {
        int n = sorted.size();
        if (n == 0) return -1;
        if (n == 1) return sorted.get(0);
        double pos = (pct / 100.0) * (n - 1);
        int lo = (int) Math.floor(pos);
        int hi = Math.min(n - 1, lo + 1);
        double frac = pos - lo;
        return sorted.get(lo) * (1.0 - frac) + sorted.get(hi) * frac;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
