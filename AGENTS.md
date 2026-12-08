# AGENTS.md

Developer and AI agent guide for working in `mAPK` (`mapk`).

## Directory Layout

- `build.sh` — downloads `dex2jar v2.4`, `sqlite-jdbc 3.46.1.3`, and `layoutlib 17.0.4` JARs/runtime/resources (if absent), builds `native/libmacbridge.dylib`, `native/mapk-launcher`, `native/mapk-host`, and `native/libelfloader.dylib`, generates `build/android-stubs.jar`, compiles `src/**/*.java` -> `build/classes`, compiles `src/mapk/layoutlib/**` -> `build/layoutlib-classes`, and runs `LayoutlibPatcher`.
- `mapk` — CLI launcher running `mapk.layoutlib.LayoutlibMain` by default (or `mapk.Main` with `--legacy` / `--swing`) on OpenJDK 21 (`-Dsun.java2d.metal=true`, `-Dapple.laf.useScreenMenuBar=true`, `-Djava.library.path=native`).
- `native/` — native bridges and launcher:
  - `MacWebViewBridge.m` — Objective-C JNI bridge for embedding `WKWebView` into AWT/Swing `NSWindow` (`libmacbridge.dylib`).
  - `MacSystemBridge.m` — macOS TCC permissions, `UNUserNotificationCenter` notifications, `iTunesLibrary` (`ITLibrary`) queries/artwork, and APFS `clonefile(2)` (`libmacbridge.dylib`).
  - `MacAppLauncher.m` — compiled Mach-O `.app` wrapper embedding OpenJDK via `libjli.dylib` (`mapk-launcher`).
  - `MapkHostApp.m` — Cocoa `.app` host (`mAPK.app` via `./mapk setup`) registering `.apk` document handling and installing double-clicked/dropped `.apk` files as native macOS `.app` bundles (`/Applications` or next to the `.apk`).
  - `elf_loader.c`, `bionic_shim.c`, `ElfLoaderBridge.c` — in-process ARM64 ELF `.so` loader and Bionic libc/C++ JNI shim (`libelfloader.dylib`).
- `src/mapk/apk/` — APK zip reader, binary AXML parser, `resources.arsc` parser (with style/plurals bags), and `dex2jar` + ASM bytecode translator (`R8ConstructorFixer`, `DexTranslator`).
- `src/mapk/tools/` — `AndroidStubGenerator` (`android.jar` fallback stub jar) and `LayoutlibPatcher` (bytecode patches applied into `build/layoutlib-classes`).
- `src/mapk/runtime/` — `AppRuntime`, `AppWindow`, `AppInstaller`, `AppIconLoader`, `DroidContext`, `MacWebView`, `MacSystemBridge`, `NativeLibLoader`, `AndroidHost`.
- `src/mapk/layoutlib/` — default `layoutlib 17.0.4` host (`LayoutlibEngine`, `LayoutlibRuntime`, `LayoutlibWindow`, `DroidBridgeContext`, `DroidSystemServices`, `DroidContentResolver`, `DroidPackageManager`, `DroidSharedPreferences`, `ApkRenderResources`, `ActivityBootstrap`, and `overrides/android/**` for `SQLite*`, `Handler_Delegate`, `ServiceManager`, `ActivityManager_Delegate`, `WebView`).
- `src/android/` — pure-Java legacy `--swing` framework shims (`app`, `content`, `database`, `graphics`, `media`, `net`, `os`, `provider`, `text`, `util`, `view`, `webkit`, `widget`, `R`).
- `demo/` — source & build script (`demo/build-demos.sh`) for `notes.apk` and `browser.apk`.
- `tests/` — third-party APK fixtures (`tests/fixtures/`) and automated screenshot verification (`tests/verify_screenshot.py`).

## Build & Verification Commands

```sh
./build.sh
./demo/build-demos.sh
./mapk verify demo/out/notes.apk
./mapk verify demo/out/browser.apk
./mapk verify tests/fixtures/little-music-player-2.13.apk
./mapk verify /path/to/Auxio_v4.1.5.apk --media-dir /path/to/music
python3 tests/verify_screenshot.py
/opt/homebrew/bin/python3 tests/run_qa_suite.py --mode standard --build
```

Use `--mode quick` for fast smoke checks or `--mode full` for exhaustive testing, and see `.agents/agents/mapk-qa.md` for the QA & performance testing subagent (`mapk-qa`).

## Critical Invariants & Pitfalls

1. **ASM `StackMapTable` recomputation in `DexTranslator.java`**:
   `dex2jar v2.4` emits Java 8 (`major version 52`) `.class` files without `StackMapTable` frames, which causes `java.lang.VerifyError` on OpenJDK 21. Always construct `new ClassWriter(ClassWriter.COMPUTE_FRAMES)` **without** passing `ClassReader` to the `ClassWriter` constructor (passing `cr` enables ASM's attribute-copy optimization and skips frame recomputation). Clear `~/.mapk/cache` after changing `DexTranslator.java`.

2. **No `onMeasure` <-> `getPreferredSize` recursion in `--legacy` `View.java`**:
   `View.ViewPanel.getPreferredSize()` must delegate to `super.getPreferredSize()` when `getLayout() != null` (used by `LinearLayout`, `FrameLayout`, `ScrollView`), and `View.onMeasure()` must never call `component.getPreferredSize()` when `component instanceof ViewPanel`. Violating this causes a `StackOverflowError` on `AWT-EventQueue-0` and prevents windows from appearing.

3. **AppKit thread & Y-flip in `native/MacWebViewBridge.m`**:
   All `WKWebView` and `NSView` operations must run on `dispatch_get_main_queue()`. Convert Swing top-left `(x, y, w, h)` to AppKit coordinates by flipping Y (`content.bounds.size.height - y - h`) whenever `![content isFlipped]`. Do not block AppKit main thread waiting on Swing EDT during synchronous `@JavascriptInterface` `prompt()` callbacks.

4. **Binary chunk & config handling in `ResourceTable.java`**:
   Always advance binary chunks using `chunkStart + chunkSize` and read offset tables dynamically from `typeStart + headerSize`. Preserve config scoring so default configurations beat qualified configurations (e.g., `-night`).

5. **DEX version compatibility for demo APKs**:
   Pass `--min-api 26` to `d8` in `demo/build-demos.sh` so DEX bytecode stays at version `038`, which `dex2jar v2.4` parses reliably.

6. **Build-time patches in `LayoutlibPatcher.java`**:
   Always re-run `./build.sh` after editing `LayoutlibPatcher.java` or files under `src/mapk/layoutlib/overrides/`. Three patches are applied to `build/layoutlib-classes` (loaded before `layoutlib-17.0.4.jar` on the classpath): `View_Delegate.isInEditMode -> false`, `RecyclerViewUtil.setAdapter -> no-op`, and `BridgeContext.disposeResources -> no-op` (so `Dispatchers.IO` and Room background threads keep `Resources_Delegate` / `AssetRepository` alive between frames).

7. **Snapshot-drain scheduling in `Handler_Delegate.java`**:
   `executeCallbacks()` must drain only currently due runnables into a local batch before invoking them; otherwise self-reposting animations (`MaterialButton.maybeRunAfterWidthAnimation`) spin indefinitely and starve `Choreographer`. Keep both `sLastContext` (so non-coroutine worker threads can post) and `msg.callback == null` dispatching (excluding `android.view.ViewRootImpl*`, needed for `AlertController$ButtonHandler`).

8. **Secondary window touch & renderer lifecycle in `LayoutlibRuntime.java`**:
   `RenderSession.triggerTouchEvent` only hits `win[0]`, so dialogs, menus, and bottom sheets rely on `dispatchTouchToSecondaryWindow` translating screen coordinates by `vri.mWinFrame.left/top` and `centerResizedWindowFrame`. `detachSecondaryRenderers()` in `renderFrame()`'s `finally` block must clear borrowed `mThreadedRenderer` handles on secondary windows before `win[1].die()` destroys the shared renderer.

9. **File descriptors & Room SQLite in layoutlib**:
   `OwnedParcelFileDescriptor` passes `super((ParcelFileDescriptor) null)` to bypass ART-only `FileDescriptor.getOwnerId$()`. `overrides/android/database/sqlite/SQLiteCursor` extends `AbstractCursor` to avoid native `CursorWindow`; `layoutlib-17.0.4.jar` also lacks `SQLiteDoneException`, so `SQLiteStatement` throws `SQLiteException`.

10. **Apple Music (`ITLibrary`) headless availability & non-destructive `covr` injection**:
    `MacSystemBridge.queryAppleMusicTracks()` and `readAppleMusicArtwork()` gate on `NATIVE_LOADED` rather than `!GraphicsEnvironment.isHeadless()` so `verify`/`screenshot` and GUI runs share the same `MediaStore` backend. Passing `--media-dir` (`-Dmapk.media.dir`) bypasses `ITLibrary` intentionally. Never write `covr` atoms back into the user's Music library; `DroidContentResolver.maybeInjectAppleMusicCover()` must always clone to `~/.mapk/cache/apple-music-art/` via APFS `clonefile(2)`.

## Onboarding a New Third-Party APK

1. Inspect compatibility: `./mapk inspect <app.apk>` and review any `lib/arm64-v8a/*.so` native libraries.
2. Run a dry verification in default layoutlib mode: `./mapk verify <app.apk>` to trigger DEX translation, ELF loading (`NativeLibLoader`), and inspect any `NoClassDefFoundError`, missing Bionic symbols (`native/bionic_shim.c`), or missing system service / framework stubs.
3. For pure-Java `--legacy` mode, scan the cached translated jar (`~/.mapk/cache/<sha256>/classes.jar`) against `src/android/` and add minimal shims there; for default `layoutlib` mode, add missing framework services in `DroidSystemServices` / `ActivityBootstrap` or classpath overrides under `src/mapk/layoutlib/overrides/`.
4. If a known-good Android screenshot exists, add it to `tests/fixtures/` and verify layout/theme parity with `./mapk screenshot` and `tests/verify_screenshot.py`.

## Code Style Conventions

- **Indentation**: 4 spaces for Java, Objective-C, Python, and shell scripts; 2 spaces for XML, JSON, and plist.
- **Java formatting**: tight control keywords (`if(cond)`, `for(...)`, `while(...)`, `catch(e)`, `switch(val)`), always wrap `if` bodies in `{ ... }` on their own lines, prefer `< 1` for empty checks, guard clauses first.
- **Comments**: sparse lowercase single-line notes without a leading space after slashes (`//skip unknown chunks`); no section banners (`// ===`), no boilerplate Javadoc, and no em-dashes or Unicode arrows in comments or error strings.
