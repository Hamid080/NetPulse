package com.netpulse.monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.Collections;
import java.util.List;

public final class SparklineView extends View {

    private List<ProbeResult> samples = Collections.emptyList();

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float dp = getResources().getDisplayMetrics().density;
        float padL = 36f * dp;
        float padR = 8f * dp;
        float padT = 10f * dp;
        float padB = 14f * dp;

        float chartW = Math.max(1f, w - padL - padR);
        float chartH = Math.max(1f, h - padT - padB);

        int maxMs = 200;
        for (ProbeResult r : samples) {
            if (r.tcpMs > maxMs) maxMs = r.tcpMs;
            if (r.realDelayMs > maxMs) maxMs = r.realDelayMs;
        }
        // Round ceiling nicely
        maxMs = ((maxMs + 99) / 100) * 100;
        if (maxMs > 3000) maxMs = 3000;

        // Horizontal grid lines (0, 50%, 100%)
        for (int i = 0; i <= 2; i++) {
            float y = padT + (chartH * i / 2f);
            canvas.drawLine(padL, y, w - padR, y, gridPaint);
            int val = maxMs - (maxMs * i / 2);
            canvas.drawText(val + "ms", 2f * dp, y + 3.5f * dp, labelPaint);
        }

        if (samples.isEmpty()) {
            canvas.drawText("Waiting for probes…", padL + 10f * dp, padT + chartH * 0.55f, labelPaint);
            return;
        }

        int count = samples.size();
        float stepX = count <= 1 ? 0f : chartW / (count - 1);

        Path tcpPath = new Path();
        boolean tcpStarted = false;

        Path realPath = new Path();
        boolean realStarted = false;

        for (int i = 0; i < count; i++) {
            ProbeResult r = samples.get(i);
            float x = count == 1 ? (padL + chartW) : (padL + i * stepX);

            // Vertical dashed divider at refresh / resume / network-switch boundary
            if (i > 0 && r.sessionBreak) {
                tcpStarted = false;
                realStarted = false;
                float divX = x - (stepX * 0.5f);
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
        }

        canvas.drawPath(realPath, realPaint);
        canvas.drawPath(tcpPath, tcpPaint);
    }
}
