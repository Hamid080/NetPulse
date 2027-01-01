package com.netpulse.monitor;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.RouteInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * On-demand, zero-dependency network diagnostics suite tailored for Iran & restricted networks.
 * Covers 3-Way Fault Attribution, DNS & Encrypted DNS (DoH/DoT), DPI & Mid-Stream Stall,
 * VPN & UDP/QUIC Readiness, Smart Speedtest (Domestic vs Intl, 1-Stream vs 4-Stream),
 * and Offline HTML Report export with IP redaction.
 */
public final class DiagnosticEngine {

    public static final String USER_AGENT = "NetPulse/4.0";
    private static final int CONNECT_TIMEOUT_MS = 3500;
    private static final int READ_TIMEOUT_MS = 4500;
    private static final int QUIC_TIMEOUT_MS = 2200;
    private static final int STALL_TARGET_BYTES = 524_288; // 512 KB
    private static final Pattern IPV4_FINDER = Pattern.compile("\\b(\\d{1,3}\\.\\d{1,3})\\.(\\d{1,3}\\.\\d{1,3})\\b");

    public static final class ModuleResult {
        public final String key;
        public final String title;
        public final String status; // OK, WARN, FAIL, INFO
        public final String headline;
        public final String details;
        public final long elapsedMs;

        public ModuleResult(String key, String title, String status, String headline, String details, long elapsedMs) {
            this.key = key;
            this.title = title;
            this.status = status;
            this.headline = headline;
            this.details = details;
            this.elapsedMs = elapsedMs;
        }
    }

    public static final class FullReport {
        public final long timestampMs;
        public final String transport;
        public final boolean redacted;
        public final boolean hideUrls;
        public final String verdictHeader;
        public final List<ModuleResult> modules;

        public FullReport(long timestampMs, String transport, boolean redacted, List<ModuleResult> modules) {
            this(timestampMs, transport, redacted, true, "", modules);
        }

        public FullReport(long timestampMs, String transport, boolean redacted, boolean hideUrls,
                          String verdictHeader, List<ModuleResult> modules) {
            this.timestampMs = timestampMs;
            this.transport = transport;
            this.redacted = redacted;
            this.hideUrls = hideUrls;
            this.verdictHeader = verdictHeader != null ? verdictHeader : "";
            this.modules = modules;
        }
    }

    public static final class TransferResult {
        public final double mbps;       // -1 if failed (TTFB-excluded active body transfer)
        public final int avgTtfbMs;     // -1 if failed
        public final long bytes;
        public final double activeSec;
        public final double bucketCv;   // -1 if < 3 250ms buckets

        public TransferResult(double mbps, int avgTtfbMs, long bytes, double activeSec) {
            this(mbps, avgTtfbMs, bytes, activeSec, -1.0);
        }

        public TransferResult(double mbps, int avgTtfbMs, long bytes, double activeSec, double bucketCv) {
            this.mbps = mbps;
            this.avgTtfbMs = avgTtfbMs;
            this.bytes = bytes;
            this.activeSec = activeSec;
            this.bucketCv = bucketCv;
        }
    }

    public static final class SpeedTestResult {
        public final double singleMbps;
        public final int singleTtfbMs;
        public final double multiMbps;
        public final int multiAvgTtfbMs;
        public final int irRttMs;
        public final int intlRttMs;
        public final ModuleResult module;

        public SpeedTestResult(double singleMbps, int singleTtfbMs, double multiMbps, int multiAvgTtfbMs,
                               int irRttMs, int intlRttMs, ModuleResult module) {
            this.singleMbps = singleMbps;
            this.singleTtfbMs = singleTtfbMs;
            this.multiMbps = multiMbps;
            this.multiAvgTtfbMs = multiAvgTtfbMs;
            this.irRttMs = irRttMs;
            this.intlRttMs = intlRttMs;
            this.module = module;
        }
    }

    public static final class DomesticVsIntlResult {
        public final boolean vpnOn;
        public final double domesticMbps;
        public final String domesticSource;
        public final int domesticRttMs;
        public final int domesticRttSpreadMs; // -1 if < 2 samples
        public final double domesticCv;       // -1 if unavailable
        public final double intlCfMbps;
        public final double intlCfCv;         // -1 if unavailable
        public final double intlAltMbps;
        public final String intlAltSource;
        public final double intlAltCv;        // -1 if unavailable
        public final int intlOvhRttMs;        // -1 if not tested
        public final double intlThirdMbps;    // Fastly/Debian 3rd unrelated intl target (-1 if failed/not tested)
        public final String intlThirdSource;
        public final double intlThirdCv;      // -1 if unavailable
        public final boolean intlThirdAttempted;
        public final int intlRttMs;           // Cloudflare RTT (-1 if failed/not tested)
        public final int googleRttMs;         // Google gstatic RTT (-1 if not tested, 0 if failed)
        public final ModuleResult module;

        public DomesticVsIntlResult(boolean vpnOn, double domesticMbps, String domesticSource, int domesticRttMs,
                                    double intlCfMbps, double intlAltMbps, String intlAltSource, int intlRttMs,
                                    ModuleResult module) {
            this(vpnOn, domesticMbps, domesticSource, domesticRttMs, -1, -1.0,
                    intlCfMbps, -1.0, intlAltMbps, intlAltSource, -1.0, -1,
                    -1.0, "", -1.0, false, intlRttMs, -1, module);
        }

        public DomesticVsIntlResult(boolean vpnOn, double domesticMbps, String domesticSource,
                                    int domesticRttMs, int domesticRttSpreadMs, double domesticCv,
                                    double intlCfMbps, double intlCfCv,
                                    double intlAltMbps, String intlAltSource, double intlAltCv, int intlOvhRttMs,
                                    double intlThirdMbps, String intlThirdSource, double intlThirdCv, boolean intlThirdAttempted,
                                    int intlRttMs, int googleRttMs, ModuleResult module) {
            this.vpnOn = vpnOn;
            this.domesticMbps = domesticMbps;
            this.domesticSource = domesticSource != null ? domesticSource : "";
            this.domesticRttMs = domesticRttMs;
            this.domesticRttSpreadMs = domesticRttSpreadMs;
            this.domesticCv = domesticCv;
            this.intlCfMbps = intlCfMbps;
            this.intlCfCv = intlCfCv;
            this.intlAltMbps = intlAltMbps;
            this.intlAltSource = intlAltSource != null ? intlAltSource : "";
            this.intlAltCv = intlAltCv;
            this.intlOvhRttMs = intlOvhRttMs;
            this.intlThirdMbps = intlThirdMbps;
            this.intlThirdSource = intlThirdSource != null ? intlThirdSource : "";
            this.intlThirdCv = intlThirdCv;
            this.intlThirdAttempted = intlThirdAttempted;
            this.intlRttMs = intlRttMs;
            this.googleRttMs = googleRttMs;
            this.module = module;
        }

        public double intlBestMbps() {
            double best = Math.max(intlCfMbps, intlAltMbps);
            if (intlThirdAttempted) best = Math.max(best, intlThirdMbps);
            return best;
        }

        public boolean isDomesticSlowOrUnstable() {
            return (domesticMbps > 0 && domesticMbps < 2.5)
                    || (domesticRttMs >= 250)
                    || (domesticCv >= 0.35)
                    || (domesticRttSpreadMs >= 120);
        }

        public boolean isDomesticFastAndClean() {
            return !vpnOn
                    && domesticMbps >= 4.0
                    && (domesticRttMs <= 0 || domesticRttMs < 180)
                    && (domesticCv < 0 || domesticCv < 0.30)
                    && (domesticRttSpreadMs < 0 || domesticRttSpreadMs < 100);
        }

        /** Counts unrelated international targets (Cloudflare, OVH, Fastly/Debian, Google RTT) that look degraded. */
        public int countDegradedIntlTargets() {
            int count = 0;
            if (isTargetDegraded(intlCfMbps, intlCfCv, intlRttMs, domesticMbps, domesticRttMs)) {
                count++;
            }
            if (isTargetDegraded(intlAltMbps, intlAltCv, intlOvhRttMs, domesticMbps, domesticRttMs)) {
                count++;
            }
            if (intlThirdAttempted && isTargetDegraded(intlThirdMbps, intlThirdCv, -1, domesticMbps, domesticRttMs)) {
                count++;
            }
            if (googleRttMs == 0 || (googleRttMs > 0 && isTlsHeadRttDegraded(googleRttMs, domesticRttMs))) {
                count++;
            }
            return count;
        }

        public int countTestedIntlTargets() {
            int n = 2; // Cloudflare + OVH
            if (intlThirdAttempted) n++;
            if (googleRttMs >= 0) n++;
            return n;
        }

        public List<String> describeDegradedIntlTargets() {
            List<String> out = new ArrayList<>();
            if (isTargetDegraded(intlCfMbps, intlCfCv, intlRttMs, domesticMbps, domesticRttMs)) {
                out.add(fmtTarget("Cloudflare", intlCfMbps, intlCfCv, intlRttMs));
            }
            if (isTargetDegraded(intlAltMbps, intlAltCv, intlOvhRttMs, domesticMbps, domesticRttMs)) {
                out.add(fmtTarget("OVH", intlAltMbps, intlAltCv, intlOvhRttMs));
            }
            if (intlThirdAttempted && isTargetDegraded(intlThirdMbps, intlThirdCv, -1, domesticMbps, domesticRttMs)) {
                out.add(fmtTarget("Debian/Fastly", intlThirdMbps, intlThirdCv, -1));
            }
            if (googleRttMs == 0) {
                out.add("Google FAIL");
            } else if (googleRttMs > 0 && isTlsHeadRttDegraded(googleRttMs, domesticRttMs)) {
                out.add("Google " + googleRttMs + "ms");
            }
            return out;
        }

        private static boolean isTlsHeadRttDegraded(int rttMs, int domRttMs) {
            if (rttMs <= 0) return false;
            // quickTlsHeadMs includes TCP + TLS + HTTP HEAD (~3 RTTs), so avoid flagging healthy 300-450ms EU links
            int floor = domRttMs > 0 ? Math.max(850, domRttMs * 4) : 850;
            return rttMs >= floor;
        }

        private static boolean isTargetDegraded(double mbps, double cv, int rttMs, double domMbps, int domRttMs) {
            if (mbps <= 0) return true;
            if (mbps < 2.5) return true;
            // Only apply domestic/intl ratio gap when intl is genuinely slow (< 8 Mbps), not healthy EU TLS on 100M IR fiber
            if (mbps < 8.0 && domMbps >= 4.0 && (domMbps / mbps) >= 2.2) return true;
            if (cv >= 0.35) return true;
            if (isTlsHeadRttDegraded(rttMs, domRttMs)) return true;
            return false;
        }

        private static String fmtTarget(String name, double mbps, double cv, int rttMs) {
            if (mbps <= 0) return name + " FAIL";
            StringBuilder s = new StringBuilder(name).append(' ').append(String.format(Locale.US, "%.1fM", mbps));
            if (cv >= 0.35) s.append(String.format(Locale.US, " CV%.0f%%", cv * 100.0));
            if (rttMs > 0) s.append(' ').append(rttMs).append("ms");
            return s.toString();
        }
    }

    private DiagnosticEngine() {}

    // -------------------------------------------------------------------------
    // 1. 3-WAY FAULT ATTRIBUTION (Gateway -> Domestic IR -> International)
    // -------------------------------------------------------------------------

    public static ModuleResult runFaultAttribution(Context ctx, boolean redact, AtomicBoolean cancel) {
        long t0 = System.nanoTime();
        StringBuilder sb = new StringBuilder();

        // Tier 1: Local Gateway / Router
        String gatewayIp = findDefaultGatewayIp(ctx);
        boolean gwReachable = false;
        int gwMs = -1;
        if (gatewayIp != null && !gatewayIp.isEmpty()) {
            long gt0 = System.nanoTime();
            try {
                InetAddress ga = InetAddress.getByName(gatewayIp);
                gwReachable = ga.isReachable(1200);
                if (!gwReachable) {
                    // Fallback: quick TCP connect to port 53 or 80 on router
                    int p53 = quickTcpMs(gatewayIp, 53, 800);
                    int p80 = p53 > 0 ? p53 : quickTcpMs(gatewayIp, 80, 800);
                    if (p80 > 0) {
                        gwReachable = true;
                        gwMs = p80;
                    }
                } else {
                    gwMs = (int) Math.max(1, (System.nanoTime() - gt0) / 1_000_000L);
                }
            } catch (Exception ignored) {}
        }
        String shownGw = gatewayIp == null ? "N/A" : (redact ? redactIp(gatewayIp) : gatewayIp);
        if (gatewayIp == null) {
            sb.append("Tier 1 Local Gateway : Not exposed (mobile/VPN)\n");
        } else if (gwReachable) {
            sb.append(String.format(Locale.US, "Tier 1 Local Gateway : OK (%s, %d ms)\n", shownGw, gwMs));
        } else {
            sb.append(String.format(Locale.US, "Tier 1 Local Gateway : No reply (%s)\n", shownGw));
        }

        if (isCancelled(cancel)) return cancelledResult("attribution", "3-Way Attribution", t0);

        // Tier 2: Domestic Iran clean HTTPS endpoints
        String[][] domesticTargets = new String[][]{
                {"Aparat", "www.aparat.com"},
                {"Digikala", "www.digikala.com"},
                {"Shaparak", "shaparak.ir"}
        };
        int domOk = 0;
        int domBestMs = Integer.MAX_VALUE;
        for (String[] dt : domesticTargets) {
            if (isCancelled(cancel)) return cancelledResult("attribution", "3-Way Attribution", t0);
            int ms = quickTlsHeadMs(dt[1], 443, 3000);
            if (ms > 0) {
                domOk++;
                if (ms < domBestMs) domBestMs = ms;
            }
            sb.append(String.format(Locale.US, "Tier 2 IR %-10s : %s\n", dt[0], ms > 0 ? ("OK (" + ms + " ms)") : "FAIL"));
        }

        // Tier 3: International HTTPS endpoints
        String[][] intlTargets = new String[][]{
                {"Cloudflare", "cp.cloudflare.com"},
                {"Google", "www.gstatic.com"},
                {"GitHub", "github.com"}
        };
        int intlOk = 0;
        int intlBestMs = Integer.MAX_VALUE;
        for (String[] it : intlTargets) {
            if (isCancelled(cancel)) return cancelledResult("attribution", "3-Way Attribution", t0);
            int ms = quickTlsHeadMs(it[1], 443, 3500);
            if (ms > 0) {
                intlOk++;
                if (ms < intlBestMs) intlBestMs = ms;
            }
            sb.append(String.format(Locale.US, "Tier 3 Intl %-8s : %s\n", it[0], ms > 0 ? ("OK (" + ms + " ms)") : "FAIL"));
        }

        String status;
        String headline;
        if (intlOk >= 2 && domOk >= 1) {
            status = "OK";
            headline = String.format(Locale.US, "Healthy path (IR %dms • Intl %dms)", domBestMs, intlBestMs);
        } else if (domOk >= 1 && intlOk == 0) {
            status = "FAIL";
            headline = "ISP / International Filtering (IR OK, Intl blocked)";
        } else if (domOk >= 1 && intlOk == 1) {
            status = "WARN";
            headline = "Partial International Disruption (IR OK, Intl degraded)";
        } else if (gatewayIp != null && !gwReachable && domOk == 0 && intlOk == 0) {
            status = "FAIL";
            headline = "Local Wi-Fi / Router Issue (Gateway unreachable)";
        } else if (domOk == 0 && intlOk >= 1) {
            status = "INFO";
            headline = "VPN / Foreign Route Active (Intl OK, IR unreachable)";
        } else {
            status = "FAIL";
            headline = "No Internet Access (Both IR and Intl failed)";
        }

        return new ModuleResult("attribution", "3-Way Fault Attribution", status, headline, sb.toString().trim(), elapsed(t0));
    }

    // -------------------------------------------------------------------------
    // 2. DNS & ENCRYPTED DNS LAB (System DNS + Bare-IP DoH + DoT 853)
    // -------------------------------------------------------------------------

    public static ModuleResult runDnsLab(boolean redact, AtomicBoolean cancel) {
        long t0 = System.nanoTime();
        StringBuilder sb = new StringBuilder();

        // A. System DNS Poisoning & SafeSearch Hijack Check
        String[] checkDomains = new String[]{"youtube.com", "telegram.org", "x.com", "github.com", "google.com"};
        int poisonedCount = 0;
        boolean safeSearchForced = false;

        sb.append("[System DNS]\n");
        for (String d : checkDomains) {
            if (isCancelled(cancel)) return cancelledResult("dns", "DNS & Encrypted DNS", t0);
            try {
                long dt0 = System.nanoTime();
                InetAddress addr = InetAddress.getByName(d);
                int ms = (int) Math.max(1, (System.nanoTime() - dt0) / 1_000_000L);
                String ip = addr.getHostAddress();
                boolean sinkhole = NetworkProber.isIranPoisonedIp(ip, false);
                boolean forcedSafe = "google.com".equals(d) && "216.239.38.120".equals(ip);
                if (sinkhole) poisonedCount++;
                if (forcedSafe) safeSearchForced = true;
                String tag = sinkhole ? "POISONED" : (forcedSafe ? "SAFE-SEARCH HIJACK" : "CLEAN");
                String shownIp = redact && !sinkhole && !forcedSafe ? redactIp(ip) : ip;
                sb.append(String.format(Locale.US, "  %-13s -> %-15s [%s, %dms]\n", d, shownIp, tag, ms));
            } catch (Exception e) {
                sb.append(String.format(Locale.US, "  %-13s -> FAIL (%s)\n", d, shortErr(e)));
            }
        }

        // B. Bare-IP DoH (RFC 8484 POST application/dns-message)
        sb.append("\n[Encrypted DoH (Bare-IP)]\n");
        String[][] dohServers = new String[][]{
                {"Quad9", "https://9.9.9.9/dns-query"},
                {"Google", "https://8.8.8.8/dns-query"},
                {"AdGuard", "https://94.140.14.14/dns-query"},
                {"Cloudflare", "https://1.1.1.1/dns-query"}
        };
        List<String> workingDoh = new ArrayList<>();
        for (String[] ds : dohServers) {
            if (isCancelled(cancel)) return cancelledResult("dns", "DNS & Encrypted DNS", t0);
            int ms = probeDohRfc8484(ds[1]);
            if (ms > 0) {
                workingDoh.add(ds[0] + " (" + ms + "ms)");
                sb.append(String.format(Locale.US, "  %-11s : OK (%d ms)\n", ds[0], ms));
            } else {
                sb.append(String.format(Locale.US, "  %-11s : BLOCKED / TIMEOUT\n", ds[0]));
            }
        }

        // C. DNS-over-TLS (Port 853)
        sb.append("\n[DNS-over-TLS (Port 853)]\n");
        String[][] dotServers = new String[][]{
                {"Cloudflare", "1.1.1.1", "cloudflare-dns.com"},
                {"Google", "8.8.8.8", "dns.google"},
                {"Quad9", "9.9.9.9", "dns.quad9.net"}
        };
        int dotOk = 0;
        for (String[] ts : dotServers) {
            if (isCancelled(cancel)) return cancelledResult("dns", "DNS & Encrypted DNS", t0);
            int ms = quickTlsHandshakeMs(ts[1], 853, ts[2], 2500);
            if (ms > 0) {
                dotOk++;
                sb.append(String.format(Locale.US, "  %-11s : OK (%d ms)\n", ts[0], ms));
            } else {
                sb.append(String.format(Locale.US, "  %-11s : BLOCKED\n", ts[0]));
            }
        }

        sb.append("\n[Recommendation]\n");
        if (!workingDoh.isEmpty()) {
            sb.append("  Best working DoH: ").append(workingDoh.get(0));
            if (dotOk == 0) {
                sb.append(" (Private DNS / DoT 853 is blocked; use bare-IP DoH app)");
            }
        } else if (dotOk > 0) {
            sb.append("  DoT (Android Private DNS) works; bare-IP DoH is blocked.");
        } else {
            sb.append("  All tested encrypted DNS blocked — VPN tunnel required.");
        }

        String status;
        String headline;
        if (poisonedCount == 0 && !safeSearchForced && !workingDoh.isEmpty()) {
            status = "OK";
            headline = "Clean DNS • " + workingDoh.size() + "/4 DoH & " + dotOk + "/3 DoT open";
        } else if (!workingDoh.isEmpty()) {
            status = "WARN";
            headline = poisonedCount + " poisoned" + (safeSearchForced ? " + SafeSearch" : "") + " • Use " + workingDoh.get(0);
        } else {
            status = "FAIL";
            headline = "DNS hijacked & encrypted DNS blocked (" + poisonedCount + " poisoned)";
        }

        return new ModuleResult("dns", "DNS & Encrypted DNS Lab", status, headline, sb.toString().trim(), elapsed(t0));
    }

    // -------------------------------------------------------------------------
    // 3. DPI, SNI & MID-STREAM DOWNLOAD STALL (512 KB)
    // -------------------------------------------------------------------------

    public static ModuleResult runDpiAndStallCheck(AtomicBoolean cancel) {
        long t0 = System.nanoTime();
        StringBuilder sb = new StringBuilder();

        String[][] targets = new String[][]{
                {"Cloudflare", "cp.cloudflare.com", "/generate_204"},
                {"Google", "www.gstatic.com", "/generate_204"},
                {"GitHub", "github.com", "/"},
                {"Fastly/Debian", "deb.debian.org", "/debian/README"},
                {"Telegram API", "api.telegram.org", "/"}
        };

        int okCount = 0;
        int dpiResets = 0;
        sb.append("[TLS / SNI Stage Check]\n");
        for (String[] t : targets) {
            if (isCancelled(cancel)) return cancelledResult("dpi", "DPI & Download Stall", t0);
            String stage = classifyTlsStage(t[1], 443, t[2]);
            if (stage.startsWith("OK")) okCount++;
            if (stage.contains("DPI") || stage.contains("RESET")) dpiResets++;
            sb.append(String.format(Locale.US, "  %-14s : %s\n", t[0], stage));
        }

        // Mid-Stream 512 KB Stall Check (detects ~5KB / ~41KB / ~256KB stalls)
        sb.append("\n[Mid-Stream Download Stall (512 KB)]\n");
        String[][] stallUrls = new String[][]{
                {"Fastly/GitHub", "https://raw.githubusercontent.com/v7lthronyx1/filternet/main/README.md"},
                {"Fastly/Debian", "https://deb.debian.org/debian/ls-lR.gz"},
                {"Cloudflare", "https://speed.cloudflare.com/__down?bytes=524288"}
        };

        int stallCount = 0;
        int completedCount = 0;
        for (String[] su : stallUrls) {
            if (isCancelled(cancel)) return cancelledResult("dpi", "DPI & Download Stall", t0);
            StallResult sr = runStallProbe(su[1], STALL_TARGET_BYTES, cancel);
            if (sr.stalled) stallCount++;
            else if (sr.ok) completedCount++;
            sb.append(String.format(Locale.US, "  %-14s : %s\n", su[0], sr.summary));
        }

        String status;
        String headline;
        if (dpiResets == 0 && stallCount == 0 && okCount >= 4) {
            status = "OK";
            headline = String.format(Locale.US, "No DPI resets or mid-stream stalls (%d/5 TLS OK)", okCount);
        } else if (stallCount > 0) {
            status = "FAIL";
            headline = String.format(Locale.US, "Mid-stream download stall detected (%d stalled, %d DPI resets)", stallCount, dpiResets);
        } else if (dpiResets > 0 || okCount <= 2) {
            status = "WARN";
            headline = String.format(Locale.US, "SNI/TLS filtering detected (%d/5 OK, %d resets)", okCount, dpiResets);
        } else {
            status = "WARN";
            headline = String.format(Locale.US, "Partial filtering (%d/5 TLS OK, %d/3 downloads OK)", okCount, completedCount);
        }

        return new ModuleResult("dpi", "DPI & Mid-Stream Stall", status, headline, sb.toString().trim(), elapsed(t0));
    }

    // -------------------------------------------------------------------------
    // 4. VPN & PROTOCOL READINESS (UDP/QUIC 443, DoQ 853, Sequential Ports, Exit IP)
    // -------------------------------------------------------------------------

    public static ModuleResult runVpnReadiness(boolean redact, AtomicBoolean cancel) {
        long t0 = System.nanoTime();
        StringBuilder sb = new StringBuilder();

        // A. Real RFC 9000 QUIC Initial probe over UDP/443 & UDP/853
        sb.append("[UDP / QUIC & DoQ]\n");
        int qCf = probeQuicInitial("1.1.1.1", 443);
        sb.append(String.format(Locale.US, "  QUIC 1.1.1.1:443 : %s\n", qCf > 0 ? ("OPEN (" + qCf + " ms)") : "BLOCKED / DROPPED"));
        if (isCancelled(cancel)) return cancelledResult("vpn", "VPN & Protocol Readiness", t0);

        int qGg = probeQuicInitial("8.8.8.8", 443);
        sb.append(String.format(Locale.US, "  QUIC 8.8.8.8:443 : %s\n", qGg > 0 ? ("OPEN (" + qGg + " ms)") : "BLOCKED / DROPPED"));
        if (isCancelled(cancel)) return cancelledResult("vpn", "VPN & Protocol Readiness", t0);

        int doq = probeQuicInitial("94.140.14.14", 853);
        sb.append(String.format(Locale.US, "  DoQ  AdGuard:853 : %s\n", doq > 0 ? ("OPEN (" + doq + " ms)") : "BLOCKED / DROPPED"));

        boolean quicOpen = (qCf > 0 || qGg > 0);

        // B. Sequential TCP Port Check (avoids parallel burst false timeouts)
        sb.append("\n[Common VPN Ports (Sequential)]\n");
        int[] ports = new int[]{443, 8443, 2053, 80};
        int openPorts = 0;
        for (int p : ports) {
            if (isCancelled(cancel)) return cancelledResult("vpn", "VPN & Protocol Readiness", t0);
            int ms = quickTcpMs("1.1.1.1", p, 2000);
            if (ms > 0) openPorts++;
            sb.append(String.format(Locale.US, "  TCP/%-4d         : %s\n", p, ms > 0 ? ("OPEN (" + ms + " ms)") : "CLOSED / FILTERED"));
        }

        // C. Exit IP & VPN Status
        if (isCancelled(cancel)) return cancelledResult("vpn", "VPN & Protocol Readiness", t0);
        sb.append("\n[Exit IP & Tunnel]\n");
        String ipInfo = NetworkProber.checkPublicIpAndVpn();
        if (redact) {
            ipInfo = redactTextIps(ipInfo);
        }
        for (String line : ipInfo.split("\n")) {
            sb.append("  ").append(line).append("\n");
        }

        sb.append("\n[Protocol Advice]\n");
        if (quicOpen) {
            sb.append("  UDP/QUIC is open — WireGuard, Hysteria2, TUIC & VLESS Reality all viable.");
        } else if (openPorts >= 2) {
            sb.append("  UDP/443 (QUIC) is blocked — Hysteria2/TUIC on 443 may fail; try WireGuard LWO / UDP-over-TCP (e.g. Mullvad) or TCP VLESS Reality + Fragment.");
        } else {
            sb.append("  Heavy port & UDP restriction — use CDN/WebSocket or TLS Fragment on TCP/443.");
        }

        String status = quicOpen ? "OK" : (openPorts >= 1 ? "WARN" : "FAIL");
        String headline = quicOpen
                ? String.format(Locale.US, "UDP/QUIC Open • %d/4 TCP ports open", openPorts)
                : String.format(Locale.US, "UDP/QUIC Blocked • Use TCP VPN (%d/4 TCP ports open)", openPorts);

        return new ModuleResult("vpn", "VPN & Protocol Readiness", status, headline, sb.toString().trim(), elapsed(t0));
    }

    // -------------------------------------------------------------------------
    // 5. SMART SPEEDTEST (1-Stream vs 4-Stream — TTFB-Excluded Timing Fix)
    // -------------------------------------------------------------------------

    public static ModuleResult runSmartSpeedTest(AtomicBoolean cancel) {
        return runSmartSpeedTestDetailed(cancel).module;
    }

    public static SpeedTestResult runSmartSpeedTestDetailed(AtomicBoolean cancel) {
        long t0 = System.nanoTime();
        StringBuilder sb = new StringBuilder();

        // A. Single-stream International (3 MB cap, max 8s, TTFB-excluded active transfer)
        TransferResult single = measureDownloadDetailed("https://speed.cloudflare.com/__down?bytes=3145728",
                3 * 1024 * 1024, 8000, false, cancel);
        if (isCancelled(cancel)) {
            return new SpeedTestResult(-1, -1, -1, -1, -1, -1, cancelledResult("speed", "Smart Speedtest", t0));
        }

        // B. 4-Stream Parallel International (4 x 2 MB = 8 MB cap, max 9s, TTFB-excluded active transfer)
        TransferResult multi = measureMultiStreamDetailed("https://speed.cloudflare.com/__down?bytes=2097152",
                4, 2 * 1024 * 1024, 9000, cancel);
        if (isCancelled(cancel)) {
            return new SpeedTestResult(single.mbps, single.avgTtfbMs, -1, -1, -1, -1,
                    cancelledResult("speed", "Smart Speedtest", t0));
        }

        // C. Quick RTT reference (use Domestic vs Intl DL module for bounded IR throughput)
        int irRtt = quickTlsHeadMs("www.aparat.com", 443, 3000);
        int intlRtt = quickTlsHeadMs("cp.cloudflare.com", 443, 3500);

        sb.append(String.format(Locale.US, "Intl 1-Stream DL : %s\n",
                single.mbps > 0 ? String.format(Locale.US, "%.2f Mbps (%.2f MB/s, TTFB %dms)",
                        single.mbps, single.mbps / 8.0, Math.max(0, single.avgTtfbMs)) : "FAIL"));
        sb.append(String.format(Locale.US, "Intl 4-Stream DL : %s\n",
                multi.mbps > 0 ? String.format(Locale.US, "%.2f Mbps (%.2f MB/s, avg TTFB %dms)",
                        multi.mbps, multi.mbps / 8.0, Math.max(0, multi.avgTtfbMs)) : "FAIL"));
        sb.append(String.format(Locale.US, "Domestic IR RTT  : %s\n", irRtt > 0 ? (irRtt + " ms (aparat.com)") : "N/A"));
        sb.append(String.format(Locale.US, "International RTT: %s\n", intlRtt > 0 ? (intlRtt + " ms (cloudflare)") : "FAIL"));
        sb.append("Timing Mode      : Active body transfer (TTFB excluded on BOTH 1v4)\n");

        String status;
        String headline;
        if (single.mbps <= 0 && multi.mbps <= 0) {
            status = "FAIL";
            headline = "International download failed (blocked or offline)";
        } else if (multi.mbps > 1.5 && single.mbps > 0) {
            double ratio = (single.mbps / multi.mbps) * 100.0;
            sb.append(String.format(Locale.US, "Single/Multi Ratio: %.0f%%\n", ratio));
            if (ratio < 70.0) {
                status = "WARN";
                headline = String.format(Locale.US, "Per-flow throttling (%.1f vs %.1f Mbps, %.0f%%)",
                        single.mbps, multi.mbps, ratio);
                sb.append("\nNote: Single connection is capped below 70% of 4-stream active capacity (per-flow throttling).");
            } else {
                status = "OK";
                headline = String.format(Locale.US, "Clean throughput (%.1f Mbps 1-stream • %.1f Mbps 4-stream)",
                        single.mbps, multi.mbps);
            }
        } else {
            status = single.mbps >= 2.0 ? "OK" : "WARN";
            headline = String.format(Locale.US, "Intl DL: %.2f Mbps", Math.max(single.mbps, multi.mbps));
        }

        ModuleResult mr = new ModuleResult("speed", "Smart Speedtest (1 vs 4 Stream)",
                status, headline, sb.toString().trim(), elapsed(t0));
        return new SpeedTestResult(single.mbps, single.avgTtfbMs, multi.mbps, multi.avgTtfbMs, irRtt, intlRtt, mr);
    }

    // -------------------------------------------------------------------------
    // 5b. DOMESTIC IR vs INTERNATIONAL THROUGHPUT (Bounded DL + VPN Guardrail)
    // -------------------------------------------------------------------------

    public static DomesticVsIntlResult runDomesticVsIntl(Context ctx, AtomicBoolean cancel) {
        long t0 = System.nanoTime();
        String transport = NetworkProber.detectTransport(ctx);
        boolean vpnOn = transport.contains("VPN");

        // A. Domestic IR bounded download (2 MB Range, max 5s) using editable mirror list
        List<String> irUrls = Prefs.getDomesticDlUrls(ctx);
        double domMbps = -1;
        double domCv = -1;
        String domSource = "None";
        for (String url : irUrls) {
            if (isCancelled(cancel)) break;
            TransferResult tr = measureDownloadDetailed(url, 2 * 1024 * 1024, 5000, true, cancel);
            if (tr.mbps > 0 && tr.bytes >= 64 * 1024) {
                domMbps = tr.mbps;
                domCv = tr.bucketCv;
                domSource = extractHostSafe(url);
                break;
            }
        }
        // Two quick domestic RTT samples to detect local RTT instability / spread
        int domRtt1 = quickTlsHeadMs("www.aparat.com", 443, 3000);
        int domRtt2 = isCancelled(cancel) ? -1 : quickTlsHeadMs("www.aparat.com", 443, 3000);
        int domRtt;
        int domRttSpread = -1;
        if (domRtt1 > 0 && domRtt2 > 0) {
            domRtt = Math.min(domRtt1, domRtt2);
            domRttSpread = Math.abs(domRtt1 - domRtt2);
        } else {
            domRtt = Math.max(domRtt1, domRtt2);
        }
        if (isCancelled(cancel)) {
            return new DomesticVsIntlResult(vpnOn, domMbps, domSource, domRtt, domRttSpread, domCv,
                    -1, -1, -1, "", -1, -1, -1, "", -1, false, -1, -1,
                    cancelledResult("dom_intl", "Domestic vs Intl DL", t0));
        }

        // B. International Primary (Cloudflare 2 MB, max 6s)
        TransferResult intlCf = measureDownloadDetailed("https://speed.cloudflare.com/__down?bytes=2097152",
                2 * 1024 * 1024, 6000, false, cancel);
        if (isCancelled(cancel)) {
            return new DomesticVsIntlResult(vpnOn, domMbps, domSource, domRtt, domRttSpread, domCv,
                    intlCf.mbps, intlCf.bucketCv, -1, "", -1, -1, -1, "", -1, false, -1, -1,
                    cancelledResult("dom_intl", "Domestic vs Intl DL", t0));
        }

        // C. Secondary Foreign Fallback (OVH 2 MB Range, max 6s — confirms not just Cloudflare edge congestion)
        TransferResult intlAlt = measureDownloadDetailed("https://proof.ovh.net/files/10Mb.dat",
                2 * 1024 * 1024, 6000, true, cancel);
        if (isCancelled(cancel)) {
            return new DomesticVsIntlResult(vpnOn, domMbps, domSource, domRtt, domRttSpread, domCv,
                    intlCf.mbps, intlCf.bucketCv, intlAlt.mbps, "proof.ovh.net", intlAlt.bucketCv, -1,
                    -1, "", -1, false, -1, -1,
                    cancelledResult("dom_intl", "Domestic vs Intl DL", t0));
        }

        // D. Third unrelated international target (Fastly/Debian 1 MB Range, max 5s)
        TransferResult intlThird = measureDownloadDetailed("https://deb.debian.org/debian/ls-lR.gz",
                1024 * 1024, 5000, true, cancel);
        if (isCancelled(cancel)) {
            return new DomesticVsIntlResult(vpnOn, domMbps, domSource, domRtt, domRttSpread, domCv,
                    intlCf.mbps, intlCf.bucketCv, intlAlt.mbps, "proof.ovh.net", intlAlt.bucketCv, -1,
                    intlThird.mbps, "deb.debian.org", intlThird.bucketCv, true, -1, -1,
                    cancelledResult("dom_intl", "Domestic vs Intl DL", t0));
        }

        // E. Unrelated international RTT checks (Cloudflare, OVH, Google gstatic)
        int intlCfRtt = quickTlsHeadMs("cp.cloudflare.com", 443, 3500);
        int intlOvhRtt = isCancelled(cancel) ? -1 : quickTlsHeadMs("proof.ovh.net", 443, 3500);
        int googleRttRaw = isCancelled(cancel) ? -1 : quickTlsHeadMs("www.gstatic.com", 443, 3500);
        int googleRtt = isCancelled(cancel) ? -1 : (googleRttRaw > 0 ? googleRttRaw : 0);

        if (isCancelled(cancel)) {
            return new DomesticVsIntlResult(vpnOn, domMbps, domSource, domRtt, domRttSpread, domCv,
                    intlCf.mbps, intlCf.bucketCv, intlAlt.mbps, "proof.ovh.net", intlAlt.bucketCv, intlOvhRtt,
                    intlThird.mbps, "deb.debian.org", intlThird.bucketCv, true, intlCfRtt, googleRtt,
                    cancelledResult("dom_intl", "Domestic vs Intl DL", t0));
        }

        DomesticVsIntlResult provisional = new DomesticVsIntlResult(
                vpnOn, domMbps, domSource, domRtt, domRttSpread, domCv,
                intlCf.mbps, intlCf.bucketCv, intlAlt.mbps, "proof.ovh.net", intlAlt.bucketCv, intlOvhRtt,
                intlThird.mbps, "deb.debian.org", intlThird.bucketCv, true, intlCfRtt, googleRtt, null);

        StringBuilder sb = new StringBuilder();
        sb.append("Transport        : ").append(transport).append('\n');
        if (vpnOn) {
            sb.append("VPN Guardrail    : ACTIVE — domestic mirror may route via VPN exit (skip IR attribution)\n");
        }
        sb.append(String.format(Locale.US, "Domestic IR DL   : %s\n",
                domMbps > 0 ? String.format(Locale.US, "%.2f Mbps (%s%s)", domMbps, domSource,
                        domCv >= 0 ? String.format(Locale.US, ", CV %.0f%%", domCv * 100.0) : "")
                        : "FAIL (all IR mirrors failed)"));
        sb.append(String.format(Locale.US, "Domestic IR RTT  : %s\n",
                domRtt > 0 ? (domRtt + " ms" + (domRttSpread >= 0 ? (" (spread " + domRttSpread + "ms)") : "")) : "N/A"));
        sb.append(String.format(Locale.US, "Intl Cloudflare  : %s\n",
                intlCf.mbps > 0 ? String.format(Locale.US, "%.2f Mbps (TTFB %dms%s)",
                        intlCf.mbps, Math.max(0, intlCf.avgTtfbMs),
                        intlCf.bucketCv >= 0 ? String.format(Locale.US, ", CV %.0f%%", intlCf.bucketCv * 100.0) : "")
                        : "FAIL"));
        sb.append(String.format(Locale.US, "Intl OVH (alt)   : %s\n",
                intlAlt.mbps > 0 ? String.format(Locale.US, "%.2f Mbps (TTFB %dms%s)",
                        intlAlt.mbps, Math.max(0, intlAlt.avgTtfbMs),
                        intlAlt.bucketCv >= 0 ? String.format(Locale.US, ", CV %.0f%%", intlAlt.bucketCv * 100.0) : "")
                        : "FAIL"));
        sb.append(String.format(Locale.US, "Intl Debian/Fst  : %s\n",
                intlThird.mbps > 0 ? String.format(Locale.US, "%.2f Mbps (TTFB %dms%s)",
                        intlThird.mbps, Math.max(0, intlThird.avgTtfbMs),
                        intlThird.bucketCv >= 0 ? String.format(Locale.US, ", CV %.0f%%", intlThird.bucketCv * 100.0) : "")
                        : "FAIL"));
        sb.append(String.format(Locale.US, "Intl RTTs        : CF %s · OVH %s · Google %s\n",
                intlCfRtt > 0 ? (intlCfRtt + "ms") : "FAIL",
                intlOvhRtt > 0 ? (intlOvhRtt + "ms") : "FAIL",
                googleRtt > 0 ? (googleRtt + "ms") : "FAIL"));

        double intlBest = provisional.intlBestMbps();
        int degradedIntl = provisional.countDegradedIntlTargets();
        int testedIntl = provisional.countTestedIntlTargets();
        String status;
        String headline;
        if (vpnOn) {
            status = intlBest > 0 ? "INFO" : "FAIL";
            headline = intlBest > 0
                    ? String.format(Locale.US, "Routed via VPN (IR %.1f · Intl %.1f Mbps — skip IR attribution)", Math.max(0, domMbps), intlBest)
                    : "International DL failed via VPN";
        } else if (domMbps > 4.0 && intlBest > 0 && intlBest < 10.0 && (domMbps / intlBest) >= 3.0) {
            double gap = domMbps / intlBest;
            status = "WARN";
            headline = String.format(Locale.US, "Large IR vs Intl gap: IR %.1f vs Intl %.1f Mbps (%.1f×)", domMbps, intlBest, gap);
            sb.append("\nNote: Domestic mirror is ≥3× faster than unrelated international targets — international egress is likely throttled or choked.");
        } else if (provisional.isDomesticFastAndClean() && degradedIntl >= 2) {
            status = "WARN";
            headline = String.format(Locale.US, "Intl egress choke signature (IR %.1fM clean, %d/%d intl targets degraded)",
                    domMbps, degradedIntl, testedIntl);
            sb.append("\nNote: Domestic IR stayed fast and clean while multiple unrelated international targets were simultaneously slow, wavy, or high-RTT.");
        } else if (domMbps > 2.0 && intlBest <= 0) {
            status = "FAIL";
            headline = String.format(Locale.US, "Domestic IR OK (%.1f Mbps) but Intl blocked/failed", domMbps);
        } else if (provisional.isDomesticSlowOrUnstable()) {
            status = "WARN";
            headline = String.format(Locale.US, "Domestic IR slow/unstable (%.1fM, RTT %dms) — local/radio issue likely",
                    Math.max(0, domMbps), Math.max(0, domRtt));
        } else if (domMbps <= 0 && intlBest > 0) {
            status = "INFO";
            headline = String.format(Locale.US, "Intl OK (%.1f Mbps) · IR mirror unavailable", intlBest);
        } else if (intlBest > 0) {
            status = "OK";
            headline = String.format(Locale.US, "Balanced path (IR %.1f • Intl %.1f Mbps)", Math.max(0, domMbps), intlBest);
        } else {
            status = "FAIL";
            headline = "Both domestic and international downloads failed";
        }

        ModuleResult mr = new ModuleResult("dom_intl", "Domestic vs Intl DL", status, headline, sb.toString().trim(), elapsed(t0));
        return new DomesticVsIntlResult(
                vpnOn, domMbps, domSource, domRtt, domRttSpread, domCv,
                intlCf.mbps, intlCf.bucketCv, intlAlt.mbps, "proof.ovh.net", intlAlt.bucketCv, intlOvhRtt,
                intlThird.mbps, "deb.debian.org", intlThird.bucketCv, true, intlCfRtt, googleRtt, mr);
    }

    // -------------------------------------------------------------------------
    // OFFLINE HTML REPORT EXPORTER (Self-Contained, Safe Escaping, IP Redaction)
    // -------------------------------------------------------------------------

    public static String buildHtmlReport(FullReport report) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US);
        fmt.setTimeZone(TimeZone.getDefault());
        String when = fmt.format(new Date(report.timestampMs));

        int ok = 0, warn = 0, fail = 0;
        for (ModuleResult m : report.modules) {
            if ("OK".equals(m.status)) ok++;
            else if ("WARN".equals(m.status)) warn++;
            else if ("FAIL".equals(m.status)) fail++;
        }

        StringBuilder h = new StringBuilder(4096);
        h.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">");
        h.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">");
        h.append("<title>NetPulse Diagnostic Report</title><style>");
        h.append("body{margin:0;background:#0b0f17;color:#f8fafc;font-family:-apple-system,Segoe UI,Roboto,sans-serif;padding:20px;line-height:1.5}");
        h.append(".wrap{max-width:860px;margin:0 auto}.hdr{background:#131b2e;border:1px solid #243249;border-radius:14px;padding:18px 20px;margin-bottom:16px}");
        h.append("h1{margin:0 0 6px;font-size:22px;color:#38bdf8}.meta{color:#94a3b8;font-size:13px}");
        h.append(".pills{display:flex;gap:8px;margin-top:12px;flex-wrap:wrap}.pill{padding:4px 10px;border-radius:999px;font-size:12px;font-weight:700}");
        h.append(".p-ok{background:#14532d;color:#4ade80}.p-warn{background:#713f12;color:#facc15}.p-fail{background:#7f1d1d;color:#f87171}.p-info{background:#1e293b;color:#38bdf8}");
        h.append(".card{background:#131b2e;border:1px solid #243249;border-radius:12px;padding:16px 18px;margin-bottom:12px}");
        h.append(".card-top{display:flex;justify-content:space-between;align-items:center;gap:10px;margin-bottom:6px}");
        h.append(".title{font-weight:700;font-size:15px}.hl{color:#cbd5e1;font-size:13.5px;margin-bottom:10px}");
        h.append("pre{margin:0;background:#0f172a;border:1px solid #1e293b;border-radius:8px;padding:12px;overflow-x:auto;font-family:ui-monospace,Consolas,monospace;font-size:12px;color:#e2e8f0;white-space:pre-wrap}");
        h.append(".foot{text-align:center;color:#64748b;font-size:12px;margin-top:18px}@media print{body{background:#fff;color:#0f172a}.hdr,.card,pre{background:#fff;border-color:#cbd5e1;color:#0f172a}}");
        h.append("</style></head><body><div class=\"wrap\"><div class=\"hdr\">");
        h.append("<h1>NetPulse Network Diagnostic Report</h1>");
        h.append("<div class=\"meta\">Time: ").append(escHtml(when))
                .append(" &bull; Network: ").append(escHtml(report.transport))
                .append(" &bull; Redact IP: ").append(report.redacted ? "ON" : "OFF")
                .append(" &bull; Hide URLs: ").append(report.hideUrls ? "ON" : "OFF").append("</div>");
        h.append("<div class=\"pills\">");
        h.append("<span class=\"pill p-ok\">OK: ").append(ok).append("</span>");
        h.append("<span class=\"pill p-warn\">WARN: ").append(warn).append("</span>");
        h.append("<span class=\"pill p-fail\">FAIL: ").append(fail).append("</span>");
        h.append("</div>");
        if (report.verdictHeader != null && !report.verdictHeader.isEmpty()) {
            h.append("<div style=\"margin-top:12px;padding:10px 12px;background:#0f172a;border:1px solid #38bdf8;border-radius:10px;font-size:13px;color:#e2e8f0;white-space:pre-line\"><strong>Verdict:</strong> ")
                    .append(escHtml(report.verdictHeader)).append("</div>");
        }
        h.append("</div>");

        for (ModuleResult m : report.modules) {
            String cls = "OK".equals(m.status) ? "p-ok" : ("WARN".equals(m.status) ? "p-warn" : ("FAIL".equals(m.status) ? "p-fail" : "p-info"));
            h.append("<div class=\"card\"><div class=\"card-top\">");
            h.append("<div class=\"title\">").append(escHtml(m.title)).append("</div>");
            h.append("<span class=\"pill ").append(cls).append("\">").append(escHtml(m.status)).append(" (").append(m.elapsedMs).append(" ms)</span>");
            h.append("</div><div class=\"hl\">").append(escHtml(m.headline)).append("</div>");
            h.append("<pre>").append(escHtml(m.details)).append("</pre></div>");
        }

        h.append("<div class=\"foot\">Generated offline by NetPulse • Print / Save as PDF supported</div>");
        h.append("</div></body></html>");
        return h.toString();
    }

    public static String exportHtmlToDownloads(Context ctx, FullReport report) throws Exception {
        SimpleDateFormat fnFmt = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US);
        fnFmt.setTimeZone(TimeZone.getDefault());
        String filename = "NetPulse-diag-" + fnFmt.format(new Date(report.timestampMs)) + ".html";
        byte[] bytes = buildHtmlReport(report).getBytes(StandardCharsets.UTF_8);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, filename);
            cv.put(MediaStore.Downloads.MIME_TYPE, "text/html");
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            ContentResolver cr = ctx.getContentResolver();
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("Could not create HTML file in Downloads");
            try (OutputStream os = cr.openOutputStream(uri)) {
                if (os == null) throw new Exception("Could not open Downloads stream");
                os.write(bytes);
                os.flush();
            }
            return "Downloads/" + filename;
        } else {
            File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) dir = ctx.getFilesDir();
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, filename);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(bytes);
                fos.flush();
            }
            return out.getAbsolutePath();
        }
    }

    public static String buildMarkdownReport(FullReport report) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US);
        fmt.setTimeZone(TimeZone.getDefault());
        String when = fmt.format(new Date(report.timestampMs));
        StringBuilder sb = new StringBuilder(2048);
        sb.append("# NetPulse v4.0 Diagnostic Report\n\n");
        sb.append("- **Time:** ").append(when).append('\n');
        sb.append("- **Network:** ").append(report.transport).append('\n');
        sb.append("- **Redact IP:** ").append(report.redacted ? "ON" : "OFF").append('\n');
        sb.append("- **Hide tested URLs:** ").append(report.hideUrls ? "ON" : "OFF").append("\n\n");
        if (report.verdictHeader != null && !report.verdictHeader.isEmpty()) {
            sb.append("## Verdict Summary\n\n");
            sb.append(report.verdictHeader).append("\n\n");
        }
        for (ModuleResult m : report.modules) {
            sb.append("## ").append(m.title).append(" — `").append(m.status).append("` (").append(m.elapsedMs).append(" ms)\n\n");
            sb.append("**").append(m.headline).append("**\n\n");
            if (m.details != null && !m.details.isEmpty()) {
                sb.append("```\n").append(m.details).append("\n```\n\n");
            }
        }
        sb.append("_Generated offline by NetPulse (100% local)_\n");
        return sb.toString();
    }

    public static String exportMarkdownToDownloads(Context ctx, FullReport report) throws Exception {
        SimpleDateFormat fnFmt = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US);
        fnFmt.setTimeZone(TimeZone.getDefault());
        String filename = "NetPulse-diag-" + fnFmt.format(new Date(report.timestampMs)) + ".md";
        byte[] bytes = buildMarkdownReport(report).getBytes(StandardCharsets.UTF_8);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, filename);
            cv.put(MediaStore.Downloads.MIME_TYPE, "text/markdown");
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            ContentResolver cr = ctx.getContentResolver();
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("Could not create Markdown file in Downloads");
            try (OutputStream os = cr.openOutputStream(uri)) {
                if (os == null) throw new Exception("Could not open Downloads stream");
                os.write(bytes);
                os.flush();
            }
            return "Downloads/" + filename;
        } else {
            File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) dir = ctx.getFilesDir();
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, filename);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(bytes);
                fos.flush();
            }
            return out.getAbsolutePath();
        }
    }

    // -------------------------------------------------------------------------
    // LOW-LEVEL NETWORK HELPERS (Pure Java Stdlib)
    // -------------------------------------------------------------------------

    private static String findDefaultGatewayIp(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return null;
            Network active = cm.getActiveNetwork();
            if (active == null) return null;
            LinkProperties lp = cm.getLinkProperties(active);
            if (lp == null) return null;
            for (RouteInfo ri : lp.getRoutes()) {
                if (ri.isDefaultRoute() && ri.getGateway() instanceof Inet4Address) {
                    String ip = ri.getGateway().getHostAddress();
                    if (ip != null && !ip.equals("0.0.0.0")) return ip;
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static int quickTcpMs(String hostOrIp, int port, int timeoutMs) {
        Socket s = null;
        try {
            s = new Socket();
            long t0 = System.nanoTime();
            s.connect(new InetSocketAddress(hostOrIp, port), timeoutMs);
            return (int) Math.max(1, (System.nanoTime() - t0) / 1_000_000L);
        } catch (Exception ignored) {
            return -1;
        } finally {
            closeQuietly(s);
        }
    }

    private static int quickTlsHandshakeMs(String ip, int port, String sni, int timeoutMs) {
        Socket raw = null;
        SSLSocket ssl = null;
        try {
            raw = new Socket();
            long t0 = System.nanoTime();
            raw.connect(new InetSocketAddress(ip, port), timeoutMs);
            raw.setSoTimeout(timeoutMs);
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            ssl = (SSLSocket) factory.createSocket(raw, sni, port, true);
            ssl.setSoTimeout(timeoutMs);
            try {
                SSLParameters params = ssl.getSSLParameters();
                params.setServerNames(Collections.singletonList(new SNIHostName(sni)));
                ssl.setSSLParameters(params);
            } catch (Exception ignored) {}
            ssl.startHandshake();
            return (int) Math.max(1, (System.nanoTime() - t0) / 1_000_000L);
        } catch (Exception ignored) {
            return -1;
        } finally {
            closeQuietly(ssl);
            closeQuietly(raw);
        }
    }

    private static int quickTlsHeadMs(String host, int port, int timeoutMs) {
        Socket raw = null;
        SSLSocket ssl = null;
        try {
            InetAddress addr = InetAddress.getByName(host);
            if (NetworkProber.isIranPoisonedIp(addr.getHostAddress(), false)) return -1;
            raw = new Socket();
            long t0 = System.nanoTime();
            raw.connect(new InetSocketAddress(addr, port), timeoutMs);
            raw.setSoTimeout(timeoutMs);
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            ssl = (SSLSocket) factory.createSocket(raw, host, port, true);
            ssl.setSoTimeout(timeoutMs);
            try {
                SSLParameters params = ssl.getSSLParameters();
                params.setServerNames(Collections.singletonList(new SNIHostName(host)));
                params.setEndpointIdentificationAlgorithm("HTTPS");
                ssl.setSSLParameters(params);
            } catch (Exception ignored) {}
            ssl.startHandshake();
            OutputStream out = ssl.getOutputStream();
            String req = "HEAD / HTTP/1.1\r\nHost: " + host + "\r\nUser-Agent: " + USER_AGENT + "\r\nConnection: close\r\n\r\n";
            out.write(req.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            byte[] buf = new byte[12];
            int n = ssl.getInputStream().read(buf);
            if (n > 0 && new String(buf, 0, n, StandardCharsets.US_ASCII).startsWith("HTTP/")) {
                return (int) Math.max(1, (System.nanoTime() - t0) / 1_000_000L);
            }
            return -1;
        } catch (Exception ignored) {
            return -1;
        } finally {
            closeQuietly(ssl);
            closeQuietly(raw);
        }
    }

    private static String classifyTlsStage(String host, int port, String path) {
        InetAddress addr;
        try {
            addr = InetAddress.getByName(host);
            if (NetworkProber.isIranPoisonedIp(addr.getHostAddress(), false)) {
                return "DNS_POISONED (" + addr.getHostAddress() + ")";
            }
        } catch (Exception e) {
            return "DNS_FAIL (" + shortErr(e) + ")";
        }

        Socket raw = null;
        SSLSocket ssl = null;
        boolean tcpOk = false;
        boolean tlsOk = false;
        try {
            raw = new Socket();
            long t0 = System.nanoTime();
            raw.connect(new InetSocketAddress(addr, port), CONNECT_TIMEOUT_MS);
            tcpOk = true;
            raw.setSoTimeout(READ_TIMEOUT_MS);

            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            ssl = (SSLSocket) factory.createSocket(raw, host, port, true);
            ssl.setSoTimeout(READ_TIMEOUT_MS);
            try {
                SSLParameters params = ssl.getSSLParameters();
                params.setServerNames(Collections.singletonList(new SNIHostName(host)));
                params.setEndpointIdentificationAlgorithm("HTTPS");
                ssl.setSSLParameters(params);
            } catch (Exception ignored) {}
            ssl.startHandshake();
            tlsOk = true;

            OutputStream out = ssl.getOutputStream();
            String req = "HEAD " + path + " HTTP/1.1\r\nHost: " + host + "\r\nUser-Agent: " + USER_AGENT + "\r\nConnection: close\r\n\r\n";
            out.write(req.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            byte[] buf = new byte[16];
            int n = ssl.getInputStream().read(buf);
            int ms = (int) Math.max(1, (System.nanoTime() - t0) / 1_000_000L);
            if (n > 0 && new String(buf, 0, n, StandardCharsets.US_ASCII).startsWith("HTTP/")) {
                return "OK (" + ms + " ms)";
            }
            return "HTTP_DPI_RESET (empty reply)";
        } catch (Exception e) {
            String m = shortErr(e).toLowerCase(Locale.US);
            if (!tcpOk) return "TCP_BLOCKED (" + shortErr(e) + ")";
            if (!tlsOk) {
                if (m.contains("reset") || m.contains("closed") || m.contains("eof")) {
                    return "TLS_DPI_RESET (SNI cut)";
                }
                return "TLS_FAIL (" + shortErr(e) + ")";
            }
            return "HTTP_DPI_RESET (" + shortErr(e) + ")";
        } finally {
            closeQuietly(ssl);
            closeQuietly(raw);
        }
    }

    /** RFC 8484 wire DNS query (A record for example.com) over HTTPS POST. */
    private static int probeDohRfc8484(String urlStr) {
        HttpURLConnection conn = null;
        try {
            byte[] wireQuery = buildDnsQueryExampleCom();
            long t0 = System.nanoTime();
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(CONNECT_TIMEOUT_MS);
            conn.setRequestProperty("Content-Type", "application/dns-message");
            conn.setRequestProperty("Accept", "application/dns-message");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(wireQuery);
                os.flush();
            }
            int code = conn.getResponseCode();
            if (code == 200) {
                byte[] resp = readBounded(conn.getInputStream(), 4096);
                if (resp.length >= 12) {
                    return (int) Math.max(1, (System.nanoTime() - t0) / 1_000_000L);
                }
            }
            return -1;
        } catch (Exception ignored) {
            return -1;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static byte[] buildDnsQueryExampleCom() {
        // Minimal RFC 1035 query: ID=0x1234, RD=1, QDCOUNT=1, QNAME=example.com, QTYPE=A, QCLASS=IN
        return new byte[]{
                0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                7, 'e', 'x', 'a', 'm', 'p', 'l', 'e',
                3, 'c', 'o', 'm', 0,
                0x00, 0x01, 0x00, 0x01
        };
    }

    /** Lightweight check: returns true if UDP/443 QUIC responds on Cloudflare or Google. */
    public static boolean isQuicOpen() {
        if (probeQuicInitial("1.1.1.1", 443) > 0) return true;
        return probeQuicInitial("8.8.8.8", 443) > 0;
    }

    /** Sends a 1200-byte RFC 9000 QUIC v1 Initial packet and checks for any QUIC server response. */
    private static int probeQuicInitial(String ip, int port) {
        DatagramSocket sock = null;
        try {
            sock = new DatagramSocket();
            sock.setSoTimeout(QUIC_TIMEOUT_MS);
            byte[] pkt = new byte[1200];
            SecureRandom rng = new SecureRandom();
            // Long Header (0xC0) + Fixed Bit (0x40) + Initial (0x00) => 0xC3 (with 4-byte PN)
            pkt[0] = (byte) 0xC3;
            // QUIC Version 1 (0x00000001) — using intentionally unknown version 0x0a0a0a0a triggers fast Version Negotiation
            pkt[1] = 0x0a; pkt[2] = 0x0a; pkt[3] = 0x0a; pkt[4] = 0x0a;
            // DCID len = 8
            pkt[5] = 8;
            byte[] dcid = new byte[8];
            rng.nextBytes(dcid);
            System.arraycopy(dcid, 0, pkt, 6, 8);
            // SCID len = 8
            pkt[14] = 8;
            byte[] scid = new byte[8];
            rng.nextBytes(scid);
            System.arraycopy(scid, 0, pkt, 15, 8);

            InetAddress dst = InetAddress.getByName(ip);
            DatagramPacket out = new DatagramPacket(pkt, pkt.length, dst, port);
            byte[] rx = new byte[1500];
            DatagramPacket in = new DatagramPacket(rx, rx.length);

            long t0 = System.nanoTime();
            sock.send(out);
            sock.receive(in);
            if (in.getLength() >= 7 && (rx[0] & 0x80) != 0) {
                return (int) Math.max(1, (System.nanoTime() - t0) / 1_000_000L);
            }
            return -1;
        } catch (Exception ignored) {
            return -1;
        } finally {
            if (sock != null) {
                try { sock.close(); } catch (Exception ignored) {}
            }
        }
    }

    private static final class StallResult {
        final boolean ok;
        final boolean stalled;
        final String summary;
        StallResult(boolean ok, boolean stalled, String summary) {
            this.ok = ok;
            this.stalled = stalled;
            this.summary = summary;
        }
    }

    private static StallResult runStallProbe(String urlStr, int targetBytes, AtomicBoolean cancel) {
        HttpURLConnection conn = null;
        long received = 0;
        long t0 = System.nanoTime();
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(3500);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Range", "bytes=0-" + (targetBytes - 1));
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) {
                return new StallResult(false, false, "HTTP " + code);
            }
            long expected = conn.getContentLengthLong();
            if (expected <= 0 || expected > targetBytes) expected = targetBytes;

            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    received += n;
                    if (received >= targetBytes || isCancelled(cancel)) break;
                    if ((System.nanoTime() - t0) > 8_000_000_000L) break;
                }
            }
            long ms = Math.max(1, (System.nanoTime() - t0) / 1_000_000L);
            if (received >= expected || received >= targetBytes) {
                return new StallResult(true, false, String.format(Locale.US, "OK (%d KB in %d ms)", received / 1024, ms));
            }
            if (received > 0) {
                String stage = received < 10_240 ? "early_5kb" : (received < 65_536 ? "mid_41kb" : "mid_256kb");
                return new StallResult(false, true, String.format(Locale.US, "STALLED at %d KB (%s)", received / 1024, stage));
            }
            return new StallResult(false, false, "EMPTY (0 bytes)");
        } catch (Exception e) {
            if (received > 0) {
                String stage = received < 10_240 ? "early_5kb" : (received < 65_536 ? "mid_41kb" : "mid_256kb");
                return new StallResult(false, true, String.format(Locale.US, "STALLED at %d KB (%s: %s)", received / 1024, stage, shortErr(e)));
            }
            return new StallResult(false, false, "FAIL (" + shortErr(e) + ")");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** TTFB-excluded active body transfer speed measurement for fair 1v4 comparisons. */
    public static TransferResult measureDownloadDetailed(String urlStr, int maxBytes, int maxMs, boolean useRange, AtomicBoolean cancel) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept-Encoding", "identity");
            if (useRange) {
                conn.setRequestProperty("Range", "bytes=0-" + (maxBytes - 1));
            }
            long tReq = System.nanoTime();
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) return new TransferResult(-1, -1, 0, 0);
            long total = 0;
            long startNs = 0;
            long lastNs = 0;
            int ttfbMs = -1;
            long limitNs = maxMs * 1_000_000L;
            long bucketNs = 250_000_000L;
            int maxBuckets = Math.max(4, (maxMs / 250) + 2);
            long[] bucketBytes = new long[maxBuckets];
            int curBucket = 0;
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) != -1) {
                    long now = System.nanoTime();
                    if (startNs == 0) {
                        startNs = now;
                        ttfbMs = (int) Math.max(1, (startNs - tReq) / 1_000_000L);
                    }
                    lastNs = now;
                    total += n;
                    int tb = (int) ((now - startNs) / bucketNs);
                    if (tb >= 0 && tb < maxBuckets) {
                        curBucket = Math.max(curBucket, tb);
                        bucketBytes[tb] += n;
                    }
                    if (total >= maxBytes || isCancelled(cancel)
                            || (now - startNs) > limitNs
                            || (now - tReq) > (limitNs + 5_000_000_000L)) break;
                }
            }
            if (total <= 0 || startNs == 0) return new TransferResult(-1, ttfbMs, 0, 0, -1.0);
            double sec = Math.max(0.05, (Math.max(lastNs, startNs) - startNs) / 1_000_000_000.0);
            double mbps = (total * 8.0) / (sec * 1_000_000.0);
            double cv = computeBucketCv(bucketBytes, curBucket + 1);
            return new TransferResult(mbps, ttfbMs, total, sec, cv);
        } catch (Exception ignored) {
            return new TransferResult(-1, -1, 0, 0, -1.0);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Computes coefficient of variation (stddev/mean) across completed 250ms buckets (drops partial tail). */
    public static double computeBucketCv(long[] bucketBytes, int activeCount) {
        if (bucketBytes == null) return -1.0;
        int fullCount = Math.min(bucketBytes.length, activeCount - 1);
        if (fullCount < 3) return -1.0;
        double sum = 0.0;
        for (int i = 0; i < fullCount; i++) {
            sum += bucketBytes[i];
        }
        double mean = sum / fullCount;
        if (mean <= 1024.0) return -1.0;
        double var = 0.0;
        for (int i = 0; i < fullCount; i++) {
            double d = bucketBytes[i] - mean;
            var += d * d;
        }
        return Math.sqrt(var / fullCount) / mean;
    }

    public static boolean isDefaultDomesticHost(String host) {
        if (host == null || host.trim().isEmpty()) return true;
        String h = host.trim().toLowerCase(Locale.US);
        for (String u : Prefs.DEFAULT_DOMESTIC_DL_URLS) {
            if (h.equals(extractHostSafe(u).toLowerCase(Locale.US))) return true;
        }
        return "none".equals(h) || "domestic mirror".equals(h);
    }

    public static String maskDomesticHostIfNeeded(String text, String domHost, boolean hideUrls) {
        if (!hideUrls || text == null || text.isEmpty() || domHost == null || domHost.isEmpty()) return text;
        if (isDefaultDomesticHost(domHost)) return text;
        return text.replaceAll("(?i)" + Pattern.quote(domHost), "Domestic Mirror");
    }

    /** Multi-stream parallel download measuring TTFB-excluded active transfer window (min first-byte to max last-byte). */
    public static TransferResult measureMultiStreamDetailed(String urlStr, int streams, int bytesPerStream, int maxMs, AtomicBoolean cancel) {
        ExecutorService pool = Executors.newFixedThreadPool(streams);
        try {
            List<Callable<long[]>> tasks = new ArrayList<>();
            for (int i = 0; i < streams; i++) {
                tasks.add(() -> downloadStreamTimed(urlStr, bytesPerStream, maxMs, cancel));
            }
            List<Future<long[]>> futures = pool.invokeAll(tasks);
            long totalBytes = 0;
            long minFirstByteNs = Long.MAX_VALUE;
            long maxLastByteNs = 0;
            long ttfbSum = 0;
            int ttfbCnt = 0;
            for (Future<long[]> f : futures) {
                try {
                    long[] st = f.get(); // [bytes, firstByteNs, lastByteNs, ttfbMs]
                    if (st[0] > 0 && st[1] > 0) {
                        totalBytes += st[0];
                        if (st[1] < minFirstByteNs) minFirstByteNs = st[1];
                        if (st[2] > maxLastByteNs) maxLastByteNs = st[2];
                        if (st[3] > 0) { ttfbSum += st[3]; ttfbCnt++; }
                    }
                } catch (Exception ignored) {}
            }
            if (totalBytes <= 0 || minFirstByteNs == Long.MAX_VALUE) {
                return new TransferResult(-1, -1, 0, 0);
            }
            double sec = Math.max(0.05, (Math.max(maxLastByteNs, minFirstByteNs) - minFirstByteNs) / 1_000_000_000.0);
            double mbps = (totalBytes * 8.0) / (sec * 1_000_000.0);
            int avgTtfb = ttfbCnt > 0 ? (int) (ttfbSum / ttfbCnt) : -1;
            return new TransferResult(mbps, avgTtfb, totalBytes, sec);
        } catch (Exception ignored) {
            return new TransferResult(-1, -1, 0, 0);
        } finally {
            pool.shutdownNow();
        }
    }

    private static long[] downloadStreamTimed(String urlStr, int maxBytes, int maxMs, AtomicBoolean cancel) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept-Encoding", "identity");
            long tReq = System.nanoTime();
            if (conn.getResponseCode() != 200) return new long[]{0, 0, 0, -1};
            long total = 0;
            long firstNs = 0;
            long lastNs = 0;
            long ttfbMs = -1;
            long limitNs = maxMs * 1_000_000L;
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) != -1) {
                    long now = System.nanoTime();
                    if (firstNs == 0) {
                        firstNs = now;
                        ttfbMs = Math.max(1L, (firstNs - tReq) / 1_000_000L);
                    }
                    lastNs = now;
                    total += n;
                    if (total >= maxBytes || isCancelled(cancel)
                            || (now - firstNs) > limitNs
                            || (now - tReq) > (limitNs + 5_000_000_000L)) break;
                }
            }
            return new long[]{total, firstNs, lastNs, ttfbMs};
        } catch (Exception ignored) {
            return new long[]{0, 0, 0, -1};
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String extractHostSafe(String urlStr) {
        try {
            return new URL(urlStr).getHost();
        } catch (Exception ignored) {
            return urlStr;
        }
    }

    public static String redactIp(String ip) {
        if (ip == null) return "";
        String[] parts = ip.split("\\.");
        if (parts.length == 4) {
            if (ip.equals("127.0.0.1") || ip.equals("0.0.0.0")) return ip;
            return parts[0] + "." + parts[1] + ".x.x";
        }
        return ip;
    }

    public static String redactTextIps(String text) {
        if (text == null || text.isEmpty()) return "";
        Matcher m = IPV4_FINDER.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String full = m.group(0);
            if (full.equals("127.0.0.1") || full.equals("0.0.0.0") || full.startsWith("10.10.34.")) {
                m.appendReplacement(sb, Matcher.quoteReplacement(full));
            } else {
                m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + ".x.x"));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static byte[] readBounded(InputStream in, int maxBytes) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (InputStream is = in) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = is.read(buf)) != -1) {
                bos.write(buf, 0, n);
                if (bos.size() >= maxBytes) break;
            }
        }
        return bos.toByteArray();
    }

    private static String escHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static boolean isCancelled(AtomicBoolean cancel) {
        return cancel != null && cancel.get();
    }

    private static ModuleResult cancelledResult(String key, String title, long t0) {
        return new ModuleResult(key, title, "INFO", "Cancelled by user", "Test was stopped before completion.", elapsed(t0));
    }

    private static long elapsed(long t0) {
        return Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
    }

    private static String shortErr(Exception e) {
        String msg = e.getMessage();
        if (msg == null || msg.trim().isEmpty()) return e.getClass().getSimpleName();
        msg = msg.trim();
        return msg.length() > 42 ? msg.substring(0, 42) + "…" : msg;
    }

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try { s.close(); } catch (Exception ignored) {}
        }
    }
}
