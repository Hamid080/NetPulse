package com.netpulse.monitor;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Real-Site / CDN Probe: tests any user-provided domain or image CDN URL against
 * reference cp.cloudflare.com using DNS sinkhole check, fresh TCP/TLS/HTTP TTFB,
 * bounded 512 KB payload download (stall detection), and a 4-request parallel mini-burst.
 */
public final class SiteProbe {

    public static final String VERDICT_SITE_SLOW = "SITE_SLOW";
    public static final String VERDICT_PATH_WIDE = "PATH_WIDE";
    public static final String VERDICT_CONCURRENCY_LIMIT = "CONCURRENCY_LIMIT";
    public static final String VERDICT_CLEAN = "CLEAN";
    public static final String VERDICT_FAIL = "FAIL";

    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int READ_TIMEOUT_MS = 5000;
    private static final int PAYLOAD_CAP_BYTES = 524_288; // 512 KB
    private static final long PAYLOAD_CAP_NS = 6_000_000_000L; // 6s

    public static final class SingleProbe {
        public final String url;
        public final String host;
        public final boolean dnsPoisoned;
        public final String dnsError;
        public final int tcpMs;
        public final int tlsMs;
        public final int ttfbMs;
        public final int httpStatus;
        public final long downloadedBytes;
        public final double kbps;
        public final boolean stalled;
        public final String stallStage;
        public final int burstOk;
        public final int burstTotal;
        public final int burstRateLimited; // 429 / 503
        public final String error;

        public SingleProbe(String url, String host, boolean dnsPoisoned, String dnsError,
                           int tcpMs, int tlsMs, int ttfbMs, int httpStatus,
                           long downloadedBytes, double kbps, boolean stalled, String stallStage,
                           int burstOk, int burstTotal, int burstRateLimited, String error) {
            this.url = url;
            this.host = host;
            this.dnsPoisoned = dnsPoisoned;
            this.dnsError = dnsError != null ? dnsError : "";
            this.tcpMs = tcpMs;
            this.tlsMs = tlsMs;
            this.ttfbMs = ttfbMs;
            this.httpStatus = httpStatus;
            this.downloadedBytes = downloadedBytes;
            this.kbps = kbps;
            this.stalled = stalled;
            this.stallStage = stallStage != null ? stallStage : "";
            this.burstOk = burstOk;
            this.burstTotal = burstTotal;
            this.burstRateLimited = burstRateLimited;
            this.error = error != null ? error : "";
        }

        public boolean reachable() {
            return !dnsPoisoned && dnsError.isEmpty() && tcpMs > 0 && ttfbMs > 0;
        }
    }

    public static final class Result {
        public final String rawUrl;
        public final String host;
        public final String alias; // e.g. "Custom Site #1"
        public final String verdict;
        public final String summary;
        public final SingleProbe site;
        public final SingleProbe reference;
        public final long elapsedMs;

        public Result(String rawUrl, String host, String alias, String verdict, String summary,
                      SingleProbe site, SingleProbe reference, long elapsedMs) {
            this.rawUrl = rawUrl;
            this.host = host;
            this.alias = alias != null ? alias : "Custom Site #1";
            this.verdict = verdict;
            this.summary = summary;
            this.site = site;
            this.reference = reference;
            this.elapsedMs = elapsedMs;
        }

        public DiagnosticEngine.ModuleResult toModuleResult(boolean hideUrl, boolean redactIp) {
            String shownSite = hideUrl ? alias : rawUrl;
            String shownHost = hideUrl ? alias : host;
            String status;
            if (VERDICT_CLEAN.equals(verdict)) status = "OK";
            else if (VERDICT_SITE_SLOW.equals(verdict) || VERDICT_CONCURRENCY_LIMIT.equals(verdict) || VERDICT_PATH_WIDE.equals(verdict)) status = "WARN";
            else status = "FAIL";

            String headline;
            if (VERDICT_SITE_SLOW.equals(verdict)) {
                headline = shownHost + " slow/stalled while reference is clean (Site/CDN issue)";
            } else if (VERDICT_CONCURRENCY_LIMIT.equals(verdict)) {
                headline = shownHost + " limited parallel requests (" + site.burstOk + "/" + site.burstTotal + " OK)";
            } else if (VERDICT_PATH_WIDE.equals(verdict)) {
                headline = "Both " + shownHost + " and reference are slow (path-wide bottleneck)";
            } else if (VERDICT_CLEAN.equals(verdict)) {
                headline = shownHost + " responded cleanly & kept up with reference";
            } else {
                headline = shownHost + " unreachable" + (site.dnsPoisoned ? " (DNS poisoned)" : "");
            }

            StringBuilder sb = new StringBuilder();
            sb.append("Target          : ").append(shownSite).append('\n');
            sb.append("Reference       : cp.cloudflare.com\n");
            sb.append("Verdict         : ").append(verdict).append('\n');
            sb.append("\n[Tested Site]\n");
            appendProbeLines(sb, site, hideUrl);
            sb.append("\n[Reference (Cloudflare)]\n");
            appendProbeLines(sb, reference, false);

            String details = sb.toString().trim();
            if (redactIp) {
                headline = DiagnosticEngine.redactTextIps(headline);
                details = DiagnosticEngine.redactTextIps(details);
            }
            return new DiagnosticEngine.ModuleResult(
                    "site",
                    "Real-Site / CDN Probe",
                    status,
                    headline,
                    details,
                    elapsedMs
            );
        }

        private static void appendProbeLines(StringBuilder sb, SingleProbe p, boolean hideErrorsWithHost) {
            if (p.dnsPoisoned) {
                sb.append("  DNS           : POISONED (sinkhole)\n");
                return;
            }
            if (!p.dnsError.isEmpty()) {
                String de = hideErrorsWithHost ? redactSiteHost(p.dnsError, p.host, p.url) : p.dnsError;
                sb.append("  DNS           : FAIL (").append(de).append(")\n");
                return;
            }
            sb.append(String.format(Locale.US, "  TCP / TLS     : %s / %s\n",
                    p.tcpMs > 0 ? (p.tcpMs + " ms") : "FAIL",
                    p.tlsMs > 0 ? (p.tlsMs + " ms") : "N/A"));
            sb.append(String.format(Locale.US, "  HTTP TTFB     : %s (code %d)\n",
                    p.ttfbMs > 0 ? (p.ttfbMs + " ms") : "FAIL", p.httpStatus));
            if (p.downloadedBytes > 0) {
                sb.append(String.format(Locale.US, "  Payload       : %d KB @ %.0f KB/s%s\n",
                        p.downloadedBytes / 1024, p.kbps,
                        p.stalled ? (" [STALLED " + p.stallStage + "]") : ""));
            } else {
                sb.append("  Payload       : none\n");
            }
            sb.append(String.format(Locale.US, "  Parallel (4×) : %d/%d OK%s\n",
                    p.burstOk, p.burstTotal,
                    p.burstRateLimited > 0 ? (" (" + p.burstRateLimited + " rate-limited 429/503)") : ""));
            if (!p.error.isEmpty()) {
                String err = hideErrorsWithHost ? redactSiteHost(p.error, p.host, p.url) : p.error;
                sb.append("  Error         : ").append(err).append('\n');
            }
        }

        private static String redactSiteHost(String text, String host, String url) {
            if (text == null || text.isEmpty()) return "";
            String out = text;
            if (url != null && !url.isEmpty()) {
                out = out.replaceAll("(?i)" + java.util.regex.Pattern.quote(url), "[site]");
            }
            if (host != null && !host.isEmpty()) {
                out = out.replaceAll("(?i)" + java.util.regex.Pattern.quote(host), "[site]");
            }
            return out;
        }
    }

    private SiteProbe() {}

    public static String normalizeUrl(String input) {
        if (input == null) return "";
        String s = input.trim();
        if (s.isEmpty()) return "";
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            s = "https://" + s;
        }
        return s;
    }

    public static Result run(String rawInput, String alias, AtomicBoolean cancel) {
        long t0 = System.nanoTime();
        String normUrl = normalizeUrl(rawInput);
        String host = extractHost(normUrl);
        if (normUrl.isEmpty() || host.isEmpty()) {
            SingleProbe empty = new SingleProbe(rawInput == null ? "" : rawInput, "", false, "Invalid URL",
                    -1, -1, -1, 0, 0, 0, false, "", 0, 4, 0, "Enter a domain or URL");
            return new Result(rawInput == null ? "" : rawInput, "", alias, VERDICT_FAIL,
                    "Invalid URL", empty, empty, elapsedMs(t0));
        }

        // Run matched probes against user URL and Cloudflare reference
        SingleProbe ref = probeTarget("https://speed.cloudflare.com/__down?bytes=524288",
                "https://cp.cloudflare.com/generate_204", cancel);
        if (isCancelled(cancel)) {
            return new Result(normUrl, host, alias, VERDICT_FAIL, "Cancelled", ref, ref, elapsedMs(t0));
        }
        SingleProbe site = probeTarget(normUrl, normUrl, cancel);
        if (isCancelled(cancel)) {
            return new Result(normUrl, host, alias, VERDICT_FAIL, "Cancelled by user", site, ref, elapsedMs(t0));
        }

        String verdict;
        String summary;
        if (site.dnsPoisoned || (!site.reachable() && ref.reachable())) {
            verdict = VERDICT_SITE_SLOW;
            summary = site.dnsPoisoned
                    ? "DNS poisoned for tested site while reference works"
                    : "Site failed to connect while reference is reachable";
        } else if (!site.reachable() && !ref.reachable()) {
            verdict = VERDICT_PATH_WIDE;
            summary = "Both tested site and reference failed — general path outage";
        } else if (site.reachable() && site.burstTotal >= 4 && site.burstOk <= 2
                && ((site.httpStatus >= 200 && site.httpStatus < 400) || site.burstRateLimited > 0)) {
            verdict = VERDICT_CONCURRENCY_LIMIT;
            summary = site.burstRateLimited > 0
                    ? ("Parallel requests hit HTTP 429/503 (" + site.burstRateLimited + "/4) — site rate-limit/anti-bot")
                    : ("Single request OK, parallel 4× burst degraded (" + site.burstOk + "/4 OK)");
        } else if (site.stalled && !ref.stalled) {
            verdict = VERDICT_SITE_SLOW;
            summary = "Tested site stalled mid-payload (" + site.stallStage + ") while reference completed";
        } else {
            boolean refSlow = (ref.ttfbMs > 1200) || (ref.kbps > 0 && ref.kbps < 250);
            boolean siteHasEnoughPayload = site.downloadedBytes >= 64L * 1024L;
            boolean siteMuchSlower = (ref.ttfbMs > 0 && site.ttfbMs > Math.max(900, ref.ttfbMs * 2.5))
                    || (siteHasEnoughPayload && ref.kbps > 250 && site.kbps > 0 && (ref.kbps / Math.max(1.0, site.kbps)) >= 2.5);
            if (siteMuchSlower && !refSlow) {
                verdict = VERDICT_SITE_SLOW;
                summary = "Site is ≥2.5× slower than reference — likely site/CDN slowdown or domain throttling";
            } else if (refSlow && site.ttfbMs > 1000) {
                verdict = VERDICT_PATH_WIDE;
                summary = "Both site and reference are slow — path-wide bottleneck (ISP / VPN / radio)";
            } else {
                verdict = VERDICT_CLEAN;
                summary = "Site speed & parallel burst look healthy relative to reference";
            }
        }

        return new Result(normUrl, host, alias, verdict, summary, site, ref, elapsedMs(t0));
    }

    private static SingleProbe probeTarget(String payloadUrlStr, String burstUrlStr, AtomicBoolean cancel) {
        String host = extractHost(payloadUrlStr);
        int port = extractPort(payloadUrlStr);
        boolean useTls = payloadUrlStr.toLowerCase(Locale.US).startsWith("https://");
        String path = extractPath(payloadUrlStr);

        // 1. DNS + sinkhole check
        InetAddress addr;
        try {
            addr = InetAddress.getByName(host);
            String ip = addr.getHostAddress();
            if (NetworkProber.isIranPoisonedIp(ip, false)) {
                return new SingleProbe(payloadUrlStr, host, true, "DNS sinkhole (" + ip + ")",
                        -1, -1, -1, 0, 0, 0, false, "", 0, 4, 0, "DNS poisoned");
            }
        } catch (Exception e) {
            return new SingleProbe(payloadUrlStr, host, false, shortErr(e),
                    -1, -1, -1, 0, 0, 0, false, "", 0, 4, 0, shortErr(e));
        }

        // 2. Fresh TCP + TLS + HTTP TTFB timing
        int tcpMs = -1;
        int tlsMs = -1;
        int ttfbMs = -1;
        int httpCode = 0;
        String err = "";
        Socket raw = null;
        SSLSocket ssl = null;
        try {
            raw = new Socket();
            raw.setTcpNoDelay(true);
            long t0 = System.nanoTime();
            raw.connect(new InetSocketAddress(addr, port), CONNECT_TIMEOUT_MS);
            long tTcp = System.nanoTime();
            tcpMs = (int) Math.max(1, (tTcp - t0) / 1_000_000L);
            raw.setSoTimeout(READ_TIMEOUT_MS);

            Socket active = raw;
            if (useTls) {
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
                tlsMs = (int) Math.max(1, (System.nanoTime() - tTcp) / 1_000_000L);
                active = ssl;
            }

            OutputStream out = active.getOutputStream();
            boolean defaultPort = (useTls && port == 443) || (!useTls && port == 80);
            String hostHeader = defaultPort ? host : (host + ":" + port);
            String req = "HEAD " + path + " HTTP/1.1\r\nHost: " + hostHeader
                    + "\r\nUser-Agent: " + DiagnosticEngine.USER_AGENT
                    + "\r\nConnection: close\r\n\r\n";
            out.write(req.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            byte[] buf = new byte[32];
            int n = active.getInputStream().read(buf);
            long tResp = System.nanoTime();
            if (n > 0) {
                String head = new String(buf, 0, n, StandardCharsets.US_ASCII);
                if (head.startsWith("HTTP/")) {
                    ttfbMs = (int) Math.max(1, (tResp - t0) / 1_000_000L);
                    String[] parts = head.split("[ \r\n]+");
                    if (parts.length >= 2) {
                        try { httpCode = Integer.parseInt(parts[1]); } catch (Exception ignored) {}
                    }
                }
            }
            if (ttfbMs <= 0) {
                err = "Empty HTTP response";
            }
        } catch (Exception e) {
            err = shortErr(e);
        } finally {
            closeQuietly(ssl);
            closeQuietly(raw);
        }

        // 3. Bounded payload download (up to 512 KB, Range header, 6s cap)
        long received = 0;
        double kbps = 0;
        boolean stalled = false;
        String stallStage = "";
        if (!isCancelled(cancel) && tcpMs > 0) {
            HttpURLConnection conn = null;
            long dlFirstNs = 0;
            long dlReqNs = System.nanoTime();
            try {
                conn = (HttpURLConnection) new URL(payloadUrlStr).openConnection();
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", DiagnosticEngine.USER_AGENT);
                conn.setRequestProperty("Accept-Encoding", "identity");
                conn.setRequestProperty("Range", "bytes=0-" + (PAYLOAD_CAP_BYTES - 1));
                int code = conn.getResponseCode();
                if (httpCode == 0) httpCode = code;
                if (ttfbMs <= 0 && code >= 100) {
                    ttfbMs = (int) Math.max(1, (System.nanoTime() - dlReqNs) / 1_000_000L);
                }
                if (code >= 200 && code < 400) {
                    long expected = conn.getContentLengthLong();
                    if (expected <= 0 && code == 206) {
                        expected = parseContentRangeExpectedBytes(conn.getHeaderField("Content-Range"));
                    }
                    boolean truncatedByRange = (code == 206 && expected > 0) || expected > PAYLOAD_CAP_BYTES;
                    try (InputStream in = conn.getInputStream()) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            long now = System.nanoTime();
                            if (dlFirstNs == 0) dlFirstNs = now;
                            received += n;
                            if (received >= PAYLOAD_CAP_BYTES || isCancelled(cancel)
                                    || (now - dlFirstNs) > PAYLOAD_CAP_NS
                                    || (now - dlReqNs) > (PAYLOAD_CAP_NS + 5_000_000_000L)) {
                                break;
                            }
                        }
                    }
                    double sec = Math.max(0.04, (System.nanoTime() - (dlFirstNs > 0 ? dlFirstNs : dlReqNs)) / 1_000_000_000.0);
                    kbps = (received / 1024.0) / sec;
                    if (!isCancelled(cancel) && truncatedByRange && received > 0
                            && received < Math.min(expected, PAYLOAD_CAP_BYTES)) {
                        stalled = true;
                        stallStage = received < 10_240 ? "~5KB" : (received < 65_536 ? "~41KB" : "~256KB");
                    }
                } else if (err.isEmpty()) {
                    err = "HTTP " + code;
                }
            } catch (Exception e) {
                if (!isCancelled(cancel) && received > 0) {
                    stalled = true;
                    stallStage = received < 10_240 ? "~5KB" : (received < 65_536 ? "~41KB" : "~256KB");
                }
                if (err.isEmpty()) err = shortErr(e);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        // 4. Parallel mini-burst (4 tiny concurrent requests simulating manga page images)
        int burstTotal = 4;
        int burstOk = 0;
        int burstRateLimited = 0;
        if (!isCancelled(cancel) && tcpMs > 0) {
            ExecutorService pool = Executors.newFixedThreadPool(burstTotal);
            try {
                List<Callable<Integer>> tasks = new ArrayList<>();
                for (int i = 0; i < burstTotal; i++) {
                    tasks.add(() -> miniHeadRequest(burstUrlStr));
                }
                List<Future<Integer>> futures = pool.invokeAll(tasks);
                for (Future<Integer> f : futures) {
                    try {
                        int c = f.get();
                        if (c == 429 || c == 503) burstRateLimited++;
                        else if (c >= 200 && c < 400) burstOk++;
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {
            } finally {
                pool.shutdownNow();
            }
        }

        return new SingleProbe(payloadUrlStr, host, false, "",
                tcpMs, tlsMs, ttfbMs, httpCode,
                received, kbps, stalled, stallStage,
                burstOk, burstTotal, burstRateLimited, err);
    }

    private static int miniHeadRequest(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("HEAD");
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(3500);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", DiagnosticEngine.USER_AGENT);
            conn.setRequestProperty("Connection", "close");
            return conn.getResponseCode();
        } catch (Exception ignored) {
            return -1;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String extractHost(String urlStr) {
        try {
            return new URL(urlStr).getHost();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static int extractPort(String urlStr) {
        try {
            URL u = new URL(urlStr);
            int p = u.getPort();
            if (p > 0) return p;
            return "http".equalsIgnoreCase(u.getProtocol()) ? 80 : 443;
        } catch (Exception ignored) {
            return 443;
        }
    }

    private static String extractPath(String urlStr) {
        try {
            URL u = new URL(urlStr);
            String p = u.getPath();
            String q = u.getQuery();
            if (p == null || p.isEmpty()) p = "/";
            return (q != null && !q.isEmpty()) ? (p + "?" + q) : p;
        } catch (Exception ignored) {
            return "/";
        }
    }

    private static long parseContentRangeExpectedBytes(String header) {
        if (header == null) return -1;
        // Format: "bytes start-end/total" or "bytes start-end/*"
        int sp = header.indexOf(' ');
        if (sp < 0) return -1;
        String spec = header.substring(sp + 1).trim();
        int slash = spec.indexOf('/');
        String rangePart = slash >= 0 ? spec.substring(0, slash) : spec;
        int dash = rangePart.indexOf('-');
        if (dash <= 0) return -1;
        try {
            long start = Long.parseLong(rangePart.substring(0, dash).trim());
            long end = Long.parseLong(rangePart.substring(dash + 1).trim());
            if (end >= start) return (end - start) + 1L;
        } catch (Exception ignored) {}
        return -1;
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

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try { s.close(); } catch (Exception ignored) {}
        }
    }
}
