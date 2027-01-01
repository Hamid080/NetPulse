using System.Drawing;
using System.Runtime.CompilerServices;

namespace NetPulse;

/// <summary>
/// Idempotent 96-DPI baseline layout scaler for PerMonitorV2 WinForms UIs.
/// Captures each control's logical 96-DPI metrics once in a ConditionalWeakTable
/// and always rescales from those exact base values so repeated DPI / resolution
/// changes (e.g. 96 -> 144 -> 120 -> 96 -> 192) never accumulate rounding drift
/// or double-scale controls.
/// </summary>
public static class DpiLayout
{
    private sealed class BaseMetrics
    {
        public int BaseWidth;
        public int BaseHeight;
        public Size BaseMinSize;
        public Size BaseMaxSize;
        public Padding BasePadding;
        public Padding BaseMargin;
        public bool ScaleWidth;
        public bool ScaleHeight;
        public bool ScaleFillMinHeight;
        public bool ScaleMaxWidth;
        public bool ScaleMaxHeight;
    }

    private static readonly ConditionalWeakTable<Control, BaseMetrics> Metrics = new();

    public static float GetScale(Control c)
    {
        int dpi = 96;
        try { dpi = c.DeviceDpi > 0 ? c.DeviceDpi : 96; } catch { dpi = 96; }
        return Math.Clamp(dpi / 96f, 0.75f, 3.5f);
    }

    public static int S(int basePx, float scale) => (int)Math.Round(basePx * scale);

    public static Size S(Size baseSize, float scale) =>
        new(baseSize.Width > 0 ? S(baseSize.Width, scale) : baseSize.Width,
            baseSize.Height > 0 ? S(baseSize.Height, scale) : baseSize.Height);

    public static Padding S(Padding p, float scale) =>
        new(S(p.Left, scale), S(p.Top, scale), S(p.Right, scale), S(p.Bottom, scale));

    /// <summary>
    /// Recursively captures current control metrics as 96-DPI baselines (idempotent:
    /// controls already captured are not overwritten).
    /// </summary>
    public static void CaptureTree(Control root)
    {
        if (root == null) return;
        CaptureOne(root);
        foreach (Control child in root.Controls)
        {
            CaptureTree(child);
        }
    }

    public static void CaptureOne(Control c, bool? forceScaleWidth = null, bool? forceScaleHeight = null)
    {
        if (c == null) return;
        if (Metrics.TryGetValue(c, out _)) return;

        bool isDockFill = c.Dock == DockStyle.Fill;
        bool isDockTopBottom = c.Dock == DockStyle.Top || c.Dock == DockStyle.Bottom;
        bool isDockLeftRight = c.Dock == DockStyle.Left || c.Dock == DockStyle.Right;

        bool scaleW = forceScaleWidth ?? (!c.AutoSize && !isDockFill && !isDockTopBottom && c is not Form);
        bool scaleH = forceScaleHeight ?? (!c.AutoSize && !isDockFill && !isDockLeftRight && c is not Form);
        bool scaleFillMinH = false;

        // ModernButtons placed in AutoSize TableLayoutPanel rows with Dock=Fill (e.g. MakeButtonGrid)
        // must still scale their height with DPI so text never gets cramped or clipped at 125%-200%.
        if (c is ModernButton && isDockFill && c.Parent is TableLayoutPanel parentTlp && parentTlp.AutoSize && c.Height > 0)
        {
            scaleFillMinH = true;
        }

        // Preserve explicit sizes for AutoSize-disabled containers/buttons/charts/inputs
        if (c is Label or LinkLabel or TableLayoutPanel or FlowLayoutPanel)
        {
            if (c.AutoSize)
            {
                scaleW = false;
                scaleH = false;
            }
        }
        if (c is RoundedCard rc && rc.AutoSize)
        {
            scaleH = false;
            if (rc.Dock == DockStyle.Top || rc.Dock == DockStyle.Fill) scaleW = false;
        }

        var m = new BaseMetrics
        {
            BaseWidth = c.Width,
            BaseHeight = c.Height,
            BaseMinSize = c.MinimumSize,
            BaseMaxSize = c.MaximumSize,
            BasePadding = c.Padding,
            BaseMargin = c.Margin,
            ScaleWidth = scaleW,
            ScaleHeight = scaleH,
            ScaleFillMinHeight = scaleFillMinH,
            ScaleMaxWidth = c.MaximumSize.Width > 0,
            ScaleMaxHeight = c.MaximumSize.Height > 0
        };

        Metrics.Add(c, m);
    }

    /// <summary>
    /// Applies scaling from captured 96-DPI baselines to the entire subtree.
    /// Call with scale = DeviceDpi / 96f.
    /// </summary>
    public static void ApplyTree(Control root, float scale)
    {
        if (root == null) return;
        CaptureTree(root);
        root.SuspendLayout();
        try
        {
            ApplyOne(root, scale);
            foreach (Control child in root.Controls)
            {
                ApplyTreeInternal(child, scale);
            }
        }
        finally
        {
            root.ResumeLayout(true);
        }
    }

    private static void ApplyTreeInternal(Control c, float scale)
    {
        c.SuspendLayout();
        try
        {
            ApplyOne(c, scale);
            foreach (Control child in c.Controls)
            {
                ApplyTreeInternal(child, scale);
            }
        }
        finally
        {
            c.ResumeLayout(c.Controls.Count > 0);
        }
    }

    private static void ApplyOne(Control c, float scale)
    {
        if (!Metrics.TryGetValue(c, out var m)) return;

        c.Padding = S(m.BasePadding, scale);
        c.Margin = S(m.BaseMargin, scale);

        if (c is not Form && (m.BaseMinSize.Width > 0 || m.BaseMinSize.Height > 0))
        {
            c.MinimumSize = S(m.BaseMinSize, scale);
        }
        if (m.ScaleFillMinHeight && m.BaseHeight > 0)
        {
            int h = S(m.BaseHeight, scale);
            int minW = m.BaseMinSize.Width > 0 ? S(m.BaseMinSize.Width, scale) : 0;
            int minH = m.BaseMinSize.Height > 0 ? S(m.BaseMinSize.Height, scale) : 0;
            c.MinimumSize = new Size(minW, Math.Max(minH, h));
            if (c.Height != h) c.Height = h;
        }
        if (c is not Form && (m.ScaleMaxWidth || m.ScaleMaxHeight))
        {
            c.MaximumSize = new Size(
                m.ScaleMaxWidth ? S(m.BaseMaxSize.Width, scale) : m.BaseMaxSize.Width,
                m.ScaleMaxHeight ? S(m.BaseMaxSize.Height, scale) : m.BaseMaxSize.Height);
        }

        if (m.ScaleWidth && m.BaseWidth > 0)
        {
            int w = S(m.BaseWidth, scale);
            if (c.Width != w) c.Width = w;
        }
        if (m.ScaleHeight && m.BaseHeight > 0)
        {
            int h = S(m.BaseHeight, scale);
            if (c.Height != h) c.Height = h;
        }

        // Prevent AutoSize TableLayoutPanel / Label from keeping stale cached PreferredSize
        if (c is ModernButton mb)
        {
            mb.Invalidate();
        }
        else if (c is RoundedCard rc)
        {
            rc.Invalidate();
        }
        else if (c is SparklineControl sp)
        {
            sp.Invalidate();
        }
    }

    /// <summary>
    /// Updates the stored base width/height of a control (e.g. if intentionally resized in code).
    /// </summary>
    public static void UpdateBaseHeight(Control c, int baseHeightPx)
    {
        CaptureOne(c);
        if (Metrics.TryGetValue(c, out var m))
        {
            m.BaseHeight = baseHeightPx;
            m.ScaleHeight = true;
        }
    }

    /// <summary>
    /// Clamps a top-level Form cleanly inside its current monitor's WorkingArea
    /// so resolution drops, monitor disconnects, or DPI jumps never clip or hide the UI.
    /// </summary>
    public static void ClampFormToWorkingArea(Form form, int baseMinW, int baseMinH, float scale)
    {
        if (form == null || form.IsDisposed || form.WindowState == FormWindowState.Minimized) return;
        Rectangle wa;
        try { wa = Screen.FromControl(form).WorkingArea; }
        catch { wa = Screen.PrimaryScreen?.WorkingArea ?? new Rectangle(0, 0, 1280, 720); }

        int maxAllowedW = Math.Max(200, wa.Width);
        int maxAllowedH = Math.Max(200, wa.Height);
        int targetMinW = Math.Min(S(baseMinW, scale), maxAllowedW);
        int targetMinH = Math.Min(S(baseMinH, scale), maxAllowedH);
        form.MinimumSize = new Size(targetMinW, targetMinH);

        if (form.WindowState != FormWindowState.Normal) return;

        int w = Math.Min(Math.Max(form.Width, targetMinW), wa.Width);
        int h = Math.Min(Math.Max(form.Height, targetMinH), wa.Height);
        int x = form.Left;
        int y = form.Top;
        if (x + w > wa.Right) x = wa.Right - w;
        if (y + h > wa.Bottom) y = wa.Bottom - h;
        if (x < wa.Left) x = wa.Left;
        if (y < wa.Top) y = wa.Top;

        var newBounds = new Rectangle(x, y, w, h);
        if (form.Bounds != newBounds) form.Bounds = newBounds;
    }

    /// <summary>
    /// Measures a scaled horizontal wrap width for a container and applies MaximumSize
    /// to nested AutoSize labels so text wraps cleanly after DPI or window width changes.
    /// </summary>
    public static void RefreshWrappedLabels(Control container, int maxInnerWidth)
    {
        if (container == null || maxInnerWidth < 40) return;
        foreach (Control child in container.Controls)
        {
            if (child is Label lbl && lbl.AutoSize && lbl.Dock == DockStyle.None && lbl.Anchor != AnchorStyles.Right)
            {
                // Skip tiny badge/metric labels inside horizontal headers/tiles
                if (lbl.Parent is TableLayoutPanel tlp && tlp.ColumnCount > 1) continue;
                if (lbl.Parent is FlowLayoutPanel) continue;
                lbl.MaximumSize = new Size(Math.Max(40, maxInnerWidth), 0);
            }
            else if (child is RoundedCard or TableLayoutPanel)
            {
                int inner = Math.Max(40, maxInnerWidth - child.Padding.Horizontal - child.Margin.Horizontal);
                if (child is TableLayoutPanel subTlp && subTlp.ColumnCount > 1 && subTlp.ColumnStyles.Count == subTlp.ColumnCount)
                {
                    bool allPercent = true;
                    float totalPct = 0f;
                    foreach (ColumnStyle cs in subTlp.ColumnStyles)
                    {
                        if (cs.SizeType != SizeType.Percent || cs.Width <= 0f) { allPercent = false; break; }
                        totalPct += cs.Width;
                    }
                    if (allPercent && totalPct > 0f)
                    {
                        foreach (Control cell in subTlp.Controls)
                        {
                            if (cell is not (RoundedCard or TableLayoutPanel)) continue;
                            int col = subTlp.GetColumn(cell);
                            float pct = col >= 0 && col < subTlp.ColumnStyles.Count ? subTlp.ColumnStyles[col].Width : 0f;
                            int cellW = Math.Max(40, (int)Math.Round(inner * (pct / totalPct)) - cell.Padding.Horizontal - cell.Margin.Horizontal);
                            RefreshWrappedLabels(cell, cellW);
                        }
                        continue;
                    }
                }
                RefreshWrappedLabels(child, inner);
            }
        }
    }
}
