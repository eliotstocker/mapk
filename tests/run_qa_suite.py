#!/opt/homebrew/bin/python3
import argparse
import json
import os
import subprocess
import sys
import time

try:
    from PIL import Image, ImageChops
except ImportError:
    print("FAIL: Pillow is required (/opt/homebrew/bin/python3)", file=sys.stderr)
    sys.exit(2)

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAPK = os.path.join(ROOT, "mapk")
QA_DIR = os.path.join(ROOT, "tests", "out", "qa")
PERF_OUT = os.path.join(ROOT, "tests", "out", "perf", "latest.json")
DEFAULT_BASELINE = os.path.join(ROOT, "tests", "out", "perf", "baseline_post_opt.json")
DEFAULT_REPORT = os.path.join(QA_DIR, "latest_report.json")
JAVA21_HOME = "/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"
CURATED_FDROID_APPS = [
    "fdroid",
    "solitaire",
    "libretube",
    "ankidroid",
    "auxio",
    "foss-browser",
    "osmdroid",
]
CORE_VERIFY_APKS = [
    ("notes", os.path.join(ROOT, "demo", "out", "notes.apk")),
    ("browser", os.path.join(ROOT, "demo", "out", "browser.apk")),
    ("bench", os.path.join(ROOT, "demo", "out", "bench.apk")),
    ("lmp", os.path.join(ROOT, "tests", "fixtures", "little-music-player-2.13.apk")),
]


def resolve_env(use_java21=False):
    env = os.environ.copy()
    if use_java21 or not env.get("JAVA_HOME"):
        if os.path.isdir(JAVA21_HOME):
            env["JAVA_HOME"] = JAVA21_HOME
    return env


def run_cmd(cmd, timeout_s=180, env=None):
    t0 = time.monotonic()
    try:
        proc = subprocess.run(
            cmd,
            cwd=ROOT,
            env=env,
            capture_output=True,
            text=True,
            timeout=timeout_s,
        )
        return proc.returncode, proc.stdout, proc.stderr, round(time.monotonic() - t0, 2), False
    except subprocess.TimeoutExpired as e:
        out = e.stdout.decode("utf-8", errors="replace") if isinstance(e.stdout, bytes) else (e.stdout or "")
        err = e.stderr.decode("utf-8", errors="replace") if isinstance(e.stderr, bytes) else (e.stderr or "")
        return 124, out, err + f"\n[timeout after {timeout_s}s]", round(time.monotonic() - t0, 2), True


def tail_lines(out, err, max_lines=20):
    combined = ((out or "") + "\n" + (err or "")).strip().splitlines()
    return "\n".join(combined[-max_lines:]) if combined else ""


def get_pixels(img):
    return list(img.get_flattened_data() if hasattr(img, "get_flattened_data") else img.getdata())


def region_stats(img, box=None):
    sub = img.crop(box) if box is not None else img
    sub = sub.convert("RGB")
    pixels = get_pixels(sub)
    n = len(pixels)
    if n < 1:
        return {"non_bg_pct": 0.0, "color_buckets": 0}
    bg = pixels[0]
    non_bg = 0
    buckets = set()
    for p in pixels:
        if abs(p[0] - bg[0]) > 8 or abs(p[1] - bg[1]) > 8 or abs(p[2] - bg[2]) > 8:
            non_bg += 1
        buckets.add((p[0] >> 5, p[1] >> 5, p[2] >> 5))
    return {
        "non_bg_pct": non_bg / n,
        "color_buckets": len(buckets),
    }


def pixel_mae(img_a, img_b, box=None):
    if box is not None:
        img_a = img_a.crop(box)
        img_b = img_b.crop(box)
    if img_a.size != img_b.size:
        raise AssertionError(f"size mismatch {img_a.size} != {img_b.size}")
    diff = ImageChops.difference(img_a.convert("RGB"), img_b.convert("RGB"))
    px = get_pixels(diff)
    if len(px) < 1:
        return 0.0
    total = sum(r + g + b for r, g, b in px)
    return total / (len(px) * 3.0)


def make_stage(name, status, elapsed_s, details=None, error_tail=""):
    return {
        "name": name,
        "status": status,
        "elapsed_s": round(elapsed_s, 2),
        "details": details or {},
        "error_tail": error_tail,
    }


def stage_build(env):
    rc, out, err, elapsed, _ = run_cmd(["./build.sh"], timeout_s=300, env=env)
    return make_stage(
        "build",
        "PASS" if rc == 0 else "FAIL",
        elapsed,
        {"java_home": env.get("JAVA_HOME", "")},
        "" if rc == 0 else tail_lines(out, err),
    )


def stage_core_verify(env):
    t0 = time.monotonic()
    details = {}
    failures = []
    for name, apk_path in CORE_VERIFY_APKS:
        if not os.path.isfile(apk_path):
            details[name] = {"ok": False, "error": f"missing APK: {apk_path}"}
            failures.append(f"{name}: missing {apk_path}")
            continue
        rc, out, err, elapsed, _ = run_cmd([MAPK, "verify", apk_path], timeout_s=90, env=env)
        ok = rc == 0
        details[name] = {"ok": ok, "elapsed_s": elapsed}
        if not ok:
            failures.append(f"{name}: {tail_lines(out, err, 8)}")
    return make_stage(
        "core_verify",
        "PASS" if not failures else "FAIL",
        time.monotonic() - t0,
        details,
        "\n".join(failures),
    )


def stage_visual_parity(mode, env):
    t0 = time.monotonic()
    details = {}
    failures = []
    artifacts = []

    rc, out, err, elapsed, _ = run_cmd(
        [sys.executable, os.path.join(ROOT, "tests", "verify_screenshot.py")],
        timeout_s=120,
        env=env,
    )
    details["little_music_player"] = {"ok": rc == 0, "elapsed_s": elapsed}
    lmp_comp = os.path.join(ROOT, "tests", "out", "lmp_comparison.png")
    if os.path.isfile(lmp_comp):
        artifacts.append(lmp_comp)
    if rc != 0:
        failures.append(f"verify_screenshot.py: {tail_lines(out, err, 10)}")

    reply_apk = os.path.join(
        ROOT, "tests", "out", "compose-samples", "Reply",
        "app", "build", "outputs", "apk", "debug", "app-debug.apk",
    )
    if mode in ("standard", "full") and os.path.isfile(reply_apk):
        rc2, out2, err2, el2, _ = run_cmd(
            [sys.executable, os.path.join(ROOT, "tests", "verify_compose_samples.py")],
            timeout_s=240,
            env=env,
        )
        details["compose_samples"] = {"ok": rc2 == 0, "elapsed_s": el2}
        for name in ("jetnews", "jetsnack", "reply", "jetchat", "jetlagged", "jetcaster"):
            comp = os.path.join(ROOT, "tests", "out", f"compose_{name}_comparison.png")
            if os.path.isfile(comp):
                artifacts.append(comp)
        if rc2 != 0:
            failures.append(f"verify_compose_samples.py: {tail_lines(out2, err2, 10)}")
    else:
        details["compose_samples"] = {
            "ok": True,
            "skipped": True,
            "reason": "quick mode" if mode == "quick" else "compose-samples APKs absent",
        }

    return make_stage(
        "visual_parity",
        "PASS" if not failures else "FAIL",
        time.monotonic() - t0,
        details,
        "\n".join(failures),
    ), artifacts


def stage_compose_interactions(mode, env):
    reply_apk = os.path.join(
        ROOT, "tests", "out", "compose-samples", "Reply",
        "app", "build", "outputs", "apk", "debug", "app-debug.apk",
    )
    if mode == "quick" or not os.path.isfile(reply_apk):
        reason = "quick mode" if mode == "quick" else "compose-samples APKs absent"
        return make_stage("compose_interactions", "SKIP", 0.0, {"reason": reason})
    rc, out, err, elapsed, _ = run_cmd(
        [sys.executable, os.path.join(ROOT, "tests", "verify_compose_interactions.py")],
        timeout_s=300,
        env=env,
    )
    return make_stage(
        "compose_interactions",
        "PASS" if rc == 0 else "FAIL",
        elapsed,
        {"stdout_tail": tail_lines(out, "", 8)},
        "" if rc == 0 else tail_lines(out, err, 12),
    )


def run_fdroid_interactive(env):
    t0 = time.monotonic()
    fdroid_apk = os.path.join(ROOT, "tests", "out", "fdroid", "apks", "fdroid.apk")
    if not os.path.isfile(fdroid_apk):
        return make_stage("fdroid_interactive", "SKIP", 0.0, {"reason": "fdroid.apk absent"}), []

    desk_init = os.path.join(QA_DIR, "fdroid_desk_init.png")
    desk_detail = os.path.join(QA_DIR, "fdroid_desk_detail.png")
    phone_detail = os.path.join(QA_DIR, "fdroid_phone_detail.png")
    phone_modal = os.path.join(QA_DIR, "fdroid_screenshot_modal.png")
    artifacts = []
    details = {}
    failures = []

    #run desktop and phone interact checks sequentially to avoid sqlite lock on fdroid_db
    rc1, out1, err1, _, _ = run_cmd(
        [
            MAPK, "interact", fdroid_apk, "--size", "960x680",
            "--steps", f"wait:3000;snap:{desk_init};tap:140,220;wait:3000;snap:{desk_detail}",
        ],
        timeout_s=90,
        env=env,
    )
    if rc1 != 0 or not os.path.isfile(desk_init) or not os.path.isfile(desk_detail):
        failures.append(f"desktop interact failed: {tail_lines(out1, err1, 8)}")
    else:
        artifacts.extend([desk_init, desk_detail])
        img_init = Image.open(desk_init).convert("RGB")
        img_det = Image.open(desk_detail).convert("RGB")
        w, h = img_det.size
        right_box = (w // 2, 40, w - 8, h - 40)
        pane_mae = pixel_mae(img_init, img_det, right_box)
        pane_stats = region_stats(img_det, right_box)
        details["desktop"] = {
            "right_pane_mae": round(pane_mae, 2),
            "right_pane_non_bg_pct": round(pane_stats["non_bg_pct"] * 100.0, 2),
            "right_pane_color_buckets": pane_stats["color_buckets"],
        }
        if pane_mae < 3.0:
            failures.append(f"desktop right pane did not update after tap (mae={pane_mae:.2f} < 3.0)")
        if pane_stats["non_bg_pct"] < 0.05 or pane_stats["color_buckets"] < 10:
            failures.append(
                f"desktop detail pane looks unloaded (non_bg={pane_stats['non_bg_pct']:.3f}, "
                f"buckets={pane_stats['color_buckets']})"
            )

    rc2, out2, err2, _, _ = run_cmd(
        [
            MAPK, "interact", fdroid_apk, "--size", "412x863",
            "--steps", f"wait:3000;tap:60,180;wait:3000;snap:{phone_detail};tap:100,450;wait:1500;snap:{phone_modal}",
        ],
        timeout_s=90,
        env=env,
    )
    if rc2 != 0 or not os.path.isfile(phone_detail) or not os.path.isfile(phone_modal):
        failures.append(f"phone interact failed: {tail_lines(out2, err2, 8)}")
    else:
        artifacts.extend([phone_detail, phone_modal])
        img_pd = Image.open(phone_detail).convert("RGB")
        img_pm = Image.open(phone_modal).convert("RGB")
        pd_stats = region_stats(img_pd)
        modal_mae = pixel_mae(img_pd, img_pm)
        details["phone"] = {
            "detail_non_bg_pct": round(pd_stats["non_bg_pct"] * 100.0, 2),
            "detail_color_buckets": pd_stats["color_buckets"],
            "modal_mae": round(modal_mae, 2),
        }
        if pd_stats["non_bg_pct"] < 0.05 or pd_stats["color_buckets"] < 12:
            failures.append(
                f"phone detail screen looks unloaded (non_bg={pd_stats['non_bg_pct']:.3f}, "
                f"buckets={pd_stats['color_buckets']})"
            )
        if modal_mae < 10.0:
            failures.append(f"tapping screenshot did not open modal viewer (mae={modal_mae:.2f} < 10.0)")

    return make_stage(
        "fdroid_interactive",
        "PASS" if not failures else "FAIL",
        time.monotonic() - t0,
        details,
        "\n".join(failures),
    ), artifacts


def run_solitaire_check(env):
    solitaire_apk = os.path.join(ROOT, "tests", "out", "fdroid", "apks", "solitaire.apk")
    if not os.path.isfile(solitaire_apk):
        return make_stage("solitaire_render", "SKIP", 0.0, {"reason": "solitaire.apk absent"}), []

    out_png = os.path.join(QA_DIR, "solitaire.png")
    rc, out, err, elapsed, _ = run_cmd(
        [MAPK, "screenshot", solitaire_apk, out_png, "--size", "412x863", "--wait", "1500"],
        timeout_s=90,
        env=env,
    )
    if rc != 0 or not os.path.isfile(out_png):
        return make_stage("solitaire_render", "FAIL", elapsed, {}, tail_lines(out, err, 10)), []

    stats = region_stats(Image.open(out_png).convert("RGB"))
    details = {
        "non_bg_pct": round(stats["non_bg_pct"] * 100.0, 2),
        "color_buckets": stats["color_buckets"],
    }
    failures = []
    if stats["non_bg_pct"] < 0.08 or stats["color_buckets"] < 20:
        failures.append(
            f"solitaire thumbnails failed check (non_bg={stats['non_bg_pct']:.3f}, "
            f"buckets={stats['color_buckets']})"
        )
    return make_stage(
        "solitaire_render",
        "PASS" if not failures else "FAIL",
        elapsed,
        details,
        "\n".join(failures),
    ), [out_png]


def cached_fdroid_names():
    apks_dir = os.path.join(ROOT, "tests", "out", "fdroid", "apks")
    if not os.path.isdir(apks_dir):
        return []
    names = []
    for entry in sorted(os.listdir(apks_dir)):
        if entry.endswith(".apk"):
            names.append(entry[:-4])
    return names


def stage_fdroid_suite(mode, env):
    if mode == "quick":
        return make_stage("fdroid_suite", "SKIP", 0.0, {"reason": "quick mode"}), []

    available = set(cached_fdroid_names())
    if mode == "standard":
        targets = [n for n in CURATED_FDROID_APPS if n in available]
    else:
        targets = sorted(available)

    if len(targets) < 1:
        return make_stage("fdroid_suite", "SKIP", 0.0, {"reason": "no cached F-Droid APKs"}), []

    cmd = [sys.executable, os.path.join(ROOT, "tests", "test_fdroid_suite.py")]
    if mode == "standard":
        cmd.append("--skip-bench")
    cmd.extend(targets)

    rc, out, err, elapsed, _ = run_cmd(cmd, timeout_s=900 if mode == "full" else 420, env=env)
    report_path = os.path.join(ROOT, "tests", "out", "fdroid", "report.json")
    artifacts = []
    contact = os.path.join(ROOT, "tests", "out", "fdroid", "contact_sheet.png")
    if os.path.isfile(contact):
        artifacts.append(contact)

    if rc != 0 or not os.path.isfile(report_path):
        return make_stage("fdroid_suite", "FAIL", elapsed, {"targets": targets}, tail_lines(out, err, 15)), artifacts

    with open(report_path, "r", encoding="utf-8") as f:
        fdata = json.load(f)

    #test_fdroid_suite.py exits 0 even if individual APKs fail, so inspect report.json
    failures = []
    passed_apps = []
    for app_entry in fdata.get("apps", []):
        app_name = app_entry.get("name", "?")
        ver = app_entry.get("verify", {})
        scr = app_entry.get("screenshot", {})
        bench = app_entry.get("bench", {})
        scr_path = app_entry.get("screen_path")
        ok = (
            ver.get("ok")
            and scr.get("ok")
            and scr.get("status") != "BLANK"
            and (mode != "full" or bench.get("ok") or bench.get("skipped"))
        )
        if ok:
            passed_apps.append(app_name)
        else:
            cause = ver.get("cause") or scr.get("cause") or scr.get("status") or bench.get("cause") or "failed"
            failures.append(f"{app_name}: {cause}")
            if scr_path and os.path.isfile(scr_path):
                artifacts.append(scr_path)

    details = {
        "targets": targets,
        "passed": len(passed_apps),
        "total": len(fdata.get("apps", [])),
    }
    return make_stage(
        "fdroid_suite",
        "PASS" if not failures else "FAIL",
        elapsed,
        details,
        "\n".join(failures),
    ), artifacts


def summarize_perf(perf_data, baseline_data):
    summary = {}
    base_apps = baseline_data.get("apps", {}) if baseline_data else {}
    for app_name, app_res in perf_data.get("apps", {}).items():
        sc = app_res.get("scenarios", {})
        item = {
            "boot_ms": sc.get("boot", {}).get("total_boot_ms"),
            "anim_60hz_p95_ms": sc.get("anim_60hz", {}).get("frame_ms", {}).get("p95"),
            "anim_uncapped_max_fps": sc.get("anim_uncapped", {}).get("max_fps"),
            "tap_p50_ms": sc.get("tap", {}).get("input_to_frame_ms", {}).get("p50"),
            "drag_60hz_p95_ms": sc.get("drag_60hz", {}).get("input_to_frame_ms", {}).get("p95"),
            "scroll_p95_ms": sc.get("scroll", {}).get("input_to_frame_ms", {}).get("p95"),
            "key_p95_ms": sc.get("key", {}).get("input_to_frame_ms", {}).get("p95"),
            "idle_redundant_pct": sc.get("idle", {}).get("redundant_pct"),
        }
        if app_name in base_apps:
            bsc = base_apps[app_name].get("scenarios", {})
            b_fps = bsc.get("anim_uncapped", {}).get("max_fps")
            c_fps = item["anim_uncapped_max_fps"]
            if b_fps and c_fps and b_fps > 0:
                item["anim_uncapped_fps_delta_pct"] = round(((c_fps - b_fps) / b_fps) * 100.0, 1)
        summary[app_name] = item
    return summary


def stage_perf(mode, args, env):
    if args.skip_perf:
        return make_stage("perf_bench", "SKIP", 0.0, {"reason": "--skip-perf"}), {}

    cmd = [
        sys.executable,
        os.path.join(ROOT, "tests", "bench_perf.py"),
        "--out", PERF_OUT,
        "--check",
        "--max-regression-pct", str(args.max_regression_pct),
    ]
    if mode == "quick":
        cmd.extend(["--core-only", "--quick"])
    elif mode == "standard":
        cmd.append("--quick")

    baseline_data = None
    if args.baseline and os.path.isfile(args.baseline):
        cmd.extend(["--compare", args.baseline])
        with open(args.baseline, "r", encoding="utf-8") as f:
            baseline_data = json.load(f)
    if args.update_baseline and args.baseline:
        cmd.extend(["--save-baseline", args.baseline])

    rc, out, err, elapsed, _ = run_cmd(cmd, timeout_s=600, env=env)
    perf_summary = {}
    if os.path.isfile(PERF_OUT):
        with open(PERF_OUT, "r", encoding="utf-8") as f:
            perf_summary = summarize_perf(json.load(f), baseline_data)

    return make_stage(
        "perf_bench",
        "PASS" if rc == 0 else "FAIL",
        elapsed,
        {"apps_benchmarked": list(perf_summary.keys()), "baseline": args.baseline if baseline_data else None},
        "" if rc == 0 else tail_lines(out, err, 20),
    ), perf_summary


def main():
    parser = argparse.ArgumentParser(description="Unified mAPK performance and functional QA runner")
    parser.add_argument("--mode", choices=["quick", "standard", "full"], default="standard")
    parser.add_argument("--build", action="store_true", help="Run ./build.sh before testing")
    parser.add_argument(
        "--baseline",
        default=DEFAULT_BASELINE if os.path.isfile(DEFAULT_BASELINE) else None,
        help="Baseline JSON for bench_perf.py --compare",
    )
    parser.add_argument("--update-baseline", action="store_true", help="Save passing run to --baseline")
    parser.add_argument("--max-regression-pct", type=float, default=25.0)
    parser.add_argument("--skip-perf", action="store_true")
    parser.add_argument("--skip-fdroid", action="store_true")
    parser.add_argument("--json", default=DEFAULT_REPORT)
    args = parser.parse_args()

    os.makedirs(QA_DIR, exist_ok=True)
    env = resolve_env(use_java21=args.build)
    total_t0 = time.monotonic()
    stages = []
    artifacts = []
    perf_summary = {}

    if args.build:
        b_stage = stage_build(env)
        stages.append(b_stage)
        if b_stage["status"] != "PASS":
            report = {
                "timestamp": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
                "mode": args.mode,
                "passed": False,
                "elapsed_s": round(time.monotonic() - total_t0, 2),
                "stages": stages,
                "perf_summary": perf_summary,
                "visual_artifacts": artifacts,
            }
            write_report(args.json, report)
            print_summary(report)
            return 1

    stages.append(stage_core_verify(env))

    vp_stage, vp_art = stage_visual_parity(args.mode, env)
    stages.append(vp_stage)
    artifacts.extend(vp_art)

    stages.append(stage_compose_interactions(args.mode, env))

    if args.skip_fdroid:
        stages.append(make_stage("fdroid_interactive", "SKIP", 0.0, {"reason": "--skip-fdroid"}))
        stages.append(make_stage("solitaire_render", "SKIP", 0.0, {"reason": "--skip-fdroid"}))
        stages.append(make_stage("fdroid_suite", "SKIP", 0.0, {"reason": "--skip-fdroid"}))
    else:
        fd_int_stage, fd_int_art = run_fdroid_interactive(env)
        stages.append(fd_int_stage)
        artifacts.extend(fd_int_art)

        sol_stage, sol_art = run_solitaire_check(env)
        stages.append(sol_stage)
        artifacts.extend(sol_art)

        fd_suite_stage, fd_suite_art = stage_fdroid_suite(args.mode, env)
        stages.append(fd_suite_stage)
        artifacts.extend(fd_suite_art)

    perf_st, perf_summary = stage_perf(args.mode, args, env)
    stages.append(perf_st)

    dedup_artifacts = []
    seen = set()
    for p in artifacts:
        if p and p not in seen and os.path.isfile(p):
            seen.add(p)
            dedup_artifacts.append(p)

    passed = all(s["status"] in ("PASS", "SKIP") for s in stages)
    report = {
        "timestamp": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "mode": args.mode,
        "passed": passed,
        "elapsed_s": round(time.monotonic() - total_t0, 2),
        "stages": stages,
        "perf_summary": perf_summary,
        "visual_artifacts": dedup_artifacts,
    }
    write_report(args.json, report)
    print_summary(report)
    return 0 if passed else 1


def write_report(path, data):
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2)


def print_summary(report):
    print(f"\n=== mAPK QA Suite ({report['mode']}) - {'PASS' if report['passed'] else 'FAIL'} ({report['elapsed_s']}s) ===")
    for s in report["stages"]:
        print(f"  [{s['status']}] {s['name']} ({s['elapsed_s']}s)")
        if s["status"] == "FAIL" and s["error_tail"]:
            for line in s["error_tail"].splitlines():
                print(f"    {line}")
    if report["perf_summary"]:
        print("\nPerformance Summary:")
        for app, m in report["perf_summary"].items():
            delta = m.get("anim_uncapped_fps_delta_pct")
            delta_s = f" ({delta:+.1f}%)" if delta is not None else ""
            print(
                f"  {app}: boot={m.get('boot_ms')}ms, fps={m.get('anim_uncapped_max_fps')}{delta_s}, "
                f"anim60_p95={m.get('anim_60hz_p95_ms')}ms, drag60_p95={m.get('drag_60hz_p95_ms')}ms"
            )
    if report["visual_artifacts"]:
        print("\nVisual Artifacts:")
        for art in report["visual_artifacts"]:
            print(f"  {art}")
    print(f"\nReport JSON: {DEFAULT_REPORT}")


if __name__ == "__main__":
    sys.exit(main())
