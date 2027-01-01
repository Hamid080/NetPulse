package com.netpulse.monitor;

public final class ProbeResult {
    public final String targetDisplay;
    public final String resolvedIp;
    public final boolean dnsPoisoned;

    public final boolean tcpSuccess;
    public final int tcpMs;        // -1 if failed

    public final boolean realAttempted;
    public final boolean realSuccess;
    public final int realDelayMs;  // -1 if failed or not attempted (DNS+TCP+TLS+TTFB)
    public final int dnsMs;        // -1 if IP or failed
    public final int httpStatus;   // 0 if none

    public final int jitterMs;     // rolling mean |delta RTT|
    public final int tcpJitterMs;  // rolling TCP-only jitter
    public final int lossPercent;  // 0..100 over rolling window

    public final int avgTcpMs;
    public final int minTcpMs;
    public final int maxTcpMs;
    public final int avgRealMs;

    // 2-probe & 3-probe rolling averages for steady notification display
    public final int avg2TcpMs;
    public final int avg2RealMs;
    public final int avg2JitterMs;
    public final int avg2Score;

    public final int avg3TcpMs;
    public final int avg3RealMs;
    public final int avg3JitterMs;
    public final int avg3Score;

    public final long rxBytesPerSec;
    public final long txBytesPerSec;

    public final int qualityScore;     // 0..100
    public final String qualityGrade;  // EXCELLENT, GOOD, FAIR, POOR, INTRANET, OFFLINE
    public final String netStatus;     // REAL INTERNET, INTRANET / DPI, DNS POISONED, DEGRADED, OFFLINE
    public final String transportLabel;// VPN + Wi-Fi, VPN + Mobile, Wi-Fi, Mobile, No Network
    public final String errorDetail;
    public final long timestampMs;
    public final boolean sessionBreak;
    public final String baselineDelta; // optional passive baseline deviation note

    public ProbeResult(
            String targetDisplay,
            String resolvedIp,
            boolean dnsPoisoned,
            boolean tcpSuccess,
            int tcpMs,
            boolean realAttempted,
            boolean realSuccess,
            int realDelayMs,
            int dnsMs,
            int httpStatus,
            int jitterMs,
            int tcpJitterMs,
            int lossPercent,
            int avgTcpMs,
            int minTcpMs,
            int maxTcpMs,
            int avgRealMs,
            int avg2TcpMs,
            int avg2RealMs,
            int avg2JitterMs,
            int avg2Score,
            int avg3TcpMs,
            int avg3RealMs,
            int avg3JitterMs,
            int avg3Score,
            long rxBytesPerSec,
            long txBytesPerSec,
            int qualityScore,
            String qualityGrade,
            String netStatus,
            String transportLabel,
            String errorDetail,
            long timestampMs
    ) {
        this.targetDisplay = targetDisplay;
        this.resolvedIp = resolvedIp;
        this.dnsPoisoned = dnsPoisoned;
        this.tcpSuccess = tcpSuccess;
        this.tcpMs = tcpMs;
        this.realAttempted = realAttempted;
        this.realSuccess = realSuccess;
        this.realDelayMs = realDelayMs;
        this.dnsMs = dnsMs;
        this.httpStatus = httpStatus;
        this.jitterMs = jitterMs;
        this.tcpJitterMs = tcpJitterMs;
        this.lossPercent = lossPercent;
        this.avgTcpMs = avgTcpMs;
        this.minTcpMs = minTcpMs;
        this.maxTcpMs = maxTcpMs;
        this.avgRealMs = avgRealMs;
        this.avg2TcpMs = avg2TcpMs;
        this.avg2RealMs = avg2RealMs;
        this.avg2JitterMs = avg2JitterMs;
        this.avg2Score = avg2Score;
        this.avg3TcpMs = avg3TcpMs;
        this.avg3RealMs = avg3RealMs;
        this.avg3JitterMs = avg3JitterMs;
        this.avg3Score = avg3Score;
        this.rxBytesPerSec = rxBytesPerSec;
        this.txBytesPerSec = txBytesPerSec;
        this.qualityScore = qualityScore;
        this.qualityGrade = qualityGrade;
        this.netStatus = netStatus;
        this.transportLabel = transportLabel;
        this.errorDetail = errorDetail;
        this.timestampMs = timestampMs;
        this.sessionBreak = false;
        this.baselineDelta = "";
    }

    private ProbeResult(ProbeResult src, long rxBps, long txBps, String transport, boolean sessionBreak, String baselineDelta) {
        this.targetDisplay = src.targetDisplay;
        this.resolvedIp = src.resolvedIp;
        this.dnsPoisoned = src.dnsPoisoned;
        this.tcpSuccess = src.tcpSuccess;
        this.tcpMs = src.tcpMs;
        this.realAttempted = src.realAttempted;
        this.realSuccess = src.realSuccess;
        this.realDelayMs = src.realDelayMs;
        this.dnsMs = src.dnsMs;
        this.httpStatus = src.httpStatus;
        this.jitterMs = src.jitterMs;
        this.tcpJitterMs = src.tcpJitterMs;
        this.lossPercent = src.lossPercent;
        this.avgTcpMs = src.avgTcpMs;
        this.minTcpMs = src.minTcpMs;
        this.maxTcpMs = src.maxTcpMs;
        this.avgRealMs = src.avgRealMs;
        this.avg2TcpMs = src.avg2TcpMs;
        this.avg2RealMs = src.avg2RealMs;
        this.avg2JitterMs = src.avg2JitterMs;
        this.avg2Score = src.avg2Score;
        this.avg3TcpMs = src.avg3TcpMs;
        this.avg3RealMs = src.avg3RealMs;
        this.avg3JitterMs = src.avg3JitterMs;
        this.avg3Score = src.avg3Score;
        this.rxBytesPerSec = rxBps;
        this.txBytesPerSec = txBps;
        this.qualityScore = src.qualityScore;
        this.qualityGrade = src.qualityGrade;
        this.netStatus = src.netStatus;
        this.transportLabel = transport != null ? transport : src.transportLabel;
        this.errorDetail = src.errorDetail;
        this.timestampMs = src.timestampMs;
        this.sessionBreak = sessionBreak;
        this.baselineDelta = baselineDelta != null ? baselineDelta : "";
    }

    public ProbeResult withSpeeds(long rxBps, long txBps, String transport) {
        return new ProbeResult(this, rxBps, txBps, transport, this.sessionBreak, this.baselineDelta);
    }

    public ProbeResult withSessionBreak(boolean isBreak) {
        return new ProbeResult(this, this.rxBytesPerSec, this.txBytesPerSec, this.transportLabel, isBreak, this.baselineDelta);
    }

    public ProbeResult withBaselineDelta(String delta) {
        return new ProbeResult(this, this.rxBytesPerSec, this.txBytesPerSec, this.transportLabel, this.sessionBreak, delta);
    }

    public int notifTcpMs(int avgCount) {
        if (avgCount == 1) return tcpSuccess ? tcpMs : -1;
        if (avgCount == 2) return avg2TcpMs;
        return avg3TcpMs;
    }

    public int notifRealMs(int avgCount) {
        if (avgCount == 1) return realSuccess ? realDelayMs : -1;
        if (avgCount == 2) return avg2RealMs;
        return avg3RealMs;
    }

    public int notifJitterMs(int avgCount) {
        if (avgCount == 1) return jitterMs;
        if (avgCount == 2) return avg2JitterMs;
        return avg3JitterMs;
    }

    public int notifScore(int avgCount) {
        if (avgCount == 1) return qualityScore;
        if (avgCount == 2) return avg2Score;
        return avg3Score;
    }

    public static String formatSpeed(long bytesPerSec) {
        return formatFixedSpeed(bytesPerSec).trim();
    }

    /** Strictly 6 characters wide, never shows Bytes: 0, <0.01K, 0.01K..999K, 1.00M..999M. */
    public static String formatFixedSpeed(long bytesPerSec) {
        if (bytesPerSec <= 0) {
            return "     0";
        }
        double kb = bytesPerSec / 1024.0;
        if (kb < 0.01) {
            return "<0.01K";
        } else if (kb < 9.995) {
            return String.format(java.util.Locale.US, "%5.2fK", kb);
        } else if (kb < 99.95) {
            return String.format(java.util.Locale.US, "%5.1fK", kb);
        } else if (kb < 999.5) {
            return String.format(java.util.Locale.US, "%5.0fK", kb);
        } else {
            double mb = bytesPerSec / (1024.0 * 1024.0);
            if (mb < 9.995) {
                return String.format(java.util.Locale.US, "%5.2fM", mb);
            } else if (mb < 99.95) {
                return String.format(java.util.Locale.US, "%5.1fM", mb);
            } else {
                return String.format(java.util.Locale.US, "%5.0fM", Math.min(999.0, mb));
            }
        }
    }

    public static String formatCompactSpeed(long bytesPerSec) {
        if (bytesPerSec < 0) bytesPerSec = 0;
        if (bytesPerSec < 1024) {
            return bytesPerSec + "B";
        } else if (bytesPerSec < 1024 * 1024) {
            double kb = bytesPerSec / 1024.0;
            return kb >= 10 ? String.format("%.0fK", kb) : String.format("%.1fK", kb);
        } else {
            double mb = bytesPerSec / (1024.0 * 1024.0);
            return String.format("%.1fM", mb);
        }
    }
}
