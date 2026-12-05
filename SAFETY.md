# Safety

## The guarantee

This app cannot change calibration, white balance, NVRAM or panel timing. Those calls return 403 and there is no setting to turn them on.

That is enforced in code, not by convention:

- Writes to the picture system go through one closed list of 29 user-menu methods (below). Any other method name, including `SetCalibratedValue`, returns `403` before anything reaches the TV.
- There is no flag, config file, header or request field that adds methods. The tests try the obvious ones.
- The list is checked when the app loads: a method name containing calibration, white balance, NVRAM, ANAPEAK, panel timing, reset, service or factory stops the app from starting.
- The app has no root access, no firmware update path, no restart or reboot feature, and spawns no processes. It asks for one Tizen privilege: `internet`.

## Everything the app can write

| Feature | What it writes |
|---|---|
| Game bar / picture | The 29 allowlisted AVOC methods. Each call is read back from the TV and the dashboard shows the result. |
| OLED screensaver work mode | One screensaver setting (auto protection time, or the screensaver blocker as a fallback), for 1 to 60 minutes. A watchdog restores the default when time runs out, when the TV goes to standby, when the app stops, and on the next start if the app was killed mid-timer. |
| Developer-mode IP | The developer-mode host IP, only to a private LAN address (`10.x`, `172.16-31.x`, `192.168.x`) or `127.0.0.1`, written in canonical form and verified by reading it back. Takes effect after a TV restart. The previous value is returned so you can put it back. |
| Smart Hub | The home recommendation flag (`true` or `false` only) and the launcher list, which must be a JSON object of 20 to 65536 characters that contains `HDMI`. The dashboard saves a backup file to your phone before it writes. |

Nothing else is written. Reading is limited to picture and game status, panel counters, CPU/GPU/RAM/storage/temperature, and the probe.

## Allowlisted methods

`SetHdmiDeviceType`, `SetGameMode`, `SetGameModeBySource`, `SetPeakBrightness`, `SetPictureMode`, `SetUhdColorMode`, `SetHgigMode`, `SetSharpness`, `SetBrightness`, `SetContrast`, `SetColorSpace`, `SetColorToneMode`, `SetGamma`, `SetDynamicContrast`, `SetHdmiBlackLevel`, `SetHdr10PlusMode`, `SetHdr10PlusGaming`, `SetDynamicBlackEq`, `SetAutoMotionPlus`, `SetDigitalCleanView`, `SetSmoothMotionControl`, `SetSmcBlurReduction`, `SetSmcJudderReduction`, `SetBacklight`, `SetBlackTone`, `SetBlackEnhancer`, `SetDynamicBacklight`, `SetLedHdr`, `SetVrrControl`.

These are the same settings you can already change in the TV's picture menu. Arguments are integers only, counted and range-checked per method.

## Network protections

The service listens on your LAN, so it is built to be safe from other things on that network, including web pages open on your phone.

| Threat | Defense |
|---|---|
| Client outside your network | Only `10/8`, `172.16/12`, `192.168/16` and `127/8` are served. No IPv6, no link-local, no carrier-grade NAT, nothing public. |
| DNS rebinding | `Host` must be an IPv4 address with an optional port. Hostnames are refused with 403. |
| Cross-site requests | If an `Origin` header is present it must be exactly this server. The server never sends CORS headers and refuses preflight requests. |
| Form and `text/plain` posts | Every POST must be `application/json`; anything else is 415. |
| State change by link or image tag | `GET` never changes anything. `/shutdown` is POST-only. |
| Someone else on the LAN changing settings | First-use pairing issues a random 128-bit token; every write needs it in `X-Bridge-Token`, compared in constant time. The pairing window is 10 minutes and locks after the first pairing. |
| Runaway scripts | 20 writes per minute, then 429. |
| Path traversal | Static files come from a fixed four-entry whitelist. No part of a request path touches the filesystem. |
| Oversized requests | 16 KB of headers, 64 KB of body, one request per connection, 5-second read timeout, 32 simultaneous connections. |
| Information leaks | The probe strips IP addresses, MAC addresses and serial-looking values from everything it reports. |

## Honest limits

- Anyone who holds the token can use every feature above. Treat the **Add another device** link like a password.
- The dashboard is plain HTTP on your LAN. Someone who can sniff your Wi-Fi traffic could read it. Keep the TV on a network you trust.
- A busy client on your LAN can hold connection slots for a few seconds. That slows the dashboard; it cannot change anything.
- Changing the developer-mode IP to the wrong address stops app installs from your PC until you put it back (**Restore previous**, or set it again from the TV's Developer Mode screen).

## Verifying it yourself

```
python -m pytest tests/test_security.py -v
```

Every defense in the tables above has a test that attacks it over a real TCP connection.
