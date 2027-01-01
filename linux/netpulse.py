#!/usr/bin/env python3
"""
NetPulse for Linux (CLI + Local Web Dashboard) — Zero Dependencies (Python 3.9+ stdlib).
Works on Ubuntu/Debian/Fedora desktops, Linux VPS servers, and Android Termux.

Usage:
  python3 netpulse.py probe [--target cp.cloudflare.com:443] [--watch 5]
  python3 netpulse.py diag [--redact] [--html report.html]
  python3 netpulse.py --web [--host 127.0.0.1] [--port 8787]
"""

import argparse
import concurrent.futures
import datetime
import html as html_lib
import http.server
import io
import json
import math
import os
import re
import secrets
import shutil
import socket
import ssl
import struct
import subprocess
import sys
import tempfile
import threading
import time
import urllib.request
import wave
import webbrowser

VERSION = "4.0"
USER_AGENT = f"NetPulse/{VERSION}"
IPV4_RE = re.compile(r"\b(\d{1,3}\.\d{1,3})\.(\d{1,3}\.\d{1,3})\b")

OUTAGE_THRESHOLDS = (5, 4, 3, 2, 0)
OUTAGE_DURATIONS_SEC = (0, 30, 60, 120)
DEFAULT_OUTAGE_THRESHOLD = 0      # 0% (hitting zero)
DEFAULT_OUTAGE_DURATION_SEC = 60  # 1 min
_OUTAGE_WAV_CACHE = None


def is_score_at_or_below_threshold(score: int, threshold: int) -> bool:
    if score is None or score < 0:
        return False
    if threshold <= 0:
        return score == 0
    return score < threshold


def format_outage_threshold(threshold: int) -> str:
    return "0%" if threshold <= 0 else f"<{threshold}%"


def format_outage_duration(duration_sec: int) -> str:
    if duration_sec <= 0:
        return "Instant"
    if duration_sec == 30:
        return "30s"
    if duration_sec == 60:
        return "1m"
    if duration_sec == 120:
        return "2m"
    return f"{duration_sec}s"


def format_outage_rule(threshold: int, duration_sec: int) -> str:
    th = format_outage_threshold(threshold)
    if duration_sec <= 0:
        return f"{th} instant"
    return f"{th} for {format_outage_duration(duration_sec)}"


def sanitize_outage_settings(d: dict) -> dict:
    if not isinstance(d, dict):
        return {
            "enabled": True,
            "threshold": DEFAULT_OUTAGE_THRESHOLD,
            "duration_sec": DEFAULT_OUTAGE_DURATION_SEC,
        }
    raw_en = d.get("enabled", True)
    if isinstance(raw_en, bool):
        enabled = raw_en
    elif isinstance(raw_en, (int, float)):
        enabled = bool(raw_en)
    elif isinstance(raw_en, str):
        low = raw_en.strip().lower()
        if low in ("false", "0", "no", "off"):
            enabled = False
        elif low in ("true", "1", "yes", "on"):
            enabled = True
        else:
            enabled = True
    else:
        enabled = True

    raw_th = d.get("threshold", DEFAULT_OUTAGE_THRESHOLD)
    if isinstance(raw_th, bool):
        th = DEFAULT_OUTAGE_THRESHOLD
    else:
        try:
            th = int(raw_th)
        except (TypeError, ValueError):
            th = DEFAULT_OUTAGE_THRESHOLD
    if th not in OUTAGE_THRESHOLDS:
        th = DEFAULT_OUTAGE_THRESHOLD

    raw_dur = d.get("duration_sec", DEFAULT_OUTAGE_DURATION_SEC)
    if isinstance(raw_dur, bool):
        dur = DEFAULT_OUTAGE_DURATION_SEC
    else:
        try:
            dur = int(raw_dur)
        except (TypeError, ValueError):
            dur = DEFAULT_OUTAGE_DURATION_SEC
    if dur not in OUTAGE_DURATIONS_SEC:
        dur = DEFAULT_OUTAGE_DURATION_SEC

    return {"enabled": enabled, "threshold": th, "duration_sec": dur}


def _settings_path() -> str:
    base = os.environ.get("XDG_CONFIG_HOME") or os.path.join(os.path.expanduser("~"), ".config")
    return os.path.join(base, "netpulse", "settings.json")


def load_outage_settings() -> dict:
    path = _settings_path()
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        if isinstance(data, dict) and isinstance(data.get("outage_alert"), dict):
            return sanitize_outage_settings(data["outage_alert"])
    except Exception:
        pass
    return sanitize_outage_settings({})


def save_outage_settings(cfg: dict) -> dict:
    clean = sanitize_outage_settings(cfg)
    path = _settings_path()
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        existing = {}
        try:
            with open(path, "r", encoding="utf-8") as f:
                loaded = json.load(f)
            if isinstance(loaded, dict):
                existing = loaded
        except Exception:
            pass
        existing["outage_alert"] = clean
        cfg_dir = os.path.dirname(path)
        fd, tmp_path = tempfile.mkstemp(prefix=".settings_", suffix=".tmp", dir=cfg_dir)
        try:
            with os.fdopen(fd, "w", encoding="utf-8") as f:
                json.dump(existing, f, indent=2)
                f.flush()
                os.fsync(f.fileno())
            os.replace(tmp_path, path)
        except Exception:
            try:
                os.remove(tmp_path)
            except Exception:
                pass
            raise
    except Exception:
        pass
    return clean


def has_active_network() -> bool:
    """Returns False when Linux routing table has no default route (disconnected / airplane mode)."""
    route_path = "/proc/net/route"
    if not os.path.exists(route_path):
        return True
    try:
        with open(route_path, "r", encoding="utf-8") as f:
            lines = f.read().splitlines()
        for line in lines[1:]:
            parts = line.split()
            if len(parts) >= 4:
                iface, dest, _, flags_hex = parts[0], parts[1], parts[2], parts[3]
                if iface == "lo":
                    continue
                if dest == "00000000":
                    try:
                        if int(flags_hex, 16) & 0x1:  # RTF_UP
                            return True
                    except ValueError:
                        return True
        return False
    except Exception:
        return True


def build_outage_wav_bytes() -> bytes:
    """Universal NetPulse in-app outage error alarm (22050 Hz, 16-bit mono PCM, 1.20s loop)."""
    global _OUTAGE_WAV_CACHE
    if _OUTAGE_WAV_CACHE is not None:
        return _OUTAGE_WAV_CACHE
    sr = 22050
    dur = 1.20
    n = int(sr * dur)
    raw = []
    for i in range(n):
        t = i / sr
        s = 0.0
        # Pulse 1 (0.00..0.15s): sharp A5 attention tone with harmonics
        if 0.0 <= t < 0.15:
            lt = t
            env = min(1.0, lt / 0.006) * min(1.0, (0.15 - lt) / 0.015)
            w = (
                1.00 * math.sin(2.0 * math.pi * 880.0 * t)
                + 0.35 * math.sin(2.0 * math.pi * 1760.0 * t)
                + 0.25 * math.sin(2.0 * math.pi * 2640.0 * t)
            )
            s = w * env * 0.72
        # Pulse 2 (0.21..0.36s): tritone drop to D#5 (unmistakable error interval)
        elif 0.21 <= t < 0.36:
            lt = t - 0.21
            env = min(1.0, lt / 0.006) * min(1.0, (0.15 - lt) / 0.015)
            w = (
                1.00 * math.sin(2.0 * math.pi * 622.25 * t)
                + 0.35 * math.sin(2.0 * math.pi * 1244.50 * t)
                + 0.25 * math.sin(2.0 * math.pi * 1866.75 * t)
            )
            s = w * env * 0.74
        # Pulse 3 (0.42..0.78s): urgent low dissonant error buzzer chord (A3 + D#4 + A4) with 16 Hz pulse
        elif 0.42 <= t < 0.78:
            lt = t - 0.42
            env = min(1.0, lt / 0.008) * min(1.0, (0.36 - lt) / 0.045)
            mod = 0.78 + 0.22 * math.sin(2.0 * math.pi * 16.0 * lt)
            w = (
                0.70 * math.sin(2.0 * math.pi * 220.0 * t)
                + 0.85 * math.sin(2.0 * math.pi * 311.13 * t)
                + 0.75 * math.sin(2.0 * math.pi * 440.0 * t)
                + 0.30 * math.sin(2.0 * math.pi * 622.25 * t)
                + 0.20 * math.sin(2.0 * math.pi * 933.39 * t)
            )
            s = w * env * mod * 0.52
        raw.append(s)
    peak = max((abs(x) for x in raw), default=1.0) or 1.0
    scale = 1.0 / peak
    samples = []
    for x in raw:
        y = math.tanh(x * scale * 1.45) / math.tanh(1.45)
        samples.append(max(-32767, min(32767, int(round(y * 30000.0)))))
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sr)
        wf.writeframes(struct.pack(f"<{len(samples)}h", *samples))
    _OUTAGE_WAV_CACHE = buf.getvalue()
    return _OUTAGE_WAV_CACHE


def _find_wav_player_cmd(wav_path: str):
    candidates = (
        ("paplay", [wav_path]),
        ("pw-play", [wav_path]),
        ("aplay", ["-q", wav_path]),
        ("play-audio", [wav_path]),
        ("ffplay", ["-nodisp", "-autoexit", "-loglevel", "quiet", wav_path]),
        ("mpv", ["--no-video", "--really-quiet", wav_path]),
    )
    for exe, args in candidates:
        if shutil.which(exe):
            return [exe, *args]
    return None


class OutageAlertEngine:
    """Universal outage alert state machine & in-app WAV player (no system bell/sound)."""

    def __init__(self, settings: dict, play_audio: bool = True):
        self._lock = threading.Lock()
        self._settings = sanitize_outage_settings(settings)
        self._play_audio = play_audio
        self._outage_start = 0.0
        self._last_low_score = -1
        self._last_observed_score = -1
        self._alert_active = False
        self._is_test = False
        self._suppressed = False
        self._stop_evt = None
        self._audio_proc = None
        self._audio_thread = None
        self._wav_path = None
        self._test_timer = None

    @property
    def active(self) -> bool:
        with self._lock:
            return self._alert_active

    def update_settings(self, settings: dict):
        with self._lock:
            self._settings = sanitize_outage_settings(settings)
            if not self._settings["enabled"]:
                self._reset_locked(stop_active=True)
                return
            if self._last_observed_score >= 0 and not is_score_at_or_below_threshold(self._last_observed_score, self._settings["threshold"]):
                self._reset_locked(stop_active=not self._is_test)
            elif self._outage_start > 0.0 and not self._is_test:
                self._maybe_fire_locked(time.monotonic())

    def evaluate(self, score: int, active_probing: bool = True, connected_network: bool = True, steady_phase: bool = True) -> bool:
        with self._lock:
            if not self._settings["enabled"]:
                self._reset_locked(stop_active=True)
                return False
            if not active_probing or not connected_network or not steady_phase:
                self._last_observed_score = -1
                self._reset_locked(stop_active=not self._is_test)
                return False
            if score is None or score < 0:
                return self._alert_active
            self._last_observed_score = score
            if not is_score_at_or_below_threshold(score, self._settings["threshold"]):
                self._outage_start = 0.0
                self._last_low_score = -1
                self._suppressed = False
                if self._alert_active and not self._is_test:
                    self._stop_output_locked()
                return False
            now = time.monotonic()
            self._last_low_score = score
            if self._outage_start == 0.0:
                self._outage_start = now
            return self._maybe_fire_locked(now)

    def tick(self, active_probing: bool = True, connected_network: bool = True, steady_phase: bool = True) -> bool:
        with self._lock:
            if not self._settings["enabled"]:
                self._reset_locked(stop_active=True)
                return False
            if not active_probing or not connected_network or not steady_phase:
                self._last_observed_score = -1
                self._reset_locked(stop_active=not self._is_test)
                return False
            if self._outage_start > 0.0:
                return self._maybe_fire_locked(time.monotonic())
            return False

    def stop_by_user(self):
        with self._lock:
            was_test = self._is_test
            self._stop_output_locked()
            if not was_test and self._outage_start > 0.0:
                self._suppressed = True

    def trigger_test(self, auto_stop_sec: float = 6.0):
        with self._lock:
            self._stop_output_locked()
            self._is_test = True
            self._alert_active = True
            self._start_output_locked(test_mode=True, score=max(0, self._last_low_score))
            t = threading.Timer(auto_stop_sec, self._auto_stop_test)
            t.daemon = True
            self._test_timer = t
            t.start()

    def _auto_stop_test(self):
        with self._lock:
            if self._is_test:
                self._stop_output_locked()

    def reset(self):
        with self._lock:
            self._last_observed_score = -1
            th = self._reset_locked(stop_active=True)
        if th is not None and th is not threading.current_thread():
            th.join(timeout=2.5)

    def _reset_locked(self, stop_active: bool):
        self._outage_start = 0.0
        self._last_low_score = -1
        self._suppressed = False
        if stop_active and self._alert_active:
            return self._stop_output_locked()
        return None

    def _maybe_fire_locked(self, now: float) -> bool:
        if self._alert_active or self._suppressed or self._outage_start <= 0.0:
            return False
        if (now - self._outage_start) >= float(max(0, self._settings["duration_sec"])):
            self._is_test = False
            self._alert_active = True
            self._start_output_locked(test_mode=False, score=max(0, self._last_low_score))
            return True
        return False

    def _start_output_locked(self, test_mode: bool, score: int):
        rule = format_outage_rule(self._settings["threshold"], self._settings["duration_sec"])
        tag = "Outage Alert (Test)" if test_mode else f"Outage Alert — {score}% Link Health ({rule})"
        print(f"\n[OUTAGE ALERT] {tag} — universal in-app error sound", flush=True)
        if not self._play_audio:
            return
        try:
            fd, path = tempfile.mkstemp(prefix="netpulse_outage_", suffix=".wav")
            with os.fdopen(fd, "wb") as f:
                f.write(build_outage_wav_bytes())
        except Exception:
            return
        cmd = _find_wav_player_cmd(path)
        if not cmd:
            try:
                os.remove(path)
            except Exception:
                pass
            return
        self._wav_path = path
        evt = threading.Event()
        self._stop_evt = evt

        def _reap(proc):
            if proc.poll() is None:
                try:
                    proc.terminate()
                except Exception:
                    pass
                try:
                    proc.wait(timeout=1.5)
                except Exception:
                    try:
                        proc.kill()
                        proc.wait(timeout=1.0)
                    except Exception:
                        pass

        def _loop(local_path=path, local_cmd=cmd, local_evt=evt):
            try:
                while not local_evt.is_set():
                    try:
                        proc = subprocess.Popen(local_cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                    except Exception:
                        break
                    with self._lock:
                        if self._stop_evt is not local_evt or local_evt.is_set():
                            stop_now = True
                        else:
                            stop_now = False
                            self._audio_proc = proc
                    if stop_now:
                        _reap(proc)
                        break
                    while not local_evt.is_set() and proc.poll() is None:
                        local_evt.wait(0.15)
                    _reap(proc)
                    with self._lock:
                        if self._audio_proc is proc:
                            self._audio_proc = None
            finally:
                with self._lock:
                    if self._wav_path == local_path:
                        self._wav_path = None
                try:
                    os.remove(local_path)
                except Exception:
                    pass

        th = threading.Thread(target=_loop, daemon=True)
        self._audio_thread = th
        th.start()

    def _stop_output_locked(self):
        self._alert_active = False
        self._is_test = False
        if self._test_timer is not None:
            try:
                self._test_timer.cancel()
            except Exception:
                pass
            self._test_timer = None
        if self._stop_evt is not None:
            self._stop_evt.set()
            self._stop_evt = None
        if self._audio_proc is not None:
            try:
                self._audio_proc.terminate()
            except Exception:
                pass
            self._audio_proc = None
        th = self._audio_thread
        self._audio_thread = None
        return th


def is_iran_poisoned_ip(ip: str, is_ip_literal: bool = False) -> bool:
    if is_ip_literal or not ip:
        return False
    return ip.startswith("10.10.34.") or ip in ("0.0.0.0", "127.0.0.1", "::1")


def redact_ip(ip: str) -> str:
    if not ip:
        return ""
    parts = ip.split(".")
    if len(parts) == 4 and ip not in ("127.0.0.1", "0.0.0.0") and not ip.startswith("10.10.34."):
        return f"{parts[0]}.{parts[1]}.x.x"
    return ip


def redact_text_ips(text: str) -> str:
    if not text:
        return ""
    def _sub(m):
        full = m.group(0)
        if full in ("127.0.0.1", "0.0.0.0") or full.startswith("10.10.34."):
            return full
        return f"{m.group(1)}.x.x"
    return IPV4_RE.sub(_sub, text)


def parse_target(raw: str):
    s = (raw or "cp.cloudflare.com:443").strip()
    use_tls = True
    if s.startswith("http://"):
        use_tls = False
        s = s[7:]
    elif s.startswith("https://"):
        use_tls = True
        s = s[8:]
    path = "/"
    if "/" in s:
        s, rest = s.split("/", 1)
        path = "/" + rest
    port = 443 if use_tls else 80
    if ":" in s:
        host, p = s.rsplit(":", 1)
        try:
            port = int(p)
        except ValueError:
            pass
    else:
        host = s
    is_ip = bool(re.fullmatch(r"\d{1,3}(\.\d{1,3}){3}", host))
    return host, port, path, use_tls, is_ip


def single_socket_probe(target: str = "cp.cloudflare.com:443", timeout: float = 3.5):
    host, port, path, use_tls, is_ip = parse_target(target)
    t_dns0 = time.perf_counter()
    try:
        ip = host if is_ip else socket.gethostbyname(host)
        dns_ms = max(1, int((time.perf_counter() - t_dns0) * 1000))
    except Exception as e:
        return {"ok": False, "target": target, "error": f"DNS: {e}", "tcp_ms": -1, "real_ms": -1, "dns_poisoned": False, "score": 0, "status": "OFFLINE"}

    if is_iran_poisoned_ip(ip, is_ip):
        return {"ok": False, "target": target, "ip": ip, "error": f"DNS poisoned ({ip})", "tcp_ms": -1, "real_ms": -1, "dns_poisoned": True, "score": 1, "status": "DNS POISONED"}

    raw = None
    sock = None
    tcp_ms = -1
    real_ms = -1
    http_status = 0
    try:
        t0 = time.perf_counter()
        raw = socket.create_connection((ip, port), timeout=timeout)
        tcp_ms = max(1, int((time.perf_counter() - t0) * 1000))
        sock = raw
        if use_tls:
            ctx = ssl.create_default_context()
            sock = ctx.wrap_socket(raw, server_hostname=None if is_ip else host)
            sock.settimeout(timeout)
        req = f"HEAD {path} HTTP/1.1\r\nHost: {host}\r\nUser-Agent: {USER_AGENT}\r\nConnection: close\r\n\r\n"
        sock.sendall(req.encode("ascii"))
        first = sock.recv(64).decode("ascii", errors="ignore").splitlines()
        real_ms = max(1, int((time.perf_counter() - t0) * 1000))
        if first and first[0].startswith("HTTP/"):
            parts = first[0].split()
            http_status = int(parts[1]) if len(parts) >= 2 and parts[1].isdigit() else 200
            score = compute_health_score(real_ms)
            return {
                "ok": True, "target": target, "ip": ip, "dns_ms": dns_ms,
                "tcp_ms": tcp_ms, "real_ms": real_ms, "http_status": http_status,
                "dns_poisoned": False, "score": score, "status": "REAL INTERNET", "error": ""
            }
        return {"ok": False, "target": target, "ip": ip, "tcp_ms": tcp_ms, "real_ms": -1, "dns_poisoned": False, "score": 5, "status": "INTRANET / DPI", "error": "Empty HTTP (possible DPI reset)"}
    except Exception as e:
        st = "INTRANET / DPI" if tcp_ms > 0 else "OFFLINE"
        return {"ok": False, "target": target, "ip": ip, "tcp_ms": tcp_ms, "real_ms": -1, "dns_poisoned": False, "score": 5 if tcp_ms > 0 else 0, "status": st, "error": str(e)[:60]}
    finally:
        for s in (sock, raw):
            if s:
                try:
                    s.close()
                except Exception:
                    pass


def compute_health_score(real_ms: int) -> int:
    if real_ms <= 0:
        return 0
    # Log-logistic smooth curve matching NetPulse philosophy (1..99)
    val = 100.0 / (1.0 + math.pow(max(1.0, real_ms) / 550.0, 1.85))
    return max(1, min(99, int(round(val))))


def find_default_gateway():
    try:
        out = subprocess.check_output(["ip", "route", "show", "default"], text=True, timeout=2)
        m = re.search(r"default\s+via\s+(\d+\.\d+\.\d+\.\d+)", out)
        if m:
            return m.group(1)
    except Exception:
        pass
    return None


def quick_tcp_ms(host: str, port: int, timeout: float = 2.0) -> int:
    try:
        t0 = time.perf_counter()
        with socket.create_connection((host, port), timeout=timeout):
            return max(1, int((time.perf_counter() - t0) * 1000))
    except Exception:
        return -1


def quick_tls_head_ms(host: str, port: int = 443, timeout: float = 3.2) -> int:
    r = single_socket_probe(f"{host}:{port}", timeout=timeout)
    return r["real_ms"] if r["ok"] else -1


def quick_tls_handshake_ms(ip: str, port: int, sni: str, timeout: float = 2.5) -> int:
    try:
        t0 = time.perf_counter()
        ctx = ssl.create_default_context()
        with socket.create_connection((ip, port), timeout=timeout) as raw:
            with ctx.wrap_socket(raw, server_hostname=sni):
                return max(1, int((time.perf_counter() - t0) * 1000))
    except Exception:
        return -1


def probe_doh_rfc8484(url: str, timeout: float = 3.5) -> int:
    wire = bytes([
        0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        7, *b"example", 3, *b"com", 0, 0x00, 0x01, 0x00, 0x01
    ])
    req = urllib.request.Request(
        url, data=wire, method="POST",
        headers={"Content-Type": "application/dns-message", "Accept": "application/dns-message", "User-Agent": USER_AGENT}
    )
    try:
        t0 = time.perf_counter()
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            if resp.status == 200 and len(resp.read(4096)) >= 12:
                return max(1, int((time.perf_counter() - t0) * 1000))
    except Exception:
        pass
    return -1


def probe_quic_initial(ip: str, port: int, timeout: float = 2.2) -> int:
    pkt = bytearray(1200)
    pkt[0] = 0xC3
    pkt[1:5] = b"\x0a\x0a\x0a\x0a"
    pkt[5] = 8
    pkt[6:14] = secrets.token_bytes(8)
    pkt[14] = 8
    pkt[15:23] = secrets.token_bytes(8)
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.settimeout(timeout)
    try:
        t0 = time.perf_counter()
        s.sendto(pkt, (ip, port))
        data, _ = s.recvfrom(1500)
        if len(data) >= 7 and (data[0] & 0x80) != 0:
            return max(1, int((time.perf_counter() - t0) * 1000))
    except Exception:
        pass
    finally:
        s.close()
    return -1


def check_exit_ip() -> str:
    try:
        req = urllib.request.Request("https://am.i.mullvad.net/json", headers={"User-Agent": USER_AGENT})
        with urllib.request.urlopen(req, timeout=4.5) as resp:
            d = json.loads(resp.read(32768).decode("utf-8", errors="ignore"))
            ip = d.get("ip", "?")
            loc = ", ".join(x for x in (d.get("country", ""), d.get("city", "")) if x)
            org = d.get("organization", "")
            mv = "YES (Protected)" if d.get("mullvad_exit_ip") else "No"
            lines = [f"IP: {ip}" + (f" ({loc})" if loc else "")]
            if org:
                lines.append(f"ISP/Org: {org}")
            lines.append(f"Mullvad Exit: {mv}")
            return "\n".join(lines)
    except Exception:
        pass
    try:
        req = urllib.request.Request("https://1.1.1.1/cdn-cgi/trace", headers={"User-Agent": USER_AGENT})
        with urllib.request.urlopen(req, timeout=4.5) as resp:
            body = resp.read(16384).decode("utf-8", errors="ignore")
            kv = dict(line.split("=", 1) for line in body.splitlines() if "=" in line)
            return f"IP: {kv.get('ip', '?')} ({kv.get('loc', '?')})\nCloudflare Edge: {kv.get('colo', '?')}"
    except Exception as e:
        return f"IP Check Failed: {e}"


# -----------------------------------------------------------------------------
# 5 DIAGNOSTIC MODULES (Exact Parity with Android & Windows)
# -----------------------------------------------------------------------------

def run_fault_attribution(redact: bool = True) -> dict:
    t0 = time.perf_counter()
    lines = []
    gw = find_default_gateway()
    gw_ok = False
    gw_ms = -1
    if gw:
        gw_ms = quick_tcp_ms(gw, 53, 0.8)
        if gw_ms < 0:
            gw_ms = quick_tcp_ms(gw, 80, 0.8)
        if gw_ms > 0:
            gw_ok = True
        else:
            try:
                p = subprocess.run(["ping", "-c", "1", "-W", "1", gw], capture_output=True, text=True, timeout=2)
                if p.returncode == 0:
                    gw_ok = True
                    m = re.search(r"time=([\d.]+)", p.stdout)
                    gw_ms = max(1, int(float(m.group(1)))) if m else 1
            except Exception:
                pass
    shown_gw = "N/A" if not gw else (redact_ip(gw) if redact else gw)
    if not gw:
        lines.append("Tier 1 Local Gateway : Not exposed")
    elif gw_ok:
        lines.append(f"Tier 1 Local Gateway : OK ({shown_gw}, {gw_ms} ms)")
    else:
        lines.append(f"Tier 1 Local Gateway : No reply ({shown_gw})")

    dom_ok, dom_best = 0, 999999
    for label, host in [("Aparat", "www.aparat.com"), ("Digikala", "www.digikala.com"), ("Shaparak", "shaparak.ir")]:
        ms = quick_tls_head_ms(host, 443, 3.0)
        if ms > 0:
            dom_ok += 1
            dom_best = min(dom_best, ms)
        lines.append(f"Tier 2 IR {label:<10} : {'OK (' + str(ms) + ' ms)' if ms > 0 else 'FAIL'}")

    intl_ok, intl_best = 0, 999999
    for label, host in [("Cloudflare", "cp.cloudflare.com"), ("Google", "www.gstatic.com"), ("GitHub", "github.com")]:
        ms = quick_tls_head_ms(host, 443, 3.5)
        if ms > 0:
            intl_ok += 1
            intl_best = min(intl_best, ms)
        lines.append(f"Tier 3 Intl {label:<8} : {'OK (' + str(ms) + ' ms)' if ms > 0 else 'FAIL'}")

    if intl_ok >= 2 and dom_ok >= 1:
        status, hl = "OK", f"Healthy path (IR {dom_best}ms • Intl {intl_best}ms)"
    elif dom_ok >= 1 and intl_ok == 0:
        status, hl = "FAIL", "ISP / International Filtering (IR OK, Intl blocked)"
    elif dom_ok >= 1 and intl_ok == 1:
        status, hl = "WARN", "Partial International Disruption (IR OK, Intl degraded)"
    elif gw and not gw_ok and dom_ok == 0 and intl_ok == 0:
        status, hl = "FAIL", "Local Wi-Fi / Router Issue (Gateway unreachable)"
    elif dom_ok == 0 and intl_ok >= 1:
        status, hl = "INFO", "VPN / Foreign Route Active (Intl OK, IR unreachable)"
    else:
        status, hl = "FAIL", "No Internet Access (Both IR and Intl failed)"

    return {"key": "attribution", "title": "3-Way Fault Attribution", "status": status, "headline": hl, "details": "\n".join(lines), "elapsed_ms": max(1, int((time.perf_counter() - t0) * 1000))}


def run_dns_lab(redact: bool = True) -> dict:
    t0 = time.perf_counter()
    lines = ["[System DNS]"]
    poisoned = 0
    safe_search = False
    for d in ["youtube.com", "telegram.org", "x.com", "github.com", "google.com"]:
        dt0 = time.perf_counter()
        try:
            ip = socket.gethostbyname(d)
            ms = max(1, int((time.perf_counter() - dt0) * 1000))
            sink = is_iran_poisoned_ip(ip)
            forced = (d == "google.com" and ip == "216.239.38.120")
            if sink:
                poisoned += 1
            if forced:
                safe_search = True
            tag = "POISONED" if sink else ("SAFE-SEARCH HIJACK" if forced else "CLEAN")
            shown = redact_ip(ip) if (redact and not sink and not forced) else ip
            lines.append(f"  {d:<13} -> {shown:<15} [{tag}, {ms}ms]")
        except Exception as e:
            lines.append(f"  {d:<13} -> FAIL ({str(e)[:35]})")

    lines.append("\n[Encrypted DoH (Bare-IP)]")
    working_doh = []
    for label, url in [
        ("Quad9", "https://9.9.9.9/dns-query"),
        ("Google", "https://8.8.8.8/dns-query"),
        ("AdGuard", "https://94.140.14.14/dns-query"),
        ("Cloudflare", "https://1.1.1.1/dns-query"),
    ]:
        ms = probe_doh_rfc8484(url)
        if ms > 0:
            working_doh.append(f"{label} ({ms}ms)")
            lines.append(f"  {label:<11} : OK ({ms} ms)")
        else:
            lines.append(f"  {label:<11} : BLOCKED / TIMEOUT")

    lines.append("\n[DNS-over-TLS (Port 853)]")
    dot_ok = 0
    for label, ip, sni in [("Cloudflare", "1.1.1.1", "cloudflare-dns.com"), ("Google", "8.8.8.8", "dns.google"), ("Quad9", "9.9.9.9", "dns.quad9.net")]:
        ms = quick_tls_handshake_ms(ip, 853, sni)
        if ms > 0:
            dot_ok += 1
            lines.append(f"  {label:<11} : OK ({ms} ms)")
        else:
            lines.append(f"  {label:<11} : BLOCKED")

    lines.append("\n[Recommendation]")
    if working_doh:
        rec = f"  Best working DoH: {working_doh[0]}"
        if dot_ok == 0:
            rec += " (DoT 853 blocked; use bare-IP DoH)"
        lines.append(rec)
    elif dot_ok > 0:
        lines.append("  DoT 853 works; bare-IP DoH is blocked.")
    else:
        lines.append("  All tested encrypted DNS blocked — VPN tunnel required.")

    if poisoned == 0 and not safe_search and working_doh:
        status, hl = "OK", f"Clean DNS • {len(working_doh)}/4 DoH & {dot_ok}/3 DoT open"
    elif working_doh:
        status, hl = "WARN", f"{poisoned} poisoned{' + SafeSearch' if safe_search else ''} • Use {working_doh[0]}"
    else:
        status, hl = "FAIL", f"DNS hijacked & encrypted DNS blocked ({poisoned} poisoned)"

    return {"key": "dns", "title": "DNS & Encrypted DNS Lab", "status": status, "headline": hl, "details": "\n".join(lines), "elapsed_ms": max(1, int((time.perf_counter() - t0) * 1000))}


def run_dpi_and_stall() -> dict:
    t0 = time.perf_counter()
    lines = ["[TLS / SNI Stage Check]"]
    ok_cnt, dpi_resets = 0, 0
    for label, host in [
        ("Cloudflare", "cp.cloudflare.com:443/generate_204"),
        ("Google", "www.gstatic.com:443/generate_204"),
        ("GitHub", "github.com:443/"),
        ("Fastly/Debian", "deb.debian.org:443/debian/README"),
        ("Telegram API", "api.telegram.org:443/"),
    ]:
        r = single_socket_probe(host, timeout=3.5)
        if r["ok"]:
            ok_cnt += 1
            stage = f"OK ({r['real_ms']} ms)"
        elif r["dns_poisoned"]:
            stage = f"DNS_POISONED ({r.get('ip', '')})"
        elif r["tcp_ms"] > 0:
            dpi_resets += 1
            stage = f"TLS/HTTP_DPI_RESET ({r['error']})"
        else:
            stage = f"TCP_BLOCKED ({r['error']})"
        lines.append(f"  {label:<14} : {stage}")

    lines.append("\n[Mid-Stream Download Stall (512 KB)]")
    stalls, completed = 0, 0
    target_bytes = 524288
    for label, url in [
        ("Fastly/GitHub", "https://raw.githubusercontent.com/v7lthronyx1/filternet/main/README.md"),
        ("Fastly/Debian", "https://deb.debian.org/debian/ls-lR.gz"),
        ("Cloudflare", "https://speed.cloudflare.com/__down?bytes=524288"),
    ]:
        got = 0
        st0 = time.perf_counter()
        try:
            req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Range": f"bytes=0-{target_bytes-1}"})
            with urllib.request.urlopen(req, timeout=4.0) as resp:
                cl = resp.headers.get("Content-Length")
                expected = int(cl) if (cl and cl.isdigit() and 0 < int(cl) <= target_bytes) else target_bytes
                while got < target_bytes:
                    chunk = resp.read(16384)
                    if not chunk:
                        break
                    got += len(chunk)
                    if time.perf_counter() - st0 > 8.0:
                        break
            ms = max(1, int((time.perf_counter() - st0) * 1000))
            if got >= expected or got >= target_bytes:
                completed += 1
                lines.append(f"  {label:<14} : OK ({got // 1024} KB in {ms} ms)")
            elif got > 0:
                stalls += 1
                stage = "early_5kb" if got < 10240 else ("mid_41kb" if got < 65536 else "mid_256kb")
                lines.append(f"  {label:<14} : STALLED at {got // 1024} KB ({stage})")
            else:
                lines.append(f"  {label:<14} : EMPTY (0 bytes)")
        except Exception as e:
            if got > 0:
                stalls += 1
                stage = "early_5kb" if got < 10240 else ("mid_41kb" if got < 65536 else "mid_256kb")
                lines.append(f"  {label:<14} : STALLED at {got // 1024} KB ({stage}: {str(e)[:30]})")
            else:
                lines.append(f"  {label:<14} : FAIL ({str(e)[:35]})")

    if dpi_resets == 0 and stalls == 0 and ok_cnt >= 4:
        status, hl = "OK", f"No DPI resets or mid-stream stalls ({ok_cnt}/5 TLS OK)"
    elif stalls > 0:
        status, hl = "FAIL", f"Mid-stream download stall detected ({stalls} stalled, {dpi_resets} DPI resets)"
    elif dpi_resets > 0 or ok_cnt <= 2:
        status, hl = "WARN", f"SNI/TLS filtering detected ({ok_cnt}/5 OK, {dpi_resets} resets)"
    else:
        status, hl = "WARN", f"Partial filtering ({ok_cnt}/5 TLS OK, {completed}/3 downloads OK)"

    return {"key": "dpi", "title": "DPI & Mid-Stream Stall", "status": status, "headline": hl, "details": "\n".join(lines), "elapsed_ms": max(1, int((time.perf_counter() - t0) * 1000))}


def run_vpn_readiness(redact: bool = True) -> dict:
    t0 = time.perf_counter()
    lines = ["[UDP / QUIC & DoQ]"]
    q_cf = probe_quic_initial("1.1.1.1", 443)
    lines.append(f"  QUIC 1.1.1.1:443 : {'OPEN (' + str(q_cf) + ' ms)' if q_cf > 0 else 'BLOCKED / DROPPED'}")
    q_gg = probe_quic_initial("8.8.8.8", 443)
    lines.append(f"  QUIC 8.8.8.8:443 : {'OPEN (' + str(q_gg) + ' ms)' if q_gg > 0 else 'BLOCKED / DROPPED'}")
    doq = probe_quic_initial("94.140.14.14", 853)
    lines.append(f"  DoQ  AdGuard:853 : {'OPEN (' + str(doq) + ' ms)' if doq > 0 else 'BLOCKED / DROPPED'}")
    quic_open = q_cf > 0 or q_gg > 0

    lines.append("\n[Common VPN Ports (Sequential)]")
    open_ports = 0
    for p in (443, 8443, 2053, 80):
        ms = quick_tcp_ms("1.1.1.1", p, 2.0)
        if ms > 0:
            open_ports += 1
        lines.append(f"  TCP/{p:<4}         : {'OPEN (' + str(ms) + ' ms)' if ms > 0 else 'CLOSED / FILTERED'}")

    lines.append("\n[Exit IP & Tunnel]")
    ip_info = check_exit_ip()
    if redact:
        ip_info = redact_text_ips(ip_info)
    for l in ip_info.splitlines():
        lines.append("  " + l)

    lines.append("\n[Protocol Advice]")
    if quic_open:
        lines.append("  UDP/QUIC is open — WireGuard, Hysteria2, TUIC & VLESS Reality all viable.")
    elif open_ports >= 2:
        lines.append("  UDP/443 (QUIC) is blocked — Hysteria2/TUIC on 443 may fail; try WireGuard LWO / UDP-over-TCP (e.g. Mullvad) or TCP VLESS Reality + Fragment.")
    else:
        lines.append("  Heavy port & UDP restriction — use CDN/WebSocket or TLS Fragment on TCP/443.")

    status = "OK" if quic_open else ("WARN" if open_ports >= 1 else "FAIL")
    hl = f"UDP/QUIC Open • {open_ports}/4 TCP ports open" if quic_open else f"UDP/QUIC Blocked • Use TCP VPN ({open_ports}/4 TCP ports open)"
    return {"key": "vpn", "title": "VPN & Protocol Readiness", "status": status, "headline": hl, "details": "\n".join(lines), "elapsed_ms": max(1, int((time.perf_counter() - t0) * 1000))}


def _dl_bytes(url: str, max_bytes: int, max_sec: float) -> int:
    try:
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        t0 = time.perf_counter()
        total = 0
        with urllib.request.urlopen(req, timeout=4.5) as resp:
            while total < max_bytes:
                chunk = resp.read(32768)
                if not chunk:
                    break
                total += len(chunk)
                if time.perf_counter() - t0 > max_sec:
                    break
        return total
    except Exception:
        return 0


def run_smart_speedtest() -> dict:
    t0 = time.perf_counter()
    st1 = time.perf_counter()
    b1 = _dl_bytes("https://speed.cloudflare.com/__down?bytes=3145728", 3 * 1024 * 1024, 8.0)
    s1 = max(0.05, time.perf_counter() - st1)
    single_mbps = (b1 * 8.0) / (s1 * 1_000_000.0) if b1 > 0 else -1.0

    st4 = time.perf_counter()
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as ex:
        futs = [ex.submit(_dl_bytes, "https://speed.cloudflare.com/__down?bytes=2097152", 2 * 1024 * 1024, 9.0) for _ in range(4)]
        b4 = sum(f.result() for f in futs)
    s4 = max(0.05, time.perf_counter() - st4)
    multi_mbps = (b4 * 8.0) / (s4 * 1_000_000.0) if b4 > 0 else -1.0

    ir_rtt = quick_tls_head_ms("www.aparat.com", 443, 3.0)
    intl_rtt = quick_tls_head_ms("cp.cloudflare.com", 443, 3.5)

    lines = [
        f"Intl 1-Stream DL : {single_mbps:.2f} Mbps ({single_mbps/8:.2f} MB/s)" if single_mbps > 0 else "Intl 1-Stream DL : FAIL",
        f"Intl 4-Stream DL : {multi_mbps:.2f} Mbps ({multi_mbps/8:.2f} MB/s)" if multi_mbps > 0 else "Intl 4-Stream DL : FAIL",
        f"Domestic IR RTT  : {ir_rtt} ms (aparat.com)" if ir_rtt > 0 else "Domestic IR RTT  : N/A",
        f"International RTT: {intl_rtt} ms (cloudflare)" if intl_rtt > 0 else "International RTT: FAIL",
    ]

    if single_mbps <= 0 and multi_mbps <= 0:
        status, hl = "FAIL", "International download failed (blocked or offline)"
    elif multi_mbps > 1.5 and single_mbps > 0:
        ratio = (single_mbps / multi_mbps) * 100.0
        lines.append(f"Single/Multi Ratio: {ratio:.0f}%")
        if ratio < 70.0:
            status, hl = "WARN", f"Single-stream throttling ({single_mbps:.1f} vs {multi_mbps:.1f} Mbps, {ratio:.0f}%)"
            lines.append("\nNote: Single connection is capped below 70% of multi-stream capacity.")
        else:
            status, hl = "OK", f"Clean throughput ({single_mbps:.1f} Mbps 1-stream • {multi_mbps:.1f} Mbps 4-stream)"
    else:
        status, hl = ("OK" if single_mbps >= 2.0 else "WARN"), f"Intl DL: {max(single_mbps, multi_mbps):.2f} Mbps"

    return {"key": "speed", "title": "Smart Speedtest (1 vs 4 Stream)", "status": status, "headline": hl, "details": "\n".join(lines), "elapsed_ms": max(1, int((time.perf_counter() - t0) * 1000))}


def run_module(key: str, redact: bool = True) -> dict:
    if key == "attribution":
        return run_fault_attribution(redact)
    if key == "dns":
        return run_dns_lab(redact)
    if key == "dpi":
        return run_dpi_and_stall()
    if key == "vpn":
        return run_vpn_readiness(redact)
    return run_smart_speedtest()


def build_offline_html(modules: list, redact: bool = True) -> str:
    when = datetime.datetime.now().astimezone().strftime("%Y-%m-%d %H:%M:%S %Z")
    ok = sum(1 for m in modules if m["status"] == "OK")
    warn = sum(1 for m in modules if m["status"] == "WARN")
    fail = sum(1 for m in modules if m["status"] == "FAIL")
    cards = []
    for m in modules:
        cls = {"OK": "p-ok", "WARN": "p-warn", "FAIL": "p-fail"}.get(m["status"], "p-info")
        cards.append(
            f'<div class="card"><div class="card-top"><div class="title">{html_lib.escape(m["title"])}</div>'
            f'<span class="pill {cls}">{html_lib.escape(m["status"])} ({m["elapsed_ms"]} ms)</span></div>'
            f'<div class="hl">{html_lib.escape(m["headline"])}</div>'
            f'<pre>{html_lib.escape(m["details"])}</pre></div>'
        )
    return f"""<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>NetPulse Diagnostic Report</title><style>
body{{margin:0;background:#0b0f17;color:#f8fafc;font-family:-apple-system,Segoe UI,Roboto,sans-serif;padding:20px;line-height:1.5}}
.wrap{{max-width:860px;margin:0 auto}}.hdr{{background:#131b2e;border:1px solid #243249;border-radius:14px;padding:18px 20px;margin-bottom:16px}}
h1{{margin:0 0 6px;font-size:22px;color:#38bdf8}}.meta{{color:#94a3b8;font-size:13px}}
.pills{{display:flex;gap:8px;margin-top:12px;flex-wrap:wrap}}.pill{{padding:4px 10px;border-radius:999px;font-size:12px;font-weight:700}}
.p-ok{{background:#14532d;color:#4ade80}}.p-warn{{background:#713f12;color:#facc15}}.p-fail{{background:#7f1d1d;color:#f87171}}.p-info{{background:#1e293b;color:#38bdf8}}
.card{{background:#131b2e;border:1px solid #243249;border-radius:12px;padding:16px 18px;margin-bottom:12px}}
.card-top{{display:flex;justify-content:space-between;align-items:center;gap:10px;margin-bottom:6px}}
.title{{font-weight:700;font-size:15px}}.hl{{color:#cbd5e1;font-size:13.5px;margin-bottom:10px}}
pre{{margin:0;background:#0f172a;border:1px solid #1e293b;border-radius:8px;padding:12px;overflow-x:auto;font-family:ui-monospace,Consolas,monospace;font-size:12px;color:#e2e8f0;white-space:pre-wrap}}
.foot{{text-align:center;color:#64748b;font-size:12px;margin-top:18px}}
</style></head><body><div class="wrap"><div class="hdr"><h1>NetPulse Linux Diagnostic Report</h1>
<div class="meta">Time: {html_lib.escape(when)} &bull; Privacy Redaction: {"ON" if redact else "OFF"}</div>
<div class="pills"><span class="pill p-ok">OK: {ok}</span><span class="pill p-warn">WARN: {warn}</span><span class="pill p-fail">FAIL: {fail}</span></div></div>
{"".join(cards)}<div class="foot">Generated offline by NetPulse v{VERSION} (Linux)</div></div></body></html>"""


# -----------------------------------------------------------------------------
# LOCAL WEB DASHBOARD (GUI Mode: --web)
# -----------------------------------------------------------------------------

WEB_DASHBOARD_HTML = r"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>NetPulse — Linux Dashboard</title>
<style>
:root{--bg:#0b0f17;--card:#131b2e;--tile:#0f172a;--btn:#1e293b;--act:#0284c7;--bd:#243249;--fg:#f8fafc;--sub:#94a3b8;--cyan:#38bdf8;--green:#4ade80;--amber:#facc15;--red:#f87171}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);font-family:-apple-system,Segoe UI,Roboto,sans-serif;padding:16px}
.wrap{max-width:760px;margin:0 auto}.row{display:flex;gap:8px;align-items:center;flex-wrap:wrap}.between{justify-content:space-between}
h1{margin:0;font-size:21px;color:var(--fg)}.sub{color:var(--sub);font-size:12.5px}
.tabs{display:grid;grid-template-columns:1fr 1fr;gap:6px;background:var(--card);border:1px solid var(--bd);border-radius:12px;padding:4px;margin:14px 0}
.tab{border:none;border-radius:9px;padding:9px;font-weight:700;cursor:pointer;background:transparent;color:var(--sub);font-size:13px}
.tab.active{background:var(--act);color:#fff}
.card{background:var(--card);border:1px solid var(--bd);border-radius:13px;padding:15px 16px;margin-bottom:12px}
.btn{border:1px solid var(--bd);border-radius:9px;padding:7px 12px;font-weight:700;cursor:pointer;background:var(--btn);color:var(--fg);font-size:12.5px}
.btn:hover{filter:brightness(1.12)}.btn-p{background:var(--act);border-color:var(--cyan);color:#fff}
.btn-q{color:var(--cyan);padding:5px 10px}.badge{padding:3px 9px;border-radius:999px;font-size:11px;font-weight:700;background:var(--btn);color:var(--sub)}
.b-OK{background:#14532d;color:var(--green)}.b-WARN{background:#713f12;color:var(--amber)}.b-FAIL{background:#7f1d1d;color:var(--red)}.b-RUNNING{background:#0c4a6e;color:var(--cyan)}
.score{font-size:44px;font-weight:800;color:var(--cyan);line-height:1}.grid4{display:grid;grid-template-columns:repeat(4,1fr);gap:8px;margin-top:12px}
.tile{background:var(--tile);border:1px solid var(--bd);border-radius:10px;padding:10px}.tile .k{font-size:11px;color:var(--sub)}.tile .v{font-size:16px;font-weight:700;margin-top:3px}
pre{margin:8px 0 0;background:var(--tile);border:1px solid #1e293b;border-radius:8px;padding:10px;font-family:ui-monospace,Consolas,monospace;font-size:12px;color:#e2e8f0;white-space:pre-wrap;display:none}
.modal-bg{position:fixed;inset:0;background:rgba(0,0,0,.7);display:none;align-items:center;justify-content:center;padding:16px;z-index:99}
.modal{background:#0f172a;border:1px solid var(--cyan);border-radius:16px;max-width:620px;width:100%;max-height:84vh;display:flex;flex-direction:column;padding:18px}
.modal-body{overflow-y:auto;margin:12px 0;padding-right:4px}.hsec{background:var(--card);border:1px solid var(--bd);border-radius:10px;padding:11px 13px;margin-bottom:8px}
.hsec.hi{background:#172554;border-color:var(--cyan)}.hsec h4{margin:0 0 5px;color:var(--cyan);font-size:13.5px}.hsec p{margin:0;color:#cbd5e1;font-size:12.5px;white-space:pre-line;line-height:1.6}
.rtl{direction:rtl;text-align:right}
</style>
</head>
<body>
<div class="wrap">
  <div class="row between">
    <div><h1>NetPulse <span style="font-size:12px;color:var(--cyan)">Linux v__VERSION__</span></h1><div class="sub">Zero-dependency live monitor &amp; Iran diagnostics suite</div></div>
    <button class="btn btn-q" onclick="openHelp(null)">? Guide (EN / فارسی)</button>
  </div>
  <div id="alertBanner" class="card" style="display:none;background:#450a0a;border-color:var(--red);margin-top:12px;margin-bottom:0">
    <div class="row between">
      <div>
        <div id="alertTitle" style="font-weight:800;font-size:13.5px;color:#fca5a5">⚠ Outage Alert Active</div>
        <div id="alertSub" style="font-size:11.5px;color:#fecaca">Playing universal in-app error sound</div>
      </div>
      <button class="btn" style="background:#dc2626;border-color:#f87171;color:#fff" onclick="stopOutageAlert()">Stop Alert</button>
    </div>
  </div>
  <div class="tabs">
    <button id="tMon" class="tab active" onclick="showTab('mon')">Monitor</button>
    <button id="tDiag" class="tab" onclick="showTab('diag')">Diagnostics</button>
  </div>

  <div id="viewMon">
    <div class="card">
      <div class="row between">
        <div class="row"><div id="mScore" class="score">--</div><div><div id="mStatus" style="font-weight:700;font-size:15px">Ready</div><div id="mErr" class="sub">Single-socket TCP + HTTPS Real Delay</div><div id="mQuic" class="row" style="display:none;margin-top:5px"><span id="mQuicTag" class="badge b-WARN" style="cursor:pointer" onclick="openHelp('quic')">QUIC blocked</span><button id="mQuicRef" class="btn btn-q" style="padding:2px 7px;font-size:11px" title="Re-check QUIC" onclick="refreshQuic()">↻</button><button class="btn btn-q" style="padding:2px 7px;font-size:11px" onclick="openHelp('quic')">?</button></div></div></div>
        <div class="row">
          <input id="mTarget" value="cp.cloudflare.com:443" style="background:var(--tile);color:var(--fg);border:1px solid var(--bd);border-radius:8px;padding:7px 9px;width:190px">
          <button id="mPauseBtn" class="btn" onclick="toggleAutoProbe()">⏸ Pause</button>
          <button class="btn btn-p" onclick="runMonitorProbe()">↻ Probe</button>
        </div>
      </div>
      <div class="grid4">
        <div class="tile"><div class="k">TCPing</div><div id="mTcp" class="v" style="color:var(--cyan)">--</div></div>
        <div class="tile"><div class="k">Real Delay</div><div id="mRd" class="v" style="color:var(--amber)">--</div></div>
        <div class="tile"><div class="k">DNS</div><div id="mDns" class="v">--</div></div>
        <div class="tile"><div class="k">Resolved IP</div><div id="mIp" class="v" style="font-size:13px">--</div></div>
      </div>
    </div>
    <div class="card">
      <div class="row between" style="margin-bottom:6px">
        <div id="oaTitle" style="font-weight:700;font-size:14px">Outage Alert (0% for 1m)</div>
        <button class="btn" style="color:var(--amber)" onclick="triggerTestAlert()">🔔 Test Alert</button>
      </div>
      <div class="sub" style="margin-bottom:10px">Plays universal in-app error sound (no buzz, no system sound). Skips paused &amp; No Network.</div>
      <div style="display:grid;grid-template-columns:1fr 1fr;gap:6px;margin-bottom:8px">
        <button id="oaOn" class="btn btn-p" onclick="setAlertEnabled(true)">On</button>
        <button id="oaOff" class="btn" onclick="setAlertEnabled(false)">Off</button>
      </div>
      <div class="sub" style="font-weight:700;margin-bottom:4px">Trigger Threshold</div>
      <div style="display:grid;grid-template-columns:repeat(5,1fr);gap:5px;margin-bottom:8px">
        <button class="btn oa-th" data-th="5" onclick="setAlertThreshold(5)">&lt;5%</button>
        <button class="btn oa-th" data-th="4" onclick="setAlertThreshold(4)">&lt;4%</button>
        <button class="btn oa-th" data-th="3" onclick="setAlertThreshold(3)">&lt;3%</button>
        <button class="btn oa-th" data-th="2" onclick="setAlertThreshold(2)">&lt;2%</button>
        <button class="btn oa-th btn-p" data-th="0" onclick="setAlertThreshold(0)">0%</button>
      </div>
      <div class="sub" style="font-weight:700;margin-bottom:4px">Hold Duration</div>
      <div style="display:grid;grid-template-columns:repeat(4,1fr);gap:5px">
        <button class="btn oa-dur" data-dur="0" onclick="setAlertDuration(0)">Instant</button>
        <button class="btn oa-dur" data-dur="30" onclick="setAlertDuration(30)">30s</button>
        <button class="btn oa-dur btn-p" data-dur="60" onclick="setAlertDuration(60)">1m</button>
        <button class="btn oa-dur" data-dur="120" onclick="setAlertDuration(120)">2m</button>
      </div>
    </div>
  </div>

  <div id="viewDiag" style="display:none">
    <div class="card">
      <div class="row between" style="margin-bottom:8px">
        <div style="font-weight:700;font-size:15px">Network Diagnostics Suite</div>
        <div class="row">
          <button class="btn btn-p" id="btnAll" onclick="runAll()">▶ Run Full Checkup</button>
          <button class="btn" id="btnRed" onclick="toggleRedact()" style="color:var(--green)">Redact IP: ON</button>
          <button class="btn" onclick="exportHtml()" style="color:var(--cyan)">Export HTML</button>
        </div>
      </div>
      <div id="dStat" class="sub">Ready — tap Run Full Checkup or any individual module. Tap ? for EN / فارسی explanations.</div>
    </div>
    <div id="cards"></div>
  </div>
</div>

<div id="helpModal" class="modal-bg" onclick="if(event.target===this)closeHelp()">
  <div class="modal">
    <div class="row between">
      <div id="helpTitle" style="font-weight:700;font-size:16px">Diagnostics Guide</div>
      <div class="row">
        <button id="bEn" class="btn btn-p" onclick="setLang('en')">EN</button>
        <button id="bFa" class="btn" onclick="setLang('fa')">فارسی</button>
        <button class="btn" onclick="closeHelp()">✕</button>
      </div>
    </div>
    <div id="helpBody" class="modal-body"></div>
  </div>
</div>

<script>
let redact = true, lang = 'en', focusKey = null, lastMods = {};
let autoPaused = false, oaCfg = {enabled:true, threshold:0, duration_sec:60}, oaSaveSeq = 0, probeInFlight = false;
let oaStartMs = 0, oaLastLow = -1, oaLastObs = -1, oaActive = false, oaIsTest = false, oaSuppressed = false, oaTestTimer = null;
let audioCtx = null, audioBuf = null, audioBufPromise = null, audioSrc = null, fallbackAudio = null;
const MODS = [
  ['attribution','1. 3-Way Fault Attribution','Separates Wi-Fi/Router vs Domestic IR vs International issues.'],
  ['dns','2. DNS & Encrypted DNS Lab','Checks DNS poisoning, SafeSearch hijack & open DoH / DoT servers.'],
  ['dpi','3. DPI & Mid-Stream Stall (512 KB)','Detects TLS/SNI resets and downloads freezing mid-way (GitHub/Fastly).'],
  ['vpn','4. VPN & UDP/QUIC Readiness','Checks UDP/QUIC 443, DoQ 853, sequential TCP ports & Exit IP.'],
  ['speed','5. Smart Speedtest (1 vs 4 Stream)','Compares 1-stream vs 4-stream download to detect per-connection throttling.']
];
const HELP = {
  en:[
    ['quic',"What is 'QUIC blocked' (HTTP/3)?","QUIC (HTTP/3) is a UDP transport for faster page loads, no head-of-line blocking on packet loss, and smooth Wi-Fi ↔ 4G switching. Iranian ISPs often block UDP/443 to force browsers back to inspectable TCP and block QUIC VPNs. Real impact: ~5–10% on clean Wi-Fi, ~15–30% on lossy mobile links, and ~0% on pure-TCP tools (SSH, Codex CLI, agy)."],
    ['attribution','1. 3-Way Fault Attribution','Tests 3 layers at once: Local Router, Domestic IR sites (Aparat/Digikala/Shaparak), and International (Cloudflare/Google/GitHub). If Tier 1 & 2 pass while Tier 3 fails, your modem is fine and the issue is international filtering.'],
    ['dns','2. DNS & Encrypted DNS Lab','DNS is the internet phonebook. Checks if your ISP returns fake dead-end IPs (10.10.34.x) or forces Google SafeSearch (216.239.38.120), and tests which encrypted DoH/DoT resolvers (Quad9, Google, AdGuard, Cloudflare) are open right now.'],
    ['dpi','3. DPI & Mid-Stream Download Stall','Detects when DPI cuts a connection during TLS/SNI handshake or freezes downloads mid-way around 5 KB, 41 KB, or 256 KB (common with GitHub & Fastly).'],
    ['vpn','4. VPN & UDP/QUIC Readiness','Tests if UDP/QUIC (port 443/853) is open. If OPEN: WireGuard, Hysteria2, and TUIC can work. If BLOCKED: switch to TCP-based VPNs (VLESS Reality / XHTTP + Fragment).'],
    ['speed','5. Smart Speedtest (1 vs 4 Stream)','Compares 1 connection vs 4 parallel connections. If 1-stream speed is under 70% of 4-stream, your ISP is throttling single connections.']
  ],
  fa:[
    ['quic','برچسب «QUIC blocked» (HTTP/3) یعنی چه؟','پروتکل QUIC (پایه HTTP/3) روی UDP باعث باز شدن سریع‌تر سایت‌ها، قفل نشدن صفحه هنگام پکت‌لاس و جابه‌جایی بی‌وقفه بین Wi-Fi و 4G می‌شود. در ایران UDP/443 اغلب بسته است تا مرورگر به TCP قابل فیلتر برگردد. اثر واقعی: حدود ۵–۱۰٪ روی Wi-Fi سالم، ۱۵–۳۰٪ روی موبایل پرنوسان، و تقریباً ۰٪ روی ابزارهای TCP مثل SSH، Codex CLI و agy.'],
    ['attribution','۱. تفکیک سه‌لایه خطا (مشکل از مودم است یا اینترنت بین‌الملل؟)','همزمان ۳ لایه را چک می‌کند: مودم شما، سایت‌های داخلی ایران (آپارات، دیجی‌کالا، شاپرک) و خارج از کشور. اگر داخل سالم ولی خارج قطع باشد، مودم سالم است و اختلال روی مسیر بین‌الملل است.'],
    ['dns','۲. آزمایشگاه DNS و DNS رمزنگاری‌شده','DNS مثل دفترچه تلفن اینترنت است. چک می‌کند آیا اپراتور آدرس جعلی (10.10.34.x) یا SafeSearch اجباری گوگل (216.239.38.120) می‌دهد و کدام DNS امن (Quad9، گوگل، ادگارد، کلادفلر) روی خط فعلی شما باز است.'],
    ['dpi','۳. تست DPI و قفل شدن دانلود وسط راه','تشخیص می‌دهد آیا فیلترینگ اتصال را در مرحله نام سایت (SNI) قطع می‌کند یا دانلودها را وسط راه سر ۵، ۴۱ یا ۲۵۶ کیلوبایت منجمد می‌کند (مشکل معروف گیت‌هاب و Fastly).'],
    ['vpn','۴. آمادگی VPN و تست UDP/QUIC','تست می‌کند آیا مسیر سریع UDP/QUIC (پورت 443 و 853) باز است یا نه. اگر باز باشد WireGuard و Hysteria2 کار می‌کنند؛ اگر بسته باشد باید سراغ VPNهای TCP مثل VLESS Reality + Fragment بروید.'],
    ['speed','۵. تست سرعت هوشمند (۱ اتصال در برابر ۴ اتصال)','سرعت یک اتصال تکی را با ۴ اتصال همزمان مقایسه می‌کند. اگر سرعت ۱ اتصال کمتر از ۷۰٪ سرعت ۴ اتصال باشد، یعنی روی خط شما محدودیت سرعت تک‌جریانه فعال است.']
  ]
};
document.getElementById('cards').innerHTML = MODS.map(([k,t,s])=>`
  <div class="card">
    <div class="row between">
      <div style="font-weight:700;font-size:14px">${t}</div>
      <div class="row">
        <span id="bg-${k}" class="badge">IDLE</span>
        <button class="btn btn-q" onclick="openHelp('${k}')">?</button>
        <button class="btn" onclick="runOne('${k}')">Run</button>
      </div>
    </div>
    <div class="sub" style="margin:4px 0 6px">${s}</div>
    <div id="hl-${k}" style="font-weight:700;font-size:13px;color:var(--sub)">Not run yet.</div>
    <pre id="dt-${k}"></pre>
  </div>`).join('');

function showTab(t){
  document.getElementById('viewMon').style.display = t==='mon'?'block':'none';
  document.getElementById('viewDiag').style.display = t==='diag'?'block':'none';
  document.getElementById('tMon').classList.toggle('active', t==='mon');
  document.getElementById('tDiag').classList.toggle('active', t==='diag');
}
function toggleRedact(){
  redact = !redact;
  const b = document.getElementById('btnRed');
  b.textContent = redact ? 'Redact IP: ON' : 'Redact IP: OFF';
  b.style.color = redact ? 'var(--green)' : 'var(--amber)';
}
function fmtTh(th){ return th<=0 ? '0%' : '<'+th+'%'; }
function fmtDur(d){ return d<=0 ? 'Instant' : (d===30 ? '30s' : (d===60 ? '1m' : (d===120 ? '2m' : d+'s'))); }
function fmtRule(){ return oaCfg.duration_sec<=0 ? (fmtTh(oaCfg.threshold)+' instant') : (fmtTh(oaCfg.threshold)+' for '+fmtDur(oaCfg.duration_sec)); }
function isOutageScore(sc, th){ if(sc===null||sc===undefined||sc<0) return false; return th<=0 ? sc===0 : sc<th; }

function renderOutageUi(){
  document.getElementById('oaTitle').textContent = 'Outage Alert ('+fmtRule()+')';
  document.getElementById('oaOn').className = 'btn ' + (oaCfg.enabled?'btn-p':'');
  document.getElementById('oaOff').className = 'btn ' + (!oaCfg.enabled?'btn-p':'');
  document.querySelectorAll('.oa-th').forEach(b=>{
    b.className = 'btn oa-th ' + (Number(b.dataset.th)===oaCfg.threshold?'btn-p':'');
  });
  document.querySelectorAll('.oa-dur').forEach(b=>{
    b.className = 'btn oa-dur ' + (Number(b.dataset.dur)===oaCfg.duration_sec?'btn-p':'');
  });
  const ban = document.getElementById('alertBanner');
  if(!oaActive){ ban.style.display='none'; return; }
  document.getElementById('alertTitle').textContent = oaIsTest ? '⚠ Outage Alert (Test)' : ('⚠ Outage Alert — '+Math.max(0,oaLastLow)+'% Link Health');
  document.getElementById('alertSub').textContent = oaIsTest ? ('Playing universal in-app error sound ('+fmtRule()+')') : ('Link Health hit '+fmtRule()+' • Tap Stop Alert to silence');
  ban.style.display='block';
}

async function loadOutageCfg(){
  try{
    const r = await (await fetch('/api/outage-settings')).json();
    oaCfg = r; renderOutageUi();
  }catch(e){}
}
async function saveOutageCfg(){
  const seq = ++oaSaveSeq;
  onOutageSettingsChanged();
  renderOutageUi();
  try{
    const r = await (await fetch('/api/outage-settings',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(oaCfg)})).json();
    if(seq === oaSaveSeq){
      oaCfg = r;
      onOutageSettingsChanged();
      renderOutageUi();
    }
  }catch(e){}
}
function setAlertEnabled(v){ unlockAudio(); oaCfg.enabled = !!v; saveOutageCfg(); }
function setAlertThreshold(v){ unlockAudio(); oaCfg.threshold = Number(v); saveOutageCfg(); }
function setAlertDuration(v){ unlockAudio(); oaCfg.duration_sec = Number(v); saveOutageCfg(); }

function unlockAudio(){
  try{
    const AC = window.AudioContext || window.webkitAudioContext;
    if(!AC) return;
    if(!audioCtx) audioCtx = new AC();
    if(audioCtx.state==='suspended') audioCtx.resume().catch(()=>{});
    if(!audioBuf && !audioBufPromise){
      audioBufPromise = fetch('/api/outage-sound.wav')
        .then(r=>r.arrayBuffer())
        .then(ab=>audioCtx.decodeAudioData(ab))
        .then(b=>{ audioBuf=b; audioBufPromise=null; return b; })
        .catch(()=>{ audioBufPromise=null; return null; });
    }
  }catch(e){}
}
function startErrorSound(){
  stopErrorSoundOnly();
  try{
    unlockAudio();
    if(audioCtx && audioBuf && audioCtx.state==='running'){
      const src = audioCtx.createBufferSource();
      src.buffer = audioBuf; src.loop = true;
      src.connect(audioCtx.destination);
      src.start(0);
      audioSrc = src;
      return;
    }
  }catch(e){}
  try{
    if(!fallbackAudio){
      fallbackAudio = new Audio('/api/outage-sound.wav');
      fallbackAudio.loop = true;
    }
    fallbackAudio.currentTime = 0;
    fallbackAudio.play().catch(()=>{});
  }catch(e){}
}
function stopErrorSoundOnly(){
  if(audioSrc){ try{ audioSrc.stop(); audioSrc.disconnect(); }catch(e){} audioSrc=null; }
  if(fallbackAudio){ try{ fallbackAudio.pause(); fallbackAudio.currentTime=0; }catch(e){} }
}
function stopAlertOutput(){
  oaActive = false; oaIsTest = false;
  if(oaTestTimer){ clearTimeout(oaTestTimer); oaTestTimer=null; }
  stopErrorSoundOnly();
  renderOutageUi();
}
function stopOutageAlert(){
  const wasTest = oaIsTest;
  stopAlertOutput();
  if(!wasTest && oaStartMs>0) oaSuppressed = true;
}
function resetOutageState(stopActive){
  oaStartMs = 0; oaLastLow = -1; oaSuppressed = false;
  if(stopActive && oaActive) stopAlertOutput();
}
function maybeFireOutage(){
  if(oaActive || oaSuppressed || oaStartMs<=0) return;
  if((Date.now() - oaStartMs) >= Math.max(0, oaCfg.duration_sec)*1000){
    oaIsTest = false; oaActive = true;
    startErrorSound(); renderOutageUi();
  }
}
function evaluateOutage(score, connected){
  if(!oaCfg.enabled){ resetOutageState(true); return; }
  if(autoPaused || !connected){ oaLastObs = -1; resetOutageState(!oaIsTest); return; }
  if(score===null||score===undefined||score<0) return;
  oaLastObs = score;
  if(!isOutageScore(score, oaCfg.threshold)){
    oaStartMs = 0; oaLastLow = -1; oaSuppressed = false;
    if(oaActive && !oaIsTest) stopAlertOutput();
    return;
  }
  oaLastLow = score;
  if(oaStartMs===0) oaStartMs = Date.now();
  if(oaActive && !oaIsTest) renderOutageUi();
  else maybeFireOutage();
}
function onOutageSettingsChanged(){
  if(!oaCfg.enabled){ oaLastObs=-1; resetOutageState(true); return; }
  if(oaIsTest && oaActive){ renderOutageUi(); return; }
  if(oaLastObs>=0 && !isOutageScore(oaLastObs, oaCfg.threshold)){
    resetOutageState(true);
  } else if(!oaActive && oaStartMs>0){
    maybeFireOutage();
  }
}
function triggerTestAlert(){
  unlockAudio();
  stopAlertOutput();
  oaIsTest = true; oaActive = true;
  startErrorSound(); renderOutageUi();
  oaTestTimer = setTimeout(()=>{ if(oaIsTest) stopAlertOutput(); }, 6000);
}
function toggleAutoProbe(){
  autoPaused = !autoPaused;
  document.getElementById('mPauseBtn').textContent = autoPaused ? '▶ Resume' : '⏸ Pause';
  if(autoPaused){ oaLastObs=-1; resetOutageState(!oaIsTest); document.getElementById('mStatus').textContent='PAUSED'; }
  else { runMonitorProbe(); }
}

async function runMonitorProbe(){
  if(probeInFlight) return;
  probeInFlight = true;
  try{
    const tgt = encodeURIComponent(document.getElementById('mTarget').value);
    const r = await (await fetch('/api/probe?target='+tgt)).json();
    if(autoPaused) return;
    document.getElementById('mScore').textContent = r.score + '%';
    document.getElementById('mStatus').textContent = r.connected===false ? 'NO NETWORK' : r.status;
    document.getElementById('mErr').textContent = r.error || ('HTTP ' + (r.http_status||200));
    document.getElementById('mTcp').textContent = r.tcp_ms > 0 ? r.tcp_ms + ' ms' : 'FAIL';
    document.getElementById('mRd').textContent = r.real_ms > 0 ? r.real_ms + ' ms' : 'FAIL';
    document.getElementById('mDns').textContent = r.dns_ms > 0 ? r.dns_ms + ' ms' : '--';
    document.getElementById('mIp').textContent = r.ip || '--';
    renderQuic(r.ok ? r.quic_open : null, false);
    evaluateOutage(r.score, r.connected!==false);
  }catch(e){
    if(!autoPaused) document.getElementById('mErr').textContent = 'Probe request failed';
  }finally{
    probeInFlight = false;
  }
}
function renderQuic(open, checking){
  const row=document.getElementById('mQuic'), tag=document.getElementById('mQuicTag'), btn=document.getElementById('mQuicRef');
  if(checking){ row.style.display='flex'; tag.textContent='QUIC …'; tag.className='badge b-IDLE'; btn.disabled=true; return; }
  btn.disabled=false;
  if(open===null || open===undefined){ row.style.display='none'; return; }
  row.style.display='flex';
  if(open){ tag.textContent='QUIC open'; tag.className='badge b-OK'; }
  else { tag.textContent='QUIC blocked'; tag.className='badge b-WARN'; }
}
async function refreshQuic(){
  renderQuic(null, true);
  try{ const r=await (await fetch('/api/quic?force=1')).json(); renderQuic(r.quic_open, false); }
  catch(e){ renderQuic(null, false); }
}
async function runOne(k){
  const bg = document.getElementById('bg-'+k);
  bg.className = 'badge b-RUNNING'; bg.textContent = 'RUNNING';
  document.getElementById('hl-'+k).textContent = 'Running probe…';
  const r = await (await fetch(`/api/diag?module=${k}&redact=${redact?1:0}`)).json();
  lastMods[k] = r;
  bg.className = 'badge b-'+r.status; bg.textContent = r.status;
  document.getElementById('hl-'+k).textContent = `${r.headline} (${r.elapsed_ms} ms)`;
  const pre = document.getElementById('dt-'+k);
  pre.textContent = r.details; pre.style.display = 'block';
  if(k==='vpn' && typeof r.headline==='string'){ renderQuic(r.headline.includes('UDP/QUIC Open'), false); }
}
async function runAll(){
  document.getElementById('btnAll').disabled = true;
  document.getElementById('dStat').textContent = 'Running full 5-module checkup…';
  for(const [k] of MODS){ await runOne(k); }
  document.getElementById('dStat').textContent = 'Full checkup complete — click Export HTML to save report.';
  document.getElementById('btnAll').disabled = false;
}
function exportHtml(){
  if(!Object.keys(lastMods).length){ document.getElementById('dStat').textContent = 'Run at least one diagnostic test first before exporting.'; return; }
  window.open('/api/export-html?redact='+(redact?1:0), '_blank');
}
function openHelp(k){ focusKey = k; document.getElementById('helpModal').style.display='flex'; renderHelp(); }
function closeHelp(){ document.getElementById('helpModal').style.display='none'; }
function setLang(l){ lang = l; renderHelp(); }
function renderHelp(){
  document.getElementById('bEn').className = 'btn ' + (lang==='en'?'btn-p':'');
  document.getElementById('bFa').className = 'btn ' + (lang==='fa'?'btn-p':'');
  document.getElementById('helpTitle').textContent = lang==='fa' ? 'راهنمای کامل تست‌های تشخیصی' : 'Diagnostics Guide';
  const rtl = lang==='fa' ? ' rtl' : '';
  document.getElementById('helpBody').innerHTML = HELP[lang].map(([k,t,p])=>
    `<div class="hsec${focusKey===k?' hi':''}${rtl}"><h4>${t}</h4><p>${p}</p></div>`).join('');
}
document.addEventListener('click', unlockAudio, {once:true});
(async function init(){
  await loadOutageCfg();
  runMonitorProbe();
  setInterval(()=>{ if(!autoPaused) runMonitorProbe(); }, 10000);
  setInterval(()=>{ if(!autoPaused && !oaActive && oaStartMs>0) maybeFireOutage(); }, 1000);
})();
</script>
</body></html>"""


def serve_web_dashboard(host: str, port: int):
    state = {"modules": {}, "quic_open": None, "quic_ts": 0.0, "was_ok": False, "outage_cfg": load_outage_settings()}

    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, fmt, *args):
            pass

        def _send(self, code: int, ctype: str, body: bytes):
            self.send_response(code)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def do_POST(self):
            from urllib.parse import urlparse
            u = urlparse(self.path)
            if u.path == "/api/outage-settings":
                try:
                    n = int(self.headers.get("Content-Length", "0"))
                    raw = self.rfile.read(min(max(0, n), 16384)).decode("utf-8", errors="ignore")
                    data = json.loads(raw) if raw.strip() else {}
                except Exception:
                    data = {}
                saved = save_outage_settings(data)
                state["outage_cfg"] = saved
                self._send(200, "application/json", json.dumps(saved).encode("utf-8"))
            else:
                self._send(404, "text/plain", b"Not found")

        def do_GET(self):
            from urllib.parse import urlparse, parse_qs
            u = urlparse(self.path)
            qs = parse_qs(u.query)
            if u.path == "/":
                html_page = WEB_DASHBOARD_HTML.replace("__VERSION__", VERSION)
                self._send(200, "text/html; charset=utf-8", html_page.encode("utf-8"))
            elif u.path == "/api/outage-sound.wav":
                self._send(200, "audio/wav", build_outage_wav_bytes())
            elif u.path == "/api/outage-settings":
                self._send(200, "application/json", json.dumps(state["outage_cfg"]).encode("utf-8"))
            elif u.path == "/api/probe":
                target = qs.get("target", ["cp.cloudflare.com:443"])[0]
                res = single_socket_probe(target)
                res["connected"] = has_active_network()
                now_t = time.time()
                just_recovered = res.get("ok") and not state["was_ok"]
                state["was_ok"] = bool(res.get("ok"))
                if res.get("ok") and (state["quic_open"] is None or (just_recovered and (now_t - state["quic_ts"]) >= 15.0) or (now_t - state["quic_ts"]) >= 600.0):
                    state["quic_open"] = (probe_quic_initial("1.1.1.1", 443) > 0 or probe_quic_initial("8.8.8.8", 443) > 0)
                    state["quic_ts"] = now_t
                res["quic_open"] = state["quic_open"] if res.get("ok") else None
                self._send(200, "application/json", json.dumps(res).encode("utf-8"))
            elif u.path == "/api/quic":
                state["quic_open"] = (probe_quic_initial("1.1.1.1", 443) > 0 or probe_quic_initial("8.8.8.8", 443) > 0)
                state["quic_ts"] = time.time()
                self._send(200, "application/json", json.dumps({"quic_open": state["quic_open"]}).encode("utf-8"))
            elif u.path == "/api/diag":
                mod = qs.get("module", ["attribution"])[0]
                red = qs.get("redact", ["1"])[0] == "1"
                res = run_module(mod, redact=red)
                state["modules"][mod] = res
                if mod == "vpn" and isinstance(res.get("headline"), str):
                    state["quic_open"] = ("UDP/QUIC Open" in res["headline"])
                    state["quic_ts"] = time.time()
                self._send(200, "application/json", json.dumps(res).encode("utf-8"))
            elif u.path == "/api/export-html":
                red = qs.get("redact", ["1"])[0] == "1"
                mods = list(state["modules"].values())
                html_out = build_offline_html(mods, redact=red)
                self._send(200, "text/html; charset=utf-8", html_out.encode("utf-8"))
            else:
                self._send(404, "text/plain", b"Not found")

    srv = http.server.ThreadingHTTPServer((host, port), Handler)
    url = f"http://{host}:{port}"
    print(f"NetPulse Linux Web Dashboard running at {url}  (Press Ctrl+C to stop)")
    if host in ("127.0.0.1", "localhost") and os.environ.get("DISPLAY"):
        threading.Timer(0.6, lambda: webbrowser.open(url)).start()
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print("\nStopped.")
    finally:
        srv.server_close()


def main():
    parser = argparse.ArgumentParser(description="NetPulse for Linux (CLI + Local Web Dashboard)")
    parser.add_argument("--web", action="store_true", help="Launch local Web Dashboard GUI")
    parser.add_argument("--host", default="127.0.0.1", help="Web dashboard bind host (default: 127.0.0.1)")
    parser.add_argument("--port", type=int, default=8787, help="Web dashboard port (default: 8787)")
    sub = parser.add_subparsers(dest="cmd")

    p_probe = sub.add_parser("probe", help="Run live single-socket TCPing + Real Delay probe")
    p_probe.add_argument("--target", default="cp.cloudflare.com:443", help="Target host:port")
    p_probe.add_argument("--watch", type=float, default=0, help="Repeat every N seconds")
    p_probe.add_argument("--no-alert", action="store_true", help="Disable outage alert in --watch mode")
    p_probe.add_argument("--alert-threshold", type=int, choices=[5, 4, 3, 2, 0], default=None, help="Outage threshold (0, 2, 3, 4, or 5)")
    p_probe.add_argument("--alert-duration", type=int, choices=[0, 30, 60, 120], default=None, help="Hold duration in seconds (0=instant, 30, 60, 120)")
    p_probe.add_argument("--test-alert", action="store_true", help="Play universal outage error sound for 6s and exit")

    p_diag = sub.add_parser("diag", help="Run full 5-module Iran & censorship diagnostics suite")
    p_diag.add_argument("--module", choices=["all", "attribution", "dns", "dpi", "vpn", "speed"], default="all")
    p_diag.add_argument("--redact", action="store_true", help="Mask IP addresses in output")
    p_diag.add_argument("--html", default="", help="Save offline HTML report to file path")

    args = parser.parse_args()
    if args.web:
        serve_web_dashboard(args.host, args.port)
        return

    if args.cmd == "diag":
        keys = ["attribution", "dns", "dpi", "vpn", "speed"] if args.module == "all" else [args.module]
        results = []
        for k in keys:
            r = run_module(k, redact=args.redact)
            results.append(r)
            print(f"\n=== [{r['status']}] {r['title']} ({r['elapsed_ms']} ms) ===")
            print(f"Summary: {r['headline']}")
            print(r["details"])
        if args.html:
            with open(args.html, "w", encoding="utf-8") as f:
                f.write(build_offline_html(results, redact=args.redact))
            print(f"\nSaved offline HTML report -> {args.html}")
        return

    # Default: probe
    target = getattr(args, "target", "cp.cloudflare.com:443")
    watch = getattr(args, "watch", 0)
    oa_cfg = load_outage_settings()
    if getattr(args, "no_alert", False):
        oa_cfg["enabled"] = False
    if getattr(args, "alert_threshold", None) is not None:
        oa_cfg["threshold"] = args.alert_threshold
    if getattr(args, "alert_duration", None) is not None:
        oa_cfg["duration_sec"] = args.alert_duration
    alert_engine = OutageAlertEngine(oa_cfg, play_audio=True)

    if getattr(args, "test_alert", False):
        try:
            alert_engine.trigger_test(auto_stop_sec=6.0)
            time.sleep(6.2)
        except KeyboardInterrupt:
            pass
        finally:
            alert_engine.reset()
        return

    try:
        while True:
            connected = has_active_network()
            r = single_socket_probe(target)
            ts = datetime.datetime.now().strftime("%H:%M:%S")
            if r["ok"]:
                print(f"[{ts}] {r['score']:2d}% {r['status']} | TCP {r['tcp_ms']}ms | RD {r['real_ms']}ms | IP {r.get('ip','?')}")
            else:
                print(f"[{ts}] {r['score']:2d}% {r['status']} | {r['error']}")
            if watch and watch > 0:
                alert_engine.evaluate(r["score"], active_probing=True, connected_network=connected, steady_phase=True)
                deadline = time.monotonic() + watch
                while True:
                    rem = deadline - time.monotonic()
                    if rem <= 0:
                        break
                    time.sleep(min(1.0, rem))
                    alert_engine.tick(active_probing=True, connected_network=has_active_network(), steady_phase=True)
            else:
                break
    except KeyboardInterrupt:
        pass
    finally:
        alert_engine.reset()


if __name__ == "__main__":
    main()
