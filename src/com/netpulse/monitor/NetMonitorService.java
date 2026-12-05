package com.netpulse.monitor;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import android.net.TrafficStats;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.TypefaceSpan;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class NetMonitorService extends Service {

    public static final String ACTION_START = "com.netpulse.monitor.ACTION_START";
    public static final String ACTION_STOP = "com.netpulse.monitor.ACTION_STOP";
    public static final String ACTION_PAUSE_TOGGLE = "com.netpulse.monitor.ACTION_PAUSE_TOGGLE";
    public static final String ACTION_PROBE_NOW = "com.netpulse.monitor.ACTION_PROBE_NOW";
    public static final String ACTION_RELOAD_CONFIG = "com.netpulse.monitor.ACTION_RELOAD_CONFIG";
    public static final String ACTION_UPDATE_ICON = "com.netpulse.monitor.ACTION_UPDATE_ICON";

    private static final String CHANNEL_ID = "netpulse_live_v1";
    private static final int NOTIF_ID = 1001;

    private ScheduledExecutorService scheduler;
    private ExecutorService probePool;
    private ScheduledFuture<?> speedTask;
    private final List<ScheduledFuture<?>> probeSchedule = new ArrayList<>();

    private final NetworkProber prober = new NetworkProber();
    private final AtomicBoolean steadyProbeInFlight = new AtomicBoolean(false);
    private volatile boolean paused = false;
    private volatile boolean foregroundStarted = false;

    // Icon cache & notification rate-limit/dedup (prevents MIUI/Android 13 notify drops)
    private String lastIconKey = "";
    private Icon cachedIcon = null;
    private String lastNotifSig = "";
    private long lastNotifyMs = 0L;

    private long lastRxBytes = -1;
    private long lastTxBytes = -1;
    private long lastTrafficMs = 0;

    // 3-second rolling window for steady speed display
    private final long[] rxWindow = new long[3];
    private final long[] txWindow = new long[3];
    private int speedSamples = 0;
    private int speedIdx = 0;
    private volatile long currentRxBps = 0;
    private volatile long currentTxBps = 0;

    public static void startService(Context ctx) {
        Intent i = new Intent(ctx, NetMonitorService.class);
        i.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    public static void sendAction(Context ctx, String action) {
        Intent i = new Intent(ctx, NetMonitorService.class);
        i.setAction(action);
        try {
            if (!ACTION_STOP.equals(action) && !LiveState.isRunning() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable t) {
            if (!ACTION_STOP.equals(action) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try { ctx.startForegroundService(i); } catch (Throwable ignored) {}
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        scheduler = Executors.newScheduledThreadPool(2);
        probePool = Executors.newFixedThreadPool(6);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;

        if (ACTION_STOP.equals(action)) {
            Prefs.setRunning(this, false);
            LiveState.setStatus(false, false);
            foregroundStarted = false;
            stopAllTasks();
            stopForeground(true);
            stopSelf();
            LiveState.requestExit();
            return START_NOT_STICKY;
        }

        ensureForeground();

        if (ACTION_UPDATE_ICON.equals(action)) {
            updateNotification(LiveState.getLatest(), true);
            return START_STICKY;
        }

        if (ACTION_PAUSE_TOGGLE.equals(action)) {
            paused = !paused;
            if (paused) {
                cancelProbeSchedule();
                prober.resetWindow();
                LiveState.setWarmup(LiveState.PHASE_IDLE, 0);
                LiveState.setStatus(true, true);
                updateNotification(LiveState.getLatest(), true);
            } else {
                LiveState.setStatus(true, false);
                startSpeedLoop();
                startWarmupCycle();
            }
            return START_STICKY;
        }

        if (ACTION_PROBE_NOW.equals(action) || ACTION_RELOAD_CONFIG.equals(action)) {
            paused = false;
            Prefs.setRunning(this, true);
            LiveState.setStatus(true, false);
            startSpeedLoop();
            startWarmupCycle();
            return START_STICKY;
        }

        // ACTION_START or restart by system
        paused = false;
        Prefs.setRunning(this, true);
        LiveState.setStatus(true, false);

        startSpeedLoop();
        startWarmupCycle();
        return START_STICKY;
    }

    private void ensureForeground() {
        if (foregroundStarted) return;
        try {
            Notification initial = buildNotification(LiveState.getLatest());
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF_ID, initial);
            }
            foregroundStarted = true;
            lastNotifyMs = SystemClock.elapsedRealtime();
        } catch (Throwable ignored) {}
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Keep service alive if user swipes the app away from Recents on MIUI/Android
        if (Prefs.wasRunning(this)) {
            try {
                Intent restart = new Intent(getApplicationContext(), NetMonitorService.class);
                restart.setAction(ACTION_START);
                PendingIntent pi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? PendingIntent.getForegroundService(getApplicationContext(), 99, restart,
                            PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE)
                        : PendingIntent.getService(getApplicationContext(), 99, restart,
                            PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
                AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
                if (am != null) {
                    am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 1000L, pi);
                }
            } catch (Exception ignored) {}
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        stopAllTasks();
        if (scheduler != null) scheduler.shutdownNow();
        if (probePool != null) probePool.shutdownNow();
        LiveState.setStatus(false, false);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startSpeedLoop() {
        if (speedTask != null && !speedTask.isCancelled()) return;
        lastRxBytes = TrafficStats.getTotalRxBytes();
        lastTxBytes = TrafficStats.getTotalTxBytes();
        lastTrafficMs = System.currentTimeMillis();
        speedSamples = 0;
        speedIdx = 0;

        speedTask = scheduler.scheduleAtFixedRate(() -> {
            try {
                long now = System.currentTimeMillis();
                long rx = TrafficStats.getTotalRxBytes();
                long tx = TrafficStats.getTotalTxBytes();
                long dt = Math.max(200L, now - lastTrafficMs);

                long instRx = (lastRxBytes >= 0 && rx >= lastRxBytes)
                        ? ((rx - lastRxBytes) * 1000L) / dt : 0;
                long instTx = (lastTxBytes >= 0 && tx >= lastTxBytes)
                        ? ((tx - lastTxBytes) * 1000L) / dt : 0;

                lastRxBytes = rx;
                lastTxBytes = tx;
                lastTrafficMs = now;

                // Rolling window for notification speed (user selects 2s or 3s avg)
                rxWindow[speedIdx] = instRx;
                txWindow[speedIdx] = instTx;
                speedIdx = (speedIdx + 1) % 3;
                if (speedSamples < 3) speedSamples++;

                int avgSec = Prefs.isProMode(this) ? Prefs.getNotifSpeedAvgSec(this) : 3;
                int wantN = Math.min(speedSamples, avgSec);
                long rxSum = 0, txSum = 0;
                for (int k = 0; k < wantN; k++) {
                    int pos = (speedIdx - 1 - k + 3) % 3;
                    rxSum += rxWindow[pos];
                    txSum += txWindow[pos];
                }
                currentRxBps = wantN > 0 ? (rxSum / wantN) : 0;
                currentTxBps = wantN > 0 ? (txSum / wantN) : 0;

                String transport = NetworkProber.detectTransport(this);
                LiveState.updateSpeedOnly(currentRxBps, currentTxBps, transport);
                updateNotification(LiveState.getLatest(), false);
            } catch (Throwable ignored) {}
        }, 1, 1, TimeUnit.SECONDS);
    }

    /**
     * Full reset + 2-stage warmup:
     *  - Stage 1 (0..5s):  Calculating 5..4..3..2..1, 10 probes @ 2/sec (every 500ms)
     *  - Stage 2 (5..15s): Normalising, shows preliminary numbers, 10 probes @ 1/sec
     *  - Stage 3 (15s+):   Steady state (no tag) @ user's chosen interval (default 5s)
     */
    private synchronized void startWarmupCycle() {
        cancelProbeSchedule();
        steadyProbeInFlight.set(false);

        final long gen = prober.resetWindow();
        LiveState.resetAll();
        LiveState.setWarmup(LiveState.PHASE_CALCULATING, 5);
        updateNotification(null, true);

        // Countdown ticks: 4, 3, 2, 1 at t = 1s, 2s, 3s, 4s
        for (int s = 1; s <= 4; s++) {
            final int rem = 5 - s;
            probeSchedule.add(scheduler.schedule(() -> {
                if (paused || prober.getGeneration() != gen) return;
                LiveState.setWarmup(LiveState.PHASE_CALCULATING, rem);
                updateNotification(LiveState.getLatest(), true);
            }, s, TimeUnit.SECONDS));
        }

        // Stage 1: 10 probes at 2/sec (every 500ms: 0ms, 500ms, ..., 4500ms)
        for (int i = 0; i < 10; i++) {
            probeSchedule.add(scheduler.schedule(() -> {
                if (paused || prober.getGeneration() != gen) return;
                dispatchAsyncProbe(gen, true);
            }, i * 500L, TimeUnit.MILLISECONDS));
        }

        // Transition at t = 5s -> Normalising (preliminary numbers unlocked)
        probeSchedule.add(scheduler.schedule(() -> {
            if (paused || prober.getGeneration() != gen) return;
            LiveState.setWarmup(LiveState.PHASE_NORMALISING, 0);
            updateNotification(LiveState.getLatest(), true);
        }, 5000L, TimeUnit.MILLISECONDS));

        // Stage 2: 10 more probes at 1/sec (t = 5s, 6s, ..., 14s) to fill full 20-probe window
        for (int i = 0; i < 10; i++) {
            probeSchedule.add(scheduler.schedule(() -> {
                if (paused || prober.getGeneration() != gen) return;
                dispatchAsyncProbe(gen, false);
            }, 5000L + (i * 1000L), TimeUnit.MILLISECONDS));
        }

        // Transition at t = 15s -> Steady state (remove Normalising tag & resume user interval)
        probeSchedule.add(scheduler.schedule(() -> {
            if (paused || prober.getGeneration() != gen) return;
            LiveState.setWarmup(LiveState.PHASE_IDLE, 0);
            updateNotification(LiveState.getLatest(), true);
            startSteadyLoop(gen);
        }, 15000L, TimeUnit.MILLISECONDS));
    }

    private synchronized void startSteadyLoop(final long gen) {
        int intervalSec = Prefs.getIntervalSec(this);
        probeSchedule.add(scheduler.scheduleWithFixedDelay(() -> {
            if (paused || prober.getGeneration() != gen) return;
            if (!steadyProbeInFlight.compareAndSet(false, true)) return;
            try {
                runProbeSync(gen, false);
            } finally {
                steadyProbeInFlight.set(false);
            }
        }, intervalSec, intervalSec, TimeUnit.SECONDS));
    }

    private void dispatchAsyncProbe(final long gen, final boolean fastBurst) {
        if (probePool == null || probePool.isShutdown()) return;
        probePool.execute(() -> runProbeSync(gen, fastBurst));
    }

    private void runProbeSync(final long gen, final boolean fastBurst) {
        try {
            if (paused || prober.getGeneration() != gen) return;
            String target = Prefs.getTarget(this);
            String mode = Prefs.getMode(this);
            ProbeResult res = prober.probe(this, target, mode, currentRxBps, currentTxBps, fastBurst, gen);
            if (res == null || paused || prober.getGeneration() != gen) return;
            LiveState.pushProbe(res);
            if (LiveState.getWarmupPhase() != LiveState.PHASE_CALCULATING) {
                updateNotification(res, false);
            }
        } catch (Throwable ignored) {}
    }

    private synchronized void cancelProbeSchedule() {
        for (ScheduledFuture<?> f : probeSchedule) {
            if (f != null) f.cancel(false);
        }
        probeSchedule.clear();
    }

    private void stopAllTasks() {
        cancelProbeSchedule();
        if (speedTask != null) {
            speedTask.cancel(true);
            speedTask = null;
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "NetPulse Live Monitor",
                    NotificationManager.IMPORTANCE_LOW
            );
            ch.setDescription("Live internet quality, TCPing, real delay, jitter, and speed");
            ch.setShowBadge(false);
            ch.enableLights(false);
            ch.enableVibration(false);
            ch.setSound(null, null);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private synchronized void updateNotification(ProbeResult res, boolean force) {
        try {
            long now = SystemClock.elapsedRealtime();
            if (!force && (now - lastNotifyMs) < 850L) {
                return;
            }
            Notification n = buildNotification(res);
            if (n == null) return;
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, n);
                lastNotifyMs = now;
            }
        } catch (Throwable ignored) {}
    }

    private static CharSequence mono(String s) {
        SpannableString ss = new SpannableString(s);
        ss.setSpan(new TypefaceSpan("monospace"), 0, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return ss;
    }

    private Notification buildNotification(ProbeResult res) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent refreshPi = PendingIntent.getService(
                this, 1,
                new Intent(this, NetMonitorService.class).setAction(ACTION_PROBE_NOW),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent pausePi = PendingIntent.getService(
                this, 2,
                new Intent(this, NetMonitorService.class).setAction(ACTION_PAUSE_TOGGLE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent exitPi = PendingIntent.getService(
                this, 3,
                new Intent(this, NetMonitorService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        boolean isPro = Prefs.isProMode(this);

        String speedSuffix;
        if (!isPro) {
            speedSuffix = Prefs.isNormalShowSpeed(this)
                    ? (" ↕" + ProbeResult.formatFixedSpeed(currentRxBps + currentTxBps))
                    : "";
        } else {
            String speedMode = Prefs.getNotifSpeedMode(this);
            if (Prefs.SPEED_OFF.equals(speedMode)) {
                speedSuffix = "";
            } else if (Prefs.SPEED_SEPARATE.equals(speedMode)) {
                speedSuffix = " ↓" + ProbeResult.formatFixedSpeed(currentRxBps)
                        + " ↑" + ProbeResult.formatFixedSpeed(currentTxBps);
            } else {
                speedSuffix = " ↕" + ProbeResult.formatFixedSpeed(currentRxBps + currentTxBps);
            }
        }

        int phase = LiveState.getWarmupPhase();
        int calcSec = LiveState.getCalcSecondsLeft();

        String titleStr;
        String line2Str = null;
        int accentColor = 0xFF38BDF8;

        if (paused) {
            titleStr = "⏸ --%" + speedSuffix;
            line2Str = "Paused";
        } else if (phase == LiveState.PHASE_CALCULATING) {
            int showSec = Math.max(1, calcSec);
            titleStr = "⚪ --%" + speedSuffix;
            line2Str = "Calculating " + showSec + "...";
        } else if (res == null) {
            titleStr = "⚪ --%" + speedSuffix;
            line2Str = "Calculating...";
        } else {
            int mAvg = isPro ? Prefs.getNotifMetricAvgCount(this) : 2;
            int displayScore = res.notifScore(mAvg);
            int displayTcp = res.notifTcpMs(mAvg);
            int displayRd = res.notifRealMs(mAvg);
            int displayJit = res.notifJitterMs(mAvg);
            String dot = scoreDot(displayScore, res.qualityGrade);
            accentColor = scoreColor(displayScore, res.qualityGrade);

            // Line 1: color dot + fixed-width health % + optional speed
            titleStr = String.format(Locale.US, "%s%3d%%%s", dot, displayScore, speedSuffix);

            if (!isPro) {
                // Normal Mode: mellow 1-line notification (only show brief Normalising tag during stage 2)
                if (phase == LiveState.PHASE_NORMALISING) {
                    line2Str = "Normalising...";
                }
            } else {
                // Pro Mode: build line 2 dynamically from enabled metric toggles
                StringBuilder sb = new StringBuilder();
                if (Prefs.isProShowTcp(this)) {
                    sb.append("TCP").append(formatFixedMs(displayTcp));
                }
                if (Prefs.isProShowRd(this) && res.realAttempted) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append("RD").append(formatFixedMs(displayRd));
                }
                if (Prefs.isProShowJitter(this)) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append("J").append(formatFixedJitter(displayJit));
                }
                if (Prefs.isProShowLoss(this)) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append("L").append(String.format(Locale.US, "%3d%%", res.lossPercent));
                }
                String metrics = sb.toString();
                if (phase == LiveState.PHASE_NORMALISING) {
                    line2Str = metrics.isEmpty() ? "Normalising..." : ("Normalising • " + metrics);
                } else if (!metrics.isEmpty()) {
                    line2Str = metrics;
                }
            }
        }

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        b.setSmallIcon(buildStatusBarIcon(res, phase, calcSec))
                .setColor(accentColor)
                .setContentTitle(mono(titleStr))
                .setSortKey("zzzz_netpulse")
                .setContentIntent(contentPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC);

        if (line2Str != null && !line2Str.isEmpty()) {
            b.setContentText(mono(line2Str));
        }

        // Action buttons only in Pro Mode (Normal Mode stays mellow & buttonless)
        if (isPro) {
            b.addAction(new Notification.Action.Builder(null, "Refresh", refreshPi).build())
                    .addAction(new Notification.Action.Builder(null, paused ? "Resume" : "Pause", pausePi).build())
                    .addAction(new Notification.Action.Builder(null, "Exit", exitPi).build());
        }

        return b.build();
    }

    /** Strictly 4 chars: "  84", " 210", "1.2s", or "FAIL". */
    private static String formatFixedMs(int ms) {
        if (ms <= 0) return "FAIL";
        if (ms < 1000) return String.format(Locale.US, "%4d", ms);
        return String.format(Locale.US, "%3.1fs", Math.min(9.9, ms / 1000.0));
    }

    /** Strictly 4 chars: "   0", "  12", " 739", "1.4s", "9.9s" (supports >999ms jitter). */
    private static String formatFixedJitter(int ms) {
        if (ms < 0) return "  --";
        if (ms < 1000) return String.format(Locale.US, "%4d", ms);
        return String.format(Locale.US, "%3.1fs", Math.min(9.9, ms / 1000.0));
    }

    private Icon buildStatusBarIcon(ProbeResult res, int phase, int calcSec) {
        String top = "...";
        String sub = "NET";

        if (paused) {
            top = "II";
            sub = "PAUS";
        } else if (phase == LiveState.PHASE_CALCULATING) {
            top = String.valueOf(Math.max(1, calcSec));
            sub = "CALC";
        } else if (res != null) {
            if ("OFFLINE".equals(res.qualityGrade)) {
                top = "0";
                sub = "OFF";
            } else if ("INTRANET".equals(res.qualityGrade)) {
                top = "INT";
                sub = res.dnsPoisoned ? "DNS" : "DPI";
            } else {
                boolean isPro = Prefs.isProMode(this);
                int mAvg = isPro ? Prefs.getNotifMetricAvgCount(this) : 2;
                int iconTcp = res.notifTcpMs(mAvg);
                int iconRd = res.notifRealMs(mAvg);
                int iconScore = res.notifScore(mAvg);

                String mode = isPro ? Prefs.getIconMode(this) : Prefs.ICON_SCORE;
                if (Prefs.ICON_TCP_MS.equals(mode)) {
                    top = iconTcp > 0 ? formatIconMs(iconTcp) : "ERR";
                    sub = "TCP";
                } else if (Prefs.ICON_REAL_MS.equals(mode)) {
                    if (res.realAttempted && iconRd > 0) {
                        top = formatIconMs(iconRd);
                        sub = "RD";
                    } else if (iconTcp > 0) {
                        top = formatIconMs(iconTcp);
                        sub = "TCP";
                    } else {
                        top = "ERR";
                        sub = "NET";
                    }
                } else {
                    // Default: Health % (ICON_SCORE)
                    top = String.valueOf(iconScore);
                    sub = phase == LiveState.PHASE_NORMALISING ? "~%" : "%";
                }
            }
        }

        String key = top + "|" + sub;
        if (cachedIcon != null && key.equals(lastIconKey)) {
            return cachedIcon;
        }

        Bitmap bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));

        float topSize = top.length() <= 2 ? 38f : (top.length() == 3 ? 30f : 23f);
        p.setTextSize(topSize);
        c.drawText(top, 32f, 38f, p);

        p.setTextSize(17f);
        c.drawText(sub, 32f, 58f, p);

        cachedIcon = Icon.createWithBitmap(bmp);
        lastIconKey = key;
        return cachedIcon;
    }

    private static String formatIconMs(int ms) {
        if (ms < 1000) return String.valueOf(ms);
        return String.format(Locale.US, "%.1fs", ms / 1000.0);
    }

    private static String scoreDot(int score, String grade) {
        if ("INTRANET".equals(grade) || "OFFLINE".equals(grade) || score < 20) return "🔴";
        if (score >= 65) return "🟢";
        if (score >= 42) return "🟡";
        return "🟠";
    }

    private static int scoreColor(int score, String grade) {
        if ("INTRANET".equals(grade) || "OFFLINE".equals(grade) || score < 20) return 0xFFEF4444;
        if (score >= 82) return 0xFF22C55E;
        if (score >= 65) return 0xFF4ADE80;
        if (score >= 42) return 0xFFFACC15;
        return 0xFFFB923C;
    }
}
