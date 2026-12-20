# NetPulse

A lightweight, zero-dependency **cross-platform network quality monitor** (Android, Windows, and Linux) that measures **real international internet quality** — not just ICMP ping or domestic intranet reachability — and displays it live in your status bar / notification shade (Android), system tray (Windows), or CLI / local web dashboard (Linux).

Built specifically for unstable, throttled, DPI-filtered, or VPN-routed connections (Wi-Fi, Mobile, WireGuard / Mullvad, etc.).

---

## Platforms at a Glance

| Platform | Artifact | Runtime / Notes |
| :--- | :--- | :--- |
| **Android** | `NetPulse-vX.Y.apk` | Native Java (`minSdk 26`, `targetSdk 34`), ~233 KB, no Gradle/Play Services |
| **Windows (Standalone)** | `NetPulse-Windows-Standalone-vX.Y.exe` | Single-file self-contained `win-x64` C# WinForms (no runtime install needed) |
| **Windows (Lite)** | `NetPulse-Windows-Lite-vX.Y.exe` | ~300 KB `win-x64` binary (uses installed .NET 8 Desktop Runtime) |
| **Linux** | `NetPulse-Linux-vX.Y.py` | Single zero-dependency executable Python 3 script (CLI + local web dashboard) |

Download all builds from [GitHub Releases](https://github.com/Hamid080/NetPulse/releases/latest).

---

## Why NetPulse?

Standard ping apps often report `20 ms / Good` even when international HTTPS traffic is throttled, dropped by DPI, or DNS-poisoned. NetPulse probes the full real path on every cycle:

- **Single-Socket Fresh TCPing & Real Delay (RD)**: Measures `SYN → SYN-ACK` (`TCPing`), then immediately upgrades the **same fresh socket** to TLS (`TLS handshake + HTTP HEAD TTFB`) for `Real Delay` — catching DPI stalls and international throttling with **50% fewer TCP handshakes and radio wakeups**.
- **Strict TLS Verification & Hardened Probing**: Uses strict HTTPS hostname verification on Android, proper connection cleanup, monotonic speed tracking, and `RECEIVER_NOT_EXPORTED` receiver registration on Android 13+.
- **Battery-First Architecture**: Auto-shrinking probe thread pool (0 idle threads), short 2-minute DNS cache (auto-cleared on network change or failure), event-driven transport caching via `NetworkCallback`, zero background 1-second timer wakeups when Speed is `Off`, **separate Wi-Fi (`10s`) & Mobile 4G/5G (`15s`) intervals**, and **Screen-Off Probing defaulted to `Off`**.
- **DNS Sinkhole & Intranet Detection**: Flags poisoned DNS responses (e.g. `10.10.34.x`, `0.0.0.0`, `127.0.0.1`) and TCP-open / HTTPS-blocked intranet states.
- **Log-Logistic Health Score (`0%` – `100%`)**:
  - `0%` (`OFFLINE`) is reserved strictly for literal offline / 100% probe loss.
  - Connected links score asymptotically from `1%` to `99%` using Real Delay, Jitter, and Probe Loss — so a slow but usable VPN never falsely reads `0% OFFLINE`.
- **Snappy 3-Stage Tapered Warmup (Battery-Friendly)**:
  - **Stage 1 (`0–3s`)**: `Calculating 3…2…1` — 6 fast probes (2/sec) for a quick baseline.
  - **Stage 2 (`3–10s`)**: `Normalising` (7s) — unlocks live numbers while firing 7 probes (1/sec).
  - **Stage 3 (`10–25s`)**: Silent settling bridge (3 probes every 5s when steady interval > 5s; skipped if ≤ 5s).
  - **Steady State (`25s+`)**: Probes at your chosen interval (**`10s` Wi-Fi** / **`15s` Mobile 4G/5G** defaults).
  - **Screen-On Wake**: Silently fires 3 quick readings in 3s (no `Calculating`/`Normalising` tags) and resumes steady state.
- **VPN Handshake Warmup & Adaptive Fast Mode (v3.0)**: Switching onto a VPN triggers a dedicated handshake warmup; consecutive failures or outages temporarily switch to faster probing so recovery is detected immediately.
- **Zero-Power Offline Standby**: When mobile data/Wi-Fi is off or dropped (e.g., during a non-VoLTE voice call), NetPulse halts all probes and speed polling, zeroes speed to `0`, and wakes automatically the moment connectivity returns.

---

## Cross-Platform Diagnostics & QUIC Status

Available on **Android**, **Windows**, and **Linux**:

- **5-Module Diagnostics Suite**: Run all checks or individual modules with built-in `?` help guides and optional IP redaction:
  1. **Fault Attribution** (`attribution`)
  2. **DNS Lab** (`dns`)
  3. **DPI & Stall Check** (`dpi`)
  4. **VPN Readiness** (`vpn`)
  5. **Smart Speed Test** (`speed`)
- **Offline HTML Report Export**: Export diagnostic results as a clean standalone `.html` report.
- **Live QUIC / UDP 443 Indicator**: Displays **QUIC open** / **QUIC blocked** / **QUIC …** status (rechecked every 10 minutes, on network/transport change, and synced after diagnostics), with a manual **`↻`** refresh button and a clickable **`?`** help guide explaining QUIC/UDP 443 blocking and mitigation.

---

## Live Chart & Session Recorder

- **True Time-Scaled Live Latency Chart**: Plots TCPing (cyan) and Real Delay (amber) by exact timestamp over a 5-minute sliding window with dynamic relative X-axis ticks (`-5m`, `-3m`, `-1m`, `now`), tiny per-probe micro-dots, a dynamic emerald bottom range bracket (`20p`) tracking the active rolling window, and vertical dashed dividers on Refresh / Resume / Record / Network Switch.
- **Session Recorder & Markdown Logs (Advanced Mode)**:
  - Start/stop recording from the app, system tray (Windows), or notification shade (`Record` / `Stop Rec`), with a live `● REC` badge.
  - Runs the same clean 3-stage warmup as Refresh & Resume so live metrics and the recorded session stay aligned from probe #1.
  - Stops with a summary popup showing local date/time, timezone, **`Min / Avg / P95 / Max` latency**, and an **optional label/note**; auto-saves any active recording on Exit; exports clean `.md` reports to **Downloads** with **Copy .md** and **Share** actions on Android.

---

## Modes: Normal vs Advanced

On first launch, NetPulse lets you choose **Normal** or **Advanced** mode (switchable anytime from the top bar). All settings are **unified** across both modes, and both modes include a **`↺ Reset to Defaults`** button.

### Normal Mode
- **Mellow 1-line notification / tray**: Health `%` + optional **Total `↕` speed** (`On` / `Off`), no action buttons.
- **Collapsible Speed Burst & Exit IP card** (tap to expand).
- **Quick Settings**: Show Speed (`On` / `Off`), Screen-Off Probing (`30s` / `Off` default on Android), and Reset to Defaults.

### Advanced Mode
Organized into 3 collapsible settings cards (collapsed by default):
1. **Probing & Target**: Custom IP/domain + saved target chips (Windows) & presets, **Compare 4 Targets** (parallel Cloudflare / Google / Mullvad / GitHub check), Measurement Mode (`HTTPS` / `TCPing Only`), **Wi-Fi Probe Interval** (`2s`, `5s`, `10s` default, `15s`, `30s`), and **Mobile (4G/5G) Probe Interval** (`5s`, `10s`, `15s` default, `20s`, `30s`).
2. **Notification / Tray & Display**: Status Bar / Tray Icon (`Health %` / `RD ms` / `TCP ms`), Metrics Shown (`TCP / RD / Jitter / Loss`), Metrics Averaging (`Instant` / `2-probe` / `3-probe`), Speed Display (`Total ↕` / `Separate ↓↑` / `Off` — always in `KB/s` & `MB/s`, never bits), Speed Averaging (`Instant` / `2s` / `3s`), notification/tray actions **`Record | Refresh | Pause`**, plus an **Android Quick Settings Tile** with a monochrome pulse-wave icon and instant 0ms toggle feedback.
3. **Behavior & Battery**: Auto-Refresh on Network / VPN Change (`On` / `Off`), Screen-Off Probing (`Keep` / `30s` / `1 min` / `Off` default), Start with Windows & single-instance window activation (Windows), and Reset to Defaults.

---

## Speed Burst, Exit IP & Updates

- **Download & Upload Bursts**: Configurable `1` – `100 MB` (default `3 MB`; includes `2 MB` and `100 MB` options on Windows), always reported in **Megabytes per second (`MB/s`)**.
- **Exit IP / Mullvad Check**: Verifies your current public exit IP, country, and VPN status via `am.i.mullvad.net/json` (Cloudflare trace fallback).
- **In-App Update Checker**: Automatically checks GitHub Releases (6-hour cooldown) and offers a manual **Check for Updates** link.

---

## Linux CLI & Web Dashboard

`linux/netpulse.py` requires only Python 3 (no `pip` packages):

```bash
# Single or continuous TCPing + HTTPS Real Delay probe
python3 linux/netpulse.py probe --target cp.cloudflare.com:443 --watch 5

# Run full 5-module diagnostics suite (optionally redact IPs and export HTML)
python3 linux/netpulse.py diag --module all --redact --html report.html

# Launch local Web Dashboard (default: http://127.0.0.1:8787)
python3 linux/netpulse.py --web --host 127.0.0.1 --port 8787
```

---

## Installation & Building from Source

- **Play Protect / SmartScreen Note**: Because NetPulse is an open-source app with a self-signed certificate (Android) / unsigned binary (Windows), Android may prompt **More details → Install anyway** and Windows SmartScreen may prompt **More info → Run anyway**.
- **Updating on MIUI / Android**: Tap **EXIT** inside the app before installing an updated APK so the package installer doesn't stall on the running foreground service.

### Build Locally
- **Android (Termux / Linux, zero Gradle)**: `./build.sh`
- **Windows (.NET 8 SDK)**: `dotnet publish windows/NetPulse.csproj -c Release -r win-x64 --self-contained true`
- **Linux**: Ready to run directly (`chmod +x linux/netpulse.py && ./linux/netpulse.py --help`)

`build.sh` auto-bumps `versionCode` / `versionName`, compiles with `aapt2`, `javac --release 11`, and `d8 --min-api 26`, 4-byte aligns `resources.arsc` + `classes.dex`, signs & verifies `build/NetPulse.apk`, and copies it to `/storage/emulated/0/Download/NetPulse.apk`.

For full version history, see [CHANGELOG.md](CHANGELOG.md).
