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

    public final long rxBytesPerSec;
    public final long txBytesPerSec;

    public final int qualityScore;     // 0..100
    public final String qualityGrade;  // EXCELLENT, GOOD, FAIR, POOR, INTRANET, OFFLINE
    public final String netStatus;     // REAL INTERNET, INTRANET / DPI, DNS POISONED, DEGRADED, OFFLINE
    public final String transportLabel;// VPN + Wi-Fi, VPN + Mobile, Wi-Fi, Mobile, No Network
    public final String errorDetail;
    public final long timestampMs;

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
        this.rxBytesPerSec = rxBytesPerSec;
        this.txBytesPerSec = txBytesPerSec;
        this.qualityScore = qualityScore;
        this.qualityGrade = qualityGrade;
        this.netStatus = netStatus;
        this.transportLabel = transportLabel;
        this.errorDetail = errorDetail;
        this.timestampMs = timestampMs;
    }

    public ProbeResult withSpeeds(long rxBps, long txBps, String transport) {
        return new ProbeResult(
                targetDisplay, resolvedIp, dnsPoisoned,
                tcpSuccess, tcpMs,
                realAttempted, realSuccess, realDelayMs, dnsMs, httpStatus,
                jitterMs, tcpJitterMs, lossPercent,
                avgTcpMs, minTcpMs, maxTcpMs, avgRealMs,
                rxBps, txBps,
                qualityScore, qualityGrade, netStatus,
                transport != null ? transport : transportLabel,
                errorDetail, timestampMs
        );
    }

    public static String formatSpeed(long bytesPerSec) {
        if (bytesPerSec < 0) bytesPerSec = 0;
        if (bytesPerSec < 1024) {
            return bytesPerSec + " B/s";
        } else if (bytesPerSec < 1024 * 1024) {
            double kb = bytesPerSec / 1024.0;
            return kb >= 100 ? String.format("%.0f KB/s", kb) : String.format("%.1f KB/s", kb);
        } else {
            double mb = bytesPerSec / (1024.0 * 1024.0);
            return String.format("%.2f MB/s", mb);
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
