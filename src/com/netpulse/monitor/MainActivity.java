package com.netpulse.monitor;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity implements LiveState.Listener {

    private static final int REQ_NOTIF_PERM = 101;

    private final ExecutorService diagExec = Executors.newSingleThreadExecutor();

    // Header & Hero views
    private TextView tvTransport;
    private Button btnToggleService;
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

    // Config views
    private EditText etTarget;
    private LinearLayout presetsContainer;
    private Button btnModeFull;
    private Button btnModeTcp;
    private final List<Button> intervalButtons = new ArrayList<>();
    private final int[] intervals = new int[]{2, 3, 5, 10, 15};
    private Button btnIconReal;
    private Button btnIconTcp;
    private Button btnIconScore;

    // Diagnostics views
    private Button btnCheckIp;
    private Button btnSpeedTest;
    private TextView tvDiagOutput;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        requestNotificationPermissionIfNeeded();

        // Auto-start monitoring on first launch so user gets live notification right away
        if (!LiveState.isRunning()) {
            NetMonitorService.startService(this);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        LiveState.addListener(this);
    }

    @Override
    protected void onStop() {
        LiveState.removeListener(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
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

        // 1. TOP BAR
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(topBar, lpMatchWrap(0, 0, 0, dp(12)));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        topBar.addView(titleCol, titleLp);

        TextView tvApp = makeText("NetPulse", 22, 0xFFF8FAFC, true);
        titleCol.addView(tvApp);

        tvTransport = makeText("Detecting network…", 12, 0xFF94A3B8, false);
        titleCol.addView(tvTransport);

        btnToggleService = makePillButton("EXIT", 0xFFEF4444, 0xFFFFFFFF);
        btnToggleService.setOnClickListener(v -> {
            if (LiveState.isRunning()) {
                NetMonitorService.sendAction(this, NetMonitorService.ACTION_STOP);
                finishAffinity();
            } else {
                requestNotificationPermissionIfNeeded();
                NetMonitorService.startService(this);
            }
        });
        topBar.addView(btnToggleService);

        // 2. HERO QUALITY CARD
        LinearLayout hero = makeCard();
        root.addView(hero, lpMatchWrap(0, 0, 0, dp(12)));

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

        tvLiveSpeed = makeText("↓ 0 B/s\n↑ 0 B/s", 13, 0xFFCBD5E1, true);
        tvLiveSpeed.setGravity(Gravity.END);
        heroTop.addView(tvLiveSpeed);

        // 2x2 Metric Grid
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        hero.addView(row1, lpMatchWrap(0, 0, 0, dp(8)));

        tvTcpVal = makeText("-- ms", 20, 0xFF38BDF8, true);
        tvTcpSub = makeText("avg --", 11, 0xFF64748B, false);
        row1.addView(makeMetricBox("TCPing (SYN-ACK)", tvTcpVal, tvTcpSub),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View sp1 = new View(this);
        row1.addView(sp1, new LinearLayout.LayoutParams(dp(8), 1));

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

        View sp2 = new View(this);
        row2.addView(sp2, new LinearLayout.LayoutParams(dp(8), 1));

        tvLossVal = makeText("-- %", 20, 0xFF4ADE80, true);
        row2.addView(makeMetricBox("Probe Loss", tvLossVal, makeText("last 20 probes", 11, 0xFF64748B, false)),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvTargetInfo = makeText("Target: " + Prefs.getTarget(this), 11, 0xFF94A3B8, false);
        hero.addView(tvTargetInfo);

        // 3. LIVE GRAPH CARD
        LinearLayout graphCard = makeCard();
        root.addView(graphCard, lpMatchWrap(0, 0, 0, dp(12)));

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

        // 4. TARGET & SETTINGS CARD
        LinearLayout cfgCard = makeCard();
        root.addView(cfgCard, lpMatchWrap(0, 0, 0, dp(12)));

        cfgCard.addView(makeText("Target IP or Domain (:port optional)", 13, 0xFFE2E8F0, true),
                lpMatchWrap(0, 0, 0, dp(8)));

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        cfgCard.addView(inputRow, lpMatchWrap(0, 0, 0, dp(8)));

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
        LinearLayout.LayoutParams applyLp = lpWrapWrap(dp(8), 0, 0, 0);
        inputRow.addView(btnApply, applyLp);

        // Presets horizontal strip
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        presetsContainer = new LinearLayout(this);
        presetsContainer.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(presetsContainer);
        cfgCard.addView(hsv, lpMatchWrap(0, 0, 0, dp(12)));
        rebuildPresetChips();

        // Probe Mode
        cfgCard.addView(makeText("Measurement Mode", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(6)));
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        cfgCard.addView(modeRow, lpMatchWrap(0, 0, 0, dp(10)));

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

        // Probe Interval
        cfgCard.addView(makeText("Probe Interval", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(6)));
        LinearLayout intRow = new LinearLayout(this);
        intRow.setOrientation(LinearLayout.HORIZONTAL);
        cfgCard.addView(intRow, lpMatchWrap(0, 0, 0, dp(10)));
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

        // Status Bar Icon Metric (Health % is primary default)
        cfgCard.addView(makeText("Status Bar Live Icon", 12, 0xFF94A3B8, true), lpMatchWrap(0, 0, 0, dp(6)));
        LinearLayout iconRow = new LinearLayout(this);
        iconRow.setOrientation(LinearLayout.HORIZONTAL);
        cfgCard.addView(iconRow, lpMatchWrap(0, 0, 0, 0));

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

        refreshConfigButtons();

        // 5. DIAGNOSTICS & SYSTEM CARD
        LinearLayout diagCard = makeCard();
        root.addView(diagCard, lpMatchWrap(0, 0, 0, dp(12)));

        diagCard.addView(makeText("On-Demand Tools & Background", 13, 0xFFE2E8F0, true),
                lpMatchWrap(0, 0, 0, dp(8)));

        LinearLayout diagBtns = new LinearLayout(this);
        diagBtns.setOrientation(LinearLayout.HORIZONTAL);
        diagCard.addView(diagBtns, lpMatchWrap(0, 0, 0, dp(8)));

        btnCheckIp = makePillButton("Check IP / Mullvad", 0xFF1E293B, 0xFF38BDF8);
        btnCheckIp.setOnClickListener(v -> runIpCheck());
        diagBtns.addView(btnCheckIp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        diagBtns.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));

        btnSpeedTest = makePillButton("Speed Burst (3MB)", 0xFF1E293B, 0xFF4ADE80);
        btnSpeedTest.setOnClickListener(v -> runSpeedBurst());
        diagBtns.addView(btnSpeedTest, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvDiagOutput = makeText("Tap 'Check IP / Mullvad' to verify your real exit IP & VPN, or 'Speed Burst' for international Mbps.", 12, 0xFF94A3B8, false);
        tvDiagOutput.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvDiagOutput.setBackground(makeRoundedBg(0xFF0F172A, 0xFF1E293B, dp(8)));
        diagCard.addView(tvDiagOutput, lpMatchWrap(0, 0, 0, dp(10)));

        Button btnBattery = makePillButton("Allow Background / Disable Battery Optimization (MIUI)", 0xFF1E293B, 0xFFFACC15);
        btnBattery.setOnClickListener(v -> openBatteryOptimization());
        diagCard.addView(btnBattery, lpMatchWrap(0, 0, 0, dp(8)));

        CheckBox cbBoot = new CheckBox(this);
        cbBoot.setText("Auto-start live monitor after phone reboot");
        cbBoot.setTextColor(0xFFCBD5E1);
        cbBoot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        cbBoot.setChecked(Prefs.isAutoStart(this));
        cbBoot.setOnCheckedChangeListener((buttonView, isChecked) -> Prefs.setAutoStart(this, isChecked));
        diagCard.addView(cbBoot);

        setContentView(scroll);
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

    private void refreshConfigButtons() {
        String mode = Prefs.getMode(this);
        styleChoice(btnModeFull, Prefs.MODE_FULL_HTTPS.equals(mode));
        styleChoice(btnModeTcp, Prefs.MODE_TCP_ONLY.equals(mode));

        int curInt = Prefs.getIntervalSec(this);
        for (int i = 0; i < intervals.length; i++) {
            styleChoice(intervalButtons.get(i), intervals[i] == curInt);
        }

        String icon = Prefs.getIconMode(this);
        styleChoice(btnIconReal, Prefs.ICON_REAL_MS.equals(icon));
        styleChoice(btnIconTcp, Prefs.ICON_TCP_MS.equals(icon));
        styleChoice(btnIconScore, Prefs.ICON_SCORE.equals(icon));
    }

    private void runIpCheck() {
        btnCheckIp.setEnabled(false);
        tvDiagOutput.setText("Checking public exit IP & Mullvad status…");
        diagExec.execute(() -> {
            String out = NetworkProber.checkPublicIpAndVpn();
            runOnUiThread(() -> {
                tvDiagOutput.setText(out);
                btnCheckIp.setEnabled(true);
            });
        });
    }

    private void runSpeedBurst() {
        btnSpeedTest.setEnabled(false);
        tvDiagOutput.setText("Running 3 MB international download burst…");
        diagExec.execute(() -> {
            String out = NetworkProber.runQuickDownloadTest();
            runOnUiThread(() -> {
                tvDiagOutput.setText(out);
                btnSpeedTest.setEnabled(true);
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
            btnToggleService.setText(running ? "EXIT" : "START");
            btnToggleService.setBackground(makeRoundedBg(running ? 0xFFDC2626 : 0xFF16A34A, 0, dp(20)));

            int phase = LiveState.getWarmupPhase();
            int calcSec = LiveState.getCalcSecondsLeft();

            if (phase == LiveState.PHASE_CALCULATING) {
                sparklineView.setSamples(java.util.Collections.emptyList());
                tvTransport.setText(NetworkProber.detectTransport(this) + " • CALCULATING");
                tvScore.setText(Math.max(1, calcSec) + "s");
                tvScore.setTextColor(0xFF38BDF8);
                tvGrade.setText("CALCULATING " + Math.max(1, calcSec));
                tvGrade.setTextColor(0xFF38BDF8);
                tvNetStatus.setText("Collecting 10 probes (2/sec)…");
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

            String stateSuffix = paused ? " • PAUSED"
                    : (phase == LiveState.PHASE_NORMALISING ? " • NORMALISING"
                    : (running ? " • LIVE" : " • STOPPED"));
            tvTransport.setText(latest.transportLabel + stateSuffix);

            int color = gradeColor(latest.qualityGrade);
            tvScore.setText(String.valueOf(latest.qualityScore));
            tvScore.setTextColor(color);
            tvGrade.setText(latest.qualityGrade);
            tvGrade.setTextColor(color);
            String statusPrefix = phase == LiveState.PHASE_NORMALISING ? "Normalising • " : "";
            tvNetStatus.setText(statusPrefix + latest.netStatus + (latest.dnsPoisoned ? " (" + latest.resolvedIp + ")" : ""));
            tvNetStatus.setTextColor(latest.dnsPoisoned || "INTRANET".equals(latest.qualityGrade) ? 0xFFEF4444 : 0xFF94A3B8);

            tvLiveSpeed.setText("↓ " + ProbeResult.formatSpeed(latest.rxBytesPerSec)
                    + "\n↑ " + ProbeResult.formatSpeed(latest.txBytesPerSec));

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
        b.setPadding(dp(14), dp(9), dp(14), dp(9));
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
}
