#!/usr/bin/env python3
"""
Renders what the lock screen will look like, using the same numbers and the same blur
kernel as WallpaperEngine.compose() in the app. It is a preview of the algorithm, not a
screenshot of the app (the app composes with android.graphics.Canvas, which this mirrors).

    python3 tools/preview.py [artwork.png] [out.png]

Kept deliberately independent from the app build: it exists so the look can be judged
without a phone in hand.
"""
import os
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)

# --- these must match WallpaperEngine / Blur / Prefs defaults -------------------------
W, H = 1080, 2400          # a common phone panel; the app derives it from DisplayMetrics
DARKEN_PCT = 20            # Prefs.getDarken() default
CARD_W = 0.74              # album card width  as a fraction of W
CARD_H = 0.40              # album card height as a fraction of H
CARD_CY = 0.42             # card vertical centre, as a fraction of H
CARD_RADIUS = 0.035        # corner radius as a fraction of W
TOP_GRADIENT = 0.34        # fraction of H darkened for the clock
BOTTOM_GRADIENT = 0.28     # fraction of H darkened for the notifications


def blur_axis(a, r, k):
    """Mean over a window of 2r+1 along axis 1, edges clamped (like the Java clamp())."""
    p = np.pad(a, ((0, 0), (r, r)), mode="edge")
    acc = np.cumsum(p, axis=1)
    zeros = np.zeros((a.shape[0], 1))
    summed = acc[:, k - 1:] - np.concatenate([zeros, acc[:, :-k]], axis=1)
    return summed[:, :a.shape[1]] / k


def box_blur(px, w, h, radius, passes):
    """Separable box blur per channel: same shape as Blur.applyInPlace()."""
    chans = [px[:, :, c].astype(np.float64) for c in range(px.shape[2])]
    r = max(1, min(radius, min(w, h) // 2))
    k = 2 * r + 1
    for _ in range(max(1, passes)):
        chans = [blur_axis(c, r, k) for c in chans]
        chans = [blur_axis(c.T, r, k).T for c in chans]
    return np.stack(chans, axis=2)


def backdrop(art, style):
    """The three looks from WallpaperEngine.compose(): blurred, cover, fit."""
    if style == "cover":
        return cover_crop(art, W, H).convert("RGBA")
    if style == "fit":
        out = Image.new("RGB", (W, H), (0, 0, 0))
        return out.convert("RGBA")
    # Blurred backdrop: cover-crop tiny, blur while tiny, scale up.
    tw, th = max(12, W // 8), max(12, H // 8)
    small = cover_crop(art, tw, th)
    px = np.asarray(small, dtype=np.float64)
    blurred = box_blur(px, tw, th, max(1, min(tw, th) // 6), 3)
    lo = np.clip(blurred, 0, 255).astype(np.uint8)
    return Image.fromarray(lo, "RGB").resize((W, H), Image.BILINEAR).convert("RGBA")


def compose(art_path, out_path, style="blur", label=None):
    art = Image.open(art_path).convert("RGB")
    canvas = backdrop(art, style)

    # Darken for legibility.
    if DARKEN_PCT:
        a = int(255 * DARKEN_PCT / 100)
        canvas.alpha_composite(Image.new("RGBA", (W, H), (0, 0, 0, a)))

    # Gradients top and bottom, same alphas and stops as the Java code.
    grad = np.zeros((H, W, 4), dtype=np.uint8)
    grad[:, :, 3] = 0
    top = int(H * TOP_GRADIENT)
    ramp = (np.linspace(150, 0, top) * 255 / 150).clip(0, 255).astype(np.uint8)
    grad[:top, :, 3] = ramp[:, None]
    bot_start = int(H * (1 - BOTTOM_GRADIENT))
    ramp2 = (np.linspace(0, 120, H - bot_start) * 255 / 120).clip(0, 255).astype(np.uint8)
    grad[bot_start:, :, 3] = ramp2[:, None]
    canvas.alpha_composite(Image.fromarray(grad, "RGBA"))

    # The album card, centred like drawShadow()/drawRounded() do.
    if style == "blur":
        card = scale_into(art, int(W * CARD_W), int(H * CARD_H))
    elif style == "fit":
        card = scale_into(art, int(W * 0.92), int(H * 0.60))
    else:
        card = None
    if card is not None:
        l = (W - card.width) // 2
        t = int(H * (CARD_CY if style == "blur" else 0.5)) - card.height // 2
    r = max(6, int(W * CARD_RADIUS))
    shadow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    if card is not None:
        sd = ImageDraw.Draw(shadow)
        for i in range(3, 0, -1):
            sd.rounded_rectangle([l - i * 6, t - i * 6 + 8,
                                  l + card.width + i * 6, t + card.height + i * 6 + 8],
                                radius=r + i * 6, fill=(0, 0, 0, 28))
        canvas.alpha_composite(shadow)
        mask = Image.new("L", (card.width, card.height), 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, card.width, card.height], radius=r, fill=255)
        canvas.paste(card, (l, t), mask)

    preview = draw_lock_ui(canvas.convert("RGB"), card)
    if label:
        d = ImageDraw.Draw(preview)
        f = load_font(40)
        d.text((24, H - 60), label, font=f, fill=(255, 255, 255))
    preview.save(out_path)
    print("wrote %s (%dx%d)" % (out_path, W, H))
    return preview


def cover_crop(img, w, h):
    s = max(w / img.width, h / img.height)
    sw, sh = int(round(img.width * s)), int(round(img.height * s))
    scaled = img.resize((max(1, sw), max(1, sh)), Image.BILINEAR)
    return scaled.crop(((scaled.width - w) // 2, (scaled.height - h) // 2,
                        (scaled.width - w) // 2 + w, (scaled.height - h) // 2 + h))


def scale_into(img, max_w, max_h):
    s = min(1.0, max_w / img.width, max_h / img.height)
    return img.resize((max(1, int(round(img.width * s))), max(1, int(round(img.height * s)))),
                      Image.BILINEAR)


def draw_lock_ui(img, card):
    """A stand-in clock / notification so the readability of the wallpaper can be judged."""
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    font = load_font(150)
    small = load_font(46)
    d.text((W // 2, int(H * 0.115)), "9:41", font=font, fill=(255, 255, 255, 255), anchor="mm")
    d.text((W // 2, int(H * 0.175)), "Monday, 12 September", font=small,
           fill=(255, 255, 255, 220), anchor="mm")
    d.rounded_rectangle([int(W * 0.08), int(H * 0.86), int(W * 0.92), int(H * 0.86) + 150],
                        radius=42, fill=(255, 255, 255, 34))
    d.text((int(W * 0.14), int(H * 0.86) + 75), "Now playing \u2014 3:42 left", font=small,
           fill=(255, 255, 255, 235), anchor="lm")
    d.ellipse([W - 120, 40, W - 60, 100], fill=(255, 255, 255, 230))
    out = img.convert("RGBA")
    out.alpha_composite(layer)
    return out.convert("RGB")


def load_font(size):
    for cand in ("/usr/share/fonts/truetype/dejavu/DejaVuSans-Light.ttf",
                 "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
                 "/usr/share/fonts/dejavu/DejaVuSans.ttf"):
        if os.path.exists(cand):
            return ImageFont.truetype(cand, size)
    return ImageFont.load_default()


def main():
    args = [a for a in sys.argv[1:]]
    art = os.path.join(HERE, "sample-album.png")
    if args and args[0].endswith(".png"):
        art = args.pop(0)
    if args and args[0] in ("blur", "cover", "fit"):
        style = args.pop(0)
        out = args[0] if args else os.path.join(ROOT, "preview-lockscreen.png")
        compose(art, out, style, label=None)
        return
    # default: all three looks side by side
    shots = []
    for style in ("blur", "cover", "fit"):
        shots.append(compose(art, os.path.join(ROOT, "preview-%s.png" % style), style,
                             label="style: " + style))
    scale = 0.32
    tile = (int(W * scale), int(H * scale))
    gap = 28
    strip = Image.new("RGB", (tile[0] * 3 + gap * 4, tile[1] + gap * 2), (18, 18, 22))
    for i, im in enumerate(shots):
        strip.paste(im.resize(tile, Image.LANCZOS), (gap + i * (tile[0] + gap), gap))
    strip.save(os.path.join(ROOT, "preview-styles.png"))
    print("wrote preview-styles.png (all three looks)")


if __name__ == "__main__":
    main()
