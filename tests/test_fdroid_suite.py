#!/opt/homebrew/bin/python3
import argparse
from collections import Counter, defaultdict
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request
import zipfile

try:
    from PIL import Image, ImageDraw
    HAS_PIL = True
except ImportError:
    HAS_PIL = False

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAPK = os.path.join(ROOT, "mapk")
FDROID_DIR = os.path.join(ROOT, "tests", "out", "fdroid")
APKS_DIR = os.path.join(FDROID_DIR, "apks")
SCREENS_DIR = os.path.join(FDROID_DIR, "screens")
REPORT_PATH = os.path.join(FDROID_DIR, "report.json")
CONTACT_SHEET_PATH = os.path.join(FDROID_DIR, "contact_sheet.png")

APPS = [
    ("fossify-notes", "org.fossify.notes", "notes"),
    ("fossify-clock", "org.fossify.clock", "utility"),
    ("aegis", "com.beemdevelopment.aegis", "security"),
    ("uhabits", "org.isoron.uhabits", "habits"),
    ("markor", "net.gsantner.markor", "editor"),
    ("auxio", "org.oxycblt.auxio", "music"),
    ("antennapod", "de.danoeh.antennapod", "podcasts"),
    ("newpipe", "org.schabi.newpipe", "video"),
    ("libretube", "com.github.libretube", "video"),
    ("breezy-weather", "org.breezyweather", "weather"),
    ("fdroid", "org.fdroid.fdroid", "store"),
    ("solitaire", "de.tobiasbielefeld.solitaire", "game"),
    ("tasks", "org.tasks", "tasks"),
    ("feeder", "com.nononsenseapps.feeder", "rss"),
    ("ankidroid", "com.ichi2.anki", "flashcards"),
    ("foss-browser", "de.baumann.browser", "browser"),
    ("einkbro", "info.plateaukao.einkbro", "browser"),
    ("privacy-browser", "com.stoutner.privacybrowser.standard", "browser"),
    ("osmdroid", "org.osmdroid", "maps"),
    ("vespucci", "de.blau.android", "maps"),
    ("trail-sense", "com.kylecorry.trail_sense", "maps"),
    ("offi", "de.schildbach.oeffi", "maps"),
    ("organic-maps", "app.organicmaps", "maps"),
]

ERROR_RE = re.compile(
    r"(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError|NoSuchFieldError|"
    r"UnsatisfiedLinkError|VerifyError|Resources\$NotFoundException|InflateException|"
    r"NullPointerException|IllegalStateException|IllegalArgumentException|"
    r"UnsupportedOperationException|SecurityException|RuntimeException|Exception|Error)\b"
)


def fetch_json(url, retries=3):
    last_err = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "mAPK-fdroid-test/1.0"})
            with urllib.request.urlopen(req, timeout=20) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except Exception as e:
            last_err = e
            if attempt + 1 < retries:
                time.sleep(1.5 * (attempt + 1))
    raise last_err


def apk_supports_arm64(apk_path):
    try:
        with zipfile.ZipFile(apk_path, "r") as zf:
            names = zf.namelist()
    except Exception:
        return False
    has_libs = any(n.startswith("lib/") for n in names)
    if not has_libs:
        return True
    return any(n.startswith("lib/arm64-v8a/") for n in names)


def download_apk_candidate(dl_url, dst_path):
    tmp_path = dst_path + ".tmp"
    last_err = None
    for attempt in range(retries_count()):
        try:
            req = urllib.request.Request(dl_url, headers={"User-Agent": "mAPK-fdroid-test/1.0"})
            with urllib.request.urlopen(req, timeout=90) as resp:
                with open(tmp_path, "wb") as out:
                    while True:
                        chunk = resp.read(1024 * 128)
                        if not chunk:
                            break
                        out.write(chunk)
            os.replace(tmp_path, dst_path)
            return
        except Exception as e:
            last_err = e
            if os.path.exists(tmp_path):
                os.remove(tmp_path)
            if attempt + 1 < retries_count():
                time.sleep(2.0 * (attempt + 1))
    raise last_err


def download_apk(name, pkg, refresh=False):
    os.makedirs(APKS_DIR, exist_ok=True)
    apk_path = os.path.join(APKS_DIR, f"{name}.apk")
    meta_path = os.path.join(APKS_DIR, f"{name}.meta.json")

    if (
        not refresh
        and os.path.isfile(apk_path)
        and os.path.getsize(apk_path) > 10000
        and os.path.isfile(meta_path)
        and apk_supports_arm64(apk_path)
    ):
        with open(meta_path, "r", encoding="utf-8") as f:
            meta = json.load(f)
        return apk_path, meta

    api_url = f"https://f-droid.org/api/v1/packages/{pkg}"
    info = fetch_json(api_url)
    pkgs = info.get("packages", [])
    suggested_vc = info.get("suggestedVersionCode")
    if suggested_vc is None:
        if len(pkgs) < 1:
            raise RuntimeError(f"No packages returned by F-Droid API for {pkg}")
        suggested_vc = pkgs[0]["versionCode"]
    target_vn = next((x.get("versionName", "?") for x in pkgs if x.get("versionCode") == suggested_vc), "?")

    candidates = [(suggested_vc, target_vn)]
    same_ver = sorted(
        [x for x in pkgs if x.get("versionCode") != suggested_vc and x.get("versionName") == target_vn],
        key=lambda x: x.get("versionCode", 0),
        reverse=True,
    )
    for item in same_ver:
        candidates.append((item["versionCode"], item.get("versionName", target_vn)))

    chosen_vc = None
    chosen_vn = target_vn
    chosen_url = None
    fallback_path = apk_path + ".fallback"
    cand_tmp = apk_path + ".cand"

    for idx, (cand_vc, cand_vn) in enumerate(candidates):
        dl_url = f"https://f-droid.org/repo/{pkg}_{cand_vc}.apk"
        try:
            download_apk_candidate(dl_url, cand_tmp)
        except Exception:
            if idx == len(candidates) - 1 and chosen_vc is None and not os.path.isfile(fallback_path):
                raise
            continue
        if apk_supports_arm64(cand_tmp):
            os.replace(cand_tmp, apk_path)
            if os.path.exists(fallback_path):
                os.remove(fallback_path)
            chosen_vc = cand_vc
            chosen_vn = cand_vn
            chosen_url = dl_url
            break
        if chosen_vc is None:
            os.replace(cand_tmp, fallback_path)
            chosen_vc = cand_vc
            chosen_vn = cand_vn
            chosen_url = dl_url
        elif os.path.exists(cand_tmp):
            os.remove(cand_tmp)

    if chosen_url is None or not os.path.isfile(apk_path):
        if os.path.isfile(fallback_path):
            os.replace(fallback_path, apk_path)
        else:
            raise RuntimeError(f"Failed downloading candidate APK for {pkg}")

    meta = {
        "package": pkg,
        "versionName": chosen_vn,
        "versionCode": chosen_vc,
        "sizeBytes": os.path.getsize(apk_path),
        "url": chosen_url,
    }
    with open(meta_path, "w", encoding="utf-8") as f:
        json.dump(meta, f, indent=2)
    return apk_path, meta


def retries_count():
    return 3


def run_cmd(cmd, timeout_s):
    t0 = time.monotonic()
    try:
        proc = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, timeout=timeout_s)
        return proc.returncode, proc.stdout, proc.stderr, time.monotonic() - t0, False
    except subprocess.TimeoutExpired as e:
        out = e.stdout.decode("utf-8", errors="replace") if isinstance(e.stdout, bytes) else (e.stdout or "")
        err = e.stderr.decode("utf-8", errors="replace") if isinstance(e.stderr, bytes) else (e.stderr or "")
        return -1, out, err, time.monotonic() - t0, True


def parse_inspect(stdout):
    res = {"target_sdk": None, "resizable": None, "native_libs": [], "native_count": 0}
    lines = stdout.splitlines()
    in_native = False
    for line in lines:
        if in_native:
            s = line.strip()
            if s.startswith("- "):
                res["native_libs"].append(s[2:].strip())
                continue
            in_native = False
        if line.startswith("SDK:"):
            m = re.search(r"target\s+(\d+)", line)
            if m:
                res["target_sdk"] = int(m.group(1))
        elif line.startswith("Resizable:"):
            res["resizable"] = line.split(":", 1)[1].strip().lower() == "true"
        elif line.startswith("Native libs:"):
            rest = line.split(":", 1)[1].strip()
            if rest.startswith("none"):
                res["native_libs"] = []
            elif rest.startswith("[") and rest.endswith("]"):
                inner = rest[1:-1].strip()
                res["native_libs"] = [x.strip() for x in inner.split(",") if x.strip()]
            elif rest.isdigit():
                in_native = True
            else:
                in_native = True
    res["native_count"] = len(res["native_libs"])
    return res


def count_view_hierarchy(stdout):
    count = 0
    in_tree = False
    for line in stdout.splitlines():
        if line.startswith("View hierarchy:"):
            in_tree = True
            continue
        if in_tree:
            if line.startswith("  "):
                count += 1
            else:
                in_tree = False
    return count


def extract_root_cause(stdout, stderr, timed_out=False):
    if timed_out:
        return "TimeoutExpired"
    combined = (stderr or "") + "\n" + (stdout or "")
    lines = [ln.rstrip() for ln in combined.splitlines() if ln.strip()]
    best_line = None
    best_idx = -1
    for i, ln in enumerate(lines):
        if "Caused by:" in ln or ERROR_RE.search(ln):
            best_line = ln.strip()
            best_idx = i
            if "Caused by:" in ln:
                #prefer the deepest Caused by line
                continue
            if best_line.startswith("[") or "Exception" in best_line or "Error" in best_line:
                break
    if best_line is None:
        return lines[-1].strip()[:180] if lines else "Unknown failure (no output)"
    frame = ""
    for j in range(best_idx + 1, min(len(lines), best_idx + 8)):
        s = lines[j].strip()
        if s.startswith("at "):
            frame = " " + s
            break
    summary = (best_line + frame).strip()
    if len(summary) > 220:
        summary = summary[:217] + "..."
    return summary


def classify_error_bucket(cause):
    if not cause:
        return "Unknown"
    if "TimeoutExpired" in cause:
        return "Timeout"
    for key in (
        "UnsatisfiedLinkError",
        "NoClassDefFoundError",
        "ClassNotFoundException",
        "NoSuchMethodError",
        "NoSuchFieldError",
        "VerifyError",
        "Resources$NotFoundException",
        "InflateException",
        "UnsupportedOperationException",
        "SecurityException",
        "NullPointerException",
        "IllegalStateException",
        "IllegalArgumentException",
    ):
        if key in cause:
            return key
    m = re.search(r"([A-Za-z0-9_$.]+(?:Exception|Error))", cause)
    if m:
        return m.group(1).split(".")[-1]
    return "Other"


def analyze_screenshot(png_path):
    if not os.path.isfile(png_path) or os.path.getsize(png_path) < 100:
        return {"status": "MISSING", "non_bg_pct": 0.0, "color_buckets": 0}
    if not HAS_PIL:
        return {"status": "SAVED", "non_bg_pct": 0.0, "color_buckets": 0}
    img = Image.open(png_path).convert("RGB")
    small = img.resize((104, 216), Image.Resampling.BILINEAR)
    pixels = list(small.get_flattened_data() if hasattr(small, "get_flattened_data") else small.getdata())
    n = len(pixels)
    if n < 1:
        return {"status": "BLANK", "non_bg_pct": 0.0, "color_buckets": 0}
    bg = Counter(pixels).most_common(1)[0][0]
    non_bg = 0
    buckets = set()
    for r, g, b in pixels:
        if abs(r - bg[0]) > 8 or abs(g - bg[1]) > 8 or abs(b - bg[2]) > 8:
            non_bg += 1
        buckets.add((r >> 4, g >> 4, b >> 4))
    ratio = non_bg / n
    nb = len(buckets)
    if ratio >= 0.02 and nb >= 6:
        status = "RENDERED"
    elif ratio >= 0.003 or nb >= 3:
        status = "SPARSE"
    else:
        status = "BLANK"
    return {
        "status": status,
        "non_bg_pct": round(ratio * 100.0, 2),
        "color_buckets": nb,
    }


def build_contact_sheet(entries):
    if not HAS_PIL:
        return
    cols = 5
    thumb_w = 206
    thumb_h = 432
    label_h = 28
    pad = 12
    rows = max(1, (len(entries) + cols - 1) // cols)
    canvas = Image.new(
        "RGB",
        (cols * thumb_w + (cols + 1) * pad, rows * (thumb_h + label_h) + (rows + 1) * pad),
        (24, 24, 28),
    )
    draw = ImageDraw.Draw(canvas)

    for idx, entry in enumerate(entries):
        r = idx // cols
        c = idx % cols
        x = pad + c * (thumb_w + pad)
        y = pad + r * (thumb_h + label_h + pad)
        name = entry["name"]
        scr = entry.get("screenshot", {})
        status = scr.get("status", "FAIL" if not entry["verify"]["ok"] else "MISSING")
        png = entry.get("screen_path")
        if png and os.path.isfile(png):
            try:
                im = Image.open(png).convert("RGB").resize((thumb_w, thumb_h), Image.Resampling.LANCZOS)
                canvas.paste(im, (x, y + label_h))
            except Exception:
                draw.rectangle((x, y + label_h, x + thumb_w, y + label_h + thumb_h), fill=(48, 28, 28))
        else:
            draw.rectangle((x, y + label_h, x + thumb_w, y + label_h + thumb_h), fill=(40, 40, 46))
            draw.text((x + 12, y + label_h + 20), f"verify: {entry['verify'].get('bucket', 'FAIL')}", fill=(240, 140, 140))

        color = (120, 230, 140) if status == "RENDERED" else ((240, 200, 90) if status == "SPARSE" else (240, 110, 110))
        draw.text((x + 2, y + 6), f"{name} [{status}]", fill=color)

    canvas.save(CONTACT_SHEET_PATH)


def test_app(name, pkg, cat, args):
    entry = {"name": name, "package": pkg, "category": cat}
    print(f"[{name}] downloading/checking {pkg}...")
    try:
        apk_path, meta = download_apk(name, pkg, refresh=args.refresh)
        entry["meta"] = meta
    except Exception as e:
        entry["download_error"] = str(e)
        entry["inspect"] = {"ok": False}
        entry["verify"] = {"ok": False, "bucket": "DownloadError", "cause": str(e)}
        entry["screenshot"] = {"status": "SKIPPED"}
        entry["bench"] = {"ok": False}
        print(f"  download FAIL: {e}")
        return entry

    t_scale = args.timeout_scale
    rc, out, err, elapsed, to = run_cmd([MAPK, "inspect", apk_path], int(25 * t_scale))
    insp = parse_inspect(out) if rc == 0 else {}
    insp["ok"] = (rc == 0)
    insp["elapsed_s"] = round(elapsed, 2)
    entry["inspect"] = insp
    if rc != 0:
        entry["verify"] = {"ok": False, "bucket": "InspectError", "cause": extract_root_cause(out, err, to)}
        entry["screenshot"] = {"status": "SKIPPED"}
        entry["bench"] = {"ok": False}
        print(f"  inspect FAIL: {entry['verify']['cause']}")
        return entry

    rc, out, err, elapsed, to = run_cmd([MAPK, "verify", apk_path], int(90 * t_scale))
    v_ok = (rc == 0)
    views = count_view_hierarchy(out) if v_ok else 0
    ver = {
        "ok": v_ok,
        "views": views,
        "elapsed_s": round(elapsed, 2),
    }
    if not v_ok:
        cause = extract_root_cause(out, err, to)
        ver["cause"] = cause
        ver["bucket"] = classify_error_bucket(cause)
        ver["stderr_tail"] = "\n".join((err or "").splitlines()[-25:])
    entry["verify"] = ver

    if not v_ok:
        entry["screenshot"] = {"status": "SKIPPED"}
        entry["bench"] = {"ok": False}
        print(f"  verify FAIL ({ver['elapsed_s']}s): {ver['cause']}")
        return entry

    os.makedirs(SCREENS_DIR, exist_ok=True)
    screen_path = os.path.join(SCREENS_DIR, f"{name}.png")
    if os.path.exists(screen_path):
        os.remove(screen_path)
    entry["screen_path"] = screen_path

    rc, out, err, elapsed, to = run_cmd(
        [MAPK, "screenshot", apk_path, screen_path, "--size", "412x863", "--wait", "1800"],
        int(90 * t_scale),
    )
    if rc == 0 and os.path.isfile(screen_path):
        scr = analyze_screenshot(screen_path)
        scr["ok"] = True
        scr["elapsed_s"] = round(elapsed, 2)
    else:
        cause = extract_root_cause(out, err, to)
        scr = {
            "ok": False,
            "status": "CRASH",
            "cause": cause,
            "bucket": classify_error_bucket(cause),
            "elapsed_s": round(elapsed, 2),
        }
    entry["screenshot"] = scr

    if args.skip_bench or not scr.get("ok") or scr.get("status") not in ("RENDERED", "SPARSE", "SAVED"):
        entry["bench"] = {"ok": False, "skipped": True}
        print(f"  verify PASS ({views} views) | screen {scr['status']} (non_bg={scr.get('non_bg_pct', 0)}%)")
        return entry

    bench_json = os.path.join(FDROID_DIR, f"bench_{name}.json")
    rc, out, err, elapsed, to = run_cmd(
        [
            MAPK, "bench", apk_path,
            "--size", "412x863",
            "--warmup", "800",
            "--duration", "500",
            "--scenarios", "boot,anim_uncapped,tap,drag_60hz",
            "--json", bench_json,
        ],
        int(100 * t_scale),
    )
    if rc == 0 and os.path.isfile(bench_json):
        with open(bench_json, "r", encoding="utf-8") as f:
            bdata = json.load(f)
        sc = bdata.get("scenarios", {})
        entry["bench"] = {
            "ok": True,
            "boot_ms": sc.get("boot", {}).get("total_boot_ms"),
            "max_fps": sc.get("anim_uncapped", {}).get("max_fps"),
            "frame_p50_ms": sc.get("anim_uncapped", {}).get("frame_ms", {}).get("p50"),
            "tap_p50_ms": sc.get("tap", {}).get("input_to_frame_ms", {}).get("p50"),
            "drag_p95_ms": sc.get("drag_60hz", {}).get("input_to_frame_ms", {}).get("p95"),
            "drag_changed": sc.get("drag_60hz", {}).get("changed_frames"),
        }
        print(
            f"  PASS views={views} screen={scr['status']} "
            f"boot={entry['bench']['boot_ms']}ms fps={entry['bench']['max_fps']} "
            f"tap_p50={entry['bench']['tap_p50_ms']}ms drag_p95={entry['bench']['drag_p95_ms']}ms"
        )
    else:
        cause = extract_root_cause(out, err, to)
        entry["bench"] = {
            "ok": False,
            "cause": cause,
            "bucket": classify_error_bucket(cause),
        }
        print(f"  verify PASS ({views} views) | screen {scr['status']} | bench FAIL: {cause}")
    return entry


def print_summary(entries):
    headers = ["App", "Ver", "SDK", "Native", "Verify", "Views", "Screen", "Boot(ms)", "MaxFPS", "Tap_p50", "Drag_p95"]
    rows = []
    for e in entries:
        meta = e.get("meta", {})
        insp = e.get("inspect", {})
        ver = e.get("verify", {})
        scr = e.get("screenshot", {})
        b = e.get("bench", {})
        ver_str = "PASS" if ver.get("ok") else ver.get("bucket", "FAIL")
        scr_str = scr.get("status", "-")
        if scr_str in ("RENDERED", "SPARSE"):
            scr_str = f"{scr_str}({scr.get('non_bg_pct', 0):.0f}%)"
        rows.append([
            e["name"],
            str(meta.get("versionName", "-"))[:10],
            str(insp.get("target_sdk", "-")),
            str(insp.get("native_count", "-")),
            ver_str[:18],
            str(ver.get("views", "-")) if ver.get("ok") else "-",
            scr_str,
            f"{b['boot_ms']:.0f}" if b.get("boot_ms") is not None else "-",
            f"{b['max_fps']:.0f}" if b.get("max_fps") is not None else "-",
            f"{b['tap_p50_ms']:.2f}" if b.get("tap_p50_ms") is not None else "-",
            f"{b['drag_p95_ms']:.2f}" if b.get("drag_p95_ms") is not None else "-",
        ])

    widths = [len(h) for h in headers]
    for r in rows:
        for i, cell in enumerate(r):
            widths[i] = max(widths[i], len(cell))
    fmt = "  ".join(f"{{:<{w}}}" for w in widths)
    print("\n=== F-Droid Compatibility & Performance Summary ===")
    print(fmt.format(*headers))
    print("  ".join("-" * w for w in widths))
    for r in rows:
        print(fmt.format(*r))

    total = len(entries)
    v_pass = sum(1 for e in entries if e["verify"].get("ok"))
    rendered = sum(1 for e in entries if e["screenshot"].get("status") == "RENDERED")
    sparse = sum(1 for e in entries if e["screenshot"].get("status") == "SPARSE")
    b_pass = sum(1 for e in entries if e["bench"].get("ok"))
    print(f"\nTotals: {v_pass}/{total} booted (verify), {rendered}/{total} rendered ({sparse} sparse), {b_pass}/{total} benchmarked.")

    buckets = defaultdict(list)
    for e in entries:
        ver = e["verify"]
        scr = e["screenshot"]
        b = e["bench"]
        if not ver.get("ok"):
            buckets[ver.get("bucket", "VerifyFail")].append((e["name"], "verify", ver.get("cause", "")))
        elif not scr.get("ok"):
            buckets[scr.get("bucket", "ScreenFail")].append((e["name"], "screenshot", scr.get("cause", "")))
        elif scr.get("status") == "BLANK":
            buckets["BlankScreen"].append((e["name"], "screenshot", "Rendered blank frame"))
        elif not b.get("ok") and not b.get("skipped"):
            buckets[b.get("bucket", "BenchFail")].append((e["name"], "bench", b.get("cause", "")))

    if buckets:
        print("\n=== Failure Breakdown ===")
        for bucket, items in sorted(buckets.items(), key=lambda kv: -len(kv[1])):
            print(f"  {bucket} ({len(items)}):")
            for app_name, stage, cause in items:
                print(f"    - {app_name} [{stage}]: {cause}")


def main():
    parser = argparse.ArgumentParser(description="Download and test popular F-Droid APKs on mAPK")
    parser.add_argument("apps", nargs="*", help="Filter app names")
    parser.add_argument("--refresh", action="store_true", help="Re-download APKs")
    parser.add_argument("--skip-bench", action="store_true", help="Skip bench stage")
    parser.add_argument("--timeout-scale", type=float, default=1.0, help="Multiply command timeouts")
    args = parser.parse_args()

    os.makedirs(FDROID_DIR, exist_ok=True)
    filters = set(a.lower() for a in args.apps)
    selected = [a for a in APPS if not filters or a[0] in filters or a[1].lower() in filters]
    if len(selected) < 1:
        print(f"No matching F-Droid apps for {args.apps}", file=sys.stderr)
        return 2

    entries = []
    for name, pkg, cat in selected:
        entries.append(test_app(name, pkg, cat, args))

    with open(REPORT_PATH, "w", encoding="utf-8") as f:
        json.dump({"apps": entries}, f, indent=2)
    build_contact_sheet(entries)
    print_summary(entries)
    print(f"\nReport JSON: {REPORT_PATH}")
    if HAS_PIL:
        print(f"Contact sheet: {CONTACT_SHEET_PATH}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
