package com.netpulse.monitor;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import java.util.List;

/**
 * Android Quick Settings Tile for instant one-tap NetPulse Start / Pause / Resume
 * with a crisp heartbeat wave icon and live updates while Quick Settings is open.
 */
public final class NetPulseTileService extends TileService {

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean listening = false;

    private final LiveState.Listener stateListener = (latest, history, running, paused) ->
            mainHandler.post(() -> {
                if (listening) {
                    applyTileState(running, paused, latest, null);
                }
            });

    public static void requestRefresh(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        try {
            requestListeningState(ctx.getApplicationContext(),
                    new ComponentName(ctx.getApplicationContext(), NetPulseTileService.class));
        } catch (Throwable ignored) {}
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        listening = true;
        LiveState.addListener(stateListener);
        applyTileState(LiveState.isRunning(), LiveState.isPaused(), LiveState.getLatest(), null);
    }

    @Override
    public void onStopListening() {
        listening = false;
        LiveState.removeListener(stateListener);
        super.onStopListening();
    }

    @Override
    public void onClick() {
        super.onClick();
        boolean wasRunning = LiveState.isRunning();
        boolean wasPaused = LiveState.isPaused();

        // Optimistic instant visual toggle (0ms delay while Quick Settings is open)
        if (!wasRunning) {
            applyTileState(true, false, null, "Starting…");
            NetMonitorService.startService(this);
        } else if (wasPaused) {
            applyTileState(true, false, null, "Resuming…");
            NetMonitorService.sendAction(this, NetMonitorService.ACTION_PAUSE_TOGGLE);
        } else {
            applyTileState(true, true, LiveState.getLatest(), "Paused");
            NetMonitorService.sendAction(this, NetMonitorService.ACTION_PAUSE_TOGGLE);
        }
    }

    private void applyTileState(boolean running, boolean paused, ProbeResult latest, String overrideSubtitle) {
        Tile tile = getQsTile();
        if (tile == null) return;

        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_qs_pulse));
        tile.setLabel("NetPulse");

        if (!running) {
            tile.setState(Tile.STATE_INACTIVE);
            setSubtitleCompat(tile, overrideSubtitle != null ? overrideSubtitle : "Stopped");
        } else if (paused) {
            tile.setState(Tile.STATE_INACTIVE);
            setSubtitleCompat(tile, overrideSubtitle != null ? overrideSubtitle : "Paused");
        } else {
            tile.setState(Tile.STATE_ACTIVE);
            if (overrideSubtitle != null) {
                setSubtitleCompat(tile, overrideSubtitle);
            } else if (LiveState.isNoNetwork()) {
                setSubtitleCompat(tile, "No Internet");
            } else if (LiveState.getWarmupPhase() == LiveState.PHASE_CALCULATING) {
                setSubtitleCompat(tile, "Calculating…");
            } else if (latest != null) {
                int mAvg = Prefs.getNotifMetricAvgCount(this);
                int sc = latest.notifScore(mAvg);
                int rd = latest.notifRealMs(mAvg);
                int tcp = latest.notifTcpMs(mAvg);
                String msStr = (latest.realAttempted && rd > 0) ? (rd + "ms") : (tcp > 0 ? (tcp + "ms") : "--");
                setSubtitleCompat(tile, sc + "% • " + msStr);
            } else {
                setSubtitleCompat(tile, "Active");
            }
        }
        tile.updateTile();
    }

    private static void setSubtitleCompat(Tile tile, String subtitle) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(subtitle);
        }
    }
}
