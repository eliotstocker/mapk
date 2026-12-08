# Architecture & How It Works

mAPK avoids running an Android guest OS or virtual machine. Instead, it translates Android app components directly into native macOS and Apple Silicon JVM primitives, running everything in a single process.

---

## Runtime Pipeline

1. **APK Parsing & Bytecode Translation (`src/mapk/apk/`, `src/mapk/tools/`)**
   * `BinaryXmlParser` & `StringPool`: parses binary AXML (`AndroidManifest.xml`, `res/layout/*.xml`) with UTF-8 and UTF-16LE string pool decoding.
   * `ResourceTable`: parses `resources.arsc`, including strings, colors, dimensions, resource paths, sparse entries, and `FLAG_COMPLEX` (`ResTable_map`) style, theme, and plural bags with configuration scoring.
   * `ApkPackage` & `ManifestInfo`: extracts package metadata, themes, launcher activities, permissions, and `lib/**/*.so` entries.
   * `DexTranslator` & `R8ConstructorFixer`: translates `classes*.dex` via `dex2jar v2.4`, fixes R8 constructor patterns where needed, recomputes Java 8+ `StackMapTable` frames using ASM `COMPUTE_FRAMES`, and caches the merged `classes.jar` under `~/.mapk/cache/<sha256>/`.
   * `AndroidStubGenerator`: generates `build/android-stubs.jar` from Robolectric's AOSP `android-all` jar (or a local `android.jar`) so translated APKs resolve Android SDK symbols cleanly.
   * `LayoutlibPatcher`: applies build-time bytecode patches into `build/layoutlib-classes` and `build/classes` (loaded ahead of upstream jars), keeping `View_Delegate.isInEditMode` false and preventing `BridgeContext.disposeResources` from tearing down resources used by background threads.

2. **UI & Framework Host (`src/mapk/layoutlib/`)**
   * `LayoutlibEngine`, `LayoutlibRuntime` & `LayoutlibWindow`: hosts Android `layoutlib 17.0.4` (`libandroid_runtime.dylib`, Skia/HWUI), runs Activity & Service lifecycles, drives `Choreographer` and `Handler` loops, routes multi-window touch/scroll/key events (dialogs, bottom sheets, menus), and renders frames into a macOS window with Phone/Tablet/Desktop presets, dynamic resize layout propagation, and system light/dark appearance.
   * `ApkRenderResources`, `ApkAssetRepository`, `ApkLayoutlibCallback` & `BinaryXmlPullParser`: feeds APK XML, `resources.arsc` themes, fonts, and plurals into `layoutlib`.
   * `DroidBridgeContext`, `DroidPackageManager`, `DroidSharedPreferences` & `DroidSystemServices`: provides per-package storage (`~/.mapk/data/<pkg>/`), package queries, `Service` / `PendingIntent`, and proxies for Android system services (`StorageManager`, `UiModeManager`, `MediaSessionManager`, `PowerManager`, `NotificationManager`, `AudioManager`, `ShortcutManager`, `ConnectivityManager`, `AppOpsManager`, `AlarmManager`, and more).
   * `DroidPackageInstaller`: implements Android's `PackageInstaller` session API so in-app stores like F-Droid can stage APKs and install them as native macOS `.app` bundles.
   * **Classpath Overrides (`src/mapk/layoutlib/overrides/`)**:
     * `android.database.sqlite.*`: `sqlite-jdbc`-backed `SQLiteDatabase`, `SQLiteOpenHelper`, `SQLiteProgram`, `SQLiteStatement`, `SQLiteQuery`, and `SQLiteCursor` (enabling AndroidX Room databases).
     * `android.os.Handler_Delegate` & `android.view.Choreographer_Delegate`: snapshot-drains due callbacks so self-reposting animations do not starve frame delivery, dispatches `Message.what` handlers, and lets background threads (`Dispatchers.IO`, Room executors) post back to the main thread.
     * `android.webkit.WebView`: composites a real macOS `WKWebView` underneath an alpha-aware CoreAnimation UI overlay so Android toolbars, drawers, and dialogs render cleanly on top of live web content.
     * `android.view.SurfaceView`, `android.media.SoundPool`, `android.preference.PreferenceActivity`, and `android.os.StatFs`.

3. **In-Process ARM64 ELF `.so` Loader, Bionic Shim & EGL/GLES (`native/`, `src/mapk/runtime/NativeLibLoader.java`)**
   * Extracts `lib/arm64-v8a/*.so` libraries from the APK into `~/.mapk/cache/<sha256>/libs/`.
   * `elf_loader.c` maps ARM64 ELF segments directly into the Apple Silicon process address space and processes relocations.
   * `bionic_shim.c` resolves Android Bionic `libc`, `libm`, `libz`, `liblog`, and C++ runtime symbols against macOS equivalents.
   * `egl_gles_shim.c` provides an EGL and OpenGL ES 3.2 shim for native libraries and surfaces.
   * `ElfLoaderBridge.c` connects `JNI_OnLoad` and `Java_*` native methods via `RegisterNatives`.

4. **Audio, Video & Apple Music Integration**
   * **Audio (`AudioTrackBridge`, `MediaCodecBridge`, `native/MacAudioCodec.c`, `SoundPool`)**: decodes audio via macOS AudioToolbox and routes PCM output to CoreAudio.
   * **Video (`native/MacVideoCodec.m`, `VideoSurfaceRegistry`, `SurfaceView`)**: hardware-accelerated video decoding via macOS VideoToolbox rendered into Android `SurfaceView` targets.
   * **Apple Music `MediaStore` (`DroidContentResolver` + `MacSystemBridge`)**: when `--media-dir` is not set, queries macOS `iTunesLibrary.framework` (`ITLibrary`) for local, DRM-free songs, podcasts, and audiobooks and exposes them through `MediaStore.Audio.*` and album art URIs (falling back to `~/Music` if empty).
   * **Non-Destructive Cover Art Injection**: for downloaded Apple Music `.m4a` files whose artwork lives only in Music's database, `DroidContentResolver` clones the file copy-on-write via APFS `clonefile(2)` into `~/.mapk/cache/apple-music-art/` and injects the `covr` atom into the clone, leaving your original Music library untouched.

5. **Native macOS Host, `.app` Bundles & System Bridges (`native/`)**
   * `MapkHostApp.m` (`mAPK.app`): Cocoa host app registered with LaunchServices as the `.apk` document handler. Double-clicking or dropping an `.apk` builds a native `.app` bundle in `/Applications` (or alongside the APK).
   * `MacAppLauncher.m` (`native/mapk-launcher`): compiled Mach-O launcher that embeds the bundled `jlink` OpenJDK 21 runtime via `libjli.dylib` and carries per-app `Info.plist` privacy usage descriptions so macOS TCC attributes permissions to each installed `.app`.
   * `MacSystemBridge.m`: maps Android runtime permissions (`POST_NOTIFICATIONS`, `CAMERA`, `RECORD_AUDIO`, location, contacts, calendar, photos, Bluetooth) to macOS TCC frameworks (`UNUserNotificationCenter`, `AVFoundation`, `CoreLocation`, `Contacts`, `EventKit`, `Photos`, `CoreBluetooth`), delivers native notifications, and handles file pickers and APFS cloning.
   * `MacWebViewBridge.m` & `MacWindowChrome.m`: embeds `WKWebView` with bidirectional `@JavascriptInterface` support and native macOS window chrome styling.

---

## Android-to-macOS API Mapping

| Android API | macOS / JVM Backing |
| :--- | :--- |
| UI, Material & Jetpack Compose | Android `layoutlib 17.0.4` Skia/HWUI (`libandroid_runtime.dylib`) in `LayoutlibWindow` |
| Native `arm64-v8a` `.so` / JNI | In-process ARM64 ELF loader + Bionic shim (`libelfloader.dylib`) |
| EGL / OpenGL ES | `egl_gles_shim.c` (`libelfloader.dylib`) |
| `AudioTrack` / `MediaCodec` (audio) / `SoundPool` | macOS CoreAudio & AudioToolbox (`MacAudioCodec.c`) |
| `MediaCodec` (video) / `SurfaceView` | macOS VideoToolbox (`MacVideoCodec.m`) |
| `android.webkit.WebView` | Native macOS `WKWebView` under an alpha-aware CoreAnimation overlay (`MacWebViewBridge.m`) |
| `PackageInstaller` | `DroidPackageInstaller` -> native `.app` bundle installation via `AppInstaller` |
| `MediaStore.Audio` & Album Art | Apple Music `iTunesLibrary.framework` + APFS `clonefile` cover injection (`--media-dir` / `~/Music` fallback) |
| `DocumentsContract` (SAF) | Local directory/file tree cursor backed by `--media-dir` / `~/Music` |
| `SQLiteDatabase` / Room | `sqlite-jdbc` overrides stored under `~/.mapk/data/<pkg>/databases/` |
| `SharedPreferences` | Persistent Java `.properties` under `~/.mapk/data/<pkg>/shared_prefs/` |
| Runtime Permissions | macOS TCC frameworks (`AVFoundation`, `CoreLocation`, `Contacts`, `EventKit`, `Photos`, `CoreBluetooth`, `UNUserNotificationCenter`) |
| `NotificationManager` | `UNUserNotificationCenter` (installed `.app` bundles), with `osascript` fallback from CLI |

---

## Legacy Pure-Java Swing Mode

Passing `--legacy` (or `--swing`) runs the older pure-Java Swing framework shims (`src/android/` + `mapk.Main`) instead of `layoutlib`. It remains in the repository as a lightweight fallback for simple demo APKs.
