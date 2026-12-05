#!/usr/bin/env python3
"""Bundle web/ into src/res/web/ (one gzipped HTML file + manifest + icons). Standard library only."""
import gzip, math, os, re, shutil, struct, sys, zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
WEB = os.path.join(ROOT, "web")
OUT = os.path.join(ROOT, "src", "res", "web")
SHARED = os.path.join(ROOT, "src", "shared", "res")
MAX_GZ = 12 * 1024
FORBIDDEN = ["tailscale", "cube", "sony", "root", "restart tv", ".170", "?token=", "http://", "https://"]


def read(name):
    with open(os.path.join(WEB, name), encoding="utf-8") as f:
        return f.read()


def min_css(s):
    s = re.sub(r"/\*.*?\*/", "", s, flags=re.S)
    s = re.sub(r"\s+", " ", s)
    s = re.sub(r"\s*([{};,>])\s*", r"\1", s)
    s = s.replace(": ", ":")
    return s.strip()


def min_js(s):
    lines = []
    for ln in s.splitlines():
        t = ln.strip()
        if not t or t.startswith("//"):
            continue
        lines.append(t)
    return "\n".join(lines)


def png(size, pixel_fn, path):
    rows = []
    for y in range(size):
        row = bytearray([0])
        for x in range(size):
            row += bytes(pixel_fn(x, y, size))
        rows.append(bytes(row))
    raw = b"".join(rows)

    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    data = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0))
    data += chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(data)


def icon_pixel(x, y, size):
    """Same design as icon.svg: black rounded square, cyan ring with a gap, centre dot."""
    n = 3
    acc = [0.0, 0.0, 0.0, 0.0]
    s = 180.0 / size
    cyan = (0x35, 0xD6, 0xE8)
    start = math.radians(-70)
    sweep = math.radians(260 / (2 * math.pi * 52) * 360)
    for sy in range(n):
        for sx in range(n):
            px = (x + (sx + 0.5) / n) * s
            py = (y + (sy + 0.5) / n) * s
            # rounded rect (rx = 40)
            qx = max(abs(px - 90) - 50, 0)
            qy = max(abs(py - 90) - 50, 0)
            inside = (qx * qx + qy * qy) <= 40 * 40
            if not inside:
                continue
            col = (0, 0, 0)
            dx, dy = px - 90, py - 90
            r = math.hypot(dx, dy)
            on = False
            if abs(r - 52) <= 6:
                a = (math.atan2(dy, dx) - start) % (2 * math.pi)
                on = a <= sweep
            for end in (0.0, sweep):
                ea = start + end
                ex, ey = 52 * math.cos(ea), 52 * math.sin(ea)
                if math.hypot(dx - ex, dy - ey) <= 6:
                    on = True
            if r <= 9:
                on = True
            if on:
                col = cyan
            acc[0] += col[0]; acc[1] += col[1]; acc[2] += col[2]; acc[3] += 255
    a = acc[3] / (n * n)
    if a == 0:
        return (0, 0, 0, 0)
    cnt = acc[3] / 255.0
    return (int(acc[0] / cnt), int(acc[1] / cnt), int(acc[2] / cnt), int(a))


def main():
    html = read("index.html")
    html = html.replace("/*CSS*/", min_css(read("app.css")))
    html = html.replace("/*JS*/", min_js(read("app.js")))
    html = re.sub(r">\s*\n\s*<", "><", html)
    low = html.lower()
    for word in FORBIDDEN:
        if word in low:
            print("FORBIDDEN string in web bundle:", word)
            return 1

    os.makedirs(OUT, exist_ok=True)
    gz_path = os.path.join(OUT, "index.html.gz")
    with open(gz_path, "wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, compresslevel=9, mtime=0) as g:
            g.write(html.encode("utf-8"))
    for name in ("manifest.webmanifest", "icon.svg"):
        shutil.copyfile(os.path.join(WEB, name), os.path.join(OUT, name))
    png(180, icon_pixel, os.path.join(OUT, "apple-touch-icon.png"))
    png(117, icon_pixel, os.path.join(SHARED, "panelpilot.png"))

    size = os.path.getsize(gz_path)
    print("index.html raw: %d bytes, gzipped: %d bytes (limit %d)" % (len(html.encode("utf-8")), size, MAX_GZ))
    for name in sorted(os.listdir(OUT)):
        print("  %-24s %d bytes" % (name, os.path.getsize(os.path.join(OUT, name))))
    if size >= MAX_GZ:
        print("FAIL: gzipped UI is too large")
        return 1
    print("OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
