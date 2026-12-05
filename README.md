# PanelPilot

Zero-root panel hours, Pixel Refresh history, Game Bar toggles, Smart Hub tidy, and OLED screensaver care for Samsung Tizen TVs — straight from your phone browser or native Android companion. **No PC, no Pi, no Docker, no account, no root.**

<p align="center">
  <img src="docs/screenshots/health.png" alt="PanelPilot panel hours, Pixel Refresh history, and SoC telemetry card" width="280" />
  <img src="docs/screenshots/gamebar.png" alt="PanelPilot one-tap Game Mode, HDR10+ Gaming, HGiG, and Peak Brightness controls" width="280" />
  <img src="docs/screenshots/care.png" alt="PanelPilot OLED screensaver work-mode timer and Developer Mode IP switcher" width="280" />
</p>

**Live feature guide & architecture:** [thepsychdr.com/panelpilot](https://thepsychdr.com/panelpilot/) · [S95B kdbus write-up](https://thepsychdr.com/s95b-kdbus/)

## What it does

- **Panel health:** Panel hours (`ticks / 6` on S95B), short/long Pixel Refresh history, error counters, and SoC temp without opening the Service Menu.
- **Game Bar & picture:** Game Mode, HDR10+ Gaming, HGiG, HDMI Black Level, Peak Brightness, and Picture Mode with live TV read-back.
- **OLED screensaver work mode:** Pause for 2 or 20 min with a 10-second watchdog that restores normal behavior on timeout, standby, or exit.
- **Smart Hub tidy + Dev Mode IP:** Hide home recommendations / prune uninstalled stubs after saving a JSON backup (1-tap restore); switch Dev IP with 1-tap restore.
- **Native Android companion (`android/`):** Kotlin + Jetpack Compose app (`dev.thepsychdr.panelpilot`, SDK 34–37) with built-in **Offline Demo Mode**.

## Strict zero-root & 403 safety lock

Asks for a single Tizen privilege (`internet`), spawns zero external processes, and blocks calibration, white balance, NVRAM, panel timing, reset, and factory calls with **HTTP 403** behind a closed 29-method allowlist ([SAFETY.md](SAFETY.md)). Tested on **Samsung S95B (Tizen 6.5)**; S90C/S95C/S90D/S95D/S95F owners can run `GET http://<tv-ip>:47812/probe` (read-only, strips IPs/MACs/serials).

## Install (sign with your own Samsung dev cert)

1. **TV Developer Mode:** Apps panel → enter `12345` → enable Developer Mode → set PC LAN IP → restart TV.
2. **Certificate & connect:** Create a Samsung certificate profile in Tizen Studio Certificate Manager (including TV DUID), then `sdb connect <tv-ip>`.
3. **Build, re-sign & install:**
   ```zsh
   dotnet build src/Tizen/PanelPilot.Tizen.csproj -c Release
   tizen package -t tpk -s <your-profile> -- src/Tizen/bin/Release/tizen80/dev.thepsychdr.panelpilot-1.0.0.tpk
   tizen install -n dev.thepsychdr.panelpilot-1.0.0.tpk -t <tv-serial>
   ```
4. **Pair:** Open `http://<tv-ip>:47812/`, tap **Pair this phone** (128-bit token locks after first pair or 10 min), and Add to Home Screen.

**Undo anytime:** Restore Smart Hub from JSON, tap **Restore previous** on Dev IP, or `tizen uninstall -p dev.thepsychdr.panelpilot`.

## Build & test

```zsh
python tools/build_web.py          # bundles web/ into src/res/web/ (< 12 KB gzipped)
python -m pytest tests -v          # 69 adversarial TCP security tests (no TV needed)
bash tools/leakcheck.sh            # fails on personal handles, addresses, signing files
```

```zsh
cd android && ./gradlew testDebugUnitTest && ./gradlew assembleRelease
```

## Support

Free forever — no nags, no accounts. [Ko-fi](https://ko-fi.com/thepsychdr)
