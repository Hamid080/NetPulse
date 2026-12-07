package com.netpulse.monitor;

import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * Android Quick Settings Tile for one-tap NetPulse Start / Pause / Resume
 * directly from the system Quick Settings shade.
 */
public final class NetPulseTileService extends TileService {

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
        syncTileState();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (!LiveState.isRunning()) {
            NetMonitorService.startService(this);
        } else {
            NetMonitorService.sendAction(this, NetMonitorService.ACTION_PAUSE_TOGGLE);
        }
        syncTileState();
    }

    private void syncTileState() {
        Tile tile = getQsTile();
        if (tile == null) return;

        boolean running = LiveState.isRunning();
        boolean paused = LiveState.isPaused();
        ProbeResult latest = LiveState.getLatest();

        tile.setLabel("NetPulse");
        if (!running) {
            tile.setState(Tile.STATE_INACTIVE);
            setSubtitleCompat(tile, "Stopped");
        } else if (paused) {
            tile.setState(Tile.STATE_INACTIVE);
            setSubtitleCompat(tile, "Paused");
        } else {
            tile.setState(Tile.STATE_ACTIVE);
            if (LiveState.isNoNetwork()) {
                setSubtitleCompat(tile, "No Internet");
            } else if (latest != null) {
                setSubtitleCompat(tile, latest.qualityScore + "% • " + (latest.realDelayMs > 0 ? (latest.realDelayMs + "ms") : (latest.tcpMs > 0 ? (latest.tcpMs + "ms") : "--")));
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
