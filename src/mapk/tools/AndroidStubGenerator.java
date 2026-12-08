package mapk.tools;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InnerClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

public final class AndroidStubGenerator {
    private AndroidStubGenerator() {
    }

    public static void main(String[] args) throws Exception {
        if(args.length < 1) {
            printUsage();
            System.exit(1);
        }
        if("--generate".equals(args[0]) && args.length == 3) {
            generateRawStubs(new File(args[1]), new File(args[2]));
            return;
        }
        if("--finalize".equals(args[0]) && args.length == 4) {
            finalizeStubs(new File(args[1]), new File(args[2]), new File(args[3]));
            return;
        }
        if("--extract-resources".equals(args[0]) && args.length == 3) {
            extractFrameworkResources(new File(args[1]), new File(args[2]));
            return;
        }
        printUsage();
        System.exit(1);
    }

    private static void printUsage() {
        System.err.println("Usage:");
        System.err.println("  AndroidStubGenerator --generate <android.jar> <out-raw-stubs.jar>");
        System.err.println("  AndroidStubGenerator --finalize <raw-stubs.jar> <classes-dir> <out-stubs.jar>");
        System.err.println("  AndroidStubGenerator --extract-resources <android-all.jar> <out-framework-res.jar>");
    }

    private static void extractFrameworkResources(File srcJar, File outJar) throws IOException {
        ensureParentDir(outJar);
        int count = 0;
        boolean hasArsc = false;
        try(JarFile jar = new JarFile(srcJar);
                JarOutputStream out = new JarOutputStream(new FileOutputStream(outJar))) {
            Enumeration<JarEntry> entries = jar.entries();
            while(entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if(entry.isDirectory()) {
                    continue;
                }
                if(!"resources.arsc".equals(name) && !"AndroidManifest.xml".equals(name)
                        && !name.startsWith("res/")) {
                    continue;
                }
                if("resources.arsc".equals(name)) {
                    hasArsc = true;
                }
                JarEntry outEntry = new JarEntry(name);
                out.putNextEntry(outEntry);
                try(InputStream in = jar.getInputStream(entry)) {
                    in.transferTo(out);
                }
                out.closeEntry();
                count++;
            }
        }
        if(!hasArsc) {
            throw new IOException("Source jar did not contain resources.arsc: " + srcJar);
        }
        System.out.println("Extracted " + count + " Android framework resource entries -> " + outJar.getPath());
    }

    private static void generateRawStubs(File androidJar, File outJar) throws IOException {
        ensureParentDir(outJar);
        Map<String, List<String>> ctorDescs = new HashMap<>();
        List<String> targetEntries = new ArrayList<>();
        try(JarFile jar = new JarFile(androidJar)) {
            Enumeration<JarEntry> entries = jar.entries();
            while(entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if(entry.isDirectory() || !isTargetClass(name)) {
                    continue;
                }
                byte[] bytes = readAll(jar.getInputStream(entry));
                ClassNode cn = new ClassNode();
                new ClassReader(bytes).accept(cn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
                if((cn.access & Opcodes.ACC_SYNTHETIC) != 0) {
                    continue;
                }
                List<String> descs = new ArrayList<>();
                for(MethodNode mn : cn.methods) {
                    if("<init>".equals(mn.name) && (mn.access & Opcodes.ACC_PRIVATE) == 0) {
                        descs.add(mn.desc);
                    }
                }
                ctorDescs.put(cn.name, descs);
                targetEntries.add(name);
            }
        }

        int count = 0;
        try(JarFile jar = new JarFile(androidJar);
                JarOutputStream out = new JarOutputStream(new FileOutputStream(outJar))) {
            for(String name : targetEntries) {
                JarEntry entry = jar.getJarEntry(name);
                if(entry == null) {
                    continue;
                }
                byte[] bytes = readAll(jar.getInputStream(entry));
                byte[] sanitized = sanitizeStubClass(bytes, ctorDescs);
                out.putNextEntry(new JarEntry(name));
                out.write(sanitized);
                out.closeEntry();
                count++;
            }
        }
        System.out.println("Generated " + count + " sanitized Android SDK stub classes.");
    }

    private static void finalizeStubs(File rawStubsJar, File classesDir, File outJar) throws IOException {
        ensureParentDir(outJar);
        Map<String, byte[]> ourClassBytes = collectCompiledClasses(classesDir.toPath());
        Map<String, ClassNode> ourNodes = new HashMap<>();
        for(Map.Entry<String, byte[]> e : ourClassBytes.entrySet()) {
            ClassNode node = new ClassNode();
            new ClassReader(e.getValue()).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
            ourNodes.put(node.name, node);
        }
        int fallbackCount = 0;
        int augmentedCount = 0;

        try(JarFile jar = new JarFile(rawStubsJar);
                JarOutputStream out = new JarOutputStream(new FileOutputStream(outJar))) {
            Enumeration<JarEntry> entries = jar.entries();
            while(entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if(entry.isDirectory() || !name.endsWith(".class")) {
                    continue;
                }
                byte[] stubBytes = readAll(jar.getInputStream(entry));
                if(!ourClassBytes.containsKey(name)) {
                    out.putNextEntry(new JarEntry(name));
                    out.write(stubBytes);
                    out.closeEntry();
                    fallbackCount++;
                    continue;
                }
                File ourFile = new File(classesDir, name);
                byte[] ourBytes = ourClassBytes.get(name);
                byte[] merged = augmentClass(ourBytes, stubBytes, ourNodes);
                Files.write(ourFile.toPath(), merged);
                augmentedCount++;
            }
        }
        System.out.println("Android stubs ready: " + fallbackCount + " fallback classes, "
            + augmentedCount + " shims augmented.");
    }

    private static boolean isTargetClass(String name) {
        if(!name.endsWith(".class")) {
            return false;
        }
        if(!name.startsWith("android/") && !name.startsWith("dalvik/")) {
            return false;
        }
        if(name.contains("$$")) {
            return false;
        }
        return !isAnonymousClassName(name);
    }

    private static boolean isAnonymousClassName(String name) {
        int idx = name.indexOf('$');
        while(idx >= 0 && idx + 1 < name.length()) {
            char c = name.charAt(idx + 1);
            if(c >= '0' && c <= '9') {
                return true;
            }
            idx = name.indexOf('$', idx + 1);
        }
        return false;
    }

    private static byte[] sanitizeStubClass(byte[] rawBytes, Map<String, List<String>> ctorDescs) {
        ClassNode cn = new ClassNode();
        new ClassReader(rawBytes).accept(cn, 0);
        cn.nestHostClass = null;
        cn.nestMembers = null;
        if(cn.version > Opcodes.V21) {
            cn.version = Opcodes.V21;
        }
        boolean isInterface = (cn.access & Opcodes.ACC_INTERFACE) != 0;

        Iterator<MethodNode> it = cn.methods.iterator();
        while(it.hasNext()) {
            MethodNode mn = it.next();
            if((mn.access & Opcodes.ACC_ABSTRACT) != 0) {
                continue;
            }
            if((mn.access & Opcodes.ACC_SYNTHETIC) != 0 && !"<init>".equals(mn.name) && !"<clinit>".equals(mn.name)) {
                it.remove();
                continue;
            }
            boolean isNative = (mn.access & Opcodes.ACC_NATIVE) != 0;
            if(isNative) {
                mn.access &= ~Opcodes.ACC_NATIVE;
            }
            AbstractInsnNode stubNew = isNative ? null : findStubRuntimeExceptionNew(mn.instructions);
            if(!isInterface && isObjectOverride(mn.name, mn.desc)) {
                it.remove();
                continue;
            }
            mn.tryCatchBlocks = new ArrayList<>();
            mn.localVariables = null;

            if("<init>".equals(mn.name)) {
                if(stubNew != null) {
                    InsnList cleaned = new InsnList();
                    AbstractInsnNode cur = mn.instructions.getFirst();
                    while(cur != null && cur != stubNew) {
                        AbstractInsnNode next = cur.getNext();
                        if(!(cur instanceof FrameNode)) {
                            mn.instructions.remove(cur);
                            cleaned.add(cur);
                        }
                        cur = next;
                    }
                    cleaned.add(new InsnNode(Opcodes.RETURN));
                    mn.instructions = cleaned;
                } else {
                    mn.instructions = buildStubConstructor(cn.superName, mn.desc, ctorDescs);
                }
            } else if("<clinit>".equals(mn.name)) {
                mn.instructions.clear();
                mn.instructions.add(new InsnNode(Opcodes.RETURN));
            } else {
                mn.instructions = buildDefaultReturn(cn.name, mn);
            }
        }

        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static InsnList buildStubConstructor(String superName, String methodDesc,
            Map<String, List<String>> ctorDescs) {
        InsnList out = new InsnList();
        if(superName == null) {
            out.add(new InsnNode(Opcodes.RETURN));
            return out;
        }
        out.add(new VarInsnNode(Opcodes.ALOAD, 0));
        if("java/lang/Enum".equals(superName)) {
            out.add(new VarInsnNode(Opcodes.ALOAD, 1));
            out.add(new VarInsnNode(Opcodes.ILOAD, 2));
            out.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Enum", "<init>",
                "(Ljava/lang/String;I)V", false));
            out.add(new InsnNode(Opcodes.RETURN));
            return out;
        }
        String superDesc = pickSuperCtorDesc(superName, methodDesc, ctorDescs);
        for(Type argType : Type.getArgumentTypes(superDesc)) {
            emitDefaultValue(out, argType);
        }
        out.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, superName, "<init>", superDesc, false));
        out.add(new InsnNode(Opcodes.RETURN));
        return out;
    }

    private static String pickSuperCtorDesc(String superName, String selfDesc,
            Map<String, List<String>> ctorDescs) {
        List<String> candidates = ctorDescs.get(superName);
        if(candidates != null && candidates.size() > 0) {
            if(candidates.contains("()V")) {
                return "()V";
            }
            if(candidates.contains(selfDesc)) {
                return selfDesc;
            }
            String best = candidates.get(0);
            int bestArgs = Type.getArgumentTypes(best).length;
            for(String cand : candidates) {
                int n = Type.getArgumentTypes(cand).length;
                if(n < bestArgs) {
                    best = cand;
                    bestArgs = n;
                }
            }
            return best;
        }
        try {
            Class<?> cls = Class.forName(superName.replace('/', '.'), false,
                AndroidStubGenerator.class.getClassLoader());
            java.lang.reflect.Constructor<?>[] ctors = cls.getDeclaredConstructors();
            String best = null;
            int bestArgs = Integer.MAX_VALUE;
            for(java.lang.reflect.Constructor<?> c : ctors) {
                if(java.lang.reflect.Modifier.isPrivate(c.getModifiers())) {
                    continue;
                }
                String d = Type.getConstructorDescriptor(c);
                if("()V".equals(d)) {
                    return "()V";
                }
                int n = c.getParameterCount();
                if(n < bestArgs) {
                    best = d;
                    bestArgs = n;
                }
            }
            if(best != null) {
                return best;
            }
        } catch(Throwable ignored) {
        }
        return "()V";
    }

    private static void emitDefaultValue(InsnList out, Type t) {
        switch(t.getSort()) {
            case Type.BOOLEAN:
            case Type.BYTE:
            case Type.CHAR:
            case Type.SHORT:
            case Type.INT:
                out.add(new InsnNode(Opcodes.ICONST_0));
                break;
            case Type.LONG:
                out.add(new InsnNode(Opcodes.LCONST_0));
                break;
            case Type.FLOAT:
                out.add(new InsnNode(Opcodes.FCONST_0));
                break;
            case Type.DOUBLE:
                out.add(new InsnNode(Opcodes.DCONST_0));
                break;
            default:
                out.add(new InsnNode(Opcodes.ACONST_NULL));
                break;
        }
    }

    private static byte[] augmentClass(byte[] ourBytes, byte[] stubBytes, Map<String, ClassNode> ourNodes) {
        ClassNode ours = new ClassNode();
        new ClassReader(ourBytes).accept(ours, 0);
        ClassNode stub = new ClassNode();
        new ClassReader(stubBytes).accept(stub, 0);

        for(String iface : stub.interfaces) {
            if(!ours.interfaces.contains(iface)) {
                ours.interfaces.add(iface);
            }
        }

        Set<String> ourInners = new HashSet<>();
        for(InnerClassNode icn : ours.innerClasses) {
            ourInners.add(icn.name);
        }
        for(InnerClassNode icn : stub.innerClasses) {
            if(!ourInners.contains(icn.name)) {
                ours.innerClasses.add(icn);
                ourInners.add(icn.name);
            }
        }

        Set<String> ourFields = new HashSet<>();
        for(FieldNode fn : ours.fields) {
            ourFields.add(fn.name);
        }
        for(FieldNode fn : stub.fields) {
            if((fn.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)) == 0
                    || (fn.access & Opcodes.ACC_SYNTHETIC) != 0) {
                continue;
            }
            if(!ourFields.contains(fn.name)) {
                ours.fields.add(fn);
                ourFields.add(fn.name);
            }
        }

        if((ours.access & Opcodes.ACC_INTERFACE) == 0) {
            Set<String> ourMethods = new HashSet<>();
            for(MethodNode mn : ours.methods) {
                ourMethods.add(mn.name + mn.desc);
            }
            //skip stub overrides that would shadow real methods implemented in our superclasses
            Set<String> inheritedRealMethods = collectInheritedMethods(ours.superName, ourNodes);
            for(MethodNode mn : stub.methods) {
                if("<init>".equals(mn.name) || "<clinit>".equals(mn.name)) {
                    continue;
                }
                if((mn.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0) {
                    continue;
                }
                if((mn.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)) == 0) {
                    continue;
                }
                if(isObjectOverride(mn.name, mn.desc)) {
                    continue;
                }
                String key = mn.name + mn.desc;
                if(!ourMethods.contains(key) && !inheritedRealMethods.contains(key)) {
                    ours.methods.add(mn);
                    ourMethods.add(key);
                }
            }
        }

        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        ours.accept(cw);
        return cw.toByteArray();
    }

    private static Set<String> collectInheritedMethods(String superName, Map<String, ClassNode> ourNodes) {
        Set<String> methods = new HashSet<>();
        String cur = superName;
        Set<String> visited = new HashSet<>();
        while(cur != null && visited.add(cur)) {
            ClassNode node = ourNodes.get(cur);
            if(node == null) {
                break;
            }
            for(MethodNode mn : node.methods) {
                if((mn.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_PRIVATE)) == 0) {
                    methods.add(mn.name + mn.desc);
                }
            }
            cur = node.superName;
        }
        return methods;
    }

    private static InsnList buildDefaultReturn(String ownerInternalName, MethodNode mn) {
        InsnList out = new InsnList();
        Type ret = Type.getReturnType(mn.desc);
        boolean isStatic = (mn.access & Opcodes.ACC_STATIC) != 0;
        if(!isStatic && ret.getSort() == Type.OBJECT && ownerInternalName.equals(ret.getInternalName())) {
            out.add(new VarInsnNode(Opcodes.ALOAD, 0));
            out.add(new InsnNode(Opcodes.ARETURN));
            return out;
        }
        switch(ret.getSort()) {
            case Type.VOID:
                out.add(new InsnNode(Opcodes.RETURN));
                break;
            case Type.BOOLEAN:
            case Type.BYTE:
            case Type.CHAR:
            case Type.SHORT:
            case Type.INT:
                out.add(new InsnNode(Opcodes.ICONST_0));
                out.add(new InsnNode(Opcodes.IRETURN));
                break;
            case Type.LONG:
                out.add(new InsnNode(Opcodes.LCONST_0));
                out.add(new InsnNode(Opcodes.LRETURN));
                break;
            case Type.FLOAT:
                out.add(new InsnNode(Opcodes.FCONST_0));
                out.add(new InsnNode(Opcodes.FRETURN));
                break;
            case Type.DOUBLE:
                out.add(new InsnNode(Opcodes.DCONST_0));
                out.add(new InsnNode(Opcodes.DRETURN));
                break;
            default:
                out.add(new InsnNode(Opcodes.ACONST_NULL));
                out.add(new InsnNode(Opcodes.ARETURN));
                break;
        }
        return out;
    }

    private static AbstractInsnNode findStubRuntimeExceptionNew(InsnList insns) {
        AbstractInsnNode cur = insns.getFirst();
        while(cur != null) {
            if(cur.getOpcode() == Opcodes.NEW && cur instanceof TypeInsnNode) {
                TypeInsnNode tin = (TypeInsnNode) cur;
                if("java/lang/RuntimeException".equals(tin.desc)) {
                    AbstractInsnNode i1 = nextReal(cur);
                    AbstractInsnNode i2 = nextReal(i1);
                    AbstractInsnNode i3 = nextReal(i2);
                    AbstractInsnNode i4 = nextReal(i3);
                    if(i1 != null && i1.getOpcode() == Opcodes.DUP
                            && i2 instanceof LdcInsnNode && "Stub!".equals(((LdcInsnNode) i2).cst)
                            && i3 instanceof MethodInsnNode && i3.getOpcode() == Opcodes.INVOKESPECIAL
                            && "java/lang/RuntimeException".equals(((MethodInsnNode) i3).owner)
                            && "<init>".equals(((MethodInsnNode) i3).name)
                            && "(Ljava/lang/String;)V".equals(((MethodInsnNode) i3).desc)
                            && i4 != null && i4.getOpcode() == Opcodes.ATHROW) {
                        return cur;
                    }
                }
            }
            cur = cur.getNext();
        }
        return null;
    }

    private static AbstractInsnNode nextReal(AbstractInsnNode node) {
        if(node == null) {
            return null;
        }
        AbstractInsnNode cur = node.getNext();
        while(cur != null && cur.getOpcode() < 0) {
            cur = cur.getNext();
        }
        return cur;
    }

    private static boolean isObjectOverride(String name, String desc) {
        return ("equals".equals(name) && "(Ljava/lang/Object;)Z".equals(desc))
            || ("hashCode".equals(name) && "()I".equals(desc))
            || ("toString".equals(name) && "()Ljava/lang/String;".equals(desc));
    }

    private static Map<String, byte[]> collectCompiledClasses(Path classesRoot) throws IOException {
        Map<String, byte[]> map = new HashMap<>();
        if(!Files.isDirectory(classesRoot)) {
            return map;
        }
        try(Stream<Path> walk = Files.walk(classesRoot)) {
            walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".class")).forEach(p -> {
                String rel = classesRoot.relativize(p).toString().replace(File.separatorChar, '/');
                try {
                    map.put(rel, Files.readAllBytes(p));
                } catch(IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }
        return map;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try(InputStream src = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while((n = src.read(buf)) > -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static void ensureParentDir(File file) {
        File parent = file.getParentFile();
        if(parent != null && !parent.exists()) {
            parent.mkdirs();
        }
    }
}
