using Microsoft.Win32;
using System.Drawing;

namespace NetPulse;

/// <summary>
/// Plain-language bilingual (English / Persian) Help Guide modal for the Windows Diagnostics Suite.
/// Supports live EN / فارسی switching with proper RTL alignment for Persian.
/// </summary>
public sealed class DiagnosticHelpForm : Form
{
    private static readonly Color BgRoot = Color.FromArgb(0x0B, 0x0F, 0x17);
    private static readonly Color BgCard = Color.FromArgb(0x13, 0x1B, 0x2E);
    private static readonly Color BgHighlight = Color.FromArgb(0x17, 0x25, 0x54);
    private static readonly Color BgBtn = Color.FromArgb(0x1E, 0x29, 0x3B);
    private static readonly Color BgActive = Color.FromArgb(0x02, 0x84, 0xC7);
    private static readonly Color BorderSubtle = Color.FromArgb(0x24, 0x32, 0x49);
    private static readonly Color AccentCyan = Color.FromArgb(0x38, 0xBD, 0xF8);
    private static readonly Color FgPrimary = Color.FromArgb(0xF8, 0xFA, 0xFC);
    private static readonly Color FgSecondary = Color.FromArgb(0xCB, 0xD5, 0xE1);

    private const int BaseHelpW = 560;
    private const int BaseHelpH = 620;
    private const int BaseHelpMinW = 460;
    private const int BaseHelpMinH = 480;

    private readonly string? _focusTopic;
    private readonly Label _lblTitle;
    private readonly ModernButton _btnEn;
    private readonly ModernButton _btnFa;
    private readonly ModernButton _btnClose;
    private readonly FlowLayoutPanel _content;
    private readonly Font _cardTitleFont = new("Segoe UI", 10f, FontStyle.Bold);
    private readonly Font _cardBodyFont = new("Segoe UI", 9.2f);
    private bool _isPersian;
    private bool _isResizingCards;
    private float _appliedScale = 1f;

    public DiagnosticHelpForm(string? focusTopic = null)
    {
        _focusTopic = focusTopic;
        Text = "NetPulse — Diagnostics Guide";
        AutoScaleMode = AutoScaleMode.None;
        Size = new Size(BaseHelpW, BaseHelpH);
        MinimumSize = new Size(BaseHelpMinW, BaseHelpMinH);
        StartPosition = FormStartPosition.CenterParent;
        BackColor = BgRoot;
        ForeColor = FgPrimary;
        Font = new Font("Segoe UI", 9.5f);
        FormBorderStyle = FormBorderStyle.Sizable;
        MaximizeBox = false;
        MinimizeBox = false;

        var topBar = new TableLayoutPanel
        {
            Dock = DockStyle.Top,
            ColumnCount = 3,
            RowCount = 1,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            Padding = new Padding(14, 10, 14, 6),
            BackColor = BgRoot
        };
        topBar.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
        topBar.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        topBar.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));

        _lblTitle = new Label
        {
            Text = "Diagnostics Guide",
            Font = new Font("Segoe UI", 12.5f, FontStyle.Bold),
            ForeColor = FgPrimary,
            AutoSize = true,
            Anchor = AnchorStyles.Left,
            Margin = new Padding(0, 2, 8, 2)
        };
        topBar.Controls.Add(_lblTitle, 0, 0);

        _btnEn = new ModernButton
        {
            Text = "EN",
            Width = 52,
            Height = 28,
            CornerRadius = 7,
            Anchor = AnchorStyles.Right,
            Margin = new Padding(0, 0, 6, 0),
            Font = new Font("Segoe UI", 9f, FontStyle.Bold)
        };
        _btnEn.Click += (_, _) => { _isPersian = false; RenderSections(); };
        topBar.Controls.Add(_btnEn, 1, 0);

        _btnFa = new ModernButton
        {
            Text = "فارسی",
            Width = 66,
            Height = 28,
            CornerRadius = 7,
            Anchor = AnchorStyles.Right,
            Margin = new Padding(0),
            Font = new Font("Segoe UI", 9f, FontStyle.Bold)
        };
        _btnFa.Click += (_, _) => { _isPersian = true; RenderSections(); };
        topBar.Controls.Add(_btnFa, 2, 0);

        var bottomBar = new Panel
        {
            Dock = DockStyle.Bottom,
            Height = 48,
            Padding = new Padding(14, 6, 14, 10),
            BackColor = BgRoot
        };

        _btnClose = new ModernButton
        {
            Text = "Close",
            Dock = DockStyle.Fill,
            FillColor = BgBtn,
            HoverColor = Color.FromArgb(0x28, 0x37, 0x4E),
            ForeColor = FgSecondary,
            BorderColor = BorderSubtle,
            CornerRadius = 8,
            Font = new Font("Segoe UI", 9.5f, FontStyle.Bold)
        };
        _btnClose.Click += (_, _) => Close();
        bottomBar.Controls.Add(_btnClose);

        _content = new FlowLayoutPanel
        {
            Dock = DockStyle.Fill,
            FlowDirection = FlowDirection.TopDown,
            WrapContents = false,
            AutoScroll = true,
            BackColor = BgRoot,
            Padding = new Padding(14, 4, 14, 8)
        };
        _content.SizeChanged += (_, _) => ResizeCards();

        Controls.Add(_content);
        Controls.Add(topBar);
        Controls.Add(bottomBar);

        DpiLayout.CaptureTree(this);
        _appliedScale = DpiLayout.GetScale(this);
        Size = new Size(DpiLayout.S(BaseHelpW, _appliedScale), DpiLayout.S(BaseHelpH, _appliedScale));
        DpiLayout.ApplyTree(this, _appliedScale);
        DpiLayout.ClampFormToWorkingArea(this, BaseHelpMinW, BaseHelpMinH, _appliedScale);

        SystemEvents.DisplaySettingsChanged += OnDisplaySettingsChanged;
        RenderSections();
    }

    protected override void OnDpiChanged(DpiChangedEventArgs e)
    {
        base.OnDpiChanged(e);
        if (IsDisposed) return;
        _appliedScale = Math.Clamp(e.DeviceDpiNew / 96f, 0.75f, 3.5f);
        SuspendLayout();
        try
        {
            if (WindowState == FormWindowState.Normal && e.SuggestedRectangle.Width > 0 && e.SuggestedRectangle.Height > 0)
            {
                MinimumSize = Size.Empty;
                Bounds = e.SuggestedRectangle;
            }
            DpiLayout.ApplyTree(this, _appliedScale);
            DpiLayout.ClampFormToWorkingArea(this, BaseHelpMinW, BaseHelpMinH, _appliedScale);
            ResizeCards();
        }
        finally
        {
            ResumeLayout(true);
            Invalidate(true);
        }
    }

    private void OnDisplaySettingsChanged(object? sender, EventArgs e)
    {
        if (IsDisposed || !IsHandleCreated) return;
        try
        {
            BeginInvoke(() =>
            {
                if (IsDisposed) return;
                _appliedScale = DpiLayout.GetScale(this);
                DpiLayout.ApplyTree(this, _appliedScale);
                DpiLayout.ClampFormToWorkingArea(this, BaseHelpMinW, BaseHelpMinH, _appliedScale);
                ResizeCards();
                Invalidate(true);
            });
        }
        catch { }
    }

    protected override void OnFormClosed(FormClosedEventArgs e)
    {
        try { SystemEvents.DisplaySettingsChanged -= OnDisplaySettingsChanged; } catch { }
        base.OnFormClosed(e);
    }

    protected override void Dispose(bool disposing)
    {
        base.Dispose(disposing);
        if (disposing)
        {
            _cardTitleFont.Dispose();
            _cardBodyFont.Dispose();
        }
    }

    private void RenderSections()
    {
        _btnEn.FillColor = !_isPersian ? BgActive : BgBtn;
        _btnEn.ForeColor = !_isPersian ? Color.White : FgSecondary;
        _btnEn.BorderColor = !_isPersian ? AccentCyan : BorderSubtle;
        _btnEn.Invalidate();

        _btnFa.FillColor = _isPersian ? BgActive : BgBtn;
        _btnFa.ForeColor = _isPersian ? Color.White : FgSecondary;
        _btnFa.BorderColor = _isPersian ? AccentCyan : BorderSubtle;
        _btnFa.Invalidate();

        _lblTitle.Text = _isPersian ? "راهنمای کامل تست‌های تشخیصی" : "Diagnostics Guide";
        _btnClose.Text = _isPersian ? "بستن" : "Close";

        _content.SuspendLayout();
        var oldCards = _content.Controls.Cast<Control>().ToList();
        _content.Controls.Clear();
        foreach (var old in oldCards) old.Dispose();

        var sections = _isPersian ? GetPersianSections() : GetEnglishSections();
        int cardW = Math.Max(DpiLayout.S(240, _appliedScale), _content.ClientSize.Width - _content.Padding.Horizontal - DpiLayout.S(8, _appliedScale));

        foreach (var (key, title, body) in sections)
        {
            bool hi = !string.IsNullOrEmpty(_focusTopic) && string.Equals(_focusTopic, key, StringComparison.OrdinalIgnoreCase);
            var card = new RoundedCard
            {
                FillColor = hi ? BgHighlight : BgCard,
                BorderColor = hi ? AccentCyan : BorderSubtle,
                CornerRadius = 10,
                Width = cardW,
                AutoSize = true,
                AutoSizeMode = AutoSizeMode.GrowAndShrink,
                Padding = new Padding(12, 10, 12, 10),
                Margin = new Padding(0, 0, 0, 8),
                RightToLeft = _isPersian ? RightToLeft.Yes : RightToLeft.No
            };

            var stack = new TableLayoutPanel
            {
                ColumnCount = 1,
                RowCount = 2,
                Dock = DockStyle.Fill,
                AutoSize = true,
                AutoSizeMode = AutoSizeMode.GrowAndShrink,
                BackColor = Color.Transparent,
                RightToLeft = _isPersian ? RightToLeft.Yes : RightToLeft.No
            };
            stack.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));

            var lblH = new Label
            {
                Text = title,
                Font = _cardTitleFont,
                ForeColor = AccentCyan,
                AutoSize = true,
                Margin = new Padding(0, 0, 0, 5),
                RightToLeft = _isPersian ? RightToLeft.Yes : RightToLeft.No
            };
            var lblB = new Label
            {
                Text = body,
                Font = _cardBodyFont,
                ForeColor = FgSecondary,
                AutoSize = true,
                Margin = new Padding(0),
                RightToLeft = _isPersian ? RightToLeft.Yes : RightToLeft.No
            };

            stack.Controls.Add(lblH, 0, 0);
            stack.Controls.Add(lblB, 0, 1);
            card.Controls.Add(stack);
            _content.Controls.Add(card);
        }

        // Capture 96-DPI baselines once and scale dynamically to avoid double-scaling on DPI/resolution change.
        DpiLayout.ApplyTree(_content, _appliedScale);
        ResizeCards();
        _content.ResumeLayout(true);
    }

    private void ResizeCards()
    {
        if (_isResizingCards || IsDisposed || _content == null) return;
        _isResizingCards = true;
        try
        {
            int padH = DpiLayout.S(32, _appliedScale);
            int cardW = Math.Max(DpiLayout.S(240, _appliedScale), _content.ClientSize.Width - _content.Padding.Horizontal - DpiLayout.S(8, _appliedScale));
            _content.SuspendLayout();
            try
            {
                foreach (Control c in _content.Controls)
                {
                    c.MinimumSize = new Size(cardW, 0);
                    c.MaximumSize = new Size(cardW, 0);
                    if (c.Width != cardW) c.Width = cardW;
                    if (c.Controls.Count > 0 && c.Controls[0] is TableLayoutPanel tbl)
                    {
                        foreach (Control child in tbl.Controls)
                            child.MaximumSize = new Size(Math.Max(120, cardW - padH), 0);
                    }
                }
            }
            finally
            {
                _content.ResumeLayout(true);
            }
        }
        finally
        {
            _isResizingCards = false;
        }
    }

    private static (string Key, string Title, string Body)[] GetEnglishSections() =>
    [
        ("quic", "What is 'QUIC blocked' (HTTP/3)?",
            "QUIC (the foundation of HTTP/3) is a modern UDP-based transport built to make websites, YouTube, and video calls faster:\n"
            + "• Why it exists: Faster initial page loads, no full-page freeze when 1 packet drops (no head-of-line blocking), and smooth Wi-Fi ↔ 4G switching.\n"
            + "• Why it's often blocked in Iran: QUIC encrypts headers from packet #1, making DPI inspection expensive — so ISPs block UDP/443 to force browsers back to TCP/443 and block QUIC-based VPNs.\n"
            + "• Real-world impact: ~5–10% on stable Wi-Fi, ~15–30% smoother browsing/video on lossy mobile links, and ~0% impact on TCP-based tools (like SSH, Codex CLI, or Antigravity/agy).\n"
            + "• Health Score stays pure: NetPulse does not subtract from your score for QUIC — it only shows this tag when UDP/443 is blocked."),

        ("attribution", "1. 3-Way Fault Attribution (Where is the problem?)",
            "Tests 3 layers at once so you know whether a slowdown is your Wi-Fi/router, a domestic outage, or international filtering:\n"
            + "• Tier 1 (Local Gateway): Checks your router/modem link.\n"
            + "• Tier 2 (Domestic IR): Checks clean Iranian websites (Aparat, Digikala, Shaparak).\n"
            + "• Tier 3 (International): Checks Cloudflare, Google, and GitHub.\n"
            + "If Tier 1 & 2 pass but Tier 3 fails, your modem and line are fine — the disruption is on the international path."),

        ("dns", "2. DNS & Encrypted DNS Lab (Fake Address Book Check)",
            "DNS is the internet's phonebook that turns site names into IP addresses.\n"
            + "• DNS Poisoning: The ISP returns a fake dead-end IP (like 10.10.34.x) or forces Google SafeSearch (216.239.38.120).\n"
            + "• Bare-IP DoH & DoT: Tests which encrypted DNS providers (Quad9 9.9.9.9, Google 8.8.8.8, AdGuard 94.140.14.14, Cloudflare 1.1.1.1) are open on your ISP right now."),

        ("dpi", "3. DPI & Mid-Stream Download Stall (Why downloads freeze)",
            "Deep Packet Inspection (DPI) inspects traffic even after a site starts loading:\n"
            + "• TLS/SNI Reset: The connection opens, then gets cut when your PC sends the website name.\n"
            + "• Mid-Stream Stall (512 KB): Downloads start normally, then freeze around 5 KB, 41 KB, or 256 KB (common with GitHub, Fastly, apt/pip). This test downloads 512 KB to catch freezes that quick pings miss."),

        ("vpn", "4. VPN & UDP/QUIC Readiness (Which VPN works right now?)",
            "The internet uses two main roads: TCP (traditional) and UDP/QUIC (faster; used by calls, HTTP/3, WireGuard, Hysteria2, and TUIC).\n"
            + "• If UDP/QUIC is OPEN: WireGuard, Hysteria2, and TUIC can work well.\n"
            + "• If UDP/QUIC is BLOCKED: Switch to TCP-based VPNs (like VLESS Reality / XHTTP + TLS Fragment) on port 443."),

        ("speed", "5. Smart Speedtest (1-Stream vs 4-Stream Throttling)",
            "Compares a single download connection against 4 parallel connections.\n"
            + "Some ISPs cap each individual connection to ~50% of your real line speed. If 1-Stream is under 70% of 4-Stream, single-connection throttling is active."),

        ("export", "6. Offline HTML Report & IP Redaction",
            "Saves the full checkup as a clean offline HTML file in your Downloads folder (ready to view, print, or save as PDF). Turn on 'Redact IP' to hide your real IP address (e.g. 5.213.x.x) before sharing.")
    ];

    private static (string Key, string Title, string Body)[] GetPersianSections() =>
    [
        ("quic", "برچسب «QUIC blocked» (HTTP/3) یعنی چه؟",
            "پروتکل QUIC (پایه HTTP/3) یک مسیر مدرن روی UDP است که برای سریع‌تر کردن وب‌گردی و ویدیو ساخته شده:\n"
            + "• مزایای اصلی: باز شدن سریع‌تر سایت‌ها، قفل نشدن کل صفحه هنگام گم شدن یک بسته (پکت‌لاس)، و قطع نشدن اتصال موقع جابه‌جایی بین Wi-Fi و 4G/5G.\n"
            + "• چرا در ایران اغلب بسته است؟ چون QUIC از همان ابتدا رمزنگاری شده و فیلتر کردن آن برای DPI سخت است؛ اپراتورها پورت UDP/443 را می‌بندند تا مرورگر به TCP برگردد و VPNهای مبتنی بر QUIC از کار بیفتند.\n"
            + "• اثر واقعی روی تجربه کاربری: روی Wi-Fi سالم حدود ۵ تا ۱۰٪، روی موبایل پرنوسان حدود ۱۵ تا ۳۰٪ روان‌تر شدن وب و ویدیو؛ و روی ابزارهای مبتنی بر TCP (مثل SSH، Codex CLI و agy) تقریباً ۰٪ اثر دارد.\n"
            + "• نمره سلامت تغییر نمی‌کند: NetPulse بابت این موضوع از نمره شما کم نمی‌کند و این برچسب فقط هنگام مسدود بودن QUIC ظاهر می‌شود."),

        ("attribution", "۱. تفکیک سه‌لایه خطا (مشکل از مودم است یا اینترنت بین‌الملل؟)",
            "این تست همزمان ۳ لایه را بررسی می‌کند تا دقیق بفهمید مشکل کجاست:\n"
            + "• لایه ۱ (مودم/گیت‌وی): سلامت ارتباط سیستم با روتر یا Wi-Fi.\n"
            + "• لایه ۲ (اینترنت داخلی ایران): دسترسی به سایت‌های تمیز داخلی (آپارات، دیجی‌کالا، شاپرک).\n"
            + "• لایه ۳ (بین‌الملل): دسترسی به کلادفلر، گوگل و گیت‌هاب.\n"
            + "اگر لایه ۱ و ۲ سالم باشند ولی لایه ۳ خطا بدهد، مودم شما سالم است و اختلال دقیقاً روی مسیر بین‌الملل است."),

        ("dns", "۲. آزمایشگاه DNS و DNS رمزنگاری‌شده (بررسی دفترچه تلفن جعلی)",
            "DNS مثل دفترچه تلفن اینترنت است که اسم سایت را به آدرس عددی (IP) تبدیل می‌کند.\n"
            + "• دستکاری DNS: اپراتور عمداً آدرس بن‌بست جعلی (مثل 10.10.34.x) یا آدرس اجباری SafeSearch گوگل (216.239.38.120) برمی‌گرداند.\n"
            + "• تست DoH و DoT: بررسی می‌کند روی خط فعلی شما کدام DNS امن (Quad9، گوگل، ادگارد، کلادفلر) باز است تا دقیقاً همان را استفاده کنید."),

        ("dpi", "۳. تست DPI و قفل شدن دانلود وسط راه (چرا دانلودها گیر می‌کنند؟)",
            "سیستم فیلترینگ هوشمند (DPI) حتی بعد از باز شدن اتصال، محتوای عبور کرده را بررسی می‌کند:\n"
            + "• قطع در مرحله TLS/SNI: اتصال باز می‌شود ولی به محض ارسال نام سایت، وسط راه قطع می‌شود.\n"
            + "• قفل شدن وسط دانلود (۵۱۲ کیلوبایت): دانلود اولش شروع می‌شود ولی سر ۵، ۴۱ یا ۲۵۶ کیلوبایت منجمد می‌شود (مشکل معروف گیت‌هاب و Fastly). این تست ۵۱۲ کیلوبایت واقعی دانلود می‌کند تا این قفل شدن را شکار کند."),

        ("vpn", "۴. آمادگی VPN و تست UDP/QUIC (الان کدام VPN کار می‌کند؟)",
            "اینترنت دو مسیر اصلی دارد: TCP (معمولی) و UDP/QUIC (سریع‌تر؛ مخصوص تماس‌ها، HTTP/3 و VPNهای WireGuard، Hysteria2 و TUIC).\n"
            + "• اگر UDP/QUIC باز باشد: پروتکل‌های سریع مثل WireGuard و Hysteria2 معمولاً خوب کار می‌کنند.\n"
            + "• اگر UDP/QUIC بسته باشد: سراغ VPNهای مبتنی بر TCP (مثل VLESS Reality / XHTTP با Fragment) روی پورت 443 بروید."),

        ("speed", "۵. تست سرعت هوشمند (کشف محدودیت روی هر اتصال تکی)",
            "سرعت ۱ اتصال تکی را با ۴ اتصال همزمان مقایسه می‌کند.\n"
            + "بعضی اپراتورها سرعت هر اتصال تکی را به حدود نصف ظرفیت واقعی محدود می‌کنند. اگر سرعت ۱ اتصال کمتر از ۷۰٪ سرعت ۴ اتصال باشد، یعنی روی خط شما «محدودیت تک‌جریانه» فعال است."),

        ("export", "۶. خروجی گزارش HTML آفلاین و مخفی‌سازی IP",
            "نتیجه کل چکاپ را به‌صورت یک فایل HTML تمیز و آفلاین در پوشه Downloads ذخیره می‌کند (قابل چاپ یا تبدیل به PDF). با روشن کردن گزینه Redact IP، آدرس IP واقعی شما به‌صورت خودکار مخفی می‌شود (مثلاً 5.213.x.x) تا با خیال راحت قابل اشتراک‌گذاری باشد.")
    ];
}
