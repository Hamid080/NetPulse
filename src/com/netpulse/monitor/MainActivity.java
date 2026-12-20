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

public final class MainActivity extends Activity implements LiveState.Listener {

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
    private SparklineView sparklineView;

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
        buildUi();
        requestNotificationPermissionIfNeeded();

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
        updateRecorderUi();
        rebuildSavedLogs();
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
        recHandler.removeCallbacks(recTicker);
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

        monitorTabContainer = new LinearLayout(this);
        monitorTabContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(monitorTabContainer, lpMatchWrap(0, 0, 0, 0));

        // 1b. MODE SWITCH BAR (Normal / Advanced)
        LinearLayout modeBar = new LinearLayout(this);
        modeBar.setOrientation(LinearLayout.HORIZONTAL);
        modeBar.setPadding(dp(3), dp(3), dp(3), dp(3));
        modeBar.setBackground(makeRoundedBg(0xFF131B2E, 0xFF1E293B, dp(12)));
        monitorTabContainer.addView(modeBar, lpMatchWrap(0, 0, 0, dp(12)));

        btnAppNormal = makeChoiceButton("Normal");
        btnAppNormal.setOnClickListener(v -> setAppMode(Prefs.APP_MODE_NORMAL));
        btnAppPro = makeChoiceButton("Advanced");
        btnAppPro.setOnClickListener(v -> setAppMode(Prefs.APP_MODE_PRO));

        modeBar.addView(btnAppNormal, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        modeBar.addView(new View(this), new LinearLayout.LayoutParams(dp(4), 1));
        modeBar.addView(btnAppPro, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 2. HERO QUALITY CARD
        LinearLayout hero = makeCard();
        monitorTabContainer.addView(hero, lpMatchWrap(0, 0, 0, dp(12)));

        LinearLayout heroTop = new LinearLayout(this);
        heroTop.setOrientation(LinearLayout.HORIZONTAL);
        heroTop.setGravity(Gravity.CENTER_VERTICAL);
        hero.addView(heroTop, lpMatchWrap(0, 0, 0, dp(10)));

        tvScore = makeText("--", 44, 0xFF38BDF8, true);
        heroTop.addView(tvScore, lpWrapWrap(0, 0, dp(12), 0));

        LinearLayout gradeCol = new LinearLayout(this);
        gradeCol.setOrientation(LinearLayout.VERTICAL);
        heroTop.addView(gradeCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvGrade = makeText("MEASURING", 16, 0xFFF8FAFC, true);
        gradeCol.addView(tvGrade);

        tvNetStatus = makeText("Probing real internet…", 12, 0xFF94A3B8, true);
        gradeCol.addView(tvNetStatus);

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

        gradeCol.addView(quicBlockedRow, lpWrapWrap(0, dp(4), 0, 0));

        tvLiveSpeed = makeText("↓ 0\n↑ 0", 13, 0xFFCBD5E1, true);
        tvLiveSpeed.setGravity(Gravity.END);
        heroTop.addView(tvLiveSpeed);

        // 2x2 Metric Grid
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        hero.addView(row1, lpMatchWrap(0, 0, 0, dp(8)));

        tvTcpVal = makeText("-- ms", 20, 0xFF38BDF8, true);
        tvTcpSub = makeText("avg --", 11, 0xFF64748B, false);
        row1.addView(makeMetricBox("TCPing", tvTcpVal, tvTcpSub),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row1.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));

        tvRealVal = makeText("-- ms", 20, 0xFFF59E0B, true);
        tvRealSub = makeText("TLS + HTTP TTFB", 11, 0xFF64748B, false);
        row1.addView(makeMetricBox("Real Delay", tvRealVal, tvRealSub),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        hero.addView(row2, lpMatchWrap(0, 0, 0, dp(8)));

        tvJitterVal = makeText("-- ms", 20, 0xFFA78BFA, true);
        row2.addView(makeMetricBox("Jitter", tvJitterVal, makeText("stability", 11, 0xFF64748B, false)),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row2.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));

        tvLossVal = makeText("-- %", 20, 0xFF4ADE80, true);
        row2.addView(makeMetricBox("Probe Loss", tvLossVal, makeText("last 20 probes", 11, 0xFF64748B, false)),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvTargetInfo = makeText("Target: " + Prefs.getTarget(this), 11, 0xFF94A3B8, false);
        hero.addView(tvTargetInfo);

        // 3. LIVE GRAPH CARD
        LinearLayout graphCard = makeCard();
        monitorTabContainer.addView(graphCard, lpMatchWrap(0, 0, 0, dp(12)));

        LinearLayout legendRow = new LinearLayout(this);
        legendRow.setOrientation(LinearLayout.HORIZONTAL);
        legendRow.setGravity(Gravity.CENTER_VERTICAL);
        graphCard.addView(legendRow, lpMatchWrap(0, 0, 0, dp(6)));

        legendRow.addView(makeText("Live Latency", 13, 0xFFE2E8F0, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        legendRow.addView(makeText("■ TCPing   ", 11, 0xFF38BDF8, true));
        legendRow.addView(makeText("■ Real Delay   ", 11, 0xFFF59E0B, true));
        legendRow.addView(makeText("● Loss", 11, 0xFFEF4444, true));

        sparklineView = new SparklineView(this);
        graphCard.addView(sparklineView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(120)));

        // 4. SPEED BURST & IP TOOLS CARD (collapsible in Normal Mode)
        LinearLayout toolsCard = makeCard();
        monitorTabContainer.addView(toolsCard, lpMatchWrap(0, 0, 0, dp(12)));

        tvToolsHeader = makeText("Speed Burst & Exit IP", 13, 0xFFE2E8F0, true);
        tvToolsHeader.setPadding(0, dp(2), 0, dp(2));
        tvToolsHeader.setOnClickListener(v -> {
            if (!Prefs.isProMode(this)) {
                toolsExpandedInNormal = !toolsExpandedInNormal;
                refreshConfigButtons();
            }
        });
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

        // 5a. NORMAL MODE SIMPLE SETTINGS CARD
        normalSettingsCard = makeCard();
        monitorTabContainer.addView(normalSettingsCard, lpMatchWrap(0, 0, 0, dp(12)));

        normalSettingsCard.addView(makeText("Quick Settings", 14, 0xFF38BDF8, true),
                lpMatchWrap(0, 0, 0, dp(10)));

        normalSettingsCard.addView(makeText("Show Speed in Notification (Total ↕)", 12, 0xFF94A3B8, true),
                lpMatchWrap(0, 0, 0, dp(6)));

        LinearLayout normSpdRow = new LinearLayout(this);
        normSpdRow.setOrientation(LinearLayout.HORIZONTAL);
        normalSettingsCard.addView(normSpdRow, lpMatchWrap(0, 0, 0, dp(12)));

        btnNormalSpeedOn = makeChoiceButton("On");
        btnNormalSpeedOn.setOnClickListener(v -> setNormalShowSpeed(true));
        btnNormalSpeedOff = makeChoiceButton("Off");
        btnNormalSpeedOff.setOnClickListener(v -> setNormalShowSpeed(false));

        normSpdRow.addView(btnNormalSpeedOn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        normSpdRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
        normSpdRow.addView(btnNormalSpeedOff, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        normalSettingsCard.addView(makeText("Screen-Off Probing", 13, 0xFFE2E8F0, true),
                lpMatchWrap(0, 0, 0, dp(8)));

        LinearLayout normScreenRow = new LinearLayout(this);
        normScreenRow.setOrientation(LinearLayout.HORIZONTAL);
        normalSettingsCard.addView(normScreenRow, lpMatchWrap(0, 0, 0, dp(12)));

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

        Button btnResetNormal = makePillButton("↺ Reset to Defaults", 0xFF1E293B, 0xFFF87171);
        btnResetNormal.setOnClickListener(v -> confirmResetDefaults());
        normalSettingsCard.addView(btnResetNormal, lpMatchWrap(0, 0, 0, 0));

        // 5b. SESSION RECORDER & SAVED LOGS CARD (Advanced Mode — above Target IP/Domain)
        sessionCard = makeCard();
        monitorTabContainer.addView(sessionCard, lpMatchWrap(0, 0, 0, dp(12)));

        LinearLayout recHead = new LinearLayout(this);
        recHead.setOrientation(LinearLayout.HORIZONTAL);
        recHead.setGravity(Gravity.CENTER_VERTICAL);
        sessionCard.addView(recHead, lpMatchWrap(0, 0, 0, dp(8)));

        recHead.addView(makeText("Session Recorder & Logs", 13, 0xFFE2E8F0, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tvRecStatus = makeText("Idle", 11.5f, 0xFF94A3B8, true);
        recHead.addView(tvRecStatus);

        btnRecordToggle = makePillButton("● Start Recording", 0xFF0284C7, 0xFFFFFFFF);
        btnRecordToggle.setOnClickListener(v -> toggleSessionRecording());
        sessionCard.addView(btnRecordToggle, lpMatchWrap(0, 0, 0, dp(10)));

        savedLogsContainer = new LinearLayout(this);
        savedLogsContainer.setOrientation(LinearLayout.VERTICAL);
        sessionCard.addView(savedLogsContainer, lpMatchWrap(0, 0, 0, 0));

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

        Button btnResetPro = makePillButton("↺ Reset to Defaults", 0xFF1E293B, 0xFFF87171);
        btnResetPro.setOnClickListener(v -> confirmResetDefaults());
        behavCard.addView(btnResetPro, lpMatchWrap(0, 0, 0, 0));

        refreshConfigButtons();
        updateRecorderUi();
        rebuildSavedLogs();

        // 6. BACKGROUND & AUTOSTART CARD (at the end)
        LinearLayout bgCard = makeCard();
        monitorTabContainer.addView(bgCard, lpMatchWrap(0, 0, 0, dp(12)));

        bgCard.addView(makeText("Background & Autostart (MIUI / Android)", 13, 0xFFE2E8F0, true),
                lpMatchWrap(0, 0, 0, dp(8)));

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
        TextView msg = makeText("Restore target, probe interval, averaging, speed, status bar icon, auto-refresh, and screen-off settings to their defaults?", 13, 0xFFCBD5E1, false);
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

        if (isPro) {
            toolsBody.setVisibility(View.VISIBLE);
            tvToolsHeader.setText("Speed Burst & Exit IP");
        } else {
            toolsBody.setVisibility(toolsExpandedInNormal ? View.VISIBLE : View.GONE);
            tvToolsHeader.setText(toolsExpandedInNormal ? "Speed Burst & Exit IP ▾" : "Speed Burst & Exit IP ▸");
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
                        + "\n↑ " + ProbeResult.formatSpeed(latest.txBytesPerSec));
            }

            if (paused) {
                sparklineView.setSamples(history);
                tvLiveSpeed.setText("↓ 0\n↑ 0");
                tvTransport.setText(NetworkProber.detectTransport(this) + " • PAUSED");
                tvScore.setText("⏸");
                tvScore.setTextColor(0xFF94A3B8);
                if (quicBlockedRow != null) quicBlockedRow.setVisibility(View.GONE);
                tvGrade.setText("PAUSED");
                tvGrade.setTextColor(0xFF94A3B8);
                tvNetStatus.setVisibility(View.VISIBLE);
                tvNetStatus.setText("Tap RESUME to restart");
                tvNetStatus.setTextColor(0xFF64748B);
                tvTcpVal.setText("-- ms");
                tvTcpVal.setTextColor(0xFF64748B);
                tvTcpSub.setText("paused");
                tvRealVal.setText("-- ms");
                tvRealVal.setTextColor(0xFF64748B);
                tvRealSub.setText("paused");
                tvJitterVal.setText("-- ms");
                tvLossVal.setText("-- %");
                tvLossVal.setTextColor(0xFF64748B);
                tvTargetInfo.setText("Target: " + Prefs.getTarget(this));
                return;
            }

            if (LiveState.isNoNetwork()) {
                sparklineView.setSamples(history);
                tvLiveSpeed.setText("↓ 0\n↑ 0");
                tvTransport.setText("No Network • STANDBY");
                tvScore.setText("OFF");
                tvScore.setTextColor(0xFF64748B);
                if (quicBlockedRow != null) quicBlockedRow.setVisibility(View.GONE);
                tvGrade.setText("NO INTERNET");
                tvGrade.setTextColor(0xFF94A3B8);
                tvNetStatus.setVisibility(View.VISIBLE);
                tvNetStatus.setText("Waiting for Wi-Fi or mobile data…");
                tvNetStatus.setTextColor(0xFF64748B);
                tvTcpVal.setText("-- ms");
                tvTcpVal.setTextColor(0xFF64748B);
                tvTcpSub.setText("standby (0 battery)");
                tvRealVal.setText("-- ms");
                tvRealVal.setTextColor(0xFF64748B);
                tvRealSub.setText("standby (0 battery)");
                tvJitterVal.setText("-- ms");
                tvLossVal.setText("-- %");
                tvLossVal.setTextColor(0xFF64748B);
                tvTargetInfo.setText("Target: " + Prefs.getTarget(this));
                return;
            }

            int phase = LiveState.getWarmupPhase();
            int calcSec = LiveState.getCalcSecondsLeft();

            if (phase == LiveState.PHASE_CALCULATING) {
                sparklineView.setSamples(history);
                tvTransport.setText(NetworkProber.detectTransport(this) + " • CALCULATING");
                tvScore.setText(Math.max(1, calcSec) + "s");
                tvScore.setTextColor(0xFF38BDF8);
                tvGrade.setText("CALCULATING " + Math.max(1, calcSec));
                tvGrade.setTextColor(0xFF38BDF8);
                tvNetStatus.setVisibility(View.VISIBLE);
                tvNetStatus.setText("Collecting 6 probes (2/sec)…");
                tvNetStatus.setTextColor(0xFF94A3B8);
                tvTcpVal.setText("-- ms");
                tvTcpVal.setTextColor(0xFF64748B);
                tvTcpSub.setText("calculating…");
                tvRealVal.setText("-- ms");
                tvRealVal.setTextColor(0xFF64748B);
                tvRealSub.setText("calculating…");
                tvJitterVal.setText("-- ms");
                tvLossVal.setText("-- %");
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
            tvScore.setText(String.valueOf(latest.qualityScore));
            tvScore.setTextColor(color);
            tvGrade.setText(latest.qualityGrade);
            tvGrade.setTextColor(color);

            // Keep only the upper grade label (EXCELLENT/GOOD/FAIR/POOR/OFFLINE); hide lower subtitle
            // unless actively Normalising or DNS poisoned.
            if (phase == LiveState.PHASE_NORMALISING) {
                tvNetStatus.setVisibility(View.VISIBLE);
                tvNetStatus.setText("Normalising…");
                tvNetStatus.setTextColor(0xFF94A3B8);
            } else if (latest.dnsPoisoned) {
                tvNetStatus.setVisibility(View.VISIBLE);
                tvNetStatus.setText("DNS Poisoned (" + latest.resolvedIp + ")");
                tvNetStatus.setTextColor(0xFFEF4444);
            } else {
                tvNetStatus.setVisibility(View.GONE);
            }

            tvTcpVal.setText(latest.tcpSuccess ? (latest.tcpMs + " ms") : "FAIL");
            tvTcpVal.setTextColor(latest.tcpSuccess ? 0xFF38BDF8 : 0xFFEF4444);
            tvTcpSub.setText(latest.avgTcpMs > 0
                    ? ("avg " + latest.avgTcpMs + " / " + latest.minTcpMs + "–" + latest.maxTcpMs + "ms")
                    : "no response");

            if (!latest.realAttempted) {
                tvRealVal.setText("OFF");
                tvRealVal.setTextColor(0xFF64748B);
                tvRealSub.setText("TCPing-only mode");
            } else {
                tvRealVal.setText(latest.realSuccess ? (latest.realDelayMs + " ms") : "BLOCKED");
                tvRealVal.setTextColor(latest.realSuccess ? 0xFFF59E0B : 0xFFEF4444);
                String sub = latest.avgRealMs > 0 ? ("avg " + latest.avgRealMs + "ms") : "TLS/HTTP failed";
                if (latest.httpStatus > 0) sub += " • HTTP " + latest.httpStatus;
                tvRealSub.setText(sub);
            }

            tvJitterVal.setText(latest.jitterMs + " ms");
            tvLossVal.setText(latest.lossPercent + " %");
            tvLossVal.setTextColor(latest.lossPercent == 0 ? 0xFF4ADE80 : (latest.lossPercent < 20 ? 0xFFFACC15 : 0xFFEF4444));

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
        ctrlCard.addView(hdrRow, lpMatchWrap(0, 0, 0, dp(4)));

        hdrRow.addView(makeText("Network Diagnostics Suite", 15.5f, 0xFFF8FAFC, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnHelpAll = makePillButton("? Guide", 0xFF1E293B, 0xFF38BDF8);
        btnHelpAll.setPadding(dp(10), dp(5), dp(10), dp(5));
        btnHelpAll.setOnClickListener(v -> DiagnosticHelpDialog.show(this, null));
        hdrRow.addView(btnHelpAll);

        ctrlCard.addView(makeText("On-demand Iran & censorship checkup. Tap ? on any card for full EN / فارسی guide.", 11.5f, 0xFF94A3B8, false),
                lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout actionRow1 = new LinearLayout(this);
        actionRow1.setOrientation(LinearLayout.HORIZONTAL);
        ctrlCard.addView(actionRow1, lpMatchWrap(0, 0, 0, dp(6)));

        btnDiagRunAll = makePillButton("▶ Run Full Checkup", 0xFF0284C7, 0xFFFFFFFF);
        btnDiagRunAll.setOnClickListener(v -> runAllDiagnostics());
        actionRow1.addView(btnDiagRunAll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f));
        actionRow1.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));

        btnDiagStop = makePillButton("■ Stop", 0xFF7F1D1D, 0xFFFCA5A5);
        btnDiagStop.setEnabled(false);
        btnDiagStop.setAlpha(0.45f);
        btnDiagStop.setOnClickListener(v -> {
            diagCancel.set(true);
            if (tvDiagSuiteStatus != null) tvDiagSuiteStatus.setText("Stopping current test…");
        });
        actionRow1.addView(btnDiagStop, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout actionRow2 = new LinearLayout(this);
        actionRow2.setOrientation(LinearLayout.HORIZONTAL);
        ctrlCard.addView(actionRow2, lpMatchWrap(0, 0, 0, dp(8)));

        btnDiagRedact = makePillButton("Redact IP: ON", 0xFF1E293B, 0xFF4ADE80);
        btnDiagRedact.setOnClickListener(v -> {
            diagRedactIp = !diagRedactIp;
            btnDiagRedact.setText(diagRedactIp ? "Redact IP: ON" : "Redact IP: OFF");
            btnDiagRedact.setTextColor(diagRedactIp ? 0xFF4ADE80 : 0xFFFACC15);
        });
        actionRow2.addView(btnDiagRedact, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        actionRow2.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));

        btnDiagExportHtml = makePillButton("Export HTML", 0xFF1E293B, 0xFF38BDF8);
        btnDiagExportHtml.setOnClickListener(v -> exportDiagnosticsHtml());
        actionRow2.addView(btnDiagExportHtml, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvDiagSuiteStatus = makeText("Ready — zero background battery impact until you run a test.", 11.5f, 0xFF94A3B8, false);
        ctrlCard.addView(tvDiagSuiteStatus);

        // 5 Diagnostic Module Cards
        addDiagModuleCard(parent, "attribution", "1. 3-Way Fault Attribution",
                "Separates Wi-Fi/Router vs Domestic IR vs International issues.");
        addDiagModuleCard(parent, "dns", "2. DNS & Encrypted DNS Lab",
                "Checks DNS poisoning, SafeSearch hijack & open DoH / DoT servers.");
        addDiagModuleCard(parent, "dpi", "3. DPI & Mid-Stream Stall (512 KB)",
                "Detects TLS/SNI resets and downloads freezing mid-way (GitHub/Fastly).");
        addDiagModuleCard(parent, "vpn", "4. VPN & UDP/QUIC Readiness",
                "Checks UDP/QUIC 443, DoQ 853, sequential TCP ports & Exit IP.");
        addDiagModuleCard(parent, "speed", "5. Smart Speedtest (1 vs 4 Stream)",
                "Compares 1-stream vs 4-stream download to detect per-connection throttling.");
    }

    private void addDiagModuleCard(LinearLayout parent, String key, String title, String subtitle) {
        LinearLayout card = makeCard();
        parent.addView(card, lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(top, lpMatchWrap(0, 0, 0, dp(4)));

        top.addView(makeText(title, 14, 0xFFF8FAFC, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = makeText("IDLE", 10, 0xFF94A3B8, true);
        badge.setPadding(dp(7), dp(2), dp(7), dp(2));
        badge.setBackground(makeRoundedBg(0xFF1E293B, 0xFF334155, dp(8)));
        top.addView(badge, lpWrapWrap(0, 0, dp(5), 0));
        diagBadges.put(key, badge);

        Button btnHelp = makePillButton("?", 0xFF1E293B, 0xFF38BDF8);
        btnHelp.setPadding(dp(9), dp(4), dp(9), dp(4));
        btnHelp.setOnClickListener(v -> DiagnosticHelpDialog.show(this, key));
        top.addView(btnHelp, lpWrapWrap(0, 0, dp(5), 0));

        Button btnRun = makePillButton("Run", 0xFF0F172A, 0xFF38BDF8);
        btnRun.setPadding(dp(10), dp(4), dp(10), dp(4));
        btnRun.setOnClickListener(v -> runSingleDiagnostic(key));
        top.addView(btnRun);

        card.addView(makeText(subtitle, 11.5f, 0xFF94A3B8, false), lpMatchWrap(0, 0, 0, dp(6)));

        TextView tvHl = makeText("Not run yet.", 12.2f, 0xFFCBD5E1, true);
        card.addView(tvHl, lpMatchWrap(0, 0, 0, dp(6)));
        diagHeadlines.put(key, tvHl);

        TextView tvDet = makeText("", 11, 0xFFE2E8F0, false);
        tvDet.setTypeface(Typeface.MONOSPACE);
        tvDet.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvDet.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(8)));
        tvDet.setVisibility(View.GONE);
        card.addView(tvDet, lpMatchWrap(0, 0, 0, 0));
        diagDetails.put(key, tvDet);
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
        });
    }

    private DiagnosticEngine.ModuleResult executeDiagKey(String key) {
        switch (key) {
            case "attribution":
                return DiagnosticEngine.runFaultAttribution(getApplicationContext(), diagRedactIp, diagCancel);
            case "dns":
                return DiagnosticEngine.runDnsLab(diagRedactIp, diagCancel);
            case "dpi":
                return DiagnosticEngine.runDpiAndStallCheck(diagCancel);
            case "vpn":
                return DiagnosticEngine.runVpnReadiness(diagRedactIp, diagCancel);
            case "speed":
            default:
                return DiagnosticEngine.runSmartSpeedTest(diagCancel);
        }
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
        final String[] keys = new String[]{"attribution", "dns", "dpi", "vpn", "speed"};
        setDiagBusy(true, "Running full 5-module checkup…");
        diagExec.execute(() -> {
            try {
                for (int i = 0; i < keys.length; i++) {
                    if (diagCancel.get()) break;
                    String k = keys[i];
                    setDiagBusy(true, "Running step " + (i + 1) + "/5 (" + k + ")…");
                    setModuleRunning(k);
                    DiagnosticEngine.ModuleResult r = executeDiagKey(k);
                    applyModuleResult(r);
                }
            } finally {
                diagRunning.set(false);
                setDiagBusy(false, diagCancel.get()
                        ? "Full checkup stopped by user."
                        : "Full checkup complete — tap Export HTML to save report.");
            }
        });
    }

    private void exportDiagnosticsHtml() {
        List<DiagnosticEngine.ModuleResult> list;
        synchronized (diagLastResults) {
            list = new ArrayList<>(diagLastResults.values());
        }
        if (list.isEmpty()) {
            Toast.makeText(this, "Run at least one diagnostic test first.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (diagExec.isShutdown()) return;
        final String transport = NetworkProber.detectTransport(getApplicationContext());
        final DiagnosticEngine.FullReport report = new DiagnosticEngine.FullReport(
                System.currentTimeMillis(), transport, diagRedactIp, list);
        diagExec.execute(() -> {
            try {
                String saved = DiagnosticEngine.exportHtmlToDownloads(getApplicationContext(), report);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, "Saved HTML report: " + saved, Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, "HTML export failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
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
