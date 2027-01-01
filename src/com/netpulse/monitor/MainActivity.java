package com.netpulse.monitor;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity implements LiveState.Listener, OutageAlertManager.StateListener {

    private static final int REQ_NOTIF_PERM = 101;

    private final ExecutorService diagExec = Executors.newSingleThreadExecutor();

    // Header & Hero views
    private TextView tvTransport;
    private Button btnRefresh;
    private Button btnPauseResume;
    private Button btnExit;
    private Button btnAppNormal;
    private Button btnAppPro;
    private TextView tvScore;
    private TextView tvGrade;
    private TextView tvNetStatus;
    private TextView tvLiveSpeed;
    private TextView tvTcpVal;
    private TextView tvTcpSub;
    private TextView tvRealVal;
    private TextView tvRealSub;
    private TextView tvJitterVal;
    private TextView tvLossVal;
    private TextView tvTargetInfo;
    private TextView tvBaselineDelta;
    private SparklineView sparklineView;

    // v4.0 Verdict Banner & Dual Hero (Flow Score) views
    private LinearLayout verdictBanner;
    private TextView tvBannerTitle;
    private TextView tvBannerSub;
    private Button btnBannerAction;
    private String bannerActionKey = "shaping";
    private TextView tvFlowScore;
    private TextView tvFlowLabel;
    private TextView tvFlowMode;
    private TextView tvFlowAge;
    private TextView tvDiagFlowScore;
    private TextView tvDiagFlowLabel;
    private TextView tvDiagFlowMode;
    private TextView tvDiagFlowAge;
    private Button btnQuickBurst;
    private Button btnQuickSite;
    private Button btnQuickRec;
    private LinearLayout toolsCard;
    private boolean toolsExpanded = false;

    // v4.0 Diagnostics additions
    private boolean diagHideUrls = true;
    private boolean verdictFa = false;
    private Button btnDiagHideUrls;
    private Button btnDiagExportMd;
    private LinearLayout evidenceCard;
    private TextView tvEvPrimary;
    private TextView tvEvSecondary;
    private TextView tvEvBullets;
    private TextView tvEvHint;
    private Button btnEvEn;
    private Button btnEvFa;
    private ShapingChartView shapingChartView;
    private ShapingProbe.Result lastShapingResult;
    private SiteProbe.Result lastSiteResult;
    private MtuProbe.Result lastMtuResult;
    private BufferbloatProbe.Result lastBufferbloatResult;
    private DiagnosticEngine.DomesticVsIntlResult lastDomIntlResult;
    private DiagnosticEngine.SpeedTestResult lastSpeedResult;
    private String lastFlowContextKey = "";
    private VpnCompareSession.DiffReport lastVpnDiff;
    private EditText etSiteUrl;
    private LinearLayout siteChipsContainer;
    private Button btnVpnAbStep;
    private Button btnVpnAbReset;
    private TextView tvVpnAbHint;
    private ConnectivityManager.NetworkCallback vpnFlipCallback;
    private LinearLayout baselinesContainer;
    private LinearLayout monitorBaselineSummary;
    private TextView tvMonitorBaselineText;
    private EditText etDomesticUrls;
    private ScrollView mainScrollView;
    private View diagEvidenceAnchor;

    // Speed burst & diagnostics views
    private TextView tvToolsHeader;
    private LinearLayout toolsBody;
    private boolean toolsExpandedInNormal = false;
    private final int[] burstSizes = new int[]{1, 2, 3, 5, 10, 25, 50, 100};
    private final List<Button> burstSizeButtons = new ArrayList<>();
    private Button btnDownloadBurst;
    private Button btnUploadBurst;
    private Button btnCheckIp;
    private TextView tvDiagOutput;

    // Config views
    private LinearLayout normalSettingsCard;
    private Button btnNormalSpeedOn;
    private Button btnNormalSpeedOff;
    private Button btnNormalScreen30s;
    private Button btnNormalScreenOff;
    private LinearLayout outageAlertBanner;
    private TextView tvOutageBannerTitle;
    private TextView tvOutageBannerSub;
    private TextView tvNormOutageTitle;
    private TextView tvProOutageTitle;
    private Button btnNormOutageOn;
    private Button btnNormOutageOff;
    private final List<Button> normOutageThresholdBtns = new ArrayList<>();
    private final List<Button> normOutageDurationBtns = new ArrayList<>();
    private Button btnProOutageOn;
    private Button btnProOutageOff;
    private final List<Button> proOutageThresholdBtns = new ArrayList<>();
    private final List<Button> proOutageDurationBtns = new ArrayList<>();
    private LinearLayout proSettingsCard;
    private EditText etTarget;
    private LinearLayout presetsContainer;
    private Button btnModeFull;
    private Button btnModeTcp;
    private final List<Button> intervalButtons = new ArrayList<>();
    private final int[] intervals = new int[]{2, 5, 10, 15, 30};
    private final List<Button> mobileIntervalButtons = new ArrayList<>();
    private final int[] mobileIntervals = new int[]{5, 10, 15, 20, 30};
    private Button btnIconScore;
    private Button btnIconReal;
    private Button btnIconTcp;
    private Button btnSpeedTotal;
    private Button btnSpeedSep;
    private Button btnSpeedOff;
    private Button btnSpeedAvg1;
    private Button btnSpeedAvg2;
    private Button btnSpeedAvg3;
    private Button btnMetricAvg1;
    private Button btnMetricAvg2;
    private Button btnMetricAvg3;
    private Button btnProShowTcp;
    private Button btnProShowRd;
    private Button btnProShowJitter;
    private Button btnProShowLoss;
    private Button btnAutoRefreshOn;
    private Button btnAutoRefreshOff;
    private Button btnProScreenKeep;
    private Button btnProScreen30s;
    private Button btnProScreen60s;
    private Button btnProScreenOff;

    // Session recorder & saved logs views (Advanced Mode)
    private TextView tvTopRecBadge;
    private LinearLayout sessionCard;
    private TextView tvRecStatus;
    private Button btnRecordToggle;

    // Top-level tabs (Monitor | Diagnostics) & Diagnostics Suite state
    private Button btnTabMonitor;
    private Button btnTabDiagnostics;
    private LinearLayout monitorTabContainer;
    private LinearLayout diagnosticsTabContainer;
    private boolean showingDiagnosticsTab = false;
    private boolean diagRedactIp = true;
    private final AtomicBoolean diagRunning = new AtomicBoolean(false);
    private final AtomicBoolean diagCancel = new AtomicBoolean(false);
    private LinearLayout quicBlockedRow;
    private TextView tvQuicTag;
    private TextView btnQuicRefresh;
    private final AtomicBoolean quicCheckInFlight = new AtomicBoolean(false);
    private volatile long lastQuicCheckMs = 0L;
    private volatile String lastQuicTransport = "";
    private volatile Boolean lastQuicOpen = null;
    private volatile boolean wasOnlineForQuic = false;
    private static final long QUIC_RECHECK_INTERVAL_MS = 10L * 60L * 1000L;
    private static final long QUIC_MIN_RECHECK_MS = 15_000L;
    private Button btnDiagRunAll;
    private Button btnDiagStop;
    private Button btnDiagRedact;
    private Button btnDiagExportHtml;
    private TextView tvDiagSuiteStatus;
    private final Map<String, TextView> diagBadges = new LinkedHashMap<>();
    private final Map<String, TextView> diagHeadlines = new LinkedHashMap<>();
    private final Map<String, TextView> diagDetails = new LinkedHashMap<>();
    private final Map<String, DiagnosticEngine.ModuleResult> diagLastResults = new LinkedHashMap<>();
    private LinearLayout savedLogsContainer;
    private final Handler recHandler = new Handler(Looper.getMainLooper());
    private final Runnable recTicker = new Runnable() {
        @Override
        public void run() {
            updateRecorderUi();
            if (SessionRecorder.isRecording()) {
                recHandler.postDelayed(this, 1000L);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        diagRedactIp = Prefs.isRedactIpDefault(this);
        diagHideUrls = Prefs.isHideTestedUrls(this);
        buildUi();
        requestNotificationPermissionIfNeeded();
        loadPersistedVpnAbState();
        refreshFlowAndVerdictUi();

        if (!LiveState.isRunning()) {
            NetMonitorService.startService(this);
        }

        if (!Prefs.isFirstLaunchDone(this)) {
            showFirstLaunchModeDialog();
        } else {
            checkForUpdates(false);
        }
    }

    private void showFirstLaunchModeDialog() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(20), dp(22), dp(20), dp(18));
        container.setBackground(makeRoundedBg(0xFF0F172A, 0xFF334155, dp(20)));

        TextView tvTitle = makeText("Welcome to NetPulse", 20, 0xFFF8FAFC, true);
        tvTitle.setGravity(Gravity.CENTER);
        container.addView(tvTitle, lpMatchWrap(0, 0, 0, dp(4)));

        TextView tvSub = makeText("Choose your monitoring style", 13, 0xFF94A3B8, false);
        tvSub.setGravity(Gravity.CENTER);
        container.addView(tvSub, lpMatchWrap(0, 0, 0, dp(16)));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(container)
                .setCancelable(false)
                .create();

        LinearLayout normalCard = makeModeOptionCard(
                "Normal",
                "SIMPLE",
                0xFF22C55E,
                "Clean 1-line notification with Health % and optional speed. Auto-refreshes on network changes with battery-saving defaults.",
                "Start in Normal Mode  →"
        );
        normalCard.setOnClickListener(v -> {
            Prefs.setFirstLaunchDone(this, true);
            setAppMode(Prefs.APP_MODE_NORMAL);
            dialog.dismiss();
        });
        container.addView(normalCard, lpMatchWrap(0, 0, 0, dp(12)));

        LinearLayout advCard = makeModeOptionCard(
                "Advanced",
                "FULL CONTROL",
                0xFF38BDF8,
                "Detailed notification metrics (TCP, RD, Jitter, Loss), action buttons, custom targets, probe intervals & averaging.",
                "Start in Advanced Mode  →"
        );
        advCard.setOnClickListener(v -> {
            Prefs.setFirstLaunchDone(this, true);
            setAppMode(Prefs.APP_MODE_PRO);
            dialog.dismiss();
        });
        container.addView(advCard, lpMatchWrap(0, 0, 0, dp(14)));

        TextView tvHint = makeText("You can switch between Normal and Advanced anytime from the top bar.", 11.5f, 0xFF64748B, false);
        tvHint.setGravity(Gravity.CENTER);
        container.addView(tvHint, lpMatchWrap(0, 0, 0, 0));

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        }
        dialog.show();
    }


    private LinearLayout makeModeOptionCard(String title, String badgeText, int accentColor, String desc, String ctaText) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(15), dp(14), dp(15), dp(14));
        card.setBackground(makeRoundedBg(0xFF131B2E, accentColor, dp(14)));
        card.setClickable(true);
        card.setFocusable(true);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(header, lpMatchWrap(0, 0, 0, dp(6)));

        header.addView(makeText(title, 16, 0xFFF8FAFC, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = makeText(badgeText, 10, 0xFF0B0F17, true);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        badge.setBackground(makeRoundedBg(accentColor, 0, dp(10)));
        header.addView(badge);

        TextView tvDesc = makeText(desc, 12.5f, 0xFFCBD5E1, false);
        tvDesc.setLineSpacing(dp(2), 1f);
        card.addView(tvDesc, lpMatchWrap(0, 0, 0, dp(10)));

        TextView tvCta = makeText(ctaText, 12.5f, accentColor, true);
        card.addView(tvCta);

        return card;
    }

    @Override
    protected void onStart() {
        super.onStart();
        LiveState.addListener(this);
        OutageAlertManager.addStateListener(this);
        registerVpnFlipCallback();
        updateRecorderUi();
        rebuildSavedLogs();
        rebuildBaselinesUi();
        loadPersistedVpnAbState();
        refreshFlowAndVerdictUi();
        if (SessionRecorder.isRecording()) {
            recHandler.removeCallbacks(recTicker);
            recHandler.post(recTicker);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Prefs.wasRunning(this) && !LiveState.isRunning()) {
            NetMonitorService.startService(this);
        }
    }

    @Override
    protected void onStop() {
        unregisterVpnFlipCallback();
        recHandler.removeCallbacks(recTicker);
        OutageAlertManager.removeStateListener(this);
        LiveState.removeListener(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        diagCancel.set(true);
        diagExec.shutdownNow();
        super.onDestroy();
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF_PERM);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIF_PERM && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            NetMonitorService.startService(this);
        }
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        mainScrollView = scroll;
        scroll.setBackgroundColor(0xFF0B0F17);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(14), dp(14), dp(24));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 1. TOP BAR (Title + Pause/Resume + Exit)
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(topBar, lpMatchWrap(0, 0, 0, dp(12)));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        topBar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleCol.addView(titleRow);

        titleRow.addView(makeText("NetPulse", 22, 0xFFF8FAFC, true));

        tvTopRecBadge = makeText("● REC", 10.5f, 0xFFFFFFFF, true);
        tvTopRecBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        tvTopRecBadge.setBackground(makeRoundedBg(0xFFDC2626, 0xFFF87171, dp(10)));
        tvTopRecBadge.setVisibility(View.GONE);
        tvTopRecBadge.setOnClickListener(v -> toggleSessionRecording());
        titleRow.addView(tvTopRecBadge, lpWrapWrap(dp(8), 0, 0, 0));

        tvTransport = makeText("Detecting network…", 12, 0xFF94A3B8, false);
        titleCol.addView(tvTransport);

        btnRefresh = makePillButton("↻", 0xFF0284C7, 0xFFFFFFFF);
        btnRefresh.setPadding(dp(12), dp(8), dp(12), dp(8));
        btnRefresh.setOnClickListener(v -> {
            requestNotificationPermissionIfNeeded();
            NetMonitorService.sendAction(this, NetMonitorService.ACTION_PROBE_NOW);
        });
        topBar.addView(btnRefresh, lpWrapWrap(0, 0, dp(5), 0));

        btnPauseResume = makePillButton("PAUSE", 0xFFD97706, 0xFFFFFFFF);
        btnPauseResume.setPadding(dp(11), dp(8), dp(11), dp(8));
        btnPauseResume.setOnClickListener(v -> {
            if (!LiveState.isRunning()) {
                requestNotificationPermissionIfNeeded();
                NetMonitorService.startService(this);
            } else {
                NetMonitorService.sendAction(this, NetMonitorService.ACTION_PAUSE_TOGGLE);
            }
        });
        topBar.addView(btnPauseResume, lpWrapWrap(0, 0, dp(5), 0));

        btnExit = makePillButton("EXIT", 0xFFDC2626, 0xFFFFFFFF);
        btnExit.setPadding(dp(11), dp(8), dp(11), dp(8));
        btnExit.setOnClickListener(v -> {
            NetMonitorService.sendAction(this, NetMonitorService.ACTION_STOP);
            finishAffinity();
        });
        topBar.addView(btnExit);

        // 1a. MAIN NAVIGATION TABS (Monitor | Diagnostics)
        LinearLayout navTabBar = new LinearLayout(this);
        navTabBar.setOrientation(LinearLayout.HORIZONTAL);
        navTabBar.setPadding(dp(3), dp(3), dp(3), dp(3));
        navTabBar.setBackground(makeRoundedBg(0xFF131B2E, 0xFF243249, dp(12)));
        root.addView(navTabBar, lpMatchWrap(0, 0, 0, dp(10)));

        btnTabMonitor = makeChoiceButton("Monitor");
        btnTabMonitor.setOnClickListener(v -> switchMainTab(false));
        btnTabDiagnostics = makeChoiceButton("Diagnostics");
        btnTabDiagnostics.setOnClickListener(v -> switchMainTab(true));
        navTabBar.addView(btnTabMonitor, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        navTabBar.addView(new View(this), new LinearLayout.LayoutParams(dp(4), 1));
        navTabBar.addView(btnTabDiagnostics, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 1a-ii. ACTIVE OUTAGE ALERT BANNER (visible on both tabs while ringing)
        outageAlertBanner = new LinearLayout(this);
        outageAlertBanner.setOrientation(LinearLayout.HORIZONTAL);
        outageAlertBanner.setGravity(Gravity.CENTER_VERTICAL);
        outageAlertBanner.setPadding(dp(12), dp(10), dp(10), dp(10));
        outageAlertBanner.setBackground(makeRoundedBg(0xFF450A0A, 0xFFEF4444, dp(12)));
        outageAlertBanner.setVisibility(View.GONE);
        root.addView(outageAlertBanner, lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout obCol = new LinearLayout(this);
        obCol.setOrientation(LinearLayout.VERTICAL);
        outageAlertBanner.addView(obCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvOutageBannerTitle = makeText("⚠ Outage Alert Active", 12.5f, 0xFFFCA5A5, true);
        obCol.addView(tvOutageBannerTitle);
        tvOutageBannerSub = makeText("Playing universal in-app error sound", 10.5f, 0xFFFECACA, false);
        obCol.addView(tvOutageBannerSub, lpMatchWrap(0, dp(1), 0, 0));

        Button btnStopAlertBanner = makePillButton("Stop Alert", 0xFFDC2626, 0xFFFFFFFF);
        btnStopAlertBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        btnStopAlertBanner.setPadding(dp(11), dp(7), dp(11), dp(7));
        btnStopAlertBanner.setOnClickListener(v -> OutageAlertManager.stopAlertByUser(this));
        outageAlertBanner.addView(btnStopAlertBanner, lpWrapWrap(dp(8), 0, 0, 0));

        monitorTabContainer = new LinearLayout(this);
        monitorTabContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(monitorTabContainer, lpMatchWrap(0, 0, 0, 0));

        // 1b. VERDICT BANNER (tap → jump to Diagnostics evidence)
        verdictBanner = new LinearLayout(this);
        verdictBanner.setOrientation(LinearLayout.HORIZONTAL);
        verdictBanner.setGravity(Gravity.CENTER_VERTICAL);
        verdictBanner.setPadding(dp(12), dp(9), dp(10), dp(9));
        verdictBanner.setBackground(makeRoundedBg(0xFF131B2E, 0xFF334155, dp(12)));
        verdictBanner.setOnClickListener(v -> jumpToDiagnosticsEvidence());
        monitorTabContainer.addView(verdictBanner, lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout vbCol = new LinearLayout(this);
        vbCol.setOrientation(LinearLayout.VERTICAL);
        verdictBanner.addView(vbCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvBannerTitle = makeText("Inconclusive · Low confidence", 12.5f, 0xFF38BDF8, true);
        vbCol.addView(tvBannerTitle);

        tvBannerSub = makeText("Run Bottleneck Check to measure real flow & shaping", 11, 0xFF94A3B8, false);
        vbCol.addView(tvBannerSub, lpMatchWrap(0, dp(1), 0, 0));

        btnBannerAction = makePillButton("Run Check", 0xFF1E293B, 0xFF38BDF8);
        btnBannerAction.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        btnBannerAction.setPadding(dp(10), dp(5), dp(10), dp(5));
        btnBannerAction.setOnClickListener(v -> {
            switchMainTab(true);
            if ("vpn_ab".equals(bannerActionKey)) {
                runVpnAbAction();
            } else if ("site".equals(bannerActionKey)) {
                if (etSiteUrl != null) etSiteUrl.requestFocus();
            } else {
                runSingleDiagnostic(bannerActionKey.isEmpty() ? "shaping" : bannerActionKey);
            }
        });
        verdictBanner.addView(btnBannerAction, lpWrapWrap(dp(8), 0, 0, 0));

        // 1c. MODE SWITCH BAR (Normal / Advanced)
        LinearLayout modeBar = new LinearLayout(this);
        modeBar.setOrientation(LinearLayout.HORIZONTAL);
        modeBar.setPadding(dp(3), dp(3), dp(3), dp(3));
        modeBar.setBackground(makeRoundedBg(0xFF131B2E, 0xFF1E293B, dp(12)));
        monitorTabContainer.addView(modeBar, lpMatchWrap(0, 0, 0, dp(10)));

        btnAppNormal = makeChoiceButton("Normal");
        btnAppNormal.setOnClickListener(v -> setAppMode(Prefs.APP_MODE_NORMAL));
        btnAppPro = makeChoiceButton("Advanced");
        btnAppPro.setOnClickListener(v -> setAppMode(Prefs.APP_MODE_PRO));

        modeBar.addView(btnAppNormal, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        modeBar.addView(new View(this), new LinearLayout.LayoutParams(dp(4), 1));
        modeBar.addView(btnAppPro, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 2. DUAL HERO QUALITY CARD (Link Health % | Flow Score %)
        LinearLayout hero = makeCard();
        monitorTabContainer.addView(hero, lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout dualRow = new LinearLayout(this);
        dualRow.setOrientation(LinearLayout.HORIZONTAL);
        hero.addView(dualRow, lpMatchWrap(0, 0, 0, dp(9)));

        // Left Score: Link Health % (pure latency/jitter/loss)
        LinearLayout linkBox = new LinearLayout(this);
        linkBox.setOrientation(LinearLayout.VERTICAL);
        linkBox.setGravity(Gravity.CENTER_HORIZONTAL);
        linkBox.setPadding(dp(10), dp(10), dp(10), dp(10));
        linkBox.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(12)));
        dualRow.addView(linkBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        linkBox.addView(makeText("LINK HEALTH", 10, 0xFF94A3B8, true));
        tvScore = makeText("--", 36, 0xFF38BDF8, true);
        linkBox.addView(tvScore, lpWrapWrap(0, dp(1), 0, dp(1)));
        tvGrade = makeText("MEASURING", 12, 0xFFF8FAFC, true);
        linkBox.addView(tvGrade);
        tvNetStatus = makeText("Probing…", 10.5f, 0xFF94A3B8, false);
        linkBox.addView(tvNetStatus);

        dualRow.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));

        // Right Score: Flow Score % (throughput/shaping/stalls/baseline)
        LinearLayout flowBox = new LinearLayout(this);
        flowBox.setOrientation(LinearLayout.VERTICAL);
        flowBox.setGravity(Gravity.CENTER_HORIZONTAL);
        flowBox.setPadding(dp(10), dp(10), dp(10), dp(10));
        flowBox.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(12)));
        flowBox.setOnClickListener(v -> openFlowScoreDialog());
        dualRow.addView(flowBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout flowHdrRow = new LinearLayout(this);
        flowHdrRow.setOrientation(LinearLayout.HORIZONTAL);
        flowHdrRow.setGravity(Gravity.CENTER_VERTICAL);
        flowHdrRow.addView(makeText("FLOW SCORE", 10, 0xFF94A3B8, true));
        tvFlowMode = makeText("UNTESTED", 8.5f, 0xFF94A3B8, true);
        tvFlowMode.setPadding(dp(5), dp(1), dp(5), dp(1));
        tvFlowMode.setBackground(makeRoundedBg(0xFF1E293B, 0xFF334155, dp(6)));
        flowHdrRow.addView(tvFlowMode, lpWrapWrap(dp(5), 0, 0, 0));
        flowBox.addView(flowHdrRow, lpWrapWrap(0, 0, 0, 0));

        tvFlowScore = makeText("--", 36, 0xFF64748B, true);
        flowBox.addView(tvFlowScore, lpWrapWrap(0, dp(1), 0, dp(1)));
        tvFlowLabel = makeText("UNTESTED", 12, 0xFF94A3B8, true);
        flowBox.addView(tvFlowLabel);
        tvFlowAge = makeText("Tap for info", 10.5f, 0xFF38BDF8, false);
        flowBox.addView(tvFlowAge);

        // Compact 4-Metric Strip (TCP | RD | Jit | Loss)
        LinearLayout stripRow = new LinearLayout(this);
        stripRow.setOrientation(LinearLayout.HORIZONTAL);
        hero.addView(stripRow, lpMatchWrap(0, 0, 0, dp(6)));

        tvTcpVal = makeText("--", 14.5f, 0xFF38BDF8, true);
        tvTcpSub = makeText("avg --", 9.5f, 0xFF64748B, false);
        stripRow.addView(makeCompactMetricBox("TCP", tvTcpVal, tvTcpSub),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        stripRow.addView(new View(this), new LinearLayout.LayoutParams(dp(5), 1));

        tvRealVal = makeText("--", 14.5f, 0xFFF59E0B, true);
        tvRealSub = makeText("avg --", 9.5f, 0xFF64748B, false);
        stripRow.addView(makeCompactMetricBox("RD", tvRealVal, tvRealSub),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        stripRow.addView(new View(this), new LinearLayout.LayoutParams(dp(5), 1));

        tvJitterVal = makeText("--", 14.5f, 0xFFA78BFA, true);
        stripRow.addView(makeCompactMetricBox("JIT", tvJitterVal, makeText("stab", 9.5f, 0xFF64748B, false)),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f));
        stripRow.addView(new View(this), new LinearLayout.LayoutParams(dp(5), 1));

        tvLossVal = makeText("--", 14.5f, 0xFF4ADE80, true);
        stripRow.addView(makeCompactMetricBox("LOSS", tvLossVal, makeText("20p", 9.5f, 0xFF64748B, false)),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f));

        // Passive baseline delta one-liner
        tvBaselineDelta = makeText("", 11, 0xFFFACC15, true);
        tvBaselineDelta.setPadding(dp(8), dp(4), dp(8), dp(4));
        tvBaselineDelta.setBackground(makeRoundedBg(0xFF422006, 0xFFFACC15, dp(8)));
        tvBaselineDelta.setVisibility(View.GONE);
        hero.addView(tvBaselineDelta, lpMatchWrap(0, dp(2), 0, dp(6)));

        // Bottom Hero Status Strip: QUIC badge + live speed
        LinearLayout statusStrip = new LinearLayout(this);
        statusStrip.setOrientation(LinearLayout.HORIZONTAL);
        statusStrip.setGravity(Gravity.CENTER_VERTICAL);
        hero.addView(statusStrip, lpMatchWrap(0, dp(2), 0, dp(4)));

        quicBlockedRow = new LinearLayout(this);
        quicBlockedRow.setOrientation(LinearLayout.HORIZONTAL);
        quicBlockedRow.setGravity(Gravity.CENTER_VERTICAL);
        quicBlockedRow.setVisibility(View.GONE);

        tvQuicTag = makeText("QUIC …", 10.5f, 0xFF38BDF8, true);
        tvQuicTag.setPadding(dp(7), dp(2), dp(7), dp(2));
        tvQuicTag.setBackground(makeRoundedBg(0xFF1E293B, 0xFF38BDF8, dp(8)));
        tvQuicTag.setOnClickListener(v -> DiagnosticHelpDialog.show(this, "quic"));
        quicBlockedRow.addView(tvQuicTag, lpWrapWrap(0, 0, dp(5), 0));

        btnQuicRefresh = makeText("↻", 11f, 0xFF94A3B8, true);
        btnQuicRefresh.setGravity(Gravity.CENTER);
        btnQuicRefresh.setPadding(dp(6), dp(2), dp(6), dp(2));
        btnQuicRefresh.setBackground(makeRoundedBg(0xFF1E293B, 0xFF475569, dp(8)));
        btnQuicRefresh.setOnClickListener(v -> {
            ProbeResult cur = LiveState.getLatest();
            String tr = cur != null && cur.transportLabel != null ? cur.transportLabel : lastQuicTransport;
            triggerQuicCheck(tr, true);
        });
        quicBlockedRow.addView(btnQuicRefresh, lpWrapWrap(0, 0, dp(5), 0));

        TextView tvQuicHelp = makeText("?", 10.5f, 0xFF38BDF8, true);
        tvQuicHelp.setPadding(dp(6), dp(2), dp(6), dp(2));
        tvQuicHelp.setBackground(makeRoundedBg(0xFF1E293B, 0xFF38BDF8, dp(8)));
        tvQuicHelp.setOnClickListener(v -> DiagnosticHelpDialog.show(this, "quic"));
        quicBlockedRow.addView(tvQuicHelp);

        statusStrip.addView(quicBlockedRow, lpWrapWrap(0, 0, dp(8), 0));
        statusStrip.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        tvLiveSpeed = makeText("↓ 0  ↑ 0", 11.5f, 0xFFCBD5E1, true);
        statusStrip.addView(tvLiveSpeed);

        tvTargetInfo = makeText("Target: " + Prefs.getTarget(this), 10.5f, 0xFF94A3B8, false);
        hero.addView(tvTargetInfo);

        // 3. LIVE GRAPH CARD (5m sliding, unchanged)
        LinearLayout graphCard = makeCard();
        monitorTabContainer.addView(graphCard, lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout legendRow = new LinearLayout(this);
        legendRow.setOrientation(LinearLayout.HORIZONTAL);
        legendRow.setGravity(Gravity.CENTER_VERTICAL);
        graphCard.addView(legendRow, lpMatchWrap(0, 0, 0, dp(6)));

        legendRow.addView(makeText("Live Latency", 13, 0xFFE2E8F0, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        legendRow.addView(makeText("■ TCP   ", 10.5f, 0xFF38BDF8, true));
        legendRow.addView(makeText("■ RD   ", 10.5f, 0xFFF59E0B, true));
        legendRow.addView(makeText("● Loss", 10.5f, 0xFFEF4444, true));

        sparklineView = new SparklineView(this);
        graphCard.addView(sparklineView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(112)));

        // 3b. COMPACT QUICK ACTIONS (1 row: [Speed Burst ▾] [Test a Site] [● Rec])
        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        monitorTabContainer.addView(quickRow, lpMatchWrap(0, 0, 0, dp(10)));

        btnQuickBurst = makePillButton("Speed Burst ▸", 0xFF131B2E, 0xFF4ADE80);
        btnQuickBurst.setPadding(dp(8), dp(9), dp(8), dp(9));
        btnQuickBurst.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        btnQuickBurst.setOnClickListener(v -> {
            toolsExpanded = !toolsExpanded;
            if (toolsCard != null) toolsCard.setVisibility(toolsExpanded ? View.VISIBLE : View.GONE);
            btnQuickBurst.setText(toolsExpanded ? "Speed Burst ▾" : "Speed Burst ▸");
        });
        quickRow.addView(btnQuickBurst, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));
        quickRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));

        btnQuickSite = makePillButton("Test a Site", 0xFF131B2E, 0xFF38BDF8);
        btnQuickSite.setPadding(dp(8), dp(9), dp(8), dp(9));
        btnQuickSite.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        btnQuickSite.setOnClickListener(v -> {
            switchMainTab(true);
            if (etSiteUrl != null) {
                etSiteUrl.post(() -> {
                    etSiteUrl.requestFocus();
                    scrollToView(etSiteUrl);
                });
            }
        });
        quickRow.addView(btnQuickSite, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        quickRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));

        btnQuickRec = makePillButton("● Rec", 0xFF131B2E, 0xFFF87171);
        btnQuickRec.setPadding(dp(8), dp(9), dp(8), dp(9));
        btnQuickRec.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        btnQuickRec.setOnClickListener(v -> toggleSessionRecording());
        quickRow.addView(btnQuickRec, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f));

        // 4. SPEED BURST & IP TOOLS DRAWER (hidden until Quick Action tapped)
        toolsCard = makeCard();
        toolsCard.setVisibility(View.GONE);
        monitorTabContainer.addView(toolsCard, lpMatchWrap(0, 0, 0, dp(10)));

        tvToolsHeader = makeText("Speed Burst & Exit IP", 13, 0xFFE2E8F0, true);
        tvToolsHeader.setPadding(0, dp(2), 0, dp(2));
        toolsCard.addView(tvToolsHeader, lpMatchWrap(0, 0, 0, 0));

        toolsBody = new LinearLayout(this);
        toolsBody.setOrientation(LinearLayout.VERTICAL);
        toolsCard.addView(toolsBody, lpMatchWrap(0, dp(8), 0, 0));

        toolsBody.addView(makeText("Burst Size (MB)", 12, 0xFF94A3B8, true),
                lpMatchWrap(0, 0, 0, dp(6)));

        HorizontalScrollView burstScroll = new HorizontalScrollView(this);
        burstScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout burstRow = new LinearLayout(this);
        burstRow.setOrientation(LinearLayout.HORIZONTAL);
        burstScroll.addView(burstRow);
        toolsBody.addView(burstScroll, lpMatchWrap(0, 0, 0, dp(10)));

        burstSizeButtons.clear();
        for (int i = 0; i < burstSizes.length; i++) {
            final int mb = burstSizes[i];
            Button b = makeChoiceButton(mb + "M");
            b.setPadding(dp(12), dp(7), dp(12), dp(7));
            b.setOnClickListener(v -> {
                Prefs.setBurstMb(this, mb);
                refreshConfigButtons();
            });
            burstSizeButtons.add(b);
            burstRow.addView(b, lpWrapWrap(0, 0, dp(6), 0));
        }

        LinearLayout burstBtns = new LinearLayout(this);
        burstBtns.setOrientation(LinearLayout.HORIZONTAL);
        toolsBody.addView(burstBtns, lpMatchWrap(0, 0, 0, dp(8)));

        btnDownloadBurst = makePillButton("↓ Download (3MB)", 0xFF1E293B, 0xFF4ADE80);
        btnDownloadBurst.setOnClickListener(v -> runDownloadBurst());
        burstBtns.addView(btnDownloadBurst, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        burstBtns.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));

        btnUploadBurst = makePillButton("↑ Upload (3MB)", 0xFF1E293B, 0xFFF59E0B);
        btnUploadBurst.setOnClickListener(v -> runUploadBurst());
        burstBtns.addView(btnUploadBurst, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnCheckIp = makePillButton("Check Exit IP / Mullvad", 0xFF1E293B, 0xFF38BDF8);
        btnCheckIp.setOnClickListener(v -> runIpCheck());
        toolsBody.addView(btnCheckIp, lpMatchWrap(0, 0, 0, dp(8)));

        tvDiagOutput = makeText("Choose burst size (1–100 MB) and tap Download, Upload, or Check Exit IP.", 12, 0xFF94A3B8, false);
        tvDiagOutput.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvDiagOutput.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(8)));
        toolsBody.addView(tvDiagOutput);

        // 5a. NORMAL MODE SIMPLE SETTINGS CARD (collapsed by default)
        normalSettingsCard = makeCard();
        monitorTabContainer.addView(normalSettingsCard, lpMatchWrap(0, 0, 0, dp(10)));
        TextView normalSettingsHeader = makeText("Quick Settings ▸", 13.5f, 0xFF38BDF8, true);
        normalSettingsHeader.setPadding(0, dp(2), 0, dp(2));
        normalSettingsCard.addView(normalSettingsHeader, lpMatchWrap(0, 0, 0, 0));
        LinearLayout normalSettingsBody = new LinearLayout(this);
        normalSettingsBody.setOrientation(LinearLayout.VERTICAL);
        normalSettingsBody.setVisibility(View.GONE);
        normalSettingsCard.addView(normalSettingsBody, lpMatchWrap(0, dp(10), 0, 0));
        normalSettingsHeader.setOnClickListener(v -> {
            boolean exp = normalSettingsBody.getVisibility() != View.VISIBLE;
            normalSettingsBody.setVisibility(exp ? View.VISIBLE : View.GONE);
            normalSettingsHeader.setText(exp ? "Quick Settings ▾" : "Quick Settings ▸");
        });

        normalSettingsBody.addView(makeText("Show Speed in Notification (Total ↕)", 12, 0xFF94A3B8, true),
                lpMatchWrap(0, 0, 0, dp(6)));

        LinearLayout normSpdRow = new LinearLayout(this);
        normSpdRow.setOrientation(LinearLayout.HORIZONTAL);
        normalSettingsBody.addView(normSpdRow, lpMatchWrap(0, 0, 0, dp(12)));

        btnNormalSpeedOn = makeChoiceButton("On");
        btnNormalSpeedOn.setOnClickListener(v -> setNormalShowSpeed(true));
        btnNormalSpeedOff = makeChoiceButton("Off");
        btnNormalSpeedOff.setOnClickListener(v -> setNormalShowSpeed(false));

        normSpdRow.addView(btnNormalSpeedOn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        normSpdRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        normSpdRow.addView(btnNormalSpeedOff, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        normalSettingsBody.addView(makeText("Screen-Off Probing", 13, 0xFFE2E8F0, true),
                lpMatchWrap(0, 0, 0, dp(8)));

        LinearLayout normScreenRow = new LinearLayout(this);
        normScreenRow.setOrientation(LinearLayout.HORIZONTAL);
        normalSettingsBody.addView(normScreenRow, lpMatchWrap(0, 0, 0, dp(12)));

        btnNormalScreen30s = makeChoiceButton("30s (Save Battery)");
        btnNormalScreen30s.setOnClickListener(v -> {
            Prefs.setScreenOffMode(this, Prefs.SCREEN_OFF_30S);
            refreshConfigButtons();
        });
        btnNormalScreenOff = makeChoiceButton("Off (Pause)");
        btnNormalScreenOff.setOnClickListener(v -> {
            Prefs.setScreenOffMode(this, Prefs.SCREEN_OFF_OFF);
            refreshConfigButtons();
        });

        normScreenRow.addView(btnNormalScreen30s, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        normScreenRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        normScreenRow.addView(btnNormalScreenOff, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Outage Alert (Normal Quick Settings)
        tvNormOutageTitle = makeText("Outage Alert (0% for 1m)", 13, 0xFFE2E8F0, true);
        normalSettingsBody.addView(tvNormOutageTitle, lpMatchWrap(0, 0, 0, dp(4)));
        normalSettingsBody.addView(makeText("Plays universal in-app error sound (no buzz, no system sound). Skips paused, warmup & No Network.", 10.5f, 0xFF94A3B8, false),
                lpMatchWrap(0, 0, 0, dp(6)));

        LinearLayout normOutageToggleRow = new LinearLayout(this);
        normOutageToggleRow.setOrientation(LinearLayout.HORIZONTAL);
        normalSettingsBody.addView(normOutageToggleRow, lpMatchWrap(0, 0, 0, dp(8)));

        btnNormOutageOn = makeChoiceButton("On");
        btnNormOutageOn.setOnClickListener(v -> {
            Prefs.setOutageAlertEnabled(this, true);
            OutageAlertManager.onSettingsChanged(this);
            refreshConfigButtons();
        });
        btnNormOutageOff = makeChoiceButton("Off");
        btnNormOutageOff.setOnClickListener(v -> {
            Prefs.setOutageAlertEnabled(this, false);
            OutageAlertManager.onSettingsChanged(this);
            refreshConfigButtons();
        });
        normOutageToggleRow.addView(btnNormOutageOn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        normOutageToggleRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        normOutageToggleRow.addView(btnNormOutageOff, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        normalSettingsBody.addView(makeText("Trigger Threshold", 11.5f, 0xFF94A3B8, true),
                lpMatchWrap(0, 0, 0, dp(5)));
        LinearLayout normOutageThRow = new LinearLayout(this);
        normOutageThRow.setOrientation(LinearLayout.HORIZONTAL);
        normalSettingsBody.addView(normOutageThRow, lpMatchWrap(0, 0, 0, dp(8)));
        normOutageThresholdBtns.clear();
        for (int i = 0; i < Prefs.OUTAGE_THRESHOLDS.length; i++) {
            final int th = Prefs.OUTAGE_THRESHOLDS[i];
            Button b = makeChoiceButton(OutageAlertManager.formatThresholdLabel(th));
            b.setSingleLine(true);
            b.setPadding(dp(2), dp(8), dp(2), dp(8));
            b.setOnClickListener(v -> {
                Prefs.setOutageAlertThreshold(this, th);
                OutageAlertManager.onSettingsChanged(this);
                refreshConfigButtons();
            });
            normOutageThresholdBtns.add(b);
            if (i > 0) normOutageThRow.addView(new View(this), new LinearLayout.LayoutParams(dp(4), 1));
            normOutageThRow.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        normalSettingsBody.addView(makeText("Hold Duration", 11.5f, 0xFF94A3B8, true),
                lpMatchWrap(0, 0, 0, dp(5)));
        LinearLayout normOutageDurRow = new LinearLayout(this);
        normOutageDurRow.setOrientation(LinearLayout.HORIZONTAL);
        normalSettingsBody.addView(normOutageDurRow, lpMatchWrap(0, 0, 0, dp(8)));
        normOutageDurationBtns.clear();
        for (int i = 0; i < Prefs.OUTAGE_DURATIONS_SEC.length; i++) {
            final int dur = Prefs.OUTAGE_DURATIONS_SEC[i];
            Button b = makeChoiceButton(OutageAlertManager.formatDurationLabel(dur));
            b.setOnClickListener(v -> {
                Prefs.setOutageAlertDurationSec(this, dur);
                OutageAlertManager.onSettingsChanged(this);
                refreshConfigButtons();
            });
            normOutageDurationBtns.add(b);
            if (i > 0) normOutageDurRow.addView(new View(this), new LinearLayout.LayoutParams(dp(5), 1));
            normOutageDurRow.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        Button btnNormTestAlert = makePillButton("🔔 Test Alert", 0xFF1E293B, 0xFFFACC15);
        btnNormTestAlert.setOnClickListener(v -> {
            OutageAlertManager.triggerTestAlert(this);
            Toast.makeText(this, "Testing universal error sound…", Toast.LENGTH_SHORT).show();
        });
        normalSettingsBody.addView(btnNormTestAlert, lpMatchWrap(0, 0, 0, dp(12)));

        Button btnResetNormal = makePillButton("↺ Reset to Defaults", 0xFF1E293B, 0xFFF87171);
        btnResetNormal.setOnClickListener(v -> confirmResetDefaults());
        normalSettingsBody.addView(btnResetNormal, lpMatchWrap(0, 0, 0, 0));

        // 5b. SESSION RECORDER & BASELINE SUMMARY (collapsed by default)
        sessionCard = makeCard();
        monitorTabContainer.addView(sessionCard, lpMatchWrap(0, 0, 0, dp(10)));
        TextView sessionHeader = makeText("Session Recorder & Baseline Summary ▸", 13.5f, 0xFF38BDF8, true);
        sessionHeader.setPadding(0, dp(2), 0, dp(2));
        sessionCard.addView(sessionHeader, lpMatchWrap(0, 0, 0, 0));
        LinearLayout sessionBody = new LinearLayout(this);
        sessionBody.setOrientation(LinearLayout.VERTICAL);
        sessionBody.setVisibility(View.GONE);
        sessionCard.addView(sessionBody, lpMatchWrap(0, dp(10), 0, 0));
        sessionHeader.setOnClickListener(v -> {
            boolean exp = sessionBody.getVisibility() != View.VISIBLE;
            sessionBody.setVisibility(exp ? View.VISIBLE : View.GONE);
            sessionHeader.setText(exp ? "Session Recorder & Baseline Summary ▾" : "Session Recorder & Baseline Summary ▸");
        });

        LinearLayout recHead = new LinearLayout(this);
        recHead.setOrientation(LinearLayout.HORIZONTAL);
        recHead.setGravity(Gravity.CENTER_VERTICAL);
        sessionBody.addView(recHead, lpMatchWrap(0, 0, 0, dp(8)));

        recHead.addView(makeText("Session Recorder & Logs", 13, 0xFFE2E8F0, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tvRecStatus = makeText("Idle", 11.5f, 0xFF94A3B8, true);
        recHead.addView(tvRecStatus);

        btnRecordToggle = makePillButton("● Start Recording", 0xFF0284C7, 0xFFFFFFFF);
        btnRecordToggle.setOnClickListener(v -> toggleSessionRecording());
        sessionBody.addView(btnRecordToggle, lpMatchWrap(0, 0, 0, dp(10)));

        savedLogsContainer = new LinearLayout(this);
        savedLogsContainer.setOrientation(LinearLayout.VERTICAL);
        sessionBody.addView(savedLogsContainer, lpMatchWrap(0, 0, 0, dp(8)));

        monitorBaselineSummary = new LinearLayout(this);
        monitorBaselineSummary.setOrientation(LinearLayout.VERTICAL);
        monitorBaselineSummary.setPadding(dp(10), dp(8), dp(10), dp(8));
        monitorBaselineSummary.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(8)));
        tvMonitorBaselineText = makeText("Baselines collecting locally (0 extra bytes)…", 11, 0xFF94A3B8, false);
        monitorBaselineSummary.addView(tvMonitorBaselineText);
        sessionBody.addView(monitorBaselineSummary, lpMatchWrap(0, 0, 0, 0));

        // 5c. ADVANCED SETTINGS — GROUPED INTO 3 CLEAN CARDS
        LinearLayout proGroup = new LinearLayout(this);
        proGroup.setOrientation(LinearLayout.VERTICAL);
        proSettingsCard = proGroup;
        monitorTabContainer.addView(proGroup, lpMatchWrap(0, 0, 0, 0));

        // --- CARD 1: PROBING & TARGET (collapsible, collapsed by default) ---
        LinearLayout probeCard = makeCollapsibleCard(proGroup, "Probing & Target", 0xFF38BDF8, false);

        probeCard.addView(makeText("Target IP or Domain (:port optional)", 12, 0xFF94A3B8, true),
                lpMatchWrap(0, 0, 0, dp(6)));

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        probeCard.addView(inputRow, lpMatchWrap(0, 0, 0, dp(8)));

        etTarget = new EditText(this);
        etTarget.setText(Prefs.getTarget(this));
        etTarget.setHint("e.g. cp.cloudflare.com:443 or 1.1.1.1:443");
        etTarget.setTextColor(0xFFF8FAFC);
        etTarget.setHintTextColor(0xFF64748B);
        etTarget.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        etTarget.setSingleLine(true);
        etTarget.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        etTarget.setPadding(dp(12), dp(10), dp(12), dp(10));
        etTarget.setBackground(makeRoundedBg(0xFF0F172A, 0xFF334155, dp(10)));
        inputRow.addView(etTarget, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnApply = makePillButton("Apply", 0xFF0284C7, 0xFFFFFFFF);
        btnApply.setOnClickListener(v -> applyTarget(etTarget.getText().toString()));
        inputRow.addView(btnApply, lpWrapWrap(dp(8), 0, 0, 0));

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        presetsContainer = new LinearLayout(this);
        presetsContainer.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(presetsContainer);
        probeCard.addView(hsv, lpMatchWrap(0, 0, 0, dp(10)));
        rebuildPresetChips();

        Button btnCompareTargets = makePillButton("Compare 4 Targets (Cloudflare • Google • Mullvad • GitHub)", 0xFF1E293B, 0xFF38BDF8);
        btnCompareTargets.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        btnCompareTargets.setPadding(dp(12), dp(8), dp(12), dp(8));
        btnCompareTargets.setOnClickListener(v -> runMultiTargetCheck());
        probeCard.addView(btnCompareTargets, lpMatchWrap(0, 0, 0, dp(12)));

        probeCard.addView(makeText("Measurement Mode", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(6)));
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        probeCard.addView(modeRow, lpMatchWrap(0, 0, 0, dp(12)));

        btnModeFull = makeChoiceButton("TCPing + Real Delay (HTTPS)");
        btnModeFull.setOnClickListener(v -> {
            Prefs.setMode(this, Prefs.MODE_FULL_HTTPS);
            refreshConfigButtons();
            if (LiveState.isRunning()) NetMonitorService.sendAction(this, NetMonitorService.ACTION_RELOAD_CONFIG);
        });
        modeRow.addView(btnModeFull, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f));
        modeRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));

        btnModeTcp = makeChoiceButton("TCPing Only");
        btnModeTcp.setOnClickListener(v -> {
            Prefs.setMode(this, Prefs.MODE_TCP_ONLY);
            refreshConfigButtons();
            if (LiveState.isRunning()) NetMonitorService.sendAction(this, NetMonitorService.ACTION_RELOAD_CONFIG);
        });
        modeRow.addView(btnModeTcp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        probeCard.addView(makeText("Wi-Fi Probe Interval", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(6)));
        LinearLayout intRow = new LinearLayout(this);
        intRow.setOrientation(LinearLayout.HORIZONTAL);
        probeCard.addView(intRow, lpMatchWrap(0, 0, 0, dp(10)));
        intervalButtons.clear();
        for (int i = 0; i < intervals.length; i++) {
            final int sec = intervals[i];
            Button b = makeChoiceButton(sec + "s");
            b.setOnClickListener(v -> {
                Prefs.setIntervalSec(this, sec);
                refreshConfigButtons();
                if (LiveState.isRunning()) NetMonitorService.sendAction(this, NetMonitorService.ACTION_RELOAD_CONFIG);
            });
            intervalButtons.add(b);
            if (i > 0) intRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
            intRow.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        probeCard.addView(makeText("Mobile (4G/5G) Probe Interval", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(6)));
        LinearLayout mobIntRow = new LinearLayout(this);
        mobIntRow.setOrientation(LinearLayout.HORIZONTAL);
        probeCard.addView(mobIntRow, lpMatchWrap(0, 0, 0, 0));
        mobileIntervalButtons.clear();
        for (int i = 0; i < mobileIntervals.length; i++) {
            final int sec = mobileIntervals[i];
            Button b = makeChoiceButton(sec + "s");
            b.setOnClickListener(v -> {
                Prefs.setMobileIntervalSec(this, sec);
                refreshConfigButtons();
                if (LiveState.isRunning()) NetMonitorService.sendAction(this, NetMonitorService.ACTION_RELOAD_CONFIG);
            });
            mobileIntervalButtons.add(b);
            if (i > 0) mobIntRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
            mobIntRow.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        // --- CARD 2: NOTIFICATION & DISPLAY (collapsible, collapsed by default) ---
        LinearLayout notifCard = makeCollapsibleCard(proGroup, "Notification & Display", 0xFF38BDF8, false);

        notifCard.addView(makeText("Status Bar Icon", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(6)));
        LinearLayout iconRow = new LinearLayout(this);
        iconRow.setOrientation(LinearLayout.HORIZONTAL);
        notifCard.addView(iconRow, lpMatchWrap(0, 0, 0, dp(12)));

        btnIconScore = makeChoiceButton("Health %");
        btnIconScore.setOnClickListener(v -> setIconPref(Prefs.ICON_SCORE));
        btnIconReal = makeChoiceButton("RD ms");
        btnIconReal.setOnClickListener(v -> setIconPref(Prefs.ICON_REAL_MS));
        btnIconTcp = makeChoiceButton("TCP ms");
        btnIconTcp.setOnClickListener(v -> setIconPref(Prefs.ICON_TCP_MS));

        iconRow.addView(btnIconScore, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        iconRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        iconRow.addView(btnIconReal, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        iconRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        iconRow.addView(btnIconTcp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        notifCard.addView(makeText("Metrics Shown in Notification", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(6)));
        LinearLayout proMetRow = new LinearLayout(this);
        proMetRow.setOrientation(LinearLayout.HORIZONTAL);
        notifCard.addView(proMetRow, lpMatchWrap(0, 0, 0, dp(12)));

        btnProShowTcp = makeChoiceButton("TCP");
        btnProShowTcp.setOnClickListener(v -> {
            Prefs.setProShowTcp(this, !Prefs.isProShowTcp(this));
            onNotifPrefChanged();
        });
        btnProShowRd = makeChoiceButton("RD");
        btnProShowRd.setOnClickListener(v -> {
            Prefs.setProShowRd(this, !Prefs.isProShowRd(this));
            onNotifPrefChanged();
        });
        btnProShowJitter = makeChoiceButton("Jitter");
        btnProShowJitter.setOnClickListener(v -> {
            Prefs.setProShowJitter(this, !Prefs.isProShowJitter(this));
            onNotifPrefChanged();
        });
        btnProShowLoss = makeChoiceButton("Loss");
        btnProShowLoss.setOnClickListener(v -> {
            Prefs.setProShowLoss(this, !Prefs.isProShowLoss(this));
            onNotifPrefChanged();
        });

        proMetRow.addView(btnProShowTcp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        proMetRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        proMetRow.addView(btnProShowRd, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        proMetRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        proMetRow.addView(btnProShowJitter, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        proMetRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        proMetRow.addView(btnProShowLoss, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        notifCard.addView(makeText("Metrics Averaging", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(6)));
        LinearLayout metAvgRow = new LinearLayout(this);
        metAvgRow.setOrientation(LinearLayout.HORIZONTAL);
        notifCard.addView(metAvgRow, lpMatchWrap(0, 0, 0, dp(12)));

        btnMetricAvg1 = makeChoiceButton("Instant");
        btnMetricAvg1.setOnClickListener(v -> setNotifMetricAvg(1));
        btnMetricAvg2 = makeChoiceButton("2-probe avg");
        btnMetricAvg2.setOnClickListener(v -> setNotifMetricAvg(2));
        btnMetricAvg3 = makeChoiceButton("3-probe avg");
        btnMetricAvg3.setOnClickListener(v -> setNotifMetricAvg(3));

        metAvgRow.addView(btnMetricAvg1, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        metAvgRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        metAvgRow.addView(btnMetricAvg2, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));
        metAvgRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        metAvgRow.addView(btnMetricAvg3, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));

        notifCard.addView(makeText("Speed Display", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(6)));
        LinearLayout spdModeRow = new LinearLayout(this);
        spdModeRow.setOrientation(LinearLayout.HORIZONTAL);
        notifCard.addView(spdModeRow, lpMatchWrap(0, 0, 0, dp(12)));

        btnSpeedTotal = makeChoiceButton("Total ↕");
        btnSpeedTotal.setOnClickListener(v -> setNotifSpeedMode(Prefs.SPEED_TOTAL));
        btnSpeedSep = makeChoiceButton("Separate ↓↑");
        btnSpeedSep.setOnClickListener(v -> setNotifSpeedMode(Prefs.SPEED_SEPARATE));
        btnSpeedOff = makeChoiceButton("Off");
        btnSpeedOff.setOnClickListener(v -> setNotifSpeedMode(Prefs.SPEED_OFF));

        spdModeRow.addView(btnSpeedTotal, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        spdModeRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        spdModeRow.addView(btnSpeedSep, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));
        spdModeRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        spdModeRow.addView(btnSpeedOff, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f));

        notifCard.addView(makeText("Speed Averaging", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(6)));
        LinearLayout spdAvgRow = new LinearLayout(this);
        spdAvgRow.setOrientation(LinearLayout.HORIZONTAL);
        notifCard.addView(spdAvgRow, lpMatchWrap(0, 0, 0, 0));

        btnSpeedAvg1 = makeChoiceButton("Instant");
        btnSpeedAvg1.setOnClickListener(v -> setNotifSpeedAvg(1));
        btnSpeedAvg2 = makeChoiceButton("2s avg");
        btnSpeedAvg2.setOnClickListener(v -> setNotifSpeedAvg(2));
        btnSpeedAvg3 = makeChoiceButton("3s avg");
        btnSpeedAvg3.setOnClickListener(v -> setNotifSpeedAvg(3));

        spdAvgRow.addView(btnSpeedAvg1, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        spdAvgRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        spdAvgRow.addView(btnSpeedAvg2, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        spdAvgRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        spdAvgRow.addView(btnSpeedAvg3, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // --- CARD 3: BEHAVIOR & BATTERY (collapsible, collapsed by default) ---
        LinearLayout behavCard = makeCollapsibleCard(proGroup, "Behavior & Battery", 0xFF38BDF8, false);

        behavCard.addView(makeText("Auto-Refresh on Network / VPN Change", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(6)));
        LinearLayout autoRefRow = new LinearLayout(this);
        autoRefRow.setOrientation(LinearLayout.HORIZONTAL);
        behavCard.addView(autoRefRow, lpMatchWrap(0, 0, 0, dp(12)));

        btnAutoRefreshOn = makeChoiceButton("On");
        btnAutoRefreshOn.setOnClickListener(v -> {
            Prefs.setAutoRefreshNetwork(this, true);
            refreshConfigButtons();
        });
        btnAutoRefreshOff = makeChoiceButton("Off");
        btnAutoRefreshOff.setOnClickListener(v -> {
            Prefs.setAutoRefreshNetwork(this, false);
            refreshConfigButtons();
        });

        autoRefRow.addView(btnAutoRefreshOn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        autoRefRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        autoRefRow.addView(btnAutoRefreshOff, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        behavCard.addView(makeText("Screen-Off Probing", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(6)));
        LinearLayout proScreenRow = new LinearLayout(this);
        proScreenRow.setOrientation(LinearLayout.HORIZONTAL);
        behavCard.addView(proScreenRow, lpMatchWrap(0, 0, 0, dp(14)));

        btnProScreenKeep = makeChoiceButton("Keep");
        btnProScreenKeep.setOnClickListener(v -> {
            Prefs.setScreenOffMode(this, Prefs.SCREEN_OFF_KEEP);
            refreshConfigButtons();
        });
        btnProScreen30s = makeChoiceButton("30s");
        btnProScreen30s.setOnClickListener(v -> {
            Prefs.setScreenOffMode(this, Prefs.SCREEN_OFF_30S);
            refreshConfigButtons();
        });
        btnProScreen60s = makeChoiceButton("1 min");
        btnProScreen60s.setOnClickListener(v -> {
            Prefs.setScreenOffMode(this, Prefs.SCREEN_OFF_60S);
            refreshConfigButtons();
        });
        btnProScreenOff = makeChoiceButton("Off");
        btnProScreenOff.setOnClickListener(v -> {
            Prefs.setScreenOffMode(this, Prefs.SCREEN_OFF_OFF);
            refreshConfigButtons();
        });

        proScreenRow.addView(btnProScreenKeep, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        proScreenRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        proScreenRow.addView(btnProScreen30s, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        proScreenRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        proScreenRow.addView(btnProScreen60s, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        proScreenRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        proScreenRow.addView(btnProScreenOff, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Outage Alert (Advanced Behavior & Battery)
        tvProOutageTitle = makeText("Outage Alert (0% for 1m)", 12, 0xFF94A3B8, true);
        behavCard.addView(tvProOutageTitle, lpMatchWrap(0, 0, 0, dp(4)));
        behavCard.addView(makeText("Universal in-app error sound on Alarm stream (no buzz, no system sound). Skips paused, warmup & No Network.", 10.5f, 0xFF64748B, false),
                lpMatchWrap(0, 0, 0, dp(6)));

        LinearLayout proOutageToggleRow = new LinearLayout(this);
        proOutageToggleRow.setOrientation(LinearLayout.HORIZONTAL);
        behavCard.addView(proOutageToggleRow, lpMatchWrap(0, 0, 0, dp(8)));

        btnProOutageOn = makeChoiceButton("On");
        btnProOutageOn.setOnClickListener(v -> {
            Prefs.setOutageAlertEnabled(this, true);
            OutageAlertManager.onSettingsChanged(this);
            refreshConfigButtons();
        });
        btnProOutageOff = makeChoiceButton("Off");
        btnProOutageOff.setOnClickListener(v -> {
            Prefs.setOutageAlertEnabled(this, false);
            OutageAlertManager.onSettingsChanged(this);
            refreshConfigButtons();
        });
        proOutageToggleRow.addView(btnProOutageOn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        proOutageToggleRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        proOutageToggleRow.addView(btnProOutageOff, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        behavCard.addView(makeText("Trigger Threshold", 11.5f, 0xFF94A3B8, true),
                lpMatchWrap(0, 0, 0, dp(5)));
        LinearLayout proOutageThRow = new LinearLayout(this);
        proOutageThRow.setOrientation(LinearLayout.HORIZONTAL);
        behavCard.addView(proOutageThRow, lpMatchWrap(0, 0, 0, dp(8)));
        proOutageThresholdBtns.clear();
        for (int i = 0; i < Prefs.OUTAGE_THRESHOLDS.length; i++) {
            final int th = Prefs.OUTAGE_THRESHOLDS[i];
            Button b = makeChoiceButton(OutageAlertManager.formatThresholdLabel(th));
            b.setSingleLine(true);
            b.setPadding(dp(2), dp(8), dp(2), dp(8));
            b.setOnClickListener(v -> {
                Prefs.setOutageAlertThreshold(this, th);
                OutageAlertManager.onSettingsChanged(this);
                refreshConfigButtons();
            });
            proOutageThresholdBtns.add(b);
            if (i > 0) proOutageThRow.addView(new View(this), new LinearLayout.LayoutParams(dp(4), 1));
            proOutageThRow.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        behavCard.addView(makeText("Hold Duration", 11.5f, 0xFF94A3B8, true),
                lpMatchWrap(0, 0, 0, dp(5)));
        LinearLayout proOutageDurRow = new LinearLayout(this);
        proOutageDurRow.setOrientation(LinearLayout.HORIZONTAL);
        behavCard.addView(proOutageDurRow, lpMatchWrap(0, 0, 0, dp(8)));
        proOutageDurationBtns.clear();
        for (int i = 0; i < Prefs.OUTAGE_DURATIONS_SEC.length; i++) {
            final int dur = Prefs.OUTAGE_DURATIONS_SEC[i];
            Button b = makeChoiceButton(OutageAlertManager.formatDurationLabel(dur));
            b.setOnClickListener(v -> {
                Prefs.setOutageAlertDurationSec(this, dur);
                OutageAlertManager.onSettingsChanged(this);
                refreshConfigButtons();
            });
            proOutageDurationBtns.add(b);
            if (i > 0) proOutageDurRow.addView(new View(this), new LinearLayout.LayoutParams(dp(5), 1));
            proOutageDurRow.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        Button btnProTestAlert = makePillButton("🔔 Test Alert", 0xFF1E293B, 0xFFFACC15);
        btnProTestAlert.setOnClickListener(v -> {
            OutageAlertManager.triggerTestAlert(this);
            Toast.makeText(this, "Testing universal error sound…", Toast.LENGTH_SHORT).show();
        });
        behavCard.addView(btnProTestAlert, lpMatchWrap(0, 0, 0, dp(12)));

        Button btnResetPro = makePillButton("↺ Reset to Defaults", 0xFF1E293B, 0xFFF87171);
        btnResetPro.setOnClickListener(v -> confirmResetDefaults());
        behavCard.addView(btnResetPro, lpMatchWrap(0, 0, 0, dp(12)));

        // Editable Domestic IR Mirror / CDN URLs (for Domestic vs Intl DL)
        behavCard.addView(makeText("Domestic IR Mirror URLs (one per line)", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(4)));
        etDomesticUrls = new EditText(this);
        etDomesticUrls.setTextColor(0xFFE2E8F0);
        etDomesticUrls.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        etDomesticUrls.setTypeface(Typeface.MONOSPACE);
        etDomesticUrls.setMinLines(3);
        etDomesticUrls.setPadding(dp(8), dp(6), dp(8), dp(6));
        etDomesticUrls.setBackground(makeRoundedBg(0xFF0F172A, 0xFF334155, dp(8)));
        etDomesticUrls.setText(android.text.TextUtils.join("\n", Prefs.getDomesticDlUrls(this)));
        behavCard.addView(etDomesticUrls, lpMatchWrap(0, 0, 0, dp(6)));

        LinearLayout domBtnRow = new LinearLayout(this);
        domBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        behavCard.addView(domBtnRow, lpMatchWrap(0, 0, 0, 0));

        Button btnSaveDom = makePillButton("Save Mirrors", 0xFF0284C7, 0xFFFFFFFF);
        btnSaveDom.setOnClickListener(v -> {
            List<String> list = new ArrayList<>();
            for (String line : etDomesticUrls.getText().toString().split("\n")) {
                String t = line.trim();
                if (!t.isEmpty()) list.add(t);
            }
            Prefs.setDomesticDlUrls(this, list);
            etDomesticUrls.setText(android.text.TextUtils.join("\n", Prefs.getDomesticDlUrls(this)));
            Toast.makeText(this, "Saved " + Prefs.getDomesticDlUrls(this).size() + " domestic mirror(s)", Toast.LENGTH_SHORT).show();
        });
        domBtnRow.addView(btnSaveDom, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        domBtnRow.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
        Button btnResetDom = makePillButton("Reset List", 0xFF1E293B, 0xFFCBD5E1);
        btnResetDom.setOnClickListener(v -> {
            Prefs.resetDomesticDlUrls(this);
            etDomesticUrls.setText(android.text.TextUtils.join("\n", Prefs.getDomesticDlUrls(this)));
            Toast.makeText(this, "Domestic mirrors reset to defaults", Toast.LENGTH_SHORT).show();
        });
        domBtnRow.addView(btnResetDom, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        refreshConfigButtons();
        updateRecorderUi();
        rebuildSavedLogs();

        // 6. BACKGROUND & AUTOSTART CARD (collapsed by default)
        LinearLayout bgCard = makeCollapsibleCard(monitorTabContainer, "Background & Autostart (MIUI / Android)", 0xFF94A3B8, false);

        Button btnBattery = makePillButton("Allow Background / Disable Battery Optimization", 0xFF1E293B, 0xFFFACC15);
        btnBattery.setOnClickListener(v -> openBatteryOptimization());
        bgCard.addView(btnBattery, lpMatchWrap(0, 0, 0, dp(8)));

        Button btnAutostart = makePillButton("MIUI Autostart / App Permissions", 0xFF1E293B, 0xFF38BDF8);
        btnAutostart.setOnClickListener(v -> openMiuiAutostart());
        bgCard.addView(btnAutostart, lpMatchWrap(0, 0, 0, dp(8)));

        CheckBox cbBoot = new CheckBox(this);
        cbBoot.setText("Auto-start live monitor after phone reboot");
        cbBoot.setTextColor(0xFFCBD5E1);
        cbBoot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        cbBoot.setChecked(Prefs.isAutoStart(this));
        cbBoot.setOnCheckedChangeListener((buttonView, isChecked) -> Prefs.setAutoStart(this, isChecked));
        bgCard.addView(cbBoot);

        diagnosticsTabContainer = new LinearLayout(this);
        diagnosticsTabContainer.setOrientation(LinearLayout.VERTICAL);
        diagnosticsTabContainer.setVisibility(View.GONE);
        root.addView(diagnosticsTabContainer, lpMatchWrap(0, 0, 0, 0));
        buildDiagnosticsTabUi(diagnosticsTabContainer);
        switchMainTab(false);

        // 7. FOOTER (Version + GitHub Repo link)
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setGravity(Gravity.CENTER_HORIZONTAL);
        footer.setPadding(dp(8), dp(6), dp(8), dp(12));
        root.addView(footer, lpMatchWrap(0, dp(2), 0, 0));

        String verName = getInstalledVersion();
        String verLine = !verName.isEmpty() ? ("NetPulse v" + verName) : "NetPulse";
        TextView tvVer = makeText(verLine + " • Open Source", 11.5f, 0xFF64748B, false);
        tvVer.setGravity(Gravity.CENTER);
        footer.addView(tvVer, lpWrapWrap(0, 0, 0, dp(4)));

        LinearLayout footerLinks = new LinearLayout(this);
        footerLinks.setOrientation(LinearLayout.HORIZONTAL);
        footerLinks.setGravity(Gravity.CENTER);
        footer.addView(footerLinks, lpWrapWrap(0, 0, 0, 0));

        TextView tvRepo = makeText("github.com/Hamid080/NetPulse", 12, 0xFF38BDF8, true);
        tvRepo.setPaintFlags(tvRepo.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        tvRepo.setPadding(dp(8), dp(6), dp(8), dp(6));
        tvRepo.setOnClickListener(v -> openUrl("https://github.com/Hamid080/NetPulse"));
        footerLinks.addView(tvRepo);

        footerLinks.addView(makeText("•", 12, 0xFF475569, false));

        TextView tvCheckUpd = makeText("Check for Updates", 12, 0xFF4ADE80, true);
        tvCheckUpd.setPaintFlags(tvCheckUpd.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        tvCheckUpd.setPadding(dp(8), dp(6), dp(8), dp(6));
        tvCheckUpd.setOnClickListener(v -> checkForUpdates(true));
        footerLinks.addView(tvCheckUpd);

        setContentView(scroll);
    }

    private String getInstalledVersion() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return v != null ? v.trim() : "";
        } catch (Exception ignored) {
            return "";
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }

    private void checkForUpdates(boolean manual) {
        long now = System.currentTimeMillis();
        long sixHoursMs = 6L * 60L * 60L * 1000L;
        if (!manual && (now - Prefs.getLastUpdateCheckMs(this)) < sixHoursMs) {
            return;
        }
        if (manual) {
            Toast.makeText(this, "Checking GitHub for updates…", Toast.LENGTH_SHORT).show();
        }
        final String curVer = getInstalledVersion();
        if (diagExec.isShutdown()) return;
        diagExec.execute(() -> {
            UpdateChecker.UpdateInfo info = UpdateChecker.checkLatest(curVer);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (info.ok) {
                    Prefs.setLastUpdateCheckMs(this, System.currentTimeMillis());
                }
                if (info.ok && info.hasUpdate) {
                    showUpdateDialog(info, curVer);
                } else if (manual) {
                    if (!info.ok) {
                        Toast.makeText(this, "Update check failed: " + info.error, Toast.LENGTH_SHORT).show();
                    } else {
                        String shown = curVer.isEmpty() ? "" : (" (v" + curVer + ")");
                        Toast.makeText(this, "You're on the latest version" + shown, Toast.LENGTH_SHORT).show();
                    }
                }
            });
        });
    }

    private void showUpdateDialog(UpdateChecker.UpdateInfo info, String currentVer) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.setBackground(makeRoundedBg(0xFF0F172A, 0xFF38BDF8, dp(18)));

        box.addView(makeText("Update Available", 18, 0xFFF8FAFC, true), lpMatchWrap(0, 0, 0, dp(4)));

        String curLabel = currentVer.isEmpty() ? "current" : ("v" + currentVer);
        box.addView(makeText(curLabel + "  →  " + info.latestTag, 13.5f, 0xFF4ADE80, true),
                lpMatchWrap(0, 0, 0, dp(10)));

        if (info.notes != null && !info.notes.isEmpty()) {
            TextView tvNotes = makeText(info.notes, 12.5f, 0xFFCBD5E1, false);
            tvNotes.setLineSpacing(dp(2), 1f);
            tvNotes.setPadding(dp(10), dp(8), dp(10), dp(8));
            tvNotes.setBackground(makeRoundedBg(0xFF131B2E, 0xFF1E293B, dp(10)));
            box.addView(tvNotes, lpMatchWrap(0, 0, 0, dp(12)));
        }

        TextView tvLink = makeText(info.downloadUrl, 11, 0xFF38BDF8, false);
        tvLink.setPaintFlags(tvLink.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        tvLink.setOnClickListener(v -> openUrl(info.downloadUrl));
        box.addView(tvLink, lpMatchWrap(0, 0, 0, dp(14)));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(box)
                .setCancelable(true)
                .create();

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        box.addView(btnRow, lpMatchWrap(0, 0, 0, 0));

        Button btnLater = makePillButton("Later", 0xFF1E293B, 0xFFCBD5E1);
        btnLater.setOnClickListener(v -> dialog.dismiss());
        btnRow.addView(btnLater, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnRow.addView(new View(this), new LinearLayout.LayoutParams(dp(10), 1));

        Button btnDownload = makePillButton("Download APK", 0xFF0284C7, 0xFFFFFFFF);
        btnDownload.setOnClickListener(v -> {
            dialog.dismiss();
            openUrl(info.downloadUrl);
        });
        btnRow.addView(btnDownload, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f));

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        }
        dialog.show();
    }


    private void applyTarget(String raw) {
        String clean = raw == null ? "" : raw.trim();
        if (clean.isEmpty()) {
            Toast.makeText(this, "Enter an IP or domain", Toast.LENGTH_SHORT).show();
            return;
        }
        Prefs.setTarget(this, clean);
        etTarget.setText(clean);
        rebuildPresetChips();
        if (LiveState.isRunning()) {
            NetMonitorService.sendAction(this, NetMonitorService.ACTION_RELOAD_CONFIG);
        } else {
            NetMonitorService.startService(this);
        }
        Toast.makeText(this, "Target set: " + clean, Toast.LENGTH_SHORT).show();
    }

    private void rebuildPresetChips() {
        presetsContainer.removeAllViews();
        String current = Prefs.getTarget(this);

        String[][] presets = new String[][]{
                {"Cloudflare", "cp.cloudflare.com:443"},
                {"Google 204", "www.gstatic.com:443"},
                {"Mullvad", "am.i.mullvad.net:443"},
                {"1.1.1.1", "1.1.1.1:443"},
                {"8.8.8.8", "8.8.8.8:443"},
                {"GitHub", "github.com:443"}
        };

        for (String[] p : presets) {
            addChip(p[0], p[1], p[1].equalsIgnoreCase(current));
        }
        for (String custom : Prefs.getSavedTargets(this)) {
            addChip(custom, custom, custom.equalsIgnoreCase(current));
        }
    }

    private void addChip(String label, String value, boolean selected) {
        TextView chip = makeText(label, 12, selected ? 0xFF0B0F17 : 0xFFCBD5E1, true);
        chip.setPadding(dp(11), dp(6), dp(11), dp(6));
        chip.setBackground(makeRoundedBg(selected ? 0xFF38BDF8 : 0xFF1E293B,
                selected ? 0xFF38BDF8 : 0xFF334155, dp(16)));
        chip.setOnClickListener(v -> applyTarget(value));
        presetsContainer.addView(chip, lpWrapWrap(0, 0, dp(6), 0));
    }

    private void setIconPref(String iconMode) {
        Prefs.setIconMode(this, iconMode);
        refreshConfigButtons();
        if (LiveState.isRunning()) {
            NetMonitorService.sendAction(this, NetMonitorService.ACTION_UPDATE_ICON);
        }
    }

    private void setNotifSpeedMode(String mode) {
        Prefs.setNotifSpeedMode(this, mode);
        refreshConfigButtons();
        if (LiveState.isRunning()) {
            NetMonitorService.sendAction(this, NetMonitorService.ACTION_UPDATE_ICON);
        }
    }

    private void setNotifSpeedAvg(int sec) {
        Prefs.setNotifSpeedAvgSec(this, sec);
        refreshConfigButtons();
        if (LiveState.isRunning()) {
            NetMonitorService.sendAction(this, NetMonitorService.ACTION_UPDATE_ICON);
        }
    }

    private void setNotifMetricAvg(int count) {
        Prefs.setNotifMetricAvgCount(this, count);
        onNotifPrefChanged();
    }

    private void setAppMode(String mode) {
        Prefs.setAppMode(this, mode);
        if (Prefs.APP_MODE_NORMAL.equals(mode)) {
            toolsExpandedInNormal = false;
        }
        onNotifPrefChanged();
    }

    private void setNormalShowSpeed(boolean show) {
        Prefs.setSpeedEnabled(this, show);
        onNotifPrefChanged();
    }

    private void confirmResetDefaults() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.setBackground(makeRoundedBg(0xFF0F172A, 0xFF334155, dp(18)));

        box.addView(makeText("Reset to Defaults?", 17, 0xFFF8FAFC, true), lpMatchWrap(0, 0, 0, dp(8)));
        TextView msg = makeText("Restore target, probe interval, averaging, speed, status bar icon, auto-refresh, screen-off, and outage alert settings to their defaults?", 13, 0xFFCBD5E1, false);
        msg.setLineSpacing(dp(2), 1f);
        box.addView(msg, lpMatchWrap(0, 0, 0, dp(16)));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(box)
                .setCancelable(true)
                .create();

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        box.addView(btnRow, lpMatchWrap(0, 0, 0, 0));

        Button btnCancel = makePillButton("Cancel", 0xFF1E293B, 0xFFCBD5E1);
        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnRow.addView(btnCancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnRow.addView(new View(this), new LinearLayout.LayoutParams(dp(10), 1));

        Button btnReset = makePillButton("Reset", 0xFFDC2626, 0xFFFFFFFF);
        btnReset.setOnClickListener(v -> {
            dialog.dismiss();
            Prefs.resetToDefaults(this);
            OutageAlertManager.onSettingsChanged(this);
            etTarget.setText(Prefs.getTarget(this));
            rebuildPresetChips();
            refreshConfigButtons();
            if (LiveState.isRunning()) {
                NetMonitorService.sendAction(this, NetMonitorService.ACTION_RELOAD_CONFIG);
            }
            Toast.makeText(this, "Settings reset to defaults", Toast.LENGTH_SHORT).show();
        });
        btnRow.addView(btnReset, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        }
        dialog.show();
    }

    private void toggleSessionRecording() {
        requestNotificationPermissionIfNeeded();
        if (!LiveState.isRunning()) {
            NetMonitorService.startService(this);
        }
        NetMonitorService.sendAction(this, NetMonitorService.ACTION_RECORD_TOGGLE);
    }

    @Override
    public void onRecordingChanged(boolean isRecording, SessionRecorder.SessionLog completedLog) {
        runOnUiThread(() -> {
            updateRecorderUi();
            if (isRecording) {
                recHandler.removeCallbacks(recTicker);
                recHandler.post(recTicker);
                Toast.makeText(this, "Recording started", Toast.LENGTH_SHORT).show();
            } else {
                recHandler.removeCallbacks(recTicker);
                rebuildSavedLogs();
                if (completedLog != null && !isFinishing() && !isDestroyed()) {
                    showSessionSummaryDialog(completedLog);
                }
            }
        });
    }

    private void updateRecorderUi() {
        if (btnRecordToggle == null || tvRecStatus == null) return;
        if (btnQuickRec != null) {
            if (SessionRecorder.isRecording()) {
                long sec = Math.max(0L, (System.currentTimeMillis() - SessionRecorder.getStartTimeMs()) / 1000L);
                btnQuickRec.setText("■ " + SessionRecorder.formatDuration(sec));
                btnQuickRec.setTextColor(0xFFFFFFFF);
                btnQuickRec.setBackground(makeRoundedBg(0xFFDC2626, 0xFFF87171, dp(20)));
            } else {
                btnQuickRec.setText("● Rec");
                btnQuickRec.setTextColor(0xFFF87171);
                btnQuickRec.setBackground(makeRoundedBg(0xFF131B2E, 0xFF334155, dp(20)));
            }
        }
        if (SessionRecorder.isRecording()) {
            long sec = Math.max(0L, (System.currentTimeMillis() - SessionRecorder.getStartTimeMs()) / 1000L);
            String dur = SessionRecorder.formatDuration(sec);
            tvRecStatus.setText("● REC " + dur + " (" + SessionRecorder.getActiveSampleCount() + ")");
            tvRecStatus.setTextColor(0xFFF87171);
            btnRecordToggle.setText("■ Stop & Save Log");
            btnRecordToggle.setBackground(makeRoundedBg(0xFFDC2626, 0xFFF87171, dp(20)));
            if (tvTopRecBadge != null) {
                tvTopRecBadge.setText("● REC " + dur);
                tvTopRecBadge.setVisibility(View.VISIBLE);
            }
        } else {
            tvRecStatus.setText("Idle");
            tvRecStatus.setTextColor(0xFF94A3B8);
            btnRecordToggle.setText("● Start Recording");
            btnRecordToggle.setBackground(makeRoundedBg(0xFF0284C7, 0xFF38BDF8, dp(20)));
            if (tvTopRecBadge != null) {
                tvTopRecBadge.setVisibility(View.GONE);
            }
        }
    }

    private void rebuildSavedLogs() {
        if (savedLogsContainer == null) return;
        savedLogsContainer.removeAllViews();
        List<SessionRecorder.SessionLog> logs = SessionRecorder.loadLogs(this);
        if (logs.isEmpty()) {
            TextView empty = makeText("No saved recordings yet. Tap Start Recording to log an interval.", 11.5f, 0xFF64748B, false);
            savedLogsContainer.addView(empty);
            return;
        }
        for (SessionRecorder.SessionLog log : logs) {
            savedLogsContainer.addView(makeSavedLogItem(log), lpMatchWrap(0, 0, 0, dp(8)));
        }
    }

    private LinearLayout makeSavedLogItem(final SessionRecorder.SessionLog log) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setPadding(dp(11), dp(9), dp(11), dp(9));
        item.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(10)));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        item.addView(top, lpMatchWrap(0, 0, 0, dp(3)));

        String titleLine = !log.label.isEmpty()
                ? (log.label + "  •  " + SessionRecorder.formatLocalDateTime(log.startTimeMs))
                : SessionRecorder.formatLocalDateTime(log.startTimeMs);
        top.addView(makeText(titleLine, 12, !log.label.isEmpty() ? 0xFF38BDF8 : 0xFFE2E8F0, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView durBadge = makeText(SessionRecorder.formatDuration(log.durationSec), 11, 0xFF0B0F17, true);
        durBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        durBadge.setBackground(makeRoundedBg(0xFF38BDF8, 0, dp(8)));
        top.addView(durBadge);

        item.addView(makeText(log.timezoneLabel + " • " + log.sampleCount + " samples", 10.5f, 0xFF64748B, false),
                lpMatchWrap(0, 0, 0, dp(5)));

        String metrics = "Score " + log.avgScore + "%  •  RD "
                + (log.avgRealMs > 0 ? (log.avgRealMs + "ms") : "--")
                + (log.p95RealMs > 0 ? (" (P95 " + log.p95RealMs + ")") : "")
                + "  •  TCP " + (log.avgTcpMs > 0 ? (log.avgTcpMs + "ms") : "--")
                + "  •  Loss " + log.avgLossPct + "%";
        item.addView(makeText(metrics, 11.5f, 0xFFCBD5E1, true), lpMatchWrap(0, 0, 0, dp(7)));

        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        item.addView(actRow, lpMatchWrap(0, 0, 0, 0));

        Button btnView = makePillButton("Details", 0xFF1E293B, 0xFF38BDF8);
        btnView.setPadding(dp(8), dp(6), dp(8), dp(6));
        btnView.setOnClickListener(v -> showSessionSummaryDialog(log));
        actRow.addView(btnView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f));

        actRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));

        Button btnExport = makePillButton("Export .md", 0xFF1E293B, 0xFF4ADE80);
        btnExport.setPadding(dp(8), dp(6), dp(8), dp(6));
        btnExport.setOnClickListener(v -> exportLogToDownloads(log));
        actRow.addView(btnExport, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f));

        actRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));

        Button btnDelete = makePillButton("Delete", 0xFF1E293B, 0xFFF87171);
        btnDelete.setPadding(dp(8), dp(6), dp(8), dp(6));
        btnDelete.setOnClickListener(v -> {
            SessionRecorder.deleteLog(this, log.id);
            rebuildSavedLogs();
            Toast.makeText(this, "Log deleted", Toast.LENGTH_SHORT).show();
        });
        actRow.addView(btnDelete, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f));

        return item;
    }

    private void copyMarkdownToClipboard(SessionRecorder.SessionLog log) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("NetPulse Session Log", SessionRecorder.buildMarkdown(log)));
                Toast.makeText(this, "Session report copied to clipboard", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Copy failed: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void shareMarkdownReport(SessionRecorder.SessionLog log) {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            String subject = !log.label.isEmpty()
                    ? ("NetPulse Log — " + log.label)
                    : ("NetPulse Log — " + SessionRecorder.formatLocalDateTime(log.startTimeMs));
            send.putExtra(Intent.EXTRA_SUBJECT, subject);
            send.putExtra(Intent.EXTRA_TEXT, SessionRecorder.buildMarkdown(log));
            startActivity(Intent.createChooser(send, "Share Session Report"));
        } catch (Exception e) {
            Toast.makeText(this, "Share failed: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void exportLogToDownloads(SessionRecorder.SessionLog log) {
        if (diagExec.isShutdown()) return;
        diagExec.execute(() -> {
            try {
                String savedPath = SessionRecorder.exportMarkdownToDownloads(this, log);
                runOnUiThread(() -> Toast.makeText(this, "Saved: " + savedPath, Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                String err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                runOnUiThread(() -> Toast.makeText(this, "Export failed: " + err, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void showSessionSummaryDialog(SessionRecorder.SessionLog log) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.setBackground(makeRoundedBg(0xFF0F172A, 0xFF38BDF8, dp(18)));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        box.addView(head, lpMatchWrap(0, 0, 0, dp(6)));

        head.addView(makeText("Recording Summary", 17, 0xFFF8FAFC, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView durBadge = makeText(SessionRecorder.formatDuration(log.durationSec), 11.5f, 0xFF0B0F17, true);
        durBadge.setPadding(dp(8), dp(3), dp(8), dp(3));
        durBadge.setBackground(makeRoundedBg(0xFF38BDF8, 0, dp(8)));
        head.addView(durBadge);

        box.addView(makeText(SessionRecorder.formatLocalDateTime(log.startTimeMs) + " → "
                + SessionRecorder.formatLocalTime(log.endTimeMs), 12, 0xFFCBD5E1, false), lpMatchWrap(0, 0, 0, dp(2)));
        box.addView(makeText(log.timezoneLabel + " • " + log.sampleCount + " samples", 11, 0xFF64748B, false),
                lpMatchWrap(0, 0, 0, dp(12)));

        TextView tvAvgScore = makeText("Avg Score: " + log.avgScore + "%", 22, 0xFF4ADE80, true);
        box.addView(tvAvgScore, lpMatchWrap(0, 0, 0, dp(8)));

        String rdRange = log.avgRealMs > 0
                ? String.format(Locale.US, "%dms  (min %d / p95 %d / max %d)",
                    log.avgRealMs, log.minRealMs, log.p95RealMs, log.maxRealMs)
                : "--";
        String tcpRange = log.avgTcpMs > 0
                ? String.format(Locale.US, "%dms  (min %d / p95 %d / max %d)",
                    log.avgTcpMs, log.minTcpMs, log.p95TcpMs, log.maxTcpMs)
                : "--";

        String detail = "RD:    " + rdRange
                + "\nTCP:   " + tcpRange
                + "\nJit:   " + log.avgJitterMs + " ms   |   Loss: " + log.avgLossPct + "%";
        TextView tvDet = makeText(detail, 11.5f, 0xFFE2E8F0, false);
        tvDet.setTypeface(Typeface.MONOSPACE);
        tvDet.setLineSpacing(dp(3), 1f);
        tvDet.setPadding(dp(11), dp(10), dp(11), dp(10));
        tvDet.setBackground(makeRoundedBg(0xFF131B2E, 0xFF1E293B, dp(10)));
        box.addView(tvDet, lpMatchWrap(0, 0, 0, dp(10)));

        EditText etLabel = new EditText(this);
        etLabel.setText(log.label);
        etLabel.setHint("Optional label (e.g. Irancell 4G + Mullvad)");
        etLabel.setTextColor(0xFFF8FAFC);
        etLabel.setHintTextColor(0xFF64748B);
        etLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        etLabel.setSingleLine(true);
        etLabel.setPadding(dp(11), dp(9), dp(11), dp(9));
        etLabel.setBackground(makeRoundedBg(0xFF131B2E, 0xFF334155, dp(10)));
        box.addView(etLabel, lpMatchWrap(0, 0, 0, dp(14)));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(box)
                .setCancelable(true)
                .create();

        LinearLayout shareRow = new LinearLayout(this);
        shareRow.setOrientation(LinearLayout.HORIZONTAL);
        box.addView(shareRow, lpMatchWrap(0, 0, 0, dp(8)));

        Button btnCopy = makePillButton("Copy .md", 0xFF1E293B, 0xFF38BDF8);
        btnCopy.setOnClickListener(v -> {
            String newLabel = etLabel.getText().toString().trim();
            SessionRecorder.SessionLog toCopy = log;
            if (!newLabel.equals(log.label)) {
                SessionRecorder.SessionLog updated = SessionRecorder.updateLogLabel(this, log.id, newLabel);
                if (updated != null) toCopy = updated;
                rebuildSavedLogs();
            }
            copyMarkdownToClipboard(toCopy);
        });
        shareRow.addView(btnCopy, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        shareRow.addView(new View(this), new LinearLayout.LayoutParams(dp(10), 1));

        Button btnShare = makePillButton("Share", 0xFF1E293B, 0xFF4ADE80);
        btnShare.setOnClickListener(v -> {
            String newLabel = etLabel.getText().toString().trim();
            SessionRecorder.SessionLog toShare = log;
            if (!newLabel.equals(log.label)) {
                SessionRecorder.SessionLog updated = SessionRecorder.updateLogLabel(this, log.id, newLabel);
                if (updated != null) toShare = updated;
                rebuildSavedLogs();
            }
            shareMarkdownReport(toShare);
        });
        shareRow.addView(btnShare, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        box.addView(btnRow, lpMatchWrap(0, 0, 0, 0));

        Button btnClose = makePillButton("Save & Close", 0xFF1E293B, 0xFFCBD5E1);
        btnClose.setOnClickListener(v -> {
            String newLabel = etLabel.getText().toString().trim();
            if (!newLabel.equals(log.label)) {
                SessionRecorder.updateLogLabel(this, log.id, newLabel);
                rebuildSavedLogs();
            }
            dialog.dismiss();
        });
        btnRow.addView(btnClose, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnRow.addView(new View(this), new LinearLayout.LayoutParams(dp(10), 1));

        Button btnExp = makePillButton("Export .md", 0xFF0284C7, 0xFFFFFFFF);
        btnExp.setOnClickListener(v -> {
            String newLabel = etLabel.getText().toString().trim();
            SessionRecorder.SessionLog toExport = log;
            if (!newLabel.equals(log.label)) {
                SessionRecorder.SessionLog updated = SessionRecorder.updateLogLabel(this, log.id, newLabel);
                if (updated != null) toExport = updated;
                rebuildSavedLogs();
            }
            exportLogToDownloads(toExport);
            dialog.dismiss();
        });
        btnRow.addView(btnExp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f));

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        }
        dialog.show();
    }

    private void runMultiTargetCheck() {
        final String[][] targets = new String[][]{
                {"Cloudflare", "cp.cloudflare.com:443"},
                {"Google", "www.gstatic.com:443"},
                {"Mullvad", "am.i.mullvad.net:443"},
                {"GitHub", "github.com:443"}
        };

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.setBackground(makeRoundedBg(0xFF0F172A, 0xFF38BDF8, dp(18)));

        box.addView(makeText("Multi-Target Check", 17, 0xFFF8FAFC, true), lpMatchWrap(0, 0, 0, dp(4)));
        box.addView(makeText("Fresh single-socket TCP + HTTPS probe to 4 servers in parallel.", 11.5f, 0xFF94A3B8, false),
                lpMatchWrap(0, 0, 0, dp(12)));

        LinearLayout resultsBox = new LinearLayout(this);
        resultsBox.setOrientation(LinearLayout.VERTICAL);
        resultsBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        resultsBox.setBackground(makeRoundedBg(0xFF131B2E, 0xFF1E293B, dp(10)));
        box.addView(resultsBox, lpMatchWrap(0, 0, 0, dp(14)));

        final TextView[] rowViews = new TextView[targets.length];
        for (int i = 0; i < targets.length; i++) {
            TextView tv = makeText(String.format(Locale.US, "%-11s  Probing…", targets[i][0]), 12, 0xFF94A3B8, false);
            tv.setTypeface(Typeface.MONOSPACE);
            resultsBox.addView(tv, lpMatchWrap(0, dp(3), 0, dp(3)));
            rowViews[i] = tv;
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(box)
                .setCancelable(true)
                .create();

        Button btnClose = makePillButton("Close", 0xFF1E293B, 0xFFCBD5E1);
        btnClose.setOnClickListener(v -> dialog.dismiss());
        box.addView(btnClose, lpMatchWrap(0, 0, 0, 0));

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        }
        dialog.show();

        final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(targets.length);
        dialog.setOnDismissListener(d -> pool.shutdownNow());
        for (int i = 0; i < targets.length; i++) {
            final int idx = i;
            final String label = targets[i][0];
            final String host = targets[i][1];
            pool.execute(() -> {
                NetworkProber.TargetCheckResult r = NetworkProber.quickProbeTarget(label, host);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !dialog.isShowing()) return;
                    if (r.ok) {
                        rowViews[idx].setText(String.format(Locale.US, "%-11s TCP %4dms  RD %4dms", r.label, r.tcpMs, r.realMs));
                        rowViews[idx].setTextColor(r.realMs <= 450 ? 0xFF4ADE80 : (r.realMs <= 900 ? 0xFFFACC15 : 0xFFFB923C));
                    } else {
                        String msg = r.error.isEmpty() ? "FAIL" : r.error;
                        rowViews[idx].setText(String.format(Locale.US, "%-11s FAIL (%s)", r.label, msg));
                        rowViews[idx].setTextColor(0xFFF87171);
                    }
                });
            });
        }
        pool.shutdown();
    }

    private void onNotifPrefChanged() {
        refreshConfigButtons();
        if (LiveState.isRunning()) {
            NetMonitorService.sendAction(this, NetMonitorService.ACTION_UPDATE_ICON);
        }
    }

    private void refreshConfigButtons() {
        boolean isPro = Prefs.isProMode(this);
        styleChoice(btnAppNormal, !isPro);
        styleChoice(btnAppPro, isPro);
        normalSettingsCard.setVisibility(isPro ? View.GONE : View.VISIBLE);
        proSettingsCard.setVisibility(isPro ? View.VISIBLE : View.GONE);
        if (sessionCard != null) {
            sessionCard.setVisibility(isPro ? View.VISIBLE : View.GONE);
        }

        if (toolsCard != null && toolsBody != null && tvToolsHeader != null) {
            toolsCard.setVisibility(toolsExpanded ? View.VISIBLE : View.GONE);
            toolsBody.setVisibility(View.VISIBLE);
            tvToolsHeader.setText("Speed Burst & Exit IP");
        }
        if (btnQuickBurst != null) {
            btnQuickBurst.setText(toolsExpanded ? "Speed Burst ▾" : "Speed Burst ▸");
        }

        boolean normSpd = Prefs.isSpeedEnabled(this);
        styleChoice(btnNormalSpeedOn, normSpd);
        styleChoice(btnNormalSpeedOff, !normSpd);

        String screenOffMode = Prefs.getScreenOffMode(this);
        styleChoice(btnNormalScreen30s, Prefs.SCREEN_OFF_30S.equals(screenOffMode));
        styleChoice(btnNormalScreenOff, Prefs.SCREEN_OFF_OFF.equals(screenOffMode));

        String mode = Prefs.getMode(this);
        styleChoice(btnModeFull, Prefs.MODE_FULL_HTTPS.equals(mode));
        styleChoice(btnModeTcp, Prefs.MODE_TCP_ONLY.equals(mode));

        int curInt = Prefs.getIntervalSec(this);
        for (int i = 0; i < intervals.length; i++) {
            styleChoice(intervalButtons.get(i), intervals[i] == curInt);
        }

        int curMobInt = Prefs.getMobileIntervalSec(this);
        for (int i = 0; i < mobileIntervals.length; i++) {
            styleChoice(mobileIntervalButtons.get(i), mobileIntervals[i] == curMobInt);
        }

        String icon = Prefs.getIconMode(this);
        styleChoice(btnIconScore, Prefs.ICON_SCORE.equals(icon));
        styleChoice(btnIconReal, Prefs.ICON_REAL_MS.equals(icon));
        styleChoice(btnIconTcp, Prefs.ICON_TCP_MS.equals(icon));

        String spdMode = Prefs.getNotifSpeedMode(this);
        styleChoice(btnSpeedTotal, Prefs.SPEED_TOTAL.equals(spdMode));
        styleChoice(btnSpeedSep, Prefs.SPEED_SEPARATE.equals(spdMode));
        styleChoice(btnSpeedOff, Prefs.SPEED_OFF.equals(spdMode));

        int avgSec = Prefs.getNotifSpeedAvgSec(this);
        styleChoice(btnSpeedAvg1, avgSec == 1);
        styleChoice(btnSpeedAvg2, avgSec == 2);
        styleChoice(btnSpeedAvg3, avgSec == 3);

        int metAvg = Prefs.getNotifMetricAvgCount(this);
        styleChoice(btnMetricAvg1, metAvg == 1);
        styleChoice(btnMetricAvg2, metAvg == 2);
        styleChoice(btnMetricAvg3, metAvg == 3);

        styleChoice(btnProShowTcp, Prefs.isProShowTcp(this));
        styleChoice(btnProShowRd, Prefs.isProShowRd(this));
        styleChoice(btnProShowJitter, Prefs.isProShowJitter(this));
        styleChoice(btnProShowLoss, Prefs.isProShowLoss(this));

        boolean autoRef = Prefs.isAutoRefreshNetwork(this);
        styleChoice(btnAutoRefreshOn, autoRef);
        styleChoice(btnAutoRefreshOff, !autoRef);

        styleChoice(btnProScreenKeep, Prefs.SCREEN_OFF_KEEP.equals(screenOffMode));
        styleChoice(btnProScreen30s, Prefs.SCREEN_OFF_30S.equals(screenOffMode));
        styleChoice(btnProScreen60s, Prefs.SCREEN_OFF_60S.equals(screenOffMode));
        styleChoice(btnProScreenOff, Prefs.SCREEN_OFF_OFF.equals(screenOffMode));

        boolean outageOn = Prefs.isOutageAlertEnabled(this);
        int outageTh = Prefs.getOutageAlertThreshold(this);
        int outageDur = Prefs.getOutageAlertDurationSec(this);
        String outageRule = OutageAlertManager.formatRuleSummary(outageTh, outageDur);
        if (tvNormOutageTitle != null) {
            tvNormOutageTitle.setText("Outage Alert (" + outageRule + ")");
        }
        if (tvProOutageTitle != null) {
            tvProOutageTitle.setText("Outage Alert (" + outageRule + ")");
        }
        if (btnNormOutageOn != null) {
            styleChoice(btnNormOutageOn, outageOn);
            styleChoice(btnNormOutageOff, !outageOn);
            for (int i = 0; i < Prefs.OUTAGE_THRESHOLDS.length && i < normOutageThresholdBtns.size(); i++) {
                styleChoice(normOutageThresholdBtns.get(i), Prefs.OUTAGE_THRESHOLDS[i] == outageTh);
            }
            for (int i = 0; i < Prefs.OUTAGE_DURATIONS_SEC.length && i < normOutageDurationBtns.size(); i++) {
                styleChoice(normOutageDurationBtns.get(i), Prefs.OUTAGE_DURATIONS_SEC[i] == outageDur);
            }
        }
        if (btnProOutageOn != null) {
            styleChoice(btnProOutageOn, outageOn);
            styleChoice(btnProOutageOff, !outageOn);
            for (int i = 0; i < Prefs.OUTAGE_THRESHOLDS.length && i < proOutageThresholdBtns.size(); i++) {
                styleChoice(proOutageThresholdBtns.get(i), Prefs.OUTAGE_THRESHOLDS[i] == outageTh);
            }
            for (int i = 0; i < Prefs.OUTAGE_DURATIONS_SEC.length && i < proOutageDurationBtns.size(); i++) {
                styleChoice(proOutageDurationBtns.get(i), Prefs.OUTAGE_DURATIONS_SEC[i] == outageDur);
            }
        }

        int burstMb = Prefs.getBurstMb(this);
        for (int i = 0; i < burstSizes.length; i++) {
            styleChoice(burstSizeButtons.get(i), burstSizes[i] == burstMb);
        }
        btnDownloadBurst.setText("↓ Download (" + burstMb + "MB)");
        btnUploadBurst.setText("↑ Upload (" + burstMb + "MB)");
    }

    private void setDiagButtonsEnabled(boolean enabled) {
        btnCheckIp.setEnabled(enabled);
        btnDownloadBurst.setEnabled(enabled);
        btnUploadBurst.setEnabled(enabled);
    }

    private void runIpCheck() {
        setDiagButtonsEnabled(false);
        tvDiagOutput.setText("Checking public exit IP & Mullvad status…");
        if (diagExec.isShutdown()) return;
        diagExec.execute(() -> {
            String out = NetworkProber.checkPublicIpAndVpn();
            runOnUiThread(() -> {
                tvDiagOutput.setText(out);
                setDiagButtonsEnabled(true);
            });
        });
    }

    private void runDownloadBurst() {
        int mb = Prefs.getBurstMb(this);
        setDiagButtonsEnabled(false);
        tvDiagOutput.setText("Running " + mb + " MB international download burst…");
        if (diagExec.isShutdown()) return;
        diagExec.execute(() -> {
            String out = NetworkProber.runQuickDownloadTest(mb);
            runOnUiThread(() -> {
                tvDiagOutput.setText(out);
                setDiagButtonsEnabled(true);
            });
        });
    }

    private void runUploadBurst() {
        int mb = Prefs.getBurstMb(this);
        setDiagButtonsEnabled(false);
        tvDiagOutput.setText("Running " + mb + " MB international upload burst…");
        if (diagExec.isShutdown()) return;
        diagExec.execute(() -> {
            String out = NetworkProber.runQuickUploadTest(mb);
            runOnUiThread(() -> {
                tvDiagOutput.setText(out);
                setDiagButtonsEnabled(true);
            });
        });
    }

    private void openBatteryOptimization() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            }
        } catch (Exception ignored) {}
        openAppDetails();
    }

    private void openMiuiAutostart() {
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"));
            startActivity(i);
            return;
        } catch (Exception ignored) {}
        openAppDetails();
    }

    private void openAppDetails() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception ignored) {}
    }

    @Override
    public void onOutageAlertStateChanged(boolean active, boolean isTest, int score) {
        runOnUiThread(() -> {
            if (outageAlertBanner == null) return;
            if (!active) {
                outageAlertBanner.setVisibility(View.GONE);
                return;
            }
            String rule = OutageAlertManager.formatRuleSummary(
                    Prefs.getOutageAlertThreshold(this),
                    Prefs.getOutageAlertDurationSec(this));
            tvOutageBannerTitle.setText(isTest
                    ? "⚠ Outage Alert (Test)"
                    : "⚠ Outage Alert — " + score + "% Link Health");
            tvOutageBannerSub.setText(isTest
                    ? "Playing universal in-app error sound (" + rule + ")"
                    : "Link Health hit " + rule + " • Tap Stop Alert to silence");
            outageAlertBanner.setVisibility(View.VISIBLE);
        });
    }

    @Override
    public void onExitRequested() {
        runOnUiThread(this::finishAffinity);
    }

    @Override
    public void onStateUpdated(ProbeResult latest, List<ProbeResult> history, boolean running, boolean paused) {
        runOnUiThread(() -> {
            if (!running) {
                btnPauseResume.setText("START");
                btnPauseResume.setBackground(makeRoundedBg(0xFF16A34A, 0, dp(20)));
            } else if (paused) {
                btnPauseResume.setText("RESUME");
                btnPauseResume.setBackground(makeRoundedBg(0xFF16A34A, 0, dp(20)));
            } else {
                btnPauseResume.setText("PAUSE");
                btnPauseResume.setBackground(makeRoundedBg(0xFFD97706, 0, dp(20)));
            }

            if (latest != null) {
                tvLiveSpeed.setText("↓ " + ProbeResult.formatSpeed(latest.rxBytesPerSec)
                        + "  ↑ " + ProbeResult.formatSpeed(latest.txBytesPerSec));
            }

            if (paused) {
                sparklineView.setSamples(history);
                tvLiveSpeed.setText("↓ 0  ↑ 0");
                tvTransport.setText(NetworkProber.detectTransport(this) + " • PAUSED");
                tvScore.setText("⏸");
                tvScore.setTextColor(0xFF94A3B8);
                if (quicBlockedRow != null) quicBlockedRow.setVisibility(View.GONE);
                if (tvBaselineDelta != null) tvBaselineDelta.setVisibility(View.GONE);
                tvGrade.setText("PAUSED");
                tvGrade.setTextColor(0xFF94A3B8);
                tvNetStatus.setVisibility(View.VISIBLE);
                tvNetStatus.setText("Tap RESUME");
                tvNetStatus.setTextColor(0xFF64748B);
                tvTcpVal.setText("--");
                tvTcpVal.setTextColor(0xFF64748B);
                tvTcpSub.setText("paused");
                tvRealVal.setText("--");
                tvRealVal.setTextColor(0xFF64748B);
                tvRealSub.setText("paused");
                tvJitterVal.setText("--");
                tvLossVal.setText("--");
                tvLossVal.setTextColor(0xFF64748B);
                tvTargetInfo.setText("Target: " + Prefs.getTarget(this));
                refreshFlowAndVerdictUi();
                return;
            }

            if (LiveState.isNoNetwork()) {
                sparklineView.setSamples(history);
                tvLiveSpeed.setText("↓ 0  ↑ 0");
                tvTransport.setText("No Network • STANDBY");
                tvScore.setText("OFF");
                tvScore.setTextColor(0xFF64748B);
                if (quicBlockedRow != null) quicBlockedRow.setVisibility(View.GONE);
                if (tvBaselineDelta != null) tvBaselineDelta.setVisibility(View.GONE);
                tvGrade.setText("NO INTERNET");
                tvGrade.setTextColor(0xFF94A3B8);
                tvNetStatus.setVisibility(View.VISIBLE);
                tvNetStatus.setText("Waiting…");
                tvNetStatus.setTextColor(0xFF64748B);
                tvTcpVal.setText("--");
                tvTcpVal.setTextColor(0xFF64748B);
                tvTcpSub.setText("standby");
                tvRealVal.setText("--");
                tvRealVal.setTextColor(0xFF64748B);
                tvRealSub.setText("standby");
                tvJitterVal.setText("--");
                tvLossVal.setText("--");
                tvLossVal.setTextColor(0xFF64748B);
                tvTargetInfo.setText("Target: " + Prefs.getTarget(this));
                refreshFlowAndVerdictUi();
                return;
            }

            int phase = LiveState.getWarmupPhase();
            int calcSec = LiveState.getCalcSecondsLeft();

            if (phase == LiveState.PHASE_CALCULATING) {
                sparklineView.setSamples(history);
                tvTransport.setText(NetworkProber.detectTransport(this) + " • CALCULATING");
                tvScore.setText(Math.max(1, calcSec) + "s");
                tvScore.setTextColor(0xFF38BDF8);
                tvGrade.setText("CALC " + Math.max(1, calcSec));
                tvGrade.setTextColor(0xFF38BDF8);
                tvNetStatus.setVisibility(View.VISIBLE);
                tvNetStatus.setText("6 probes…");
                tvNetStatus.setTextColor(0xFF94A3B8);
                tvTcpVal.setText("--");
                tvTcpVal.setTextColor(0xFF64748B);
                tvTcpSub.setText("calc…");
                tvRealVal.setText("--");
                tvRealVal.setTextColor(0xFF64748B);
                tvRealSub.setText("calc…");
                tvJitterVal.setText("--");
                tvLossVal.setText("--");
                tvLossVal.setTextColor(0xFF64748B);
                tvTargetInfo.setText("Target: " + Prefs.getTarget(this));
                return;
            }

            sparklineView.setSamples(history);

            if (latest == null) {
                tvTransport.setText(NetworkProber.detectTransport(this) + (running ? " • Probing…" : " • Stopped"));
                return;
            }

            String stateSuffix = phase == LiveState.PHASE_NORMALISING ? " • NORMALISING"
                    : (running ? " • LIVE" : " • STOPPED");
            tvTransport.setText(latest.transportLabel + stateSuffix);

            int color = gradeColor(latest.qualityGrade);
            tvScore.setText(latest.qualityScore + "%");
            tvScore.setTextColor(color);
            tvGrade.setText(latest.qualityGrade);
            tvGrade.setTextColor(color);

            if (phase == LiveState.PHASE_NORMALISING) {
                tvNetStatus.setVisibility(View.VISIBLE);
                tvNetStatus.setText("Normalising…");
                tvNetStatus.setTextColor(0xFF94A3B8);
            } else if (latest.dnsPoisoned) {
                tvNetStatus.setVisibility(View.VISIBLE);
                tvNetStatus.setText("DNS Poisoned");
                tvNetStatus.setTextColor(0xFFEF4444);
            } else {
                tvNetStatus.setVisibility(View.VISIBLE);
                tvNetStatus.setText(latest.transportLabel);
                tvNetStatus.setTextColor(0xFF64748B);
            }

            tvTcpVal.setText(latest.tcpSuccess ? (latest.tcpMs + "ms") : "FAIL");
            tvTcpVal.setTextColor(latest.tcpSuccess ? 0xFF38BDF8 : 0xFFEF4444);
            tvTcpSub.setText(latest.avgTcpMs > 0 ? ("avg " + latest.avgTcpMs) : "no reply");

            if (!latest.realAttempted) {
                tvRealVal.setText("OFF");
                tvRealVal.setTextColor(0xFF64748B);
                tvRealSub.setText("TCP only");
            } else {
                tvRealVal.setText(latest.realSuccess ? (latest.realDelayMs + "ms") : "BLK");
                tvRealVal.setTextColor(latest.realSuccess ? 0xFFF59E0B : 0xFFEF4444);
                tvRealSub.setText(latest.avgRealMs > 0 ? ("avg " + latest.avgRealMs) : "TLS fail");
            }

            tvJitterVal.setText(latest.jitterMs + "ms");
            tvLossVal.setText(latest.lossPercent + "%");
            tvLossVal.setTextColor(latest.lossPercent == 0 ? 0xFF4ADE80 : (latest.lossPercent < 20 ? 0xFFFACC15 : 0xFFEF4444));

            if (tvBaselineDelta != null) {
                if (latest.baselineDelta != null && !latest.baselineDelta.isEmpty()) {
                    tvBaselineDelta.setText("Baseline: " + latest.baselineDelta);
                    tvBaselineDelta.setVisibility(View.VISIBLE);
                } else {
                    tvBaselineDelta.setVisibility(View.GONE);
                }
            }

            StringBuilder info = new StringBuilder();
            info.append("Target: ").append(latest.targetDisplay);
            if (latest.resolvedIp != null && !latest.resolvedIp.isEmpty()) {
                info.append("  →  ").append(latest.resolvedIp);
            }
            if (latest.dnsMs > 0) {
                info.append("  (DNS ").append(latest.dnsMs).append("ms)");
            }
            if (latest.errorDetail != null && !latest.errorDetail.isEmpty() && (!latest.tcpSuccess || (latest.realAttempted && !latest.realSuccess))) {
                info.append("\n").append(latest.errorDetail);
            }
            tvTargetInfo.setText(info.toString());
            maybeCheckQuicStatus(latest.transportLabel, latest.qualityScore > 0);
            refreshFlowAndVerdictUi();
        });
    }

    private int gradeColor(String grade) {
        if (grade == null) return 0xFF38BDF8;
        switch (grade) {
            case "EXCELLENT": return 0xFF22C55E;
            case "GOOD":      return 0xFF4ADE80;
            case "FAIR":      return 0xFFFACC15;
            case "POOR":      return 0xFFFB923C;
            default:          return 0xFFEF4444;
        }
    }

    // --- UI Helpers ---

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(makeRoundedBg(0xFF131B2E, 0xFF1E293B, dp(14)));
        return card;
    }

    private LinearLayout makeCollapsibleCard(LinearLayout parent, String title, int titleColor, boolean expandedByDefault) {
        LinearLayout card = makeCard();
        parent.addView(card, lpMatchWrap(0, 0, 0, dp(12)));

        TextView header = makeText(title + (expandedByDefault ? " ▾" : " ▸"), 13.5f, titleColor, true);
        header.setPadding(0, dp(2), 0, dp(2));
        card.addView(header, lpMatchWrap(0, 0, 0, 0));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setVisibility(expandedByDefault ? View.VISIBLE : View.GONE);
        card.addView(body, lpMatchWrap(0, dp(10), 0, 0));

        header.setOnClickListener(v -> {
            boolean willExpand = body.getVisibility() != View.VISIBLE;
            body.setVisibility(willExpand ? View.VISIBLE : View.GONE);
            header.setText(title + (willExpand ? " ▾" : " ▸"));
        });
        return body;
    }

    private LinearLayout makeMetricBox(String label, TextView val, TextView sub) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(8), dp(10), dp(8));
        box.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(10)));
        box.addView(makeText(label, 11, 0xFF94A3B8, true));
        box.addView(val, lpWrapWrap(0, dp(2), 0, dp(1)));
        box.addView(sub);
        return box;
    }

    private LinearLayout makeCompactMetricBox(String label, TextView val, TextView sub) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(5), dp(6), dp(5), dp(6));
        box.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(9)));
        box.addView(makeText(label, 9.5f, 0xFF94A3B8, true));
        box.addView(val, lpWrapWrap(0, dp(1), 0, dp(1)));
        box.addView(sub);
        return box;
    }

    private TextView makeText(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private Button makePillButton(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(13), dp(9), dp(13), dp(9));
        b.setBackground(makeRoundedBg(bg, 0xFF334155, dp(20)));
        return b;
    }

    private Button makeChoiceButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(6), dp(8), dp(6), dp(8));
        return b;
    }

    private void styleChoice(Button b, boolean selected) {
        b.setTextColor(selected ? 0xFF0B0F17 : 0xFFCBD5E1);
        b.setBackground(makeRoundedBg(selected ? 0xFF38BDF8 : 0xFF0F172A,
                selected ? 0xFF38BDF8 : 0xFF334155, dp(10)));
    }

    private GradientDrawable makeRoundedBg(int fillColor, int strokeColor, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        if (strokeColor != 0) {
            d.setStroke(dp(1), strokeColor);
        }
        return d;
    }

    private LinearLayout.LayoutParams lpMatchWrap(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private LinearLayout.LayoutParams lpWrapWrap(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // -------------------------------------------------------------------------
    // DIAGNOSTICS TAB UI & RUNNERS
    // -------------------------------------------------------------------------

    private void switchMainTab(boolean showDiagnostics) {
        showingDiagnosticsTab = showDiagnostics;
        if (monitorTabContainer != null) {
            monitorTabContainer.setVisibility(showDiagnostics ? View.GONE : View.VISIBLE);
        }
        if (diagnosticsTabContainer != null) {
            diagnosticsTabContainer.setVisibility(showDiagnostics ? View.VISIBLE : View.GONE);
        }
        if (btnTabMonitor != null && btnTabDiagnostics != null) {
            styleChoice(btnTabMonitor, !showDiagnostics);
            styleChoice(btnTabDiagnostics, showDiagnostics);
        }
    }

    private void buildDiagnosticsTabUi(LinearLayout parent) {
        // Control Header Card
        LinearLayout ctrlCard = makeCard();
        parent.addView(ctrlCard, lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout hdrRow = new LinearLayout(this);
        hdrRow.setOrientation(LinearLayout.HORIZONTAL);
        hdrRow.setGravity(Gravity.CENTER_VERTICAL);
        ctrlCard.addView(hdrRow, lpMatchWrap(0, 0, 0, dp(6)));

        btnDiagRunAll = makePillButton("▶ Full Bottleneck Check (~15–25 MB)", 0xFF0284C7, 0xFFFFFFFF);
        btnDiagRunAll.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        btnDiagRunAll.setOnClickListener(v -> runAllDiagnostics());
        hdrRow.addView(btnDiagRunAll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        hdrRow.addView(new View(this), new LinearLayout.LayoutParams(dp(5), 1));

        btnDiagStop = makePillButton("■", 0xFF7F1D1D, 0xFFFCA5A5);
        btnDiagStop.setEnabled(false);
        btnDiagStop.setAlpha(0.45f);
        btnDiagStop.setPadding(dp(11), dp(8), dp(11), dp(8));
        btnDiagStop.setOnClickListener(v -> {
            diagCancel.set(true);
            if (tvDiagSuiteStatus != null) tvDiagSuiteStatus.setText("Stopping current test…");
        });
        hdrRow.addView(btnDiagStop, lpWrapWrap(0, 0, dp(5), 0));

        Button btnHelpAll = makePillButton("?", 0xFF1E293B, 0xFF38BDF8);
        btnHelpAll.setPadding(dp(11), dp(8), dp(11), dp(8));
        btnHelpAll.setOnClickListener(v -> DiagnosticHelpDialog.show(this, "verdict"));
        hdrRow.addView(btnHelpAll);

        // Privacy & Export Row (Redact IP: ON | Hide URLs: ON | HTML | MD)
        LinearLayout privacyRow = new LinearLayout(this);
        privacyRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlCard.addView(privacyRow, lpMatchWrap(0, 0, 0, dp(6)));

        btnDiagRedact = makePillButton(diagRedactIp ? "Redact IP: ON" : "Redact IP: OFF", 0xFF1E293B,
                diagRedactIp ? 0xFF4ADE80 : 0xFFFACC15);
        btnDiagRedact.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        btnDiagRedact.setPadding(dp(6), dp(6), dp(6), dp(6));
        btnDiagRedact.setOnClickListener(v -> {
            diagRedactIp = !diagRedactIp;
            Prefs.setRedactIpDefault(this, diagRedactIp);
            btnDiagRedact.setText(diagRedactIp ? "Redact IP: ON" : "Redact IP: OFF");
            btnDiagRedact.setTextColor(diagRedactIp ? 0xFF4ADE80 : 0xFFFACC15);
        });
        privacyRow.addView(btnDiagRedact, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));
        privacyRow.addView(new View(this), new LinearLayout.LayoutParams(dp(4), 1));

        btnDiagHideUrls = makePillButton(diagHideUrls ? "Hide URLs: ON" : "Hide URLs: OFF", 0xFF1E293B,
                diagHideUrls ? 0xFF4ADE80 : 0xFFFACC15);
        btnDiagHideUrls.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        btnDiagHideUrls.setPadding(dp(6), dp(6), dp(6), dp(6));
        btnDiagHideUrls.setOnClickListener(v -> {
            diagHideUrls = !diagHideUrls;
            Prefs.setHideTestedUrls(this, diagHideUrls);
            btnDiagHideUrls.setText(diagHideUrls ? "Hide URLs: ON" : "Hide URLs: OFF");
            btnDiagHideUrls.setTextColor(diagHideUrls ? 0xFF4ADE80 : 0xFFFACC15);
            refreshFlowAndVerdictUi();
        });
        privacyRow.addView(btnDiagHideUrls, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));
        privacyRow.addView(new View(this), new LinearLayout.LayoutParams(dp(4), 1));

        btnDiagExportHtml = makePillButton("HTML", 0xFF1E293B, 0xFF38BDF8);
        btnDiagExportHtml.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        btnDiagExportHtml.setPadding(dp(6), dp(6), dp(6), dp(6));
        btnDiagExportHtml.setOnClickListener(v -> exportDiagnosticsReport(false));
        privacyRow.addView(btnDiagExportHtml, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f));
        privacyRow.addView(new View(this), new LinearLayout.LayoutParams(dp(4), 1));

        btnDiagExportMd = makePillButton("MD", 0xFF1E293B, 0xFF38BDF8);
        btnDiagExportMd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        btnDiagExportMd.setPadding(dp(6), dp(6), dp(6), dp(6));
        btnDiagExportMd.setOnClickListener(v -> exportDiagnosticsReport(true));
        privacyRow.addView(btnDiagExportMd, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.6f));

        tvDiagSuiteStatus = makeText("On-demand lab — zero extra background data. 100% local.", 11, 0xFF94A3B8, false);
        ctrlCard.addView(tvDiagSuiteStatus);

        // Synced Flow Score Summary Card (tap to open full EN/FA breakdown)
        LinearLayout diagFlowCard = makeCard();
        diagFlowCard.setBackground(makeRoundedBg(0xFF0F172A, 0xFF38BDF8, dp(12)));
        diagFlowCard.setOnClickListener(v -> openFlowScoreDialog());
        parent.addView(diagFlowCard, lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout dfRow = new LinearLayout(this);
        dfRow.setOrientation(LinearLayout.HORIZONTAL);
        dfRow.setGravity(Gravity.CENTER_VERTICAL);
        diagFlowCard.addView(dfRow, lpMatchWrap(0, 0, 0, 0));

        tvDiagFlowScore = makeText("--", 26, 0xFF64748B, true);
        dfRow.addView(tvDiagFlowScore, lpWrapWrap(0, 0, dp(10), 0));

        LinearLayout dfMeta = new LinearLayout(this);
        dfMeta.setOrientation(LinearLayout.VERTICAL);
        dfRow.addView(dfMeta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout dfTopLine = new LinearLayout(this);
        dfTopLine.setOrientation(LinearLayout.HORIZONTAL);
        dfTopLine.setGravity(Gravity.CENTER_VERTICAL);
        dfTopLine.addView(makeText("FLOW SCORE", 10.5f, 0xFF94A3B8, true));
        tvDiagFlowMode = makeText("UNTESTED", 8.8f, 0xFF94A3B8, true);
        tvDiagFlowMode.setPadding(dp(6), dp(1), dp(6), dp(1));
        tvDiagFlowMode.setBackground(makeRoundedBg(0xFF1E293B, 0xFF334155, dp(6)));
        dfTopLine.addView(tvDiagFlowMode, lpWrapWrap(dp(6), 0, 0, 0));
        tvDiagFlowLabel = makeText("UNTESTED", 10.5f, 0xFF94A3B8, true);
        dfTopLine.addView(tvDiagFlowLabel, lpWrapWrap(dp(6), 0, 0, 0));
        dfMeta.addView(dfTopLine);

        tvDiagFlowAge = makeText("Tap for full breakdown & EN/فارسی guide", 10.5f, 0xFF38BDF8, false);
        dfMeta.addView(tvDiagFlowAge, lpWrapWrap(0, dp(2), 0, 0));

        dfRow.addView(makeText("›", 20, 0xFF64748B, true));

        // Evidence Summary Card
        evidenceCard = makeCard();
        diagEvidenceAnchor = evidenceCard;
        evidenceCard.setBackground(makeRoundedBg(0xFF131B2E, 0xFF38BDF8, dp(14)));
        parent.addView(evidenceCard, lpMatchWrap(0, 0, 0, dp(12)));

        LinearLayout evTop = new LinearLayout(this);
        evTop.setOrientation(LinearLayout.HORIZONTAL);
        evTop.setGravity(Gravity.CENTER_VERTICAL);
        evidenceCard.addView(evTop, lpMatchWrap(0, 0, 0, dp(4)));

        tvEvPrimary = makeText("Primary: Inconclusive (LOW)", 13.5f, 0xFF38BDF8, true);
        evTop.addView(tvEvPrimary, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnEvEn = makePillButton("EN", 0xFF0284C7, 0xFFFFFFFF);
        btnEvEn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        btnEvEn.setPadding(dp(8), dp(3), dp(8), dp(3));
        btnEvEn.setOnClickListener(v -> { verdictFa = false; refreshFlowAndVerdictUi(); });
        evTop.addView(btnEvEn, lpWrapWrap(0, 0, dp(4), 0));

        btnEvFa = makePillButton("FA", 0xFF1E293B, 0xFF94A3B8);
        btnEvFa.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        btnEvFa.setPadding(dp(8), dp(3), dp(8), dp(3));
        btnEvFa.setOnClickListener(v -> { verdictFa = true; refreshFlowAndVerdictUi(); });
        evTop.addView(btnEvFa);

        tvEvSecondary = makeText("", 11.5f, 0xFFFACC15, true);
        tvEvSecondary.setVisibility(View.GONE);
        evidenceCard.addView(tvEvSecondary, lpMatchWrap(0, 0, 0, dp(4)));

        tvEvBullets = makeText("• Run Bottleneck Check to gather throughput & shaping proof.", 11.5f, 0xFFE2E8F0, false);
        tvEvBullets.setLineSpacing(dp(2), 1f);
        evidenceCard.addView(tvEvBullets, lpMatchWrap(0, 0, 0, dp(6)));

        tvEvHint = makeText("Hint: Tiny latency pings cannot detect shaping caps or slow CDNs.", 11.5f, 0xFF94A3B8, false);
        tvEvHint.setLineSpacing(dp(2), 1f);
        tvEvHint.setPadding(dp(9), dp(6), dp(9), dp(6));
        tvEvHint.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(8)));
        evidenceCard.addView(tvEvHint);

        // SECTION: NEW BOTTLENECK MODULES
        parent.addView(makeText("BOTTLENECK MODULES", 11, 0xFF38BDF8, true), lpMatchWrap(dp(4), dp(2), 0, dp(6)));

        // 1. VPN A/B Compare (custom stateful 2-step card)
        addVpnAbCard(parent);

        // 2. Shaping / Plateau Curve (embeds ShapingChartView inline)
        LinearLayout shCard = addDiagModuleCard(parent, "shaping", "2. Shaping / Plateau Curve (10s)", "~4–8 MB",
                "Plots 250ms throughput bars to spot token-bucket burst → flat cap.");
        shapingChartView = new ShapingChartView(this);
        shCard.addView(shapingChartView, lpMatchWrap(0, 0, 0, dp(6)));
        shapingChartView.getLayoutParams().height = dp(95);

        // 3. Real-Site / CDN Probe (custom URL input + saved chips)
        addSiteProbeCard(parent);

        // 4. Domestic vs Intl DL
        addDiagModuleCard(parent, "dom_intl", "4. Domestic vs Intl DL", "~6 MB",
                "IR mirror vs Cloudflare, OVH, Debian/Fastly + Google RTT & CV.");

        // 5. MTU & Frag Check
        addDiagModuleCard(parent, "mtu", "5. MTU & Fragmentation Check", "<0.3 MB",
                "HTTPS payload stair-step + best-effort UDP sweep (non-root).");

        // 6. Loaded-RTT / Bufferbloat
        addDiagModuleCard(parent, "bufferbloat", "6. Loaded-RTT / Bufferbloat", "~2–8 MB",
                "Idle RTT vs RTT during IR & intl DL (respects VPN guardrail).");

        // SECTION: EXISTING MODULES (kept & upgraded)
        parent.addView(makeText("CORE DIAGNOSTICS", 11, 0xFF94A3B8, true), lpMatchWrap(dp(4), dp(6), 0, dp(6)));

        addDiagModuleCard(parent, "attribution", "7. 3-Way Fault Attribution", "<0.1 MB",
                "Separates Wi-Fi/Router vs Domestic IR vs International issues.");
        addDiagModuleCard(parent, "dns", "8. DNS & Encrypted DNS Lab", "<0.1 MB",
                "Checks DNS poisoning, SafeSearch hijack & open DoH / DoT servers.");
        addDiagModuleCard(parent, "dpi", "9. DPI & Mid-Stream Stall (512 KB)", "~1.5 MB",
                "Detects TLS/SNI resets and downloads freezing mid-way.");
        addDiagModuleCard(parent, "vpn", "10. VPN & UDP/QUIC Readiness", "<0.1 MB",
                "Checks UDP/QUIC 443, DoQ 853, sequential TCP ports & Exit IP.");
        addDiagModuleCard(parent, "speed", "11. Smart Speedtest (1 vs 4 Stream)", "~6–11 MB",
                "TTFB-fixed active throughput comparing 1-stream vs 4-stream.");

        // SECTION: LOCAL BASELINES (collapsible)
        LinearLayout baseBody = makeCollapsibleCard(parent, "Local Baselines (100% local)", 0xFF38BDF8, false);
        baselinesContainer = new LinearLayout(this);
        baselinesContainer.setOrientation(LinearLayout.VERTICAL);
        baseBody.addView(baselinesContainer, lpMatchWrap(0, 0, 0, dp(8)));

        Button btnClearAllLocal = makePillButton("Clear All Local Data (Baselines, Sites, A/B)", 0xFF7F1D1D, 0xFFFCA5A5);
        btnClearAllLocal.setOnClickListener(v -> confirmClearAllLocalData());
        baseBody.addView(btnClearAllLocal, lpMatchWrap(0, 0, 0, 0));
    }

    private void addVpnAbCard(LinearLayout parent) {
        LinearLayout card = makeCard();
        parent.addView(card, lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(top, lpMatchWrap(0, 0, 0, dp(4)));

        top.addView(makeText("1. VPN A/B Compare", 13.5f, 0xFFF8FAFC, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView cost = makeText("~6–10 MB", 9.5f, 0xFF94A3B8, true);
        cost.setPadding(dp(6), dp(2), dp(6), dp(2));
        cost.setBackground(makeRoundedBg(0xFF0F172A, 0xFF334155, dp(6)));
        top.addView(cost, lpWrapWrap(0, 0, dp(5), 0));

        TextView badge = makeText("IDLE", 9.5f, 0xFF94A3B8, true);
        badge.setPadding(dp(6), dp(2), dp(6), dp(2));
        badge.setBackground(makeRoundedBg(0xFF1E293B, 0xFF334155, dp(8)));
        top.addView(badge, lpWrapWrap(0, 0, dp(5), 0));
        diagBadges.put("vpn_ab", badge);

        Button btnHelp = makePillButton("?", 0xFF1E293B, 0xFF38BDF8);
        btnHelp.setPadding(dp(8), dp(4), dp(8), dp(4));
        btnHelp.setOnClickListener(v -> DiagnosticHelpDialog.show(this, "vpn_ab"));
        top.addView(btnHelp);

        tvVpnAbHint = makeText("Snapshot Step A, toggle VPN ON/OFF, then run Step B (survives app switch).",
                11.5f, 0xFF94A3B8, false);
        card.addView(tvVpnAbHint, lpMatchWrap(0, 0, 0, dp(6)));

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(btnRow, lpMatchWrap(0, 0, 0, dp(6)));

        btnVpnAbStep = makePillButton("Start Step A", 0xFF0284C7, 0xFFFFFFFF);
        btnVpnAbStep.setOnClickListener(v -> runVpnAbAction());
        btnRow.addView(btnVpnAbStep, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.5f));
        btnRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));

        btnVpnAbReset = makePillButton("Reset", 0xFF1E293B, 0xFFCBD5E1);
        btnVpnAbReset.setOnClickListener(v -> {
            VpnCompareSession.clear(this);
            lastVpnDiff = null;
            synchronized (diagLastResults) { diagLastResults.remove("vpn_ab"); }
            loadPersistedVpnAbState();
            refreshFlowAndVerdictUi();
        });
        btnRow.addView(btnVpnAbReset, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f));

        TextView tvHl = makeText("No A/B comparison yet.", 12f, 0xFFCBD5E1, true);
        card.addView(tvHl, lpMatchWrap(0, 0, 0, dp(4)));
        diagHeadlines.put("vpn_ab", tvHl);

        TextView tvDet = makeText("", 10.5f, 0xFFE2E8F0, false);
        tvDet.setTypeface(Typeface.MONOSPACE);
        tvDet.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvDet.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(8)));
        tvDet.setVisibility(View.GONE);
        card.addView(tvDet);
        diagDetails.put("vpn_ab", tvDet);
    }

    private void addSiteProbeCard(LinearLayout parent) {
        LinearLayout card = makeCard();
        parent.addView(card, lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(top, lpMatchWrap(0, 0, 0, dp(4)));

        top.addView(makeText("3. Real-Site / CDN Probe", 13.5f, 0xFFF8FAFC, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView cost = makeText("~1–2 MB", 9.5f, 0xFF94A3B8, true);
        cost.setPadding(dp(6), dp(2), dp(6), dp(2));
        cost.setBackground(makeRoundedBg(0xFF0F172A, 0xFF334155, dp(6)));
        top.addView(cost, lpWrapWrap(0, 0, dp(5), 0));

        TextView badge = makeText("IDLE", 9.5f, 0xFF94A3B8, true);
        badge.setPadding(dp(6), dp(2), dp(6), dp(2));
        badge.setBackground(makeRoundedBg(0xFF1E293B, 0xFF334155, dp(8)));
        top.addView(badge, lpWrapWrap(0, 0, dp(5), 0));
        diagBadges.put("site", badge);

        Button btnHelp = makePillButton("?", 0xFF1E293B, 0xFF38BDF8);
        btnHelp.setPadding(dp(8), dp(4), dp(8), dp(4));
        btnHelp.setOnClickListener(v -> DiagnosticHelpDialog.show(this, "site"));
        top.addView(btnHelp);

        card.addView(makeText("Tests domain/image CDN vs Cloudflare (512 KB + 4× parallel burst).",
                11.5f, 0xFF94A3B8, false), lpMatchWrap(0, 0, 0, dp(6)));

        LinearLayout inRow = new LinearLayout(this);
        inRow.setOrientation(LinearLayout.HORIZONTAL);
        inRow.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(inRow, lpMatchWrap(0, 0, 0, dp(6)));

        etSiteUrl = new EditText(this);
        etSiteUrl.setText(Prefs.getLastSiteUrl(this));
        etSiteUrl.setHint("e.g. mangadex.org or slow image URL");
        etSiteUrl.setTextColor(0xFFF8FAFC);
        etSiteUrl.setHintTextColor(0xFF64748B);
        etSiteUrl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        etSiteUrl.setSingleLine(true);
        etSiteUrl.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        etSiteUrl.setPadding(dp(10), dp(7), dp(10), dp(7));
        etSiteUrl.setBackground(makeRoundedBg(0xFF0F172A, 0xFF334155, dp(8)));
        inRow.addView(etSiteUrl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnRunSite = makePillButton("Test", 0xFF0284C7, 0xFFFFFFFF);
        btnRunSite.setPadding(dp(12), dp(7), dp(12), dp(7));
        btnRunSite.setOnClickListener(v -> runSingleDiagnostic("site"));
        inRow.addView(btnRunSite, lpWrapWrap(dp(6), 0, 0, 0));

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        siteChipsContainer = new LinearLayout(this);
        siteChipsContainer.setOrientation(LinearLayout.HORIZONTAL);
        chipScroll.addView(siteChipsContainer);
        card.addView(chipScroll, lpMatchWrap(0, 0, 0, dp(6)));
        rebuildSiteChips();

        TextView tvHl = makeText("Paste a URL and tap Test.", 12f, 0xFFCBD5E1, true);
        card.addView(tvHl, lpMatchWrap(0, 0, 0, dp(4)));
        diagHeadlines.put("site", tvHl);

        TextView tvDet = makeText("", 10.5f, 0xFFE2E8F0, false);
        tvDet.setTypeface(Typeface.MONOSPACE);
        tvDet.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvDet.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(8)));
        tvDet.setVisibility(View.GONE);
        card.addView(tvDet);
        diagDetails.put("site", tvDet);
    }

    private LinearLayout addDiagModuleCard(LinearLayout parent, String key, String title, String costBadge, String subtitle) {
        LinearLayout card = makeCard();
        parent.addView(card, lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(top, lpMatchWrap(0, 0, 0, dp(4)));

        top.addView(makeText(title, 13.5f, 0xFFF8FAFC, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (costBadge != null && !costBadge.isEmpty()) {
            TextView cost = makeText(costBadge, 9.5f, 0xFF94A3B8, true);
            cost.setPadding(dp(6), dp(2), dp(6), dp(2));
            cost.setBackground(makeRoundedBg(0xFF0F172A, 0xFF334155, dp(6)));
            top.addView(cost, lpWrapWrap(0, 0, dp(5), 0));
        }

        TextView badge = makeText("IDLE", 9.5f, 0xFF94A3B8, true);
        badge.setPadding(dp(6), dp(2), dp(6), dp(2));
        badge.setBackground(makeRoundedBg(0xFF1E293B, 0xFF334155, dp(8)));
        top.addView(badge, lpWrapWrap(0, 0, dp(5), 0));
        diagBadges.put(key, badge);

        Button btnHelp = makePillButton("?", 0xFF1E293B, 0xFF38BDF8);
        btnHelp.setPadding(dp(8), dp(4), dp(8), dp(4));
        btnHelp.setOnClickListener(v -> DiagnosticHelpDialog.show(this, key));
        top.addView(btnHelp, lpWrapWrap(0, 0, dp(5), 0));

        Button btnRun = makePillButton("Run", 0xFF0F172A, 0xFF38BDF8);
        btnRun.setPadding(dp(9), dp(4), dp(9), dp(4));
        btnRun.setOnClickListener(v -> runSingleDiagnostic(key));
        top.addView(btnRun);

        card.addView(makeText(subtitle, 11.5f, 0xFF94A3B8, false), lpMatchWrap(0, 0, 0, dp(6)));

        TextView tvHl = makeText("Not run yet.", 12f, 0xFFCBD5E1, true);
        card.addView(tvHl, lpMatchWrap(0, 0, 0, dp(6)));
        diagHeadlines.put(key, tvHl);

        TextView tvDet = makeText("", 10.5f, 0xFFE2E8F0, false);
        tvDet.setTypeface(Typeface.MONOSPACE);
        tvDet.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvDet.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(8)));
        tvDet.setVisibility(View.GONE);
        card.addView(tvDet, lpMatchWrap(0, 0, 0, 0));
        diagDetails.put(key, tvDet);
        return card;
    }

    private void rebuildSiteChips() {
        if (siteChipsContainer == null) return;
        siteChipsContainer.removeAllViews();
        List<String> saved = Prefs.getSavedSiteUrls(this);
        for (int i = 0; i < saved.size(); i++) {
            final String u = saved.get(i);
            String label = u.length() > 26 ? u.substring(0, 24) + "…" : u;
            TextView chip = makeText(label, 10.5f, 0xFFCBD5E1, true);
            chip.setPadding(dp(9), dp(4), dp(9), dp(4));
            chip.setBackground(makeRoundedBg(0xFF1E293B, 0xFF334155, dp(12)));
            chip.setOnClickListener(v -> {
                if (etSiteUrl != null) etSiteUrl.setText(u);
                Prefs.setLastSiteUrl(this, u);
            });
            siteChipsContainer.addView(chip, lpWrapWrap(0, 0, dp(5), 0));
        }
    }

    private void setDiagBusy(boolean busy, String statusMsg) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (btnDiagRunAll != null) {
                btnDiagRunAll.setEnabled(!busy);
                btnDiagRunAll.setAlpha(busy ? 0.55f : 1f);
            }
            if (btnDiagStop != null) {
                btnDiagStop.setEnabled(busy);
                btnDiagStop.setAlpha(busy ? 1f : 0.45f);
            }
            if (btnVpnAbStep != null) btnVpnAbStep.setEnabled(!busy);
            if (tvDiagSuiteStatus != null && statusMsg != null) {
                tvDiagSuiteStatus.setText(statusMsg);
            }
        });
    }

    private void setModuleRunning(String key) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            TextView b = diagBadges.get(key);
            if (b != null) {
                b.setText("RUNNING");
                b.setTextColor(0xFF38BDF8);
                b.setBackground(makeRoundedBg(0xFF0C4A6E, 0xFF38BDF8, dp(8)));
            }
            TextView hl = diagHeadlines.get(key);
            if (hl != null) {
                hl.setText("Running probe…");
                hl.setTextColor(0xFF38BDF8);
            }
        });
    }

    private void applyModuleResult(DiagnosticEngine.ModuleResult r) {
        synchronized (diagLastResults) {
            diagLastResults.put(r.key, r);
        }
        if ("vpn".equals(r.key) && r.headline != null) {
            boolean diagQuicOpen = r.headline.contains("UDP/QUIC Open");
            lastQuicOpen = diagQuicOpen;
            lastQuicCheckMs = System.currentTimeMillis();
            ProbeResult cur = LiveState.getLatest();
            if (cur != null && cur.transportLabel != null) {
                lastQuicTransport = cur.transportLabel;
            }
        }
        runOnUiThread(() -> {
            if ("vpn".equals(r.key) && lastQuicOpen != null) {
                renderQuicBadge(lastQuicOpen, false);
            }
            if (isFinishing() || isDestroyed()) return;
            TextView b = diagBadges.get(r.key);
            int fg = 0xFF38BDF8;
            int bg = 0xFF1E293B;
            if ("OK".equals(r.status)) { fg = 0xFF4ADE80; bg = 0xFF14532D; }
            else if ("WARN".equals(r.status)) { fg = 0xFFFACC15; bg = 0xFF713F12; }
            else if ("FAIL".equals(r.status)) { fg = 0xFFF87171; bg = 0xFF7F1D1D; }
            if (b != null) {
                b.setText(r.status);
                b.setTextColor(fg);
                b.setBackground(makeRoundedBg(bg, fg, dp(8)));
            }
            TextView hl = diagHeadlines.get(r.key);
            if (hl != null) {
                hl.setText(r.headline + " (" + r.elapsedMs + " ms)");
                hl.setTextColor(fg);
            }
            TextView det = diagDetails.get(r.key);
            if (det != null) {
                det.setText(r.details);
                det.setVisibility(r.details.isEmpty() ? View.GONE : View.VISIBLE);
            }
            if ("shaping".equals(r.key) && shapingChartView != null && lastShapingResult != null) {
                shapingChartView.setResult(lastShapingResult);
            }
            refreshFlowAndVerdictUi();
        });
    }

    private void ensureFlowContext(String transport) {
        if (transport == null || "No Network".equals(transport) || "Unknown".equals(transport)) return;
        String key = FlowScorer.buildContextKey(transport);
        if (!key.equals(lastFlowContextKey)) {
            lastFlowContextKey = key;
            lastShapingResult = null;
            lastSpeedResult = null;
            lastDomIntlResult = null;
            lastMtuResult = null;
            lastBufferbloatResult = null;
        }
    }

    private DiagnosticEngine.ModuleResult executeDiagKey(String key) {
        String transport = NetworkProber.detectTransport(getApplicationContext());
        ensureFlowContext(transport);
        switch (key) {
            case "shaping": {
                ShapingProbe.Result sr = ShapingProbe.run(diagCancel);
                if (!diagCancel.get()) {
                    lastShapingResult = sr;
                    if (sr.ok) {
                        BaselineStore.recordThroughput(getApplicationContext(), transport,
                                sr.avgMbps, -1, sr.burstMbps, sr.plateauMbps);
                    }
                    recomputeFlowScore(transport);
                }
                return sr.toModuleResult();
            }
            case "site": {
                String raw = etSiteUrl != null ? etSiteUrl.getText().toString().trim() : Prefs.getLastSiteUrl(this);
                if (raw.isEmpty()) {
                    lastSiteResult = null;
                    return new DiagnosticEngine.ModuleResult("site", "Real-Site / CDN Probe", "INFO",
                            "Enter a domain or URL first", "", 1);
                }
                Prefs.addSavedSiteUrl(getApplicationContext(), raw);
                runOnUiThread(this::rebuildSiteChips);
                List<String> saved = Prefs.getSavedSiteUrls(getApplicationContext());
                int idx = saved.indexOf(raw);
                String alias = "Custom Site #" + (idx >= 0 ? (idx + 1) : 1);
                SiteProbe.Result sr = SiteProbe.run(raw, alias, diagCancel);
                if (!diagCancel.get()) {
                    lastSiteResult = sr;
                }
                // Show full details on-screen locally; redaction happens on export when Hide URLs is ON
                return sr.toModuleResult(false, diagRedactIp);
            }
            case "dom_intl": {
                DiagnosticEngine.DomesticVsIntlResult dr = DiagnosticEngine.runDomesticVsIntl(getApplicationContext(), diagCancel);
                if (!diagCancel.get() && (dr.module == null || !"Cancelled by user".equals(dr.module.headline))) {
                    lastDomIntlResult = dr;
                    double intlBest = dr.intlBestMbps();
                    if (dr.domesticMbps > 0 || intlBest > 0) {
                        BaselineStore.recordDomesticIntl(getApplicationContext(), transport,
                                dr.domesticMbps, intlBest);
                    }
                    recomputeFlowScore(transport);
                }
                return dr.module;
            }
            case "mtu": {
                MtuProbe.Result mr = MtuProbe.run(diagCancel);
                if (!diagCancel.get()) {
                    lastMtuResult = mr;
                    recomputeFlowScore(transport);
                }
                return mr.toModuleResult();
            }
            case "bufferbloat": {
                BufferbloatProbe.Result br = BufferbloatProbe.run(getApplicationContext(), diagCancel);
                if (!diagCancel.get() && !br.cancelled) {
                    lastBufferbloatResult = br;
                    recomputeFlowScore(transport);
                }
                return br.toModuleResult(false, diagRedactIp);
            }
            case "attribution":
                return DiagnosticEngine.runFaultAttribution(getApplicationContext(), diagRedactIp, diagCancel);
            case "dns":
                return DiagnosticEngine.runDnsLab(diagRedactIp, diagCancel);
            case "dpi": {
                DiagnosticEngine.ModuleResult dr = DiagnosticEngine.runDpiAndStallCheck(diagCancel);
                if (!diagCancel.get()) {
                    synchronized (diagLastResults) { diagLastResults.put("dpi", dr); }
                    recomputeFlowScore(transport);
                }
                return dr;
            }
            case "vpn":
                return DiagnosticEngine.runVpnReadiness(diagRedactIp, diagCancel);
            case "speed":
            default: {
                DiagnosticEngine.SpeedTestResult sp = DiagnosticEngine.runSmartSpeedTestDetailed(diagCancel);
                if (!diagCancel.get()) {
                    lastSpeedResult = sp;
                    if (sp.singleMbps > 0 || sp.multiMbps > 0) {
                        BaselineStore.recordThroughput(getApplicationContext(), transport,
                                sp.singleMbps, sp.multiMbps, -1, -1);
                    }
                    recomputeFlowScore(transport);
                }
                return sp.module;
            }
        }
    }

    private void recomputeFlowScore(String transport) {
        ensureFlowContext(transport);
        FlowScorer.FlowInputs in = new FlowScorer.FlowInputs();
        in.vpnOn = transport != null && transport.contains("VPN");
        String detailed = BaselineStore.detectDetailedTransport(getApplicationContext(), transport);
        int bar = detailed.indexOf('|');
        in.transportBase = bar > 0 ? detailed.substring(0, bar) : "Mobile";
        in.baselineMbps = BaselineStore.getBaselineThroughputMbps(getApplicationContext(), transport);

        FlowScorer.FlowSnapshot existing = FlowScorer.getCurrent(getApplicationContext(), transport);
        if (existing != null && !existing.stale) {
            in.singleMbps = existing.singleMbps;
            in.multiMbps = existing.multiMbps;
            in.domesticMbps = existing.domesticMbps;
            in.burstMbps = existing.burstMbps;
            in.plateauMbps = existing.plateauMbps;
            in.dropRatio = existing.dropRatio;
            in.steadyCv = existing.steadyCv;
            if (existing.stallCount >= 0 || existing.dpiResets >= 0) {
                in.stallCount = existing.stallCount;
                in.dpiResets = existing.dpiResets;
            }
            if (existing.mtuTested) {
                in.mtuTested = true;
                in.mtuSuspected = existing.mtuSuspected;
            }
            if (existing.bloatDeltaMs >= 0) {
                in.bloatDeltaMs = existing.bloatDeltaMs;
                in.bloatSide = existing.bloatSide;
            }
            if (in.baselineMbps <= 0.5 && existing.baselineMbps > 0.5) {
                in.baselineMbps = existing.baselineMbps;
            }
        }

        boolean attemptedIntl = (in.singleMbps > 0 || in.multiMbps > 0 || in.plateauMbps > 0);
        boolean anyIntlOk = attemptedIntl;

        if (lastSpeedResult != null) {
            attemptedIntl = true;
            if (lastSpeedResult.singleMbps > 0 || lastSpeedResult.multiMbps > 0) {
                if (lastSpeedResult.singleMbps > 0) in.singleMbps = lastSpeedResult.singleMbps;
                if (lastSpeedResult.multiMbps > 0) in.multiMbps = lastSpeedResult.multiMbps;
                anyIntlOk = true;
            } else {
                // Explicit failed speedtest overrides stale prior snapshot speeds.
                in.singleMbps = -1;
                in.multiMbps = -1;
                if (lastShapingResult == null || !lastShapingResult.ok) {
                    in.burstMbps = -1;
                    in.plateauMbps = -1;
                    in.dropRatio = -1;
                    in.steadyCv = -1;
                }
                anyIntlOk = false;
            }
        }
        if (lastShapingResult != null && lastShapingResult.ok) {
            attemptedIntl = true;
            anyIntlOk = true;
            if (in.singleMbps <= 0) in.singleMbps = lastShapingResult.avgMbps;
            in.burstMbps = lastShapingResult.burstMbps;
            in.plateauMbps = lastShapingResult.plateauMbps;
            in.dropRatio = lastShapingResult.dropRatio;
            in.steadyCv = lastShapingResult.steadyCv;
        }
        if (lastDomIntlResult != null) {
            attemptedIntl = true;
            if (lastDomIntlResult.domesticMbps > 0) in.domesticMbps = lastDomIntlResult.domesticMbps;
            double intlAltBest = lastDomIntlResult.intlBestMbps();
            if (in.multiMbps <= 0 && intlAltBest > 0) in.multiMbps = intlAltBest;
            if (intlAltBest > 0) anyIntlOk = true;
        }
        in.totalIntlFail = attemptedIntl && !anyIntlOk;

        if (lastMtuResult != null) {
            in.mtuTested = true;
            in.mtuSuspected = lastMtuResult.suspectedMtuIssue;
        }
        if (lastBufferbloatResult != null && !lastBufferbloatResult.cancelled
                && !BufferbloatProbe.SIDE_INCONCLUSIVE.equals(lastBufferbloatResult.side)) {
            in.bloatDeltaMs = lastBufferbloatResult.worstDeltaMs();
            in.bloatSide = lastBufferbloatResult.side;
        }
        DiagnosticEngine.ModuleResult dpiRes;
        synchronized (diagLastResults) { dpiRes = diagLastResults.get("dpi"); }
        if (dpiRes != null && !"INFO".equals(dpiRes.status) && dpiRes.details != null) {
            String d = dpiRes.details;
            in.stallCount = countOccurrences(d, "STALLED");
            in.dpiResets = countOccurrences(d, "DPI_RESET");
        }
        FlowScorer.computeAndSave(getApplicationContext(), transport, in);
        runOnUiThread(() -> {
            rebuildBaselinesUi();
            refreshFlowAndVerdictUi();
        });
    }

    private static int countOccurrences(String text, String sub) {
        if (text == null || sub == null || sub.isEmpty()) return 0;
        int c = 0, idx = 0;
        while ((idx = text.indexOf(sub, idx)) != -1) { c++; idx += sub.length(); }
        return c;
    }

    private void runSingleDiagnostic(String key) {
        if (diagExec.isShutdown()) return;
        if (!diagRunning.compareAndSet(false, true)) {
            Toast.makeText(this, "A diagnostic test is already running.", Toast.LENGTH_SHORT).show();
            return;
        }
        diagCancel.set(false);
        setDiagBusy(true, "Running " + key + " diagnostic…");
        setModuleRunning(key);
        diagExec.execute(() -> {
            try {
                DiagnosticEngine.ModuleResult r = executeDiagKey(key);
                applyModuleResult(r);
            } finally {
                diagRunning.set(false);
                setDiagBusy(false, diagCancel.get() ? "Stopped by user." : "Completed " + key + " check.");
            }
        });
    }

    private void runAllDiagnostics() {
        if (diagExec.isShutdown()) return;
        if (!diagRunning.compareAndSet(false, true)) {
            Toast.makeText(this, "A diagnostic checkup is already running.", Toast.LENGTH_SHORT).show();
            return;
        }
        diagCancel.set(false);
        final String[] keys = new String[]{"shaping", "dom_intl", "bufferbloat", "mtu", "attribution", "dns", "dpi", "vpn", "speed"};
        setDiagBusy(true, "Running full bottleneck check (~18–30 MB)…");
        diagExec.execute(() -> {
            try {
                for (int i = 0; i < keys.length; i++) {
                    if (diagCancel.get()) break;
                    String k = keys[i];
                    setDiagBusy(true, "Step " + (i + 1) + "/" + keys.length + " (" + k + ")…");
                    setModuleRunning(k);
                    DiagnosticEngine.ModuleResult r = executeDiagKey(k);
                    applyModuleResult(r);
                }
            } finally {
                diagRunning.set(false);
                setDiagBusy(false, diagCancel.get()
                        ? "Full checkup stopped by user."
                        : "Bottleneck check complete — export HTML or MD anytime.");
            }
        });
    }

    private void runVpnAbAction() {
        if (diagExec.isShutdown()) return;
        if (!diagRunning.compareAndSet(false, true)) {
            Toast.makeText(this, "A diagnostic test is already running.", Toast.LENGTH_SHORT).show();
            return;
        }
        final VpnCompareSession.Snapshot existingA = VpnCompareSession.loadStepA(this);
        final VpnCompareSession.Snapshot existingB = VpnCompareSession.loadStepB(this);
        final boolean isStepB = (existingA != null && existingB == null);
        if (!isStepB && existingA != null) {
            // Starting a fresh A/B run ("Re-run Step A"): clear previous pair first
            VpnCompareSession.clear(this);
            lastVpnDiff = null;
            synchronized (diagLastResults) { diagLastResults.remove("vpn_ab"); }
        }
        diagCancel.set(false);
        setDiagBusy(true, isStepB ? "Waiting 2s settle & running Step B…" : "Running VPN A/B Step A…");
        setModuleRunning("vpn_ab");
        diagExec.execute(() -> {
            try {
                VpnCompareSession.Snapshot snap = VpnCompareSession.captureSnapshot(getApplicationContext(), isStepB, diagCancel);
                if (diagCancel.get()) {
                    runOnUiThread(() -> {
                        loadPersistedVpnAbState();
                        refreshFlowAndVerdictUi();
                    });
                    return;
                }
                if (!isStepB) {
                    VpnCompareSession.saveStepA(getApplicationContext(), snap);
                    runOnUiThread(() -> {
                        loadPersistedVpnAbState();
                        refreshFlowAndVerdictUi();
                    });
                } else {
                    VpnCompareSession.saveStepB(getApplicationContext(), snap);
                    VpnCompareSession.DiffReport diff = VpnCompareSession.compare(existingA, snap);
                    lastVpnDiff = diff;
                    applyModuleResult(diff.toModuleResult());
                    runOnUiThread(this::loadPersistedVpnAbState);
                }
            } finally {
                diagRunning.set(false);
                setDiagBusy(false, diagCancel.get()
                        ? "VPN A/B cancelled."
                        : (isStepB ? "VPN A/B comparison complete." : "Step A saved — toggle VPN then run Step B."));
            }
        });
    }

    private void loadPersistedVpnAbState() {
        if (btnVpnAbStep == null || tvVpnAbHint == null) return;
        VpnCompareSession.Snapshot a = VpnCompareSession.loadStepA(this);
        VpnCompareSession.Snapshot b = VpnCompareSession.loadStepB(this);
        String curTr = NetworkProber.detectTransport(this);
        boolean curVpn = curTr.contains("VPN");

        if (a == null) {
            btnVpnAbStep.setText("Start Step A (" + (curVpn ? "VPN ON" : "DIRECT") + ")");
            btnVpnAbStep.setBackground(makeRoundedBg(0xFF0284C7, 0xFF38BDF8, dp(20)));
            tvVpnAbHint.setText("Snapshot Step A, toggle VPN ON/OFF, then run Step B (survives app switch).");
            TextView badge = diagBadges.get("vpn_ab");
            if (badge != null) {
                badge.setText("IDLE");
                badge.setTextColor(0xFF94A3B8);
                badge.setBackground(makeRoundedBg(0xFF1E293B, 0xFF334155, dp(8)));
            }
            TextView hl = diagHeadlines.get("vpn_ab");
            if (hl != null) { hl.setText("No A/B comparison yet."); hl.setTextColor(0xFFCBD5E1); }
            TextView det = diagDetails.get("vpn_ab");
            if (det != null) det.setVisibility(View.GONE);
        } else if (b == null) {
            boolean flipped = (curVpn != a.vpnOn);
            btnVpnAbStep.setText(flipped ? "▶ Run Step B (" + (curVpn ? "VPN ON" : "DIRECT") + ")" : "Waiting for VPN flip…");
            btnVpnAbStep.setBackground(makeRoundedBg(flipped ? 0xFF16A34A : 0xFFD97706, 0xFF334155, dp(20)));
            tvVpnAbHint.setText(flipped
                    ? "VPN flip detected! Tap Run Step B to finish the comparison."
                    : ("Step A saved (" + (a.vpnOn ? "VPN ON" : "DIRECT") + "). Now toggle your VPN " + (a.vpnOn ? "OFF" : "ON") + "…"));
            TextView badge = diagBadges.get("vpn_ab");
            if (badge != null) {
                badge.setText("STEP 1/2");
                badge.setTextColor(0xFFFACC15);
                badge.setBackground(makeRoundedBg(0xFF713F12, 0xFFFACC15, dp(8)));
            }
        } else {
            lastVpnDiff = VpnCompareSession.compare(a, b);
            DiagnosticEngine.ModuleResult mr = lastVpnDiff.toModuleResult();
            synchronized (diagLastResults) {
                diagLastResults.put("vpn_ab", mr);
            }
            btnVpnAbStep.setText("Re-run Step A");
            btnVpnAbStep.setBackground(makeRoundedBg(0xFF1E293B, 0xFF38BDF8, dp(20)));
            tvVpnAbHint.setText("Comparison complete. Tap Reset or Re-run Step A for a new test.");
            TextView badge = diagBadges.get("vpn_ab");
            if (badge != null) {
                badge.setText(mr.status);
                int fg = "OK".equals(mr.status) ? 0xFF4ADE80 : ("WARN".equals(mr.status) ? 0xFFFACC15 : 0xFF38BDF8);
                int bg = "OK".equals(mr.status) ? 0xFF14532D : ("WARN".equals(mr.status) ? 0xFF713F12 : 0xFF1E293B);
                badge.setTextColor(fg);
                badge.setBackground(makeRoundedBg(bg, fg, dp(8)));
            }
            TextView hl = diagHeadlines.get("vpn_ab");
            if (hl != null) { hl.setText(mr.headline); }
            TextView det = diagDetails.get("vpn_ab");
            if (det != null) { det.setText(mr.details); det.setVisibility(View.VISIBLE); }
        }
    }

    private void registerVpnFlipCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || vpnFlipCallback != null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return;
            vpnFlipCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    runOnUiThread(() -> { loadPersistedVpnAbState(); refreshFlowAndVerdictUi(); });
                }

                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    runOnUiThread(() -> { loadPersistedVpnAbState(); refreshFlowAndVerdictUi(); });
                }

                @Override
                public void onLost(Network network) {
                    runOnUiThread(() -> { loadPersistedVpnAbState(); refreshFlowAndVerdictUi(); });
                }
            };
            cm.registerDefaultNetworkCallback(vpnFlipCallback);
        } catch (Throwable ignored) {}
    }

    private void unregisterVpnFlipCallback() {
        if (vpnFlipCallback != null) {
            try {
                ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(vpnFlipCallback);
            } catch (Throwable ignored) {}
            vpnFlipCallback = null;
        }
    }

    private VerdictEngine.VerdictReport computeCurrentVerdict(boolean hideUrlsFlag) {
        ProbeResult live = LiveState.getLatest();
        String tr = live != null ? live.transportLabel : NetworkProber.detectTransport(this);
        ensureFlowContext(tr);
        VerdictEngine.Inputs vi = new VerdictEngine.Inputs();
        vi.liveProbe = live;
        vi.flow = FlowScorer.getCurrent(this, tr);
        vi.shaping = lastShapingResult;
        vi.vpnDiff = lastVpnDiff;
        vi.site = lastSiteResult;
        vi.mtu = lastMtuResult;
        vi.bufferbloat = (lastBufferbloatResult != null && !lastBufferbloatResult.cancelled) ? lastBufferbloatResult : null;
        vi.domIntl = lastDomIntlResult;
        synchronized (diagLastResults) {
            DiagnosticEngine.ModuleResult dpi = diagLastResults.get("dpi");
            vi.dpi = (dpi != null && !"INFO".equals(dpi.status)) ? dpi : null;
            vi.speed = diagLastResults.get("speed");
        }
        double curSingleMbps = -1;
        double curMultiMbps = -1;
        double curDomIntlMbps = -1;
        if (lastSpeedResult != null) {
            if (lastSpeedResult.singleMbps > 0) curSingleMbps = lastSpeedResult.singleMbps;
            if (lastSpeedResult.multiMbps > 0) curMultiMbps = lastSpeedResult.multiMbps;
        }
        if (curSingleMbps <= 0 && lastShapingResult != null && lastShapingResult.ok) {
            curSingleMbps = lastShapingResult.avgMbps;
        }
        if (lastDomIntlResult != null) {
            vi.domesticMbps = lastDomIntlResult.domesticMbps;
            vi.intlBestMbps = lastDomIntlResult.intlBestMbps();
            if (vi.intlBestMbps > 0) curDomIntlMbps = vi.intlBestMbps;
        }
        vi.vpnOn = tr != null && tr.contains("VPN");
        if (curSingleMbps > 0 || curMultiMbps > 0 || curDomIntlMbps > 0) {
            vi.baselineComparison = BaselineStore.evaluateComparison(
                    this, tr, curSingleMbps, curMultiMbps, curDomIntlMbps, vi.domesticMbps);
        }
        vi.passiveBaselineDelta = live != null ? live.baselineDelta : "";
        vi.hideUrls = hideUrlsFlag;
        return VerdictEngine.evaluate(vi);
    }

    private FlowScorer.FlowEvaluation evaluateCurrentFlow(ProbeResult live, String tr) {
        boolean liveActive = LiveState.isRunning()
                && !LiveState.isPaused()
                && !LiveState.isNoNetwork()
                && LiveState.getWarmupPhase() != LiveState.PHASE_CALCULATING;
        return FlowScorer.evaluateHybrid(
                this,
                tr,
                live,
                liveActive,
                LiveState.isPaused(),
                LiveState.isNoNetwork()
        );
    }

    private String resolveActiveTransport(ProbeResult live) {
        String detected = NetworkProber.detectTransport(this);
        if (detected != null && !detected.isEmpty() && !"Unknown".equals(detected)) {
            return detected;
        }
        return (live != null && live.transportLabel != null) ? live.transportLabel : "Unknown";
    }

    private void openFlowScoreDialog() {
        ProbeResult live = LiveState.getLatest();
        String tr = resolveActiveTransport(live);
        ensureFlowContext(tr);
        FlowScorer.FlowEvaluation eval = evaluateCurrentFlow(live, tr);
        FlowScoreDialog.show(this, eval, new FlowScoreDialog.Actions() {
            @Override
            public void onRunFullCheck() {
                switchMainTab(true);
                runAllDiagnostics();
            }

            @Override
            public void onRunShapingOnly() {
                switchMainTab(true);
                runSingleDiagnostic("shaping");
            }
        });
    }

    private void styleFlowModeBadge(TextView tv, String mode, boolean stale) {
        if (tv == null) return;
        String text;
        int bg;
        int fg;
        if (FlowScorer.MODE_HYBRID.equals(mode)) {
            text = stale ? "HYBRID*" : "HYBRID";
            bg = stale ? 0xFF422006 : 0xFF0C4A6E;
            fg = stale ? 0xFFFACC15 : 0xFF38BDF8;
        } else if (FlowScorer.MODE_LIVE.equals(mode)) {
            text = "LIVE";
            bg = 0xFF14532D;
            fg = 0xFF4ADE80;
        } else if (FlowScorer.MODE_SNAPSHOT.equals(mode)) {
            text = stale ? "STALE" : "SNAP";
            bg = stale ? 0xFF422006 : 0xFF1E293B;
            fg = stale ? 0xFFFACC15 : 0xFFCBD5E1;
        } else {
            text = "UNTESTED";
            bg = 0xFF1E293B;
            fg = 0xFF94A3B8;
        }
        tv.setText(text);
        tv.setTextColor(fg);
        tv.setBackground(makeRoundedBg(bg, fg, dp(6)));
    }

    private void refreshFlowAndVerdictUi() {
        if (isFinishing() || isDestroyed()) return;
        ProbeResult live = LiveState.getLatest();
        String tr = resolveActiveTransport(live);
        FlowScorer.FlowEvaluation eval = evaluateCurrentFlow(live, tr);

        int fc;
        if (eval.score < 0) {
            fc = 0xFF64748B;
        } else if (eval.stale && FlowScorer.MODE_SNAPSHOT.equals(eval.mode)) {
            fc = 0xFF94A3B8;
        } else if (eval.score >= 80) {
            fc = 0xFF22C55E;
        } else if (eval.score >= 62) {
            fc = 0xFF4ADE80;
        } else if (eval.score >= 42) {
            fc = 0xFFFACC15;
        } else {
            fc = 0xFFEF4444;
        }
        String scoreText = eval.score >= 0 ? (eval.score + "%") : "--";
        int ageColor = eval.liveAdjustment < 0 ? 0xFFF87171
                : (eval.stale ? 0xFFFACC15
                : (FlowScorer.MODE_LIVE.equals(eval.mode) ? 0xFF4ADE80 : 0xFF38BDF8));

        // Update Monitor Flow Score Hero Box
        if (tvFlowScore != null && tvFlowLabel != null && tvFlowAge != null) {
            tvFlowScore.setText(scoreText);
            tvFlowScore.setTextColor(fc);
            tvFlowLabel.setText(eval.label);
            tvFlowLabel.setTextColor(eval.score < 0 ? 0xFF94A3B8 : fc);
            tvFlowAge.setText(eval.ageText);
            tvFlowAge.setTextColor(ageColor);
            styleFlowModeBadge(tvFlowMode, eval.mode, eval.stale);
        }

        // Update Diagnostics Synced Flow Score Summary Card
        if (tvDiagFlowScore != null && tvDiagFlowLabel != null && tvDiagFlowAge != null) {
            tvDiagFlowScore.setText(scoreText);
            tvDiagFlowScore.setTextColor(fc);
            tvDiagFlowLabel.setText(eval.label);
            tvDiagFlowLabel.setTextColor(eval.score < 0 ? 0xFF94A3B8 : fc);
            String diagSub = eval.ageText + "  ·  tap for breakdown";
            tvDiagFlowAge.setText(diagSub);
            tvDiagFlowAge.setTextColor(ageColor);
            styleFlowModeBadge(tvDiagFlowMode, eval.mode, eval.stale);
        }

        // Compute Verdict (on-screen shows full URLs locally; export respects diagHideUrls!)
        VerdictEngine.VerdictReport vr = computeCurrentVerdict(false);
        VerdictEngine.Candidate p = vr.primary;
        int sc = "OK".equals(p.severity) ? 0xFF4ADE80 : ("WARN".equals(p.severity) ? 0xFFFACC15 : ("FAIL".equals(p.severity) ? 0xFFF87171 : 0xFF38BDF8));

        if (verdictBanner != null && tvBannerTitle != null && tvBannerSub != null && btnBannerAction != null) {
            String icon = "OK".equals(p.severity) ? "✓ " : ("INFO".equals(p.severity) ? "ℹ " : "⚠ ");
            tvBannerTitle.setText(icon + p.label + " • " + p.confidence + " confidence");
            tvBannerTitle.setTextColor(sc);
            String sub = (live != null && live.baselineDelta != null && !live.baselineDelta.isEmpty())
                    ? live.baselineDelta : p.summary;
            tvBannerSub.setText(sub);
            verdictBanner.setBackground(makeRoundedBg(0xFF131B2E, sc, dp(12)));
            bannerActionKey = p.actionKey;
            if ("vpn_ab".equals(p.actionKey)) btnBannerAction.setText("Run A/B");
            else if ("site".equals(p.actionKey)) btnBannerAction.setText("Site");
            else if ("bufferbloat".equals(p.actionKey)) btnBannerAction.setText("Bloat");
            else if ("dom_intl".equals(p.actionKey)) btnBannerAction.setText("IR/Intl");
            else btnBannerAction.setText("Check");
        }

        if (evidenceCard != null && tvEvPrimary != null && tvEvBullets != null && tvEvHint != null) {
            evidenceCard.setBackground(makeRoundedBg(0xFF131B2E, sc, dp(14)));
            tvEvPrimary.setText("Primary: " + p.label + " (" + p.confidence + ")");
            tvEvPrimary.setTextColor(sc);
            if (vr.secondary != null) {
                tvEvSecondary.setText("Secondary: " + vr.secondary.label + " (" + vr.secondary.confidence + ")");
                tvEvSecondary.setVisibility(View.VISIBLE);
            } else {
                tvEvSecondary.setVisibility(View.GONE);
            }
            StringBuilder eb = new StringBuilder();
            for (String line : vr.allEvidence) {
                if (eb.length() > 0) eb.append('\n');
                eb.append("• ").append(line);
            }
            tvEvBullets.setText(eb.toString());

            if (btnEvEn != null && btnEvFa != null) {
                btnEvEn.setBackground(makeRoundedBg(!verdictFa ? 0xFF0284C7 : 0xFF1E293B, 0xFF334155, dp(12)));
                btnEvEn.setTextColor(!verdictFa ? 0xFFFFFFFF : 0xFF94A3B8);
                btnEvFa.setBackground(makeRoundedBg(verdictFa ? 0xFF0284C7 : 0xFF1E293B, 0xFF334155, dp(12)));
                btnEvFa.setTextColor(verdictFa ? 0xFFFFFFFF : 0xFF94A3B8);
            }
            if (verdictFa) {
                tvEvHint.setText("پیشنهاد: " + p.hintFa);
                tvEvHint.setTextDirection(View.TEXT_DIRECTION_RTL);
                tvEvHint.setGravity(Gravity.RIGHT);
            } else {
                tvEvHint.setText("Hint: " + p.hintEn);
                tvEvHint.setTextDirection(View.TEXT_DIRECTION_LTR);
                tvEvHint.setGravity(Gravity.LEFT);
            }
        }
    }

    private void jumpToDiagnosticsEvidence() {
        switchMainTab(true);
        if (mainScrollView != null && diagEvidenceAnchor != null) {
            mainScrollView.post(() -> scrollToView(diagEvidenceAnchor));
        }
    }

    private void scrollToView(View target) {
        if (mainScrollView == null || target == null || mainScrollView.getChildCount() == 0) return;
        try {
            android.graphics.Rect r = new android.graphics.Rect();
            target.getDrawingRect(r);
            ((ViewGroup) mainScrollView.getChildAt(0)).offsetDescendantRectToMyCoords(target, r);
            mainScrollView.smoothScrollTo(0, Math.max(0, r.top - dp(40)));
        } catch (Throwable ignored) {}
    }

    private void rebuildBaselinesUi() {
        List<BaselineStore.BucketSummary> list = BaselineStore.getAllSummaries(this);
        if (tvMonitorBaselineText != null) {
            if (list.isEmpty()) {
                tvMonitorBaselineText.setText("Local baselines collecting (0 extra background bytes).");
            } else {
                String curKey = BaselineStore.buildBucketKey(this, NetworkProber.detectTransport(this));
                String nightKey = BaselineStore.getNightBucketKey(curKey);
                BaselineStore.BucketSummary cur = null;
                BaselineStore.BucketSummary night = null;
                for (BaselineStore.BucketSummary bs : list) {
                    if (curKey.equals(bs.key)) cur = bs;
                    if (nightKey.equals(bs.key)) night = bs;
                }
                if (cur != null) {
                    double curDl = cur.medianSingleMbps > 0 ? cur.medianSingleMbps : cur.medianIntlSingleMbps;
                    String nightPart = "";
                    if (night != null && !curKey.equals(nightKey)) {
                        double nightDl = night.medianSingleMbps > 0 ? night.medianSingleMbps : night.medianIntlSingleMbps;
                        if (nightDl > 0) {
                            nightPart = String.format(Locale.US, " · Night(00–06) %.1fM", nightDl);
                        }
                    }
                    tvMonitorBaselineText.setText(String.format(Locale.US,
                            "Current (%s): %dn · RD %.0fms (IQR %.0f) · DL %s%s",
                            cur.key.replace("|", "+"), cur.sampleCount,
                            cur.medianRealMs > 0 ? cur.medianRealMs : 0, cur.iqrRealMs,
                            curDl > 0 ? String.format(Locale.US, "%.1fM", curDl) : "--",
                            nightPart));
                } else {
                    tvMonitorBaselineText.setText(list.size() + " saved local baseline bucket(s). Open Diagnostics → Local Baselines to inspect.");
                }
            }
        }
        if (baselinesContainer == null) return;
        baselinesContainer.removeAllViews();
        if (list.isEmpty()) {
            baselinesContainer.addView(makeText("No local baselines recorded yet.", 11.5f, 0xFF64748B, false));
            return;
        }
        for (BaselineStore.BucketSummary bs : list) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(6), dp(8), dp(6));
            row.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(8)));

            double shownDl = bs.medianSingleMbps > 0 ? bs.medianSingleMbps : bs.medianIntlSingleMbps;
            String offPeakTag = "Night".equals(BaselineStore.extractTimeBucket(bs.key)) ? " [off-peak]" : "";
            String multiPart = bs.medianMultiMbps > 0 ? String.format(Locale.US, " / 4s %.1fM", bs.medianMultiMbps) : "";
            String text = String.format(Locale.US, "%s%s (%dn)\nRD %.0fms (IQR %.0f) · TCP %.0fms · DL %s%s",
                    bs.key.replace("|", "+"), offPeakTag, bs.sampleCount,
                    Math.max(0, bs.medianRealMs), bs.iqrRealMs, Math.max(0, bs.medianTcpMs),
                    shownDl > 0 ? String.format(Locale.US, "%.1fM", shownDl) : "--",
                    multiPart);
            TextView tv = makeText(text, 10.5f, 0xFFCBD5E1, false);
            tv.setTypeface(Typeface.MONOSPACE);
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button btnDel = makePillButton("×", 0xFF1E293B, 0xFFF87171);
            btnDel.setPadding(dp(9), dp(3), dp(9), dp(3));
            btnDel.setOnClickListener(v -> {
                BaselineStore.deleteBucket(this, bs.key);
                rebuildBaselinesUi();
            });
            row.addView(btnDel);
            baselinesContainer.addView(row, lpMatchWrap(0, 0, 0, dp(5)));
        }
    }

    private void confirmClearAllLocalData() {
        new AlertDialog.Builder(this)
                .setTitle("Clear All Local Data?")
                .setMessage("Deletes all local baselines, saved site URLs, VPN A/B snapshots, and Flow Score.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (d, w) -> {
                    BaselineStore.clearAll(this);
                    Prefs.clearSavedSiteUrls(this);
                    VpnCompareSession.clear(this);
                    FlowScorer.clear(this);
                    lastVpnDiff = null;
                    lastSiteResult = null;
                    lastShapingResult = null;
                    lastMtuResult = null;
                    lastBufferbloatResult = null;
                    lastDomIntlResult = null;
                    lastSpeedResult = null;
                    lastFlowContextKey = "";
                    synchronized (diagLastResults) { diagLastResults.clear(); }
                    for (String k : new String[]{"shaping", "site", "dom_intl", "bufferbloat", "mtu", "attribution", "dns", "dpi", "vpn", "speed"}) {
                        TextView b = diagBadges.get(k);
                        if (b != null) {
                            b.setText("IDLE");
                            b.setTextColor(0xFF94A3B8);
                            b.setBackground(makeRoundedBg(0xFF1E293B, 0xFF334155, dp(8)));
                        }
                        TextView hl = diagHeadlines.get(k);
                        if (hl != null) {
                            hl.setText("site".equals(k) ? "Paste a URL and tap Test." : "Not run yet.");
                            hl.setTextColor(0xFFCBD5E1);
                        }
                        TextView det = diagDetails.get(k);
                        if (det != null) { det.setText(""); det.setVisibility(View.GONE); }
                    }
                    if (shapingChartView != null) shapingChartView.setResult(null);
                    rebuildSiteChips();
                    rebuildBaselinesUi();
                    loadPersistedVpnAbState();
                    refreshFlowAndVerdictUi();
                    Toast.makeText(this, "All local diagnostic data cleared", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void exportDiagnosticsReport(boolean asMarkdown) {
        List<DiagnosticEngine.ModuleResult> list = new ArrayList<>();
        synchronized (diagLastResults) {
            for (DiagnosticEngine.ModuleResult m : diagLastResults.values()) {
                if ("site".equals(m.key) && lastSiteResult != null) {
                    list.add(lastSiteResult.toModuleResult(diagHideUrls, diagRedactIp));
                } else if ("bufferbloat".equals(m.key) && lastBufferbloatResult != null) {
                    list.add(lastBufferbloatResult.toModuleResult(diagHideUrls, diagRedactIp));
                } else {
                    String hl = m.headline;
                    String det = m.details;
                    if ("dom_intl".equals(m.key) && lastDomIntlResult != null) {
                        hl = DiagnosticEngine.maskDomesticHostIfNeeded(hl, lastDomIntlResult.domesticSource, diagHideUrls);
                        det = DiagnosticEngine.maskDomesticHostIfNeeded(det, lastDomIntlResult.domesticSource, diagHideUrls);
                    }
                    if (diagRedactIp) {
                        hl = DiagnosticEngine.redactTextIps(hl);
                        det = DiagnosticEngine.redactTextIps(det);
                    }
                    list.add(new DiagnosticEngine.ModuleResult(m.key, m.title, m.status, hl, det, m.elapsedMs));
                }
            }
        }
        if (list.isEmpty()) {
            Toast.makeText(this, "Run at least one diagnostic test first.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (diagExec.isShutdown()) return;
        final String transport = NetworkProber.detectTransport(getApplicationContext());
        VerdictEngine.VerdictReport vr = computeCurrentVerdict(diagHideUrls);
        StringBuilder vb = new StringBuilder();
        vb.append(vr.primary.label).append(" (").append(vr.primary.confidence).append(") — ").append(vr.primary.summary);
        if (vr.secondary != null) {
            vb.append("\nSecondary: ").append(vr.secondary.label).append(" (").append(vr.secondary.confidence).append(")");
        }
        if (vr.allEvidence != null) {
            int limit = Math.min(vr.allEvidence.size(), 6);
            for (int i = 0; i < limit; i++) {
                vb.append("\n• ").append(vr.allEvidence.get(i));
            }
        }
        String verdictHeader = vb.toString();
        if (diagHideUrls && lastDomIntlResult != null) {
            verdictHeader = DiagnosticEngine.maskDomesticHostIfNeeded(verdictHeader, lastDomIntlResult.domesticSource, true);
        }
        if (diagHideUrls && lastBufferbloatResult != null) {
            verdictHeader = DiagnosticEngine.maskDomesticHostIfNeeded(verdictHeader, lastBufferbloatResult.domSource, true);
        }
        if (diagRedactIp) verdictHeader = DiagnosticEngine.redactTextIps(verdictHeader);
        final DiagnosticEngine.FullReport report = new DiagnosticEngine.FullReport(
                System.currentTimeMillis(), transport, diagRedactIp, diagHideUrls, verdictHeader, list);
        diagExec.execute(() -> {
            try {
                String saved = asMarkdown
                        ? DiagnosticEngine.exportMarkdownToDownloads(getApplicationContext(), report)
                        : DiagnosticEngine.exportHtmlToDownloads(getApplicationContext(), report);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, "Saved report: " + saved, Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, "Export failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private void renderQuicBadge(Boolean open, boolean checking) {
        if (isFinishing() || isDestroyed() || quicBlockedRow == null || tvQuicTag == null) return;
        quicBlockedRow.setVisibility(View.VISIBLE);
        if (checking) {
            tvQuicTag.setText("QUIC …");
            tvQuicTag.setTextColor(0xFF38BDF8);
            tvQuicTag.setBackground(makeRoundedBg(0xFF1E293B, 0xFF38BDF8, dp(8)));
            if (btnQuicRefresh != null) btnQuicRefresh.setEnabled(false);
            return;
        }
        if (btnQuicRefresh != null) btnQuicRefresh.setEnabled(true);
        if (open == null) {
            quicBlockedRow.setVisibility(View.GONE);
            return;
        }
        if (open) {
            tvQuicTag.setText("QUIC open");
            tvQuicTag.setTextColor(0xFF4ADE80);
            tvQuicTag.setBackground(makeRoundedBg(0xFF14532D, 0xFF4ADE80, dp(8)));
        } else {
            tvQuicTag.setText("QUIC blocked");
            tvQuicTag.setTextColor(0xFFFACC15);
            tvQuicTag.setBackground(makeRoundedBg(0xFF713F12, 0xFFFACC15, dp(8)));
        }
    }

    private void maybeCheckQuicStatus(String transport, boolean isOnline) {
        if (quicBlockedRow == null) return;
        if (!isOnline) {
            wasOnlineForQuic = false;
            quicBlockedRow.setVisibility(View.GONE);
            return;
        }
        String tr = transport == null ? "" : transport;
        long now = System.currentTimeMillis();
        boolean justRecovered = !wasOnlineForQuic;
        wasOnlineForQuic = true;

        boolean needCheck = (lastQuicOpen == null)
                || !tr.equals(lastQuicTransport)
                || (justRecovered && (now - lastQuicCheckMs) >= QUIC_MIN_RECHECK_MS)
                || (now - lastQuicCheckMs) >= QUIC_RECHECK_INTERVAL_MS;

        if (lastQuicOpen != null && !quicCheckInFlight.get()) {
            renderQuicBadge(lastQuicOpen, false);
        }
        if (needCheck) {
            triggerQuicCheck(tr, false);
        }
    }

    private void triggerQuicCheck(String transport, boolean manual) {
        if (diagExec.isShutdown() || !quicCheckInFlight.compareAndSet(false, true)) {
            return;
        }
        final String tr = transport == null ? "" : transport;
        if (manual) {
            runOnUiThread(() -> renderQuicBadge(lastQuicOpen, true));
        }
        diagExec.execute(() -> {
            try {
                boolean open = DiagnosticEngine.isQuicOpen();
                lastQuicOpen = open;
                lastQuicCheckMs = System.currentTimeMillis();
                lastQuicTransport = tr;
                runOnUiThread(() -> renderQuicBadge(open, false));
            } finally {
                quicCheckInFlight.set(false);
            }
        });
    }
}
