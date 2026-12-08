---
name: mapk-qa
description: >-
  Run mAPK performance benchmarks, rendering parity checks, and real-world Android app
  interaction tests after significant changes. Use when the user asks to test mAPK
  performance, run the QA suite, verify apps still render and work, or update performance
  baselines.
---

# mAPK Performance & Functional QA

Use this skill after significant changes to `src/`, `native/`, or `build.sh` to validate both runtime performance and real-world app rendering/interaction correctness.

## Recommended Usage

1. Delegate to the custom `mapk-qa` subagent via `invoke_subagent` with `TypeName: "mapk-qa"` (or run `tests/run_qa_suite.py` directly when inline).
2. Always specify:
   - Whether to rebuild (`--build`) if source/native code changed.
   - The run depth:
     - `quick`: fast smoke (~20-40s) covering core verify, Little Music Player reference parity, F-Droid 2-pane + screenshot modal interactions, Solitaire thumbnail rendering, and core quick perf.
     - `standard` (default after significant changes): adds Compose sample visual parity, Compose interactions, curated F-Droid suite (`fdroid`, `solitaire`, `libretube`, `ankidroid`, `auxio`, `foss-browser`, `osmdroid`), and quick perf across all profiles.
     - `full`: exhaustive verification with full 1200ms perf benchmarks and benchmarking all locally cached F-Droid APKs.

## Command Reference

```sh
JAVA_HOME="/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home" \
  /opt/homebrew/bin/python3 tests/run_qa_suite.py --mode standard --build
```

Useful flags:
- `--baseline <path>`: defaults to `tests/out/perf/baseline_post_opt.json` when present.
- `--update-baseline`: updates the baseline JSON when `--check` passes.
- `--max-regression-pct <N>`: regression threshold percentage (default `25.0`).
- `--skip-perf` / `--skip-fdroid`: isolate functional or perf stages.

## Mandatory Visual Verification

After running `tests/run_qa_suite.py`, inspect `tests/out/qa/latest_report.json` and visually verify the PNG outputs listed under `visual_artifacts` using `read_file`:
- `tests/out/lmp_comparison.png`
- `tests/out/qa/fdroid_desk_detail.png` (confirm app details loaded, not stuck on loading spinner)
- `tests/out/qa/fdroid_screenshot_modal.png` (confirm screenshot viewer modal rendered)
- `tests/out/qa/solitaire.png` (confirm game-mode thumbnails are rendered, not black squares)
- `tests/out/fdroid/contact_sheet.png` (in `standard`/`full` mode)

## Environment Notes

- Always use `/opt/homebrew/bin/python3` (has Pillow installed).
- Always use OpenJDK 21 when building (`JAVA_HOME="/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"`).
- Do not run multiple F-Droid `interact` processes concurrently against `~/.mapk/data/org.fdroid.fdroid/databases/fdroid_db`.
