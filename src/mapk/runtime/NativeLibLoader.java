package mapk.runtime;

import mapk.apk.ApkPackage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class NativeLibLoader {
    private static final boolean bridgeAvailable;
    private static File activeLibsDir;
    private static ClassLoader activeClassLoader;
    private static final Set<String> loadedInProcess = new HashSet<>();
    private static final Set<String> loadingInProcess = new HashSet<>();

    static {
        boolean loaded = false;
        try {
            System.loadLibrary("elfloader");
            loaded = true;
        } catch(Throwable t) {
            System.err.println("[mapk-elf] Native ELF bridge unavailable: " + t.getMessage());
        }
        bridgeAvailable = loaded;
    }

    private NativeLibLoader() {
    }

    public static synchronized void configure(ApkPackage apk, ClassLoader appClassLoader) {
        activeClassLoader = appClassLoader;
        activeLibsDir = null;
        if(apk == null || !bridgeAvailable) {
            return;
        }
        List<String> arm64Libs = new ArrayList<>();
        for(String entry : apk.nativeLibs) {
            if(entry.startsWith("lib/arm64-v8a/") && entry.endsWith(".so")) {
                arm64Libs.add(entry);
            }
        }
        if(arm64Libs.isEmpty()) {
            return;
        }
        try {
            String hash = sha256Hex(apk.apkFile);
            File libsDir = new File(System.getProperty("user.home"), ".mapk/cache/" + hash + "/libs");
            if(!libsDir.exists() && !libsDir.mkdirs()) {
                return;
            }
            for(String entry : arm64Libs) {
                String name = entry.substring("lib/arm64-v8a/".length());
                if(name.contains("/")) {
                    continue;
                }
                File out = new File(libsDir, name);
                byte[] bytes = apk.readEntry(entry);
                if(bytes == null) {
                    continue;
                }
                if(!out.isFile() || out.length() != bytes.length) {
                    Files.write(out.toPath(), bytes);
                }
            }
            activeLibsDir = libsDir;
        } catch(Exception e) {
            System.err.println("[mapk-elf] Failed to extract arm64-v8a libs: " + e.getMessage());
        }
    }

    public static synchronized void loadLibrary(String libName) {
        if(libName == null || libName.isEmpty()) {
            throw new UnsatisfiedLinkError("Empty library name");
        }
        if(activeLibsDir != null && bridgeAvailable) {
            File soFile = new File(activeLibsDir, "lib" + libName + ".so");
            if(soFile.isFile()) {
                loadElfAndBind(soFile);
                return;
            }
        }
        System.loadLibrary(libName);
    }

    public static synchronized void load(String filename) {
        if(filename == null || filename.isEmpty()) {
            throw new UnsatisfiedLinkError("Empty library path");
        }
        File file = new File(filename);
        if(file.isFile() && bridgeAvailable && filename.endsWith(".so")) {
            loadElfAndBind(file);
            return;
        }
        System.load(filename);
    }

    public static void runtimeLoadLibrary(Runtime runtime, String libName) {
        loadLibrary(libName);
    }

    private static void loadElfAndBind(File soFile) {
        String key = soFile.getAbsolutePath();
        if(loadedInProcess.contains(key) || loadingInProcess.contains(key)) {
            return;
        }
        loadingInProcess.add(key);
        try {
            String searchDir = activeLibsDir != null ? activeLibsDir.getAbsolutePath() : soFile.getParent();
            ClassLoader cl = activeClassLoader != null ? activeClassLoader : NativeLibLoader.class.getClassLoader();
            long handle = nativeLoadElf(key, searchDir, cl);
            if(handle == 0) {
                throw new UnsatisfiedLinkError("Failed to load ELF: " + key);
            }
            loadedInProcess.add(key);

            String[] exports = nativeListJavaExports(handle);
            if(exports == null || exports.length < 1) {
                return;
            }
            for(String item : exports) {
                int eq = item.lastIndexOf('=');
                if(eq <= 0 || eq + 1 >= item.length()) {
                    continue;
                }
                String symName = item.substring(0, eq);
                long fnPtr = Long.parseUnsignedLong(item.substring(eq + 1), 16);
                bindJavaExport(cl, symName, fnPtr);
            }
        } finally {
            loadingInProcess.remove(key);
        }
    }

    private static void bindJavaExport(ClassLoader cl, String symName, long fnPtr) {
        if(!symName.startsWith("Java_")) {
            return;
        }
        String body = symName.substring(5);
        int overloadIdx = findOverloadSeparator(body);
        String namePart = overloadIdx > -1 ? body.substring(0, overloadIdx) : body;
        String mangledParams = overloadIdx > -1 ? body.substring(overloadIdx + 2) : null;
        String expectedParamsSig = mangledParams != null ? "(" + unmangleToken(mangledParams, true) + ")" : null;

        List<String> segments = splitJniSegments(namePart);
        if(segments.size() < 2) {
            return;
        }
        for(int split = segments.size() - 1; split >= 1; split--) {
            StringBuilder clsSb = new StringBuilder();
            for(int i = 0; i < split; i++) {
                if(i > 0) {
                    clsSb.append('.');
                }
                clsSb.append(segments.get(i));
            }
            StringBuilder methodSb = new StringBuilder();
            for(int i = split; i < segments.size(); i++) {
                if(i > split) {
                    methodSb.append('_');
                }
                methodSb.append(segments.get(i));
            }
            String clsName = clsSb.toString();
            String methodName = methodSb.toString();
            try {
                Class<?> cls = Class.forName(clsName, false, cl);
                for(Method m : cls.getDeclaredMethods()) {
                    if(!Modifier.isNative(m.getModifiers()) || !m.getName().equals(methodName)) {
                        continue;
                    }
                    String jniSig = buildJniSignature(m);
                    if(expectedParamsSig != null && !jniSig.startsWith(expectedParamsSig)) {
                        continue;
                    }
                    nativeRegisterNative(cls, methodName, jniSig, fnPtr);
                }
                return;
            } catch(ClassNotFoundException ignored) {
                //try earlier split if class/method contained literal underscores
            } catch(Throwable t) {
                //ignore non-bindable class
                return;
            }
        }
    }

    private static int findOverloadSeparator(String s) {
        for(int i = 0; i + 1 < s.length(); i++) {
            if(s.charAt(i) == '_') {
                char next = s.charAt(i + 1);
                if(next == '_') {
                    return i;
                }
                if(next == '1' || next == '2' || next == '3') {
                    i++;
                } else if(next == '0' && i + 5 < s.length()) {
                    i += 5;
                }
            }
        }
        return -1;
    }

    private static List<String> splitJniSegments(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for(int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if(c != '_') {
                cur.append(c);
                continue;
            }
            if(i + 1 < s.length()) {
                char n = s.charAt(i + 1);
                if(n == '1') {
                    cur.append('_');
                    i++;
                    continue;
                }
                if(n == '2') {
                    cur.append(';');
                    i++;
                    continue;
                }
                if(n == '3') {
                    cur.append('[');
                    i++;
                    continue;
                }
                if(n == '0' && i + 5 < s.length()) {
                    String hex = s.substring(i + 2, i + 6);
                    try {
                        cur.append((char) Integer.parseInt(hex, 16));
                        i += 5;
                        continue;
                    } catch(NumberFormatException ignored) {
                        //treat as separator
                    }
                }
            }
            out.add(cur.toString());
            cur.setLength(0);
        }
        out.add(cur.toString());
        return out;
    }

    private static String unmangleToken(String s, boolean slashForUnderscore) {
        StringBuilder out = new StringBuilder();
        for(int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if(c != '_') {
                out.append(c);
                continue;
            }
            if(i + 1 < s.length()) {
                char n = s.charAt(i + 1);
                if(n == '1') {
                    out.append('_');
                    i++;
                    continue;
                }
                if(n == '2') {
                    out.append(';');
                    i++;
                    continue;
                }
                if(n == '3') {
                    out.append('[');
                    i++;
                    continue;
                }
                if(n == '0' && i + 5 < s.length()) {
                    String hex = s.substring(i + 2, i + 6);
                    try {
                        out.append((char) Integer.parseInt(hex, 16));
                        i += 5;
                        continue;
                    } catch(NumberFormatException ignored) {
                        //fall through
                    }
                }
            }
            out.append(slashForUnderscore ? '/' : '_');
        }
        return out.toString();
    }

    private static String buildJniSignature(Method m) {
        StringBuilder sb = new StringBuilder();
        sb.append('(');
        for(Class<?> p : m.getParameterTypes()) {
            appendTypeDescriptor(sb, p);
        }
        sb.append(')');
        appendTypeDescriptor(sb, m.getReturnType());
        return sb.toString();
    }

    private static void appendTypeDescriptor(StringBuilder sb, Class<?> cls) {
        if(cls == void.class) {
            sb.append('V');
        } else if(cls == boolean.class) {
            sb.append('Z');
        } else if(cls == byte.class) {
            sb.append('B');
        } else if(cls == char.class) {
            sb.append('C');
        } else if(cls == short.class) {
            sb.append('S');
        } else if(cls == int.class) {
            sb.append('I');
        } else if(cls == long.class) {
            sb.append('J');
        } else if(cls == float.class) {
            sb.append('F');
        } else if(cls == double.class) {
            sb.append('D');
        } else if(cls.isArray()) {
            sb.append('[');
            appendTypeDescriptor(sb, cls.getComponentType());
        } else {
            sb.append('L').append(cls.getName().replace('.', '/')).append(';');
        }
    }

    private static String sha256Hex(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[16384];
        try(InputStream in = Files.newInputStream(file.toPath())) {
            int n;
            while((n = in.read(buf)) > -1) {
                md.update(buf, 0, n);
            }
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for(byte b : digest) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        return sb.toString();
    }

    private static native long nativeLoadElf(String soPath, String searchDir, ClassLoader appClassLoader);
    private static native String[] nativeListJavaExports(long handle);
    private static native boolean nativeRegisterNative(Class<?> targetCls, String methodName, String jniSig, long fnPtr);
}
