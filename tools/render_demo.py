#!/usr/bin/env python3
"""Render the PanelPilot promo demo (45 s, voiceless, 1080p60) in 16:9 and 9:16.

How it works
  1. A local mock server serves the real web/ dashboard and answers with a fixed, pre-measured telemetry
     snapshot (no TV is contacted). Every state change in the video is a real click in the real UI.
  2. Headless Chrome captures full-page strips of each UI state, the toasts, and the probe JSON at 2x.
  3. Pillow composites phone, captions, ripples and transitions frame by frame (multi-process), piped to
     ffmpeg: H.264 yuv420p, +faststart, silent stereo AAC, container metadata stripped.

Requirements: ffmpeg, Google Chrome (or any Chromium), and a Python venv with pillow, playwright, numpy.
Keep the venv and the work folder OUTSIDE the repo so tools/leakcheck.sh stays clean.

  python3 tools/render_demo.py --work /path/to/work --out /path/to/work/out
  python3 tools/render_demo.py --work W --out O --tv-clip tv.mp4 --tv-at 35   # splice a real TV clip
  python3 tools/render_demo.py --work W --snap 2.5,10,18 --formats h          # PNG stills for review
"""
import argparse
import http.server
import json
import math
import multiprocessing as mp
import os
import secrets
import subprocess
import sys
import tempfile
import threading
from collections import OrderedDict

FPS = 60
DUR = 45.0
CHROME_DEFAULT = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
SFNS = "/System/Library/Fonts/SFNS.ttf"
HELV = "/System/Library/Fonts/HelveticaNeue.ttc"
EXAMPLE_ADDR = "192.168.1.50:47812"
EXAMPLE_IP = "192.168.1.50"
CYAN = (53, 214, 232)

# Verified snapshot read earlier from a real S95B (no live connection is made while rendering).
TELEM = {
    "ok": True, "panelHours": 9317.0, "shortComps": 971, "shortCompPass": True, "shortCompMinSince": 247,
    "longComps": 4, "longCompPass": True, "longCompHoursSince": 1499.1, "pmicErrors": 0, "micomErrors": 1,
    "socTempC": 62, "aveTempC": 63, "cpuPct": 34.5, "cpuFreqMhz": 1700, "gpuPct": 36,
    "ramUsedMiB": 1332, "ramTotalMiB": 1782, "ramAvailMiB": 450, "zramUsedMiB": 719, "zramTotalMiB": 891,
    "optUsedMb": 2486, "optTotalMb": 3938, "optFreeMb": 1452, "screensaverMode": "default",
    "screensaverCount": 2367, "devIp": "127.0.0.1", "elapsedMs": 1.3,
}
STATUS_ELAPSED_MS = 18.5

SETTERS = ["SetHdmiDeviceType", "SetGameMode", "SetGameModeBySource", "SetPeakBrightness", "SetPictureMode",
           "SetUhdColorMode", "SetHgigMode", "SetSharpness", "SetBrightness", "SetContrast", "SetColorSpace",
           "SetColorToneMode", "SetGamma", "SetDynamicContrast", "SetHdmiBlackLevel", "SetHdr10PlusMode",
           "SetHdr10PlusGaming", "SetDynamicBlackEq", "SetAutoMotionPlus", "SetDigitalCleanView",
           "SetSmoothMotionControl", "SetSmcBlurReduction", "SetSmcJudderReduction", "SetBacklight",
           "SetBlackTone", "SetBlackEnhancer", "SetDynamicBacklight", "SetLedHdr", "SetVrrControl"]
VCONF_INT = ["db/sysman/panel_display_time", "db/sp-kpi/qd_off_sensing_cnt", "db/sysman/off_sensing_result",
             "db/sysman/off_sensing_time", "db/sp-kpi/qd_pixel_refresh_cnt", "db/sysman/el_sensing_result",
             "db/sysman/el_sensing_time", "db/frc_tcon/pmic_error_count", "db/frc_tcon/micom_error_count",
             "db/window_system/screensaver_running_count", "db/menu/system/auto_protection_time",
             "memory/rscm/rscm_screensaver_blocking", "memory/sysman/power_state", "db/sdk/develop/mode"]
VCONF_STR = ["memory/ave/powerconsumption", "db/sdk/develop/ip", "db/eden/homeRecommendation",
             "db/eden/launcher/list"]


def probe_json():
    keys = {k: "ok" for k in VCONF_INT + VCONF_STR}
    return {
        "probeVersion": 1, "app": "dev.thepsychdr.panelpilot", "appVersion": "1.0.0",
        "platform": {"tizenVersion": "6.5", "profile": "tv", "buildApiTarget": "6.5", "kernel": None},
        "model": {"modelCode": "S95B", "firmwareVersion": None},
        "dbus": {"connected": True, "transport": "dbus", "avocIntrospectOk": True,
                 "setterPresent": {n: True for n in SETTERS}},
        "libvconf": {"keys": keys},
        "sysfs": {"thermalZonesFound": ["thermal_zone0"], "thermalChosen": "thermal_zone0",
                  "socTempReadable": True, "gpuNode": True, "zram": True, "storageVolume": "/opt"},
        "panelHours": {"rawTicks": 55902, "hoursAssuming6PerHour": 9317.0},
        "smarthub": {"homeRecommendationReadable": True, "launcherListReadable": True, "launcherListLength": 412},
        "service": {"uptimeSec": 5120.4, "tokenPaired": True},
        "verdict": {"level": "full", "tilesAvailable": ["panelHealth", "gameBar", "screensaver", "devIp", "smarthub"],
                    "vconfKeysOk": len(keys), "vconfKeysTotal": len(keys)},
    }


# --------------------------------------------------------------------------------------------- mock server
def start_mock(web_dir):
    def rd(n):
        with open(os.path.join(web_dir, n), encoding="utf-8") as f:
            return f.read()
    html = rd("index.html").replace("/*CSS*/", rd("app.css")).replace("/*JS*/", rd("app.js")).encode()
    S = dict(paired=False, token=None, gameMode=0, hdr=0, hgig=0, peak=2, pic=65538, ssMode="default", ssRem=0,
             devIp=TELEM["devIp"], hubRec="true")
    launcher = '["home","apps","gaming","media","ambient","art"]'

    class H(http.server.BaseHTTPRequestHandler):
        def log_message(self, *a):
            pass

        def _send(self, code, obj, ctype="application/json"):
            body = obj if isinstance(obj, bytes) else json.dumps(obj).encode()
            self.send_response(code)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self):
            p = self.path.split("?")[0]
            if p == "/":
                return self._send(200, html, "text/html; charset=utf-8")
            if p == "/manifest.webmanifest":
                return self._send(200, rd("manifest.webmanifest").encode(), "application/manifest+json")
            if p == "/icon.svg":
                return self._send(200, rd("icon.svg").encode(), "image/svg+xml")
            if p == "/health":
                return self._send(200, {"ok": True, "paired": S["paired"], "pairingOpen": not S["paired"]})
            if p == "/system/telemetry":
                t = dict(TELEM, screensaverMode=S["ssMode"], screensaverWorkRemainingSec=S["ssRem"], devIp=S["devIp"])
                return self._send(200, t)
            if p == "/avoc/status":
                return self._send(200, {"ok": True, "gameMode": S["gameMode"], "hdr10PlusGaming": S["hdr"],
                                        "hgigMode": S["hgig"], "peakBrightness": S["peak"],
                                        "pictureMode": S["pic"], "elapsedMs": STATUS_ELAPSED_MS})
            if p == "/system/smarthub":
                return self._send(200, {"ok": True, "homeRecommendation": S["hubRec"], "launcherList": launcher})
            if p == "/probe":
                return self._send(200, probe_json())
            return self._send(404, {"ok": False})

        def do_POST(self):
            n = int(self.headers.get("Content-Length") or 0)
            try:
                b = json.loads(self.rfile.read(n) or b"{}")
            except Exception:
                b = {}
            p = self.path
            if p == "/pair":
                if S["paired"]:
                    return self._send(403, {"ok": False, "error": "already paired"})
                S["paired"], S["token"] = True, secrets.token_hex(16)
                return self._send(200, {"ok": True, "token": S["token"]})
            if self.headers.get("X-Bridge-Token") != S["token"] or not S["token"]:
                return self._send(401, {"ok": False})
            if p == "/avoc/set":
                m, a = b.get("method"), b.get("args") or [0]
                if m == "SetGameMode":
                    S["gameMode"] = a[1]
                elif m == "SetHdr10PlusGaming":
                    S["hdr"] = a[0]
                elif m == "SetHgigMode":
                    S["hgig"] = a[1]
                elif m == "SetPeakBrightness":
                    S["peak"] = a[0]
                elif m == "SetPictureMode":
                    S["pic"] = a[0]
                else:
                    return self._send(403, {"ok": False, "error": "method not in safe user-menu allowlist"})
                return self._send(200, {"ok": True, "method": m})  # no latency is reported for toggles
            if p == "/system/screensaver":
                if b.get("mode") == "work":
                    S["ssMode"], S["ssRem"] = "work", int(b.get("minutes", 2)) * 60
                else:
                    S["ssMode"], S["ssRem"] = "default", 0
                return self._send(200, {"ok": True, "screensaverMode": S["ssMode"]})
            if p == "/system/devip":
                prev, S["devIp"] = S["devIp"], b.get("ip")
                return self._send(200, {"ok": True, "previousIp": prev, "ip": S["devIp"]})
            if p == "/system/smarthub":
                if "homeRecommendation" in b:
                    S["hubRec"] = b["homeRecommendation"]
                return self._send(200, {"ok": True})
            return self._send(404, {"ok": False})

    srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv


# --------------------------------------------------------------------------------------------- capture
CARDS = {"This phone": "phone", "Panel hours and pixel refresh": "panel", "Game bar and picture": "game",
         "OLED screensaver": "ss", "Developer mode IP": "dev", "Smart Hub": "hub", "Compatibility probe": "probe"}
META_JS = """() => {
  const cards = {}; const map = %s;
  document.querySelectorAll('.card').forEach(c => { const k = map[c.querySelector('h2').textContent];
    if (k) cards[k] = c.getBoundingClientRect().top + scrollY; });
  const pre = document.querySelector('pre'); let pr = null;
  if (pre) { const r = pre.getBoundingClientRect();
    pr = {x: r.left, y: r.top + scrollY, w: r.width, h: r.height, max: pre.scrollHeight - pre.clientHeight}; }
  return {cards, height: document.documentElement.scrollHeight, pre: pr};
}""" % json.dumps(CARDS)
FIND_JS = """([card, label, row]) => {
  const c = [...document.querySelectorAll('.card')].find(x => x.querySelector('h2').textContent === card);
  let scope = c;
  if (row) scope = [...c.querySelectorAll('.row')].find(r => { const l = r.querySelector('label'); return l && l.textContent === row; });
  return [...scope.querySelectorAll('button')].find(b => b.textContent === label);
}"""


def capture(work, chrome, web_dir):
    from playwright.sync_api import sync_playwright
    for d in ("states", "toasts", "pre"):
        os.makedirs(os.path.join(work, d), exist_ok=True)
    srv = start_mock(web_dir)
    base = "http://127.0.0.1:%d" % srv.server_address[1]
    meta = {"states": {}, "taps": {}, "toasts": {}, "pre_count": 0, "pre_step": 20}
    with sync_playwright() as pw:
        br = pw.chromium.launch(executable_path=chrome, headless=True,
                                args=["--hide-scrollbars", "--force-color-profile=srgb"])
        ctx = br.new_context(viewport={"width": 390, "height": 752}, device_scale_factor=2, locale="en-US",
                             accept_downloads=True, color_scheme="dark")
        ctx.add_init_script("window.setInterval=function(){return 0};")
        pg = ctx.new_page()
        pg.on("dialog", lambda d: d.accept())
        pg.goto(base + "/")
        pg.wait_for_function("document.getElementById('conn').textContent==='connected' && "
                             "document.body.innerText.includes('Game Mode') && document.body.innerText.includes('panel hours')")

        def snap(name):
            pg.evaluate("window.scrollTo(0,0)")
            pg.evaluate("document.getElementById('toast').className=''")
            pg.wait_for_timeout(150)
            pg.screenshot(path=os.path.join(work, "states", name + ".png"), full_page=True)
            meta["states"][name] = pg.evaluate(META_JS)

        def toast_shot(name, contains):
            pg.wait_for_function("(s)=>{const t=document.getElementById('toast');return t.className==='show'&&t.textContent.includes(s)}",
                                 arg=contains)
            pg.wait_for_timeout(320)
            pg.add_style_tag(content="html,body{background:transparent!important}")
            pg.locator("#toast").screenshot(path=os.path.join(work, "toasts", name + ".png"), omit_background=True)
            pg.evaluate("document.querySelectorAll('style').forEach(s=>{if(s.textContent.startsWith('html,body{background:transparent'))s.remove()})")
            meta["toasts"][name] = pg.evaluate("document.getElementById('toast').textContent")

        def tap(name, card, label, row=None, toast=None, click=True):
            r = pg.evaluate("""(a)=>{const b=(%s)(a);const r=b.getBoundingClientRect();
                return {x:r.left+r.width/2,y:r.top+r.height/2+scrollY,w:r.width,h:r.height}}""" % FIND_JS, [card, label, row])
            meta["taps"][name] = r
            if click:
                pg.evaluate("(a)=>(%s)(a).click()" % FIND_JS, [card, label, row])
            if toast:
                toast_shot(name, toast)

        snap("unpaired")
        tap("pair", "This phone", "Pair this phone", toast="Paired")
        pg.wait_for_function("document.body.innerText.includes('This phone can change settings')")
        snap("paired")
        tap("gm_on", "Game bar and picture", "On", row="Game Mode", toast="Game Mode: On")
        pg.wait_for_timeout(250)
        snap("gm_on")
        tap("hdr_on", "Game bar and picture", "On", row="HDR10+ Gaming", toast="HDR10+ Gaming: On")
        pg.wait_for_timeout(250)
        snap("hdr_on")
        tap("pic_game", "Game bar and picture", "Game", row="Picture mode", toast="Picture mode: Game")
        pg.wait_for_timeout(250)
        snap("pic_game")
        tap("ss2", "OLED screensaver", "Work 2 min", toast="Work mode on")
        pg.wait_for_function("document.body.innerText.includes('Work mode: 2:00 left')")
        snap("ss2")
        tap("ss20", "OLED screensaver", "Work 20 min", toast="Work mode on")
        pg.wait_for_function("document.body.innerText.includes('Work mode: 20:00 left')")
        snap("ss20")
        pg.fill("#devip", "192.168.1.")
        snap("dev_a")
        pg.fill("#devip", EXAMPLE_IP)
        snap("dev_b")
        tap("devset", "Developer mode IP", "Set", toast="Saved. Restart the TV to apply.")
        pg.wait_for_function("document.body.innerText.includes('Current: %s')" % EXAMPLE_IP)
        snap("dev_set")
        with pg.expect_download() as dl:
            tap("tidy", "Smart Hub", "Tidy Smart Hub", toast="Done. Use Restore from JSON to undo.")
        backup = os.path.join(work, "backup.json")
        dl.value.save_as(backup)
        pg.wait_for_timeout(250)
        snap("hub_tidy")
        tap("restore", "Smart Hub", "Restore from JSON", click=False)
        pg.set_input_files("#hubfile", backup)
        toast_shot("restore", "Smart Hub restored")
        pg.wait_for_timeout(250)
        snap("hub_restored")
        tap("probe", "Compatibility probe", "Run compatibility probe")
        pg.wait_for_selector("pre")
        pg.wait_for_timeout(250)
        snap("probe_0")
        pre = pg.locator("pre")
        step, k = meta["pre_step"], 0
        mx = meta["states"]["probe_0"]["pre"]["max"]
        while True:
            top = min(k * step, mx)
            pg.evaluate("(v)=>{document.querySelector('pre').scrollTop=v}", top)
            pg.wait_for_timeout(30)
            pre.screenshot(path=os.path.join(work, "pre", "%03d.png" % k))
            k += 1
            if top >= mx:
                break
        meta["pre_count"] = k
        br.close()
    srv.shutdown()
    with open(os.path.join(work, "meta.json"), "w") as f:
        json.dump(meta, f, indent=1)
    print("capture ok: %d states, %d probe frames" % (len(meta["states"]), meta["pre_count"]))


# --------------------------------------------------------------------------------------------- timeline
TAPS = [  # (name, tap time, state before, state after)
    ("pair", 3.4, "unpaired", "paired"),
    ("gm_on", 16.4, "paired", "gm_on"),
    ("hdr_on", 17.9, "gm_on", "hdr_on"),
    ("pic_game", 19.4, "hdr_on", "pic_game"),
    ("ss2", 21.2, "pic_game", "ss2"),
    ("ss20", 22.9, "ss2", "ss20"),
    ("devset", 27.0, "dev_b", "dev_set"),
    ("tidy", 28.9, "dev_set", "hub_tidy"),
    ("restore", 30.7, "hub_tidy", "hub_restored"),
    ("probe", 32.9, "hub_restored", "probe_0"),
]
TAP_SWITCH_DT = 0.09
STATE_EVENTS = [(0.0, "unpaired")] + [(t + TAP_SWITCH_DT, a) for _, t, _, a in TAPS]
STATE_EVENTS += [(25.6, "dev_a"), (26.2, "dev_b")]
STATE_EVENTS.sort()
PRE_T0, PRE_T1 = 33.9, 35.4  # probe JSON auto-scroll window
SCROLL_KF = [  # (time, reference state, anchor, css offset above the anchor); resolved once, independent of display state
    (0, "paired", "top", 0), (4.5, "paired", "top", 0), (5.7, "paired", "panel", 14), (14.4, "paired", "panel", 14),
    (15.6, "pic_game", "game", 14), (19.6, "pic_game", "game", 14), (20.7, "ss20", "ss", 14), (24.2, "ss20", "ss", 14),
    (25.4, "dev_b", "dev", 14), (27.6, "dev_b", "dev", 14), (28.4, "hub_restored", "dev", 8),
    (32.95, "hub_restored", "dev", 8), (33.7, "probe_0", "probe", 14), (36, "probe_0", "probe", 14),
]
# phone keyframes: (t, (scale, cx, y), ease). h: y = centre y. v: y = top of the phone frame.
PHONE_KF = {
    "h": [(0, (0.54, 1430, 1600), "io"), (2.0, (0.54, 1430, 540), "out"), (4.2, (0.56, 1430, 545), "io"),
          (5.6, (0.72, 1430, 735), "io"), (14.4, (0.75, 1430, 745), "io"), (15.6, (0.62, 1430, 560), "io"),
          (34.6, (0.62, 1430, 560), "io"), (36.2, (0.5, 1430, 1640), "io")],
    "v": [(0, (0.78, 540, 2100), "io"), (2.0, (0.78, 540, 560), "out"), (4.2, (0.78, 540, 564), "io"),
          (5.4, (0.9, 540, 700), "io"), (14.9, (0.92, 540, 702), "io"), (16.0, (0.85, 540, 600), "io"),
          (34.6, (0.85, 540, 600), "io"), (36.2, (0.7, 540, 2100), "io")],
}
SCENES = [
    dict(key="hook", t0=0.0, t1=5.0, head="Your Samsung OLED knows its own health.",
         sub="No Service Menu. No root. No PC server.", chips=[], head_in=0.7),
    dict(key="panel", t0=5.0, t1=15.0, head="Panel hours & Pixel Refresh history",
         sub="Zero Service Menu risk. Runs right on the TV.",
         head_in=5.5, chips=[("9,317 h", "panel hours", 6.4), ("971", "short 4h comps · PASS", 7.4),
                ("4", "long 2,000h refreshes · PASS", 8.4), ("62°C", "SoC temp", 9.4),
                ("1.3 ms", "telemetry read", 10.4)]),
    dict(key="game", t0=15.0, t1=25.0, head="Game Mode. HDR10+. Picture. Instant.",
         sub="Calibration & white balance stay locked (403).",
         chips=[("18.5 ms", "full 35-field status read", 16.7)]),
    dict(key="hub", t0=25.0, t1=35.0, head="One-tap Smart Hub tidy & Dev IP switch",
         sub="Backed up first. Undo anytime.",
         chips=[("Dev IP", "live switch", 27.1), ("Backup", "JSON saved first", 29.0),
                ("Restore", "1 tap", 30.8), ("GET /probe", "read-only, sanitized", 33.0)]),
    dict(key="teaser", t0=35.2, t1=40.0, head="Native Android & iOS companion in the works",
         sub="Need S90C / S95C / S90D / S95D / S95F testers",
         chips=[(m, "", 36.7 + 0.18 * i) for i, m in enumerate(["S90C", "S95C", "S90D", "S95D", "S95F"])]),
]
LAYOUTS = {
    "h": dict(W=1920, H=1080, tx=110, tw=820, head=80, sub=38, chip=30, cx=1430, block_top=None),
    "v": dict(W=1080, H=1920, tx=80, tw=920, head=72, sub=40, chip=30, cx=540, block_top=150),
}
CT, CH = 184, 1504          # screen: chrome height and content window height (phys px)
SCR_W, SCR_H = 780, 1688
PH_M, PH_PAD = 26, 110      # frame margin around the screen, glow padding
SPR_W, SPR_H = SCR_W + 2 * PH_M + 2 * PH_PAD, SCR_H + 2 * PH_M + 2 * PH_PAD


def clamp(x, a=0.0, b=1.0):
    return a if x < a else b if x > b else x


def ease_io(u):
    u = clamp(u)
    return 4 * u ** 3 if u < 0.5 else 1 - (-2 * u + 2) ** 3 / 2


def ease_out(u):
    return 1 - (1 - clamp(u)) ** 3


def smooth(u):
    u = clamp(u)
    return u * u * (3 - 2 * u)


def kf_interp(kfs, t):
    if t <= kfs[0][0]:
        return kfs[0][1]
    for a, b in zip(kfs, kfs[1:]):
        if t <= b[0]:
            u = (t - a[0]) / (b[0] - a[0])
            e = ease_out(u) if b[2] == "out" else ease_io(u)
            return tuple(x + (y - x) * e for x, y in zip(a[1], b[1]))
    return kfs[-1][1]


def phone_rect(layout, t):
    """Frame rect (x, y, w, h) of the main phone at time t, and its sprite centre."""
    s, cx, y = kf_interp(PHONE_KF[layout], t)
    fh = (SCR_H + 2 * PH_M) * s
    cy = y if layout == "h" else y + fh / 2
    fw = (SCR_W + 2 * PH_M) * s
    return (cx - fw / 2, cy - fh / 2, fw, fh), (s, cx, cy)


# --------------------------------------------------------------------------------------------- drawing helpers
def get_font(size, weight="Bold"):
    from PIL import ImageFont
    key = (size, weight)
    if key in _FONTS:
        return _FONTS[key]
    try:
        f = ImageFont.truetype(SFNS, size)
        f.set_variation_by_name(weight)
    except Exception:
        idx = {"Bold": 1, "Regular": 0, "Medium": 0}.get(weight, 0)
        f = ImageFont.truetype(HELV, size, index=idx)
    _FONTS[key] = f
    return f


_FONTS = {}


def wrap(f, text, maxw):
    lines, cur = [], ""
    for w in text.split(" "):
        trial = (cur + " " + w).strip()
        if f.getlength(trial) <= maxw:
            cur = trial
        else:
            lines.append(cur)
            cur = w
    lines.append(cur)
    return lines


def balanced_wrap(f, text, maxw):
    n = len(wrap(f, text, maxw))
    lo, hi = maxw * 0.4, maxw
    for _ in range(18):
        mid = (lo + hi) / 2
        if len(wrap(f, text, mid)) <= n and max(f.getlength(w) for w in text.split(" ")) <= mid:
            hi = mid
        else:
            lo = mid
    return wrap(f, text, hi)


def wrap_segments(f, text, maxw, sep=" · "):
    segs, lines, cur = text.split(sep), [], ""
    for s in segs:
        trial = s if not cur else cur + sep + s
        if f.getlength(trial) <= maxw or not cur:
            cur = trial
        else:
            lines.append(cur)
            cur = s
    lines.append(cur)
    return lines


def rr_mask(size, radius, ss=3):
    from PIL import Image, ImageDraw
    w, h = size
    m = Image.new("L", (w * ss, h * ss), 0)
    ImageDraw.Draw(m).rounded_rectangle((0, 0, w * ss - 1, h * ss - 1), radius=radius * ss, fill=255)
    return m.resize((w, h), Image.LANCZOS)


def make_icon(px):
    from PIL import Image, ImageDraw
    ss = 4
    n = px * ss
    im = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    k = n / 180.0
    d.rounded_rectangle((0, 0, n - 1, n - 1), radius=40 * k, fill=(0, 0, 0, 255), outline=(44, 50, 58, 255), width=max(2, int(2 * k)))
    c, r, wd = 90 * k, 52 * k, 12 * k
    a0, sweep = -70.0, 260.0 / (2 * math.pi * 52) * 360.0
    d.arc((c - r - wd / 2, c - r - wd / 2, c + r + wd / 2, c + r + wd / 2), a0, a0 + sweep, fill=CYAN + (255,), width=int(wd))
    for ang in (a0, a0 + sweep):
        ex, ey = c + r * math.cos(math.radians(ang)), c + r * math.sin(math.radians(ang))
        d.ellipse((ex - wd / 2, ey - wd / 2, ex + wd / 2, ey + wd / 2), fill=CYAN + (255,))
    d.ellipse((c - 9 * k, c - 9 * k, c + 9 * k, c + 9 * k), fill=CYAN + (255,))
    return im.resize((px, px), Image.LANCZOS)


def text_img(lines_spec, w):
    """lines_spec: list of (text, font, fill, pitch). Returns RGBA image with each line left-aligned."""
    from PIL import Image, ImageDraw
    h = int(sum(p for _, _, _, p in lines_spec)) + 10
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    y = 0
    for text, f, fill, pitch in lines_spec:
        d.text((0, y), text, font=f, fill=fill)
        y += pitch
    return im


def chip_img(value, label, fsize):
    from PIL import Image, ImageDraw
    fv, fl = get_font(fsize, "Bold"), get_font(fsize, "Medium")
    wv = fv.getlength(value)
    wl = fl.getlength(label) if label else 0
    gap = 12 if label else 0
    padx, h = 24, int(fsize * 2.0)
    w = int(wv + gap + wl + 2 * padx)
    ss = 2
    im = Image.new("RGBA", (w * ss, h * ss), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((0, 0, w * ss - 1, h * ss - 1), radius=h * ss // 2, fill=(17, 22, 28, 255),
                        outline=(52, 62, 74, 255), width=2 * ss)
    im = im.resize((w, h), Image.LANCZOS)
    d = ImageDraw.Draw(im)
    ty = (h - fsize) // 2 - 3
    d.text((padx, ty), value, font=fv, fill=CYAN + (255,))
    if label:
        d.text((padx + wv + gap, ty), label, font=fl, fill=(205, 212, 222, 255))
    return im


def split_alpha(im):
    r, g, b, a = im.split()
    from PIL import Image
    return Image.merge("RGB", (r, g, b)), a


def paste_faded(canvas, item, x, y, k):
    if k <= 0.003:
        return
    rgb, a = item
    if k < 0.999:
        a = a.point([int(i * k) for i in range(256)])
    canvas.paste(rgb, (int(x), int(y)), a)


# --------------------------------------------------------------------------------------------- layout objects
class Layout:
    def __init__(self, key):
        from PIL import Image, ImageDraw, ImageFilter
        import numpy as np
        L = LAYOUTS[key]
        self.key, self.W, self.H = key, L["W"], L["H"]
        self.L = L
        # ---- background: obsidian gradient + soft cyan glows + fine dither
        yy = np.linspace(0, 1, self.H, dtype=np.float32)[:, None]
        base = np.zeros((self.H, self.W, 3), np.float32)
        base[..., 0] = 4 + 6 * yy
        base[..., 1] = 7 + 10 * yy
        base[..., 2] = 11 + 14 * yy
        xs = np.arange(self.W, dtype=np.float32)[None, :]
        ys = np.arange(self.H, dtype=np.float32)[:, None]
        gx, gy = (1430, 540) if key == "h" else (540, 1150)
        rr = np.sqrt(((xs - gx) / (0.55 * self.W)) ** 2 + ((ys - gy) / (0.62 * self.H)) ** 2)
        glow = np.clip(1 - rr, 0, 1) ** 2
        base[..., 0] += 6 * glow
        base[..., 1] += 52 * glow
        base[..., 2] += 62 * glow
        hx, hy = (200, 120) if key == "h" else (180, 160)
        rr2 = np.sqrt(((xs - hx) / (0.4 * self.W)) ** 2 + ((ys - hy) / (0.35 * self.H)) ** 2)
        g2 = np.clip(1 - rr2, 0, 1) ** 2
        base[..., 1] += 12 * g2
        base[..., 2] += 18 * g2
        vig = np.clip(1 - 0.25 * ((xs / self.W - 0.5) ** 2 + (ys / self.H - 0.5) ** 2) * 4, 0.6, 1)
        base *= vig[..., None]
        rng = np.random.default_rng(7)
        base += rng.normal(0, 0.9, (self.H, self.W, 1)).astype(np.float32)
        self.bg = Image.fromarray(np.clip(base, 0, 255).astype(np.uint8), "RGB")
        # ---- logo
        icon = make_icon(56)
        wm = get_font(38, "Bold")
        ww = int(wm.getlength("PanelPilot"))
        logo = Image.new("RGBA", (56 + 16 + ww + 4, 60), (0, 0, 0, 0))
        logo.paste(icon, (0, 2), icon)
        ImageDraw.Draw(logo).text((72, 6), "PanelPilot", font=wm, fill=(235, 240, 246, 255))
        self.logo = split_alpha(logo)
        self.logo_pos = (L["tx"], 64) if key == "h" else ((self.W - logo.width) // 2, 64)
        # ---- text blocks
        self.blocks = {s["key"]: self.build_block(s) for s in SCENES}
        tallest = max(b["h"] for b in self.blocks.values())
        top = L["block_top"] if L["block_top"] else max(200, (L["H"] - tallest) // 2 - 10)
        for b in self.blocks.values():
            b["y"] = top

    def build_block(self, s):
        from PIL import Image, ImageDraw
        L = self.L
        hf, sf = get_font(L["head"], "Bold"), get_font(L["sub"], "Regular")
        hl, sl = balanced_wrap(hf, s["head"], L["tw"]), wrap(sf, s["sub"], L["tw"])
        hp, sp = int(L["head"] * 1.14), int(L["sub"] * 1.32)
        items, y = [], 0
        bar = Image.new("RGBA", (92, 8), CYAN + (255,))
        bar.putalpha(rr_mask((92, 8), 4))
        items.append(dict(kind="head", img=split_alpha(bar), x=0, y=0))
        y = 8 + 30
        himg = text_img([(t, hf, (244, 247, 250, 255), hp) for t in hl], L["tw"])
        items.append(dict(kind="head", img=split_alpha(himg), x=0, y=y))
        y += hp * len(hl) + 8
        simg = text_img([(t, sf, (156, 168, 182, 255), sp) for t in sl], L["tw"])
        items.append(dict(kind="sub", img=split_alpha(simg), x=0, y=y))
        y += sp * len(sl) + 22
        cx, cy, rowh, maxrow = 0, y, int(L["chip"] * 2.0), 0
        for i, (v, lb, t_in) in enumerate(s["chips"]):
            ci = chip_img(v, lb, L["chip"])
            if cx and cx + ci.width > L["tw"]:
                cx, cy = 0, cy + rowh + 14
            items.append(dict(kind="chip", img=split_alpha(ci), x=cx, y=cy, t_in=t_in))
            cx += ci.width + 14
        bh = (cy + rowh) if s["chips"] else (y - 22)
        return dict(items=items, w=L["tw"], h=bh, x=L["tx"], y=0, spec=s)


# --------------------------------------------------------------------------------------------- phone sprites
def build_phone_base():
    """Titanium frame + cyan rim glow, screen area left black (RGBA, padded)."""
    from PIL import Image, ImageDraw, ImageFilter
    import numpy as np
    W, H = SCR_W + 2 * PH_M, SCR_H + 2 * PH_M
    P = PH_PAD
    img = Image.new("RGBA", (W + 2 * P, H + 2 * P), (0, 0, 0, 0))
    glow = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(glow).rounded_rectangle((P, P, P + W, P + H), radius=130, outline=CYAN + (255,), width=7)
    g_wide = glow.filter(ImageFilter.GaussianBlur(30))
    g_tight = glow.filter(ImageFilter.GaussianBlur(8))
    for g, k in ((g_wide, 0.55), (g_tight, 0.35)):
        g.putalpha(g.getchannel("A").point([int(i * k) for i in range(256)]))
        img = Image.alpha_composite(img, g)
    stops = [(0, (58, 60, 66)), (0.1, (158, 161, 168)), (0.5, (86, 89, 95)), (0.9, (158, 161, 168)), (1, (50, 52, 57))]
    xs = np.linspace(0, 1, W)
    grad = np.zeros((1, W, 3), np.uint8)
    for c in range(3):
        grad[0, :, c] = np.interp(xs, [s[0] for s in stops], [s[1][c] for s in stops])
    ti = Image.fromarray(grad, "RGB").resize((W, H))
    img.paste(ti, (P, P), rr_mask((W, H), 130))
    body = Image.new("RGB", (W - 24, H - 24), (6, 6, 8))
    img.paste(body, (P + 12, P + 12), rr_mask((W - 24, H - 24), 118))
    ImageDraw.Draw(img).rounded_rectangle((P, P, P + W - 1, P + H - 1), radius=130, outline=(214, 218, 226, 120), width=2)
    return img


def build_chrome():
    """Status bar + address pill (opaque, CT px tall)."""
    from PIL import Image, ImageDraw
    im = Image.new("RGB", (SCR_W, CT), (0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((SCR_W // 2 - 118, 22, SCR_W // 2 + 118, 22 + 62), radius=31, fill=(14, 14, 17))
    d.text((74, 30), "9:41", font=get_font(34, "Semibold"), fill=(255, 255, 255))
    for i in range(4):
        hh = 10 + i * 6
        d.rounded_rectangle((SCR_W - 232 + i * 12, 64 - hh, SCR_W - 224 + i * 12, 64), radius=2, fill=(255, 255, 255))
    d.rounded_rectangle((SCR_W - 150, 40, SCR_W - 150 + 56, 64), radius=7, outline=(150, 150, 154), width=2)
    d.rounded_rectangle((SCR_W - 146, 44, SCR_W - 146 + 40, 60), radius=4, fill=(255, 255, 255))
    d.rounded_rectangle((SCR_W - 90, 49, SCR_W - 86, 55), radius=2, fill=(150, 150, 154))
    d.rounded_rectangle((130, 102, SCR_W - 130, 164), radius=31, fill=(26, 29, 34))
    f = get_font(29, "Medium")
    tw = f.getlength(EXAMPLE_ADDR)
    d.text(((SCR_W - tw) / 2, 112), EXAMPLE_ADDR, font=f, fill=(196, 202, 212))
    return im


def build_home_indicator():
    from PIL import Image
    w, h = 270, 10
    im = Image.new("RGBA", (w, h), (255, 255, 255, 215))
    im.putalpha(rr_mask((w, h), 5).point(lambda v: int(v * 0.85)))
    return im


def build_teaser_screen(label):
    from PIL import Image, ImageDraw
    import numpy as np
    yy = np.linspace(0, 1, SCR_H, dtype=np.float32)[:, None]
    xs = np.arange(SCR_W, dtype=np.float32)[None, :]
    ys = np.arange(SCR_H, dtype=np.float32)[:, None]
    r = np.sqrt(((xs - SCR_W / 2) / 420) ** 2 + ((ys - 760) / 520) ** 2)
    g = np.clip(1 - r, 0, 1) ** 2
    arr = np.zeros((SCR_H, SCR_W, 3), np.float32)
    arr[..., 0] = 2 + 4 * g
    arr[..., 1] = 4 + 62 * g
    arr[..., 2] = 7 + 74 * g
    im = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGB")
    ic = make_icon(300)
    im.paste(ic, ((SCR_W - 300) // 2, 520), ic)
    d = ImageDraw.Draw(im)
    f1, f2, f3 = get_font(92, "Bold"), get_font(40, "Medium"), get_font(34, "Semibold")
    d.text(((SCR_W - f1.getlength("PanelPilot")) / 2, 860), "PanelPilot", font=f1, fill=(244, 247, 250))
    t2 = "Native app"
    d.text(((SCR_W - f2.getlength(t2)) / 2, 985), t2, font=f2, fill=(150, 162, 176))
    pw, ph = 280, 76
    px, py = (SCR_W - pw) // 2, 1080
    d.rounded_rectangle((px, py, px + pw, py + ph), radius=ph // 2, outline=CYAN, width=3)
    d.text((px + (pw - f3.getlength("In the works")) / 2, py + 17), "In the works", font=f3, fill=CYAN)
    chrome = build_chrome()
    d.rectangle((0, 0, SCR_W, CT), fill=(0, 0, 0))
    chrome2 = chrome.copy()
    ImageDraw.Draw(chrome2).rounded_rectangle((130, 102, SCR_W - 130, 164), radius=31, fill=(0, 0, 0))
    im.paste(chrome2.crop((0, 0, SCR_W, 96)), (0, 0))
    return im


def phone_with_screen(base, screen):
    from PIL import Image
    spr = base.copy()
    spr.paste(screen, (PH_PAD + PH_M, PH_PAD + PH_M), rr_mask((SCR_W, SCR_H), 104))
    return spr


# --------------------------------------------------------------------------------------------- per-process context
class Ctx:
    def __init__(self, work):
        self.work = work
        with open(os.path.join(work, "meta.json")) as f:
            self.meta = json.load(f)
        self.layouts = {}
        self.base = build_phone_base()
        self.chrome = build_chrome()
        self.home = build_home_indicator()
        self.strips = OrderedDict()
        self.pre_cache = OrderedDict()
        self.toasts = {}
        from PIL import Image
        for name in self.meta["toasts"]:
            im = Image.open(os.path.join(work, "toasts", name + ".png")).convert("RGBA")
            self.toasts[name] = im
        self.teaser_sprites = None
        self.end_cache = {}

    def layout(self, key):
        if key not in self.layouts:
            self.layouts[key] = Layout(key)
        return self.layouts[key]

    def strip(self, name):
        from PIL import Image
        if name in self.strips:
            self.strips.move_to_end(name)
            return self.strips[name]
        im = Image.open(os.path.join(self.work, "states", name + ".png")).convert("RGB")
        self.strips[name] = im
        while len(self.strips) > 3:
            self.strips.popitem(last=False)
        return im

    def pre_img(self, k):
        from PIL import Image
        if k in self.pre_cache:
            return self.pre_cache[k]
        im = Image.open(os.path.join(self.work, "pre", "%03d.png" % k)).convert("RGB")
        self.pre_cache[k] = im
        while len(self.pre_cache) > 6:
            self.pre_cache.popitem(last=False)
        return im


_CTX = None


def _init(work):
    global _CTX
    _CTX = Ctx(work)


# --------------------------------------------------------------------------------------------- frame composition
def scroll_css(ctx, state, t):
    """Scroll offset in css px at time t. Reference states fix each keyframe so scrolling never jumps when the
    page changes; each value is clamped to that reference page's real scroll range."""
    kfs = SCROLL_KF

    def px(kf):
        _, ref, anchor, off = kf
        m = ctx.meta["states"][ref]
        v = 0.0 if anchor == "top" else m["cards"][anchor] - off
        return max(0.0, min(v, m["height"] - CH / 2))
    if t <= kfs[0][0]:
        return px(kfs[0])
    for a, b in zip(kfs, kfs[1:]):
        if t <= b[0]:
            u = ease_io((t - a[0]) / (b[0] - a[0]))
            return px(a) + (px(b) - px(a)) * u
    return px(kfs[-1])


def state_at(t):
    cur_i = 0
    for i, (te, _) in enumerate(STATE_EVENTS):
        if te <= t:
            cur_i = i
    te, cur = STATE_EVENTS[cur_i]
    prev = STATE_EVENTS[cur_i - 1][1] if cur_i > 0 else cur
    return cur, prev, clamp((t - te) / 0.1)


def blend_ok(ctx, a, b):
    return ctx.meta["states"][a]["height"] == ctx.meta["states"][b]["height"]


def content_crop(ctx, state, t):
    from PIL import Image
    m = ctx.meta["states"][state]
    sc = scroll_css(ctx, state, t)
    y0 = int(round(max(0.0, sc * 2)))
    img = ctx.strip(state).crop((0, y0, SCR_W, y0 + CH))
    if state == "probe_0" and t >= PRE_T0:
        pre = m["pre"]
        u = ease_io((t - PRE_T0) / (PRE_T1 - PRE_T0))
        k = min(ctx.meta["pre_count"] - 1, int(round(u * (ctx.meta["pre_count"] - 1))))
        img.paste(ctx.pre_img(k), (int(round(pre["x"] * 2)), int(round(pre["y"] * 2)) - y0))
    return img, y0


def build_screen(ctx, t, vis_bottom=SCR_H):
    from PIL import Image
    cur, prev, bl = state_at(t)
    img, y0 = content_crop(ctx, cur, t)
    if bl < 1.0 and prev != cur and blend_ok(ctx, prev, cur):
        img0, _ = content_crop(ctx, prev, t)
        img = Image.blend(img0, img, bl)
    scr = Image.new("RGB", (SCR_W, SCR_H), (0, 0, 0))
    scr.paste(img, (0, CT))
    scr.paste(ctx.chrome, (0, 0))
    # ripples
    for name, tt, before, after in TAPS:
        dt = t - tt
        if -0.12 < dt < 0.65:
            tp = ctx.meta["taps"][name]
            sy = CT + (tp["y"] - scroll_css(ctx, before, t)) * 2
            sx = tp["x"] * 2
            draw_ripple(scr, sx, sy, dt)
    # toasts
    for name, tt, before, after in TAPS:
        if name in ctx.toasts:
            ts = tt + 0.16
            dt = t - ts
            if 0 <= dt < 1.75:
                k = smooth(dt / 0.18) * (1 - smooth((dt - 1.45) / 0.3))
                ti = ctx.toasts[name]
                x = (SCR_W - ti.width) // 2
                y = int(min(SCR_H - 62, vis_bottom - 52)) - ti.height + int((1 - smooth(dt / 0.25)) * 14)
                a = ti.getchannel("A").point([int(i * k) for i in range(256)])
                scr.paste(ti.convert("RGB"), (x, y), a)
    scr.paste(ctx.home, ((SCR_W - 270) // 2, SCR_H - 26), ctx.home)
    return scr


def draw_ripple(scr, sx, sy, dt):
    from PIL import Image, ImageDraw
    # finger touch dot, then an expanding ring
    layers = []
    if dt < 0.3:
        dot_k = smooth((dt + 0.12) / 0.12) * (1 - smooth((dt - 0.12) / 0.18))
        layers.append((30, None, 0.55 * dot_k, True))
    if dt >= 0:
        u = ease_out(dt / 0.55)
        layers.append((26 + 84 * u, 5, 0.9 * (1 - u), False))
        layers.append((18 + 70 * u, None, 0.28 * (1 - u), True))
    for r, wd, a, fill in layers:
        if a <= 0.01:
            continue
        S = int(2 * r + 12)
        im = Image.new("L", (S * 2, S * 2), 0)
        d = ImageDraw.Draw(im)
        c, rr = S, r * 2
        if fill:
            d.ellipse((c - rr, c - rr, c + rr, c + rr), fill=int(255 * a))
        else:
            d.ellipse((c - rr, c - rr, c + rr, c + rr), outline=int(255 * a), width=int(wd * 2))
        im = im.resize((S, S), Image.LANCZOS)
        col = Image.new("RGB", (S, S), (190, 245, 252))
        scr.paste(col, (int(sx - S / 2), int(sy - S / 2)), im)


def paste_phone(canvas, spr, s, cx, cy):
    from PIL import Image
    w, h = max(2, int(spr.width * s)), max(2, int(spr.height * s))
    sm = spr.resize((w, h), Image.BILINEAR if s < 1 else Image.BICUBIC)
    canvas.paste(sm, (int(round(cx - w / 2)), int(round(cy - h / 2))), sm.getchannel("A"))


def teaser_rects(layout):
    """Two companion phones: (scale, cx, cy) each, for layout."""
    if layout == "h":
        return [(0.40, 1230, 505), (0.40, 1670, 585)]
    return [(0.54, 305, 1235), (0.54, 775, 1235)]


def render(ctx, layout, i):
    from PIL import Image, ImageDraw
    t = i / FPS
    Lo = ctx.layout(layout)
    canvas = Lo.bg.copy()
    # logo
    if t >= 0.2:
        paste_faded(canvas, Lo.logo, Lo.logo_pos[0], Lo.logo_pos[1], smooth((t - 0.2) / 0.6) * (1 - smooth((t - 39.6) / 0.4)))
    # captions
    for s in SCENES:
        blk = Lo.blocks[s["key"]]
        t0, t1 = s["t0"], s["t1"]
        if not (t0 - 0.01 <= t <= t1 + 0.01):
            continue
        out = smooth((t - (t1 - 0.4)) / 0.35)
        head_in = s.get("head_in", t0 + 0.2)
        for it in blk["items"]:
            if it["kind"] == "head":
                a_in, slide = smooth((t - head_in) / 0.5), 22
            elif it["kind"] == "sub":
                a_in, slide = smooth((t - head_in - 0.35) / 0.5), 18
            else:
                a_in, slide = smooth((t - it["t_in"]) / 0.4), 14
            k = a_in * (1 - out)
            paste_faded(canvas, it["img"], blk["x"] + it["x"], blk["y"] + it["y"] + (1 - a_in) * slide, k)
    # main phone
    if t < 36.4:
        _, (s, cx, cy) = phone_rect(layout, t)
        scr_top = cy - SPR_H * s / 2 + (PH_PAD + PH_M) * s
        scr = build_screen(ctx, t, (Lo.H - scr_top) / s)
        spr = phone_with_screen(ctx.base, scr)
        paste_phone(canvas, spr, s, cx, cy)
    # teaser phones
    if 35.0 <= t < 40.4:
        if ctx.teaser_sprites is None:
            ctx.teaser_sprites = {}
        if layout not in ctx.teaser_sprites:
            sprs = []
            for lab in ("Android", "iOS"):
                sp = phone_with_screen(ctx.base, build_teaser_screen(lab))
                s_, _, _ = teaser_rects(layout)[0]
                sprs.append(sp.resize((int(sp.width * s_), int(sp.height * s_)), Image.LANCZOS))
            ctx.teaser_sprites[layout] = sprs
        for j, (s_, cx, cy) in enumerate(teaser_rects(layout)):
            tin = 35.5 + 0.25 * j
            rise = 1 - ease_out((t - tin) / 1.1)
            fade_out = smooth((t - 39.55) / 0.4)
            if t < tin:
                continue
            sp = ctx.teaser_sprites[layout][j]
            bob = math.sin((t - tin) * 1.6 + j) * 7
            y = cy + rise * 900 + bob + fade_out * 60
            a = sp.getchannel("A")
            if fade_out > 0:
                a = a.point([int(v * (1 - fade_out)) for v in range(256)])
            canvas.paste(sp, (int(cx - sp.width / 2), int(y - sp.height / 2)), a)
            # label
            lab = "Android" if j == 0 else "iOS"
            lf = get_font(38, "Semibold")
            ly = cy + sp.height / 2 + 6 - 30
            lt = Image.new("RGBA", (int(lf.getlength(lab)) + 4, 52), (0, 0, 0, 0))
            ImageDraw.Draw(lt).text((0, 0), lab, font=lf, fill=(205, 212, 222, 255))
            kk = smooth((t - tin - 0.9) / 0.4) * (1 - fade_out)
            paste_faded(canvas, split_alpha(lt), cx - lt.width / 2, ly + bob * 0, kk)
    # end card
    if t >= 39.95:
        draw_end(ctx, canvas, layout, t)
    return canvas.tobytes()


def end_items(ctx, layout):
    if layout in ctx.end_cache:
        return ctx.end_cache[layout]
    from PIL import Image, ImageDraw, ImageFilter
    Lo = ctx.layout(layout)
    W, H = Lo.W, Lo.H
    maxw = 1500 if layout == "h" else 940
    sizes = dict(icon=210 if layout == "h" else 240, title=150 if layout == "h" else 148, by=58, free=46 if layout == "h" else 42,
                 tested=38 if layout == "h" else 36)
    items = []
    ic = make_icon(sizes["icon"])
    items.append(("icon", split_alpha(ic), 0.1, sizes["icon"], ic.width))
    tf = get_font(sizes["title"], "Bold")
    ti = text_img([("PanelPilot", tf, (246, 248, 251, 255), int(sizes["title"] * 1.1))], int(tf.getlength("PanelPilot")) + 8)
    items.append(("title", split_alpha(ti), 0.5, int(sizes["title"] * 1.1), ti.width))
    bf = get_font(sizes["by"], "Medium")
    bi = text_img([("by ThePsychDr", bf, CYAN + (255,), int(sizes["by"] * 1.25))], int(bf.getlength("by ThePsychDr")) + 8)
    items.append(("by", split_alpha(bi), 1.0, int(sizes["by"] * 1.25), bi.width))
    ff = get_font(sizes["free"], "Semibold")
    fl = wrap_segments(ff, "Free · Open Source · No Root · No Account", maxw)
    fi = text_img([(l, ff, (236, 240, 246, 255), int(sizes["free"] * 1.3)) for l in fl], maxw)
    items.append(("free", split_alpha(fi), 1.6, int(sizes["free"] * 1.3) * len(fl), maxw, fl, ff))
    tsf = get_font(sizes["tested"], "Regular")
    tl = wrap_segments(tsf, "Tested on S95B (Tizen 6.5) · Run /probe on your TV", maxw)
    tsi = text_img([(l, tsf, (150, 163, 178, 255), int(sizes["tested"] * 1.35)) for l in tl], maxw)
    items.append(("tested", split_alpha(tsi), 2.2, int(sizes["tested"] * 1.35) * len(tl), maxw, tl, tsf))
    gaps = {"icon": 40, "title": 14, "by": 56, "free": 20, "tested": 0}
    total = sum(it[3] + gaps[it[0]] for it in items)
    y = (H - total) // 2 - (20 if layout == "h" else 0)
    placed = []
    for it in items:
        kind = it[0]
        w = it[4]
        if kind in ("free", "tested"):
            lines, f = it[5], it[6]
            pitch = it[3] // len(lines)
            # re-draw centred lines
            im = Image.new("RGBA", (maxw, it[3] + 8), (0, 0, 0, 0))
            d = ImageDraw.Draw(im)
            fill = (236, 240, 246, 255) if kind == "free" else (150, 163, 178, 255)
            for li, l in enumerate(lines):
                d.text(((maxw - f.getlength(l)) / 2, li * pitch), l, font=f, fill=fill)
            img = split_alpha(im)
            x = (W - maxw) // 2
        else:
            img = it[1]
            x = (W - w) // 2
        placed.append((kind, img, x, y, it[2], w, it[3]))
        y += it[3] + gaps[kind]
    ctx.end_cache[layout] = placed
    return placed


def draw_end(ctx, canvas, layout, t):
    for kind, img, x, y, t_in, w, h in end_items(ctx, layout):
        k = smooth((t - 40.0 - t_in) / 0.6)
        paste_faded(canvas, img, x, y + (1 - k) * 20, k)


def _job(a):
    layout, i = a
    return _render_safe(layout, i)


def _render_safe(layout, i):
    return render(_CTX, layout, i)


# --------------------------------------------------------------------------------------------- validation
def validate_layout(ctx):
    problems = []
    for key in LAYOUTS:
        Lo = ctx.layout(key)
        for s in SCENES:
            blk = Lo.blocks[s["key"]]
            bx0, by0, bx1, by1 = blk["x"], blk["y"], blk["x"] + blk["w"], blk["y"] + blk["h"]
            if bx0 < 40 or bx1 > Lo.W - 40 or by0 < 40 or by1 > Lo.H - 40:
                problems.append("%s/%s: text block %s outside safe area" % (key, s["key"], (bx0, by0, bx1, by1)))
            if key == "h" and by0 < 150:
                problems.append("%s/%s: block collides with logo" % (key, s["key"]))
            if key == "v" and by0 < Lo.logo_pos[1] + 70:
                problems.append("%s/%s: block collides with logo" % (key, s["key"]))
            t = s.get("head_in", s["t0"] + 0.2)
            while t <= s["t1"] - 0.3:
                if s["key"] != "teaser":
                    (px, py, pw, ph), _ = phone_rect(key, t)
                    if px < bx1 + 24 and px + pw > bx0 - 24 and py < by1 + 24 and py + ph > by0 - 24:
                        problems.append("%s/%s t=%.2f: phone overlaps caption block (phone %s block %s)" %
                                        (key, s["key"], t, tuple(int(v) for v in (px, py, pw, ph)), (bx0, by0, bx1, by1)))
                        break
                t += 0.1
        print("layout %s: block bottoms %s" % (key, {s["key"]: Lo.blocks[s["key"]]["y"] + Lo.blocks[s["key"]]["h"] for s in SCENES}))
        # teaser phones vs teaser block
        blk = Lo.blocks["teaser"]
        for s_, cx, cy in teaser_rects(key):
            fw, fh = (SCR_W + 2 * PH_M) * s_, (SCR_H + 2 * PH_M) * s_
            x0, y0, x1, y1 = cx - fw / 2, cy - fh / 2 - 8, cx + fw / 2, cy + fh / 2 + 90
            if x0 < blk["x"] + blk["w"] + 24 and x1 > blk["x"] - 24 and y0 < blk["y"] + blk["h"] + 24 and y1 > blk["y"] - 24:
                problems.append("%s: teaser phone overlaps text block" % key)
            if x0 < 20 or x1 > Lo.W - 20 or y1 > Lo.H - 10:
                problems.append("%s: teaser phone/label off canvas (%s)" % (key, (x0, y0, x1, y1)))
    return problems


# --------------------------------------------------------------------------------------------- encoding
def ffmpeg_writer(out, W, H, dur):
    cmd = ["ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", "%dx%d" % (W, H), "-r", str(FPS),
           "-i", "-", "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo", "-t", "%.3f" % dur,
           "-vf", "scale=in_range=full:out_range=tv:out_color_matrix=bt709:flags=accurate_rnd+full_chroma_int,format=yuv420p",
           "-c:v", "libx264", "-preset", "slow", "-crf", "16", "-profile:v", "high", "-r", str(FPS), "-g", "120",
           "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-color_range", "tv",
           "-c:a", "aac", "-b:a", "128k", "-ar", "48000", "-ac", "2", "-shortest",
           "-movflags", "+faststart", "-map_metadata", "-1", "-fflags", "+bitexact", "-flags:v", "+bitexact", "-flags:a", "+bitexact",
           out]
    return subprocess.Popen(cmd, stdin=subprocess.PIPE)


def render_format(work, layout, out, procs, frames=None):
    L = LAYOUTS[layout]
    n = int(round(DUR * FPS)) if frames is None else frames
    ff = ffmpeg_writer(out, L["W"], L["H"], n / FPS)
    ctx = mp.get_context("spawn")
    with ctx.Pool(procs, initializer=_init, initargs=(work,)) as pool:
        for k, buf in enumerate(pool.imap(_job, [(layout, i) for i in range(n)], chunksize=10)):
            ff.stdin.write(buf)
            if k % 300 == 0:
                print("  %s frame %d/%d" % (layout, k, n), flush=True)
    ff.stdin.close()
    if ff.wait() != 0:
        raise SystemExit("ffmpeg failed for " + out)


def splice_tv(master, tv_clip, tv_at, W, H, out):
    """Insert a real TV clip into a finished master at tv_at seconds (re-encode, silent stereo AAC)."""
    probe = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", tv_clip],
                           capture_output=True, text=True, check=True)
    total = DUR + float(probe.stdout.strip())
    vf = ("[0:v]trim=0:{a},setpts=PTS-STARTPTS[a];"
          "[1:v]scale={W}:{H}:force_original_aspect_ratio=decrease,pad={W}:{H}:(ow-iw)/2:(oh-ih)/2:black,fps=60,setsar=1,"
          "fade=t=in:d=0.3,setpts=PTS-STARTPTS[tv];"
          "[0:v]trim={a},setpts=PTS-STARTPTS[b];[a][tv][b]concat=n=3:v=1:a=0,format=yuv420p[v]").format(a=tv_at, W=W, H=H)
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", master, "-i", tv_clip, "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo",
                    "-filter_complex", vf, "-map", "[v]", "-map", "2:a", "-t", "%.3f" % total, "-r", "60",
                    "-c:v", "libx264", "-preset", "slow", "-crf", "16", "-profile:v", "high", "-pix_fmt", "yuv420p",
                    "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709",
                    "-c:a", "aac", "-b:a", "128k", "-ar", "48000", "-ac", "2", "-movflags", "+faststart",
                    "-map_metadata", "-1", "-fflags", "+bitexact", "-flags:v", "+bitexact", "-flags:a", "+bitexact", out], check=True)


def make_preview(src, out):
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", src, "-vf", "scale=1280:720:flags=lanczos,fps=30,format=yuv420p",
                    "-c:v", "libx264", "-preset", "slow", "-crf", "27", "-maxrate", "1500k", "-bufsize", "3000k",
                    "-profile:v", "high", "-c:a", "aac", "-b:a", "64k", "-ar", "48000", "-ac", "2",
                    "-movflags", "+faststart", "-map_metadata", "-1", "-fflags", "+bitexact", "-flags:v", "+bitexact",
                    "-flags:a", "+bitexact", out], check=True)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--work", default=os.path.join(tempfile.gettempdir(), "panelpilot_demo_work"), help="scratch folder (keep it outside the repo)")
    ap.add_argument("--out", default=None, help="output folder (default: <work>/out)")
    ap.add_argument("--web", default=os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "web"))
    ap.add_argument("--chrome", default=os.environ.get("CHROME", CHROME_DEFAULT))
    ap.add_argument("--formats", default="h,v", help="h = 16:9, v = 9:16")
    ap.add_argument("--procs", type=int, default=max(2, (os.cpu_count() or 4) - 1))
    ap.add_argument("--reuse-capture", action="store_true", help="skip browser capture and reuse <work>/meta.json")
    ap.add_argument("--snap", default="", help="comma list of seconds: write PNG stills instead of video")
    ap.add_argument("--tv-clip", default=None, help="optional real TV clip to splice in")
    ap.add_argument("--tv-at", type=float, default=35.0, help="where in the timeline to splice the TV clip (seconds)")
    ap.add_argument("--no-preview", action="store_true")
    a = ap.parse_args()
    work = os.path.abspath(a.work)
    out = os.path.abspath(a.out or os.path.join(work, "out"))
    os.makedirs(out, exist_ok=True)
    if not a.reuse_capture or not os.path.exists(os.path.join(work, "meta.json")):
        os.makedirs(work, exist_ok=True)
        capture(work, a.chrome, os.path.abspath(a.web))
    ctx = Ctx(work)
    problems = validate_layout(ctx)
    if problems:
        print("LAYOUT PROBLEMS:\n  " + "\n  ".join(problems))
        raise SystemExit(2)
    fmts = [f for f in a.formats.split(",") if f]
    if a.snap:
        from PIL import Image
        os.makedirs(os.path.join(work, "snaps"), exist_ok=True)
        for f in fmts:
            L = LAYOUTS[f]
            for ts in a.snap.split(","):
                buf = render(ctx, f, int(round(float(ts) * FPS)))
                Image.frombytes("RGB", (L["W"], L["H"]), buf).save(os.path.join(work, "snaps", "%s_%s.png" % (f, ts)))
        print("snaps written to", os.path.join(work, "snaps"))
        return
    names = {"h": "panelpilot_demo_16x9_1080p60.mp4", "v": "panelpilot_demo_9x16_1080p60.mp4"}
    for f in fmts:
        dst = os.path.join(out, names[f])
        target = dst if not a.tv_clip else os.path.join(work, "main_" + f + ".mp4")
        print("rendering", f, "->", target, flush=True)
        render_format(work, f, target, a.procs)
        if a.tv_clip:
            splice_tv(target, a.tv_clip, a.tv_at, LAYOUTS[f]["W"], LAYOUTS[f]["H"], dst)
    if "h" in fmts and not a.no_preview:
        make_preview(os.path.join(out, names["h"]), os.path.join(out, "panelpilot_demo_preview.mp4"))
    print("done:", out)


if __name__ == "__main__":
    main()
