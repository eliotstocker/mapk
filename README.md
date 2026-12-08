<p align="center">
  <img src="assets/mapk-logo.svg" alt="mAPK logo" width="112" />
</p>

# mAPK

**Android apps on your Mac. No emulator, no VM, no borders.**

Love macOS and love Android? mAPK translates Android `.apk` apps directly onto Apple Silicon macOS so they run natively right alongside your Mac apps, with zero virtual machines or Android-in-a-window overhead.

---

## Why mAPK?

1. **Tear Down the OS Walls:** You shouldn't need a heavy emulator eating half your RAM just to run an app you love on your laptop. mAPK translates Android bytecode, UI, media, and ARM64 native libraries straight onto macOS frameworks.
2. **Double-Click to `/Applications`:** Drop an `.apk` onto `mAPK.app` or double-click it in Finder, and it becomes a real macOS `.app` bundle with its own icon, native notifications, and macOS permissions. Or install **F-Droid** once and install Android apps straight from inside it.
3. **Write Once, Resize Everywhere:** Build an app once for Android and run it on both your phone and your MacBook. Drag the window from phone to tablet to desktop and Android's built-in responsive design just works.

---

## What It Feels Like

* **True Android-meets-macOS Hybrid:** Material, AndroidX, and Jetpack Compose UIs render natively via Skia/HWUI inside a proper Mac window with system light/dark mode, a native menu bar, and smooth resizing.
* **Zero-Fuss `.apk` Installation:** Run `./mapk setup` once to register `.apk` files in Finder. After that, double-clicking any APK installs it straight into `/Applications` (or right next to the file).
* **App Stores Work Too:** Install [F-Droid](https://f-droid.org/), browse open-source Android apps, and hit **Install**. mAPK wires Android's `PackageInstaller` straight into `.app` bundle creation.
* **Native Mac Plumbing Underneath:** `WebView` runs real macOS `WKWebView`, audio plays through CoreAudio, video decodes with VideoToolbox, media players can browse your local Apple Music library, and notifications & permissions hook into macOS natively.
* **ARM64 Native Libraries Included:** APKs that ship `arm64-v8a` `.so` libraries run in-process on Apple Silicon via a built-in ELF loader and Bionic shim.

---

## Status

mAPK is an early start. It already runs a handful of real-world apps surprisingly well, including **F-Droid**, **Auxio**, **Little Music Player**, **Solitaire**, **LibreTube**, **AnkiDroid**, **FOSS Browser**, and official Jetpack Compose samples.

There is still a long way to go before it covers everything in the Android ecosystem. Apps that depend on Google Play Services, DRM-locked streaming, or heavy 3D game engines are out of reach for now, and you should expect rough edges on untested APKs. If you're curious, grab an F-Droid APK and see what happens.

---

## Getting Started

**Requires:** macOS on Apple Silicon (`arm64`).

### Install (One Line)

```sh
curl -fsSL https://raw.githubusercontent.com/eliotstocker/mapk/main/install.sh | bash
```

This installs `mAPK.app` into `/Applications`, registers `.apk` files in Finder, and links the `mapk` CLI onto your `PATH`. You can also grab `mAPK-macos-arm64.zip` directly from [GitHub Releases](https://github.com/eliotstocker/mapk/releases/latest).

### Install & Run Android Apps

Double-click any `.apk` file in Finder (or drag it onto `mAPK.app`) to turn it into a native `.app` in `/Applications`. A great first app to try is [F-Droid](https://f-droid.org/) so you can browse and install other apps directly.

Or use the CLI:

```sh
# Launch an APK straight in a macOS window
mapk run path/to/app.apk

# Install an APK into /Applications
mapk install path/to/app.apk --applications

# See what Android apps you have installed
mapk list
```

### Build from Source

Requires Xcode Command Line Tools (`xcode-select --install`). `./build.sh` automatically downloads OpenJDK 21, `layoutlib`, `dex2jar`, and everything else it needs.

```sh
./build.sh
./mapk setup
```

---

## Dig Deeper

Want the gritty technical details, full CLI flags, or testing tools?

* [Architecture & How It Works](docs/architecture.md): DEX-to-JVM translation, `layoutlib` Skia/HWUI hosting, the in-process ARM64 ELF/Bionic shim, CoreAudio/VideoToolbox/GLES, Apple Music integration, and the Android-to-macOS API map.
* [CLI Reference & Testing](docs/cli-and-testing.md): Full command and flag reference, demo APKs, visual parity checks, F-Droid/Compose suites, and performance benchmarks.
* [Project History](HISTORY.md): How mAPK grew from a pure-Java prototype into a native translation layer.
