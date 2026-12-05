#!/usr/bin/env python3
"""生成 FastDrop 的图标（纯 Python 写 PNG，不依赖 Pillow）。"""
import zlib, struct, math, os

GREEN = (61, 220, 132, 255)
WHITE = (255, 255, 255, 255)
CLEAR = (0, 0, 0, 0)


def png(path, w, h, px):
    raw = b""
    for y in range(h):
        raw += b"\x00" + bytes(v for px_row in [px[y]] for pix in px_row for v in pix)
    def chunk(t, d):
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    data = (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))
    with open(path, "wb") as f:
        f.write(data)


def canvas(w, h, color):
    return [[list(color) for _ in range(w)] for _ in range(h)]


def blend(px, x, y, color):
    h = len(px); w = len(px[0])
    if 0 <= x < w and 0 <= y < h:
        a = color[3] / 255.0
        d = px[y][x]
        for i in range(4):
            d[i] = int(color[i] * a + d[i] * (1 - a))
        d[3] = 255


def round_rect(px, x0, y0, x1, y1, r, color):
    for y in range(int(y0), int(y1)):
        for x in range(int(x0), int(x1)):
            # 圆角判定
            cx = min(max(x, x0 + r), x1 - r - 1)
            cy = min(max(y, y0 + r), y1 - r - 1)
            if (x - cx) ** 2 + (y - cy) ** 2 <= r * r:
                blend(px, x, y, color)


def triangle(px, ax, ay, bx, by, cx, cy, color):
    minx = int(min(ax, bx, cx)); maxx = int(max(ax, bx, cx))
    miny = int(min(ay, by, cy)); maxy = int(max(ay, by, cy))
    def sign(px1, py1, px2, py2, px3, py3):
        return (px1 - px3) * (py2 - py3) - (px2 - px3) * (py1 - py3)
    for y in range(miny, maxy + 1):
        for x in range(minx, maxx + 1):
            d1 = sign(x, y, ax, ay, bx, by)
            d2 = sign(x, y, bx, by, cx, cy)
            d3 = sign(x, y, cx, cy, ax, ay)
            neg = d1 < 0 or d2 < 0 or d3 < 0
            pos = d1 > 0 or d2 > 0 or d3 > 0
            if not (neg and pos):
                blend(px, x, y, color)


def draw_arrow(px, w, h, scale):
    """向上箭头 + 底部托盘。"""
    cx = w / 2.0
    stem_w = 0.13 * w
    stem_top = 0.52 * h
    stem_bot = 0.72 * h
    for y in range(int(stem_top), int(stem_bot)):
        for x in range(int(cx - stem_w / 2), int(cx + stem_w / 2)):
            blend(px, x, y, WHITE)
    triangle(px, cx, 0.26 * h, cx - 0.20 * w, 0.55 * h, cx + 0.20 * w, 0.55 * h, WHITE)
    # 托盘
    ty0 = int(0.78 * h); ty1 = int(0.84 * h)
    for y in range(ty0, ty1):
        for x in range(int(0.26 * w), int(0.74 * w)):
            blend(px, x, y, WHITE)


def icon_launcher(path):
    n = 192
    px = canvas(n, n, CLEAR)
    round_rect(px, 8, 8, n - 8, n - 8, 34, GREEN)
    draw_arrow(px, n, n, 1.0)
    png(path, n, n, px)


def icon_stat(path):
    n = 48
    px = canvas(n, n, CLEAR)
    draw_arrow(px, n, n, 1.0)
    png(path, n, n, px)


if __name__ == "__main__":
    base = os.path.dirname(os.path.abspath(__file__))
    d = os.path.join(base, "res", "drawable")
    os.makedirs(d, exist_ok=True)
    icon_launcher(os.path.join(d, "ic_launcher.png"))
    icon_stat(os.path.join(d, "ic_stat.png"))
    print("icons:", os.listdir(d))
