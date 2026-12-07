using System.Diagnostics;
using System.Drawing;
using System.Globalization;
using System.Reflection;
using System.Runtime.InteropServices;

namespace NetPulse;

public sealed class MainForm : Form
{
    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int attrValue, int attrSize);

    private static readonly Color BgRoot = Color.FromArgb(0x0B, 0x0F, 0x17);
    private static readonly Color BgCard = Color.FromArgb(0x13, 0x1B, 0x2E);
    private static readonly Color BgInput = Color.FromArgb(0x0F, 0x17, 0x2A);
    private static readonly Color BgBtn = Color.FromArgb(0x1E, 0x29, 0x3B);
    private static readonly Color BorderSubtle = Color.FromArgb(0x27, 0x34, 0x4A);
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
    private readonly System.Windows.Forms.Timer _recTimer;
    private readonly string _versionName;

    private bool _allowRealClose;
    private bool _toolsExpandedInNormal;

    // Header & Hero
    private Label _lblTransport = null!;
    private Button _btnTopRecBadge = null!;
    private Button _btnAppMode = null!;
    private Label _lblScore = null!;
    private Label _lblGrade = null!;
    private Label _lblSpeed = null!;
    private Label _lblTargetInfo = null!;
    private Label _lblTcpVal = null!;
    private Label _lblRdVal = null!;
    private Label _lblJitVal = null!;
    private Label _lblLossVal = null!;
    private Button _btnPause = null!;
    private Button _btnRecordTop = null!;
    private SparklineControl _chart = null!;

    // Speed Burst & Exit IP
    private Panel _toolsBody = null!;
    private Button _btnToolsHeader = null!;
    private Label _lblDiagOutput = null!;
    private Button _btnCheckIp = null!;
    private Button _btnDlBurst = null!;
    private Button _btnUlBurst = null!;
    private readonly List<Button> _burstBtns = [];
    private readonly int[] _burstSizes = [1, 3, 5, 10, 25, 50];

    // Session Recorder & Saved Logs
    private Panel _sessionCard = null!;
    private Label _lblRecStatus = null!;
    private Button _btnRecToggle = null!;
    private FlowLayoutPanel _savedLogsPanel = null!;

    // Normal vs Advanced settings containers
    private Panel _normalCard = null!;
    private Panel _proGroup = null!;
    private Button _btnNormSpdOn = null!, _btnNormSpdOff = null!;
    private Button _btnNormBootOn = null!, _btnNormBootOff = null!;

    // Advanced controls
    private TextBox _txtTarget = null!;
    private Button _btnModeFull = null!, _btnModeTcp = null!;
    private readonly List<Button> _intervalBtns = [];
    private readonly int[] _intervals = [2, 5, 10, 15, 30];
    private Button _btnIconScore = null!, _btnIconRd = null!, _btnIconTcp = null!;
    private Button _btnShowTcp = null!, _btnShowRd = null!, _btnShowJit = null!, _btnShowLoss = null!;
    private Button _btnMetAvg1 = null!, _btnMetAvg2 = null!, _btnMetAvg3 = null!;
    private Button _btnSpdTot = null!, _btnSpdSep = null!, _btnSpdOff = null!;
    private Button _btnSpdAvg1 = null!, _btnSpdAvg2 = null!, _btnSpdAvg3 = null!;
    private Button _btnAutoRefOn = null!, _btnAutoRefOff = null!;
    private Button _btnBootOn = null!, _btnBootOff = null!;

    public MainForm(bool startMinimized)
    {
        _prefs = AppPrefs.Load();
        _engine = new MonitorEngine(_prefs);
        _versionName = Assembly.GetExecutingAssembly().GetName().Version is Version v
            ? $"{v.Major}.{v.Minor}"
            : "2.4";

        Text = $"NetPulse v{_versionName}";
        Size = new Size(540, 820);
        MinimumSize = new Size(460, 620);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = BgRoot;
        ForeColor = FgPrimary;
        Font = new Font("Segoe UI", 9.5f);

        // System Tray Menu
        var trayMenu = new ContextMenuStrip();
        trayMenu.Items.Add("Open Dashboard", null, (_, _) => ShowDashboard());
        trayMenu.Items.Add(new ToolStripSeparator());
        _miRecord = new ToolStripMenuItem("Record", null, (_, _) => _engine.ToggleRecording());
        trayMenu.Items.Add(_miRecord);
        trayMenu.Items.Add("Refresh", null, (_, _) => _engine.Refresh());
        _miPause = new ToolStripMenuItem("Pause", null, (_, _) => _engine.TogglePause());
        trayMenu.Items.Add(_miPause);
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
        RefreshConfigButtons();
        RebuildSavedLogs();

        _recTimer = new System.Windows.Forms.Timer { Interval = 1000 };
        _recTimer.Tick += (_, _) => UpdateRecorderUi();

        _engine.StateChanged += () => SafeUi(UpdateLiveUi);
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
            if (startMinimized)
            {
                Hide();
                return;
            }
            if (!_prefs.FirstLaunchDone) ShowFirstLaunchModePicker();
            await MaybeAutoCheckUpdatesAsync();
        };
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

    private void ShowDashboard()
    {
        ShowInTaskbar = true;
        Show();
        WindowState = FormWindowState.Normal;
        Activate();
        _engine.SetUiVisible(true);
        UpdateLiveUi();
        UpdateRecorderUi();
    }

    private void ExitApp()
    {
        _allowRealClose = true;
        _recTimer.Stop();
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
        var scroll = new Panel { Dock = DockStyle.Fill, AutoScroll = true, BackColor = BgRoot, Padding = new Padding(12) };
        Controls.Add(scroll);

        var stack = new FlowLayoutPanel
        {
            FlowDirection = FlowDirection.TopDown,
            WrapContents = false,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            BackColor = BgRoot,
            Width = 490
        };
        scroll.Controls.Add(stack);
        scroll.Resize += (_, _) =>
        {
            int targetW = Math.Max(420, scroll.ClientSize.Width - 28);
            stack.Width = targetW;
            foreach (Control c in stack.Controls) c.Width = targetW;
        };

        // --- TOP BAR ---
        var topBar = MakeRowPanel(490, 34);
        var lblTitle = new Label { Text = "NetPulse", Font = new Font("Segoe UI", 14f, FontStyle.Bold), ForeColor = FgPrimary, AutoSize = true, Padding = new Padding(0, 2, 8, 0) };
        _lblTransport = new Label { Text = _engine.CachedTransport, Font = new Font("Segoe UI", 8.5f, FontStyle.Bold), ForeColor = AccentCyan, BackColor = BgCard, AutoSize = true, Padding = new Padding(8, 4, 8, 4), Margin = new Padding(0, 4, 6, 0) };
        _btnTopRecBadge = MakePillButton("● REC 00:00", AccentRed, Color.White, 8.5f);
        _btnTopRecBadge.Visible = false;
        _btnTopRecBadge.Click += (_, _) => _engine.ToggleRecording();

        _btnAppMode = MakePillButton("Advanced", BgBtn, AccentCyan, 8.5f);
        _btnAppMode.Click += (_, _) =>
        {
            _prefs.AppMode = _prefs.IsProMode ? AppPrefs.APP_MODE_NORMAL : AppPrefs.APP_MODE_PRO;
            _prefs.Save();
            RefreshConfigButtons();
            _engine.NotifyDisplayPrefsChanged();
        };

        var btnExit = MakePillButton("EXIT", Color.FromArgb(0x3B, 0x16, 0x1E), Color.FromArgb(0xF8, 0x71, 0x71), 8.5f);
        btnExit.Click += (_, _) => ExitApp();

        topBar.Controls.AddRange([lblTitle, _lblTransport, _btnTopRecBadge, _btnAppMode, btnExit]);
        stack.Controls.Add(topBar);

        // --- HERO CARD ---
        var hero = MakeCard(490);
        var heroTop = MakeRowPanel(460, 48);
        _lblScore = new Label { Text = "--%", Font = new Font("Segoe UI", 26f, FontStyle.Bold), ForeColor = AccentCyan, AutoSize = true };
        _lblGrade = new Label { Text = "STARTING", Font = new Font("Segoe UI", 9f, FontStyle.Bold), ForeColor = BgRoot, BackColor = AccentCyan, AutoSize = true, Padding = new Padding(8, 3, 8, 3), Margin = new Padding(10, 14, 10, 0) };
        _lblSpeed = new Label { Text = "↕ 0", Font = new Font("Consolas", 11f, FontStyle.Bold), ForeColor = FgPrimary, AutoSize = true, Margin = new Padding(8, 15, 0, 0) };
        heroTop.Controls.AddRange([_lblScore, _lblGrade, _lblSpeed]);
        hero.Controls.Add(heroTop);

        _lblTargetInfo = new Label { Text = _prefs.Target, Font = new Font("Segoe UI", 8.5f), ForeColor = FgMuted, AutoSize = true, Margin = new Padding(2, 0, 0, 8) };
        hero.Controls.Add(_lblTargetInfo);

        var metricsGrid = new TableLayoutPanel { ColumnCount = 4, RowCount = 1, Width = 460, Height = 56, BackColor = BgCard };
        for (int i = 0; i < 4; i++) metricsGrid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 25f));
        metricsGrid.Controls.Add(MakeMetricTile("TCPing", AccentCyan, out _lblTcpVal), 0, 0);
        metricsGrid.Controls.Add(MakeMetricTile("Real Delay", AccentAmber, out _lblRdVal), 1, 0);
        metricsGrid.Controls.Add(MakeMetricTile("Jitter", FgPrimary, out _lblJitVal), 2, 0);
        metricsGrid.Controls.Add(MakeMetricTile("Loss", AccentRed, out _lblLossVal), 3, 0);
        hero.Controls.Add(metricsGrid);

        var actionRow = new TableLayoutPanel { ColumnCount = 3, RowCount = 1, Width = 460, Height = 36, Margin = new Padding(0, 10, 0, 0) };
        for (int i = 0; i < 3; i++) actionRow.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 33.33f));
        var btnRefresh = MakeFullButton("↻ Refresh", BgBtn, AccentCyan);
        btnRefresh.Click += (_, _) => _engine.Refresh();
        _btnPause = MakeFullButton("⏸ Pause", BgBtn, FgPrimary);
        _btnPause.Click += (_, _) => _engine.TogglePause();
        _btnRecordTop = MakeFullButton("● Record", BgBtn, AccentRed);
        _btnRecordTop.Click += (_, _) => _engine.ToggleRecording();
        actionRow.Controls.Add(btnRefresh, 0, 0);
        actionRow.Controls.Add(_btnPause, 1, 0);
        actionRow.Controls.Add(_btnRecordTop, 2, 0);
        hero.Controls.Add(actionRow);
        stack.Controls.Add(hero);

        // --- LIVE CHART CARD ---
        var chartCard = MakeCard(490);
        var chartHeader = new Label { Text = "Live Latency (5-min window)   •   Cyan: TCPing   Amber: RD   Green: 20p window", Font = new Font("Segoe UI", 8.5f, FontStyle.Bold), ForeColor = FgSecondary, AutoSize = true, Margin = new Padding(0, 0, 0, 6) };
        _chart = new SparklineControl { Width = 460, Height = 155 };
        chartCard.Controls.Add(chartHeader);
        chartCard.Controls.Add(_chart);
        stack.Controls.Add(chartCard);

        // --- SPEED BURST & EXIT IP CARD ---
        var toolsCard = MakeCard(490);
        _btnToolsHeader = MakeSectionHeader("Speed Burst & Exit IP ▸");
        _btnToolsHeader.Click += (_, _) =>
        {
            _toolsExpandedInNormal = !_toolsExpandedInNormal;
            _toolsBody.Visible = _toolsExpandedInNormal;
            _btnToolsHeader.Text = _toolsExpandedInNormal ? "Speed Burst & Exit IP ▾" : "Speed Burst & Exit IP ▸";
        };
        toolsCard.Controls.Add(_btnToolsHeader);

        _toolsBody = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, WrapContents = false, AutoSize = true, Width = 460, BackColor = BgCard };
        var burstRow = MakeRowPanel(460, 32);
        foreach (int mb in _burstSizes)
        {
            var b = MakeChoiceButton($"{mb}MB");
            b.Click += (_, _) => { _prefs.BurstMb = mb; _prefs.Save(); RefreshConfigButtons(); };
            _burstBtns.Add(b);
            burstRow.Controls.Add(b);
        }
        _toolsBody.Controls.Add(burstRow);

        var diagBtns = new TableLayoutPanel { ColumnCount = 3, RowCount = 1, Width = 460, Height = 34, Margin = new Padding(0, 6, 0, 6) };
        for (int i = 0; i < 3; i++) diagBtns.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 33.33f));
        _btnDlBurst = MakeFullButton("↓ Download (3MB)", BgBtn, AccentGreen);
        _btnDlBurst.Click += async (_, _) => await RunDiagAsync(() => NetworkProber.RunDownloadBurstAsync(_prefs.BurstMb), $"Running {_prefs.BurstMb}MB download burst…");
        _btnUlBurst = MakeFullButton("↑ Upload (3MB)", BgBtn, AccentAmber);
        _btnUlBurst.Click += async (_, _) => await RunDiagAsync(() => NetworkProber.RunUploadBurstAsync(_prefs.BurstMb), $"Running {_prefs.BurstMb}MB upload burst…");
        _btnCheckIp = MakeFullButton("🌐 Exit IP", BgBtn, AccentCyan);
        _btnCheckIp.Click += async (_, _) => await RunDiagAsync(() => NetworkProber.CheckPublicIpAndVpnAsync(), "Checking exit IP & Mullvad status…");
        diagBtns.Controls.Add(_btnDlBurst, 0, 0);
        diagBtns.Controls.Add(_btnUlBurst, 1, 0);
        diagBtns.Controls.Add(_btnCheckIp, 2, 0);
        _toolsBody.Controls.Add(diagBtns);

        _lblDiagOutput = new Label { Text = "Tap a diagnostic button to run a one-shot test.", Font = new Font("Consolas", 8.5f), ForeColor = FgSecondary, BackColor = BgInput, AutoSize = true, MinimumSize = new Size(460, 36), MaximumSize = new Size(460, 0), Padding = new Padding(8) };
        _toolsBody.Controls.Add(_lblDiagOutput);
        toolsCard.Controls.Add(_toolsBody);
        stack.Controls.Add(toolsCard);

        // --- SESSION RECORDER & SAVED LOGS (Advanced, placed above settings) ---
        _sessionCard = MakeCard(490);
        _sessionCard.Controls.Add(new Label { Text = "Session Recorder & Logs", Font = new Font("Segoe UI", 10f, FontStyle.Bold), ForeColor = AccentCyan, AutoSize = true, Margin = new Padding(0, 0, 0, 6) });
        var recRow = MakeRowPanel(460, 34);
        _lblRecStatus = new Label { Text = "Idle • Ready to record", Font = new Font("Segoe UI", 9f), ForeColor = FgSecondary, AutoSize = true, Padding = new Padding(0, 6, 10, 0) };
        _btnRecToggle = MakePillButton("● Start Recording", Color.FromArgb(0x7F, 0x1D, 0x1D), Color.White, 9f);
        _btnRecToggle.Click += (_, _) => _engine.ToggleRecording();
        recRow.Controls.AddRange([_btnRecToggle, _lblRecStatus]);
        _sessionCard.Controls.Add(recRow);

        _savedLogsPanel = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, WrapContents = false, AutoSize = true, Width = 460, BackColor = BgCard, Margin = new Padding(0, 8, 0, 0) };
        _sessionCard.Controls.Add(_savedLogsPanel);
        stack.Controls.Add(_sessionCard);

        // --- NORMAL MODE QUICK SETTINGS ---
        _normalCard = MakeCard(490);
        _normalCard.Controls.Add(new Label { Text = "Quick Settings", Font = new Font("Segoe UI", 10f, FontStyle.Bold), ForeColor = AccentGreen, AutoSize = true, Margin = new Padding(0, 0, 0, 8) });
        _normalCard.Controls.Add(MakeFieldLabel("Show Speed in Tray Tooltip"));
        var nsRow = MakeRowPanel(460, 32);
        _btnNormSpdOn = MakeChoiceButton("On");
        _btnNormSpdOn.Click += (_, _) => { _prefs.SetSpeedEnabled(true); _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnNormSpdOff = MakeChoiceButton("Off");
        _btnNormSpdOff.Click += (_, _) => { _prefs.SetSpeedEnabled(false); _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        nsRow.Controls.AddRange([_btnNormSpdOn, _btnNormSpdOff]);
        _normalCard.Controls.Add(nsRow);

        _normalCard.Controls.Add(MakeFieldLabel("Start with Windows"));
        var nbRow = MakeRowPanel(460, 32);
        _btnNormBootOn = MakeChoiceButton("On");
        _btnNormBootOn.Click += (_, _) => SetStartWithWindows(true);
        _btnNormBootOff = MakeChoiceButton("Off");
        _btnNormBootOff.Click += (_, _) => SetStartWithWindows(false);
        nbRow.Controls.AddRange([_btnNormBootOn, _btnNormBootOff]);
        _normalCard.Controls.Add(nbRow);

        var btnNormReset = MakePillButton("↺ Reset to Defaults", BgBtn, AccentAmber, 8.5f);
        btnNormReset.Margin = new Padding(0, 10, 0, 0);
        btnNormReset.Click += (_, _) => ConfirmResetDefaults();
        _normalCard.Controls.Add(btnNormReset);
        stack.Controls.Add(_normalCard);

        // --- ADVANCED SETTINGS: 3 COLLAPSIBLE CARDS (ALL COLLAPSED BY DEFAULT) ---
        _proGroup = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, WrapContents = false, AutoSize = true, Width = 490, BackColor = BgRoot, Margin = new Padding(0) };

        // Card 1: Probing & Target
        var (probeCard, probeBody) = MakeCollapsibleCard(490, "Probing & Target");
        probeBody.Controls.Add(MakeFieldLabel("Target IP or Domain (:port optional)"));
        var tgtRow = MakeRowPanel(460, 32);
        _txtTarget = new TextBox { Text = _prefs.Target, Width = 350, BackColor = BgInput, ForeColor = FgPrimary, BorderStyle = BorderStyle.FixedSingle, Font = new Font("Segoe UI", 9.5f) };
        var btnApplyTgt = MakePillButton("Apply", Color.FromArgb(0x02, 0x84, 0xC7), Color.White, 8.5f);
        btnApplyTgt.Click += (_, _) => ApplyTarget(_txtTarget.Text);
        tgtRow.Controls.AddRange([_txtTarget, btnApplyTgt]);
        probeBody.Controls.Add(tgtRow);

        var presetsRow = new FlowLayoutPanel { FlowDirection = FlowDirection.LeftToRight, WrapContents = true, AutoSize = true, MaximumSize = new Size(460, 0), BackColor = BgCard, Margin = new Padding(0, 4, 0, 6) };
        foreach (string p in AppPrefs.DefaultPresets)
        {
            var chip = MakePillButton(p.Replace(":443", ""), BgInput, FgSecondary, 8f);
            chip.Click += (_, _) => { _txtTarget.Text = p; ApplyTarget(p); };
            presetsRow.Controls.Add(chip);
        }
        probeBody.Controls.Add(presetsRow);

        var btnCompare = MakePillButton("Compare 4 Targets (Cloudflare • Google • Mullvad • GitHub)", BgBtn, AccentCyan, 8.5f);
        btnCompare.Margin = new Padding(0, 2, 0, 8);
        btnCompare.Click += (_, _) => ShowMultiTargetCheckDialog();
        probeBody.Controls.Add(btnCompare);

        probeBody.Controls.Add(MakeFieldLabel("Measurement Mode"));
        var modeRow = MakeRowPanel(460, 32);
        _btnModeFull = MakeChoiceButton("TCPing + Real Delay (HTTPS)");
        _btnModeFull.Click += (_, _) => { _prefs.Mode = AppPrefs.MODE_FULL_HTTPS; _prefs.Save(); RefreshConfigButtons(); _engine.ReloadConfig(); };
        _btnModeTcp = MakeChoiceButton("TCPing Only");
        _btnModeTcp.Click += (_, _) => { _prefs.Mode = AppPrefs.MODE_TCP_ONLY; _prefs.Save(); RefreshConfigButtons(); _engine.ReloadConfig(); };
        modeRow.Controls.AddRange([_btnModeFull, _btnModeTcp]);
        probeBody.Controls.Add(modeRow);

        probeBody.Controls.Add(MakeFieldLabel("Steady Probe Interval"));
        var intRow = MakeRowPanel(460, 32);
        foreach (int sec in _intervals)
        {
            var b = MakeChoiceButton($"{sec}s");
            b.Click += (_, _) => { _prefs.IntervalSec = sec; _prefs.Save(); RefreshConfigButtons(); _engine.ReloadConfig(); };
            _intervalBtns.Add(b);
            intRow.Controls.Add(b);
        }
        probeBody.Controls.Add(intRow);
        _proGroup.Controls.Add(probeCard);

        // Card 2: Tray & Display
        var (dispCard, dispBody) = MakeCollapsibleCard(490, "Tray & Display");
        dispBody.Controls.Add(MakeFieldLabel("System Tray Icon"));
        var icRow = MakeRowPanel(460, 32);
        _btnIconScore = MakeChoiceButton("Health %");
        _btnIconScore.Click += (_, _) => { _prefs.IconMode = AppPrefs.ICON_SCORE; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnIconRd = MakeChoiceButton("RD ms");
        _btnIconRd.Click += (_, _) => { _prefs.IconMode = AppPrefs.ICON_REAL_MS; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnIconTcp = MakeChoiceButton("TCP ms");
        _btnIconTcp.Click += (_, _) => { _prefs.IconMode = AppPrefs.ICON_TCP_MS; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        icRow.Controls.AddRange([_btnIconScore, _btnIconRd, _btnIconTcp]);
        dispBody.Controls.Add(icRow);

        dispBody.Controls.Add(MakeFieldLabel("Metrics Shown in Tray Tooltip"));
        var showRow = MakeRowPanel(460, 32);
        _btnShowTcp = MakeChoiceButton("TCP");
        _btnShowTcp.Click += (_, _) => { _prefs.ProShowTcp = !_prefs.ProShowTcp; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnShowRd = MakeChoiceButton("RD");
        _btnShowRd.Click += (_, _) => { _prefs.ProShowRd = !_prefs.ProShowRd; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnShowJit = MakeChoiceButton("Jitter");
        _btnShowJit.Click += (_, _) => { _prefs.ProShowJitter = !_prefs.ProShowJitter; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnShowLoss = MakeChoiceButton("Loss");
        _btnShowLoss.Click += (_, _) => { _prefs.ProShowLoss = !_prefs.ProShowLoss; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        showRow.Controls.AddRange([_btnShowTcp, _btnShowRd, _btnShowJit, _btnShowLoss]);
        dispBody.Controls.Add(showRow);

        dispBody.Controls.Add(MakeFieldLabel("Metrics Averaging"));
        var maRow = MakeRowPanel(460, 32);
        _btnMetAvg1 = MakeChoiceButton("Instant");
        _btnMetAvg1.Click += (_, _) => { _prefs.MetricAvgCount = 1; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnMetAvg2 = MakeChoiceButton("2-probe");
        _btnMetAvg2.Click += (_, _) => { _prefs.MetricAvgCount = 2; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnMetAvg3 = MakeChoiceButton("3-probe");
        _btnMetAvg3.Click += (_, _) => { _prefs.MetricAvgCount = 3; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        maRow.Controls.AddRange([_btnMetAvg1, _btnMetAvg2, _btnMetAvg3]);
        dispBody.Controls.Add(maRow);

        dispBody.Controls.Add(MakeFieldLabel("Speed Display (Bytes/sec)"));
        var spRow = MakeRowPanel(460, 32);
        _btnSpdTot = MakeChoiceButton("Total ↕");
        _btnSpdTot.Click += (_, _) => { _prefs.SpeedMode = AppPrefs.SPEED_TOTAL; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnSpdSep = MakeChoiceButton("Separate ↓↑");
        _btnSpdSep.Click += (_, _) => { _prefs.SpeedMode = AppPrefs.SPEED_SEPARATE; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        _btnSpdOff = MakeChoiceButton("Off");
        _btnSpdOff.Click += (_, _) => { _prefs.SpeedMode = AppPrefs.SPEED_OFF; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); };
        spRow.Controls.AddRange([_btnSpdTot, _btnSpdSep, _btnSpdOff]);
        dispBody.Controls.Add(spRow);

        dispBody.Controls.Add(MakeFieldLabel("Speed Averaging"));
        var saRow = MakeRowPanel(460, 32);
        _btnSpdAvg1 = MakeChoiceButton("Instant");
        _btnSpdAvg1.Click += (_, _) => { _prefs.SpeedAvgSec = 1; _prefs.Save(); RefreshConfigButtons(); };
        _btnSpdAvg2 = MakeChoiceButton("2s");
        _btnSpdAvg2.Click += (_, _) => { _prefs.SpeedAvgSec = 2; _prefs.Save(); RefreshConfigButtons(); };
        _btnSpdAvg3 = MakeChoiceButton("3s");
        _btnSpdAvg3.Click += (_, _) => { _prefs.SpeedAvgSec = 3; _prefs.Save(); RefreshConfigButtons(); };
        saRow.Controls.AddRange([_btnSpdAvg1, _btnSpdAvg2, _btnSpdAvg3]);
        dispBody.Controls.Add(saRow);
        _proGroup.Controls.Add(dispCard);

        // Card 3: Behavior & Startup
        var (behCard, behBody) = MakeCollapsibleCard(490, "Behavior & Startup");
        behBody.Controls.Add(MakeFieldLabel("Auto-Refresh on Network / VPN Change"));
        var arRow = MakeRowPanel(460, 32);
        _btnAutoRefOn = MakeChoiceButton("On");
        _btnAutoRefOn.Click += (_, _) => { _prefs.AutoRefreshNetwork = true; _prefs.Save(); RefreshConfigButtons(); };
        _btnAutoRefOff = MakeChoiceButton("Off");
        _btnAutoRefOff.Click += (_, _) => { _prefs.AutoRefreshNetwork = false; _prefs.Save(); RefreshConfigButtons(); };
        arRow.Controls.AddRange([_btnAutoRefOn, _btnAutoRefOff]);
        behBody.Controls.Add(arRow);

        behBody.Controls.Add(MakeFieldLabel("Start with Windows (minimized to tray)"));
        var btRow = MakeRowPanel(460, 32);
        _btnBootOn = MakeChoiceButton("On");
        _btnBootOn.Click += (_, _) => SetStartWithWindows(true);
        _btnBootOff = MakeChoiceButton("Off");
        _btnBootOff.Click += (_, _) => SetStartWithWindows(false);
        btRow.Controls.AddRange([_btnBootOn, _btnBootOff]);
        behBody.Controls.Add(btRow);

        var btnProReset = MakePillButton("↺ Reset to Defaults", BgBtn, AccentAmber, 8.5f);
        btnProReset.Margin = new Padding(0, 10, 0, 0);
        btnProReset.Click += (_, _) => ConfirmResetDefaults();
        behBody.Controls.Add(btnProReset);
        _proGroup.Controls.Add(behCard);

        stack.Controls.Add(_proGroup);

        // --- FOOTER ---
        var footer = MakeRowPanel(490, 30);
        footer.Margin = new Padding(0, 6, 0, 16);
        var lblVer = new Label { Text = $"NetPulse v{_versionName} • Open Source", Font = new Font("Segoe UI", 8.5f), ForeColor = FgMuted, AutoSize = true, Padding = new Padding(0, 4, 12, 0) };
        var lnkRepo = new LinkLabel { Text = "github.com/Hamid080/NetPulse", Font = new Font("Segoe UI", 8.5f), LinkColor = AccentCyan, ActiveLinkColor = AccentGreen, AutoSize = true, Padding = new Padding(0, 4, 12, 0) };
        lnkRepo.LinkClicked += (_, _) => OpenUrl(UpdateChecker.RepoPage);
        var lnkUpd = new LinkLabel { Text = "Check for Updates", Font = new Font("Segoe UI", 8.5f, FontStyle.Bold), LinkColor = AccentGreen, ActiveLinkColor = AccentCyan, AutoSize = true, Padding = new Padding(0, 4, 0, 0) };
        lnkUpd.LinkClicked += async (_, _) => await CheckUpdatesInteractiveAsync();
        footer.Controls.AddRange([lblVer, lnkRepo, lnkUpd]);
        stack.Controls.Add(footer);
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
        _engine.ReloadConfig();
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
        }
        else if (offline)
        {
            _lblScore.Text = "0%"; _lblScore.ForeColor = FgMuted;
            _lblGrade.Text = "NO INTERNET"; _lblGrade.BackColor = FgMuted;
        }
        else if (phase == MonitorEngine.PhaseCalculating || latest == null)
        {
            int sec = Math.Max(1, _engine.CalcSecondsLeft);
            _lblScore.Text = "--%"; _lblScore.ForeColor = AccentCyan;
            _lblGrade.Text = $"CALCULATING {sec}…"; _lblGrade.BackColor = AccentCyan;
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

        // Update System Tray icon & tooltip (Windows NotifyIcon.Text max 63 chars)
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
        string spd = _prefs.IsSpeedEnabled ? $" ↕{ProbeResult.FormatCleanSpeed(_engine.CurrentRxBps + _engine.CurrentTxBps)}" : "";
        if (!_prefs.IsProMode)
        {
            string tip = $"NetPulse {sc}%{spd}{rec}";
            return tip.Length > 63 ? tip[..63] : tip;
        }

        var parts = new List<string> { $"{sc}%" };
        if (_prefs.ProShowTcp) parts.Add($"T:{(res.NotifTcpMs(mAvg) > 0 ? res.NotifTcpMs(mAvg) + "ms" : "ERR")}");
        if (_prefs.ProShowRd && res.RealAttempted) parts.Add($"RD:{(res.NotifRealMs(mAvg) > 0 ? res.NotifRealMs(mAvg) + "ms" : "ERR")}");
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
        _savedLogsPanel.Controls.Clear();
        var logs = SessionRecorder.LoadLogs();
        if (logs.Count == 0)
        {
            _savedLogsPanel.Controls.Add(new Label { Text = "No saved recordings yet. Tap Start Recording to log a session.", Font = new Font("Segoe UI", 8.5f), ForeColor = FgMuted, AutoSize = true });
            return;
        }

        foreach (var log in logs)
        {
            var card = new Panel { Width = 452, AutoSize = true, BackColor = BgInput, Padding = new Padding(10), Margin = new Padding(0, 0, 0, 6) };
            var fl = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, WrapContents = false, AutoSize = true, Width = 432, BackColor = BgInput };

            string title = string.IsNullOrEmpty(log.Label)
                ? $"{SessionRecorder.FormatLocalDateTime(log.StartTimeMs)}  ({SessionRecorder.FormatDuration(log.DurationSec)})"
                : $"{log.Label}  •  {SessionRecorder.FormatLocalDateTime(log.StartTimeMs)} ({SessionRecorder.FormatDuration(log.DurationSec)})";
            fl.Controls.Add(new Label { Text = title, Font = new Font("Segoe UI", 9f, FontStyle.Bold), ForeColor = string.IsNullOrEmpty(log.Label) ? FgPrimary : AccentCyan, AutoSize = true });
            fl.Controls.Add(new Label
            {
                Text = $"Score {log.AvgScore}%  •  RD {(log.AvgRealMs > 0 ? log.AvgRealMs + "ms" : "--")}{(log.P95RealMs > 0 ? $" (P95 {log.P95RealMs})" : "")}  •  TCP {(log.AvgTcpMs > 0 ? log.AvgTcpMs + "ms" : "--")}  •  Loss {log.AvgLossPct}%",
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = FgSecondary,
                AutoSize = true,
                Margin = new Padding(0, 2, 0, 6)
            });

            var row = MakeRowPanel(430, 28);
            var bDet = MakePillButton("Details", BgBtn, AccentCyan, 8f);
            bDet.Click += (_, _) => ShowSessionSummaryDialog(log);
            var bExp = MakePillButton("Export .md", BgBtn, AccentGreen, 8f);
            bExp.Click += (_, _) => ExportLog(log);
            var bDel = MakePillButton("Delete", BgBtn, AccentRed, 8f);
            bDel.Click += (_, _) => { SessionRecorder.DeleteLog(log.Id); RebuildSavedLogs(); };
            row.Controls.AddRange([bDet, bExp, bDel]);
            fl.Controls.Add(row);

            card.Controls.Add(fl);
            _savedLogsPanel.Controls.Add(card);
        }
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
            Size = new Size(440, 360),
            StartPosition = FormStartPosition.CenterParent,
            FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false,
            MinimizeBox = false,
            BackColor = BgRoot,
            ForeColor = FgPrimary,
            Font = new Font("Segoe UI", 9.5f)
        };

        var fl = new FlowLayoutPanel { Dock = DockStyle.Fill, FlowDirection = FlowDirection.TopDown, WrapContents = false, Padding = new Padding(16), BackColor = BgRoot };
        fl.Controls.Add(new Label { Text = $"Avg Score: {log.AvgScore}%   ({SessionRecorder.FormatDuration(log.DurationSec)}, {log.SampleCount} samples)", Font = new Font("Segoe UI", 12f, FontStyle.Bold), ForeColor = AccentGreen, AutoSize = true });
        fl.Controls.Add(new Label { Text = $"{SessionRecorder.FormatLocalDateTime(log.StartTimeMs)} → {SessionRecorder.FormatLocalTime(log.EndTimeMs)}  •  {log.TimezoneLabel}", Font = new Font("Segoe UI", 8.5f), ForeColor = FgMuted, AutoSize = true, Margin = new Padding(0, 2, 0, 10) });

        string rdRange = log.AvgRealMs > 0 ? $"{log.AvgRealMs}ms  (min {log.MinRealMs} / p95 {log.P95RealMs} / max {log.MaxRealMs})" : "--";
        string tcpRange = log.AvgTcpMs > 0 ? $"{log.AvgTcpMs}ms  (min {log.MinTcpMs} / p95 {log.P95TcpMs} / max {log.MaxTcpMs})" : "--";
        fl.Controls.Add(new Label
        {
            Text = $"RD:    {rdRange}\nTCP:   {tcpRange}\nJit:   {log.AvgJitterMs} ms   |   Loss: {log.AvgLossPct}%",
            Font = new Font("Consolas", 9f),
            ForeColor = FgPrimary,
            BackColor = BgCard,
            AutoSize = true,
            MinimumSize = new Size(390, 68),
            Padding = new Padding(10),
            Margin = new Padding(0, 0, 0, 10)
        });

        fl.Controls.Add(new Label { Text = "Optional Label / Note:", Font = new Font("Segoe UI", 8.5f, FontStyle.Bold), ForeColor = FgSecondary, AutoSize = true });
        var txtLabel = new TextBox { Text = log.Label, PlaceholderText = "e.g. Home Fiber + Mullvad DE", Width = 390, BackColor = BgCard, ForeColor = FgPrimary, BorderStyle = BorderStyle.FixedSingle, Margin = new Padding(0, 4, 0, 12) };
        fl.Controls.Add(txtLabel);

        var btns = MakeRowPanel(390, 34);
        var bClose = MakePillButton("Save & Close", BgBtn, FgPrimary, 9f);
        bClose.Click += (_, _) =>
        {
            string nl = txtLabel.Text.Trim();
            if (nl != log.Label) { SessionRecorder.UpdateLogLabel(log.Id, nl); RebuildSavedLogs(); }
            dlg.Close();
        };
        var bExp = MakePillButton("Export .md", Color.FromArgb(0x02, 0x84, 0xC7), Color.White, 9f);
        bExp.Click += (_, _) =>
        {
            string nl = txtLabel.Text.Trim();
            var toExp = log;
            if (nl != log.Label) { toExp = SessionRecorder.UpdateLogLabel(log.Id, nl) ?? log; RebuildSavedLogs(); }
            ExportLog(toExp);
            dlg.Close();
        };
        btns.Controls.AddRange([bClose, bExp]);
        fl.Controls.Add(btns);
        dlg.Controls.Add(fl);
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
            Size = new Size(440, 260),
            StartPosition = FormStartPosition.CenterParent,
            FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false,
            MinimizeBox = false,
            BackColor = BgRoot,
            ForeColor = FgPrimary
        };

        var fl = new FlowLayoutPanel { Dock = DockStyle.Fill, FlowDirection = FlowDirection.TopDown, WrapContents = false, Padding = new Padding(16), BackColor = BgRoot };
        fl.Controls.Add(new Label { Text = "Fresh single-socket TCP + HTTPS probe to 4 servers in parallel:", Font = new Font("Segoe UI", 9f), ForeColor = FgSecondary, AutoSize = true, Margin = new Padding(0, 0, 0, 10) });

        var box = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, WrapContents = false, AutoSize = true, MinimumSize = new Size(390, 108), BackColor = BgCard, Padding = new Padding(10), Margin = new Padding(0, 0, 0, 12) };
        var rows = new Label[targets.Length];
        for (int i = 0; i < targets.Length; i++)
        {
            rows[i] = new Label { Text = $"{targets[i].Label,-11} Probing…", Font = new Font("Consolas", 9.5f), ForeColor = FgSecondary, AutoSize = true, Margin = new Padding(0, 2, 0, 2) };
            box.Controls.Add(rows[i]);
        }
        fl.Controls.Add(box);

        var bClose = MakePillButton("Close", BgBtn, FgPrimary, 9f);
        bClose.Click += (_, _) => dlg.Close();
        fl.Controls.Add(bClose);
        dlg.Controls.Add(fl);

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
            Size = new Size(430, 250),
            StartPosition = FormStartPosition.CenterParent,
            FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false,
            MinimizeBox = false,
            BackColor = BgRoot,
            ForeColor = FgPrimary
        };
        var fl = new FlowLayoutPanel { Dock = DockStyle.Fill, FlowDirection = FlowDirection.TopDown, WrapContents = false, Padding = new Padding(18), BackColor = BgRoot };
        fl.Controls.Add(new Label { Text = "Choose Your Mode", Font = new Font("Segoe UI", 13f, FontStyle.Bold), ForeColor = FgPrimary, AutoSize = true });
        fl.Controls.Add(new Label { Text = "You can switch anytime from the top bar.", Font = new Font("Segoe UI", 9f), ForeColor = FgSecondary, AutoSize = true, Margin = new Padding(0, 2, 0, 14) });

        var bNorm = MakeFullButton("Normal Mode — Clean tray tooltip & simple settings", BgCard, AccentGreen);
        bNorm.Width = 376; bNorm.Height = 46; bNorm.Margin = new Padding(0, 0, 0, 8);
        bNorm.Click += (_, _) => { _prefs.AppMode = AppPrefs.APP_MODE_NORMAL; _prefs.FirstLaunchDone = true; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); dlg.Close(); };

        var bAdv = MakeFullButton("Advanced Mode — Full controls, recorder & multi-target check", BgCard, AccentCyan);
        bAdv.Width = 376; bAdv.Height = 46;
        bAdv.Click += (_, _) => { _prefs.AppMode = AppPrefs.APP_MODE_PRO; _prefs.FirstLaunchDone = true; _prefs.Save(); RefreshConfigButtons(); _engine.NotifyDisplayPrefsChanged(); dlg.Close(); };

        fl.Controls.AddRange([bNorm, bAdv]);
        dlg.Controls.Add(fl);
        dlg.ShowDialog(this);
    }

    private async Task RunDiagAsync(Func<Task<string>> work, string progressText)
    {
        _btnCheckIp.Enabled = _btnDlBurst.Enabled = _btnUlBurst.Enabled = false;
        _lblDiagOutput.Text = progressText;
        try
        {
            string res = await work();
            _lblDiagOutput.Text = res;
        }
        finally
        {
            _btnCheckIp.Enabled = _btnDlBurst.Enabled = _btnUlBurst.Enabled = true;
        }
    }

    private async Task MaybeAutoCheckUpdatesAsync()
    {
        long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if (now - _prefs.LastUpdateCheckMs < 6L * 3600L * 1000L) return;
        _prefs.LastUpdateCheckMs = now;
        _prefs.Save();
        var info = await UpdateChecker.CheckLatestAsync(_versionName);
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
        _btnRecordTop.Visible = pro;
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

        for (int i = 0; i < _burstSizes.Length; i++) StyleChoice(_burstBtns[i], _burstSizes[i] == _prefs.BurstMb);
        _btnDlBurst.Text = $"↓ Download ({_prefs.BurstMb}MB)";
        _btnUlBurst.Text = $"↑ Upload ({_prefs.BurstMb}MB)";
    }

    // --- UI FACTORY HELPERS ---
    private static FlowLayoutPanel MakeCard(int width) => new()
    {
        FlowDirection = FlowDirection.TopDown,
        WrapContents = false,
        AutoSize = true,
        AutoSizeMode = AutoSizeMode.GrowAndShrink,
        Width = width,
        BackColor = BgCard,
        Padding = new Padding(12),
        Margin = new Padding(0, 0, 0, 10)
    };

    private static (FlowLayoutPanel Card, FlowLayoutPanel Body) MakeCollapsibleCard(int width, string title)
    {
        var card = MakeCard(width);
        var hdr = MakeSectionHeader(title + " ▸");
        var body = new FlowLayoutPanel
        {
            FlowDirection = FlowDirection.TopDown,
            WrapContents = false,
            AutoSize = true,
            Width = width - 24,
            BackColor = BgCard,
            Visible = false,
            Margin = new Padding(0, 6, 0, 0)
        };
        hdr.Click += (_, _) =>
        {
            body.Visible = !body.Visible;
            hdr.Text = title + (body.Visible ? " ▾" : " ▸");
        };
        card.Controls.Add(hdr);
        card.Controls.Add(body);
        return (card, body);
    }

    private static Button MakeSectionHeader(string text)
    {
        var b = new Button
        {
            Text = text,
            Font = new Font("Segoe UI", 10f, FontStyle.Bold),
            ForeColor = AccentCyan,
            BackColor = BgCard,
            FlatStyle = FlatStyle.Flat,
            TextAlign = ContentAlignment.MiddleLeft,
            AutoSize = true,
            Cursor = Cursors.Hand
        };
        b.FlatAppearance.BorderSize = 0;
        b.FlatAppearance.MouseOverBackColor = BgBtn;
        return b;
    }

    private static FlowLayoutPanel MakeRowPanel(int width, int height) => new()
    {
        FlowDirection = FlowDirection.LeftToRight,
        WrapContents = false,
        AutoSize = true,
        MinimumSize = new Size(width, height),
        BackColor = Color.Transparent,
        Margin = new Padding(0, 0, 0, 4)
    };

    private static Label MakeFieldLabel(string text) => new()
    {
        Text = text,
        Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
        ForeColor = FgSecondary,
        AutoSize = true,
        Margin = new Padding(0, 6, 0, 4)
    };

    private static Panel MakeMetricTile(string title, Color valColor, out Label valLabel)
    {
        var p = new Panel { Dock = DockStyle.Fill, BackColor = BgInput, Margin = new Padding(3), Padding = new Padding(6) };
        var lblT = new Label { Text = title, Font = new Font("Segoe UI", 8f), ForeColor = FgMuted, Dock = DockStyle.Top, Height = 16 };
        valLabel = new Label { Text = "--", Font = new Font("Segoe UI", 11f, FontStyle.Bold), ForeColor = valColor, Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleLeft };
        p.Controls.Add(valLabel);
        p.Controls.Add(lblT);
        return p;
    }

    private static Button MakePillButton(string text, Color bg, Color fg, float fontSize)
    {
        var b = new Button
        {
            Text = text,
            BackColor = bg,
            ForeColor = fg,
            FlatStyle = FlatStyle.Flat,
            Font = new Font("Segoe UI", fontSize, FontStyle.Bold),
            AutoSize = true,
            Padding = new Padding(8, 3, 8, 3),
            Margin = new Padding(0, 0, 6, 4),
            Cursor = Cursors.Hand
        };
        b.FlatAppearance.BorderSize = 0;
        return b;
    }

    private static Button MakeFullButton(string text, Color bg, Color fg)
    {
        var b = new Button
        {
            Text = text,
            BackColor = bg,
            ForeColor = fg,
            FlatStyle = FlatStyle.Flat,
            Font = new Font("Segoe UI", 9f, FontStyle.Bold),
            Dock = DockStyle.Fill,
            Margin = new Padding(3, 0, 3, 0),
            Cursor = Cursors.Hand
        };
        b.FlatAppearance.BorderSize = 1;
        b.FlatAppearance.BorderColor = BorderSubtle;
        return b;
    }

    private static Button MakeChoiceButton(string text)
    {
        var b = new Button
        {
            Text = text,
            FlatStyle = FlatStyle.Flat,
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            AutoSize = true,
            Padding = new Padding(8, 3, 8, 3),
            Margin = new Padding(0, 0, 6, 2),
            Cursor = Cursors.Hand
        };
        b.FlatAppearance.BorderSize = 1;
        return b;
    }

    private static void StyleChoice(Button b, bool active)
    {
        b.BackColor = active ? Color.FromArgb(0x02, 0x84, 0xC7) : BgInput;
        b.ForeColor = active ? Color.White : FgSecondary;
        b.FlatAppearance.BorderColor = active ? AccentCyan : BorderSubtle;
    }
}
