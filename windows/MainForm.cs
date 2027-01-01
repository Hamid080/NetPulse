using Microsoft.Win32;
using System.Diagnostics;
using System.Drawing;
using System.Reflection;
using System.Runtime.InteropServices;

namespace NetPulse;

public sealed class MainForm : Form
{
    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int attrValue, int attrSize);

    [DllImport("user32.dll")]
    private static extern bool SetForegroundWindow(IntPtr hWnd);

    private static readonly Color BgRoot = Color.FromArgb(0x0B, 0x0F, 0x17);
    private static readonly Color BgCard = Color.FromArgb(0x13, 0x1B, 0x2E);
    private static readonly Color BgTile = Color.FromArgb(0x0F, 0x17, 0x2A);
    private static readonly Color BgBtn = Color.FromArgb(0x1E, 0x29, 0x3B);
    private static readonly Color BgBtnHover = Color.FromArgb(0x28, 0x37, 0x4E);
    private static readonly Color BgActive = Color.FromArgb(0x02, 0x84, 0xC7);
    private static readonly Color BgActiveHover = Color.FromArgb(0x03, 0x99, 0xE2);
    private static readonly Color BorderSubtle = Color.FromArgb(0x24, 0x32, 0x49);
    private static readonly Color FgPrimary = Color.FromArgb(0xF8, 0xFA, 0xFC);
    private static readonly Color FgSecondary = Color.FromArgb(0x94, 0xA3, 0xB8);
    private static readonly Color FgMuted = Color.FromArgb(0x64, 0x74, 0x8B);
    private static readonly Color AccentCyan = Color.FromArgb(0x38, 0xBD, 0xF8);
    private static readonly Color AccentGreen = Color.FromArgb(0x4A, 0xDE, 0x80);
    private static readonly Color AccentAmber = Color.FromArgb(0xF5, 0x9E, 0x0B);
    private static readonly Color AccentRed = Color.FromArgb(0xEF, 0x44, 0x44);

    private readonly AppPrefs _prefs;
    private readonly MonitorEngine _engine;
    private readonly TrayIconRenderer _trayRenderer = new();
    private readonly NotifyIcon _trayIcon;
    private readonly ToolStripMenuItem _miRecord;
    private readonly ToolStripMenuItem _miPause;
    private readonly ToolStripMenuItem _miStopAlert;
    private readonly System.Windows.Forms.Timer _recTimer;
    private readonly string _versionName;
    private readonly EventWaitHandle? _showEvent;
    private readonly CancellationTokenSource _showListenerCts = new();

    private const int BaseFormW = 580;
    private const int BaseFormH = 840;
    private const int BaseMinFormW = 500;
    private const int BaseMinFormH = 620;

    private bool _allowRealClose;
    private bool _toolsExpandedInNormal;
    private Panel _scrollPanel = null!;
    private TableLayoutPanel _rootStack = null!;
    private float _appliedDpiScale = 1f;
    private bool _relayoutPending;
    private bool _isRelayouting;
    private bool _isSyncingRootWidth;

    // Top-level tabs (Monitor | Diagnostics) & Diagnostics Suite state
    private ModernButton _btnTabMonitor = null!;
    private ModernButton _btnTabDiagnostics = null!;
    private TableLayoutPanel _monitorTabPanel = null!;
    private TableLayoutPanel _diagnosticsTabPanel = null!;
    private bool _diagRedactIp = true;
    private bool _diagRunning;
    private CancellationTokenSource? _diagCts;
    private FlowLayoutPanel _quicBlockedRow = null!;
    private Label _lblQuicTag = null!;
    private ModernButton _btnQuicRefresh = null!;
    private bool _quicCheckInFlight;
    private long _lastQuicCheckMs;
    private string _lastQuicTransport = "";
    private bool? _lastQuicOpen;
    private bool _wasOnlineForQuic;
    private const long QuicRecheckIntervalMs = 10L * 60L * 1000L;
    private const long QuicMinRecheckMs = 15_000L;
    private ModernButton _btnDiagRunAll = null!;
    private ModernButton _btnDiagStop = null!;
    private ModernButton _btnDiagRedact = null!;
    private ModernButton _btnDiagExportHtml = null!;
    private Label _lblDiagSuiteStatus = null!;
    private readonly Dictionary<string, Label> _diagBadges = new();
    private readonly Dictionary<string, Label> _diagHeadlines = new();
    private readonly Dictionary<string, TextBox> _diagDetails = new();
    private readonly Dictionary<string, DiagnosticEngine.ModuleResult> _diagLastResults = new();

    // Header & Hero
    private Label _lblTransport = null!;
    private ModernButton _btnTopRecBadge = null!;
    private ModernButton _btnAppMode = null!;
    private Label _lblScore = null!;
    private Label _lblGrade = null!;
    private Label _lblSpeed = null!;
    private Label _lblTargetInfo = null!;
    private Label _lblTcpVal = null!;
    private Label _lblRdVal = null!;
    private Label _lblJitVal = null!;
    private Label _lblLossVal = null!;
    private ModernButton _btnPause = null!;
    private ModernButton _btnRecordTop = null!;
    private TableLayoutPanel _actionRow = null!;
    private SparklineControl _chart = null!;

    // Speed Burst & Exit IP
    private TableLayoutPanel _toolsBody = null!;
    private ModernButton _btnToolsHeader = null!;
    private Label _lblDiagOutput = null!;
    private ModernButton _btnCheckIp = null!;
    private ModernButton _btnDlBurst = null!;
    private ModernButton _btnUlBurst = null!;
    private readonly List<ModernButton> _burstBtns = [];
    private readonly int[] _burstSizes = [1, 2, 3, 5, 10, 25, 50, 100];

    // Session Recorder & Saved Logs
    private RoundedCard _sessionCard = null!;
    private Label _lblRecStatus = null!;
    private ModernButton _btnRecToggle = null!;
    private TableLayoutPanel _savedLogsTable = null!;

    // Normal vs Advanced settings containers
    private RoundedCard _normalCard = null!;
    private TableLayoutPanel _proGroup = null!;
    private ModernButton _btnNormSpdOn = null!, _btnNormSpdOff = null!;
    private ModernButton _btnNormBootOn = null!, _btnNormBootOff = null!;

    // Outage Alert UI (banner, tray popup, Normal & Advanced controls)
    private RoundedCard _outageAlertBanner = null!;
    private Label _lblOutageBannerTitle = null!;
    private Label _lblOutageBannerSub = null!;
    private OutageAlertPopup? _outagePopup;
    private Label _lblNormOutageTitle = null!;
    private ModernButton _btnNormOutageOn = null!, _btnNormOutageOff = null!;
    private readonly List<ModernButton> _normOutageThBtns = [];
    private readonly List<ModernButton> _normOutageDurBtns = [];
    private Label _lblProOutageTitle = null!;
    private ModernButton _btnProOutageOn = null!, _btnProOutageOff = null!;
    private readonly List<ModernButton> _proOutageThBtns = [];
    private readonly List<ModernButton> _proOutageDurBtns = [];

    // Advanced controls
    private TextBox _txtTarget = null!;
    private TableLayoutPanel _customTargetsTable = null!;
    private ModernButton _btnModeFull = null!, _btnModeTcp = null!;
    private readonly List<ModernButton> _intervalBtns = [];
    private readonly int[] _intervals = [2, 5, 10, 15, 30];
    private ModernButton _btnIconScore = null!, _btnIconRd = null!, _btnIconTcp = null!;
    private ModernButton _btnShowTcp = null!, _btnShowRd = null!, _btnShowJit = null!, _btnShowLoss = null!;
    private ModernButton _btnMetAvg1 = null!, _btnMetAvg2 = null!, _btnMetAvg3 = null!;
    private ModernButton _btnSpdTot = null!, _btnSpdSep = null!, _btnSpdOff = null!;
    private ModernButton _btnSpdAvg1 = null!, _btnSpdAvg2 = null!, _btnSpdAvg3 = null!;
    private ModernButton _btnAutoRefOn = null!, _btnAutoRefOff = null!;
    private ModernButton _btnBootOn = null!, _btnBootOff = null!;

    public MainForm(bool startMinimized, EventWaitHandle? showEvent = null)
    {
        _showEvent = showEvent;
        _prefs = AppPrefs.Load();
        _engine = new MonitorEngine(_prefs);
        _versionName = Assembly.GetExecutingAssembly().GetName().Version is Version v
            ? $"{v.Major}.{v.Minor}"
            : "4.0";

        Text = $"NetPulse v{_versionName}";
        AutoScaleMode = AutoScaleMode.None;
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = BgRoot;
        ForeColor = FgPrimary;
        Font = new Font("Segoe UI", 9.5f);
        DoubleBuffered = true;
        Size = new Size(BaseFormW, BaseFormH);
        MinimumSize = new Size(BaseMinFormW, BaseMinFormH);

        // Dark System Tray Menu
        var trayMenu = new ContextMenuStrip
        {
            Renderer = new DarkMenuRenderer(),
            BackColor = BgCard,
            ForeColor = FgPrimary,
            ShowImageMargin = false
        };
        trayMenu.Items.Add("Open Dashboard", null, (_, _) => ShowDashboard());
        trayMenu.Items.Add(new ToolStripSeparator());
        _miRecord = new ToolStripMenuItem("Record", null, (_, _) => _engine.ToggleRecording());
        trayMenu.Items.Add(_miRecord);
        trayMenu.Items.Add("Refresh", null, (_, _) => _engine.Refresh());
        _miPause = new ToolStripMenuItem("Pause", null, (_, _) => _engine.TogglePause());
        trayMenu.Items.Add(_miPause);
        _miStopAlert = new ToolStripMenuItem("Stop Outage Alert", null, (_, _) => _engine.OutageAlert.StopAlertByUser())
        {
            Visible = false,
            ForeColor = AccentRed
        };
        trayMenu.Items.Add(_miStopAlert);
        trayMenu.Items.Add(new ToolStripSeparator());
        trayMenu.Items.Add("Exit NetPulse", null, (_, _) => ExitApp());

        _trayIcon = new NotifyIcon
        {
            Visible = true,
            Text = "NetPulse",
            ContextMenuStrip = trayMenu,
            Icon = _trayRenderer.Render(null, _engine, _prefs)
        };
        _trayIcon.DoubleClick += (_, _) => ShowDashboard();
        Icon = _trayIcon.Icon;

        BuildUi();
        DpiLayout.CaptureTree(this);
        _appliedDpiScale = DpiLayout.GetScale(this);
        Size = new Size(DpiLayout.S(BaseFormW, _appliedDpiScale), DpiLayout.S(BaseFormH, _appliedDpiScale));
        DpiLayout.ApplyTree(this, _appliedDpiScale);
        DpiLayout.ClampFormToWorkingArea(this, BaseMinFormW, BaseMinFormH, _appliedDpiScale);
        SyncRootWidth();

        SystemEvents.DisplaySettingsChanged += OnDisplaySettingsChanged;

        RefreshConfigButtons();
        RebuildSavedLogs();

        _recTimer = new System.Windows.Forms.Timer { Interval = 1000 };
        _recTimer.Tick += (_, _) => UpdateRecorderUi();

        _engine.StateChanged += () => SafeUi(UpdateLiveUi);
        _engine.OutageAlert.StateChanged += (active, isTest, score) => SafeUi(() => UpdateOutageAlertUi(active, isTest, score));
        _engine.RecordingChanged += (isRec, completed) => SafeUi(() =>
        {
            UpdateRecorderUi();
            if (isRec) _recTimer.Start();
            else _recTimer.Stop();
            if (!isRec && completed != null)
            {
                RebuildSavedLogs();
                if (Visible) ShowSessionSummaryDialog(completed);
            }
            UpdateLiveUi();
        });

        StartSingleInstanceListener();
        _engine.Start();
        UpdateLiveUi();

        if (startMinimized)
        {
            WindowState = FormWindowState.Minimized;
            ShowInTaskbar = false;
            _engine.SetUiVisible(false);
        }

        Shown += async (_, _) =>
        {
            TryEnableDarkTitleBar();
            RelayoutForCurrentDpi(clampWindow: true);
            if (startMinimized)
            {
                Hide();
                return;
            }
            if (!_prefs.FirstLaunchDone) ShowFirstLaunchModePicker();
            await MaybeAutoCheckUpdatesAsync();
        };
    }

    protected override void OnDpiChanged(DpiChangedEventArgs e)
    {
        base.OnDpiChanged(e);
        if (IsDisposed) return;
        float newScale = Math.Clamp(e.DeviceDpiNew / 96f, 0.75f, 3.5f);
        _appliedDpiScale = newScale;
        SuspendLayout();
        try
        {
            if (WindowState == FormWindowState.Normal && e.SuggestedRectangle.Width > 0 && e.SuggestedRectangle.Height > 0)
            {
                MinimumSize = Size.Empty;
                Bounds = e.SuggestedRectangle;
            }
            DpiLayout.ApplyTree(this, newScale);
            DpiLayout.ClampFormToWorkingArea(this, BaseMinFormW, BaseMinFormH, newScale);
            SyncRootWidth();
        }
        finally
        {
            ResumeLayout(true);
            Invalidate(true);
        }
    }

    private void OnDisplaySettingsChanged(object? sender, EventArgs e)
    {
        SafeUi(() => ScheduleRelayout(clampWindow: true));
    }

    private void ScheduleRelayout(bool clampWindow)
    {
        if (IsDisposed || !IsHandleCreated || _relayoutPending) return;
        _relayoutPending = true;
        BeginInvoke(() =>
        {
            _relayoutPending = false;
            if (!IsDisposed) RelayoutForCurrentDpi(clampWindow);
        });
    }

    private void RelayoutForCurrentDpi(bool clampWindow)
    {
        if (IsDisposed || _isRelayouting || _scrollPanel == null || _rootStack == null) return;
        _isRelayouting = true;
        try
        {
            float scale = DpiLayout.GetScale(this);
            _appliedDpiScale = scale;
            DpiLayout.ApplyTree(this, scale);
            if (clampWindow)
            {
                DpiLayout.ClampFormToWorkingArea(this, BaseMinFormW, BaseMinFormH, scale);
            }
            SyncRootWidth();
            Invalidate(true);
        }
        finally
        {
            _isRelayouting = false;
        }
    }

    private void SyncRootWidth()
    {
        if (_isSyncingRootWidth || _scrollPanel == null || _rootStack == null || IsDisposed) return;
        _isSyncingRootWidth = true;
        try
        {
            for (int pass = 0; pass < 2; pass++)
            {
                int availW = _scrollPanel.ClientSize.Width - _scrollPanel.Padding.Horizontal;
                int targetW = Math.Max(DpiLayout.S(260, _appliedDpiScale), availW);
                int padL = _scrollPanel.Padding.Left;
                int padT = _scrollPanel.Padding.Top;
                Point asp = _scrollPanel.AutoScrollPosition;
                int wantX = padL + asp.X;
                int wantY = padT + asp.Y;
                _rootStack.SuspendLayout();
                try
                {
                    if (_rootStack.Location.X != wantX || _rootStack.Location.Y != wantY)
                        _rootStack.Location = new Point(wantX, wantY);
                    _rootStack.MinimumSize = new Size(targetW, 0);
                    _rootStack.MaximumSize = new Size(targetW, 0);
                    if (_rootStack.Width != targetW)
                        _rootStack.Width = targetW;
                    DpiLayout.RefreshWrappedLabels(_rootStack, targetW - DpiLayout.S(36, _appliedDpiScale));
                }
                finally
                {
                    _rootStack.ResumeLayout(true);
                }
                _rootStack.PerformLayout();
                _scrollPanel.PerformLayout();

                int availWAfter = _scrollPanel.ClientSize.Width - _scrollPanel.Padding.Horizontal;
                int targetWAfter = Math.Max(DpiLayout.S(260, _appliedDpiScale), availWAfter);
                Point aspAfter = _scrollPanel.AutoScrollPosition;
                int wantXAfter = padL + aspAfter.X;
                int wantYAfter = padT + aspAfter.Y;
                if (_rootStack.Location.X != wantXAfter || _rootStack.Location.Y != wantYAfter)
                    _rootStack.Location = new Point(wantXAfter, wantYAfter);
                if (targetWAfter == targetW) break;
            }
        }
        finally
        {
            _isSyncingRootWidth = false;
        }
    }

    protected override void OnFormClosed(FormClosedEventArgs e)
    {
        try { SystemEvents.DisplaySettingsChanged -= OnDisplaySettingsChanged; } catch { }
        base.OnFormClosed(e);
    }

    private void TryEnableDarkTitleBar()
    {
        try
        {
            int dark = 1;
            DwmSetWindowAttribute(Handle, 20, ref dark, sizeof(int));
        }
        catch { }
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (!_allowRealClose && e.CloseReason == CloseReason.UserClosing)
        {
            e.Cancel = true;
            Hide();
            ShowInTaskbar = false;
            _engine.SetUiVisible(false);
            return;
        }
        base.OnFormClosing(e);
    }

    private void StartSingleInstanceListener()
    {
        if (_showEvent == null) return;
        var ct = _showListenerCts.Token;
        _ = Task.Run(() =>
        {
            var handles = new WaitHandle[] { _showEvent, ct.WaitHandle };
            try
            {
                while (!ct.IsCancellationRequested)
                {
                    int idx = WaitHandle.WaitAny(handles);
                    if (idx == 0) SafeUi(ShowDashboard);
                    else break;
                }
            }
            catch { }
        });
    }

    private void ShowDashboard()
    {
        ShowInTaskbar = true;
        Show();
        WindowState = FormWindowState.Normal;
        Activate();
        try { SetForegroundWindow(Handle); } catch { }
        _engine.SetUiVisible(true);
        UpdateLiveUi();
        UpdateRecorderUi();
    }

    private void ExitApp()
    {
        _allowRealClose = true;
        try { _showListenerCts.Cancel(); _showListenerCts.Dispose(); } catch { }
        try { _diagCts?.Cancel(); _diagCts?.Dispose(); } catch { }
        _recTimer.Stop();
        CloseOutagePopup();
        _engine.StopAndSaveOnExit();
        _trayIcon.Visible = false;
        _trayIcon.Dispose();
        _trayRenderer.Dispose();
        _engine.Dispose();
        Close();
        Application.Exit();
    }

    private void SafeUi(Action action)
    {
        if (IsDisposed) return;
        try
        {
            if (InvokeRequired) BeginInvoke(action);
            else action();
        }
        catch { }
    }

    private void BuildUi()
    {
        var scroll = new Panel
        {
            Dock = DockStyle.Fill,
            AutoScroll = true,
            BackColor = BgRoot,
            Padding = new Padding(14, 10, 14, 14)
        };
        _scrollPanel = scroll;
        Controls.Add(scroll);

        var root = new TableLayoutPanel
        {
            ColumnCount = 1,
            RowCount = 0,
            Dock = DockStyle.None,
            Location = new Point(scroll.Padding.Left, scroll.Padding.Top),
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            BackColor = BgRoot,
            Padding = new Padding(0, 0, 4, 8)
        };
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
        _rootStack = root;
        scroll.Controls.Add(root);
        scroll.ClientSizeChanged += (_, _) =>
        {
            if (!_isRelayouting) SyncRootWidth();
        };

        // ============================================================
        // 1. TOP BAR
        // ============================================================
        var topBar = new TableLayoutPanel
        {
            ColumnCount = 5,
            RowCount = 1,
            Dock = DockStyle.Top,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            BackColor = BgRoot,
            Margin = new Padding(0, 0, 0, 10)
        };
        topBar.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize)); // Title
        topBar.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f)); // Transport (left-aligned spacer)
        topBar.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize)); // REC
        topBar.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize)); // Mode
        topBar.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize)); // EXIT

        var lblTitle = new Label
        {
            Text = "NetPulse",
            Font = new Font("Segoe UI", 15f, FontStyle.Bold),
            ForeColor = FgPrimary,
            AutoSize = true,
            Anchor = AnchorStyles.Left,
            Margin = new Padding(0, 2, 10, 2)
        };
        _lblTransport = new Label
        {
            Text = _engine.CachedTransport,
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            ForeColor = AccentCyan,
            BackColor = BgCard,
            AutoSize = true,
            Anchor = AnchorStyles.Left,
            Padding = new Padding(9, 4, 9, 4),
            Margin = new Padding(0, 4, 8, 2)
        };
        _btnTopRecBadge = MakePillButton("● REC 00:00", AccentRed, Color.FromArgb(0xDC, 0x26, 0x26), Color.White, 92);
        _btnTopRecBadge.Visible = false;
        _btnTopRecBadge.Margin = new Padding(0, 1, 6, 1);
        _btnTopRecBadge.Click += (_, _) => _engine.ToggleRecording();

        _btnAppMode = MakePillButton("Advanced", BgBtn, BgBtnHover, AccentCyan, 88);
        _btnAppMode.Margin = new Padding(0, 1, 6, 1);
        _btnAppMode.Click += (_, _) =>
        {
            _prefs.AppMode = _prefs.IsProMode ? AppPrefs.APP_MODE_NORMAL : AppPrefs.APP_MODE_PRO;
            _prefs.Save();
            RefreshConfigButtons();
            _engine.NotifyDisplayPrefsChanged();
        };

        var btnExit = MakePillButton("EXIT", Color.FromArgb(0x3B, 0x16, 0x1E), Color.FromArgb(0x52, 0x1D, 0x28), Color.FromArgb(0xF8, 0x71, 0x71), 62);
        btnExit.BorderColor = Color.FromArgb(0x5B, 0x23, 0x2E);
        btnExit.Margin = new Padding(0, 1, 0, 1);
        btnExit.Click += (_, _) => ExitApp();

        topBar.Controls.Add(lblTitle, 0, 0);
        topBar.Controls.Add(_lblTransport, 1, 0);
        topBar.Controls.Add(_btnTopRecBadge, 2, 0);
        topBar.Controls.Add(_btnAppMode, 3, 0);
        topBar.Controls.Add(btnExit, 4, 0);
        AddStackRow(root, topBar);

        // ============================================================
        // 1b. MAIN NAVIGATION TABS (Monitor | Diagnostics)
        // ============================================================
        _btnTabMonitor = MakeGridButton("Monitor", BgActive, Color.White);
        _btnTabMonitor.Click += (_, _) => SwitchMainTab(false);
        _btnTabDiagnostics = MakeGridButton("Diagnostics", BgTile, FgSecondary);
        _btnTabDiagnostics.Click += (_, _) => SwitchMainTab(true);
        var navGrid = MakeButtonGrid(_btnTabMonitor, _btnTabDiagnostics);
        navGrid.Margin = new Padding(0, 0, 0, 10);
        AddStackRow(root, navGrid);

        // 1c. ACTIVE OUTAGE ALERT BANNER (visible on both tabs while ringing)
        _outageAlertBanner = new RoundedCard
        {
            FillColor = Color.FromArgb(0x45, 0x0A, 0x0A),
            BorderColor = AccentRed,
            CornerRadius = 10,
            Dock = DockStyle.Top,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            Padding = new Padding(12, 9, 10, 9),
            Margin = new Padding(0, 0, 0, 10),
            Visible = false
        };
        var obRow = new TableLayoutPanel
        {
            ColumnCount = 2,
            RowCount = 1,
            Dock = DockStyle.Top,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            BackColor = Color.Transparent,
            Margin = new Padding(0)
        };
        obRow.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
        obRow.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        var obTextStack = MakeInnerStack();
        _lblOutageBannerTitle = new Label
        {
            Text = "⚠ Outage Alert Active",
            Font = new Font("Segoe UI", 9.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(0xFC, 0xA5, 0xA5),
            BackColor = Color.Transparent,
            AutoSize = true,
            Dock = DockStyle.Top,
            Margin = new Padding(0, 0, 0, 1)
        };
        _lblOutageBannerSub = new Label
        {
            Text = "Playing universal in-app error sound",
            Font = new Font("Segoe UI", 8.2f),
            ForeColor = Color.FromArgb(0xFE, 0xCA, 0xCA),
            BackColor = Color.Transparent,
            AutoSize = true,
            Dock = DockStyle.Top,
            Margin = new Padding(0)
        };
        AddStackRow(obTextStack, _lblOutageBannerTitle);
        AddStackRow(obTextStack, _lblOutageBannerSub);
        var btnStopBanner = MakePillButton("Stop Alert", Color.FromArgb(0xDC, 0x26, 0x26), Color.FromArgb(0xEF, 0x44, 0x44), Color.White, 92);
        btnStopBanner.BorderColor = Color.FromArgb(0xF8, 0x71, 0x71);
        btnStopBanner.Anchor = AnchorStyles.Right;
        btnStopBanner.Margin = new Padding(8, 0, 0, 0);
        btnStopBanner.Click += (_, _) => _engine.OutageAlert.StopAlertByUser();
        obRow.Controls.Add(obTextStack, 0, 0);
        obRow.Controls.Add(btnStopBanner, 1, 0);
        _outageAlertBanner.Controls.Add(obRow);
        AddStackRow(root, _outageAlertBanner);

        _monitorTabPanel = MakeInnerStack();
        AddStackRow(root, _monitorTabPanel);

        // ============================================================
        // 2. HERO CARD (Score, Grade, Live Speed, 4 Metric Tiles, Actions)
        // ============================================================
        var (heroCard, heroBody) = MakeCardContainer();

        var heroTop = new TableLayoutPanel
        {
            ColumnCount = 3,
            RowCount = 1,
            Dock = DockStyle.Top,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            BackColor = Color.Transparent,
            Margin = new Padding(0, 0, 0, 2)
        };
        heroTop.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        heroTop.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
        heroTop.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));

        _lblScore = new Label
        {
            Text = "--%",
            Font = new Font("Segoe UI", 28f, FontStyle.Bold),
            ForeColor = AccentCyan,
            AutoSize = true,
            Anchor = AnchorStyles.Left,
            Margin = new Padding(0, 0, 10, 0)
        };
        _lblGrade = new Label
        {
            Text = "STARTING",
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            ForeColor = BgRoot,
            BackColor = AccentCyan,
            AutoSize = true,
            Anchor = AnchorStyles.Left,
            Padding = new Padding(9, 4, 9, 4),
            Margin = new Padding(0, 0, 10, 0)
        };
        _lblSpeed = new Label
        {
            Text = "↕ 0",
            Font = new Font("Consolas", 11f, FontStyle.Bold),
            ForeColor = FgPrimary,
            BackColor = BgTile,
            AutoSize = true,
            Anchor = AnchorStyles.Right,
            Padding = new Padding(10, 5, 10, 5),
            Margin = new Padding(0)
        };
        heroTop.Controls.Add(_lblScore, 0, 0);
        heroTop.Controls.Add(_lblGrade, 1, 0);
        heroTop.Controls.Add(_lblSpeed, 2, 0);
        AddStackRow(heroBody, heroTop);

        _lblTargetInfo = new Label
        {
            Text = _prefs.Target,
            Font = new Font("Segoe UI", 8.5f),
            ForeColor = FgMuted,
            AutoSize = true,
            Margin = new Padding(2, 0, 0, 10)
        };
        _quicBlockedRow = new FlowLayoutPanel
        {
            FlowDirection = FlowDirection.LeftToRight,
            WrapContents = false,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            BackColor = Color.Transparent,
            Visible = false,
            Margin = new Padding(0, 0, 0, 4)
        };
        _lblQuicTag = new Label
        {
            Text = "QUIC …",
            Font = new Font("Segoe UI", 8f, FontStyle.Bold),
            ForeColor = AccentCyan,
            BackColor = BgBtn,
            AutoSize = true,
            Cursor = Cursors.Hand,
            Padding = new Padding(6, 2, 6, 2),
            Margin = new Padding(0, 1, 5, 0)
        };
        _lblQuicTag.Click += (_, _) => { using var f = new DiagnosticHelpForm("quic"); f.ShowDialog(this); };
        _btnQuicRefresh = MakePillButton("↻", BgBtn, BgBtnHover, FgMuted, 26);
        _btnQuicRefresh.Height = 22;
        _btnQuicRefresh.Margin = new Padding(0, 0, 5, 0);
        _btnQuicRefresh.Click += (_, _) => TriggerQuicCheck(_engine.CachedTransport, manual: true);
        var btnQuicQ = MakePillButton("?", BgBtn, BgBtnHover, AccentCyan, 24);
        btnQuicQ.Height = 22;
        btnQuicQ.Margin = new Padding(0);
        btnQuicQ.Click += (_, _) => { using var f = new DiagnosticHelpForm("quic"); f.ShowDialog(this); };
        _quicBlockedRow.Controls.Add(_lblQuicTag);
        _quicBlockedRow.Controls.Add(_btnQuicRefresh);
        _quicBlockedRow.Controls.Add(btnQuicQ);
        AddStackRow(heroBody, _quicBlockedRow);
        AddStackRow(heroBody, _lblTargetInfo);

        // 4 Crisp, AutoSize, High-DPI-Safe Metric Tiles
        var metricsGrid = new TableLayoutPanel
        {
            ColumnCount = 4,
            RowCount = 1,
            Dock = DockStyle.Top,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            BackColor = Color.Transparent,
            Margin = new Padding(0, 0, 0, 10)
        };
        for (int i = 0; i < 4; i++) metricsGrid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 25f));
        metricsGrid.Controls.Add(MakeMetricTile("TCPing", AccentCyan, out _lblTcpVal, isFirst: true, isLast: false), 0, 0);
        metricsGrid.Controls.Add(MakeMetricTile("Real Delay", AccentAmber, out _lblRdVal, isFirst: false, isLast: false), 1, 0);
        metricsGrid.Controls.Add(MakeMetricTile("Jitter", FgPrimary, out _lblJitVal, isFirst: false, isLast: false), 2, 0);
        metricsGrid.Controls.Add(MakeMetricTile("Loss", AccentRed, out _lblLossVal, isFirst: false, isLast: true), 3, 0);
        AddStackRow(heroBody, metricsGrid);

        // Action Buttons Row
        var btnRefresh = MakeGridButton("↻ Refresh", BgBtn, AccentCyan);
        btnRefresh.Click += (_, _) => _engine.Refresh();
        _btnPause = MakeGridButton("⏸ Pause", BgBtn, FgPrimary);
        _btnPause.Click += (_, _) => _engine.TogglePause();
        _btnRecordTop = MakeGridButton("● Record", BgBtn, AccentRed);
        _btnRecordTop.Click += (_, _) => _engine.ToggleRecording();
        _actionRow = MakeButtonGrid(btnRefresh, _btnPause, _btnRecordTop);
        _actionRow.Margin = new Padding(0);
        AddStackRow(heroBody, _actionRow);

        AddStackRow(_monitorTabPanel, heroCard);

        // ============================================================
        // 3. LIVE LATENCY CHART CARD
        // ============================================================
        var (chartCard, chartBody) = MakeCardContainer();
        var chartHdr = new Label
        {
            Text = "Live Latency (5-min window)   •   Cyan: TCPing   Amber: RD   Green: 20p window",
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            ForeColor = FgSecondary,
            AutoSize = true,
            Margin = new Padding(0, 0, 0, 8)
        };
        _chart = new SparklineControl
        {
            Dock = DockStyle.Top,
            Height = 165,
            Margin = new Padding(0)
        };
        AddStackRow(chartBody, chartHdr);
        AddStackRow(chartBody, _chart);
        AddStackRow(_monitorTabPanel, chartCard);

        // ============================================================
        // 4. SPEED BURST & EXIT IP CARD
        // ============================================================
        var (toolsCard, toolsWrap) = MakeCardContainer();
        _btnToolsHeader = MakeCollapseHeader("Speed Burst & Exit IP ▸");
        _btnToolsHeader.Click += (_, _) =>
        {
            if (_prefs.IsProMode) return;
            _toolsExpandedInNormal = !_toolsExpandedInNormal;
            _toolsBody.Visible = _toolsExpandedInNormal;
            _btnToolsHeader.Text = _toolsExpandedInNormal ? "Speed Burst & Exit IP ▾" : "Speed Burst & Exit IP ▸";
            ScheduleRelayout(clampWindow: false);
        };
        AddStackRow(toolsWrap, _btnToolsHeader);

        _toolsBody = MakeInnerStack();
        _toolsBody.Margin = new Padding(0, 8, 0, 0);

        var burstRow1 = new List<ModernButton>();
        var burstRow2 = new List<ModernButton>();
        for (int i = 0; i < _burstSizes.Length; i++)
        {
            int mb = _burstSizes[i];
            var b = MakeGridButton($"{mb}MB", BgTile, FgSecondary);
            b.Height = 30;
            b.Click += (_, _) => { _prefs.BurstMb = mb; _prefs.Save(); RefreshConfigButtons(); };
            _burstBtns.Add(b);
            if (i < 4) burstRow1.Add(b); else burstRow2.Add(b);
        }
        var bg1 = MakeButtonGrid(burstRow1.ToArray()); bg1.Margin = new Padding(0, 0, 0, 5);
        AddStackRow(_toolsBody, bg1);
        AddStackRow(_toolsBody, MakeButtonGrid(burstRow2.ToArray()));

        _btnDlBurst = MakeGridButton("↓ Download (3MB)", BgBtn, AccentGreen);
        _btnDlBurst.Click += async (_, _) => await RunDiagAsync(() => NetworkProber.RunDownloadBurstAsync(_prefs.BurstMb), $"Running {_prefs.BurstMb}MB download burst…");
        _btnUlBurst = MakeGridButton("↑ Upload (3MB)", BgBtn, AccentAmber);
        _btnUlBurst.Click += async (_, _) => await RunDiagAsync(() => NetworkProber.RunUploadBurstAsync(_prefs.BurstMb), $"Running {_prefs.BurstMb}MB upload burst…");
        _btnCheckIp = MakeGridButton("🌐 Exit IP", BgBtn, AccentCyan);
        _btnCheckIp.Click += async (_, _) => await RunDiagAsync(() => NetworkProber.CheckPublicIpAndVpnAsync(), "Checking exit IP & Mullvad status…");
        AddStackRow(_toolsBody, MakeButtonGrid(_btnDlBurst, _btnUlBurst, _btnCheckIp));

        var diagBox = new RoundedCard { FillColor = BgTile, BorderColor = BorderSubtle, CornerRadius = 8, Dock = DockStyle.Top, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Padding = new Padding(10, 8, 10, 8), Margin = new Padding(0, 2, 0, 0) };
        _lblDiagOutput = new Label
        {
            Text = "Tap a diagnostic button to run a one-shot test.",
            Font = new Font("Consolas", 8.5f),
            ForeColor = FgSecondary,
            BackColor = BgTile,
            Dock = DockStyle.Top,
            AutoSize = true
        };
        diagBox.Controls.Add(_lblDiagOutput);
        AddStackRow(_toolsBody, diagBox);

        AddStackRow(toolsWrap, _toolsBody);
        AddStackRow(_monitorTabPanel, toolsCard);

        // ============================================================
        // 5. SESSION RECORDER & SAVED LOGS (Advanced, above settings)
        // ============================================================
        var (sessCard, sessBody) = MakeCardContainer();
        _sessionCard = sessCard;
        AddStackRow(sessBody, new Label { Text = "Session Recorder & Logs", Font = new Font("Segoe UI", 10f, FontStyle.Bold), ForeColor = AccentCyan, AutoSize = true, Margin = new Padding(0, 0, 0, 8) });

        var recRow = new TableLayoutPanel { ColumnCount = 2, RowCount = 1, Dock = DockStyle.Top, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, BackColor = Color.Transparent, Margin = new Padding(0, 0, 0, 8) };
        recRow.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        recRow.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
        _btnRecToggle = MakePillButton("● Start Recording", Color.FromArgb(0x7F, 0x1D, 0x1D), Color.FromArgb(0x99, 0x1B, 0x1B), Color.White, 148);
        _btnRecToggle.BorderColor = AccentRed;
        _btnRecToggle.Click += (_, _) => _engine.ToggleRecording();
        _lblRecStatus = new Label { Text = "Idle • Ready to record", Font = new Font("Segoe UI", 9f), ForeColor = FgSecondary, AutoSize = true, Anchor = AnchorStyles.Left, Margin = new Padding(12, 8, 0, 0) };
        recRow.Controls.Add(_btnRecToggle, 0, 0);
        recRow.Controls.Add(_lblRecStatus, 1, 0);
        AddStackRow(sessBody, recRow);

        _savedLogsTable = MakeInnerStack();
        AddStackRow(sessBody, _savedLogsTable);
        AddStackRow(_monitorTabPanel, _sessionCard);

        // ============================================================
        // 6. NORMAL MODE QUICK SETTINGS
        // ============================================================
        var (normCard, normBody) = MakeCardContainer();
        _normalCard = normCard;
        AddStackRow(normBody, new Label { Text = "Quick Settings", Font = new Font("Segoe UI", 10f, FontStyle.Bold), ForeColor = AccentGreen, AutoSize = true, Margin = new Padding(0, 0, 0, 6) });

        AddStackRow(normBody, MakeFieldLabel("Show Speed in Tray Tooltip"));
        _btnNormSpdOn = MakeGridButton("On", BgTile, FgSecondary);
        _btnNormSpdOn.Click += (_, _) => { _prefs.SetSpeedEnabled(true); _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnNormSpdOff = MakeGridButton("Off", BgTile, FgSecondary);
        _btnNormSpdOff.Click += (_, _) => { _prefs.SetSpeedEnabled(false); _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        AddStackRow(normBody, MakeButtonGrid(_btnNormSpdOn, _btnNormSpdOff));

        AddStackRow(normBody, MakeFieldLabel("Start with Windows (minimized to tray)"));
        _btnNormBootOn = MakeGridButton("On", BgTile, FgSecondary);
        _btnNormBootOn.Click += (_, _) => SetStartWithWindows(true);
        _btnNormBootOff = MakeGridButton("Off", BgTile, FgSecondary);
        _btnNormBootOff.Click += (_, _) => SetStartWithWindows(false);
        AddStackRow(normBody, MakeButtonGrid(_btnNormBootOn, _btnNormBootOff));

        _lblNormOutageTitle = MakeFieldLabel("Outage Alert (0% for 1m)");
        AddStackRow(normBody, _lblNormOutageTitle);
        AddStackRow(normBody, new Label
        {
            Text = "Plays universal in-app error sound (no buzz, no system sound). Skips paused, warmup & No Network.",
            Font = new Font("Segoe UI", 8f),
            ForeColor = FgMuted,
            AutoSize = true,
            Margin = new Padding(0, 0, 0, 5)
        });
        _btnNormOutageOn = MakeGridButton("On", BgTile, FgSecondary);
        _btnNormOutageOn.Click += (_, _) => { _prefs.OutageAlertEnabled = true; _prefs.Save(); _engine.OutageAlert.OnSettingsChanged(); RefreshConfigButtons(); };
        _btnNormOutageOff = MakeGridButton("Off", BgTile, FgSecondary);
        _btnNormOutageOff.Click += (_, _) => { _prefs.OutageAlertEnabled = false; _prefs.Save(); _engine.OutageAlert.OnSettingsChanged(); RefreshConfigButtons(); };
        AddStackRow(normBody, MakeButtonGrid(_btnNormOutageOn, _btnNormOutageOff));

        AddStackRow(normBody, MakeFieldLabel("Trigger Threshold"));
        _normOutageThBtns.Clear();
        foreach (int th in AppPrefs.OutageThresholds)
        {
            int cap = th;
            var b = MakeGridButton(OutageAlertManager.FormatThresholdLabel(cap), BgTile, FgSecondary);
            b.Click += (_, _) => { _prefs.OutageAlertThreshold = cap; _prefs.Save(); _engine.OutageAlert.OnSettingsChanged(); RefreshConfigButtons(); };
            _normOutageThBtns.Add(b);
        }
        AddStackRow(normBody, MakeButtonGrid(_normOutageThBtns.ToArray()));

        AddStackRow(normBody, MakeFieldLabel("Hold Duration"));
        _normOutageDurBtns.Clear();
        foreach (int dur in AppPrefs.OutageDurationsSec)
        {
            int cap = dur;
            var b = MakeGridButton(OutageAlertManager.FormatDurationLabel(cap), BgTile, FgSecondary);
            b.Click += (_, _) => { _prefs.OutageAlertDurationSec = cap; _prefs.Save(); _engine.OutageAlert.OnSettingsChanged(); RefreshConfigButtons(); };
            _normOutageDurBtns.Add(b);
        }
        AddStackRow(normBody, MakeButtonGrid(_normOutageDurBtns.ToArray()));

        var btnNormTestAlert = MakeGridButton("🔔 Test Alert", BgBtn, AccentAmber);
        btnNormTestAlert.Margin = new Padding(0, 0, 0, 8);
        btnNormTestAlert.Click += (_, _) => _engine.OutageAlert.TriggerTestAlert();
        AddStackRow(normBody, btnNormTestAlert);

        var btnNormReset = MakeGridButton("↺ Reset to Defaults", BgBtn, AccentAmber);
        btnNormReset.Margin = new Padding(0, 4, 0, 0);
        btnNormReset.Click += (_, _) => ConfirmResetDefaults();
        AddStackRow(normBody, btnNormReset);
        AddStackRow(_monitorTabPanel, _normalCard);

        // ============================================================
        // 7. ADVANCED SETTINGS — 3 COLLAPSIBLE CARDS (ALL COLLAPSED)
        // ============================================================
        _proGroup = MakeInnerStack();

        // Card 1: Probing & Target
        var (probeCard, probeBody) = MakeCollapsibleCard("Probing & Target");
        AddStackRow(probeBody, MakeFieldLabel("Target IP or Domain (:port optional)"));

        var tgtRow = new TableLayoutPanel { ColumnCount = 2, RowCount = 1, Dock = DockStyle.Top, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, BackColor = Color.Transparent, Margin = new Padding(0, 0, 0, 6) };
        tgtRow.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
        tgtRow.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        var txtWrap = new RoundedCard { FillColor = BgTile, BorderColor = BorderSubtle, CornerRadius = 8, Dock = DockStyle.Fill, Padding = new Padding(8, 6, 8, 6), Margin = new Padding(0, 0, 8, 0), Height = 34, MinimumSize = new Size(0, 34) };
        _txtTarget = new TextBox { Text = _prefs.Target, Dock = DockStyle.Fill, BackColor = BgTile, ForeColor = FgPrimary, BorderStyle = BorderStyle.None, Font = new Font("Segoe UI", 9.5f) };
        txtWrap.Controls.Add(_txtTarget);
        var btnApplyTgt = MakePillButton("Apply", BgActive, BgActiveHover, Color.White, 78);
        btnApplyTgt.BorderColor = AccentCyan;
        btnApplyTgt.Click += (_, _) => ApplyTarget(_txtTarget.Text);
        tgtRow.Controls.Add(txtWrap, 0, 0);
        tgtRow.Controls.Add(btnApplyTgt, 1, 0);
        AddStackRow(probeBody, tgtRow);

        // Preset buttons (2 clean rows of 3)
        var pRow1 = new List<ModernButton>();
        var pRow2 = new List<ModernButton>();
        for (int i = 0; i < AppPrefs.DefaultPresets.Length; i++)
        {
            string p = AppPrefs.DefaultPresets[i];
            var chip = MakeGridButton(p.Replace(":443", ""), BgTile, FgSecondary);
            chip.Height = 28;
            chip.Font = new Font("Segoe UI", 8f, FontStyle.Bold);
            chip.Click += (_, _) => { _txtTarget.Text = p; ApplyTarget(p); };
            if (i < 3) pRow1.Add(chip); else pRow2.Add(chip);
        }
        var pg1 = MakeButtonGrid(pRow1.ToArray()); pg1.Margin = new Padding(0, 0, 0, 5);
        AddStackRow(probeBody, pg1);
        AddStackRow(probeBody, MakeButtonGrid(pRow2.ToArray()));

        _customTargetsTable = MakeInnerStack();
        _customTargetsTable.Margin = new Padding(0, 0, 0, 4);
        AddStackRow(probeBody, _customTargetsTable);
        RebuildCustomTargetChips();

        var btnCompare = MakeGridButton("Compare 4 Targets (Cloudflare • Google • Mullvad • GitHub)", BgBtn, AccentCyan);
        btnCompare.Margin = new Padding(0, 0, 0, 6);
        btnCompare.Click += (_, _) => ShowMultiTargetCheckDialog();
        AddStackRow(probeBody, btnCompare);

        AddStackRow(probeBody, MakeFieldLabel("Measurement Mode"));
        _btnModeFull = MakeGridButton("TCPing + Real Delay (HTTPS)", BgTile, FgSecondary);
        _btnModeFull.Click += (_, _) => { _prefs.Mode = AppPrefs.MODE_FULL_HTTPS; _prefs.Save(); RefreshConfigButtons(); _engine.ReloadConfig(); };
        _btnModeTcp = MakeGridButton("TCPing Only", BgTile, FgSecondary);
        _btnModeTcp.Click += (_, _) => { _prefs.Mode = AppPrefs.MODE_TCP_ONLY; _prefs.Save(); RefreshConfigButtons(); _engine.ReloadConfig(); };
        AddStackRow(probeBody, MakeButtonGrid(_btnModeFull, _btnModeTcp));

        AddStackRow(probeBody, MakeFieldLabel("Steady Probe Interval"));
        var intRowBtns = new List<ModernButton>();
        foreach (int sec in _intervals)
        {
            var b = MakeGridButton($"{sec}s", BgTile, FgSecondary);
            b.Click += (_, _) => { _prefs.IntervalSec = sec; _prefs.Save(); RefreshConfigButtons(); _engine.ReloadConfig(); };
            _intervalBtns.Add(b);
            intRowBtns.Add(b);
        }
        var intGrid = MakeButtonGrid(intRowBtns.ToArray()); intGrid.Margin = new Padding(0);
        AddStackRow(probeBody, intGrid);
        AddStackRow(_proGroup, probeCard);

        // Card 2: Tray & Display
        var (dispCard, dispBody) = MakeCollapsibleCard("Tray & Display");
        AddStackRow(dispBody, MakeFieldLabel("System Tray Icon"));
        _btnIconScore = MakeGridButton("Health %", BgTile, FgSecondary);
        _btnIconScore.Click += (_, _) => { _prefs.IconMode = AppPrefs.ICON_SCORE; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnIconRd = MakeGridButton("RD ms", BgTile, FgSecondary);
        _btnIconRd.Click += (_, _) => { _prefs.IconMode = AppPrefs.ICON_REAL_MS; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnIconTcp = MakeGridButton("TCP ms", BgTile, FgSecondary);
        _btnIconTcp.Click += (_, _) => { _prefs.IconMode = AppPrefs.ICON_TCP_MS; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        AddStackRow(dispBody, MakeButtonGrid(_btnIconScore, _btnIconRd, _btnIconTcp));

        AddStackRow(dispBody, MakeFieldLabel("Metrics Shown in Tray Tooltip"));
        _btnShowTcp = MakeGridButton("TCP", BgTile, FgSecondary);
        _btnShowTcp.Click += (_, _) => { _prefs.ProShowTcp = !_prefs.ProShowTcp; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnShowRd = MakeGridButton("RD", BgTile, FgSecondary);
        _btnShowRd.Click += (_, _) => { _prefs.ProShowRd = !_prefs.ProShowRd; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnShowJit = MakeGridButton("Jitter", BgTile, FgSecondary);
        _btnShowJit.Click += (_, _) => { _prefs.ProShowJitter = !_prefs.ProShowJitter; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnShowLoss = MakeGridButton("Loss", BgTile, FgSecondary);
        _btnShowLoss.Click += (_, _) => { _prefs.ProShowLoss = !_prefs.ProShowLoss; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        AddStackRow(dispBody, MakeButtonGrid(_btnShowTcp, _btnShowRd, _btnShowJit, _btnShowLoss));

        AddStackRow(dispBody, MakeFieldLabel("Metrics Averaging"));
        _btnMetAvg1 = MakeGridButton("Instant", BgTile, FgSecondary);
        _btnMetAvg1.Click += (_, _) => { _prefs.MetricAvgCount = 1; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnMetAvg2 = MakeGridButton("2-probe", BgTile, FgSecondary);
        _btnMetAvg2.Click += (_, _) => { _prefs.MetricAvgCount = 2; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnMetAvg3 = MakeGridButton("3-probe", BgTile, FgSecondary);
        _btnMetAvg3.Click += (_, _) => { _prefs.MetricAvgCount = 3; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        AddStackRow(dispBody, MakeButtonGrid(_btnMetAvg1, _btnMetAvg2, _btnMetAvg3));

        AddStackRow(dispBody, MakeFieldLabel("Speed Display (Bytes/sec)"));
        _btnSpdTot = MakeGridButton("Total ↕", BgTile, FgSecondary);
        _btnSpdTot.Click += (_, _) => { _prefs.SpeedMode = AppPrefs.SPEED_TOTAL; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnSpdSep = MakeGridButton("Separate ↓↑", BgTile, FgSecondary);
        _btnSpdSep.Click += (_, _) => { _prefs.SpeedMode = AppPrefs.SPEED_SEPARATE; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnSpdOff = MakeGridButton("Off", BgTile, FgSecondary);
        _btnSpdOff.Click += (_, _) => { _prefs.SpeedMode = AppPrefs.SPEED_OFF; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        AddStackRow(dispBody, MakeButtonGrid(_btnSpdTot, _btnSpdSep, _btnSpdOff));

        AddStackRow(dispBody, MakeFieldLabel("Speed Averaging"));
        _btnSpdAvg1 = MakeGridButton("Instant", BgTile, FgSecondary);
        _btnSpdAvg1.Click += (_, _) => { _prefs.SpeedAvgSec = 1; _prefs.Save(); RefreshConfigButtons(); };
        _btnSpdAvg2 = MakeGridButton("2s", BgTile, FgSecondary);
        _btnSpdAvg2.Click += (_, _) => { _prefs.SpeedAvgSec = 2; _prefs.Save(); RefreshConfigButtons(); };
        _btnSpdAvg3 = MakeGridButton("3s", BgTile, FgSecondary);
        _btnSpdAvg3.Click += (_, _) => { _prefs.SpeedAvgSec = 3; _prefs.Save(); RefreshConfigButtons(); };
        var saGrid = MakeButtonGrid(_btnSpdAvg1, _btnSpdAvg2, _btnSpdAvg3); saGrid.Margin = new Padding(0);
        AddStackRow(dispBody, saGrid);
        AddStackRow(_proGroup, dispCard);

        // Card 3: Behavior & Startup
        var (behCard, behBody) = MakeCollapsibleCard("Behavior & Startup");
        AddStackRow(behBody, MakeFieldLabel("Auto-Refresh on Network / VPN Change"));
        _btnAutoRefOn = MakeGridButton("On", BgTile, FgSecondary);
        _btnAutoRefOn.Click += (_, _) => { _prefs.AutoRefreshNetwork = true; _prefs.Save(); RefreshConfigButtons(); };
        _btnAutoRefOff = MakeGridButton("Off", BgTile, FgSecondary);
        _btnAutoRefOff.Click += (_, _) => { _prefs.AutoRefreshNetwork = false; _prefs.Save(); RefreshConfigButtons(); };
        AddStackRow(behBody, MakeButtonGrid(_btnAutoRefOn, _btnAutoRefOff));

        AddStackRow(behBody, MakeFieldLabel("Start with Windows (minimized to tray)"));
        _btnBootOn = MakeGridButton("On", BgTile, FgSecondary);
        _btnBootOn.Click += (_, _) => SetStartWithWindows(true);
        _btnBootOff = MakeGridButton("Off", BgTile, FgSecondary);
        _btnBootOff.Click += (_, _) => SetStartWithWindows(false);
        AddStackRow(behBody, MakeButtonGrid(_btnBootOn, _btnBootOff));

        _lblProOutageTitle = MakeFieldLabel("Outage Alert (0% for 1m)");
        AddStackRow(behBody, _lblProOutageTitle);
        AddStackRow(behBody, new Label
        {
            Text = "Plays universal in-app error sound (no buzz, no system sound). Skips paused, warmup & No Network.",
            Font = new Font("Segoe UI", 8f),
            ForeColor = FgMuted,
            AutoSize = true,
            Margin = new Padding(0, 0, 0, 5)
        });
        _btnProOutageOn = MakeGridButton("On", BgTile, FgSecondary);
        _btnProOutageOn.Click += (_, _) => { _prefs.OutageAlertEnabled = true; _prefs.Save(); _engine.OutageAlert.OnSettingsChanged(); RefreshConfigButtons(); };
        _btnProOutageOff = MakeGridButton("Off", BgTile, FgSecondary);
        _btnProOutageOff.Click += (_, _) => { _prefs.OutageAlertEnabled = false; _prefs.Save(); _engine.OutageAlert.OnSettingsChanged(); RefreshConfigButtons(); };
        AddStackRow(behBody, MakeButtonGrid(_btnProOutageOn, _btnProOutageOff));

        AddStackRow(behBody, MakeFieldLabel("Trigger Threshold"));
        _proOutageThBtns.Clear();
        foreach (int th in AppPrefs.OutageThresholds)
        {
            int cap = th;
            var b = MakeGridButton(OutageAlertManager.FormatThresholdLabel(cap), BgTile, FgSecondary);
            b.Click += (_, _) => { _prefs.OutageAlertThreshold = cap; _prefs.Save(); _engine.OutageAlert.OnSettingsChanged(); RefreshConfigButtons(); };
            _proOutageThBtns.Add(b);
        }
        AddStackRow(behBody, MakeButtonGrid(_proOutageThBtns.ToArray()));

        AddStackRow(behBody, MakeFieldLabel("Hold Duration"));
        _proOutageDurBtns.Clear();
        foreach (int dur in AppPrefs.OutageDurationsSec)
        {
            int cap = dur;
            var b = MakeGridButton(OutageAlertManager.FormatDurationLabel(cap), BgTile, FgSecondary);
            b.Click += (_, _) => { _prefs.OutageAlertDurationSec = cap; _prefs.Save(); _engine.OutageAlert.OnSettingsChanged(); RefreshConfigButtons(); };
            _proOutageDurBtns.Add(b);
        }
        AddStackRow(behBody, MakeButtonGrid(_proOutageDurBtns.ToArray()));

        var btnProTestAlert = MakeGridButton("🔔 Test Alert", BgBtn, AccentAmber);
        btnProTestAlert.Margin = new Padding(0, 0, 0, 8);
        btnProTestAlert.Click += (_, _) => _engine.OutageAlert.TriggerTestAlert();
        AddStackRow(behBody, btnProTestAlert);

        var btnProReset = MakeGridButton("↺ Reset to Defaults", BgBtn, AccentAmber);
        btnProReset.Margin = new Padding(0, 4, 0, 0);
        btnProReset.Click += (_, _) => ConfirmResetDefaults();
        AddStackRow(behBody, btnProReset);
        AddStackRow(_proGroup, behCard);

        AddStackRow(_monitorTabPanel, _proGroup);

        _diagnosticsTabPanel = MakeInnerStack();
        _diagnosticsTabPanel.Visible = false;
        BuildDiagnosticsTabUi(_diagnosticsTabPanel);
        AddStackRow(root, _diagnosticsTabPanel);
        SwitchMainTab(false);

        // ============================================================
        // 8. FOOTER
        // ============================================================
        var footer = new TableLayoutPanel
        {
            ColumnCount = 3,
            RowCount = 1,
            Dock = DockStyle.Top,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            BackColor = BgRoot,
            Margin = new Padding(2, 4, 2, 8)
        };
        footer.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
        footer.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        footer.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));

        var lblVer = new Label { Text = $"NetPulse v{_versionName} • Open Source", Font = new Font("Segoe UI", 8.5f), ForeColor = FgMuted, AutoSize = true, Anchor = AnchorStyles.Left };
        var lnkRepo = new LinkLabel { Text = "GitHub", Font = new Font("Segoe UI", 8.5f), LinkColor = AccentCyan, ActiveLinkColor = AccentGreen, AutoSize = true, Anchor = AnchorStyles.Right, Margin = new Padding(0, 0, 14, 0) };
        lnkRepo.LinkClicked += (_, _) => OpenUrl(UpdateChecker.RepoPage);
        var lnkUpd = new LinkLabel { Text = "Check for Updates", Font = new Font("Segoe UI", 8.5f, FontStyle.Bold), LinkColor = AccentGreen, ActiveLinkColor = AccentCyan, AutoSize = true, Anchor = AnchorStyles.Right };
        lnkUpd.LinkClicked += async (_, _) => await CheckUpdatesInteractiveAsync();

        footer.Controls.Add(lblVer, 0, 0);
        footer.Controls.Add(lnkRepo, 1, 0);
        footer.Controls.Add(lnkUpd, 2, 0);
        AddStackRow(root, footer);
    }

    private void ApplyTarget(string raw)
    {
        string clean = (raw ?? "").Trim();
        if (string.IsNullOrEmpty(clean)) clean = "cp.cloudflare.com:443";
        _prefs.Target = clean;
        _prefs.AddCustomTarget(clean);
        _prefs.Save();
        _txtTarget.Text = clean;
        _lblTargetInfo.Text = clean;
        RebuildCustomTargetChips();
        _engine.ReloadConfig();
    }

    private void RebuildCustomTargetChips()
    {
        if (_customTargetsTable == null) return;
        _customTargetsTable.SuspendLayout();
        var oldControls = _customTargetsTable.Controls.Cast<Control>().ToList();
        _customTargetsTable.Controls.Clear();
        foreach (var c in oldControls) c.Dispose();
        _customTargetsTable.RowStyles.Clear();
        _customTargetsTable.RowCount = 0;

        if (_prefs.CustomTargets.Count == 0)
        {
            _customTargetsTable.Visible = false;
            _customTargetsTable.ResumeLayout();
            return;
        }

        _customTargetsTable.Visible = true;
        AddStackRow(_customTargetsTable, MakeFieldLabel("Saved Custom Targets"));
        for (int i = 0; i < _prefs.CustomTargets.Count; i += 3)
        {
            var rowBtns = new List<ModernButton>();
            for (int j = i; j < Math.Min(i + 3, _prefs.CustomTargets.Count); j++)
            {
                string custom = _prefs.CustomTargets[j];
                bool selected = custom.Equals(_prefs.Target, StringComparison.OrdinalIgnoreCase);
                var chip = MakeGridButton(custom, selected ? BgActive : BgTile, selected ? Color.White : FgSecondary);
                chip.BorderColor = selected ? AccentCyan : BorderSubtle;
                chip.Height = 28;
                chip.Font = new Font("Segoe UI", 8f, FontStyle.Bold);
                chip.Click += (_, _) => { _txtTarget.Text = custom; ApplyTarget(custom); };
                rowBtns.Add(chip);
            }
            var grid = MakeButtonGrid(rowBtns.ToArray());
            grid.Margin = new Padding(0, 0, 0, 5);
            AddStackRow(_customTargetsTable, grid);
        }
        DpiLayout.ApplyTree(_customTargetsTable, _appliedDpiScale);
        _customTargetsTable.ResumeLayout(true);
        ScheduleRelayout(clampWindow: false);
    }

    private void SetStartWithWindows(bool enabled)
    {
        _prefs.StartWithWindows = enabled;
        _prefs.Save();
        _prefs.ApplyStartupRegistry();
        RefreshConfigButtons();
    }

    private void ConfirmResetDefaults()
    {
        var r = MessageBox.Show(this, "Reset all monitoring, display, and target settings to defaults?", "Reset to Defaults", MessageBoxButtons.YesNo, MessageBoxIcon.Question);
        if (r == DialogResult.Yes)
        {
            _prefs.ResetToDefaults();
            _engine.OutageAlert.OnSettingsChanged();
            _txtTarget.Text = _prefs.Target;
            RefreshConfigButtons();
            _engine.ReloadConfig();
        }
    }

    private void UpdateLiveUi()
    {
        var (latest, history) = _engine.GetSnapshot();
        int phase = _engine.WarmupPhase;
        bool paused = _engine.IsPaused;
        bool offline = _engine.IsNoNetwork;

        _lblTransport.Text = _engine.CachedTransport;
        MaybeCheckQuicStatus(_engine.CachedTransport, !paused && !offline && latest is { QualityScore: > 0 });
        _btnPause.Text = paused ? "▶ Resume" : "⏸ Pause";
        _miPause.Text = paused ? "Resume" : "Pause";
        _miRecord.Text = SessionRecorder.IsRecording ? "Stop Rec" : "Record";
        _btnRecordTop.Text = SessionRecorder.IsRecording ? "■ Stop Rec" : "● Record";

        long rx = _engine.CurrentRxBps;
        long tx = _engine.CurrentTxBps;
        if (_prefs.SpeedMode == AppPrefs.SPEED_SEPARATE)
            _lblSpeed.Text = $"↓{ProbeResult.FormatCleanSpeed(rx)}  ↑{ProbeResult.FormatCleanSpeed(tx)}";
        else
            _lblSpeed.Text = $"↕ {ProbeResult.FormatCleanSpeed(rx + tx)}";

        if (paused)
        {
            _lblScore.Text = "--%"; _lblScore.ForeColor = FgSecondary;
            _lblGrade.Text = "PAUSED"; _lblGrade.BackColor = FgSecondary;
            _lblTcpVal.Text = "--"; _lblRdVal.Text = "--"; _lblJitVal.Text = "--"; _lblLossVal.Text = "--";
        }
        else if (offline)
        {
            _lblScore.Text = "0%"; _lblScore.ForeColor = FgMuted;
            _lblGrade.Text = "NO INTERNET"; _lblGrade.BackColor = FgMuted;
            _lblTcpVal.Text = "--"; _lblRdVal.Text = "--"; _lblJitVal.Text = "--"; _lblLossVal.Text = "100%";
        }
        else if (phase == MonitorEngine.PhaseCalculating || latest == null)
        {
            int sec = Math.Max(1, _engine.CalcSecondsLeft);
            _lblScore.Text = "--%"; _lblScore.ForeColor = AccentCyan;
            _lblGrade.Text = $"CALCULATING {sec}…"; _lblGrade.BackColor = AccentCyan;
            _lblTcpVal.Text = "…"; _lblRdVal.Text = "…"; _lblJitVal.Text = "…"; _lblLossVal.Text = "…";
        }
        else
        {
            int mAvg = _prefs.MetricAvgCount;
            int sc = latest.NotifScore(mAvg);
            int tcp = latest.NotifTcpMs(mAvg);
            int rd = latest.NotifRealMs(mAvg);
            int jit = latest.NotifJitterMs(mAvg);
            Color col = TrayIconRenderer.ScoreColor(sc, latest.QualityGrade);

            _lblScore.Text = $"{sc}%"; _lblScore.ForeColor = col;
            _lblGrade.Text = phase == MonitorEngine.PhaseNormalising ? $"NORMALISING • {latest.QualityGrade}" : latest.QualityGrade;
            _lblGrade.BackColor = col;
            _lblTargetInfo.Text = string.IsNullOrEmpty(latest.ResolvedIp) ? latest.TargetDisplay : $"{latest.TargetDisplay} ({latest.ResolvedIp})";
            _lblTcpVal.Text = tcp > 0 ? $"{tcp} ms" : "FAIL";
            _lblRdVal.Text = latest.RealAttempted ? (rd > 0 ? $"{rd} ms" : "FAIL") : "OFF";
            _lblJitVal.Text = $"{jit} ms";
            _lblLossVal.Text = $"{latest.LossPercent}%";
        }

        _chart.SetSamples(history);

        Icon newIcon = _trayRenderer.Render(latest, _engine, _prefs);
        if (!ReferenceEquals(_trayIcon.Icon, newIcon))
        {
            _trayIcon.Icon = newIcon;
            Icon = newIcon;
        }
        _trayIcon.Text = BuildTrayTooltip(latest);
    }

    private string BuildTrayTooltip(ProbeResult? res)
    {
        string rec = SessionRecorder.IsRecording ? " [REC]" : "";
        if (_engine.IsPaused) return $"NetPulse — Paused{rec}";
        if (_engine.IsNoNetwork) return $"NetPulse — No Internet{rec}";
        if (_engine.WarmupPhase == MonitorEngine.PhaseCalculating || res == null)
            return $"NetPulse — Calculating…{rec}";

        int mAvg = _prefs.MetricAvgCount;
        int sc = res.NotifScore(mAvg);
        long rx = _engine.CurrentRxBps;
        long tx = _engine.CurrentTxBps;
        string spd;
        if (!_prefs.IsSpeedEnabled)
            spd = "";
        else if (!_prefs.IsProMode || _prefs.SpeedMode == AppPrefs.SPEED_TOTAL)
            spd = $" ↕{ProbeResult.FormatCleanSpeed(rx + tx)}";
        else
            spd = $" ↓{ProbeResult.FormatCleanSpeed(rx)} ↑{ProbeResult.FormatCleanSpeed(tx)}";

        if (!_prefs.IsProMode)
        {
            string tip = $"NetPulse {sc}%{spd}{rec}";
            return tip.Length > 63 ? tip[..63] : tip;
        }

        var parts = new List<string> { $"{sc}%" };
        if (_prefs.ProShowTcp) parts.Add($"T:{(res.NotifTcpMs(mAvg) > 0 ? res.NotifTcpMs(mAvg) + "ms" : "ERR")}");
        if (_prefs.ProShowRd && res.RealAttempted) parts.Add($"RD:{(res.NotifRealMs(mAvg) > 0 ? res.NotifRealMs(mAvg) + "ms" : "ERR")}");
        if (_prefs.ProShowJitter) parts.Add($"J:{res.NotifJitterMs(mAvg)}ms");
        if (_prefs.ProShowLoss) parts.Add($"L:{res.LossPercent}%");
        string full = string.Join(" ", parts) + spd + rec;
        return full.Length > 63 ? full[..63] : full;
    }

    private void UpdateRecorderUi()
    {
        if (SessionRecorder.IsRecording)
        {
            long elapsed = Math.Max(0, (DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - SessionRecorder.StartTimeMs) / 1000L);
            string dur = $"{elapsed / 60:D2}:{elapsed % 60:D2}";
            _btnTopRecBadge.Text = $"● REC {dur}";
            _btnTopRecBadge.Visible = true;
            _btnRecToggle.Text = "■ Stop Recording";
            _lblRecStatus.Text = $"Recording {dur} • {SessionRecorder.ActiveSampleCount} samples";
            _lblRecStatus.ForeColor = AccentRed;
        }
        else
        {
            _btnTopRecBadge.Visible = false;
            _btnRecToggle.Text = "● Start Recording";
            _lblRecStatus.Text = "Idle • Ready to record";
            _lblRecStatus.ForeColor = FgSecondary;
        }
    }

    private void RebuildSavedLogs()
    {
        _savedLogsTable.SuspendLayout();
        var oldControls = _savedLogsTable.Controls.Cast<Control>().ToList();
        _savedLogsTable.Controls.Clear();
        foreach (var c in oldControls) c.Dispose();
        _savedLogsTable.RowStyles.Clear();
        _savedLogsTable.RowCount = 0;

        var logs = SessionRecorder.LoadLogs();
        if (logs.Count == 0)
        {
            AddStackRow(_savedLogsTable, new Label { Text = "No saved recordings yet. Tap Start Recording to log a session.", Font = new Font("Segoe UI", 8.5f), ForeColor = FgMuted, AutoSize = true });
            DpiLayout.ApplyTree(_savedLogsTable, _appliedDpiScale);
            _savedLogsTable.ResumeLayout(true);
            ScheduleRelayout(clampWindow: false);
            return;
        }

        foreach (var log in logs)
        {
            var itemCard = new RoundedCard { FillColor = BgTile, BorderColor = BorderSubtle, CornerRadius = 9, Dock = DockStyle.Top, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Padding = new Padding(10), Margin = new Padding(0, 0, 0, 8) };
            var inner = MakeInnerStack();

            string title = string.IsNullOrEmpty(log.Label)
                ? $"{SessionRecorder.FormatLocalDateTime(log.StartTimeMs)}  ({SessionRecorder.FormatDuration(log.DurationSec)})"
                : $"{log.Label}  •  {SessionRecorder.FormatLocalDateTime(log.StartTimeMs)} ({SessionRecorder.FormatDuration(log.DurationSec)})";
            AddStackRow(inner, new Label { Text = title, Font = new Font("Segoe UI", 9f, FontStyle.Bold), ForeColor = string.IsNullOrEmpty(log.Label) ? FgPrimary : AccentCyan, AutoSize = true, Margin = new Padding(0, 0, 0, 2) });

            AddStackRow(inner, new Label
            {
                Text = $"Score {log.AvgScore}%  •  RD {(log.AvgRealMs > 0 ? log.AvgRealMs + "ms" : "--")}{(log.P95RealMs > 0 ? $" (P95 {log.P95RealMs})" : "")}  •  TCP {(log.AvgTcpMs > 0 ? log.AvgTcpMs + "ms" : "--")}  •  Loss {log.AvgLossPct}%",
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = FgSecondary,
                AutoSize = true,
                Margin = new Padding(0, 0, 0, 8)
            });

            var bDet = MakeGridButton("Details", BgBtn, AccentCyan); bDet.Height = 28;
            bDet.Click += (_, _) => ShowSessionSummaryDialog(log);
            var bExp = MakeGridButton("Export .md", BgBtn, AccentGreen); bExp.Height = 28;
            bExp.Click += (_, _) => ExportLog(log);
            var bDel = MakeGridButton("Delete", BgBtn, AccentRed); bDel.Height = 28;
            bDel.Click += (_, _) => { SessionRecorder.DeleteLog(log.Id); RebuildSavedLogs(); };
            var actGrid = MakeButtonGrid(bDet, bExp, bDel);
            actGrid.Margin = new Padding(0);
            AddStackRow(inner, actGrid);

            itemCard.Controls.Add(inner);
            AddStackRow(_savedLogsTable, itemCard);
        }
        DpiLayout.ApplyTree(_savedLogsTable, _appliedDpiScale);
        _savedLogsTable.ResumeLayout(true);
        ScheduleRelayout(clampWindow: false);
    }

    private void ExportLog(SessionRecorder.SessionLog log)
    {
        try
        {
            string saved = SessionRecorder.ExportMarkdownToDownloads(log);
            MessageBox.Show(this, $"Exported successfully to:\n{saved}", "Exported .md", MessageBoxButtons.OK, MessageBoxIcon.Information);
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, $"Export failed: {ex.Message}", "Error", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }

    private void ShowSessionSummaryDialog(SessionRecorder.SessionLog log)
    {
        using var dlg = new Form
        {
            Text = "Recording Summary",
            AutoScaleMode = AutoScaleMode.None,
            AutoScroll = true,
            Size = new Size(DpiLayout.S(470, _appliedDpiScale), DpiLayout.S(355, _appliedDpiScale)),
            StartPosition = FormStartPosition.CenterParent,
            FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false,
            MinimizeBox = false,
            BackColor = BgRoot,
            ForeColor = FgPrimary,
            Font = new Font("Segoe UI", 9.5f),
            Padding = new Padding(16)
        };
        dlg.Shown += (_, _) =>
        {
            try { int d = 1; DwmSetWindowAttribute(dlg.Handle, 20, ref d, sizeof(int)); } catch { }
            DpiLayout.ClampFormToWorkingArea(dlg, 470, 355, _appliedDpiScale);
            if (dlg.Controls.Count > 0)
                DpiLayout.RefreshWrappedLabels(dlg.Controls[0], Math.Max(DpiLayout.S(220, _appliedDpiScale), dlg.ClientSize.Width - dlg.Padding.Horizontal - DpiLayout.S(12, _appliedDpiScale)));
        };

        var body = MakeInnerStack();
        AddStackRow(body, new Label { Text = $"Avg Score: {log.AvgScore}%   ({SessionRecorder.FormatDuration(log.DurationSec)}, {log.SampleCount} samples)", Font = new Font("Segoe UI", 12f, FontStyle.Bold), ForeColor = AccentGreen, AutoSize = true });
        AddStackRow(body, new Label { Text = $"{SessionRecorder.FormatLocalDateTime(log.StartTimeMs)} → {SessionRecorder.FormatLocalTime(log.EndTimeMs)}  •  {log.TimezoneLabel}", Font = new Font("Segoe UI", 8.5f), ForeColor = FgMuted, AutoSize = true, Margin = new Padding(0, 2, 0, 10) });

        string rdRange = log.AvgRealMs > 0 ? $"{log.AvgRealMs}ms  (min {log.MinRealMs} / p95 {log.P95RealMs} / max {log.MaxRealMs})" : "--";
        string tcpRange = log.AvgTcpMs > 0 ? $"{log.AvgTcpMs}ms  (min {log.MinTcpMs} / p95 {log.P95TcpMs} / max {log.MaxTcpMs})" : "--";
        var statBox = new RoundedCard { FillColor = BgCard, BorderColor = BorderSubtle, CornerRadius = 10, Dock = DockStyle.Top, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Padding = new Padding(12), Margin = new Padding(0, 0, 0, 12) };
        statBox.Controls.Add(new Label
        {
            Text = $"RD:    {rdRange}\nTCP:   {tcpRange}\nJit:   {log.AvgJitterMs} ms   |   Loss: {log.AvgLossPct}%",
            Font = new Font("Consolas", 9f),
            ForeColor = FgPrimary,
            BackColor = BgCard,
            Dock = DockStyle.Top,
            AutoSize = true
        });
        AddStackRow(body, statBox);

        AddStackRow(body, MakeFieldLabel("Optional Label / Note"));
        var lblWrap = new RoundedCard { FillColor = BgCard, BorderColor = BorderSubtle, CornerRadius = 8, Dock = DockStyle.Top, Padding = new Padding(10, 7, 10, 7), Margin = new Padding(0, 0, 0, 14), Height = 36 };
        var txtLabel = new TextBox { Text = log.Label, PlaceholderText = "e.g. Home Fiber + Mullvad DE", Dock = DockStyle.Fill, BackColor = BgCard, ForeColor = FgPrimary, BorderStyle = BorderStyle.None };
        lblWrap.Controls.Add(txtLabel);
        AddStackRow(body, lblWrap);

        var bClose = MakeGridButton("Save & Close", BgBtn, FgPrimary);
        bClose.Click += (_, _) =>
        {
            string nl = txtLabel.Text.Trim();
            if (nl != log.Label) { SessionRecorder.UpdateLogLabel(log.Id, nl); RebuildSavedLogs(); }
            dlg.Close();
        };
        var bCopy = MakeGridButton("Copy .md", BgBtn, AccentCyan);
        bCopy.Click += (_, _) =>
        {
            string nl = txtLabel.Text.Trim();
            var toCopy = log;
            if (nl != log.Label) { toCopy = SessionRecorder.UpdateLogLabel(log.Id, nl) ?? log; RebuildSavedLogs(); }
            try
            {
                Clipboard.SetText(SessionRecorder.BuildMarkdown(toCopy));
                bCopy.Text = "✓ Copied";
            }
            catch (Exception ex)
            {
                MessageBox.Show(dlg, $"Copy failed: {ex.Message}", "Error", MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
        };
        var bExp = MakeGridButton("Export .md", BgActive, Color.White);
        bExp.HoverColor = BgActiveHover;
        bExp.BorderColor = AccentCyan;
        bExp.Click += (_, _) =>
        {
            string nl = txtLabel.Text.Trim();
            var toExp = log;
            if (nl != log.Label) { toExp = SessionRecorder.UpdateLogLabel(log.Id, nl) ?? log; RebuildSavedLogs(); }
            ExportLog(toExp);
            dlg.Close();
        };
        AddStackRow(body, MakeButtonGrid(bClose, bCopy, bExp));
        dlg.Controls.Add(body);
        DpiLayout.ApplyTree(dlg, _appliedDpiScale);
        DpiLayout.RefreshWrappedLabels(body, Math.Max(DpiLayout.S(220, _appliedDpiScale), dlg.ClientSize.Width - dlg.Padding.Horizontal - DpiLayout.S(12, _appliedDpiScale)));
        dlg.ShowDialog(this);
    }

    private void ShowMultiTargetCheckDialog()
    {
        (string Label, string Host)[] targets =
        [
            ("Cloudflare", "cp.cloudflare.com:443"),
            ("Google", "www.gstatic.com:443"),
            ("Mullvad", "am.i.mullvad.net:443"),
            ("GitHub", "github.com:443")
        ];

        using var dlg = new Form
        {
            Text = "Multi-Target Check",
            AutoScaleMode = AutoScaleMode.None,
            AutoScroll = true,
            Size = new Size(DpiLayout.S(460, _appliedDpiScale), DpiLayout.S(275, _appliedDpiScale)),
            StartPosition = FormStartPosition.CenterParent,
            FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false,
            MinimizeBox = false,
            BackColor = BgRoot,
            ForeColor = FgPrimary,
            Padding = new Padding(16)
        };
        dlg.Shown += (_, _) =>
        {
            try { int d = 1; DwmSetWindowAttribute(dlg.Handle, 20, ref d, sizeof(int)); } catch { }
            DpiLayout.ClampFormToWorkingArea(dlg, 460, 275, _appliedDpiScale);
            if (dlg.Controls.Count > 0)
                DpiLayout.RefreshWrappedLabels(dlg.Controls[0], Math.Max(DpiLayout.S(220, _appliedDpiScale), dlg.ClientSize.Width - dlg.Padding.Horizontal - DpiLayout.S(12, _appliedDpiScale)));
        };

        var body = MakeInnerStack();
        AddStackRow(body, new Label { Text = "Fresh single-socket TCP + HTTPS probe to 4 servers in parallel:", Font = new Font("Segoe UI", 9f), ForeColor = FgSecondary, AutoSize = true, Margin = new Padding(0, 0, 0, 10) });

        var box = new RoundedCard { FillColor = BgCard, BorderColor = BorderSubtle, CornerRadius = 10, Dock = DockStyle.Top, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Padding = new Padding(12), Margin = new Padding(0, 0, 0, 12) };
        var boxInner = MakeInnerStack();
        var rows = new Label[targets.Length];
        for (int i = 0; i < targets.Length; i++)
        {
            rows[i] = new Label { Text = $"{targets[i].Label,-11} Probing…", Font = new Font("Consolas", 9.5f), ForeColor = FgSecondary, BackColor = BgCard, AutoSize = true, Margin = new Padding(0, 3, 0, 3) };
            AddStackRow(boxInner, rows[i]);
        }
        box.Controls.Add(boxInner);
        AddStackRow(body, box);

        var bClose = MakeGridButton("Close", BgBtn, FgPrimary);
        bClose.Click += (_, _) => dlg.Close();
        AddStackRow(body, bClose);
        dlg.Controls.Add(body);
        DpiLayout.ApplyTree(dlg, _appliedDpiScale);
        DpiLayout.RefreshWrappedLabels(body, Math.Max(DpiLayout.S(220, _appliedDpiScale), dlg.ClientSize.Width - dlg.Padding.Horizontal - DpiLayout.S(12, _appliedDpiScale)));

        dlg.Shown += (_, _) =>
        {
            for (int i = 0; i < targets.Length; i++)
            {
                int idx = i;
                var t = targets[i];
                _ = Task.Run(async () =>
                {
                    var r = await NetworkProber.QuickProbeTargetAsync(t.Label, t.Host);
                    if (dlg.IsDisposed) return;
                    try
                    {
                        dlg.BeginInvoke(() =>
                        {
                            if (r.Ok)
                            {
                                rows[idx].Text = $"{r.Label,-11} TCP {r.TcpMs,4}ms   RD {r.RealMs,4}ms";
                                rows[idx].ForeColor = r.RealMs <= 450 ? AccentGreen : (r.RealMs <= 900 ? Color.FromArgb(0xFA, 0xCC, 0x15) : AccentAmber);
                            }
                            else
                            {
                                rows[idx].Text = $"{r.Label,-11} FAIL ({(string.IsNullOrEmpty(r.Error) ? "ERR" : r.Error)})";
                                rows[idx].ForeColor = AccentRed;
                            }
                        });
                    }
                    catch { }
                });
            }
        };
        dlg.ShowDialog(this);
    }

    private void ShowFirstLaunchModePicker()
    {
        using var dlg = new Form
        {
            Text = "Welcome to NetPulse",
            AutoScaleMode = AutoScaleMode.None,
            AutoScroll = true,
            Size = new Size(DpiLayout.S(450, _appliedDpiScale), DpiLayout.S(250, _appliedDpiScale)),
            StartPosition = FormStartPosition.CenterParent,
            FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false,
            MinimizeBox = false,
            BackColor = BgRoot,
            ForeColor = FgPrimary,
            Padding = new Padding(18)
        };
        dlg.Shown += (_, _) =>
        {
            try { int d = 1; DwmSetWindowAttribute(dlg.Handle, 20, ref d, sizeof(int)); } catch { }
            DpiLayout.ClampFormToWorkingArea(dlg, 450, 250, _appliedDpiScale);
            if (dlg.Controls.Count > 0)
                DpiLayout.RefreshWrappedLabels(dlg.Controls[0], Math.Max(DpiLayout.S(220, _appliedDpiScale), dlg.ClientSize.Width - dlg.Padding.Horizontal - DpiLayout.S(12, _appliedDpiScale)));
        };

        var body = MakeInnerStack();
        AddStackRow(body, new Label { Text = "Choose Your Mode", Font = new Font("Segoe UI", 13f, FontStyle.Bold), ForeColor = FgPrimary, AutoSize = true });
        AddStackRow(body, new Label { Text = "You can switch anytime from the top bar.", Font = new Font("Segoe UI", 9f), ForeColor = FgSecondary, AutoSize = true, Margin = new Padding(0, 2, 0, 14) });

        var bNorm = MakeGridButton("Normal Mode — Clean tray tooltip & simple settings", BgCard, AccentGreen);
        bNorm.Height = 44; bNorm.Margin = new Padding(0, 0, 0, 10);
        bNorm.Click += (_, _) => { _prefs.AppMode = AppPrefs.APP_MODE_NORMAL; _prefs.FirstLaunchDone = true; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); dlg.Close(); };

        var bAdv = MakeGridButton("Advanced Mode — Full controls, recorder & multi-target check", BgCard, AccentCyan);
        bAdv.Height = 44;
        bAdv.Click += (_, _) => { _prefs.AppMode = AppPrefs.APP_MODE_PRO; _prefs.FirstLaunchDone = true; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); dlg.Close(); };

        AddStackRow(body, bNorm);
        AddStackRow(body, bAdv);
        dlg.Controls.Add(body);
        DpiLayout.ApplyTree(dlg, _appliedDpiScale);
        DpiLayout.RefreshWrappedLabels(body, Math.Max(DpiLayout.S(220, _appliedDpiScale), dlg.ClientSize.Width - dlg.Padding.Horizontal - DpiLayout.S(12, _appliedDpiScale)));
        dlg.ShowDialog(this);
    }

    private async Task RunDiagAsync(Func<Task<string>> work, string progressText)
    {
        _btnCheckIp.Enabled = _btnDlBurst.Enabled = _btnUlBurst.Enabled = false;
        _lblDiagOutput.Text = progressText;
        try { _lblDiagOutput.Text = await work(); }
        finally { _btnCheckIp.Enabled = _btnDlBurst.Enabled = _btnUlBurst.Enabled = true; }
    }

    private async Task MaybeAutoCheckUpdatesAsync()
    {
        long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if (now - _prefs.LastUpdateCheckMs < 6L * 3600L * 1000L) return;
        var info = await UpdateChecker.CheckLatestAsync(_versionName);
        if (info.Ok)
        {
            _prefs.LastUpdateCheckMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            _prefs.Save();
        }
        if (info.Ok && info.HasUpdate) ShowUpdateDialog(info);
    }

    private async Task CheckUpdatesInteractiveAsync()
    {
        var info = await UpdateChecker.CheckLatestAsync(_versionName);
        if (!info.Ok)
            MessageBox.Show(this, $"Update check failed: {info.Error}", "Update Check", MessageBoxButtons.OK, MessageBoxIcon.Warning);
        else if (!info.HasUpdate)
            MessageBox.Show(this, $"You are on the latest version (v{_versionName}).", "Up to Date", MessageBoxButtons.OK, MessageBoxIcon.Information);
        else
            ShowUpdateDialog(info);
    }

    private void ShowUpdateDialog(UpdateChecker.UpdateInfo info)
    {
        string msg = $"NetPulse {info.LatestTag} is available (you have v{_versionName}).\n\n{info.Notes}\n\nOpen download link in browser?";
        if (MessageBox.Show(this, msg, "Update Available", MessageBoxButtons.YesNo, MessageBoxIcon.Information) == DialogResult.Yes)
            OpenUrl(info.DownloadUrl);
    }

    private static void OpenUrl(string url)
    {
        try { Process.Start(new ProcessStartInfo(url) { UseShellExecute = true }); }
        catch { }
    }

    private void RefreshConfigButtons()
    {
        bool pro = _prefs.IsProMode;
        _btnAppMode.Text = pro ? "Advanced" : "Normal";
        _btnAppMode.ForeColor = pro ? AccentCyan : AccentGreen;
        _btnAppMode.Invalidate();

        _btnRecordTop.Visible = pro;
        _actionRow.ColumnStyles[2].Width = pro ? 33.33f : 0f;
        _actionRow.ColumnStyles[0].Width = pro ? 33.33f : 50f;
        _actionRow.ColumnStyles[1].Width = pro ? 33.34f : 50f;

        _sessionCard.Visible = pro;
        _proGroup.Visible = pro;
        _normalCard.Visible = !pro;

        if (pro)
        {
            _toolsBody.Visible = true;
            _btnToolsHeader.Text = "Speed Burst & Exit IP";
        }
        else
        {
            _toolsBody.Visible = _toolsExpandedInNormal;
            _btnToolsHeader.Text = _toolsExpandedInNormal ? "Speed Burst & Exit IP ▾" : "Speed Burst & Exit IP ▸";
        }

        StyleChoice(_btnNormSpdOn, _prefs.IsSpeedEnabled);
        StyleChoice(_btnNormSpdOff, !_prefs.IsSpeedEnabled);
        StyleChoice(_btnNormBootOn, _prefs.StartWithWindows);
        StyleChoice(_btnNormBootOff, !_prefs.StartWithWindows);

        StyleChoice(_btnModeFull, _prefs.Mode == AppPrefs.MODE_FULL_HTTPS);
        StyleChoice(_btnModeTcp, _prefs.Mode == AppPrefs.MODE_TCP_ONLY);
        for (int i = 0; i < _intervals.Length; i++) StyleChoice(_intervalBtns[i], _intervals[i] == _prefs.IntervalSec);

        StyleChoice(_btnIconScore, _prefs.IconMode == AppPrefs.ICON_SCORE);
        StyleChoice(_btnIconRd, _prefs.IconMode == AppPrefs.ICON_REAL_MS);
        StyleChoice(_btnIconTcp, _prefs.IconMode == AppPrefs.ICON_TCP_MS);

        StyleChoice(_btnShowTcp, _prefs.ProShowTcp);
        StyleChoice(_btnShowRd, _prefs.ProShowRd);
        StyleChoice(_btnShowJit, _prefs.ProShowJitter);
        StyleChoice(_btnShowLoss, _prefs.ProShowLoss);

        StyleChoice(_btnMetAvg1, _prefs.MetricAvgCount == 1);
        StyleChoice(_btnMetAvg2, _prefs.MetricAvgCount == 2);
        StyleChoice(_btnMetAvg3, _prefs.MetricAvgCount == 3);

        StyleChoice(_btnSpdTot, _prefs.SpeedMode == AppPrefs.SPEED_TOTAL);
        StyleChoice(_btnSpdSep, _prefs.SpeedMode == AppPrefs.SPEED_SEPARATE);
        StyleChoice(_btnSpdOff, _prefs.SpeedMode == AppPrefs.SPEED_OFF);

        StyleChoice(_btnSpdAvg1, _prefs.SpeedAvgSec == 1);
        StyleChoice(_btnSpdAvg2, _prefs.SpeedAvgSec == 2);
        StyleChoice(_btnSpdAvg3, _prefs.SpeedAvgSec == 3);

        StyleChoice(_btnAutoRefOn, _prefs.AutoRefreshNetwork);
        StyleChoice(_btnAutoRefOff, !_prefs.AutoRefreshNetwork);
        StyleChoice(_btnBootOn, _prefs.StartWithWindows);
        StyleChoice(_btnBootOff, !_prefs.StartWithWindows);

        string outageRule = OutageAlertManager.FormatRuleSummary(_prefs.OutageAlertThreshold, _prefs.OutageAlertDurationSec);
        if (_lblNormOutageTitle != null) _lblNormOutageTitle.Text = $"Outage Alert ({outageRule})";
        if (_lblProOutageTitle != null) _lblProOutageTitle.Text = $"Outage Alert ({outageRule})";
        StyleChoice(_btnNormOutageOn, _prefs.OutageAlertEnabled);
        StyleChoice(_btnNormOutageOff, !_prefs.OutageAlertEnabled);
        StyleChoice(_btnProOutageOn, _prefs.OutageAlertEnabled);
        StyleChoice(_btnProOutageOff, !_prefs.OutageAlertEnabled);
        for (int i = 0; i < AppPrefs.OutageThresholds.Length; i++)
        {
            bool sel = AppPrefs.OutageThresholds[i] == _prefs.OutageAlertThreshold;
            if (i < _normOutageThBtns.Count) StyleChoice(_normOutageThBtns[i], sel);
            if (i < _proOutageThBtns.Count) StyleChoice(_proOutageThBtns[i], sel);
        }
        for (int i = 0; i < AppPrefs.OutageDurationsSec.Length; i++)
        {
            bool sel = AppPrefs.OutageDurationsSec[i] == _prefs.OutageAlertDurationSec;
            if (i < _normOutageDurBtns.Count) StyleChoice(_normOutageDurBtns[i], sel);
            if (i < _proOutageDurBtns.Count) StyleChoice(_proOutageDurBtns[i], sel);
        }

        for (int i = 0; i < _burstSizes.Length; i++) StyleChoice(_burstBtns[i], _burstSizes[i] == _prefs.BurstMb);
        _btnDlBurst.Text = $"↓ Download ({_prefs.BurstMb}MB)";
        _btnUlBurst.Text = $"↑ Upload ({_prefs.BurstMb}MB)";
        ScheduleRelayout(clampWindow: false);
    }

    // ============================================================
    // MODERN RESPONSIVE LAYOUT HELPERS
    // ============================================================
    private static TableLayoutPanel MakeInnerStack()
    {
        var t = new TableLayoutPanel
        {
            ColumnCount = 1,
            RowCount = 0,
            Dock = DockStyle.Top,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            BackColor = Color.Transparent,
            Margin = new Padding(0)
        };
        t.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
        return t;
    }

    private static void AddStackRow(TableLayoutPanel stack, Control c)
    {
        int row = stack.RowCount++;
        stack.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        stack.Controls.Add(c, 0, row);
    }

    private static (RoundedCard Card, TableLayoutPanel Body) MakeCardContainer()
    {
        var card = new RoundedCard
        {
            FillColor = BgCard,
            BorderColor = BorderSubtle,
            CornerRadius = 12,
            Dock = DockStyle.Top,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            Padding = new Padding(14),
            Margin = new Padding(0, 0, 0, 12)
        };
        var body = MakeInnerStack();
        card.Controls.Add(body);
        return (card, body);
    }

    private static (RoundedCard Card, TableLayoutPanel Body) MakeCollapsibleCard(string title)
    {
        var (card, wrap) = MakeCardContainer();
        var hdr = MakeCollapseHeader(title + " ▸");
        var body = MakeInnerStack();
        body.Visible = false;
        body.Margin = new Padding(0, 8, 0, 0);
        hdr.Click += (_, _) =>
        {
            body.Visible = !body.Visible;
            hdr.Text = title + (body.Visible ? " ▾" : " ▸");
            if (card.FindForm() is MainForm mf) mf.ScheduleRelayout(clampWindow: false);
        };
        AddStackRow(wrap, hdr);
        AddStackRow(wrap, body);
        return (card, body);
    }

    private static ModernButton MakeCollapseHeader(string text) => new()
    {
        Text = text,
        Font = new Font("Segoe UI", 10f, FontStyle.Bold),
        ForeColor = AccentCyan,
        FillColor = BgCard,
        HoverColor = BgBtn,
        BorderColor = Color.Transparent,
        TextAlign = ContentAlignment.MiddleLeft,
        Dock = DockStyle.Top,
        Height = 30,
        CornerRadius = 7,
        Margin = new Padding(0)
    };

    private static RoundedCard MakeMetricTile(string title, Color valColor, out Label valLabel, bool isFirst, bool isLast)
    {
        var tile = new RoundedCard
        {
            FillColor = BgTile,
            BorderColor = BorderSubtle,
            CornerRadius = 10,
            Dock = DockStyle.Fill,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            Padding = new Padding(10, 8, 10, 9),
            Margin = new Padding(isFirst ? 0 : 4, 0, isLast ? 0 : 4, 0)
        };

        var inner = new TableLayoutPanel
        {
            ColumnCount = 1,
            RowCount = 2,
            Dock = DockStyle.Fill,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            BackColor = BgTile,
            Margin = new Padding(0)
        };
        inner.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
        inner.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        inner.RowStyles.Add(new RowStyle(SizeType.AutoSize));

        var lblT = new Label
        {
            Text = title,
            Font = new Font("Segoe UI", 8.5f),
            ForeColor = FgMuted,
            BackColor = BgTile,
            AutoSize = true,
            Margin = new Padding(0, 0, 0, 3)
        };
        valLabel = new Label
        {
            Text = "--",
            Font = new Font("Segoe UI", 12.5f, FontStyle.Bold),
            ForeColor = valColor,
            BackColor = BgTile,
            AutoSize = true,
            Margin = new Padding(0)
        };

        inner.Controls.Add(lblT, 0, 0);
        inner.Controls.Add(valLabel, 0, 1);
        tile.Controls.Add(inner);
        return tile;
    }

    private static TableLayoutPanel MakeButtonGrid(params ModernButton[] buttons)
    {
        var grid = new TableLayoutPanel
        {
            ColumnCount = buttons.Length,
            RowCount = 1,
            Dock = DockStyle.Top,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            BackColor = Color.Transparent,
            Margin = new Padding(0, 0, 0, 8)
        };
        float pct = 100f / Math.Max(1, buttons.Length);
        for (int i = 0; i < buttons.Length; i++)
        {
            grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, pct));
            buttons[i].Dock = DockStyle.Fill;
            buttons[i].Margin = new Padding(i == 0 ? 0 : 3, 0, i == buttons.Length - 1 ? 0 : 3, 0);
            grid.Controls.Add(buttons[i], i, 0);
        }
        return grid;
    }

    private static Label MakeFieldLabel(string text) => new()
    {
        Text = text,
        Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
        ForeColor = FgSecondary,
        AutoSize = true,
        Margin = new Padding(0, 4, 0, 5)
    };

    private static ModernButton MakePillButton(string text, Color bg, Color hover, Color fg, int width) => new()
    {
        Text = text,
        FillColor = bg,
        HoverColor = hover,
        ForeColor = fg,
        BorderColor = BorderSubtle,
        CornerRadius = 8,
        Width = width,
        Height = 32,
        Font = new Font("Segoe UI", 8.5f, FontStyle.Bold)
    };

    private static ModernButton MakeGridButton(string text, Color bg, Color fg) => new()
    {
        Text = text,
        FillColor = bg,
        HoverColor = BgBtnHover,
        ForeColor = fg,
        BorderColor = BorderSubtle,
        CornerRadius = 8,
        Height = 34,
        Dock = DockStyle.Top,
        Font = new Font("Segoe UI", 8.5f, FontStyle.Bold)
    };

    private static void StyleChoice(ModernButton b, bool active)
    {
        b.FillColor = active ? BgActive : BgTile;
        b.HoverColor = active ? BgActiveHover : BgBtn;
        b.ForeColor = active ? Color.White : FgSecondary;
        b.BorderColor = active ? AccentCyan : BorderSubtle;
        b.Invalidate();
    }

    // ============================================================
    // DIAGNOSTICS TAB UI & RUNNERS
    // ============================================================

    private void SwitchMainTab(bool showDiagnostics)
    {
        if (_monitorTabPanel != null) _monitorTabPanel.Visible = !showDiagnostics;
        if (_diagnosticsTabPanel != null) _diagnosticsTabPanel.Visible = showDiagnostics;
        if (_btnTabMonitor != null && _btnTabDiagnostics != null)
        {
            StyleChoice(_btnTabMonitor, !showDiagnostics);
            StyleChoice(_btnTabDiagnostics, showDiagnostics);
        }
        ScheduleRelayout(clampWindow: false);
    }

    private void BuildDiagnosticsTabUi(TableLayoutPanel parent)
    {
        var (ctrlCard, ctrlBody) = MakeCardContainer();

        var hdrRow = new TableLayoutPanel
        {
            ColumnCount = 2,
            RowCount = 1,
            Dock = DockStyle.Top,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            BackColor = Color.Transparent,
            Margin = new Padding(0, 0, 0, 4)
        };
        hdrRow.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
        hdrRow.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));

        hdrRow.Controls.Add(new Label
        {
            Text = "Network Diagnostics Suite",
            Font = new Font("Segoe UI", 11f, FontStyle.Bold),
            ForeColor = FgPrimary,
            AutoSize = true,
            Anchor = AnchorStyles.Left
        }, 0, 0);

        var btnGuide = MakePillButton("? Guide", BgBtn, BgBtnHover, AccentCyan, 76);
        btnGuide.Height = 28;
        btnGuide.Click += (_, _) => { using var f = new DiagnosticHelpForm(null); f.ShowDialog(this); };
        hdrRow.Controls.Add(btnGuide, 1, 0);
        AddStackRow(ctrlBody, hdrRow);

        AddStackRow(ctrlBody, new Label
        {
            Text = "On-demand Iran & censorship checkup. Click ? on any card for full EN / فارسی guide.",
            Font = new Font("Segoe UI", 8.5f),
            ForeColor = FgSecondary,
            AutoSize = true,
            Margin = new Padding(0, 0, 0, 8)
        });

        _btnDiagRunAll = MakeGridButton("▶ Run Full Checkup", BgActive, Color.White);
        _btnDiagRunAll.Click += async (_, _) => await RunAllDiagnosticsAsync();
        _btnDiagStop = MakeGridButton("■ Stop", Color.FromArgb(0x7F, 0x1D, 0x1D), Color.FromArgb(0xFC, 0xA5, 0xA5));
        _btnDiagStop.Enabled = false;
        _btnDiagStop.Click += (_, _) => { _diagCts?.Cancel(); _lblDiagSuiteStatus.Text = "Stopping current test…"; };
        AddStackRow(ctrlBody, MakeButtonGrid(_btnDiagRunAll, _btnDiagStop));

        _btnDiagRedact = MakeGridButton("Redact IP: ON", BgBtn, AccentGreen);
        _btnDiagRedact.Click += (_, _) =>
        {
            _diagRedactIp = !_diagRedactIp;
            _btnDiagRedact.Text = _diagRedactIp ? "Redact IP: ON" : "Redact IP: OFF";
            _btnDiagRedact.ForeColor = _diagRedactIp ? AccentGreen : AccentAmber;
            _btnDiagRedact.Invalidate();
        };
        _btnDiagExportHtml = MakeGridButton("Export HTML", BgBtn, AccentCyan);
        _btnDiagExportHtml.Click += (_, _) => ExportDiagnosticsHtml();
        AddStackRow(ctrlBody, MakeButtonGrid(_btnDiagRedact, _btnDiagExportHtml));

        _lblDiagSuiteStatus = new Label
        {
            Text = "Ready — zero background load until you run a test.",
            Font = new Font("Segoe UI", 8.5f),
            ForeColor = FgSecondary,
            AutoSize = true,
            Margin = new Padding(0, 2, 0, 0)
        };
        AddStackRow(ctrlBody, _lblDiagSuiteStatus);
        AddStackRow(parent, ctrlCard);

        AddDiagModuleCard(parent, "attribution", "1. 3-Way Fault Attribution",
            "Separates Wi-Fi/Router vs Domestic IR vs International issues.");
        AddDiagModuleCard(parent, "dns", "2. DNS & Encrypted DNS Lab",
            "Checks DNS poisoning, SafeSearch hijack & open DoH / DoT servers.");
        AddDiagModuleCard(parent, "dpi", "3. DPI & Mid-Stream Stall (512 KB)",
            "Detects TLS/SNI resets and downloads freezing mid-way (GitHub/Fastly).");
        AddDiagModuleCard(parent, "vpn", "4. VPN & UDP/QUIC Readiness",
            "Checks UDP/QUIC 443, DoQ 853, sequential TCP ports & Exit IP.");
        AddDiagModuleCard(parent, "speed", "5. Smart Speedtest (1 vs 4 Stream)",
            "Compares 1-stream vs 4-stream download to detect per-connection throttling.");
    }

    private void AddDiagModuleCard(TableLayoutPanel parent, string key, string title, string subtitle)
    {
        var (card, body) = MakeCardContainer();

        var top = new TableLayoutPanel
        {
            ColumnCount = 4,
            RowCount = 1,
            Dock = DockStyle.Top,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            BackColor = Color.Transparent,
            Margin = new Padding(0, 0, 0, 4)
        };
        top.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
        top.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        top.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        top.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));

        top.Controls.Add(new Label
        {
            Text = title,
            Font = new Font("Segoe UI", 9.8f, FontStyle.Bold),
            ForeColor = FgPrimary,
            AutoSize = true,
            Anchor = AnchorStyles.Left
        }, 0, 0);

        var badge = new Label
        {
            Text = "IDLE",
            Font = new Font("Segoe UI", 8f, FontStyle.Bold),
            ForeColor = FgSecondary,
            BackColor = BgBtn,
            AutoSize = true,
            Anchor = AnchorStyles.Right,
            Padding = new Padding(6, 3, 6, 3),
            Margin = new Padding(0, 3, 6, 0)
        };
        _diagBadges[key] = badge;
        top.Controls.Add(badge, 1, 0);

        var btnQ = MakePillButton("?", BgBtn, BgBtnHover, AccentCyan, 30);
        btnQ.Height = 26;
        btnQ.Margin = new Padding(0, 1, 5, 1);
        btnQ.Click += (_, _) => { using var f = new DiagnosticHelpForm(key); f.ShowDialog(this); };
        top.Controls.Add(btnQ, 2, 0);

        var btnRun = MakePillButton("Run", BgTile, BgBtnHover, AccentCyan, 48);
        btnRun.Height = 26;
        btnRun.Margin = new Padding(0, 1, 0, 1);
        btnRun.Click += async (_, _) => await RunSingleDiagnosticAsync(key);
        top.Controls.Add(btnRun, 3, 0);
        AddStackRow(body, top);

        AddStackRow(body, new Label
        {
            Text = subtitle,
            Font = new Font("Segoe UI", 8.2f),
            ForeColor = FgMuted,
            AutoSize = true,
            Margin = new Padding(0, 0, 0, 5)
        });

        var lblHl = new Label
        {
            Text = "Not run yet.",
            Font = new Font("Segoe UI", 9f, FontStyle.Bold),
            ForeColor = FgSecondary,
            AutoSize = true,
            Margin = new Padding(0, 0, 0, 5)
        };
        _diagHeadlines[key] = lblHl;
        AddStackRow(body, lblHl);

        var txtDet = new TextBox
        {
            Multiline = true,
            ReadOnly = true,
            BorderStyle = BorderStyle.FixedSingle,
            BackColor = BgTile,
            ForeColor = Color.FromArgb(0xE2, 0xE8, 0xF0),
            Font = new Font("Consolas", 8.5f),
            Dock = DockStyle.Top,
            Height = 110,
            ScrollBars = ScrollBars.Vertical,
            Visible = false,
            Margin = new Padding(0)
        };
        _diagDetails[key] = txtDet;
        AddStackRow(body, txtDet);

        AddStackRow(parent, card);
    }

    private void SetDiagBusy(bool busy, string status)
    {
        _diagRunning = busy;
        _btnDiagRunAll.Enabled = !busy;
        _btnDiagStop.Enabled = busy;
        _lblDiagSuiteStatus.Text = status;
    }

    private void SetModuleRunningUi(string key)
    {
        if (_diagBadges.TryGetValue(key, out var b))
        {
            b.Text = "RUNNING";
            b.ForeColor = AccentCyan;
            b.BackColor = Color.FromArgb(0x0C, 0x4A, 0x6E);
        }
        if (_diagHeadlines.TryGetValue(key, out var hl))
        {
            hl.Text = "Running probe…";
            hl.ForeColor = AccentCyan;
        }
    }

    private void ApplyModuleResultUi(DiagnosticEngine.ModuleResult r)
    {
        _diagLastResults[r.Key] = r;
        if (r.Key == "vpn" && !string.IsNullOrEmpty(r.Headline))
        {
            bool diagQuicOpen = r.Headline.Contains("UDP/QUIC Open", StringComparison.Ordinal);
            _lastQuicOpen = diagQuicOpen;
            _lastQuicCheckMs = Environment.TickCount64;
            _lastQuicTransport = _engine.CachedTransport;
            RenderQuicBadge(diagQuicOpen, checking: false);
        }
        Color fg = r.Status switch
        {
            "OK" => AccentGreen,
            "WARN" => AccentAmber,
            "FAIL" => AccentRed,
            _ => AccentCyan
        };
        Color bg = r.Status switch
        {
            "OK" => Color.FromArgb(0x14, 0x53, 0x2D),
            "WARN" => Color.FromArgb(0x71, 0x3F, 0x12),
            "FAIL" => Color.FromArgb(0x7F, 0x1D, 0x1D),
            _ => BgBtn
        };
        if (_diagBadges.TryGetValue(r.Key, out var b))
        {
            b.Text = r.Status;
            b.ForeColor = fg;
            b.BackColor = bg;
        }
        if (_diagHeadlines.TryGetValue(r.Key, out var hl))
        {
            hl.Text = $"{r.Headline} ({r.ElapsedMs} ms)";
            hl.ForeColor = fg;
        }
        if (_diagDetails.TryGetValue(r.Key, out var tb))
        {
            tb.Text = r.Details.Replace("\n", Environment.NewLine);
            tb.Visible = !string.IsNullOrEmpty(r.Details);
        }
    }

    private Task<DiagnosticEngine.ModuleResult> ExecuteDiagKeyAsync(string key, CancellationToken ct) => key switch
    {
        "attribution" => DiagnosticEngine.RunFaultAttributionAsync(_diagRedactIp, ct),
        "dns" => DiagnosticEngine.RunDnsLabAsync(_diagRedactIp, ct),
        "dpi" => DiagnosticEngine.RunDpiAndStallCheckAsync(ct),
        "vpn" => DiagnosticEngine.RunVpnReadinessAsync(_diagRedactIp, ct),
        _ => DiagnosticEngine.RunSmartSpeedTestAsync(ct)
    };

    private async Task RunSingleDiagnosticAsync(string key)
    {
        if (_diagRunning) return;
        _diagCts?.Dispose();
        _diagCts = new CancellationTokenSource();
        var ct = _diagCts.Token;
        SetDiagBusy(true, $"Running {key} diagnostic…");
        SetModuleRunningUi(key);
        try
        {
            var r = await ExecuteDiagKeyAsync(key, ct);
            SafeUi(() => ApplyModuleResultUi(r));
        }
        finally
        {
            SafeUi(() => SetDiagBusy(false, ct.IsCancellationRequested ? "Stopped by user." : $"Completed {key} check."));
        }
    }

    private async Task RunAllDiagnosticsAsync()
    {
        if (_diagRunning) return;
        _diagCts?.Dispose();
        _diagCts = new CancellationTokenSource();
        var ct = _diagCts.Token;
        string[] keys = ["attribution", "dns", "dpi", "vpn", "speed"];
        SetDiagBusy(true, "Running full 5-module checkup…");
        try
        {
            for (int i = 0; i < keys.Length; i++)
            {
                if (ct.IsCancellationRequested) break;
                string k = keys[i];
                SafeUi(() =>
                {
                    _lblDiagSuiteStatus.Text = $"Running step {i + 1}/5 ({k})…";
                    SetModuleRunningUi(k);
                });
                var r = await ExecuteDiagKeyAsync(k, ct);
                SafeUi(() => ApplyModuleResultUi(r));
            }
        }
        finally
        {
            SafeUi(() => SetDiagBusy(false, ct.IsCancellationRequested
                ? "Full checkup stopped by user."
                : "Full checkup complete — click Export HTML to save report."));
        }
    }

    private void ExportDiagnosticsHtml()
    {
        if (_diagLastResults.Count == 0)
        {
            MessageBox.Show(this, "Run at least one diagnostic test first.", "Export HTML", MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }
        try
        {
            var report = new DiagnosticEngine.FullReport(
                DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
                _engine.CachedTransport,
                _diagRedactIp,
                _diagLastResults.Values.ToList());
            string savedPath = DiagnosticEngine.ExportHtmlToDownloads(report);
            _lblDiagSuiteStatus.Text = $"Saved HTML: {Path.GetFileName(savedPath)}";
            var open = MessageBox.Show(this, $"Saved HTML report to:\n{savedPath}\n\nOpen in browser now?", "HTML Report Saved", MessageBoxButtons.YesNo, MessageBoxIcon.Information);
            if (open == DialogResult.Yes)
            {
                Process.Start(new ProcessStartInfo(savedPath) { UseShellExecute = true });
            }
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, $"HTML export failed: {ex.Message}", "Export Error", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }

    private void RenderQuicBadge(bool? open, bool checking)
    {
        if (_quicBlockedRow == null || _lblQuicTag == null) return;
        _quicBlockedRow.Visible = true;
        if (checking)
        {
            _lblQuicTag.Text = "QUIC …";
            _lblQuicTag.ForeColor = AccentCyan;
            _lblQuicTag.BackColor = BgBtn;
            if (_btnQuicRefresh != null) _btnQuicRefresh.Enabled = false;
            return;
        }
        if (_btnQuicRefresh != null) _btnQuicRefresh.Enabled = true;
        if (!open.HasValue)
        {
            _quicBlockedRow.Visible = false;
            return;
        }
        if (open.Value)
        {
            _lblQuicTag.Text = "QUIC open";
            _lblQuicTag.ForeColor = AccentGreen;
            _lblQuicTag.BackColor = Color.FromArgb(0x14, 0x53, 0x2D);
        }
        else
        {
            _lblQuicTag.Text = "QUIC blocked";
            _lblQuicTag.ForeColor = AccentAmber;
            _lblQuicTag.BackColor = Color.FromArgb(0x71, 0x3F, 0x12);
        }
    }

    private void MaybeCheckQuicStatus(string transport, bool isOnline)
    {
        if (_quicBlockedRow == null) return;
        if (!isOnline)
        {
            _wasOnlineForQuic = false;
            _quicBlockedRow.Visible = false;
            return;
        }
        long now = Environment.TickCount64;
        bool justRecovered = !_wasOnlineForQuic;
        _wasOnlineForQuic = true;

        bool needCheck = !_lastQuicOpen.HasValue
            || !string.Equals(transport, _lastQuicTransport, StringComparison.Ordinal)
            || (justRecovered && (now - _lastQuicCheckMs) >= QuicMinRecheckMs)
            || (now - _lastQuicCheckMs) >= QuicRecheckIntervalMs;

        if (_lastQuicOpen.HasValue && !_quicCheckInFlight)
            RenderQuicBadge(_lastQuicOpen, checking: false);

        if (needCheck)
            TriggerQuicCheck(transport, manual: false);
    }

    private void TriggerQuicCheck(string transport, bool manual)
    {
        if (_quicCheckInFlight) return;
        _quicCheckInFlight = true;
        if (manual) SafeUi(() => RenderQuicBadge(_lastQuicOpen, checking: true));
        _ = Task.Run(async () =>
        {
            try
            {
                bool open = await DiagnosticEngine.IsQuicOpenAsync(_showListenerCts.Token).ConfigureAwait(false);
                _lastQuicOpen = open;
                _lastQuicCheckMs = Environment.TickCount64;
                _lastQuicTransport = transport;
                SafeUi(() => RenderQuicBadge(open, checking: false));
            }
            catch { SafeUi(() => RenderQuicBadge(_lastQuicOpen, checking: false)); }
            finally { _quicCheckInFlight = false; }
        });
    }

    private void UpdateOutageAlertUi(bool active, bool isTest, int score)
    {
        if (_miStopAlert != null) _miStopAlert.Visible = active;
        if (!active)
        {
            if (_outageAlertBanner != null && _outageAlertBanner.Visible)
            {
                _outageAlertBanner.Visible = false;
                ScheduleRelayout(clampWindow: false);
            }
            CloseOutagePopup();
            return;
        }

        string rule = OutageAlertManager.FormatRuleSummary(_prefs.OutageAlertThreshold, _prefs.OutageAlertDurationSec);
        string title = isTest
            ? "⚠ Outage Alert (Test)"
            : $"⚠ Outage Alert — {score}% Link Health";
        string sub = isTest
            ? $"Playing universal in-app error sound ({rule})"
            : $"Link Health hit {rule} • Tap Stop Alert to silence";

        if (_outageAlertBanner != null)
        {
            _lblOutageBannerTitle.Text = title;
            _lblOutageBannerSub.Text = sub;
            if (!_outageAlertBanner.Visible)
            {
                _outageAlertBanner.Visible = true;
                ScheduleRelayout(clampWindow: false);
            }
        }

        try
        {
            if (_outagePopup == null || _outagePopup.IsDisposed)
            {
                _outagePopup = new OutageAlertPopup(
                    owner: this,
                    onStop: () => _engine.OutageAlert.StopAlertByUser(),
                    onOpen: ShowDashboard);
            }
            _outagePopup.UpdateContent(title, sub);
            if (!_outagePopup.Visible)
            {
                _outagePopup.PositionBottomRight(this);
                _outagePopup.Show();
            }
        }
        catch { }
    }

    private void CloseOutagePopup()
    {
        if (_outagePopup != null)
        {
            try
            {
                if (!_outagePopup.IsDisposed)
                {
                    _outagePopup.Hide();
                    _outagePopup.Dispose();
                }
            }
            catch { }
            _outagePopup = null;
        }
    }

    private sealed class OutageAlertPopup : Form
    {
        private readonly Label _lblTitle;
        private readonly Label _lblBody;

        protected override bool ShowWithoutActivation => true;

        public OutageAlertPopup(Control owner, Action onStop, Action onOpen)
        {
            FormBorderStyle = FormBorderStyle.None;
            StartPosition = FormStartPosition.Manual;
            ShowInTaskbar = false;
            TopMost = true;
            AutoScaleMode = AutoScaleMode.None;
            BackColor = Color.FromArgb(0x45, 0x0A, 0x0A);

            float scale = DpiLayout.GetScale(owner);
            int w = DpiLayout.S(336, scale);
            int h = DpiLayout.S(112, scale);
            int pad = DpiLayout.S(12, scale);
            Size = new Size(w, h);
            Padding = new Padding(pad);

            _lblTitle = new Label
            {
                Text = "⚠ Outage Alert",
                Font = new Font("Segoe UI", 9.8f, FontStyle.Bold),
                ForeColor = Color.FromArgb(0xFC, 0xA5, 0xA5),
                BackColor = Color.Transparent,
                Location = new Point(pad, pad),
                Size = new Size(w - pad * 2, DpiLayout.S(22, scale))
            };
            _lblBody = new Label
            {
                Text = "Playing universal in-app error sound.",
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = Color.FromArgb(0xFE, 0xCA, 0xCA),
                BackColor = Color.Transparent,
                Location = new Point(pad, pad + DpiLayout.S(24, scale)),
                Size = new Size(w - pad * 2, DpiLayout.S(34, scale))
            };

            int btnY = h - pad - DpiLayout.S(30, scale);
            int btnH = DpiLayout.S(30, scale);
            int gap = DpiLayout.S(8, scale);
            int btnW = (w - pad * 2 - gap) / 2;

            var btnStop = new ModernButton
            {
                Text = "Stop Alert",
                FillColor = Color.FromArgb(0xDC, 0x26, 0x26),
                HoverColor = Color.FromArgb(0xEF, 0x44, 0x44),
                ForeColor = Color.White,
                BorderColor = Color.FromArgb(0xF8, 0x71, 0x71),
                CornerRadius = 7,
                Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
                Location = new Point(pad, btnY),
                Size = new Size(btnW, btnH)
            };
            btnStop.Click += (_, _) => onStop();

            var btnOpen = new ModernButton
            {
                Text = "Open NetPulse",
                FillColor = BgBtn,
                HoverColor = BgBtnHover,
                ForeColor = FgPrimary,
                BorderColor = BorderSubtle,
                CornerRadius = 7,
                Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
                Location = new Point(pad + btnW + gap, btnY),
                Size = new Size(btnW, btnH)
            };
            btnOpen.Click += (_, _) => onOpen();

            Controls.Add(_lblTitle);
            Controls.Add(_lblBody);
            Controls.Add(btnStop);
            Controls.Add(btnOpen);

            Paint += (_, e) =>
            {
                using var pen = new Pen(AccentRed, Math.Max(1.5f, 2f * scale));
                e.Graphics.DrawRectangle(pen, 1, 1, Width - 3, Height - 3);
            };
        }

        public void UpdateContent(string title, string body)
        {
            _lblTitle.Text = title;
            _lblBody.Text = body;
        }

        public void PositionBottomRight(Control owner)
        {
            Rectangle wa;
            try { wa = Screen.FromControl(owner).WorkingArea; }
            catch { wa = Screen.PrimaryScreen?.WorkingArea ?? new Rectangle(0, 0, 1280, 720); }
            float scale = DpiLayout.GetScale(owner);
            int margin = DpiLayout.S(14, scale);
            Location = new Point(wa.Right - Width - margin, wa.Bottom - Height - margin);
        }
    }
}
