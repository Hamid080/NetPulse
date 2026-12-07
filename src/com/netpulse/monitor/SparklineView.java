package com.netpulse.monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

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
    private final Paint tcpDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint realDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint failPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rangePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rangeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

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
        tcpPaint.setStrokeWidth(2.0f * dp);
        tcpPaint.setStrokeCap(Paint.Cap.ROUND);
        tcpPaint.setStrokeJoin(Paint.Join.ROUND);

        realPaint.setColor(0xFFF59E0B); // amber
        realPaint.setStyle(Paint.Style.STROKE);
        realPaint.setStrokeWidth(2.0f * dp);
        realPaint.setStrokeCap(Paint.Cap.ROUND);
        realPaint.setStrokeJoin(Paint.Join.ROUND);

        tcpDotPaint.setColor(0xFF38BDF8);
        tcpDotPaint.setStyle(Paint.Style.FILL);

        realDotPaint.setColor(0xFFF59E0B);
        realDotPaint.setStyle(Paint.Style.FILL);

        failPaint.setColor(0xFFEF4444); // red
        failPaint.setStyle(Paint.Style.FILL);

        rangePaint.setColor(0xFF22C55E); // emerald green bracket for active <=20-probe rolling window
        rangePaint.setStyle(Paint.Style.STROKE);
        rangePaint.setStrokeWidth(1.5f * dp);
        rangePaint.setStrokeCap(Paint.Cap.ROUND);

        rangeTextPaint.setColor(0xFF4ADE80);
        rangeTextPaint.setTextSize(9f * dp);
        rangeTextPaint.setFakeBoldText(true);
        rangeTextPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setSamples(List<ProbeResult> history) {
        this.samples = history != null ? history : Collections.emptyList();
        invalidate();
    }

    private static String formatRelTick(long secAgo) {
        if (secAgo <= 0) return "now";
        if (secAgo % 60 == 0) return "-" + (secAgo / 60) + "m";
        if (secAgo > 60) return "-" + (secAgo / 60) + "m" + (secAgo % 60) + "s";
        return "-" + secAgo + "s";
    }

    private static long[] pickRelativeTicks(long spanSec) {
        if (spanSec >= 240) return new long[]{300, 180, 60};
        if (spanSec >= 150) return new long[]{180, 120, 60};
        if (spanSec >= 90)  return new long[]{120, 60, 30};
        if (spanSec >= 50)  return new long[]{60, 30, 15};
        if (spanSec >= 30)  return new long[]{40, 20, 10};
        return new long[]{20, 10, 5};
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
        float padB = 30f * dp; // room for active 20p range bracket + relative time labels

        float chartW = Math.max(1f, w - padL - padR);
        float chartH = Math.max(1f, h - padT - padB);

        if (samples.isEmpty()) {
            for (int i = 0; i <= 2; i++) {
                float y = padT + (chartH * i / 2f);
                canvas.drawLine(padL, y, w - padR, y, gridPaint);
                int val = 200 - (100 * i);
                canvas.drawText(val + "ms", 2f * dp, y + 3.5f * dp, labelPaint);
            }
            canvas.drawText("Waiting for probes…", padL + 10f * dp, padT + chartH * 0.55f, labelPaint);
            return;
        }

        // True time-scaled X-axis capped to a 5-minute sliding window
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

        // Dynamic relative X-axis labels (e.g. -5m, -3m, -1m, now)
        float timeY = h - 4f * dp;
        float nowX = w - padR;
        timePaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("now", nowX, timeY, timePaint);

        long spanSec = Math.max(1L, spanMs / 1000L);
        long[] ticks = pickRelativeTicks(spanSec);
        float minLabelGap = 32f * dp;
        float lastLabelLeftX = nowX - 24f * dp;

        // Draw ticks from nearest (right) to oldest (left) so closer labels never collide with "now"
        for (int t = ticks.length - 1; t >= 0; t--) {
            long secAgo = ticks[t];
            if (secAgo * 1000L > spanMs) continue;
            float frac = 1f - ((float) (secAgo * 1000L) / (float) spanMs);
            float tx = padL + frac * chartW;
            if (tx > lastLabelLeftX - minLabelGap) continue;

            if (tx < padL + 14f * dp) {
                timePaint.setTextAlign(Paint.Align.LEFT);
                canvas.drawText(formatRelTick(secAgo), padL, timeY, timePaint);
            } else {
                timePaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(formatRelTick(secAgo), tx, timeY, timePaint);
            }
            lastLabelLeftX = tx;
        }

        Path tcpPath = new Path();
        boolean tcpStarted = false;

        Path realPath = new Path();
        boolean realStarted = false;

        long prevTs = -1L;
        float prevX = padL;

        int count = visible.size();
        float[] xs = new float[count];
        float[] tcpYs = new float[count];
        float[] realYs = new float[count];

        for (int i = 0; i < count; i++) {
            ProbeResult r = visible.get(i);
            float frac = Math.max(0f, Math.min(1f, (float) (r.timestampMs - winStart) / (float) spanMs));
            float x = padL + frac * chartW;
            xs[i] = x;
            tcpYs[i] = -1f;
            realYs[i] = -1f;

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
                tcpYs[i] = y;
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
                realYs[i] = y;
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
                canvas.drawCircle(x, padT + 4f * dp, 3.0f * dp, failPaint);
            }

            prevTs = r.timestampMs;
            prevX = x;
        }

        // Draw lines first
        canvas.drawPath(realPath, realPaint);
        canvas.drawPath(tcpPath, tcpPaint);

        // Draw tiny micro-dots on both lines at each probe (with 4dp density guard so bursts stay crisp)
        float dotRadius = 2.0f * dp;
        float minDotGap = 4.0f * dp;
        float lastRealDotX = -1000f;
        float lastTcpDotX = -1000f;

        for (int i = 0; i < count; i++) {
            boolean isEdge = (i == 0 || i == count - 1);
            if (realYs[i] >= 0f && (isEdge || (xs[i] - lastRealDotX) >= minDotGap)) {
                canvas.drawCircle(xs[i], realYs[i], dotRadius, realDotPaint);
                lastRealDotX = xs[i];
            }
            if (tcpYs[i] >= 0f && (isEdge || (xs[i] - lastTcpDotX) >= minDotGap)) {
                canvas.drawCircle(xs[i], tcpYs[i], dotRadius, tcpDotPaint);
                lastTcpDotX = xs[i];
            }
        }

        // Dynamic bottom range bracket showing the active <=20-probe rolling window
        if (count >= 1) {
            int startIdx = count - 1;
            int activeCount = 1;
            for (int j = count - 1; j > 0 && activeCount < 20; j--) {
                if (visible.get(j).sessionBreak) break;
                startIdx = j - 1;
                activeCount++;
            }
            float x1 = xs[startIdx];
            float x2 = xs[count - 1];
            float bracketY = padT + chartH + 8f * dp;
            float tickH = 3.5f * dp;
            String tag = activeCount + "p";
            float tagW = rangeTextPaint.measureText(tag) + 8f * dp;

            // End ticks (pointing up toward the chart)
            canvas.drawLine(x1, bracketY - tickH, x1, bracketY, rangePaint);
            canvas.drawLine(x2, bracketY - tickH, x2, bracketY, rangePaint);

            float spanX = x2 - x1;
            if (spanX >= tagW + 6f * dp) {
                float midX = (x1 + x2) * 0.5f;
                canvas.drawLine(x1, bracketY, midX - tagW * 0.5f, bracketY, rangePaint);
                canvas.drawLine(midX + tagW * 0.5f, bracketY, x2, bracketY, rangePaint);
                rangeTextPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(tag, midX, bracketY + 3f * dp, rangeTextPaint);
            } else {
                if (spanX > 1f) {
                    canvas.drawLine(x1, bracketY, x2, bracketY, rangePaint);
                }
                rangeTextPaint.setTextAlign(Paint.Align.RIGHT);
                canvas.drawText(tag, Math.max(padL + 18f * dp, x1 - 4f * dp), bracketY + 3f * dp, rangeTextPaint);
            }
        }
    }
}
