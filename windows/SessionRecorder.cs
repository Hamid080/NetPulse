using System.Globalization;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace NetPulse;

public static class SessionRecorder
{
    private const int MaxSavedLogs = 50;
    private const int MaxSamplesPerLog = 2000;

    public sealed class SampleRow
    {
        public long Ts { get; set; }
        public int Score { get; set; }
        public int TcpMs { get; set; }
        public int RealMs { get; set; }
        public int JitterMs { get; set; }
        public int LossPct { get; set; }
        public string Transport { get; set; } = "";
    }

    public sealed class SessionLog
    {
        public string Id { get; set; } = "";
        public string Label { get; set; } = "";
        public long StartTimeMs { get; set; }
        public long EndTimeMs { get; set; }
        public long DurationSec { get; set; }
        public string TimezoneLabel { get; set; } = "";
        public string Target { get; set; } = "";
        public int SampleCount { get; set; }
        public int AvgScore { get; set; }
        public int AvgTcpMs { get; set; }
        public int MinTcpMs { get; set; } = -1;
        public int P95TcpMs { get; set; } = -1;
        public int MaxTcpMs { get; set; } = -1;
        public int AvgRealMs { get; set; }
        public int MinRealMs { get; set; } = -1;
        public int P95RealMs { get; set; } = -1;
        public int MaxRealMs { get; set; } = -1;
        public int AvgJitterMs { get; set; }
        public int AvgLossPct { get; set; }
        public List<SampleRow> Rows { get; set; } = [];
    }

    private static readonly object LockObj = new();
    private static volatile bool _recording;
    private static long _startTimeMs;
    private static string _activeTarget = "";
    private static readonly List<SampleRow> ActiveRows = [];
    private static long _scoreSum, _tcpSum, _realSum, _jitterSum;
    private static int _tcpCount, _realCount, _jitterCount, _failedSamples, _totalSamples;

    private static string LogsPath => Path.Combine(AppPrefs.DataDir, "session_logs.json");
    private static readonly JsonSerializerOptions JsonOpts = new() { WriteIndented = false };

    public static bool IsRecording => _recording;
    public static long StartTimeMs => _startTimeMs;
    public static int ActiveSampleCount => _totalSamples;

    public static void StartRecording(string target)
    {
        lock (LockObj)
        {
            _recording = true;
            _startTimeMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            _activeTarget = target ?? "";
            ActiveRows.Clear();
            _scoreSum = _tcpSum = _realSum = _jitterSum = 0;
            _tcpCount = _realCount = _jitterCount = _failedSamples = _totalSamples = 0;
        }
    }

    public static void RecordSample(ProbeResult? r)
    {
        if (!_recording || r == null) return;
        lock (LockObj)
        {
            if (!_recording) return;
            _totalSamples++;
            _scoreSum += r.QualityScore;
            bool failed = (!r.TcpSuccess) || (r.RealAttempted && !r.RealSuccess) || r.DnsPoisoned;
            if (failed) _failedSamples++;
            if (r.TcpSuccess && r.TcpMs > 0) { _tcpSum += r.TcpMs; _tcpCount++; }
            if (r.RealAttempted && r.RealSuccess && r.RealDelayMs > 0) { _realSum += r.RealDelayMs; _realCount++; }
            if (r.JitterMs >= 0) { _jitterSum += r.JitterMs; _jitterCount++; }

            int recLossSoFar = (int)Math.Round(_failedSamples * 100.0 / _totalSamples);
            if (ActiveRows.Count < MaxSamplesPerLog)
            {
                ActiveRows.Add(new SampleRow
                {
                    Ts = r.TimestampMs > 0 ? r.TimestampMs : DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
                    Score = r.QualityScore,
                    TcpMs = r.TcpSuccess ? r.TcpMs : -1,
                    RealMs = (r.RealAttempted && r.RealSuccess) ? r.RealDelayMs : -1,
                    JitterMs = r.JitterMs,
                    LossPct = recLossSoFar,
                    Transport = r.TransportLabel
                });
            }
        }
    }

    private static (int Min, int P95, int Max) ComputeStats(List<int> vals)
    {
        if (vals.Count == 0) return (-1, -1, -1);
        vals.Sort();
        int n = vals.Count;
        int p95Idx = Math.Clamp((int)Math.Ceiling(n * 0.95) - 1, 0, n - 1);
        return (vals[0], vals[p95Idx], vals[n - 1]);
    }

    public static SessionLog? StopRecording()
    {
        lock (LockObj)
        {
            if (!_recording) return null;
            _recording = false;
            long endMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            long durSec = Math.Max(1L, (endMs - _startTimeMs) / 1000L);

            var tcpVals = ActiveRows.Where(r => r.TcpMs > 0).Select(r => r.TcpMs).ToList();
            var realVals = ActiveRows.Where(r => r.RealMs > 0).Select(r => r.RealMs).ToList();
            var tcpSt = ComputeStats(tcpVals);
            var realSt = ComputeStats(realVals);

            var log = new SessionLog
            {
                Id = endMs.ToString(CultureInfo.InvariantCulture),
                Label = "",
                StartTimeMs = _startTimeMs,
                EndTimeMs = endMs,
                DurationSec = durSec,
                TimezoneLabel = GetLocalTimezoneLabel(),
                Target = _activeTarget,
                SampleCount = _totalSamples,
                AvgScore = _totalSamples > 0 ? (int)Math.Round((double)_scoreSum / _totalSamples) : 0,
                AvgTcpMs = _tcpCount > 0 ? (int)Math.Round((double)_tcpSum / _tcpCount) : -1,
                MinTcpMs = tcpSt.Min,
                P95TcpMs = tcpSt.P95,
                MaxTcpMs = tcpSt.Max,
                AvgRealMs = _realCount > 0 ? (int)Math.Round((double)_realSum / _realCount) : -1,
                MinRealMs = realSt.Min,
                P95RealMs = realSt.P95,
                MaxRealMs = realSt.Max,
                AvgJitterMs = _jitterCount > 0 ? (int)Math.Round((double)_jitterSum / _jitterCount) : 0,
                AvgLossPct = _totalSamples > 0 ? (int)Math.Round(_failedSamples * 100.0 / _totalSamples) : 0,
                Rows = new List<SampleRow>(ActiveRows)
            };
            ActiveRows.Clear();

            var all = LoadLogsLocked();
            all.Insert(0, log);
            if (all.Count > MaxSavedLogs) all.RemoveRange(MaxSavedLogs, all.Count - MaxSavedLogs);
            SaveLogsLocked(all);
            return log;
        }
    }

    public static List<SessionLog> LoadLogs()
    {
        lock (LockObj) return LoadLogsLocked();
    }

    public static SessionLog? UpdateLogLabel(string id, string label)
    {
        lock (LockObj)
        {
            var all = LoadLogsLocked();
            var found = all.FirstOrDefault(l => l.Id == id);
            if (found == null) return null;
            found.Label = (label ?? "").Trim();
            SaveLogsLocked(all);
            return found;
        }
    }

    public static void DeleteLog(string id)
    {
        lock (LockObj)
        {
            var all = LoadLogsLocked();
            all.RemoveAll(l => l.Id == id);
            SaveLogsLocked(all);
        }
    }

    private static List<SessionLog> LoadLogsLocked()
    {
        try
        {
            if (!File.Exists(LogsPath)) return [];
            var logs = JsonSerializer.Deserialize<List<SessionLog>>(File.ReadAllText(LogsPath));
            return logs ?? [];
        }
        catch { return []; }
    }

    private static void SaveLogsLocked(List<SessionLog> logs)
    {
        try
        {
            string tmp = LogsPath + ".tmp";
            File.WriteAllText(tmp, JsonSerializer.Serialize(logs, JsonOpts));
            File.Move(tmp, LogsPath, overwrite: true);
        }
        catch { }
    }

    public static string GetLocalTimezoneLabel()
    {
        var tz = TimeZoneInfo.Local;
        var off = tz.GetUtcOffset(DateTimeOffset.Now);
        string sign = off >= TimeSpan.Zero ? "+" : "-";
        var abs = off.Duration();
        return $"{tz.Id} (UTC{sign}{abs.Hours:D2}:{abs.Minutes:D2})";
    }

    public static string FormatLocalDateTime(long ms) =>
        DateTimeOffset.FromUnixTimeMilliseconds(ms).ToLocalTime().ToString("yyyy-MM-dd HH:mm:ss", CultureInfo.InvariantCulture);

    public static string FormatLocalTime(long ms) =>
        DateTimeOffset.FromUnixTimeMilliseconds(ms).ToLocalTime().ToString("HH:mm:ss", CultureInfo.InvariantCulture);

    public static string FormatDuration(long sec)
    {
        if (sec < 60) return $"{sec}s";
        long mins = sec / 60, rem = sec % 60;
        if (mins < 60) return rem == 0 ? $"{mins}m" : $"{mins}m {rem}s";
        long hrs = mins / 60, rMin = mins % 60;
        return rMin == 0 ? $"{hrs}h" : $"{hrs}h {rMin}m";
    }

    private static string FmtMs(int ms) => ms > 0 ? $"{ms} ms" : "--";

    public static string BuildMarkdown(SessionLog log)
    {
        var sb = new StringBuilder();
        sb.Append("# NetPulse Session Log");
        if (!string.IsNullOrEmpty(log.Label)) sb.Append(" — ").Append(log.Label);
        sb.Append("\n\n");
        if (!string.IsNullOrEmpty(log.Label)) sb.Append("- **Label:** ").Append(log.Label).Append('\n');
        sb.Append("- **Start:** ").Append(FormatLocalDateTime(log.StartTimeMs)).Append('\n');
        sb.Append("- **End:** ").Append(FormatLocalDateTime(log.EndTimeMs)).Append('\n');
        sb.Append("- **Timezone:** ").Append(log.TimezoneLabel).Append('\n');
        sb.Append("- **Duration:** ").Append(FormatDuration(log.DurationSec)).Append('\n');
        sb.Append("- **Target:** `").Append(log.Target).Append("`\n");
        sb.Append("- **Samples:** ").Append(log.SampleCount).Append("\n\n");

        sb.Append("## Summary\n\n");
        sb.Append("| Metric | Min | Avg | P95 | Max |\n");
        sb.Append("|---|---:|---:|---:|---:|\n");
        sb.Append($"| Real Delay | {FmtMs(log.MinRealMs)} | **{FmtMs(log.AvgRealMs)}** | {FmtMs(log.P95RealMs)} | {FmtMs(log.MaxRealMs)} |\n");
        sb.Append($"| TCPing | {FmtMs(log.MinTcpMs)} | **{FmtMs(log.AvgTcpMs)}** | {FmtMs(log.P95TcpMs)} | {FmtMs(log.MaxTcpMs)} |\n\n");

        sb.Append($"- **Avg Quality Score:** **{log.AvgScore}%**\n");
        sb.Append($"- **Avg Jitter:** {log.AvgJitterMs} ms\n");
        sb.Append($"- **Recording Probe Loss:** {log.AvgLossPct}%\n\n");

        if (log.Rows.Count > 0)
        {
            sb.Append("## Probe Samples\n\n");
            sb.Append("| Time | Score | TCPing | Real Delay | Jitter | Loss | Network |\n");
            sb.Append("|---|---:|---:|---:|---:|---:|---|\n");
            foreach (var r in log.Rows)
            {
                sb.Append($"| {FormatLocalTime(r.Ts)} | {r.Score}% | {(r.TcpMs > 0 ? $"{r.TcpMs} ms" : "FAIL")} | {(r.RealMs > 0 ? $"{r.RealMs} ms" : "--")} | {r.JitterMs} ms | {r.LossPct}% | {r.Transport} |\n");
            }
        }
        return sb.ToString();
    }

    public static string ExportMarkdownToDownloads(SessionLog log)
    {
        string downloads = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
            "Downloads");
        Directory.CreateDirectory(downloads);

        string stamp = DateTimeOffset.FromUnixTimeMilliseconds(log.StartTimeMs)
            .ToLocalTime().ToString("yyyyMMdd-HHmmss", CultureInfo.InvariantCulture);
        string slug = Regex.Replace(log.Label ?? "", @"[^a-zA-Z0-9._-]+", "-").Trim('-');
        if (slug.Length > 28) slug = slug[..28];
        string filename = string.IsNullOrEmpty(slug)
            ? $"NetPulse-log-{stamp}.md"
            : $"NetPulse-log-{slug}-{stamp}.md";

        string fullPath = Path.Combine(downloads, filename);
        File.WriteAllText(fullPath, BuildMarkdown(log), Encoding.UTF8);
        return $"Downloads\\{filename}";
    }
}
