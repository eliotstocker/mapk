#!/usr/bin/env python3
import math
import os
import subprocess
import sys
from collections import Counter
from PIL import Image, ImageChops, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APK_PATH = os.path.join(ROOT, "tests", "fixtures", "little-music-player-2.13.apk")
REF_PATH = os.path.join(ROOT, "tests", "fixtures", "little-music-player-ref-1.jpg")
ACTUAL_PATH = os.path.join(ROOT, "tests", "out", "lmp_actual.png")
COMP_PATH = os.path.join(ROOT, "tests", "out", "lmp_comparison.png")

TARGET_W = 412
TARGET_H = 863
STATUS_BAR_CROP_PX = 78


def dominant_rgb(img):
    small = img.resize((64, 128), Image.Resampling.NEAREST)
    counts = Counter(small.getdata())
    return counts.most_common(1)[0][0]


def detect_button_bands(img):
    #scan center 60% width for rows dominated by button fill (~#D2D2D2)
    w, h = img.size
    x0 = int(w * 0.20)
    x1 = int(w * 0.80)
    span = x1 - x0
    px = img.load()

    button_rows = []
    for y in range(h):
        matches = 0
        for x in range(x0, x1):
            r, g, b = px[x, y]
            if 190 <= r <= 226 and 190 <= g <= 226 and 190 <= b <= 226:
                if max(abs(r - g), abs(g - b)) <= 8:
                    matches += 1
        if matches / span >= 0.45:
            button_rows.append(y)

    bands = []
    for y in button_rows:
        if not bands or y > bands[-1][1] + 4:
            bands.append([y, y])
        else:
            bands[-1][1] = y

    return [(a, b) for a, b in bands if (b - a) >= 12]


def dark_ink_metrics(img):
    w, h = img.size
    px = img.load()
    dark_count = 0
    left_dark = 0
    right_dark = 0
    mid = w // 2
    for y in range(h):
        for x in range(w):
            r, g, b = px[x, y]
            if r < 140 and g < 140 and b < 140:
                dark_count += 1
                if x < mid:
                    left_dark += 1
                else:
                    right_dark += 1
    density = dark_count / (w * h)
    symmetry = min(left_dark, right_dark) / max(1, max(left_dark, right_dark))
    return density, symmetry


def structural_correlation(img_a, img_b):
    ga = img_a.convert("L").filter(ImageFilter.GaussianBlur(radius=3)).resize((64, 134), Image.Resampling.BILINEAR)
    gb = img_b.convert("L").filter(ImageFilter.GaussianBlur(radius=3)).resize((64, 134), Image.Resampling.BILINEAR)
    pa = list(ga.getdata())
    pb = list(gb.getdata())
    n = len(pa)
    mean_a = sum(pa) / n
    mean_b = sum(pb) / n
    num = sum((a - mean_a) * (b - mean_b) for a, b in zip(pa, pb))
    den_a = math.sqrt(sum((a - mean_a) ** 2 for a in pa))
    den_b = math.sqrt(sum((b - mean_b) ** 2 for b in pb))
    if den_a == 0 or den_b == 0:
        return 0.0
    return num / (den_a * den_b)


def pixel_mae(img_a, img_b):
    diff = ImageChops.difference(img_a, img_b)
    px = list(diff.getdata())
    total = sum(r + g + b for r, g, b in px)
    return total / (len(px) * 3.0)


def save_comparison(ref_img, act_img, out_path):
    diff_img = ImageChops.difference(ref_img, act_img)
    pad = 12
    label_h = 26
    canvas = Image.new("RGB", (TARGET_W * 3 + pad * 4, TARGET_H + label_h + pad * 2), (255, 255, 255))
    canvas.paste(ref_img, (pad, label_h + pad))
    canvas.paste(act_img, (TARGET_W + pad * 2, label_h + pad))
    canvas.paste(diff_img, (TARGET_W * 2 + pad * 3, label_h + pad))

    draw = ImageDraw.Draw(canvas)
    draw.text((pad, 8), "Reference Android (SDK 32)", fill=(30, 30, 30))
    draw.text((TARGET_W + pad * 2, 8), "mAPK Rendered", fill=(30, 30, 30))
    draw.text((TARGET_W * 2 + pad * 3, 8), "Abs Diff", fill=(30, 30, 30))
    canvas.save(out_path)


def main():
    os.makedirs(os.path.dirname(ACTUAL_PATH), exist_ok=True)
    cmd = [
        os.path.join(ROOT, "mapk"),
        "screenshot",
        APK_PATH,
        ACTUAL_PATH,
        "--size", "393x823",
        "--sdk", "32",
        "--theme", "light",
    ]
    subprocess.run(cmd, check=True)

    ref_raw = Image.open(REF_PATH).convert("RGB")
    ref_cropped = ref_raw.crop((0, STATUS_BAR_CROP_PX, ref_raw.width, ref_raw.height))
    ref_img = ref_cropped.resize((TARGET_W, TARGET_H), Image.Resampling.LANCZOS)
    act_img = Image.open(ACTUAL_PATH).convert("RGB").resize((TARGET_W, TARGET_H), Image.Resampling.LANCZOS)

    save_comparison(ref_img, act_img, COMP_PATH)

    ref_bg = dominant_rgb(ref_img)
    act_bg = dominant_rgb(act_img)
    bg_delta = max(abs(a - b) for a, b in zip(ref_bg, act_bg))

    ref_bands = detect_button_bands(ref_img)
    act_bands = detect_button_bands(act_img)

    ref_ink, ref_sym = dark_ink_metrics(ref_img)
    act_ink, act_sym = dark_ink_metrics(act_img)

    corr = structural_correlation(ref_img, act_img)
    mae = pixel_mae(ref_img, act_img)

    print("=== mAPK Screenshot Verification Report ===")
    print(f"Reference dominant BG: {ref_bg}")
    print(f"Actual dominant BG:    {act_bg} (max channel delta: {bg_delta})")
    print(f"Reference button bands ({len(ref_bands)}): {ref_bands}")
    print(f"Actual button bands    ({len(act_bands)}): {act_bands}")
    print(f"Reference ink density: {ref_ink:.4f}, center symmetry: {ref_sym:.3f}")
    print(f"Actual ink density:    {act_ink:.4f}, center symmetry: {act_sym:.3f}")
    print(f"Structural correlation (blurred 64x134): {corr:.4f}")
    print(f"Pixel MAE (0-255):                       {mae:.2f}")
    print(f"Saved comparison image: {COMP_PATH}")

    failures = []
    if bg_delta > 12:
        failures.append(f"Background mismatch: delta {bg_delta} > 12")
    if len(ref_bands) != 3 or len(act_bands) != 3:
        failures.append(f"Expected 3 button bands in ref & actual, got ref={len(ref_bands)} actual={len(act_bands)}")
    else:
        for idx, ((ry0, ry1), (ay0, ay1)) in enumerate(zip(ref_bands, act_bands)):
            r_center = (ry0 + ry1) / 2.0 / TARGET_H
            a_center = (ay0 + ay1) / 2.0 / TARGET_H
            if abs(r_center - a_center) > 0.12:
                failures.append(f"Button {idx + 1} vertical position off: ref={r_center:.3f} actual={a_center:.3f}")
    if act_ink < 0.015:
        failures.append(f"Rendered text ink too sparse: {act_ink:.4f}")
    if act_sym < 0.70:
        failures.append(f"Rendered layout not centered: symmetry={act_sym:.3f}")
    if corr < 0.70:
        failures.append(f"Structural correlation too low: {corr:.4f} < 0.70")
    if mae > 35.0:
        failures.append(f"Pixel MAE too high: {mae:.2f} > 35.0")

    if failures:
        print("FAILED:")
        for f in failures:
            print("  -", f)
        sys.exit(1)

    print("ALL SCREENSHOT CHECKS PASSED.")


if __name__ == "__main__":
    main()
