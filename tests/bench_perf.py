#!/usr/bin/env python3
import argparse
import json
import os
import subprocess
import sys
import tempfile
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAPK = os.path.join(ROOT, "mapk")
SAMPLES_DIR = os.path.join(ROOT, "tests", "out", "compose-samples")
DEFAULT_OUT = os.path.join(ROOT, "tests", "out", "perf", "latest.json")


def build_profiles():
    profiles = [
        {
            "name": "bench",
            "apk": os.path.join(ROOT, "demo", "out", "bench.apk"),
            "core": True,
            "size": "412x863",
            "warmup": 400,
            "scenarios": "boot,idle,anim_gui,anim_60hz,anim_uncapped,tap,drag_60hz,drag_120hz,scroll,key,resize",
            "scenario_setups": {
                "idle": "tap:257,24",
                "anim_gui": "tap:51,24",
                "anim_60hz": "tap:51,24",
                "anim_uncapped": "tap:51,24",
                "tap": "tap:257,24",
                "drag_60hz": "tap:257,24",
                "drag_120hz": "tap:257,24",
                "scroll": "tap:154,24",
                "key": "tap:360,24;tap:206,160",
            },
        },
        {
            "name": "notes",
            "apk": os.path.join(ROOT, "demo", "out", "notes.apk"),
            "core": True,
            "size": "412x863",
            "warmup": 400,
            "scenarios": "boot,idle,anim_uncapped,tap,key,resize",
            "scenario_setups": {
                "key": "tap:120,115",
            },
        },
        {
            "name": "lmp",
            "apk": os.path.join(ROOT, "tests", "fixtures", "little-music-player-2.13.apk"),
            "core": True,
            "size": "412x863",
            "warmup": 400,
            "scenarios": "boot,idle,anim_uncapped,tap",
            "scenario_setups": {},
        },
        {
            "name": "reply",
            "apk": os.path.join(SAMPLES_DIR, "Reply", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
            "core": False,
            "size": "412x863",
            "warmup": 1200,
            "scenarios": "boot,idle,anim_gui,anim_60hz,anim_uncapped,tap,drag_60hz,scroll,resize",
            "scenario_setups": {},
        },
        {
            "name": "jetnews",
            "apk": os.path.join(SAMPLES_DIR, "JetNews", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
            "core": False,
            "size": "412x863",
            "warmup": 1200,
            "scenarios": "boot,idle,anim_gui,anim_60hz,anim_uncapped,tap,drag_60hz,scroll,resize",
            "scenario_setups": {},
        },
        {
            "name": "jetsnack",
            "apk": os.path.join(SAMPLES_DIR, "Jetsnack", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
            "core": False,
            "size": "412x863",
            "warmup": 1200,
            "scenarios": "boot,idle,anim_gui,anim_60hz,anim_uncapped,tap,drag_60hz,scroll,resize",
            "scenario_setups": {},
        },
        {
            "name": "jetchat",
            "apk": os.path.join(SAMPLES_DIR, "Jetchat", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
            "core": False,
            "size": "412x863",
            "warmup": 1200,
            "scenarios": "boot,idle,anim_gui,anim_60hz,anim_uncapped,tap,drag_60hz,key,resize",
            "scenario_setups": {
                "key": "tap:160,750",
            },
        },
        {
            "name": "jetchat_profile",
            "apk": os.path.join(SAMPLES_DIR, "Jetchat", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
            "core": False,
            "size": "960x680",
            "warmup": 1200,
            "setup": "tap:80,35;tap:150,320",
            "scenarios": "anim_uncapped,drag_60hz,scroll",
            "scenario_setups": {},
        },
        {
            "name": "jetlagged",
            "apk": os.path.join(SAMPLES_DIR, "JetLagged", "app", "build", "outputs", "apk", "debug", "app-debug.apk"),
            "core": False,
            "size": "412x863",
            "warmup": 1200,
            "scenarios": "boot,idle,anim_gui,anim_60hz,anim_uncapped,tap,drag_60hz,scroll,resize",
            "scenario_setups": {},
        },
    ]
    return profiles


def run_profile(profile, args):
    apk = profile["apk"]
    size = args.size or profile["size"]
    scenarios = args.scenarios or profile["scenarios"]
    duration = 500 if args.quick else (args.duration if args.duration is not None else 1200)
    warmup = profile["warmup"]

    with tempfile.NamedTemporaryFile(suffix=".json", delete=False) as tf:
        tmp_json = tf.name

    try:
        cmd = [
            MAPK,
            "bench",
            apk,
            "--size", size,
            "--scenarios", scenarios,
            "--duration", str(duration),
            "--warmup", str(warmup),
            "--json", tmp_json,
        ]
        #pass global setup if specified
        if profile.get("setup"):
            cmd.extend(["--setup", profile["setup"]])
        #pass per-scenario setups only for scenarios that are active
        active_set = set(s.strip().lower() for s in scenarios.split(",") if s.strip())
        for s_name, s_steps in profile.get("scenario_setups", {}).items():
            if s_name in active_set:
                cmd.extend(["--scenario-setup", f"{s_name}={s_steps}"])

        print(f"Running {profile['name']} ({os.path.basename(apk)})...")
        proc = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, timeout=240)
        if proc.returncode != 0:
            raise RuntimeError(
                f"{profile['name']}: mapk bench failed (exit {proc.returncode})\n"
                f"STDOUT:\n{proc.stdout}\nSTDERR:\n{proc.stderr}"
            )
        with open(tmp_json, "r", encoding="utf-8") as f:
            data = json.load(f)
        return data
    finally:
        if os.path.exists(tmp_json):
            os.remove(tmp_json)


def fmt_num(val, suffix=""):
    if val is None:
        return "-"
    return f"{val:.2f}{suffix}"


def print_table(title, headers, rows):
    print(f"\n=== {title} ===")
    if not rows:
        print("  (no data)")
        return
    widths = [len(h) for h in headers]
    for r in rows:
        for i, cell in enumerate(r):
            widths[i] = max(widths[i], len(str(cell)))
    fmt_row = "  ".join(f"{{:<{w}}}" for w in widths)
    print(fmt_row.format(*headers))
    print("  ".join("-" * w for w in widths))
    for r in rows:
        print(fmt_row.format(*[str(c) for c in r]))


def print_reports(results):
    anim_rows = []
    input_rows = []
    boot_rows = []

    for name, res in results["apps"].items():
        sc = res.get("scenarios", {})
        for s_name in ("anim_gui", "anim_60hz", "anim_uncapped", "idle"):
            if s_name not in sc:
                continue
            d = sc[s_name]
            f_stats = d.get("frame_ms", {})
            st = d.get("stage_mean_ms", {})
            fps_val = d.get("achieved_fps", d.get("max_fps"))
            vis_fps = d.get("visual_fps")
            if s_name == "idle":
                fps_str = "-"
                vis_str = "-"
                jank_str = "-"
                red_str = fmt_num(d.get("redundant_pct"), "%")
                stage_str = f"cb={fmt_num(d.get('callbacks_ms', {}).get('p50'))}"
            else:
                fps_str = fmt_num(fps_val)
                vis_str = fmt_num(vis_fps)
                jank_str = fmt_num(d.get("jank_60_pct"), "%")
                red_str = "-"
                stage_str = (
                    f"{fmt_num(st.get('callbacks'))}/"
                    f"{fmt_num(st.get('render'))}/"
                    f"{fmt_num(st.get('extract'))}"
                )
            anim_rows.append([
                name,
                s_name,
                d.get("rendered_frames", 0),
                d.get("changed_frames", 0),
                fps_str,
                vis_str,
                fmt_num(f_stats.get("p50")),
                fmt_num(f_stats.get("p95")),
                fmt_num(f_stats.get("max")),
                stage_str,
                jank_str,
                red_str,
            ])

        for s_name in ("tap", "drag_60hz", "drag_120hz", "scroll", "key"):
            if s_name not in sc:
                continue
            d = sc[s_name]
            q = d.get("queue_wait_ms", {})
            itf = d.get("input_to_frame_ms", {})
            ev = d.get("events", d.get("events_sent", d.get("events_dispatched", 0)))
            fr = d.get("frames", d.get("frames_rendered", 0))
            in_fps = d.get("drag_fps", d.get("scroll_fps"))
            input_rows.append([
                name,
                s_name,
                ev,
                fr,
                d.get("changed_frames", 0),
                fmt_num(in_fps) if in_fps is not None else "-",
                fmt_num(q.get("p50")),
                fmt_num(q.get("p95")),
                fmt_num(itf.get("p50")),
                fmt_num(itf.get("p95")),
                fmt_num(itf.get("max")),
                fmt_num(d.get("drain_tail_ms")) if "drain_tail_ms" in d else "-",
            ])

        b = sc.get("boot")
        rz = sc.get("resize")
        if b or rz:
            rz_p50 = "-"
            rz_max = "-"
            rz_rpe = "-"
            if rz and not rz.get("skipped"):
                rz_p50 = fmt_num(rz.get("resize_ms", {}).get("p50"))
                rz_max = fmt_num(rz.get("resize_ms", {}).get("max"))
                rz_rpe = fmt_num(rz.get("renders_per_resize"))
            elif rz and rz.get("skipped"):
                rz_p50 = "skipped"
            boot_rows.append([
                name,
                fmt_num(b.get("create_ms")) if b else "-",
                fmt_num(b.get("launch_ms")) if b else "-",
                fmt_num(b.get("warmup_ms")) if b else "-",
                fmt_num(b.get("total_boot_ms")) if b else "-",
                rz_p50,
                rz_max,
                rz_rpe,
            ])

    print_table(
        "Framerate & Animation",
        ["App", "Scenario", "Frames", "Changed", "FPS", "VisFPS", "p50(ms)", "p95(ms)", "max(ms)", "cb/ren/ext(ms)", "Jank60", "Redund"],
        anim_rows,
    )
    print_table(
        "Input Performance",
        ["App", "Scenario", "Events", "Frames", "Changed", "InFPS", "q_p50", "q_p95", "in_p50", "in_p95", "in_max", "Tail(ms)"],
        input_rows,
    )
    print_table(
        "Boot & Resize",
        ["App", "Create(ms)", "Launch(ms)", "Warmup(ms)", "Boot(ms)", "Resize_p50", "Resize_max", "Renders/Rz"],
        boot_rows,
    )


def print_findings(results):
    print("\n=== Automated Bottleneck Findings ===")
    findings = []
    for name, res in results["apps"].items():
        sc = res.get("scenarios", {})
        gui_timer = res.get("gui_timer_ms", 50)

        if "anim_gui" in sc:
            ag = sc["anim_gui"]
            fps = ag.get("achieved_fps", 0.0)
            ticks = ag.get("ticks", 0)
            frames = ag.get("rendered_frames", 0)
            if frames < 1 and ticks > 0:
                findings.append(
                    f"[{name}] anim_gui: 0 frames rendered across {ticks} {gui_timer}ms GUI timer ticks "
                    f"(Choreographer callbacks did not trigger tickCallbacks renders)"
                )
            elif fps > 0 and fps <= (1000.0 / gui_timer) + 1.5 and "anim_uncapped" in sc:
                max_fps = sc["anim_uncapped"].get("max_fps", 0.0)
                if max_fps > fps * 1.4:
                    findings.append(
                        f"[{name}] anim_gui capped at {fps:.1f} FPS by {gui_timer}ms Swing Timer "
                        f"(runtime max_fps is {max_fps:.1f} FPS)"
                    )

        if "anim_uncapped" in sc:
            au = sc["anim_uncapped"]
            st = au.get("stage_mean_ms", {})
            f_mean = au.get("frame_ms", {}).get("mean", 0.0)
            if f_mean > 0.1:
                stages = [
                    ("callbacks", st.get("callbacks", 0.0)),
                    ("pre_render", st.get("pre_render", 0.0)),
                    ("render", st.get("render", 0.0)),
                    ("post_render", st.get("post_render", 0.0)),
                    ("extract", st.get("extract", 0.0)),
                ]
                dom_name, dom_val = max(stages, key=lambda x: x[1])
                pct = (dom_val / f_mean) * 100.0
                findings.append(
                    f"[{name}] anim_uncapped frame mean={f_mean:.2f}ms (max_fps={au.get('max_fps', 0.0):.1f}); "
                    f"dominant stage is {dom_name}={dom_val:.2f}ms ({pct:.0f}%)"
                )

        if "idle" in sc:
            idl = sc["idle"]
            red = idl.get("redundant_frames", 0)
            if red > 0:
                findings.append(
                    f"[{name}] idle rendered {red}/{idl.get('rendered_frames', 0)} redundant frames "
                    f"({idl.get('redundant_pct', 0.0):.1f}%)"
                )

        for drag_name in ("drag_60hz", "drag_120hz"):
            if drag_name in sc:
                dr = sc[drag_name]
                q95 = dr.get("queue_wait_ms", {}).get("p95", 0.0)
                tail = dr.get("drain_tail_ms", 0.0)
                if q95 > 12.0 or tail > 40.0:
                    findings.append(
                        f"[{name}] {drag_name} input queue buildup: queue_wait p95={q95:.1f}ms, "
                        f"drain_tail={tail:.1f}ms ({dr.get('drag_fps', 0.0):.1f} FPS vs {dr.get('target_hz')}Hz)"
                    )

        if "key" in sc:
            k = sc["key"]
            rpe = k.get("renders_per_event", 0.0)
            if rpe > 1.5:
                findings.append(
                    f"[{name}] key dispatches {rpe:.2f} full renders per event (double renderFrame in dispatchKey)"
                )

    if not findings:
        print("  No notable bottlenecks flagged.")
    else:
        for f in findings:
            print(f"  - {f}")


def compare_baselines(current, baseline, max_reg_pct):
    rows = []
    regressions = []
    base_apps = baseline.get("apps", {})

    def add_delta(app, scen, metric, b_val, c_val, higher_is_better):
        if b_val is None or c_val is None or b_val <= 0:
            return
        pct = ((c_val - b_val) / b_val) * 100.0
        rows.append([app, scen, metric, f"{b_val:.2f}", f"{c_val:.2f}", f"{pct:+.1f}%"])
        if higher_is_better:
            if pct < -max_reg_pct and abs(c_val - b_val) >= 2.0:
                regressions.append(f"{app}.{scen}.{metric} dropped {pct:+.1f}% ({b_val:.2f} -> {c_val:.2f})")
        else:
            if pct > max_reg_pct and (c_val - b_val) >= 5.0:
                regressions.append(f"{app}.{scen}.{metric} regressed {pct:+.1f}% ({b_val:.2f} -> {c_val:.2f})")

    for app, cur_res in current.get("apps", {}).items():
        if app not in base_apps:
            continue
        cur_sc = cur_res.get("scenarios", {})
        bas_sc = base_apps[app].get("scenarios", {})
        for s_name in ("anim_60hz", "anim_uncapped", "anim_gui"):
            if s_name in cur_sc and s_name in bas_sc:
                c = cur_sc[s_name]
                b = bas_sc[s_name]
                add_delta(app, s_name, "fps", b.get("achieved_fps", b.get("max_fps")), c.get("achieved_fps", c.get("max_fps")), True)
                f_stat = "frame_p50" if c.get("frame_ms", {}).get("count", 0) < 25 else "frame_p95"
                f_key = "p50" if f_stat == "frame_p50" else "p95"
                add_delta(app, s_name, f_stat, b.get("frame_ms", {}).get(f_key), c.get("frame_ms", {}).get(f_key), False)
        for s_name in ("tap", "drag_60hz", "drag_120hz", "scroll", "key"):
            if s_name in cur_sc and s_name in bas_sc:
                c = cur_sc[s_name]
                b = bas_sc[s_name]
                i_stat = "in_p50" if c.get("input_to_frame_ms", {}).get("count", 0) < 25 else "in_p95"
                i_key = "p50" if i_stat == "in_p50" else "p95"
                add_delta(app, s_name, i_stat, b.get("input_to_frame_ms", {}).get(i_key), c.get("input_to_frame_ms", {}).get(i_key), False)

    print_table(
        "Baseline Comparison",
        ["App", "Scenario", "Metric", "Baseline", "Current", "Delta"],
        rows,
    )
    return regressions


def run_checks(results, args, regressions):
    failures = list(regressions)
    apps = results.get("apps", {})

    if "bench" in apps:
        sc = apps["bench"].get("scenarios", {})
        for req_anim in ("anim_60hz", "anim_uncapped"):
            if req_anim in sc and sc[req_anim].get("changed_frames", 0) < 1:
                failures.append(f"bench.{req_anim}: changed_frames == 0 (animation did not update pixels)")
        for req_in in ("drag_60hz", "scroll", "key"):
            if req_in in sc and sc[req_in].get("changed_frames", 0) < 1:
                failures.append(f"bench.{req_in}: changed_frames == 0 (input did not update pixels)")

    for app, res in apps.items():
        sc = res.get("scenarios", {})
        if args.min_fps is not None and "anim_uncapped" in sc:
            fps = sc["anim_uncapped"].get("max_fps", 0.0)
            if fps < args.min_fps:
                failures.append(f"{app}.anim_uncapped: max_fps {fps:.2f} < min-fps {args.min_fps:.2f}")
        if args.max_frame_p95 is not None:
            for s_name in ("anim_60hz", "anim_uncapped"):
                if s_name in sc:
                    p95 = sc[s_name].get("frame_ms", {}).get("p95", 0.0)
                    if p95 > args.max_frame_p95:
                        failures.append(f"{app}.{s_name}: frame p95 {p95:.2f}ms > {args.max_frame_p95:.2f}ms")
        if args.max_input_p95 is not None:
            for s_name in ("tap", "drag_60hz", "scroll", "key"):
                if s_name in sc:
                    p95 = sc[s_name].get("input_to_frame_ms", {}).get("p95", 0.0)
                    if p95 > args.max_input_p95:
                        failures.append(f"{app}.{s_name}: input p95 {p95:.2f}ms > {args.max_input_p95:.2f}ms")

    return failures


def main():
    parser = argparse.ArgumentParser(description="mAPK framerate and input performance benchmark suite")
    parser.add_argument("apps", nargs="*", help="Filter app names (e.g., bench notes lmp reply)")
    parser.add_argument("--core-only", action="store_true", help="Run only core built-in APKs")
    parser.add_argument("--apk", help="Benchmark a custom APK path")
    parser.add_argument("--size", help="Override viewport WxH (e.g., 412x863)")
    parser.add_argument("--scenarios", help="Override scenario CSV")
    parser.add_argument("--duration", type=int, help="Scenario duration in ms (default 1200)")
    parser.add_argument("--quick", action="store_true", help="Use short 500ms scenarios")
    parser.add_argument("--out", default=DEFAULT_OUT, help="Output JSON summary path")
    parser.add_argument("--save-baseline", help="Also copy results JSON to baseline path")
    parser.add_argument("--compare", help="Compare results against baseline JSON")
    parser.add_argument("--check", action="store_true", help="Assert sanity and performance thresholds")
    parser.add_argument("--min-fps", type=float, help="Fail --check if anim_uncapped max_fps < threshold")
    parser.add_argument("--max-frame-p95", type=float, help="Fail --check if frame p95 > threshold ms")
    parser.add_argument("--max-input-p95", type=float, help="Fail --check if input p95 > threshold ms")
    parser.add_argument("--max-regression-pct", type=float, default=20.0, help="Max allowed regression vs --compare (default 20%%)")
    args = parser.parse_args()

    selected = []
    if args.apk:
        apk_path = os.path.abspath(args.apk)
        if not os.path.isfile(apk_path):
            print(f"FAIL: missing APK {apk_path}", file=sys.stderr)
            return 2
        selected.append({
            "name": os.path.splitext(os.path.basename(apk_path))[0],
            "apk": apk_path,
            "core": True,
            "size": "412x863",
            "warmup": 800,
            "scenarios": "boot,idle,anim_gui,anim_60hz,anim_uncapped,tap,drag_60hz,scroll,key,resize",
            "scenario_setups": {},
        })
    else:
        filters = set(a.lower() for a in args.apps)
        for p in build_profiles():
            if filters and p["name"] not in filters:
                continue
            if args.core_only and not p["core"]:
                continue
            if not os.path.isfile(p["apk"]):
                if p["core"] or p["name"] in filters:
                    print(f"FAIL: missing APK for {p['name']}: {p['apk']}", file=sys.stderr)
                    return 2
                continue
            selected.append(p)

    if len(selected) < 1:
        print("No matching APKs found to benchmark.", file=sys.stderr)
        return 2

    results = {
        "timestamp": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "apps": {},
    }

    for prof in selected:
        try:
            results["apps"][prof["name"]] = run_profile(prof, args)
        except Exception as e:
            print(f"FAIL: {e}", file=sys.stderr)
            return 1

    for path in [args.out, args.save_baseline]:
        if not path:
            continue
        os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            json.dump(results, f, indent=2)
        print(f"Saved perf JSON: {path}")

    print_reports(results)
    print_findings(results)

    regressions = []
    if args.compare:
        with open(args.compare, "r", encoding="utf-8") as f:
            baseline = json.load(f)
        regressions = compare_baselines(results, baseline, args.max_regression_pct)

    if args.check:
        failures = run_checks(results, args, regressions)
        if failures:
            print("\nPERF CHECKS FAILED:", file=sys.stderr)
            for fail in failures:
                print(f"  - {fail}", file=sys.stderr)
            return 1
        print(f"\nALL PERF CHECKS PASSED ({len(selected)} app(s)).")

    return 0


if __name__ == "__main__":
    sys.exit(main())
