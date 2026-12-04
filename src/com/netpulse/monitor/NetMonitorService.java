package com.netpulse.monitor;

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

    private static final String CHANNEL_ID = "netpulse_live_v1";
    private static final int NOTIF_ID = 1001;

    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> speedTask;
    private ScheduledFuture<?> probeTask;

    private final NetworkProber prober = new NetworkProber();
    private final AtomicBoolean probeInFlight = new AtomicBoolean(false);
    private volatile boolean paused = false;

    private long lastRxBytes = -1;
    private long lastTxBytes = -1;
    private long lastTrafficMs = 0;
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
        ctx.startService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        scheduler = Executors.newScheduledThreadPool(2);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;

        if (ACTION_STOP.equals(action)) {
            Prefs.setRunning(this, false);
            LiveState.setStatus(false, false);
            stopLoops();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_PAUSE_TOGGLE.equals(action)) {
            paused = !paused;
            LiveState.setStatus(true, paused);
            updateNotification(LiveState.getLatest());
            return START_STICKY;
        }

        if (ACTION_PROBE_NOW.equals(action)) {
            if (paused) {
                paused = false;
                LiveState.setStatus(true, false);
            }
            triggerImmediateProbe();
            return START_STICKY;
        }

        if (ACTION_RELOAD_CONFIG.equals(action)) {
            prober.resetWindow();
            LiveState.clearHistory();
            rescheduleProbeLoop();
            triggerImmediateProbe();
            return START_STICKY;
        }

        // ACTION_START or restart by system
        paused = false;
        Prefs.setRunning(this, true);
        LiveState.setStatus(true, false);

        Notification initial = buildNotification(LiveState.getLatest());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, initial);
        }

        startSpeedLoop();
        rescheduleProbeLoop();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopLoops();
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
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

        speedTask = scheduler.scheduleAtFixedRate(() -> {
            try {
                long now = System.currentTimeMillis();
                long rx = TrafficStats.getTotalRxBytes();
                long tx = TrafficStats.getTotalTxBytes();
                long dt = Math.max(200L, now - lastTrafficMs);

                if (lastRxBytes >= 0 && rx >= lastRxBytes) {
                    currentRxBps = ((rx - lastRxBytes) * 1000L) / dt;
                } else {
                    currentRxBps = 0;
                }
                if (lastTxBytes >= 0 && tx >= lastTxBytes) {
                    currentTxBps = ((tx - lastTxBytes) * 1000L) / dt;
                } else {
                    currentTxBps = 0;
                }

                lastRxBytes = rx;
                lastTxBytes = tx;
                lastTrafficMs = now;

                String transport = NetworkProber.detectTransport(this);
                LiveState.updateSpeedOnly(currentRxBps, currentTxBps, transport);
                updateNotification(LiveState.getLatest());
            } catch (Exception ignored) {}
        }, 1, 1, TimeUnit.SECONDS);
    }

    private void rescheduleProbeLoop() {
        if (probeTask != null) {
            probeTask.cancel(false);
        }
        int intervalSec = Prefs.getIntervalSec(this);
        probeTask = scheduler.scheduleWithFixedDelay(() -> {
            if (!paused) {
                runOneProbe();
            }
        }, 0, intervalSec, TimeUnit.SECONDS);
    }

    private void triggerImmediateProbe() {
        if (scheduler != null && !scheduler.isShutdown()) {
            scheduler.execute(this::runOneProbe);
        }
    }

    private void runOneProbe() {
        if (!probeInFlight.compareAndSet(false, true)) return;
        try {
            String target = Prefs.getTarget(this);
            String mode = Prefs.getMode(this);
            ProbeResult res = prober.probe(this, target, mode, currentRxBps, currentTxBps);
            LiveState.pushProbe(res);
            updateNotification(res);
        } catch (Exception ignored) {
        } finally {
            probeInFlight.set(false);
        }
    }

    private void stopLoops() {
        if (speedTask != null) {
            speedTask.cancel(true);
            speedTask = null;
        }
        if (probeTask != null) {
            probeTask.cancel(true);
            probeTask = null;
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

    private void updateNotification(ProbeResult res) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildNotification(res));
            }
        } catch (Exception ignored) {}
    }

    private Notification buildNotification(ProbeResult res) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent probeNowPi = PendingIntent.getService(
                this, 1,
                new Intent(this, NetMonitorService.class).setAction(ACTION_PROBE_NOW),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent pausePi = PendingIntent.getService(
                this, 2,
                new Intent(this, NetMonitorService.class).setAction(ACTION_PAUSE_TOGGLE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent stopPi = PendingIntent.getService(
                this, 3,
                new Intent(this, NetMonitorService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String title;
        String collapsed;
        String expanded;
        int accentColor = 0xFF38BDF8;

        if (res == null) {
            title = "NetPulse • Measuring…";
            collapsed = "Probing " + Prefs.getTarget(this);
            expanded = "Probing " + Prefs.getTarget(this) + "\nLive Speed: ↓ "
                    + ProbeResult.formatSpeed(currentRxBps) + "  ↑ " + ProbeResult.formatSpeed(currentTxBps);
        } else {
            String dot = statusDot(res);
            accentColor = statusColor(res);
            String speedShort = "↓" + ProbeResult.formatCompactSpeed(res.rxBytesPerSec)
                    + " ↑" + ProbeResult.formatCompactSpeed(res.txBytesPerSec);

            if (paused) {
                title = "⏸ PAUSED • " + speedShort;
            } else if ("INTRANET".equals(res.qualityGrade)) {
                title = dot + " " + res.netStatus + " • " + speedShort;
            } else if ("OFFLINE".equals(res.qualityGrade)) {
                title = dot + " OFFLINE • " + speedShort;
            } else {
                title = dot + " " + res.qualityScore + "% " + res.qualityGrade + " • " + speedShort;
            }

            String tcpStr = res.tcpSuccess ? (res.tcpMs + "ms") : "FAIL";
            String realStr = res.realAttempted
                    ? (res.realSuccess ? (res.realDelayMs + "ms") : "FAIL")
                    : "off";

            collapsed = "TCP " + tcpStr + " | Real " + realStr
                    + " | Jit " + res.jitterMs + "ms | Loss " + res.lossPercent + "%";

            StringBuilder sb = new StringBuilder();
            sb.append("Status: ").append(res.netStatus)
                    .append(" (").append(res.qualityScore).append("/100 ").append(res.qualityGrade).append(")")
                    .append(" • ").append(res.transportLabel).append('\n');
            sb.append("Target: ").append(res.targetDisplay);
            if (res.resolvedIp != null && !res.resolvedIp.isEmpty()) {
                sb.append(" [").append(res.resolvedIp).append("]");
            }
            sb.append('\n');
            sb.append("TCPing: ").append(tcpStr);
            if (res.avgTcpMs > 0) {
                sb.append(" (avg ").append(res.avgTcpMs)
                        .append(" / min ").append(res.minTcpMs)
                        .append(" / max ").append(res.maxTcpMs).append(")");
            }
            sb.append('\n');
            if (res.realAttempted) {
                sb.append("Real Delay: ").append(realStr);
                if (res.avgRealMs > 0) sb.append(" (avg ").append(res.avgRealMs).append("ms)");
                if (res.httpStatus > 0) sb.append(" HTTP ").append(res.httpStatus);
                sb.append('\n');
            }
            sb.append("Jitter: ").append(res.jitterMs).append("ms  |  Loss: ").append(res.lossPercent).append("%\n");
            sb.append("Speed: ↓ ").append(ProbeResult.formatSpeed(res.rxBytesPerSec))
                    .append("   ↑ ").append(ProbeResult.formatSpeed(res.txBytesPerSec));
            if (res.errorDetail != null && !res.errorDetail.isEmpty() && !res.realSuccess) {
                sb.append("\nNote: ").append(res.errorDetail);
            }
            expanded = sb.toString();
        }

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        b.setSmallIcon(buildStatusBarIcon(res))
                .setColor(accentColor)
                .setContentTitle(title)
                .setContentText(collapsed)
                .setStyle(new Notification.BigTextStyle().bigText(expanded))
                .setContentIntent(contentPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(null, "Test Now", probeNowPi).build())
                .addAction(new Notification.Action.Builder(null, paused ? "Resume" : "Pause", pausePi).build())
                .addAction(new Notification.Action.Builder(null, "Stop", stopPi).build());

        return b.build();
    }

    private Icon buildStatusBarIcon(ProbeResult res) {
        String top = "...";
        String sub = "NET";

        if (paused) {
            top = "II";
            sub = "PAUS";
        } else if (res != null) {
            if ("OFFLINE".equals(res.qualityGrade)) {
                top = "OFF";
                sub = "NET";
            } else if ("INTRANET".equals(res.qualityGrade)) {
                top = "INT";
                sub = res.dnsPoisoned ? "DNS" : "DPI";
            } else {
                String mode = Prefs.getIconMode(this);
                if (Prefs.ICON_SCORE.equals(mode)) {
                    top = String.valueOf(res.qualityScore);
                    sub = "QUAL";
                } else if (Prefs.ICON_TCP_MS.equals(mode)) {
                    top = res.tcpSuccess ? formatIconMs(res.tcpMs) : "ERR";
                    sub = "TCP";
                } else {
                    // Default: Real Delay if available, else TCPing
                    if (res.realAttempted && res.realSuccess) {
                        top = formatIconMs(res.realDelayMs);
                        sub = "ms";
                    } else if (res.tcpSuccess) {
                        top = formatIconMs(res.tcpMs);
                        sub = "TCP";
                    } else {
                        top = "ERR";
                        sub = "NET";
                    }
                }
            }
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

        return Icon.createWithBitmap(bmp);
    }

    private static String formatIconMs(int ms) {
        if (ms < 1000) return String.valueOf(ms);
        return String.format("%.1fs", ms / 1000.0);
    }

    private static String statusDot(ProbeResult res) {
        switch (res.qualityGrade) {
            case "EXCELLENT":
            case "GOOD":
                return "🟢";
            case "FAIR":
                return "🟡";
            case "POOR":
                return "🟠";
            default:
                return "🔴";
        }
    }

    private static int statusColor(ProbeResult res) {
        switch (res.qualityGrade) {
            case "EXCELLENT": return 0xFF22C55E;
            case "GOOD":      return 0xFF4ADE80;
            case "FAIR":      return 0xFFFACC15;
            case "POOR":      return 0xFFFB923C;
            default:          return 0xFFEF4444;
        }
    }
}
