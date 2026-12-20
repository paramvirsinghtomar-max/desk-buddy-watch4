"""
DEMI-GOD Watch 4 Pixel Desk Coworker ("THINGY" / "APEX") — Live Context, Typing Pulse,
Active Windows App Tracker, Presence, Persistence & Plug-and-Play AI Brain.

Inspired by @itsrillo's "Thingy" Car Thing coworker, tailored for a circular Super AMOLED
Galaxy Watch 4 docked beside DEMI-GOD:
  - Live active foreground Windows app (Blender, Resolve, Antigravity, VS Code, Claude, Games, Browser)
  - Live real-time keyboard typing cadence detector (ZERO keylogging — only detects typing burst/rate)
  - Live homelab nervous system (RenderQueue, GPU thermals, Navidrome FLAC, Spurs/F1, Weather, Helio sleep)
  - Plug-and-play AI API key hook (buddy_ai.json — see buddy_ai.example.json)
"""
import ctypes
import datetime
import json
import os
import re
import sys
import threading
import time
import shutil
import sqlite3
import tempfile
import urllib.request
import xml.etree.ElementTree as ET

_BASE_DIR = os.path.dirname(os.path.abspath(__file__))
WATCH_DIR = os.environ.get("BUDDY_DATA_DIR", os.path.join(_BASE_DIR, "data"))
STATE_FILE = os.path.join(WATCH_DIR, "buddy_state.json")
SECRETS_FILE = os.environ.get("BUDDY_SECRETS_FILE", os.path.join(_BASE_DIR, "buddy_ai.json"))
HA_URL = os.environ.get("HA_URL", "")  # e.g. http://192.168.1.250:8123
HA_TOKEN = os.environ.get("HA_TOKEN", "")
HA_WATCH_PLUG_ENTITY = os.environ.get("HA_WATCH_PLUG_ENTITY", "")  # e.g. switch.watch4_charger

_LOCK = threading.Lock()
_EDGE = {
    "last_render_name": None,
    "last_render_running": False,
    "last_spurs_score": None,
    "was_afk": False,
    "event_id": 0,
    "one_shot": None,
    "watch_hw": {},
}

# Real-time typing pulse state (ZERO keylogging — only counts key transitions for animation speed!)
_TYPING = {
    "last_key_at": 0.0,
    "strokes": 0,
    "wpm_burst": 0,
    "started": False,
}

class _LASTINPUTINFO(ctypes.Structure):
    _fields_ = [("cbSize", ctypes.c_uint), ("dwTime", ctypes.c_uint)]


# Real-time Windows 11 PC Toast Notification watcher (reads local wpndatabase.db read-only!)
_PC_NOTIF = {
    "started": False,
    "last_id": 0,
    "last_wal_mtime": 0.0,
    "latest": None,         # { "id", "app", "title", "text", "color", "at" }
    "agent_waiting": None,  # { "app", "text", "color", "at" } when Claude/Antigravity needs input!
}

_AGENT_WAIT_HINTS = (
    "question", "waiting", "approval", "approve", "permission",
    "confirm", "review", "needs input", "input needed", "choice", "?",
)

# Real-time Windows 11 Global Media (SMTC: YouTube, Spotify, Chrome, Navidrome, VLC)
_PC_MEDIA = {
    "started": False,
    "playing": False,
    "title": "",
    "artist": "",
    "updated": 0.0,
}

_VOL_LOCK = threading.Lock()


def _start_media_watcher():
    if _PC_MEDIA["started"]:
        return
    _PC_MEDIA["started"] = True

    def _loop():
        try:
            ctypes.windll.ole32.CoInitialize(0)
        except Exception:
            pass
        try:
            import asyncio
            from winrt.windows.media.control import GlobalSystemMediaTransportControlsSessionManager as GSMTC
        except Exception:
            return

        async def _poll_once():
            mgr = await GSMTC.request_async()
            sess = mgr.get_current_session()
            if not sess:
                return (False, "", "")
            pb = sess.get_playback_info()
            # PlaybackStatus.PLAYING == 4
            playing = int(pb.playback_status) == 4 if pb else False
            props = await sess.try_get_media_properties_async()
            title = (props.title or "").strip() if props else ""
            artist = (props.artist or "").strip() if props else ""
            return (playing, title, artist)

        loop = asyncio.new_event_loop()
        asyncio.set_event_loop(loop)
        while True:
            try:
                playing, title, artist = loop.run_until_complete(_poll_once())
                _PC_MEDIA["playing"] = playing
                _PC_MEDIA["title"] = title[:36]
                _PC_MEDIA["artist"] = artist[:28]
                _PC_MEDIA["updated"] = time.time()
            except Exception:
                pass
            time.sleep(1.5)

    threading.Thread(target=_loop, daemon=True, name="buddy-smtc-watcher").start()


def get_master_volume():
    """Return (volume_pct 0..100, muted bool) via Windows CoreAudio."""
    try:
        try:
            ctypes.windll.ole32.CoInitialize(0)
        except Exception:
            pass
        from pycaw.pycaw import AudioUtilities
        ep = AudioUtilities.GetSpeakers().EndpointVolume
        return (int(round(ep.GetMasterVolumeLevelScalar() * 100)), bool(ep.GetMute()))
    except Exception:
        return (None, False)


def handle_buddy_media(body):
    """Handle Watch 4 rotary bezel volume & monitor tap play/pause."""
    action = str(body.get("action") or "").lower().strip()
    user32 = ctypes.windll.user32
    with _VOL_LOCK:
        if action in ("vol_step", "vol_up", "vol_down"):
            delta = int(body.get("delta") or (4 if action == "vol_up" else (-4 if action == "vol_down" else 0)))
            try:
                try:
                    ctypes.windll.ole32.CoInitialize(0)
                except Exception:
                    pass
                from pycaw.pycaw import AudioUtilities
                ep = AudioUtilities.GetSpeakers().EndpointVolume
                cur = float(ep.GetMasterVolumeLevelScalar())
                nxt = max(0.0, min(1.0, cur + (delta / 100.0)))
                if delta > 0 and ep.GetMute():
                    ep.SetMute(0, None)
                ep.SetMasterVolumeLevelScalar(nxt, None)
                return {"ok": True, "volume": int(round(nxt * 100)), "muted": bool(ep.GetMute())}
            except Exception:
                vk = 0xAF if delta >= 0 else 0xAE
                user32.keybd_event(vk, 0, 0, 0)
                user32.keybd_event(vk, 0, 2, 0)
                return {"ok": True, "volume": None, "muted": False}
        if action == "vol_mute":
            user32.keybd_event(0xAD, 0, 0, 0)
            user32.keybd_event(0xAD, 0, 2, 0)
            v, m = get_master_volume()
            return {"ok": True, "volume": v, "muted": m}
        if action == "play_pause":
            user32.keybd_event(0xB3, 0, 0, 0)
            user32.keybd_event(0xB3, 0, 2, 0)
            return {"ok": True, "playing": not _PC_MEDIA["playing"], "title": _PC_MEDIA["title"]}
        if action == "next":
            user32.keybd_event(0xB0, 0, 0, 0)
            user32.keybd_event(0xB0, 0, 2, 0)
            return {"ok": True}
        if action == "prev":
            user32.keybd_event(0xB1, 0, 0, 0)
            user32.keybd_event(0xB1, 0, 2, 0)
            return {"ok": True}
    return {"ok": False, "error": "unknown media action"}


_IGNORED_WIN_APPS = (
    "autoplay",
    "feedbackhub",
    "screensketch",
    "webexperience",
    "securitycenter",
    "glassline",
)


def _friendly_win_app(primary_id):
    p = (primary_id or "").lower()
    if any(ig in p for ig in _IGNORED_WIN_APPS):
        return (None, None)
    if "claude" in p:
        return ("CLAUDE", "#e07a5f")
    if "antigravity" in p:
        return ("ANTIGRAVITY", "#7ce8d8")
    if "whatsapp" in p:
        return ("WHATSAPP", "#4ade80")
    if "instagram" in p:
        return ("INSTAGRAM", "#f472b6")
    if "discord" in p:
        return ("DISCORD", "#818cf8")
    if "telegram" in p:
        return ("TELEGRAM", "#38bdf8")
    if "yourphone" in p:
        return ("PHONE", "#38bdf8")
    if "nvidia" in p:
        return ("NVIDIA", "#76b900")
    if "chrome" in p or "edge" in p or "brave" in p or "firefox" in p:
        return ("BROWSER", "#38bdf8")
    if "mail" in p or "outlook" in p or "gmail" in p:
        return ("MAIL", "#f43f5e")
    if "steam" in p or "xbox" in p or "gamingapp" in p:
        return ("GAMING", "#fb923c")
    if "spotify" in p or "music" in p:
        return ("MUSIC", "#c084fc")
    seg = (primary_id or "PC").split("!")[-1].split(".")[-1].strip()
    return ((seg[:14] or "PC").upper(), "#38bdf8")


def _parse_toast_xml(payload):
    if not payload:
        return ("", "")
    raw = payload.decode("utf-8", "ignore") if isinstance(payload, (bytes, bytearray)) else str(payload)
    try:
        root = ET.fromstring(raw)
        texts = ["".join(el.itertext()).strip() for el in root.iter() if el.tag.lower().endswith("text")]
        texts = [t.replace("\r", " ").replace("\n", " ").strip() for t in texts if t and t.strip()]
        if not texts:
            return ("", "")
        if len(texts) == 1:
            return ("", texts[0])
        return (texts[0], " · ".join(texts[1:]))
    except Exception:
        return ("", "")


def _start_pc_notif_watcher():
    if _PC_NOTIF["started"]:
        return
    _PC_NOTIF["started"] = True
    src = os.path.expandvars(r"%LOCALAPPDATA%\Microsoft\Windows\Notifications\wpndatabase.db")
    tmp = os.path.join(tempfile.gettempdir(), "demigod_wpn_ro.db")

    def _query_latest():
        if not os.path.isfile(src):
            return None
        shutil.copy2(src, tmp)
        for suf in ("-wal", "-shm"):
            if os.path.isfile(src + suf):
                shutil.copy2(src + suf, tmp + suf)
            elif os.path.isfile(tmp + suf):
                try:
                    os.remove(tmp + suf)
                except OSError:
                    pass
        con = sqlite3.connect(tmp, timeout=2)
        try:
            row = con.execute(
                "SELECT n.Id, h.PrimaryId, n.Payload FROM Notification n "
                "LEFT JOIN NotificationHandler h ON n.HandlerId = h.RecordId "
                "WHERE n.Type = 'toast' ORDER BY n.Id DESC LIMIT 1"
            ).fetchone()
            return row
        finally:
            con.close()

    def _loop():
        # Seed baseline ID on startup so historical notifications don't replay
        try:
            row = _query_latest()
            if row:
                _PC_NOTIF["last_id"] = int(row[0] or 0)
        except Exception:
            pass

        while True:
            try:
                wal = src + "-wal"
                mt = os.path.getmtime(wal) if os.path.isfile(wal) else (os.path.getmtime(src) if os.path.isfile(src) else 0.0)
                if mt != _PC_NOTIF["last_wal_mtime"]:
                    _PC_NOTIF["last_wal_mtime"] = mt
                    row = _query_latest()
                    if row:
                        nid = int(row[0] or 0)
                        if nid > _PC_NOTIF["last_id"]:
                            _PC_NOTIF["last_id"] = nid
                            app_name, col = _friendly_win_app(row[1])
                            if not app_name:
                                continue
                            title, body = _parse_toast_xml(row[2])
                            if title or body:
                                # Avoid duplicate app name in title
                                if title.upper() == app_name:
                                    title = ""
                                text = f"{title}: {body}" if (title and body) else (body or title)
                                _PC_NOTIF["latest"] = {
                                    "id": nid,
                                    "app": app_name,
                                    "title": title[:32],
                                    "text": text[:80],
                                    "color": col,
                                    "at": time.time(),
                                }
                                # Track Claude / Antigravity waiting for user input or approval
                                if app_name in ("CLAUDE", "ANTIGRAVITY"):
                                    low_t = text.lower()
                                    if any(h in low_t for h in _AGENT_WAIT_HINTS):
                                        _PC_NOTIF["agent_waiting"] = {
                                            "app": app_name,
                                            "text": text[:64],
                                            "color": col,
                                            "at": time.time(),
                                        }
                                    elif "finished" in low_t or "done" in low_t or "complete" in low_t:
                                        cur_w = _PC_NOTIF.get("agent_waiting")
                                        if cur_w and cur_w.get("app") == app_name:
                                            _PC_NOTIF["agent_waiting"] = None
            except Exception:
                pass
            time.sleep(0.8)

    threading.Thread(target=_loop, daemon=True, name="buddy-pc-notif-watcher").start()


def _start_typing_watcher():
    """Lightweight background poller detecting keyboard/mouse activity cadence (never logs keys!)."""
    if _TYPING["started"]:
        return
    _TYPING["started"] = True

    def _loop():
        user32 = ctypes.windll.user32
        kernel32 = ctypes.windll.kernel32
        lii = _LASTINPUTINFO()
        lii.cbSize = ctypes.sizeof(_LASTINPUTINFO)
        # Check printable/typing VK range (A-Z, 0-9, Space, Enter, Backspace, Tab) without recording which key
        vks = list(range(0x30, 0x5B)) + [0x08, 0x09, 0x0D, 0x20, 0xBC, 0xBE]
        prev_down = [False] * len(vks)
        recent_times = []
        while True:
            try:
                now = time.time()
                pressed_any = False
                for idx, vk in enumerate(vks):
                    down = bool(user32.GetAsyncKeyState(vk) & 0x8000)
                    if down and not prev_down[idx]:
                        pressed_any = True
                    prev_down[idx] = down
                if pressed_any:
                    _TYPING["last_key_at"] = now
                    _TYPING["strokes"] += 1
                    recent_times.append(now)
                # Keep 3-second rolling burst window
                cutoff = now - 3.0
                recent_times = [t for t in recent_times if t >= cutoff]
                _TYPING["wpm_burst"] = len(recent_times)
            except Exception:
                pass
            time.sleep(0.06)

    threading.Thread(target=_loop, daemon=True, name="buddy-typing-watcher").start()


def typing_pulse():
    """Ultra-lightweight snapshot for 250ms real-time typing sync."""
    _start_typing_watcher()
    now = time.time()
    age = now - _TYPING["last_key_at"]
    return {
        "typing": age < 1.1,
        "burst": _TYPING["wpm_burst"],
        "strokes": _TYPING["strokes"],
    }


def pc_idle_seconds():
    try:
        lii = _LASTINPUTINFO()
        lii.cbSize = ctypes.sizeof(_LASTINPUTINFO)
        if ctypes.windll.user32.GetLastInputInfo(ctypes.byref(lii)):
            tick = ctypes.windll.kernel32.GetTickCount()
            return round(((tick - lii.dwTime) & 0xFFFFFFFF) / 1000.0, 1)
    except Exception:
        pass
    return None


def foreground_app():
    """Return friendly name & activity category of the currently focused Windows app."""
    try:
        user32 = ctypes.windll.user32
        hwnd = user32.GetForegroundWindow()
        if not hwnd:
            return {"app": "DESKTOP", "activity": "idle", "icon": "code"}
        pid = ctypes.c_ulong()
        user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
        # Read window title
        buf = ctypes.create_unicode_buffer(160)
        user32.GetWindowTextW(hwnd, buf, 160)
        title = buf.value or ""
        pname = ""
        try:
            import psutil
            pname = (psutil.Process(pid.value).name() or "").lower()
        except Exception:
            pass

        low = f"{pname} {title}".lower()
        if "blender" in low:
            return {"app": "BLENDER", "activity": "3d", "icon": "3d"}
        if "resolve" in low or "premiere" in low or "afterfx" in low or "capcut" in low:
            return {"app": "EDITING", "activity": "edit", "icon": "video"}
        if "antigravity" in low or "code.exe" in low or "cursor" in low or "windowsterminal" in low or "powershell" in low:
            return {"app": "CODING", "activity": "code", "icon": "code"}
        if "claude" in low or "chatgpt" in low:
            return {"app": "AI LAB", "activity": "ai", "icon": "spark"}
        if "obs" in low:
            return {"app": "OBS LIVE", "activity": "onair", "icon": "rec"}
        if "steam" in low or "game" in low or "cyberpunk" in low or "valorant" in low or "fc2" in low or "f1_" in low:
            return {"app": "GAMING", "activity": "game", "icon": "game"}
        if "chrome" in low or "msedge" in low or "firefox" in low or "brave" in low:
            if "youtube" in low:
                return {"app": "YOUTUBE", "activity": "watch", "icon": "play"}
            if "instagram" in low or "reddit" in low or "x.com" in low:
                return {"app": "SCROLLING", "activity": "browse", "icon": "web"}
            return {"app": "BROWSER", "activity": "browse", "icon": "web"}
        if "whatsapp" in low or "telegram" in low or "discord" in low:
            return {"app": "CHATTING", "activity": "chat", "icon": "chat"}
        if "spotify" in low or "navidrome" in low or "music" in low:
            return {"app": "MUSIC", "activity": "music", "icon": "music"}
        return {"app": "WORKING", "activity": "work", "icon": "code"}
    except Exception:
        return {"app": "WORKING", "activity": "work", "icon": "code"}


def _load_state():
    try:
        with open(STATE_FILE, "r", encoding="utf-8") as f:
            st = json.load(f)
            if isinstance(st, dict):
                return st
    except Exception:
        pass
    return {
        "name": "THINGY",
        "bond_xp": 0,
        "pets": 0,
        "pokes": 0,
        "renders_watched": 0,
        "goals_seen": 0,
        "focus_sessions": 0,
        "focus_minutes": 0,
    }


def _save_state(st):
    os.makedirs(WATCH_DIR, exist_ok=True)
    tmp = STATE_FILE + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(st, f, indent=2, ensure_ascii=False)
    os.replace(tmp, STATE_FILE)


def load_ai_config():
    try:
        if os.path.isfile(SECRETS_FILE):
            with open(SECRETS_FILE, "r", encoding="utf-8") as f:
                cfg = json.load(f)
            key = (cfg.get("api_key") or "").strip()
            provider = (cfg.get("provider") or "gemini").strip().lower()
            if key and key != "YOUR_KEY_HERE":
                default_models = {
                    "gemini": "gemini-2.5-flash",
                    "openai": "gpt-4o-mini",
                    "groq": "llama-3.3-70b-versatile",
                }
                return {
                    "configured": True,
                    "provider": provider,
                    "api_key": key,
                    "model": (cfg.get("model") or default_models.get(provider, "gemini-2.5-flash")).strip(),
                }
    except Exception:
        pass
    return {"configured": False, "provider": None, "api_key": None, "model": None}


def _trigger_one_shot(mood, bubble, accent, vibrate=None, duration=12.0):
    _EDGE["event_id"] += 1
    _EDGE["one_shot"] = {
        "mood": mood,
        "bubble": bubble,
        "accent": accent,
        "vibrate": vibrate,
        "until": time.time() + duration,
        "event_id": _EDGE["event_id"],
    }


# Automated 30%-80% + Thermal Smart-Plug Watch 4 Charger (via Home Assistant lamp socket!)
_SMART_CHARGE = {
    "enabled": True,
    "low_pct": 30,
    "high_pct": 80,
    "max_temp_c": 38.0,
    "cool_temp_c": 34.5,
    "thermal_locked": False,
    "last_switch_at": 0.0,
    "last_action": None,   # "on" | "off"
    "last_reason": "",
}


def _switch_watch_plug(action, reason):
    """Switch Home Assistant smart plug (switch.master_bedroom_lamp_socket) asynchronously."""
    _SMART_CHARGE["last_switch_at"] = time.time()
    _SMART_CHARGE["last_action"] = action
    _SMART_CHARGE["last_reason"] = reason

    def _run():
        if not (HA_URL and HA_TOKEN and HA_WATCH_PLUG_ENTITY):
            return
        try:
            service = "turn_on" if action == "on" else "turn_off"
            req = urllib.request.Request(
                f"{HA_URL.rstrip('/')}/api/services/switch/{service}",
                data=json.dumps({"entity_id": HA_WATCH_PLUG_ENTITY}).encode("utf-8"),
                headers={
                    "Authorization": f"Bearer {HA_TOKEN}",
                    "Content-Type": "application/json",
                },
                method="POST",
            )
            urllib.request.urlopen(req, timeout=6).read()
        except Exception:
            pass

    threading.Thread(target=_run, daemon=True, name="buddy-smart-plug").start()


def _evaluate_smart_charge(pct, temp_c, charging):
    """Maintain Galaxy Watch 4 inside the healthy 30%-80% & <38°C window via HA smart plug."""
    if not _SMART_CHARGE["enabled"] or pct is None or pct < 0:
        return
    now = time.time()
    tc = float(temp_c) if temp_c is not None else 0.0

    # Clear thermal lock once cooled down
    if _SMART_CHARGE["thermal_locked"] and tc <= _SMART_CHARGE["cool_temp_c"]:
        _SMART_CHARGE["thermal_locked"] = False

    # 1. Thermal emergency shutoff (bypasses cooldown!)
    if tc >= _SMART_CHARGE["max_temp_c"]:
        _SMART_CHARGE["thermal_locked"] = True
        if charging or _SMART_CHARGE["last_action"] != "off":
            _switch_watch_plug("off", f"Thermal guard ({tc:.1f}°C)")
            _trigger_one_shot("sleep", f"Plug OFF · Watch {tc:.1f}°C", "#f59e0b", vibrate="soft", duration=8.0)
        return

    # 90-second anti-chatter cooldown for normal battery thresholds
    if (now - _SMART_CHARGE["last_switch_at"]) < 90.0:
        return

    # 2. Upper 80% cap -> cut smart plug power cleanly!
    if pct >= _SMART_CHARGE["high_pct"] and (charging or _SMART_CHARGE["last_action"] == "on"):
        _switch_watch_plug("off", f"Reached {pct}% cap")
        _trigger_one_shot("happy", f"Battery {pct}% · Plug OFF ⚡", "#7ce8d8", vibrate="soft", duration=7.0)
        return

    # 3. Lower 30% trigger -> turn smart plug ON to top up!
    if pct <= _SMART_CHARGE["low_pct"] and (not charging) and (not _SMART_CHARGE["thermal_locked"]) and tc < 36.5:
        _switch_watch_plug("on", f"Low {pct}% top-up")
        _trigger_one_shot("happy", f"Battery {pct}% · Charging ON ⚡", "#4ade80", vibrate="soft", duration=7.0)


def record_watch_event(body):
    action = str(body.get("action") or "").lower().strip()
    with _LOCK:
        st = _load_state()
        if action == "pet":
            st["pets"] = int(st.get("pets") or 0) + 1
            st["bond_xp"] = int(st.get("bond_xp") or 0) + 5
            _save_state(st)
        elif action in ("poke", "dizzy"):
            st["pokes"] = int(st.get("pokes") or 0) + 1
            _save_state(st)
        elif action == "focus_done":
            mins = int(body.get("minutes") or 25)
            st["focus_sessions"] = int(st.get("focus_sessions") or 0) + 1
            st["focus_minutes"] = int(st.get("focus_minutes") or 0) + mins
            st["bond_xp"] = int(st.get("bond_xp") or 0) + 20
            _save_state(st)
        elif action == "battery":
            pct = body.get("battery")
            tc = body.get("temp_c")
            chg = bool(body.get("charging"))
            _EDGE["watch_hw"] = {
                "battery": pct,
                "temp_c": tc,
                "charging": chg,
                "seen": time.time(),
            }
            _evaluate_smart_charge(pct, tc, chg)
        elif action == "smart_plug":
            _SMART_CHARGE["enabled"] = bool(body.get("enabled", True))
        elif action == "ack_agent":
            _PC_NOTIF["agent_waiting"] = None
        elif action == "rename" and body.get("name"):
            st["name"] = str(body.get("name"))[:18].strip() or "THINGY"
            _save_state(st)
        return {"ok": True, "stats": st, "watch_hw": _EDGE["watch_hw"]}


def _is_spurs_match(m):
    if not m:
        return None
    h = (m.get("home") or "").lower()
    a = (m.get("away") or "").lower()
    if "spurs" in h or "tottenham" in h:
        return True
    if "spurs" in a or "tottenham" in a:
        return False
    return None


def _asset_version():
    try:
        wasm = os.path.join(_BASE_DIR, "..", "rust", "dist", "desk_buddy_rs.wasm")
        return str(int(os.path.getmtime(wasm))) if os.path.isfile(wasm) else "1"
    except Exception:
        return "1"


def build_buddy_snapshot(dial_data, health_data=None, weather_data=None, violations=None):
    _start_typing_watcher()
    _start_pc_notif_watcher()
    _start_media_watcher()
    now = time.time()
    dt = datetime.datetime.now()
    hour = dt.hour
    idle_s = pc_idle_seconds()
    fg = foreground_app()
    tp = typing_pulse()

    cpu = float(dial_data.get("cpu") or 0)
    gpu_t = dial_data.get("gpu_temp")
    svc_up = int(dial_data.get("svc_up") or 0)
    svc_tot = int(dial_data.get("svc_total") or 0)
    render = dial_data.get("render")
    dl = dial_data.get("download")
    np = dial_data.get("now_playing")
    nd = dial_data.get("navidrome")
    match = dial_data.get("match")
    gaming = bool(dial_data.get("gaming_mode"))
    cinema_active = bool(dial_data.get("cinema_active"))
    obs = bool(dial_data.get("obs_running"))

    sleep_score = None
    readiness = None
    if isinstance(health_data, dict):
        sleep_score = health_data.get("sleep_score") or (health_data.get("sleep") or {}).get("score")
        readiness = health_data.get("readiness") or (health_data.get("recovery") or {}).get("score")

    w_temp = None
    w_desc = ""
    if isinstance(weather_data, dict):
        w_temp = weather_data.get("temp")
        w_desc = str(weather_data.get("desc") or weather_data.get("text") or "")

    recent_viol = None
    if isinstance(violations, list) and violations:
        latest = violations[-1]
        if (now - float(latest.get("at") or 0)) < 180:
            recent_viol = latest

    with _LOCK:
        st = _load_state()
        changed_st = False

        # Edge 1: Render completed
        is_rendering = render is not None
        if _EDGE["last_render_running"] and not is_rendering and not dial_data.get("render_paused"):
            st["renders_watched"] = int(st.get("renders_watched") or 0) + 1
            st["bond_xp"] = int(st.get("bond_xp") or 0) + 25
            changed_st = True
            rname = (_EDGE["last_render_name"] or "Render")[:18]
            _trigger_one_shot("goal", f"Render done! {rname}", "#4ade80", vibrate="goal", duration=16.0)
        _EDGE["last_render_running"] = is_rendering
        if is_rendering:
            _EDGE["last_render_name"] = render.get("name") or "Render"

        # Edge 2: Spurs live goal / concede
        spurs_home = _is_spurs_match(match)
        if match and spurs_home is not None and (match.get("state") in ("in", "live")):
            hs, as_ = match.get("hs"), match.get("as")
            if hs is not None and as_ is not None:
                cur_sc = (int(hs), int(as_), spurs_home)
                prev = _EDGE["last_spurs_score"]
                if prev is not None and prev[2] == spurs_home:
                    spurs_now = cur_sc[0] if spurs_home else cur_sc[1]
                    spurs_prev = prev[0] if spurs_home else prev[1]
                    opp_now = cur_sc[1] if spurs_home else cur_sc[0]
                    opp_prev = prev[1] if spurs_home else prev[0]
                    if spurs_now > spurs_prev:
                        st["goals_seen"] = int(st.get("goals_seen") or 0) + 1
                        st["bond_xp"] = int(st.get("bond_xp") or 0) + 40
                        changed_st = True
                        _trigger_one_shot("goal", f"COYS!! SPURS {cur_sc[0]}-{cur_sc[1]}!", "#38bdf8", vibrate="goal", duration=18.0)
                    elif opp_now > opp_prev:
                        _trigger_one_shot("annoyed", f"Conceded {cur_sc[0]}-{cur_sc[1]}...", "#ff5a1f", vibrate="alert", duration=12.0)
                _EDGE["last_spurs_score"] = cur_sc
        else:
            _EDGE["last_spurs_score"] = None

        # Edge 3: Welcome back after AFK
        if idle_s is not None:
            if idle_s > 600:
                _EDGE["was_afk"] = True
            elif idle_s < 10 and _EDGE["was_afk"]:
                _EDGE["was_afk"] = False
                msg = "Back at the desk! Let's cook."
                if 6 <= hour < 11 and sleep_score is not None and sleep_score < 60:
                    msg = f"Sleep {int(sleep_score)}... coffee first!"
                elif hour >= 23 or hour < 5:
                    msg = "Late night grind! I'm up."
                _trigger_one_shot("happy", msg, "#ff5a1f", vibrate="soft", duration=10.0)

        if changed_st:
            _save_state(st)

        # Priority Resolution -> Thingy Coworker State
        mood = "working"
        left_tag = fg["app"]
        right_tag = f"GPU {int(gpu_t)}°" if gpu_t is not None else f"CPU {int(cpu)}%"
        bubble = ""
        accent = "#ff5a1f"
        progress = None
        vibrate = None
        event_id = _EDGE["event_id"]
        brightness = 0.74

        watch_hw = _EDGE["watch_hw"]
        watch_hot = (watch_hw.get("temp_c") or 0) >= 39.0 and (now - (watch_hw.get("seen") or 0)) < 180

        if watch_hot:
            mood, left_tag, bubble, accent, brightness = "sleep", "COOLDOWN", f"Watch {watch_hw.get('temp_c'):.1f}°C · resting", "#f59e0b", 0.14
        elif recent_viol:
            mood, left_tag, bubble, accent, vibrate = "hot", "ALERT", f"Jellyfin: {recent_viol.get('text', 'Alert')[:24]}", "#ff3b30", "alert"
        elif gpu_t is not None and gpu_t >= 78:
            mood, left_tag, bubble, accent = "hot", "HOT RIG", f"GPU cooking at {int(gpu_t)}°C!", "#ff3b30"
        elif svc_tot > 0 and svc_up < svc_tot:
            mood, left_tag, bubble, accent = "annoyed", f"{svc_up}/{svc_tot} UP", f"{svc_tot - svc_up} service down!", "#facc15"
        elif _EDGE["one_shot"] and now < _EDGE["one_shot"]["until"]:
            oshot = _EDGE["one_shot"]
            mood = oshot["mood"]
            bubble = oshot["bubble"]
            accent = oshot["accent"]
            vibrate = oshot["vibrate"]
            event_id = oshot["event_id"]
        elif cinema_active:
            mood, left_tag, right_tag, accent, brightness = "cinema", "CINEMA", "TV ON", "#f59e0b", 0.16
        elif obs:
            mood, left_tag, bubble, accent = "working", "ON AIR", "Recording live · shhh!", "#ff3b30"
        elif _PC_MEDIA["playing"] or (nd and nd.get("live")):
            mood, left_tag, accent = "music", "SPINNING", "#c084fc"
            trk = _PC_MEDIA["title"] if _PC_MEDIA["playing"] else (nd.get("title") if nd else "")
            right_tag = (trk or "MUSIC")[:10].upper()
            if nd and nd.get("live"):
                progress = float(nd.get("progress") or 0)
        elif render:
            prog = float(render.get("progress") or 0)
            mood, left_tag, right_tag, accent, progress = "render", "RENDERING", f"RND {int(prog)}%", "#ff5a1f", prog
        elif gaming:
            mood, left_tag, right_tag, accent = "gaming", "GAMING", "BOOST ON", "#ff3b30"
        elif match and match.get("state") in ("in", "live"):
            mood, left_tag, accent = "happy", "MATCHDAY", "#4ade80"
            right_tag = f"{match.get('home','')[:3]} {match.get('hs',0)}-{match.get('as',0)} {match.get('away','')[:3]}".upper()
        elif dl:
            prog = float(dl.get("progress") or 0)
            mood, left_tag, right_tag, accent, progress = "working", "DOWNLOAD", f"DL {int(prog)}%", "#38bdf8", prog
        elif (hour >= 23 or hour < 7) and (idle_s is None or idle_s > 240):
            mood, left_tag, right_tag, accent, brightness = "sleep", "SLEEPING", dt.strftime("%H:%M"), "#60a5fa", 0.10
        elif idle_s is not None and idle_s > 900:
            mood, left_tag, right_tag, accent, brightness = "sleep", "AFK NAP", dt.strftime("%H:%M"), "#60a5fa", 0.12
        else:
            mood = "typing" if tp["typing"] else "idle"
            left_tag = fg["app"]
            if 6 <= hour < 10 and sleep_score is not None and sleep_score < 60:
                right_tag = f"SLP {int(sleep_score)}"

        if (hour >= 23 or hour < 6) and brightness > 0.34:
            brightness = 0.30

        # Window sky state (day / dusk / night / rain)
        rain_flag = any(w in w_desc.lower() for w in ("rain", "drizzle", "shower", "storm"))
        sky = "rain" if rain_flag else ("night" if (hour >= 19 or hour < 6) else ("dusk" if (hour >= 17 or hour < 8) else "day"))

        # Auto-clear agent_waiting once user interacts on PC after the alert arrived (or after 15 min)
        ag_wait = _PC_NOTIF.get("agent_waiting")
        if ag_wait:
            age_w = now - float(ag_wait.get("at") or 0)
            if age_w > 900 or (idle_s is not None and age_w > 4.0 and idle_s < (age_w - 2.0)):
                _PC_NOTIF["agent_waiting"] = None
                ag_wait = None

        # PC-Presence Keep-Awake: keep Watch AMOLED awake ONLY while you are actively at DEMI-GOD!
        # The moment you walk away (>= 5 min idle) or sleep, Watch 4 releases FLAG_KEEP_SCREEN_ON cleanly.
        keep_awake = (mood != "sleep") and (idle_s is None or idle_s < 300)

        ai_cfg = load_ai_config()
        return {
            "mood": mood,
            "keep_awake": keep_awake,
            "typing": tp["typing"],
            "burst": tp["burst"],
            "strokes": tp["strokes"],
            "fg_app": fg["app"],
            "fg_icon": fg["icon"],
            "left_tag": left_tag,
            "right_tag": right_tag,
            "bubble": bubble,
            "accent": accent,
            "progress": progress,
            "brightness": brightness,
            "vibrate": vibrate,
            "event_id": event_id,
            "sky": sky,
            "pc_notif": _PC_NOTIF["latest"],
            "agent_waiting": ag_wait,
            "smart_charger": {
                "enabled": _SMART_CHARGE["enabled"],
                "range": f"{_SMART_CHARGE['low_pct']}-{_SMART_CHARGE['high_pct']}%",
                "last_action": _SMART_CHARGE["last_action"],
                "last_reason": _SMART_CHARGE["last_reason"],
            },
            "media": {
                "playing": _PC_MEDIA["playing"],
                "title": _PC_MEDIA["title"],
                "artist": _PC_MEDIA["artist"],
            },
            "time": dt.strftime("%H:%M"),
            "asset_ver": _asset_version(),
            "ai": {
                "configured": ai_cfg["configured"],
                "provider": ai_cfg["provider"],
                "model": ai_cfg["model"],
            },
            "stats": st,
            "watch_hw": watch_hw,
            "telemetry": {
                "cpu": cpu,
                "gpu_temp": gpu_t,
                "svc": f"{svc_up}/{svc_tot}" if svc_tot else "--",
                "sleep_score": sleep_score,
                "weather_temp": w_temp,
                "weather_desc": w_desc,
            },
        }


# ------------------------------------------------------------------ Plug-and-Play AI Brain + Local Homelab Router
def _run_homelab_tool(tool_name):
    return f"Optional homelab hook '{tool_name}' — wire to your own Home Assistant webhook."


def _call_gemini(cfg, prompt_text, audio_b64=None, mime="audio/wav", system_ctx=""):
    url = f"https://generativelanguage.googleapis.com/v1beta/models/{cfg['model']}:generateContent?key={cfg['api_key']}"
    parts = []
    if audio_b64:
        parts.append({"inline_data": {"mime_type": mime, "data": audio_b64}})
    parts.append({"text": prompt_text or "Reply briefly as my desk coworker."})
    payload = {
        "system_instruction": {"parts": [{"text": system_ctx}]},
        "contents": [{"role": "user", "parts": parts}],
        "generationConfig": {"temperature": 0.7, "maxOutputTokens": 150, "responseMimeType": "application/json"},
    }
    req = urllib.request.Request(url, data=json.dumps(payload).encode("utf-8"), headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=20) as resp:
        raw = json.loads(resp.read().decode("utf-8"))
    return json.loads(raw["candidates"][0]["content"]["parts"][0]["text"])


def _call_openai_compat(cfg, prompt_text, system_ctx=""):
    base = "https://api.groq.com/openai/v1/chat/completions" if cfg["provider"] == "groq" else "https://api.openai.com/openai/v1/chat/completions"
    payload = {
        "model": cfg["model"],
        "response_format": {"type": "json_object"},
        "max_tokens": 150,
        "messages": [
            {"role": "system", "content": system_ctx},
            {"role": "user", "content": prompt_text or "Hey!"},
        ],
    }
    req = urllib.request.Request(
        base,
        data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json", "Authorization": f"Bearer {cfg['api_key']}"},
    )
    with urllib.request.urlopen(req, timeout=20) as resp:
        raw = json.loads(resp.read().decode("utf-8"))
    return json.loads(raw["choices"][0]["message"]["content"])


def handle_buddy_talk(body, snapshot):
    text = str(body.get("text") or "").strip()
    audio_b64 = body.get("audio_b64")
    mime = str(body.get("mime") or "audio/wav")
    cfg = load_ai_config()

    if cfg["configured"]:
        sys_ctx = (
            f"You are {snapshot['stats']['name']}, a playful pixel desk coworker living on Param's Galaxy Watch 4 "
            f"beside his DEMI-GOD homelab. Keep replies super short (under 14 words) to fit in a pixel speech bubble! "
            f"Live context: app={snapshot.get('fg_app')}, telemetry={json.dumps(snapshot.get('telemetry', {}))}, mood={snapshot.get('mood')}. "
            f"Return STRICT JSON: {{\"reply\":\"short witty reply\",\"mood\":\"happy|working|hot|goal|annoyed|music|sleep\","
            f"\"tool\":\"none|toggle_gaming|toggle_cinema|toggle_matchday\"}}."
        )
        try:
            out = _call_gemini(cfg, text, audio_b64=audio_b64, mime=mime, system_ctx=sys_ctx) if cfg["provider"] == "gemini" else _call_openai_compat(cfg, text, system_ctx=sys_ctx)
            tool = out.get("tool") or "none"
            tres = _run_homelab_tool(tool) if tool != "none" else ""
            reply = str(out.get("reply") or "On it, boss!").strip()
            if tres and tres not in reply:
                reply = f"{reply} · {tres}"
            return {"ok": True, "ai": True, "reply": reply, "mood": out.get("mood") or "happy", "tool": tool}
        except Exception as e:
            return {"ok": False, "ai": True, "reply": f"Radio glitch ({str(e)[:32]})", "mood": "annoyed"}

    low = text.lower()
    tel = snapshot.get("telemetry") or {}
    if audio_b64 and not text:
        return {"ok": True, "ai": False, "mood": "happy", "reply": "Mic works! Drop AI key in Secrets/buddy_ai.json"}
    if re.search(r"gaming|game", low):
        return {"ok": True, "ai": False, "mood": "gaming", "reply": _run_homelab_tool("toggle_gaming")}
    if re.search(r"cinema|movie", low):
        return {"ok": True, "ai": False, "mood": "cinema", "reply": _run_homelab_tool("toggle_cinema")}
    if re.search(r"temp|gpu|hot|status|health", low):
        return {"ok": True, "ai": False, "mood": "working", "reply": f"CPU {int(tel.get('cpu') or 0)}% · GPU {tel.get('gpu_temp') or '--'}°C · {tel.get('svc')}"}
    return {"ok": True, "ai": False, "mood": "happy", "reply": f"Working on {snapshot.get('fg_app','DEMI-GOD')}! Add AI key anytime."}
