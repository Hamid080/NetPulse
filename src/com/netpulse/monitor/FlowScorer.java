package com.netpulse.monitor;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Computes and persists the weighted 1-99 Flow Score % (separate from pure latency Link Health %).
 * Supports two transparent layers:
 *   1. SNAPSHOT layer — persisted diagnostic baseline (throughput, shaping, 1v4 ratio, stalls/DPI/MTU/queue, IR/Intl gap).
 *   2. LIVE layer — real-time probe adjustment when live probes detect outages (0%), severe loss, or heavy latency spikes.
 * Combined mode is labeled HYBRID (both layers), LIVE (live probes only), or SNAPSHOT (saved diagnostics only).
 */
public final class FlowScorer {

    private static final String PREF_NAME = "netpulse_flow_score";
    private static final String KEY_JSON = "latest_flow_json";
    public static final long STALE_AFTER_MS = 2L * 60L * 60L * 1000L; // 2 hours

    public static final String MODE_NONE = "NONE";
    public static final String MODE_LIVE = "LIVE";
    public static final String MODE_HYBRID = "HYBRID";
    public static final String MODE_SNAPSHOT = "SNAPSHOT";

    public static final class FlowSnapshot {
        public final int score;          // -1 = untested, 0 = total intl failure, 1..99 = measured
        public final String label;       // UNTESTED, CLEAN, OK, LIMITED, THROTTLED, BLOCKED
        public final String contextKey;  // transport|VPN/DIRECT
        public final long timestampMs;
        public final boolean stale;
        public final String summary;

        // Raw signals used (-1 when absent)
        public final double singleMbps;
        public final double multiMbps;
        public final double domesticMbps;
        public final double burstMbps;
        public final double plateauMbps;
        public final double dropRatio;
        public final double steadyCv;
        public final int stallCount;
        public final int dpiResets;
        public final boolean mtuSuspected;
        public final boolean vpnOn;
        public final int bloatDeltaMs;   // -1 = not tested
        public final String bloatSide;   // NONE, LOCAL_QUEUE, INTL_QUEUE, VPN_TUNNEL_QUEUE, ""
        public final double baselineMbps; // stored for deterministic sub-score breakdown after restart
        public final String transportBase;
        public final boolean healthTested;
        public final boolean mtuTested;

        public FlowSnapshot(int score, String label, String contextKey, long timestampMs, boolean stale,
                            String summary, double singleMbps, double multiMbps, double domesticMbps,
                            double burstMbps, double plateauMbps, double dropRatio, double steadyCv,
                            int stallCount, int dpiResets, boolean mtuSuspected, boolean vpnOn) {
            this(score, label, contextKey, timestampMs, stale, summary, singleMbps, multiMbps, domesticMbps,
                    burstMbps, plateauMbps, dropRatio, steadyCv, stallCount, dpiResets, mtuSuspected, vpnOn,
                    -1, "", -1, "Mobile", false, false);
        }

        public FlowSnapshot(int score, String label, String contextKey, long timestampMs, boolean stale,
                            String summary, double singleMbps, double multiMbps, double domesticMbps,
                            double burstMbps, double plateauMbps, double dropRatio, double steadyCv,
                            int stallCount, int dpiResets, boolean mtuSuspected, boolean vpnOn,
                            int bloatDeltaMs, String bloatSide) {
            this(score, label, contextKey, timestampMs, stale, summary, singleMbps, multiMbps, domesticMbps,
                    burstMbps, plateauMbps, dropRatio, steadyCv, stallCount, dpiResets, mtuSuspected, vpnOn,
                    bloatDeltaMs, bloatSide, -1, "Mobile",
                    (stallCount >= 0 || dpiResets >= 0 || bloatDeltaMs >= 0), false);
        }

        public FlowSnapshot(int score, String label, String contextKey, long timestampMs, boolean stale,
                            String summary, double singleMbps, double multiMbps, double domesticMbps,
                            double burstMbps, double plateauMbps, double dropRatio, double steadyCv,
                            int stallCount, int dpiResets, boolean mtuSuspected, boolean vpnOn,
                            int bloatDeltaMs, String bloatSide, double baselineMbps, String transportBase,
                            boolean healthTested, boolean mtuTested) {
            this.score = score;
            this.label = label;
            this.contextKey = contextKey;
            this.timestampMs = timestampMs;
            this.stale = stale;
            this.summary = summary != null ? summary : "";
            this.singleMbps = singleMbps;
            this.multiMbps = multiMbps;
            this.domesticMbps = domesticMbps;
            this.burstMbps = burstMbps;
            this.plateauMbps = plateauMbps;
            this.dropRatio = dropRatio;
            this.steadyCv = steadyCv;
            this.stallCount = stallCount;
            this.dpiResets = dpiResets;
            this.mtuSuspected = mtuSuspected;
            this.vpnOn = vpnOn;
            this.bloatDeltaMs = bloatDeltaMs;
            this.bloatSide = bloatSide != null ? bloatSide : "";
            this.baselineMbps = baselineMbps;
            this.transportBase = (transportBase != null && !transportBase.isEmpty()) ? transportBase : "Mobile";
            this.healthTested = healthTested;
            this.mtuTested = mtuTested;
        }
    }

    public static final class FlowInputs {
        public double singleMbps = -1;
        public double multiMbps = -1;
        public double domesticMbps = -1;
        public double burstMbps = -1;
        public double plateauMbps = -1;
        public double dropRatio = -1;
        public double steadyCv = -1;
        public int stallCount = -1;      // -1 means not run
        public int dpiResets = -1;       // -1 means not run
        public boolean mtuTested = false;
        public boolean mtuSuspected = false;
        public int bloatDeltaMs = -1;    // -1 means not run
        public String bloatSide = "";
        public boolean totalIntlFail = false;
        public double baselineMbps = -1; // from BaselineStore if available
        public boolean vpnOn = false;
        public String transportBase = "Mobile"; // Wi-Fi, 5G, 4G, Mobile, Ethernet
    }

    public static final class FactorBreakdown {
        public final String key;
        public final String titleEn;
        public final String titleFa;
        public final String weightLabel;   // e.g. "30%", "DYNAMIC"
        public final String rawValue;      // e.g. "12.4 Mbps", "0% / 100% loss"
        public final int subScore;         // 0..100, signed adjustment for live_probe when hybrid, or -1 if absent
        public final boolean isAdjustment; // true when subScore represents a signed delta (e.g. -25 or 0)
        public final String sourceTag;     // "LIVE", "SNAPSHOT", "STALE", "UNTESTED", "SKIPPED"
        public final String sourceAge;     // e.g. "live", "12m ago", "stale · 3h ago", ""
        public final String explainEn;
        public final String explainFa;
        public final boolean available;

        public FactorBreakdown(String key, String titleEn, String titleFa, String weightLabel,
                               String rawValue, int subScore, boolean isAdjustment,
                               String sourceTag, String sourceAge,
                               String explainEn, String explainFa, boolean available) {
            this.key = key;
            this.titleEn = titleEn;
            this.titleFa = titleFa;
            this.weightLabel = weightLabel;
            this.rawValue = rawValue;
            this.subScore = subScore;
            this.isAdjustment = isAdjustment;
            this.sourceTag = sourceTag;
            this.sourceAge = sourceAge != null ? sourceAge : "";
            this.explainEn = explainEn;
            this.explainFa = explainFa;
            this.available = available;
        }
    }

    public static final class FlowEvaluation {
        public final int score;              // -1 = no data, 0..99 = current displayed score
        public final int snapshotScore;      // -1 = no snapshot, 0..99 = baseline diagnostic score
        public final int liveScore;          // -1 = no live probe
        public final int liveAdjustment;     // signed adjustment applied on top of snapshotScore
        public final String label;           // UNTESTED, CLEAN, OK, LIMITED, THROTTLED, BLOCKED, DEGRADED, OUTAGE
        public final String mode;            // NONE, LIVE, HYBRID, SNAPSHOT
        public final String ageText;         // concise subtitle for cards
        public final String liveReasonEn;    // explanation of live adjustment
        public final String liveReasonFa;
        public final boolean stale;
        public final long snapshotTimestampMs;
        public final FlowSnapshot snapshot;
        public final List<FactorBreakdown> factors;

        public FlowEvaluation(int score, int snapshotScore, int liveScore, int liveAdjustment,
                              String label, String mode, String ageText,
                              String liveReasonEn, String liveReasonFa,
                              boolean stale, long snapshotTimestampMs,
                              FlowSnapshot snapshot, List<FactorBreakdown> factors) {
            this.score = score;
            this.snapshotScore = snapshotScore;
            this.liveScore = liveScore;
            this.liveAdjustment = liveAdjustment;
            this.label = label;
            this.mode = mode;
            this.ageText = ageText;
            this.liveReasonEn = liveReasonEn;
            this.liveReasonFa = liveReasonFa;
            this.stale = stale;
            this.snapshotTimestampMs = snapshotTimestampMs;
            this.snapshot = snapshot;
            this.factors = factors != null ? factors : Collections.emptyList();
        }
    }

    private static volatile FlowSnapshot cached = null;

    private FlowScorer() {}

    public static String buildContextKey(String transportLabel) {
        String tr = transportLabel == null ? "Unknown" : transportLabel;
        boolean vpn = tr.contains("VPN");
        String base = tr.replace("VPN + ", "").trim();
        if (base.isEmpty()) base = "Unknown";
        return base + "|" + (vpn ? "VPN" : "DIRECT");
    }

    public static FlowSnapshot getCurrent(Context ctx, String currentTransportLabel) {
        String curKey = buildContextKey(currentTransportLabel);
        FlowSnapshot snap = cached;
        if (snap == null) {
            snap = load(ctx);
            cached = snap;
        }
        if (snap == null) return null;
        if (!curKey.equals(snap.contextKey)) {
            return null; // Immediately invalidate across network / VPN switches
        }
        long age = System.currentTimeMillis() - snap.timestampMs;
        if (age >= STALE_AFTER_MS && !snap.stale) {
            return new FlowSnapshot(snap.score, snap.label, snap.contextKey, snap.timestampMs, true,
                    snap.summary, snap.singleMbps, snap.multiMbps, snap.domesticMbps,
                    snap.burstMbps, snap.plateauMbps, snap.dropRatio, snap.steadyCv,
                    snap.stallCount, snap.dpiResets, snap.mtuSuspected, snap.vpnOn,
                    snap.bloatDeltaMs, snap.bloatSide, snap.baselineMbps, snap.transportBase,
                    snap.healthTested, snap.mtuTested);
        }
        return snap;
    }

    public static FlowEvaluation evaluateHybrid(Context ctx, String transportLabel,
                                                ProbeResult live, boolean liveActive,
                                                boolean paused, boolean noNetwork) {
        FlowSnapshot snap = getCurrent(ctx, transportLabel);
        boolean hasSnap = snap != null && snap.score >= 0;
        boolean hasLive = live != null && liveActive && !paused && !noNetwork;
        boolean vpnOn = (transportLabel != null && transportLabel.contains("VPN"))
                || (hasSnap && snap.vpnOn);

        int snapScore = hasSnap ? snap.score : -1;
        int liveScore = hasLive ? Math.max(0, Math.min(100, live.qualityScore)) : -1;

        // Compute dynamic live adjustment
        int adj = 0;
        boolean forceOutageZero = false;
        StringBuilder reasonEn = new StringBuilder();
        StringBuilder reasonFa = new StringBuilder();

        if (hasLive) {
            boolean isOffline = "OFFLINE".equals(live.qualityGrade) || "INTRANET".equals(live.qualityGrade);
            if (liveScore == 0 && (live.lossPercent >= 80 || isOffline)) {
                forceOutageZero = true;
                adj = hasSnap ? -snapScore : 0;
                appendReason(reasonEn, "Live outage (0% health)");
                appendReason(reasonFa, "قطعی زنده (سلامت ۰٪)");
            } else {
                if (live.lossPercent >= 50) {
                    adj -= 40;
                    appendReason(reasonEn, "Severe loss " + live.lossPercent + "% (-40)");
                    appendReason(reasonFa, "پکت‌لاس شدید " + live.lossPercent + "٪ (-۴۰)");
                } else if (live.lossPercent >= 25) {
                    adj -= 25;
                    appendReason(reasonEn, "Heavy loss " + live.lossPercent + "% (-25)");
                    appendReason(reasonFa, "پکت‌لاس بالا " + live.lossPercent + "٪ (-۲۵)");
                } else if (live.lossPercent >= 15) {
                    adj -= 12;
                    appendReason(reasonEn, "Elevated loss " + live.lossPercent + "% (-12)");
                    appendReason(reasonFa, "افزایش پکت‌لاس " + live.lossPercent + "٪ (-۱۲)");
                }

                if (liveScore < 20) {
                    adj -= 30;
                    appendReason(reasonEn, "Critical live lag (" + liveScore + "% health, -30)");
                    appendReason(reasonFa, "اختلال شدید لحظه‌ای (" + liveScore + "٪، -۳۰)");
                } else if (liveScore < 40) {
                    adj -= 18;
                    appendReason(reasonEn, "Heavy latency spike (" + liveScore + "% health, -18)");
                    appendReason(reasonFa, "جهش شدید تأخیر (" + liveScore + "٪، -۱۸)");
                } else if (liveScore < 55) {
                    adj -= 8;
                    appendReason(reasonEn, "Live latency dip (" + liveScore + "% health, -8)");
                    appendReason(reasonFa, "افت لحظه‌ای تأخیر (" + liveScore + "٪، -۸)");
                }

                if (adj == 0) {
                    appendReason(reasonEn, "Healthy live probes — no penalty");
                    appendReason(reasonFa, "پروب‌های زنده سالم — بدون جریمه");
                }
            }
        }

        String mode;
        int finalScore;
        String label;
        String ageText;
        boolean stale = hasSnap && snap.stale;
        long ts = hasSnap ? snap.timestampMs : (hasLive ? live.timestampMs : 0L);

        if (hasSnap && hasLive) {
            mode = MODE_HYBRID;
            if (forceOutageZero) {
                finalScore = 0;
                label = "OUTAGE";
            } else {
                finalScore = Math.max(0, Math.min(99, snapScore + adj));
                label = finalScore == 0 ? "OUTAGE" : labelForScore(finalScore);
            }
            String snapAge = formatAge(snap.timestampMs, snap.stale);
            if (adj < 0) {
                ageText = snapAge + " · live " + (forceOutageZero ? "0%" : adj);
            } else {
                ageText = snapAge + " · live OK";
            }
        } else if (hasSnap) {
            mode = MODE_SNAPSHOT;
            finalScore = snapScore;
            label = snap.label;
            ageText = formatAge(snap.timestampMs, snap.stale);
        } else if (hasLive) {
            mode = MODE_LIVE;
            if (forceOutageZero) {
                finalScore = 0;
                label = "OUTAGE";
            } else {
                finalScore = Math.max(0, Math.min(99, liveScore));
                label = finalScore == 0 ? "OUTAGE" : labelForScore(finalScore);
            }
            ageText = "live only · tap info";
        } else {
            mode = MODE_NONE;
            finalScore = -1;
            label = "UNTESTED";
            ageText = "Tap for info";
        }

        List<FactorBreakdown> factors = buildFactors(snap, hasSnap, live, hasLive, vpnOn,
                adj, forceOutageZero, reasonEn.toString(), reasonFa.toString());

        return new FlowEvaluation(
                finalScore, snapScore, liveScore,
                (hasSnap && hasLive) ? (forceOutageZero ? -snapScore : adj) : 0,
                label, mode, ageText,
                reasonEn.toString(), reasonFa.toString(),
                stale, ts, snap, factors
        );
    }

    private static List<FactorBreakdown> buildFactors(FlowSnapshot snap, boolean hasSnap,
                                                      ProbeResult live, boolean hasLive,
                                                      boolean vpnOn, int liveAdj, boolean forceOutageZero,
                                                      String liveReasonEn, String liveReasonFa) {
        List<FactorBreakdown> list = new ArrayList<>();
        String snapAge = hasSnap ? formatAge(snap.timestampMs, snap.stale) : "";
        String snapTag = !hasSnap ? "UNTESTED" : (snap.stale ? "STALE" : "SNAPSHOT");

        // 1. Effective Throughput (30%)
        double effMbps = -1;
        if (hasSnap) {
            effMbps = effectiveMbps(snap.singleMbps, snap.multiMbps, snap.plateauMbps);
        }
        if (hasSnap && effMbps > 0) {
            int sub = (int) Math.round(scoreThroughput(effMbps, snap.baselineMbps, snap.transportBase));
            String floorTxt = snap.baselineMbps > 0.5
                    ? String.format(Locale.US, " (base %.1f)", snap.baselineMbps)
                    : "";
            list.add(new FactorBreakdown(
                    "throughput",
                    "Effective Throughput",
                    "سرعت مؤثر دانلود",
                    "30%",
                    String.format(Locale.US, "%.1f Mbps%s", effMbps, floorTxt),
                    sub, false, snapTag, snapAge,
                    "Measures real download speed against your baseline or expected link floor (lower of 1-stream and 4-stream).",
                    "سرعت واقعی دانلود را نسبت به خط‌پایه یا حداقل انتظار اینترنت می‌سنجد (کمترین مقدار بین تست تک‌جریانه و ۴-جریانه).",
                    true
            ));
        } else {
            list.add(new FactorBreakdown(
                    "throughput",
                    "Effective Throughput",
                    "سرعت مؤثر دانلود",
                    "30%",
                    "Not measured",
                    -1, false, "UNTESTED", "",
                    "Measures real download speed vs your baseline. Run Full Check or Shaping to populate.",
                    "سرعت واقعی دانلود را نسبت به خط‌پایه می‌سنجد. برای اندازه‌گیری، بررسی کامل یا تست Shaping را اجرا کنید.",
                    false
            ));
        }

        // 2. Shaping / Plateau Severity (25%)
        if (hasSnap && snap.burstMbps > 0 && snap.plateauMbps > 0 && snap.dropRatio > 0) {
            int sub = (int) Math.round(scoreShaping(snap.dropRatio, snap.steadyCv, snap.plateauMbps));
            list.add(new FactorBreakdown(
                    "shaping",
                    "Shaping / Plateau Curve",
                    "محدودیت / منحنی ثابت (Shaping)",
                    "25%",
                    String.format(Locale.US, "%.1f→%.1f Mbps (drop %.0f%%, CV %.2f)",
                            snap.burstMbps, snap.plateauMbps, snap.dropRatio * 100.0, snap.steadyCv),
                    sub, false, snapTag, snapAge,
                    "Detects token-bucket throttling where a fast initial burst collapses to a flat, low speed cap.",
                    "محدودسازی سرعت توسط اپراتور را تشخیص می‌دهد؛ جایی که سرعت اولیه بالا ناگهان به یک سقف ثابت و پایین سقوط می‌کند.",
                    true
            ));
        } else {
            list.add(new FactorBreakdown(
                    "shaping",
                    "Shaping / Plateau Curve",
                    "محدودیت / منحنی ثابت (Shaping)",
                    "25%",
                    "Not measured",
                    -1, false, "UNTESTED", "",
                    "10-second burst-vs-plateau test checking for ISP rate caps. Run Shaping Only to measure.",
                    "تست ۱۰ ثانیه‌ای برای کشف سقف سرعت و محدودسازی اپراتور. برای اندازه‌گیری، فقط تست Shaping را بزنید.",
                    false
            ));
        }

        // 3. Per-Flow Ratio 1v4 (15%)
        if (hasSnap && snap.singleMbps > 0 && snap.multiMbps > 1.2) {
            double r = snap.singleMbps / snap.multiMbps;
            int sub = (int) Math.round(scoreRatio1v4(r));
            list.add(new FactorBreakdown(
                    "ratio_1v4",
                    "1v4 Per-Flow Ratio",
                    "نسبت تک‌جریانه به ۴-جریانه",
                    "15%",
                    String.format(Locale.US, "%.1f / %.1f Mbps (%.0f%%)",
                            snap.singleMbps, snap.multiMbps, r * 100.0),
                    sub, false, snapTag, snapAge,
                    "Compares 1 connection vs 4 parallel connections. Below 70% signals per-connection throttling.",
                    "سرعت ۱ اتصال را با ۴ اتصال همزمان مقایسه می‌کند. زیر ۷۰٪ نشانه محدود کردن هر اتصال تکی است.",
                    true
            ));
        } else {
            list.add(new FactorBreakdown(
                    "ratio_1v4",
                    "1v4 Per-Flow Ratio",
                    "نسبت تک‌جریانه به ۴-جریانه",
                    "15%",
                    "Not measured",
                    -1, false, "UNTESTED", "",
                    "Compares single-stream vs 4-stream download to spot per-connection caps.",
                    "سرعت تک‌جریانه را با ۴-جریانه مقایسه می‌کند تا محدودیت روی هر اتصال مشخص شود.",
                    false
            ));
        }

        // 4. Stalls / DPI / MTU / Queue Health (20%)
        boolean dpiTested = hasSnap && (snap.stallCount >= 0 || snap.dpiResets >= 0);
        if (hasSnap && (snap.healthTested || dpiTested || snap.mtuTested || snap.bloatDeltaMs >= 0
                || snap.mtuSuspected)) {
            int sub = (int) Math.round(scoreHealth(snap.stallCount, snap.dpiResets, snap.mtuSuspected, snap.bloatDeltaMs));
            StringBuilder raw = new StringBuilder();
            if (dpiTested) {
                raw.append("Stalls ").append(Math.max(0, snap.stallCount));
                raw.append(" · DPI ").append(Math.max(0, snap.dpiResets));
            }
            if (snap.mtuSuspected) appendNote(raw, "MTU drop");
            else if (snap.mtuTested) appendNote(raw, "MTU ok");
            if (snap.bloatDeltaMs >= 0) appendNote(raw, "Queue +" + snap.bloatDeltaMs + "ms");
            if (raw.length() == 0) raw.append("Partial check");
            list.add(new FactorBreakdown(
                    "health",
                    "Stalls / DPI / MTU / Queue",
                    "توقف / DPI / MTU / صف تأخیر",
                    "20%",
                    raw.toString(),
                    sub, false, snapTag, snapAge,
                    "Penalizes mid-stream download freezes, TLS/DPI resets, MTU black holes, and bufferbloat queue spikes.",
                    "قفل شدن دانلود وسط راه، قطع TLS/DPI، مشکل اندازه بسته (MTU) و جهش تأخیر صف (Bufferbloat) را جریمه می‌کند.",
                    true
            ));
        } else {
            list.add(new FactorBreakdown(
                    "health",
                    "Stalls / DPI / MTU / Queue",
                    "توقف / DPI / MTU / صف تأخیر",
                    "20%",
                    "Not measured",
                    -1, false, "UNTESTED", "",
                    "Tracks mid-stream stalls, DPI resets, MTU drops, and loaded-RTT queue spikes.",
                    "توقف دانلود، ریست DPI، افت MTU و صف تأخیر تحت بار را بررسی می‌کند.",
                    false
            ));
        }

        // 5. Domestic-vs-Intl Gap (10%, skipped when VPN ON)
        if (vpnOn) {
            list.add(new FactorBreakdown(
                    "ir_intl",
                    "IR / Intl Speed Gap",
                    "شکاف سرعت داخل / بین‌الملل",
                    "10%",
                    "Skipped (VPN ON)",
                    -1, false, "SKIPPED", "",
                    "Skipped while VPN is active because domestic traffic may also exit through the VPN tunnel.",
                    "هنگام روشن بودن VPN رد می‌شود چون ترافیک داخلی هم ممکن است از تونل VPN عبور کند.",
                    false
            ));
        } else if (hasSnap && snap.domesticMbps > 1.0 && effMbps > 0) {
            double r = effMbps / snap.domesticMbps;
            int sub = (int) Math.round(scoreIrIntl(r));
            list.add(new FactorBreakdown(
                    "ir_intl",
                    "IR / Intl Speed Gap",
                    "شکاف سرعت داخل / بین‌الملل",
                    "10%",
                    String.format(Locale.US, "IR %.1f vs Intl %.1f Mbps (%.1f×)",
                            snap.domesticMbps, effMbps, snap.domesticMbps / Math.max(0.1, effMbps)),
                    sub, false, snapTag, snapAge,
                    "Compares domestic mirror speed to international download speed. Huge gaps point to intl egress choke.",
                    "سرعت داخلی را با بین‌الملل مقایسه می‌کند. شکاف زیاد نشانه گلوگاه در مسیر بین‌الملل است.",
                    true
            ));
        } else {
            list.add(new FactorBreakdown(
                    "ir_intl",
                    "IR / Intl Speed Gap",
                    "شکاف سرعت داخل / بین‌الملل",
                    "10%",
                    "Not measured",
                    -1, false, "UNTESTED", "",
                    "Measures domestic IR mirrors vs international targets (only active when VPN is OFF).",
                    "سرعت میرورهای داخلی را با سرورهای خارجی مقایسه می‌کند (فقط وقتی VPN خاموش است).",
                    false
            ));
        }

        // 6. Live Probe Adjustment (LIVE)
        if (hasLive) {
            String rawLive = String.format(Locale.US, "Health %d%% · Loss %d%% · TCP %s · RD %s",
                    live.qualityScore,
                    live.lossPercent,
                    live.tcpSuccess ? (live.tcpMs + "ms") : "FAIL",
                    live.realAttempted ? (live.realSuccess ? (live.realDelayMs + "ms") : "FAIL") : "OFF");
            if (hasSnap) {
                list.add(new FactorBreakdown(
                        "live_probe",
                        "Live Probe Adjustment",
                        "تعدیل زنده پروب‌ها",
                        "DYNAMIC",
                        rawLive,
                        forceOutageZero ? -snap.score : liveAdj,
                        true,
                        "LIVE",
                        "live",
                        (liveReasonEn.isEmpty() ? "Healthy live probes — no penalty." : liveReasonEn)
                                + " Dynamically pulls Flow Score down during outages, severe loss, or heavy latency spikes.",
                        (liveReasonFa.isEmpty() ? "پروب‌های زنده سالم — بدون جریمه." : liveReasonFa)
                                + " هنگام قطعی، پکت‌لاس شدید یا جهش تأخیر، امتیاز Flow Score را به‌صورت زنده کاهش می‌دهد.",
                        true
                ));
            } else {
                list.add(new FactorBreakdown(
                        "live_probe",
                        "Live Probe Estimate",
                        "برآورد زنده پروب‌ها",
                        "100% LIVE",
                        rawLive,
                        Math.max(0, Math.min(99, live.qualityScore)),
                        false,
                        "LIVE",
                        "live",
                        "No diagnostic snapshot exists on this network yet, so Flow Score temporarily mirrors live probe health. Run Full Check to add throughput, shaping & DPI factors.",
                        "هنوز تست تشخیصی روی این شبکه ذخیره نشده است؛ بنابراین Flow Score فعلاً از سلامت زنده پروب‌ها استفاده می‌کند. برای اضافه شدن سرعت، Shaping و DPI بررسی کامل را اجرا کنید.",
                        true
                ));
            }
        } else {
            list.add(new FactorBreakdown(
                    "live_probe",
                    "Live Probe Adjustment",
                    "تعدیل زنده پروب‌ها",
                    "DYNAMIC",
                    "Paused / No live probe",
                    -1, true, "UNTESTED", "",
                    "Live adjustment pauses when monitoring is paused, warming up, or offline.",
                    "وقتی پایش متوقف، در حال گرم‌شدن یا آفلاین است، تعدیل زنده اعمال نمی‌شود.",
                    false
            ));
        }

        return list;
    }

    public static FlowSnapshot computeAndSave(Context ctx, String transportLabel, FlowInputs in) {
        String ctxKey = buildContextKey(transportLabel);
        long now = System.currentTimeMillis();
        boolean healthTested = in.stallCount >= 0 || in.dpiResets >= 0 || in.mtuTested || in.bloatDeltaMs >= 0;

        if (in.totalIntlFail) {
            FlowSnapshot fail = new FlowSnapshot(0, "BLOCKED", ctxKey, now, false,
                    "International throughput failed",
                    in.singleMbps, in.multiMbps, in.domesticMbps,
                    in.burstMbps, in.plateauMbps, in.dropRatio, in.steadyCv,
                    in.stallCount, in.dpiResets, in.mtuSuspected, in.vpnOn,
                    in.bloatDeltaMs, in.bloatSide, in.baselineMbps, in.transportBase,
                    healthTested, in.mtuTested);
            save(ctx, fail);
            return fail;
        }

        double wSum = 0.0;
        double weightedScore = 0.0;
        StringBuilder note = new StringBuilder();

        // 1. Effective Throughput (weight 30%)
        double effMbps = effectiveMbps(in.singleMbps, in.multiMbps, in.plateauMbps);
        if (effMbps > 0) {
            double comp = scoreThroughput(effMbps, in.baselineMbps, in.transportBase);
            weightedScore += 0.30 * comp;
            wSum += 0.30;
            appendNote(note, String.format(Locale.US, "DL %.1f Mbps", effMbps));
        }

        // 2. Shaping / Plateau Severity (weight 25%)
        if (in.burstMbps > 0 && in.plateauMbps > 0 && in.dropRatio > 0) {
            double comp = scoreShaping(in.dropRatio, in.steadyCv, in.plateauMbps);
            if (in.dropRatio < 0.55 && in.steadyCv < 0.22) appendNote(note, "shaping curve");
            else if (in.steadyCv < 0.15 && in.plateauMbps < 2.5) appendNote(note, "flat low cap");
            else if (in.steadyCv >= 0.35) appendNote(note, "unstable flow");
            weightedScore += 0.25 * comp;
            wSum += 0.25;
        }

        // 3. Per-Flow Ratio 1v4 (weight 15%)
        if (in.singleMbps > 0 && in.multiMbps > 1.2) {
            double r = in.singleMbps / in.multiMbps;
            double comp = scoreRatio1v4(r);
            weightedScore += 0.15 * comp;
            wSum += 0.15;
            if (r < 0.70) {
                appendNote(note, String.format(Locale.US, "1v4 %.0f%%", r * 100.0));
            }
        }

        // 4. Stall / DPI / MTU / Queue Health (weight 20%)
        if (healthTested) {
            double comp = scoreHealth(in.stallCount, in.dpiResets, in.mtuSuspected, in.bloatDeltaMs);
            weightedScore += 0.20 * comp;
            wSum += 0.20;
            if (in.stallCount > 0) appendNote(note, in.stallCount + " stall");
            if (in.mtuSuspected) appendNote(note, "MTU drop");
            if (in.bloatDeltaMs >= 150) appendNote(note, "queue +" + in.bloatDeltaMs + "ms");
        }

        // 5. Domestic-vs-Intl Gap (weight 10%, ONLY when VPN is OFF)
        if (!in.vpnOn && in.domesticMbps > 1.0 && effMbps > 0) {
            double r = effMbps / in.domesticMbps;
            double comp = scoreIrIntl(r);
            weightedScore += 0.10 * comp;
            wSum += 0.10;
            if (r < 0.30) {
                appendNote(note, String.format(Locale.US, "IR/Intl %.1f×", in.domesticMbps / Math.max(0.1, effMbps)));
            }
        }

        if (wSum <= 0.001) {
            return null;
        }

        int finalScore = (int) Math.max(1, Math.min(99, Math.round(weightedScore / wSum)));
        String label = labelForScore(finalScore);

        FlowSnapshot snap = new FlowSnapshot(finalScore, label, ctxKey, now, false,
                note.toString(),
                in.singleMbps, in.multiMbps, in.domesticMbps,
                in.burstMbps, in.plateauMbps, in.dropRatio, in.steadyCv,
                in.stallCount, in.dpiResets, in.mtuSuspected, in.vpnOn,
                in.bloatDeltaMs, in.bloatSide, in.baselineMbps, in.transportBase,
                healthTested, in.mtuTested);
        save(ctx, snap);
        return snap;
    }

    private static double effectiveMbps(double singleMbps, double multiMbps, double plateauMbps) {
        if (singleMbps > 0 && multiMbps > 0) return Math.min(singleMbps, multiMbps);
        if (singleMbps > 0) return singleMbps;
        if (multiMbps > 0) return multiMbps;
        if (plateauMbps > 0) return plateauMbps;
        return -1;
    }

    private static double scoreThroughput(double effMbps, double baselineMbps, String transportBase) {
        double floor = baselineMbps > 0.5
                ? baselineMbps
                : (("Wi-Fi".equals(transportBase) || "5G".equals(transportBase) || "Ethernet".equals(transportBase))
                ? 15.0 : 5.0);
        double ratio = effMbps / Math.max(0.5, floor);
        if (ratio >= 1.0) return 96.0;
        if (ratio >= 0.70) return 72.0 + (ratio - 0.70) / 0.30 * 24.0;
        if (ratio >= 0.45) return 45.0 + (ratio - 0.45) / 0.25 * 27.0;
        if (ratio >= 0.20) return 20.0 + (ratio - 0.20) / 0.25 * 25.0;
        return Math.max(4.0, ratio / 0.20 * 20.0);
    }

    private static double scoreShaping(double dropRatio, double steadyCv, double plateauMbps) {
        double comp;
        if (dropRatio < 0.55 && steadyCv < 0.22) {
            comp = 18.0 + Math.max(0, dropRatio - 0.20) * 40.0;
        } else if (steadyCv < 0.15 && plateauMbps < 2.5) {
            comp = 26.0;
        } else if (steadyCv >= 0.35) {
            comp = 52.0;
        } else if (dropRatio < 0.72) {
            comp = 55.0 + (dropRatio - 0.55) / 0.17 * 25.0;
        } else {
            comp = 92.0;
        }
        return Math.max(5.0, Math.min(99.0, comp));
    }

    private static double scoreRatio1v4(double r) {
        if (r >= 0.80) return 95.0;
        if (r >= 0.70) return 76.0 + (r - 0.70) / 0.10 * 19.0;
        if (r >= 0.45) return 40.0 + (r - 0.45) / 0.25 * 36.0;
        return Math.max(10.0, r / 0.45 * 40.0);
    }

    private static double scoreHealth(int stallCount, int dpiResets, boolean mtuSuspected, int bloatDeltaMs) {
        double comp = 96.0;
        if (stallCount > 0) comp -= Math.min(58.0, stallCount * 32.0);
        if (dpiResets > 0) comp -= Math.min(35.0, dpiResets * 14.0);
        if (mtuSuspected) comp -= 34.0;
        if (bloatDeltaMs >= 300) comp -= 28.0;
        else if (bloatDeltaMs >= 150) comp -= 16.0;
        else if (bloatDeltaMs >= 60) comp -= 6.0;
        return Math.max(5.0, comp);
    }

    private static double scoreIrIntl(double r) {
        if (r >= 0.60) return 95.0;
        if (r >= 0.30) return 60.0 + (r - 0.30) / 0.30 * 35.0;
        if (r >= 0.12) return 30.0 + (r - 0.12) / 0.18 * 30.0;
        return Math.max(6.0, r / 0.12 * 30.0);
    }

    public static String labelForScore(int score) {
        if (score >= 80) return "CLEAN";
        if (score >= 62) return "OK";
        if (score >= 42) return "LIMITED";
        if (score > 0) return "THROTTLED";
        return "OUTAGE";
    }

    public static void clear(Context ctx) {
        cached = null;
        try {
            ctx.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .edit().remove(KEY_JSON).apply();
        } catch (Throwable ignored) {}
    }

    public static String formatAge(long tsMs, boolean stale) {
        return formatAge(tsMs, stale, false);
    }

    public static String formatAge(long tsMs, boolean stale, boolean fa) {
        if (tsMs <= 0) return "";
        long sec = Math.max(0L, (System.currentTimeMillis() - tsMs) / 1000L);
        String base;
        if (fa) {
            if (sec < 60) base = "لحظاتی پیش";
            else if (sec < 3600) base = (sec / 60) + " دقیقه پیش";
            else if (sec < 86400) base = (sec / 3600) + " ساعت پیش";
            else base = (sec / 86400) + " روز پیش";
            return stale ? ("قدیمی · " + base) : base;
        }
        if (sec < 60) base = "just now";
        else if (sec < 3600) base = (sec / 60) + "m ago";
        else if (sec < 86400) base = (sec / 3600) + "h ago";
        else base = (sec / 86400) + "d ago";
        return stale ? ("stale · " + base) : base;
    }

    private static void save(Context ctx, FlowSnapshot s) {
        cached = s;
        try {
            JSONObject o = new JSONObject();
            o.put("score", s.score);
            o.put("label", s.label);
            o.put("ctx", s.contextKey);
            o.put("ts", s.timestampMs);
            o.put("summary", s.summary);
            o.put("single", s.singleMbps);
            o.put("multi", s.multiMbps);
            o.put("dom", s.domesticMbps);
            o.put("burst", s.burstMbps);
            o.put("plateau", s.plateauMbps);
            o.put("drop", s.dropRatio);
            o.put("cv", s.steadyCv);
            o.put("stalls", s.stallCount);
            o.put("dpi", s.dpiResets);
            o.put("mtu", s.mtuSuspected);
            o.put("vpn", s.vpnOn);
            o.put("bloatMs", s.bloatDeltaMs);
            o.put("bloatSide", s.bloatSide);
            o.put("baseMbps", s.baselineMbps);
            o.put("trBase", s.transportBase);
            o.put("healthTested", s.healthTested);
            o.put("dpiTested", (s.stallCount >= 0 || s.dpiResets >= 0));
            o.put("mtuTested", s.mtuTested);
            SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            sp.edit().putString(KEY_JSON, o.toString()).apply();
        } catch (Throwable ignored) {}
    }

    private static FlowSnapshot load(Context ctx) {
        try {
            SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            String raw = sp.getString(KEY_JSON, null);
            if (raw == null || raw.isEmpty()) return null;
            JSONObject o = new JSONObject(raw);
            long ts = o.optLong("ts", 0L);
            boolean stale = (System.currentTimeMillis() - ts) >= STALE_AFTER_MS;
            int rawStalls = o.optInt("stalls", -1);
            int rawDpi = o.optInt("dpi", -1);
            boolean hasDpiFlag = o.has("dpiTested");
            boolean dpiTested = hasDpiFlag ? o.optBoolean("dpiTested", false) : (rawStalls > 0 || rawDpi > 0);
            int stalls = dpiTested ? Math.max(0, rawStalls) : -1;
            int dpi = dpiTested ? Math.max(0, rawDpi) : -1;
            int bloatMs = o.optInt("bloatMs", -1);
            boolean mtu = o.optBoolean("mtu", false);
            return new FlowSnapshot(
                    o.optInt("score", -1),
                    o.optString("label", "UNTESTED"),
                    o.optString("ctx", ""),
                    ts,
                    stale,
                    o.optString("summary", ""),
                    o.optDouble("single", -1),
                    o.optDouble("multi", -1),
                    o.optDouble("dom", -1),
                    o.optDouble("burst", -1),
                    o.optDouble("plateau", -1),
                    o.optDouble("drop", -1),
                    o.optDouble("cv", -1),
                    stalls,
                    dpi,
                    mtu,
                    o.optBoolean("vpn", false),
                    bloatMs,
                    o.optString("bloatSide", ""),
                    o.optDouble("baseMbps", -1),
                    o.optString("trBase", "Mobile"),
                    o.optBoolean("healthTested", (dpiTested || bloatMs >= 0)),
                    o.optBoolean("mtuTested", mtu)
            );
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void appendNote(StringBuilder sb, String part) {
        if (part == null || part.isEmpty()) return;
        if (sb.length() > 0) sb.append(" · ");
        sb.append(part);
    }

    private static void appendReason(StringBuilder sb, String part) {
        if (part == null || part.isEmpty()) return;
        if (sb.length() > 0) sb.append(" · ");
        sb.append(part);
    }
}
