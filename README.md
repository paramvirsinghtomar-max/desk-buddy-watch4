# Desk Buddy for Galaxy Watch 4 (Rust + Wear OS)

A lightweight, **zero-WebView**, pure **Rust** pixel-art desk companion built for a docked Samsung Galaxy Watch 4 (`450×450` Super AMOLED).

Inspired by `@itsrillo`'s Car Thing coworker ("Thingy") and watchOS depth-effect faces, redesigned from scratch for a circular AMOLED screen with **true 3-layer depth occlusion** — the clock and incoming **Windows 11 PC notifications** (Claude, Antigravity, WhatsApp, Discord, Mail, Phone Link) slide up **physically behind** the character's messy hair and studio headphones while he glances up startled.

---

## Highlights

- **100% Pure Zero-Dependency Rust Pixel Engine (`desk_buddy_rs`):**
  - Zero crates in `Cargo.toml` — compiles to **both** native Android ARMv7 (`libdesk_buddy_rs.so`, ~205 KB) via `AndroidBitmap_lockPixels` (`libjnigraphics.so`) **and** WebAssembly (`desk_buddy_rs.wasm`, ~13 KB) for browser previews.
  - Renders dual `128×128` RGBA framebuffers (`BG` room + `FG` transparent alpha cutout) at 15 FPS, upscaled nearest-neighbor to `450×450` with zero blur and ~6 MB total RAM (no Chromium/WebView — Wear OS strips Android System WebView!).
- **True 3-Layer Depth Occlusion:**
  - Layer 1 (Rust `BG`): Dark AMOLED studio wall, 4-pane live weather window (`day` / `dusk` / `night` / `rain`), floating shelf, warm radial lamp glow, celebration confetti.
  - Layer 2 (Android Canvas Vector): Crisp Depth Clock + incoming notification cards.
  - Layer 3 (Rust `FG`, premultiplied alpha): Outlined pixel dev character, glowing headphones, live monitor + lamp rim lighting, RGB keyboard, mini PC tower, steaming coffee mug, and articulated architect desk lamp.
- **Live Windows 11 PC Nervous System:**
  - **Real-Time Keyboard Sync:** Win32 `GetAsyncKeyState` cadence pulse (zero keylogging — only detects burst rate) makes his hands hammer the RGB keyboard with flying sparks when you type.
  - **Live Windows 11 Toast Bridge:** Watches `%LOCALAPPDATA%\Microsoft\Windows\Notifications\wpndatabase.db` read-only (`0.8s` poll on `-wal` mtime) — Claude, Antigravity, WhatsApp, Discord, Chrome, and Mail notifications pop behind his head with native Watch haptics.
  - **AI Agent "Waiting for You" Badge:** Detects when Claude or Antigravity asks a question / waits for approval and floats a pulsing `!` orb above his monitor + pulsing card until you respond.
  - **Live PC Media (SMTC) + Tap Monitor to Play/Pause:** Reads Windows Global Media Controls (YouTube, Spotify, Navidrome, VLC) — puts on purple headphones with bouncing EQ bars & floating music notes; tap his pixel monitor to play/pause.
  - **Watch 4 Rotary / Touch Bezel → Live PC Master Volume:** Slide around the Watch 4 bezel to adjust Windows 11 master volume (`pycaw` CoreAudio) with a crisp Volume HUD bar (or scrub Pomodoro timer minutes on View 1).
- **Dock-to-Wake Auto-Launch:** `ACTION_POWER_CONNECTED` BroadcastReceiver launches Desk Buddy automatically the moment you place the Watch 4 on its magnetic desk charger.
- **Built-In Focus & Coffee Break Pomodoro Timer:** Swipe left or tap `⏱ FOCUS` for a `25:00` Focus / `05:00` Coffee Break timer with a Rust-rendered coding terminal and animated vintage brass coffee grinder.
- **Plug-and-Play Voice AI:** Hold anywhere on the watch screen to record via Watch 4's built-in mic (`AudioRecord` WAV) and query your homelab / LLM (drop a Gemini, OpenAI, or Groq key into `buddy_ai.json`).

---

## Architecture

```mermaid
flowchart LR
    PC["Windows 11 PC Bridge\n(Python: wpndatabase.db · SMTC · pycaw · Win32)"]
    HTTP["Local LAN HTTP API\n/api/watch_buddy · /api/buddy/typing · /api/buddy/media"]
    APK["Wear OS Native APK\n(MainActivity · BuddyView · PowerDockReceiver · NotificationListener)"]
    JNI["Zero-Copy JNI\n(AndroidBitmap_lockPixels / libjnigraphics)"]
    RUST["Pure Rust Engine\n(libdesk_buddy_rs.so · armv7-linux-androideabi)"]

    PC --> HTTP
    HTTP <--> APK
    APK --> JNI
    JNI --> RUST
    RUST -->|"128x128 BG + FG RGBA"| APK
```

---

## Project Layout

```text
DeskBuddyWatch4/
├── rust/                  # Zero-dependency Rust 128x128 pixel engine (Android ARMv7 JNI + WASM)
│   ├── Cargo.toml
│   ├── src/lib.rs
│   ├── build_android.ps1  # Cross-compiles libdesk_buddy_rs.so (armv7-linux-androideabi)
│   └── build_wasm.ps1     # Compiles 13 KB desk_buddy_rs.wasm
├── wearos/                # Zero-Gradle, zero-WebView Wear OS APK source (JDK 17 + Android SDK)
│   ├── AndroidManifest.xml
│   ├── src/com/demigod/watchbuddy/
│   │   ├── MainActivity.java
│   │   ├── BuddyView.java
│   │   ├── BuddyEngine.java           # 28-line pure Rust JNI bridge
│   │   ├── BuddyNotificationService.java
│   │   └── PowerDockReceiver.java     # Dock-to-Wake on charger connect
│   ├── build_apk.ps1
│   └── install_to_watch4.ps1
└── windows-bridge/        # Windows 11 companion module + plug-and-play AI config template
    ├── watch_buddy.py
    └── buddy_ai.example.json
```

---

## Building & Installing on Galaxy Watch 4

1. **Prerequisites:** Rust (`rustup target add armv7-linux-androideabi wasm32-unknown-unknown`), Android SDK (`android-34`, `build-tools;34.0.0`, `ndk;28.2`), JDK 17, and `adb`.
2. **Set your PC LAN IP** in `wearos/src/com/demigod/watchbuddy/MainActivity.java` (`BASE_PRIMARY`).
3. **Compile Rust + Build Signed APK:**
   ```powershell
   .\rust\build_android.ps1
   .\wearos\build_apk.ps1
   ```
4. **Pair & Sideload over Wireless Debugging (Watch 4):**
   ```powershell
   adb pair WATCH_IP:PAIR_PORT 6_DIGIT_CODE
   .\wearos\install_to_watch4.ps1 -WatchAddr "WATCH_IP:CONNECT_PORT"
   ```
   The install script automatically grants Wear OS Notification Listener access and `SYSTEM_ALERT_WINDOW` (`appops`) for Dock-to-Wake auto-launch.

---

## License

MIT
