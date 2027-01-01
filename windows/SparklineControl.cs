using System.Drawing;
using System.Drawing.Drawing2D;

namespace NetPulse;

public sealed class SparklineControl : Control
{
    private const long MaxWindowMs = 5L * 60L * 1000L;
    private const long MinWindowMs = 15L * 1000L;
    private const long GapBreakMs = 35L * 1000L;

    private List<ProbeResult> _samples = [];

    public SparklineControl()
    {
        SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
        BackColor = Color.FromArgb(0x0F, 0x17, 0x2A);
        MinimumSize = new Size(200, 130);
    }

    public void SetSamples(List<ProbeResult> history)
    {
        _samples = history ?? [];
        Invalidate();
    }

    private static string FormatRelTick(long secAgo)
    {
        if (secAgo <= 0) return "now";
        if (secAgo % 60 == 0) return $"-{secAgo / 60}m";
        if (secAgo > 60) return $"-{secAgo / 60}m{secAgo % 60}s";
        return $"-{secAgo}s";
    }

    private static long[] PickRelativeTicks(long spanSec)
    {
        if (spanSec >= 240) return [300, 180, 60];
        if (spanSec >= 150) return [180, 120, 60];
        if (spanSec >= 90) return [120, 60, 30];
        if (spanSec >= 50) return [60, 30, 15];
        if (spanSec >= 30) return [40, 20, 10];
        return [20, 10, 5];
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        base.OnPaint(e);
        Graphics g = e.Graphics;
        g.SmoothingMode = SmoothingMode.AntiAlias;
        g.Clear(BackColor);

        float w = Width;
        float h = Height;
        float s = Math.Max(0.75f, (DeviceDpi > 0 ? DeviceDpi : 96) / 96f);
        if (w <= 20 * s || h <= 20 * s) return;

        using var gridPen = new Pen(Color.FromArgb(0x1E, 0x29, 0x3B), Math.Max(1f, s));
        using var divPen = new Pen(Color.FromArgb(0x64, 0x74, 0x8B), 1.2f * s) { DashPattern = [4f, 4f] };
        using var labelBrush = new SolidBrush(Color.FromArgb(0x64, 0x74, 0x8B));
        using var labelFont = new Font("Segoe UI", 8f);
        using var rangeFont = new Font("Segoe UI", 7.5f, FontStyle.Bold);

        float yLabelW = g.MeasureString("3000ms", labelFont).Width;
        float xLabelH = g.MeasureString("now", labelFont).Height;
        float padL = Math.Max(44f * s, yLabelW + 4f * s);
        float padR = 10f * s;
        float padT = 10f * s;
        float padB = Math.Max(32f * s, xLabelH + 18f * s);
        float chartW = Math.Max(1f, w - padL - padR);
        float chartH = Math.Max(1f, h - padT - padB);

        if (_samples.Count == 0)
        {
            for (int i = 0; i <= 2; i++)
            {
                float y = padT + chartH * i / 2f;
                g.DrawLine(gridPen, padL, y, w - padR, y);
                int val = 200 - 100 * i;
                g.DrawString($"{val}ms", labelFont, labelBrush, 2f * s, y - xLabelH * 0.45f);
            }
            g.DrawString("Waiting for probes…", labelFont, labelBrush, padL + 10f * s, padT + chartH * 0.45f);
            return;
        }

        long winEnd = _samples[^1].TimestampMs;
        if (winEnd <= 0) winEnd = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        long earliest = winEnd - MaxWindowMs;

        var visible = _samples.Where(r => r.TimestampMs >= earliest).ToList();
        if (visible.Count == 0) visible.Add(_samples[^1]);

        long firstTs = visible[0].TimestampMs;
        long spanMs = Math.Clamp(winEnd - firstTs, MinWindowMs, MaxWindowMs);
        long winStart = winEnd - spanMs;

        int maxMs = 200;
        foreach (var r in visible)
        {
            if (r.TcpMs > maxMs) maxMs = r.TcpMs;
            if (r.RealDelayMs > maxMs) maxMs = r.RealDelayMs;
        }
        maxMs = ((maxMs + 99) / 100) * 100;
        if (maxMs > 3000) maxMs = 3000;

        // Horizontal grid lines
        for (int i = 0; i <= 2; i++)
        {
            float y = padT + chartH * i / 2f;
            g.DrawLine(gridPen, padL, y, w - padR, y);
            int val = maxMs - (maxMs * i / 2);
            g.DrawString($"{val}ms", labelFont, labelBrush, 2f * s, y - xLabelH * 0.45f);
        }

        // Dynamic relative X-axis labels
        float timeY = h - xLabelH - 1f * s;
        float nowX = w - padR;
        using var sfRight = new StringFormat { Alignment = StringAlignment.Far };
        using var sfCenter = new StringFormat { Alignment = StringAlignment.Center };
        using var sfLeft = new StringFormat { Alignment = StringAlignment.Near };
        g.DrawString("now", labelFont, labelBrush, nowX, timeY, sfRight);

        long spanSec = Math.Max(1L, spanMs / 1000L);
        long[] ticks = PickRelativeTicks(spanSec);
        float nowW = g.MeasureString("now", labelFont).Width;
        float lastLabelLeftX = nowX - Math.Max(28f * s, nowW + 4f * s);
        for (int t = ticks.Length - 1; t >= 0; t--)
        {
            long secAgo = ticks[t];
            if (secAgo * 1000L > spanMs) continue;
            float frac = 1f - (float)(secAgo * 1000L) / spanMs;
            float tx = padL + frac * chartW;
            if (tx > lastLabelLeftX - 36f * s) continue;

            string txt = FormatRelTick(secAgo);
            if (tx < padL + 16f * s)
                g.DrawString(txt, labelFont, labelBrush, padL, timeY, sfLeft);
            else
                g.DrawString(txt, labelFont, labelBrush, tx, timeY, sfCenter);
            lastLabelLeftX = tx;
        }

        int count = visible.Count;
        float[] xs = new float[count];
        float[] tcpYs = new float[count];
        float[] realYs = new float[count];

        using var tcpPen = new Pen(Color.FromArgb(0x38, 0xBD, 0xF8), 2f * s) { StartCap = LineCap.Round, EndCap = LineCap.Round };
        using var realPen = new Pen(Color.FromArgb(0xF5, 0x9E, 0x0B), 2f * s) { StartCap = LineCap.Round, EndCap = LineCap.Round };
        using var tcpBrush = new SolidBrush(Color.FromArgb(0x38, 0xBD, 0xF8));
        using var realBrush = new SolidBrush(Color.FromArgb(0xF5, 0x9E, 0x0B));
        using var failBrush = new SolidBrush(Color.FromArgb(0xEF, 0x44, 0x44));
        using var rangePen = new Pen(Color.FromArgb(0x22, 0xC5, 0x5E), 1.6f * s) { StartCap = LineCap.Round, EndCap = LineCap.Round };
        using var rangeBrush = new SolidBrush(Color.FromArgb(0x4A, 0xDE, 0x80));

        PointF? prevTcpPt = null;
        PointF? prevRealPt = null;
        long prevTs = -1;
        float prevX = padL;
        float failR = 3f * s;

        for (int i = 0; i < count; i++)
        {
            var r = visible[i];
            float frac = Math.Clamp((float)(r.TimestampMs - winStart) / spanMs, 0f, 1f);
            float x = padL + frac * chartW;
            xs[i] = x;
            tcpYs[i] = -1f;
            realYs[i] = -1f;

            if (prevTs > 0 && (r.TimestampMs - prevTs) > GapBreakMs)
            {
                prevTcpPt = null;
                prevRealPt = null;
            }

            if (i > 0 && r.SessionBreak)
            {
                prevTcpPt = null;
                prevRealPt = null;
                float divX = (prevX + x) * 0.5f;
                g.DrawLine(divPen, divX, padT, divX, padT + chartH);
            }

            if (r.TcpSuccess && r.TcpMs > 0)
            {
                float y = padT + chartH * (1f - Math.Min(1f, (float)r.TcpMs / maxMs));
                tcpYs[i] = y;
                var pt = new PointF(x, y);
                if (prevTcpPt.HasValue) g.DrawLine(tcpPen, prevTcpPt.Value, pt);
                prevTcpPt = pt;
            }
            else prevTcpPt = null;

            if (r.RealAttempted && r.RealSuccess && r.RealDelayMs > 0)
            {
                float y = padT + chartH * (1f - Math.Min(1f, (float)r.RealDelayMs / maxMs));
                realYs[i] = y;
                var pt = new PointF(x, y);
                if (prevRealPt.HasValue) g.DrawLine(realPen, prevRealPt.Value, pt);
                prevRealPt = pt;
            }
            else prevRealPt = null;

            bool failed = (!r.TcpSuccess) || (r.RealAttempted && !r.RealSuccess) || r.DnsPoisoned;
            if (failed)
                g.FillEllipse(failBrush, x - failR, padT + s, failR * 2f, failR * 2f);

            prevTs = r.TimestampMs;
            prevX = x;
        }

        // Per-probe micro-dots (with DPI-scaled density guard)
        float lastRealDotX = -1000f, lastTcpDotX = -1000f;
        float dotR = 2f * s;
        float dotGap = 4f * s;
        for (int i = 0; i < count; i++)
        {
            bool isEdge = (i == 0 || i == count - 1);
            if (realYs[i] >= 0f && (isEdge || (xs[i] - lastRealDotX) >= dotGap))
            {
                g.FillEllipse(realBrush, xs[i] - dotR, realYs[i] - dotR, dotR * 2f, dotR * 2f);
                lastRealDotX = xs[i];
            }
            if (tcpYs[i] >= 0f && (isEdge || (xs[i] - lastTcpDotX) >= dotGap))
            {
                g.FillEllipse(tcpBrush, xs[i] - dotR, tcpYs[i] - dotR, dotR * 2f, dotR * 2f);
                lastTcpDotX = xs[i];
            }
        }

        // Dynamic bottom emerald range bracket showing active <=20-probe rolling window
        if (count >= 1)
        {
            int startIdx = count - 1;
            int activeCount = 1;
            for (int j = count - 1; j > 0 && activeCount < 20; j--)
            {
                if (visible[j].SessionBreak) break;
                startIdx = j - 1;
                activeCount++;
            }
            float x1 = xs[startIdx];
            float x2 = xs[count - 1];
            float bracketY = padT + chartH + 9f * s;
            float tickH = 4f * s;
            string tag = $"{activeCount}p";
            float tagW = g.MeasureString(tag, rangeFont).Width + 6f * s;
            float tagH = g.MeasureString(tag, rangeFont).Height;

            g.DrawLine(rangePen, x1, bracketY - tickH, x1, bracketY);
            g.DrawLine(rangePen, x2, bracketY - tickH, x2, bracketY);

            float spanX = x2 - x1;
            if (spanX >= tagW + 6f * s)
            {
                float midX = (x1 + x2) * 0.5f;
                g.DrawLine(rangePen, x1, bracketY, midX - tagW * 0.5f, bracketY);
                g.DrawLine(rangePen, midX + tagW * 0.5f, bracketY, x2, bracketY);
                g.DrawString(tag, rangeFont, rangeBrush, midX, bracketY - tagH * 0.5f, sfCenter);
            }
            else
            {
                if (spanX > s) g.DrawLine(rangePen, x1, bracketY, x2, bracketY);
                g.DrawString(tag, rangeFont, rangeBrush, Math.Max(padL + 20f * s, x1 - 4f * s), bracketY - tagH * 0.5f, sfRight);
            }
        }
    }
}
