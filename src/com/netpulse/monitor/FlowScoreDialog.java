package com.netpulse.monitor;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Dedicated bilingual (EN / فارسی) Flow Score Breakdown dialog/page.
 * Shows the explicit LIVE vs HYBRID vs SNAPSHOT badge, baseline snapshot vs live probe adjustment,
 * every factor's weight / raw value / sub-score / freshness tag, plain-language explanations,
 * and quick action buttons for "Run Full Check" and "Run Shaping Only".
 */
public final class FlowScoreDialog {

    public interface Actions {
        void onRunFullCheck();
        void onRunShapingOnly();
    }

    private FlowScoreDialog() {}

    public static void show(Context ctx, FlowScorer.FlowEvaluation eval, Actions actions) {
        if (ctx == null || eval == null) return;
        final boolean[] isPersian = new boolean[]{false};

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(ctx, 16), dp(ctx, 16), dp(ctx, 16), dp(ctx, 12));
        root.setBackground(makeRounded(ctx, 0xFF0F172A, 0xFF38BDF8, 18));

        // Header row: Title + EN / فارسی toggle
        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(topRow, lpMatchWrap(ctx, 0, 0, 0, 10));

        final TextView tvTitle = makeText(ctx, "Flow Score Breakdown", 16.5f, 0xFFF8FAFC, true);
        topRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Button btnEn = makeLangBtn(ctx, "EN");
        final Button btnFa = makeLangBtn(ctx, "فارسی");
        topRow.addView(btnEn, lpWrapWrap(ctx, 0, 0, 4, 0));
        topRow.addView(btnFa, lpWrapWrap(ctx, 0, 0, 0, 0));

        // Summary Hero Card
        final LinearLayout heroCard = new LinearLayout(ctx);
        heroCard.setOrientation(LinearLayout.VERTICAL);
        heroCard.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        heroCard.setBackground(makeRounded(ctx, 0xFF131B2E, 0xFF1E293B, 12));
        root.addView(heroCard, lpMatchWrap(ctx, 0, 0, 0, 10));

        // Scrollable Breakdown Content (responsive height for short/landscape screens)
        ScrollView scroll = new ScrollView(ctx);
        int maxScrollH = Math.min(dp(ctx, 380), Math.max(dp(ctx, 180),
                Math.round(ctx.getResources().getDisplayMetrics().heightPixels * 0.48f)));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, maxScrollH);
        scrollLp.bottomMargin = dp(ctx, 10);
        root.addView(scroll, scrollLp);

        final LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new AlertDialog.Builder(ctx)
                .setView(root)
                .setCancelable(true)
                .create();

        // Action buttons row
        LinearLayout actRow = new LinearLayout(ctx);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(actRow, lpMatchWrap(ctx, 0, 0, 0, 8));

        final Button btnFull = makeActionBtn(ctx, "▶ Run Full Check", 0xFF0284C7, 0xFFFFFFFF, 0xFF38BDF8);
        btnFull.setOnClickListener(v -> {
            dialog.dismiss();
            if (actions != null) actions.onRunFullCheck();
        });
        actRow.addView(btnFull, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        actRow.addView(new View(ctx), new LinearLayout.LayoutParams(dp(ctx, 8), 1));

        final Button btnShape = makeActionBtn(ctx, "Shaping Only", 0xFF1E293B, 0xFF38BDF8, 0xFF334155);
        btnShape.setOnClickListener(v -> {
            dialog.dismiss();
            if (actions != null) actions.onRunShapingOnly();
        });
        actRow.addView(btnShape, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Button btnClose = makeActionBtn(ctx, "Close", 0xFF1E293B, 0xFFCBD5E1, 0xFF334155);
        btnClose.setOnClickListener(v -> dialog.dismiss());
        root.addView(btnClose, lpMatchWrap(ctx, 0, 0, 0, 0));

        Runnable render = () -> {
            boolean fa = isPersian[0];
            styleLangBtn(ctx, btnEn, !fa);
            styleLangBtn(ctx, btnFa, fa);

            tvTitle.setText(fa ? "جزئیات امتیاز Flow Score" : "Flow Score Breakdown");
            btnFull.setText(fa ? "▶ اجرای بررسی کامل" : "▶ Run Full Check");
            btnShape.setText(fa ? "فقط تست Shaping" : "Shaping Only");
            btnClose.setText(fa ? "بستن" : "Close");

            // Render Hero Card
            heroCard.removeAllViews();
            LinearLayout heroTop = new LinearLayout(ctx);
            heroTop.setOrientation(LinearLayout.HORIZONTAL);
            heroTop.setGravity(Gravity.CENTER_VERTICAL);
            heroCard.addView(heroTop, lpMatchWrap(ctx, 0, 0, 0, 6));

            int scoreColor = scoreColorForEval(eval);
            String scoreTxt = eval.score >= 0 ? (eval.score + "%") : "--";
            TextView tvBigScore = makeText(ctx, scoreTxt, 30, scoreColor, true);
            heroTop.addView(tvBigScore, lpWrapWrap(ctx, 0, 0, 10, 0));

            LinearLayout heroMeta = new LinearLayout(ctx);
            heroMeta.setOrientation(LinearLayout.VERTICAL);
            heroTop.addView(heroMeta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView tvStatus = makeText(ctx, eval.label, 13.5f, scoreColor, true);
            heroMeta.addView(tvStatus);

            String modeDesc;
            int modeBg;
            int modeFg;
            if (FlowScorer.MODE_HYBRID.equals(eval.mode)) {
                modeDesc = fa ? "HYBRID · ترکیبی (زنده + عکس‌لحظه‌ای)" : "HYBRID (Snapshot + Live)";
                modeBg = 0xFF0C4A6E;
                modeFg = 0xFF38BDF8;
            } else if (FlowScorer.MODE_LIVE.equals(eval.mode)) {
                modeDesc = fa ? "LIVE · فقط پروب زنده" : "LIVE (Dynamic only)";
                modeBg = 0xFF14532D;
                modeFg = 0xFF4ADE80;
            } else if (FlowScorer.MODE_SNAPSHOT.equals(eval.mode)) {
                modeDesc = eval.stale
                        ? (fa ? "SNAPSHOT · قدیمی (نیاز به تست)" : "SNAPSHOT (Stale)")
                        : (fa ? "SNAPSHOT · ذخیره شده" : "SNAPSHOT (Saved)");
                modeBg = eval.stale ? 0xFF422006 : 0xFF1E293B;
                modeFg = eval.stale ? 0xFFFACC15 : 0xFFCBD5E1;
            } else {
                modeDesc = fa ? "UNTESTED · تست نشده" : "UNTESTED";
                modeBg = 0xFF1E293B;
                modeFg = 0xFF94A3B8;
            }

            TextView tvModeBadge = makeText(ctx, modeDesc, 10.5f, modeFg, true);
            tvModeBadge.setPadding(dp(ctx, 7), dp(ctx, 2), dp(ctx, 7), dp(ctx, 2));
            tvModeBadge.setBackground(makeRounded(ctx, modeBg, modeFg, 8));
            heroMeta.addView(tvModeBadge, lpWrapWrap(ctx, 0, 3, 0, 0));

            // Two-layer sync explanation line
            String layerLine;
            if (FlowScorer.MODE_HYBRID.equals(eval.mode)) {
                String snapAge = FlowScorer.formatAge(eval.snapshotTimestampMs, eval.stale, fa);
                String adjStr = eval.liveAdjustment == 0
                        ? (fa ? "۰ (سالم)" : "0 (healthy)")
                        : (eval.liveAdjustment > 0 ? ("+" + eval.liveAdjustment) : String.valueOf(eval.liveAdjustment));
                layerLine = fa
                        ? ("پایه تشخیصی: " + eval.snapshotScore + "٪ (" + snapAge + ")  •  تعدیل زنده: " + adjStr)
                        : ("Snapshot baseline: " + eval.snapshotScore + "% (" + snapAge + ")  •  Live adj: " + adjStr);
            } else if (FlowScorer.MODE_LIVE.equals(eval.mode)) {
                layerLine = fa
                        ? "هنوز تست تشخیصی کامل اجرا نشده؛ امتیاز فعلی از پروب‌های زنده محاسبه می‌شود و با اجرای تست کامل دقیق‌تر می‌شود."
                        : "No diagnostic snapshot yet — temporarily driven by live probes. Run Full Check to add throughput, shaping & DPI.";
            } else if (FlowScorer.MODE_SNAPSHOT.equals(eval.mode)) {
                String snapAge = FlowScorer.formatAge(eval.snapshotTimestampMs, eval.stale, fa);
                layerLine = fa
                        ? ("پایه ذخیره‌شده: " + eval.snapshotScore + "٪ (" + snapAge + ")  •  پروب زنده فعال نیست.")
                        : ("Saved snapshot: " + eval.snapshotScore + "% (" + snapAge + ")  •  Live probe not currently active.");
            } else {
                layerLine = fa
                        ? "داده‌ای برای محاسبه Flow Score در این شبکه موجود نیست."
                        : "No data yet for this network. Start monitoring or run Full Check.";
            }
            TextView tvLayers = makeText(ctx, layerLine, 11.2f, 0xFFCBD5E1, false);
            tvLayers.setLineSpacing(dp(ctx, 2), 1f);
            applyDir(tvLayers, fa);
            heroCard.addView(tvLayers, lpMatchWrap(ctx, 0, 2, 0, 4));

            String legend = fa
                    ? "برچسب LIVE = تغییر لحظه‌ای با هر پروب  |  SNAPSHOT = ذخیره شده از آخرین تست تشخیصی (با تغییر شبکه یا VPN پاک می‌شود)."
                    : "LIVE = updates dynamically with live probes  |  SNAPSHOT = saved from diagnostics (clears on network/VPN switch, stale after 2h).";
            TextView tvLegend = makeText(ctx, legend, 10.5f, 0xFF94A3B8, false);
            tvLegend.setLineSpacing(dp(ctx, 2), 1f);
            applyDir(tvLegend, fa);
            heroCard.addView(tvLegend, lpMatchWrap(ctx, 0, 0, 0, 0));

            // Render every factor card
            content.removeAllViews();
            for (FlowScorer.FactorBreakdown f : eval.factors) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(ctx, 11), dp(ctx, 9), dp(ctx, 11), dp(ctx, 9));
                int borderCol = "LIVE".equals(f.sourceTag) ? 0xFF22C55E
                        : ("STALE".equals(f.sourceTag) ? 0xFFFACC15
                        : ("SNAPSHOT".equals(f.sourceTag) ? 0xFF38BDF8 : 0xFF1E293B));
                row.setBackground(makeRounded(ctx, 0xFF131B2E, borderCol, 10));

                // Top row: Name + Source badge
                LinearLayout rTop = new LinearLayout(ctx);
                rTop.setOrientation(LinearLayout.HORIZONTAL);
                rTop.setGravity(Gravity.CENTER_VERTICAL);
                row.addView(rTop, lpMatchWrap(ctx, 0, 0, 0, 4));

                TextView tvName = makeText(ctx, fa ? f.titleFa : f.titleEn, 12.6f, 0xFFF8FAFC, true);
                applyDir(tvName, fa);
                rTop.addView(tvName, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                String tagTxt = f.sourceTag;
                if (("SNAPSHOT".equals(f.sourceTag) || "STALE".equals(f.sourceTag)) && eval.snapshotTimestampMs > 0) {
                    tagTxt = f.sourceTag + " (" + FlowScorer.formatAge(eval.snapshotTimestampMs, eval.stale, fa) + ")";
                } else if (!f.sourceAge.isEmpty() && !"live".equals(f.sourceAge)
                        && ("SNAPSHOT".equals(f.sourceTag) || "STALE".equals(f.sourceTag))) {
                    tagTxt = f.sourceTag + " (" + f.sourceAge + ")";
                }
                int tagBg;
                int tagFg;
                if ("LIVE".equals(f.sourceTag)) {
                    tagBg = 0xFF14532D; tagFg = 0xFF4ADE80;
                } else if ("SNAPSHOT".equals(f.sourceTag)) {
                    tagBg = 0xFF0C4A6E; tagFg = 0xFF38BDF8;
                } else if ("STALE".equals(f.sourceTag)) {
                    tagBg = 0xFF422006; tagFg = 0xFFFACC15;
                } else if ("SKIPPED".equals(f.sourceTag)) {
                    tagBg = 0xFF1E293B; tagFg = 0xFF94A3B8;
                } else {
                    tagBg = 0xFF1E293B; tagFg = 0xFF64748B;
                }
                TextView tvTag = makeText(ctx, tagTxt, 9.2f, tagFg, true);
                tvTag.setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2));
                tvTag.setBackground(makeRounded(ctx, tagBg, tagFg, 6));
                rTop.addView(tvTag, lpWrapWrap(ctx, 6, 0, 0, 0));

                // Metrics row: Weight | Raw Value | Sub-score
                LinearLayout rMid = new LinearLayout(ctx);
                rMid.setOrientation(LinearLayout.HORIZONTAL);
                rMid.setGravity(Gravity.CENTER_VERTICAL);
                rMid.setPadding(dp(ctx, 8), dp(ctx, 5), dp(ctx, 8), dp(ctx, 5));
                rMid.setBackground(makeRounded(ctx, 0xFF0F172A, 0xFF1E293B, 7));
                row.addView(rMid, lpMatchWrap(ctx, 0, 0, 0, 5));

                TextView tvWeight = makeText(ctx,
                        (fa ? "وزن: " : "W: ") + f.weightLabel,
                        10.2f, 0xFF94A3B8, true);
                rMid.addView(tvWeight, lpWrapWrap(ctx, 0, 0, 8, 0));

                TextView tvRaw = makeText(ctx, f.rawValue, 10.5f, 0xFFE2E8F0, false);
                tvRaw.setTypeface(Typeface.MONOSPACE);
                rMid.addView(tvRaw, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                String subTxt;
                int subCol;
                if (!f.available) {
                    subTxt = "--";
                    subCol = 0xFF64748B;
                } else if (f.isAdjustment) {
                    subTxt = f.subScore == 0 ? "0" : (f.subScore > 0 ? ("+" + f.subScore) : String.valueOf(f.subScore));
                    subCol = f.subScore < 0 ? 0xFFF87171 : 0xFF4ADE80;
                } else {
                    subTxt = f.subScore + "/100";
                    subCol = f.subScore >= 75 ? 0xFF4ADE80 : (f.subScore >= 45 ? 0xFFFACC15 : 0xFFF87171);
                }
                TextView tvSub = makeText(ctx, subTxt, 11.2f, subCol, true);
                rMid.addView(tvSub, lpWrapWrap(ctx, 8, 0, 0, 0));

                // Plain-language explanation
                TextView tvExp = makeText(ctx, fa ? f.explainFa : f.explainEn, 11f, 0xFF94A3B8, false);
                tvExp.setLineSpacing(dp(ctx, 2), 1f);
                applyDir(tvExp, fa);
                row.addView(tvExp, lpMatchWrap(ctx, 0, 0, 0, 0));

                content.addView(row, lpMatchWrap(ctx, 0, 0, 0, 7));
            }
        };

        btnEn.setOnClickListener(v -> { isPersian[0] = false; render.run(); });
        btnFa.setOnClickListener(v -> { isPersian[0] = true; render.run(); });
        render.run();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(0x00000000));
        }
        dialog.show();
    }

    private static int scoreColorForEval(FlowScorer.FlowEvaluation eval) {
        if (eval.score < 0) return 0xFF64748B;
        if (eval.stale && FlowScorer.MODE_SNAPSHOT.equals(eval.mode)) return 0xFF94A3B8;
        if (eval.score >= 80) return 0xFF22C55E;
        if (eval.score >= 62) return 0xFF4ADE80;
        if (eval.score >= 42) return 0xFFFACC15;
        return 0xFFEF4444;
    }

    private static void applyDir(TextView tv, boolean fa) {
        if (fa) {
            tv.setTextDirection(View.TEXT_DIRECTION_RTL);
            tv.setGravity(Gravity.RIGHT);
        } else {
            tv.setTextDirection(View.TEXT_DIRECTION_LTR);
            tv.setGravity(Gravity.LEFT);
        }
    }

    private static Button makeLangBtn(Context ctx, String text) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        b.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        return b;
    }

    private static void styleLangBtn(Context ctx, Button b, boolean active) {
        b.setTextColor(active ? 0xFFFFFFFF : 0xFF94A3B8);
        b.setBackground(makeRounded(ctx, active ? 0xFF0284C7 : 0xFF1E293B,
                active ? 0xFF38BDF8 : 0xFF334155, 8));
    }

    private static Button makeActionBtn(Context ctx, String text, int bg, int fg, int border) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        b.setPadding(dp(ctx, 10), dp(ctx, 9), dp(ctx, 10), dp(ctx, 9));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setBackground(makeRounded(ctx, bg, border, 10));
        return b;
    }

    private static TextView makeText(Context ctx, String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private static GradientDrawable makeRounded(Context ctx, int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(ctx, radiusDp));
        if (stroke != 0) d.setStroke(dp(ctx, 1), stroke);
        return d;
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static LinearLayout.LayoutParams lpMatchWrap(Context ctx, int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(ctx, l), dp(ctx, t), dp(ctx, r), dp(ctx, b));
        return lp;
    }

    private static LinearLayout.LayoutParams lpWrapWrap(Context ctx, int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(ctx, l), dp(ctx, t), dp(ctx, r), dp(ctx, b));
        return lp;
    }
}
