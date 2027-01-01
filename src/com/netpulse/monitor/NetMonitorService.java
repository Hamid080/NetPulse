package com.netpulse.monitor;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.TrafficStats;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.TypefaceSpan;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class NetMonitorService extends Service {

    public static final String ACTION_START = "com.netpulse.monitor.ACTION_START";
    public static final String ACTION_STOP = "com.netpulse.monitor.ACTION_STOP";
    public static final String ACTION_PAUSE_TOGGLE = "com.netpulse.monitor.ACTION_PAUSE_TOGGLE";
    public static final String ACTION_PROBE_NOW = "com.netpulse.monitor.ACTION_PROBE_NOW";
    public static final String ACTION_RELOAD_CONFIG = "com.netpulse.monitor.ACTION_RELOAD_CONFIG";
    public static final String ACTION_UPDATE_ICON = "com.netpulse.monitor.ACTION_UPDATE_ICON";
    public static final String ACTION_RECORD_TOGGLE = "com.netpulse.monitor.ACTION_RECORD_TOGGLE";
    public static final String ACTION_STOP_ALERT = "com.netpulse.monitor.ACTION_STOP_ALERT";
    public static final String ACTION_TEST_ALERT = "com.netpulse.monitor.ACTION_TEST_ALERT";

    private static final String CHANNEL_ID = "netpulse_live_v1";
    private static final int NOTIF_ID = 1001;

    private ScheduledExecutorService scheduler;
    private ExecutorService probePool;
    private ScheduledFuture<?> speedTask;
    private ScheduledFuture<?> netRefreshTask;
    private ScheduledFuture<?> outageWatchTask;
    private final List<ScheduledFuture<?>> probeSchedule = new ArrayList<>();

    private final NetworkProber prober = new NetworkProber();
    private final AtomicBoolean steadyProbeInFlight = new AtomicBoolean(false);
    private volatile int consecutiveFailures = 0;
    private volatile int consecutiveSuccesses = 0;
    private volatile boolean wasInOutage = false;
    private volatile boolean adaptiveFastMode = false;
    private volatile boolean paused = false;
    private volatile boolean foregroundStarted = false;
    private volatile boolean screenOn = true;
    private volatile boolean screenOffPaused = false;
    private volatile boolean needsRefreshOnScreenOn = false;
    private volatile boolean noNetworkStandby = false;

    private ConnectivityManager.NetworkCallback netCallback;
    private BroadcastReceiver screenReceiver;
    private volatile String lastNetSignature = null;
    private volatile String cachedTransport = "Unknown";

    // Cached PendingIntents (avoid repeated Binder allocations on every notification build)
    private PendingIntent cachedContentPi;
    private PendingIntent cachedRecordPi;
    private PendingIntent cachedRefreshPi;
    private PendingIntent cachedPausePi;

    // Icon cache & notification rate-limit/dedup (prevents MIUI/Android 13 notify drops)
    private String lastIconKey = "";
    private Icon cachedIcon = null;
    private String lastNotifSig = "";
    private String pendingNotifSig = "";
    private long lastNotifyMs = 0L;
    private long lastNotifiedRxBps = -1L;
    private long lastNotifiedTxBps = -1L;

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
        if (ACTION_STOP_ALERT.equals(action)) {
            OutageAlertManager.stopAlertByUser(ctx);
            return;
        }
        if (ACTION_TEST_ALERT.equals(action)) {
            OutageAlertManager.triggerTestAlert(ctx);
            return;
        }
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
        OutageAlertManager.ensureChannel(this);
        initPendingIntents();
        scheduler = Executors.newScheduledThreadPool(2);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                4, 4, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        pool.allowCoreThreadTimeOut(true);
        probePool = pool;

        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            screenOn = (pm == null) || pm.isInteractive();
        } catch (Throwable ignored) {
            screenOn = true;
        }
        cachedTransport = NetworkProber.detectTransport(this);
        LiveState.setUiListenersChangedCallback(this::syncSpeedLoop);
        registerScreenReceiver();
        registerNetworkCallback();
    }

    private void initPendingIntents() {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        cachedContentPi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        cachedRecordPi = PendingIntent.getService(
                this, 4,
                new Intent(this, NetMonitorService.class).setAction(ACTION_RECORD_TOGGLE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        cachedRefreshPi = PendingIntent.getService(
                this, 1,
                new Intent(this, NetMonitorService.class).setAction(ACTION_PROBE_NOW),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        cachedPausePi = PendingIntent.getService(
                this, 2,
                new Intent(this, NetMonitorService.class).setAction(ACTION_PAUSE_TOGGLE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;

        if (ACTION_STOP_ALERT.equals(action)) {
            OutageAlertManager.stopAlertByUser(this);
            stopOutageWatch();
            return foregroundStarted ? START_STICKY : START_NOT_STICKY;
        }

        if (ACTION_TEST_ALERT.equals(action)) {
            OutageAlertManager.triggerTestAlert(this);
            return foregroundStarted ? START_STICKY : START_NOT_STICKY;
        }

        if (ACTION_STOP.equals(action)) {
            OutageAlertManager.reset(this);
            if (SessionRecorder.isRecording()) {
                SessionRecorder.SessionLog saved = SessionRecorder.stopRecording(this);
                LiveState.notifyRecordingChanged(false, saved);
            }
            BaselineStore.flushIfDirty(this);
            Prefs.setRunning(this, false);
            LiveState.setStatus(false, false);
            NetPulseTileService.requestRefresh(this);
            foregroundStarted = false;
            stopAllTasks();
            stopForeground(true);
            stopSelf();
            LiveState.requestExit();
            return START_NOT_STICKY;
        }

        ensureForeground();

        if (ACTION_UPDATE_ICON.equals(action)) {
            syncSpeedLoop();
            updateNotification(LiveState.getLatest(), true);
            return START_STICKY;
        }

        if (ACTION_RECORD_TOGGLE.equals(action)) {
            if (!SessionRecorder.isRecording()) {
                paused = false;
                Prefs.setRunning(this, true);
                LiveState.setStatus(true, false);
                NetPulseTileService.requestRefresh(this);
                syncSpeedLoop();
                SessionRecorder.startRecording(Prefs.getTarget(this));
                LiveState.notifyRecordingChanged(true, null);
                startWarmupCycle();
            } else {
                SessionRecorder.SessionLog completed = SessionRecorder.stopRecording(this);
                LiveState.notifyRecordingChanged(false, completed);
                updateNotification(LiveState.getLatest(), true);
            }
            return START_STICKY;
        }

        if (ACTION_PAUSE_TOGGLE.equals(action)) {
            paused = !paused;
            if (paused) {
                OutageAlertManager.reset(this);
                stopOutageWatch();
                cancelProbeSchedule();
                stopSpeedLoop();
                currentRxBps = 0L;
                currentTxBps = 0L;
                lastRxBytes = -1;
                lastTxBytes = -1;
                prober.resetWindow();
                LiveState.setWarmup(LiveState.PHASE_IDLE, 0);
                LiveState.updateSpeedOnly(0L, 0L, cachedTransport);
                LiveState.setStatus(true, true);
                NetPulseTileService.requestRefresh(this);
                updateNotification(LiveState.getLatest(), true);
            } else {
                LiveState.setStatus(true, false);
                NetPulseTileService.requestRefresh(this);
                syncSpeedLoop();
                startWarmupCycle();
            }
            return START_STICKY;
        }

        if (ACTION_PROBE_NOW.equals(action) || ACTION_RELOAD_CONFIG.equals(action)) {
            if (ACTION_RELOAD_CONFIG.equals(action)) {
                OutageAlertManager.onSettingsChanged(this);
            }
            paused = false;
            Prefs.setRunning(this, true);
            LiveState.setStatus(true, false);
            NetPulseTileService.requestRefresh(this);
            syncSpeedLoop();
            startWarmupCycle();
            return START_STICKY;
        }

        // ACTION_START or restart by system
        paused = false;
        Prefs.setRunning(this, true);
        LiveState.setStatus(true, false);
        NetPulseTileService.requestRefresh(this);

        syncSpeedLoop();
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
        OutageAlertManager.reset(this);
        stopOutageWatch();
        BaselineStore.flushIfDirty(this);
        LiveState.setUiListenersChangedCallback(null);
        unregisterNetworkCallback();
        unregisterScreenReceiver();
        stopAllTasks();
        if (scheduler != null) scheduler.shutdownNow();
        if (probePool != null) probePool.shutdownNow();
        LiveState.setStatus(false, false);
        super.onDestroy();
    }

    private void registerScreenReceiver() {
        try {
            screenReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (intent == null) return;
                    String act = intent.getAction();
                    if (Intent.ACTION_SCREEN_OFF.equals(act)) {
                        onScreenOff();
                    } else if (Intent.ACTION_SCREEN_ON.equals(act)) {
                        onScreenOn();
                    }
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(screenReceiver, f);
            }
        } catch (Throwable ignored) {}
    }

    private void unregisterScreenReceiver() {
        if (screenReceiver != null) {
            try { unregisterReceiver(screenReceiver); } catch (Throwable ignored) {}
            screenReceiver = null;
        }
    }

    private void registerNetworkCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return;
            Network active = cm.getActiveNetwork();
            lastNetSignature = buildNetSignature(active) + "|" + hasActiveInternetNetwork();
            netCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    onNetworkChanged(network);
                }

                @Override
                public void onLost(Network network) {
                    onNetworkChanged(null);
                }

                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    onNetworkChanged(network);
                }
            };
            cm.registerDefaultNetworkCallback(netCallback);
        } catch (Throwable ignored) {}
    }

    private void unregisterNetworkCallback() {
        if (netCallback != null) {
            try {
                ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(netCallback);
            } catch (Throwable ignored) {}
            netCallback = null;
        }
    }

    private boolean hasActiveInternetNetwork() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network active = cm.getActiveNetwork();
            if (active == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            if (caps == null) return false;
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false;
            return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (Throwable t) {
            return false;
        }
    }

    private synchronized void enterNoNetworkStandby() {
        noNetworkStandby = true;
        OutageAlertManager.reset(this);
        stopOutageWatch();
        cancelProbeSchedule();
        stopSpeedLoop();
        steadyProbeInFlight.set(false);
        if (netRefreshTask != null) {
            netRefreshTask.cancel(false);
            netRefreshTask = null;
        }
        currentRxBps = 0L;
        currentTxBps = 0L;
        cachedTransport = "No Network";
        prober.clearDnsCache();
        LiveState.setNoNetwork(true);
        updateNotification(LiveState.getLatest(), true);
    }

    private String buildNetSignature(Network net) {
        String netId = net != null ? net.toString() : "none";
        String transport = NetworkProber.detectTransport(this);
        cachedTransport = transport;
        return netId + "|" + transport;
    }

    private synchronized void onNetworkChanged(Network net) {
        boolean online = hasActiveInternetNetwork();
        String sig = buildNetSignature(net) + "|" + online;
        if (lastNetSignature == null) {
            lastNetSignature = sig;
            if (!online && !paused && LiveState.isRunning()) {
                enterNoNetworkStandby();
            }
            return;
        }
        if (sig.equals(lastNetSignature)) {
            return;
        }
        lastNetSignature = sig;

        if (paused || !LiveState.isRunning()) return;

        // Zero-power offline standby when no internet (data/Wi-Fi off or non-VoLTE voice call)
        if (!online) {
            enterNoNetworkStandby();
            return;
        }

        boolean wakingFromOffline = noNetworkStandby;
        if (wakingFromOffline) {
            noNetworkStandby = false;
            LiveState.setNoNetwork(false);
        }

        if (!wakingFromOffline && !Prefs.isEffectiveAutoRefreshNetwork(this)) return;

        if (netRefreshTask != null) {
            netRefreshTask.cancel(false);
        }
        if (scheduler == null || scheduler.isShutdown()) return;
        netRefreshTask = scheduler.schedule(() -> {
            if (paused || !LiveState.isRunning()) return;
            if (!hasActiveInternetNetwork()) {
                enterNoNetworkStandby();
                return;
            }
            if (!wakingFromOffline && !Prefs.isEffectiveAutoRefreshNetwork(this)) return;
            if (!screenOn) {
                String policy = Prefs.getEffectiveScreenOffMode(this);
                if (Prefs.SCREEN_OFF_OFF.equals(policy)) {
                    needsRefreshOnScreenOn = true;
                    return;
                }
                long gen = prober.resetWindow();
                LiveState.resetMetricsKeepChart();
                cancelProbeSchedule();
                steadyProbeInFlight.set(false);
                dispatchAsyncProbe(gen, false);
                startSteadyLoop(gen, getActiveSteadyIntervalSec());
                return;
            }
            syncSpeedLoop();
            String tr = cachedTransport == null ? "" : cachedTransport;
            if (tr.contains("VPN")) {
                startVpnHandshakeWarmup();
            } else {
                startWarmupCycle();
            }
        }, 1500L, TimeUnit.MILLISECONDS);
    }

    private synchronized void onScreenOff() {
        screenOn = false;
        if (paused || !LiveState.isRunning() || noNetworkStandby) return;

        // Pause 1s speed/notification redraw loop while screen is off
        stopSpeedLoop();

        String policy = Prefs.getEffectiveScreenOffMode(this);
        if (Prefs.SCREEN_OFF_OFF.equals(policy)) {
            OutageAlertManager.reset(this);
            stopOutageWatch();
            cancelProbeSchedule();
            steadyProbeInFlight.set(false);
            screenOffPaused = true;
            needsRefreshOnScreenOn = true;
        } else if (Prefs.SCREEN_OFF_30S.equals(policy) || Prefs.SCREEN_OFF_60S.equals(policy)) {
            int sec = Prefs.SCREEN_OFF_60S.equals(policy) ? 60 : 30;
            cancelProbeSchedule();
            steadyProbeInFlight.set(false);
            LiveState.setWarmup(LiveState.PHASE_IDLE, 0);
            startSteadyLoop(prober.getGeneration(), sec);
        }
        // SCREEN_OFF_KEEP: leave existing probe schedule untouched
    }

    private synchronized void onScreenOn() {
        screenOn = true;
        if (paused || !LiveState.isRunning()) return;

        if (!hasActiveInternetNetwork()) {
            enterNoNetworkStandby();
            return;
        }
        noNetworkStandby = false;
        cachedTransport = NetworkProber.detectTransport(this);
        LiveState.setNoNetwork(false);

        syncSpeedLoop();
        String policy = Prefs.getEffectiveScreenOffMode(this);
        if (screenOffPaused || needsRefreshOnScreenOn || !Prefs.SCREEN_OFF_KEEP.equals(policy)) {
            screenOffPaused = false;
            needsRefreshOnScreenOn = false;
            startScreenOnQuickResume();
        } else {
            updateNotification(LiveState.getLatest(), true);
        }
    }

    /**
     * Silent quick wake on screen unlock:
     *  - No Calculating / Normalising tags.
     *  - Fires 3 probes in 3 seconds (t = 0s, 1s, 2s), then immediately enters
     *    the user's steady Wi-Fi / Mobile (4G/5G) probe interval.
     */
    private synchronized void startScreenOnQuickResume() {
        cancelProbeSchedule();
        steadyProbeInFlight.set(false);

        if (!hasActiveInternetNetwork()) {
            enterNoNetworkStandby();
            return;
        }
        noNetworkStandby = false;
        LiveState.setNoNetwork(false);
        LiveState.setWarmup(LiveState.PHASE_IDLE, 0);

        final long gen = prober.resetWindow();

        // 3 readings in 3 seconds (0s, 1s, 2s)
        for (int i = 0; i < 3; i++) {
            probeSchedule.add(scheduler.schedule(() -> {
                if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
                dispatchAsyncProbe(gen, false);
            }, i * 1000L, TimeUnit.MILLISECONDS));
        }

        // At t = 3s: switch straight to user's steady Wi-Fi / Mobile interval
        probeSchedule.add(scheduler.schedule(() -> {
            if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
            if (!screenOn && Prefs.SCREEN_OFF_OFF.equals(Prefs.getEffectiveScreenOffMode(this))) {
                screenOffPaused = true;
                needsRefreshOnScreenOn = true;
                return;
            }
            startSteadyLoop(gen, getActiveSteadyIntervalSec());
        }, 3000L, TimeUnit.MILLISECONDS));
    }

    private int getTransportIntervalSec() {
        String tr = cachedTransport;
        if (tr != null && tr.contains("Mobile")) {
            return Prefs.getMobileIntervalSec(this);
        }
        return Prefs.getIntervalSec(this);
    }

    private int getActiveSteadyIntervalSec() {
        if (!screenOn) {
            String policy = Prefs.getEffectiveScreenOffMode(this);
            if (Prefs.SCREEN_OFF_60S.equals(policy)) return 60;
            if (Prefs.SCREEN_OFF_30S.equals(policy)) return 30;
        }
        return getTransportIntervalSec();
    }

    private boolean needsSpeedLoop() {
        return screenOn
                && !paused
                && !noNetworkStandby
                && LiveState.isRunning()
                && (LiveState.hasUiListeners() || Prefs.isSpeedEnabled(this));
    }

    private synchronized void syncSpeedLoop() {
        if (needsSpeedLoop()) {
            startSpeedLoop();
        } else {
            stopSpeedLoop();
            currentRxBps = 0L;
            currentTxBps = 0L;
            lastRxBytes = -1;
            lastTxBytes = -1;
        }
    }

    private synchronized void stopSpeedLoop() {
        if (speedTask != null) {
            speedTask.cancel(true);
            speedTask = null;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private synchronized void startSpeedLoop() {
        if (!needsSpeedLoop()) return;
        if (scheduler == null || scheduler.isShutdown()) return;
        if (speedTask != null && !speedTask.isCancelled()) return;
        lastRxBytes = TrafficStats.getTotalRxBytes();
        lastTxBytes = TrafficStats.getTotalTxBytes();
        lastTrafficMs = SystemClock.elapsedRealtime();
        speedSamples = 0;
        speedIdx = 0;

        speedTask = scheduler.scheduleAtFixedRate(() -> {
            try {
                if (!needsSpeedLoop()) {
                    syncSpeedLoop();
                    return;
                }

                long now = SystemClock.elapsedRealtime();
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

                // Rolling window for notification speed (user selects Instant / 2s / 3s avg)
                rxWindow[speedIdx] = instRx;
                txWindow[speedIdx] = instTx;
                speedIdx = (speedIdx + 1) % 3;
                if (speedSamples < 3) speedSamples++;

                int avgSec = Prefs.getNotifSpeedAvgSec(this);
                int wantN = Math.min(speedSamples, avgSec);
                long rxSum = 0, txSum = 0;
                for (int k = 0; k < wantN; k++) {
                    int pos = (speedIdx - 1 - k + 3) % 3;
                    rxSum += rxWindow[pos];
                    txSum += txWindow[pos];
                }
                currentRxBps = wantN > 0 ? (rxSum / wantN) : 0;
                currentTxBps = wantN > 0 ? (txSum / wantN) : 0;

                if (LiveState.hasUiListeners()) {
                    LiveState.updateSpeedOnly(currentRxBps, currentTxBps, cachedTransport);
                }
                if (Prefs.isSpeedEnabled(this) && (currentRxBps != lastNotifiedRxBps || currentTxBps != lastNotifiedTxBps || speedSamples <= 1)) {
                    updateNotification(LiveState.getLatest(), false);
                }
            } catch (Throwable ignored) {}
        }, 1, 1, TimeUnit.SECONDS);
    }

    /**
     * Full reset + snappy 3-stage tapered warmup:
     *  - Stage 1 (0..3s):   Calculating 3..2..1, 6 probes @ 2/sec (every 500ms)
     *  - Stage 2 (3..10s):  Normalising (7s), unlocks live numbers, 7 probes @ 1/sec
     *  - Stage 3 (10..25s): Silent settling bridge (3 probes @ every 5s) when user interval > 5s
     *  - Stage 4 (25s+):    Steady state @ user's Wi-Fi (10s) / Mobile 4G/5G (15s) interval
     */
    private synchronized void startWarmupCycle() {
        cancelProbeSchedule();
        steadyProbeInFlight.set(false);

        if (!hasActiveInternetNetwork()) {
            enterNoNetworkStandby();
            return;
        }
        noNetworkStandby = false;
        LiveState.setNoNetwork(false);

        consecutiveFailures = 0;
        consecutiveSuccesses = 0;
        wasInOutage = false;
        adaptiveFastMode = false;

        final long gen = prober.resetWindow();
        OutageAlertManager.reset(this);
        stopOutageWatch();
        LiveState.resetMetricsKeepChart();
        LiveState.setWarmup(LiveState.PHASE_CALCULATING, 3);
        updateNotification(null, true);

        // Countdown ticks: 2, 1 at t = 1s, 2s
        for (int s = 1; s <= 2; s++) {
            final int rem = 3 - s;
            probeSchedule.add(scheduler.schedule(() -> {
                if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
                LiveState.setWarmup(LiveState.PHASE_CALCULATING, rem);
                updateNotification(LiveState.getLatest(), true);
            }, s, TimeUnit.SECONDS));
        }

        // Stage 1: 6 probes in 3s at 2/sec (every 500ms: 0ms, 500ms, ..., 2500ms)
        for (int i = 0; i < 6; i++) {
            probeSchedule.add(scheduler.schedule(() -> {
                if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
                dispatchAsyncProbe(gen, true);
            }, i * 500L, TimeUnit.MILLISECONDS));
        }

        // Transition at t = 3s -> Normalising (preliminary numbers unlocked)
        probeSchedule.add(scheduler.schedule(() -> {
            if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
            LiveState.setWarmup(LiveState.PHASE_NORMALISING, 0);
            updateNotification(LiveState.getLatest(), true);
        }, 3000L, TimeUnit.MILLISECONDS));

        // Stage 2: 7 probes in 7s at 1/sec (t = 3s, 4s, ..., 9s)
        for (int i = 0; i < 7; i++) {
            probeSchedule.add(scheduler.schedule(() -> {
                if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
                dispatchAsyncProbe(gen, false);
            }, 3000L + (i * 1000L), TimeUnit.MILLISECONDS));
        }

        // Transition at t = 10s -> Clear Normalising tag (silent 15s taper if interval > 5s)
        probeSchedule.add(scheduler.schedule(() -> {
            if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
            LiveState.setWarmup(LiveState.PHASE_IDLE, 0);
            updateNotification(LiveState.getLatest(), true);
            if (!screenOn && Prefs.SCREEN_OFF_OFF.equals(Prefs.getEffectiveScreenOffMode(this))) {
                screenOffPaused = true;
                needsRefreshOnScreenOn = true;
                return;
            }
            int userInt = getTransportIntervalSec();
            if (screenOn && userInt > 5) {
                // Stage 3 (silent, 15s): 3 probes every 5s (t = 15s, 20s, 25s), then steady loop
                for (int k = 1; k <= 3; k++) {
                    probeSchedule.add(scheduler.schedule(() -> {
                        if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
                        dispatchAsyncProbe(gen, false);
                    }, k * 5000L, TimeUnit.MILLISECONDS));
                }
                probeSchedule.add(scheduler.schedule(() -> {
                    if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
                    if (!screenOn && Prefs.SCREEN_OFF_OFF.equals(Prefs.getEffectiveScreenOffMode(this))) {
                        screenOffPaused = true;
                        needsRefreshOnScreenOn = true;
                        return;
                    }
                    startSteadyLoop(gen, getActiveSteadyIntervalSec());
                }, 15000L, TimeUnit.MILLISECONDS));
            } else {
                startSteadyLoop(gen, getActiveSteadyIntervalSec());
            }
        }, 10000L, TimeUnit.MILLISECONDS));
    }

    /**
     * Handshake-aware warmup for VPN transitions:
     * Waits lightly (every 1.5s, up to ~20s) for the first healthy tunnel probe so slow
     * VPN handshakes do not poison the 20-sample rolling window with failures, then runs
     * a crisp 5-second mini-warmup (1 probe/sec) before entering the steady loop.
     */
    private synchronized void startVpnHandshakeWarmup() {
        cancelProbeSchedule();
        steadyProbeInFlight.set(false);

        if (!hasActiveInternetNetwork()) {
            enterNoNetworkStandby();
            return;
        }
        noNetworkStandby = false;
        LiveState.setNoNetwork(false);
        consecutiveFailures = 0;
        consecutiveSuccesses = 0;
        wasInOutage = false;
        adaptiveFastMode = false;

        final long gen = prober.resetWindow();
        OutageAlertManager.reset(this);
        stopOutageWatch();
        LiveState.resetMetricsKeepChart();
        LiveState.setWarmup(LiveState.PHASE_CALCULATING, 3);
        updateNotification(null, true);

        if (probePool == null || probePool.isShutdown()) return;
        probePool.execute(() -> {
            final int maxAttempts = 13; // ~20s max wait for slow VPN handshake
            for (int attempt = 0; attempt < maxAttempts; attempt++) {
                if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
                if (!hasActiveInternetNetwork()) {
                    enterNoNetworkStandby();
                    return;
                }
                String target = Prefs.getTarget(this);
                String mode = Prefs.getMode(this);
                ProbeResult res = prober.probe(this, target, mode, currentRxBps, currentTxBps, false, gen, cachedTransport);
                if (res == null || paused || noNetworkStandby || prober.getGeneration() != gen) return;
                boolean ok = isProbeHealthy(res);
                if (ok) {
                    // Discard any handshake-wait failures and run a clean 5s mini-warmup
                    startRecoveryBurst(5);
                    return;
                }
                if (attempt >= 2) {
                    // After ~3s of waiting, surface live connecting/0% state while still waiting
                    LiveState.setWarmup(LiveState.PHASE_NORMALISING, 0);
                    LiveState.pushProbe(res);
                    updateNotification(res, false);
                }
                try {
                    Thread.sleep(1500L);
                } catch (InterruptedException ie) {
                    return;
                }
            }
            if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
            wasInOutage = true;
            adaptiveFastMode = true;
            LiveState.setWarmup(LiveState.PHASE_IDLE, 0);
            startSteadyLoop(gen, getActiveSteadyIntervalSec());
        });
    }

    /**
     * Soft-resets outage samples while preserving chart history, then fires a short
     * 1-probe/sec recovery burst so the Health Score snaps quickly to live quality.
     */
    private synchronized void startRecoveryBurst(final int burstProbes) {
        cancelProbeSchedule();
        steadyProbeInFlight.set(false);
        if (!hasActiveInternetNetwork()) {
            enterNoNetworkStandby();
            return;
        }
        consecutiveFailures = 0;
        consecutiveSuccesses = 0;
        wasInOutage = false;
        adaptiveFastMode = false;

        final long gen = prober.resetWindow();
        LiveState.resetMetricsKeepChart();
        LiveState.setWarmup(LiveState.PHASE_NORMALISING, 0);

        int count = Math.max(3, burstProbes);
        for (int i = 0; i < count; i++) {
            probeSchedule.add(scheduler.schedule(() -> {
                if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
                dispatchAsyncProbe(gen, false);
            }, i * 1000L, TimeUnit.MILLISECONDS));
        }
        probeSchedule.add(scheduler.schedule(() -> {
            if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
            LiveState.setWarmup(LiveState.PHASE_IDLE, 0);
            updateNotification(LiveState.getLatest(), true);
            startSteadyLoop(gen, getActiveSteadyIntervalSec());
        }, count * 1000L, TimeUnit.MILLISECONDS));
    }

    private static boolean isProbeHealthy(ProbeResult res) {
        return res != null && res.qualityScore > 0 && res.tcpSuccess && (!res.realAttempted || res.realSuccess);
    }

    private synchronized void startSteadyLoop(final long gen, final int intervalSec) {
        scheduleNextSteadyProbe(gen, Math.max(2, intervalSec));
    }

    private synchronized void scheduleNextSteadyProbe(final long gen, final int baseIntervalSec) {
        if (paused || noNetworkStandby || scheduler == null || scheduler.isShutdown() || prober.getGeneration() != gen) {
            return;
        }
        long delayMs = (adaptiveFastMode && screenOn)
                ? 2500L
                : (Math.max(2, baseIntervalSec) * 1000L);
        probeSchedule.add(scheduler.schedule(() -> {
            if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
            if (!steadyProbeInFlight.compareAndSet(false, true)) {
                scheduleNextSteadyProbe(gen, getActiveSteadyIntervalSec());
                return;
            }
            try {
                runProbeSync(gen, false);
            } finally {
                steadyProbeInFlight.set(false);
            }
            if (!paused && !noNetworkStandby && prober.getGeneration() == gen) {
                scheduleNextSteadyProbe(gen, getActiveSteadyIntervalSec());
            }
        }, delayMs, TimeUnit.MILLISECONDS));
    }

    private void dispatchAsyncProbe(final long gen, final boolean fastBurst) {
        if (probePool == null || probePool.isShutdown()) return;
        probePool.execute(() -> runProbeSync(gen, fastBurst));
    }

    private void runProbeSync(final long gen, final boolean fastBurst) {
        try {
            if (paused || noNetworkStandby || prober.getGeneration() != gen) return;
            if (!hasActiveInternetNetwork()) {
                enterNoNetworkStandby();
                return;
            }
            String target = Prefs.getTarget(this);
            String mode = Prefs.getMode(this);
            ProbeResult res = prober.probe(this, target, mode, currentRxBps, currentTxBps, fastBurst, gen, cachedTransport);
            if (res == null || paused || noNetworkStandby || prober.getGeneration() != gen) return;
            if (LiveState.getWarmupPhase() == LiveState.PHASE_IDLE) {
                String delta = BaselineStore.checkPassiveDelta(this, res);
                if (delta != null && !delta.isEmpty()) {
                    res = res.withBaselineDelta(delta);
                }
                BaselineStore.recordProbeSample(this, res);
            }
            LiveState.pushProbe(res);
            SessionRecorder.recordSample(res);
            boolean steadyPhase = LiveState.getWarmupPhase() == LiveState.PHASE_IDLE;
            boolean connectedNet = hasActiveInternetNetwork();
            boolean activeProbing = !paused && !screenOffPaused && !noNetworkStandby && LiveState.isRunning();
            OutageAlertManager.evaluate(this, res.qualityScore, activeProbing, connectedNet, steadyPhase);
            syncOutageWatch();
            if (LiveState.getWarmupPhase() != LiveState.PHASE_CALCULATING) {
                updateNotification(res, false);
            }
            // Adaptive incident probing & flapping-safe recovery boost (steady state only)
            if (LiveState.getWarmupPhase() == LiveState.PHASE_IDLE) {
                boolean ok = isProbeHealthy(res);
                if (!ok) {
                    consecutiveFailures++;
                    consecutiveSuccesses = 0;
                    if (consecutiveFailures >= 3 || res.qualityScore == 0) {
                        wasInOutage = true;
                    }
                    adaptiveFastMode = true;
                } else {
                    consecutiveSuccesses++;
                    if (wasInOutage && consecutiveSuccesses >= 2) {
                        startRecoveryBurst(4);
                        return;
                    }
                    if (consecutiveSuccesses >= 2) {
                        consecutiveFailures = 0;
                        adaptiveFastMode = false;
                    }
                }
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
        if (netRefreshTask != null) {
            netRefreshTask.cancel(false);
            netRefreshTask = null;
        }
        stopOutageWatch();
        stopSpeedLoop();
    }

    private synchronized void syncOutageWatch() {
        if (!OutageAlertManager.hasPendingOutage() || paused || screenOffPaused || noNetworkStandby || !LiveState.isRunning()) {
            stopOutageWatch();
            return;
        }
        if (outageWatchTask != null && !outageWatchTask.isCancelled()) return;
        if (scheduler == null || scheduler.isShutdown()) return;
        outageWatchTask = scheduler.scheduleAtFixedRate(() -> {
            try {
                boolean active = !paused && !screenOffPaused && !noNetworkStandby && LiveState.isRunning();
                boolean steady = LiveState.getWarmupPhase() == LiveState.PHASE_IDLE;
                boolean connected = hasActiveInternetNetwork();
                OutageAlertManager.tick(this, active, connected, steady);
                if (!OutageAlertManager.hasPendingOutage()) {
                    stopOutageWatch();
                }
            } catch (Throwable ignored) {}
        }, 2L, 2L, TimeUnit.SECONDS);
    }

    private synchronized void stopOutageWatch() {
        if (outageWatchTask != null) {
            outageWatchTask.cancel(false);
            outageWatchTask = null;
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
            if (!force && pendingNotifSig.equals(lastNotifSig)) {
                lastNotifiedRxBps = currentRxBps;
                lastNotifiedTxBps = currentTxBps;
                return;
            }
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, n);
                lastNotifSig = pendingNotifSig;
                lastNotifyMs = now;
                lastNotifiedRxBps = currentRxBps;
                lastNotifiedTxBps = currentTxBps;
            }
        } catch (Throwable ignored) {}
    }

    private static CharSequence mono(String s) {
        SpannableString ss = new SpannableString(s);
        ss.setSpan(new TypefaceSpan("monospace"), 0, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return ss;
    }

    private Notification buildNotification(ProbeResult res) {
        if (cachedContentPi == null) {
            initPendingIntents();
        }
        PendingIntent contentPi = cachedContentPi;
        PendingIntent recordPi = cachedRecordPi;
        PendingIntent refreshPi = cachedRefreshPi;
        PendingIntent pausePi = cachedPausePi;

        boolean isPro = Prefs.isProMode(this);
        boolean isRec = SessionRecorder.isRecording();

        String speedSuffix;
        if (!isPro) {
            speedSuffix = Prefs.isSpeedEnabled(this)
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
            titleStr = "⏸ --%";
            line2Str = "Paused";
        } else if (noNetworkStandby) {
            titleStr = "⚪ No Internet";
            line2Str = "Waiting for network…";
            accentColor = 0xFF64748B;
        } else if (phase == LiveState.PHASE_CALCULATING) {
            int showSec = Math.max(1, calcSec);
            titleStr = "⚪ --%" + speedSuffix;
            line2Str = "Calculating " + showSec + "...";
        } else if (res == null) {
            titleStr = "⚪ --%" + speedSuffix;
            line2Str = "Calculating...";
        } else {
            int mAvg = Prefs.getNotifMetricAvgCount(this);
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

        if (isRec) {
            titleStr = titleStr + " 🔴REC";
        }

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        Icon smallIcon = buildStatusBarIcon(res, phase, calcSec);
        pendingNotifSig = titleStr + "|" + (line2Str != null ? line2Str : "") + "|" + lastIconKey
                + "|" + paused + "|" + noNetworkStandby + "|" + isPro + "|" + isRec;

        b.setSmallIcon(smallIcon)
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

        // Action buttons only in Advanced Mode: Record | Refresh | Pause (Exit stays inside the app)
        if (isPro) {
            b.addAction(new Notification.Action.Builder(null, isRec ? "Stop Rec" : "Record", recordPi).build())
                    .addAction(new Notification.Action.Builder(null, "Refresh", refreshPi).build())
                    .addAction(new Notification.Action.Builder(null, paused ? "Resume" : "Pause", pausePi).build());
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
        } else if (noNetworkStandby) {
            top = "OFF";
            sub = "NET";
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
                int mAvg = Prefs.getNotifMetricAvgCount(this);
                int iconTcp = res.notifTcpMs(mAvg);
                int iconRd = res.notifRealMs(mAvg);
                int iconScore = res.notifScore(mAvg);

                String mode = Prefs.getIconMode(this);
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
