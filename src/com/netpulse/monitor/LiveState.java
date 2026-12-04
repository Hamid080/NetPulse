package com.netpulse.monitor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class LiveState {
    public interface Listener {
        void onStateUpdated(ProbeResult latest, List<ProbeResult> history, boolean running, boolean paused);
        default void onExitRequested() {}
    }

    private static final int MAX_HISTORY = 60;

    private static volatile ProbeResult latest = null;
    private static volatile boolean running = false;
    private static volatile boolean paused = false;
    private static final List<ProbeResult> history = new ArrayList<>();
    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private LiveState() {}

    public static synchronized void pushProbe(ProbeResult result) {
        latest = result;
        history.add(result);
        while (history.size() > MAX_HISTORY) {
            history.remove(0);
        }
        notifyAllListeners();
    }

    public static synchronized void updateSpeedOnly(long rxBps, long txBps, String transport) {
        if (latest != null) {
            latest = latest.withSpeeds(rxBps, txBps, transport);
            notifyAllListeners();
        }
    }

    public static synchronized void clearHistory() {
        history.clear();
        notifyAllListeners();
    }

    public static synchronized void setStatus(boolean isRunning, boolean isPaused) {
        running = isRunning;
        paused = isPaused;
        notifyAllListeners();
    }

    public static ProbeResult getLatest() {
        return latest;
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
        listeners.addIfAbsent(l);
        l.onStateUpdated(latest, getHistorySnapshot(), running, paused);
    }

    public static void removeListener(Listener l) {
        listeners.remove(l);
    }

    public static void requestExit() {
        for (Listener l : listeners) {
            l.onExitRequested();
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
