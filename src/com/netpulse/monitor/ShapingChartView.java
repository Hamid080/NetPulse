package com.netpulse.monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import java.util.Locale;

/**
 * Lightweight Canvas spark-bar chart showing 250ms throughput buckets from ShapingProbe.
 * Cyan = burst phase, Amber = plateau phase, dashed line = detected plateau/cap Mbps.
 */
public final class ShapingChartView extends View {

    private ShapingProbe.Result result;

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint burstBarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint midBarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint plateauBarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint capLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint capTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();

    public ShapingChartView(Context ctx) {
        super(ctx);
        float dp = ctx.getResources().getDisplayMetrics().density;

        gridPaint.setColor(0xFF1E293B);
        gridPaint.setStrokeWidth(1f * dp);

        labelPaint.setColor(0xFF64748B);
        labelPaint.setTextSize(9.5f * dp);

        burstBarPaint.setColor(0xFF38BDF8);   // cyan
        midBarPaint.setColor(0xFF0EA5E9);     // muted blue transition
        plateauBarPaint.setColor(0xFFF59E0B); // amber

        capLinePaint.setColor(0xFFFACC15);
        capLinePaint.setStyle(Paint.Style.STROKE);
        capLinePaint.setStrokeWidth(1.4f * dp);
        capLinePaint.setPathEffect(new DashPathEffect(new float[]{5f * dp, 4f * dp}, 0f));

        capTextPaint.setColor(0xFFFACC15);
        capTextPaint.setTextSize(9.5f * dp);
        capTextPaint.setFakeBoldText(true);
        capTextPaint.setTextAlign(Paint.Align.RIGHT);
    }

    public void setResult(ShapingProbe.Result r) {
        this.result = r;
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
        float padB = 18f * dp;
        float chartW = Math.max(1f, w - padL - padR);
        float chartH = Math.max(1f, h - padT - padB);

        if (result == null || !result.ok || result.bucketMbps.length == 0) {
            for (int i = 0; i <= 2; i++) {
                float y = padT + (chartH * i / 2f);
                canvas.drawLine(padL, y, w - padR, y, gridPaint);
            }
            labelPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText("Run Shaping Curve to plot burst → plateau", padL + 8f * dp, padT + chartH * 0.55f, labelPaint);
            return;
        }

        double maxMbps = 1.0;
        for (double v : result.bucketMbps) {
            if (v > maxMbps) maxMbps = v;
        }
        if (result.burstMbps > maxMbps) maxMbps = result.burstMbps;
        maxMbps = Math.ceil(maxMbps * 1.15);
        if (maxMbps < 1.0) maxMbps = 1.0;

        labelPaint.setTextAlign(Paint.Align.LEFT);
        for (int i = 0; i <= 2; i++) {
            float y = padT + (chartH * i / 2f);
            canvas.drawLine(padL, y, w - padR, y, gridPaint);
            double val = maxMbps * (1.0 - i / 2.0);
            String txt = maxMbps >= 10 ? String.format(Locale.US, "%.0fM", val) : String.format(Locale.US, "%.1fM", val);
            canvas.drawText(txt, 2f * dp, y + 3.5f * dp, labelPaint);
        }

        int n = result.bucketMbps.length;
        float slotW = chartW / n;
        float gap = Math.min(2f * dp, slotW * 0.22f);
        float barW = Math.max(1.5f * dp, slotW - gap);

        for (int i = 0; i < n; i++) {
            float frac = (float) Math.max(0.0, Math.min(1.0, result.bucketMbps[i] / maxMbps));
            float bh = frac * chartH;
            float left = padL + i * slotW + gap * 0.5f;
            float top = padT + chartH - bh;
            barRect.set(left, top, left + barW, padT + chartH);

            Paint p;
            if (i <= result.burstEndIdx) {
                p = burstBarPaint;
            } else if (i >= result.plateauStartIdx) {
                p = plateauBarPaint;
            } else {
                p = midBarPaint;
            }
            canvas.drawRoundRect(barRect, 2f * dp, 2f * dp, p);
        }

        // Dashed horizontal line for detected plateau cap
        if (result.plateauMbps > 0) {
            float capFrac = (float) Math.max(0.0, Math.min(1.0, result.plateauMbps / maxMbps));
            float capY = padT + chartH * (1f - capFrac);
            boolean severe = ShapingProbe.PATTERN_SHAPING.equals(result.pattern)
                    || ShapingProbe.PATTERN_POLICED.equals(result.pattern);
            capLinePaint.setColor(severe ? 0xFFEF4444 : 0xFFFACC15);
            capTextPaint.setColor(severe ? 0xFFF87171 : 0xFFFACC15);
            canvas.drawLine(padL, capY, w - padR, capY, capLinePaint);

            String capLabel = String.format(Locale.US, "cap %.1fM", result.plateauMbps);
            float labelY = capY > padT + 14f * dp ? capY - 3f * dp : capY + 11f * dp;
            canvas.drawText(capLabel, w - padR - 2f * dp, labelY, capTextPaint);
        }

        // Bottom time axis labels
        float ty = h - 4f * dp;
        labelPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("0s", padL, ty, labelPaint);
        labelPaint.setTextAlign(Paint.Align.RIGHT);
        String endTxt = String.format(Locale.US, "%.1fs", (n * ShapingProbe.BUCKET_MS) / 1000.0);
        canvas.drawText(endTxt, w - padR, ty, labelPaint);
    }
}
