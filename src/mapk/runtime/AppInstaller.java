package mapk.runtime;

import mapk.apk.ApkPackage;
import mapk.apk.DexTranslator;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import javax.imageio.ImageIO;

public final class AppInstaller {
    private static final String LSREGISTER_PATH =
        "/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister";

    private AppInstaller() {
    }

    public static File resolveApplicationsDir() {
        File sysApps = new File("/Applications");
        if(sysApps.isDirectory() && sysApps.canWrite()) {
            return sysApps;
        }
        return new File(System.getProperty("user.home"), "Applications");
    }

    public static File resolveInstalledBundle(String packageName, String fallbackLabel) {
        if(packageName != null && !packageName.isEmpty()) {
            File pathFile = new File(System.getProperty("user.home"),
                ".mapk/apps/" + packageName + "/bundle.path");
            if(pathFile.isFile()) {
                try {
                    String raw = Files.readString(pathFile.toPath(), StandardCharsets.UTF_8).trim();
                    if(!raw.isEmpty()) {
                        File bundle = new File(raw);
                        if(bundle.isDirectory()) {
                            return bundle;
                        }
                    }
                } catch(IOException ignored) {
                }
            }
        }
        if(fallbackLabel != null && !fallbackLabel.isEmpty()) {
            File cand = new File(resolveApplicationsDir(), sanitizeName(fallbackLabel) + ".app");
            if(cand.isDirectory()) {
                return cand;
            }
        }
        return null;
    }

    public static File install(File apkFile, File projectRoot, boolean toApplications) throws IOException {
        File targetRoot = toApplications
            ? resolveApplicationsDir()
            : new File(projectRoot, "installed");
        return install(apkFile, projectRoot, targetRoot);
    }

    public static File install(File apkFile, File projectRoot, File targetRoot) throws IOException {
        if(targetRoot == null) {
            targetRoot = resolveApplicationsDir();
        }
        try(ApkPackage apk = ApkPackage.open(apkFile)) {
            if(apk.nativeLibs.size() > 0) {
                System.out.println("Warning: APK contains native .so libraries (" + apk.nativeLibs.size()
                    + " entries) which are not supported in pure-Java mode:");
                for(String lib : apk.nativeLibs) {
                    System.out.println("  - " + lib);
                }
            }

            File classesJar = DexTranslator.translateToJar(apk);
            File appStoreDir = new File(System.getProperty("user.home"), ".mapk/apps/" + apk.manifest.packageName);
            if(!appStoreDir.exists() && !appStoreDir.mkdirs()) {
                throw new IOException("Failed to create app store dir: " + appStoreDir);
            }
            File storedApk = new File(appStoreDir, "app.apk");
            Files.copy(apkFile.toPath(), storedApk.toPath(), StandardCopyOption.REPLACE_EXISTING);

            String safeAppName = sanitizeName(apk.manifest.label);
            if(!targetRoot.exists() && !targetRoot.mkdirs()) {
                throw new IOException("Failed to create bundle root: " + targetRoot);
            }

            File bundleDir = new File(targetRoot, safeAppName + ".app");
            File contentsDir = new File(bundleDir, "Contents");
            File macosDir = new File(contentsDir, "MacOS");
            File resDir = new File(contentsDir, "Resources");
            macosDir.mkdirs();
            resDir.mkdirs();

            AppIconLoader.LoadedIcon loadedIcon = AppIconLoader.loadAppIcon(apk);
            File icnsFile = new File(resDir, "AppIcon.icns");
            boolean hasIcon = loadedIcon != null && AppIconLoader.writeIcns(loadedIcon.image, icnsFile);
            if(!hasIcon && icnsFile.exists()) {
                icnsFile.delete();
            }

            String plist = buildInfoPlist(
                apk.manifest.label,
                apk.manifest.packageName,
                apk.manifest.versionName,
                apk.manifest.versionCode,
                hasIcon,
                projectRoot,
                storedApk
            );
            Files.writeString(new File(contentsDir, "Info.plist").toPath(), plist, StandardCharsets.UTF_8);

            File launchFile = new File(macosDir, "launch");
            File nativeLauncher = new File(projectRoot, "native/mapk-launcher");
            if(nativeLauncher.isFile()) {
                Files.copy(nativeLauncher.toPath(), launchFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } else {
                File launcherBin = new File(projectRoot, "mapk");
                StringBuilder script = new StringBuilder();
                script.append("#!/usr/bin/env bash\n");
                script.append("export MAPK_APP_NAME=").append(quoteBashSingle(apk.manifest.label)).append("\n");
                if(hasIcon) {
                    script.append("APP_RES=\"$(cd \"$(dirname \"$0\")/../Resources\" && pwd)\"\n");
                    script.append("export MAPK_APP_ICON=\"$APP_RES/AppIcon.icns\"\n");
                }
                script.append("exec ").append(quoteBashSingle(launcherBin.getAbsolutePath()))
                    .append(" run ").append(quoteBashSingle(storedApk.getAbsolutePath())).append("\n");
                Files.writeString(launchFile.toPath(), script.toString(), StandardCharsets.UTF_8);
            }
            launchFile.setExecutable(true);
            adHocSignBundle(bundleDir);
            Files.writeString(new File(appStoreDir, "bundle.path").toPath(),
                bundleDir.getAbsolutePath(), StandardCharsets.UTF_8);

            System.out.println("Installed " + apk.manifest.label + " (" + apk.manifest.packageName + ")");
            System.out.println("  Cached classes: " + classesJar.getAbsolutePath());
            System.out.println("  Stored APK:     " + storedApk.getAbsolutePath());
            if(hasIcon) {
                System.out.println("  Icon:           " + loadedIcon.sourcePath
                    + " (" + loadedIcon.image.getWidth() + "x" + loadedIcon.image.getHeight()
                    + (loadedIcon.adaptive ? ", adaptive" : "") + " -> AppIcon.icns)");
            } else {
                System.out.println("  Icon:           none");
            }
            System.out.println("  macOS App:      " + bundleDir.getAbsolutePath());
            return bundleDir;
        }
    }

    public static File installHostApp(File projectRoot, File targetDir) throws IOException {
        File hostBin = new File(projectRoot, "native/mapk-host");
        if(!hostBin.isFile()) {
            throw new IOException("Missing native/mapk-host; run ./build.sh first.");
        }
        File destRoot = targetDir != null ? targetDir : resolveApplicationsDir();
        if(!destRoot.exists() && !destRoot.mkdirs()) {
            throw new IOException("Failed to create target directory: " + destRoot);
        }

        File bundleDir = new File(destRoot, "mAPK.app");
        File contentsDir = new File(bundleDir, "Contents");
        File macosDir = new File(contentsDir, "MacOS");
        File resDir = new File(contentsDir, "Resources");
        macosDir.mkdirs();
        resDir.mkdirs();

        File exeFile = new File(macosDir, "mAPK");
        Files.copy(hostBin.toPath(), exeFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
        exeFile.setExecutable(true);

        File icnsFile = new File(resDir, "AppIcon.icns");
        boolean hasIcon = AppIconLoader.writeIcns(loadHostAppIcon(projectRoot), icnsFile);
        if(!hasIcon && icnsFile.exists()) {
            icnsFile.delete();
        }
        File docIcnsFile = new File(resDir, "ApkDocument.icns");
        BufferedImage docIcon = loadApkDocumentIcon(projectRoot);
        boolean hasDocIcon = docIcon != null && AppIconLoader.writeIcns(docIcon, docIcnsFile);
        if(!hasDocIcon && docIcnsFile.exists()) {
            docIcnsFile.delete();
        }
        File templateSrc = new File(projectRoot, "assets/mapk-logo-template.png");
        if(templateSrc.isFile()) {
            Files.copy(templateSrc.toPath(), new File(resDir, "LogoTemplate.png").toPath(),
                StandardCopyOption.REPLACE_EXISTING);
        }

        File licensesSrc = new File(projectRoot, "build/licenses");
        if(licensesSrc.isDirectory()) {
            copyDirectoryClean(licensesSrc, new File(resDir, "THIRD_PARTY_LICENSES"));
        }
        bundleStandaloneRuntime(projectRoot, new File(resDir, "runtime"));

        String plist = buildHostInfoPlist(projectRoot, hasIcon, hasDocIcon);
        Files.writeString(new File(contentsDir, "Info.plist").toPath(), plist, StandardCharsets.UTF_8);

        adHocSignBundle(bundleDir);
        registerWithLaunchServices(bundleDir);
        System.out.println("Installed mAPK host app (standalone runtime bundled):");
        System.out.println("  macOS App: " + bundleDir.getAbsolutePath());
        return bundleDir;
    }

    private static void bundleStandaloneRuntime(File projectRoot, File runtimeDest) throws IOException {
        deleteTree(runtimeDest);
        runtimeDest.mkdirs();

        File cliSrc = new File(projectRoot, "mapk");
        if(cliSrc.isFile()) {
            File cliDst = new File(runtimeDest, "mapk");
            Files.copy(cliSrc.toPath(), cliDst.toPath(), StandardCopyOption.REPLACE_EXISTING);
            cliDst.setExecutable(true);
        }

        //compiled classes and stubs
        File buildDst = new File(runtimeDest, "build");
        buildDst.mkdirs();
        copyDirectoryClean(new File(projectRoot, "build/classes"), new File(buildDst, "classes"));
        copyDirectoryClean(new File(projectRoot, "build/layoutlib-classes"), new File(buildDst, "layoutlib-classes"));
        copyFileIfPresent(new File(projectRoot, "build/android-stubs.jar"), new File(buildDst, "android-stubs.jar"));

        //native libraries and app launcher
        File nativeDst = new File(runtimeDest, "native");
        nativeDst.mkdirs();
        copyFileIfPresent(new File(projectRoot, "native/libmacbridge.dylib"), new File(nativeDst, "libmacbridge.dylib"));
        copyFileIfPresent(new File(projectRoot, "native/libelfloader.dylib"), new File(nativeDst, "libelfloader.dylib"));
        File launcherDst = new File(nativeDst, "mapk-launcher");
        if(copyFileIfPresent(new File(projectRoot, "native/mapk-launcher"), launcherDst)) {
            launcherDst.setExecutable(true);
        }

        //runtime libs: bundled jlink JRE, AOSP framework resources, dex2jar, sqlite-jdbc, layoutlib
        File libsDst = new File(runtimeDest, "libs");
        libsDst.mkdirs();
        File jreSrc = new File(projectRoot, "libs/jre");
        if(jreSrc.isDirectory()) {
            copyDirectoryClean(jreSrc, new File(libsDst, "jre"));
        }
        copyFileIfPresent(new File(projectRoot, "libs/framework-res.jar"), new File(libsDst, "framework-res.jar"));
        copyFileIfPresent(new File(projectRoot, "libs/sqlite-jdbc.jar"), new File(libsDst, "sqlite-jdbc.jar"));
        copyDirectoryClean(new File(projectRoot, "libs/dex2jar"), new File(libsDst, "dex2jar"));
        copyDirectoryClean(new File(projectRoot, "libs/layoutlib"), new File(libsDst, "layoutlib"));
    }

    private static boolean copyFileIfPresent(File src, File dst) throws IOException {
        if(!src.isFile()) {
            return false;
        }
        dst.getParentFile().mkdirs();
        Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
        return true;
    }

    private static void copyDirectoryClean(File src, File dst) throws IOException {
        if(!src.isDirectory()) {
            return;
        }
        deleteTree(dst);
        dst.getParentFile().mkdirs();
        try {
            //prefer APFS clone copy when source and destination share a volume
            Process cloneProc = new ProcessBuilder("/bin/cp", "-cRp",
                src.getAbsolutePath(), dst.getAbsolutePath()).redirectErrorStream(true).start();
            if(cloneProc.waitFor() == 0) {
                return;
            }
            deleteTree(dst);
            Process copyProc = new ProcessBuilder("/bin/cp", "-Rp",
                src.getAbsolutePath(), dst.getAbsolutePath()).redirectErrorStream(true).start();
            int code = copyProc.waitFor();
            if(code != 0) {
                throw new IOException("cp -Rp failed (" + code + ") copying " + src + " -> " + dst);
            }
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted copying " + src, e);
        }
    }

    private static void deleteTree(File target) throws IOException {
        if(!Files.exists(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        if(Files.isDirectory(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            File[] kids = target.listFiles();
            if(kids != null) {
                for(File k : kids) {
                    deleteTree(k);
                }
            }
        }
        Files.deleteIfExists(target.toPath());
    }

    private static BufferedImage loadApkDocumentIcon(File projectRoot) {
        File iconFile = new File(projectRoot, "assets/apk-file-icon.png");
        if(iconFile.isFile()) {
            try {
                return ImageIO.read(iconFile);
            } catch(IOException ignored) {
            }
        }
        return null;
    }

    private static BufferedImage loadHostAppIcon(File projectRoot) {
        File iconFile = new File(projectRoot, "assets/mapk-icon.png");
        if(iconFile.isFile()) {
            try {
                BufferedImage loaded = ImageIO.read(iconFile);
                if(loaded != null) {
                    return loaded;
                }
            } catch(IOException ignored) {
            }
        }
        return createHostAppIcon();
    }

    private static BufferedImage createHostAppIcon() {
        int size = 512;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        RoundRectangle2D.Float bg = new RoundRectangle2D.Float(28, 28, size - 56, size - 56, 108, 108);
        g.setPaint(new GradientPaint(0, 28, new Color(0x1E, 0x29, 0x3B), 0, size - 28, new Color(0x0F, 0x17, 0x2A)));
        g.fill(bg);
        g.setStroke(new BasicStroke(4f));
        g.setColor(new Color(0x33, 0x41, 0x55));
        g.draw(bg);

        //monochrome dome accent above title
        g.setColor(new Color(0xE6, 0xE8, 0xEC));
        g.fillArc(176, 104, 160, 140, 0, 180);
        g.setStroke(new BasicStroke(10f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(214, 118, 194, 84);
        g.drawLine(298, 118, 318, 84);
        g.setColor(new Color(0x0F, 0x17, 0x2A));
        g.fillOval(222, 138, 14, 14);
        g.fillOval(276, 138, 14, 14);

        g.setFont(new Font("SansSerif", Font.BOLD, 120));
        FontMetrics fm = g.getFontMetrics();
        String label = "mAPK";
        int tx = (size - fm.stringWidth(label)) / 2;
        int ty = 345;
        g.setColor(Color.WHITE);
        g.drawString(label, tx, ty);

        g.setColor(new Color(0xE6, 0xE8, 0xEC, 180));
        g.fillRoundRect(136, 374, 240, 10, 5, 5);
        g.dispose();
        return img;
    }

    private static void registerWithLaunchServices(File bundleDir) {
        File lsregister = new File(LSREGISTER_PATH);
        if(lsregister.isFile()) {
            try {
                new ProcessBuilder(lsregister.getAbsolutePath(), "-u", bundleDir.getAbsolutePath())
                    .redirectErrorStream(true).start().waitFor();
                Process proc = new ProcessBuilder(lsregister.getAbsolutePath(), "-f", bundleDir.getAbsolutePath())
                    .redirectErrorStream(true).start();
                int code = proc.waitFor();
                if(code != 0) {
                    System.out.println("Notice: lsregister returned exit code " + code);
                }
            } catch(Exception e) {
                System.out.println("Notice: lsregister unavailable (" + e.getMessage() + ")");
            }
        }
        try {
            new ProcessBuilder("qlmanage", "-r").redirectErrorStream(true).start().waitFor();
            new ProcessBuilder("qlmanage", "-r", "cache").redirectErrorStream(true).start().waitFor();
        } catch(Exception ignored) {
        }
    }

    private static String buildHostInfoPlist(File projectRoot, boolean hasIcon, boolean hasDocIcon) {
        String iconEntry = hasIcon ? "  <key>CFBundleIconFile</key>\n  <string>AppIcon</string>\n" : "";
        String docIconName = hasDocIcon ? "ApkDocument" : (hasIcon ? "AppIcon" : null);
        String typeIconEntry = docIconName != null
            ? "      <key>CFBundleTypeIconFile</key>\n      <string>" + docIconName + "</string>\n"
            : "";
        String utTypeIconEntry = docIconName != null
            ? "      <key>UTTypeIconFile</key>\n      <string>" + docIconName + "</string>\n"
            : "";
        File bundledJre = new File(projectRoot, "libs/jre");
        boolean standalone = bundledJre.isDirectory() && new File(projectRoot, "libs/framework-res.jar").isFile();
        String fallbackPaths = standalone
            ? ""
            : "  <key>MapkProjectRoot</key>\n"
                + "  <string>" + escapeXml(projectRoot.getAbsolutePath()) + "</string>\n"
                + "  <key>MapkJavaHome</key>\n"
                + "  <string>" + escapeXml(System.getProperty("java.home", "")) + "</string>\n";
        String buildVersion = String.valueOf(System.currentTimeMillis() / 1000L);
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n"
            + "<plist version=\"1.0\">\n"
            + "<dict>\n"
            + "  <key>CFBundleName</key>\n"
            + "  <string>mAPK</string>\n"
            + "  <key>CFBundleDisplayName</key>\n"
            + "  <string>mAPK</string>\n"
            + "  <key>CFBundleIdentifier</key>\n"
            + "  <string>org.mapk.host</string>\n"
            + "  <key>CFBundleShortVersionString</key>\n"
            + "  <string>0.1</string>\n"
            + "  <key>CFBundleVersion</key>\n"
            + "  <string>" + buildVersion + "</string>\n"
            + "  <key>CFBundlePackageType</key>\n"
            + "  <string>APPL</string>\n"
            + "  <key>CFBundleExecutable</key>\n"
            + "  <string>mAPK</string>\n"
            + iconEntry
            + "  <key>NSHighResolutionCapable</key>\n"
            + "  <true/>\n"
            + fallbackPaths
            + "  <key>CFBundleDocumentTypes</key>\n"
            + "  <array>\n"
            + "    <dict>\n"
            + "      <key>CFBundleTypeName</key>\n"
            + "      <string>Android Package</string>\n"
            + "      <key>CFBundleTypeRole</key>\n"
            + "      <string>Viewer</string>\n"
            + "      <key>LSHandlerRank</key>\n"
            + "      <string>Owner</string>\n"
            + "      <key>CFBundleTypeExtensions</key>\n"
            + "      <array>\n"
            + "        <string>apk</string>\n"
            + "      </array>\n"
            + "      <key>LSItemContentTypes</key>\n"
            + "      <array>\n"
            + "        <string>com.android.package-archive</string>\n"
            + "      </array>\n"
            + typeIconEntry
            + "    </dict>\n"
            + "  </array>\n"
            + "  <key>UTImportedTypeDeclarations</key>\n"
            + "  <array>\n"
            + "    <dict>\n"
            + "      <key>UTTypeIdentifier</key>\n"
            + "      <string>com.android.package-archive</string>\n"
            + "      <key>UTTypeDescription</key>\n"
            + "      <string>Android Package</string>\n"
            + utTypeIconEntry
            + "      <key>UTTypeConformsTo</key>\n"
            + "      <array>\n"
            + "        <string>public.data</string>\n"
            + "        <string>public.zip-archive</string>\n"
            + "      </array>\n"
            + "      <key>UTTypeTagSpecification</key>\n"
            + "      <dict>\n"
            + "        <key>public.filename-extension</key>\n"
            + "        <array>\n"
            + "          <string>apk</string>\n"
            + "        </array>\n"
            + "        <key>public.mime-type</key>\n"
            + "        <array>\n"
            + "          <string>application/vnd.android.package-archive</string>\n"
            + "        </array>\n"
            + "      </dict>\n"
            + "    </dict>\n"
            + "  </array>\n"
            + "</dict>\n"
            + "</plist>\n";
    }

    public static void listInstalled() throws IOException {
        File appsRoot = new File(System.getProperty("user.home"), ".mapk/apps");
        if(!appsRoot.isDirectory()) {
            System.out.println("No apps installed yet.");
            return;
        }
        File[] dirs = appsRoot.listFiles(File::isDirectory);
        if(dirs == null || dirs.length < 1) {
            System.out.println("No apps installed yet.");
            return;
        }
        for(File dir : dirs) {
            File apkFile = new File(dir, "app.apk");
            if(!apkFile.isFile()) {
                continue;
            }
            try(ApkPackage apk = ApkPackage.open(apkFile)) {
                System.out.println(apk.manifest.label + " (" + apk.manifest.packageName + " v" + apk.manifest.versionName + ")");
            } catch(Exception e) {
                System.out.println(dir.getName() + " (unreadable APK)");
            }
        }
    }

    private static String sanitizeName(String raw) {
        if(raw == null || raw.isBlank()) {
            return "DroidApp";
        }
        String cleaned = raw.replaceAll("[^\\p{L}\\p{N}\\p{M} ._-]", "").trim();
        return cleaned.isEmpty() ? "DroidApp" : cleaned;
    }

    private static String quoteBashSingle(String val) {
        String s = val != null ? val : "";
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static void adHocSignBundle(File bundleDir) {
        try {
            Process proc = new ProcessBuilder("codesign", "--force", "--deep", "--sign", "-",
                bundleDir.getAbsolutePath()).redirectErrorStream(true).start();
            int code = proc.waitFor();
            if(code != 0) {
                System.out.println("Notice: codesign returned exit code " + code + " for " + bundleDir.getName());
            }
        } catch(Exception e) {
            System.out.println("Notice: codesign unavailable (" + e.getMessage() + ")");
        }
    }

    private static String buildInfoPlist(String name, String pkg, String versionName, int versionCode,
            boolean hasIcon, File projectRoot, File storedApk) {
        String iconEntry = hasIcon ? "  <key>CFBundleIconFile</key>\n  <string>AppIcon</string>\n" : "";
        String bundleVersion = versionCode > 0 ? String.valueOf(versionCode) : versionName;
        String safeLabel = escapeXml(name);
        File bundledJre = new File(projectRoot, "libs/jre");
        String resolvedJava = bundledJre.isDirectory()
            ? bundledJre.getAbsolutePath()
            : System.getProperty("java.home", "");
        String javaHome = escapeXml(resolvedJava);
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n"
            + "<plist version=\"1.0\">\n"
            + "<dict>\n"
            + "  <key>CFBundleName</key>\n"
            + "  <string>" + safeLabel + "</string>\n"
            + "  <key>CFBundleDisplayName</key>\n"
            + "  <string>" + safeLabel + "</string>\n"
            + "  <key>CFBundleIdentifier</key>\n"
            + "  <string>org.mapk.app." + escapeXml(pkg) + "</string>\n"
            + "  <key>CFBundleShortVersionString</key>\n"
            + "  <string>" + escapeXml(versionName) + "</string>\n"
            + "  <key>CFBundleVersion</key>\n"
            + "  <string>" + escapeXml(bundleVersion) + "</string>\n"
            + "  <key>CFBundlePackageType</key>\n"
            + "  <string>APPL</string>\n"
            + "  <key>CFBundleExecutable</key>\n"
            + "  <string>launch</string>\n"
            + iconEntry
            + "  <key>NSHighResolutionCapable</key>\n"
            + "  <true/>\n"
            + "  <key>MapkProjectRoot</key>\n"
            + "  <string>" + escapeXml(projectRoot.getAbsolutePath()) + "</string>\n"
            + "  <key>MapkApkPath</key>\n"
            + "  <string>" + escapeXml(storedApk.getAbsolutePath()) + "</string>\n"
            + "  <key>MapkJavaHome</key>\n"
            + "  <string>" + javaHome + "</string>\n"
            + "  <key>NSCameraUsageDescription</key>\n"
            + "  <string>" + safeLabel + " requests access to the camera.</string>\n"
            + "  <key>NSMicrophoneUsageDescription</key>\n"
            + "  <string>" + safeLabel + " requests access to the microphone.</string>\n"
            + "  <key>NSLocationWhenInUseUsageDescription</key>\n"
            + "  <string>" + safeLabel + " requests access to your location.</string>\n"
            + "  <key>NSLocationUsageDescription</key>\n"
            + "  <string>" + safeLabel + " requests access to your location.</string>\n"
            + "  <key>NSLocationAlwaysAndWhenInUseUsageDescription</key>\n"
            + "  <string>" + safeLabel + " requests access to your location.</string>\n"
            + "  <key>NSContactsUsageDescription</key>\n"
            + "  <string>" + safeLabel + " requests access to your contacts.</string>\n"
            + "  <key>NSCalendarsUsageDescription</key>\n"
            + "  <string>" + safeLabel + " requests access to your calendar.</string>\n"
            + "  <key>NSCalendarsFullAccessUsageDescription</key>\n"
            + "  <string>" + safeLabel + " requests access to your calendar.</string>\n"
            + "  <key>NSPhotoLibraryUsageDescription</key>\n"
            + "  <string>" + safeLabel + " requests access to your photo library.</string>\n"
            + "  <key>NSPhotoLibraryAddUsageDescription</key>\n"
            + "  <string>" + safeLabel + " requests permission to save photos.</string>\n"
            + "  <key>NSBluetoothAlwaysUsageDescription</key>\n"
            + "  <string>" + safeLabel + " requests access to Bluetooth.</string>\n"
            + "  <key>NSAppleMusicUsageDescription</key>\n"
            + "  <string>" + safeLabel + " requests access to your media and Apple Music library.</string>\n"
            + "</dict>\n"
            + "</plist>\n";
    }

    private static String escapeXml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
