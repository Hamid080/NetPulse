using System.Net.Http;
using System.Text.Json;

namespace NetPulse;

public static class UpdateChecker
{
    private const string LatestReleaseApi = "https://api.github.com/repos/Hamid080/NetPulse/releases/latest";
    public const string ReleasesPage = "https://github.com/Hamid080/NetPulse/releases/latest";
    public const string RepoPage = "https://github.com/Hamid080/NetPulse";

    public sealed record UpdateInfo(bool Ok, bool HasUpdate, string LatestTag, string DownloadUrl, string ReleaseUrl, string Notes, string Error);

    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromSeconds(8) };

    public static async Task<UpdateInfo> CheckLatestAsync(string currentVersion)
    {
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, LatestReleaseApi);
            req.Headers.Add("Accept", "application/vnd.github+json");
            req.Headers.UserAgent.ParseAdd($"NetPulse-Windows/{currentVersion}");
            using var resp = await Http.SendAsync(req);
            if ((int)resp.StatusCode == 404)
                return new UpdateInfo(true, false, currentVersion, ReleasesPage, ReleasesPage, "", "No releases yet");
            if (!resp.IsSuccessStatusCode)
                return new UpdateInfo(false, false, "", ReleasesPage, ReleasesPage, "", $"GitHub HTTP {(int)resp.StatusCode}");

            string json = await resp.Content.ReadAsStringAsync();
            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;

            string tag = root.TryGetProperty("tag_name", out var pt) ? (pt.GetString() ?? "").Trim() : "";
            string htmlUrl = root.TryGetProperty("html_url", out var ph) ? (ph.GetString() ?? ReleasesPage).Trim() : ReleasesPage;
            string body = root.TryGetProperty("body", out var pb) ? (pb.GetString() ?? "").Trim() : "";
            if (body.Length > 320) body = body[..317].Trim() + "…";

            string exeUrl = htmlUrl;
            if (root.TryGetProperty("assets", out var assets) && assets.ValueKind == JsonValueKind.Array)
            {
                bool isLiteBuild = IsLiteEdition();
                string? standaloneUrl = null;
                string? liteUrl = null;
                string? anyExeUrl = null;
                foreach (var a in assets.EnumerateArray())
                {
                    string name = a.TryGetProperty("name", out var pn) ? (pn.GetString() ?? "") : "";
                    string dl = a.TryGetProperty("browser_download_url", out var pd) ? (pd.GetString() ?? "") : "";
                    if (!name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) || string.IsNullOrEmpty(dl))
                        continue;
                    anyExeUrl ??= dl;
                    if (name.Contains("Standalone", StringComparison.OrdinalIgnoreCase))
                        standaloneUrl = dl;
                    else if (name.Contains("Lite", StringComparison.OrdinalIgnoreCase))
                        liteUrl = dl;
                }
                exeUrl = (isLiteBuild ? (liteUrl ?? standaloneUrl) : (standaloneUrl ?? liteUrl))
                    ?? anyExeUrl
                    ?? htmlUrl;
            }

            bool newer = !string.IsNullOrEmpty(tag) && IsNewerVersion(tag, currentVersion);
            return new UpdateInfo(true, newer, tag, exeUrl, htmlUrl, body, "");
        }
        catch (Exception e)
        {
            return new UpdateInfo(false, false, "", ReleasesPage, ReleasesPage, "", e.Message);
        }
    }

    private static bool IsLiteEdition()
    {
        try
        {
            string? exe = Environment.ProcessPath;
            if (!string.IsNullOrEmpty(exe) && File.Exists(exe))
            {
                // Standalone single-file build embeds .NET 8 runtime (>50 MB); Lite build is ~300 KB
                return new FileInfo(exe).Length < 5L * 1024L * 1024L;
            }
        }
        catch { }
        return false;
    }

    public static bool IsNewerVersion(string remote, string local)
    {
        int[] r = ParseVersion(remote);
        int[] l = ParseVersion(local);
        int len = Math.Max(r.Length, l.Length);
        for (int i = 0; i < len; i++)
        {
            int rv = i < r.Length ? r[i] : 0;
            int lv = i < l.Length ? l[i] : 0;
            if (rv != lv) return rv > lv;
        }
        return false;
    }

    private static int[] ParseVersion(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return [0];
        string s = raw.Trim();
        if (s.StartsWith('v') || s.StartsWith('V')) s = s[1..];
        int dash = s.IndexOf('-');
        if (dash >= 0) s = s[..dash];
        return s.Split('.').Select(p => int.TryParse(p, out int v) ? v : 0).ToArray();
    }
}
