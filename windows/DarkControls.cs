using System.Drawing;
using System.Drawing.Drawing2D;

namespace NetPulse;

/// <summary>
/// Anti-aliased rounded card panel with subtle 1px border (no jagged WinForms edges).
/// </summary>
public class RoundedCard : Panel
{
    public int CornerRadius { get; set; } = 12;
    public Color FillColor { get; set; } = Color.FromArgb(0x13, 0x1B, 0x2E);
    public Color BorderColor { get; set; } = Color.FromArgb(0x23, 0x30, 0x47);
    public float BorderWidth { get; set; } = 1f;

    public RoundedCard()
    {
        SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
        BackColor = Color.Transparent;
    }

    protected override void OnPaintBackground(PaintEventArgs e)
    {
        if (Parent != null)
        {
            using var bg = new SolidBrush(Parent.BackColor);
            e.Graphics.FillRectangle(bg, ClientRectangle);
        }
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        var g = e.Graphics;
        g.SmoothingMode = SmoothingMode.AntiAlias;
        float s = Math.Max(0.75f, (DeviceDpi > 0 ? DeviceDpi : 96) / 96f);
        float bw = BorderWidth > 0 ? Math.Max(1f, BorderWidth * s) : 0f;
        var rect = new RectangleF(bw * 0.5f, bw * 0.5f, Math.Max(1, Width - bw - 0.5f), Math.Max(1, Height - bw - 0.5f));
        using var path = BuildRoundedPath(rect, CornerRadius * s);
        using var fill = new SolidBrush(FillColor);
        g.FillPath(fill, path);
        if (bw > 0 && BorderColor.A > 0)
        {
            using var pen = new Pen(BorderColor, bw);
            g.DrawPath(pen, path);
        }
    }

    public static GraphicsPath BuildRoundedPath(RectangleF rect, float radius)
    {
        float d = Math.Min(radius * 2f, Math.Min(rect.Width, rect.Height));
        var path = new GraphicsPath();
        if (d <= 0.5f)
        {
            path.AddRectangle(rect);
            return path;
        }
        path.AddArc(rect.X, rect.Y, d, d, 180, 90);
        path.AddArc(rect.Right - d, rect.Y, d, d, 270, 90);
        path.AddArc(rect.Right - d, rect.Bottom - d, d, d, 0, 90);
        path.AddArc(rect.X, rect.Bottom - d, d, d, 90, 90);
        path.CloseFigure();
        return path;
    }
}

/// <summary>
/// Crisp custom-painted rounded button with smooth hover/press feedback and clean DPI text centering.
/// </summary>
public sealed class ModernButton : Control
{
    private bool _hover;
    private bool _pressed;

    public int CornerRadius { get; set; } = 8;
    public Color FillColor { get; set; } = Color.FromArgb(0x1E, 0x29, 0x3B);
    public Color HoverColor { get; set; } = Color.FromArgb(0x28, 0x37, 0x4E);
    public Color BorderColor { get; set; } = Color.FromArgb(0x33, 0x41, 0x55);
    public ContentAlignment TextAlign { get; set; } = ContentAlignment.MiddleCenter;

    public ModernButton()
    {
        SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw | ControlStyles.SupportsTransparentBackColor, true);
        BackColor = Color.Transparent;
        ForeColor = Color.FromArgb(0xF8, 0xFA, 0xFC);
        Font = new Font("Segoe UI", 9f, FontStyle.Bold);
        Cursor = Cursors.Hand;
        Height = 34;
    }

    protected override void OnTextChanged(EventArgs e)
    {
        base.OnTextChanged(e);
        Invalidate();
    }

    protected override void OnEnabledChanged(EventArgs e)
    {
        base.OnEnabledChanged(e);
        Invalidate();
    }

    protected override void OnMouseEnter(EventArgs e) { _hover = true; Invalidate(); base.OnMouseEnter(e); }
    protected override void OnMouseLeave(EventArgs e) { _hover = false; _pressed = false; Invalidate(); base.OnMouseLeave(e); }
    protected override void OnMouseDown(MouseEventArgs e) { if (e.Button == MouseButtons.Left) { _pressed = true; Invalidate(); } base.OnMouseDown(e); }
    protected override void OnMouseUp(MouseEventArgs e) { _pressed = false; Invalidate(); base.OnMouseUp(e); }

    protected override void OnPaintBackground(PaintEventArgs e)
    {
        Color parentBg = Parent is RoundedCard rc ? rc.FillColor : (Parent?.BackColor ?? Color.FromArgb(0x0B, 0x0F, 0x17));
        if (parentBg == Color.Transparent) parentBg = Color.FromArgb(0x13, 0x1B, 0x2E);
        using var bg = new SolidBrush(parentBg);
        e.Graphics.FillRectangle(bg, ClientRectangle);
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        var g = e.Graphics;
        g.SmoothingMode = SmoothingMode.AntiAlias;
        float s = Math.Max(0.75f, (DeviceDpi > 0 ? DeviceDpi : 96) / 96f);
        float bw = Math.Max(1f, s);
        var rect = new RectangleF(bw * 0.5f, bw * 0.5f, Math.Max(1, Width - bw - 0.5f), Math.Max(1, Height - bw - 0.5f));
        Color bgCol = !Enabled ? Color.FromArgb(0x14, 0x1C, 0x2B)
            : _pressed ? ControlPaint.Dark(FillColor, 0.08f)
            : _hover ? HoverColor : FillColor;

        using var path = RoundedCard.BuildRoundedPath(rect, CornerRadius * s);
        using var fill = new SolidBrush(bgCol);
        g.FillPath(fill, path);

        if (BorderColor.A > 0)
        {
            using var pen = new Pen(Enabled ? BorderColor : Color.FromArgb(0x1E, 0x29, 0x3B), bw);
            g.DrawPath(pen, path);
        }

        Color fg = Enabled ? ForeColor : Color.FromArgb(0x64, 0x74, 0x8B);
        TextFormatFlags flags = TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis | TextFormatFlags.NoPrefix | TextFormatFlags.SingleLine;
        flags |= TextAlign == ContentAlignment.MiddleLeft ? TextFormatFlags.Left : TextFormatFlags.HorizontalCenter;
        int padH = (int)Math.Round(8 * s);
        var textRect = new Rectangle(Padding.Left + padH, 0, Math.Max(1, Width - Padding.Horizontal - padH * 2), Height);
        TextRenderer.DrawText(g, Text, Font, textRect, fg, flags);
    }
}

/// <summary>
/// Dark theme renderer for the Windows System Tray context menu.
/// </summary>
public sealed class DarkMenuRenderer : ToolStripProfessionalRenderer
{
    public DarkMenuRenderer() : base(new DarkColorTable()) { }

    protected override void OnRenderItemText(ToolStripItemTextRenderEventArgs e)
    {
        e.TextColor = Color.FromArgb(0xF1, 0xF5, 0xF9);
        base.OnRenderItemText(e);
    }

    private sealed class DarkColorTable : ProfessionalColorTable
    {
        public override Color ToolStripDropDownBackground => Color.FromArgb(0x13, 0x1B, 0x2E);
        public override Color MenuBorder => Color.FromArgb(0x33, 0x41, 0x55);
        public override Color MenuItemBorder => Color.FromArgb(0x38, 0xBD, 0xF8);
        public override Color MenuItemSelected => Color.FromArgb(0x1E, 0x29, 0x3B);
        public override Color ImageMarginGradientBegin => Color.FromArgb(0x13, 0x1B, 0x2E);
        public override Color ImageMarginGradientMiddle => Color.FromArgb(0x13, 0x1B, 0x2E);
        public override Color ImageMarginGradientEnd => Color.FromArgb(0x13, 0x1B, 0x2E);
        public override Color SeparatorDark => Color.FromArgb(0x27, 0x34, 0x4A);
        public override Color SeparatorLight => Color.FromArgb(0x27, 0x34, 0x4A);
    }
}
