# PanelPilot

Panel hours, game settings and OLED care for your Samsung TV, from your phone. It runs on the TV as a small background app and serves its own dashboard — or pairs with the included native Android companion app. No PC, no Pi, no Docker, no account, no cloud.

**Project overview & live feature guide:** https://thepsychdr.com/panelpilot/

- **Panel health.** Panel hours, Pixel Refresh history, compensation results and panel error counters, without opening the Service Menu.
- **Game bar.** Game Mode, HDR10+ Gaming, HGiG, Peak Brightness and picture mode in one tap. The TV changes immediately and the dashboard shows what the TV reports back.
- **OLED screensaver work mode.** Pause the screensaver for 2 or 20 minutes while you work. A 10-second watchdog puts the default back when the timer ends, when the TV goes to standby, and when the app stops.
- **Developer-mode IP switcher.** Change the IP your TV accepts app installs from, with a one-tap restore of the previous value.
- **Smart Hub tidy.** Hide the home recommendation row. Your current Smart Hub settings download to your phone as a JSON file first, and one tap restores them.
- **Compatibility probe.** `GET /probe` is a read-only report of which features your TV model supports. It contains no IP address, MAC address or serial number.

## What it will never do

This app cannot change calibration, white balance, NVRAM or panel timing. Those calls return 403 and there is no setting to turn them on.

There is no root, no firmware access and no restart feature. Details and the exact list of allowed calls are in [SAFETY.md](SAFETY.md).

## Tested on

Samsung S95B, Tizen 6.5.

S90C, S95C, S90D, S95D and S95F owners: open `http://<your-tv-ip>:47812/probe` and send me the result. It reads and changes nothing.

## Install

You sign the app with your own Samsung developer certificate. Nothing about the author's certificate is needed or shipped.

1. **TV:** Apps panel, press `12345`, switch Developer Mode on, enter your PC's IP, restart the TV.
2. **PC:** install Tizen Studio with the TV extensions and create a Samsung certificate profile in Certificate Manager (it includes your TV's DUID). This is the only hard step. Keep the profile; it works for any app you sideload.
3. **Connect:** `sdb connect <tv-ip>`, then `sdb devices`.
4. **Build:**
   ```
   dotnet build src/Tizen/PanelPilot.Tizen.csproj -c Release
   ```
   This produces `src/Tizen/bin/Release/tizen80/dev.thepsychdr.panelpilot-1.0.0.tpk`. Re-sign it with your own profile:
   ```
   tizen package -t tpk -s <your-profile> -- src/Tizen/bin/Release/tizen80/dev.thepsychdr.panelpilot-1.0.0.tpk
   ```
5. **Install:**
   ```
   tizen install -n dev.thepsychdr.panelpilot-1.0.0.tpk -t <tv-serial>
   ```
6. **Open** `http://<tv-ip>:47812/` on your phone, tap **Pair this phone**, then Add to Home Screen.

Give the TV a fixed IP (a DHCP reservation in your router). The home-screen icon points at that address.

## Pairing

For 10 minutes after the app starts, the first phone to open the dashboard and tap **Pair this phone** gets a random 128-bit token. The app stores it in its data folder and locks pairing. Reading (panel hours, status, probe) works without pairing. Every change needs the token.

To add a second device, tap **Add another device** on the paired phone and open the link on the new one. The token travels in the URL fragment (`#t=...`), never in a query string. If you lose all paired devices, uninstall and reinstall the app.

## Undo

- Smart Hub: **Restore from JSON** with the backup file the dashboard saved.
- Developer IP: **Restore previous**.
- Screensaver: **Back to normal**, or wait; it restores itself.
- Everything: `tizen uninstall -p dev.thepsychdr.panelpilot`.

## Limits

- The dashboard is plain `http://` on your LAN. Browsers treat that as an insecure context, so there is no offline mode and Android may add a shortcut instead of a full install. iPhone Add to Home Screen works.
- Panel hours are `ticks / 6`, calibrated on the S95B. Other models may count differently; the probe reports the raw value.
- Tested on Tizen 6.5 only. The app is built against the Tizen 6.5 API so it can install forward onto newer TVs, but that is unverified until a probe from those models exists.

## Build and test

```
python tools/build_web.py          # bundles web/ into src/res/web/ (gzipped, under 12 KB)
python -m pytest tests -v          # live security suite
bash tools/leakcheck.sh            # fails on personal handles, addresses, signing files
```

The security suite builds `tests/PanelPilot.TestHost`, starts the real HTTP server with an in-memory TV on `127.0.0.1`, and sends raw adversarial HTTP at it. It needs the .NET SDK (8 or newer), Python 3 and pytest. It never touches a real TV.

## Native Android companion (`android/`)

An optional native Kotlin + Jetpack Compose companion app (`dev.thepsychdr.panelpilot`, `minSdk 34`, `targetSdk 37`) is included in `android/`. It talks directly to the same LAN bridge on port `47812`, splits controls cleanly into **Control Deck** and **Health & Hub**, and ships with a built-in **Demo Mode** so you can explore the full UI before sideloading onto your TV.

```
cd android
./gradlew testDebugUnitTest        # unit tests (LAN IP & URL validation, model logic)
./gradlew assembleRelease          # builds the Android companion APK
```

## Layout

```
src/Config.cs            app ID, version, limits (single source of truth)
src/tizen-manifest.xml   Tizen package manifest
src/Core/                portable server, validators, allowlist, probe (no Tizen dependencies)
src/Tizen/               the TV backend (GDBus, vconf, sysfs) and the service entry point
web/                     dashboard source; tools/build_web.py bundles it
android/                 native Kotlin + Jetpack Compose Android companion app
tests/                   test host + live security suite (69 adversarial TCP tests)
tools/                   web bundler, leak check
```

## Support

Free forever. No nags, no accounts. If it saved you a Service Menu trip, support helps fund Tizen 7-9 testing and the native Android/iOS companion app: https://ko-fi.com/thepsychdr
