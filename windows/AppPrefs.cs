using System.Text.Json;
using Microsoft.Win32;

namespace NetPulse;

public sealed class AppPrefs
{
    public const string MODE_FULL_HTTPS = "FULL_HTTPS";
    public const string MODE_TCP_ONLY = "TCP_ONLY";

    public const string ICON_SCORE = "SCORE";
    public const string ICON_REAL_MS = "REAL_MS";
    public const string ICON_TCP_MS = "TCP_MS";

    public const string SPEED_TOTAL = "TOTAL";
    public const string SPEED_SEPARATE = "SEPARATE";
    public const string SPEED_OFF = "OFF";

    public const string APP_MODE_NORMAL = "NORMAL";
    public const string APP_MODE_PRO = "PRO";

    public static readonly int[] OutageThresholds = [5, 4, 3, 2, 0];
    public static readonly int[] OutageDurationsSec = [0, 30, 60, 120];
    public const int DefaultOutageThreshold = 0;      // 0% (hitting zero)
    public const int DefaultOutageDurationSec = 60;   // 1 min

    public static readonly string[] DefaultPresets =
    [
        "cp.cloudflare.com:443",
        "www.gstatic.com:443",
        "am.i.mullvad.net:443",
        "1.1.1.1:443",
        "8.8.8.8:443",
        "github.com:443"
    ];

    public string Target { get; set; } = "cp.cloudflare.com:443";
    public string Mode { get; set; } = MODE_FULL_HTTPS;
    public int IntervalSec { get; set; } = 10;
    public string IconMode { get; set; } = ICON_SCORE;
    public string SpeedMode { get; set; } = SPEED_TOTAL;
    public int SpeedAvgSec { get; set; } = 3;
    public int MetricAvgCount { get; set; } = 2;
    public int BurstMb { get; set; } = 3;
    public string AppMode { get; set; } = APP_MODE_PRO;
    public bool FirstLaunchDone { get; set; } = false;
    public bool ProShowTcp { get; set; } = true;
    public bool ProShowRd { get; set; } = true;
    public bool ProShowJitter { get; set; } = true;
    public bool ProShowLoss { get; set; } = true;
    public bool AutoRefreshNetwork { get; set; } = true;
    public bool OutageAlertEnabled { get; set; } = true;
    public int OutageAlertThreshold { get; set; } = DefaultOutageThreshold;
    public int OutageAlertDurationSec { get; set; } = DefaultOutageDurationSec;
    public bool StartWithWindows { get; set; } = false;
    public long LastUpdateCheckMs { get; set; } = 0;
    public List<string> CustomTargets { get; set; } = [];

    public bool IsProMode => AppMode == APP_MODE_PRO;
    public bool IsSpeedEnabled => SpeedMode != SPEED_OFF;

    public static string DataDir
    {
        get
        {
            string dir = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
                "NetPulse");
            Directory.CreateDirectory(dir);
            return dir;
        }
    }

    private static string SettingsPath => Path.Combine(DataDir, "settings.json");

    private static readonly JsonSerializerOptions JsonOpts = new() { WriteIndented = true };

    public static AppPrefs Load()
    {
        try
        {
            if (File.Exists(SettingsPath))
            {
                string json = File.ReadAllText(SettingsPath);
                var p = JsonSerializer.Deserialize<AppPrefs>(json);
                if (p != null)
                {
                    p.Sanitize();
                    return p;
                }
            }
        }
        catch { }
        var def = new AppPrefs();
        def.Sanitize();
        return def;
    }

    public void Save()
    {
        try
        {
            Sanitize();
            File.WriteAllText(SettingsPath, JsonSerializer.Serialize(this, JsonOpts));
        }
        catch { }
    }

    public void Sanitize()
    {
        Target = string.IsNullOrWhiteSpace(Target) ? "cp.cloudflare.com:443" : Target.Trim();
        if (Mode != MODE_TCP_ONLY) Mode = MODE_FULL_HTTPS;
        IntervalSec = Math.Clamp(IntervalSec, 2, 60);
        if (IconMode != ICON_REAL_MS && IconMode != ICON_TCP_MS) IconMode = ICON_SCORE;
        if (SpeedMode != SPEED_SEPARATE && SpeedMode != SPEED_OFF) SpeedMode = SPEED_TOTAL;
        if (SpeedAvgSec is not (1 or 2 or 3)) SpeedAvgSec = 3;
        if (MetricAvgCount is not (1 or 2 or 3)) MetricAvgCount = 2;
        BurstMb = Math.Clamp(BurstMb, 1, 100);
        if (OutageAlertThreshold is not (5 or 4 or 3 or 2 or 0)) OutageAlertThreshold = DefaultOutageThreshold;
        if (OutageAlertDurationSec is not (0 or 30 or 60 or 120)) OutageAlertDurationSec = DefaultOutageDurationSec;
        if (AppMode != APP_MODE_NORMAL) AppMode = APP_MODE_PRO;
        CustomTargets ??= [];
    }

    public void AddCustomTarget(string target)
    {
        string clean = target.Trim();
        if (string.IsNullOrEmpty(clean)) return;
        if (DefaultPresets.Contains(clean, StringComparer.OrdinalIgnoreCase)) return;
        CustomTargets.RemoveAll(t => t.Equals(clean, StringComparison.OrdinalIgnoreCase));
        CustomTargets.Insert(0, clean);
        if (CustomTargets.Count > 10) CustomTargets.RemoveRange(10, CustomTargets.Count - 10);
    }

    public List<string> GetAllTargets()
    {
        var list = new List<string>(DefaultPresets);
        foreach (string c in CustomTargets)
        {
            if (!list.Contains(c, StringComparer.OrdinalIgnoreCase)) list.Add(c);
        }
        return list;
    }

    public void SetSpeedEnabled(bool enabled)
    {
        if (!enabled) SpeedMode = SPEED_OFF;
        else if (SpeedMode == SPEED_OFF) SpeedMode = SPEED_TOTAL;
    }

    public void ResetToDefaults()
    {
        Target = "cp.cloudflare.com:443";
        Mode = MODE_FULL_HTTPS;
        IntervalSec = 10;
        IconMode = ICON_SCORE;
        SpeedMode = SPEED_TOTAL;
        SpeedAvgSec = 3;
        MetricAvgCount = 2;
        BurstMb = 3;
        ProShowTcp = true;
        ProShowRd = true;
        ProShowJitter = true;
        ProShowLoss = true;
        AutoRefreshNetwork = true;
        OutageAlertEnabled = true;
        OutageAlertThreshold = DefaultOutageThreshold;
        OutageAlertDurationSec = DefaultOutageDurationSec;
        Save();
    }

    public void ApplyStartupRegistry()
    {
        try
        {
            using RegistryKey? key = Registry.CurrentUser.OpenSubKey(
                @"Software\Microsoft\Windows\CurrentVersion\Run", writable: true);
            if (key == null) return;
            if (StartWithWindows)
            {
                string? exe = Environment.ProcessPath;
                if (!string.IsNullOrEmpty(exe))
                    key.SetValue("NetPulse", $"\"{exe}\" --minimized");
            }
            else
            {
                key.DeleteValue("NetPulse", throwOnMissingValue: false);
            }
        }
        catch { }
    }
}
