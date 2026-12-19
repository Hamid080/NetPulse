package com.netpulse.monitor;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Pattern;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.util.Collections;

import org.json.JSONObject;

public final class NetworkProber {

    private static final int TCP_TIMEOUT_MS = 2500;
    private static final int REAL_TIMEOUT_MS = 4000;
    private static final int BURST_TCP_TIMEOUT_MS = 1500;
    private static final int BURST_REAL_TIMEOUT_MS = 2200;
    private static final int WINDOW_SIZE = 20;
    private static final long DNS_CACHE_TTL_MS = 120_000L;

    private static final Pattern IPV4_PATTERN = Pattern.compile(
            "^((25[0-5]|2[0-4]\\d|[01]?\\d\\d?)\\.){3}(25[0-5]|2[0-4]\\d|[01]?\\d\\d?)$"
    );

    public static final class ParsedTarget {
        public final String rawInput;
        public final String host;
        public final int port;
        public final String path;
        public final boolean useTls;
        public final boolean isIpLiteral;

        public ParsedTarget(String rawInput, String host, int port, String path, boolean useTls, boolean isIpLiteral) {
            this.rawInput = rawInput;
            this.host = host;
            this.port = port;
            this.path = path;
            this.useTls = useTls;
            this.isIpLiteral = isIpLiteral;
        }

        public String display() {
            return host + ":" + port;
        }
    }

    private static final class Sample {
        final boolean overallSuccess;
        final int tcpMs;
        final int realMs;

        Sample(boolean overallSuccess, int tcpMs, int realMs) {
            this.overallSuccess = overallSuccess;
            this.tcpMs = tcpMs;
            this.realMs = realMs;
        }
    }

    private final Deque<Sample> window = new ArrayDeque<>();
    private final Deque<Integer> recentJitters = new ArrayDeque<>();
    private final Deque<Integer> recentScores = new ArrayDeque<>();
    private String lastTargetKey = "";
    private long generation = 0;

    // Short DNS cache (cleared on network switch, target change, reset, or probe failure)
    private String cachedDnsHost = null;
    private InetAddress cachedDnsAddr = null;
    private long cachedDnsAtMs = 0L;

    public synchronized long resetWindow() {
        window.clear();
        recentJitters.clear();
        recentScores.clear();
        clearDnsCacheLocked();
        generation++;
        return generation;
    }

    public synchronized void clearDnsCache() {
        clearDnsCacheLocked();
    }

    private void clearDnsCacheLocked() {
        cachedDnsHost = null;
        cachedDnsAddr = null;
        cachedDnsAtMs = 0L;
    }

    public synchronized long getGeneration() {
        return generation;
    }

    public static ParsedTarget parseTarget(String input) {
        String s = input == null ? "" : input.replaceAll("[\\r\\n\\t]+", "").trim();
        if (s.isEmpty()) s = "cp.cloudflare.com:443";

        boolean explicitHttp = false;
        boolean explicitHttps = false;
        if (s.startsWith("https://")) {
            explicitHttps = true;
            s = s.substring(8);
        } else if (s.startsWith("http://")) {
            explicitHttp = true;
            s = s.substring(7);
        }

        String path = "";
        int slashIdx = s.indexOf('/');
        if (slashIdx >= 0) {
            path = s.substring(slashIdx);
            s = s.substring(0, slashIdx);
        }

        String host = s;
        int port = explicitHttp ? 80 : 443;

        // Handle IPv6 [addr]:port or host:port
        if (s.startsWith("[")) {
            int close = s.indexOf(']');
            if (close > 0) {
                host = s.substring(1, close);
                if (close + 2 <= s.length() && s.charAt(close + 1) == ':') {
                    port = parsePort(s.substring(close + 2), port);
                }
            }
        } else {
            int colon = s.lastIndexOf(':');
            if (colon > 0 && s.indexOf(':') == colon) {
                host = s.substring(0, colon);
                port = parsePort(s.substring(colon + 1), port);
            }
        }

        host = host.replaceAll("\\s+", "");
        path = path.replaceAll("\\s+", "");
        if (host.isEmpty()) host = "cp.cloudflare.com";

        boolean isIp = IPV4_PATTERN.matcher(host).matches() || host.contains(":");
        boolean useTls = explicitHttps || (!explicitHttp && port != 80);

        if (path.isEmpty()) {
            String lower = host.toLowerCase();
            if (lower.equals("cp.cloudflare.com") || lower.equals("www.gstatic.com")
                    || lower.equals("connectivitycheck.gstatic.com") || lower.equals("clients3.google.com")) {
                path = "/generate_204";
            } else if (lower.equals("1.1.1.1") || lower.equals("1.0.0.1")) {
                path = "/cdn-cgi/trace";
            } else {
                path = "/";
            }
        }

        return new ParsedTarget(input, host, port, path, useTls, isIp);
    }

    private static int parsePort(String p, int fallback) {
        try {
            int v = Integer.parseInt(p.trim());
            if (v >= 1 && v <= 65535) return v;
        } catch (Exception ignored) {}
        return fallback;
    }

    public static boolean isIranPoisonedIp(String ip, boolean isIpLiteral) {
        if (isIpLiteral || ip == null) return false;
        // Known Iranian DNS hijacking / sinkhole IPs for blocked international domains
        return ip.startsWith("10.10.34.")
                || ip.equals("0.0.0.0")
                || ip.equals("127.0.0.1")
                || ip.equals("::1");
    }

    public static String detectTransport(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return "Unknown";
            Network active = cm.getActiveNetwork();
            if (active == null) return "No Network";
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            if (caps == null) return "No Network";

            boolean vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
            boolean wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
            boolean cell = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
            boolean eth = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);

            // When VPN is active, underlying transport may not always be set on active network caps;
            // scan all networks to find Wi-Fi / Mobile behind VPN.
            if (vpn && !wifi && !cell && !eth) {
                Network[] all = cm.getAllNetworks();
                for (Network n : all) {
                    NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                    if (nc == null) continue;
                    if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true;
                    if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) cell = true;
                    if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) eth = true;
                }
            }

            String base = wifi ? "Wi-Fi" : (cell ? "Mobile" : (eth ? "Ethernet" : "Net"));
            return vpn ? ("VPN + " + base) : base;
        } catch (Exception e) {
            return "Unknown";
        }
    }

    public ProbeResult probe(Context ctx, String targetInput, String mode, long rxBps, long txBps) {
        return probe(ctx, targetInput, mode, rxBps, txBps, false, getGeneration(), null);
    }

    public ProbeResult probe(Context ctx, String targetInput, String mode, long rxBps, long txBps, boolean fastBurst, long expectedGen) {
        return probe(ctx, targetInput, mode, rxBps, txBps, fastBurst, expectedGen, null);
    }

    public ProbeResult probe(Context ctx, String targetInput, String mode, long rxBps, long txBps, boolean fastBurst, long expectedGen, String transportOverride) {
        ParsedTarget target = parseTarget(targetInput);
        String key = target.display() + "|" + mode;
        InetAddress cachedAddr = null;
        synchronized (this) {
            if (expectedGen != generation) return null;
            if (!key.equals(lastTargetKey)) {
                window.clear();
                recentJitters.clear();
                recentScores.clear();
                clearDnsCacheLocked();
                lastTargetKey = key;
            }
            if (!target.isIpLiteral && target.host.equals(cachedDnsHost) && cachedDnsAddr != null
                    && (SystemClock.elapsedRealtime() - cachedDnsAtMs) < DNS_CACHE_TTL_MS) {
                cachedAddr = cachedDnsAddr;
            }
        }

        int tcpTimeout = fastBurst ? BURST_TCP_TIMEOUT_MS : TCP_TIMEOUT_MS;
        int realTimeout = fastBurst ? BURST_REAL_TIMEOUT_MS : REAL_TIMEOUT_MS;

        String transport = (transportOverride != null && !transportOverride.isEmpty())
                ? transportOverride
                : detectTransport(ctx);
        boolean doReal = Prefs.MODE_FULL_HTTPS.equals(mode);

        // 1. DNS Resolution (with short 2-min cache to reduce netd/radio wakeups)
        int dnsMs = -1;
        String resolvedIp = "";
        InetAddress addr = cachedAddr;
        String errorDetail = "";

        if (addr != null) {
            resolvedIp = addr.getHostAddress();
            dnsMs = 0;
        } else {
            try {
                long t0 = System.nanoTime();
                addr = InetAddress.getByName(target.host);
                long t1 = System.nanoTime();
                resolvedIp = addr.getHostAddress();
                dnsMs = target.isIpLiteral ? 0 : (int) Math.max(1, (t1 - t0) / 1_000_000L);
                if (!target.isIpLiteral && !isIranPoisonedIp(resolvedIp, false)) {
                    synchronized (this) {
                        if (expectedGen == generation) {
                            cachedDnsHost = target.host;
                            cachedDnsAddr = addr;
                            cachedDnsAtMs = SystemClock.elapsedRealtime();
                        }
                    }
                }
            } catch (Exception e) {
                errorDetail = "DNS failed: " + shortMsg(e);
            }
        }

        boolean dnsPoisoned = isIranPoisonedIp(resolvedIp, target.isIpLiteral);

        // 2 & 3. Single-Socket TCPing + Real Delay (1 TCP handshake instead of 2 = 50% less radio work)
        boolean tcpOk = false;
        int tcpMs = -1;
        boolean realOk = false;
        int realMs = -1;
        int httpStatus = 0;

        if (addr != null && !dnsPoisoned) {
            Socket raw = null;
            SSLSocket ssl = null;
            try {
                raw = new Socket();
                raw.setTcpNoDelay(true);
                long t0 = System.nanoTime();
                raw.connect(new InetSocketAddress(addr, target.port), tcpTimeout);
                long tTcp = System.nanoTime();
                tcpMs = (int) Math.max(1, (tTcp - t0) / 1_000_000L);
                tcpOk = true;

                if (doReal) {
                    raw.setSoTimeout(realTimeout);
                    Socket activeSock = raw;
                    if (target.useTls) {
                        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                        ssl = (SSLSocket) factory.createSocket(raw, target.host, target.port, true);
                        ssl.setSoTimeout(realTimeout);
                        if (!target.isIpLiteral) {
                            try {
                                SSLParameters params = ssl.getSSLParameters();
                                params.setServerNames(Collections.singletonList(new SNIHostName(target.host)));
                                params.setEndpointIdentificationAlgorithm("HTTPS");
                                ssl.setSSLParameters(params);
                            } catch (Exception ignored) {}
                        }
                        ssl.startHandshake();
                        activeSock = ssl;
                    }

                    OutputStream out = activeSock.getOutputStream();
                    String req = "HEAD " + target.path + " HTTP/1.1\r\n"
                            + "Host: " + target.host + "\r\n"
                            + "User-Agent: NetPulse/2.8\r\n"
                            + "Connection: close\r\n\r\n";
                    out.write(req.getBytes(StandardCharsets.US_ASCII));
                    out.flush();

                    BufferedReader br = new BufferedReader(new InputStreamReader(activeSock.getInputStream(), StandardCharsets.US_ASCII));
                    String statusLine = br.readLine();
                    long tReal = System.nanoTime();

                    if (statusLine != null && statusLine.startsWith("HTTP/")) {
                        realMs = (int) Math.max(1, (tReal - t0) / 1_000_000L);
                        httpStatus = parseHttpStatus(statusLine);
                        // Any valid HTTP status from the real remote server proves TLS+HTTP passed through
                        realOk = httpStatus >= 100 && httpStatus < 600;
                    } else {
                        errorDetail = "Empty HTTP response (possible DPI reset)";
                    }
                }
            } catch (Exception e) {
                errorDetail = (tcpOk ? "RealDelay: " : "TCPing: ") + shortMsg(e);
            } finally {
                closeQuietly(ssl);
                closeQuietly(raw);
            }
        } else if (dnsPoisoned) {
            errorDetail = "DNS poisoned (" + resolvedIp + ")";
        }

        boolean overallSuccess = doReal ? (tcpOk && realOk && !dnsPoisoned) : (tcpOk && !dnsPoisoned);
        if (!overallSuccess) {
            clearDnsCache();
        }

        // Update rolling window and compute stats
        int jitterMs;
        int tcpJitterMs;
        int lossPercent;
        int avgTcpMs;
        int minTcpMs;
        int maxTcpMs;
        int avgRealMs;
        int avg2TcpMs;
        int avg2RealMs;
        int avg2JitterMs;
        int avg3TcpMs;
        int avg3RealMs;
        int avg3JitterMs;

        synchronized (this) {
            // Discard stale in-flight probe if user pressed Refresh / changed target
            if (expectedGen != generation) return null;

            window.addLast(new Sample(overallSuccess, tcpOk ? tcpMs : -1, realOk ? realMs : -1));
            while (window.size() > WINDOW_SIZE) {
                window.removeFirst();
            }

            int total = window.size();
            int fails = 0;

            int tcpCount = 0, tcpSum = 0, tMin = Integer.MAX_VALUE, tMax = 0;
            int prevTcp = -1, tcpDiffSum = 0, tcpDiffCount = 0;

            int realCount = 0, realSum = 0;
            int prevReal = -1, realDiffSum = 0, realDiffCount = 0;

            int idx = 0;
            int startLast2 = Math.max(0, total - 2);
            int startLast3 = Math.max(0, total - 3);
            int tcp2Count = 0, tcp2Sum = 0;
            int real2Count = 0, real2Sum = 0;
            int tcp3Count = 0, tcp3Sum = 0;
            int real3Count = 0, real3Sum = 0;

            for (Sample s : window) {
                if (!s.overallSuccess) fails++;
                if (s.tcpMs > 0) {
                    tcpCount++;
                    tcpSum += s.tcpMs;
                    if (s.tcpMs < tMin) tMin = s.tcpMs;
                    if (s.tcpMs > tMax) tMax = s.tcpMs;
                    if (prevTcp > 0) {
                        tcpDiffSum += Math.abs(s.tcpMs - prevTcp);
                        tcpDiffCount++;
                    }
                    prevTcp = s.tcpMs;
                    if (idx >= startLast2) {
                        tcp2Count++;
                        tcp2Sum += s.tcpMs;
                    }
                    if (idx >= startLast3) {
                        tcp3Count++;
                        tcp3Sum += s.tcpMs;
                    }
                }
                if (s.realMs > 0) {
                    realCount++;
                    realSum += s.realMs;
                    if (prevReal > 0) {
                        realDiffSum += Math.abs(s.realMs - prevReal);
                        realDiffCount++;
                    }
                    prevReal = s.realMs;
                    if (idx >= startLast2) {
                        real2Count++;
                        real2Sum += s.realMs;
                    }
                    if (idx >= startLast3) {
                        real3Count++;
                        real3Sum += s.realMs;
                    }
                }
                idx++;
            }

            lossPercent = total == 0 ? 0 : Math.round((fails * 100f) / total);
            avgTcpMs = tcpCount == 0 ? -1 : Math.round((float) tcpSum / tcpCount);
            minTcpMs = tcpCount == 0 ? -1 : tMin;
            maxTcpMs = tcpCount == 0 ? -1 : tMax;
            avgRealMs = realCount == 0 ? -1 : Math.round((float) realSum / realCount);
            avg2TcpMs = tcp2Count == 0 ? -1 : Math.round((float) tcp2Sum / tcp2Count);
            avg2RealMs = real2Count == 0 ? -1 : Math.round((float) real2Sum / real2Count);
            avg3TcpMs = tcp3Count == 0 ? -1 : Math.round((float) tcp3Sum / tcp3Count);
            avg3RealMs = real3Count == 0 ? -1 : Math.round((float) real3Sum / real3Count);
            tcpJitterMs = tcpDiffCount == 0 ? 0 : Math.round((float) tcpDiffSum / tcpDiffCount);
            int realJitterMs = realDiffCount == 0 ? 0 : Math.round((float) realDiffSum / realDiffCount);
            jitterMs = (doReal && realDiffCount > 0) ? realJitterMs : tcpJitterMs;

            recentJitters.addLast(jitterMs);
            while (recentJitters.size() > 3) recentJitters.removeFirst();
            avg2JitterMs = tailAverage(recentJitters, 2, jitterMs);
            avg3JitterMs = tailAverage(recentJitters, 3, jitterMs);
        }

        // Compute Log-Logistic (Log-Sigmoid) Quality Score (0..99) and Internet Status
        // 0% / OFFLINE is strictly reserved for literal no internet (no network or 100% loss).
        int score;
        String grade;
        String netStatus;

        if ("No Network".equals(transport)) {
            score = 0;
            grade = "OFFLINE";
            netStatus = "OFFLINE";
        } else if (dnsPoisoned) {
            score = 1;
            grade = "INTRANET";
            netStatus = "DNS POISONED";
        } else if (doReal && tcpOk && !realOk && avgRealMs <= 0) {
            // Classic Iran condition: TCP port open / intercepted, but TLS/HTTPS completely blocked!
            score = 2;
            grade = "INTRANET";
            netStatus = "INTRANET / DPI";
        } else if (!overallSuccess && lossPercent >= 100) {
            score = 0;
            grade = "OFFLINE";
            netStatus = "OFFLINE";
        } else {
            // Effective impairment I (0 = ideal, larger = worse) mapped through Log-Logistic S-curve:
            //   Score = 100 / (1 + (I / 1.35)^1.55), clamped to [1, 99] while connected.
            int primaryMs;
            if (doReal) {
                primaryMs = realMs > 0 ? realMs : (avgRealMs > 0 ? avgRealMs : (tcpMs > 0 ? tcpMs * 2 : 1800));
            } else {
                primaryMs = tcpMs > 0 ? tcpMs : (avgTcpMs > 0 ? avgTcpMs : 900);
            }

            double lat = doReal
                    ? Math.max(0.0, primaryMs - 30.0) / 300.0
                    : Math.max(0.0, primaryMs - 15.0) / 150.0;
            double jit = Math.max(0.0, jitterMs) / 100.0;
            double lossOdds = (lossPercent / Math.max(0.5, 100.0 - lossPercent)) * 6.0;

            double impairment = 0.55 * lat + 0.30 * jit + 1.0 * lossOdds;

            // Mild extra impairment for severe TCP-vs-Real gap (heavy DPI / throttling)
            if (doReal && tcpMs > 0 && realMs > 0 && realMs > (tcpMs * 5 + 400)) {
                impairment += 0.45;
            }
            // Mild penalty if this specific probe dropped
            if (!overallSuccess) {
                impairment += 0.65;
            }

            if (impairment <= 0.001) {
                score = 99;
            } else {
                double s = 100.0 / (1.0 + Math.pow(impairment / 1.35, 1.55));
                score = (int) Math.max(1, Math.min(99, Math.round(s)));
            }

            if (score >= 82) {
                grade = "EXCELLENT";
                netStatus = "REAL INTERNET";
            } else if (score >= 65) {
                grade = "GOOD";
                netStatus = "REAL INTERNET";
            } else if (score >= 42) {
                grade = "FAIR";
                netStatus = lossPercent >= 15 ? "HIGH LOSS" : "DEGRADED";
            } else {
                grade = "POOR";
                netStatus = lossPercent >= 30 ? "HIGH LOSS" : "DEGRADED";
            }
        }

        int avg2Score;
        int avg3Score;
        synchronized (this) {
            if ("No Network".equals(transport)) {
                recentScores.clear();
                avg2Score = 0;
                avg3Score = 0;
            } else {
                recentScores.addLast(score);
                while (recentScores.size() > 3) recentScores.removeFirst();
                avg2Score = tailAverage(recentScores, 2, score);
                avg3Score = tailAverage(recentScores, 3, score);
            }
        }

        return new ProbeResult(
                target.display(),
                resolvedIp,
                dnsPoisoned,
                tcpOk,
                tcpMs,
                doReal,
                realOk,
                realMs,
                dnsMs,
                httpStatus,
                jitterMs,
                tcpJitterMs,
                lossPercent,
                avgTcpMs,
                minTcpMs,
                maxTcpMs,
                avgRealMs,
                avg2TcpMs,
                avg2RealMs,
                avg2JitterMs,
                avg2Score,
                avg3TcpMs,
                avg3RealMs,
                avg3JitterMs,
                avg3Score,
                rxBps,
                txBps,
                score,
                grade,
                netStatus,
                transport,
                errorDetail,
                System.currentTimeMillis()
        );
    }

    public static String checkPublicIpAndVpn() {
        // First try Mullvad's JSON endpoint (great for Mullvad users, works for any ISP/VPN too)
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://am.i.mullvad.net/json").openConnection();
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(4500);
            conn.setRequestProperty("User-Agent", "NetPulse/2.8");
            if (conn.getResponseCode() == 200) {
                String body = readAll(conn.getInputStream());
                JSONObject json = new JSONObject(body);
                String ip = json.optString("ip", "").trim();
                String country = json.optString("country", "").trim();
                String city = json.optString("city", "").trim();
                String org = json.optString("organization", "").trim();
                boolean isMullvad = json.optBoolean("mullvad_exit_ip", false);
                StringBuilder sb = new StringBuilder();
                sb.append("IP: ").append(ip.isEmpty() ? "?" : ip);
                if (!country.isEmpty()) {
                    sb.append(" (").append(country);
                    if (!city.isEmpty()) sb.append(", ").append(city);
                    sb.append(")");
                }
                if (!org.isEmpty()) sb.append("\nISP/Org: ").append(org);
                sb.append("\nMullvad Exit: ").append(isMullvad ? "YES (Protected)" : "No");
                return sb.toString();
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }

        // Fallback to Cloudflare trace
        HttpURLConnection cfConn = null;
        try {
            cfConn = (HttpURLConnection) new URL("https://1.1.1.1/cdn-cgi/trace").openConnection();
            cfConn.setConnectTimeout(4500);
            cfConn.setReadTimeout(4500);
            cfConn.setRequestProperty("User-Agent", "NetPulse/2.8");
            if (cfConn.getResponseCode() == 200) {
                String body = readAll(cfConn.getInputStream());
                String ip = extractTrace(body, "ip=");
                String loc = extractTrace(body, "loc=");
                String colo = extractTrace(body, "colo=");
                return "IP: " + ip + " (" + loc + ")\nCloudflare Edge: " + colo;
            }
        } catch (Exception e) {
            return "IP Check Failed: " + shortMsg(e);
        } finally {
            if (cfConn != null) cfConn.disconnect();
        }
        return "IP Check Failed (no international access)";
    }

    public static String runQuickDownloadTest(int sizeMb) {
        int mbClamped = Math.max(1, Math.min(100, sizeMb));
        long targetBytes = mbClamped * 1024L * 1024L;
        int readTimeoutMs = Math.max(15000, mbClamped * 1500);
        long maxDurationNs = Math.max(20L, mbClamped * 3L) * 1_000_000_000L;

        String[] urls = new String[]{
                "https://speed.cloudflare.com/__down?bytes=" + targetBytes,
                "https://proof.ovh.net/files/" + (mbClamped >= 10 ? "10Mb.dat" : "1Mb.dat")
        };
        for (String u : urls) {
            HttpURLConnection conn = null;
            try {
                long t0 = System.nanoTime();
                conn = (HttpURLConnection) new URL(u).openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(readTimeoutMs);
                conn.setRequestProperty("User-Agent", "NetPulse/2.8");
                int code = conn.getResponseCode();
                if (code != 200) continue;

                InputStream in = conn.getInputStream();
                byte[] buf = new byte[32768];
                long total = 0;
                int n;
                long firstByteAt = 0;
                while ((n = in.read(buf)) != -1) {
                    if (firstByteAt == 0) firstByteAt = System.nanoTime();
                    total += n;
                    if (System.nanoTime() - t0 > maxDurationNs) break;
                }
                long t1 = System.nanoTime();
                in.close();

                if (total > 0) {
                    double sec = Math.max(0.05, (t1 - (firstByteAt > 0 ? firstByteAt : t0)) / 1_000_000_000.0);
                    double mb = total / (1024.0 * 1024.0);
                    double mbPerSec = mb / sec;
                    return String.format(java.util.Locale.US, "Download: %.2f MB/s (%.2f MB in %.1fs)", mbPerSec, mb, sec);
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return "Download burst failed (blocked or timed out)";
    }

    public static String runQuickUploadTest(int sizeMb) {
        int mbClamped = Math.max(1, Math.min(100, sizeMb));
        long targetBytes = mbClamped * 1024L * 1024L;
        int timeoutMs = Math.max(15000, mbClamped * 2500);
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://speed.cloudflare.com/__up").openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(timeoutMs);
            conn.setFixedLengthStreamingMode(targetBytes);
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            conn.setRequestProperty("User-Agent", "NetPulse/2.8");

            byte[] chunk = new byte[32768];
            for (int i = 0; i < chunk.length; i++) chunk[i] = (byte) (i & 0xFF);

            long t0 = System.nanoTime();
            OutputStream out = conn.getOutputStream();
            long remaining = targetBytes;
            while (remaining > 0) {
                int toWrite = (int) Math.min(chunk.length, remaining);
                out.write(chunk, 0, toWrite);
                remaining -= toWrite;
            }
            out.flush();
            out.close();

            int code = conn.getResponseCode();
            long t1 = System.nanoTime();
            if (code >= 200 && code < 400) {
                double sec = Math.max(0.05, (t1 - t0) / 1_000_000_000.0);
                double mb = targetBytes / (1024.0 * 1024.0);
                double mbPerSec = mb / sec;
                return String.format(java.util.Locale.US, "Upload: %.2f MB/s (%.2f MB in %.1fs)", mbPerSec, mb, sec);
            }
            return "Upload burst HTTP " + code;
        } catch (Exception e) {
            return "Upload burst failed: " + shortMsg(e);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static int tailAverage(Deque<Integer> q, int n, int fallback) {
        if (q.isEmpty()) return fallback;
        int size = q.size();
        int skip = Math.max(0, size - n);
        int sum = 0, count = 0, idx = 0;
        for (int v : q) {
            if (idx >= skip) {
                sum += v;
                count++;
            }
            idx++;
        }
        return count == 0 ? fallback : Math.round((float) sum / count);
    }

    private static int parseHttpStatus(String line) {
        try {
            String[] parts = line.split(" ");
            if (parts.length >= 2) return Integer.parseInt(parts[1].trim());
        } catch (Exception ignored) {}
        return 0;
    }

    private static String readAll(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        final int maxChars = 65536;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (sb.length() + line.length() > maxChars) {
                    int rem = Math.max(0, maxChars - sb.length());
                    sb.append(line, 0, Math.min(rem, line.length()));
                    break;
                }
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    private static String extractTrace(String body, String prefix) {
        for (String line : body.split("\n")) {
            if (line.startsWith(prefix)) return line.substring(prefix.length()).trim();
        }
        return "?";
    }

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    public static final class TargetCheckResult {
        public final String label;
        public final String targetDisplay;
        public final boolean ok;
        public final int tcpMs;
        public final int realMs;
        public final String error;

        public TargetCheckResult(String label, String targetDisplay, boolean ok, int tcpMs, int realMs, String error) {
            this.label = label;
            this.targetDisplay = targetDisplay;
            this.ok = ok;
            this.tcpMs = tcpMs;
            this.realMs = realMs;
            this.error = error != null ? error : "";
        }
    }

    /** Standalone single-socket HTTPS probe for multi-target comparison (does not touch live rolling window). */
    public static TargetCheckResult quickProbeTarget(String label, String targetInput) {
        ParsedTarget target = parseTarget(targetInput);
        int tcpMs = -1;
        int realMs = -1;
        boolean tcpOk = false;
        boolean realOk = false;
        String err = "";

        InetAddress addr = null;
        String resolvedIp = "";
        try {
            addr = InetAddress.getByName(target.host);
            resolvedIp = addr.getHostAddress();
        } catch (Exception e) {
            return new TargetCheckResult(label, target.display(), false, -1, -1, "DNS: " + shortMsg(e));
        }

        if (isIranPoisonedIp(resolvedIp, target.isIpLiteral)) {
            return new TargetCheckResult(label, target.display(), false, -1, -1, "DNS poisoned (" + resolvedIp + ")");
        }

        Socket raw = null;
        SSLSocket ssl = null;
        try {
            raw = new Socket();
            raw.setTcpNoDelay(true);
            long t0 = System.nanoTime();
            raw.connect(new InetSocketAddress(addr, target.port), TCP_TIMEOUT_MS);
            long tTcp = System.nanoTime();
            tcpMs = (int) Math.max(1, (tTcp - t0) / 1_000_000L);
            tcpOk = true;

            raw.setSoTimeout(REAL_TIMEOUT_MS);
            Socket activeSock = raw;
            if (target.useTls) {
                SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                ssl = (SSLSocket) factory.createSocket(raw, target.host, target.port, true);
                ssl.setSoTimeout(REAL_TIMEOUT_MS);
                if (!target.isIpLiteral) {
                    try {
                        SSLParameters params = ssl.getSSLParameters();
                        params.setServerNames(Collections.singletonList(new SNIHostName(target.host)));
                        params.setEndpointIdentificationAlgorithm("HTTPS");
                        ssl.setSSLParameters(params);
                    } catch (Exception ignored) {}
                }
                ssl.startHandshake();
                activeSock = ssl;
            }

            OutputStream out = activeSock.getOutputStream();
            String req = "HEAD " + target.path + " HTTP/1.1\r\n"
                    + "Host: " + target.host + "\r\n"
                    + "User-Agent: NetPulse/2.8\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(req.getBytes(StandardCharsets.US_ASCII));
            out.flush();

            BufferedReader br = new BufferedReader(new InputStreamReader(activeSock.getInputStream(), StandardCharsets.US_ASCII));
            String statusLine = br.readLine();
            long tReal = System.nanoTime();
            if (statusLine != null && statusLine.startsWith("HTTP/")) {
                realMs = (int) Math.max(1, (tReal - t0) / 1_000_000L);
                int status = parseHttpStatus(statusLine);
                realOk = status >= 100 && status < 600;
            } else {
                err = "DPI / empty HTTP";
            }
        } catch (Exception e) {
            err = (tcpOk ? "TLS/HTTP: " : "TCP: ") + shortMsg(e);
        } finally {
            closeQuietly(ssl);
            closeQuietly(raw);
        }

        return new TargetCheckResult(label, target.display(), tcpOk && realOk, tcpMs, realMs, err);
    }

    private static String shortMsg(Exception e) {
        String m = e.getMessage();
        if (m == null || m.isEmpty()) return e.getClass().getSimpleName();
        return m.length() > 48 ? m.substring(0, 48) : m;
    }
}
