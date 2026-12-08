package mapk.layoutlib;

import mapk.Main;
import mapk.runtime.AppInstaller;
import java.io.File;

public final class LayoutlibMain {
    private LayoutlibMain() {
    }

    public static void main(String[] args) throws Exception {
        if(args.length < 1) {
            printUsage();
            System.exit(1);
        }
        String cmd = args[0];
        //apply --sdk and --media-dir before Android runtime classes load
        applyCliProperties(args);

        switch(cmd) {
            case "inspect": {
                requireArg(args, 2, "inspect <file.apk>");
                Main.inspect(new File(args[1]));
                break;
            }
            case "install": {
                requireArg(args, 2, "install <file.apk> [--applications | --out <dir>]");
                String outDir = parseStringFlag(args, "--out");
                if(outDir != null) {
                    AppInstaller.install(new File(args[1]), resolveProjectRoot(), new File(outDir));
                } else {
                    boolean toApps = hasFlag(args, "--applications");
                    AppInstaller.install(new File(args[1]), resolveProjectRoot(), toApps);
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
            case "run": {
                requireArg(args, 2, "run <file.apk> [--size WxH] [--density F] [--sdk N]");
                File apkFile = new File(args[1]);
                File projectRoot = resolveProjectRoot();
                File runtimeDir = new File(projectRoot, "libs/layoutlib/runtime");
                File androidJar = LayoutlibEngine.resolveDefaultAndroidJar();
                int[] wh = parseSizeFlag(args, -1, -1);
                float density = parseFloatFlag(args, "--density", 1.0f);
                LayoutlibRuntime.runWithSplash(apkFile, runtimeDir, androidJar, wh[0], wh[1], density);
                break;
            }
            case "verify": {
                requireArg(args, 2, "verify <file.apk> [--sdk N]");
                File apkFile = new File(args[1]);
                File projectRoot = resolveProjectRoot();
                File runtimeDir = new File(projectRoot, "libs/layoutlib/runtime");
                File androidJar = LayoutlibEngine.resolveDefaultAndroidJar();
                System.setProperty("java.awt.headless", "true");
                try {
                    LayoutlibRuntime rt = LayoutlibRuntime.create(
                        apkFile, runtimeDir, androidJar, 412, 863, 1.0f);
                    rt.runVerify();
                } catch(Throwable t) {
                    t.printStackTrace(System.err);
                    System.exit(1);
                }
                System.exit(0);
                break;
            }
            case "screenshot": {
                requireArg(args, 3, "screenshot <file.apk> <out.png> [--size WxH] [--density F] [--wait MS] [--sdk N]");
                File apkFile = new File(args[1]);
                File outPng = new File(args[2]);
                File projectRoot = resolveProjectRoot();
                File runtimeDir = new File(projectRoot, "libs/layoutlib/runtime");
                File androidJar = LayoutlibEngine.resolveDefaultAndroidJar();
                int[] wh = parseSizeFlag(args, 412, 863);
                float density = parseFloatFlag(args, "--density", 1.0f);
                long waitMs = parseLongFlag(args, "--wait", 0L);
                System.setProperty("java.awt.headless", "true");
                try {
                    LayoutlibRuntime rt = LayoutlibRuntime.create(
                        apkFile, runtimeDir, androidJar, wh[0], wh[1], density);
                    rt.renderScreenshot(outPng, wh[0], wh[1], waitMs);
                } catch(Throwable t) {
                    t.printStackTrace(System.err);
                    System.exit(1);
                }
                System.exit(0);
                break;
            }
            case "interact": {
                requireArg(args, 2, "interact <file.apk> [--size WxH] [--density F] [--sdk N] --steps \"step;...\"");
                File apkFile = new File(args[1]);
                File projectRoot = resolveProjectRoot();
                File runtimeDir = new File(projectRoot, "libs/layoutlib/runtime");
                File androidJar = LayoutlibEngine.resolveDefaultAndroidJar();
                int[] wh = parseSizeFlag(args, 412, 863);
                float density = parseFloatFlag(args, "--density", 1.0f);
                String stepsRaw = parseStringFlag(args, "--steps");
                if(stepsRaw == null || stepsRaw.isEmpty()) {
                    System.err.println("Missing --steps for interact");
                    System.exit(1);
                }
                System.setProperty("java.awt.headless", "true");
                try {
                    LayoutlibRuntime rt = LayoutlibRuntime.create(
                        apkFile, runtimeDir, androidJar, wh[0], wh[1], density);
                    rt.runInteractions(stepsRaw);
                } catch(Throwable t) {
                    t.printStackTrace(System.err);
                    System.exit(1);
                }
                System.exit(0);
                break;
            }
            case "bench": {
                requireArg(args, 2, "bench <file.apk> [--size WxH] [--scenarios csv] [--duration MS] [--json out.json]");
                try {
                    LayoutlibBench.run(args, resolveProjectRoot());
                } catch(Throwable t) {
                    t.printStackTrace(System.err);
                    System.exit(1);
                }
                System.exit(0);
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
            } else if("--media-dir".equals(arg) && i + 1 < args.length) {
                System.setProperty("mapk.media.dir", args[++i]);
            } else if("--theme".equals(arg) && i + 1 < args.length) {
                System.setProperty("mapk.theme", args[++i]);
            } else if("--dark".equals(arg)) {
                System.setProperty("mapk.theme", "dark");
            } else if("--light".equals(arg)) {
                System.setProperty("mapk.theme", "light");
            } else if("--perf".equals(arg)) {
                System.setProperty("mapk.perf", "true");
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

    private static float parseFloatFlag(String[] args, String flag, float defVal) {
        String raw = parseStringFlag(args, flag);
        if(raw != null && !raw.isEmpty()) {
            return Float.parseFloat(raw);
        }
        return defVal;
    }

    private static long parseLongFlag(String[] args, String flag, long defVal) {
        String raw = parseStringFlag(args, flag);
        if(raw != null && !raw.isEmpty()) {
            return Long.parseLong(raw);
        }
        return defVal;
    }

    public static File resolveProjectRoot() {
        try {
            File loc = new File(LayoutlibMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            //loc is <root>/build/layoutlib-classes or <root>/build/classes
            File buildDir = loc.getParentFile();
            if(buildDir != null && "build".equals(buildDir.getName())) {
                File root = buildDir.getParentFile();
                if(root != null && new File(root, "libs/layoutlib/runtime").isDirectory()) {
                    return root;
                }
            }
        } catch(Exception ignored) {
        }
        File cwd = new File(System.getProperty("user.dir"));
        if(new File(cwd, "libs/layoutlib/runtime").isDirectory()) {
            return cwd;
        }
        return cwd;
    }

    private static void requireArg(String[] args, int min, String usage) {
        if(args.length < min) {
            System.err.println("Usage: mapk " + usage);
            System.exit(1);
        }
    }

    private static void printUsage() {
        System.out.println("Usage: mapk [--legacy] <command> [args]");
        System.out.println("  inspect <file.apk>                         Inspect manifest, resources, and native libs");
        System.out.println("  run <file.apk> [--size WxH] [--sdk N] [--theme system|light|dark] [--perf]");
        System.out.println("  screenshot <file.apk> <out.png> [options]  Render launcher screen offscreen to PNG");
        System.out.println("  interact <file.apk> --steps <steps>        Run scripted touch/scroll/key/resize steps");
        System.out.println("  bench <file.apk> [options]                 Run headless frame & input performance suite");
        System.out.println("  install <file.apk> [--applications | --out <dir>]  Create a macOS .app bundle");
        System.out.println("  setup [--out <dir>]                        Install mAPK.app and register .apk handler");
        System.out.println("  list                                       List installed APKs");
        System.out.println("  verify <file.apk> [--sdk N]                Headless smoke test of APK boot and views");
        System.out.println("  --legacy                                   Use legacy pure-Java Swing runtime");
    }
}
