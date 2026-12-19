using System.Diagnostics;
using System.Globalization;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;

namespace NetPulse;

/// <summary>
/// On-demand, zero-dependency network diagnostics suite tailored for Iran &amp; restricted networks.
/// Parity with Android DiagnosticEngine: 3-Way Fault Attribution, DNS &amp; Encrypted DNS (DoH/DoT),
/// DPI &amp; Mid-Stream Stall (512 KB), VPN &amp; UDP/QUIC Readiness, Smart Speedtest (1 vs 4 Stream),
/// and Offline HTML Report export with IP redaction.
/// </summary>
public static class DiagnosticEngine
{
    public const string UserAgent = "NetPulse/2.8";
    private const int StallTargetBytes = 524_288; // 512 KB
    private static readonly Regex Ipv4Regex = new(@"\b(\d{1,3}\.\d{1,3})\.(\d{1,3}\.\d{1,3})\b", RegexOptions.Compiled);

    private static readonly HttpClient DiagHttp = new(new SocketsHttpHandler
    {
        PooledConnectionLifetime = TimeSpan.FromSeconds(15),
        ConnectTimeout = TimeSpan.FromMilliseconds(3500),
        UseProxy = false
    })
    {
        Timeout = TimeSpan.FromSeconds(12)
    };

    public sealed record ModuleResult(
        string Key,
        string Title,
        string Status,   // OK, WARN, FAIL, INFO
        string Headline,
        string Details,
        long ElapsedMs);

    public sealed record FullReport(
        long TimestampMs,
        string Transport,
        bool Redacted,
        List<ModuleResult> Modules);

    // -------------------------------------------------------------------------
    // 1. 3-WAY FAULT ATTRIBUTION (Gateway -> Domestic IR -> International)
    // -------------------------------------------------------------------------

    public static async Task<ModuleResult> RunFaultAttributionAsync(bool redact, CancellationToken ct)
    {
        var sw = Stopwatch.StartNew();
        var sb = new StringBuilder();

        string? gwIp = FindDefaultGatewayIp();
        bool gwOk = false;
        int gwMs = -1;
        if (!string.IsNullOrEmpty(gwIp))
        {
            try
            {
                using var ping = new Ping();
                var reply = await ping.SendPingAsync(gwIp, 1200).ConfigureAwait(false);
                if (reply.Status == IPStatus.Success)
                {
                    gwOk = true;
                    gwMs = (int)Math.Max(1, reply.RoundtripTime);
                }
            }
            catch { }

            if (!gwOk)
            {
                int p53 = await QuickTcpMsAsync(gwIp, 53, 800, ct).ConfigureAwait(false);
                int p80 = p53 > 0 ? p53 : await QuickTcpMsAsync(gwIp, 80, 800, ct).ConfigureAwait(false);
                if (p80 > 0)
                {
                    gwOk = true;
                    gwMs = p80;
                }
            }
        }

        string shownGw = string.IsNullOrEmpty(gwIp) ? "N/A" : (redact ? RedactIp(gwIp) : gwIp);
        if (string.IsNullOrEmpty(gwIp))
            sb.AppendLine("Tier 1 Local Gateway : Not exposed (VPN/virtual)");
        else if (gwOk)
            sb.AppendLine($"Tier 1 Local Gateway : OK ({shownGw}, {gwMs} ms)");
        else
            sb.AppendLine($"Tier 1 Local Gateway : No reply ({shownGw})");

        if (ct.IsCancellationRequested) return CancelledResult("attribution", "3-Way Fault Attribution", sw);

        var domesticTargets = new (string Label, string Host)[]
        {
            ("Aparat", "www.aparat.com"),
            ("Digikala", "www.digikala.com"),
            ("Shaparak", "shaparak.ir")
        };
        int domOk = 0, domBest = int.MaxValue;
        foreach (var (label, host) in domesticTargets)
        {
            if (ct.IsCancellationRequested) return CancelledResult("attribution", "3-Way Fault Attribution", sw);
            int ms = await QuickTlsHeadMsAsync(host, 443, 3000, ct).ConfigureAwait(false);
            if (ms > 0) { domOk++; if (ms < domBest) domBest = ms; }
            sb.AppendLine($"Tier 2 IR {label,-10} : {(ms > 0 ? $"OK ({ms} ms)" : "FAIL")}");
        }

        var intlTargets = new (string Label, string Host)[]
        {
            ("Cloudflare", "cp.cloudflare.com"),
            ("Google", "www.gstatic.com"),
            ("GitHub", "github.com")
        };
        int intlOk = 0, intlBest = int.MaxValue;
        foreach (var (label, host) in intlTargets)
        {
            if (ct.IsCancellationRequested) return CancelledResult("attribution", "3-Way Fault Attribution", sw);
            int ms = await QuickTlsHeadMsAsync(host, 443, 3500, ct).ConfigureAwait(false);
            if (ms > 0) { intlOk++; if (ms < intlBest) intlBest = ms; }
            sb.AppendLine($"Tier 3 Intl {label,-8} : {(ms > 0 ? $"OK ({ms} ms)" : "FAIL")}");
        }

        string status, headline;
        if (intlOk >= 2 && domOk >= 1)
        {
            status = "OK";
            headline = $"Healthy path (IR {domBest}ms • Intl {intlBest}ms)";
        }
        else if (domOk >= 1 && intlOk == 0)
        {
            status = "FAIL";
            headline = "ISP / International Filtering (IR OK, Intl blocked)";
        }
        else if (domOk >= 1 && intlOk == 1)
        {
            status = "WARN";
            headline = "Partial International Disruption (IR OK, Intl degraded)";
        }
        else if (!string.IsNullOrEmpty(gwIp) && !gwOk && domOk == 0 && intlOk == 0)
        {
            status = "FAIL";
            headline = "Local Wi-Fi / Router Issue (Gateway unreachable)";
        }
        else if (domOk == 0 && intlOk >= 1)
        {
            status = "INFO";
            headline = "VPN / Foreign Route Active (Intl OK, IR unreachable)";
        }
        else
        {
            status = "FAIL";
            headline = "No Internet Access (Both IR and Intl failed)";
        }

        return new ModuleResult("attribution", "3-Way Fault Attribution", status, headline, sb.ToString().Trim(), Math.Max(1, sw.ElapsedMilliseconds));
    }

    // -------------------------------------------------------------------------
    // 2. DNS & ENCRYPTED DNS LAB (System DNS + Bare-IP DoH + DoT 853)
    // -------------------------------------------------------------------------

    public static async Task<ModuleResult> RunDnsLabAsync(bool redact, CancellationToken ct)
    {
        var sw = Stopwatch.StartNew();
        var sb = new StringBuilder();

        string[] domains = ["youtube.com", "telegram.org", "x.com", "github.com", "google.com"];
        int poisoned = 0;
        bool safeSearch = false;

        sb.AppendLine("[System DNS]");
        foreach (string d in domains)
        {
            if (ct.IsCancellationRequested) return CancelledResult("dns", "DNS & Encrypted DNS Lab", sw);
            try
            {
                var dt = Stopwatch.StartNew();
                var addrs = await Dns.GetHostAddressesAsync(d, ct).ConfigureAwait(false);
                var addr = addrs.FirstOrDefault(a => a.AddressFamily == AddressFamily.InterNetwork) ?? addrs.FirstOrDefault();
                string ip = addr?.ToString() ?? "?";
                int ms = (int)Math.Max(1, dt.ElapsedMilliseconds);
                bool sinkhole = NetworkProber.IsIranPoisonedIp(ip, false);
                bool forcedSafe = d == "google.com" && ip == "216.239.38.120";
                if (sinkhole) poisoned++;
                if (forcedSafe) safeSearch = true;
                string tag = sinkhole ? "POISONED" : (forcedSafe ? "SAFE-SEARCH HIJACK" : "CLEAN");
                string shown = redact && !sinkhole && !forcedSafe ? RedactIp(ip) : ip;
                sb.AppendLine($"  {d,-13} -> {shown,-15} [{tag}, {ms}ms]");
            }
            catch (Exception ex)
            {
                sb.AppendLine($"  {d,-13} -> FAIL ({ShortErr(ex)})");
            }
        }

        sb.AppendLine("\n[Encrypted DoH (Bare-IP)]");
        var dohServers = new (string Label, string Url)[]
        {
            ("Quad9", "https://9.9.9.9/dns-query"),
            ("Google", "https://8.8.8.8/dns-query"),
            ("AdGuard", "https://94.140.14.14/dns-query"),
            ("Cloudflare", "https://1.1.1.1/dns-query")
        };
        var workingDoh = new List<string>();
        foreach (var (label, url) in dohServers)
        {
            if (ct.IsCancellationRequested) return CancelledResult("dns", "DNS & Encrypted DNS Lab", sw);
            int ms = await ProbeDohRfc8484Async(url, ct).ConfigureAwait(false);
            if (ms > 0)
            {
                workingDoh.Add($"{label} ({ms}ms)");
                sb.AppendLine($"  {label,-11} : OK ({ms} ms)");
            }
            else
            {
                sb.AppendLine($"  {label,-11} : BLOCKED / TIMEOUT");
            }
        }

        sb.AppendLine("\n[DNS-over-TLS (Port 853)]");
        var dotServers = new (string Label, string Ip, string Sni)[]
        {
            ("Cloudflare", "1.1.1.1", "cloudflare-dns.com"),
            ("Google", "8.8.8.8", "dns.google"),
            ("Quad9", "9.9.9.9", "dns.quad9.net")
        };
        int dotOk = 0;
        foreach (var (label, ip, sni) in dotServers)
        {
            if (ct.IsCancellationRequested) return CancelledResult("dns", "DNS & Encrypted DNS Lab", sw);
            int ms = await QuickTlsHandshakeMsAsync(ip, 853, sni, 2500, ct).ConfigureAwait(false);
            if (ms > 0)
            {
                dotOk++;
                sb.AppendLine($"  {label,-11} : OK ({ms} ms)");
            }
            else
            {
                sb.AppendLine($"  {label,-11} : BLOCKED");
            }
        }

        sb.AppendLine("\n[Recommendation]");
        if (workingDoh.Count > 0)
        {
            sb.Append($"  Best working DoH: {workingDoh[0]}");
            if (dotOk == 0) sb.Append(" (DoT 853 is blocked; use bare-IP DoH in browser/dnscrypt-proxy)");
            sb.AppendLine();
        }
        else if (dotOk > 0)
        {
            sb.AppendLine("  DoT (port 853) works; bare-IP DoH is blocked.");
        }
        else
        {
            sb.AppendLine("  All tested encrypted DNS blocked — VPN tunnel required.");
        }

        string status, headline;
        if (poisoned == 0 && !safeSearch && workingDoh.Count > 0)
        {
            status = "OK";
            headline = $"Clean DNS • {workingDoh.Count}/4 DoH & {dotOk}/3 DoT open";
        }
        else if (workingDoh.Count > 0)
        {
            status = "WARN";
            headline = $"{poisoned} poisoned{(safeSearch ? " + SafeSearch" : "")} • Use {workingDoh[0]}";
        }
        else
        {
            status = "FAIL";
            headline = $"DNS hijacked & encrypted DNS blocked ({poisoned} poisoned)";
        }

        return new ModuleResult("dns", "DNS & Encrypted DNS Lab", status, headline, sb.ToString().Trim(), Math.Max(1, sw.ElapsedMilliseconds));
    }

    // -------------------------------------------------------------------------
    // 3. DPI, SNI & MID-STREAM DOWNLOAD STALL (512 KB)
    // -------------------------------------------------------------------------

    public static async Task<ModuleResult> RunDpiAndStallCheckAsync(CancellationToken ct)
    {
        var sw = Stopwatch.StartNew();
        var sb = new StringBuilder();

        var targets = new (string Label, string Host, string Path)[]
        {
            ("Cloudflare", "cp.cloudflare.com", "/generate_204"),
            ("Google", "www.gstatic.com", "/generate_204"),
            ("GitHub", "github.com", "/"),
            ("Fastly/Debian", "deb.debian.org", "/debian/README"),
            ("Telegram API", "api.telegram.org", "/")
        };

        int okCount = 0, dpiResets = 0;
        sb.AppendLine("[TLS / SNI Stage Check]");
        foreach (var (label, host, path) in targets)
        {
            if (ct.IsCancellationRequested) return CancelledResult("dpi", "DPI & Mid-Stream Stall", sw);
            string stage = await ClassifyTlsStageAsync(host, 443, path, ct).ConfigureAwait(false);
            if (stage.StartsWith("OK", StringComparison.Ordinal)) okCount++;
            if (stage.Contains("DPI", StringComparison.Ordinal) || stage.Contains("RESET", StringComparison.Ordinal)) dpiResets++;
            sb.AppendLine($"  {label,-14} : {stage}");
        }

        sb.AppendLine("\n[Mid-Stream Download Stall (512 KB)]");
        var stallUrls = new (string Label, string Url)[]
        {
            ("Fastly/GitHub", "https://raw.githubusercontent.com/v7lthronyx1/filternet/main/README.md"),
            ("Fastly/Debian", "https://deb.debian.org/debian/ls-lR.gz"),
            ("Cloudflare", "https://speed.cloudflare.com/__down?bytes=524288")
        };

        int stallCount = 0, completed = 0;
        foreach (var (label, url) in stallUrls)
        {
            if (ct.IsCancellationRequested) return CancelledResult("dpi", "DPI & Mid-Stream Stall", sw);
            var (ok, stalled, summary) = await RunStallProbeAsync(url, StallTargetBytes, ct).ConfigureAwait(false);
            if (stalled) stallCount++;
            else if (ok) completed++;
            sb.AppendLine($"  {label,-14} : {summary}");
        }

        string status, headline;
        if (dpiResets == 0 && stallCount == 0 && okCount >= 4)
        {
            status = "OK";
            headline = $"No DPI resets or mid-stream stalls ({okCount}/5 TLS OK)";
        }
        else if (stallCount > 0)
        {
            status = "FAIL";
            headline = $"Mid-stream download stall detected ({stallCount} stalled, {dpiResets} DPI resets)";
        }
        else if (dpiResets > 0 || okCount <= 2)
        {
            status = "WARN";
            headline = $"SNI/TLS filtering detected ({okCount}/5 OK, {dpiResets} resets)";
        }
        else
        {
            status = "WARN";
            headline = $"Partial filtering ({okCount}/5 TLS OK, {completed}/3 downloads OK)";
        }

        return new ModuleResult("dpi", "DPI & Mid-Stream Stall", status, headline, sb.ToString().Trim(), Math.Max(1, sw.ElapsedMilliseconds));
    }

    // -------------------------------------------------------------------------
    // 4. VPN & PROTOCOL READINESS (UDP/QUIC 443, DoQ 853, Sequential Ports, Exit IP)
    // -------------------------------------------------------------------------

    public static async Task<ModuleResult> RunVpnReadinessAsync(bool redact, CancellationToken ct)
    {
        var sw = Stopwatch.StartNew();
        var sb = new StringBuilder();

        sb.AppendLine("[UDP / QUIC & DoQ]");
        int qCf = await ProbeQuicInitialAsync("1.1.1.1", 443, ct).ConfigureAwait(false);
        sb.AppendLine($"  QUIC 1.1.1.1:443 : {(qCf > 0 ? $"OPEN ({qCf} ms)" : "BLOCKED / DROPPED")}");
        if (ct.IsCancellationRequested) return CancelledResult("vpn", "VPN & Protocol Readiness", sw);

        int qGg = await ProbeQuicInitialAsync("8.8.8.8", 443, ct).ConfigureAwait(false);
        sb.AppendLine($"  QUIC 8.8.8.8:443 : {(qGg > 0 ? $"OPEN ({qGg} ms)" : "BLOCKED / DROPPED")}");
        if (ct.IsCancellationRequested) return CancelledResult("vpn", "VPN & Protocol Readiness", sw);

        int doq = await ProbeQuicInitialAsync("94.140.14.14", 853, ct).ConfigureAwait(false);
        sb.AppendLine($"  DoQ  AdGuard:853 : {(doq > 0 ? $"OPEN ({doq} ms)" : "BLOCKED / DROPPED")}");

        bool quicOpen = qCf > 0 || qGg > 0;

        sb.AppendLine("\n[Common VPN Ports (Sequential)]");
        int[] ports = [443, 8443, 2053, 80];
        int openPorts = 0;
        foreach (int p in ports)
        {
            if (ct.IsCancellationRequested) return CancelledResult("vpn", "VPN & Protocol Readiness", sw);
            int ms = await QuickTcpMsAsync("1.1.1.1", p, 2000, ct).ConfigureAwait(false);
            if (ms > 0) openPorts++;
            sb.AppendLine($"  TCP/{p,-4}         : {(ms > 0 ? $"OPEN ({ms} ms)" : "CLOSED / FILTERED")}");
        }

        if (ct.IsCancellationRequested) return CancelledResult("vpn", "VPN & Protocol Readiness", sw);
        sb.AppendLine("\n[Exit IP & Tunnel]");
        string ipInfo = await NetworkProber.CheckPublicIpAndVpnAsync(ct).ConfigureAwait(false);
        if (redact) ipInfo = RedactTextIps(ipInfo);
        foreach (string line in ipInfo.Split('\n'))
        {
            sb.AppendLine("  " + line.TrimEnd('\r'));
        }

        sb.AppendLine("\n[Protocol Advice]");
        if (quicOpen)
            sb.AppendLine("  UDP/QUIC is open — WireGuard, Hysteria2, TUIC & VLESS Reality all viable.");
        else if (openPorts >= 2)
            sb.AppendLine("  UDP/443 (QUIC) is blocked — Hysteria2/TUIC on 443 may fail; try WireGuard LWO / UDP-over-TCP (e.g. Mullvad) or TCP VLESS Reality + Fragment.");
        else
            sb.AppendLine("  Heavy port & UDP restriction — use CDN/WebSocket or TLS Fragment on TCP/443.");

        string status = quicOpen ? "OK" : (openPorts >= 1 ? "WARN" : "FAIL");
        string headline = quicOpen
            ? $"UDP/QUIC Open • {openPorts}/4 TCP ports open"
            : $"UDP/QUIC Blocked • Use TCP VPN ({openPorts}/4 TCP ports open)";

        return new ModuleResult("vpn", "VPN & Protocol Readiness", status, headline, sb.ToString().Trim(), Math.Max(1, sw.ElapsedMilliseconds));
    }

    // -------------------------------------------------------------------------
    // 5. SMART SPEEDTEST (Domestic vs Intl + 1-Stream vs 4-Stream Throttling)
    // -------------------------------------------------------------------------

    public static async Task<ModuleResult> RunSmartSpeedTestAsync(CancellationToken ct)
    {
        var sw = Stopwatch.StartNew();
        var sb = new StringBuilder();

        double singleMbps = await MeasureDownloadMbpsAsync("https://speed.cloudflare.com/__down?bytes=3145728", 3 * 1024 * 1024, 8000, ct).ConfigureAwait(false);
        if (ct.IsCancellationRequested) return CancelledResult("speed", "Smart Speedtest (1 vs 4 Stream)", sw);

        double multiMbps = await MeasureMultiStreamMbpsAsync("https://speed.cloudflare.com/__down?bytes=2097152", 4, 2 * 1024 * 1024, 9000, ct).ConfigureAwait(false);
        if (ct.IsCancellationRequested) return CancelledResult("speed", "Smart Speedtest (1 vs 4 Stream)", sw);

        int irRtt = await QuickTlsHeadMsAsync("www.aparat.com", 443, 3000, ct).ConfigureAwait(false);
        int intlRtt = await QuickTlsHeadMsAsync("cp.cloudflare.com", 443, 3500, ct).ConfigureAwait(false);

        sb.AppendLine($"Intl 1-Stream DL : {(singleMbps > 0 ? string.Format(CultureInfo.InvariantCulture, "{0:F2} Mbps ({1:F2} MB/s)", singleMbps, singleMbps / 8.0) : "FAIL")}");
        sb.AppendLine($"Intl 4-Stream DL : {(multiMbps > 0 ? string.Format(CultureInfo.InvariantCulture, "{0:F2} Mbps ({1:F2} MB/s)", multiMbps, multiMbps / 8.0) : "FAIL")}");
        sb.AppendLine($"Domestic IR RTT  : {(irRtt > 0 ? $"{irRtt} ms (aparat.com)" : "N/A")}");
        sb.AppendLine($"International RTT: {(intlRtt > 0 ? $"{intlRtt} ms (cloudflare)" : "FAIL")}");

        string status, headline;
        if (singleMbps <= 0 && multiMbps <= 0)
        {
            status = "FAIL";
            headline = "International download failed (blocked or offline)";
        }
        else if (multiMbps > 1.5 && singleMbps > 0)
        {
            double ratio = (singleMbps / multiMbps) * 100.0;
            sb.AppendLine(string.Format(CultureInfo.InvariantCulture, "Single/Multi Ratio: {0:F0}%", ratio));
            if (ratio < 70.0)
            {
                status = "WARN";
                headline = string.Format(CultureInfo.InvariantCulture, "Single-stream throttling ({0:F1} vs {1:F1} Mbps, {2:F0}%)", singleMbps, multiMbps, ratio);
                sb.AppendLine("\nNote: Single connection is capped below 70% of multi-stream capacity (common ISP per-flow throttling).");
            }
            else
            {
                status = "OK";
                headline = string.Format(CultureInfo.InvariantCulture, "Clean throughput ({0:F1} Mbps 1-stream • {1:F1} Mbps 4-stream)", singleMbps, multiMbps);
            }
        }
        else
        {
            status = singleMbps >= 2.0 ? "OK" : "WARN";
            headline = string.Format(CultureInfo.InvariantCulture, "Intl DL: {0:F2} Mbps (1-stream)", Math.Max(singleMbps, multiMbps));
        }

        return new ModuleResult("speed", "Smart Speedtest (1 vs 4 Stream)", status, headline, sb.ToString().Trim(), Math.Max(1, sw.ElapsedMilliseconds));
    }

    // -------------------------------------------------------------------------
    // OFFLINE HTML REPORT EXPORTER
    // -------------------------------------------------------------------------

    public static string BuildHtmlReport(FullReport report)
    {
        var when = DateTimeOffset.FromUnixTimeMilliseconds(report.TimestampMs)
            .ToLocalTime().ToString("yyyy-MM-dd HH:mm:ss zzz", CultureInfo.InvariantCulture);

        int ok = report.Modules.Count(m => m.Status == "OK");
        int warn = report.Modules.Count(m => m.Status == "WARN");
        int fail = report.Modules.Count(m => m.Status == "FAIL");

        var h = new StringBuilder(4096);
        h.Append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">");
        h.Append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">");
        h.Append("<title>NetPulse Diagnostic Report</title><style>");
        h.Append("body{margin:0;background:#0b0f17;color:#f8fafc;font-family:-apple-system,Segoe UI,Roboto,sans-serif;padding:20px;line-height:1.5}");
        h.Append(".wrap{max-width:860px;margin:0 auto}.hdr{background:#131b2e;border:1px solid #243249;border-radius:14px;padding:18px 20px;margin-bottom:16px}");
        h.Append("h1{margin:0 0 6px;font-size:22px;color:#38bdf8}.meta{color:#94a3b8;font-size:13px}");
        h.Append(".pills{display:flex;gap:8px;margin-top:12px;flex-wrap:wrap}.pill{padding:4px 10px;border-radius:999px;font-size:12px;font-weight:700}");
        h.Append(".p-ok{background:#14532d;color:#4ade80}.p-warn{background:#713f12;color:#facc15}.p-fail{background:#7f1d1d;color:#f87171}.p-info{background:#1e293b;color:#38bdf8}");
        h.Append(".card{background:#131b2e;border:1px solid #243249;border-radius:12px;padding:16px 18px;margin-bottom:12px}");
        h.Append(".card-top{display:flex;justify-content:space-between;align-items:center;gap:10px;margin-bottom:6px}");
        h.Append(".title{font-weight:700;font-size:15px}.hl{color:#cbd5e1;font-size:13.5px;margin-bottom:10px}");
        h.Append("pre{margin:0;background:#0f172a;border:1px solid #1e293b;border-radius:8px;padding:12px;overflow-x:auto;font-family:Consolas,ui-monospace,monospace;font-size:12px;color:#e2e8f0;white-space:pre-wrap}");
        h.Append(".foot{text-align:center;color:#64748b;font-size:12px;margin-top:18px}@media print{body{background:#fff;color:#0f172a}.hdr,.card,pre{background:#fff;border-color:#cbd5e1;color:#0f172a}}");
        h.Append("</style></head><body><div class=\"wrap\"><div class=\"hdr\">");
        h.Append("<h1>NetPulse Network Diagnostic Report</h1>");
        h.Append($"<div class=\"meta\">Time: {EscHtml(when)} &bull; Network: {EscHtml(report.Transport)} &bull; Privacy Redaction: {(report.Redacted ? "ON" : "OFF")}</div>");
        h.Append($"<div class=\"pills\"><span class=\"pill p-ok\">OK: {ok}</span><span class=\"pill p-warn\">WARN: {warn}</span><span class=\"pill p-fail\">FAIL: {fail}</span></div></div>");

        foreach (var m in report.Modules)
        {
            string cls = m.Status switch { "OK" => "p-ok", "WARN" => "p-warn", "FAIL" => "p-fail", _ => "p-info" };
            h.Append("<div class=\"card\"><div class=\"card-top\">");
            h.Append($"<div class=\"title\">{EscHtml(m.Title)}</div>");
            h.Append($"<span class=\"pill {cls}\">{EscHtml(m.Status)} ({m.ElapsedMs} ms)</span>");
            h.Append($"</div><div class=\"hl\">{EscHtml(m.Headline)}</div>");
            h.Append($"<pre>{EscHtml(m.Details)}</pre></div>");
        }

        h.Append("<div class=\"foot\">Generated offline by NetPulse • Print / Save as PDF supported</div>");
        h.Append("</div></body></html>");
        return h.ToString();
    }

    public static string ExportHtmlToDownloads(FullReport report)
    {
        string downloads = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
            "Downloads");
        Directory.CreateDirectory(downloads);
        string stamp = DateTimeOffset.FromUnixTimeMilliseconds(report.TimestampMs)
            .ToLocalTime().ToString("yyyyMMdd-HHmmss", CultureInfo.InvariantCulture);
        string filename = $"NetPulse-diag-{stamp}.html";
        string fullPath = Path.Combine(downloads, filename);
        File.WriteAllText(fullPath, BuildHtmlReport(report), Encoding.UTF8);
        return fullPath;
    }

    // -------------------------------------------------------------------------
    // LOW-LEVEL HELPERS
    // -------------------------------------------------------------------------

    private static string? FindDefaultGatewayIp()
    {
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up) continue;
                if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
                foreach (var gw in ni.GetIPProperties().GatewayAddresses)
                {
                    if (gw.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.Any.Equals(gw.Address))
                        return gw.Address.ToString();
                }
            }
        }
        catch { }
        return null;
    }

    private static async Task<int> QuickTcpMsAsync(string hostOrIp, int port, int timeoutMs, CancellationToken ct)
    {
        using var tcp = new TcpClient();
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(timeoutMs);
        try
        {
            var sw = Stopwatch.StartNew();
            await tcp.ConnectAsync(hostOrIp, port, cts.Token).ConfigureAwait(false);
            return (int)Math.Max(1, sw.ElapsedMilliseconds);
        }
        catch { return -1; }
    }

    private static async Task<int> QuickTlsHandshakeMsAsync(string ip, int port, string sni, int timeoutMs, CancellationToken ct)
    {
        using var tcp = new TcpClient();
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(timeoutMs);
        try
        {
            var sw = Stopwatch.StartNew();
            await tcp.ConnectAsync(ip, port, cts.Token).ConfigureAwait(false);
            using var ssl = new SslStream(tcp.GetStream(), false);
            await ssl.AuthenticateAsClientAsync(new SslClientAuthenticationOptions { TargetHost = sni }, cts.Token).ConfigureAwait(false);
            return (int)Math.Max(1, sw.ElapsedMilliseconds);
        }
        catch { return -1; }
    }

    private static async Task<int> QuickTlsHeadMsAsync(string host, int port, int timeoutMs, CancellationToken ct)
    {
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(timeoutMs);
        try
        {
            var addrs = await Dns.GetHostAddressesAsync(host, cts.Token).ConfigureAwait(false);
            var addr = addrs.FirstOrDefault(a => a.AddressFamily == AddressFamily.InterNetwork) ?? addrs.FirstOrDefault();
            if (addr == null || NetworkProber.IsIranPoisonedIp(addr.ToString(), false)) return -1;

            using var tcp = new TcpClient();
            var sw = Stopwatch.StartNew();
            await tcp.ConnectAsync(addr, port, cts.Token).ConfigureAwait(false);
            using var ssl = new SslStream(tcp.GetStream(), false);
            await ssl.AuthenticateAsClientAsync(new SslClientAuthenticationOptions { TargetHost = host }, cts.Token).ConfigureAwait(false);

            byte[] req = Encoding.ASCII.GetBytes($"HEAD / HTTP/1.1\r\nHost: {host}\r\nUser-Agent: {UserAgent}\r\nConnection: close\r\n\r\n");
            await ssl.WriteAsync(req, cts.Token).ConfigureAwait(false);
            await ssl.FlushAsync(cts.Token).ConfigureAwait(false);
            byte[] buf = new byte[12];
            int n = await ssl.ReadAsync(buf, cts.Token).ConfigureAwait(false);
            if (n > 0 && Encoding.ASCII.GetString(buf, 0, n).StartsWith("HTTP/", StringComparison.Ordinal))
                return (int)Math.Max(1, sw.ElapsedMilliseconds);
            return -1;
        }
        catch { return -1; }
    }

    private static async Task<string> ClassifyTlsStageAsync(string host, int port, string path, CancellationToken ct)
    {
        IPAddress? addr;
        try
        {
            using var dnsCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            dnsCts.CancelAfter(3000);
            var addrs = await Dns.GetHostAddressesAsync(host, dnsCts.Token).ConfigureAwait(false);
            addr = addrs.FirstOrDefault(a => a.AddressFamily == AddressFamily.InterNetwork) ?? addrs.FirstOrDefault();
            if (addr == null) return "DNS_FAIL (no address)";
            if (NetworkProber.IsIranPoisonedIp(addr.ToString(), false)) return $"DNS_POISONED ({addr})";
        }
        catch (Exception ex) { return $"DNS_FAIL ({ShortErr(ex)})"; }

        bool tcpOk = false, tlsOk = false;
        using var tcp = new TcpClient();
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(4500);
        try
        {
            var sw = Stopwatch.StartNew();
            await tcp.ConnectAsync(addr, port, cts.Token).ConfigureAwait(false);
            tcpOk = true;

            using var ssl = new SslStream(tcp.GetStream(), false);
            await ssl.AuthenticateAsClientAsync(new SslClientAuthenticationOptions { TargetHost = host }, cts.Token).ConfigureAwait(false);
            tlsOk = true;

            byte[] req = Encoding.ASCII.GetBytes($"HEAD {path} HTTP/1.1\r\nHost: {host}\r\nUser-Agent: {UserAgent}\r\nConnection: close\r\n\r\n");
            await ssl.WriteAsync(req, cts.Token).ConfigureAwait(false);
            await ssl.FlushAsync(cts.Token).ConfigureAwait(false);

            byte[] buf = new byte[16];
            int n = await ssl.ReadAsync(buf, cts.Token).ConfigureAwait(false);
            if (n > 0 && Encoding.ASCII.GetString(buf, 0, n).StartsWith("HTTP/", StringComparison.Ordinal))
                return $"OK ({Math.Max(1, sw.ElapsedMilliseconds)} ms)";
            return "HTTP_DPI_RESET (empty reply)";
        }
        catch (Exception ex)
        {
            string m = ShortErr(ex).ToLowerInvariant();
            if (!tcpOk) return $"TCP_BLOCKED ({ShortErr(ex)})";
            if (!tlsOk)
            {
                if (m.Contains("reset") || m.Contains("eof") || m.Contains("closed") || m.Contains("forcibly"))
                    return "TLS_DPI_RESET (SNI cut)";
                return $"TLS_FAIL ({ShortErr(ex)})";
            }
            return $"HTTP_DPI_RESET ({ShortErr(ex)})";
        }
    }

    private static async Task<int> ProbeDohRfc8484Async(string url, CancellationToken ct)
    {
        byte[] wire =
        [
            0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            7, (byte)'e', (byte)'x', (byte)'a', (byte)'m', (byte)'p', (byte)'l', (byte)'e',
            3, (byte)'c', (byte)'o', (byte)'m', 0,
            0x00, 0x01, 0x00, 0x01
        ];
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(3500);
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Post, url)
            {
                Content = new ByteArrayContent(wire)
            };
            req.Content.Headers.ContentType = new System.Net.Http.Headers.MediaTypeHeaderValue("application/dns-message");
            req.Headers.Accept.ParseAdd("application/dns-message");
            req.Headers.UserAgent.ParseAdd(UserAgent);

            var sw = Stopwatch.StartNew();
            using var resp = await DiagHttp.SendAsync(req, cts.Token).ConfigureAwait(false);
            if (resp.StatusCode == HttpStatusCode.OK)
            {
                byte[] body = await resp.Content.ReadAsByteArrayAsync(cts.Token).ConfigureAwait(false);
                if (body.Length >= 12) return (int)Math.Max(1, sw.ElapsedMilliseconds);
            }
            return -1;
        }
        catch { return -1; }
    }

    public static async Task<bool> IsQuicOpenAsync(CancellationToken ct)
    {
        if (await ProbeQuicInitialAsync("1.1.1.1", 443, ct).ConfigureAwait(false) > 0) return true;
        return await ProbeQuicInitialAsync("8.8.8.8", 443, ct).ConfigureAwait(false) > 0;
    }

    private static async Task<int> ProbeQuicInitialAsync(string ip, int port, CancellationToken ct)
    {
        using var udp = new UdpClient();
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(2200);
        try
        {
            byte[] pkt = new byte[1200];
            pkt[0] = 0xC3;
            pkt[1] = 0x0a; pkt[2] = 0x0a; pkt[3] = 0x0a; pkt[4] = 0x0a;
            pkt[5] = 8;
            RandomNumberGenerator.Fill(pkt.AsSpan(6, 8));
            pkt[14] = 8;
            RandomNumberGenerator.Fill(pkt.AsSpan(15, 8));

            var sw = Stopwatch.StartNew();
            await udp.SendAsync(pkt, ip, port, cts.Token).ConfigureAwait(false);
            var rx = await udp.ReceiveAsync(cts.Token).ConfigureAwait(false);
            if (rx.Buffer.Length >= 7 && (rx.Buffer[0] & 0x80) != 0)
                return (int)Math.Max(1, sw.ElapsedMilliseconds);
            return -1;
        }
        catch { return -1; }
    }

    private static async Task<(bool Ok, bool Stalled, string Summary)> RunStallProbeAsync(string url, int targetBytes, CancellationToken ct)
    {
        long received = 0;
        var sw = Stopwatch.StartNew();
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(8000);
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, url);
            req.Headers.UserAgent.ParseAdd(UserAgent);
            req.Headers.Range = new System.Net.Http.Headers.RangeHeaderValue(0, targetBytes - 1);

            using var resp = await DiagHttp.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, cts.Token).ConfigureAwait(false);
            if (resp.StatusCode is not (HttpStatusCode.OK or HttpStatusCode.PartialContent))
                return (false, false, $"HTTP {(int)resp.StatusCode}");

            long expected = resp.Content.Headers.ContentLength ?? targetBytes;
            if (expected <= 0 || expected > targetBytes) expected = targetBytes;

            using var stream = await resp.Content.ReadAsStreamAsync(cts.Token).ConfigureAwait(false);
            byte[] buf = new byte[16384];
            while (received < targetBytes)
            {
                using var readCts = CancellationTokenSource.CreateLinkedTokenSource(cts.Token);
                readCts.CancelAfter(3500);
                int n = await stream.ReadAsync(buf, readCts.Token).ConfigureAwait(false);
                if (n <= 0) break;
                received += n;
            }

            if (received >= expected || received >= targetBytes)
                return (true, false, $"OK ({received / 1024} KB in {Math.Max(1, sw.ElapsedMilliseconds)} ms)");
            if (received > 0)
            {
                string stage = received < 10_240 ? "early_5kb" : (received < 65_536 ? "mid_41kb" : "mid_256kb");
                return (false, true, $"STALLED at {received / 1024} KB ({stage})");
            }
            return (false, false, "EMPTY (0 bytes)");
        }
        catch (Exception ex)
        {
            if (received > 0)
            {
                string stage = received < 10_240 ? "early_5kb" : (received < 65_536 ? "mid_41kb" : "mid_256kb");
                return (false, true, $"STALLED at {received / 1024} KB ({stage}: {ShortErr(ex)})");
            }
            return (false, false, $"FAIL ({ShortErr(ex)})");
        }
    }

    private static async Task<double> MeasureDownloadMbpsAsync(string url, int maxBytes, int maxMs, CancellationToken ct)
    {
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(maxMs);
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, url);
            req.Headers.UserAgent.ParseAdd(UserAgent);
            using var resp = await DiagHttp.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, cts.Token).ConfigureAwait(false);
            if (!resp.IsSuccessStatusCode) return -1;

            using var stream = await resp.Content.ReadAsStreamAsync(cts.Token).ConfigureAwait(false);
            byte[] buf = new byte[32768];
            long total = 0;
            Stopwatch? dataSw = null;
            try
            {
                while (total < maxBytes)
                {
                    int n = await stream.ReadAsync(buf, cts.Token).ConfigureAwait(false);
                    if (n <= 0) break;
                    dataSw ??= Stopwatch.StartNew();
                    total += n;
                }
            }
            catch (OperationCanceledException) when (!ct.IsCancellationRequested) { }

            if (total <= 0) return -1;
            double sec = Math.Max(0.05, (dataSw?.Elapsed.TotalSeconds ?? 0.05));
            return (total * 8.0) / (sec * 1_000_000.0);
        }
        catch { return -1; }
    }

    private static async Task<double> MeasureMultiStreamMbpsAsync(string url, int streams, int bytesPerStream, int maxMs, CancellationToken ct)
    {
        var sw = Stopwatch.StartNew();
        var tasks = new Task<long>[streams];
        for (int i = 0; i < streams; i++)
            tasks[i] = DownloadBytesAsync(url, bytesPerStream, maxMs, ct);

        long[] results = await Task.WhenAll(tasks).ConfigureAwait(false);
        long total = results.Sum();
        if (total <= 0) return -1;
        double sec = Math.Max(0.05, sw.Elapsed.TotalSeconds);
        return (total * 8.0) / (sec * 1_000_000.0);
    }

    private static async Task<long> DownloadBytesAsync(string url, int maxBytes, int maxMs, CancellationToken ct)
    {
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(maxMs);
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, url);
            req.Headers.UserAgent.ParseAdd(UserAgent);
            using var resp = await DiagHttp.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, cts.Token).ConfigureAwait(false);
            if (!resp.IsSuccessStatusCode) return 0;

            using var stream = await resp.Content.ReadAsStreamAsync(cts.Token).ConfigureAwait(false);
            byte[] buf = new byte[32768];
            long total = 0;
            try
            {
                while (total < maxBytes)
                {
                    int n = await stream.ReadAsync(buf, cts.Token).ConfigureAwait(false);
                    if (n <= 0) break;
                    total += n;
                }
            }
            catch (OperationCanceledException) when (!ct.IsCancellationRequested) { }
            return total;
        }
        catch { return 0; }
    }

    public static string RedactIp(string ip)
    {
        if (string.IsNullOrEmpty(ip)) return "";
        string[] parts = ip.Split('.');
        if (parts.Length == 4 && ip != "127.0.0.1" && ip != "0.0.0.0")
            return $"{parts[0]}.{parts[1]}.x.x";
        return ip;
    }

    public static string RedactTextIps(string text)
    {
        if (string.IsNullOrEmpty(text)) return "";
        return Ipv4Regex.Replace(text, m =>
        {
            string full = m.Value;
            if (full is "127.0.0.1" or "0.0.0.0" || full.StartsWith("10.10.34.", StringComparison.Ordinal))
                return full;
            return $"{m.Groups[1].Value}.x.x";
        });
    }

    private static string EscHtml(string s) =>
        (s ?? "").Replace("&", "&amp;").Replace("<", "&lt;").Replace(">", "&gt;").Replace("\"", "&quot;");

    private static ModuleResult CancelledResult(string key, string title, Stopwatch sw) =>
        new(key, title, "INFO", "Cancelled by user", "Test was stopped before completion.", Math.Max(1, sw.ElapsedMilliseconds));

    private static string ShortErr(Exception ex)
    {
        string msg = (ex.InnerException?.Message ?? ex.Message ?? ex.GetType().Name).Trim();
        return msg.Length > 42 ? msg[..42] + "…" : msg;
    }
}
