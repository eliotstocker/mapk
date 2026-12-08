# CLI Reference & Testing

## Building from Source

```sh
./build.sh
```

`./build.sh` requires only Apple Silicon macOS (`arm64`) and Xcode Command Line Tools (`clang`). On first run it downloads Eclipse Temurin OpenJDK 21, builds a stripped `jlink` JRE in `libs/jre`, fetches `dex2jar v2.4`, `sqlite-jdbc`, `layoutlib 17.0.4` (including `libandroid_runtime.dylib`, fonts, and framework resources), and Robolectric's AOSP `android-all` jar, then compiles the native libraries (`libmacbridge.dylib`, `libelfloader.dylib`, `mapk-launcher`, `mapk-host`) and Java/layoutlib classes.

If you prefer to point at an existing JDK 21 installation, set `MAPK_JAVA_HOME`.

## Automatic Releases (`semantic-release`)

Releases are automated on `main` using [semantic-release](https://github.com/semantic-release/semantic-release) and [Conventional Commits](https://www.conventionalcommits.org/):

* `fix: ...` and `chore: ...` trigger a patch release (`1.0.x`)
* `feat: ...` triggers a minor release (`1.x.0`)
* `feat!: ...` or a `BREAKING CHANGE:` footer triggers a major release (`x.0.0`)
* `docs:`, `refactor:`, `ci:`, and `chore(release):` do not trigger a release

When a release is published, GitHub Actions updates `CHANGELOG.md`, tags the commit, creates the GitHub Release, and runs a `macos-26` job that builds, smoke-tests, signs, and uploads `mAPK-macos-arm64.zip` and `SHA256SUMS.txt`.

Users can install a specific release version with:

```sh
MAPK_VERSION=v1.0.0 curl -fsSL https://raw.githubusercontent.com/eliotstocker/mapk/main/install.sh | bash
```

---

## CLI Commands

```sh
./mapk [--legacy] <command> [args]
```

| Command | Description |
| :--- | :--- |
| `./mapk setup [--out <dir>]` | Builds and ad-hoc signs `mAPK.app` in `/Applications` (or `~/Applications` / `<dir>`) and registers it with LaunchServices as the handler for `.apk` files. |
| `./mapk install <file.apk> [--applications \| --out <dir>]` | Pre-translates DEX, stores the APK in `~/.mapk/apps/<pkg>/`, converts the app icon into `AppIcon.icns`, writes `Info.plist`, copies `native/mapk-launcher`, and ad-hoc signs a `.app` bundle under `installed/`, `/Applications`, or `<dir>`. |
| `./mapk run <file.apk> [options]` | Translates/loads the APK and launches its main `Activity` in a macOS window. |
| `./mapk list` | Lists all APKs installed under `~/.mapk/apps/`. |
| `./mapk inspect <file.apk>` | Parses `AndroidManifest.xml` and `resources.arsc`, printing declared activities, resource count, DEX entries, and `lib/**/*.so` libraries. |
| `./mapk verify <file.apk> [--sdk N] [--media-dir DIR]` | Headless smoke test: runs `onCreate -> onStart -> onResume -> onPause -> onStop -> onDestroy` and prints the inflated view tree. |
| `./mapk screenshot <file.apk> <out.png> [options]` | Boots the launcher `Activity` headless and renders its view hierarchy offscreen to a PNG. |
| `./mapk interact <file.apk> --steps <steps> [options]` | Runs scripted headless touch, scroll, key, and resize interactions against an APK. |
| `./mapk bench <file.apk> [--scenarios csv] [--duration MS] [--json out.json]` | Runs headless frame pacing and input latency benchmarks. |
| `./mapk --legacy <cmd> ...` (or `--swing`) | Runs using the legacy pure-Java Swing shims instead of `layoutlib`. |

### Common Flags

* `--size WxH`: initial window or screenshot dimensions (for example `--size 393x823` or `--size 1024x720`).
* `--density F`: display density multiplier (default `1.0`).
* `--theme system|light|dark`, `--dark`, `--light`: override system appearance.
* `--sdk N`: override reported Android API level.
* `--media-dir DIR`: point `MediaStore` and SAF document queries at a specific local folder instead of Apple Music / `~/Music`.
* `--wait MS`: wait duration before capturing in `screenshot`.
* `--perf`: enable live frame and input performance reporting in `run`.

---

## Demo APKs

The repository includes three small source APKs under `demo/` (`notes.apk`, `browser.apk`, and `bench.apk`). Build them into `demo/out/` (requires an Android SDK with `aapt2` and `d8`):

```sh
./demo/build-demos.sh
```

---

## Automated Testing & QA

The Python test scripts use Python 3 with Pillow (`PIL`).

### Full QA Suite

```sh
/opt/homebrew/bin/python3 tests/run_qa_suite.py --mode quick
/opt/homebrew/bin/python3 tests/run_qa_suite.py --mode standard --build
/opt/homebrew/bin/python3 tests/run_qa_suite.py --mode full --build
```

Modes:
* `quick`: core APK verification, screenshot parity check, and performance benchmark against baselines.
* `standard`: adds curated real-world F-Droid app checks (`fdroid`, `solitaire`, `libretube`, `ankidroid`, `auxio`, `foss-browser`, `osmdroid`).
* `full`: runs the complete F-Droid and Jetpack Compose verification suites.

### Individual Test Scripts

```sh
# Visual parity against the official Android screenshot for Little Music Player v2.13
python3 tests/verify_screenshot.py

# Headless smoke & screenshot suite across F-Droid apps
/opt/homebrew/bin/python3 tests/test_fdroid_suite.py

# Jetpack Compose sample screenshot & interaction verification
/opt/homebrew/bin/python3 tests/verify_compose_samples.py
/opt/homebrew/bin/python3 tests/verify_compose_interactions.py

# Performance benchmark suite
/opt/homebrew/bin/python3 tests/bench_perf.py
```
