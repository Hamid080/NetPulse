package com.netpulse.monitor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Monitors the Link Health score and triggers a persistent high-priority alert with
 * NetPulse's universal built-in error sound (R.raw.outage_error via AudioTrack, no buzz,
 * no system ringtone/notification sound) when the score stays at or below the configured
 * threshold (<5%, <4%, <3%, <2%, or 0%) for the configured duration (Instant, 30s, 1m, 2m).
 *
 * Defaults: 0% (hitting zero) for 1m (60s), ON.
 * Skips paused monitoring, warmup/calculating/normalising phases, and "No Network" / Airplane mode.
 * Dismissing via "Stop Alert" silences the current outage until the score recovers above threshold.
 */
public final class OutageAlertManager {

    public static final String ALERT_CHANNEL_ID = "netpulse_outage_alert_v2";
    private static final String LEGACY_CHANNEL_ID = "netpulse_outage_alert_v1";
    public static final int ALERT_NOTIF_ID = 1002;
    private static final long TEST_AUTO_STOP_MS = 6_000L;

    public interface StateListener {
        void onOutageAlertStateChanged(boolean active, boolean isTest, int score);
    }

    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<StateListener> LISTENERS = new CopyOnWriteArrayList<>();

    private static long outageStartElapsedMs = 0L;
    private static int lastLowScore = -1;
    private static int lastObservedScore = -1;
    private static boolean alertActive = false;
    private static boolean isTestAlert = false;
    private static boolean suppressedForCurrentOutage = false;

    private static AudioTrack activeTrack = null;
    private static Runnable testAutoStopTask = null;
    private static volatile WavPcm cachedPcm = null;

    private static final class WavPcm {
        final int sampleRate;
        final int channels;
        final int bitsPerSample;
        final byte[] pcmBytes;

        WavPcm(int sampleRate, int channels, int bitsPerSample, byte[] pcmBytes) {
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.bitsPerSample = bitsPerSample;
            this.pcmBytes = pcmBytes;
        }
    }

    private OutageAlertManager() {}

    public static void addStateListener(StateListener listener) {
        if (listener == null) return;
        LISTENERS.addIfAbsent(listener);
        boolean active;
        boolean test;
        int score;
        synchronized (LOCK) {
            active = alertActive;
            test = isTestAlert;
            score = lastLowScore >= 0 ? lastLowScore : 0;
        }
        listener.onOutageAlertStateChanged(active, test, score);
    }

    public static void removeStateListener(StateListener listener) {
        if (listener != null) LISTENERS.remove(listener);
    }

    public static boolean isAlertActive() {
        synchronized (LOCK) {
            return alertActive;
        }
    }

    public static boolean isTestAlertActive() {
        synchronized (LOCK) {
            return alertActive && isTestAlert;
        }
    }

    /** True when a valid probe score satisfies the configured threshold rule. */
    public static boolean isScoreAtOrBelowThreshold(int score, int threshold) {
        if (score < 0) return false;
        if (threshold <= 0) return score == 0;
        return score < threshold;
    }

    public static String formatThresholdLabel(int threshold) {
        return threshold <= 0 ? "0%" : ("<" + threshold + "%");
    }

    public static String formatDurationLabel(int durationSec) {
        if (durationSec <= 0) return "Instant";
        if (durationSec == 30) return "30s";
        if (durationSec == 60) return "1m";
        if (durationSec == 120) return "2m";
        return durationSec + "s";
    }

    public static String formatRuleSummary(int threshold, int durationSec) {
        String th = formatThresholdLabel(threshold);
        if (durationSec <= 0) {
            return th + " instant";
        }
        return th + " for " + formatDurationLabel(durationSec);
    }

    public static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            try { nm.deleteNotificationChannel(LEGACY_CHANNEL_ID); } catch (Throwable ignored) {}
            NotificationChannel ch = new NotificationChannel(
                    ALERT_CHANNEL_ID,
                    "NetPulse Outage Alerts",
                    NotificationManager.IMPORTANCE_HIGH
            );
            ch.setDescription("Silent visual alerts for NetPulse's built-in outage error sound (no vibration or system sound)");
            ch.enableLights(true);
            ch.enableVibration(false);
            ch.setVibrationPattern(null);
            ch.setSound(null, null);
            nm.createNotificationChannel(ch);
        }
    }

    /**
     * Evaluates a live probe score. Safe to call from any background thread.
     */
    public static void evaluate(Context ctx, int score, boolean activeProbing, boolean connectedNetwork, boolean steadyPhase) {
        boolean notify = false;
        boolean nActive = false, nTest = false;
        int nScore = 0;

        synchronized (LOCK) {
            if (!Prefs.isOutageAlertEnabled(ctx)) {
                boolean wasActive = alertActive;
                resetLocked(ctx, true);
                if (wasActive) { notify = true; nActive = false; nTest = false; nScore = 0; }
            } else if (!activeProbing || !connectedNetwork || !steadyPhase) {
                lastObservedScore = -1;
                boolean wasActive = alertActive && !isTestAlert;
                resetLocked(ctx, !isTestAlert);
                if (wasActive) { notify = true; nActive = false; nTest = false; nScore = 0; }
            } else if (score >= 0) {
                lastObservedScore = score;
                int threshold = Prefs.getOutageAlertThreshold(ctx);
                if (!isScoreAtOrBelowThreshold(score, threshold)) {
                    // Recovered above threshold
                    boolean wasActive = alertActive && !isTestAlert;
                    outageStartElapsedMs = 0L;
                    lastLowScore = -1;
                    suppressedForCurrentOutage = false;
                    if (wasActive) {
                        stopAlertOutputLocked(ctx);
                        notify = true;
                        nActive = false;
                        nTest = false;
                        nScore = 0;
                    }
                } else {
                    long now = SystemClock.elapsedRealtime();
                    int prevLow = lastLowScore;
                    lastLowScore = score;
                    if (outageStartElapsedMs == 0L) {
                        outageStartElapsedMs = now;
                    }
                    if (alertActive && !isTestAlert && prevLow != score) {
                        postAlertNotification(ctx, false, score, threshold, Prefs.getOutageAlertDurationSec(ctx));
                        notify = true;
                        nActive = true;
                        nTest = false;
                        nScore = score;
                    } else if (maybeFireLocked(ctx, now)) {
                        notify = true;
                        nActive = alertActive;
                        nTest = isTestAlert;
                        nScore = Math.max(0, lastLowScore);
                    }
                }
            }
        }

        if (notify) notifyListeners(nActive, nTest, nScore);
    }

    /**
     * Timer-driven tick so 10-30s probe intervals still fire promptly at 30s / 1m / 2m.
     */
    public static void tick(Context ctx, boolean activeProbing, boolean connectedNetwork, boolean steadyPhase) {
        boolean notify = false;
        boolean nActive = false, nTest = false;
        int nScore = 0;

        synchronized (LOCK) {
            if (!Prefs.isOutageAlertEnabled(ctx)) {
                boolean wasActive = alertActive;
                resetLocked(ctx, true);
                if (wasActive) { notify = true; }
            } else if (!activeProbing || !connectedNetwork || !steadyPhase) {
                lastObservedScore = -1;
                boolean wasActive = alertActive && !isTestAlert;
                resetLocked(ctx, !isTestAlert);
                if (wasActive) { notify = true; }
            } else if (outageStartElapsedMs > 0L) {
                if (maybeFireLocked(ctx, SystemClock.elapsedRealtime())) {
                    notify = true;
                    nActive = alertActive;
                    nTest = isTestAlert;
                    nScore = Math.max(0, lastLowScore);
                }
            }
        }

        if (notify) notifyListeners(nActive, nTest, nScore);
    }

    public static boolean hasPendingOutage() {
        synchronized (LOCK) {
            return outageStartElapsedMs > 0L && !alertActive && !suppressedForCurrentOutage;
        }
    }

    public static void triggerTestAlert(Context ctx) {
        int score;
        synchronized (LOCK) {
            stopAlertOutputLocked(ctx);
            isTestAlert = true;
            alertActive = true;
            score = lastLowScore >= 0 ? lastLowScore : 0;
            int threshold = Prefs.getOutageAlertThreshold(ctx);
            int durationSec = Prefs.getOutageAlertDurationSec(ctx);
            startAlertOutputLocked(ctx, true, score, threshold, durationSec);
            testAutoStopTask = () -> {
                boolean stopped = false;
                synchronized (LOCK) {
                    if (isTestAlert) {
                        stopAlertOutputLocked(ctx);
                        stopped = true;
                    }
                }
                if (stopped) notifyListeners(false, false, 0);
            };
            MAIN.postDelayed(testAutoStopTask, TEST_AUTO_STOP_MS);
        }
        notifyListeners(true, true, score);
    }

    public static void stopAlertByUser(Context ctx) {
        boolean wasActive;
        synchronized (LOCK) {
            wasActive = alertActive;
            boolean wasTest = isTestAlert;
            stopAlertOutputLocked(ctx);
            if (!wasTest && outageStartElapsedMs > 0L) {
                suppressedForCurrentOutage = true;
            }
        }
        if (wasActive) notifyListeners(false, false, 0);
    }

    public static void onSettingsChanged(Context ctx) {
        boolean notify = false;
        boolean nActive = false, nTest = false;
        int nScore = 0;

        synchronized (LOCK) {
            if (!Prefs.isOutageAlertEnabled(ctx)) {
                boolean wasActive = alertActive;
                stopAlertOutputLocked(ctx);
                outageStartElapsedMs = 0L;
                lastLowScore = -1;
                suppressedForCurrentOutage = false;
                if (wasActive) notify = true;
            } else {
                int threshold = Prefs.getOutageAlertThreshold(ctx);
                int durationSec = Prefs.getOutageAlertDurationSec(ctx);
                if (isTestAlert && alertActive) {
                    postAlertNotification(ctx, true, Math.max(0, lastLowScore), threshold, durationSec);
                    notify = true;
                    nActive = true;
                    nTest = true;
                    nScore = Math.max(0, lastLowScore);
                } else {
                    if (lastObservedScore >= 0 && !isScoreAtOrBelowThreshold(lastObservedScore, threshold)) {
                        boolean wasActive = alertActive;
                        outageStartElapsedMs = 0L;
                        lastLowScore = -1;
                        suppressedForCurrentOutage = false;
                        if (wasActive) {
                            stopAlertOutputLocked(ctx);
                            notify = true;
                        }
                    } else if (alertActive) {
                        postAlertNotification(ctx, false, Math.max(0, lastLowScore), threshold, durationSec);
                        notify = true;
                        nActive = true;
                        nTest = false;
                        nScore = Math.max(0, lastLowScore);
                    } else if (outageStartElapsedMs > 0L && maybeFireLocked(ctx, SystemClock.elapsedRealtime())) {
                        notify = true;
                        nActive = alertActive;
                        nTest = isTestAlert;
                        nScore = Math.max(0, lastLowScore);
                    }
                }
            }
        }

        if (notify) notifyListeners(nActive, nTest, nScore);
    }

    public static void reset(Context ctx) {
        boolean wasActive;
        synchronized (LOCK) {
            wasActive = alertActive;
            lastObservedScore = -1;
            resetLocked(ctx, true);
        }
        if (wasActive) notifyListeners(false, false, 0);
    }

    private static void resetLocked(Context ctx, boolean stopActiveAlert) {
        outageStartElapsedMs = 0L;
        lastLowScore = -1;
        suppressedForCurrentOutage = false;
        if (stopActiveAlert && alertActive) {
            stopAlertOutputLocked(ctx);
        }
    }

    private static boolean maybeFireLocked(Context ctx, long nowElapsedMs) {
        if (alertActive || suppressedForCurrentOutage || outageStartElapsedMs <= 0L) return false;
        int threshold = Prefs.getOutageAlertThreshold(ctx);
        int durationSec = Prefs.getOutageAlertDurationSec(ctx);
        long triggerMs = Math.max(0L, durationSec) * 1000L;
        if ((nowElapsedMs - outageStartElapsedMs) >= triggerMs) {
            isTestAlert = false;
            alertActive = true;
            startAlertOutputLocked(ctx, false, Math.max(0, lastLowScore), threshold, durationSec);
            return true;
        }
        return false;
    }

    private static void startAlertOutputLocked(Context ctx, boolean testMode, int score, int threshold, int durationSec) {
        ensureChannel(ctx);
        startErrorSoundLocked(ctx);
        postAlertNotification(ctx, testMode, score, threshold, durationSec);
    }

    private static void stopAlertOutputLocked(Context ctx) {
        alertActive = false;
        isTestAlert = false;

        if (testAutoStopTask != null) {
            MAIN.removeCallbacks(testAutoStopTask);
            testAutoStopTask = null;
        }
        if (activeTrack != null) {
            AudioTrack tr = activeTrack;
            activeTrack = null;
            try { tr.stop(); } catch (Throwable ignored) {}
            try { tr.release(); } catch (Throwable ignored) {}
        }
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(ALERT_NOTIF_ID);
        } catch (Throwable ignored) {}
    }

    private static void startErrorSoundLocked(Context ctx) {
        AudioTrack track = null;
        try {
            WavPcm pcm = loadOutagePcm(ctx.getApplicationContext());
            if (pcm == null || pcm.pcmBytes.length < 4 || pcm.bitsPerSample != 16 || pcm.channels != 1) {
                return;
            }
            int bytesPerFrame = pcm.channels * (pcm.bitsPerSample / 8);
            int frameCount = pcm.pcmBytes.length / bytesPerFrame;
            if (frameCount <= 0) return;

            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(pcm.sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build();

            int bufBytes = frameCount * bytesPerFrame;
            track = new AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufBytes)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build();

            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                track.release();
                return;
            }

            int totalWritten = 0;
            while (totalWritten < bufBytes) {
                int w = track.write(pcm.pcmBytes, totalWritten, bufBytes - totalWritten);
                if (w <= 0) break;
                totalWritten += w;
            }
            int writtenFrames = totalWritten / bytesPerFrame;
            if (writtenFrames <= 0) {
                track.release();
                return;
            }
            track.setLoopPoints(0, writtenFrames, -1);
            track.play();
            activeTrack = track;
            track = null;
        } catch (Throwable ignored) {
            if (track != null) {
                try { track.release(); } catch (Throwable ignore2) {}
            }
        }
    }

    private static WavPcm loadOutagePcm(Context ctx) {
        WavPcm local = cachedPcm;
        if (local != null) return local;
        try (InputStream in = ctx.getResources().openRawResource(R.raw.outage_error)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(65536);
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) {
                bos.write(buf, 0, n);
            }
            WavPcm parsed = parseWavPcm(bos.toByteArray());
            if (parsed != null) cachedPcm = parsed;
            return parsed;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static WavPcm parseWavPcm(byte[] wav) {
        if (wav == null || wav.length < 44) return null;
        if (wav[0] != 'R' || wav[1] != 'I' || wav[2] != 'F' || wav[3] != 'F') return null;
        if (wav[8] != 'W' || wav[9] != 'A' || wav[10] != 'V' || wav[11] != 'E') return null;

        int pos = 12;
        int audioFormat = -1;
        int channels = 0;
        int sampleRate = 0;
        int bitsPerSample = 0;
        byte[] data = null;

        while (pos + 8 <= wav.length) {
            int c0 = wav[pos], c1 = wav[pos + 1], c2 = wav[pos + 2], c3 = wav[pos + 3];
            int chunkSize = readLeInt(wav, pos + 4);
            pos += 8;
            if (chunkSize < 0 || chunkSize > wav.length - pos) break;

            if (c0 == 'f' && c1 == 'm' && c2 == 't' && c3 == ' ' && chunkSize >= 16) {
                audioFormat = readLeShort(wav, pos);
                channels = readLeShort(wav, pos + 2);
                sampleRate = readLeInt(wav, pos + 4);
                bitsPerSample = readLeShort(wav, pos + 14);
            } else if (c0 == 'd' && c1 == 'a' && c2 == 't' && c3 == 'a') {
                data = new byte[chunkSize];
                System.arraycopy(wav, pos, data, 0, chunkSize);
                if (audioFormat != -1) break;
            }
            int nextStep = chunkSize + (chunkSize & 1);
            if (nextStep < 0 || nextStep > wav.length - pos) break;
            pos += nextStep;
        }

        if (audioFormat != 1 || channels <= 0 || sampleRate <= 0 || bitsPerSample <= 0 || data == null) {
            return null;
        }
        return new WavPcm(sampleRate, channels, bitsPerSample, data);
    }

    private static int readLeShort(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static int readLeInt(byte[] b, int off) {
        return (b[off] & 0xFF)
                | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16)
                | ((b[off + 3] & 0xFF) << 24);
    }

    private static void postAlertNotification(Context ctx, boolean testMode, int score, int threshold, int durationSec) {
        try {
            Intent openIntent = new Intent(ctx, MainActivity.class);
            openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent openPi = PendingIntent.getActivity(
                    ctx, 20, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            Intent stopIntent = new Intent(ctx, OutageAlertReceiver.class).setAction(OutageAlertReceiver.ACTION_STOP_ALERT);
            PendingIntent stopPi = PendingIntent.getBroadcast(
                    ctx, 21, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            String rule = formatRuleSummary(threshold, durationSec);
            String title = testMode
                    ? "NetPulse Outage Alert (Test)"
                    : "NetPulse Outage Alert — " + score + "% Link Health";
            String body = testMode
                    ? "Playing universal in-app error sound (" + rule + "). Tap Stop Alert to silence."
                    : "Link Health hit " + rule + ". Tap Stop Alert to silence or wait for recovery.";

            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(ctx, ALERT_CHANNEL_ID)
                    : new Notification.Builder(ctx);

            b.setSmallIcon(R.drawable.ic_stat_pulse)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setPriority(Notification.PRIORITY_MAX)
                    .setDefaults(0)
                    .setOnlyAlertOnce(true)
                    .setOngoing(false)
                    .setAutoCancel(false)
                    .setDeleteIntent(stopPi)
                    .setContentIntent(openPi)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .addAction(new Notification.Action.Builder(null, "Stop Alert", stopPi).build());

            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(ALERT_NOTIF_ID, b.build());
            }
        } catch (Throwable ignored) {}
    }

    private static void notifyListeners(boolean active, boolean test, int score) {
        MAIN.post(() -> {
            for (StateListener l : LISTENERS) {
                try {
                    l.onOutageAlertStateChanged(active, test, score);
                } catch (Throwable ignored) {}
            }
        });
    }
}
