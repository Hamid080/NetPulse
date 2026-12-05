# NetPulse

A lightweight (~105 KB), zero-dependency native Android monitor that measures **real international internet quality** — not just ICMP ping or domestic intranet reachability — and displays it live in your status bar and notification shade.

Built specifically for unstable, throttled, DPI-filtered, or VPN-routed connections (Wi-Fi, Mobile, WireGuard / Mullvad, etc.).

---

## Why NetPulse?

Standard ping apps often report `20 ms / Good` even when international HTTPS traffic is throttled, dropped by DPI, or DNS-poisoned. NetPulse probes the full real path on every cycle:

- **Fresh TCPing**: Measures `SYN → SYN-ACK` on a brand-new socket (no connection pooling).
- **Fresh Real Delay (RD)**: Opens a fresh `SSLSocket` (`TCP + TLS handshake + HTTP HEAD TTFB`) to catch DPI stalls and international throttling.
- **DNS Sinkhole & Intranet Detection**: Flags poisoned DNS responses (e.g. `10.10.34.x`, `0.0.0.0`, `127.0.0.1`) and TCP-open / HTTPS-blocked intranet states.
- **Log-Logistic Health Score (`0%` – `100%`)**:
  - `0%` (`OFFLINE`) is reserved strictly for literal offline / 100% probe loss.
  - Connected links score asymptotically from `1%` to `99%` using Real Delay, Jitter, and Probe Loss — so a slow but usable VPN never falsely reads `0% OFFLINE`.
- **2-Stage Warmup on Start / Refresh / Network Switch**:
  - **Stage 1 (0–5s)**: `Calculating 5…1` — fires 10 fast probes (2/sec) to build an accurate baseline.
  - **Stage 2 (5–15s)**: `Normalising` — unlocks live numbers while firing 10 more probes (1/sec) to fill the 20-probe rolling window.
  - **Stage 3 (15s+)**: Steady-state monitoring at your configured interval (default `5s`).

---

## Modes: Normal vs Advanced

On first launch, NetPulse asks you to choose **Normal** or **Advanced** mode (and you can switch anytime from the top bar):

### Normal Mode
- **Mellow 1-line notification**: Shows Health `%` (color dot + fixed-width monospace score) and an optional **Total `↕` speed** toggle (`On` / `Off`, independent of quality).
- **No notification action buttons** — clean and unobtrusive.
- **Collapsible Speed Burst & Exit IP card** (collapsed by default to keep the dashboard clean; tap to expand).
- **Auto-Refresh on Network / VPN Change**: Always active — automatically re-runs warmup when switching carrier, Wi-Fi, or VPN.
- **Screen-Off Probing**: Defaults to `30s` (battery saver), with an `Off (Pause)` toggle.

### Advanced Mode
- **Full notification metrics**: Fixed-width monospace line 2 with individual toggles for **TCP**, **RD**, **Jitter**, and **Loss** (all on by default), plus **Refresh / Pause / Exit** action buttons.
- **Custom targets & presets**: Test any IP or domain (`cp.cloudflare.com:443`, `www.gstatic.com:443`, `am.i.mullvad.net:443`, `1.1.1.1:443`, `8.8.8.8:443`, `github.com:443`, or custom hosts).
- **Measurement Mode**: `TCPing + Real Delay (HTTPS)` or `TCPing Only`.
- **Probe Interval**: `2s`, `3s`, `5s` (default), `10s`, or `15s`.
- **Status Bar Live Icon**: `Health %` (default), `RD ms`, or `TCP ms`.
- **Notification Speed Display**: `Total ↕` (default), `Separate ↓↑`, or `Off` — never shows Bytes (`0`, `<0.01K`, `0.01K–999K`, `1.00M–999M`).
- **Normalization Windows**:
  - Speed normalization: `Instant`, `2s avg`, or `3s avg` (default).
  - Metrics normalization: `Instant`, `2-probe avg` (default), or `3-probe avg`.
- **Auto-Refresh on Network / VPN Change**: Toggle `On` (default) / `Off`.
- **Screen-Off Probing**: `Keep`, `30s` (default), `1 min`, or `Off`.

---

## Speed Burst & Exit IP Tools

- **Download & Upload Bursts**: Configurable `1` – `100 MB` (default `3 MB`), always reported in **Megabytes per second (`MB/s`)**.
- **Exit IP / Mullvad Check**: Queries `am.i.mullvad.net/json` (with Cloudflare trace fallback) to verify your current public exit IP, country, and VPN status.

---

## Building from Source (Termux / Android)

NetPulse has **zero Gradle or external library dependencies** and compiles directly on-device in Termux using `aapt2`, `javac`, `d8`, `apksigner`, and Python 3:

```bash
./build.sh
```

`build.sh` automatically bumps `versionCode` / `versionName`, compiles and 4-byte aligns `resources.arsc` + `classes.dex`, signs `build/NetPulse.apk`, verifies alignment & signature, and copies the APK to `/storage/emulated/0/Download/NetPulse.apk`.

> **Updating on MIUI / Android:** Tap **Exit** on the running NetPulse notification before installing an updated APK so the system package installer doesn't stall on the active foreground service.
