using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.Globalization;
using System.Runtime.InteropServices;

namespace NetPulse;

public sealed class TrayIconRenderer : IDisposable
{
    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool DestroyIcon(IntPtr hIcon);

    private string _lastKey = "";
    private Icon? _cachedIcon;

    public Icon Render(ProbeResult? res, MonitorEngine engine, AppPrefs prefs)
    {
        string top = "…";
        string sub = "NET";
        Color accent = Color.FromArgb(0x38, 0xBD, 0xF8);

        if (engine.IsPaused)
        {
            top = "II";
            sub = "PAUS";
            accent = Color.FromArgb(0x94, 0xA3, 0xB8);
        }
        else if (engine.IsNoNetwork)
        {
            top = "OFF";
            sub = "NET";
            accent = Color.FromArgb(0x64, 0x74, 0x8B);
        }
        else if (engine.WarmupPhase == MonitorEngine.PhaseCalculating)
        {
            top = Math.Max(1, engine.CalcSecondsLeft).ToString(CultureInfo.InvariantCulture);
            sub = "CALC";
            accent = Color.FromArgb(0x38, 0xBD, 0xF8);
        }
        else if (res != null)
        {
            if (res.QualityGrade == "OFFLINE")
            {
                top = "0"; sub = "OFF"; accent = Color.FromArgb(0xEF, 0x44, 0x44);
            }
            else if (res.QualityGrade == "INTRANET")
            {
                top = "INT"; sub = res.DnsPoisoned ? "DNS" : "DPI"; accent = Color.FromArgb(0xEF, 0x44, 0x44);
            }
            else
            {
                int mAvg = prefs.MetricAvgCount;
                int score = res.NotifScore(mAvg);
                int tcp = res.NotifTcpMs(mAvg);
                int rd = res.NotifRealMs(mAvg);
                accent = ScoreColor(score, res.QualityGrade);

                if (prefs.IconMode == AppPrefs.ICON_TCP_MS)
                {
                    top = tcp > 0 ? FormatIconMs(tcp) : "ERR";
                    sub = "TCP";
                }
                else if (prefs.IconMode == AppPrefs.ICON_REAL_MS)
                {
                    if (res.RealAttempted && rd > 0) { top = FormatIconMs(rd); sub = "RD"; }
                    else if (tcp > 0) { top = FormatIconMs(tcp); sub = "TCP"; }
                    else { top = "ERR"; sub = "NET"; }
                }
                else
                {
                    top = score.ToString(CultureInfo.InvariantCulture);
                    sub = engine.WarmupPhase == MonitorEngine.PhaseNormalising ? "~%" : "%";
                }
            }
        }

        bool isRec = SessionRecorder.IsRecording;
        string key = $"{top}|{sub}|{accent.ToArgb()}|{isRec}";
        if (_cachedIcon != null && key == _lastKey) return _cachedIcon;

        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = TextRenderingHint.AntiAliasGridFit;
            g.Clear(Color.FromArgb(0x0B, 0x0F, 0x17));

            using var borderPen = new Pen(accent, 2f);
            g.DrawRectangle(borderPen, 1, 1, 29, 29);

            float topSize = top.Length <= 2 ? 12.5f : (top.Length == 3 ? 9.5f : 7.5f);
            using var topFont = new Font("Segoe UI", topSize, FontStyle.Bold, GraphicsUnit.Pixel);
            using var subFont = new Font("Segoe UI", 8f, FontStyle.Bold, GraphicsUnit.Pixel);
            using var whiteBrush = new SolidBrush(Color.White);
            using var accentBrush = new SolidBrush(accent);
            using var sf = new StringFormat { Alignment = StringAlignment.Center, LineAlignment = StringAlignment.Near };

            g.DrawString(top, topFont, whiteBrush, new RectangleF(0, 3, 32, 16), sf);
            g.DrawString(sub, subFont, accentBrush, new RectangleF(0, 19, 32, 12), sf);

            if (isRec)
            {
                using var recBrush = new SolidBrush(Color.FromArgb(0xEF, 0x44, 0x44));
                g.FillEllipse(recBrush, 23, 3, 6, 6);
            }
        }

        IntPtr hIcon = bmp.GetHicon();
        try
        {
            Icon newIcon = (Icon)Icon.FromHandle(hIcon).Clone();
            _cachedIcon?.Dispose();
            _cachedIcon = newIcon;
            _lastKey = key;
            return _cachedIcon;
        }
        finally
        {
            DestroyIcon(hIcon);
        }
    }

    private static string FormatIconMs(int ms) =>
        ms < 1000 ? ms.ToString(CultureInfo.InvariantCulture) : string.Format(CultureInfo.InvariantCulture, "{0:F1}s", ms / 1000.0);

    public static Color ScoreColor(int score, string grade)
    {
        if (grade is "INTRANET" or "OFFLINE" || score < 20) return Color.FromArgb(0xEF, 0x44, 0x44);
        if (score >= 82) return Color.FromArgb(0x22, 0xC5, 0x5E);
        if (score >= 65) return Color.FromArgb(0x4A, 0xDE, 0x80);
        if (score >= 42) return Color.FromArgb(0xFA, 0xCC, 0x15);
        return Color.FromArgb(0xFB, 0x92, 0x3C);
    }

    public void Dispose()
    {
        _cachedIcon?.Dispose();
        _cachedIcon = null;
    }
}
