package mapk.apk;

import com.googlecode.d2j.dex.BaseDexExceptionHandler;
import com.googlecode.d2j.dex.Dex2jar;
import com.googlecode.d2j.node.DexClassNode;
import com.googlecode.d2j.node.DexFileNode;
import com.googlecode.d2j.reader.BaseDexFileReader;
import com.googlecode.d2j.reader.DexFileReader;
import com.googlecode.d2j.visitors.DexFileVisitor;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

public final class DexTranslator {
    private DexTranslator() {
    }

    public static File translateToJar(ApkPackage apk) throws IOException {
        if(apk.dexEntries.size() < 1) {
            throw new IOException("No classes*.dex entries found in APK");
        }
        String hash = sha256Hex(apk.apkFile);
        File cacheDir = new File(System.getProperty("user.home"), ".mapk/cache/v12/" + hash);
        if(!cacheDir.exists() && !cacheDir.mkdirs()) {
            throw new IOException("Failed to create cache directory: " + cacheDir);
        }
        File mergedJar = new File(cacheDir, "classes-v2.jar");
        if(mergedJar.isFile() && mergedJar.length() > 0) {
            return mergedJar;
        }

        DexFileNode mergedDex = new DexFileNode();
        int dexVersion = 0;
        for(String dexName : apk.dexEntries) {
            byte[] dexBytes = apk.readEntry(dexName);
            if(dexBytes == null) {
                continue;
            }
            DexFileReader reader = new DexFileReader(dexBytes);
            if(dexVersion == 0) {
                dexVersion = reader.getDexVersion();
            }
            reader.accept(mergedDex, 32);
        }

        R8ConstructorFixer.repair(mergedDex);

        int finalDexVersion = dexVersion;
        BaseDexFileReader mergedReader = new BaseDexFileReader() {
            @Override
            public int getDexVersion() {
                return finalDexVersion;
            }

            @Override
            public void accept(DexFileVisitor dv) {
                mergedDex.accept(dv);
            }

            @Override
            public List<String> getClassNames() {
                List<String> names = new ArrayList<>(mergedDex.clzs.size());
                for(DexClassNode c : mergedDex.clzs) {
                    names.add(c.className);
                }
                return names;
            }

            @Override
            public void accept(DexFileVisitor dv, int config) {
                mergedDex.accept(dv);
            }

            @Override
            public void accept(DexFileVisitor dv, int i, int config) {
                mergedDex.accept(dv);
            }
        };

        Map<String, byte[]> entriesMap = new LinkedHashMap<>();
        Path singleJar = Files.createTempFile(cacheDir.toPath(), "dex-merged-", ".jar");
        try {
            Dex2jar.from(mergedReader)
                .skipDebug(false)
                .skipExceptions(false)
                .withExceptionHandler(new BaseDexExceptionHandler())
                .to(singleJar);
            readJarEntries(singleJar.toFile(), entriesMap);
        } finally {
            Files.deleteIfExists(singleJar);
        }

        Set<String> interfaceNames = collectInterfaceNames(entriesMap);
        Map<String, Boolean> interfaceCache = new HashMap<>();

        File tmpMerged = new File(cacheDir, "classes.jar.tmp");
        try(ZipOutputStream out = new ZipOutputStream(new FileOutputStream(tmpMerged))) {
            for(Map.Entry<String, byte[]> entry : entriesMap.entrySet()) {
                String name = entry.getKey();
                byte[] bytes = entry.getValue();
                if(name.endsWith(".class")) {
                    bytes = recomputeFrames(bytes, entriesMap, interfaceNames, interfaceCache);
                }
                out.putNextEntry(new ZipEntry(name));
                out.write(bytes);
                out.closeEntry();
            }
        }
        if(!tmpMerged.renameTo(mergedJar)) {
            throw new IOException("Failed to finalize translated jar: " + mergedJar);
        }
        return mergedJar;
    }

    private static Set<String> collectInterfaceNames(Map<String, byte[]> jarClasses) {
        Set<String> out = new HashSet<>();
        for(Map.Entry<String, byte[]> entry : jarClasses.entrySet()) {
            String name = entry.getKey();
            if(!name.endsWith(".class")) {
                continue;
            }
            try {
                ClassReader cr = new ClassReader(entry.getValue());
                if((cr.getAccess() & Opcodes.ACC_INTERFACE) != 0) {
                    out.add(cr.getClassName());
                }
            } catch(Throwable ignored) {
            }
        }
        return out;
    }

    private static boolean isInterfaceType(String owner, Map<String, byte[]> jarClasses,
            Set<String> interfaceNames, Map<String, Boolean> cache) {
        if(owner == null) {
            return false;
        }
        if(interfaceNames.contains(owner)) {
            return true;
        }
        if(jarClasses.containsKey(owner + ".class")) {
            return false;
        }
        Boolean cached = cache.get(owner);
        if(cached != null) {
            return cached;
        }
        boolean result = false;
        try {
            result = Class.forName(owner.replace('/', '.'), false, DexTranslator.class.getClassLoader()).isInterface();
        } catch(Throwable ignored) {
        }
        cache.put(owner, result);
        return result;
    }

    private static byte[] recomputeFrames(byte[] rawClass, Map<String, byte[]> jarClasses,
            Set<String> interfaceNames, Map<String, Boolean> interfaceCache) {
        try {
            ClassReader cr = new ClassReader(rawClass);
            Set<String> extraInterfaces = collectExtraInterfaces(cr, jarClasses, interfaceNames, interfaceCache);
            try {
                ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES) {
                    @Override
                    protected String getCommonSuperClass(String type1, String type2) {
                        return resolveCommonSuper(type1, type2, jarClasses);
                    }
                };
                return transformClass(cr, cw, extraInterfaces, jarClasses, interfaceNames, interfaceCache);
            } catch(Throwable t) {
                //retry without COMPUTE_FRAMES so marker unwrapping, modifier sanitization, and hyphen remapping still apply
                ClassWriter fallbackCw = new ClassWriter(0);
                return transformClass(cr, fallbackCw, extraInterfaces, jarClasses, interfaceNames, interfaceCache);
            }
        } catch(Throwable t) {
            return rawClass;
        }
    }

    private static byte[] transformClass(ClassReader cr, ClassWriter cw, Set<String> extraInterfaces,
            Map<String, byte[]> jarClasses, Set<String> interfaceNames, Map<String, Boolean> interfaceCache) {
        ClassVisitor remapperVisitor = new ClassRemapper(cw, new Remapper() {
            @Override
            public String map(String internalName) {
                if(internalName != null && internalName.indexOf('-') > -1) {
                    String candidate = internalName.replace('-', '_');
                    if(jarClasses.containsKey(candidate + ".class")) {
                        return candidate;
                    }
                }
                return internalName;
            }
        });
        ClassVisitor cv = R8ConstructorFixer.unwrapMarkersVisitor(remapperVisitor);
        final boolean isDesugarDateHelper =
            "j$/time/format/DesugarDateTimeTextProviderHelper".equals(cr.getClassName());
        ClassVisitor hook = new ClassVisitor(Opcodes.ASM9, cv) {
            @Override
            public void visit(int version, int access, String name, String signature,
                    String superName, String[] interfaces) {
                String[] updated = interfaces;
                if(!extraInterfaces.isEmpty()) {
                    int baseLen = interfaces != null ? interfaces.length : 0;
                    updated = new String[baseLen + extraInterfaces.size()];
                    if(baseLen > 0) {
                        System.arraycopy(interfaces, 0, updated, 0, baseLen);
                    }
                    int idx = baseLen;
                    for(String iface : extraInterfaces) {
                        updated[idx++] = iface;
                    }
                }
                super.visit(version, sanitizeClassAccess(access, false), name, signature, superName, updated);
            }

            @Override
            public void visitInnerClass(String name, String outerName, String innerName, int access) {
                super.visitInnerClass(name, outerName, innerName, sanitizeClassAccess(access, true));
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                if(mv == null) {
                    return null;
                }
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mName,
                            String mDesc, boolean isInterface) {
                        if(opcode == Opcodes.INVOKESTATIC && "java/lang/System".equals(owner)
                                && ("loadLibrary".equals(mName) || "load".equals(mName))
                                && "(Ljava/lang/String;)V".equals(mDesc)) {
                            super.visitMethodInsn(Opcodes.INVOKESTATIC,
                                "mapk/runtime/NativeLibLoader", mName, mDesc, false);
                            return;
                        }
                        if(opcode == Opcodes.INVOKEVIRTUAL && "java/lang/Runtime".equals(owner)
                                && "loadLibrary".equals(mName) && "(Ljava/lang/String;)V".equals(mDesc)) {
                            super.visitMethodInsn(Opcodes.INVOKESTATIC,
                                "mapk/runtime/NativeLibLoader", "runtimeLoadLibrary",
                                "(Ljava/lang/Runtime;Ljava/lang/String;)V", false);
                            return;
                        }
                        boolean iface = isInterface;
                        if(!iface && (opcode == Opcodes.INVOKESPECIAL || opcode == Opcodes.INVOKESTATIC)
                                && isInterfaceType(owner, jarClasses, interfaceNames, interfaceCache)) {
                            //dex2jar emits Methodref instead of InterfaceMethodref for interface default/static calls
                            iface = true;
                        }
                        super.visitMethodInsn(opcode, owner, mName, mDesc, iface);
                    }

                    @Override
                    public void visitLdcInsn(Object value) {
                        if(isDesugarDateHelper && value instanceof String s
                                && ("cccc".equals(s) || "ccc".equals(s))) {
                            //OpenJDK SimpleDateFormat rejects 'c'; 'E' yields equivalent standalone day names
                            super.visitLdcInsn(s.replace('c', 'E'));
                            return;
                        }
                        super.visitLdcInsn(value);
                    }
                };
            }
        };
        cr.accept(hook, ClassReader.SKIP_FRAMES);
        return cw.toByteArray();
    }

    private static int sanitizeClassAccess(int access, boolean isInnerClass) {
        if((access & Opcodes.ACC_INTERFACE) == 0
                && (access & Opcodes.ACC_ABSTRACT) != 0
                && (access & Opcodes.ACC_FINAL) != 0) {
            access &= ~Opcodes.ACC_FINAL;
        }
        if(!isInnerClass) {
            access &= ~(Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED);
        }
        return access;
    }

    private static Set<String> collectExtraInterfaces(ClassReader cr, Map<String, byte[]> jarClasses,
            Set<String> interfaceNames, Map<String, Boolean> interfaceCache) {
        Set<String> extra = new LinkedHashSet<>();
        String selfName = cr.getClassName();
        cr.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                    String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mName,
                            String mDesc, boolean isInterface) {
                        if(opcode == Opcodes.INVOKESPECIAL && owner != null && !owner.equals(selfName)
                                && isInterfaceType(owner, jarClasses, interfaceNames, interfaceCache)) {
                            extra.add(owner);
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        String[] existing = cr.getInterfaces();
        if(existing != null) {
            for(String iface : existing) {
                extra.remove(iface);
            }
        }
        return extra;
    }

    private static String resolveCommonSuper(String type1, String type2, Map<String, byte[]> jarClasses) {
        if(type1.equals(type2)) {
            return type1;
        }
        Set<String> ancestors1 = collectAncestors(type1, jarClasses);
        String cur = type2;
        while(cur != null) {
            if(ancestors1.contains(cur)) {
                return cur;
            }
            cur = findSuperName(cur, jarClasses);
        }
        return "java/lang/Object";
    }

    private static Set<String> collectAncestors(String internalName, Map<String, byte[]> jarClasses) {
        Set<String> set = new HashSet<>();
        String cur = internalName;
        while(cur != null && set.add(cur)) {
            cur = findSuperName(cur, jarClasses);
        }
        return set;
    }

    private static String findSuperName(String internalName, Map<String, byte[]> jarClasses) {
        if("java/lang/Object".equals(internalName)) {
            return null;
        }
        byte[] bytes = jarClasses.get(internalName + ".class");
        if(bytes != null) {
            ClassReader cr = new ClassReader(bytes);
            if((cr.getAccess() & Opcodes.ACC_INTERFACE) != 0) {
                return "java/lang/Object";
            }
            return cr.getSuperName();
        }
        try {
            Class<?> cls = Class.forName(internalName.replace('/', '.'), false, DexTranslator.class.getClassLoader());
            if(cls.isInterface() || cls.getSuperclass() == null) {
                return "java/lang/Object";
            }
            return cls.getSuperclass().getName().replace('.', '/');
        } catch(Throwable t) {
            return "java/lang/Object";
        }
    }

    private static void readJarEntries(File srcJar, Map<String, byte[]> out) throws IOException {
        try(ZipFile zip = new ZipFile(srcJar)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while(entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if(entry.isDirectory() || out.containsKey(name)) {
                    continue;
                }
                try(InputStream in = zip.getInputStream(entry)) {
                    out.put(name, in.readAllBytes());
                }
            }
        }
    }

    private static String sha256Hex(File file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16384];
            try(InputStream in = new FileInputStream(file)) {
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
        } catch(Exception e) {
            throw new IOException("Failed to hash APK", e);
        }
    }
}
