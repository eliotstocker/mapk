#!/opt/homebrew/bin/python3
import math
import os
import subprocess
import sys
from collections import Counter
from PIL import Image, ImageChops, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SAMPLES_DIR = os.path.join(ROOT, "tests", "out", "compose-samples")
OUT_DIR = os.path.join(ROOT, "tests", "out")
TARGET_W = 412
TARGET_H = 863

SAMPLES = [
    {
        "name": "jetnews",
        "apk": os.path.join(SAMPLES_DIR, "JetNews", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
        "ref": os.path.join(SAMPLES_DIR, "JetNews", "screenshots", "screenshots.png"),
        "crop": (738, 102, 1179, 912),
        "wait_ms": 2500,
        "theme": "light",
        "min_ink": 0.04,
        "max_bg_delta": 25,
        "min_corr": 0.20,
        "max_mae": 40.0,
        "notes": "Material 3 JetNews home feed",
    },
    {
        "name": "jetsnack",
        "apk": os.path.join(SAMPLES_DIR, "Jetsnack", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
        "ref": os.path.join(SAMPLES_DIR, "Jetsnack", "screenshots", "screenshots.png"),
        "crop": (87, 124, 506, 984),
        "wait_ms": 2500,
        "theme": "light",
        "min_ink": 0.04,
        "max_bg_delta": 20,
        "min_corr": 0.65,
        "max_mae": 45.0,
        "notes": "Jetsnack home feed",
    },
    {
        "name": "reply",
        "apk": os.path.join(SAMPLES_DIR, "Reply", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
        "ref": os.path.join(SAMPLES_DIR, "Reply", "screenshots", "reply_phone.png"),
        "crop": (0, 100, 1080, 2292),
        "wait_ms": 2500,
        "theme": "light",
        "min_ink": 0.04,
        "max_bg_delta": 45,
        "min_corr": 0.35,
        "max_mae": 35.0,
        "notes": "Reply inbox (fallback cream theme vs Pixel wallpaper dynamic theme)",
    },
    {
        "name": "jetchat",
        "apk": os.path.join(SAMPLES_DIR, "Jetchat", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
        "ref": os.path.join(SAMPLES_DIR, "readme", "screenshots", "Jetchat.png"),
        "crop": (0, 120, 1080, 2292),
        "wait_ms": 2500,
        "theme": "light",
        "min_ink": 0.04,
        "max_bg_delta": 35,
        "min_corr": 0.35,
        "max_mae": 60.0,
        "notes": "Jetchat conversation (main branch adds blur header pill and video message)",
    },
    {
        "name": "jetlagged",
        "apk": os.path.join(SAMPLES_DIR, "JetLagged", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
        "ref": os.path.join(SAMPLES_DIR, "JetLagged", "screenshots", "JetLagged_Full.png"),
        "crop": (0, 145, 1440, 3055),
        "wait_ms": 2500,
        "theme": "light",
        "min_ink": 0.04,
        "max_bg_delta": 15,
        "min_corr": 0.05,
        "max_mae": 40.0,
        "notes": "JetLagged sleep tracker (main branch uses card layout + wellness metrics)",
    },
    {
        "name": "jetcaster",
        "apk": os.path.join(SAMPLES_DIR, "Jetcaster", "mobile", "build", "outputs", "apk", "debug", "mobile-debug.apk"),
        "ref": os.path.join(SAMPLES_DIR, "readme", "screenshots", "Jetcaster.png"),
        "crop": (0, 32, 320, 675),
        "wait_ms": 6000,
        "theme": "dark",
        "min_ink": 0.04,
        "max_bg_delta": 20,
        "min_corr": 0.10,
        "max_mae": 75.0,
        "notes": "Jetcaster Discover (live RSS feeds + Coil artwork)",
    },
]


def image_pixels(img):
    if hasattr(img, "get_flattened_data"):
        return list(img.get_flattened_data())
    return list(img.getdata())


def dominant_rgb(img):
    small = img.resize((64, 128), Image.Resampling.NEAREST)
    counts = Counter(image_pixels(small))
    return counts.most_common(1)[0][0]


def content_ink_metrics(img, dark_theme=False):
    w, h = img.size
    px = img.load()
    active = 0
    for y in range(h):
        for x in range(w):
            r, g, b = px[x, y]
            lum = 0.299 * r + 0.587 * g + 0.114 * b
            if dark_theme:
                if lum > 70:
                    active += 1
            else:
                if lum < 210:
                    active += 1
    return active / (w * h)


def color_bucket_count(img):
    small = img.resize((64, 128), Image.Resampling.BILINEAR)
    buckets = set()
    for r, g, b in image_pixels(small):
        buckets.add((r >> 4, g >> 4, b >> 4))
    return len(buckets)


def structural_correlation(img_a, img_b):
    ga = img_a.convert("L").filter(ImageFilter.GaussianBlur(radius=3)).resize((64, 134), Image.Resampling.BILINEAR)
    gb = img_b.convert("L").filter(ImageFilter.GaussianBlur(radius=3)).resize((64, 134), Image.Resampling.BILINEAR)
    pa = image_pixels(ga)
    pb = image_pixels(gb)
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
    px = image_pixels(diff)
    total = sum(r + g + b for r, g, b in px)
    return total / (len(px) * 3.0)


def save_comparison(name, ref_img, act_img, out_path):
    diff_img = ImageChops.difference(ref_img, act_img)
    pad = 12
    label_h = 26
    canvas = Image.new("RGB", (TARGET_W * 3 + pad * 4, TARGET_H + label_h + pad * 2), (255, 255, 255))
    canvas.paste(ref_img, (pad, label_h + pad))
    canvas.paste(act_img, (TARGET_W + pad * 2, label_h + pad))
    canvas.paste(diff_img, (TARGET_W * 2 + pad * 3, label_h + pad))

    draw = ImageDraw.Draw(canvas)
    draw.text((pad, 8), f"Reference ({name})", fill=(30, 30, 30))
    draw.text((TARGET_W + pad * 2, 8), "mAPK Rendered", fill=(30, 30, 30))
    draw.text((TARGET_W * 2 + pad * 3, 8), "Abs Diff", fill=(30, 30, 30))
    canvas.save(out_path)


def verify_sample(spec):
    name = spec["name"]
    apk = spec["apk"]
    ref_path = spec["ref"]
    actual_path = os.path.join(OUT_DIR, f"compose_{name}_actual.png")
    comp_path = os.path.join(OUT_DIR, f"compose_{name}_comparison.png")

    if not os.path.isfile(apk):
        return [f"{name}: missing APK at {apk}"]

    print(f"\n=== Verifying {name} ({spec['notes']}) ===")
    verify_cmd = [os.path.join(ROOT, "mapk"), "verify", apk]
    subprocess.run(verify_cmd, check=True)

    wait_ms = spec["wait_ms"]
    if name == "jetcaster":
        db_path = os.path.expanduser("~/.mapk/data/com.example.jetcaster/databases/data.db")
        if not os.path.isfile(db_path):
            wait_ms = 10000

    shot_cmd = [
        os.path.join(ROOT, "mapk"),
        "screenshot",
        apk,
        actual_path,
        "--size", f"{TARGET_W}x{TARGET_H}",
        "--wait", str(wait_ms),
    ]
    subprocess.run(shot_cmd, check=True)

    ref_raw = Image.open(ref_path).convert("RGB")
    ref_cropped = ref_raw.crop(spec["crop"])
    ref_img = ref_cropped.resize((TARGET_W, TARGET_H), Image.Resampling.LANCZOS)
    act_img = Image.open(actual_path).convert("RGB").resize((TARGET_W, TARGET_H), Image.Resampling.LANCZOS)

    save_comparison(name, ref_img, act_img, comp_path)

    ref_bg = dominant_rgb(ref_img)
    act_bg = dominant_rgb(act_img)
    bg_delta = max(abs(a - b) for a, b in zip(ref_bg, act_bg))
    act_ink = content_ink_metrics(act_img, dark_theme=(spec["theme"] == "dark"))
    act_colors = color_bucket_count(act_img)
    corr = structural_correlation(ref_img, act_img)
    mae = pixel_mae(ref_img, act_img)

    print(f"  Ref dominant BG:  {ref_bg}")
    print(f"  Act dominant BG:  {act_bg} (max channel delta: {bg_delta})")
    print(f"  Content density:  {act_ink:.4f}, color buckets: {act_colors}")
    print(f"  Structural corr:  {corr:.4f}")
    print(f"  Pixel MAE:        {mae:.2f}")
    print(f"  Comparison PNG:   {comp_path}")

    failures = []
    if bg_delta > spec["max_bg_delta"]:
        failures.append(f"{name}: background mismatch delta {bg_delta} > {spec['max_bg_delta']}")
    if act_ink < spec["min_ink"]:
        failures.append(f"{name}: content density too low {act_ink:.4f} < {spec['min_ink']}")
    if act_colors < 8:
        failures.append(f"{name}: rendered output too uniform ({act_colors} color buckets)")
    if corr < spec["min_corr"]:
        failures.append(f"{name}: structural correlation too low {corr:.4f} < {spec['min_corr']}")
    if mae > spec["max_mae"]:
        failures.append(f"{name}: pixel MAE too high {mae:.2f} > {spec['max_mae']}")
    return failures


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    filters = set(arg.lower() for arg in sys.argv[1:])
    selected = [s for s in SAMPLES if not filters or s["name"] in filters]
    if not selected:
        print(f"No matching samples for {sys.argv[1:]}")
        sys.exit(1)

    all_failures = []
    for spec in selected:
        try:
            all_failures.extend(verify_sample(spec))
        except subprocess.CalledProcessError as e:
            all_failures.append(f"{spec['name']}: command failed with exit {e.returncode}")

    print("\n=== Compose Samples Verification Summary ===")
    if all_failures:
        print("FAILED:")
        for f in all_failures:
            print(f"  - {f}")
        sys.exit(1)
    print(f"ALL {len(selected)} COMPOSE SAMPLE CHECKS PASSED.")


if __name__ == "__main__":
    main()
