#!/opt/homebrew/bin/python3
import os
import subprocess
import sys

try:
    from PIL import Image
except ImportError:
    print("FAIL: Pillow is required (/opt/homebrew/bin/python3)", file=sys.stderr)
    sys.exit(2)

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT_DIR = os.path.join(ROOT, "tests", "out")
SAMPLES_DIR = os.path.join(OUT_DIR, "compose-samples")
MAPK = os.path.join(ROOT, "mapk")


def get_pixels(img):
    return list(img.get_flattened_data() if hasattr(img, "get_flattened_data") else img.getdata())


def pixel_mae(img_a, img_b, box=None):
    if box is not None:
        img_a = img_a.crop(box)
        img_b = img_b.crop(box)
    if img_a.size != img_b.size:
        raise AssertionError(f"size mismatch {img_a.size} != {img_b.size}")
    pa = get_pixels(img_a.convert("RGB"))
    pb = get_pixels(img_b.convert("RGB"))
    total = 0
    for a, b in zip(pa, pb):
        total += abs(a[0] - b[0]) + abs(a[1] - b[1]) + abs(a[2] - b[2])
    return total / (len(pa) * 3.0)


def region_stats(img, box=None):
    sub = img.crop(box) if box is not None else img
    sub = sub.convert("RGB")
    pixels = get_pixels(sub)
    n = len(pixels)
    if n < 1:
        return {"non_white": 0.0, "color_buckets": 0, "unique_colors": 0}
    bg = pixels[0]
    non_bg = 0
    buckets = set()
    unique = set()
    for p in pixels:
        if abs(p[0] - bg[0]) > 8 or abs(p[1] - bg[1]) > 8 or abs(p[2] - bg[2]) > 8:
            non_bg += 1
        buckets.add((p[0] >> 5, p[1] >> 5, p[2] >> 5))
        if len(unique) < 256:
            unique.add(p)
    return {
        "non_bg": non_bg / n,
        "color_buckets": len(buckets),
        "unique_colors": len(unique),
    }


def is_apk_resizable(apk_path):
    proc = subprocess.run([MAPK, "inspect", apk_path], cwd=ROOT, capture_output=True, text=True, timeout=30)
    if proc.returncode != 0:
        raise RuntimeError(f"mapk inspect failed for {apk_path}: {proc.stderr}")
    for line in proc.stdout.splitlines():
        if line.startswith("Resizable:"):
            return line.split(":", 1)[1].strip().lower() == "true"
    raise AssertionError(f"Missing 'Resizable:' line in mapk inspect output for {apk_path}")


def check_resized_frame(path, expected_size, name):
    img = Image.open(path).convert("RGB")
    if img.size != expected_size:
        raise AssertionError(f"{name}: expected resized size {expected_size}, got {img.size} ({path})")
    w, h = img.size
    right_half = region_stats(img, (w // 2, 40, w - 8, h - 40))
    if right_half["non_bg"] < 0.03:
        raise AssertionError(f"{name}: right half of {w}x{h} appears empty ({right_half['non_bg']:.3f})")
    if right_half["color_buckets"] < 8:
        raise AssertionError(f"{name}: right half color diversity too low ({right_half['color_buckets']})")
    full = region_stats(img)
    if full["color_buckets"] < 12:
        raise AssertionError(f"{name}: full frame color diversity too low ({full['color_buckets']})")
    return right_half


def build_samples(out_dir):
    return [
        {
            "name": "reply",
            "apk": os.path.join(SAMPLES_DIR, "Reply", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
            "size": "412x863",
            "snaps": {
                "init": os.path.join(out_dir, "iac_reply_1_init.png"),
                "tap": os.path.join(out_dir, "iac_reply_2_tap.png"),
                "back": os.path.join(out_dir, "iac_reply_3_back.png"),
                "tablet": os.path.join(out_dir, "iac_reply_4_tablet.png"),
                "desktop": os.path.join(out_dir, "iac_reply_5_desktop.png"),
            },
            "steps": lambda s, r: ";".join([
                "wait:1200",
                f"snap:{s['init']}",
                "tap:206,360",
                f"snap:{s['tap']}",
                "back",
                f"snap:{s['back']}",
            ] + (["resize:840x863", f"snap:{s['tablet']}", "resize:1200x863", f"snap:{s['desktop']}"] if r else [])),
            "verify": lambda s, r: verify_reply(s, r),
        },
        {
            "name": "jetnews",
            "apk": os.path.join(SAMPLES_DIR, "JetNews", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
            "size": "412x863",
            "snaps": {
                "init": os.path.join(out_dir, "iac_jetnews_1_init.png"),
                "tap": os.path.join(out_dir, "iac_jetnews_2_tap.png"),
                "back": os.path.join(out_dir, "iac_jetnews_3_back.png"),
                "scroll": os.path.join(out_dir, "iac_jetnews_4_scroll.png"),
                "wide": os.path.join(out_dir, "iac_jetnews_5_wide.png"),
            },
            "steps": lambda s, r: ";".join([
                "wait:2000",
                f"snap:{s['init']}",
                "tap:206,300",
                f"snap:{s['tap']}",
                "back",
                f"snap:{s['back']}",
                "scroll:206,500,5.0",
                f"snap:{s['scroll']}",
            ] + (["resize:1024x720", "tap:250,360", f"snap:{s['wide']}"] if r else [])),
            "verify": lambda s, r: verify_jetnews(s, r),
        },
        {
            "name": "jetsnack",
            "apk": os.path.join(SAMPLES_DIR, "Jetsnack", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
            "size": "412x863",
            "snaps": {
                "init": os.path.join(out_dir, "iac_jetsnack_1_init.png"),
                "tap": os.path.join(out_dir, "iac_jetsnack_2_tap.png"),
                "back": os.path.join(out_dir, "iac_jetsnack_3_back.png"),
                "search": os.path.join(out_dir, "iac_jetsnack_4_search.png"),
                "wide": os.path.join(out_dir, "iac_jetsnack_5_wide.png"),
            },
            "steps": lambda s, r: ";".join([
                "wait:1200",
                f"snap:{s['init']}",
                "tap:110,290",
                f"snap:{s['tap']}",
                "back",
                f"snap:{s['back']}",
                "tap:206,835",
                f"snap:{s['search']}",
            ] + (["resize:900x700", f"snap:{s['wide']}"] if r else [])),
            "verify": lambda s, r: verify_jetsnack(s, r),
        },
        {
            "name": "jetchat",
            "apk": os.path.join(SAMPLES_DIR, "Jetchat", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
            "size": "412x863",
            "snaps": {
                "init": os.path.join(out_dir, "iac_jetchat_1_init.png"),
                "typed": os.path.join(out_dir, "iac_jetchat_2_typed.png"),
                "drawer": os.path.join(out_dir, "iac_jetchat_3_drawer.png"),
                "wide": os.path.join(out_dir, "iac_jetchat_4_wide.png"),
            },
            "steps": lambda s, r: ";".join([
                "wait:1200",
                f"snap:{s['init']}",
                "tap:160,750",
                "type:Hello mAPK",
                f"snap:{s['typed']}",
                "tap:80,35",
                f"snap:{s['drawer']}",
            ] + (["resize:900x700", f"snap:{s['wide']}"] if r else [])),
            "verify": lambda s, r: verify_jetchat(s, r),
        },
        {
            "name": "jetlagged",
            "apk": os.path.join(SAMPLES_DIR, "JetLagged", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
            "size": "412x863",
            "snaps": {
                "init": os.path.join(out_dir, "iac_jetlagged_1_init.png"),
                "tap": os.path.join(out_dir, "iac_jetlagged_2_tap.png"),
                "scroll": os.path.join(out_dir, "iac_jetlagged_3_scroll.png"),
                "wide": os.path.join(out_dir, "iac_jetlagged_4_wide.png"),
            },
            "steps": lambda s, r: ";".join([
                "wait:1200",
                f"snap:{s['init']}",
                "tap:280,310",
                f"snap:{s['tap']}",
                "scroll:206,750,8.0",
                f"snap:{s['scroll']}",
            ] + (["resize:960x720", f"snap:{s['wide']}"] if r else [])),
            "verify": lambda s, r: verify_jetlagged(s, r),
        },
        {
            "name": "jetcaster",
            "apk": os.path.join(SAMPLES_DIR, "Jetcaster", "mobile", "build", "outputs", "apk", "debug", "mobile-debug.apk"),
            "size": "412x863",
            "snaps": {
                "init": os.path.join(out_dir, "iac_jetcaster_1_init.png"),
                "detail": os.path.join(out_dir, "iac_jetcaster_2_detail.png"),
                "back": os.path.join(out_dir, "iac_jetcaster_3_back.png"),
                "scroll": os.path.join(out_dir, "iac_jetcaster_4_scroll.png"),
                "wide": os.path.join(out_dir, "iac_jetcaster_5_wide.png"),
            },
            "steps": lambda s, r: ";".join([
                "wait:8000" if not os.path.exists(os.path.expanduser("~/.mapk/data/com.example.jetcaster/databases/data.db")) else "wait:4500",
                f"snap:{s['init']}",
                "tap:75,220",
                f"snap:{s['detail']}",
                "back",
                f"snap:{s['back']}",
                "scroll:206,550,6.0",
                f"snap:{s['scroll']}",
            ] + (["resize:960x720", f"snap:{s['wide']}"] if r else [])),
            "verify": lambda s, r: verify_jetcaster(s, r),
        },
    ]


def verify_reply(s, resizable):
    init = Image.open(s["init"]).convert("RGB")
    tap = Image.open(s["tap"]).convert("RGB")
    back = Image.open(s["back"]).convert("RGB")
    mae_tap = pixel_mae(init, tap)
    mae_back_tap = pixel_mae(tap, back)
    mae_init_back = pixel_mae(init, back)
    if mae_tap < 5.0:
        raise AssertionError(f"reply: tap did not change frame (mae={mae_tap:.2f})")
    if mae_back_tap < 5.0 or mae_init_back > 12.0:
        raise AssertionError(f"reply: back did not restore initial view (tap->back={mae_back_tap:.2f}, init->back={mae_init_back:.2f})")
    msg = f"tap={mae_tap:.2f} init->back={mae_init_back:.2f}"
    if resizable:
        r_tab = check_resized_frame(s["tablet"], (840, 863), "reply tablet")
        r_desk = check_resized_frame(s["desktop"], (1200, 863), "reply desktop")
        return f"{msg} tablet_right={r_tab['non_bg']:.2f} desktop_right={r_desk['non_bg']:.2f}"
    return f"{msg} resizable=false"


def verify_jetnews(s, resizable):
    init = Image.open(s["init"]).convert("RGB")
    tap = Image.open(s["tap"]).convert("RGB")
    back = Image.open(s["back"]).convert("RGB")
    scroll = Image.open(s["scroll"]).convert("RGB")
    mae_tap = pixel_mae(init, tap)
    mae_back_tap = pixel_mae(tap, back)
    mae_init_back = pixel_mae(init, back)
    mae_scroll = pixel_mae(back, scroll)
    if mae_tap < 5.0:
        raise AssertionError(f"jetnews: tap did not change frame (mae={mae_tap:.2f})")
    if mae_back_tap < 5.0 or mae_init_back > 12.0:
        raise AssertionError(f"jetnews: back failed (tap->back={mae_back_tap:.2f}, init->back={mae_init_back:.2f})")
    if mae_scroll < 12.0:
        raise AssertionError(f"jetnews: scroll did not move list (mae={mae_scroll:.2f})")
    msg = f"tap={mae_tap:.2f} init->back={mae_init_back:.2f} scroll={mae_scroll:.2f}"
    if resizable:
        r_wide = check_resized_frame(s["wide"], (1024, 720), "jetnews wide")
        return f"{msg} wide_right={r_wide['non_bg']:.2f}"
    return f"{msg} resizable=false"


def verify_jetsnack(s, resizable):
    init = Image.open(s["init"]).convert("RGB")
    tap = Image.open(s["tap"]).convert("RGB")
    back = Image.open(s["back"]).convert("RGB")
    search = Image.open(s["search"]).convert("RGB")
    mae_tap = pixel_mae(init, tap)
    mae_back_tap = pixel_mae(tap, back)
    mae_init_back = pixel_mae(init, back)
    mae_search = pixel_mae(back, search)
    if mae_tap < 5.0:
        raise AssertionError(f"jetsnack: snack tap did not change frame (mae={mae_tap:.2f})")
    if mae_back_tap < 5.0 or mae_init_back > 12.0:
        raise AssertionError(f"jetsnack: back failed (tap->back={mae_back_tap:.2f}, init->back={mae_init_back:.2f})")
    if mae_search < 5.0:
        raise AssertionError(f"jetsnack: search tab tap did not change frame (mae={mae_search:.2f})")
    msg = f"tap={mae_tap:.2f} init->back={mae_init_back:.2f} search={mae_search:.2f}"
    if resizable:
        r_wide = check_resized_frame(s["wide"], (900, 700), "jetsnack wide")
        return f"{msg} wide_right={r_wide['non_bg']:.2f}"
    return f"{msg} resizable=false"


def verify_jetchat(s, resizable):
    init = Image.open(s["init"]).convert("RGB")
    typed = Image.open(s["typed"]).convert("RGB")
    drawer = Image.open(s["drawer"]).convert("RGB")
    mae_type_input = pixel_mae(init, typed, (0, 700, 412, 840))
    mae_drawer = pixel_mae(typed, drawer)
    if mae_type_input < 5.0:
        raise AssertionError(f"jetchat: typing did not change input bar (mae={mae_type_input:.2f})")
    if mae_drawer < 15.0:
        raise AssertionError(f"jetchat: drawer tap did not open navigation drawer (mae={mae_drawer:.2f})")
    msg = f"type_bar={mae_type_input:.2f} drawer={mae_drawer:.2f}"
    if resizable:
        r_wide = check_resized_frame(s["wide"], (900, 700), "jetchat wide")
        return f"{msg} wide_right={r_wide['non_bg']:.2f}"
    return f"{msg} resizable=false"


def verify_jetlagged(s, resizable):
    init = Image.open(s["init"]).convert("RGB")
    tap = Image.open(s["tap"]).convert("RGB")
    scroll = Image.open(s["scroll"]).convert("RGB")
    mae_tap = pixel_mae(init, tap)
    mae_scroll = pixel_mae(tap, scroll)
    if mae_tap < 3.0:
        raise AssertionError(f"jetlagged: bar tap did not change frame (mae={mae_tap:.2f})")
    if mae_scroll < 12.0:
        raise AssertionError(f"jetlagged: scroll did not move viewport (mae={mae_scroll:.2f})")
    msg = f"tap={mae_tap:.2f} scroll={mae_scroll:.2f}"
    if resizable:
        r_wide = check_resized_frame(s["wide"], (960, 720), "jetlagged wide")
        return f"{msg} wide_right={r_wide['non_bg']:.2f}"
    return f"{msg} resizable=false"


def verify_jetcaster(s, resizable):
    init = Image.open(s["init"]).convert("RGB")
    detail = Image.open(s["detail"]).convert("RGB")
    back = Image.open(s["back"]).convert("RGB")
    scroll = Image.open(s["scroll"]).convert("RGB")
    mae_detail = pixel_mae(init, detail)
    mae_back = pixel_mae(detail, back)
    mae_init_back = pixel_mae(init, back)
    mae_scroll = pixel_mae(back, scroll)
    if mae_detail < 15.0:
        raise AssertionError(f"jetcaster: podcast tap did not open detail (mae={mae_detail:.2f})")
    if mae_back < 15.0 or mae_init_back > 12.0:
        raise AssertionError(f"jetcaster: back did not restore feed (detail->back={mae_back:.2f}, init->back={mae_init_back:.2f})")
    if mae_scroll < 10.0:
        raise AssertionError(f"jetcaster: scroll did not move Discover feed (mae={mae_scroll:.2f})")
    msg = f"detail={mae_detail:.2f} init->back={mae_init_back:.2f} scroll={mae_scroll:.2f}"
    if resizable:
        r_wide = check_resized_frame(s["wide"], (960, 720), "jetcaster wide")
        return f"{msg} wide_right={r_wide['non_bg']:.2f}"
    return f"{msg} resizable=false"


def run_sample(sample):
    name = sample["name"]
    apk = sample["apk"]
    if not os.path.exists(apk):
        raise FileNotFoundError(f"{name}: missing APK {apk}")
    resizable = is_apk_resizable(apk)
    snaps = sample["snaps"]
    for p in snaps.values():
        if os.path.exists(p):
            os.remove(p)
    steps_str = sample["steps"](snaps, resizable)
    cmd = [MAPK, "interact", apk, "--size", sample["size"], "--steps", steps_str]
    proc = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, timeout=180)
    if proc.returncode != 0:
        raise RuntimeError(
            f"{name}: mapk interact exited with {proc.returncode}\nSTDOUT:\n{proc.stdout}\nSTDERR:\n{proc.stderr}"
        )
    expected_snaps = snaps if resizable else {k: v for k, v in snaps.items() if k not in ("tablet", "desktop", "wide")}
    for label, p in expected_snaps.items():
        if not os.path.exists(p) or os.path.getsize(p) < 1000:
            raise AssertionError(f"{name}: missing/empty snapshot '{label}' at {p}")
    summary = sample["verify"](snaps, resizable)
    print(f"PASS {name}: {summary}")


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    filters = set(arg.lower() for arg in sys.argv[1:])
    samples = build_samples(OUT_DIR)
    if filters:
        samples = [s for s in samples if s["name"] in filters]
        if len(samples) < 1:
            print(f"No samples matched filters: {sorted(filters)}", file=sys.stderr)
            return 2

    failures = []
    for sample in samples:
        try:
            run_sample(sample)
        except Exception as e:
            failures.append(f"{sample['name']}: {e}")
            print(f"FAIL {sample['name']}: {e}", file=sys.stderr)

    if len(failures) > 0:
        print(f"\n{len(failures)} interaction check(s) failed.", file=sys.stderr)
        return 1
    print(f"\nALL {len(samples)} COMPOSE INTERACTION CHECKS PASSED.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
