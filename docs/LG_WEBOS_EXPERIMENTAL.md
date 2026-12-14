# LG webOS (Experimental) — Local LAN Driver

> **Status:** Experimental. Implemented against the documented LG SSAP / webOS 23–26 spec and verified against local mock TLS/WS servers. Not yet hardware-verified on physical LG panels — community testing on C1–C5 / G1–G5 welcome.

## What Works vs. Samsung-Only

- **Works on LG webOS (Android & iOS apps only):** Direct LAN remote over SSAP + Pointer Input Socket — Power Off, Wake-on-LAN Power On (requires TV MAC), Volume/Mute, HDMI 1–4 input switching, media transport, D-Pad/Back/Home/Menu/Info/`0–9` keys, and C5/G5 `InStart (0413)` menu launcher. Optional Soundbar/Box AV Hub cards still work alongside LG without hijacking LG TV controls.
- **Samsung-only (NOT on LG):** No TV `.tpk` install, no `:47812` browser web UI, no HDR/Game Bar toggles (`avocd`), no OLED panel hours/health counters, no screensaver hold, no Smart Hub tidy.
- **Requires building the phone app:** Android (JDK 17, Android SDK 37, Android 14+) or iOS (Xcode, `xcodegen`, iOS 18+ with your own Bundle ID & Developer Mode) — see [README.md](../README.md#build-and-test).

## Quick Setup on a Physical LG TV (C1–C5 / G1–G5)

1. **On the LG TV:**
   - Enable **LG Connect Apps** (*Settings → General → External Devices / Network → LG Connect Apps*).
   - For **Power On from standby (Wake-on-LAN):** enable **Mobile TV On → Turn on via Wi-Fi** (or Ethernet WoL) and note the TV's **MAC address** + **private LAN IP** (`192.168.x.x` / `10.x` / `172.16–31.x`).
2. **In the PanelPilot Android or iOS app:**
   - Tap the top-right **`Demo · IP`** pill to open Setup.
   - Under Room Modules, tap **`TV Only`** (unless you run an optional LAN AV Hub).
   - Under TV Driver, select **`LG webOS (Experimental)`**.
   - Enter the TV's **LAN IP** (and **MAC** if you want Power On / WoL), then tap **`Pair :3001`**.
   - Accept the pairing prompt on your LG TV within 30s — the app saves `tv_brand`, `tv_ip`, `tv_mac`, `lg_client_key`, and exits Demo Mode in one flow so reconnects stay silent.

## File Map (Zero Samsung Bridge Changes)

Samsung's on-TV bridge (`src/Core/`, `src/Tizen/`, `web/`) is **untouched (0 lines changed)**.

| Role | Android (Kotlin) | iOS (Swift) |
|---|---|---|
| Isolated LG driver | `android/app/src/main/kotlin/dev/thepsychdr/panelpilot/net/LgWebOsClient.kt` | `ios/PanelPilot/LgWebOsClient.swift` |
| `TvBrand` / routing rules | `android/.../net/PanelPilotClient.kt` | `ios/PanelPilot/Models.swift`, `PanelPilotClient.swift` |
| State + key/input routing | `android/.../PanelPilotViewModel.kt` (`runLgAction`) | `ios/PanelPilot/PanelPilotStore.swift` (`runLgAction`) |
| Setup + Remote UI | `android/.../ui/PanelPilotScreen.kt` | `ios/PanelPilot/Views/ContentView.swift` |
| Mock webOS 26 WSS/WS tests | `android/.../test/.../LgWebOsClientTest.kt` | `tests/test_lg_webos_ios.py` |

## webOS 23–26 Protocol Quirks Handled

- **TLS `:3001` primary + `:3000` fallback:** Connects `wss://<ip>:3001/` first (self-signed cert accepted strictly for private LAN IPs via `LanRules.isPrivateLanIp`); falls back to `ws://<ip>:3000/` only on transport failure (older CX/C1/C2).
- **Unsigned 9-permission `PROMPT` manifest:** Omits legacy `signatures` / `signed` (`com.lge.test`) blocks that trigger `403 blacklisted certificate` on webOS 25–26. Requests only: `CONTROL_POWER`, `CONTROL_AUDIO`, `CONTROL_INPUT_TV`, `CONTROL_INPUT_MEDIA_PLAYBACK`, `CONTROL_INPUT_JOYSTICK`, `READ_INPUT_DEVICE_LIST`, `READ_RUNNING_APPS`, `LAUNCH`, `APP_TO_APP`.
- **Explicit `PROMPT` + fail-fast + silent reconnect:** Fires `"Accept the pairing prompt on your LG TV"` on `pairingType: PROMPT`, aborts immediately on `type: "error"`, omits `client-key` on initial pair, and persists `lg_client_key` locally (`MODE_PRIVATE` `0600` prefs on Android; `UserDefaults` on iOS). Both SSAP and pointer sockets keep a 60s idle cache.
- **Power On requires MAC:** LG TVs cannot wake over SSAP; tapping Power On with a blank MAC prompts for the TV MAC instead of sending `turnOff`.

## Supported SSAP & Pointer Endpoints

| Action | Endpoint / Wire Frame |
|---|---|
| Power Off / Wake | `ssap://system/turnOff` · Wake-on-LAN (`sendWakeOnLan`, requires TV MAC) |
| Volume & Mute | `ssap://audio/volumeUp`, `volumeDown`, `setVolume` (`{volume}`), `setMute` (`{mute}`), `getVolume` |
| Inputs / HDMI 1–4 | `ssap://tv/getExternalInputList`, `ssap://tv/switchInput` (`{inputId: "HDMI_1".."HDMI_4"}`) |
| Media transport | `ssap://media.controls/play`, `pause`, `stop`, `rewind`, `fastForward` |
| Nav / D-Pad / `0–9` | `ssap://com.webos.service.networkinput/getPointerInputSocket` → `"type:button\nname:<KEY>\n\n"` (`UP`/`DOWN`/`LEFT`/`RIGHT`/`ENTER`/`BACK`/`HOME`/`MENU`/`INFO`/`MUTE`/`EXIT`/`0`–`9`) |
| C5/G5 `InStart` helper | `ssap://system.launcher/launch` (`id: "com.webos.app.factorywin"`, `irKey: "inStart"`) — opens TV's own `0413` PIN prompt; writes nothing to calibration/NVRAM |

## Local Automated Tests (No Physical TV Needed)

```bash
# Android unit + mock webOS 26 TLS/WS server tests
cd android && ./gradlew testDebugUnitTest assembleDebug

# iOS live Swift driver test against mock webOS 26 TLS/WS server (macOS)
python3 -m unittest tests/test_lg_webos_ios.py -v

# Samsung Tizen bridge security suite (verify 0 regressions)
python3 -m unittest tests/test_security.py -v
```
