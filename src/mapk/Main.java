package mapk;

import mapk.apk.ApkPackage;
import mapk.apk.ManifestInfo;
import mapk.runtime.AppIconLoader;
import mapk.runtime.AppInstaller;
import mapk.runtime.AppRuntime;
import java.io.File;

public final class Main {
    public static void main(String[] args) throws Exception {
        if(args.length < 1) {
            printUsage();
            System.exit(1);
        }
        String cmd = args[0];
        applyCliProperties(args);

        switch(cmd) {
            case "inspect": {
                requireArg(args, 2, "inspect <file.apk>");
                inspect(new File(args[1]));
                break;
            }
            case "run": {
                requireArg(args, 2, "run <file.apk> [--sdk N]");
                AppRuntime rt = AppRuntime.create(new File(args[1]), false);
                rt.startGui();
                break;
            }
            case "verify": {
                requireArg(args, 2, "verify <file.apk> [--sdk N]");
                System.setProperty("java.awt.headless", "true");
                AppRuntime rt = AppRuntime.create(new File(args[1]), true);
                rt.runVerify();
                break;
            }
            case "screenshot": {
                requireArg(args, 3, "screenshot <file.apk> <out.png> [--size WxH] [--sdk N]");
                int[] wh = parseSizeFlag(args, 412, 863);
                System.setProperty("java.awt.headless", "true");
                AppRuntime rt = AppRuntime.create(new File(args[1]), true);
                rt.renderScreenshot(new File(args[2]), wh[0], wh[1]);
                break;
            }
            case "install": {
                requireArg(args, 2, "install <file.apk> [--applications | --out <dir>]");
                File projectRoot = resolveProjectRoot();
                String outDir = parseStringFlag(args, "--out");
                if(outDir != null) {
                    AppInstaller.install(new File(args[1]), projectRoot, new File(outDir));
                } else {
                    boolean toApps = hasFlag(args, "--applications");
                    AppInstaller.install(new File(args[1]), projectRoot, toApps);
                }
                break;
            }
            case "setup": {
                System.setProperty("java.awt.headless", "true");
                String outDir = parseStringFlag(args, "--out");
                AppInstaller.installHostApp(resolveProjectRoot(), outDir != null ? new File(outDir) : null);
                break;
            }
            case "list": {
                AppInstaller.listInstalled();
                break;
            }
            default:
                printUsage();
                System.exit(1);
        }
    }

    private static void applyCliProperties(String[] args) {
        for(int i = 0; i < args.length; i++) {
            String arg = args[i];
            if("--sdk".equals(arg) && i + 1 < args.length) {
                System.setProperty("mapk.sdk", args[++i]);
            } else if("--theme".equals(arg) && i + 1 < args.length) {
                System.setProperty("mapk.theme", args[++i]);
            } else if("--dark".equals(arg)) {
                System.setProperty("mapk.theme", "dark");
            } else if("--light".equals(arg)) {
                System.setProperty("mapk.theme", "light");
            }
        }
    }

    private static boolean hasFlag(String[] args, String flag) {
        for(String arg : args) {
            if(flag.equals(arg)) {
                return true;
            }
        }
        return false;
    }

    private static String parseStringFlag(String[] args, String flag) {
        for(int i = 0; i + 1 < args.length; i++) {
            if(flag.equals(args[i])) {
                return args[i + 1];
            }
        }
        return null;
    }

    private static int[] parseSizeFlag(String[] args, int defW, int defH) {
        for(int i = 0; i + 1 < args.length; i++) {
            if("--size".equals(args[i])) {
                String[] parts = args[i + 1].toLowerCase().split("x");
                if(parts.length == 2) {
                    return new int[] {Integer.parseInt(parts[0]), Integer.parseInt(parts[1])};
                }
            }
        }
        return new int[] {defW, defH};
    }

    public static void inspect(File apkFile) throws Exception {
        try(ApkPackage apk = ApkPackage.open(apkFile)) {
            ManifestInfo m = apk.manifest;
            System.out.println("Package:           " + m.packageName);
            System.out.println("Label:             " + m.label);
            String ver = m.versionCode > 0
                ? (m.versionName + " (code " + m.versionCode + ")")
                : m.versionName;
            System.out.println("Version:           " + ver);
            if(m.minSdkVersion > 0 || m.targetSdkVersion > 0) {
                System.out.println("SDK:               min " + m.minSdkVersion + " / target " + m.targetSdkVersion);
            }
            AppIconLoader.LoadedIcon icon = AppIconLoader.loadAppIcon(apk);
            if(icon != null) {
                System.out.println("Icon:              " + icon.sourcePath
                    + " (0x" + Integer.toHexString(icon.resId) + ", "
                    + icon.image.getWidth() + "x" + icon.image.getHeight()
                    + (icon.adaptive ? ", adaptive" : "") + ")");
            } else {
                System.out.println("Icon:              none");
            }
            System.out.println("Theme Res ID:      0x" + Integer.toHexString(m.themeResId));
            System.out.println("Launcher Activity: " + m.launcherActivity);
            System.out.println("Resizable:         " + m.isLauncherResizable());
            if(m.isTvApp) {
                System.out.println("TV / Leanback:     true");
            }
            System.out.println("Activities:        " + m.activities.size());
            for(String a : m.activities) {
                ManifestInfo.ActivityInfo info = m.getActivityInfo(a);
                StringBuilder extra = new StringBuilder();
                if(info != null) {
                    if(info.label != null) {
                        extra.append(" label=\"").append(info.label).append("\"");
                    }
                    if(info.themeResId != 0) {
                        extra.append(" theme=0x").append(Integer.toHexString(info.themeResId));
                    }
                    if(info.resizeableActivity != null) {
                        extra.append(" resizeable=").append(info.resizeableActivity);
                    }
                }
                System.out.println("  - " + a + extra);
            }
            if(m.services.size() > 0) {
                System.out.println("Services:          " + m.services.size());
                for(String s : m.services) {
                    System.out.println("  - " + s);
                }
            }
            if(m.receivers.size() > 0) {
                System.out.println("Receivers:         " + m.receivers.size());
                for(String r : m.receivers) {
                    System.out.println("  - " + r);
                }
            }
            if(m.permissions.size() > 0) {
                System.out.println("Permissions:       " + m.permissions.size());
                for(String p : m.permissions) {
                    System.out.println("  - " + p);
                }
            }
            System.out.println("DEX entries:       " + apk.dexEntries);
            System.out.println("Resources:         " + apk.resources.size() + " entries");
            if(apk.nativeLibs.size() < 1) {
                System.out.println("Native libs:       none (compatible with pure-Java mode)");
            } else {
                int arm64Count = 0;
                for(String lib : apk.nativeLibs) {
                    if(lib.startsWith("lib/arm64-v8a/")) {
                        arm64Count++;
                    }
                }
                String note = arm64Count > 0
                    ? (" (" + arm64Count + " arm64-v8a loadable via ELF bridge)")
                    : " (no arm64-v8a binaries)";
                System.out.println("Native libs:       " + apk.nativeLibs.size() + " .so files" + note);
                for(String lib : apk.nativeLibs) {
                    System.out.println("  - " + lib);
                }
            }
        }
    }

    private static File resolveProjectRoot() {
        try {
            File loc = new File(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            //loc is <root>/build/classes
            File buildDir = loc.getParentFile();
            if(buildDir != null && "build".equals(buildDir.getName())) {
                return buildDir.getParentFile();
            }
        } catch(Exception e) {
            //fallback to cwd
        }
        return new File(System.getProperty("user.dir"));
    }

    private static void requireArg(String[] args, int min, String usage) {
        if(args.length < min) {
            System.err.println("Usage: mapk " + usage);
            System.exit(1);
        }
    }

    private static void printUsage() {
        System.out.println("Usage: mapk <command> [args]");
        System.out.println("  inspect <file.apk>                         Inspect manifest, resources, and native libs");
        System.out.println("  run <file.apk> [--sdk N]                   Launch APK in a native macOS desktop window");
        System.out.println("  screenshot <file.apk> <out.png> [options]  Render launcher screen offscreen to PNG");
        System.out.println("  install <file.apk> [--applications | --out <dir>]  Create a macOS .app bundle");
        System.out.println("  setup [--out <dir>]                        Install mAPK.app and register .apk handler");
        System.out.println("  list                                       List installed APKs");
        System.out.println("  verify <file.apk> [--sdk N]                Headless smoke test of APK boot and views");
    }
}
