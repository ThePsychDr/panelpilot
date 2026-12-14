# PanelPilot

A fast local phone remote, HDR/Game Bar controller, and OLED health tool for Samsung Tizen TVs — with modular Soundbar and Streaming Box cards built in so you can run your whole living-room setup from one screen instead of fighting Samsung's laggy menus or SmartThings. The TV side runs directly on Tizen (port `47812`) with a `<12 KB` web UI plus native Android and iOS apps: no PC server, no Samsung account, and no root needed for TV control (and optional Soundbar + Streaming Box cards connect if you run a local LAN hub).

<p align="center">
  <img src="docs/screenshots/room.png" alt="PanelPilot Room tab on iPhone showing Box to TV to Soundbar signal chain, HDR and Modes, Movie mode, Soundbar volume and inputs, and Streaming Box transport" width="200">
  <img src="docs/screenshots/gamebar.png" alt="PanelPilot Picture tab on iPhone showing HDMI 1-4, Game Mode, HDR10+ Gaming, HGiG, HDMI Black Level, Peak Brightness, Picture Mode, and OLED Screensaver hold" width="200">
  <img src="docs/screenshots/remote.png" alt="PanelPilot Remote tab on iPhone showing Samsung :8002 Power, Menus, Dev Mode 12345 helper, Volume and Playback, and D-Pad navigation" width="200">
  <img src="docs/screenshots/health.png" alt="PanelPilot Health tab on iPhone showing No-Root AVOC On-Screen Signal, OLED Panel Diagnostics, Smart Hub Tidy backup and restore, Developer Mode IP, and Compatibility Probe" width="200">
</p>

## Why it feels fast (how it talks to the TV)

Instead of routing through SmartThings cloud servers or crawling through Tizen's on-screen OSD, PanelPilot talks straight to Samsung's local `org.tizen.tv.avoc.AvOutputControl` daemon over Tizen 6.5 `kdbus` via `libgio-2.0` from an unrooted Public `.tpk` holding only the `internet` privilege — paired with `libvconf` (Smart Hub / Developer Mode IP), `/sys` + `/proc` (SoC temperature), and Samsung's local `:8002` WebSocket for instant remote keys.

Technical write-up on the `avocd` / `kdbus` side: [thepsychdr.com/s95b-kdbus/](https://thepsychdr.com/s95b-kdbus/) · Project page: [thepsychdr.com/panelpilot/](https://thepsychdr.com/panelpilot/)

## What you get

- **Full TV remote + whole-room chain (`android/`, `ios/`):** Direct Samsung `:8002` Power, Volume, Mute, playback controls, D-Pad, `Back / Home / Exit / Source`, `HDMI 1–4` switching, and a `DEV MODE 12345` helper for SolarCell remotes without a numpad. Works strictly **TV Only** out of the box with no extra server, or toggle on the optional **Soundbar** (volume slider, inputs, mute/power) and **Streaming Box** (playback, nav, HDR mode) cards with a local LAN AV hub (`GET /state` + `POST /act`) so your whole `Box → TV → Bar` chain sits on one screen. Includes an offline Demo Mode.
- **Instant HDR & Game Bar toggles (`:47812`):** Flip Game Mode, HDR10+ Gaming (`Off / Basic / Adv`), HGiG, HDMI Black Level, Peak Brightness, and Picture Mode over LAN. Every write reads back from the TV to confirm what actually applied.
- **OLED panel health without the Service Menu:** Panel hours (`ticks / 6` on S95B), short and long Pixel Refresh counts, compensation pass/fail, PMIC/MICOM error counters, screensaver runs, and SoC temperature.
- **OLED screensaver pause for desktop use:** Pause the screensaver for 2 or 20 minutes (1–60 min supported) while using the TV as a monitor. A 10-second watchdog restores the default on timeout, standby, app exit, or next boot after an interruption.
- **Smart Hub cleanup & Dev Mode IP:** Hide the home recommendation row and prune TV Plus or uninstalled web stubs while leaving HDMI inputs alone (saves a JSON backup first so you can restore it later), plus a Developer Mode IP switcher with read-back (and a restore-previous button in the web UI).
- **Zero-install TV web UI (`<12 KB`):** Don't want to compile a phone app? Open `http://<tv-ip>:47812/` in any browser on your LAN (works with iPhone Add to Home Screen) for all HDR/Game Bar toggles, panel health, screensaver pause, and Smart Hub cleanup.
- **Read-only compatibility probe:** `GET /probe` reports what your TV exposes and strips IP addresses, MAC addresses, and serial-looking strings before returning JSON.
- **LG webOS (Experimental) local LAN driver (`android/`, `ios/`):** Optional isolated SSAP driver (`TV Driver → LG webOS (Experimental)`) using `wss://:3001` (webOS 23–26) with `ws://:3000` fallback, unsigned `PROMPT` pairing + saved `client-key`, volume/HDMI/pointer-socket keys, and a C5/G5 `InStart` helper. Zero changes to the Samsung Tizen `.tpk` — see [docs/LG_WEBOS_EXPERIMENTAL.md](docs/LG_WEBOS_EXPERIMENTAL.md) for protocol quirks, file map, and testing.

## Safety limits

Samsung's `avocd` daemon puts calibration, white balance, and NVRAM writes on the same bus as ordinary picture settings. PanelPilot hardcodes a closed 29-method allowlist covering only standard user-menu settings and rejects everything else (calibration, white balance, NVRAM, ANAPEAK, panel timing, reset, service, factory calls) with **HTTP 403**. There is no flag or setting to unlock them.

The TV service requests only one Tizen privilege (`internet`), spawns no external processes, and has no root, firmware update, or reboot path. Requests are limited to RFC 1918 LAN IPv4 subnets and loopback, require an IPv4-literal `Host` header and matching `Origin` (blocking DNS rebinding and CSRF, with no CORS headers), require a 128-bit paired token on writes, and cap writes at 20/min. Full details are in [SAFETY.md](SAFETY.md).

## Tested hardware & Tizen 7–9 `/probe`

Verified on **Samsung S95B (Tizen 6.5)**. The `.tpk` targets the Tizen 6.5 API so it can install forward onto newer models, though exact setter names and panel-hour scaling on Tizen 7–9 still need real-hardware checks.

If you install the `.tpk` on an **S90C, S95C, S90D, S95D, or S95F**, open `http://<your-tv-ip>:47812/probe` in a browser on your LAN and open an issue with the JSON output. `/probe` is read-only and changes nothing on the TV.

## Install (Samsung Tizen TV)

You build and sign the `.tpk` with your own Samsung developer certificate in Tizen Studio; mine is not needed or shipped. **Prerequisites:** `.NET 8 SDK`, Tizen Studio with **TV Extensions** and **Samsung Certificate Extension** installed.

1. **Enable TV Developer Mode:** Open **Apps → Settings gear (App Settings)**, enter `12345`, toggle Developer Mode on, enter your PC's LAN IP (not the TV's IP), click OK, and cold-reboot the TV (hold Power on the physical remote ~5 seconds until the Samsung logo, or unplug/replug).
   - *SolarCell / no-numpad remote:* Samsung's virtual on-screen `123` picker often fails to open Developer Mode. Plug in any USB keyboard and type `12345` in **Apps → App Settings**, or use the Android/iOS app's **DEV MODE 12345** helper (pairs `:8002` once with a 30s Allow wait, saves the token, and sends `1-2-3-4-5`). Keep *Settings → General & Privacy → External Device Manager → Device Connection Manager → Access Notification* on **First Time Only** so Allow does not repeat.
2. **Connect SDB & create a Samsung certificate:** Connect first so Tizen Studio Certificate Manager auto-detects your TV's DUID, then create a Samsung TV certificate profile:
   ```bash
   sdb connect <tv-ip>
   sdb devices                    # note <tv-serial>, e.g. <tv-ip>:26101
   ```
3. **Build, re-sign, install, and start the service:** (`dotnet build` outputs under `tizen80/` while `src/tizen-manifest.xml` targets `api-version="6.5"` for S95B+ compatibility; `src/res/web/index.html.gz` is already prebuilt in the repo.)
   ```bash
   dotnet build src/Tizen/PanelPilot.Tizen.csproj -c Release
   tizen package -t tpk -s <your-profile> -- src/Tizen/bin/Release/tizen80/dev.thepsychdr.panelpilot-1.1.0.tpk
   tizen install -n dev.thepsychdr.panelpilot-1.1.0.tpk -t <tv-serial> -- src/Tizen/bin/Release/tizen80
   tizen run -p dev.thepsychdr.panelpilot -t <tv-serial>
   ```
   - PanelPilot is a headless background service (`nodisplay="true"`), so **no icon appears in Samsung Apps**. Start it immediately with `tizen run` above (or `sdb shell app_launcher -s dev.thepsychdr.panelpilot`, or cold-reboot the TV for `on-boot="true"`).
4. **Pair your phone:** Within 10 minutes of service launch, open `http://<tv-ip>:47812/` in a browser and tap **Pair this phone**, or open the Android/iOS app → tap the top-right **`Demo · IP`** pill → switch **Demo Mode** off (pick **TV Only** unless you run an optional LAN AV Hub) → enter TV LAN IP (+ MAC for Wake-on-LAN) → tap **Connect** / **Pair**.

## Pairing

For 10 minutes after the service starts, the first device to tap **Pair this phone** receives a 128-bit token and locks pairing. Reading status, panel hours, and `/probe` works without pairing; every write requires `X-Bridge-Token`. To add a second phone, tap **Add another device** on the paired phone (the token passes in the URL fragment `#t=`, never a query string). If you lose all paired devices, uninstall and reinstall the `.tpk`.

## Undo

- **Smart Hub:** Restore from the JSON backup you saved before cleaning.
- **Developer Mode IP:** Restore the previous IP in the web UI (or enter your old IP / `127.0.0.1`).
- **Screensaver:** Switch back to normal in the UI, or let the 10-second watchdog restore it automatically.
- **Uninstall completely:** `tizen uninstall -p dev.thepsychdr.panelpilot`

## Limits

- The TV-hosted web UI runs over plain `http://` on your LAN, so use it on a network you trust. iPhone Add to Home Screen works; Android browsers may create a normal shortcut instead of a standalone web app.
- Panel hours currently assume `ticks / 6`, calibrated on an S95B. Other Samsung panels may use a different divisor; `/probe` includes the raw tick count so it can be checked.
- Only verified on Tizen 6.5 (S95B) so far. Newer Tizen versions may restrict `avocd` or specific `vconf` keys.

## Build and test

```bash
python3 tools/build_web.py            # optional: rebuilds prebuilt src/res/web/index.html.gz (<12 KB gzipped) after editing web/
python3 tests/test_security.py        # HTTP/LAN security and allowlist suite against a mock TV backend
```

### Android app (`android/`)

Kotlin + Jetpack Compose. **Prerequisites:** **JDK 17**, **Android SDK Platform 37** (`compileSdk = 37`), phone running **Android 14+** (`minSdk = 34`):

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
# (assembleRelease builds an unsigned APK; sign it with your own keystore if you want a release build.)
```

### iOS app (`ios/`)

SwiftUI (zero third-party dependencies). **Prerequisites:** **Xcode** on macOS, `brew install xcodegen`, iPhone running **iOS 18+** with **Developer Mode** enabled (*Settings → Privacy & Security → Developer Mode*). You can sideload with a free Apple ID (7-day re-sign) or skip Xcode on Samsung and use the TV's built-in web UI via Safari's Add to Home Screen:

```bash
cd ios
xcodegen generate
open PanelPilot.xcodeproj
# In Signing & Capabilities: select your Apple Development team, change Bundle Identifier
# from dev.thepsychdr.panelpilot to your own unique reverse-DNS ID, then build & run on iPhone.
```

## Layout

- `src/Tizen/` — Tizen 6.5 `.NET` TV service (`avocd` over `kdbus`, `libvconf`, `/sys` + `/proc`, LAN HTTP server, 29-method allowlist)
- `web/` — Single-bundle web UI (`<12 KB` gzipped, served from the TV)
- `android/` — Native Android remote & OLED control app (Kotlin / Jetpack Compose; includes isolated `net/LgWebOsClient.kt`)
- `ios/` — Native iOS remote & OLED control app (SwiftUI; includes isolated `LgWebOsClient.swift`)
- `tests/` — LAN security, pairing, rate-limit, allowlist, and mock LG webOS 26 tests
- `docs/LG_WEBOS_EXPERIMENTAL.md` — Compact file map, webOS 23–26 protocol quirks, and test guide for the experimental LG driver
- `SAFETY.md` — Full allowlist, blocked methods, and network boundaries

## Support

Free and source-available. If it made your Samsung TV faster to live with or saved you a trip into the Service Menu, optional tips go to https://ko-fi.com/thepsychdr.
