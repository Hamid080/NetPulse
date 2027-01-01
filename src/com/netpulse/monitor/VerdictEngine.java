package com.netpulse.monitor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Evidence-based Verdict Engine.
 * Ranks primary + optional secondary findings with LOW / MED / HIGH confidence,
 * concise bullet proof, and plain EN / فارسی hints without claiming unproven ISP intent.
 */
public final class VerdictEngine {

    public static final class Candidate {
        public final int priority; // higher wins
        public final String label;
        public final String severity; // OK, WARN, FAIL, INFO
        public final String confidence; // LOW, MED, HIGH
        public final String summary;
        public final List<String> evidence;
        public final String hintEn;
        public final String hintFa;
        public final String actionKey; // optional CTA e.g. "vpn_ab", "site", "shaping"

        public Candidate(int priority, String label, String severity, String confidence,
                         String summary, List<String> evidence, String hintEn, String hintFa, String actionKey) {
            this.priority = priority;
            this.label = label;
            this.severity = severity;
            this.confidence = confidence;
            this.summary = summary;
            this.evidence = evidence;
            this.hintEn = hintEn;
            this.hintFa = hintFa;
            this.actionKey = actionKey != null ? actionKey : "";
        }
    }

    public static final class VerdictReport {
        public final Candidate primary;
        public final Candidate secondary; // may be null
        public final List<String> allEvidence;

        public VerdictReport(Candidate primary, Candidate secondary, List<String> allEvidence) {
            this.primary = primary;
            this.secondary = secondary;
            this.allEvidence = allEvidence;
        }
    }

    public static final class Inputs {
        public ProbeResult liveProbe;
        public FlowScorer.FlowSnapshot flow;
        public ShapingProbe.Result shaping;
        public VpnCompareSession.DiffReport vpnDiff;
        public SiteProbe.Result site;
        public MtuProbe.Result mtu;
        public BufferbloatProbe.Result bufferbloat;
        public DiagnosticEngine.DomesticVsIntlResult domIntl;
        public BaselineStore.Comparison baselineComparison;
        public DiagnosticEngine.ModuleResult dpi;
        public DiagnosticEngine.ModuleResult speed;
        public double domesticMbps = -1;
        public double intlBestMbps = -1;
        public boolean vpnOn = false;
        public String passiveBaselineDelta = "";
        public boolean hideUrls = true;
    }

    private VerdictEngine() {}

    public static VerdictReport evaluate(Inputs in) {
        List<Candidate> cands = new ArrayList<>();
        List<String> sharedProof = new ArrayList<>();

        // 1. VPN Bottleneck (from guided A/B)
        if (in.vpnDiff != null) {
            if (VpnCompareSession.VERDICT_VPN_BOTTLENECK.equals(in.vpnDiff.verdict)) {
                List<String> ev = Collections.singletonList(in.vpnDiff.headline);
                sharedProof.addAll(ev);
                cands.add(new Candidate(96, "VPN Bottleneck", "WARN", "HIGH",
                        in.vpnDiff.headline, ev,
                        "Direct was much faster than VPN. Could be a slow VPN exit server or ISP throttling this VPN protocol/IP — try a 2nd server or protocol.",
                        "اتصال مستقیم بسیار سریع‌تر از VPN بود. ممکن است سرور VPN شلوغ باشد یا اپراتور این پروتکل/IP را محدود کرده باشد — سرور یا پروتکل دیگری را امتحان کنید.",
                        "vpn_ab"));
            } else if (VpnCompareSession.VERDICT_ISP_BOTTLENECK.equals(in.vpnDiff.verdict)) {
                List<String> ev = Collections.singletonList(in.vpnDiff.headline);
                sharedProof.addAll(ev);
                cands.add(new Candidate(88, "Likely Shaping", "WARN", "HIGH",
                        "Both DIRECT and VPN capped low", ev,
                        "Both direct and VPN hit a similar low ceiling, matching an ISP/line cap rather than a VPN issue.",
                        "هر دو مسیر مستقیم و VPN سقف سرعت مشابه و پایینی داشتند؛ بنابراین مشکل احتمالاً از محدودیت خط/اپراتور است نه VPN.",
                        "shaping"));
            } else if (VpnCompareSession.VERDICT_VPN_BYPASSING.equals(in.vpnDiff.verdict)) {
                List<String> ev = Collections.singletonList(in.vpnDiff.headline);
                sharedProof.addAll(ev);
                cands.add(new Candidate(60, "VPN Bypassing Filter", "OK", "HIGH",
                        in.vpnDiff.headline, ev,
                        "Direct connection failed or stalled while VPN carried traffic cleanly. Keep using VPN for blocked/filtered routes.",
                        "اتصال مستقیم قطع یا قفل شد اما VPN ترافیک را سالم منتقل کرد. برای مسیرهای فیلترشده VPN را روشن نگه دارید.",
                        "vpn_ab"));
            }
        }

        // 2. Likely Shaping (burst -> flat cap or strong domestic-vs-intl gap)
        if (in.shaping != null && in.shaping.ok) {
            boolean flatShaping = ShapingProbe.PATTERN_SHAPING.equals(in.shaping.pattern);
            boolean policed = ShapingProbe.PATTERN_POLICED.equals(in.shaping.pattern);
            if (flatShaping || policed) {
                List<String> ev = new ArrayList<>();
                ev.add(String.format(Locale.US, "Burst %.1f → flat %.1f Mbps (CV %.0f%%)",
                        in.shaping.burstMbps, in.shaping.plateauMbps, in.shaping.steadyCv * 100.0));
                String conf = "MED";
                int prio = 84;
                if (!in.vpnOn && in.domesticMbps > 4.0 && in.shaping.plateauMbps > 0
                        && (in.domesticMbps / in.shaping.plateauMbps) >= 3.0) {
                    ev.add(String.format(Locale.US, "Domestic IR %.1f Mbps vs Intl %.1f Mbps (%.1f× gap)",
                            in.domesticMbps, in.shaping.plateauMbps, in.domesticMbps / in.shaping.plateauMbps));
                    conf = "HIGH";
                    prio = 92;
                } else if (flatShaping && in.shaping.dropRatio < 0.48) {
                    conf = "HIGH";
                    prio = 90;
                }
                sharedProof.addAll(ev);
                cands.add(new Candidate(prio, "Likely Shaping", "WARN", conf,
                        String.format(Locale.US, "Flat cap ~%.1f Mbps after %.1f Mbps burst", in.shaping.plateauMbps, in.shaping.burstMbps),
                        ev,
                        "Shaping signature detected (fast burst then flat ceiling; cannot prove ISP intent). Try VPN A/B compare or a different protocol/port.",
                        "الگوی محدودسازی سرعت (شروع سریع و سپس سقف ثابت) دیده شد. برای تفکیک مقصر، تست مقایسه VPN (A/B) یا پروتکل/پورت دیگری را امتحان کنید.",
                        "vpn_ab"));
            }
        }

        // 3. Site / CDN Slow (from Real-Site Probe)
        if (in.site != null) {
            String shownHost = in.hideUrls ? in.site.alias : in.site.host;
            if (SiteProbe.VERDICT_SITE_SLOW.equals(in.site.verdict)
                    || SiteProbe.VERDICT_CONCURRENCY_LIMIT.equals(in.site.verdict)) {
                List<String> ev = new ArrayList<>();
                ev.add(shownHost + ": " + in.site.summary);
                if (in.site.site.stalled) {
                    ev.add(shownHost + " stalled at " + in.site.site.stallStage);
                }
                sharedProof.addAll(ev);
                String conf = (in.site.site.stalled || in.site.site.dnsPoisoned || in.site.site.burstRateLimited > 0) ? "HIGH" : "MED";
                cands.add(new Candidate(86, "Site / CDN Slow", "WARN", conf,
                        shownHost + " slow while reference is clean", ev,
                        "Your main link looks fine — the tested site/CDN is slow, rate-limiting parallel images, or throttled by domain.",
                        "مسیر اصلی اینترنت شما سالم به نظر می‌رسد — مشکل از کندی خود سایت/CDN، محدودیت درخواست همزمان، یا فیلتر/کندی دامنه‌ای است.",
                        "site"));
            }
        }

        // 4. DPI / Stall (never trigger on OK results like "No DPI resets...")
        if (in.dpi != null && ("FAIL".equals(in.dpi.status)
                || ("WARN".equals(in.dpi.status)
                && (in.dpi.headline.toLowerCase(Locale.US).contains("sni/tls")
                || in.dpi.headline.toLowerCase(Locale.US).contains("stall")
                || in.dpi.headline.toLowerCase(Locale.US).contains("dpi reset"))))) {
            List<String> ev = Collections.singletonList(in.dpi.headline);
            sharedProof.addAll(ev);
            cands.add(new Candidate(82, "DPI / Stall", "FAIL", "HIGH",
                    in.dpi.headline, ev,
                    "Mid-stream freeze or TLS/SNI reset detected. Try TLS fragmentation, XHTTP/WebSocket, or switching VPN server.",
                    "قطع TLS/SNI یا قفل شدن دانلود وسط راه دیده شد. از TLS Fragment یا پروتکل‌های XHTTP/WebSocket یا سرور دیگر VPN استفاده کنید.",
                    "dpi"));
        }

        // 5. MTU / Fragmentation Issue (best-effort on non-root Android)
        if (in.mtu != null && in.mtu.suspectedMtuIssue) {
            List<String> ev = Collections.singletonList(in.mtu.summary + " (best-effort non-root)");
            sharedProof.addAll(ev);
            cands.add(new Candidate(78, "MTU / Frag Issue", "WARN", "MED",
                    in.mtu.summary, ev,
                    "Small requests pass while larger payloads/UDP drop — try lowering VPN/WireGuard MTU to 1280–1360.",
                    "درخواست‌های کوچک رد می‌شوند ولی بسته‌های بزرگ‌تر/UDP افت دارند — MTU وایرگارد یا VPN را روی ۱۲۸۰ تا ۱۳۶۰ تست کنید.",
                    "mtu"));
        }

        // 6. Per-Flow Cap (1v4 < 70%)
        if (in.flow != null && in.flow.singleMbps > 0 && in.flow.multiMbps > 1.2) {
            double ratio = in.flow.singleMbps / in.flow.multiMbps;
            if (ratio < 0.70) {
                List<String> ev = Collections.singletonList(String.format(Locale.US,
                        "1-stream %.1f Mbps vs 4-stream %.1f Mbps (%.0f%%)",
                        in.flow.singleMbps, in.flow.multiMbps, ratio * 100.0));
                sharedProof.addAll(ev);
                cands.add(new Candidate(74, "Per-Flow Cap", "WARN", ratio < 0.50 ? "HIGH" : "MED",
                        String.format(Locale.US, "Single connection capped at %.0f%% of 4-stream", ratio * 100.0),
                        ev,
                        "Each single connection is capped lower than total link capacity — browsers feel slower than download managers.",
                        "هر اتصال تکی محدودتر از ظرفیت کل خط است — به همین دلیل وب‌گردی و ویدیو کندتر از دانلود منیجر به نظر می‌رسد.",
                        "speed"));
            }
        }

        // 7. Split Congestion: Intl Egress Choke (VPN OFF) vs Local / Radio Congestion
        boolean highCv = in.shaping != null && in.shaping.ok && ShapingProbe.PATTERN_CONGESTION.equals(in.shaping.pattern);
        boolean badLive = in.liveProbe != null && (in.liveProbe.lossPercent >= 15 || in.liveProbe.jitterMs >= 80);

        double domMbps = (in.domIntl != null && in.domIntl.domesticMbps > 0) ? in.domIntl.domesticMbps : in.domesticMbps;
        double intlBest = (in.domIntl != null && in.domIntl.intlBestMbps() > 0) ? in.domIntl.intlBestMbps() : in.intlBestMbps;
        boolean domSlowOrUnstable = in.domIntl != null
                ? in.domIntl.isDomesticSlowOrUnstable()
                : (domMbps > 0 && domMbps < 2.5);
        boolean domFastAndClean = !in.vpnOn && (in.domIntl != null
                ? in.domIntl.isDomesticFastAndClean()
                : (domMbps >= 4.0));
        int degradedIntlCount = in.domIntl != null ? in.domIntl.countDegradedIntlTargets() : 0;
        int testedIntlCount = in.domIntl != null ? in.domIntl.countTestedIntlTargets() : 0;

        boolean localQueue = in.bufferbloat != null && BufferbloatProbe.SIDE_LOCAL_QUEUE.equals(in.bufferbloat.side);
        boolean intlQueue = in.bufferbloat != null && BufferbloatProbe.SIDE_INTL_QUEUE.equals(in.bufferbloat.side);
        boolean vpnQueue = in.bufferbloat != null && BufferbloatProbe.SIDE_VPN_TUNNEL_QUEUE.equals(in.bufferbloat.side);

        boolean baseSharpDrop = in.baselineComparison != null
                && BaselineStore.STATUS_SHARP_DROP.equals(in.baselineComparison.status);
        boolean basePersistentOffPeak = !in.vpnOn && in.baselineComparison != null
                && BaselineStore.STATUS_PERSISTENT_OFFPEAK_CHOKE.equals(in.baselineComparison.status);

        boolean intlEgressChoke = !in.vpnOn && domFastAndClean && (
                degradedIntlCount >= 2
                        || (intlBest > 0 && intlBest < 8.0 && domMbps >= 4.0 && (domMbps / intlBest) >= 2.5 && (highCv || badLive || intlQueue))
        );

        if (intlEgressChoke) {
            List<String> ev = new ArrayList<>();
            String domHost = in.domIntl != null
                    ? DiagnosticEngine.maskDomesticHostIfNeeded(in.domIntl.domesticSource, in.domIntl.domesticSource, in.hideUrls)
                    : "IR mirror";
            String domRttPart = (in.domIntl != null && in.domIntl.domesticRttMs > 0)
                    ? (" · RTT " + in.domIntl.domesticRttMs + "ms") : "";
            ev.add(String.format(Locale.US, "Domestic IR clean: %.1f Mbps (%s%s)", domMbps, domHost, domRttPart));
            if (in.domIntl != null && degradedIntlCount > 0) {
                StringBuilder targets = new StringBuilder();
                for (String t : in.domIntl.describeDegradedIntlTargets()) {
                    if (targets.length() > 0) targets.append(", ");
                    targets.append(t);
                }
                ev.add(String.format(Locale.US, "%d/%d unrelated intl targets degraded: %s",
                        degradedIntlCount, testedIntlCount, targets));
            } else if (intlBest > 0) {
                ev.add(String.format(Locale.US, "Intl %.1f Mbps (%.1f× slower than IR)", intlBest, domMbps / intlBest));
            }
            if (highCv) {
                ev.add(String.format(Locale.US, "Wavy throughput CV %.0f%% (pseudo-congestion)", in.shaping.steadyCv * 100.0));
            }
            if (intlQueue) {
                ev.add(String.format(Locale.US, "Loaded intl RTT +%dms while IR stayed clean", Math.max(0, in.bufferbloat.intlDeltaMs)));
            }
            if (badLive) {
                ev.add(String.format(Locale.US, "Intl jitter %dms · Loss %d%%", in.liveProbe.jitterMs, in.liveProbe.lossPercent));
            }
            sharedProof.addAll(ev);
            String conf = (degradedIntlCount >= 3 || (degradedIntlCount >= 2 && (highCv || intlQueue || baseSharpDrop || basePersistentOffPeak)))
                    ? "HIGH" : "MED";
            int prio = (intlQueue || baseSharpDrop || basePersistentOffPeak) ? 87 : 85;
            String chokeSummary = degradedIntlCount >= 2
                    ? "Domestic IR clean, multiple unrelated international targets degraded"
                    : "Domestic IR clean, international path degraded under load";
            cands.add(new Candidate(prio, "Intl Egress Choke", "WARN", conf,
                    chokeSummary, ev,
                    "Domestic Iran traffic is fast and stable, while unrelated foreign targets (Cloudflare/OVH/Debian/Google) are simultaneously slow or wavy. Points to international egress congestion or dynamic limiting (cannot prove ISP intent) rather than your Wi-Fi/radio.",
                    "اینترنت داخلی سریع و پایدار است اما چندین مقصد خارجی مستقل (کلادفلر، OVH، دبیان/گوگل) همزمان کند یا پرنوسان هستند. این الگو بیشتر به گلوگاه یا محدودسازی مسیر بین‌الملل شباهت دارد نه ضعف Wi-Fi/آنتن شما.",
                    "dom_intl"));
        }

        boolean localRadioCongestion = !intlEgressChoke && (
                (domSlowOrUnstable && (highCv || badLive || localQueue || (intlBest > 0 && intlBest < 3.0)))
                        || (localQueue && (highCv || badLive || domSlowOrUnstable))
                        || ((highCv || badLive) && (in.vpnOn || !domFastAndClean))
        );
        if (localRadioCongestion) {
            List<String> ev = new ArrayList<>();
            if (domSlowOrUnstable) {
                String domDesc = domMbps > 0 ? String.format(Locale.US, "%.1f Mbps", domMbps) : "unstable";
                if (in.domIntl != null && in.domIntl.domesticRttMs > 0) {
                    domDesc += " · RTT " + in.domIntl.domesticRttMs + "ms";
                }
                if (in.domIntl != null && in.domIntl.domesticRttSpreadMs >= 120) {
                    domDesc += " (spread " + in.domIntl.domesticRttSpreadMs + "ms)";
                }
                if (in.domIntl != null && in.domIntl.domesticCv >= 0.35) {
                    domDesc += String.format(Locale.US, " CV %.0f%%", in.domIntl.domesticCv * 100.0);
                }
                ev.add("Domestic IR already slow/unstable: " + domDesc);
            }
            if (highCv) {
                ev.add(String.format(Locale.US, "Throughput variance CV %.0f%% (unstable)", in.shaping.steadyCv * 100.0));
            }
            if (badLive) {
                ev.add(String.format(Locale.US, "Jitter %dms · Loss %d%%", in.liveProbe.jitterMs, in.liveProbe.lossPercent));
            }
            if (localQueue) {
                ev.add(String.format(Locale.US, "Loaded RTT queued on local/shared side (+%dms)", Math.max(0, in.bufferbloat.worstDeltaMs())));
            }
            if (in.vpnOn) {
                ev.add("VPN active — domestic vs intl separation skipped (guardrail)");
            }
            sharedProof.addAll(ev);
            boolean strongLocal = (domSlowOrUnstable && (highCv || badLive || localQueue)) || (highCv && badLive);
            int prio = (domSlowOrUnstable && (highCv || badLive || localQueue)) ? 76 : 72;
            String summary = in.vpnOn
                    ? "Unstable latency/throughput via VPN (radio or tunnel)"
                    : "Unstable domestic & international link (radio/Wi-Fi/local)";
            String hintEn = in.vpnOn
                    ? "Latency/throughput fluctuated while VPN is ON. Toggle VPN OFF to split local/radio congestion from international egress or tunnel issues."
                    : "Speed and latency fluctuate on both domestic and international paths (or domestic is already slow/jittery) — typical of weak 5G/Wi-Fi signal, busy tower, or router congestion.";
            String hintFa = in.vpnOn
                    ? "در حالت VPN روشن نوسان سرعت/پینگ دیده شد. برای تفکیک شلوغی محلی/رادیویی از مشکل تونل یا مسیر بین‌الملل، VPN را خاموش و دوباره تست کنید."
                    : "هم مسیر داخلی و هم بین‌الملل ناپایدار هستند (یا دانلود داخلی خودش کند/پرنوسان است) — معمولاً نشانه ضعف سیگنال ۵G/Wi-Fi، شلوغی دکل یا شلوغی مودم است.";
            cands.add(new Candidate(prio, "Local / Radio Congestion", "WARN", strongLocal ? "HIGH" : "MED",
                    summary, ev, hintEn, hintFa, in.vpnOn ? "vpn_ab" : "bufferbloat"));
        }

        // 7b. Loaded-RTT / Bufferbloat (dedicated queueing evidence)
        if (in.bufferbloat != null && in.bufferbloat.hasQueueing()) {
            int delta = Math.max(0, in.bufferbloat.worstDeltaMs());
            String grade = in.bufferbloat.overallGrade;
            boolean severe = "D".equals(grade) || "F".equals(grade) || delta >= 150;
            List<String> ev = Collections.singletonList(in.bufferbloat.summary);
            sharedProof.addAll(ev);
            if (intlQueue) {
                cands.add(new Candidate(76, "Intl Bufferbloat", "WARN", severe ? "HIGH" : "MED",
                        String.format(Locale.US, "Intl RTT inflated +%dms under DL (Grade %s, IR clean)", Math.max(0, in.bufferbloat.intlDeltaMs), in.bufferbloat.intlGrade),
                        ev,
                        "Domestic IR stayed responsive while international download caused heavy queueing delay — points to congestion or a deep queue on the international path.",
                        "مسیر داخلی در حین دانلود روان ماند اما دانلود بین‌الملل باعث جهش شدید پینگ شد — نشانه صف‌شدن بسته‌ها (queue/bufferbloat) روی مسیر بین‌الملل است.",
                        "bufferbloat"));
            } else if (vpnQueue) {
                cands.add(new Candidate(76, "VPN Tunnel Bufferbloat", "WARN", severe ? "HIGH" : "MED",
                        String.format(Locale.US, "VPN path RTT inflated +%dms under DL (Grade %s)", Math.max(0, in.bufferbloat.intlDeltaMs), in.bufferbloat.intlGrade),
                        ev,
                        "Latency spiked during download over VPN (guardrail active). Test a lighter/less-loaded VPN server or compare with VPN OFF.",
                        "حین دانلود روی VPN پینگ به‌شدت بالا رفت (محافظ VPN فعال است). سرور خلوت‌تر یا مقایسه با حالت بدون VPN را امتحان کنید.",
                        "vpn_ab"));
            } else if (localQueue) {
                cands.add(new Candidate(75, "Local Bufferbloat", "WARN", severe ? "HIGH" : "MED",
                        String.format(Locale.US, "Local/radio RTT inflated +%dms under load (Grade %s)", delta, grade),
                        ev,
                        "Latency jumped during domestic download or domestic RTT spiked during international download — enable router SQM/QoS or check Wi-Fi/signal strength.",
                        "پینگ در حین دانلود داخلی بالا رفت (یا دانلود بین‌الملل روی پینگ داخلی اثر گذاشت) — مشکل از صف مودم/Wi-Fi یا شبکه موبایل است (فعال‌سازی SQM/QoS یا بررسی آنتن کمک می‌کند).",
                        "bufferbloat"));
            }
        }

        // 7c. Sharp Drop vs Same-Hour / Off-Peak (Night 00–06) Baseline
        if (in.baselineComparison != null && in.baselineComparison.isAlert()) {
            BaselineStore.Comparison bc = in.baselineComparison;
            List<String> ev = Collections.singletonList(bc.summary);
            sharedProof.addAll(ev);
            if (basePersistentOffPeak) {
                String conf = (bc.nightSamples >= 5) ? "HIGH" : "MED";
                cands.add(new Candidate(83, "Persistent Off-Peak Choke", "WARN", conf,
                        bc.summary, ev,
                        "Even during off-peak Night (00–06) hours your international speed stays low relative to domestic IR or burst peak — points to persistent limiting rather than evening congestion.",
                        "حتی در ساعات کم‌مصرف شب (۰۰ تا ۰۶) سرعت بین‌الملل نسبت به اینترنت داخلی یا شروع دانلود پایین می‌ماند — یعنی محدودیت فراتر از شلوغی ساعت اوج است.",
                        "shaping"));
            } else if (baseSharpDrop) {
                boolean high = (bc.sharpDropVsSameHour && bc.sharpDropVsNight)
                        || bc.sameHourSamples >= 4 || bc.nightSamples >= 4;
                String label = in.vpnOn ? "Drop vs VPN Baseline" : "Sharp Drop vs Baseline";
                String hintEn = in.vpnOn
                        ? "Current international speed dropped sharply below your own VPN baseline — try switching VPN server or compare DIRECT."
                        : "Current international speed dropped sharply below your own same-hour or off-peak Night (00–06) baseline — compare Domestic IR and re-test later to see if it persists.";
                String hintFa = in.vpnOn
                        ? "سرعت بین‌الملل روی VPN نسبت به پایه همیشگی خودتان افت شدید دارد — سرور VPN را عوض کنید یا با حالت مستقیم مقایسه نمایید."
                        : "سرعت بین‌الملل نسبت به پایه همیشگی همان ساعت یا پایه شب (۰۰ تا ۰۶) افت شدید دارد — با اینترنت داخلی مقایسه کنید و کمی بعد دوباره تست بگیرید.";
                cands.add(new Candidate(80, label, "WARN", high ? "HIGH" : "MED",
                        bc.summary, ev, hintEn, hintFa, "shaping"));
            }
        }

        if (in.passiveBaselineDelta != null && !in.passiveBaselineDelta.isEmpty()) {
            sharedProof.add(in.passiveBaselineDelta);
        }

        // 8. Clean or Inconclusive fallback
        if (cands.isEmpty()) {
            boolean hasThroughput = (in.flow != null && in.flow.score >= 62)
                    || (in.shaping != null && in.shaping.ok)
                    || (in.domIntl != null && in.domIntl.intlBestMbps() > 0);
            boolean liveOk = in.liveProbe != null && in.liveProbe.qualityScore >= 60;
            if (hasThroughput && liveOk) {
                List<String> ev = new ArrayList<>();
                ev.add("Link Health " + in.liveProbe.qualityScore + "% · Flow Score " + (in.flow != null ? (in.flow.score + "%") : "OK"));
                if (in.bufferbloat != null && BufferbloatProbe.SIDE_NONE.equals(in.bufferbloat.side)) {
                    ev.add("Bufferbloat Grade " + in.bufferbloat.overallGrade + " (max +" + Math.max(0, in.bufferbloat.worstDeltaMs()) + "ms)");
                }
                if (in.baselineComparison != null && BaselineStore.STATUS_NORMAL.equals(in.baselineComparison.status)
                        && !in.baselineComparison.summary.isEmpty()) {
                    ev.add(in.baselineComparison.summary);
                }
                if (in.site != null && SiteProbe.VERDICT_CLEAN.equals(in.site.verdict)) {
                    ev.add((in.hideUrls ? in.site.alias : in.site.host) + " responded cleanly");
                }
                return new VerdictReport(
                        new Candidate(20, "Clean", "OK", "HIGH",
                                "No shaping, stalls, or major bottlenecks detected", ev,
                                "Both link health and real throughput look healthy right now.",
                                "در حال حاضر هم سلامت خط و هم سرعت واقعی بدون گلوگاه و سالم به نظر می‌رسد.",
                                ""),
                        null, ev);
            } else {
                List<String> ev = new ArrayList<>();
                if (in.liveProbe != null) {
                    ev.add("Link Health " + in.liveProbe.qualityScore + "% (tiny probe only — run bottleneck check for flow)");
                } else {
                    ev.add("Waiting for diagnostic samples");
                }
                if (in.passiveBaselineDelta != null && !in.passiveBaselineDelta.isEmpty()) {
                    ev.add(in.passiveBaselineDelta);
                }
                return new VerdictReport(
                        new Candidate(10, "Inconclusive", "INFO", "LOW",
                                "Run Bottleneck Check to measure real flow & shaping", ev,
                                "Tiny latency pings cannot detect throughput caps or site-specific stalls. Run Shaping Curve or Test a Site.",
                                "پینگ‌های سبک نمی‌توانند محدودیت سرعت یا کندی یک سایت خاص را تشخیص دهند. تست منحنی سرعت یا تست یک سایت را اجرا کنید.",
                                "shaping"),
                        null, ev);
            }
        }

        Collections.sort(cands, (a, b) -> Integer.compare(b.priority, a.priority));
        Candidate primary = cands.get(0);
        Candidate secondary = cands.size() > 1 ? cands.get(1) : null;
        return new VerdictReport(primary, secondary, sharedProof);
    }
}
