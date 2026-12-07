using System.Diagnostics;
using System.Globalization;
using System.Net;
using System.Net.Http;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace NetPulse;

public sealed class NetworkProber
{
    private const int TcpTimeoutMs = 2500;
    private const int RealTimeoutMs = 4000;
    private const int BurstTcpTimeoutMs = 1500;
    private const int BurstRealTimeoutMs = 2200;
    private const int WindowSize = 20;
    private const long DnsCacheTtlMs = 120_000L;

    public sealed record ParsedTarget(string RawInput, string Host, int Port, string Path, bool UseTls, bool IsIpLiteral)
    {
        public string Display => $"{Host}:{Port}";
    }

    public sealed record TargetCheckResult(string Label, string TargetDisplay, bool Ok, int TcpMs, int RealMs, string Error);

    private sealed record Sample(bool OverallSuccess, int TcpMs, int RealMs);

    private readonly object _lock = new();
    private readonly LinkedList<Sample> _window = new();
    private readonly LinkedList<int> _recentJitters = new();
    private readonly LinkedList<int> _recentScores = new();
    private string _lastTargetKey = "";
    private long _generation = 0;

    private string? _cachedDnsHost;
    private IPAddress? _cachedDnsAddr;
    private long _cachedDnsAtMs;

    private static readonly HttpClient SharedHttp = new(new SocketsHttpHandler
    {
        PooledConnectionLifetime = TimeSpan.FromSeconds(30),
        ConnectTimeout = TimeSpan.FromSeconds(6)
    })
    {
        Timeout = TimeSpan.FromSeconds(30)
    };

    public long ResetWindow()
    {
        lock (_lock)
        {
            _window.Clear();
            _recentJitters.Clear();
            _recentScores.Clear();
            ClearDnsCacheLocked();
            _generation++;
            return _generation;
        }
    }

    public long GetGeneration()
    {
        lock (_lock) return _generation;
    }

    public void ClearDnsCache()
    {
        lock (_lock) ClearDnsCacheLocked();
    }

    private void ClearDnsCacheLocked()
    {
        _cachedDnsHost = null;
        _cachedDnsAddr = null;
        _cachedDnsAtMs = 0;
    }

    public static ParsedTarget ParseTarget(string? input)
    {
        string s = (input ?? "").Trim();
        if (string.IsNullOrEmpty(s)) s = "cp.cloudflare.com:443";

        bool explicitHttp = false;
        bool explicitHttps = false;
        if (s.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
        {
            explicitHttps = true;
            s = s[8..];
        }
        else if (s.StartsWith("http://", StringComparison.OrdinalIgnoreCase))
        {
            explicitHttp = true;
            s = s[7..];
        }

        string path = "";
        int slashIdx = s.IndexOf('/');
        if (slashIdx >= 0)
        {
            path = s[slashIdx..];
            s = s[..slashIdx];
        }

        string host = s;
        int port = explicitHttp ? 80 : 443;

        if (s.StartsWith('['))
        {
            int close = s.IndexOf(']');
            if (close > 0)
            {
                host = s[1..close];
                if (close + 2 <= s.Length && s[close + 1] == ':')
                    port = ParsePort(s[(close + 2)..], port);
            }
        }
        else
        {
            int colon = s.LastIndexOf(':');
            if (colon > 0 && s.IndexOf(':') == colon)
            {
                host = s[..colon];
                port = ParsePort(s[(colon + 1)..], port);
            }
        }

        host = host.Trim();
        if (string.IsNullOrEmpty(host)) host = "cp.cloudflare.com";

        bool isIp = IPAddress.TryParse(host, out _);
        bool useTls = explicitHttps || (!explicitHttp && port != 80);

        if (string.IsNullOrEmpty(path))
        {
            string lower = host.ToLowerInvariant();
            if (lower is "cp.cloudflare.com" or "www.gstatic.com" or "connectivitycheck.gstatic.com" or "clients3.google.com")
                path = "/generate_204";
            else if (lower is "1.1.1.1" or "1.0.0.1")
                path = "/cdn-cgi/trace";
            else
                path = "/";
        }

        return new ParsedTarget(input ?? "", host, port, path, useTls, isIp);
    }

    private static int ParsePort(string p, int fallback) =>
        int.TryParse(p.Trim(), out int v) && v is >= 1 and <= 65535 ? v : fallback;

    public static bool IsIranPoisonedIp(string ip, bool isIpLiteral)
    {
        if (isIpLiteral || string.IsNullOrEmpty(ip)) return false;
        return ip.StartsWith("10.10.34.", StringComparison.Ordinal)
               || ip is "0.0.0.0" or "127.0.0.1" or "::1";
    }

    public static (bool Online, string Transport, string Signature) DetectNetworkState()
    {
        try
        {
            if (!NetworkInterface.GetIsNetworkAvailable())
                return (false, "No Network", "offline");

            bool wifi = false, eth = false, vpn = false;
            var sigParts = new List<string>();

            foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up) continue;
                if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel)
                {
                    if (ni.NetworkInterfaceType == NetworkInterfaceType.Tunnel && IsLikelyVpn(ni))
                    {
                        vpn = true;
                        sigParts.Add("vpn:" + ni.Id);
                    }
                    continue;
                }

                var ipProps = ni.GetIPProperties();
                bool hasGw = ipProps.GatewayAddresses.Any(g => g.Address != null && !IPAddress.IsLoopback(g.Address));
                bool likelyVpn = IsLikelyVpn(ni);

                if (likelyVpn)
                {
                    vpn = true;
                    sigParts.Add("vpn:" + ni.Id);
                }
                else if (hasGw)
                {
                    if (ni.NetworkInterfaceType == NetworkInterfaceType.Wireless80211)
                    {
                        wifi = true;
                        sigParts.Add("wifi:" + ni.Id);
                    }
                    else if (ni.NetworkInterfaceType is NetworkInterfaceType.Ethernet or NetworkInterfaceType.GigabitEthernet or NetworkInterfaceType.FastEthernetT)
                    {
                        eth = true;
                        sigParts.Add("eth:" + ni.Id);
                    }
                    else
                    {
                        sigParts.Add("net:" + ni.Id);
                    }
                }
            }

            if (!wifi && !eth && !vpn && sigParts.Count == 0)
                return (false, "No Network", "offline");

            string baseNet = wifi ? "Wi-Fi" : (eth ? "Ethernet" : "Net");
            string transport = vpn ? $"VPN + {baseNet}" : baseNet;
            sigParts.Sort(StringComparer.Ordinal);
            return (true, transport, string.Join("|", sigParts));
        }
        catch
        {
            return (true, "Net", "unknown");
        }
    }

    private static bool IsLikelyVpn(NetworkInterface ni)
    {
        string text = (ni.Name + " " + ni.Description).ToLowerInvariant();
        return text.Contains("mullvad")
               || text.Contains("wireguard")
               || text.Contains("wintun")
               || text.Contains("openvpn")
               || text.Contains("tap-windows")
               || text.Contains("tailscale")
               || text.Contains("warp")
               || text.Contains("vpn")
               || text.Contains("sing-box")
               || text.Contains("xray")
               || text.Contains("v2ray")
               || text.Contains("nekoray")
               || text.Contains("clash");
    }

    public async Task<ProbeResult?> ProbeAsync(
        string targetInput,
        string mode,
        long rxBps,
        long txBps,
        bool fastBurst,
        long expectedGen,
        string transportLabel,
        CancellationToken ct = default)
    {
        ParsedTarget target = ParseTarget(targetInput);
        string key = target.Display + "|" + mode;
        IPAddress? cachedAddr = null;

        lock (_lock)
        {
            if (expectedGen != _generation) return null;
            if (key != _lastTargetKey)
            {
                _window.Clear();
                _recentJitters.Clear();
                _recentScores.Clear();
                ClearDnsCacheLocked();
                _lastTargetKey = key;
            }
            if (!target.IsIpLiteral
                && string.Equals(target.Host, _cachedDnsHost, StringComparison.OrdinalIgnoreCase)
                && _cachedDnsAddr != null
                && (Environment.TickCount64 - _cachedDnsAtMs) < DnsCacheTtlMs)
            {
                cachedAddr = _cachedDnsAddr;
            }
        }

        int tcpTimeout = fastBurst ? BurstTcpTimeoutMs : TcpTimeoutMs;
        int realTimeout = fastBurst ? BurstRealTimeoutMs : RealTimeoutMs;
        bool doReal = mode == AppPrefs.MODE_FULL_HTTPS;

        // 1. DNS Resolution (with 2-min cache)
        int dnsMs = -1;
        string resolvedIp = "";
        IPAddress? addr = cachedAddr;
        string errorDetail = "";

        if (addr != null)
        {
            resolvedIp = addr.ToString();
            dnsMs = 0;
        }
        else if (target.IsIpLiteral && IPAddress.TryParse(target.Host, out var literalIp))
        {
            addr = literalIp;
            resolvedIp = literalIp.ToString();
            dnsMs = 0;
        }
        else
        {
            try
            {
                var swDns = Stopwatch.StartNew();
                IPAddress[] addrs = await Dns.GetHostAddressesAsync(target.Host, ct).WaitAsync(TimeSpan.FromMilliseconds(tcpTimeout), ct);
                swDns.Stop();
                addr = addrs.FirstOrDefault(a => a.AddressFamily == AddressFamily.InterNetwork) ?? addrs.FirstOrDefault();
                if (addr != null)
                {
                    resolvedIp = addr.ToString();
                    dnsMs = (int)Math.Max(1, swDns.ElapsedMilliseconds);
                    if (!IsIranPoisonedIp(resolvedIp, false))
                    {
                        lock (_lock)
                        {
                            if (expectedGen == _generation)
                            {
                                _cachedDnsHost = target.Host;
                                _cachedDnsAddr = addr;
                                _cachedDnsAtMs = Environment.TickCount64;
                            }
                        }
                    }
                }
            }
            catch (Exception e)
            {
                errorDetail = "DNS failed: " + ShortMsg(e);
            }
        }

        bool dnsPoisoned = IsIranPoisonedIp(resolvedIp, target.IsIpLiteral);

        // 2 & 3. Single-Socket TCPing + Real Delay
        bool tcpOk = false;
        int tcpMs = -1;
        bool realOk = false;
        int realMs = -1;
        int httpStatus = 0;

        if (addr != null && !dnsPoisoned)
        {
            using var sock = new Socket(addr.AddressFamily, SocketType.Stream, ProtocolType.Tcp) { NoDelay = true };
            try
            {
                var sw = Stopwatch.StartNew();
                using (var tcpCts = CancellationTokenSource.CreateLinkedTokenSource(ct))
                {
                    tcpCts.CancelAfter(tcpTimeout);
                    await sock.ConnectAsync(new IPEndPoint(addr, target.Port), tcpCts.Token);
                }
                tcpMs = (int)Math.Max(1, sw.ElapsedMilliseconds);
                tcpOk = true;

                if (doReal)
                {
                    using var realCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                    realCts.CancelAfter(realTimeout);

                    using var netStream = new NetworkStream(sock, ownsSocket: false);
                    Stream activeStream = netStream;
                    SslStream? ssl = null;
                    try
                    {
                        if (target.UseTls)
                        {
                            ssl = new SslStream(netStream, leaveInnerStreamOpen: true);
                            var sslOpts = new SslClientAuthenticationOptions
                            {
                                TargetHost = target.Host
                            };
                            await ssl.AuthenticateAsClientAsync(sslOpts, realCts.Token);
                            activeStream = ssl;
                        }

                        string req = $"HEAD {target.Path} HTTP/1.1\r\nHost: {target.Host}\r\nUser-Agent: NetPulse/2.4\r\nConnection: close\r\n\r\n";
                        byte[] reqBytes = Encoding.ASCII.GetBytes(req);
                        await activeStream.WriteAsync(reqBytes, realCts.Token);
                        await activeStream.FlushAsync(realCts.Token);

                        using var reader = new StreamReader(activeStream, Encoding.ASCII, leaveOpen: true);
                        string? statusLine = await reader.ReadLineAsync(realCts.Token);
                        sw.Stop();

                        if (!string.IsNullOrEmpty(statusLine) && statusLine.StartsWith("HTTP/", StringComparison.Ordinal))
                        {
                            realMs = (int)Math.Max(1, sw.ElapsedMilliseconds);
                            httpStatus = ParseHttpStatus(statusLine);
                            realOk = httpStatus is >= 100 and < 600;
                        }
                        else
                        {
                            errorDetail = "Empty HTTP response (possible DPI reset)";
                        }
                    }
                    finally
                    {
                        if (ssl != null) await ssl.DisposeAsync();
                    }
                }
            }
            catch (Exception e)
            {
                errorDetail = (tcpOk ? "RealDelay: " : "TCPing: ") + ShortMsg(e);
            }
        }
        else if (dnsPoisoned)
        {
            errorDetail = $"DNS poisoned ({resolvedIp})";
        }

        bool overallSuccess = doReal ? (tcpOk && realOk && !dnsPoisoned) : (tcpOk && !dnsPoisoned);
        if (!overallSuccess) ClearDnsCache();

        int jitterMs, tcpJitterMs, lossPercent, avgTcpMs, minTcpMs, maxTcpMs, avgRealMs;
        int avg2TcpMs, avg2RealMs, avg2JitterMs, avg3TcpMs, avg3RealMs, avg3JitterMs;
        int score, avg2Score, avg3Score;
        string grade;

        lock (_lock)
        {
            if (expectedGen != _generation) return null;

            _window.AddLast(new Sample(overallSuccess, tcpOk ? tcpMs : -1, realOk ? realMs : -1));
            while (_window.Count > WindowSize) _window.RemoveFirst();

            int total = _window.Count;
            int fails = 0;
            long tcpSum = 0; int tcpCnt = 0; minTcpMs = int.MaxValue; maxTcpMs = -1;
            long realSum = 0; int realCnt = 0;
            long tcpDiffSum = 0; int tcpDiffCnt = 0; int prevTcp = -1;
            long realDiffSum = 0; int realDiffCnt = 0; int prevReal = -1;

            foreach (Sample s in _window)
            {
                if (!s.OverallSuccess) fails++;
                if (s.TcpMs > 0)
                {
                    tcpSum += s.TcpMs; tcpCnt++;
                    if (s.TcpMs < minTcpMs) minTcpMs = s.TcpMs;
                    if (s.TcpMs > maxTcpMs) maxTcpMs = s.TcpMs;
                    if (prevTcp > 0) { tcpDiffSum += Math.Abs(s.TcpMs - prevTcp); tcpDiffCnt++; }
                    prevTcp = s.TcpMs;
                }
                if (s.RealMs > 0)
                {
                    realSum += s.RealMs; realCnt++;
                    if (prevReal > 0) { realDiffSum += Math.Abs(s.RealMs - prevReal); realDiffCnt++; }
                    prevReal = s.RealMs;
                }
            }

            lossPercent = total > 0 ? (int)Math.Round(fails * 100.0 / total) : 0;
            avgTcpMs = tcpCnt > 0 ? (int)Math.Round((double)tcpSum / tcpCnt) : -1;
            if (minTcpMs == int.MaxValue) minTcpMs = -1;
            avgRealMs = realCnt > 0 ? (int)Math.Round((double)realSum / realCnt) : -1;
            tcpJitterMs = tcpDiffCnt > 0 ? (int)Math.Round((double)tcpDiffSum / tcpDiffCnt) : 0;
            int realJitterMs = realDiffCnt > 0 ? (int)Math.Round((double)realDiffSum / realDiffCnt) : tcpJitterMs;
            jitterMs = doReal ? realJitterMs : tcpJitterMs;

            _recentJitters.AddLast(jitterMs);
            while (_recentJitters.Count > 3) _recentJitters.RemoveFirst();

            avg2TcpMs = ComputeLastNAvg(_window, 2, true, tcpOk ? tcpMs : -1);
            avg3TcpMs = ComputeLastNAvg(_window, 3, true, tcpOk ? tcpMs : -1);
            avg2RealMs = ComputeLastNAvg(_window, 2, false, realOk ? realMs : -1);
            avg3RealMs = ComputeLastNAvg(_window, 3, false, realOk ? realMs : -1);
            avg2JitterMs = ComputeLastNIntAvg(_recentJitters, 2, jitterMs);
            avg3JitterMs = ComputeLastNIntAvg(_recentJitters, 3, jitterMs);

            (score, grade) = ComputeQualityScore(doReal, dnsPoisoned, tcpOk, realOk, tcpMs, realMs, avgTcpMs, avgRealMs, jitterMs, lossPercent);

            _recentScores.AddLast(score);
            while (_recentScores.Count > 3) _recentScores.RemoveFirst();
            avg2Score = ComputeLastNIntAvg(_recentScores, 2, score);
            avg3Score = ComputeLastNIntAvg(_recentScores, 3, score);
        }

        return new ProbeResult(
            DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
            target.Display,
            resolvedIp,
            transportLabel,
            dnsMs,
            dnsPoisoned,
            tcpOk,
            tcpMs,
            doReal,
            realOk,
            realMs,
            httpStatus,
            jitterMs,
            tcpJitterMs,
            lossPercent,
            score,
            grade,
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
            errorDetail);
    }

    private static (int Score, string Grade) ComputeQualityScore(
        bool doReal, bool dnsPoisoned, bool tcpOk, bool realOk,
        int tcpMs, int realMs, int avgTcpMs, int avgRealMs, int jitterMs, int lossPercent)
    {
        if (dnsPoisoned) return (5, "INTRANET");
        if (lossPercent >= 100) return (0, "OFFLINE");
        if (doReal && tcpOk && !realOk && avgRealMs <= 0) return (12, "INTRANET");
        if (!tcpOk && avgTcpMs <= 0) return (0, "OFFLINE");

        int effReal = realOk ? realMs : (avgRealMs > 0 ? avgRealMs : 2500);
        int effTcp = tcpOk ? tcpMs : (avgTcpMs > 0 ? avgTcpMs : 1500);
        double latency = doReal ? effReal : effTcp;
        double refMs = doReal ? 450.0 : 180.0;

        // Log-logistic curve: asymptotic 1..99% so slow-but-working VPNs never falsely read 0% OFFLINE
        double latScore = 100.0 / (1.0 + Math.Pow(Math.Max(1.0, latency) / refMs, 1.45));
        double jitFactor = 1.0 / (1.0 + Math.Pow(Math.Max(0.0, jitterMs) / 140.0, 1.3));
        double lossFactor = Math.Pow(Math.Max(0.0, 1.0 - (lossPercent / 100.0)), 1.6);

        double raw = latScore * (0.72 + 0.28 * jitFactor) * lossFactor;
        if (!tcpOk || (doReal && !realOk)) raw *= 0.65;

        int score = Math.Clamp((int)Math.Round(raw), 1, 99);
        string grade = score >= 82 ? "EXCELLENT"
            : score >= 65 ? "GOOD"
            : score >= 42 ? "FAIR"
            : score >= 20 ? "POOR"
            : "BAD";
        return (score, grade);
    }

    private static int ComputeLastNAvg(LinkedList<Sample> list, int n, bool isTcp, int fallback)
    {
        long sum = 0; int cnt = 0; int seen = 0;
        for (var node = list.Last; node != null && seen < n; node = node.Previous, seen++)
        {
            int v = isTcp ? node.Value.TcpMs : node.Value.RealMs;
            if (v > 0) { sum += v; cnt++; }
        }
        return cnt > 0 ? (int)Math.Round((double)sum / cnt) : fallback;
    }

    private static int ComputeLastNIntAvg(LinkedList<int> list, int n, int fallback)
    {
        long sum = 0; int cnt = 0;
        for (var node = list.Last; node != null && cnt < n; node = node.Previous)
        {
            sum += node.Value;
            cnt++;
        }
        return cnt > 0 ? (int)Math.Round((double)sum / cnt) : fallback;
    }

    public static async Task<TargetCheckResult> QuickProbeTargetAsync(string label, string targetInput, CancellationToken ct = default)
    {
        ParsedTarget target = ParseTarget(targetInput);
        IPAddress? addr;
        string resolvedIp;
        try
        {
            if (target.IsIpLiteral && IPAddress.TryParse(target.Host, out var ip))
                addr = ip;
            else
            {
                IPAddress[] addrs = await Dns.GetHostAddressesAsync(target.Host, ct).WaitAsync(TimeSpan.FromMilliseconds(TcpTimeoutMs), ct);
                addr = addrs.FirstOrDefault(a => a.AddressFamily == AddressFamily.InterNetwork) ?? addrs.FirstOrDefault();
            }
            if (addr == null) return new TargetCheckResult(label, target.Display, false, -1, -1, "DNS empty");
            resolvedIp = addr.ToString();
        }
        catch (Exception e)
        {
            return new TargetCheckResult(label, target.Display, false, -1, -1, "DNS: " + ShortMsg(e));
        }

        if (IsIranPoisonedIp(resolvedIp, target.IsIpLiteral))
            return new TargetCheckResult(label, target.Display, false, -1, -1, $"DNS poisoned ({resolvedIp})");

        int tcpMs = -1, realMs = -1;
        bool tcpOk = false, realOk = false;
        string err = "";

        using var sock = new Socket(addr.AddressFamily, SocketType.Stream, ProtocolType.Tcp) { NoDelay = true };
        try
        {
            var sw = Stopwatch.StartNew();
            using (var tCts = CancellationTokenSource.CreateLinkedTokenSource(ct))
            {
                tCts.CancelAfter(TcpTimeoutMs);
                await sock.ConnectAsync(new IPEndPoint(addr, target.Port), tCts.Token);
            }
            tcpMs = (int)Math.Max(1, sw.ElapsedMilliseconds);
            tcpOk = true;

            using var rCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            rCts.CancelAfter(RealTimeoutMs);
            using var netStream = new NetworkStream(sock, ownsSocket: false);
            Stream active = netStream;
            SslStream? ssl = null;
            try
            {
                if (target.UseTls)
                {
                    ssl = new SslStream(netStream, leaveInnerStreamOpen: true);
                    await ssl.AuthenticateAsClientAsync(new SslClientAuthenticationOptions { TargetHost = target.Host }, rCts.Token);
                    active = ssl;
                }
                byte[] req = Encoding.ASCII.GetBytes($"HEAD {target.Path} HTTP/1.1\r\nHost: {target.Host}\r\nUser-Agent: NetPulse/2.4\r\nConnection: close\r\n\r\n");
                await active.WriteAsync(req, rCts.Token);
                await active.FlushAsync(rCts.Token);
                using var sr = new StreamReader(active, Encoding.ASCII, leaveOpen: true);
                string? line = await sr.ReadLineAsync(rCts.Token);
                sw.Stop();
                if (!string.IsNullOrEmpty(line) && line.StartsWith("HTTP/", StringComparison.Ordinal))
                {
                    realMs = (int)Math.Max(1, sw.ElapsedMilliseconds);
                    int st = ParseHttpStatus(line);
                    realOk = st is >= 100 and < 600;
                }
                else err = "DPI / empty HTTP";
            }
            finally
            {
                if (ssl != null) await ssl.DisposeAsync();
            }
        }
        catch (Exception e)
        {
            err = (tcpOk ? "TLS/HTTP: " : "TCP: ") + ShortMsg(e);
        }

        return new TargetCheckResult(label, target.Display, tcpOk && realOk, tcpMs, realMs, err);
    }

    public static async Task<string> CheckPublicIpAndVpnAsync(CancellationToken ct = default)
    {
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, "https://am.i.mullvad.net/json");
            req.Headers.UserAgent.ParseAdd("NetPulse/2.4");
            using var resp = await SharedHttp.SendAsync(req, ct);
            if (resp.IsSuccessStatusCode)
            {
                string json = await resp.Content.ReadAsStringAsync(ct);
                using var doc = JsonDocument.Parse(json);
                var root = doc.RootElement;
                string ip = root.TryGetProperty("ip", out var pIp) ? (pIp.GetString() ?? "?") : "?";
                string country = root.TryGetProperty("country", out var pCo) ? (pCo.GetString() ?? "?") : "?";
                string city = root.TryGetProperty("city", out var pCi) ? (pCi.GetString() ?? "") : "";
                string org = root.TryGetProperty("organization", out var pOr) ? (pOr.GetString() ?? "") : "";
                bool isMullvad = root.TryGetProperty("mullvad_exit_ip", out var pMu) && pMu.GetBoolean();
                string loc = string.IsNullOrEmpty(city) ? country : $"{city}, {country}";
                return $"Exit IP: {ip}\nLocation: {loc}\nProvider: {(string.IsNullOrEmpty(org) ? "Unknown" : org)}\nMullvad VPN: {(isMullvad ? "YES (Protected)" : "No")}";
            }
        }
        catch { }

        try
        {
            string trace = await SharedHttp.GetStringAsync("https://1.1.1.1/cdn-cgi/trace", ct);
            string ip = ExtractTrace(trace, "ip=");
            string loc = ExtractTrace(trace, "loc=");
            return $"Exit IP: {ip}\nCountry: {loc}\n(via Cloudflare trace)";
        }
        catch (Exception e)
        {
            return "Exit IP check failed: " + ShortMsg(e);
        }
    }

    public static async Task<string> RunDownloadBurstAsync(int mb, CancellationToken ct = default)
    {
        long bytes = (long)Math.Clamp(mb, 1, 100) * 1024L * 1024L;
        try
        {
            var sw = Stopwatch.StartNew();
            using var resp = await SharedHttp.GetAsync($"https://speed.cloudflare.com/__down?bytes={bytes}", HttpCompletionOption.ResponseHeadersRead, ct);
            resp.EnsureSuccessStatusCode();
            await using var stream = await resp.Content.ReadAsStreamAsync(ct);
            byte[] buf = new byte[65536];
            long total = 0;
            int n;
            while ((n = await stream.ReadAsync(buf, ct)) > 0) total += n;
            sw.Stop();
            double sec = Math.Max(0.05, sw.Elapsed.TotalSeconds);
            double mbpsBytes = (total / (1024.0 * 1024.0)) / sec;
            return string.Format(CultureInfo.InvariantCulture,
                "↓ Download Burst: {0:F2} MB/s ({1:F2} MB in {2:F2}s)",
                mbpsBytes, total / (1024.0 * 1024.0), sec);
        }
        catch (Exception e)
        {
            return "Download burst failed: " + ShortMsg(e);
        }
    }

    public static async Task<string> RunUploadBurstAsync(int mb, CancellationToken ct = default)
    {
        int totalBytes = Math.Clamp(mb, 1, 100) * 1024 * 1024;
        try
        {
            byte[] payload = new byte[totalBytes];
            Array.Fill(payload, (byte)0x5A);
            var sw = Stopwatch.StartNew();
            using var content = new ByteArrayContent(payload);
            using var resp = await SharedHttp.PostAsync("https://speed.cloudflare.com/__up", content, ct);
            resp.EnsureSuccessStatusCode();
            sw.Stop();
            double sec = Math.Max(0.05, sw.Elapsed.TotalSeconds);
            double mbpsBytes = (totalBytes / (1024.0 * 1024.0)) / sec;
            return string.Format(CultureInfo.InvariantCulture,
                "↑ Upload Burst: {0:F2} MB/s ({1:F2} MB in {2:F2}s)",
                mbpsBytes, totalBytes / (1024.0 * 1024.0), sec);
        }
        catch (Exception e)
        {
            return "Upload burst failed: " + ShortMsg(e);
        }
    }

    private static int ParseHttpStatus(string line)
    {
        string[] parts = line.Split(' ', StringSplitOptions.RemoveEmptyEntries);
        return parts.Length >= 2 && int.TryParse(parts[1], out int code) ? code : 0;
    }

    private static string ExtractTrace(string body, string prefix)
    {
        foreach (string line in body.Split('\n'))
            if (line.StartsWith(prefix, StringComparison.Ordinal))
                return line[prefix.Length..].Trim();
        return "?";
    }

    private static string ShortMsg(Exception e)
    {
        string m = e.Message ?? e.GetType().Name;
        return m.Length > 48 ? m[..48] : m;
    }
}
