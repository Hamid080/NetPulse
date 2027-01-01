# Changelog

All notable changes to **NetPulse** are documented in this file.

Starting with **v2.0**, NetPulse uses simple `X.Y` versioning (`2.0 → 2.1 → … → 3.0 → 3.7 → 3.8 → 3.9 → 4.0`).

---

## [v4.0] — 2027-01-01

### Universal Built-In Outage Alert Sound & Configurable Threshold/Duration (Android + Windows + Linux)
- **Outage Alert (All Platforms)**:
  - Default rule updated to **`0%` (hitting zero) for `1 min` (`60s`)**, ON by default.
  - Added selectable thresholds (**`< 5%`**, **`< 4%`**, **`< 3%`**, **`< 2%`**, **`0%`**) and durations (**`Instant`**, **`30s`**, **`1m`**, **`2m`**).
  - Removed all vibration/buzz modes and system ringtone/`ToneGenerator` sounds (including `VIBRATE` permission on Android).
  - Bundled an identical **universal in-app error sound** (`outage_error.wav`, 52,964 bytes) across Android (`res/raw/outage_error.wav` via `AudioTrack` on `USAGE_ALARM`), Windows (`EmbeddedResource` via `SoundPlayer`), and Linux (`build_outage_wav_bytes()` served on `/api/outage-sound.wav`).
- **Android**:
  - Updated `OutageAlertManager` with live in-app banner rule updates, `AudioTrack.STATE_INITIALIZED` safety, leak-free cleanup, overflow-safe WAV parsing, and single-line threshold buttons on narrow screens.
- **Windows**:
  - Added `OutageAlertManager.cs` and embedded `outage_error.wav`, updated `AppPrefs.cs`/`MonitorEngine.cs`/`MainForm.cs` with Outage Alert controls, DPI-safe banner wrapping (`Dock = DockStyle.Top`), and monitor-aware popup positioning.
- **Linux**:
  - Hardened `sanitize_outage_settings()` against bool-as-int and string-bool traps, atomic settings writes, safe child-player reaping before temp WAV cleanup, and Web Dashboard JS race guards (`await loadOutageCfg()`, `probeInFlight`, `oaSaveSeq`, `audioBufPromise`, `audioCtx.state === 'running'`).

---

## [v3.9] — 2027-01-01

### Cross-Platform DPI Downscaling & Alert Control Fixes (Android + Windows + Linux)
- **Windows**:
  - **Symmetric DPI Downscaling**: Fixed `DpiLayout.ApplyOne` keeping `ScaleFillMinHeight` buttons (`MakeButtonGrid`) stuck at the previous higher DPI `MinimumSize.Height` when moving back down (e.g. `150% → 100%` or `200% → 125%`); minimum height is now recomputed from `BaseMinSize` and scaled `BaseHeight`.
  - **GrowAndShrink Container Fix**: Switched 17 `AutoSize = true` `TableLayoutPanel`, `FlowLayoutPanel`, and `RoundedCard` containers in `MainForm.cs` and `DiagnosticHelpForm.cs` (including `MakeButtonGrid`, metric tiles, header/footer rows, and help-card inner stacks) from WinForms' default `AutoSizeMode.GrowOnly` to `AutoSizeMode.GrowAndShrink` so they shrink back down cleanly after DPI decreases instead of staying stuck at peak height.
  - **Stale Container Layouts & Bounds on Downscale**: Changed `ApplyTreeInternal` to resume layout on container controls (`c.Controls.Count > 0`), skipped unclamped `MinimumSize`/`MaximumSize` assignment for top-level `Form`s in `DpiLayout.ApplyOne` (owned by `ClampFormToWorkingArea`), added proportional column-width calculation for percent-based multi-column `TableLayoutPanel`s in `RefreshWrappedLabels`, and guarded `MainForm.OnDpiChanged` and `DiagnosticHelpForm.OnDpiChanged` to only apply `SuggestedRectangle` when `WindowState == Normal` and clear stale higher-DPI `MinimumSize` first.
  - **Help Guide & Modal Dialog Polish**: Locked `DiagnosticHelpForm` card widths via `MinimumSize`/`MaximumSize` (uniform full width for EN and RTL Persian cards), cached and disposed card fonts in `Dispose`, disposed cleared card controls on `EN`/`فارسی` toggle, added `SuspendLayout`/`ResumeLayout` and re-entrancy protection in `DiagnosticHelpForm`, and re-ran `RefreshWrappedLabels` in modal dialog `Shown` handlers after `ClampFormToWorkingArea`.
  - **Scroll Viewport Sync**: Updated `MainForm.SyncRootWidth()` to re-sync `_rootStack.Location` against updated `AutoScrollPosition` and re-run once if scrollbar visibility changes `_scrollPanel.ClientSize.Width`. Added `ScheduleRelayout` on mode switch, Tools collapse/expand, and empty saved-logs rebuild.
  - Bumped Windows version to `3.9` (Standalone & Lite `.exe`).
- **Android**:
  - **Persistent Outage Alert Control**: Changed `OutageAlertManager` notification to `setAutoCancel(false)` so tapping the notification body to open the app no longer hides the `"Stop Alert"` button while the alarm/vibration is still active. Swiping the notification away still stops the alert via `deleteIntent`.
  - Bumped Android version to `3.9` (`versionCode="42"`).
- **Linux**:
  - Bumped `linux/netpulse.py` to `3.9` for unified cross-platform release (`NetPulse-Linux-v3.9.py`).

---

## [v3.8] — 2027-01-01

### Cross-Platform Bug-Fix & Reliability Release (Android + Windows + Linux)
- **Android**:
  - **Outage Alert Reliability**: Fixed phantom alerts when locking the screen with default `Screen-Off = OFF` (resets pending outage timer & stops watch task when probing pauses). Switched `"Stop Alert"` notification action and swipe-dismiss to a non-exported `OutageAlertReceiver` (`PendingIntent.getBroadcast`) so stopping works reliably even when the app is backgrounded or the monitoring service is paused/stopped. Switching `Buzz`/`Sound`/`Both` now updates an active alert immediately, and silent/missing default alarm URIs safely fall back to the ALARM-stream `ToneGenerator`.
  - **Flow Score Accuracy & Sync**: Preserved `-1` sentinel for untested `Stalls`/`DPI` signals (with `dpiTested` persistence) so MTU-only or Bufferbloat-only checks no longer display fake `Stalls 0 · DPI 0`. Fixed failed Smart Speedtests being ignored when an older non-stale snapshot existed. Resolved live network transport directly so pausing + toggling VPN immediately invalidates the old network's Flow Score. Added responsive scroll height and Persian-localized age labels in `FlowScoreDialog`.
- **Windows**:
  - **High-DPI & Resolution-Change Fixes**: Fixed `ModernButton`s inside `MakeButtonGrid` (`Dock = Fill`) keeping unscaled `28px`/`34px` heights at `125%–200%` DPI (now scaled via `MinimumSize.Height` from 96-DPI baselines). Eliminated double-scaling of help card padding/margins in `DiagnosticHelpForm` across repeated DPI/resolution changes. Fixed `SyncRootWidth()` resetting `_rootStack.Location` without honoring `AutoScrollPosition`. Guarded `ClampFormToWorkingArea` against `Maximized` windows and tiny working areas. Added `AutoScroll` and label wrapping to modal dialogs, and bumped version to `3.8` (Standalone & Lite `.exe`).
- **Linux**:
  - Bumped `linux/netpulse.py` to `3.8` for unified cross-platform release (`NetPulse-Linux-v3.8.py`).

---

## [v3.7] — 2027-01-01

### Cross-Platform Release (Android + Windows + Linux)
- **Android**:
  - **Bottleneck Detection & Flow Score Sync**: Unified Flow Score % across Monitor and Diagnostics tabs with explicit `LIVE` / `HYBRID` / `SNAPSHOT` / `STALE` freshness badges, persisted diagnostic baseline across restarts, and live-probe dynamic adjustments for outages (`0%`), severe loss, and heavy latency spikes.
  - **Flow Score Breakdown Dialog (EN / فارسی)**: Tapping Flow Score on either tab opens a dedicated bilingual breakdown showing every factor (Throughput, Shaping, 1v4 Ratio, Stalls/DPI/MTU/Queue, IR/Intl Gap, Live Probe Adjustment) with weight, raw value, sub-score, freshness tag, plain-language explanations, and quick actions (`Run Full Check` / `Shaping Only`).
  - **Outage Alert (<5% for 30s)**: ON by default (`Buzz` mode) in both Normal and Advanced settings with selectable `Buzz`, `Sound` (loud ALARM stream audible even on silent/vibrate), or `Both` modes, `Test Alert` button, and high-priority dismissible notification with `Stop Alert`. Skips paused, warmup, and true No Network / Airplane mode states.
  - Includes the full v4 bottleneck suite (Shaping/Plateau curve, VPN A/B Compare, Real-Site/CDN Probe, Domestic vs Intl DL, Bufferbloat, MTU check, Local Baselines, and Evidence Verdict engine).
- **Windows**:
  - **Fixed High-DPI & Resolution-Change UI Scrambling**: Added idempotent 96-DPI baseline layout scaling (`DpiLayout`), dynamic DPI scaling across `RoundedCard`, `ModernButton`, and `SparklineControl`, live `WM_DPICHANGED` + `DisplaySettingsChanged` handling, viewport-synced scrollable layout width, working-area bounds clamping, and responsive `DiagnosticHelpForm` header layout.
  - Bumped Windows release version to `3.7` (Standalone & Lite `.exe`).
- **Linux**:
  - Bumped `linux/netpulse.py` to `3.7` for unified cross-platform release (`NetPulse-Linux-v3.7.py`).

---

## [v3.0] — 2026-12-20

### Manual QUIC Re-check, VPN Handshake Warmup & Adaptive Fast Mode
- **Android, Windows & Linux**: Upgraded the QUIC indicator to display **QUIC open** / **QUIC blocked** / **QUIC …** states with a manual `↻` refresh button and automatic sync after diagnostics.
- **Android & Windows**: Added VPN handshake warmup on transport switch and adaptive fast probing after consecutive failures or outages for faster recovery detection.

---

## [v2.9] — 2026-12-19

### Cross-Platform QUIC Blocked Indicator & Help Guide
- **Android, Windows & Linux**: Added live **QUIC blocked** status detection (rechecked every 10 minutes and on network/transport change) with a clickable `?` help guide explaining QUIC/UDP 443 blocking and mitigation.

---

## [v2.8] — 2026-12-19

### Cross-Platform Diagnostics Engine & Linux Support
- **Android**: Added `DiagnosticEngine.java` and `DiagnosticHelpDialog.java` with integrated diagnostics UI in `MainActivity.java`, plus `NetworkProber` and `SessionRecorder` updates.
- **Windows**: Added `DiagnosticEngine.cs` and `DiagnosticHelpForm.cs` with integrated diagnostics UI in `MainForm.cs` and `NetworkProber.cs` updates.
- **Linux (New)**: Added zero-dependency `linux/netpulse.py` supporting CLI probing (`probe`), network diagnostics (`diag`), HTML report export, and a local web dashboard (`--web`).

---

## [v2.7] — 2026-12-14

### Android & Windows Reliability, TLS Verification, and UX Improvements
- **Android**:
  - Added **Copy .md** and **Share** buttons to Session Log details, plus safer `SessionRecorder` persistence.
  - Enabled strict HTTPS hostname verification (`EndpointIdentificationAlgorithm("HTTPS")`), proper `HttpURLConnection` cleanup, and `org.json.JSONObject` parsing in `NetworkProber`.
  - Hardened `BootReceiver`, `NetMonitorService` receiver registration (`RECEIVER_NOT_EXPORTED` on Android 13+), monotonic `elapsedRealtime()` speed tracking, and notification speed deduplication.
  - Fixed Compare dialog executor shutdown on dismiss and aligned warmup probe count text (`6 probes`).
- **Windows**:
  - Added single-instance window activation (`SetForegroundWindow` via `EventWaitHandle`), `2 MB` and `100 MB` burst options, and saved Custom Target chips in the dashboard.
  - Improved `NetworkProber`, `MonitorEngine`, `SessionRecorder`, `SparklineControl`, `TrayIconRenderer`, and `UpdateChecker` reliability.

---

## [v2.6] — 2026-12-07

### Android Quick Settings Tile Polish
- **Heartbeat Pulse Wave Tile Icon**: Replaced the launcher icon with a crisp 24dp monochrome ECG/heartbeat wave vector (`ic_qs_pulse.xml`) that properly tints with Android/MIUI Quick Settings themes.
- **Instant Toggle Feedback & Live Updates**: Tapping the Quick Settings tile now switches Active/Paused state **instantly (0ms)** without needing to close and reopen Quick Settings, and streams live score/latency updates while the shade is open.

---

## [v2.5] — 2026-12-07

### Windows UI Overhaul, Metric Tile Fix & Lite Build
- **Fixed Real-Time Metric Tiles in Windows App**: `TCPing`, `Real Delay`, `Jitter`, and `Loss` inside the Windows dashboard now use responsive High-DPI-safe `AutoSize` layouts so live readings always render clearly at 100%–200% Windows scaling.
- **Sleek Modern Dark UI Redesign**: Replaced raw WinForms panels/buttons with custom anti-aliased `RoundedCard`, `ModernButton` (smooth hover/active states), proportional edge-to-edge `TableLayoutPanel` grids, and a dark System Tray context menu renderer.
- **Two Windows Builds on Every Release**:
  - `NetPulse-Windows-Standalone-v2.5.exe` — self-contained single-file `win-x64` (zero installs needed).
  - `NetPulse-Windows-Lite-v2.5.exe` — tiny ~300 KB framework-dependent `win-x64` build (uses .NET 8 Desktop Runtime).

---

## [v2.4] — 2026-12-07

### New: NetPulse for Windows (Standalone `.exe`)
- **1:1 Windows Port (`windows/`, C# .NET 8 WinForms, standalone single-file `win-x64` `.exe`)**:
  - **System Tray Live Icon**: Displays live Health `%`, `RD ms`, or `TCP ms` right in the Windows taskbar tray with color-coded status, red recording dot, live hover tooltip, and right-click **`Record | Refresh | Pause | Exit`** menu.
  - **Same Core Engine**: Single-socket fresh `TCPing + TLS + HTTP HEAD`, 2-minute DNS cache, Iranian DNS sinkhole & DPI detection, log-logistic `0–100%` score, snappy 25s 3-stage warmup, silent 3-in-3s wake after Windows sleep, zero-power offline standby, and auto-refresh on network/VPN change.
  - **Dark Dashboard**: Time-scaled 5-minute chart (`-5m / -3m / -1m / now`, micro-dots, dashed dividers, dynamic emerald `20p` bottom bracket), Session Recorder (`Min/Avg/P95/Max` + labels + `.md` export to Windows `Downloads`), Compare 4 Targets, Speed Burst & Exit IP, Normal vs Advanced modes, Start with Windows option, and GitHub Release update checker.
  - **Dual Release CI**: Every tag now automatically publishes both `NetPulse-vX.Y.apk` (Android) and `NetPulse-Windows-vX.Y.exe` (Windows).

---

## [v2.3] — 2026-12-07

### Improvements
- **Dynamic 20-Probe Window Bracket on Live Chart**: Added a sleek emerald bottom range bracket (`|—— 20p ——|`) right above the time axis that dynamically tracks the active ≤20-probe rolling window driving live Score, Jitter, and Loss % (distinct from the gray vertical dashed Refresh/Resume divider).
- **Unified Record / Refresh / Resume Warmup**: Starting a recording now resets cleanly and runs the exact same 3-stage warmup as Refresh & Resume (`Calculating 3…2…1` → `Normalising` 7s → silent 15s taper → steady), keeping live notification metrics and recording sessions aligned from probe #1.

---

## [v2.2] — 2026-12-07

### Improvements
- **Snappier Warmup & Recording Ramp (25s total, 36% fewer probes)**:
  - **Stage 1 (`0–3s`)**: 6 probes (2/sec) — `Calculating 3…2…1` on Start/Refresh/Resume (silent on Record).
  - **Stage 2 (`3–10s`)**: 7 probes (1/sec) — `Normalising` (silent on Record).
  - **Stage 3 (`10–25s`)**: Silent 15s bridge — 3 probes every 5s (when steady interval > 5s), then steady Wi-Fi (`10s`) / Mobile (`15s`) interval.

---

## [v2.1] — 2026-12-07

### Improvements
- **Instant Screen-On Wake**: Unlocking your phone after screen-off now skips the `Calculating` and `Normalising` warmup tags — it silently takes **3 quick readings in 3 seconds** and immediately transitions to your configured Wi-Fi (`10s`) or Mobile 4G/5G (`15s`) probe interval.

---

## [v2.0] — 2026-12-07

Major milestone release consolidating all battery, diagnostic, charting, and UI refinements into a clean, lightweight (~169 KB) daily-driver monitor.

### Battery & Performance
- **Single-socket probes**: Measures `TCPing` (`SYN → SYN-ACK`) and immediately upgrades the same fresh socket to TLS + `HEAD` for `Real Delay` — cutting TCP handshakes and cellular radio packets in half.
- **Separate Wi-Fi & Mobile (4G/5G) intervals**: Defaults to **`10s` on Wi-Fi** and **`15s` on Mobile (4G/5G)**, with independent controls in Advanced Mode.
- **Auto-shrinking thread pool**: Probe worker pool automatically scales down to 0 idle threads after 30s.
- **2-minute DNS cache & event-driven transport cache**: Eliminates repeated DNS lookups and per-second `ConnectivityManager` polling.
- **Zero-wakeup idle speed loop**: Completely cancels the 1-second timer when Speed is `Off` and the app UI is closed, paused, offline, or screen-off.
- **Default Screen-Off Probing → `Off`**: Zero background probing while the phone is locked.

### Diagnostics, Recording & UX
- **Session Recorder & Markdown Logs**: Record from the app or notification shade (`Record | Refresh | Pause`) with top-bar `● REC` and notification `🔴REC` indicators, silent fast-probe ramp, independent recording-only loss %, **`Min / Avg / P95 / Max` latency**, optional log **labels/notes**, auto-save on Exit, and one-tap `.md` export to Android **Downloads**.
- **One-Tap Multi-Target Check**: Compare Cloudflare, Google, Mullvad, and GitHub in parallel without affecting live rolling stats.
- **Android Quick Settings Tile**: Start / Pause / Resume NetPulse directly from the Quick Settings shade.
- **True Time-Scaled Live Chart**: Dynamic relative X-axis (`-5m`, `-3m`, `-1m`, `now`), per-probe micro-dots, and dashed session dividers across Refresh / Resume / Network Switch.
- **Tidy Collapsible UI**: Normal vs Advanced modes with unified settings, 3 collapsible Advanced settings cards (collapsed by default), and `↺ Reset to Defaults`.

---

## [v1.0.10 – v1.0.22] — 2026-12-05 to 2026-12-07

- `v1.0.22`: Auto-shrinking thread pool, separate Wi-Fi (`10s`) & Mobile (`15s`) intervals, auto-save recording on Exit, `Min / P95 / Max` + optional labels in Session Logs, Multi-Target Check, and Quick Settings Tile.
- `v1.0.21`: Single-socket probes, 2-minute DNS cache, cached transport & `PendingIntent`s, idle speed timer stop, Screen-Off default `Off`.
- `v1.0.20`: Collapsible Advanced settings cards (collapsed by default).
- `v1.0.19`: Removed unused `usesCleartextTraffic` manifest flag and updated README.
- `v1.0.18`: Grouped Advanced settings into 3 clean cards (*Probing & Target*, *Notification & Display*, *Behavior & Battery*).
- `v1.0.17`: Dynamic relative X-axis (`-5m`, `-3m`, `-1m`, `now`) and probe micro-dots on chart lines.
- `v1.0.16`: True time-scaled chart, top-bar & notification `REC` indicators, `Record | Refresh | Pause` notification actions, silent fast recording ramp, exact recording-only loss %.
- `v1.0.15`: Session Recorder + `.md` export to Downloads, 10s default with 3-stage tapered warmup, chart dashed dividers, zero-power offline standby.
- `v1.0.14`: In-app GitHub Releases update checker and automated GitHub Actions APK release workflow.
- `v1.0.12 – v1.0.13`: Renamed Pro → Advanced, redesigned first-launch mode picker, unified settings across modes + Reset to Defaults.
- `v1.0.10 – v1.0.11`: Auto-refresh on network/VPN change, screen-off probing policies, collapsible Normal burst card, clickable GitHub footer.
