using System.Media;
using System.Reflection;

namespace NetPulse;

/// <summary>
/// Monitors Link Health score and plays NetPulse's universal built-in error sound
/// (embedded outage_error.wav via SoundPlayer — no buzz, no Windows system sound/toast chime)
/// when the score stays at or below the configured threshold (&lt;5%, &lt;4%, &lt;3%, &lt;2%, or 0%)
/// for the configured duration (Instant, 30s, 1m, or 2m).
///
/// Defaults: 0% (hitting zero) for 1m (60s), ON.
/// Skips paused monitoring, warmup/calculating/normalising phases, and "No Network" standby.
/// Dismissing via "Stop Alert" silences the current outage until the score recovers above threshold.
/// </summary>
public sealed class OutageAlertManager : IDisposable
{
    private const int TestAutoStopMs = 6000;

    private readonly AppPrefs _prefs;
    private readonly Func<(bool ActiveProbing, bool ConnectedNetwork, bool SteadyPhase)> _stateProvider;
    private readonly object _lock = new();

    private long _outageStartMs;
    private int _lastLowScore = -1;
    private int _lastObservedScore = -1;
    private bool _alertActive;
    private bool _isTestAlert;
    private bool _suppressedForCurrentOutage;
    private bool _disposed;

    private System.Threading.Timer? _watchTimer;
    private System.Threading.Timer? _testAutoStopTimer;
    private SoundPlayer? _activePlayer;
    private MemoryStream? _activeStream;
    private byte[]? _cachedWavBytes;

    public event Action<bool, bool, int>? StateChanged;

    public OutageAlertManager(
        AppPrefs prefs,
        Func<(bool ActiveProbing, bool ConnectedNetwork, bool SteadyPhase)> stateProvider)
    {
        _prefs = prefs;
        _stateProvider = stateProvider;
    }

    public static bool IsScoreAtOrBelowThreshold(int score, int threshold)
    {
        if (score < 0) return false;
        if (threshold <= 0) return score == 0;
        return score < threshold;
    }

    public static string FormatThresholdLabel(int threshold) =>
        threshold <= 0 ? "0%" : $"<{threshold}%";

    public static string FormatDurationLabel(int durationSec) => durationSec switch
    {
        <= 0 => "Instant",
        30 => "30s",
        60 => "1m",
        120 => "2m",
        _ => $"{durationSec}s"
    };

    public static string FormatRuleSummary(int threshold, int durationSec)
    {
        string th = FormatThresholdLabel(threshold);
        return durationSec <= 0 ? $"{th} instant" : $"{th} for {FormatDurationLabel(durationSec)}";
    }

    public (bool Active, bool IsTest, int Score) GetState()
    {
        lock (_lock)
        {
            return (_alertActive, _isTestAlert, _lastLowScore >= 0 ? _lastLowScore : 0);
        }
    }

    public void Evaluate(int score, bool activeProbing, bool connectedNetwork, bool steadyPhase)
    {
        bool notify = false;
        bool nActive = false, nTest = false;
        int nScore = 0;

        lock (_lock)
        {
            if (_disposed) return;

            if (!_prefs.OutageAlertEnabled)
            {
                bool wasActive = _alertActive;
                ResetLocked(stopActiveAlert: true);
                if (wasActive) notify = true;
            }
            else if (!activeProbing || !connectedNetwork || !steadyPhase)
            {
                _lastObservedScore = -1;
                bool wasActive = _alertActive && !_isTestAlert;
                ResetLocked(stopActiveAlert: !_isTestAlert);
                if (wasActive) notify = true;
            }
            else if (score >= 0)
            {
                _lastObservedScore = score;
                int threshold = _prefs.OutageAlertThreshold;
                if (!IsScoreAtOrBelowThreshold(score, threshold))
                {
                    bool wasActive = _alertActive && !_isTestAlert;
                    _outageStartMs = 0;
                    _lastLowScore = -1;
                    _suppressedForCurrentOutage = false;
                    StopWatchTimerLocked();
                    if (wasActive)
                    {
                        StopAlertOutputLocked();
                        notify = true;
                    }
                }
                else
                {
                    long now = Environment.TickCount64;
                    int prevLow = _lastLowScore;
                    _lastLowScore = score;
                    if (_outageStartMs == 0)
                        _outageStartMs = now;

                    if (_alertActive && !_isTestAlert && prevLow != score)
                    {
                        notify = true;
                        nActive = true;
                        nTest = false;
                        nScore = score;
                    }
                    else if (MaybeFireLocked(now))
                    {
                        notify = true;
                        nActive = _alertActive;
                        nTest = _isTestAlert;
                        nScore = Math.Max(0, _lastLowScore);
                    }
                    else
                    {
                        SyncWatchTimerLocked();
                    }
                }
            }
        }

        if (notify) RaiseStateChanged(nActive, nTest, nScore);
    }

    public void TriggerTestAlert()
    {
        int score;
        lock (_lock)
        {
            if (_disposed) return;
            StopAlertOutputLocked();
            _isTestAlert = true;
            _alertActive = true;
            score = _lastLowScore >= 0 ? _lastLowScore : 0;
            StartErrorSoundLocked();
            _testAutoStopTimer = new System.Threading.Timer(_ =>
            {
                bool stopped = false;
                lock (_lock)
                {
                    if (!_disposed && _isTestAlert)
                    {
                        StopAlertOutputLocked();
                        stopped = true;
                    }
                }
                if (stopped) RaiseStateChanged(false, false, 0);
            }, null, TestAutoStopMs, Timeout.Infinite);
        }
        RaiseStateChanged(true, true, score);
    }

    public void StopAlertByUser()
    {
        bool wasActive;
        lock (_lock)
        {
            wasActive = _alertActive;
            bool wasTest = _isTestAlert;
            StopAlertOutputLocked();
            if (!wasTest && _outageStartMs > 0)
                _suppressedForCurrentOutage = true;
            StopWatchTimerLocked();
        }
        if (wasActive) RaiseStateChanged(false, false, 0);
    }

    public void OnSettingsChanged()
    {
        bool notify = false;
        bool nActive = false, nTest = false;
        int nScore = 0;

        lock (_lock)
        {
            if (_disposed) return;
            if (!_prefs.OutageAlertEnabled)
            {
                bool wasActive = _alertActive;
                ResetLocked(stopActiveAlert: true);
                if (wasActive) notify = true;
            }
            else if (_isTestAlert && _alertActive)
            {
                notify = true;
                nActive = true;
                nTest = true;
                nScore = Math.Max(0, _lastLowScore);
            }
            else
            {
                int threshold = _prefs.OutageAlertThreshold;
                if (_lastObservedScore >= 0 && !IsScoreAtOrBelowThreshold(_lastObservedScore, threshold))
                {
                    bool wasActive = _alertActive;
                    _outageStartMs = 0;
                    _lastLowScore = -1;
                    _suppressedForCurrentOutage = false;
                    StopWatchTimerLocked();
                    if (wasActive)
                    {
                        StopAlertOutputLocked();
                        notify = true;
                    }
                }
                else if (_alertActive)
                {
                    notify = true;
                    nActive = true;
                    nTest = false;
                    nScore = Math.Max(0, _lastLowScore);
                }
                else if (_outageStartMs > 0 && MaybeFireLocked(Environment.TickCount64))
                {
                    notify = true;
                    nActive = _alertActive;
                    nTest = _isTestAlert;
                    nScore = Math.Max(0, _lastLowScore);
                }
                else
                {
                    SyncWatchTimerLocked();
                }
            }
        }

        if (notify) RaiseStateChanged(nActive, nTest, nScore);
    }

    public void Reset()
    {
        bool wasActive;
        lock (_lock)
        {
            wasActive = _alertActive;
            _lastObservedScore = -1;
            ResetLocked(stopActiveAlert: true);
        }
        if (wasActive) RaiseStateChanged(false, false, 0);
    }

    private void OnWatchTick(object? state)
    {
        bool notify = false;
        bool nActive = false, nTest = false;
        int nScore = 0;

        (bool activeProbing, bool connectedNetwork, bool steadyPhase) snap;
        try
        {
            snap = _stateProvider();
        }
        catch
        {
            return;
        }

        lock (_lock)
        {
            if (_disposed) return;
            if (!_prefs.OutageAlertEnabled)
            {
                bool wasActive = _alertActive;
                ResetLocked(stopActiveAlert: true);
                if (wasActive) notify = true;
            }
            else if (!snap.activeProbing || !snap.connectedNetwork || !snap.steadyPhase)
            {
                _lastObservedScore = -1;
                bool wasActive = _alertActive && !_isTestAlert;
                ResetLocked(stopActiveAlert: !_isTestAlert);
                if (wasActive) notify = true;
            }
            else if (_outageStartMs > 0)
            {
                if (MaybeFireLocked(Environment.TickCount64))
                {
                    notify = true;
                    nActive = _alertActive;
                    nTest = _isTestAlert;
                    nScore = Math.Max(0, _lastLowScore);
                }
                else
                {
                    SyncWatchTimerLocked();
                }
            }
            else
            {
                StopWatchTimerLocked();
            }
        }

        if (notify) RaiseStateChanged(nActive, nTest, nScore);
    }

    private void ResetLocked(bool stopActiveAlert)
    {
        _outageStartMs = 0;
        _lastLowScore = -1;
        _suppressedForCurrentOutage = false;
        StopWatchTimerLocked();
        if (stopActiveAlert && _alertActive)
            StopAlertOutputLocked();
    }

    private bool MaybeFireLocked(long nowMs)
    {
        if (_alertActive || _suppressedForCurrentOutage || _outageStartMs <= 0) return false;
        long triggerMs = Math.Max(0, _prefs.OutageAlertDurationSec) * 1000L;
        if ((nowMs - _outageStartMs) >= triggerMs)
        {
            _isTestAlert = false;
            _alertActive = true;
            StopWatchTimerLocked();
            StartErrorSoundLocked();
            return true;
        }
        return false;
    }

    private void SyncWatchTimerLocked()
    {
        bool needTimer = !_disposed && _outageStartMs > 0 && !_alertActive && !_suppressedForCurrentOutage;
        if (needTimer)
        {
            _watchTimer ??= new System.Threading.Timer(OnWatchTick, null, 1000, 1000);
        }
        else
        {
            StopWatchTimerLocked();
        }
    }

    private void StopWatchTimerLocked()
    {
        if (_watchTimer != null)
        {
            try { _watchTimer.Dispose(); } catch { }
            _watchTimer = null;
        }
    }

    private void StartErrorSoundLocked()
    {
        MemoryStream? ms = null;
        SoundPlayer? player = null;
        try
        {
            byte[]? wav = LoadWavBytes();
            if (wav == null || wav.Length < 44) return;
            ms = new MemoryStream(wav, writable: false);
            player = new SoundPlayer(ms);
            player.Load();
            player.PlayLooping();
            _activeStream = ms;
            _activePlayer = player;
            ms = null;
            player = null;
        }
        catch
        {
            try { player?.Stop(); } catch { }
            try { player?.Dispose(); } catch { }
            try { ms?.Dispose(); } catch { }
        }
    }

    private void StopAlertOutputLocked()
    {
        _alertActive = false;
        _isTestAlert = false;

        if (_testAutoStopTimer != null)
        {
            try { _testAutoStopTimer.Dispose(); } catch { }
            _testAutoStopTimer = null;
        }
        if (_activePlayer != null)
        {
            try { _activePlayer.Stop(); } catch { }
            try { _activePlayer.Dispose(); } catch { }
            _activePlayer = null;
        }
        if (_activeStream != null)
        {
            try { _activeStream.Dispose(); } catch { }
            _activeStream = null;
        }
    }

    private byte[]? LoadWavBytes()
    {
        if (_cachedWavBytes != null) return _cachedWavBytes;
        try
        {
            Assembly asm = Assembly.GetExecutingAssembly();
            string? resName = asm.GetManifestResourceNames()
                .FirstOrDefault(n => n.EndsWith("outage_error.wav", StringComparison.OrdinalIgnoreCase));
            if (resName == null) return null;
            using Stream? s = asm.GetManifestResourceStream(resName);
            if (s == null) return null;
            using var ms = new MemoryStream();
            s.CopyTo(ms);
            _cachedWavBytes = ms.ToArray();
            return _cachedWavBytes;
        }
        catch
        {
            return null;
        }
    }

    private void RaiseStateChanged(bool active, bool isTest, int score)
    {
        try { StateChanged?.Invoke(active, isTest, score); } catch { }
    }

    public void Dispose()
    {
        lock (_lock)
        {
            _disposed = true;
            ResetLocked(stopActiveAlert: true);
        }
    }
}
