using System.Globalization;

namespace NetPulse;

public sealed record ProbeResult(
    long TimestampMs,
    string TargetDisplay,
    string ResolvedIp,
    string TransportLabel,
    int DnsMs,
    bool DnsPoisoned,
    bool TcpSuccess,
    int TcpMs,
    bool RealAttempted,
    bool RealSuccess,
    int RealDelayMs,
    int HttpStatus,
    int JitterMs,
    int TcpJitterMs,
    int LossPercent,
    int QualityScore,
    string QualityGrade,
    int AvgTcpMs,
    int MinTcpMs,
    int MaxTcpMs,
    int AvgRealMs,
    int Avg2TcpMs,
    int Avg2RealMs,
    int Avg2JitterMs,
    int Avg2Score,
    int Avg3TcpMs,
    int Avg3RealMs,
    int Avg3JitterMs,
    int Avg3Score,
    long RxBytesPerSec,
    long TxBytesPerSec,
    string ErrorDetail,
    bool SessionBreak = false)
{
    public int NotifTcpMs(int avgCount) => avgCount == 1 ? TcpMs : (avgCount == 3 ? Avg3TcpMs : Avg2TcpMs);
    public int NotifRealMs(int avgCount) => avgCount == 1 ? RealDelayMs : (avgCount == 3 ? Avg3RealMs : Avg2RealMs);
    public int NotifJitterMs(int avgCount) => avgCount == 1 ? JitterMs : (avgCount == 3 ? Avg3JitterMs : Avg2JitterMs);
    public int NotifScore(int avgCount) => avgCount == 1 ? QualityScore : (avgCount == 3 ? Avg3Score : Avg2Score);

    /// <summary>
    /// Strictly 5-char fixed-width speed in Bytes/sec (never bits): "    0", "<.01K", " 4.2K", " 128K", " 1.4M".
    /// </summary>
    public static string FormatFixedSpeed(long bytesPerSec)
    {
        if (bytesPerSec <= 0) return "    0";
        double kb = bytesPerSec / 1024.0;
        if (kb < 0.01) return "<.01K";
        if (kb < 10.0) return string.Format(CultureInfo.InvariantCulture, "{0,4:F2}K", kb);
        if (kb < 100.0) return string.Format(CultureInfo.InvariantCulture, "{0,4:F1}K", kb);
        if (kb < 1000.0) return string.Format(CultureInfo.InvariantCulture, "{0,4:F0}K", kb);
        double mb = kb / 1024.0;
        if (mb < 10.0) return string.Format(CultureInfo.InvariantCulture, "{0,4:F2}M", mb);
        if (mb < 100.0) return string.Format(CultureInfo.InvariantCulture, "{0,4:F1}M", mb);
        return string.Format(CultureInfo.InvariantCulture, "{0,4:F0}M", Math.Min(9999.0, mb));
    }

    public static string FormatCleanSpeed(long bytesPerSec) => FormatFixedSpeed(bytesPerSec).Trim();
}
