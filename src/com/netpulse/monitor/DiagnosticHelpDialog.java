package com.netpulse.monitor;

import android.app.AlertDialog;
import android.content.Context;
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
 * Plain-language bilingual (English / Persian) Help Guide modal for the Diagnostics Suite.
 * Users can toggle between EN and فارسی live at the top of the dialog.
 */
public final class DiagnosticHelpDialog {

    private DiagnosticHelpDialog() {}

    public static void show(Context ctx, String focusTopic) {
        final boolean[] isPersian = new boolean[]{false};

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(ctx, 18), dp(ctx, 18), dp(ctx, 18), dp(ctx, 14));
        root.setBackground(makeRounded(ctx, 0xFF0F172A, 0xFF38BDF8, 18));

        // Header + Language Toggle
        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(topRow, lpMatchWrap(ctx, 0, 0, 0, 10));

        final TextView tvTitle = makeText(ctx, "Diagnostics Guide", 17, 0xFFF8FAFC, true);
        topRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Button btnEn = makeLangBtn(ctx, "EN");
        final Button btnFa = makeLangBtn(ctx, "فارسی");
        topRow.addView(btnEn, lpWrapWrap(ctx, 0, 0, 4, 0));
        topRow.addView(btnFa, lpWrapWrap(ctx, 0, 0, 0, 0));

        // Scrollable Body
        ScrollView scroll = new ScrollView(ctx);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 410));
        scrollLp.bottomMargin = dp(ctx, 12);
        root.addView(scroll, scrollLp);

        final LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new AlertDialog.Builder(ctx)
                .setView(root)
                .setCancelable(true)
                .create();

        Button btnClose = new Button(ctx);
        btnClose.setText("Close");
        btnClose.setAllCaps(false);
        btnClose.setTextColor(0xFFCBD5E1);
        btnClose.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btnClose.setBackground(makeRounded(ctx, 0xFF1E293B, 0xFF334155, 10));
        btnClose.setOnClickListener(v -> dialog.dismiss());
        root.addView(btnClose, lpMatchWrap(ctx, 0, 0, 0, 0));

        Runnable render = () -> {
            boolean fa = isPersian[0];
            styleLangBtn(ctx, btnEn, !fa);
            styleLangBtn(ctx, btnFa, fa);
            tvTitle.setText(fa ? "راهنمای کامل تست‌های تشخیصی" : "Diagnostics Guide");
            btnClose.setText(fa ? "بستن" : "Close");
            content.removeAllViews();

            String[][] sections = fa ? getPersianSections() : getEnglishSections();
            for (String[] sec : sections) {
                boolean highlight = focusTopic != null && focusTopic.equals(sec[0]);
                LinearLayout card = new LinearLayout(ctx);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
                card.setBackground(makeRounded(ctx,
                        highlight ? 0xFF172554 : 0xFF131B2E,
                        highlight ? 0xFF38BDF8 : 0xFF1E293B,
                        10));

                TextView h = makeText(ctx, sec[1], 13.5f, 0xFF38BDF8, true);
                TextView body = makeText(ctx, sec[2], 12.2f, 0xFFCBD5E1, false);
                body.setLineSpacing(dp(ctx, 3), 1f);
                if (fa) {
                    h.setTextDirection(View.TEXT_DIRECTION_RTL);
                    body.setTextDirection(View.TEXT_DIRECTION_RTL);
                    h.setGravity(Gravity.RIGHT);
                    body.setGravity(Gravity.RIGHT);
                } else {
                    h.setTextDirection(View.TEXT_DIRECTION_LTR);
                    body.setTextDirection(View.TEXT_DIRECTION_LTR);
                    h.setGravity(Gravity.LEFT);
                    body.setGravity(Gravity.LEFT);
                }

                card.addView(h, lpMatchWrap(ctx, 0, 0, 0, 5));
                card.addView(body, lpMatchWrap(ctx, 0, 0, 0, 0));
                content.addView(card, lpMatchWrap(ctx, 0, 0, 0, 8));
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

    private static String[][] getEnglishSections() {
        return new String[][]{
                {"flow_score", "Link Health % vs Flow Score %",
                        "Why can Link Health say 60% while image-heavy sites (e.g. manga) feel painfully slow?\n"
                                + "• Link Health %: Pure latency/jitter/loss on tiny HEAD /generate_204 requests — shows if the line responds quickly.\n"
                                + "• Flow Score %: Real throughput, shaping/plateau curve, 1v4 per-flow ratio, stalls/DPI/MTU, and domestic-vs-intl gap. Cleared automatically when you toggle VPN or switch networks, and marked stale after 2 hours."},

                {"verdict", "Evidence-Based Verdict Card",
                        "Ranks the most likely cause with Low / Med / High confidence and exact bullet evidence.\n"
                                + "• Splits congestion into Local / Radio Congestion (both domestic & intl unstable or domestic slow/jittery) vs Intl Egress Choke (VPN OFF: domestic IR clean while multiple unrelated intl targets are simultaneously slow/wavy/high-RTT).\n"
                                + "• Also surfaces Loaded-RTT / Bufferbloat queueing and sharp drops or persistent off-peak choking vs your own baseline.\n"
                                + "Client-side probes cannot prove ISP intent — NetPulse reports observable signatures instead of guessing."},

                {"vpn_ab", "VPN A/B Compare (~6–10 MB)",
                        "A guided 2-step snapshot test that survives switching apps to toggle your VPN:\n"
                                + "• Step A captures latency, QUIC, 1-stream shaping curve, and 4-stream speed on your current state.\n"
                                + "• Toggle VPN ON/OFF (NetPulse detects the flip automatically) and run Step B.\n"
                                + "• If Direct is ≥2× faster than VPN → VPN bottleneck (slow server OR ISP throttling that VPN protocol/IP). If both hit the same low flat cap → ISP/line bottleneck."},

                {"shaping", "Shaping / Plateau Curve (~4–8 MB)",
                        "Downloads for up to 10s (6 MB cap) and records throughput every 250 ms.\n"
                                + "• Cyan bars = burst phase, Amber bars = plateau phase, dashed line = detected cap.\n"
                                + "• Fast burst dropping to a flat low cap (low variance CV) matches token-bucket rate limiting (shaping). Wild swings match congestion or radio instability."},

                {"site", "Real-Site / CDN Probe (~1–2 MB)",
                        "Tests any domain or slow image CDN URL side-by-side against cp.cloudflare.com.\n"
                                + "• Checks DNS sinkhole, TCP/TLS/HTTP TTFB, bounded 512 KB download (mid-stream stalls), and a 4× parallel mini-burst (simulating manga page images).\n"
                                + "• Reference fast + site slow/stalled → Site/CDN issue, not your whole connection."},

                {"dom_intl", "Domestic vs Intl DL (~6 MB)",
                        "Measures actual bounded download speed and waviness (CV) to clean Iranian mirror/CDNs (editable in Advanced settings) versus 3 unrelated international targets (Cloudflare, OVH, Debian/Fastly) plus Google RTT.\n"
                                + "• Helps separate Local / Radio Congestion (domestic also slow/jittery) from Intl Egress Choke (domestic clean, multiple foreign targets degraded).\n"
                                + "• Guardrail: When VPN is active, domestic traffic may exit through the VPN, so IR attribution is automatically skipped."},

                {"bufferbloat", "Loaded-RTT / Bufferbloat (~2–8 MB)",
                        "Measures idle TCP RTT vs RTT during bounded domestic IR DL and during international DL (grades A–F).\n"
                                + "• Domestic DL spikes RTT (or intl DL spikes domestic IR RTT) → Local / radio / router queue (bufferbloat).\n"
                                + "• Domestic IR stays clean while intl DL spikes intl RTT → International egress / shaping queue.\n"
                                + "• Guardrail: When VPN is active, domestic DL is skipped and only VPN tunnel queueing is reported."},

                {"mtu", "MTU & Fragmentation Check (<0.3 MB)",
                        "Non-root Android check for tunnel MTU black holes:\n"
                                + "• Layer 1: HTTPS stair-step (1 KB / 64 KB / 256 KB) download & upload.\n"
                                + "• Layer 2: Best-effort UDP size sweep (1200 / 1350 / 1400 / 1472 B). Silent firewalls can mimic MTU drops without root."},

                {"baselines", "Local Baselines (0 extra background bytes)",
                        "Stores rolling medians & IQRs locally in baselines.json grouped by transport (Wi-Fi/5G/4G) + VPN + time of day (Night 00–06 / Morning / Day / Evening).\n"
                                + "• Passively flags when latency is >2× your usual baseline for 3 consecutive probes — 100% local, zero cloud.\n"
                                + "• Compares international speed apples-to-apples (1-stream vs 1-stream, 4-stream vs 4-stream) against both your same-hour AND off-peak Night (00–06) baseline to flag sharp drops or persistent off-peak choking."},

                {"quic", "What is 'QUIC blocked' (HTTP/3)?",
                        "QUIC (the foundation of HTTP/3) is a modern UDP-based transport built to make websites, YouTube, and video calls faster:\n"
                                + "• Why it exists: Faster initial page loads, no full-page freeze when 1 packet drops (no head-of-line blocking), and smooth Wi-Fi ↔ 4G switching.\n"
                                + "• Why it's often blocked in Iran: QUIC encrypts headers from packet #1, making DPI inspection expensive — so ISPs block UDP/443 to force browsers back to TCP/443 and block QUIC-based VPNs.\n"
                                + "• Health Score stays pure: NetPulse does not subtract from Link Health for QUIC."},

                {"attribution", "3-Way Fault Attribution (<0.1 MB)",
                        "Tests 3 layers at once: Tier 1 (Local Gateway), Tier 2 (Domestic IR: Aparat/Digikala/Shaparak), Tier 3 (Intl: Cloudflare/Google/GitHub)."},

                {"dns", "DNS & Encrypted DNS Lab (<0.1 MB)",
                        "Checks system DNS poisoning & forced Google SafeSearch, then tests bare-IP DoH (Quad9, Google, AdGuard, Cloudflare) and DoT (port 853)."},

                {"dpi", "DPI & Mid-Stream Stall (~1.5 MB)",
                        "Checks TLS/SNI resets and downloads 512 KB to catch mid-stream freezes around 5 KB, 41 KB, or 256 KB."},

                {"vpn", "VPN & UDP/QUIC Readiness (<0.1 MB)",
                        "Checks RFC 9000 QUIC Initial on UDP/443 & DoQ 853, sequential TCP ports, and Exit IP."},

                {"speed", "Smart Speedtest 1v4 (~6–11 MB)",
                        "Compares 1-stream vs 4-stream active download speed (TTFB excluded on BOTH sides for accurate ratio). If 1-stream < 70% of 4-stream, per-flow throttling is active."},

                {"export", "Offline HTML/MD Report & Privacy",
                        "Exports a self-contained HTML or Markdown report to Downloads. Both 'Redact IP' (masks to a.b.x.x) and 'Hide tested URLs' (replaces custom sites with Custom Site #1) default to ON."}
        };
    }

    private static String[][] getPersianSections() {
        return new String[][]{
                {"flow_score", "تفاوت نمره Link Health و Flow Score",
                        "چرا ممکن است سلامت خط ۶۰٪ باشد ولی سایت‌های پرعکس (مثل مانگا) خیلی کند باز شوند؟\n"
                                + "• Link Health %: فقط پینگ، جیتر و پکت‌لاس درخواست‌های سبک HEAD را نشان می‌دهد.\n"
                                + "• Flow Score %: سرعت واقعی، الگوی محدودسازی (Shaping)، نسبت تک‌جریانه به ۴جریانه، گیرکردن وسط دانلود، MTU و فاصله اینترنت داخلی با بین‌الملل را ترکیب می‌کند. با تغییر VPN/شبکه پاک می‌شود و بعد از ۲ ساعت کهنه (stale) علامت می‌خورد."},

                {"verdict", "کارت نتیجه‌گیری مبتنی بر شواهد",
                        "محتمل‌ترین علت کندی را همراه با میزان اطمینان (Low/Med/High) و شواهد عددی نشان می‌دهد.\n"
                                + "• شلوغی را به دو نوع جدا تفکیک می‌کند: Local / Radio Congestion (هم داخلی و هم بین‌الملل ناپایدار یا داخلی خودش کند/پرنوسان) در برابر Intl Egress Choke (در حالت بدون VPN: اینترنت داخلی سالم و سریع اما چند مقصد خارجی مستقل همزمان کند/پرنوسان).\n"
                                + "• صف‌شدن بسته‌ها تحت بار (Bufferbloat) و افت شدید یا خفگی مداوم در ساعت کم‌مصرف شب (۰۰ تا ۰۶) را نیز گزارش می‌دهد.\n"
                                + "تست سمت کاربر نمی‌تواند نیت اپراتور را ثابت کند — بنابراین NetPulse فقط الگوهای قابل مشاهده را صادقانه گزارش می‌دهد."},

                {"vpn_ab", "مقایسه دو مرحله‌ای VPN (A/B) — حدود ۶ تا ۱۰ مگابایت",
                        "یک تست دو مرحله‌ای که با جابه‌جایی بین برنامه‌ها برای روشن/خاموش کردن VPN حفظ می‌شود:\n"
                                + "• مرحله A وضعیت فعلی را ثبت می‌کند.\n"
                                + "• VPN را روشن یا خاموش کنید (برنامه خودش تغییر را تشخیص می‌دهد) و مرحله B را اجرا کنید.\n"
                                + "• اگر مستقیم حداقل ۲ برابر سریع‌تر از VPN بود → گلوگاه از VPN است (سرور شلوغ یا محدود شدن پروتکل/IP توسط اپراتور). اگر هر دو روی یک سقف پایین ثابت بودند → محدودیت از خط/اپراتور است."},

                {"shaping", "منحنی تشخیص محدودسازی سرعت (Shaping) — حدود ۴ تا ۸ مگابایت",
                        "تا ۱۰ ثانیه (حداکثر ۶ مگابایت) دانلود انجام می‌دهد و سرعت را هر ۲۵۰ میلی‌ثانیه رسم می‌کند.\n"
                                + "• میله‌های فیروزه‌ای = شروع پرسرعت (Burst)، میله‌های نارنجی = سقف ثابت (Plateau)، خط‌چین = سقف تشخیص‌داده‌شده.\n"
                                + "• افت شدید بعد از شروع سریع و قفل شدن روی یک سرعت ثابت، الگوی رایج rate-limit (token-bucket shaping) است."},

                {"site", "تست سایت یا CDN واقعی — حدود ۱ تا ۲ مگابایت",
                        "هر دامنه یا لینک تصویر کند را همزمان با کلادفلر مقایسه می‌کند (DNS جعلی، TTFB، دانلود ۵۱۲ کیلوبایت برای شکار stall و ۴ درخواست همزمان شبیه لود تصاویر مانگا).\n"
                                + "• اگر کلادفلر سریع باشد ولی سایت شما کند یا گیر کند، مشکل از خود سایت/CDN یا محدودیت روی آن دامنه است."},

                {"dom_intl", "مقایسه دانلود داخلی و بین‌الملل (~۶ مگابایت)",
                        "سرعت دانلود واقعی و میزان نوسان (CV) از میرورهای تمیز ایرانی (قابل ویرایش در تنظیمات Advanced) را با ۳ مقصد خارجی مستقل (کلادفلر، OVH، دبیان/Fastly) و پینگ گوگل مقایسه می‌کند.\n"
                                + "• به تفکیک شلوغی محلی/رادیویی از گلوگاه مسیر بین‌الملل (Intl Egress Choke) کمک می‌کند.\n"
                                + "• محافظ VPN: وقتی VPN روشن است، ممکن است ترافیک داخلی هم از VPN رد شود؛ پس نتیجه‌گیری درباره اپراتور ایران انجام نمی‌شود."},

                {"bufferbloat", "تست پینگ تحت بار / Bufferbloat (~۲ تا ۸ مگابایت)",
                        "پینگ حالت بیکار (Idle) را با پینگ حین دانلود داخلی و حین دانلود بین‌الملل مقایسه می‌کند (درجه‌بندی A تا F).\n"
                                + "• اگر دانلود داخلی پینگ را بالا ببرد (یا دانلود بین‌الملل روی پینگ داخلی اثر بگذارد) → صف محلی / مودم / رادیویی.\n"
                                + "• اگر مسیر داخلی روان بماند اما دانلود بین‌الملل پینگ بین‌الملل را بالا ببرد → صف روی مسیر بین‌الملل.\n"
                                + "• محافظ VPN: وقتی VPN روشن است، دانلود داخلی انجام نمی‌شود و فقط صف تونل VPN گزارش می‌گردد."},

                {"mtu", "بررسی MTU و تکه‌تکه شدن بسته‌ها — کمتر از ۰.۳ مگابایت",
                        "بررسی بدون روت برای کشف افت بسته‌های بزرگ داخل تونل VPN:\n"
                                + "• لایه ۱: تست پله‌ای دانلود و آپلود HTTPS (۱ / ۶۴ / ۲۵۶ کیلوبایت).\n"
                                + "• لایه ۲: ارسال بسته‌های UDP در سایزهای ۱۲۰۰ تا ۱۴۷۲ بایت (بهترین تلاش بدون روت)."},

                {"baselines", "پایه مقایسه محلی (Baseline) — صفر بایت مصرف اضافه",
                        "میانه و IQR پینگ و سرعت را به‌صورت ۱۰۰٪ محلی در گوشی بر اساس نوع شبکه، وضعیت VPN و ساعت روز (شب ۰۰–۰۶ / صبح / روز / عصر) نگه می‌دارد.\n"
                                + "• اگر پینگ ۳ بار پشت‌سرهم بیش از ۲ برابر حالت همیشگی شما شود، هشدار آرام روی بنر نمایش می‌دهد.\n"
                                + "• سرعت بین‌الملل را دقیقاً هم‌جنس (۱ جریان با ۱ جریان، ۴ جریان با ۴ جریان) با پایه همان ساعت و پایه کم‌مصرف شب (۰۰ تا ۰۶) مقایسه می‌کند تا افت شدید یا محدودیت مداوم شبانه را تشخیص دهد."},

                {"quic", "برچسب «QUIC blocked» (HTTP/3) یعنی چه؟",
                        "پروتکل QUIC (پایه HTTP/3) یک مسیر مدرن روی UDP است که وب‌گردی و ویدیو را روان‌تر می‌کند:\n"
                                + "• در ایران اغلب UDP/443 بسته است تا DPI راحت‌تر عمل کند و VPNهای مبتنی بر QUIC محدود شوند.\n"
                                + "• نمره Link Health بابت بسته بودن QUIC کم نمی‌شود."},

                {"attribution", "تفکیک سه‌لایه خطا (<۰.۱ مگابایت)",
                        "همزمان ۳ لایه را بررسی می‌کند: روتر/مودم داخلی، سایت‌های داخلی ایران (آپارات/دیجی‌کالا/شاپرک) و بین‌الملل (کلادفلر/گوگل/گیت‌هاب)."},

                {"dns", "آزمایشگاه DNS و DNS رمزنگاری‌شده (<۰.۱ مگابایت)",
                        "دستکاری DNS و SafeSearch اجباری گوگل را بررسی کرده و DoH بدون دامنه و DoT (پورت ۸۵۳) را تست می‌کند."},

                {"dpi", "تست DPI و قفل شدن دانلود وسط راه (~۱.۵ مگابایت)",
                        "قطع TLS/SNI و منجمد شدن دانلود ۵۱۲ کیلوبایت را در حدود ۵، ۴۱ و ۲۵۶ کیلوبایت شکار می‌کند."},

                {"vpn", "آمادگی VPN و تست UDP/QUIC (<۰.۱ مگابایت)",
                        "پاسخ QUIC روی UDP/443 و DoQ 853، پورت‌های متوالی TCP و Exit IP را بررسی می‌کند."},

                {"speed", "تست سرعت هوشمند ۱ در برابر ۴ جریان (~۶ تا ۱۱ مگابایت)",
                        "سرعت دانلود ۱ اتصال تکی و ۴ اتصال همزمان را (با حذف TTFB از هر دو طرف برای دقت کامل) مقایسه می‌کند. نسبت کمتر از ۷۰٪ نشان‌دهنده محدودیت تک‌جریانه است."},

                {"export", "خروجی گزارش HTML / Markdown و حریم خصوصی",
                        "گزارش کامل را به‌صورت آفلاین در Downloads ذخیره می‌کند. هر دو گزینه «Redact IP» (مخفی‌سازی IP) و «Hide URLs» (جایگزینی آدرس سایت با Custom Site #1) به‌صورت پیش‌فرض روشن هستند."}
        };
    }

    private static Button makeLangBtn(Context ctx, String text) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private static void styleLangBtn(Context ctx, Button b, boolean active) {
        b.setTextColor(active ? 0xFFFFFFFF : 0xFF94A3B8);
        b.setBackground(makeRounded(ctx, active ? 0xFF0284C7 : 0xFF1E293B, active ? 0xFF38BDF8 : 0xFF334155, 8));
    }

    private static TextView makeText(Context ctx, String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, android.graphics.Typeface.BOLD);
        return tv;
    }

    private static GradientDrawable makeRounded(Context ctx, int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(ctx, radiusDp));
        if (stroke != 0) d.setStroke(dp(ctx, 1), stroke);
        return d;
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

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
