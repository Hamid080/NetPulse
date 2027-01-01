using System.Net.NetworkInformation;
using Microsoft.Win32;

namespace NetPulse;

public sealed class MonitorEngine : IDisposable
{
    public const int PhaseIdle = 0;
    public const int PhaseCalculating = 1;
    public const int PhaseNormalising = 2;

    private const int MaxHistory = 60;

    private readonly AppPrefs _prefs;
    private readonly NetworkProber _prober = new();
    private readonly object _stateLock = new();

    private readonly List<ProbeResult> _history = [];
    private ProbeResult? _latest;
    private bool _pendingSessionBreak;
    private volatile bool _running;
    private volatile bool _paused;
    private volatile bool _noNetwork;
    private volatile bool _uiVisible = true;
    private volatile int _warmupPhase = PhaseIdle;
    private volatile int _calcSecondsLeft;
    private volatile string _cachedTransport = "Net";
    private string _lastNetSignature = "";

    private CancellationTokenSource? _probeScheduleCts;
    private CancellationTokenSource? _speedLoopCts;
    private CancellationTokenSource? _netDebounceCts;
    private int _steadyInFlight;
    private int _consecutiveFailures;
    private int _consecutiveSuccesses;
    private bool _wasInOutage;
    private bool _adaptiveFastMode;

    private long _lastRxBytes = -1;
    private long _lastTxBytes = -1;
    private long _lastTrafficMs;
    private readonly long[] _rxWindow = new long[3];
    private readonly long[] _txWindow = new long[3];
    private int _speedSamples;
    private int _speedIdx;
    private long _currentRxBps;
    private long _currentTxBps;

    public event Action? StateChanged;
    public event Action<bool, SessionRecorder.SessionLog?>? RecordingChanged;

    public AppPrefs Prefs => _prefs;
    public OutageAlertManager OutageAlert { get; }
    public bool IsRunning => _running;
    public bool IsPaused => _paused;
    public bool IsNoNetwork => _noNetwork;
    public int WarmupPhase => _warmupPhase;
    public int CalcSecondsLeft => _calcSecondsLeft;
    public string CachedTransport => _cachedTransport;
    public long CurrentRxBps => Interlocked.Read(ref _currentRxBps);
    public long CurrentTxBps => Interlocked.Read(ref _currentTxBps);

    public MonitorEngine(AppPrefs prefs)
    {
        _prefs = prefs;
        var net = NetworkProber.DetectNetworkState();
        _cachedTransport = net.Transport;
        _lastNetSignature = net.Signature + "|" + net.Online;

        NetworkChange.NetworkAvailabilityChanged += OnNetworkChangedEvent;
        NetworkChange.NetworkAddressChanged += OnNetworkChangedEvent;
        SystemEvents.PowerModeChanged += OnPowerModeChanged;

        OutageAlert = new OutageAlertManager(_prefs, () => (
            ActiveProbing: _running && !_paused && !_noNetwork,
            ConnectedNetwork: !_noNetwork && NetworkProber.DetectNetworkState().Online,
            SteadyPhase: _warmupPhase == PhaseIdle
        ));
    }

    public (ProbeResult? Latest, List<ProbeResult> History) GetSnapshot()
    {
        lock (_stateLock)
        {
            return (_latest, new List<ProbeResult>(_history));
        }
    }

    public void SetUiVisible(bool visible)
    {
        _uiVisible = visible;
        SyncSpeedLoop();
    }

    public void Start()
    {
        _running = true;
        _paused = false;
        SyncSpeedLoop();
        StartWarmupCycle();
    }

    public void Refresh()
    {
        _running = true;
        _paused = false;
        SyncSpeedLoop();
        StartWarmupCycle();
    }

    public void ReloadConfig()
    {
        if (!_running) return;
        _paused = false;
        SyncSpeedLoop();
        StartWarmupCycle();
    }

    public void NotifyDisplayPrefsChanged()
    {
        SyncSpeedLoop();
        RaiseStateChanged();
    }

    public void TogglePause()
    {
        if (!_running)
        {
            Start();
            return;
        }
        _paused = !_paused;
        if (_paused)
        {
            OutageAlert.Reset();
            CancelProbeSchedule();
            StopSpeedLoop();
            _prober.ResetWindow();
            _warmupPhase = PhaseIdle;
            _calcSecondsLeft = 0;
            RaiseStateChanged();
        }
        else
        {
            SyncSpeedLoop();
            StartWarmupCycle();
        }
    }

    public void ToggleRecording()
    {
        if (!SessionRecorder.IsRecording)
        {
            _running = true;
            _paused = false;
            SyncSpeedLoop();
            SessionRecorder.StartRecording(_prefs.Target);
            RecordingChanged?.Invoke(true, null);
            StartWarmupCycle();
        }
        else
        {
            var completed = SessionRecorder.StopRecording();
            RecordingChanged?.Invoke(false, completed);
            RaiseStateChanged();
        }
    }

    public void StopAndSaveOnExit()
    {
        if (SessionRecorder.IsRecording)
        {
            var saved = SessionRecorder.StopRecording();
            RecordingChanged?.Invoke(false, saved);
        }
        _running = false;
        _paused = false;
        OutageAlert.Reset();
        CancelProbeSchedule();
        StopSpeedLoop();
        CancelDebounce();
    }

    private void OnPowerModeChanged(object? sender, PowerModeChangedEventArgs e)
    {
        if (e.Mode == PowerModes.Suspend)
        {
            OutageAlert.Reset();
            CancelProbeSchedule();
            StopSpeedLoop();
        }
        else if (e.Mode == PowerModes.Resume && _running && !_paused)
        {
            var net = NetworkProber.DetectNetworkState();
            _cachedTransport = net.Transport;
            _lastNetSignature = net.Signature + "|" + net.Online;
            if (!net.Online)
            {
                EnterNoNetworkStandby();
                return;
            }
            _noNetwork = false;
            SyncSpeedLoop();
            StartQuickWakeResume();
        }
    }

    private void OnNetworkChangedEvent(object? sender, EventArgs e)
    {
        var net = NetworkProber.DetectNetworkState();
        string sig = net.Signature + "|" + net.Online;
        if (sig == _lastNetSignature) return;
        _lastNetSignature = sig;
        _cachedTransport = net.Transport;

        if (!_running || _paused) return;

        if (!net.Online)
        {
            EnterNoNetworkStandby();
            return;
        }

        bool wakingFromOffline = _noNetwork;
        if (wakingFromOffline) _noNetwork = false;
        if (!wakingFromOffline && !_prefs.AutoRefreshNetwork)
        {
            RaiseStateChanged();
            return;
        }

        CancelDebounce();
        var cts = new CancellationTokenSource();
        _netDebounceCts = cts;
        _ = Task.Run(async () =>
        {
            try
            {
                await Task.Delay(1500, cts.Token);
                if (!_running || _paused) return;
                var check = NetworkProber.DetectNetworkState();
                _cachedTransport = check.Transport;
                if (!check.Online)
                {
                    EnterNoNetworkStandby();
                    return;
                }
                SyncSpeedLoop();
                if (_cachedTransport.Contains("VPN", StringComparison.OrdinalIgnoreCase))
                    StartVpnHandshakeWarmup();
                else
                    StartWarmupCycle();
            }
            catch (OperationCanceledException) { }
        });
    }

    private void EnterNoNetworkStandby()
    {
        _noNetwork = true;
        _cachedTransport = "No Network";
        OutageAlert.Reset();
        CancelProbeSchedule();
        StopSpeedLoop();
        _prober.ClearDnsCache();
        _warmupPhase = PhaseIdle;
        _calcSecondsLeft = 0;
        Interlocked.Exchange(ref _currentRxBps, 0);
        Interlocked.Exchange(ref _currentTxBps, 0);
        lock (_stateLock)
        {
            if (_latest != null)
                _latest = _latest with { RxBytesPerSec = 0, TxBytesPerSec = 0, TransportLabel = "No Network" };
        }
        RaiseStateChanged();
    }

    private bool NeedsSpeedLoop() =>
        _running && !_paused && !_noNetwork && (_uiVisible || _prefs.IsSpeedEnabled);

    private void SyncSpeedLoop()
    {
        if (NeedsSpeedLoop()) StartSpeedLoop();
        else StopSpeedLoop();
    }

    private void StartSpeedLoop()
    {
        lock (_stateLock)
        {
            if (_speedLoopCts != null && !_speedLoopCts.IsCancellationRequested) return;
            var cts = new CancellationTokenSource();
            _speedLoopCts = cts;
            (_lastRxBytes, _lastTxBytes) = ReadTotalTrafficBytes();
            _lastTrafficMs = Environment.TickCount64;
            _speedSamples = 0;
            _speedIdx = 0;

            _ = Task.Run(async () =>
            {
                using var timer = new PeriodicTimer(TimeSpan.FromSeconds(1));
                try
                {
                    while (await timer.WaitForNextTickAsync(cts.Token))
                    {
                        if (!NeedsSpeedLoop())
                        {
                            StopSpeedLoop();
                            return;
                        }

                        long now = Environment.TickCount64;
                        var (rx, tx) = ReadTotalTrafficBytes();
                        long dt = Math.Max(200L, now - _lastTrafficMs);

                        long instRx = (_lastRxBytes >= 0 && rx >= _lastRxBytes) ? ((rx - _lastRxBytes) * 1000L) / dt : 0;
                        long instTx = (_lastTxBytes >= 0 && tx >= _lastTxBytes) ? ((tx - _lastTxBytes) * 1000L) / dt : 0;

                        _lastRxBytes = rx;
                        _lastTxBytes = tx;
                        _lastTrafficMs = now;

                        _rxWindow[_speedIdx] = instRx;
                        _txWindow[_speedIdx] = instTx;
                        _speedIdx = (_speedIdx + 1) % 3;
                        if (_speedSamples < 3) _speedSamples++;

                        int wantN = Math.Min(_speedSamples, _prefs.SpeedAvgSec);
                        long rxSum = 0, txSum = 0;
                        for (int k = 0; k < wantN; k++)
                        {
                            int pos = (_speedIdx - 1 - k + 3) % 3;
                            rxSum += _rxWindow[pos];
                            txSum += _txWindow[pos];
                        }

                        long newRx = wantN > 0 ? rxSum / wantN : 0;
                        long newTx = wantN > 0 ? txSum / wantN : 0;
                        long prevRx = Interlocked.Exchange(ref _currentRxBps, newRx);
                        long prevTx = Interlocked.Exchange(ref _currentTxBps, newTx);

                        lock (_stateLock)
                        {
                            if (_latest != null)
                                _latest = _latest with { RxBytesPerSec = newRx, TxBytesPerSec = newTx, TransportLabel = _cachedTransport };
                        }

                        if (_uiVisible || (_prefs.IsSpeedEnabled && (newRx != prevRx || newTx != prevTx || _speedSamples <= 1)))
                        {
                            RaiseStateChanged();
                        }
                    }
                }
                catch (OperationCanceledException) { }
            });
        }
    }

    private void StopSpeedLoop()
    {
        lock (_stateLock)
        {
            if (_speedLoopCts != null)
            {
                try { _speedLoopCts.Cancel(); _speedLoopCts.Dispose(); } catch { }
                _speedLoopCts = null;
            }
            Interlocked.Exchange(ref _currentRxBps, 0);
            Interlocked.Exchange(ref _currentTxBps, 0);
            _lastRxBytes = -1;
            _lastTxBytes = -1;
        }
    }

    private static (long Rx, long Tx) ReadTotalTrafficBytes()
    {
        long rx = 0, tx = 0;
        try
        {
            foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up) continue;
                if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                var st = ni.GetIPStatistics();
                rx += st.BytesReceived;
                tx += st.BytesSent;
            }
        }
        catch { }
        return (rx, tx);
    }

    /// <summary>
    /// Unified 25s 3-stage warmup (Start / Refresh / Resume / Record / Network Switch):
    ///  - 0..3s:  Calculating 3..2..1, 6 probes (2/sec)
    ///  - 3..10s: Normalising (7s), 7 probes (1/sec)
    ///  - 10..25s: Silent 15s bridge (3 probes every 5s when steady interval > 5s)
    ///  - 25s+:   Steady interval (default 10s)
    /// </summary>
    private void StartWarmupCycle()
    {
        CancelProbeSchedule();
        Interlocked.Exchange(ref _steadyInFlight, 0);

        var net = NetworkProber.DetectNetworkState();
        _cachedTransport = net.Transport;
        if (!net.Online)
        {
            EnterNoNetworkStandby();
            return;
        }
        _noNetwork = false;
        _consecutiveFailures = 0;
        _consecutiveSuccesses = 0;
        _wasInOutage = false;
        _adaptiveFastMode = false;
        OutageAlert.Reset();

        long gen = _prober.ResetWindow();
        lock (_stateLock)
        {
            _latest = null;
            if (_history.Count > 0) _pendingSessionBreak = true;
        }
        _warmupPhase = PhaseCalculating;
        _calcSecondsLeft = 3;
        RaiseStateChanged();

        var cts = new CancellationTokenSource();
        _probeScheduleCts = cts;
        var ct = cts.Token;

        _ = Task.Run(async () =>
        {
            try
            {
                // Stage 1 (0..3s): 6 probes @ 500ms + countdown 3, 2, 1
                for (int i = 0; i < 6; i++)
                {
                    if (ct.IsCancellationRequested || _paused || _noNetwork || _prober.GetGeneration() != gen) return;
                    if (i == 2) { _calcSecondsLeft = 2; RaiseStateChanged(); }
                    else if (i == 4) { _calcSecondsLeft = 1; RaiseStateChanged(); }
                    _ = RunProbeAsync(gen, fastBurst: true, ct);
                    await Task.Delay(500, ct);
                }

                // Transition at t = 3s -> Normalising
                if (ct.IsCancellationRequested || _paused || _noNetwork || _prober.GetGeneration() != gen) return;
                _warmupPhase = PhaseNormalising;
                _calcSecondsLeft = 0;
                RaiseStateChanged();

                // Stage 2 (3..10s): 7 probes @ 1/sec
                for (int i = 0; i < 7; i++)
                {
                    if (ct.IsCancellationRequested || _paused || _noNetwork || _prober.GetGeneration() != gen) return;
                    _ = RunProbeAsync(gen, fastBurst: false, ct);
                    await Task.Delay(1000, ct);
                }

                // Transition at t = 10s -> Clear Normalising tag
                if (ct.IsCancellationRequested || _paused || _noNetwork || _prober.GetGeneration() != gen) return;
                _warmupPhase = PhaseIdle;
                RaiseStateChanged();

                // Stage 3 (10..25s, silent): 3 probes every 5s when steady interval > 5s
                if (_prefs.IntervalSec > 5)
                {
                    for (int k = 0; k < 3; k++)
                    {
                        await Task.Delay(5000, ct);
                        if (ct.IsCancellationRequested || _paused || _noNetwork || _prober.GetGeneration() != gen) return;
                        _ = RunProbeAsync(gen, fastBurst: false, ct);
                    }
                }

                // Stage 4: Steady loop
                await RunSteadyLoopAsync(gen, ct);
            }
            catch (OperationCanceledException) { }
        }, ct);
    }

    /// <summary>
    /// Silent 3-in-3s quick wake after Windows sleep/resume (no Calculating/Normalising tags).
    /// </summary>
    private void StartQuickWakeResume()
    {
        CancelProbeSchedule();
        Interlocked.Exchange(ref _steadyInFlight, 0);

        long gen = _prober.ResetWindow();
        _warmupPhase = PhaseIdle;
        _calcSecondsLeft = 0;

        var cts = new CancellationTokenSource();
        _probeScheduleCts = cts;
        var ct = cts.Token;

        _ = Task.Run(async () =>
        {
            try
            {
                for (int i = 0; i < 3; i++)
                {
                    if (ct.IsCancellationRequested || _paused || _noNetwork || _prober.GetGeneration() != gen) return;
                    _ = RunProbeAsync(gen, fastBurst: false, ct);
                    await Task.Delay(1000, ct);
                }
                await RunSteadyLoopAsync(gen, ct);
            }
            catch (OperationCanceledException) { }
        }, ct);
    }

    private static bool IsProbeHealthy(ProbeResult? res)
        => res is { QualityScore: > 0, TcpSuccess: true } && (!res.RealAttempted || res.RealSuccess);

    private void StartVpnHandshakeWarmup()
    {
        CancelProbeSchedule();
        Interlocked.Exchange(ref _steadyInFlight, 0);
        var check = NetworkProber.DetectNetworkState();
        _cachedTransport = check.Transport;
        if (!check.Online)
        {
            EnterNoNetworkStandby();
            return;
        }
        _noNetwork = false;
        _consecutiveFailures = 0;
        _consecutiveSuccesses = 0;
        _wasInOutage = false;
        _adaptiveFastMode = false;
        OutageAlert.Reset();

        long gen = _prober.ResetWindow();
        lock (_stateLock)
        {
            _latest = null;
            if (_history.Count > 0) _pendingSessionBreak = true;
        }
        _warmupPhase = PhaseCalculating;
        _calcSecondsLeft = 3;
        RaiseStateChanged();

        var cts = new CancellationTokenSource();
        _probeScheduleCts = cts;
        var ct = cts.Token;

        _ = Task.Run(async () =>
        {
            try
            {
                const int maxAttempts = 13; // ~20s max wait for VPN handshake
                for (int attempt = 0; attempt < maxAttempts; attempt++)
                {
                    if (ct.IsCancellationRequested || !_running || _paused || _noNetwork || _prober.GetGeneration() != gen) return;
                    var res = await _prober.ProbeAsync(_prefs.Target, _prefs.Mode, CurrentRxBps, CurrentTxBps, false, gen, _cachedTransport, ct);
                    if (res == null || ct.IsCancellationRequested || _prober.GetGeneration() != gen) return;
                    if (IsProbeHealthy(res))
                    {
                        StartRecoveryBurst(5);
                        return;
                    }
                    if (attempt >= 2)
                    {
                        _warmupPhase = PhaseNormalising;
                        lock (_stateLock)
                        {
                            _latest = res;
                            _history.Add(res);
                            while (_history.Count > MaxHistory) _history.RemoveAt(0);
                        }
                        RaiseStateChanged();
                    }
                    await Task.Delay(1500, ct);
                }
                if (ct.IsCancellationRequested || _prober.GetGeneration() != gen) return;
                _wasInOutage = true;
                _adaptiveFastMode = true;
                _warmupPhase = PhaseIdle;
                RaiseStateChanged();
                await RunSteadyLoopAsync(gen, ct);
            }
            catch (OperationCanceledException) { }
        }, ct);
    }

    private void StartRecoveryBurst(int burstProbes)
    {
        CancelProbeSchedule();
        Interlocked.Exchange(ref _steadyInFlight, 0);
        _consecutiveFailures = 0;
        _consecutiveSuccesses = 0;
        _wasInOutage = false;
        _adaptiveFastMode = false;
        OutageAlert.Reset();

        long gen = _prober.ResetWindow();
        lock (_stateLock)
        {
            _latest = null;
            if (_history.Count > 0) _pendingSessionBreak = true;
        }
        _warmupPhase = PhaseNormalising;
        _calcSecondsLeft = 0;
        RaiseStateChanged();

        var cts = new CancellationTokenSource();
        _probeScheduleCts = cts;
        var ct = cts.Token;
        int count = Math.Max(3, burstProbes);

        _ = Task.Run(async () =>
        {
            try
            {
                for (int i = 0; i < count; i++)
                {
                    if (ct.IsCancellationRequested || _prober.GetGeneration() != gen) return;
                    _ = RunProbeAsync(gen, fastBurst: false, ct);
                    await Task.Delay(1000, ct);
                }
                if (ct.IsCancellationRequested || _prober.GetGeneration() != gen) return;
                _warmupPhase = PhaseIdle;
                RaiseStateChanged();
                await RunSteadyLoopAsync(gen, ct);
            }
            catch (OperationCanceledException) { }
        }, ct);
    }

    private async Task RunSteadyLoopAsync(long gen, CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && _running && !_paused && !_noNetwork && _prober.GetGeneration() == gen)
        {
            int delayMs = _adaptiveFastMode ? 2500 : (Math.Max(2, _prefs.IntervalSec) * 1000);
            await Task.Delay(delayMs, ct);
            if (ct.IsCancellationRequested || _paused || _noNetwork || _prober.GetGeneration() != gen) return;
            if (Interlocked.CompareExchange(ref _steadyInFlight, 1, 0) != 0) continue;
            try
            {
                await RunProbeAsync(gen, fastBurst: false, ct);
            }
            finally
            {
                Interlocked.Exchange(ref _steadyInFlight, 0);
            }
        }
    }

    private async Task RunProbeAsync(long gen, bool fastBurst, CancellationToken ct)
    {
        try
        {
            if (!_running || _paused || _noNetwork || _prober.GetGeneration() != gen) return;
            var res = await _prober.ProbeAsync(
                _prefs.Target,
                _prefs.Mode,
                CurrentRxBps,
                CurrentTxBps,
                fastBurst,
                gen,
                _cachedTransport,
                ct);
            if (res == null || !_running || _paused || _noNetwork || _prober.GetGeneration() != gen) return;

            lock (_stateLock)
            {
                var toStore = res;
                if (_pendingSessionBreak)
                {
                    if (_history.Count > 0) toStore = res with { SessionBreak = true };
                    _pendingSessionBreak = false;
                }
                _latest = toStore;
                _history.Add(toStore);
                while (_history.Count > MaxHistory) _history.RemoveAt(0);
            }

            SessionRecorder.RecordSample(res);
            OutageAlert.Evaluate(
                res.QualityScore,
                activeProbing: _running && !_paused && !_noNetwork,
                connectedNetwork: !_noNetwork && NetworkProber.DetectNetworkState().Online,
                steadyPhase: _warmupPhase == PhaseIdle);
            if (_warmupPhase != PhaseCalculating)
            {
                RaiseStateChanged();
            }
            if (_warmupPhase == PhaseIdle)
            {
                if (!IsProbeHealthy(res))
                {
                    _consecutiveFailures++;
                    _consecutiveSuccesses = 0;
                    if (_consecutiveFailures >= 3 || res.QualityScore == 0) _wasInOutage = true;
                    _adaptiveFastMode = true;
                }
                else
                {
                    _consecutiveSuccesses++;
                    if (_wasInOutage && _consecutiveSuccesses >= 2)
                    {
                        StartRecoveryBurst(4);
                        return;
                    }
                    if (_consecutiveSuccesses >= 2)
                    {
                        _consecutiveFailures = 0;
                        _adaptiveFastMode = false;
                    }
                }
            }
        }
        catch { }
    }

    private void CancelProbeSchedule()
    {
        var old = Interlocked.Exchange(ref _probeScheduleCts, null);
        if (old != null)
        {
            try { old.Cancel(); old.Dispose(); } catch { }
        }
    }

    private void CancelDebounce()
    {
        var old = Interlocked.Exchange(ref _netDebounceCts, null);
        if (old != null)
        {
            try { old.Cancel(); old.Dispose(); } catch { }
        }
    }

    private void RaiseStateChanged()
    {
        try { StateChanged?.Invoke(); } catch { }
    }

    public void Dispose()
    {
        NetworkChange.NetworkAvailabilityChanged -= OnNetworkChangedEvent;
        NetworkChange.NetworkAddressChanged -= OnNetworkChangedEvent;
        SystemEvents.PowerModeChanged -= OnPowerModeChanged;
        OutageAlert.Dispose();
        StopAndSaveOnExit();
    }
}
