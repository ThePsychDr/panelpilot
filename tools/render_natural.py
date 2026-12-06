#!/usr/bin/env python3
"""Record a raw, natural phone screen-recording style demo of the PanelPilot web UI.

Zero title cards, zero marketing captions, zero promo transitions. Drives the real
web/ UI in headless Chrome with smooth scrolling and real clicks, then encodes
9:16 (vertical phone recording) and 16:9 (desktop Reddit/X) MP4s with stripped metadata.
"""
import argparse
import base64
import http.server
import io
import json
import os
import socketserver
import subprocess
import sys
import threading
import time
from pathlib import Path
from PIL import Image, ImageDraw
from playwright.sync_api import sync_playwright

REPO = Path(__file__).resolve().parent.parent
WEB_DIR = REPO / "web"

SAMPLE_LAUNCHER = {
    "version": "1.0.0",
    "app_layer": {
        "max_tile": 40,
        "count": 17,
        "list": [
            {"id": "TVPLUS", "p": "f", "component_id": "s/livetv@TVPLUS", "t": "tv"},
            {"id": "3201907018807", "p": "t", "component_id": "d/webapp@3201907018807", "t": "app"},
            {"id": "3201910019365", "p": "f", "component_id": "d/webapp@3201910019365", "t": "app"},
            {"id": "3201901017640", "p": "f", "component_id": "d/webapp@3201901017640", "t": "app"},
            {"id": "3201601007625", "p": "f", "component_id": "d/webapp@3201601007625", "t": "app"},
            {"id": "3201807016597", "p": "f", "component_id": "d/webapp@3201807016597", "t": "app"},
            {"id": "111299001912", "p": "f", "component_id": "d/webapp@111299001912", "t": "app"},
            {"id": "3201908019041", "p": "f", "component_id": "d/webapp@3201908019041", "t": "app"},
            {"id": "3202006020991", "p": "f", "component_id": "d/webapp@3202006020991", "t": "app"},
            {"id": "3201707014448", "p": "f", "component_id": "d/webapp@3201707014448", "t": "app"},
            {"id": "3201708014618", "p": "f", "component_id": "d/webapp@3201708014618", "t": "app"},
            {"id": "3201909019211", "p": "f", "component_id": "d/webapp@3201909019211", "t": "app"},
            {"id": "3202010022079", "p": "f", "component_id": "d/webapp@3202010022079", "t": "app"},
            {"id": "3202205027543", "p": "f", "component_id": "d/webapp@3202205027543", "t": "app"},
            {"id": "HDMI3", "p": "f", "component_id": "s/source.layer.hdmi@HDMI3", "t": "src", "src": "15"},
            {"id": "HDMI1", "p": "f", "component_id": "s/source.layer.hdmi@HDMI1", "t": "src", "src": "13"},
            {"id": "HDMI4", "p": "f", "component_id": "s/source.layer.hdmi@HDMI4", "t": "src", "src": "16"},
            {"id": "HDMI2", "p": "f", "component_id": "s/source.layer.hdmi@HDMI2", "t": "src", "src": "14"},
        ],
    },
}


def build_inline_html() -> bytes:
    html = (WEB_DIR / "index.html").read_text(encoding="utf-8")
    css = (WEB_DIR / "app.css").read_text(encoding="utf-8")
    js = (WEB_DIR / "app.js").read_text(encoding="utf-8")
    html = html.replace("/*CSS*/", css).replace("/*JS*/", js)
    return html.encode("utf-8")


class DemoState:
    def __init__(self):
        self.paired = False
        self.token = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        self.status = {
            "ok": True,
            "source": "hdmi4",
            "gameMode": 0,
            "hdr10PlusGaming": 0,
            "hgigMode": 1,
            "hdmiBlackLevel": 2,
            "peakBrightness": 2,
            "pictureMode": 65538,
            "elapsedMs": 18.5,
        }
        self.telem = {
            "ok": True,
            "panelHours": 9317.0,
            "shortComps": 971,
            "shortCompPass": True,
            "shortCompMinSince": 247,
            "longComps": 4,
            "longCompPass": True,
            "longCompHoursSince": 1499.1,
            "pmicErrors": 0,
            "micomErrors": 1,
            "screensaverCount": 2367,
            "screensaverMode": "default",
            "screensaverWorkRemainingSec": 0,
            "socTempC": 62,
            "aveTempC": 63,
            "devIp": "127.0.0.1",
            "elapsedMs": 1.3,
        }
        self.home_rec = "true"
        self.launcher_list = json.dumps(SAMPLE_LAUNCHER)
        self.probe = {
            "probeVersion": 1,
            "app": "dev.thepsychdr.panelpilot",
            "appVersion": "1.0.0",
            "model": {"modelCode": "S95B", "tizenVersion": "6.5"},
            "dbus": {"connected": True, "transport": "gdbus-kdbus", "allowlistedSetters": 29},
            "panelHours": {"rawTicks": 55902, "hoursAssuming6PerHour": 9317.0},
            "smarthub": {"homeRecommendationReadable": True, "launcherListReadable": True},
            "verdict": {
                "level": "full",
                "tilesAvailable": ["panelHealth", "gameBar", "screensaver", "devIp", "smarthub"],
            },
        }


def make_handler(state: DemoState, page_bytes: bytes):
    class H(http.server.BaseHTTPRequestHandler):
        def log_message(self, fmt, *args):
            pass

        def _send(self, code, ctype, data):
            self.send_response(code)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def _json(self, code, obj):
            self._send(code, "application/json", json.dumps(obj).encode("utf-8"))

        def do_GET(self):
            p = self.path.split("?", 1)[0]
            if p == "/":
                return self._send(200, "text/html; charset=utf-8", page_bytes)
            if p == "/manifest.webmanifest":
                return self._send(200, "application/manifest+json", (WEB_DIR / "manifest.webmanifest").read_bytes())
            if p == "/icon.svg":
                return self._send(200, "image/svg+xml", (WEB_DIR / "icon.svg").read_bytes())
            if p == "/health":
                return self._json(200, {"ok": True, "paired": state.paired, "pairingOpen": not state.paired, "allowlistedSetters": 29})
            if p == "/system/telemetry":
                return self._json(200, state.telem)
            if p == "/avoc/status":
                return self._json(200, state.status)
            if p == "/system/smarthub":
                return self._json(200, {"ok": True, "homeRecommendation": state.home_rec, "launcherList": state.launcher_list})
            if p == "/probe":
                return self._json(200, state.probe)
            return self._json(404, {"ok": False})

        def do_POST(self):
            ln = int(self.headers.get("Content-Length", "0"))
            raw = self.rfile.read(ln) if ln else b"{}"
            body = json.loads(raw.decode("utf-8") or "{}")
            p = self.path.split("?", 1)[0]
            if p == "/pair":
                state.paired = True
                return self._json(200, {"ok": True, "token": state.token})
            if p == "/avoc/set":
                m = body.get("method")
                a = body.get("args", [])
                if m == "SetGameMode" and len(a) >= 2:
                    state.status["gameMode"] = a[1]
                elif m == "SetHdr10PlusGaming" and len(a) >= 1:
                    state.status["hdr10PlusGaming"] = a[0]
                elif m == "SetHgigMode" and len(a) >= 2:
                    state.status["hgigMode"] = a[1]
                elif m == "SetHdmiBlackLevel" and len(a) >= 1:
                    state.status["hdmiBlackLevel"] = a[0]
                elif m == "SetPeakBrightness" and len(a) >= 1:
                    state.status["peakBrightness"] = a[0]
                elif m == "SetPictureMode" and len(a) >= 1:
                    state.status["pictureMode"] = a[0]
                return self._json(200, {"ok": True})
            if p == "/system/screensaver":
                if body.get("mode") == "work":
                    mins = int(body.get("minutes", 20))
                    state.telem["screensaverMode"] = "work"
                    state.telem["screensaverWorkRemainingSec"] = mins * 60
                else:
                    state.telem["screensaverMode"] = "default"
                    state.telem["screensaverWorkRemainingSec"] = 0
                return self._json(200, {"ok": True})
            if p == "/system/devip":
                prev = state.telem["devIp"]
                state.telem["devIp"] = body.get("ip", prev)
                return self._json(200, {"ok": True, "previousIp": prev, "devIp": state.telem["devIp"]})
            if p == "/system/smarthub":
                if "homeRecommendation" in body:
                    state.home_rec = body["homeRecommendation"]
                if "launcherList" in body:
                    state.launcher_list = body["launcherList"]
                return self._json(200, {"ok": True})
            return self._json(404, {"ok": False})

    return H


def start_server(state: DemoState):
    page_bytes = build_inline_html()
    httpd = socketserver.TCPServer(("127.0.0.1", 0), make_handler(state, page_bytes))
    port = httpd.server_address[1]
    t = threading.Thread(target=httpd.serve_forever, daemon=True)
    t.start()
    return httpd, port


def find_chrome():
    for p in [
        "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
        "/usr/bin/google-chrome",
        "/usr/bin/chromium",
    ]:
        if os.path.exists(p):
            return p
    return None


def capture_raw_frames(port: int, fps: int = 30):
    """Capture crisp real browser frames at `fps` into an in-memory PNG list."""
    frames = []  # list of PIL.Image (RGB, 780x1688)
    chrome = find_chrome()
    with sync_playwright() as p:
        launch_kw = {"headless": True}
        if chrome:
            launch_kw["executable_path"] = chrome
        browser = p.chromium.launch(**launch_kw)
        ctx = browser.new_context(
            viewport={"width": 390, "height": 844},
            device_scale_factor=2,
            color_scheme="dark",
            accept_downloads=True,
        )
        page = ctx.new_page()
        cdp = ctx.new_cdp_session(page)

        # Auto-confirm dialogs cleanly and inject subtle native-looking touch dot
        page.add_init_script("""
            window.confirm = () => true;
            window.__showTap = (x, y) => {
                let d = document.getElementById('__tapdot');
                if (!d) {
                    d = document.createElement('div');
                    d.id = '__tapdot';
                    d.style.cssText = 'position:fixed;width:32px;height:32px;border-radius:50%;background:rgba(255,255,255,0.34);border:1.5px solid rgba(255,255,255,0.65);pointer-events:none;z-index:99999;transform:translate(-50%,-50%) scale(0.9);transition:opacity 0.12s;';
                    document.body.appendChild(d);
                }
                d.style.left = x + 'px';
                d.style.top = y + 'px';
                d.style.opacity = '1';
            };
            window.__hideTap = () => {
                const d = document.getElementById('__tapdot');
                if (d) d.style.opacity = '0';
            };
        """)

        page.goto(f"http://127.0.0.1:{port}/", wait_until="networkidle")
        page.wait_for_timeout(300)

        def grab(n_frames=1):
            res = cdp.send("Page.captureScreenshot", {"format": "png"})
            img = Image.open(io.BytesIO(base64.b64decode(res["data"]))).convert("RGB")
            for _ in range(n_frames):
                frames.append(img)

        def hold(sec):
            grab(max(1, int(round(sec * fps))))

        def smooth_scroll(target_y, duration=0.8):
            start_y = page.evaluate("window.scrollY")
            steps = max(2, int(round(duration * fps)))
            for i in range(1, steps + 1):
                t = i / steps
                # natural cubic ease-in-out
                e = 3 * t * t - 2 * t * t * t
                y = start_y + (target_y - start_y) * e
                page.evaluate(f"window.scrollTo(0, {y:.1f})")
                grab(1)

        def tap_locator(loc, pause_after=0.75):
            box = loc.bounding_box()
            if not box:
                return
            cx = box["x"] + box["width"] / 2.0
            cy = box["y"] + box["height"] / 2.0
            page.evaluate(f"window.__showTap({cx:.1f}, {cy:.1f})")
            grab(max(2, int(round(0.14 * fps))))
            loc.click()
            page.wait_for_timeout(80)
            grab(max(2, int(round(0.12 * fps))))
            page.evaluate("window.__hideTap()")
            hold(pause_after)

        def card_y(title_prefix, offset=-16):
            return page.evaluate(
                """([pref, off]) => {
                    for (const h2 of document.querySelectorAll('section.card h2')) {
                        if (h2.textContent.toLowerCase().startsWith(pref)) {
                            const r = h2.closest('section.card').getBoundingClientRect();
                            return Math.max(0, window.scrollY + r.top + off);
                        }
                    }
                    return window.scrollY;
                }""",
                [title_prefix.lower(), offset],
            )

        # Beat 1 (0.0-1.9s): Open at top, tap Pair this phone
        hold(0.8)
        tap_locator(page.get_by_role("button", name="Pair this phone"), pause_after=0.75)

        # Beat 2 (1.9-5.3s): Smooth scroll to Panel hours & pixel refresh, natural read
        smooth_scroll(card_y("panel hours", -14), duration=0.65)
        hold(2.6)

        # Beat 3 (5.3-11.2s): Smooth scroll to Game bar and picture, tap toggles
        smooth_scroll(card_y("game bar", -14), duration=0.7)
        hold(0.45)
        game_card = page.locator("section.card", has_text="Game bar and picture")
        tap_locator(game_card.locator("div.row", has_text="Game Mode").get_by_role("button", name="On"), pause_after=0.85)
        tap_locator(game_card.locator("div.row", has_text="HDR10+ Gaming").get_by_role("button", name="Advanced"), pause_after=0.85)
        tap_locator(game_card.locator("div.row", has_text="HDMI Black Level").get_by_role("button", name="Low"), pause_after=0.95)

        # Beat 4 (11.2-15.2s): Smooth scroll to Smart Hub, tap Tidy Smart Hub (18 -> 4 tiles)
        smooth_scroll(card_y("smart hub", -14), duration=0.85)
        hold(0.55)
        tap_locator(page.get_by_role("button", name="Tidy Smart Hub"), pause_after=1.9)

        # Beat 5 (15.2-19.2s): Smooth scroll to Compatibility probe, tap Run
        smooth_scroll(card_y("compatibility probe", -14), duration=0.7)
        hold(0.45)
        tap_locator(page.get_by_role("button", name="Run compatibility probe"), pause_after=0.45)
        smooth_scroll(card_y("compatibility probe", 80), duration=0.65)
        hold(1.6)

        browser.close()
    return frames


def encode_mp4(frames, out_path: Path, width: int, height: int, src_fps: int, out_fps: int, mode: str, crf: int = 18):
    cmd = [
        "ffmpeg", "-y", "-loglevel", "error",
        "-f", "rawvideo", "-pix_fmt", "rgb24",
        "-s", f"{width}x{height}", "-r", str(src_fps), "-i", "-",
        "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo",
        "-vf", f"fps={out_fps},format=yuv420p",
        "-c:v", "libx264", "-preset", "medium", "-crf", str(crf),
        "-profile:v", "high", "-g", str(out_fps * 2),
        "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-color_range", "tv",
        "-c:a", "aac", "-b:a", "128k", "-ar", "48000", "-ac", "2",
        "-shortest", "-movflags", "+faststart",
        "-map_metadata", "-1", "-fflags", "+bitexact", "-flags:v", "+bitexact", "-flags:a", "+bitexact",
        str(out_path),
    ]
    proc = subprocess.Popen(cmd, stdin=subprocess.PIPE)
    cache = {}
    for im in frames:
        key = id(im)
        raw = cache.get(key)
        if raw is None:
            if mode == "9x16":
                # Pure full-bleed phone screen recording (1080x1920), no captions or title cards
                canvas = Image.new("RGB", (width, height), (0, 0, 0))
                scale = min(width / im.width, height / im.height)
                nw, nh = int(round(im.width * scale)), int(round(im.height * scale))
                res = im.resize((nw, nh), Image.Resampling.LANCZOS)
                canvas.paste(res, ((width - nw) // 2, (height - nh) // 2))
            else:
                # 16:9 clean dark canvas with raw phone recording centered, zero marketing overlays
                canvas = Image.new("RGB", (width, height), (6, 8, 11))
                target_h = int(height * 0.94)
                scale = target_h / im.height
                nw, nh = int(round(im.width * scale)), target_h
                res = im.resize((nw, nh), Image.Resampling.LANCZOS)
                px, py = (width - nw) // 2, (height - nh) // 2
                draw = ImageDraw.Draw(canvas)
                draw.rounded_rectangle(
                    [px - 3, py - 3, px + nw + 2, py + nh + 2],
                    radius=18,
                    outline=(38, 46, 58),
                    width=2,
                )
                canvas.paste(res, (px, py))
            raw = canvas.tobytes()
            cache[key] = raw
        proc.stdin.write(raw)
    proc.stdin.close()
    rc = proc.wait()
    if rc != 0:
        raise RuntimeError(f"ffmpeg failed ({rc}) for {out_path}")


def make_contact_sheet(frames, out_path: Path):
    idxs = [int(i * (len(frames) - 1) / 5) for i in range(6)]
    tw, th = 260, 562
    sheet = Image.new("RGB", (tw * 6 + 14 * 7, th + 28), (12, 14, 18))
    for i, idx in enumerate(idxs):
        im = frames[idx].resize((tw, th), Image.Resampling.LANCZOS)
        sheet.paste(im, (14 + i * (tw + 14), 14))
    sheet.save(out_path, quality=88)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True, help="Output directory")
    ap.add_argument("--sheet", default="", help="Optional contact sheet jpg path")
    args = ap.parse_args()
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)

    state = DemoState()
    httpd, port = start_server(state)
    try:
        t0 = time.time()
        frames = capture_raw_frames(port, fps=30)
        dur = len(frames) / 30.0
        print(f"captured {len(frames)} frames ({dur:.2f}s) in {time.time()-t0:.1f}s")
    finally:
        httpd.shutdown()

    if args.sheet:
        make_contact_sheet(frames, Path(args.sheet))

    p916 = out / "panelpilot_natural_9x16_60fps.mp4"
    p169 = out / "panelpilot_natural_16x9_60fps.mp4"
    pprev = out / "panelpilot_natural_preview.mp4"

    encode_mp4(frames, p916, 1080, 1920, src_fps=30, out_fps=60, mode="9x16", crf=18)
    encode_mp4(frames, p169, 1920, 1080, src_fps=30, out_fps=60, mode="16x9", crf=18)
    encode_mp4(frames, pprev, 540, 960, src_fps=30, out_fps=30, mode="9x16", crf=24)

    for p in (p916, p169, pprev):
        print(f"OUT: {p.name} {p.stat().st_size} bytes")


if __name__ == "__main__":
    main()
