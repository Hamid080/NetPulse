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
                {"quic", "What is 'QUIC blocked' (HTTP/3)?",
                        "QUIC (the foundation of HTTP/3) is a modern UDP-based transport built to make websites, YouTube, and video calls faster:\n"
                                + "• Why it exists: Faster initial page loads, no full-page freeze when 1 packet drops (no head-of-line blocking), and smooth Wi-Fi ↔ 4G switching.\n"
                                + "• Why it's often blocked in Iran: QUIC encrypts headers from packet #1, making DPI inspection expensive — so ISPs block UDP/443 to force browsers back to TCP/443 and block QUIC-based VPNs.\n"
                                + "• Real-world impact: ~5–10% on stable Wi-Fi, ~15–30% smoother browsing/video on lossy mobile links, and ~0% impact on TCP-based tools (like SSH, Codex CLI, or Antigravity/agy).\n"
                                + "• Health Score stays pure: NetPulse does not subtract from your score for QUIC — it only shows this tag when UDP/443 is blocked."},

                {"attribution", "1. 3-Way Fault Attribution (Where is the problem?)",
                        "Tests 3 layers at once so you know whether a slowdown is your Wi-Fi/modem, a domestic outage, or international filtering:\n"
                                + "• Tier 1 (Local Gateway): Checks your router/modem link.\n"
                                + "• Tier 2 (Domestic IR): Checks clean Iranian websites (Aparat, Digikala, Shaparak).\n"
                                + "• Tier 3 (International): Checks Cloudflare, Google, and GitHub.\n"
                                + "If Tier 1 & 2 pass but Tier 3 fails, your modem and SIM are fine — the disruption is on the international path."},

                {"dns", "2. DNS & Encrypted DNS Lab (Fake Address Book Check)",
                        "DNS is the internet's phonebook that turns site names into IP addresses.\n"
                                + "• DNS Poisoning: The ISP returns a fake dead-end IP (like 10.10.34.x) or forces Google SafeSearch (216.239.38.120).\n"
                                + "• Bare-IP DoH & DoT: Tests which encrypted DNS providers (Quad9 9.9.9.9, Google 8.8.8.8, AdGuard 94.140.14.14, Cloudflare 1.1.1.1) are currently open on your ISP so you know which one to configure."},

                {"dpi", "3. DPI & Mid-Stream Download Stall (Why downloads freeze)",
                        "Deep Packet Inspection (DPI) inspects traffic even after a site starts loading:\n"
                                + "• TLS/SNI Reset: The connection opens, then gets cut immediately when your phone sends the website name.\n"
                                + "• Mid-Stream Stall (512 KB): Downloads start normally, then freeze around 5 KB, 41 KB, or 256 KB (common with GitHub, Fastly, apt/pip). This test downloads 512 KB to catch freezes that quick pings miss."},

                {"vpn", "4. VPN & UDP/QUIC Readiness (Which VPN works right now?)",
                        "The internet uses two main roads: TCP (traditional) and UDP/QUIC (faster; used by calls, HTTP/3, WireGuard, Hysteria2, and TUIC).\n"
                                + "• If UDP/QUIC is OPEN: WireGuard, Hysteria2, and TUIC can work well.\n"
                                + "• If UDP/QUIC is BLOCKED: Switch to TCP-based VPNs (like VLESS Reality / XHTTP + TLS Fragment) on port 443."},

                {"speed", "5. Smart Speedtest (1-Stream vs 4-Stream Throttling)",
                        "Compares a single download connection against 4 parallel connections.\n"
                                + "Some ISPs cap each individual connection to ~50% of your real line speed. If 1-Stream is under 70% of 4-Stream, single-connection throttling is active (videos/browsing feel slow even when multi-connection downloads are fast)."},

                {"export", "6. Offline HTML Report & IP Redaction",
                        "Saves the full checkup as a clean offline HTML file in your Downloads folder (ready to view, print, or save as PDF). Turn on 'Redact IP' to hide your real IP address (e.g. 5.213.x.x) before sharing screenshots or reports."}
        };
    }

    private static String[][] getPersianSections() {
        return new String[][]{
                {"quic", "برچسب «QUIC blocked» (HTTP/3) یعنی چه؟",
                        "پروتکل QUIC (پایه HTTP/3) یک مسیر مدرن روی UDP است که برای سریع‌تر کردن وب‌گردی و ویدیو ساخته شده:\n"
                                + "• مزایای اصلی: باز شدن سریع‌تر سایت‌ها، قفل نشدن کل صفحه هنگام گم شدن یک بسته (پکت‌لاس)، و قطع نشدن اتصال موقع جابه‌جایی بین Wi-Fi و 4G/5G.\n"
                                + "• چرا در ایران اغلب بسته است؟ چون QUIC از همان ابتدا رمزنگاری شده و فیلتر کردن آن برای DPI سخت است؛ اپراتورها پورت UDP/443 را می‌بندند تا مرورگر به TCP برگردد و VPNهای مبتنی بر QUIC از کار بیفتند.\n"
                                + "• اثر واقعی روی تجربه کاربری: روی Wi-Fi سالم حدود ۵ تا ۱۰٪، روی موبایل پرنوسان حدود ۱۵ تا ۳۰٪ روان‌تر شدن وب و ویدیو؛ و روی ابزارهای مبتنی بر TCP (مثل SSH، Codex CLI و agy) تقریباً ۰٪ اثر دارد.\n"
                                + "• نمره سلامت تغییر نمی‌کند: NetPulse بابت این موضوع از نمره شما کم نمی‌کند و این برچسب فقط هنگام مسدود بودن QUIC ظاهر می‌شود."},

                {"attribution", "۱. تفکیک سه‌لایه خطا (مشکل از مودم است یا اینترنت بین‌الملل؟)",
                        "این تست همزمان ۳ لایه را بررسی می‌کند تا دقیق بفهمید مشکل کجاست:\n"
                                + "• لایه ۱ (مودم/گیت‌وی): سلامت ارتباط گوشی با روتر یا Wi-Fi.\n"
                                + "• لایه ۲ (اینترنت داخلی ایران): دسترسی به سایت‌های تمیز داخلی (آپارات، دیجی‌کالا، شاپرک).\n"
                                + "• لایه ۳ (بین‌الملل): دسترسی به کلادفلر، گوگل و گیت‌هاب.\n"
                                + "اگر لایه ۱ و ۲ سالم باشند ولی لایه ۳ خطا بدهد، آنتن و مودم شما سالم است و اختلال دقیقاً روی مسیر بین‌الملل است."},

                {"dns", "۲. آزمایشگاه DNS و DNS رمزنگاری‌شده (بررسی دفترچه تلفن جعلی)",
                        "DNS مثل دفترچه تلفن اینترنت است که اسم سایت را به آدرس عددی (IP) تبدیل می‌کند.\n"
                                + "• دستکاری DNS: اپراتور عمداً آدرس بن‌بست جعلی (مثل 10.10.34.x) یا آدرس اجباری SafeSearch گوگل (216.239.38.120) برمی‌گرداند.\n"
                                + "• تست DoH و DoT: بررسی می‌کند روی خط فعلی شما کدام DNS امن (Quad9، گوگل، ادگارد، کلادفلر) باز است تا دقیقاً همان را استفاده کنید."},

                {"dpi", "۳. تست DPI و قفل شدن دانلود وسط راه (چرا دانلودها گیر می‌کنند؟)",
                        "سیستم فیلترینگ هوشمند (DPI) حتی بعد از باز شدن اتصال، محتوای عبور کرده را بررسی می‌کند:\n"
                                + "• قطع در مرحله TLS/SNI: اتصال باز می‌شود ولی به محض ارسال نام سایت، وسط راه قطع می‌شود.\n"
                                + "• قفل شدن وسط دانلود (۵۱۲ کیلوبایت): دانلود اولش شروع می‌شود ولی سر ۵، ۴۱ یا ۲۵۶ کیلوبایت منجمد می‌شود (مشکل معروف گیت‌هاب و Fastly). این تست ۵۱۲ کیلوبایت واقعی دانلود می‌کند تا این قفل شدن را شکار کند."},

                {"vpn", "۴. آمادگی VPN و تست UDP/QUIC (الان کدام VPN کار می‌کند؟)",
                        "اینترنت دو مسیر اصلی دارد: TCP (معمولی) و UDP/QUIC (سریع‌تر؛ مخصوص تماس‌ها، HTTP/3 و VPNهای WireGuard، Hysteria2 و TUIC).\n"
                                + "• اگر UDP/QUIC باز باشد: پروتکل‌های سریع مثل WireGuard و Hysteria2 معمولاً خوب کار می‌کنند.\n"
                                + "• اگر UDP/QUIC بسته باشد: سراغ VPNهای مبتنی بر TCP (مثل VLESS Reality / XHTTP با Fragment) روی پورت 443 بروید."},

                {"speed", "۵. تست سرعت هوشمند (کشف محدودیت روی هر اتصال تکی)",
                        "سرعت ۱ اتصال تکی را با ۴ اتصال همزمان مقایسه می‌کند.\n"
                                + "بعضی اپراتورها سرعت هر اتصال تکی را به حدود نصف ظرفیت واقعی محدود می‌کنند. اگر سرعت ۱ اتصال کمتر از ۷۰٪ سرعت ۴ اتصال باشد، یعنی روی خط شما «محدودیت تک‌جریانه» فعال است (پخش ویدیو و مرورگر کند است، ولی دانلود منیجر سریع‌تر است)."},

                {"export", "۶. خروجی گزارش HTML آفلاین و مخفی‌سازی IP",
                        "نتیجه کل چکاپ را به‌صورت یک فایل HTML تمیز و آفلاین در پوشه Downloads ذخیره می‌کند (قابل چاپ یا تبدیل به PDF). با روشن کردن گزینه Redact IP، آدرس IP واقعی شما به‌صورت خودکار مخفی می‌شود (مثلاً 5.213.x.x) تا با خیال راحت قابل اشتراک‌گذاری باشد."}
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
