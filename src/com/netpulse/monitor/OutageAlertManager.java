package com.netpulse.monitor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

/**
 * Monitors the default Link Health score and triggers a persistent high-priority alert
 * (Buzz, loud ALARM-stream Sound, or Both) when it stays under 5% (0-4%) continuously for
 * 30 seconds during active probing on a connected network.
 *
 * Skips paused monitoring, warmup/calculating phases, and true "No Network" / Airplane mode.
 * Dismissing via "Stop Alert" silences the current outage immediately until score recovers >= 5%.
 */
public final class OutageAlertManager {

    public static final String ALERT_CHANNEL_ID = "netpulse_outage_alert_v1";
    public static final int ALERT_NOTIF_ID = 1002;
    public static final long TRIGGER_DURATION_MS = 30_000L;
    public static final int SCORE_THRESHOLD_EXCLUSIVE = 5; // triggers on 0..4%
    private static final long TEST_AUTO_STOP_MS = 6_000L;

    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static long outageStartElapsedMs = 0L;
    private static int lastLowScore = -1;
    private static boolean alertActive = false;
    private static boolean isTestAlert = false;
    private static boolean suppressedForCurrentOutage = false;

    private static Vibrator activeVibrator = null;
    private static Ringtone activeRingtone = null;
    private static ToneGenerator activeTone = null;
    private static Runnable toneLoopTask = null;
    private static Runnable testAutoStopTask = null;

    private OutageAlertManager() {}

    public static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    ALERT_CHANNEL_ID,
                    "NetPulse Outage Alerts",
                    NotificationManager.IMPORTANCE_HIGH
            );
            ch.setDescription("High-priority alerts when Link Health stays under 5% for 30 seconds");
            ch.enableLights(true);
            ch.enableVibration(false); // handled directly by selected BUZZ / SOUND / BOTH mode
            ch.setSound(null, null);   // handled directly on ALARM stream so silent/vibrate still rings
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    /**
     * Evaluates a live probe score. Safe to call from any background thread.
     */
    public static void evaluate(Context ctx, int score, boolean activeProbing, boolean connectedNetwork, boolean steadyPhase) {
        synchronized (LOCK) {
            if (!Prefs.isOutageAlertEnabled(ctx)) {
                resetLocked(ctx, true);
                return;
            }
            if (!activeProbing || !connectedNetwork || !steadyPhase) {
                resetLocked(ctx, !isTestAlert);
                return;
            }
            if (score >= SCORE_THRESHOLD_EXCLUSIVE) {
                // Recovered above threshold (>= 5%)
                outageStartElapsedMs = 0L;
                lastLowScore = -1;
                suppressedForCurrentOutage = false;
                if (alertActive && !isTestAlert) {
                    stopAlertOutputLocked(ctx);
                }
                return;
            }
            if (score < 0) {
                return;
            }
            long now = SystemClock.elapsedRealtime();
            lastLowScore = score;
            if (outageStartElapsedMs == 0L) {
                outageStartElapsedMs = now;
            }
            maybeFireLocked(ctx, now);
        }
    }

    /**
     * Timer-driven tick so a 10-15s steady probe interval still fires promptly at 30 seconds.
     */
    public static void tick(Context ctx, boolean activeProbing, boolean connectedNetwork, boolean steadyPhase) {
        synchronized (LOCK) {
            if (!Prefs.isOutageAlertEnabled(ctx)) {
                resetLocked(ctx, true);
                return;
            }
            if (!activeProbing || !connectedNetwork || !steadyPhase) {
                resetLocked(ctx, !isTestAlert);
                return;
            }
            if (outageStartElapsedMs > 0L) {
                maybeFireLocked(ctx, SystemClock.elapsedRealtime());
            }
        }
    }

    public static boolean hasPendingOutage() {
        synchronized (LOCK) {
            return outageStartElapsedMs > 0L && !alertActive && !suppressedForCurrentOutage;
        }
    }

    public static void triggerTestAlert(Context ctx) {
        synchronized (LOCK) {
            stopAlertOutputLocked(ctx);
            isTestAlert = true;
            alertActive = true;
            startAlertOutputLocked(ctx, true, lastLowScore >= 0 ? lastLowScore : 0);
            testAutoStopTask = () -> {
                synchronized (LOCK) {
                    if (isTestAlert) {
                        stopAlertOutputLocked(ctx);
                    }
                }
            };
            MAIN.postDelayed(testAutoStopTask, TEST_AUTO_STOP_MS);
        }
    }

    public static void stopAlertByUser(Context ctx) {
        synchronized (LOCK) {
            boolean wasTest = isTestAlert;
            stopAlertOutputLocked(ctx);
            if (!wasTest && outageStartElapsedMs > 0L) {
                suppressedForCurrentOutage = true;
            }
        }
    }

    public static void onSettingsChanged(Context ctx) {
        synchronized (LOCK) {
            if (!Prefs.isOutageAlertEnabled(ctx)) {
                stopAlertOutputLocked(ctx);
                outageStartElapsedMs = 0L;
                lastLowScore = -1;
                suppressedForCurrentOutage = false;
                return;
            }
            if (alertActive) {
                boolean wasTest = isTestAlert;
                int score = lastLowScore >= 0 ? lastLowScore : 0;
                stopAlertOutputLocked(ctx);
                isTestAlert = wasTest;
                alertActive = true;
                startAlertOutputLocked(ctx, wasTest, score);
                if (wasTest) {
                    testAutoStopTask = () -> {
                        synchronized (LOCK) {
                            if (isTestAlert) {
                                stopAlertOutputLocked(ctx);
                            }
                        }
                    };
                    MAIN.postDelayed(testAutoStopTask, TEST_AUTO_STOP_MS);
                }
            }
        }
    }

    public static void reset(Context ctx) {
        synchronized (LOCK) {
            resetLocked(ctx, true);
        }
    }

    private static void resetLocked(Context ctx, boolean stopActiveAlert) {
        outageStartElapsedMs = 0L;
        lastLowScore = -1;
        suppressedForCurrentOutage = false;
        if (stopActiveAlert && alertActive) {
            stopAlertOutputLocked(ctx);
        }
    }

    private static void maybeFireLocked(Context ctx, long nowElapsedMs) {
        if (alertActive || suppressedForCurrentOutage || outageStartElapsedMs <= 0L) return;
        if ((nowElapsedMs - outageStartElapsedMs) >= TRIGGER_DURATION_MS) {
            isTestAlert = false;
            alertActive = true;
            startAlertOutputLocked(ctx, false, Math.max(0, lastLowScore));
        }
    }

    private static void startAlertOutputLocked(Context ctx, boolean testMode, int score) {
        ensureChannel(ctx);
        String mode = Prefs.getOutageAlertMode(ctx);
        boolean doBuzz = Prefs.OUTAGE_MODE_BUZZ.equals(mode) || Prefs.OUTAGE_MODE_BOTH.equals(mode);
        boolean doSound = Prefs.OUTAGE_MODE_SOUND.equals(mode) || Prefs.OUTAGE_MODE_BOTH.equals(mode);

        if (doBuzz) {
            startVibrationLocked(ctx);
        }
        if (doSound) {
            startAlarmSoundLocked(ctx);
        }
        postAlertNotification(ctx, testMode, mode, score);
    }

    private static void stopAlertOutputLocked(Context ctx) {
        alertActive = false;
        isTestAlert = false;

        if (testAutoStopTask != null) {
            MAIN.removeCallbacks(testAutoStopTask);
            testAutoStopTask = null;
        }
        if (toneLoopTask != null) {
            MAIN.removeCallbacks(toneLoopTask);
            toneLoopTask = null;
        }
        if (activeVibrator != null) {
            try { activeVibrator.cancel(); } catch (Throwable ignored) {}
            activeVibrator = null;
        }
        if (activeRingtone != null) {
            try { activeRingtone.stop(); } catch (Throwable ignored) {}
            activeRingtone = null;
        }
        if (activeTone != null) {
            try {
                activeTone.stopTone();
                activeTone.release();
            } catch (Throwable ignored) {}
            activeTone = null;
        }
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(ALERT_NOTIF_ID);
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings("deprecation")
    private static void startVibrationLocked(Context ctx) {
        try {
            Vibrator vib;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager vm = (VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                vib = vm != null ? vm.getDefaultVibrator() : null;
            } else {
                vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vib == null || !vib.hasVibrator()) return;
            long[] pattern = new long[]{0, 600, 250, 600, 250, 900, 500};
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                VibrationEffect effect = VibrationEffect.createWaveform(pattern, 0);
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                vib.vibrate(effect, attrs);
            } else {
                vib.vibrate(pattern, 0);
            }
            activeVibrator = vib;
        } catch (Throwable ignored) {}
    }

    private static void startAlarmSoundLocked(Context ctx) {
        try {
            Uri alarmUri = RingtoneManager.getActualDefaultRingtoneUri(ctx.getApplicationContext(), RingtoneManager.TYPE_ALARM);
            if (alarmUri == null) {
                alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            }
            if (alarmUri == null) {
                alarmUri = RingtoneManager.getActualDefaultRingtoneUri(ctx.getApplicationContext(), RingtoneManager.TYPE_RINGTONE);
            }
            if (alarmUri != null && !"silent".equalsIgnoreCase(alarmUri.toString())) {
                Ringtone rt = RingtoneManager.getRingtone(ctx.getApplicationContext(), alarmUri);
                if (rt != null) {
                    AudioAttributes attrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build();
                    rt.setAudioAttributes(attrs);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        rt.setLooping(true);
                    }
                    rt.play();
                    activeRingtone = rt;
                    return;
                }
            }
        } catch (Throwable ignored) {}

        // Fallback: loud looping ToneGenerator on ALARM stream (audible even on silent/vibrate)
        try {
            final ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_ALARM, 100);
            activeTone = tg;
            toneLoopTask = new Runnable() {
                @Override
                public void run() {
                    synchronized (LOCK) {
                        if (!alertActive || activeTone != tg) return;
                        try {
                            tg.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 700);
                        } catch (Throwable ignored) {}
                        MAIN.postDelayed(this, 1100L);
                    }
                }
            };
            MAIN.post(toneLoopTask);
        } catch (Throwable ignored) {}
    }

    private static void postAlertNotification(Context ctx, boolean testMode, String mode, int score) {
        try {
            Intent openIntent = new Intent(ctx, MainActivity.class);
            openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent openPi = PendingIntent.getActivity(
                    ctx, 20, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            Intent stopIntent = new Intent(ctx, OutageAlertReceiver.class).setAction(OutageAlertReceiver.ACTION_STOP_ALERT);
            PendingIntent stopPi = PendingIntent.getBroadcast(
                    ctx, 21, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            String modeLabel = Prefs.OUTAGE_MODE_BOTH.equals(mode) ? "Buzz + Sound"
                    : (Prefs.OUTAGE_MODE_SOUND.equals(mode) ? "Loud Alarm" : "Buzz");
            String title = testMode
                    ? "NetPulse Outage Alert (Test)"
                    : "NetPulse Outage Alert — " + score + "% Link Health";
            String body = testMode
                    ? "Testing " + modeLabel + " mode. Tap Stop Alert to silence."
                    : "Link Health stayed under 5% for 30s. Tap Stop Alert to silence or wait for recovery.";

            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(ctx, ALERT_CHANNEL_ID)
                    : new Notification.Builder(ctx);

            b.setSmallIcon(R.drawable.ic_stat_pulse)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setPriority(Notification.PRIORITY_MAX)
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
}
