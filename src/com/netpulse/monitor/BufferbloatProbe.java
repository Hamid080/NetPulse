package com.netpulse.monitor;

import android.content.Context;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Loaded-RTT / Bufferbloat probe: measures idle TCP-connect RTT vs RTT *during*
 * bounded domestic IR download and *during* international download to isolate
 * which side is queueing/inflating latency.
 *
 * Respects the VPN-active guardrail: when VPN is ON, domestic traffic may exit
 * through the tunnel, so domestic attribution is skipped and only VPN-path
 * (international) loaded RTT inflation is reported.
 */
public final class BufferbloatProbe {

    public static final String SIDE_NONE = "NONE";
    public static final String SIDE_LOCAL_QUEUE = "LOCAL_QUEUE";
    public static final String SIDE_INTL_QUEUE = "INTL_QUEUE";
    public static final String SIDE_VPN_TUNNEL_QUEUE = "VPN_TUNNEL_QUEUE";
    public static final String SIDE_INCONCLUSIVE = "INCONCLUSIVE";

    private static final int IDLE_SAMPLES = 4;
    private static final int MAX_LOADED_SAMPLES = 10;
    private static final int MIN_LOADED_SAMPLES_FAST_EXIT = 5;
    private static final long PROBE_INTERVAL_MS = 220L;
    private static final int TCP_TIMEOUT_MS = 1800;
    private static final int CONNECT_TIMEOUT_MS = 3500;
    private static final int READ_TIMEOUT_MS = 3500;
    private static final int DL_CAP_BYTES = 4 * 1024 * 1024; // 4 MB per side cap
    private static final long DL_CAP_MS = 4500L;
    private static final String DOM_RTT_HOST = "www.aparat.com";
    private static final String INTL_RTT_HOST = "cp.cloudflare.com";
    private static final String INTL_DL_URL = "https://speed.cloudflare.com/__down?bytes=4194304";
    private static final String INTL_DL_ALT_URL = "https://proof.ovh.net/files/10Mb.dat";

    public static final class Result {
        public final boolean vpnOn;
        public final boolean cancelled;
        public final int idleDomMedianMs;
        public final int idleIntlMedianMs;
        public final double domDlMbps;
        public final String domSource;
        public final int domDuringDomRttMs;
        public final int intlDuringDomRttMs;
        public final int domSamples;
        public final double intlDlMbps;
        public final String intlSource;
        public final int intlDuringIntlRttMs;
        public final int domDuringIntlRttMs;
        public final int intlSamples;
        public final int domDeltaMs;
        public final int intlDeltaMs;
        public final int sharedDeltaDuringDomMs;
        public final int sharedDeltaDuringIntlMs;
        public final String domGrade;
        public final String intlGrade;
        public final String overallGrade;
        public final String side; // NONE, LOCAL_QUEUE, INTL_QUEUE, VPN_TUNNEL_QUEUE, INCONCLUSIVE
        public final String summary;
        public final long elapsedMs;

        public Result(boolean vpnOn, boolean cancelled,
                      int idleDomMedianMs, int idleIntlMedianMs,
                      double domDlMbps, String domSource,
                      int domDuringDomRttMs, int intlDuringDomRttMs, int domSamples,
                      double intlDlMbps, String intlSource,
                      int intlDuringIntlRttMs, int domDuringIntlRttMs, int intlSamples,
                      int domDeltaMs, int intlDeltaMs,
                      int sharedDeltaDuringDomMs, int sharedDeltaDuringIntlMs,
                      String domGrade, String intlGrade, String overallGrade,
                      String side, String summary, long elapsedMs) {
            this.vpnOn = vpnOn;
            this.cancelled = cancelled;
            this.idleDomMedianMs = idleDomMedianMs;
            this.idleIntlMedianMs = idleIntlMedianMs;
            this.domDlMbps = domDlMbps;
            this.domSource = domSource != null ? domSource : "";
            this.domDuringDomRttMs = domDuringDomRttMs;
            this.intlDuringDomRttMs = intlDuringDomRttMs;
            this.domSamples = domSamples;
            this.intlDlMbps = intlDlMbps;
            this.intlSource = intlSource != null ? intlSource : "";
            this.intlDuringIntlRttMs = intlDuringIntlRttMs;
            this.domDuringIntlRttMs = domDuringIntlRttMs;
            this.intlSamples = intlSamples;
            this.domDeltaMs = domDeltaMs;
            this.intlDeltaMs = intlDeltaMs;
            this.sharedDeltaDuringDomMs = sharedDeltaDuringDomMs;
            this.sharedDeltaDuringIntlMs = sharedDeltaDuringIntlMs;
            this.domGrade = domGrade != null ? domGrade : "-";
            this.intlGrade = intlGrade != null ? intlGrade : "-";
            this.overallGrade = overallGrade != null ? overallGrade : "-";
            this.side = side != null ? side : SIDE_INCONCLUSIVE;
            this.summary = summary != null ? summary : "";
            this.elapsedMs = elapsedMs;
        }

        public int worstDeltaMs() {
            int w = -1;
            if (domDeltaMs >= 0) w = Math.max(w, domDeltaMs);
            if (intlDeltaMs >= 0) w = Math.max(w, intlDeltaMs);
            if (sharedDeltaDuringDomMs >= 0) w = Math.max(w, sharedDeltaDuringDomMs);
            if (sharedDeltaDuringIntlMs >= 0) w = Math.max(w, sharedDeltaDuringIntlMs);
            return w;
        }

        public boolean hasQueueing() {
            return SIDE_LOCAL_QUEUE.equals(side)
                    || SIDE_INTL_QUEUE.equals(side)
                    || SIDE_VPN_TUNNEL_QUEUE.equals(side);
        }

        public DiagnosticEngine.ModuleResult toModuleResult() {
            return toModuleResult(false, false);
        }

        public DiagnosticEngine.ModuleResult toModuleResult(boolean hideUrls, boolean redactIp) {
            String status;
            if (cancelled || SIDE_INCONCLUSIVE.equals(side)) {
                status = "INFO";
            } else if (SIDE_NONE.equals(side)) {
                status = "OK";
            } else {
                status = "WARN";
            }

            String shownDomSource = (hideUrls && !domSource.isEmpty() && !DiagnosticEngine.isDefaultDomesticHost(domSource))
                    ? "Domestic Mirror"
                    : domSource;

            String headline;
            if (cancelled) {
                headline = "Cancelled by user";
            } else if (SIDE_LOCAL_QUEUE.equals(side)) {
                headline = String.format(Locale.US,
                        "Local/radio queue (Grade %s · +%dms under load)",
                        overallGrade, Math.max(0, worstDeltaMs()));
            } else if (SIDE_INTL_QUEUE.equals(side)) {
                headline = String.format(Locale.US,
                        "Intl egress queue (Grade %s · Intl +%dms, IR clean)",
                        intlGrade, Math.max(0, intlDeltaMs));
            } else if (SIDE_VPN_TUNNEL_QUEUE.equals(side)) {
                headline = String.format(Locale.US,
                        "VPN tunnel queue (Grade %s · Intl +%dms, guardrail ON)",
                        intlGrade, Math.max(0, intlDeltaMs));
            } else if (SIDE_NONE.equals(side)) {
                if (!vpnOn && intlSamples <= 0) {
                    headline = String.format(Locale.US,
                            "Domestic low bloat (Grade %s · intl DL unavailable)",
                            domGrade);
                } else {
                    headline = String.format(Locale.US,
                            "Low bufferbloat (Grade %s · max +%dms)",
                            overallGrade, Math.max(0, worstDeltaMs()));
                }
            } else {
                headline = summary.isEmpty() ? "Insufficient loaded-RTT samples" : summary;
            }

            StringBuilder sb = new StringBuilder();
            if (vpnOn) {
                sb.append("VPN Guardrail    : ACTIVE (domestic DL skipped; tunnel path only)\n");
            }
            sb.append(String.format(Locale.US, "Idle RTT (IR)    : %s\n", fmtMs(idleDomMedianMs)));
            sb.append(String.format(Locale.US, "Idle RTT (Intl)  : %s\n", fmtMs(idleIntlMedianMs)));
            sb.append("\n[During Domestic IR DL]\n");
            if (vpnOn) {
                sb.append("  Skipped        : VPN active (domestic routes via tunnel)\n");
            } else if (domSamples > 0 || domDlMbps > 0) {
                sb.append(String.format(Locale.US, "  Mirror / DL    : %s · %s\n",
                        shownDomSource.isEmpty() ? "N/A" : shownDomSource,
                        domDlMbps > 0 ? String.format(Locale.US, "%.1f Mbps", domDlMbps) : "FAIL"));
                sb.append(String.format(Locale.US, "  IR RTT         : %s (%s) · %d samples\n",
                        fmtMs(domDuringDomRttMs), fmtDelta(domDeltaMs), domSamples));
                sb.append(String.format(Locale.US, "  Intl RTT       : %s (%s)\n",
                        fmtMs(intlDuringDomRttMs), fmtDelta(sharedDeltaDuringDomMs)));
                sb.append(String.format(Locale.US, "  Grade          : %s\n", domGrade));
            } else {
                sb.append("  Unavailable    : Domestic download failed or gave no samples\n");
            }

            sb.append("\n[During International DL]\n");
            if (intlSamples > 0 || intlDlMbps > 0) {
                sb.append(String.format(Locale.US, "  Source / DL    : %s · %s\n",
                        intlSource.isEmpty() ? "N/A" : intlSource,
                        intlDlMbps > 0 ? String.format(Locale.US, "%.1f Mbps", intlDlMbps) : "FAIL"));
                sb.append(String.format(Locale.US, "  Intl RTT       : %s (%s) · %d samples\n",
                        fmtMs(intlDuringIntlRttMs), fmtDelta(intlDeltaMs), intlSamples));
                if (!vpnOn) {
                    sb.append(String.format(Locale.US, "  IR RTT         : %s (%s)\n",
                            fmtMs(domDuringIntlRttMs), fmtDelta(sharedDeltaDuringIntlMs)));
                }
                sb.append(String.format(Locale.US, "  Grade          : %s\n", intlGrade));
            } else {
                sb.append("  Unavailable    : International download failed or gave no samples\n");
            }

            sb.append("\nQueue Side       : ").append(side).append('\n');
            if (!summary.isEmpty()) {
                sb.append("Note             : ").append(summary);
            }

            String details = sb.toString().trim();
            if (redactIp) {
                headline = DiagnosticEngine.redactTextIps(headline);
                details = DiagnosticEngine.redactTextIps(details);
            }
            return new DiagnosticEngine.ModuleResult(
                    "bufferbloat",
                    "Loaded-RTT / Bufferbloat",
                    status,
                    headline,
                    details,
                    Math.max(1L, elapsedMs)
            );
        }
    }

    private BufferbloatProbe() {}

    public static Result run(Context ctx, AtomicBoolean cancel) {
        long t0 = System.nanoTime();
        if (isCancelled(cancel) || ctx == null) {
            return cancelledResult(false, elapsedMs(t0));
        }
        String transport = NetworkProber.detectTransport(ctx);
        boolean vpnOn = transport != null && transport.contains("VPN");
        List<String> domUrls = vpnOn ? Collections.emptyList() : Prefs.getDomesticDlUrls(ctx);
        return runInternal(vpnOn, domUrls, cancel, t0);
    }

    private static Result runInternal(boolean vpnOn, List<String> domUrls, AtomicBoolean cancel, long t0) {
        if (isCancelled(cancel)) {
            return cancelledResult(vpnOn, elapsedMs(t0));
        }

        // Resolve target IPs once upfront so idle vs loaded RTT excludes DNS latency
        InetAddress domAddr = vpnOn ? null : resolveSafe(DOM_RTT_HOST);
        InetAddress intlAddr = resolveSafe(INTL_RTT_HOST);

        List<Integer> idleDom = new ArrayList<>();
        List<Integer> idleIntl = new ArrayList<>();
        for (int i = 0; i < IDLE_SAMPLES; i++) {
            if (isCancelled(cancel)) return cancelledResult(vpnOn, elapsedMs(t0));
            if (domAddr != null) {
                int ms = tcpConnectMs(domAddr, 443, TCP_TIMEOUT_MS);
                if (ms > 0) idleDom.add(ms);
            }
            if (isCancelled(cancel)) return cancelledResult(vpnOn, elapsedMs(t0));
            if (intlAddr != null) {
                int ms = tcpConnectMs(intlAddr, 443, TCP_TIMEOUT_MS);
                if (ms > 0) idleIntl.add(ms);
            }
        }
        int idleDomMed = medianInt(idleDom);
        int idleIntlMed = medianInt(idleIntl);

        // Phase A: Domestic IR DL with concurrent RTT probes (skipped when VPN is ON)
        double domDlMbps = -1;
        String domSource = "";
        int domDuringDomRtt = -1;
        int intlDuringDomRtt = -1;
        int domSamples = 0;
        if (!vpnOn && (domAddr != null || intlAddr != null)) {
            for (String url : domUrls) {
                if (isCancelled(cancel)) return cancelledResult(vpnOn, elapsedMs(t0));
                LoadPhaseResult pr = runLoadedPhase(url, true, domAddr, intlAddr, cancel);
                if (pr.bytes >= 64L * 1024L && pr.mbps > 0) {
                    domDlMbps = pr.mbps;
                    domSource = extractHostSafe(url);
                    domDuringDomRtt = medianInt(pr.primarySamples);
                    intlDuringDomRtt = medianInt(pr.secondarySamples);
                    domSamples = Math.max(pr.primarySamples.size(), pr.secondarySamples.size());
                    break;
                }
            }
        }

        if (isCancelled(cancel)) {
            return cancelledResult(vpnOn, elapsedMs(t0));
        }

        // Phase B: International DL with concurrent RTT probes
        double intlDlMbps = -1;
        String intlSource = "";
        int intlDuringIntlRtt = -1;
        int domDuringIntlRtt = -1;
        int intlSamples = 0;
        String[][] intlCandidates = new String[][]{
                {"speed.cloudflare.com", INTL_DL_URL, "false"},
                {"proof.ovh.net", INTL_DL_ALT_URL, "true"}
        };
        for (String[] cand : intlCandidates) {
            if (isCancelled(cancel)) return cancelledResult(vpnOn, elapsedMs(t0));
            boolean useRange = "true".equals(cand[2]);
            LoadPhaseResult pr = runLoadedPhase(cand[1], useRange, intlAddr, vpnOn ? null : domAddr, cancel);
            if (pr.bytes >= 64L * 1024L && pr.mbps > 0) {
                intlDlMbps = pr.mbps;
                intlSource = cand[0];
                intlDuringIntlRtt = medianInt(pr.primarySamples);
                domDuringIntlRtt = vpnOn ? -1 : medianInt(pr.secondarySamples);
                intlSamples = Math.max(pr.primarySamples.size(), pr.secondarySamples.size());
                break;
            }
        }

        if (isCancelled(cancel)) {
            return cancelledResult(vpnOn, elapsedMs(t0));
        }

        return classify(
                vpnOn,
                idleDomMed, idleIntlMed,
                domDlMbps, domSource, domDuringDomRtt, intlDuringDomRtt, domSamples,
                intlDlMbps, intlSource, intlDuringIntlRtt, domDuringIntlRtt, intlSamples,
                elapsedMs(t0)
        );
    }

    /**
     * Pure classification method (unit-testable with zero Android or network dependencies).
     */
    public static Result classify(boolean vpnOn,
                                  int idleDomMedianMs, int idleIntlMedianMs,
                                  double domDlMbps, String domSource,
                                  int domDuringDomRttMs, int intlDuringDomRttMs, int domSamples,
                                  double intlDlMbps, String intlSource,
                                  int intlDuringIntlRttMs, int domDuringIntlRttMs, int intlSamples,
                                  long elapsedMs) {
        int domDelta = deltaIfValid(idleDomMedianMs, domDuringDomRttMs);
        int sharedDuringDom = deltaIfValid(idleIntlMedianMs, intlDuringDomRttMs);
        int intlDelta = deltaIfValid(idleIntlMedianMs, intlDuringIntlRttMs);
        int sharedDuringIntl = vpnOn ? -1 : deltaIfValid(idleDomMedianMs, domDuringIntlRttMs);

        int worstDomDelta = maxValid(domDelta, sharedDuringDom);
        int worstOverall = vpnOn ? intlDelta : maxValid(worstDomDelta, maxValid(intlDelta, sharedDuringIntl));

        String domGrade = vpnOn ? "-" : worstGrade(
                gradeForDelta(domDelta, idleDomMedianMs, domDuringDomRttMs),
                gradeForDelta(sharedDuringDom, idleIntlMedianMs, intlDuringDomRttMs));
        String intlGrade = gradeForDelta(intlDelta, idleIntlMedianMs, intlDuringIntlRttMs);
        String overallGrade = vpnOn
                ? intlGrade
                : worstGrade(domGrade, worstGrade(intlGrade,
                gradeForDelta(sharedDuringIntl, idleDomMedianMs, domDuringIntlRttMs)));

        boolean hasDomData = !vpnOn && domSamples > 0 && (domDelta >= 0 || sharedDuringDom >= 0);
        boolean hasIntlData = intlSamples > 0 && intlDelta >= 0;

        if (!hasDomData && !hasIntlData) {
            return new Result(vpnOn, false, idleDomMedianMs, idleIntlMedianMs,
                    domDlMbps, domSource, domDuringDomRttMs, intlDuringDomRttMs, domSamples,
                    intlDlMbps, intlSource, intlDuringIntlRttMs, domDuringIntlRttMs, intlSamples,
                    domDelta, intlDelta, sharedDuringDom, sharedDuringIntl,
                    "-", "-", "-", SIDE_INCONCLUSIVE,
                    "Could not collect enough loaded RTT samples.", elapsedMs);
        }

        boolean domInflated = !vpnOn && (isInflated(idleDomMedianMs, domDuringDomRttMs)
                || isInflated(idleIntlMedianMs, intlDuringDomRttMs));
        boolean sharedIntlInflated = !vpnOn && isInflated(idleDomMedianMs, domDuringIntlRttMs);
        boolean intlInflated = isInflated(idleIntlMedianMs, intlDuringIntlRttMs);

        String side;
        String summary;
        if (vpnOn) {
            if (intlInflated) {
                side = SIDE_VPN_TUNNEL_QUEUE;
                summary = String.format(Locale.US,
                        "RTT rose +%dms during intl DL via VPN (guardrail active — domestic vs intl split skipped).",
                        intlDelta);
            } else {
                side = SIDE_NONE;
                summary = String.format(Locale.US,
                        "VPN path latency stayed stable under load (+%dms).",
                        Math.max(0, intlDelta));
            }
        } else if (domInflated || sharedIntlInflated) {
            side = SIDE_LOCAL_QUEUE;
            if (domInflated && sharedDuringDom >= 0 && isInflated(idleIntlMedianMs, intlDuringDomRttMs)) {
                summary = String.format(Locale.US,
                        "Latency inflated during domestic DL (IR %s, Intl +%dms) — local/radio/last-mile queue.",
                        fmtDelta(domDelta), Math.max(0, sharedDuringDom));
            } else if (sharedIntlInflated) {
                summary = String.format(Locale.US,
                        "Intl DL also spiked domestic IR RTT (+%dms) — shared local/radio/last-mile queue.",
                        Math.max(0, sharedDuringIntl));
            } else {
                summary = String.format(Locale.US,
                        "Domestic DL inflated RTT (+%dms) — local/Wi-Fi/radio bufferbloat likely.",
                        Math.max(0, worstDomDelta));
            }
        } else if (intlInflated) {
            side = SIDE_INTL_QUEUE;
            if (domDelta >= 0) {
                summary = String.format(Locale.US,
                        "Domestic IR stayed clean (%s), while intl RTT spiked +%dms during intl DL — intl egress queueing.",
                        fmtDelta(domDelta), Math.max(0, intlDelta));
            } else if (sharedDuringDom >= 0) {
                summary = String.format(Locale.US,
                        "Intl RTT spiked +%dms during intl DL (IR RTT unavailable; intl during IR DL %s).",
                        Math.max(0, intlDelta), fmtDelta(sharedDuringDom));
            } else {
                summary = String.format(Locale.US,
                        "Intl RTT spiked +%dms during intl DL (domestic RTT unavailable — cannot verify local side).",
                        Math.max(0, intlDelta));
            }
        } else {
            side = SIDE_NONE;
            if (!hasIntlData) {
                summary = String.format(Locale.US,
                        "No significant domestic bufferbloat (max +%dms; intl DL unavailable — domestic path only).",
                        Math.max(0, worstDomDelta));
            } else {
                summary = String.format(Locale.US,
                        "No significant bufferbloat detected (max +%dms under load).",
                        Math.max(0, worstOverall));
            }
        }

        return new Result(vpnOn, false, idleDomMedianMs, idleIntlMedianMs,
                domDlMbps, domSource, domDuringDomRttMs, intlDuringDomRttMs, domSamples,
                intlDlMbps, intlSource, intlDuringIntlRttMs, domDuringIntlRttMs, intlSamples,
                domDelta, intlDelta, sharedDuringDom, sharedDuringIntl,
                domGrade, intlGrade, overallGrade, side, summary, elapsedMs);
    }

    public static boolean isInflated(int idleMs, int loadedMs) {
        if (idleMs <= 0 || loadedMs <= 0) return false;
        int delta = loadedMs - idleMs;
        double ratio = loadedMs / Math.max(1.0, idleMs);
        return (delta >= 60 && ratio >= 1.5) || delta >= 150;
    }

    public static String gradeForDelta(int deltaMs, int idleMs, int loadedMs) {
        if (deltaMs < 0) return "-";
        if (deltaMs < 25 || (deltaMs < 60 && idleMs > 0 && loadedMs > 0 && (loadedMs / Math.max(1.0, idleMs)) < 1.25)) {
            return "A";
        }
        if (deltaMs < 60) return "B";
        if (deltaMs < 150) return "C";
        if (deltaMs < 300) return "D";
        return "F";
    }

    private static String worstGrade(String a, String b) {
        return gradeRank(a) >= gradeRank(b) ? a : b;
    }

    private static int gradeRank(String g) {
        if ("F".equals(g)) return 5;
        if ("D".equals(g)) return 4;
        if ("C".equals(g)) return 3;
        if ("B".equals(g)) return 2;
        if ("A".equals(g)) return 1;
        return 0;
    }

    static final class LoadPhaseResult {
        final double mbps;
        final long bytes;
        final List<Integer> primarySamples = new ArrayList<>();
        final List<Integer> secondarySamples = new ArrayList<>();

        LoadPhaseResult(double mbps, long bytes) {
            this.mbps = mbps;
            this.bytes = bytes;
        }
    }

    private static LoadPhaseResult runLoadedPhase(String urlStr, boolean useRange,
                                                  InetAddress primaryAddr, InetAddress secondaryAddr,
                                                  AtomicBoolean cancel) {
        return runLoadedPhase(urlStr, useRange, primaryAddr, 443, secondaryAddr, 443, cancel);
    }

    static LoadPhaseResult runLoadedPhase(String urlStr, boolean useRange,
                                          InetAddress primaryAddr, int primaryPort,
                                          InetAddress secondaryAddr, int secondaryPort,
                                          AtomicBoolean cancel) {
        final AtomicBoolean dlDone = new AtomicBoolean(false);
        final AtomicBoolean stopDl = new AtomicBoolean(false);
        final CountDownLatch firstByte = new CountDownLatch(1);
        final AtomicReference<HttpURLConnection> connRef = new AtomicReference<>(null);
        final AtomicLong totalBytes = new AtomicLong(0);
        final AtomicLong firstByteNs = new AtomicLong(0);
        final AtomicLong lastByteNs = new AtomicLong(0);

        ExecutorService exec = Executors.newSingleThreadExecutor();
        Future<?> fut = exec.submit(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(urlStr).openConnection();
                connRef.set(conn);
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", DiagnosticEngine.USER_AGENT);
                conn.setRequestProperty("Accept-Encoding", "identity");
                if (useRange) {
                    conn.setRequestProperty("Range", "bytes=0-" + (DL_CAP_BYTES - 1));
                }
                if (isCancelled(cancel) || stopDl.get()) return;
                int code = conn.getResponseCode();
                if (code != 200 && code != 206) return;
                long limitNs = DL_CAP_MS * 1_000_000L;
                try (InputStream in = conn.getInputStream()) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        long now = System.nanoTime();
                        long fb = firstByteNs.get();
                        if (fb == 0) {
                            firstByteNs.set(now);
                            fb = now;
                            firstByte.countDown();
                        }
                        lastByteNs.set(now);
                        long b = totalBytes.addAndGet(n);
                        if (b >= DL_CAP_BYTES || stopDl.get() || isCancelled(cancel)
                                || (now - fb) >= limitNs) {
                            break;
                        }
                    }
                }
            } catch (Exception ignored) {
                // Handled by caller inspecting totalBytes
            } finally {
                dlDone.set(true);
                firstByte.countDown();
                if (conn != null) {
                    try { conn.disconnect(); } catch (Exception ignored) {}
                }
            }
        });

        List<Integer> prim = new ArrayList<>();
        List<Integer> sec = new ArrayList<>();
        try {
            // Wait until body transfer actually begins, while staying responsive to cancellation
            long awaitDeadline = System.nanoTime() + 4_200_000_000L;
            while (!dlDone.get() && !isCancelled(cancel) && System.nanoTime() < awaitDeadline) {
                if (firstByte.await(100L, TimeUnit.MILLISECONDS)) {
                    break;
                }
            }
            long sampleDeadline = System.nanoTime() + (DL_CAP_MS + 600L) * 1_000_000L;
            while (!dlDone.get() && !isCancelled(cancel)
                    && prim.size() < MAX_LOADED_SAMPLES
                    && System.nanoTime() < sampleDeadline) {
                long iterStart = System.nanoTime();
                if (primaryAddr != null && !dlDone.get() && !isCancelled(cancel)) {
                    int ms = tcpConnectMs(primaryAddr, primaryPort, TCP_TIMEOUT_MS);
                    if (ms > 0) prim.add(ms);
                }
                if (secondaryAddr != null && !dlDone.get() && !isCancelled(cancel) && sec.size() < 6) {
                    int ms = tcpConnectMs(secondaryAddr, secondaryPort, TCP_TIMEOUT_MS);
                    if (ms > 0) sec.add(ms);
                }
                long fb = firstByteNs.get();
                if (prim.size() >= MIN_LOADED_SAMPLES_FAST_EXIT
                        && fb > 0
                        && (System.nanoTime() - fb) >= 2_500_000_000L) {
                    stopDl.set(true);
                    break;
                }
                long spentMs = (System.nanoTime() - iterStart) / 1_000_000L;
                long sleepMs = PROBE_INTERVAL_MS - spentMs;
                if (sleepMs > 15 && !dlDone.get() && !isCancelled(cancel)) {
                    try { Thread.sleep(sleepMs); } catch (InterruptedException ignored) { break; }
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally {
            stopDl.set(true);
            HttpURLConnection c = connRef.get();
            if ((isCancelled(cancel) || !dlDone.get()) && c != null) {
                try { c.disconnect(); } catch (Exception ignored) {}
            }
            try {
                fut.get(1200L, TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
                if (c != null) {
                    try { c.disconnect(); } catch (Exception ignored2) {}
                }
                fut.cancel(true);
            }
            exec.shutdownNow();
        }

        double mbps = -1;
        long bytes = totalBytes.get();
        long fb = firstByteNs.get();
        long lb = lastByteNs.get();
        if (bytes > 0 && fb > 0) {
            double activeSec = Math.max(0.05, (Math.max(lb, fb) - fb) / 1_000_000_000.0);
            mbps = (bytes * 8.0) / (activeSec * 1_000_000.0);
        }
        LoadPhaseResult res = new LoadPhaseResult(mbps, bytes);
        res.primarySamples.addAll(prim);
        res.secondarySamples.addAll(sec);
        return res;
    }

    private static Result cancelledResult(boolean vpnOn, long elapsedMs) {
        return new Result(vpnOn, true, -1, -1, -1, "", -1, -1, 0,
                -1, "", -1, -1, 0, -1, -1, -1, -1,
                "-", "-", "-", SIDE_INCONCLUSIVE, "Cancelled by user", elapsedMs);
    }

    private static InetAddress resolveSafe(String host) {
        try {
            InetAddress addr = InetAddress.getByName(host);
            if (NetworkProber.isIranPoisonedIp(addr.getHostAddress(), false)) return null;
            return addr;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int tcpConnectMs(InetAddress addr, int port, int timeoutMs) {
        Socket s = null;
        try {
            s = new Socket();
            s.setTcpNoDelay(true);
            long t0 = System.nanoTime();
            s.connect(new InetSocketAddress(addr, port), timeoutMs);
            return (int) Math.max(1, (System.nanoTime() - t0) / 1_000_000L);
        } catch (Exception ignored) {
            return -1;
        } finally {
            if (s != null) {
                try { s.close(); } catch (Exception ignored) {}
            }
        }
    }

    private static int deltaIfValid(int idleMs, int loadedMs) {
        if (idleMs <= 0 || loadedMs <= 0) return -1;
        return Math.max(0, loadedMs - idleMs);
    }

    private static int maxValid(int a, int b) {
        if (a < 0) return b;
        if (b < 0) return a;
        return Math.max(a, b);
    }

    private static int medianInt(List<Integer> vals) {
        if (vals == null || vals.isEmpty()) return -1;
        List<Integer> c = new ArrayList<>(vals);
        Collections.sort(c);
        int n = c.size();
        if (n % 2 == 1) return c.get(n / 2);
        return Math.round((c.get(n / 2 - 1) + c.get(n / 2)) / 2f);
    }

    private static String fmtMs(int ms) {
        return ms > 0 ? (ms + " ms") : "N/A";
    }

    private static String fmtDelta(int d) {
        if (d < 0) return "N/A";
        return (d >= 0 ? "+" : "") + d + "ms";
    }

    private static String extractHostSafe(String urlStr) {
        try {
            return new URL(urlStr).getHost();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static boolean isCancelled(AtomicBoolean cancel) {
        return cancel != null && cancel.get();
    }

    private static long elapsedMs(long t0) {
        return Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
    }
}
