# PanelPilot

Zero-root panel hours, Pixel Refresh history, Game Bar toggles, Smart Hub tidy, OLED screensaver care, and a fast native LAN remote for Samsung Tizen TVs — on your browser, Android, and iOS. **No PC server, no Pi, no Docker, no Samsung account, no cloud, no ads, no root.**

<p align="center">
  <img src="docs/screenshots/layouts.png" alt="Four PanelPilot layouts side by side: Unified Room in Liquid Glass, Hardware OLED Deck, Apple Dark Hero Panel Hours, and the live Layouts & Colors tuner" width="860" />
</p>

<p align="center">
  <img src="docs/screenshots/health.png" alt="PanelPilot panel hours, Pixel Refresh history, and SoC telemetry card" width="275" />
  <img src="docs/screenshots/gamebar.png" alt="PanelPilot one-tap Game Mode, HDR10+ Gaming, HGiG, and Peak Brightness controls" width="275" />
  <img src="docs/screenshots/care.png" alt="PanelPilot OLED screensaver work-mode timer and Developer Mode IP switcher" width="275" />
</p>

**Project page & walkthrough:** [thepsychdr.com/panelpilot](https://thepsychdr.com/panelpilot/) · [S95B kdbus write-up](https://thepsychdr.com/s95b-kdbus/)

## What it does

- **Panel health without the Service Menu:** Read panel hours (`ticks / 6` on S95B), short/long Pixel Refresh history, compensation pass/fail, PMIC/MICOM error counters, and SoC temp straight from your phone.
- **One-tap Game Bar & Samsung HDR controls (~40 ms on S95B):** Game Mode, HDR10+ Gaming (Off/Basic/Adv), HGiG, HDMI Black Level, Peak Brightness, Picture Mode, and HDMI 1–4 switching, verified by live TV read-back.
- **8 switchable UI layouts + live color tuner:** Flip live between 8 layouts (Liquid Glass Room view, Hardware OLED Deck, Apple Dark Hero Hours, Samsung One UI, Classic Web Deck, Graphite Mono, Midnight Silver) and tune TV/Bar/Box/Gold accents + card tint right inside the app.
- **Unified Room tab + Modular Quick Setup:** Start strictly **TV Only** with zero clutter, or flip on optional **Soundbar** (with an instant tap-to-jump volume slider, ±1/±5 steps, inputs, and audio relock), **Streaming Box** (transport + HDR output modes), and **Room Heat** modules whenever you want them.
- **Native Android (`android/`) & iOS (`ios/`) apps:** Pure `#000000` OLED black, direct `:8002` D-Pad + SolarCell `DEV MODE 12345` helper, customizable iOS Dynamic Island telemetry slots, and built-in **Demo Mode** so you can try everything before sideloading.
- **OLED screensaver hold + Smart Hub tidy:** Pause the screensaver for 2 or 20 minutes (a 10-second watchdog restores normal behavior on timeout, standby, or exit), and prune TV Plus / uninstalled Smart Hub stubs after downloading a full JSON backup (1-tap restore).
- **Compatibility probe (`GET /probe`):** Strictly read-only report of what your TV exposes. Strips IPs, MACs, and serials automatically.

## Strict zero-root & 403 safety lock

PanelPilot requests a single Tizen privilege (`internet`), spawns zero external processes, and blocks calibration, white balance, NVRAM, panel timing, reset, and factory calls with **HTTP 403** behind a closed 29-method allowlist ([SAFETY.md](SAFETY.md)). There is no setting or flag to unlock them.

## Tested on

Samsung S95B (Tizen 6.5).

**S90C / S95C / S90D / S95D / S95F owners:** open `http://<your-tv-ip>:47812/probe` and open an issue with the JSON so we can build a real Tizen 7–9 compatibility table. It reads and changes nothing.

## Install on TV (sign with your own Samsung developer cert)

Nothing about the author's certificate is needed or shipped.

1. **Enable TV Developer Mode:** Open **Apps → Settings gear (App Settings)**, enter `12345`, switch Developer Mode on, enter your PC's LAN IP (not the TV's own IP), click OK, and cold-reboot the TV (hold Power on the physical remote ~5s until the Samsung logo, or unplug/replug).
   - **SolarCell / no-numpad remote tip:** Samsung's on-screen `123` picker often won't trigger Developer Mode. Plug in any USB keyboard and type `12345` inside **Apps → Settings gear (App Settings)**, or use PanelPilot's Android/iOS Setup dialog → **DEV MODE 12345** (pairs `:8002` once with a 30s Allow wait, saves the token, and sends `1-2-3-4-5` cleanly). Keep TV *Settings → General & Privacy → External Device Manager → Device Connection Manager → Access Notification* on **First Time Only** so Allow never repeats.
2. **Certificate & connect:** Install Tizen Studio with the TV extensions, create a Samsung certificate profile in Certificate Manager (including your TV's DUID), then run `sdb connect <tv-ip>` and `sdb devices`.
3. **Build, re-sign & install:**
   ```zsh
   dotnet build src/Tizen/PanelPilot.Tizen.csproj -c Release
   tizen package -t tpk -s <your-profile> -- src/Tizen/bin/Release/tizen80/dev.thepsychdr.panelpilot-1.0.0.tpk
   tizen install -n dev.thepsychdr.panelpilot-1.0.0.tpk -t <tv-serial>
   ```
4. **Pair:** Open `http://<tv-ip>:47812/` in your phone browser (or enter your TV's LAN IP in the Android/iOS app) and tap **Pair this phone** within 10 minutes. Give the TV a fixed IP via DHCP reservation in your router.

## Undo

- **Smart Hub:** tap **Restore** using the JSON backup saved before tidying.
- **Developer IP:** tap **Restore previous**.
- **Screensaver:** tap **Normal** (or wait — the watchdog restores it automatically).
- **Remove completely:** `tizen uninstall -p dev.thepsychdr.panelpilot`.

## Build & test

### Tizen service + 69-test TCP security suite
```zsh
python tools/build_web.py          # bundles web/ into src/res/web/ (gzipped, under 12 KB)
python -m pytest tests -v          # 69 live adversarial HTTP/TCP security tests (no TV needed)
bash tools/leakcheck.sh            # checks repo & history for personal handles/addresses/keys
```

### Native Android app (`android/`)
Kotlin + Jetpack Compose (`dev.thepsychdr.panelpilot`, `minSdk 34`, `targetSdk 37`):
```zsh
cd android
./gradlew testDebugUnitTest        # unit tests (LAN IP/URL rules, WS token extraction, layouts)
./gradlew assembleRelease          # builds the Android APK
```

### Native iOS app (`ios/`)
Single-target SwiftUI app (`dev.thepsychdr.panelpilot`, iOS 18+, zero third-party dependencies):
```zsh
cd ios
xcodegen generate
xcodebuild -project PanelPilot.xcodeproj -scheme PanelPilot -configuration Debug \
  -destination "id=<your-iphone-udid>" DEVELOPMENT_TEAM=<YOUR_TEAM_ID> -allowProvisioningUpdates build
```

## Repo layout

```
src/Config.cs            app ID, version, limits (single source of truth)
src/tizen-manifest.xml   Tizen package manifest (single internet privilege)
src/Core/                portable HTTP server, validators, 29-method allowlist, /probe
src/Tizen/               TV backend (GDBus/kdbus, vconf, sysfs) and service entry point
web/                     <12 KB gzipped phone web dashboard
android/                 native Kotlin + Jetpack Compose companion app
ios/                     native SwiftUI companion app (project.yml via XcodeGen)
tests/                   test host + 69 adversarial TCP security tests
tools/                   web bundler and leakcheck script
```

## Support & device requests

PanelPilot is free and open source forever — no nags, no accounts, no locked tiers. If it replaced SmartThings for you or saved you a trip into the Service Menu, you can leave an optional tip on Ko-fi: https://ko-fi.com/thepsychdr

Want a Quick Setup module for your soundbar, AVR, or streaming box? Open a GitHub issue and drop the device model.
