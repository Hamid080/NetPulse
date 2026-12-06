package com.netpulse.monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

public final class SparklineView extends View {

    private static final long MAX_WINDOW_MS = 5L * 60L * 1000L; // 5-minute sliding window
    private static final long MIN_WINDOW_MS = 15L * 1000L;      // minimum 15s span
    private static final long GAP_BREAK_MS  = 35L * 1000L;      // break line across >35s offline/pause gap

    private List<ProbeResult> samples = Collections.emptyList();

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint timePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tcpPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint realPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint failPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public SparklineView(Context ctx) {
        super(ctx);
        float dp = ctx.getResources().getDisplayMetrics().density;

        gridPaint.setColor(0xFF1E293B);
        gridPaint.setStrokeWidth(1f * dp);

        dividerPaint.setColor(0xFF64748B);
        dividerPaint.setStyle(Paint.Style.STROKE);
        dividerPaint.setStrokeWidth(1.2f * dp);
        dividerPaint.setPathEffect(new DashPathEffect(new float[]{4f * dp, 4f * dp}, 0f));

        labelPaint.setColor(0xFF64748B);
        labelPaint.setTextSize(10f * dp);

        timePaint.setColor(0xFF64748B);
        timePaint.setTextSize(9.5f * dp);

        tcpPaint.setColor(0xFF38BDF8); // cyan
        tcpPaint.setStyle(Paint.Style.STROKE);
        tcpPaint.setStrokeWidth(2.2f * dp);
        tcpPaint.setStrokeCap(Paint.Cap.ROUND);
        tcpPaint.setStrokeJoin(Paint.Join.ROUND);

        realPaint.setColor(0xFFF59E0B); // amber
        realPaint.setStyle(Paint.Style.STROKE);
        realPaint.setStrokeWidth(2.2f * dp);
        realPaint.setStrokeCap(Paint.Cap.ROUND);
        realPaint.setStrokeJoin(Paint.Join.ROUND);

        failPaint.setColor(0xFFEF4444); // red
        failPaint.setStyle(Paint.Style.FILL);
    }

    public void setSamples(List<ProbeResult> history) {
        this.samples = history != null ? history : Collections.emptyList();
        invalidate();
    }

    private static String formatClock(long ms, boolean showSeconds) {
        SimpleDateFormat sdf = new SimpleDateFormat(showSeconds ? "HH:mm:ss" : "HH:mm", Locale.US);
        sdf.setTimeZone(TimeZone.getDefault());
        return sdf.format(new Date(ms));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float dp = getResources().getDisplayMetrics().density;
        float padL = 38f * dp;
        float padR = 8f * dp;
        float padT = 10f * dp;
        float padB = 20f * dp; // room for bottom clock time labels

        float chartW = Math.max(1f, w - padL - padR);
        float chartH = Math.max(1f, h - padT - padB);

        if (samples.isEmpty()) {
            // Draw empty baseline grid
            for (int i = 0; i <= 2; i++) {
                float y = padT + (chartH * i / 2f);
                canvas.drawLine(padL, y, w - padR, y, gridPaint);
                int val = 200 - (100 * i);
                canvas.drawText(val + "ms", 2f * dp, y + 3.5f * dp, labelPaint);
            }
            canvas.drawText("Waiting for probes…", padL + 10f * dp, padT + chartH * 0.55f, labelPaint);
            return;
        }

        // Option A: True time-scaled X-axis capped to a 5-minute sliding window
        long winEnd = samples.get(samples.size() - 1).timestampMs;
        if (winEnd <= 0) winEnd = System.currentTimeMillis();
        long earliestInWindow = winEnd - MAX_WINDOW_MS;

        List<ProbeResult> visible = new ArrayList<>();
        for (ProbeResult r : samples) {
            if (r.timestampMs >= earliestInWindow) {
                visible.add(r);
            }
        }
        if (visible.isEmpty()) {
            visible.add(samples.get(samples.size() - 1));
        }

        long firstTs = visible.get(0).timestampMs;
        long spanMs = Math.max(MIN_WINDOW_MS, winEnd - firstTs);
        if (spanMs > MAX_WINDOW_MS) spanMs = MAX_WINDOW_MS;
        long winStart = winEnd - spanMs;

        int maxMs = 200;
        for (ProbeResult r : visible) {
            if (r.tcpMs > maxMs) maxMs = r.tcpMs;
            if (r.realDelayMs > maxMs) maxMs = r.realDelayMs;
        }
        maxMs = ((maxMs + 99) / 100) * 100;
        if (maxMs > 3000) maxMs = 3000;

        // Horizontal grid lines (0, 50%, 100%)
        for (int i = 0; i <= 2; i++) {
            float y = padT + (chartH * i / 2f);
            canvas.drawLine(padL, y, w - padR, y, gridPaint);
            int val = maxMs - (maxMs * i / 2);
            canvas.drawText(val + "ms", 2f * dp, y + 3.5f * dp, labelPaint);
        }

        // Bottom X-axis clock time labels (Left, Middle, Right)
        boolean showSecs = spanMs < 120_000L;
        float timeY = h - 4f * dp;
        timePaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(formatClock(winStart, showSecs), padL, timeY, timePaint);

        timePaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(formatClock(winStart + spanMs / 2L, showSecs), padL + chartW * 0.5f, timeY, timePaint);

        timePaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(formatClock(winEnd, showSecs), w - padR, timeY, timePaint);

        Path tcpPath = new Path();
        boolean tcpStarted = false;

        Path realPath = new Path();
        boolean realStarted = false;

        long prevTs = -1L;
        float prevX = padL;

        for (int i = 0; i < visible.size(); i++) {
            ProbeResult r = visible.get(i);
            float frac = Math.max(0f, Math.min(1f, (float) (r.timestampMs - winStart) / (float) spanMs));
            float x = padL + frac * chartW;

            // Break line on large offline/pause gaps
            if (prevTs > 0 && (r.timestampMs - prevTs) > GAP_BREAK_MS) {
                tcpStarted = false;
                realStarted = false;
            }

            // Vertical dashed divider at refresh / resume / network-switch boundary
            if (i > 0 && r.sessionBreak) {
                tcpStarted = false;
                realStarted = false;
                float divX = (prevX + x) * 0.5f;
                canvas.drawLine(divX, padT, divX, padT + chartH, dividerPaint);
            }

            if (r.tcpSuccess && r.tcpMs > 0) {
                float y = padT + chartH * (1f - Math.min(1f, (float) r.tcpMs / maxMs));
                if (!tcpStarted) {
                    tcpPath.moveTo(x, y);
                    tcpStarted = true;
                } else {
                    tcpPath.lineTo(x, y);
                }
            } else {
                tcpStarted = false;
            }

            if (r.realAttempted && r.realSuccess && r.realDelayMs > 0) {
                float y = padT + chartH * (1f - Math.min(1f, (float) r.realDelayMs / maxMs));
                if (!realStarted) {
                    realPath.moveTo(x, y);
                    realStarted = true;
                } else {
                    realPath.lineTo(x, y);
                }
            } else {
                realStarted = false;
            }

            boolean failed = (!r.tcpSuccess) || (r.realAttempted && !r.realSuccess) || r.dnsPoisoned;
            if (failed) {
                canvas.drawCircle(x, padT + 4f * dp, 3.2f * dp, failPaint);
            }

            prevTs = r.timestampMs;
            prevX = x;
        }

        canvas.drawPath(realPath, realPaint);
        canvas.drawPath(tcpPath, tcpPaint);
    }
}
