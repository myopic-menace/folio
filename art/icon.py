from PIL import Image, ImageDraw, ImageFilter, ImageChops
import math, os, sys
S = 432 * 2  # supersample
out = sys.argv[1]
os.makedirs(out, exist_ok=True)

def lerp(a, b, t): return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(len(a)))

# background: deep navy with soft cyan + violet glows
bg = Image.new("RGBA", (S, S))
px = bg.load()
for y in range(S):
    for x in range(S):
        t = (x + y) / (2 * S)
        c = lerp((14, 20, 34), (6, 9, 16), t)
        dx, dy = (x - S * .30) / S, (y - S * .22) / S
        g = max(0, 1 - math.hypot(dx, dy) / .55) ** 2
        dx2, dy2 = (x - S * .80) / S, (y - S * .85) / S
        g2 = max(0, 1 - math.hypot(dx2, dy2) / .5) ** 2
        c = (int(c[0] + 10 * g + 40 * g2), int(c[1] + 70 * g + 10 * g2), int(c[2] + 90 * g + 60 * g2))
        px[x, y] = c + (255,)
bg.resize((432, 432), Image.LANCZOS).save(f"{out}/icon_bg.png")

def book(mono=False):
    fg = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    cx, cy = S / 2, S / 2 + S * .02
    w, h = S * .245, S * .29   # each page
    sag = S * .035
    def page(sign):
        pts = []
        n = 40
        for i in range(n + 1):  # top edge curve
            t = i / n
            x = cx + sign * w * t
            y = cy - h / 2 - sag * math.sin(math.pi * t) + sag * t * .6
            pts.append((x, y))
        for i in range(n, -1, -1):  # bottom edge
            t = i / n
            x = cx + sign * w * t
            y = cy + h / 2 - sag * math.sin(math.pi * t) * .7 + sag * t * .6
            pts.append((x, y))
        return pts
    glow = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    for sgn in (-1, 1):
        gd.polygon(page(sgn), fill=(61, 220, 255, 255))
    glow = glow.filter(ImageFilter.GaussianBlur(S * .04))
    if not mono:
        a = glow.split()[3].point(lambda v: int(v * .55))
        glow.putalpha(a)
        fg = Image.alpha_composite(fg, glow)
    layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    for sgn in (-1, 1):
        fill = (255, 255, 255, 255) if mono else ((225, 248, 255, 70) if sgn < 0 else (200, 240, 255, 55))
        d.polygon(page(sgn), fill=fill)
        if not mono:
            d.line(page(sgn) + [page(sgn)[0]], fill=(150, 235, 255, 230), width=int(S * .008), joint="curve")
    # text lines on pages
    lw = int(S * .009)
    for sgn in (-1, 1):
        for k in range(4):
            y0 = cy - h / 2 + h * (.25 + k * .17)
            x1, x2 = cx + sgn * w * .2, cx + sgn * w * (.82 if k != 3 else .55)
            col = (0, 0, 0, 0) if mono else (180, 240, 255, 150)
            def yy(x):
                t = abs(x - cx) / w
                return y0 - sag * math.sin(math.pi * t) * .85 + sag * t * .6
            seg = [(x1 + (x2 - x1) * i / 20, yy(x1 + (x2 - x1) * i / 20)) for i in range(21)]
            d.line(seg, fill=col, width=lw)
    # spine
    d.line([(cx, cy - h / 2 + sag * .2), (cx, cy + h / 2 + sag * .1)], fill=(0, 0, 0, 0) if mono else (255, 255, 255, 240), width=int(S * .007))
    if mono:
        # mono: cut text lines + spine out of solid shape
        cut = Image.new("L", (S, S), 0)
        cd = ImageDraw.Draw(cut)
        for sgn in (-1, 1):
            for k in range(4):
                y0 = cy - h / 2 + h * (.25 + k * .17)
                x1, x2 = cx + sgn * w * .2, cx + sgn * w * (.82 if k != 3 else .55)
                def yy(x):
                    t = abs(x - cx) / w
                    return y0 - sag * math.sin(math.pi * t) * .85 + sag * t * .6
                cd.line([(x1 + (x2 - x1) * i / 20, yy(x1 + (x2 - x1) * i / 20)) for i in range(21)], fill=255, width=lw)
        cd.line([(cx, cy - h / 2), (cx, cy + h / 2 + sag)], fill=255, width=int(S * .012))
        a = ImageChops.subtract(layer.split()[3], cut)
        layer.putalpha(a)
    fg = Image.alpha_composite(fg, layer)
    return fg.resize((432, 432), Image.LANCZOS)

book().save(f"{out}/icon_fg.png")
book(True).save(f"{out}/icon_mono.png")
# preview composite (circle mask) for checking
prev = Image.alpha_composite(Image.open(f"{out}/icon_bg.png"), Image.open(f"{out}/icon_fg.png"))
m = Image.new("L", (432, 432), 0); ImageDraw.Draw(m).ellipse((36, 36, 396, 396), fill=255)
p = Image.new("RGBA", (432, 432), (40, 40, 40, 255)); p.paste(prev, (0, 0), m)
p.save(sys.argv[2] if len(sys.argv) > 2 else "/tmp/preview.png")
