# PanelPilot

Panel hours, Pixel Refresh history, Game Bar toggles, Smart Hub tidy, OLED screensaver care, and a local phone remote for Samsung Tizen TVs. It runs on the TV as a small background service on port `47812`, with a built-in web UI (<12 KB) and native Android and iOS apps. No PC, no Pi, no Docker, no account, no cloud, no root.

<p align="center">
  <img src="docs/screenshots/layouts.png" alt="Four PanelPilot layouts side by side: Room view, hardware OLED deck, hero panel hours, and the Layouts & Colors tuner" width="860" />
</p>

<p align="center">
  <img src="docs/screenshots/health.png" alt="PanelPilot panel hours, Pixel Refresh history, and SoC telemetry card" width="275" />
  <img src="docs/screenshots/gamebar.png" alt="PanelPilot one-tap Game Mode, HDR10+ Gaming, HGiG, and Peak Brightness controls" width="275" />
  <img src="docs/screenshots/care.png" alt="PanelPilot OLED screensaver work-mode timer and Developer Mode IP switcher" width="275" />
</p>

**Project page:** [thepsychdr.com/panelpilot](https://thepsychdr.com/panelpilot/) · [S95B kdbus write-up](https://thepsychdr.com/s95b-kdbus/)

## What it does

- **Panel health.** Panel hours (`ticks / 6` on S95B), short/long Pixel Refresh history, compensation pass/fail, PMIC/MICOM error counters, and SoC temperature without opening the Service Menu.
- **Game Bar & picture toggles.** Game Mode, HDR10+ Gaming (Off/Basic/Adv), HGiG, HDMI Black Level, Peak Brightness, Picture Mode, and HDMI 1–4 switching. Every write reads back from the TV to confirm what applied (~40 ms on S95B).
- **Native Android (`android/`) and iOS (`ios/`) apps.** Pure `#000000` OLED black, direct `:8002` D-Pad + SolarCell `DEV MODE 12345` helper, 8 switchable layouts, live per-device color tuner, tap-to-jump volume slider, customizable iOS Dynamic Island telemetry slots, and an offline Demo Mode.
- **Modular Quick Setup.** Keep the Room tab strictly **TV Only**, or toggle on optional Soundbar, Streaming Box, and hub climate cards if you use them.
- **OLED screensaver work mode.** Pause the screensaver for 2 or 20 minutes while working. A 10-second watchdog puts the default back on timeout, standby, or app stop.
- **Smart Hub tidy + Dev Mode IP.** Hide home recommendations and prune TV Plus / uninstalled web stubs after saving a JSON backup (one-tap restore). Switch Developer Mode IP with one-tap restore.
- **Compatibility probe.** `GET /probe` is a read-only report of what your TV exposes. It strips IP addresses, MAC addresses, and serials automatically.

## What it will never do

PanelPilot cannot touch calibration, white balance, NVRAM, panel timing, reset, or factory calls. Those return **HTTP 403** behind a closed 29-method allowlist and there is no setting to unlock them. Single Tizen privilege (`internet`), zero external processes, zero root. Full list in [SAFETY.md](SAFETY.md).

## Tested on

Samsung S95B (Tizen 6.5).

S90C, S95C, S90D, S95D, and S95F owners: open `http://<your-tv-ip>:47812/probe` and open an issue with the JSON. It reads and changes nothing.

## Install

You sign the TV package with your own Samsung developer certificate. Nothing about the author's certificate is needed or shipped.

1. **TV Developer Mode:** Open **Apps → Settings gear (App Settings)**, enter `12345`, switch Developer Mode on, enter your PC's LAN IP (not the TV's own IP), click OK, and cold-reboot the TV (hold Power on the physical remote ~5s until the Samsung logo, or unplug/replug).
   - *SolarCell / no-numpad remote:* the on-screen `123` picker often won't trigger Developer Mode. Plug in any USB keyboard and type `12345` inside **Apps → Settings gear (App Settings)**, or use the Android/iOS Setup dialog → **DEV MODE 12345** (pairs `:8002` once with a 30s Allow wait, saves the token, and sends `1-2-3-4-5`). Keep TV *Settings → General & Privacy → External Device Manager → Device Connection Manager → Access Notification* on **First Time Only**.
2. **Certificate & connect:** Install Tizen Studio with the TV extensions, create a Samsung certificate profile in Certificate Manager (including your TV's DUID), then run `sdb connect <tv-ip>` and `sdb devices`.
3. **Build, re-sign & install:**
   ```zsh
   dotnet build src/Tizen/PanelPilot.Tizen.csproj -c Release
   tizen package -t tpk -s <your-profile> -- src/Tizen/bin/Release/tizen80/dev.thepsychdr.panelpilot-1.0.0.tpk
   tizen install -n dev.thepsychdr.panelpilot-1.0.0.tpk -t <tv-serial>
   ```
4. **Pair:** Open `http://<tv-ip>:47812/` on your phone (or enter your TV's LAN IP in the Android/iOS app) and tap **Pair this phone** within 10 minutes. Give the TV a fixed IP via DHCP reservation in your router.

## Undo

- Smart Hub: tap **Restore** using the saved JSON backup.
- Developer IP: tap **Restore previous**.
- Screensaver: tap **Normal** (or let the watchdog restore it).
- Everything: `tizen uninstall -p dev.thepsychdr.panelpilot`.

## Build and test

### Tizen service & security suite
```zsh
python tools/build_web.py          # bundles web/ into src/res/web/ (gzipped, under 12 KB)
python -m pytest tests -v          # 69 live adversarial TCP tests against an in-memory TV
bash tools/leakcheck.sh            # checks repo & history for handles, addresses, keys
```

### Android app (`android/`)
Kotlin + Jetpack Compose (`dev.thepsychdr.panelpilot`, `minSdk 34`, `targetSdk 37`):
```zsh
cd android
./gradlew testDebugUnitTest
./gradlew assembleRelease
```

### iOS app (`ios/`)
Single-target SwiftUI app (`dev.thepsychdr.panelpilot`, iOS 18+, zero third-party dependencies):
```zsh
cd ios
xcodegen generate
xcodebuild -project PanelPilot.xcodeproj -scheme PanelPilot -configuration Debug \
  -destination "id=<your-iphone-udid>" DEVELOPMENT_TEAM=<YOUR_TEAM_ID> -allowProvisioningUpdates build
```

## Layout

```
src/Config.cs            app ID, version, limits
src/tizen-manifest.xml   Tizen package manifest (single internet privilege)
src/Core/                portable HTTP server, validators, 29-method allowlist, /probe
src/Tizen/               TV backend (GDBus/kdbus, vconf, sysfs) and service entry point
web/                     <12 KB gzipped phone web dashboard
android/                 native Kotlin + Jetpack Compose app
ios/                     native SwiftUI app (project.yml via XcodeGen)
tests/                   test host + 69 adversarial TCP security tests
tools/                   web bundler and leakcheck script
```

## Support

Free and open source. If it was useful, optional tips go to https://ko-fi.com/thepsychdr. If you want a Quick Setup module for another soundbar, AVR, or streaming box, open a GitHub issue.
