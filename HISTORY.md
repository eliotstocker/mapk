# History

## 2026-12-07 — Architecture Selection & Initial v0 Prototype

- Evaluated running Android apps on Apple Silicon macOS via pure API/bytecode translation vs a headless VM, and scoped `droidmac` to **pure-Java/Kotlin APKs + `WebView` running on OpenJDK 17** with native desktop-mode windowing.
- Bootstrapped the project with `dex2jar v2.4` and `sqlite-jdbc 3.46.1.3` (`build.sh`, `droidmac` CLI).
- Implemented binary APK parsing (`BinaryXmlParser`, `StringPool`, `ResourceTable`, `ManifestInfo`, `ApkPackage`) and cached DEX translation (`DexTranslator`).
- Built the native macOS `WKWebView` JNI bridge (`native/MacWebViewBridge.m` -> `native/libmacbridge.dylib`, `MacWebView.java`, `android.webkit.WebView`) supporting layout tracking, JS evaluation, and `@JavascriptInterface`.
- Implemented core `android.*` framework shims (`Activity`, `Context`, `Intent`, `SharedPreferences`, `SQLiteDatabase`, `Canvas`/`Paint`/`Bitmap`, `View`/`ViewGroup`/`LayoutInflater`, `LinearLayout`, `FrameLayout`, `ScrollView`, `TextView`, `Button`, `EditText`, `CheckBox`, `Switch`, `ImageView`, `ProgressBar`, `ListView`, `Toast`).
- Added `AppWindow` (resizable `960x680` desktop default with Tablet/Phone presets) and `AppInstaller` (`.app` bundle + `.icns` icon generator).
- Built two demo APKs via Android SDK `aapt2` + `d8 --min-api 26`: `demo/out/notes.apk` (**DroidNotes**) and `demo/out/browser.apk` (**DroidBrowser**).
- Solved OpenJDK 17 `VerifyError` (`Expecting a stackmap frame`) on `dex2jar` output by recomputing `StackMapTable` frames with `asm-9.5.jar` (`new ClassWriter(ClassWriter.COMPUTE_FRAMES)` without passing `ClassReader`).

## 2026-12-07 — GUI Window Fix

- Diagnosed why `./droidmac run` failed to display a window: infinite recursion between `View.ViewPanel.getPreferredSize()` and `View.onMeasure()` caused a `StackOverflowError` on `AWT-EventQueue-0`.
- Fixed `ViewPanel.getPreferredSize()` to delegate to `super.getPreferredSize()` when a Swing `LayoutManager` is present, and prevented `View.onMeasure()` from calling `component.getPreferredSize()` on `ViewPanel`.
- Added `frame.toFront()` / `frame.requestFocus()` on window show and deferred `syncNativeFrame` on `WebView` attach; verified live macOS windows for both `DroidNotes` and `DroidBrowser`.

## 2026-12-07 — Real-World F-Droid App (`Little Music Player v2.13`) & Automated Screenshot Testing

- Selected **Little Music Player v2.13** (`com.martinmimigames.littlemusicplayer`, 22 KB, pure Java, zero `.so` libraries) and imported its APK + official Android screenshot into `tests/fixtures/`.
- Extended `ResourceTable` and `ManifestInfo` to parse `FLAG_COMPLEX` (`ResTable_map`) style/theme bags and `android:theme`, and updated `LayoutInflater` to apply theme `background`, `textColor`, `textSize`, `gravity`, and `buttonStyle`.
- Replaced `JLabel`/`JButton` backing in `TextView` and `Button` with custom word-wrapping `TextViewCanvas` and `FlatButtonCanvas`, propagated theme backgrounds to `ScrollView`, and tuned Android line-height proportions (`1.40x`) to match vertical text rhythm.
- Implemented missing Android shims for real execution: `Service`, `MediaPlayer` backed by `/usr/bin/afplay` (`SIGSTOP`/`SIGCONT` pause/resume), native macOS `FileDialog`/`JFileChooser` for `ACTION_GET_CONTENT` and `ACTION_OPEN_DOCUMENT_TREE`, `Notification*`, `PendingIntent`, `BroadcastReceiver`, `ContentResolver`, `AudioManager`, `MediaSession`, `DocumentsContract`, `Settings`, and `MimeTypeMap`.
- Added `./droidmac screenshot` offscreen renderer and `tests/verify_screenshot.py`, achieving `0` background RGB delta, 3/3 matching button bands, `0.7210` structural correlation, and `17.98` pixel MAE against the official Android screenshot.

## 2026-12-07 — Repository Relocation & Documentation

- Moved the repository to `~/VersionControl/droidmac`, refreshed `.app` bundle launchers (`DroidNotes.app`, `DroidBrowser.app`, `Little Music Player.app`), added comprehensive `README.md`, `AGENTS.md`, `HISTORY.md`, and `.gitignore`, and initialized local version control.

## 2026-12-07 — Rename to mAPK (`mapk`)

- Renamed the project from `droidmac` / `DroidMac` to `mAPK` (`mapk` CLI, `mapk.*` Java packages, `~/.mapk` data/cache/apps store, `~/Applications/mAPK`, `native/mapk-launcher`, and updated JNI symbols/Info.plist keys).

## 2026-12-07 — Layoutlib 17.0.4 Runtime, OpenJDK 21, ELF Loader & Native macOS Bridge

- Upgraded build & launcher to OpenJDK 21 (with Java 17 fallback), auto-downloading Android `layoutlib 17.0.4` (`libandroid_runtime.dylib`, fonts, and framework resources) and generating `build/android-stubs.jar` via `AndroidStubGenerator`.
- Built the `layoutlib` runtime host (`LayoutlibEngine`, `LayoutlibRuntime`, `LayoutlibWindow`, `DroidBridgeContext`, `DroidSystemServices`, `DroidContentResolver`, `ApkRenderResources`), keeping the Swing shim mode accessible via `--legacy` (`--swing`). Improved **Little Music Player v2.13** visual parity to `0.9533` structural correlation and `11.59` pixel MAE against the official Android screenshot.
- Built an in-process ARM64 ELF `.so` loader and Bionic shim (`native/elf_loader.c`, `native/bionic_shim.c`, `native/ElfLoaderBridge.c` -> `native/libelfloader.dylib`, plus `NativeLibLoader.java`) to load `lib/arm64-v8a/*.so` libraries directly on Apple Silicon macOS.
- Built `native/MacSystemBridge.m` (`MacSystemBridge.java`) and `native/MacAppLauncher.m` (`native/mapk-launcher` + `AppInstaller.java`):
  - Mapped Android runtime permissions (`POST_NOTIFICATIONS`, `CAMERA`, `RECORD_AUDIO`, location, contacts, calendar, photos/video, bluetooth) onto native macOS TCC APIs (`UNUserNotificationCenter`, `AVFoundation`, `CLLocationManager`, `CNContactStore`, `EKEventStore`, `PHPhotoLibrary`, `CBCentralManager`), with session-scoped `NSAlert` fallback for unbundled CLI runs.
  - Added `UNUserNotificationCenter` notification delivery with action buttons, banner/sound options, click-to-focus, dismiss callbacks, and 150ms debouncing for `.app` bundles (plus `osascript` fallback for CLI runs).
  - Replaced bash wrapper scripts in installed `.app` bundles with a compiled Mach-O launcher (`JLI_Launch` via `libjli.dylib`), ad-hoc `codesign`, and macOS `*UsageDescription` `Info.plist` entries.

## 2026-12-07 — Auxio v4.1.5 Onboarding (Room SQLite, TagLibJNI & Material 3 Multi-Window)

- Implemented `sqlite-jdbc`-backed `layoutlib` overrides (`overrides/android/database/sqlite/`) including `SQLiteDatabase`, `SQLiteOpenHelper`, `SQLiteProgram`, `SQLiteStatement`, `SQLiteQuery`, and `SQLiteCursor` (extending `AbstractCursor`), enabling AndroidX Room DB persistence (`music_cache.db`, `playback_persistence.db`, `user_music.db`).
- Added `ServiceManager`, `ActivityManager_Delegate`, `IPackageManager` proxy, `StorageManager`, `UiModeManager`, `MediaSessionManager`, `PowerManager`, `PendingIntent` `IIntentSender`, `Service` lifecycle (`startService`/`bindService`/`onDestroy`), `PluralsResourceValueImpl` in `ApkRenderResources`, and `OwnedParcelFileDescriptor` (`super((ParcelFileDescriptor) null)`) so Auxio's native `libtagJNI.so` reads tags and covers directly.
- Fixed main-thread / background scheduling issues via `Handler_Delegate.java` (snapshot-drain batching, `Message.what` queueing, `sLastContext` fallback) and `LayoutlibPatcher` (`BridgeContext.disposeResources -> no-op`), and fixed dialog/sheet interaction and window invalidation via secondary-window touch offset routing, `centerResizedWindowFrame`, and `detachSecondaryRenderers()`.
- Verified Auxio v4.1.5 indexing real ID3v2.3 albums with `--media-dir`, extracting embedded `APIC` covers to `files/covers/`, and rendering Songs, Albums, Album Detail, and Artists views.

## 2026-12-07 — Apple Music (`ITLibrary`) `MediaStore` Backend & APFS Copy-on-Write Cover Injection

- Linked `iTunesLibrary.framework` in `native/MacSystemBridge.m` (`nativeQueryAppleMusicTracks`, `nativeReadAppleMusicArtwork`) and wired `DroidContentResolver` so `MediaStore.Audio.Media`, `MediaStore.Audio.Albums`, and `albumart` URIs serve local DRM-free Apple Music tracks by default (falling back to `~/Music` when empty or overridden via `--media-dir`). Added `NSAppleMusicUsageDescription` in `AppInstaller.java`.
- Added APFS `clonefile(2)` (`nativeCloneFile`) and non-destructive `.m4a` `covr` atom injection into `~/.mapk/cache/apple-music-art/` (shrinking the adjacent `free` atom so `mdat` stays intact and original Music files stay untouched), enabling Auxio to display real Apple Music album artwork for downloaded `.m4a` libraries.
