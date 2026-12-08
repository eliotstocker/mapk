package mapk.layoutlib;

import android.content.res.Configuration;
import android.content.res.Resources;
import android.util.TypedValue;
import com.android.ide.common.rendering.api.HardwareConfig;
import com.android.ide.common.rendering.api.ILayoutLog;
import com.android.ide.common.rendering.api.ILayoutPullParser;
import com.android.ide.common.rendering.api.RecyclableImage;
import com.android.ide.common.rendering.api.RenderResources;
import com.android.ide.common.rendering.api.RenderSession;
import com.android.ide.common.rendering.api.ResourceNamespace;
import com.android.ide.common.rendering.api.ResourceReference;
import com.android.ide.common.rendering.api.ResourceValue;
import com.android.ide.common.rendering.api.Result;
import com.android.ide.common.rendering.api.SessionParams;
import com.android.ide.common.rendering.api.StyleResourceValue;
import com.android.layoutlib.bridge.Bridge;
import com.android.layoutlib.bridge.android.BridgeContext;
import com.android.layoutlib.bridge.impl.LayoutlibRecyclableImage;
import com.android.layoutlib.bridge.impl.RenderAction;
import com.android.resources.Density;
import com.android.resources.ScreenOrientation;
import com.android.resources.ScreenRound;
import com.android.resources.ScreenSize;
import mapk.apk.ApkPackage;
import mapk.apk.BinaryXmlParser;
import mapk.apk.ManifestInfo;
import mapk.apk.ResourceTable;
import mapk.runtime.MacSystemBridge;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.awt.image.SinglePixelPackedSampleModel;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;

public final class LayoutlibEngine {
    private static Bridge bridge;
    private static File cachedAndroidJar;
    private static ResourceTable cachedFrameworkTable;

    private LayoutlibEngine() {
    }

    public static synchronized Bridge init(File runtimeDir, File androidJar) throws IOException {
        if(bridge != null) {
            return bridge;
        }
        if(runtimeDir == null || !runtimeDir.isDirectory()) {
            throw new IllegalArgumentException("Missing layoutlib runtime dir: " + runtimeDir);
        }
        ResourceTable fwTable = loadFrameworkTable(androidJar);

        File buildProp = new File(runtimeDir, "build.prop");
        Map<String, String> props = loadBuildProps(buildProp);
        props.put("fw.revocable_fd", "true");

        File dataDir = new File(runtimeDir, "data");
        File fontsDir = new File(dataDir, "fonts");
        File nativeLibDir = new File(dataDir, "mac-arm/lib64");
        File icuDat = findFirstFileWithExt(new File(dataDir, "icu"), ".dat");
        File hyphenDir = new File(dataDir, "hyphen-data");
        File keymap = new File(dataDir, "keyboards/Generic.kcm");

        if(!nativeLibDir.isDirectory()) {
            throw new IllegalStateException("Missing layoutlib native lib dir: " + nativeLibDir);
        }
        if(icuDat == null || !icuDat.isFile()) {
            throw new IllegalStateException("Missing layoutlib ICU .dat under " + new File(dataDir, "icu"));
        }

        final boolean verboseLog = Boolean.getBoolean("mapk.layoutlib.verbose");
        ILayoutLog log = new ILayoutLog() {
            @Override
            public void warning(String tag, String message, Object viewCookie, Object data) {
                if(message == null) {
                    return;
                }
                if(!verboseLog && ("info".equals(tag) || "resources.resolve.theme".equals(tag)
                        || "unsupported".equals(tag) || "missing.fragment".equals(tag))) {
                    return;
                }
                System.err.println("[layoutlib WARN/" + tag + "] " + message);
            }

            @Override
            public void fidelityWarning(String tag, String message, Throwable throwable, Object viewCookie, Object data) {
                //ignore fidelity notes
            }

            @Override
            public void error(String tag, String message, Object viewCookie, Object data) {
                System.err.println("[layoutlib ERR/" + tag + "] " + message);
            }

            @Override
            public void error(String tag, String message, Throwable throwable, Object viewCookie, Object data) {
                System.err.println("[layoutlib ERR/" + tag + "] " + message);
                if(throwable != null) {
                    throwable.printStackTrace(System.err);
                }
            }
        };

        Map<String, Map<String, Integer>> enumValueMap = ResourceValueFormatter.buildEnumValueMap(fwTable);
        Bridge instance = new Bridge();
        boolean ok = instance.init(
            props,
            fontsDir,
            nativeLibDir.getAbsolutePath(),
            icuDat.getAbsolutePath(),
            hyphenDir.getAbsolutePath(),
            new String[] {keymap.getAbsolutePath()},
            enumValueMap,
            log
        );
        if(!ok) {
            throw new IllegalStateException("Bridge.init() returned false");
        }
        try {
            android.os.SystemProperties.set("fw.revocable_fd", "true");
        } catch(Throwable ignored) {
        }
        bridge = instance;
        return bridge;
    }

    public static BufferedImage renderLayout(File runtimeDir, File androidJar, File apkFile,
            int layoutResId, int themeResId, int widthPx, int heightPx, float density,
            ClassLoader appClassLoader) throws IOException {
        Bridge activeBridge = init(runtimeDir, androidJar);
        ResourceTable frameworkTable = loadFrameworkTable(androidJar);

        try(ApkPackage apk = ApkPackage.open(apkFile);
                ZipFile frameworkZip = new ZipFile(androidJar);
                ZipFile apkZip = new ZipFile(apkFile)) {
            String layoutPath = apk.resources.getResourcePath(layoutResId);
            if(layoutPath == null) {
                throw new IOException("Layout resource not found: 0x" + Integer.toHexString(layoutResId));
            }
            byte[] layoutBytes = apk.readEntry(layoutPath);
            if(layoutBytes == null) {
                throw new IOException("Layout XML missing in APK: " + layoutPath);
            }
            BinaryXmlParser.XmlNode rootNode = BinaryXmlParser.parse(layoutBytes);
            BinaryXmlPullParser parser = new BinaryXmlPullParser(
                rootNode, ResourceNamespace.RES_AUTO, frameworkTable, apk.resources);

            int effectiveTheme = resolveEffectiveTheme(themeResId, apk.manifest);
            RenderSession session = createSession(
                activeBridge, apkFile, frameworkZip, apkZip, frameworkTable, apk.resources,
                apk.manifest, parser, effectiveTheme, widthPx, heightPx, density,
                MacSystemBridge.isDarkMode(), appClassLoader);
            try {
                Result result = session.getResult();
                if(result == null || !result.isSuccess()) {
                    String msg = result != null ? result.getErrorMessage() : "null result";
                    Throwable ex = result != null ? result.getException() : null;
                    throw new IOException("layoutlib render failed: " + msg, ex);
                }
                BufferedImage img = extractImage(session);
                if(img == null) {
                    throw new IOException("layoutlib render returned null image");
                }
                return img;
            } finally {
                session.dispose();
            }
        }
    }

    static BufferedImage extractImage(RenderSession session) {
        return extractImageInto(session, null);
    }

    static BufferedImage extractImageInto(RenderSession session, BufferedImage reuse) {
        if(session == null) {
            return null;
        }
        try(RecyclableImage rec = session.getRecyclableImage()) {
            if(rec != null && rec.isValid()) {
                if(rec instanceof LayoutlibRecyclableImage lri) {
                    BufferedImage src = lri.getImage();
                    int w = rec.getWidth();
                    int h = rec.getHeight();
                    if(src != null && w > 0 && h > 0) {
                        int imgType = src.getType() != BufferedImage.TYPE_CUSTOM
                            ? src.getType() : BufferedImage.TYPE_INT_ARGB_PRE;
                        BufferedImage dst = (reuse != null && reuse.getWidth() == w
                            && reuse.getHeight() == h && reuse.getType() == imgType)
                            ? reuse : new BufferedImage(w, h, imgType);
                        if(src.getRaster().getDataBuffer() instanceof DataBufferInt srcDb
                                && dst.getRaster().getDataBuffer() instanceof DataBufferInt dstDb
                                && src.getSampleModel() instanceof SinglePixelPackedSampleModel sm
                                && src.getRaster().getSampleModelTranslateX() == 0
                                && src.getRaster().getSampleModelTranslateY() == 0
                                && dstDb.getOffset() == 0) {
                            int[] srcArr = srcDb.getData();
                            int[] dstArr = dstDb.getData();
                            int srcStride = sm.getScanlineStride();
                            int srcOff = srcDb.getOffset();
                            if(srcArr.length >= srcOff + (h - 1) * srcStride + w && dstArr.length >= w * h) {
                                if(srcOff == 0 && srcStride == w) {
                                    System.arraycopy(srcArr, 0, dstArr, 0, w * h);
                                } else {
                                    for(int y = 0; y < h; y++) {
                                        System.arraycopy(srcArr, srcOff + y * srcStride, dstArr, y * w, w);
                                    }
                                }
                                return dst;
                            }
                        }
                        Graphics2D g = dst.createGraphics();
                        try {
                            g.setComposite(AlphaComposite.Src);
                            g.drawImage(src, 0, 0, w, h, 0, 0, w, h, null);
                        } finally {
                            g.dispose();
                        }
                        return dst;
                    }
                }
                return rec.getCopy();
            }
        } catch(Exception ignored) {
        }
        BufferedImage rawImg = session.getImage();
        return rawImg != null ? copyBufferedImage(rawImg) : null;
    }

    static HardwareConfig buildHardwareConfig(int widthPx, int heightPx, float density) {
        int dpi = Math.max(120, Math.round(density * 160f));
        float effectiveDensity = dpi / 160f;
        int minDp = Math.round(Math.min(widthPx, heightPx) / effectiveDensity);
        ScreenSize screenSize = minDp >= 720
            ? ScreenSize.XLARGE
            : (minDp >= 600 ? ScreenSize.LARGE : ScreenSize.NORMAL);
        ScreenOrientation orientation = widthPx > heightPx
            ? ScreenOrientation.LANDSCAPE
            : ScreenOrientation.PORTRAIT;
        return new HardwareConfig(
            widthPx, heightPx, Density.create(dpi), dpi, dpi,
            screenSize, orientation, ScreenRound.NOTROUND, false);
    }

    static int buildUiMode(boolean isTvApp, boolean darkMode) {
        int typeMode = isTvApp ? Configuration.UI_MODE_TYPE_TELEVISION : Configuration.UI_MODE_TYPE_NORMAL;
        int nightMode = darkMode ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
        return typeMode | nightMode;
    }

    static RenderSession openSession(File runtimeDir, File androidJar, ApkPackage apk,
            ZipFile frameworkZip, ZipFile apkZip, int themeResId,
            int widthPx, int heightPx, float density, boolean darkMode, ClassLoader appClassLoader) throws IOException {
        Bridge activeBridge = init(runtimeDir, androidJar);
        ResourceTable frameworkTable = loadFrameworkTable(androidJar);
        BinaryXmlPullParser dummy = BinaryXmlPullParser.createDummyFrameLayout(frameworkTable, apk.resources);
        int effectiveTheme = resolveEffectiveTheme(themeResId, apk.manifest);
        return createSession(
            activeBridge, apk.apkFile, frameworkZip, apkZip, frameworkTable, apk.resources,
            apk.manifest, dummy, effectiveTheme, widthPx, heightPx, density, darkMode, appClassLoader);
    }

    static File resolveDefaultAndroidJar() {
        return resolveDefaultAndroidJar(LayoutlibMain.resolveProjectRoot());
    }

    static File resolveDefaultAndroidJar(File projectRoot) {
        String explicit = System.getenv("ANDROID_JAR");
        if(explicit != null && !explicit.isEmpty()) {
            File f = new File(explicit);
            if(f.isFile()) {
                return f;
            }
        }
        if(projectRoot != null) {
            File bundledRes = new File(projectRoot, "libs/framework-res.jar");
            if(bundledRes.isFile()) {
                return bundledRes;
            }
            File aospDir = new File(projectRoot, "libs/aosp");
            if(aospDir.isDirectory()) {
                File[] jars = aospDir.listFiles((d, name) -> name.endsWith(".jar"));
                if(jars != null && jars.length > 0) {
                    java.util.Arrays.sort(jars);
                    return jars[jars.length - 1];
                }
            }
        }
        String sdkRoot = System.getenv("ANDROID_HOME");
        if(sdkRoot == null || sdkRoot.isEmpty()) {
            sdkRoot = System.getProperty("user.home") + "/Library/Android/sdk";
        }
        File platforms = new File(sdkRoot, "platforms");
        File[] dirs = platforms.isDirectory() ? platforms.listFiles() : null;
        File bestJar = null;
        int bestApi = -1;
        if(dirs != null) {
            for(File d : dirs) {
                File jar = new File(d, "android.jar");
                if(!jar.isFile()) {
                    continue;
                }
                int api = parseApiLevel(d.getName());
                if(api > bestApi || bestJar == null) {
                    bestApi = api;
                    bestJar = jar;
                }
            }
        }
        if(bestJar == null) {
            throw new IllegalStateException(
                "Could not locate bundled libs/framework-res.jar or Android SDK android.jar; run ./build.sh");
        }
        return bestJar;
    }

    private static int parseApiLevel(String name) {
        if(name != null && name.startsWith("android-")) {
            try {
                return Integer.parseInt(name.substring("android-".length()));
            } catch(NumberFormatException ignored) {
            }
        }
        return 0;
    }

    private static RenderSession createSession(Bridge activeBridge, File projectKey,
            ZipFile frameworkZip, ZipFile apkZip,
            ResourceTable frameworkTable, ResourceTable appTable,
            ManifestInfo manifest, ILayoutPullParser parser,
            int themeResId, int widthPx, int heightPx, float density, boolean darkMode,
            ClassLoader appClassLoader) {
        int dpi = Math.max(120, Math.round(density * 160f));
        float effectiveDensity = dpi / 160f;
        int wDp = Math.max(1, Math.round(widthPx / effectiveDensity));
        int hDp = Math.max(1, Math.round(heightPx / effectiveDensity));
        if(frameworkTable != null) {
            frameworkTable.setNightMode(darkMode);
            frameworkTable.setDisplayConfig(wDp, hDp, manifest.isTvApp);
            frameworkTable.setTargetDensityDpi(dpi);
        }
        if(appTable != null) {
            appTable.setNightMode(darkMode);
            appTable.setDisplayConfig(wDp, hDp, manifest.isTvApp);
            appTable.setTargetDensityDpi(dpi);
        }
        ApkRenderResources renderResources = new ApkRenderResources(frameworkTable, appTable, themeResId);
        ApkLayoutlibCallback callback = new ApkLayoutlibCallback(
            frameworkZip, apkZip, frameworkTable, appTable, manifest.packageName, appClassLoader);
        ApkAssetRepository assets = new ApkAssetRepository(frameworkZip, apkZip);

        HardwareConfig hw = buildHardwareConfig(widthPx, heightPx, density);

        int minSdk = manifest.minSdkVersion > 0 ? manifest.minSdkVersion : 26;
        int targetSdk = manifest.targetSdkVersion > 0 ? manifest.targetSdkVersion : 35;

        SessionParams params = new SessionParams(
            parser,
            SessionParams.RenderingMode.NORMAL,
            projectKey,
            hw,
            renderResources,
            callback,
            minSdk,
            targetSdk,
            Bridge.getLog(),
            targetSdk
        );
        params.setAssetRepository(assets);
        params.setForceNoDecor();
        params.setUiMode(buildUiMode(manifest.isTvApp, darkMode));
        if(manifest.label != null) {
            params.setAppLabel(manifest.label);
        }
        return activeBridge.createSession(params);
    }

    private static int resolveEffectiveTheme(int explicitTheme, ManifestInfo manifest) {
        if(explicitTheme != 0) {
            return explicitTheme;
        }
        if(manifest.launcherActivity != null) {
            ManifestInfo.ActivityInfo info = manifest.activityInfos.get(manifest.launcherActivity);
            if(info != null && info.themeResId != 0) {
                return info.themeResId;
            }
        }
        return manifest.themeResId;
    }

    static synchronized ResourceTable loadFrameworkTable(File androidJar) throws IOException {
        if(cachedFrameworkTable != null && androidJar.equals(cachedAndroidJar)) {
            return cachedFrameworkTable;
        }
        try(ZipFile zf = new ZipFile(androidJar)) {
            ZipEntry entry = zf.getEntry("resources.arsc");
            if(entry == null) {
                throw new IOException("Missing resources.arsc in " + androidJar);
            }
            try(InputStream in = zf.getInputStream(entry)) {
                cachedFrameworkTable = ResourceTable.parse(in.readAllBytes());
                cachedAndroidJar = androidJar;
                return cachedFrameworkTable;
            }
        }
    }

    private static BufferedImage copyBufferedImage(BufferedImage src) {
        BufferedImage copy = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = copy.createGraphics();
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return copy;
    }

    private static Map<String, String> loadBuildProps(File file) {
        Map<String, String> props = new HashMap<>();
        if(!file.isFile()) {
            return props;
        }
        try {
            for(String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if(trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                int eq = trimmed.indexOf('=');
                if(eq > 0) {
                    props.put(trimmed.substring(0, eq).trim(), trimmed.substring(eq + 1).trim());
                }
            }
        } catch(IOException e) {
            throw new RuntimeException("Failed to read build.prop: " + file, e);
        }
        return props;
    }

    private static File findFirstFileWithExt(File dir, String ext) {
        File[] files = dir.isDirectory() ? dir.listFiles() : null;
        if(files == null) {
            return null;
        }
        for(File f : files) {
            if(f.isFile() && f.getName().endsWith(ext)) {
                return f;
            }
        }
        return null;
    }

    public static void main(String[] args) throws Exception {
        if(args.length < 3) {
            System.err.println("Usage:");
            System.err.println("  LayoutlibEngine probe <android.jar> <apk> [themeResIdHex]");
            System.err.println("  LayoutlibEngine render <android.jar> <apk> <layoutResIdHex> <themeResIdHex> <out.png> [W] [H]");
            System.exit(1);
        }
        String cmd = args[0];
        File runtimeDir = new File("libs/layoutlib/runtime");
        File androidJar = new File(args[1]);
        File apkFile = new File(args[2]);

        if("probe".equals(cmd)) {
            int explicitTheme = args.length > 3 ? Integer.decode(args[3]) : 0;
            Bridge activeBridge = init(runtimeDir, androidJar);
            ResourceTable fwTable = loadFrameworkTable(androidJar);

            try(ApkPackage apk = ApkPackage.open(apkFile);
                    ZipFile frameworkZip = new ZipFile(androidJar);
                    ZipFile apkZip = new ZipFile(apkFile)) {
                int effectiveTheme = resolveEffectiveTheme(explicitTheme, apk.manifest);
                BinaryXmlPullParser dummy = BinaryXmlPullParser.createDummyFrameLayout(fwTable, apk.resources);
                RenderSession session = createSession(
                    activeBridge, apkFile, frameworkZip, apkZip, fwTable, apk.resources,
                    apk.manifest, dummy, effectiveTheme, 412, 863, 1.0f,
                    MacSystemBridge.isDarkMode(), null);
                try {
                    Result res = session.getResult();
                    System.out.println("Session status=" + (res != null ? res.getStatus() : "null")
                        + " package=" + apk.manifest.packageName
                        + " theme=0x" + Integer.toHexString(effectiveTheme)
                        + " frameworkEntries=" + fwTable.size()
                        + " appEntries=" + apk.resources.size());
                    if(res != null && !res.isSuccess() && res.getException() != null) {
                        res.getException().printStackTrace(System.err);
                    }
                    session.execute(() -> {
                        BridgeContext ctx = RenderAction.getCurrentContext();
                        Resources.Theme theme = ctx.getTheme();
                        RenderResources rr = ctx.getRenderResources();
                        printThemeAttr(theme, rr, ResourceNamespace.ANDROID,
                            android.R.attr.windowBackground, "windowBackground");
                        printThemeAttr(theme, rr, ResourceNamespace.ANDROID,
                            android.R.attr.textColorPrimary, "textColorPrimary");
                        String[] appAttrs = {
                            "colorPrimary", "colorSurface", "colorOnSurface",
                            "isMaterial3Theme", "textAppearanceBodyMedium"
                        };
                        for(String attrName : appAttrs) {
                            int attrId = apk.resources.getIdentifier(attrName, "attr");
                            if(attrId != 0) {
                                printThemeAttr(theme, rr, ResourceNamespace.RES_AUTO, attrId, attrName);
                            } else {
                                System.out.println("  " + attrName + " -> not present in APK");
                            }
                        }
                    });
                } finally {
                    session.dispose();
                }
            }
            return;
        }

        if("render".equals(cmd) && args.length >= 6) {
            int layoutId = Integer.decode(args[3]);
            int themeId = Integer.decode(args[4]);
            File outPng = new File(args[5]);
            int w = args.length > 6 ? Integer.parseInt(args[6]) : 412;
            int h = args.length > 7 ? Integer.parseInt(args[7]) : 863;
            BufferedImage img = renderLayout(runtimeDir, androidJar, apkFile, layoutId, themeId, w, h, 1.0f, null);
            ImageIO.write(img, "PNG", outPng);
            System.out.println("Rendered via layoutlib Skia: " + outPng.getAbsolutePath()
                + " (" + img.getWidth() + "x" + img.getHeight() + ")");
            return;
        }
        System.exit(1);
    }

    private static void printThemeAttr(Resources.Theme theme, RenderResources rr,
            ResourceNamespace ns, int attrId, String name) {
        TypedValue tv = new TypedValue();
        boolean ok = theme.resolveAttribute(attrId, tv, true);
        ResourceValue direct = rr.findItemInTheme(ResourceReference.attr(ns, name));
        ResourceValue resolved = direct != null ? rr.resolveResValue(direct) : null;
        String resolvedDesc = "null";
        if(resolved instanceof StyleResourceValue) {
            resolvedDesc = "@style/" + resolved.getName();
        } else if(resolved != null) {
            resolvedDesc = resolved.getValue();
        }
        System.out.println("  " + name + " (0x" + Integer.toHexString(attrId) + "): "
            + "Theme.resolve=" + ok
            + " type=0x" + Integer.toHexString(tv.type)
            + " data=0x" + Integer.toHexString(tv.data)
            + (tv.resourceId != 0 ? " resId=0x" + Integer.toHexString(tv.resourceId) : "")
            + (tv.string != null ? " str=\"" + tv.string + "\"" : "")
            + " | RenderRes=" + resolvedDesc);
    }
}
