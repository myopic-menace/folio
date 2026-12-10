"""Folio icon concepts. Each concept renders background + foreground layers (adaptive icon, 108dp => 432px)."""
import math, sys, os
import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageChops, ImageFont

SS = 3
N = 432
S = N * SS

CYAN = (61, 220, 255)
VIOLET = (167, 139, 250)
CORAL = (255, 156, 143)
MINT = (125, 235, 192)


def blank():
    return Image.new("RGBA", (S, S), (0, 0, 0, 0))


def mask_from(draw_fn):
    m = Image.new("L", (S, S), 0)
    draw_fn(ImageDraw.Draw(m))
    return m


def lin(c1, c2, a1, a2, angle_deg=135, mask=None):
    """Linear gradient RGBA (colors + alphas) across the canvas, optionally clipped by mask."""
    y, x = np.mgrid[0:S, 0:S].astype(np.float32) / S
    a = math.radians(angle_deg)
    t = (x * math.cos(a) + y * math.sin(a))
    t = (t - t.min()) / (t.max() - t.min())
    rgb = np.zeros((S, S, 4), np.float32)
    for i in range(3):
        rgb[..., i] = c1[i] + (c2[i] - c1[i]) * t
    rgb[..., 3] = (a1 + (a2 - a1) * t) * 255
    if mask is not None:
        rgb[..., 3] *= np.asarray(mask, np.float32) / 255
    return Image.fromarray(rgb.clip(0, 255).astype(np.uint8), "RGBA")


def lin_box(c1, c2, a1, a2, box, vertical=True, mask=None):
    """Gradient spanning a bounding box (x0,y0,x1,y1) instead of the whole canvas."""
    y, x = np.mgrid[0:S, 0:S].astype(np.float32)
    x0, y0, x1, y1 = box
    t = (y - y0) / max(1, (y1 - y0)) if vertical else (x - x0) / max(1, (x1 - x0))
    t = t.clip(0, 1)
    rgb = np.zeros((S, S, 4), np.float32)
    for i in range(3):
        rgb[..., i] = c1[i] + (c2[i] - c1[i]) * t
    rgb[..., 3] = (a1 + (a2 - a1) * t) * 255
    if mask is not None:
        rgb[..., 3] *= np.asarray(mask, np.float32) / 255
    return Image.fromarray(rgb.clip(0, 255).astype(np.uint8), "RGBA")


def radial(cx, cy, r, color, alpha):
    y, x = np.mgrid[0:S, 0:S].astype(np.float32)
    d = np.sqrt((x - cx * S) ** 2 + (y - cy * S) ** 2) / (r * S)
    a = (1 - d).clip(0, 1) ** 2 * alpha * 255
    out = np.zeros((S, S, 4), np.float32)
    out[..., :3] = color
    out[..., 3] = a
    return Image.fromarray(out.clip(0, 255).astype(np.uint8), "RGBA")


def comp(*layers):
    out = blank()
    for l in layers:
        out = Image.alpha_composite(out, l)
    return out


def solid(color, mask, alpha=1.0):
    img = Image.new("RGBA", (S, S), color + (0,))
    img.putalpha(mask.point(lambda v: int(v * alpha)))
    return img


def edge(mask, width):
    """Inner rim band of a shape."""
    er = mask.filter(ImageFilter.MinFilter(int(width) | 1))
    return ImageChops.subtract(mask, er)


def glass(mask, tint=(255, 255, 255), top=0.30, bottom=0.08, rim=CYAN, rim_alpha=0.95, angle=115, box=None, specular=True):
    """A frosted glass pane: gradient body, bright rim light top-left fading bottom-right, soft inner glow."""
    body = lin((255, 255, 255), tint, top, bottom, angle, mask) if box is None else lin_box((255, 255, 255), tint, top, bottom, box, True, mask)
    rimband = edge(mask, S * 0.012).filter(ImageFilter.GaussianBlur(S * 0.0015))
    rim_l = lin(rim, (255, 255, 255), rim_alpha, rim_alpha * 0.35, angle + 180, rimband)
    inner = edge(mask, S * 0.05).filter(ImageFilter.GaussianBlur(S * 0.02))
    inner = ImageChops.multiply(inner, mask)
    inner_l = solid(rim, inner, 0.18)
    layers = [body, inner_l, rim_l]
    if specular:
        sp = mask_from(lambda d: d.polygon([(S * .0, S * .55), (S * .55, S * .0), (S * .66, S * .0), (S * .0, S * .66)], fill=255))
        sp = ImageChops.multiply(sp.filter(ImageFilter.GaussianBlur(S * .01)), mask)
        layers.append(solid((255, 255, 255), sp, 0.07))
    return comp(*layers)


def shadow(mask, dy=0.02, blur=0.03, alpha=0.55):
    sh = Image.new("L", (S, S), 0)
    sh.paste(mask, (0, int(S * dy)))
    sh = sh.filter(ImageFilter.GaussianBlur(S * blur))
    return solid((0, 0, 0), sh, alpha)


def glow(mask, color, blur=0.05, alpha=0.6):
    g = mask.filter(ImageFilter.GaussianBlur(S * blur))
    return solid(color, g, alpha)


def background(c1=CYAN, c2=VIOLET):
    base = lin((16, 23, 38), (5, 7, 12), 1, 1, 120)
    return comp(base, radial(.22, .12, .75, c1, .42), radial(.95, .98, .7, c2, .35), radial(.5, 1.1, .5, c1, .10))


def rrect(box, r):
    return mask_from(lambda d: d.rounded_rectangle([b * S for b in box], radius=r * S, fill=255))


def rotated(mask, deg, center=(.5, .5)):
    return mask.rotate(deg, resample=Image.BICUBIC, center=(center[0] * S, center[1] * S))


def text_lines(box, n, width_frac=(1, 1, 1, .6), thick=.012, gap=.045):
    def f(d):
        x0, y0, x1, y1 = box
        for i in range(n):
            w = (x1 - x0) * width_frac[i % len(width_frac)]
            y = y0 + i * gap
            d.rounded_rectangle([x0 * S, y * S, (x0 + w) * S, (y + thick) * S], radius=thick * S / 2, fill=255)
    return mask_from(f)


# ---------------------------------------------------------------- concepts
def concept_codex():
    """A: refined open book — two curved glass pages, glowing spine, etched lines."""
    cx, cy = .5, .53
    w, h, sag = .25, .30, .045

    def page(sign):
        pts = []
        for i in range(41):
            t = i / 40
            pts.append(((cx + sign * w * t) * S, (cy - h / 2 - sag * math.sin(math.pi * t * .9) + sag * .5 * t) * S))
        for i in range(40, -1, -1):
            t = i / 40
            pts.append(((cx + sign * w * t) * S, (cy + h / 2 - sag * .8 * math.sin(math.pi * t * .9) + sag * .5 * t) * S))
        return mask_from(lambda d: d.polygon(pts, fill=255))
    L, R = page(-1), page(1)
    both = ImageChops.lighter(L, R)
    lines = []
    for sign, m in ((-1, L), (1, R)):
        def f(d, sign=sign):
            for k in range(5):
                y0 = cy - h / 2 + h * (.24 + k * .13)
                x1, x2 = cx + sign * w * .16, cx + sign * w * (.84 if k != 4 else .56)
                pts = []
                for i in range(21):
                    x = x1 + (x2 - x1) * i / 20
                    t = abs(x - cx) / w
                    pts.append((x * S, (y0 - sag * math.sin(math.pi * t * .9) * .9 + sag * .5 * t) * S))
                d.line(pts, fill=255, width=int(S * .011), joint="curve")
        lines.append(ImageChops.multiply(mask_from(f), m))
    tl = ImageChops.lighter(*lines)
    spine = mask_from(lambda d: d.line([(cx * S, (cy - h / 2 + .01) * S), (cx * S, (cy + h / 2 + .012) * S)], fill=255, width=int(S * .012)))
    fg = comp(glow(both, CYAN, .06, .55), shadow(both, .025, .025, .5),
              glass(L, (190, 235, 255), .34, .12), glass(R, (170, 215, 255), .26, .08, angle=100),
              solid((215, 248, 255), tl, .55), glow(spine, CYAN, .012, .9), solid((255, 255, 255), spine, .95))
    return background(), fg


def concept_fan():
    """B: three fanned glass pages, front page carries text and a bookmark ribbon."""
    base = (.33, .24, .67, .78)
    back = rotated(rrect(base, .035), 16, (.5, .85))
    mid = rotated(rrect(base, .035), 6, (.5, .85))
    front = rotated(rrect(base, .035), -5, (.5, .85))
    lines = rotated(text_lines((.385, .40, .62, .70), 6, (1, .92, 1, .8, 1, .55), .013, .05), -5, (.5, .85))
    ribbon_shape = mask_from(lambda d: d.polygon([(.55 * S, .22 * S), (.615 * S, .22 * S), (.615 * S, .375 * S), (.5825 * S, .345 * S), (.55 * S, .375 * S)], fill=255))
    ribbon = rotated(ribbon_shape, -5, (.5, .85))
    lines = ImageChops.subtract(lines, ribbon.filter(ImageFilter.MaxFilter(9)))
    fg = comp(glow(front, CYAN, .07, .35),
              shadow(back, .02, .02, .4), glass(back, (167, 139, 250), .14, .05, rim=VIOLET, rim_alpha=.6, specular=False),
              shadow(mid, .02, .02, .45), glass(mid, (140, 200, 255), .18, .06, rim=(140, 200, 255), rim_alpha=.7, specular=False),
              shadow(front, .025, .025, .55), glass(front, (200, 240, 255), .34, .12),
              solid((220, 248, 255), ImageChops.multiply(lines, front), .5),
              glow(ribbon, CYAN, .015, .9), lin_box((150, 240, 255), CYAN, 1, 1, (0, .2 * S, S, .38 * S), True, ribbon))
    return background(), fg


def concept_ribbon():
    """C: one tall glass page with a glowing bookmark ribbon — minimal."""
    page = rrect((.30, .20, .70, .80), .05)
    corner = mask_from(lambda d: d.polygon([(.70 * S, .30 * S), (.60 * S, .20 * S), (.70 * S, .20 * S)], fill=255))
    page = ImageChops.subtract(page, corner)
    fold = mask_from(lambda d: d.polygon([(.60 * S, .20 * S), (.60 * S, .28 * S), (.70 * S, .30 * S)], fill=255))
    fold = ImageChops.multiply(fold, rrect((.5, .1, .8, .4), .03))
    lines = text_lines((.37, .43, .63, .72), 6, (1, .9, 1, .75, 1, .5), .013, .048)
    rib = mask_from(lambda d: d.polygon([(.40 * S, .16 * S), (.48 * S, .16 * S), (.48 * S, .40 * S), (.44 * S, .36 * S), (.40 * S, .40 * S)], fill=255))
    lines = ImageChops.subtract(lines, rib.filter(ImageFilter.MaxFilter(11)))
    fg = comp(glow(page, CYAN, .07, .3), shadow(page, .03, .03, .55), glass(page, (190, 230, 255), .32, .10),
              glass(fold, (255, 255, 255), .55, .25, specular=False),
              solid((220, 248, 255), lines, .5),
              shadow(rib, .012, .01, .5), glow(rib, CYAN, .03, .8),
              lin_box((180, 248, 255), (30, 170, 230), 1, 1, (0, .16 * S, S, .40 * S), True, rib))
    return background(), fg


def concept_spines(mono=False):
    """D: glass book spines in the accent colours, one leaning — a little shelf."""
    V_CYAN, V_VIOLET, V_MINT, V_CORAL = (40, 214, 255), (148, 108, 255), (52, 226, 160), (255, 116, 92)
    specs = [((.25, .30, .36, .76), V_CYAN, 0), ((.38, .24, .48, .76), V_VIOLET, 0), ((.50, .34, .59, .76), V_MINT, 0), ((.585, .30, .685, .76), V_CORAL, -14)]
    spines = []
    for box, col, rot in specs:
        m = rrect(box, .018)
        # bands are drawn upright and rotated together with the spine, so a leaning book keeps both bands
        bands = mask_from(lambda d, b=box: [d.rectangle([b[0] * S, (b[1] + .055) * S, b[2] * S, (b[1] + .072) * S], fill=255),
                                            d.rectangle([b[0] * S, (b[3] - .092) * S, b[2] * S, (b[3] - .075) * S], fill=255)])
        bands = ImageChops.multiply(bands, m)
        if rot:
            # a leaning book rests on its bottom-right corner
            m = rotated(m, rot, (box[2], box[3]))
            bands = rotated(bands, rot, (box[2], box[3]))
        spines.append((m, bands, col))
    shelf = rrect((.20, .765, .80, .79), .01)
    if mono:
        allm = shelf
        for m, bands, _ in spines: allm = ImageChops.lighter(allm, ImageChops.subtract(m, bands))
        return None, solid((255, 255, 255), allm)
    allm = spines[0][0]
    for m, _, _ in spines[1:]: allm = ImageChops.lighter(allm, m)
    layers = [glow(allm, (90, 200, 255), .07, .32)]
    for m, bands, col in spines:
        layers += [shadow(m, .015, .015, .45), glow(m, col, .02, .35),
                   glass(m, col, .40, .30, rim=col, rim_alpha=1.0, angle=100),
                   solid(col, bands, .95), glow(bands, col, .006, .5)]
    layers += [shadow(shelf, .01, .01, .5), glass(shelf, (255, 255, 255), .55, .35, specular=False)]
    return background(CYAN, VIOLET), comp(*layers)


def concept_moon():
    """E: open book with a soft crescent of reading light rising from it — night reading."""
    cx, cy = .5, .62
    w, h = .26, .14

    def page(sign):
        pts = [(cx * S, cy * S)]
        for i in range(31):
            t = i / 30
            pts.append(((cx + sign * w * t) * S, (cy - .035 * math.sin(math.pi * t) - .02 * t) * S))
        pts += [((cx + sign * w) * S, (cy + h * .55) * S), (cx * S, (cy + h * .62) * S)]
        return mask_from(lambda d: d.polygon(pts, fill=255))
    L, R = page(-1), page(1)
    book = ImageChops.lighter(L, R)
    moon = mask_from(lambda d: d.ellipse([.37 * S, .20 * S, .63 * S, .46 * S], fill=255))
    cut = mask_from(lambda d: d.ellipse([.43 * S, .16 * S, .69 * S, .42 * S], fill=255))
    cres = ImageChops.subtract(moon, cut)
    beam = mask_from(lambda d: d.polygon([(.36 * S, cy * S), (.64 * S, cy * S), (.58 * S, .40 * S), (.42 * S, .40 * S)], fill=255)).filter(ImageFilter.GaussianBlur(S * .03))
    stars = mask_from(lambda d: [d.ellipse([(x - .006) * S, (y - .006) * S, (x + .006) * S, (y + .006) * S], fill=255) for x, y in ((.30, .28), (.70, .22), (.66, .40), (.33, .44))])
    fg = comp(solid(CYAN, beam, .22), glow(cres, CYAN, .05, .7), lin_box((235, 252, 255), (120, 225, 255), 1, 1, (0, .2 * S, S, .46 * S), True, cres),
              glow(stars, (255, 255, 255), .006, .9), solid((255, 255, 255), stars, .9),
              shadow(book, .02, .02, .5), glass(L, (190, 235, 255), .34, .12), glass(R, (160, 210, 255), .24, .08),
              solid((255, 255, 255), mask_from(lambda d: d.line([(cx * S, cy * S), (cx * S, (cy + h * .62) * S)], fill=255, width=int(S * .01))), .9))
    return background(CYAN, (90, 110, 255)), fg


CONCEPTS = [("A", "Glass Codex", concept_codex, .92), ("B", "Page Fan", concept_fan, .80), ("C", "Bookmark", concept_ribbon, .80),
            ("D", "Spectrum Shelf", concept_spines, .82), ("E", "Night Light", concept_moon, .88)]


def fit(fg, k):
    """Scale the foreground about the centre so it sits inside the adaptive-icon safe zone."""
    small = fg.resize((int(S * k), int(S * k)), Image.LANCZOS)
    out = blank()
    o = (S - small.size[0]) // 2
    out.paste(small, (o, o), small)
    return out


def flatten(bg, fg, size):
    im = Image.alpha_composite(bg, fg).resize((size, size), Image.LANCZOS)
    return im


def masked(im, shape):
    s = im.size[0]
    m = Image.new("L", (s * 4, s * 4), 0)
    d = ImageDraw.Draw(m)
    inset = int(s * 4 * 18 / 108)  # adaptive icon visible area is the inner 72dp of 108dp
    if shape == "circle":
        d.ellipse([inset, inset, s * 4 - inset, s * 4 - inset], fill=255)
    else:
        d.rounded_rectangle([inset, inset, s * 4 - inset, s * 4 - inset], radius=int((s * 4 - 2 * inset) * .3), fill=255)
    m = m.resize((s, s), Image.LANCZOS)
    out = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    out.paste(im, (0, 0), m)
    return out.crop((int(s * 18 / 108), int(s * 18 / 108), s - int(s * 18 / 108), s - int(s * 18 / 108)))


def final_assets(out, k=.82):
    """Writes the chosen icon (D) as adaptive-icon layers for the app."""
    bg, fg = concept_spines()
    fg = fit(fg, k)
    _, mono = concept_spines(mono=True)
    mono = fit(mono, k)
    bg.resize((N, N), Image.LANCZOS).save(f"{out}/icon_bg.png")
    fg.resize((N, N), Image.LANCZOS).save(f"{out}/icon_fg.png")
    mono.resize((N, N), Image.LANCZOS).save(f"{out}/icon_mono.png")
    return bg, fg


if __name__ == "__main__" and len(sys.argv) > 2 and sys.argv[2] == "final":
    out = sys.argv[1]
    bg, fg = final_assets(out)
    im = flatten(bg, fg, 600)
    W, H = 1100, 560
    sheet = comp(lin((22, 30, 48), (8, 10, 16), 1, 1, 100), radial(.15, .1, .9, CYAN, .18), radial(.9, .9, .8, VIOLET, .18)).resize((W, H)).convert("RGB")
    big = masked(im, "circle").resize((400, 400), Image.LANCZOS)
    sheet.paste(big, (60, 80), big)
    sq = masked(im, "squircle").resize((180, 180), Image.LANCZOS)
    sheet.paste(sq, (520, 80), sq)
    for i, sz in enumerate((96, 64)):
        sm = masked(im, "circle").resize((sz, sz), Image.LANCZOS)
        sheet.paste(sm, (760 + i * 130, 120 + (96 - sz) // 2), sm)
    mono = Image.open(f"{out}/icon_mono.png").resize((600, 600), Image.LANCZOS)
    themed = Image.new("RGBA", (600, 600), (44, 52, 66, 255))
    tint = Image.new("RGBA", (600, 600), (190, 214, 236, 255)); tint.putalpha(mono.split()[3])
    themed = Image.alpha_composite(themed, tint)
    t = masked(themed, "circle").resize((150, 150), Image.LANCZOS)
    sheet.paste(t, (540, 320), t)
    d = ImageDraw.Draw(sheet)
    fr = ImageFont.truetype("/usr/share/fonts/opentype/inter/Inter-Regular.otf", 20)
    d.text((540, 485), "themed icon (Android 13+)", font=fr, fill=(140, 153, 173))
    d.text((760, 240), "home-screen sizes", font=fr, fill=(140, 153, 173))
    sheet.save(f"{out}/icon_D_final.png")
    print("final ok")
    sys.exit(0)

if __name__ == "__main__":
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    renders = []
    for key, name, fn, k in CONCEPTS:
        bg, fg = fn()
        fg = fit(fg, k)
        bg.resize((N, N), Image.LANCZOS).save(f"{out}/{key}_bg.png")
        fg.resize((N, N), Image.LANCZOS).save(f"{out}/{key}_fg.png")
        renders.append((key, name, flatten(bg, fg, 600)))
        print("rendered", key)
    # contact sheet
    W, H = 1500, 1080
    sheet = Image.new("RGB", (W, H), (9, 11, 16))
    wall = comp(lin((22, 30, 48), (8, 10, 16), 1, 1, 100), radial(.15, .1, .9, CYAN, .18), radial(.9, .9, .8, VIOLET, .18)).resize((W, H))
    sheet.paste(wall.convert("RGB"), (0, 0))
    d = ImageDraw.Draw(sheet)
    fb = "/usr/share/fonts/opentype/inter/Inter-SemiBold.otf"
    fr = "/usr/share/fonts/opentype/inter/Inter-Regular.otf"
    F1, F2, F3 = ImageFont.truetype(fb, 30), ImageFont.truetype(fr, 21), ImageFont.truetype(fb, 46)
    d.text((60, 40), "Folio — icon concepts", font=F3, fill=(234, 242, 250))
    d.text((60, 102), "Large: circle mask   ·   right: squircle + actual home-screen size", font=F2, fill=(140, 153, 173))
    for i, (key, name, im) in enumerate(renders):
        col, row = i % 3, i // 3
        x, y = 60 + col * 480, 170 + row * 450
        big = masked(im, "circle").resize((300, 300), Image.LANCZOS)
        sheet.paste(big, (x, y), big)
        sq = masked(im, "squircle").resize((110, 110), Image.LANCZOS)
        sheet.paste(sq, (x + 320, y + 20), sq)
        small = masked(im, "circle").resize((64, 64), Image.LANCZOS)
        sheet.paste(small, (x + 343, y + 160), small)
        d.text((x + 345, y + 232), "actual", font=ImageFont.truetype(fr, 16), fill=(110, 122, 140))
        d.text((x, y + 318), f"{key}  ·  {name}", font=F1, fill=(234, 242, 250))
    sheet.save(f"{out}/icon_concepts.png")
    print("ok")
