package com.netpulse.monitor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class LiveState {
    public static final int PHASE_IDLE = 0;
    public static final int PHASE_CALCULATING = 1;
    public static final int PHASE_NORMALISING = 2;

    public interface Listener {
        void onStateUpdated(ProbeResult latest, List<ProbeResult> history, boolean running, boolean paused);
        default void onExitRequested() {}
        default void onRecordingChanged(boolean isRecording, SessionRecorder.SessionLog completedLog) {}
    }

    private static final int MAX_HISTORY = 60;

    private static volatile ProbeResult latest = null;
    private static volatile boolean running = false;
    private static volatile boolean paused = false;
    private static volatile boolean noNetwork = false;
    private static volatile boolean pendingSessionBreak = false;
    private static volatile int warmupPhase = PHASE_IDLE;
    private static volatile int calcSecondsLeft = 0;
    private static final List<ProbeResult> history = new ArrayList<>();
    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private static volatile Runnable uiListenersChangedCallback = null;

    private LiveState() {}

    public static void setUiListenersChangedCallback(Runnable cb) {
        uiListenersChangedCallback = cb;
    }

    public static synchronized void pushProbe(ProbeResult result) {
        ProbeResult toStore = result;
        if (pendingSessionBreak) {
            if (!history.isEmpty()) {
                toStore = result.withSessionBreak(true);
            }
            pendingSessionBreak = false;
        }
        noNetwork = false;
        latest = toStore;
        history.add(toStore);
        while (history.size() > MAX_HISTORY) {
            history.remove(0);
        }
        notifyAllListeners();
    }

    public static synchronized void updateSpeedOnly(long rxBps, long txBps, String transport) {
        if (latest != null) {
            latest = latest.withSpeeds(rxBps, txBps, transport);
            notifyAllListeners();
        } else if (warmupPhase == PHASE_CALCULATING) {
            notifyAllListeners();
        }
    }

    public static synchronized void resetAll() {
        latest = null;
        history.clear();
        pendingSessionBreak = false;
        notifyAllListeners();
    }

    /** Resets live metrics for a fresh warmup while preserving chart history with a vertical dashed divider. */
    public static synchronized void resetMetricsKeepChart() {
        latest = null;
        if (!history.isEmpty()) {
            pendingSessionBreak = true;
        }
        notifyAllListeners();
    }

    public static synchronized void setNoNetwork(boolean offline) {
        noNetwork = offline;
        if (offline) {
            warmupPhase = PHASE_IDLE;
            calcSecondsLeft = 0;
            if (latest != null) {
                latest = latest.withSpeeds(0L, 0L, "No Network");
            }
        }
        notifyAllListeners();
    }

    public static boolean isNoNetwork() {
        return noNetwork;
    }

    public static boolean hasUiListeners() {
        return !listeners.isEmpty();
    }

    public static synchronized void clearHistory() {
        history.clear();
        notifyAllListeners();
    }

    public static synchronized void setWarmup(int phase, int secondsLeft) {
        warmupPhase = phase;
        calcSecondsLeft = Math.max(0, secondsLeft);
        notifyAllListeners();
    }

    public static synchronized void setStatus(boolean isRunning, boolean isPaused) {
        running = isRunning;
        paused = isPaused;
        if (!isRunning) {
            warmupPhase = PHASE_IDLE;
            calcSecondsLeft = 0;
        }
        notifyAllListeners();
    }

    public static ProbeResult getLatest() {
        return latest;
    }

    public static int getWarmupPhase() {
        return warmupPhase;
    }

    public static int getCalcSecondsLeft() {
        return calcSecondsLeft;
    }

    public static synchronized List<ProbeResult> getHistorySnapshot() {
        return new ArrayList<>(history);
    }

    public static boolean isRunning() {
        return running;
    }

    public static boolean isPaused() {
        return paused;
    }

    public static void addListener(Listener l) {
        boolean wasEmpty = listeners.isEmpty();
        listeners.addIfAbsent(l);
        l.onStateUpdated(latest, getHistorySnapshot(), running, paused);
        if (wasEmpty && !listeners.isEmpty()) {
            Runnable cb = uiListenersChangedCallback;
            if (cb != null) {
                try { cb.run(); } catch (Throwable ignored) {}
            }
        }
    }

    public static void removeListener(Listener l) {
        boolean wasNonEmpty = !listeners.isEmpty();
        listeners.remove(l);
        if (wasNonEmpty && listeners.isEmpty()) {
            Runnable cb = uiListenersChangedCallback;
            if (cb != null) {
                try { cb.run(); } catch (Throwable ignored) {}
            }
        }
    }

    public static void requestExit() {
        for (Listener l : listeners) {
            l.onExitRequested();
        }
    }

    public static void notifyRecordingChanged(boolean isRecording, SessionRecorder.SessionLog completedLog) {
        for (Listener l : listeners) {
            l.onRecordingChanged(isRecording, completedLog);
        }
    }

    private static void notifyAllListeners() {
        ProbeResult snapLatest = latest;
        List<ProbeResult> snapHist = new ArrayList<>(history);
        boolean r = running;
        boolean p = paused;
        for (Listener l : listeners) {
            l.onStateUpdated(snapLatest, snapHist, r, p);
        }
    }
}
