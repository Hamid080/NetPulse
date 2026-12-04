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
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.TypefaceSpan;

import java.util.Locale;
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
            LiveState.requestExit();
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

                // 3-second rolling average
                rxWindow[speedIdx] = instRx;
                txWindow[speedIdx] = instTx;
                speedIdx = (speedIdx + 1) % 3;
                if (speedSamples < 3) speedSamples++;

                long rxSum = 0, txSum = 0;
                for (int i = 0; i < speedSamples; i++) {
                    rxSum += rxWindow[i];
                    txSum += txWindow[i];
                }
                currentRxBps = rxSum / speedSamples;
                currentTxBps = txSum / speedSamples;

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

        String speedPart = "↓" + ProbeResult.formatFixedSpeed(currentRxBps)
                + " ↑" + ProbeResult.formatFixedSpeed(currentTxBps);

        String titleStr;
        String line2Str;
        int accentColor = 0xFF38BDF8;

        if (res == null) {
            titleStr = "⚪ --% " + speedPart;
            line2Str = "TCP  --  RD  --  J --  L --%";
        } else {
            int displayScore = res.avg3Score;
            String dot = paused ? "⏸" : scoreDot(displayScore, res.qualityGrade);
            accentColor = scoreColor(displayScore, res.qualityGrade);

            // Line 1: color dot + fixed-width percent + fixed-width 3s avg speed
            titleStr = String.format(Locale.US, "%s%3d%% %s", dot, displayScore, speedPart);

            // Line 2 (single compact fixed-width line, no tall BigTextStyle):
            // 3-probe avg TCP, RD, Jitter + 20-probe Loss
            String tcpVal = formatFixedMs(res.avg3TcpMs);
            String jitVal = formatFixedShort(res.avg3JitterMs);
            String lossVal = String.format(Locale.US, "%3d%%", res.lossPercent);

            if (res.realAttempted) {
                String rdVal = formatFixedMs(res.avg3RealMs);
                line2Str = "TCP" + tcpVal + " RD" + rdVal + " J" + jitVal + " L" + lossVal;
            } else {
                line2Str = "TCP" + tcpVal + "  J" + jitVal + "  L" + lossVal;
            }
        }

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        b.setSmallIcon(buildStatusBarIcon(res))
                .setColor(accentColor)
                .setContentTitle(mono(titleStr))
                .setContentText(mono(line2Str))
                .setSortKey("zzzz_netpulse")
                .setContentIntent(contentPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(null, "Refresh", probeNowPi).build())
                .addAction(new Notification.Action.Builder(null, paused ? "Resume" : "Pause", pausePi).build())
                .addAction(new Notification.Action.Builder(null, "Exit", stopPi).build());

        return b.build();
    }

    /** Strictly 4 chars: " 84", "210", "1.2s", or "FAIL" (leading space for alignment). */
    private static String formatFixedMs(int ms) {
        if (ms <= 0) return "FAIL";
        if (ms < 1000) return String.format(Locale.US, "%4d", ms);
        return String.format(Locale.US, "%3.1fs", Math.min(9.9, ms / 1000.0));
    }

    /** Strictly 3 chars: " 12", "120", "999". */
    private static String formatFixedShort(int ms) {
        if (ms < 0) return " --";
        return String.format(Locale.US, "%3d", Math.min(999, ms));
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
                    top = String.valueOf(res.avg3Score);
                    sub = "%";
                } else if (Prefs.ICON_TCP_MS.equals(mode)) {
                    top = res.avg3TcpMs > 0 ? formatIconMs(res.avg3TcpMs) : "ERR";
                    sub = "TCP";
                } else {
                    if (res.realAttempted && res.avg3RealMs > 0) {
                        top = formatIconMs(res.avg3RealMs);
                        sub = "RD";
                    } else if (res.avg3TcpMs > 0) {
                        top = formatIconMs(res.avg3TcpMs);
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
