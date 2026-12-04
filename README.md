# NetPulse

Lightweight native Android app (zero third-party dependencies) that measures **real internet quality** — not just ICMP ping or intranet reachability — and displays it live in your notification bar and status bar.

Built for censored/throttled networks (e.g. Iran, multi-ISP, Mullvad / WireGuard / OpenVPN) where ping ports may stay open even when real international HTTPS traffic is blocked, DPI-reset, or heavily jittered.

## Features

- **TCPing (`SYN → SYN-ACK`)**: Real TCP handshake latency to any custom IP or domain (`host:port`, default `443`).
- **Real Delay (Fresh TLS + HTTP TTFB)**: Opens a fresh TLS socket (with SNI, no keep-alive reuse) and measures end-to-end latency to the first HTTP response byte.
- **Intranet / DPI & DNS Poisoning Detection**:
  - Flags **`INTRANET / DPI`** when TCPing succeeds but TLS/HTTP fails or resets.
  - Flags **`DNS POISONED`** on known sinkhole IPs (`10.10.34.x`, `0.0.0.0`, `127.0.0.1`).
- **Jitter & Rolling Loss %**: Mean consecutive ΔRTT jitter and probe loss % over the last 20 probes, combined into a **0–100 Quality Score** (`EXCELLENT` / `GOOD` / `FAIR` / `POOR` / `INTRANET` / `OFFLINE`).
- **Live Notification & Dynamic Status Bar Icon**:
  - Live `↓ / ↑` traffic speed via `TrafficStats` (1s refresh).
  - Dynamic status bar icon showing live **Real ms**, **TCP ms**, or **Quality Score %** (or `INT`/`OFF`).
  - Quick actions: **Test Now**, **Pause/Resume**, **Stop**.
- **On-Demand Tools**:
  - **Check IP / Mullvad**: Queries `am.i.mullvad.net/json` (with Cloudflare trace fallback) to verify exit IP, country, ISP, and Mullvad exit status.
  - **Quick Speed Burst (3 MB)**: On-demand international download Mbps test.

## Build (on Android / Termux or Linux)

Requires `aapt2`, `javac` (JDK 11+), `d8`, `apksigner`, `keytool`, `python3`, and an `android.jar` (API 34+).

```bash
./build.sh
```

The signed, 4-byte aligned APK is output to `build/NetPulse.apk`.
