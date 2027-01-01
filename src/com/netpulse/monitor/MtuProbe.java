package com.netpulse.monitor;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Non-root Android-safe VPN MTU / Fragmentation check.
 * Layer 1: Payload-size HTTPS stair-step (1 KB / 64 KB / 256 KB) detecting resets or sharp latency jumps.
 * Layer 2: Best-effort UDP QUIC-like Initial size sweep (1200 / 1350 / 1400 / 1472 B).
 */
public final class MtuProbe {

    private static final int CONNECT_TIMEOUT_MS = 3500;
    private static final int READ_TIMEOUT_MS = 4500;
    private static final int UDP_TIMEOUT_MS = 1800;

    public static final class StepOutcome {
        public final int bytes;
        public final boolean ok;
        public final int ms;
        public final String note;

        public StepOutcome(int bytes, boolean ok, int ms, String note) {
            this.bytes = bytes;
            this.ok = ok;
            this.ms = ms;
            this.note = note != null ? note : "";
        }
    }

    public static final class Result {
        public final boolean suspectedMtuIssue;
        public final boolean udpBlockedEntirely;
        public final int maxUdpBytes; // -1 if none responded
        public final StepOutcome[] dlSteps;
        public final StepOutcome[] ulSteps;
        public final StepOutcome[] udpSteps;
        public final String summary;
        public final long elapsedMs;

        public Result(boolean suspectedMtuIssue, boolean udpBlockedEntirely, int maxUdpBytes,
                      StepOutcome[] dlSteps, StepOutcome[] ulSteps, StepOutcome[] udpSteps,
                      String summary, long elapsedMs) {
            this.suspectedMtuIssue = suspectedMtuIssue;
            this.udpBlockedEntirely = udpBlockedEntirely;
            this.maxUdpBytes = maxUdpBytes;
            this.dlSteps = dlSteps;
            this.ulSteps = ulSteps;
            this.udpSteps = udpSteps;
            this.summary = summary;
            this.elapsedMs = elapsedMs;
        }

        public DiagnosticEngine.ModuleResult toModuleResult() {
            String status = suspectedMtuIssue ? "WARN" : "OK";
            String headline = suspectedMtuIssue
                    ? ("Suspected MTU / fragmentation issue (Best-Effort) — " + summary)
                    : (udpBlockedEntirely
                    ? "HTTPS stair-step clean (UDP blocked; non-root MTU check limited)"
                    : ("No MTU black hole detected (max UDP " + maxUdpBytes + " B)"));

            StringBuilder sb = new StringBuilder();
            sb.append("[Layer 1: HTTPS Download Stair-Step]\n");
            for (StepOutcome s : dlSteps) {
                sb.append(String.format(Locale.US, "  DL %6d B : %s\n", s.bytes,
                        s.ok ? ("OK (" + s.ms + " ms)") : ("FAIL (" + s.note + ")")));
            }
            sb.append("\n[Layer 1b: HTTPS Upload Stair-Step]\n");
            for (StepOutcome s : ulSteps) {
                sb.append(String.format(Locale.US, "  UL %6d B : %s\n", s.bytes,
                        s.ok ? ("OK (" + s.ms + " ms)") : ("FAIL (" + s.note + ")")));
            }
            sb.append("\n[Layer 2: UDP Size Sweep (Best-Effort / Non-root)]\n");
            for (StepOutcome s : udpSteps) {
                sb.append(String.format(Locale.US, "  UDP %4d B  : %s\n", s.bytes,
                        s.ok ? ("OPEN (" + s.ms + " ms)") : ("DROP / NO REPLY (" + s.note + ")")));
            }
            sb.append("\nNote: Android apps cannot set raw IP DF flags without root. Silent firewalls can mimic MTU drops; use WireGuard MTU 1280–1360 to test if suspected.");
            return new DiagnosticEngine.ModuleResult(
                    "mtu",
                    "MTU & Fragmentation Check",
                    status,
                    headline,
                    sb.toString().trim(),
                    elapsedMs
            );
        }
    }

    private MtuProbe() {}

    public static Result run(AtomicBoolean cancel) {
        long t0 = System.nanoTime();
        int[] payloadSizes = new int[]{1024, 65536, 262144}; // 1 KB, 64 KB, 256 KB
        StepOutcome[] dlSteps = new StepOutcome[payloadSizes.length];
        StepOutcome[] ulSteps = new StepOutcome[payloadSizes.length];

        for (int i = 0; i < payloadSizes.length; i++) {
            if (isCancelled(cancel)) {
                dlSteps[i] = new StepOutcome(payloadSizes[i], false, -1, "cancelled");
                ulSteps[i] = new StepOutcome(payloadSizes[i], false, -1, "cancelled");
            } else {
                dlSteps[i] = testDownloadStep(payloadSizes[i]);
                ulSteps[i] = testUploadStep(payloadSizes[i]);
            }
        }

        int[] udpSizes = new int[]{1200, 1350, 1400, 1472};
        StepOutcome[] udpSteps = new StepOutcome[udpSizes.length];
        int maxUdp = -1;
        for (int i = 0; i < udpSizes.length; i++) {
            if (isCancelled(cancel)) {
                udpSteps[i] = new StepOutcome(udpSizes[i], false, -1, "cancelled");
            } else {
                udpSteps[i] = testUdpSize(udpSizes[i]);
                if (udpSteps[i].ok && udpSizes[i] > maxUdp) {
                    maxUdp = udpSizes[i];
                }
            }
        }

        boolean cancelled = isCancelled(cancel);
        boolean udpBlockedAll = (maxUdp < 0);
        boolean dlAnomaly = !cancelled && hasPayloadAnomaly(dlSteps);
        boolean ulAnomaly = !cancelled && hasPayloadAnomaly(ulSteps);
        boolean udpDrop = !cancelled && (udpSteps[0].ok || udpSteps[1].ok) && !udpSteps[2].ok; // 1200/1350 B works, 1400 B drops

        boolean suspected = dlAnomaly || ulAnomaly || udpDrop;
        String summary;
        if (cancelled) {
            summary = "Cancelled by user";
        } else if (dlAnomaly && ulAnomaly) {
            summary = "Small HTTPS fast, larger DL+UL stalled/failed";
        } else if (ulAnomaly) {
            summary = "Small upload fast, 64–256 KB upload stalled/reset";
        } else if (dlAnomaly) {
            summary = "Small download fast, 64–256 KB download stalled/reset";
        } else if (udpDrop) {
            summary = "UDP 1200–1350 B passes, 1400 B dropped (PMTU < 1400 B)";
        } else {
            summary = "All stair-step sizes behaved normally";
        }

        long elapsed = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
        return new Result(suspected, udpBlockedAll, maxUdp, dlSteps, ulSteps, udpSteps, summary, elapsed);
    }

    private static boolean hasPayloadAnomaly(StepOutcome[] steps) {
        if (steps.length < 3) return false;
        StepOutcome small = steps[0];
        StepOutcome med = steps[1];
        StepOutcome large = steps[2];
        if (!small.ok || small.ms > 1200) return false;
        if (!med.ok || !large.ok) return true;
        // Abnormal jump: 64 KB or 256 KB takes > 10× small request (and > 2.5s)
        if (large.ms > Math.max(2500, small.ms * 10)) return true;
        return false;
    }

    private static StepOutcome testDownloadStep(int bytes) {
        HttpURLConnection conn = null;
        long t0 = System.nanoTime();
        try {
            String urlStr = "https://speed.cloudflare.com/__down?bytes=" + bytes;
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", DiagnosticEngine.USER_AGENT);
            int code = conn.getResponseCode();
            if (code != 200) {
                return new StepOutcome(bytes, false, -1, "HTTP " + code);
            }
            long total = 0;
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total >= bytes) break;
                }
            }
            int ms = (int) Math.max(1, (System.nanoTime() - t0) / 1_000_000L);
            if (total >= bytes) {
                return new StepOutcome(bytes, true, ms, "ok");
            }
            return new StepOutcome(bytes, false, ms, "short " + total + "/" + bytes);
        } catch (Exception e) {
            return new StepOutcome(bytes, false, -1, shortErr(e));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static StepOutcome testUploadStep(int bytes) {
        HttpURLConnection conn = null;
        long t0 = System.nanoTime();
        try {
            conn = (HttpURLConnection) new URL("https://speed.cloudflare.com/__up").openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setFixedLengthStreamingMode(bytes);
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            conn.setRequestProperty("User-Agent", DiagnosticEngine.USER_AGENT);
            byte[] chunk = new byte[Math.min(16384, bytes)];
            for (int i = 0; i < chunk.length; i++) chunk[i] = (byte) (i & 0xFF);
            try (OutputStream os = conn.getOutputStream()) {
                int rem = bytes;
                while (rem > 0) {
                    int w = Math.min(chunk.length, rem);
                    os.write(chunk, 0, w);
                    rem -= w;
                }
                os.flush();
            }
            int code = conn.getResponseCode();
            try (InputStream resp = code >= 400 ? conn.getErrorStream() : conn.getInputStream()) {
                if (resp != null) {
                    byte[] sink = new byte[1024];
                    while (resp.read(sink) != -1) { /* drain */ }
                }
            } catch (Exception ignored) {}
            int ms = (int) Math.max(1, (System.nanoTime() - t0) / 1_000_000L);
            if (code >= 200 && code < 400) {
                return new StepOutcome(bytes, true, ms, "ok");
            }
            return new StepOutcome(bytes, false, ms, "HTTP " + code);
        } catch (Exception e) {
            return new StepOutcome(bytes, false, -1, shortErr(e));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static StepOutcome testUdpSize(int sizeBytes) {
        String[] targets = new String[]{"1.1.1.1", "8.8.8.8"};
        String lastNote = "timeout";
        for (String ip : targets) {
            DatagramSocket sock = null;
            try {
                sock = new DatagramSocket();
                sock.setSoTimeout(UDP_TIMEOUT_MS);
                byte[] pkt = new byte[sizeBytes];
                SecureRandom rng = new SecureRandom();
                pkt[0] = (byte) 0xC3;
                pkt[1] = 0x0a; pkt[2] = 0x0a; pkt[3] = 0x0a; pkt[4] = 0x0a; // unknown version → fast VN reply
                pkt[5] = 8;
                byte[] dcid = new byte[8];
                rng.nextBytes(dcid);
                System.arraycopy(dcid, 0, pkt, 6, 8);
                pkt[14] = 8;
                byte[] scid = new byte[8];
                rng.nextBytes(scid);
                System.arraycopy(scid, 0, pkt, 15, 8);

                InetAddress dst = InetAddress.getByName(ip);
                DatagramPacket out = new DatagramPacket(pkt, pkt.length, dst, 443);
                byte[] rx = new byte[1500];
                DatagramPacket in = new DatagramPacket(rx, rx.length);

                long t0 = System.nanoTime();
                sock.send(out);
                sock.receive(in);
                int ms = (int) Math.max(1, (System.nanoTime() - t0) / 1_000_000L);
                if (in.getLength() >= 7 && (rx[0] & 0x80) != 0) {
                    return new StepOutcome(sizeBytes, true, ms, "VN reply");
                }
                lastNote = "unexpected reply";
            } catch (Exception e) {
                lastNote = shortErr(e);
            } finally {
                if (sock != null) {
                    try { sock.close(); } catch (Exception ignored) {}
                }
            }
        }
        return new StepOutcome(sizeBytes, false, -1, lastNote);
    }

    private static boolean isCancelled(AtomicBoolean cancel) {
        return cancel != null && cancel.get();
    }

    private static String shortErr(Exception e) {
        String m = e.getMessage();
        if (m == null || m.trim().isEmpty()) return e.getClass().getSimpleName();
        m = m.trim();
        return m.length() > 36 ? m.substring(0, 36) + "…" : m;
    }
}
