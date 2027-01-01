package com.netpulse.monitor;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Stateful 2-step Guided VPN A/B Compare session persisted locally (vpn_compare.json)
 * so it survives briefly switching apps to toggle WireGuard / Mullvad / VLESS.
 */
public final class VpnCompareSession {

    private static final String FILE_NAME = "vpn_compare.json";

    public static final String VERDICT_VPN_BOTTLENECK = "VPN_BOTTLENECK";
    public static final String VERDICT_ISP_BOTTLENECK = "ISP_BOTTLENECK";
    public static final String VERDICT_VPN_BYPASSING = "VPN_BYPASSING_FILTER";
    public static final String VERDICT_SIMILAR = "SIMILAR";
    public static final String VERDICT_INCONCLUSIVE = "INCONCLUSIVE";

    public static final class Snapshot {
        public final long timestampMs;
        public final String transportLabel;
        public final boolean vpnOn;
        public final int tcpMs;
        public final int realMs;
        public final int jitterMs;
        public final int lossPct;
        public final boolean quicOpen;
        public final double singleMbps;
        public final double multiMbps;
        public final double burstMbps;
        public final double plateauMbps;
        public final double dropRatio;
        public final String shapingPattern;

        public Snapshot(long timestampMs, String transportLabel, boolean vpnOn,
                        int tcpMs, int realMs, int jitterMs, int lossPct, boolean quicOpen,
                        double singleMbps, double multiMbps, double burstMbps,
                        double plateauMbps, double dropRatio, String shapingPattern) {
            this.timestampMs = timestampMs;
            this.transportLabel = transportLabel != null ? transportLabel : "";
            this.vpnOn = vpnOn;
            this.tcpMs = tcpMs;
            this.realMs = realMs;
            this.jitterMs = jitterMs;
            this.lossPct = lossPct;
            this.quicOpen = quicOpen;
            this.singleMbps = singleMbps;
            this.multiMbps = multiMbps;
            this.burstMbps = burstMbps;
            this.plateauMbps = plateauMbps;
            this.dropRatio = dropRatio;
            this.shapingPattern = shapingPattern != null ? shapingPattern : "";
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("ts", timestampMs);
                o.put("tr", transportLabel);
                o.put("vpn", vpnOn);
                o.put("tcp", tcpMs);
                o.put("rd", realMs);
                o.put("jit", jitterMs);
                o.put("loss", lossPct);
                o.put("quic", quicOpen);
                o.put("sMbps", singleMbps);
                o.put("mMbps", multiMbps);
                o.put("bMbps", burstMbps);
                o.put("pMbps", plateauMbps);
                o.put("drop", dropRatio);
                o.put("pat", shapingPattern);
            } catch (Throwable ignored) {}
            return o;
        }

        public static Snapshot fromJson(JSONObject o) {
            if (o == null) return null;
            return new Snapshot(
                    o.optLong("ts", 0L),
                    o.optString("tr", ""),
                    o.optBoolean("vpn", false),
                    o.optInt("tcp", -1),
                    o.optInt("rd", -1),
                    o.optInt("jit", 0),
                    o.optInt("loss", 0),
                    o.optBoolean("quic", false),
                    o.optDouble("sMbps", -1),
                    o.optDouble("mMbps", -1),
                    o.optDouble("bMbps", -1),
                    o.optDouble("pMbps", -1),
                    o.optDouble("drop", -1),
                    o.optString("pat", "")
            );
        }
    }

    public static final class DiffReport {
        public final Snapshot stepA;
        public final Snapshot stepB;
        public final String verdict;
        public final String headline;
        public final String details;

        public DiffReport(Snapshot stepA, Snapshot stepB, String verdict, String headline, String details) {
            this.stepA = stepA;
            this.stepB = stepB;
            this.verdict = verdict;
            this.headline = headline;
            this.details = details;
        }

        public DiagnosticEngine.ModuleResult toModuleResult() {
            String status;
            if (VERDICT_VPN_BOTTLENECK.equals(verdict) || VERDICT_ISP_BOTTLENECK.equals(verdict)) status = "WARN";
            else if (VERDICT_VPN_BYPASSING.equals(verdict) || VERDICT_SIMILAR.equals(verdict)) status = "OK";
            else status = "INFO";
            return new DiagnosticEngine.ModuleResult(
                    "vpn_ab",
                    "VPN A/B Compare",
                    status,
                    headline,
                    details,
                    Math.max(1L, Math.abs(stepB.timestampMs - stepA.timestampMs))
            );
        }
    }

    private VpnCompareSession() {}

    public static Snapshot captureSnapshot(Context ctx, boolean settleFirst, AtomicBoolean cancel) {
        if (settleFirst) {
            try { Thread.sleep(2000L); } catch (InterruptedException ignored) {}
        }
        String transport = NetworkProber.detectTransport(ctx);
        boolean vpnOn = transport.contains("VPN");

        // 3× quick TCPing & Real Delay probes on a fresh prober instance (no window pollution)
        NetworkProber localProber = new NetworkProber();
        long gen = localProber.getGeneration();
        int tcpSum = 0, tcpCnt = 0;
        int rdSum = 0, rdCnt = 0;
        int jitSum = 0, jitCnt = 0;
        int fails = 0;
        int totalProbes = 3;
        for (int i = 0; i < totalProbes; i++) {
            if (cancel != null && cancel.get()) break;
            ProbeResult r = localProber.probe(ctx, "cp.cloudflare.com:443", Prefs.MODE_FULL_HTTPS, 0, 0, false, gen, transport);
            if (r == null) { fails++; continue; }
            if (r.tcpSuccess && r.tcpMs > 0) { tcpSum += r.tcpMs; tcpCnt++; }
            if (r.realSuccess && r.realDelayMs > 0) { rdSum += r.realDelayMs; rdCnt++; }
            if (!r.tcpSuccess || !r.realSuccess) fails++;
            if (i > 0) { jitSum += r.jitterMs; jitCnt++; }
        }
        int avgTcp = tcpCnt > 0 ? Math.round((float) tcpSum / tcpCnt) : -1;
        int avgRd = rdCnt > 0 ? Math.round((float) rdSum / rdCnt) : -1;
        int avgJit = jitCnt > 0 ? Math.round((float) jitSum / jitCnt) : 0;
        int lossPct = Math.round((fails * 100f) / totalProbes);

        boolean quicOpen = (cancel == null || !cancel.get()) && DiagnosticEngine.isQuicOpen();

        // Compact 5s shaping curve (1-stream) — max 3 MB
        ShapingProbe.Result sh = ShapingProbe.run(3 * 1024 * 1024, 5000, cancel);

        // Quick 4-stream download (TTFB-excluded timing) — max 4 x 1 MB = 4 MB, 6s cap
        DiagnosticEngine.TransferResult multi = DiagnosticEngine.measureMultiStreamDetailed(
                "https://speed.cloudflare.com/__down?bytes=1048576", 4, 1024 * 1024, 6000, cancel);

        return new Snapshot(
                System.currentTimeMillis(),
                transport,
                vpnOn,
                avgTcp,
                avgRd,
                avgJit,
                lossPct,
                quicOpen,
                sh.ok ? sh.avgMbps : -1,
                multi.mbps,
                sh.ok ? sh.burstMbps : -1,
                sh.ok ? sh.plateauMbps : -1,
                sh.ok ? sh.dropRatio : -1,
                sh.pattern
        );
    }

    public static synchronized void saveStepA(Context ctx, Snapshot a) {
        try {
            JSONObject root = new JSONObject();
            root.put("a", a.toJson());
            writeFile(ctx, root.toString());
        } catch (Throwable ignored) {}
    }

    public static synchronized void saveStepB(Context ctx, Snapshot b) {
        try {
            JSONObject root = readJson(ctx);
            root.put("b", b.toJson());
            writeFile(ctx, root.toString());
        } catch (Throwable ignored) {}
    }

    public static synchronized Snapshot loadStepA(Context ctx) {
        return Snapshot.fromJson(readJson(ctx).optJSONObject("a"));
    }

    public static synchronized Snapshot loadStepB(Context ctx) {
        return Snapshot.fromJson(readJson(ctx).optJSONObject("b"));
    }

    public static synchronized void clear(Context ctx) {
        try {
            File f = new File(ctx.getApplicationContext().getFilesDir(), FILE_NAME);
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {}
    }

    public static DiffReport compare(Snapshot a, Snapshot b) {
        if (a == null || b == null) {
            return new DiffReport(a, b, VERDICT_INCONCLUSIVE, "Need both Step A and Step B snapshots", "");
        }
        Snapshot direct = !a.vpnOn ? a : (!b.vpnOn ? b : null);
        Snapshot vpn = a.vpnOn ? a : (b.vpnOn ? b : null);

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "%-16s | %-15s | %-15s\n", "Metric",
                a.vpnOn ? "Step A (VPN)" : "Step A (DIRECT)",
                b.vpnOn ? "Step B (VPN)" : "Step B (DIRECT)"));
        sb.append("-----------------+-----------------+-----------------\n");
        sb.append(String.format(Locale.US, "%-16s | %-15s | %-15s\n", "Transport", a.transportLabel, b.transportLabel));
        sb.append(String.format(Locale.US, "%-16s | %-15s | %-15s\n", "TCPing (avg)", fmtMs(a.tcpMs), fmtMs(b.tcpMs)));
        sb.append(String.format(Locale.US, "%-16s | %-15s | %-15s\n", "Real Delay", fmtMs(a.realMs), fmtMs(b.realMs)));
        sb.append(String.format(Locale.US, "%-16s | %-15s | %-15s\n", "Loss / Jitter",
                a.lossPct + "% / " + a.jitterMs + "ms", b.lossPct + "% / " + b.jitterMs + "ms"));
        sb.append(String.format(Locale.US, "%-16s | %-15s | %-15s\n", "1-Stream DL", fmtMbps(a.singleMbps), fmtMbps(b.singleMbps)));
        sb.append(String.format(Locale.US, "%-16s | %-15s | %-15s\n", "4-Stream DL", fmtMbps(a.multiMbps), fmtMbps(b.multiMbps)));
        sb.append(String.format(Locale.US, "%-16s | %-15s | %-15s\n", "Shaping Ratio", fmtPct(a.dropRatio), fmtPct(b.dropRatio)));
        sb.append(String.format(Locale.US, "%-16s | %-15s | %-15s\n", "Pattern", a.shapingPattern, b.shapingPattern));
        sb.append(String.format(Locale.US, "%-16s | %-15s | %-15s\n", "QUIC UDP/443", a.quicOpen ? "OPEN" : "BLOCKED", b.quicOpen ? "OPEN" : "BLOCKED"));

        if (direct == null || vpn == null) {
            sb.append("\nNote: Both snapshots have the same VPN state (" + (a.vpnOn ? "VPN ON" : "DIRECT") + "). Toggle VPN before Step B for a true A/B diff.");
            return new DiffReport(a, b, VERDICT_INCONCLUSIVE, "Both snapshots used same VPN state", sb.toString().trim());
        }

        double dirBest = Math.max(direct.multiMbps, direct.singleMbps);
        double vpnBest = Math.max(vpn.multiMbps, vpn.singleMbps);
        boolean dirFailed = dirBest <= 0 || direct.lossPct >= 66;
        boolean vpnOk = vpnBest >= 1.5 && vpn.lossPct < 50;

        String verdict;
        String headline;
        if (dirFailed && vpnOk) {
            verdict = VERDICT_VPN_BYPASSING;
            headline = String.format(Locale.US, "VPN bypassing active filtering (DIRECT fail vs VPN %.1f Mbps)", vpnBest);
            sb.append("\nVerdict: Direct connection stalled/failed while VPN carried traffic cleanly.");
        } else if (dirBest > 2.0 && vpnBest > 0 && (dirBest / vpnBest) >= 2.0) {
            verdict = VERDICT_VPN_BOTTLENECK;
            headline = String.format(Locale.US, "VPN bottleneck (DIRECT %.1f vs VPN %.1f Mbps, %.1f× slower)", dirBest, vpnBest, dirBest / vpnBest);
            sb.append("\nVerdict: Could be a congested VPN exit server OR your ISP throttling this VPN protocol/IP. Test a 2nd VPN server or protocol to split those two causes.");
        } else if (dirBest > 0 && vpnBest > 0 && dirBest <= 4.0 && vpnBest <= 4.0
                && (isShaped(direct) || isShaped(vpn))) {
            verdict = VERDICT_ISP_BOTTLENECK;
            headline = String.format(Locale.US, "ISP / line bottleneck (DIRECT %.1f vs VPN %.1f Mbps — both capped)", dirBest, vpnBest);
            sb.append("\nVerdict: Both direct and VPN paths hit a similar low ceiling. The VPN is likely not the main cause.");
        } else {
            verdict = VERDICT_SIMILAR;
            headline = String.format(Locale.US, "Similar path speed (DIRECT %.1f vs VPN %.1f Mbps)", Math.max(0, dirBest), Math.max(0, vpnBest));
            sb.append("\nVerdict: No major throughput gap between direct and VPN on this test.");
        }

        return new DiffReport(a, b, verdict, headline, sb.toString().trim());
    }

    private static boolean isShaped(Snapshot s) {
        return ShapingProbe.PATTERN_SHAPING.equals(s.shapingPattern)
                || ShapingProbe.PATTERN_POLICED.equals(s.shapingPattern);
    }

    private static String fmtMs(int ms) { return ms > 0 ? (ms + " ms") : "FAIL"; }
    private static String fmtMbps(double m) { return m > 0 ? String.format(Locale.US, "%.1f Mbps", m) : "FAIL"; }
    private static String fmtPct(double r) { return r > 0 ? String.format(Locale.US, "%.0f%%", r * 100.0) : "--"; }

    private static JSONObject readJson(Context ctx) {
        try {
            File f = new File(ctx.getApplicationContext().getFilesDir(), FILE_NAME);
            if (!f.exists()) return new JSONObject();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (FileInputStream fis = new FileInputStream(f)) {
                byte[] buf = new byte[2048];
                int n;
                while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            }
            return new JSONObject(bos.toString("UTF-8"));
        } catch (Throwable ignored) {
            return new JSONObject();
        }
    }

    private static void writeFile(Context ctx, String text) throws Exception {
        File dir = ctx.getApplicationContext().getFilesDir();
        File f = new File(dir, FILE_NAME);
        File tmp = new File(dir, FILE_NAME + ".tmp");
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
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
    }
}
