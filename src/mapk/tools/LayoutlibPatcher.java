package mapk.tools;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

public final class LayoutlibPatcher {
    private static final String VIEW_DELEGATE_ENTRY = "android/view/View_Delegate.class";
    private static final String RECYCLER_UTIL_ENTRY = "com/android/layoutlib/bridge/android/support/RecyclerViewUtil.class";
    private static final String BRIDGE_CONTEXT_ENTRY = "com/android/layoutlib/bridge/android/BridgeContext.class";
    private static final String LOOPER_ACCESSOR_ENTRY = "android/os/Looper_Accessor.class";
    private static final String MESSAGE_QUEUE_ENTRY = "android/os/MessageQueue.class";
    private static final String AUDIO_MANAGER_ENTRY = "android/media/AudioManager.class";
    private static final String AUDIO_SYSTEM_ENTRY = "android/media/AudioSystem.class";
    private static final String AUDIO_TRACK_ENTRY = "android/media/AudioTrack.class";
    private static final String SPATIALIZER_ENTRY = "android/media/Spatializer.class";
    private static final String MEDIA_CODEC_LIST_ENTRY = "android/media/MediaCodecList.class";
    private static final String MEDIA_CODEC_ENTRY = "android/media/MediaCodec.class";
    private static final String APPLICATION_ENTRY = "android/app/Application.class";
    private static final String DISPLAY_MANAGER_GLOBAL_ENTRY = "android/hardware/display/DisplayManagerGlobal.class";
    private static final String PARCEL_FD_ENTRY = "android/os/ParcelFileDescriptor.class";
    private static final String CONNECTIVITY_MANAGER_ENTRY = "android/net/ConnectivityManager.class";
    private static final String VIEW_ROOT_IMPL_ENTRY = "android/view/ViewRootImpl.class";
    private static final String BRIDGE_WINDOW_SESSION_ENTRY = "com/android/layoutlib/bridge/impl/BridgeWindowSession.class";
    private static final String SYSTEM_DELEGATE_ENTRY = "com/android/internal/lang/System_Delegate.class";
    private static final String SURFACE_ENTRY = "android/view/Surface.class";
    private static final String ASSET_MANAGER_ENTRY = "android/content/res/AssetManager.class";
    private static final String MEDIA_METADATA_RETRIEVER_ENTRY = "android/media/MediaMetadataRetriever.class";
    private static final String CHOREOGRAPHER_CALLBACKS_ENTRY = "com/android/layoutlib/bridge/util/ChoreographerCallbacks.class";
    private static final String RENDER_NODE_ENTRY = "android/graphics/RenderNode.class";
    private static final String ENVIRONMENT_ENTRY = "android/os/Environment.class";
    private static final String SPLASH_MANAGER_ENTRY = "android/window/SplashScreen$SplashScreenManagerGlobal.class";
    private static final String SPLASH_IMPL_ENTRY = "android/window/SplashScreen$SplashScreenImpl.class";
    private static final String KEY_CHARACTER_MAP_ENTRY = "android/view/KeyCharacterMap.class";
    private static final String DISPLAY_ENTRY = "android/view/Display.class";
    private static final String IR2J_CONVERTER_ENTRY = "com/googlecode/d2j/converter/IR2JConverter.class";
    private static final String MQ_BRIDGE = "mapk/layoutlib/MessageQueueBridge";
    private static final String AT_BRIDGE = "mapk/layoutlib/AudioTrackBridge";
    private static final String MC_BRIDGE = "mapk/layoutlib/MediaCodecBridge";
    private static final String CM_BRIDGE = "mapk/layoutlib/ConnectivityBridge";
    private static final String VS_BRIDGE = "mapk/layoutlib/VideoSurfaceRegistry";
    private static final String MMR_BRIDGE = "mapk/layoutlib/MediaMetadataBridge";
    private static final String RE_CACHE = "mapk/layoutlib/RenderEffectCache";
    private static final String NATIVE_SETUP_DESC =
        "(Ljava/lang/Object;Ljava/lang/Object;[ILjava/lang/Object;III[ILandroid/os/Parcel;JZILjava/lang/Object;Ljava/lang/String;Ljava/lang/String;)I";
    private static final String SET_ADAPTER_DESC =
        "(Landroid/view/View;Lcom/android/layoutlib/bridge/android/BridgeContext;Lcom/android/ide/common/rendering/api/LayoutlibCallback;II)V";

    private LayoutlibPatcher() {
    }

    public static void main(String[] args) throws Exception {
        if(args.length >= 3 && "--patch-d2j".equals(args[0])) {
            File d2jJar = new File(args[1]);
            File outDir = new File(args[2]);
            try(ZipFile zf = new ZipFile(d2jJar)) {
                patchIr2JConverter(zf, outDir);
            }
            return;
        }
        if(args.length < 2) {
            System.err.println("Usage: LayoutlibPatcher <layoutlib-jar> <out-classes-dir>");
            System.exit(1);
        }
        File layoutlibJar = new File(args[0]);
        File outDir = new File(args[1]);
        try(ZipFile zf = new ZipFile(layoutlibJar)) {
            patchViewDelegate(zf, outDir);
            patchRecyclerViewUtil(zf, outDir);
            patchBridgeContext(zf, outDir);
            patchLooperAccessor(zf, outDir);
            patchMessageQueue(zf, outDir);
            patchAudioManager(zf, outDir);
            patchAudioSystem(zf, outDir);
            patchAudioTrack(zf, outDir);
            patchSpatializer(zf, outDir);
            patchMediaCodecList(zf, outDir);
            patchMediaCodec(zf, outDir);
            patchApplication(zf, outDir);
            patchDisplayManagerGlobal(zf, outDir);
            patchParcelFileDescriptor(zf, outDir);
            patchConnectivityManager(zf, outDir);
            patchViewRootImpl(zf, outDir);
            patchBridgeWindowSession(zf, outDir);
            patchSurface(zf, outDir);
            patchAssetManager(zf, outDir);
            patchMediaMetadataRetriever(zf, outDir);
            patchSystemDelegate(zf, outDir);
            patchChoreographerCallbacks(zf, outDir);
            patchRenderNode(zf, outDir);
            patchEnvironment(zf, outDir);
            patchSplashScreen(zf, outDir);
            patchKeyCharacterMap(zf, outDir);
            patchDisplay(zf, outDir);
        }
    }

    private static void patchIr2JConverter(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, IR2J_CONVERTER_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        boolean[] patched = {false};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if(mv == null || !"reBuildJumpInstructions".equals(name)) {
                    return mv;
                }
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    private int zeroChecksSeen = 0;
                    private boolean replaceNextIfne = false;

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mName,
                            String mDesc, boolean isInterface) {
                        super.visitMethodInsn(opcode, owner, mName, mDesc, isInterface);
                        if(opcode == Opcodes.INVOKESTATIC && "isZeroOrNull".equals(mName)) {
                            zeroChecksSeen++;
                            //4th call is the primitive op1 == 0 check; disabling its shortcut preserves 0 <op> op2 order
                            if(zeroChecksSeen == 4) {
                                replaceNextIfne = true;
                            }
                        }
                    }

                    @Override
                    public void visitJumpInsn(int opcode, org.objectweb.asm.Label label) {
                        if(replaceNextIfne && opcode == Opcodes.IFNE) {
                            replaceNextIfne = false;
                            patched[0] = true;
                            super.visitInsn(Opcodes.POP);
                            return;
                        }
                        super.visitJumpInsn(opcode, label);
                    }
                };
            }
        };
        cr.accept(cv, ClassReader.SKIP_FRAMES);
        if(!patched[0]) {
            throw new IllegalStateException("Target branch not found in " + IR2J_CONVERTER_ENTRY);
        }
        writeClass(outDir, IR2J_CONVERTER_ENTRY, cw.toByteArray());
        System.out.println("Patched IR2JConverter.reBuildJumpInstructions (op1==0 primitive guard).");
    }

    private static void patchViewDelegate(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, VIEW_DELEGATE_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        boolean[] patched = {false};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                if("isInEditMode".equals(name) && "(Landroid/view/View;)Z".equals(desc)) {
                    MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                    mv.visitCode();
                    mv.visitInsn(Opcodes.ICONST_0);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(1, 1);
                    mv.visitEnd();
                    patched[0] = true;
                    return null;
                }
                return super.visitMethod(access, name, desc, signature, exceptions);
            }
        };
        cr.accept(cv, 0);
        if(!patched[0]) {
            throw new IllegalStateException("Method isInEditMode(View)Z not found in " + VIEW_DELEGATE_ENTRY);
        }
        writeClass(outDir, VIEW_DELEGATE_ENTRY, cw.toByteArray());
        System.out.println("Patched View_Delegate.isInEditMode -> false.");
    }

    private static void patchApplication(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, APPLICATION_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        boolean[] patched = {false};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                if("getProcessName".equals(name) && "()Ljava/lang/String;".equals(desc)) {
                    MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                    mv.visitCode();
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, "mapk/layoutlib/ActivityBootstrap",
                        "getActivePackageName", "()Ljava/lang/String;", false);
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(1, 0);
                    mv.visitEnd();
                    patched[0] = true;
                    return null;
                }
                return super.visitMethod(access, name, desc, signature, exceptions);
            }
        };
        cr.accept(cv, 0);
        if(!patched[0]) {
            throw new IllegalStateException("Method getProcessName() not found in " + APPLICATION_ENTRY);
        }
        writeClass(outDir, APPLICATION_ENTRY, cw.toByteArray());
        System.out.println("Patched Application.getProcessName -> ActivityBootstrap.");
    }

    private static void patchParcelFileDescriptor(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, PARCEL_FD_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        boolean[] patched = {false};
        String targetDesc = "(Ljava/io/File;I)Landroid/os/ParcelFileDescriptor;";
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                if("open".equals(name) && targetDesc.equals(desc)) {
                    MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                    emitStaticForward(mv, "mapk/layoutlib/PosixParcelFileDescriptor", "open", targetDesc, desc);
                    patched[0] = true;
                    return null;
                }
                return super.visitMethod(access, name, desc, signature, exceptions);
            }
        };
        cr.accept(cv, 0);
        if(!patched[0]) {
            throw new IllegalStateException("Method open(File, int) not found in " + PARCEL_FD_ENTRY);
        }
        writeClass(outDir, PARCEL_FD_ENTRY, cw.toByteArray());
        System.out.println("Patched ParcelFileDescriptor.open -> PosixParcelFileDescriptor.");
    }

    private static void patchConnectivityManager(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, CONNECTIVITY_MANAGER_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        int[] count = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if(mv == null) {
                    return null;
                }
                if(("getActiveNetwork".equals(name) || "getActiveNetworkForUid".equals(name))
                        && desc.endsWith(")Landroid/net/Network;")) {
                    emitBridgeReturn(mv, Opcodes.ARETURN, CM_BRIDGE, "getActiveNetwork",
                        "()Landroid/net/Network;", 1, 1, 4);
                    count[0]++;
                    return null;
                }
                if("getAllNetworks".equals(name) && "()[Landroid/net/Network;".equals(desc)) {
                    emitBridgeReturn(mv, Opcodes.ARETURN, CM_BRIDGE, "getAllNetworks",
                        "()[Landroid/net/Network;", 1, 1, 1);
                    count[0]++;
                    return null;
                }
                if("getNetworkCapabilities".equals(name)
                        && "(Landroid/net/Network;)Landroid/net/NetworkCapabilities;".equals(desc)) {
                    emitBridgeReturn(mv, Opcodes.ARETURN, CM_BRIDGE, "getNetworkCapabilities",
                        "()Landroid/net/NetworkCapabilities;", 1, 1, 2);
                    count[0]++;
                    return null;
                }
                if(("getActiveNetworkInfo".equals(name) || "getActiveNetworkInfoForUid".equals(name)
                        || "getNetworkInfo".equals(name) || "getNetworkInfoForUid".equals(name))
                        && desc.endsWith(")Landroid/net/NetworkInfo;")) {
                    emitBridgeReturn(mv, Opcodes.ARETURN, CM_BRIDGE, "getActiveNetworkInfo",
                        "()Landroid/net/NetworkInfo;", 1, 1, 4);
                    count[0]++;
                    return null;
                }
                if("getAllNetworkInfo".equals(name) && "()[Landroid/net/NetworkInfo;".equals(desc)) {
                    emitBridgeReturn(mv, Opcodes.ARETURN, CM_BRIDGE, "getAllNetworkInfo",
                        "()[Landroid/net/NetworkInfo;", 1, 1, 1);
                    count[0]++;
                    return null;
                }
                if("isActiveNetworkMetered".equals(name) && "()Z".equals(desc)) {
                    emitBridgeReturn(mv, Opcodes.IRETURN, CM_BRIDGE, "isActiveNetworkMetered",
                        "()Z", 1, 1, 1);
                    count[0]++;
                    return null;
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        if(count[0] < 4) {
            throw new IllegalStateException("Expected ConnectivityManager methods, patched " + count[0]);
        }
        writeClass(outDir, CONNECTIVITY_MANAGER_ENTRY, cw.toByteArray());
        System.out.println("Patched ConnectivityManager (" + count[0] + " methods) -> ConnectivityBridge.");
    }

    private static void patchViewRootImpl(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, VIEW_ROOT_IMPL_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        boolean[] patched = {false};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if(mv == null) {
                    return null;
                }
                if("updateInternalDisplay".equals(name)
                        && "(ILandroid/content/res/Resources;)V".equals(desc)) {
                    //preserve existing non-null mDisplay when ResourcesManager lacks display entries
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 3);
                    mv.visitEnd();
                    patched[0] = true;
                    return null;
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        if(!patched[0]) {
            throw new IllegalStateException("updateInternalDisplay not found in " + VIEW_ROOT_IMPL_ENTRY);
        }
        writeClass(outDir, VIEW_ROOT_IMPL_ENTRY, cw.toByteArray());
        System.out.println("Patched ViewRootImpl.updateInternalDisplay -> preserve mDisplay.");
    }

    private static void patchBridgeWindowSession(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, BRIDGE_WINDOW_SESSION_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        boolean[] relayoutPatched = {false};
        boolean[] imePatched = {false};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if(mv != null && "requestImeVisibility".equals(name) && "(Z)V".equals(desc)) {
                    //disable layoutlib simulated soft keyboard on desktop
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 1);
                    mv.visitEnd();
                    imePatched[0] = true;
                    return null;
                }
                if(mv == null || !"populateRelayoutResult".equals(name)
                        || !"(Landroid/util/DisplayMetrics;Landroid/view/WindowRelayoutResult;)V".equals(desc)) {
                    return mv;
                }
                relayoutPatched[0] = true;
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override
                    public void visitInsn(int opcode) {
                        if(opcode == Opcodes.RETURN) {
                            mv.visitVarInsn(Opcodes.ALOAD, 1);
                            mv.visitVarInsn(Opcodes.ALOAD, 2);
                            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "mapk/layoutlib/LayoutlibRuntime",
                                "populateHostInsets",
                                "(Landroid/util/DisplayMetrics;Landroid/view/WindowRelayoutResult;)V",
                                false);
                        }
                        super.visitInsn(opcode);
                    }
                };
            }
        };
        cr.accept(cv, 0);
        if(!relayoutPatched[0]) {
            throw new IllegalStateException("populateRelayoutResult not found in " + BRIDGE_WINDOW_SESSION_ENTRY);
        }
        if(!imePatched[0]) {
            throw new IllegalStateException("requestImeVisibility not found in " + BRIDGE_WINDOW_SESSION_ENTRY);
        }
        writeClass(outDir, BRIDGE_WINDOW_SESSION_ENTRY, cw.toByteArray());
        System.out.println("Patched BridgeWindowSession (host insets, disable soft keyboard).");
    }

    private static void patchDisplay(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, DISPLAY_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        boolean[] patched = {false};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                if("getFrameRateVelocityMapping".equals(name) && "()Ljava/util/List;".equals(desc)) {
                    //avoid NPE when layoutlib DisplayInfo leaves frameRateVelocityMapping null
                    MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                    mv.visitCode();
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Collections", "emptyList",
                        "()Ljava/util/List;", false);
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(1, 1);
                    mv.visitEnd();
                    patched[0] = true;
                    return null;
                }
                return super.visitMethod(access, name, desc, signature, exceptions);
            }
        };
        cr.accept(cv, 0);
        if(!patched[0]) {
            throw new IllegalStateException("Method getFrameRateVelocityMapping() not found in " + DISPLAY_ENTRY);
        }
        writeClass(outDir, DISPLAY_ENTRY, cw.toByteArray());
        System.out.println("Patched Display.getFrameRateVelocityMapping -> emptyList.");
    }

    private static void patchDisplayManagerGlobal(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, DISPLAY_MANAGER_GLOBAL_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        boolean[] hasGetDisplayIdsBool = {false};
        int[] count = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                if("getDisplayIds".equals(name) && "(Z)[I".equals(desc)) {
                    hasGetDisplayIdsBool[0] = true;
                }
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if("getDisplayIds".equals(name) && ("()[I".equals(desc) || "(Z)[I".equals(desc))) {
                    mv.visitCode();
                    mv.visitInsn(Opcodes.ICONST_0);
                    mv.visitIntInsn(Opcodes.NEWARRAY, Opcodes.T_INT);
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(1, "(Z)[I".equals(desc) ? 2 : 1);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if("getWifiDisplayStatus".equals(name)
                        && "()Landroid/hardware/display/WifiDisplayStatus;".equals(desc)) {
                    mv.visitCode();
                    mv.visitTypeInsn(Opcodes.NEW, "android/hardware/display/WifiDisplayStatus");
                    mv.visitInsn(Opcodes.DUP);
                    mv.visitMethodInsn(Opcodes.INVOKESPECIAL,
                        "android/hardware/display/WifiDisplayStatus", "<init>", "()V", false);
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(2, 1);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                return mv;
            }

            @Override
            public void visitEnd() {
                if(!hasGetDisplayIdsBool[0]) {
                    MethodVisitor mv = super.visitMethod(Opcodes.ACC_PUBLIC, "getDisplayIds",
                        "(Z)[I", null, null);
                    mv.visitCode();
                    mv.visitInsn(Opcodes.ICONST_0);
                    mv.visitIntInsn(Opcodes.NEWARRAY, Opcodes.T_INT);
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(1, 2);
                    mv.visitEnd();
                    count[0]++;
                }
                super.visitEnd();
            }
        };
        cr.accept(cv, 0);
        if(count[0] < 2) {
            throw new IllegalStateException("Expected DisplayManagerGlobal methods, patched " + count[0]);
        }
        writeClass(outDir, DISPLAY_MANAGER_GLOBAL_ENTRY, cw.toByteArray());
        System.out.println("Patched DisplayManagerGlobal -> non-null display list/status.");
    }

    private static void patchRecyclerViewUtil(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, RECYCLER_UTIL_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        boolean[] patched = {false};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                if("setAdapter".equals(name) && SET_ADAPTER_DESC.equals(desc)) {
                    //skip preview placeholder adapter injection during runtime inflation
                    MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 5);
                    mv.visitEnd();
                    patched[0] = true;
                    return null;
                }
                return super.visitMethod(access, name, desc, signature, exceptions);
            }
        };
        cr.accept(cv, 0);
        if(!patched[0]) {
            throw new IllegalStateException("Method setAdapter" + SET_ADAPTER_DESC + " not found in " + RECYCLER_UTIL_ENTRY);
        }
        writeClass(outDir, RECYCLER_UTIL_ENTRY, cw.toByteArray());
        System.out.println("Patched RecyclerViewUtil.setAdapter -> no-op.");
    }

    private static void patchBridgeContext(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, BRIDGE_CONTEXT_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        boolean[] patched = {false};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                if("disposeResources".equals(name) && "()V".equals(desc)) {
                    //keep Resources and AssetRepository alive for background threads between ticks
                    MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 1);
                    mv.visitEnd();
                    patched[0] = true;
                    return null;
                }
                return super.visitMethod(access, name, desc, signature, exceptions);
            }
        };
        cr.accept(cv, 0);
        if(!patched[0]) {
            throw new IllegalStateException("Method disposeResources()V not found in " + BRIDGE_CONTEXT_ENTRY);
        }
        writeClass(outDir, BRIDGE_CONTEXT_ENTRY, cw.toByteArray());
        System.out.println("Patched BridgeContext.disposeResources -> no-op.");
    }

    private static void patchLooperAccessor(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, LOOPER_ACCESSOR_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        boolean[] patched = {false};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                if("cleanupThread".equals(name) && "()V".equals(desc)) {
                    //keep Looper.sMainLooper intact for background threads between layoutlib ticks
                    MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                    mv.visitCode();
                    mv.visitFieldInsn(Opcodes.GETSTATIC, "android/os/Looper", "sThreadLocal", "Ljava/lang/ThreadLocal;");
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/ThreadLocal", "remove", "()V", false);
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(1, 0);
                    mv.visitEnd();
                    patched[0] = true;
                    return null;
                }
                return super.visitMethod(access, name, desc, signature, exceptions);
            }
        };
        cr.accept(cv, 0);
        if(!patched[0]) {
            throw new IllegalStateException("Method cleanupThread()V not found in " + LOOPER_ACCESSOR_ENTRY);
        }
        writeClass(outDir, LOOPER_ACCESSOR_ENTRY, cw.toByteArray());
        System.out.println("Patched Looper_Accessor.cleanupThread -> preserve sMainLooper.");
    }

    private static void patchMessageQueue(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, MESSAGE_QUEUE_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        int[] count = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if("nativeInit".equals(name) && "()J".equals(desc)) {
                    emitBridgeReturn(mv, Opcodes.LRETURN, MQ_BRIDGE, "nativeInit", "()J", 0, 2, 0);
                    count[0]++;
                    return null;
                }
                if("nativeDestroy".equals(name) && "(J)V".equals(desc)) {
                    mv.visitCode();
                    mv.visitVarInsn(Opcodes.LLOAD, 0);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, MQ_BRIDGE, "nativeDestroy", "(J)V", false);
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(2, 2);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if("nativePollOnce".equals(name) && "(JI)V".equals(desc)) {
                    mv.visitCode();
                    mv.visitVarInsn(Opcodes.LLOAD, 1);
                    mv.visitVarInsn(Opcodes.ILOAD, 3);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, MQ_BRIDGE, "nativePollOnce", "(JI)V", false);
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(3, 4);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if("nativeWake".equals(name) && "(J)V".equals(desc)) {
                    mv.visitCode();
                    mv.visitVarInsn(Opcodes.LLOAD, 0);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, MQ_BRIDGE, "nativeWake", "(J)V", false);
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(2, 2);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        if(count[0] < 4) {
            throw new IllegalStateException("Expected 4 MessageQueue methods, patched " + count[0]);
        }
        writeClass(outDir, MESSAGE_QUEUE_ENTRY, cw.toByteArray());
        System.out.println("Patched MessageQueue blocking/wake bridge.");
    }

    private static void patchAudioManager(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, AUDIO_MANAGER_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        int[] count = {0};
        boolean[] hasSpatializer = {false};
        boolean[] hasGetOffloadSupport = {false};
        boolean[] hasIsOffloadSupported = {false};
        boolean[] hasGetDirectProfiles = {false};
        boolean[] hasGetDirectPlaybackSupport = {false};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                if("getSpatializer".equals(name) && "()Landroid/media/Spatializer;".equals(desc)) {
                    hasSpatializer[0] = true;
                }
                if("getPlaybackOffloadSupport".equals(name)
                        && "(Landroid/media/AudioFormat;Landroid/media/AudioAttributes;)I".equals(desc)) {
                    hasGetOffloadSupport[0] = true;
                }
                if("isOffloadedPlaybackSupported".equals(name)
                        && "(Landroid/media/AudioFormat;Landroid/media/AudioAttributes;)Z".equals(desc)) {
                    hasIsOffloadSupported[0] = true;
                }
                if("getDirectProfilesForAttributes".equals(name)
                        && "(Landroid/media/AudioAttributes;)Ljava/util/List;".equals(desc)) {
                    hasGetDirectProfiles[0] = true;
                }
                if("getDirectPlaybackSupport".equals(name)
                        && "(Landroid/media/AudioFormat;Landroid/media/AudioAttributes;)I".equals(desc)) {
                    hasGetDirectPlaybackSupport[0] = true;
                }
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if((name.startsWith("requestAudioFocus") || name.startsWith("abandonAudioFocus"))
                        && desc.endsWith(")I")) {
                    int locals = Type.getArgumentsAndReturnSizes(desc) >> 2;
                    mv.visitCode();
                    mv.visitInsn(Opcodes.ICONST_1);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(1, locals);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if("generateAudioSessionId".equals(name) && "()I".equals(desc)) {
                    emitBridgeReturn(mv, Opcodes.IRETURN, AT_BRIDGE, "nextSessionId", "()I", 1, 1, 1);
                    count[0]++;
                    return null;
                }
                if("getDevices".equals(name) && "(I)[Landroid/media/AudioDeviceInfo;".equals(desc)) {
                    mv.visitCode();
                    mv.visitInsn(Opcodes.ICONST_0);
                    mv.visitTypeInsn(Opcodes.ANEWARRAY, "android/media/AudioDeviceInfo");
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(1, 2);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if(("getStreamVolume".equals(name) || "getStreamMaxVolume".equals(name))
                        && "(I)I".equals(desc)) {
                    mv.visitCode();
                    mv.visitIntInsn(Opcodes.BIPUSH, 15);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(1, 2);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                return mv;
            }

            @Override
            public void visitEnd() {
                if(!hasSpatializer[0]) {
                    MethodVisitor mv = super.visitMethod(Opcodes.ACC_PUBLIC, "getSpatializer",
                        "()Landroid/media/Spatializer;", null, null);
                    mv.visitCode();
                    mv.visitTypeInsn(Opcodes.NEW, "android/media/Spatializer");
                    mv.visitInsn(Opcodes.DUP);
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "android/media/Spatializer", "<init>",
                        "(Landroid/media/AudioManager;)V", false);
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(3, 1);
                    mv.visitEnd();
                }
                if(!hasGetOffloadSupport[0]) {
                    MethodVisitor mv = super.visitMethod(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "getPlaybackOffloadSupport",
                        "(Landroid/media/AudioFormat;Landroid/media/AudioAttributes;)I",
                        null, null);
                    mv.visitCode();
                    mv.visitInsn(Opcodes.ICONST_0);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(1, 2);
                    mv.visitEnd();
                }
                if(!hasIsOffloadSupported[0]) {
                    MethodVisitor mv = super.visitMethod(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "isOffloadedPlaybackSupported",
                        "(Landroid/media/AudioFormat;Landroid/media/AudioAttributes;)Z",
                        null, null);
                    mv.visitCode();
                    mv.visitInsn(Opcodes.ICONST_0);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(1, 2);
                    mv.visitEnd();
                }
                if(!hasGetDirectProfiles[0]) {
                    MethodVisitor mv = super.visitMethod(
                        Opcodes.ACC_PUBLIC,
                        "getDirectProfilesForAttributes",
                        "(Landroid/media/AudioAttributes;)Ljava/util/List;",
                        null, null);
                    mv.visitCode();
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Collections", "emptyList",
                        "()Ljava/util/List;", false);
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(1, 2);
                    mv.visitEnd();
                }
                if(!hasGetDirectPlaybackSupport[0]) {
                    MethodVisitor mv = super.visitMethod(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "getDirectPlaybackSupport",
                        "(Landroid/media/AudioFormat;Landroid/media/AudioAttributes;)I",
                        null, null);
                    mv.visitCode();
                    mv.visitInsn(Opcodes.ICONST_0);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(1, 2);
                    mv.visitEnd();
                }
                super.visitEnd();
            }
        };
        cr.accept(cv, 0);
        if(count[0] < 5) {
            throw new IllegalStateException("Expected AudioManager focus/session/devices/volume methods, patched " + count[0]);
        }
        writeClass(outDir, AUDIO_MANAGER_ENTRY, cw.toByteArray());
        System.out.println("Patched AudioManager focus/sessionId -> granted.");
    }

    private static void patchAudioSystem(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, AUDIO_SYSTEM_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        int[] count = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if("native_getMaxChannelCount".equals(name) && "()I".equals(desc)) {
                    mv.visitCode();
                    mv.visitIntInsn(Opcodes.BIPUSH, 8);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(1, 0);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if("native_getMaxSampleRate".equals(name) && "()I".equals(desc)) {
                    mv.visitCode();
                    mv.visitLdcInsn(192000);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(1, 0);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if("native_getMinSampleRate".equals(name) && "()I".equals(desc)) {
                    mv.visitCode();
                    mv.visitIntInsn(Opcodes.SIPUSH, 4000);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(1, 0);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if("getPrimaryOutputSamplingRate".equals(name) && "()I".equals(desc)) {
                    mv.visitCode();
                    mv.visitLdcInsn(48000);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(1, 0);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if("getPrimaryOutputFrameCount".equals(name) && "()I".equals(desc)) {
                    mv.visitCode();
                    mv.visitIntInsn(Opcodes.SIPUSH, 256);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(1, 0);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        if(count[0] < 5) {
            throw new IllegalStateException("Expected AudioSystem methods, patched " + count[0]);
        }
        writeClass(outDir, AUDIO_SYSTEM_ENTRY, cw.toByteArray());
        System.out.println("Patched AudioSystem (" + count[0] + " methods) -> CoreAudio limits.");
    }

    private static void patchAudioTrack(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, AUDIO_TRACK_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        int[] count = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if("native_get_output_sample_rate".equals(name) && "(I)I".equals(desc)) {
                    mv.visitCode();
                    mv.visitVarInsn(Opcodes.ILOAD, 0);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, AT_BRIDGE, "getOutputSampleRate", "(I)I", false);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(1, 1);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if("native_get_min_buff_size".equals(name) && "(III)I".equals(desc)) {
                    mv.visitCode();
                    mv.visitVarInsn(Opcodes.ILOAD, 0);
                    mv.visitVarInsn(Opcodes.ILOAD, 1);
                    mv.visitVarInsn(Opcodes.ILOAD, 2);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, AT_BRIDGE, "getMinBuffSize", "(III)I", false);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(3, 3);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if("native_setup".equals(name) && NATIVE_SETUP_DESC.equals(desc)) {
                    mv.visitCode();
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitVarInsn(Opcodes.ALOAD, 3);
                    mv.visitVarInsn(Opcodes.ALOAD, 4);
                    mv.visitVarInsn(Opcodes.ILOAD, 5);
                    mv.visitVarInsn(Opcodes.ILOAD, 6);
                    mv.visitVarInsn(Opcodes.ALOAD, 8);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, AT_BRIDGE, "setup",
                        "(Ljava/lang/Object;[ILjava/lang/Object;II[I)I", false);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(6, 17);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if(dispatchAudioTrackMethod(mv, name, desc)) {
                    count[0]++;
                    return null;
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        if(count[0] < 20) {
            throw new IllegalStateException("Expected AudioTrack methods, patched " + count[0]);
        }
        writeClass(outDir, AUDIO_TRACK_ENTRY, cw.toByteArray());
        System.out.println("Patched AudioTrack (" + count[0] + " methods) -> AudioTrackBridge.");
    }

    private static void patchSpatializer(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, SPATIALIZER_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        int[] count = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                int locals = Type.getArgumentsAndReturnSizes(desc) >> 2;
                if(("getImmersiveAudioLevel".equals(name) && "()I".equals(desc))
                        || ("isEnabled".equals(name) && "()Z".equals(desc))
                        || ("isAvailable".equals(name) && "()Z".equals(desc))
                        || ("isHeadTrackerAvailable".equals(name) && "()Z".equals(desc))
                        || ("isAvailableForDevice".equals(name)
                            && "(Landroid/media/AudioDeviceAttributes;)Z".equals(desc))
                        || ("hasHeadTracker".equals(name)
                            && "(Landroid/media/AudioDeviceAttributes;)Z".equals(desc))
                        || ("isHeadTrackerEnabled".equals(name)
                            && "(Landroid/media/AudioDeviceAttributes;)Z".equals(desc))
                        || ("canBeSpatialized".equals(name)
                            && "(Landroid/media/AudioAttributes;Landroid/media/AudioFormat;)Z".equals(desc))) {
                    mv.visitCode();
                    mv.visitInsn(Opcodes.ICONST_0);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(1, locals);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if("addOnSpatializerStateChangedListener".equals(name)
                        || "removeOnSpatializerStateChangedListener".equals(name)
                        || "addOnHeadTrackerAvailableListener".equals(name)
                        || "removeOnHeadTrackerAvailableListener".equals(name)) {
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, locals);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        if(count[0] < 10) {
            throw new IllegalStateException("Expected Spatializer methods, patched " + count[0]);
        }
        writeClass(outDir, SPATIALIZER_ENTRY, cw.toByteArray());
        System.out.println("Patched Spatializer (" + count[0] + " methods) -> disabled.");
    }

    private static void patchMediaCodecList(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, MEDIA_CODEC_LIST_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        int[] count = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if("native_init".equals(name) && "()V".equals(desc)) {
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 0);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if("native_getCodecCount".equals(name) && "()I".equals(desc)) {
                    emitStaticForward(mv, MC_BRIDGE, "getCodecCount", desc, desc);
                    count[0]++;
                    return null;
                }
                if(("getCodecName".equals(name) || "getCanonicalName".equals(name)
                        || "getAttributes".equals(name) || "getSecurityModel".equals(name)
                        || "getSupportedTypes".equals(name)
                        || "getCodecCapabilities".equals(name)
                        || "findCodecByName".equals(name))) {
                    emitStaticForward(mv, MC_BRIDGE, name, desc, desc);
                    count[0]++;
                    return null;
                }
                if("native_getGlobalSettings".equals(name) && "()Ljava/util/Map;".equals(desc)) {
                    emitStaticForward(mv, MC_BRIDGE, "getGlobalSettings", desc, desc);
                    count[0]++;
                    return null;
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        if(count[0] < 9) {
            throw new IllegalStateException("Expected MediaCodecList methods, patched " + count[0]);
        }
        writeClass(outDir, MEDIA_CODEC_LIST_ENTRY, cw.toByteArray());
        System.out.println("Patched MediaCodecList (" + count[0] + " methods) -> MediaCodecBridge.");
    }

    private static void patchMediaCodec(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, MEDIA_CODEC_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        int[] count = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if("native_init".equals(name) && "()V".equals(desc)) {
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 0);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if(dispatchMediaCodecMethod(mv, name, desc)) {
                    count[0]++;
                    return null;
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        if(count[0] < 20) {
            throw new IllegalStateException("Expected MediaCodec methods, patched " + count[0]);
        }
        writeClass(outDir, MEDIA_CODEC_ENTRY, cw.toByteArray());
        System.out.println("Patched MediaCodec (" + count[0] + " methods) -> MediaCodecBridge.");
    }

    private static void patchSurface(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, SURFACE_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        int[] count = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if(mv == null) {
                    return null;
                }
                if("isValid".equals(name) && "()Z".equals(desc)) {
                    count[0]++;
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitCode() {
                            super.visitCode();
                            Label orig = new Label();
                            mv.visitVarInsn(Opcodes.ALOAD, 0);
                            mv.visitMethodInsn(Opcodes.INVOKESTATIC, VS_BRIDGE,
                                "isSurfaceValid", "(Ljava/lang/Object;)Z", false);
                            mv.visitJumpInsn(Opcodes.IFEQ, orig);
                            mv.visitInsn(Opcodes.ICONST_1);
                            mv.visitInsn(Opcodes.IRETURN);
                            mv.visitLabel(orig);
                        }
                    };
                }
                if("release".equals(name) && "()V".equals(desc)) {
                    count[0]++;
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitCode() {
                            super.visitCode();
                            mv.visitVarInsn(Opcodes.ALOAD, 0);
                            mv.visitMethodInsn(Opcodes.INVOKESTATIC, VS_BRIDGE,
                                "releaseSurface", "(Ljava/lang/Object;)V", false);
                        }
                    };
                }
                if("setFrameRate".equals(name)) {
                    count[0]++;
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitCode() {
                            super.visitCode();
                            Label orig = new Label();
                            mv.visitVarInsn(Opcodes.ALOAD, 0);
                            mv.visitMethodInsn(Opcodes.INVOKESTATIC, VS_BRIDGE,
                                "isRegistered", "(Ljava/lang/Object;)Z", false);
                            mv.visitJumpInsn(Opcodes.IFEQ, orig);
                            mv.visitInsn(Opcodes.RETURN);
                            mv.visitLabel(orig);
                        }
                    };
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        if(count[0] < 5) {
            throw new IllegalStateException("Expected Surface methods, patched " + count[0]);
        }
        writeClass(outDir, SURFACE_ENTRY, cw.toByteArray());
        System.out.println("Patched Surface (" + count[0] + " methods) -> VideoSurfaceRegistry.");
    }

    private static void patchAssetManager(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, ASSET_MANAGER_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        int[] count = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if("openFd".equals(name)
                        && "(Ljava/lang/String;)Landroid/content/res/AssetFileDescriptor;".equals(desc)) {
                    emitOwnerInstanceForward(mv, MMR_BRIDGE, "openAssetFd",
                        "(Landroid/content/res/AssetManager;Ljava/lang/String;)Landroid/content/res/AssetFileDescriptor;",
                        desc);
                    count[0]++;
                    return null;
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        if(count[0] < 1) {
            throw new IllegalStateException("Expected AssetManager.openFd, patched " + count[0]);
        }
        writeClass(outDir, ASSET_MANAGER_ENTRY, cw.toByteArray());
        System.out.println("Patched AssetManager (" + count[0] + " methods) -> MediaMetadataBridge.");
    }

    private static void patchMediaMetadataRetriever(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, MEDIA_METADATA_RETRIEVER_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        int[] count = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if(("native_init".equals(name) || "native_setup".equals(name)) && "()V".equals(desc)) {
                    int locals = Type.getArgumentsAndReturnSizes(desc) >> 2;
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, locals);
                    mv.visitEnd();
                    count[0]++;
                    return null;
                }
                if(("native_finalize".equals(name) || "release".equals(name)) && "()V".equals(desc)) {
                    emitOwnerInstanceForward(mv, MMR_BRIDGE, "release", "(Ljava/lang/Object;)V", desc);
                    count[0]++;
                    return null;
                }
                if("setDataSource".equals(name)) {
                    if("(Ljava/lang/String;)V".equals(desc)) {
                        emitOwnerInstanceForward(mv, MMR_BRIDGE, "setDataSourcePath",
                            "(Ljava/lang/Object;Ljava/lang/String;)V", desc);
                        count[0]++;
                        return null;
                    }
                    if("(Ljava/lang/String;Ljava/util/Map;)V".equals(desc)) {
                        emitOwnerInstanceForward(mv, MMR_BRIDGE, "setDataSourcePathMap",
                            "(Ljava/lang/Object;Ljava/lang/String;Ljava/util/Map;)V", desc);
                        count[0]++;
                        return null;
                    }
                    if("(Ljava/io/FileDescriptor;JJ)V".equals(desc)) {
                        emitOwnerInstanceForward(mv, MMR_BRIDGE, "setDataSourceFd",
                            "(Ljava/lang/Object;Ljava/io/FileDescriptor;JJ)V", desc);
                        count[0]++;
                        return null;
                    }
                    if("(Ljava/io/FileDescriptor;)V".equals(desc)) {
                        emitOwnerInstanceForward(mv, MMR_BRIDGE, "setDataSourceFdSimple",
                            "(Ljava/lang/Object;Ljava/io/FileDescriptor;)V", desc);
                        count[0]++;
                        return null;
                    }
                    if("(Landroid/content/Context;Landroid/net/Uri;)V".equals(desc)) {
                        emitOwnerInstanceForward(mv, MMR_BRIDGE, "setDataSourceUri",
                            "(Ljava/lang/Object;Landroid/content/Context;Landroid/net/Uri;)V", desc);
                        count[0]++;
                        return null;
                    }
                }
                if("_getFrameAtTime".equals(name)
                        && "(JIIILandroid/media/MediaMetadataRetriever$BitmapParams;)Landroid/graphics/Bitmap;".equals(desc)) {
                    emitOwnerInstanceForward(mv, MMR_BRIDGE, "getFrameAtTime",
                        "(Ljava/lang/Object;JIIILjava/lang/Object;)Landroid/graphics/Bitmap;", desc);
                    count[0]++;
                    return null;
                }
                if("nativeExtractMetadata".equals(name) && "(I)Ljava/lang/String;".equals(desc)) {
                    emitOwnerInstanceForward(mv, MMR_BRIDGE, "extractMetadata",
                        "(Ljava/lang/Object;I)Ljava/lang/String;", desc);
                    count[0]++;
                    return null;
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        if(count[0] < 10) {
            throw new IllegalStateException("Expected MediaMetadataRetriever methods, patched " + count[0]);
        }
        writeClass(outDir, MEDIA_METADATA_RETRIEVER_ENTRY, cw.toByteArray());
        System.out.println("Patched MediaMetadataRetriever (" + count[0] + " methods) -> MediaMetadataBridge.");
    }

    private static void patchSystemDelegate(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, SYSTEM_DELEGATE_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        int[] count = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if("nanoTime".equals(name) && "()J".equals(desc)) {
                    emitStaticForward(mv, MQ_BRIDGE, "nanoTime", "()J", desc);
                    count[0]++;
                    return null;
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        if(count[0] < 1) {
            throw new IllegalStateException("Expected System_Delegate.nanoTime, patched " + count[0]);
        }
        writeClass(outDir, SYSTEM_DELEGATE_ENTRY, cw.toByteArray());
        System.out.println("Patched System_Delegate.nanoTime -> MessageQueueBridge.");
    }

    private static boolean dispatchMediaCodecMethod(MethodVisitor mv, String name, String desc) {
        switch(name) {
            case "native_setup":
                if("(Ljava/lang/String;ZZII)V".equals(desc)) {
                    mv.visitCode();
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitVarInsn(Opcodes.ALOAD, 1);
                    mv.visitVarInsn(Opcodes.ILOAD, 2);
                    mv.visitVarInsn(Opcodes.ILOAD, 3);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, MC_BRIDGE, "setup",
                        "(Ljava/lang/Object;Ljava/lang/String;ZZ)V", false);
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(4, 6);
                    mv.visitEnd();
                    return true;
                }
                return false;
            case "configure":
                if("(Landroid/media/MediaFormat;Landroid/view/Surface;Landroid/media/MediaCrypto;I)V".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "configure",
                        "(Ljava/lang/Object;Landroid/media/MediaFormat;Landroid/view/Surface;Landroid/media/MediaCrypto;I)V",
                        desc);
                    return true;
                }
                return false;
            case "setCallback":
                if("(Landroid/media/MediaCodec$Callback;Landroid/os/Handler;)V".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "setCallback",
                        "(Ljava/lang/Object;Landroid/media/MediaCodec$Callback;Landroid/os/Handler;)V",
                        desc);
                    return true;
                }
                if("(Landroid/media/MediaCodec$Callback;)V".equals(desc)) {
                    mv.visitCode();
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitVarInsn(Opcodes.ALOAD, 1);
                    mv.visitInsn(Opcodes.ACONST_NULL);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, MC_BRIDGE, "setCallback",
                        "(Ljava/lang/Object;Landroid/media/MediaCodec$Callback;Landroid/os/Handler;)V",
                        false);
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(3, 2);
                    mv.visitEnd();
                    return true;
                }
                return false;
            case "start":
            case "stop":
            case "flush":
            case "reset":
            case "release":
                if("()V".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, name, "(Ljava/lang/Object;)V", desc);
                    return true;
                }
                return false;
            case "native_finalize":
                if("()V".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "release", "(Ljava/lang/Object;)V", desc);
                    return true;
                }
                return false;
            case "dequeueInputBuffer":
                if("(J)I".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "dequeueInputBuffer",
                        "(Ljava/lang/Object;J)I", desc);
                    return true;
                }
                return false;
            case "getInputBuffer":
                if("(I)Ljava/nio/ByteBuffer;".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "getInputBuffer",
                        "(Ljava/lang/Object;I)Ljava/nio/ByteBuffer;", desc);
                    return true;
                }
                return false;
            case "queueInputBuffer":
                if("(IIIJI)V".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "queueInputBuffer",
                        "(Ljava/lang/Object;IIIJI)V", desc);
                    return true;
                }
                return false;
            case "dequeueOutputBuffer":
                if("(Landroid/media/MediaCodec$BufferInfo;J)I".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "dequeueOutputBuffer",
                        "(Ljava/lang/Object;Landroid/media/MediaCodec$BufferInfo;J)I", desc);
                    return true;
                }
                return false;
            case "getOutputBuffer":
                if("(I)Ljava/nio/ByteBuffer;".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "getOutputBuffer",
                        "(Ljava/lang/Object;I)Ljava/nio/ByteBuffer;", desc);
                    return true;
                }
                return false;
            case "releaseOutputBuffer":
                if("(IZ)V".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "releaseOutputBuffer",
                        "(Ljava/lang/Object;IZ)V", desc);
                    return true;
                }
                if("(IJ)V".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "releaseOutputBufferAtTime",
                        "(Ljava/lang/Object;IJ)V", desc);
                    return true;
                }
                return false;
            case "setOutputSurface":
                if("(Landroid/view/Surface;)V".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "setOutputSurface",
                        "(Ljava/lang/Object;Landroid/view/Surface;)V", desc);
                    return true;
                }
                return false;
            case "detachOutputSurface":
                if("()V".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "detachOutputSurface",
                        "(Ljava/lang/Object;)V", desc);
                    return true;
                }
                return false;
            case "setVideoScalingMode":
                if("(I)V".equals(desc)) {
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 2);
                    mv.visitEnd();
                    return true;
                }
                return false;
            case "setOnFrameRenderedListener":
                if("(Landroid/media/MediaCodec$OnFrameRenderedListener;Landroid/os/Handler;)V".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "setOnFrameRenderedListener",
                        "(Ljava/lang/Object;Landroid/media/MediaCodec$OnFrameRenderedListener;Landroid/os/Handler;)V",
                        desc);
                    return true;
                }
                return false;
            case "getMetrics":
                if("()Landroid/os/PersistableBundle;".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "getMetrics",
                        "(Ljava/lang/Object;)Landroid/os/PersistableBundle;", desc);
                    return true;
                }
                return false;
            case "getOutputFormat":
                if("()Landroid/media/MediaFormat;".equals(desc)
                        || "(I)Landroid/media/MediaFormat;".equals(desc)) {
                    mv.visitCode();
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, MC_BRIDGE, "getOutputFormat",
                        "(Ljava/lang/Object;)Landroid/media/MediaFormat;", false);
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(1, Type.getArgumentsAndReturnSizes(desc) >> 2);
                    mv.visitEnd();
                    return true;
                }
                return false;
            case "getFormatNative":
            case "getOutputFormatNative":
                if("(Z)Ljava/util/Map;".equals(desc) || "(I)Ljava/util/Map;".equals(desc)) {
                    mv.visitCode();
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, MC_BRIDGE, "getOutputFormatMap",
                        "(Ljava/lang/Object;)Ljava/util/Map;", false);
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(1, 2);
                    mv.visitEnd();
                    return true;
                }
                return false;
            case "getCanonicalName":
            case "getName":
                if("()Ljava/lang/String;".equals(desc)) {
                    emitOwnerInstanceForward(mv, MC_BRIDGE, "getName",
                        "(Ljava/lang/Object;)Ljava/lang/String;", desc);
                    return true;
                }
                return false;
            case "setParameters":
                if("(Landroid/os/Bundle;)V".equals(desc)) {
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 2);
                    mv.visitEnd();
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    private static boolean dispatchAudioTrackMethod(MethodVisitor mv, String name, String desc) {
        switch(name) {
            case "native_start":
                if("()V".equals(desc)) {
                    emitInstanceForward(mv, "start", "(Ljava/lang/Object;)V", desc);
                    return true;
                }
                return false;
            case "native_pause":
                if("()V".equals(desc)) {
                    emitInstanceForward(mv, "pause", "(Ljava/lang/Object;)V", desc);
                    return true;
                }
                return false;
            case "native_stop":
                if("()V".equals(desc)) {
                    emitInstanceForward(mv, "stop", "(Ljava/lang/Object;)V", desc);
                    return true;
                }
                return false;
            case "native_flush":
                if("()V".equals(desc)) {
                    emitInstanceForward(mv, "flush", "(Ljava/lang/Object;)V", desc);
                    return true;
                }
                return false;
            case "native_release":
            case "native_finalize":
                if("()V".equals(desc)) {
                    emitInstanceForward(mv, "release", "(Ljava/lang/Object;)V", desc);
                    return true;
                }
                return false;
            case "write":
                if("(Ljava/nio/ByteBuffer;II)I".equals(desc)) {
                    emitInstanceForward(mv, "writeByteBuffer",
                        "(Ljava/lang/Object;Ljava/nio/ByteBuffer;II)I", desc);
                    return true;
                }
                return false;
            case "native_write_byte":
                if("([BIIIZ)I".equals(desc)) {
                    emitInstanceForward(mv, "writeBytes", "(Ljava/lang/Object;[BIIIZ)I", desc);
                    return true;
                }
                return false;
            case "native_write_short":
                if("([SIIIZ)I".equals(desc)) {
                    emitInstanceForward(mv, "writeShorts", "(Ljava/lang/Object;[SIIIZ)I", desc);
                    return true;
                }
                return false;
            case "native_write_float":
                if("([FIIIZ)I".equals(desc)) {
                    emitInstanceForward(mv, "writeFloats", "(Ljava/lang/Object;[FIIIZ)I", desc);
                    return true;
                }
                return false;
            case "native_get_position":
                if("()I".equals(desc)) {
                    emitInstanceForward(mv, "getPosition", "(Ljava/lang/Object;)I", desc);
                    return true;
                }
                return false;
            case "native_get_timestamp":
                if("([J)I".equals(desc)) {
                    emitInstanceForward(mv, "getTimestamp", "(Ljava/lang/Object;[J)I", desc);
                    return true;
                }
                return false;
            case "native_get_latency":
                if("()I".equals(desc)) {
                    emitInstanceForward(mv, "getLatency", "(Ljava/lang/Object;)I", desc);
                    return true;
                }
                return false;
            case "native_get_buffer_size_frames":
            case "native_get_buffer_capacity_frames":
                if("()I".equals(desc)) {
                    emitInstanceForward(mv, "getBufferSizeFrames", "(Ljava/lang/Object;)I", desc);
                    return true;
                }
                return false;
            case "native_get_playback_rate":
                if("()I".equals(desc)) {
                    emitInstanceForward(mv, "getPlaybackRate", "(Ljava/lang/Object;)I", desc);
                    return true;
                }
                return false;
            case "native_get_written_frames_count":
                if("()J".equals(desc)) {
                    emitInstanceForward(mv, "getWrittenFrames", "(Ljava/lang/Object;)J", desc);
                    return true;
                }
                return false;
            case "native_setVolume":
                if("(FF)V".equals(desc)) {
                    emitInstanceForward(mv, "setVolume", "(Ljava/lang/Object;FF)V", desc);
                    return true;
                }
                return false;
            case "native_get_playback_params":
                if("()Landroid/media/PlaybackParams;".equals(desc)) {
                    emitInstanceForward(mv, "getPlaybackParams",
                        "(Ljava/lang/Object;)Landroid/media/PlaybackParams;", desc);
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    private static void emitInstanceForward(MethodVisitor mv, String targetMethod,
            String targetDesc, String origDesc) {
        emitOwnerInstanceForward(mv, AT_BRIDGE, targetMethod, targetDesc, origDesc);
    }

    private static void emitOwnerInstanceForward(MethodVisitor mv, String owner, String targetMethod,
            String targetDesc, String origDesc) {
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        int stack = 1;
        int slot = 1;
        for(Type argType : Type.getArgumentTypes(origDesc)) {
            mv.visitVarInsn(argType.getOpcode(Opcodes.ILOAD), slot);
            int sz = argType.getSize();
            stack += sz;
            slot += sz;
        }
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, owner, targetMethod, targetDesc, false);
        Type retType = Type.getReturnType(origDesc);
        mv.visitInsn(retType.getOpcode(Opcodes.IRETURN));
        mv.visitMaxs(Math.max(stack, retType.getSize()), slot);
        mv.visitEnd();
    }

    private static void emitStaticForward(MethodVisitor mv, String owner, String targetMethod,
            String targetDesc, String origDesc) {
        mv.visitCode();
        int stack = 0;
        int slot = 0;
        for(Type argType : Type.getArgumentTypes(origDesc)) {
            mv.visitVarInsn(argType.getOpcode(Opcodes.ILOAD), slot);
            int sz = argType.getSize();
            stack += sz;
            slot += sz;
        }
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, owner, targetMethod, targetDesc, false);
        Type retType = Type.getReturnType(origDesc);
        mv.visitInsn(retType.getOpcode(Opcodes.IRETURN));
        mv.visitMaxs(Math.max(stack, retType.getSize()), slot);
        mv.visitEnd();
    }

    private static void emitBridgeReturn(MethodVisitor mv, int returnOpcode, String owner,
            String name, String desc, int stack, int maxStack, int maxLocals) {
        mv.visitCode();
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, owner, name, desc, false);
        mv.visitInsn(returnOpcode);
        mv.visitMaxs(Math.max(stack, maxStack), maxLocals);
        mv.visitEnd();
    }

    private static void patchChoreographerCallbacks(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, CHOREOGRAPHER_CALLBACKS_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        boolean[] patched = {false};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if(mv == null || !"executeSafely".equals(name)
                        || !"(Ljava/lang/Object;JLcom/android/ide/common/rendering/api/ILayoutLog;)V".equals(desc)) {
                    return mv;
                }
                patched[0] = true;
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override
                    public void visitCode() {
                        super.visitCode();
                        mv.visitMethodInsn(Opcodes.INVOKESTATIC, MQ_BRIDGE,
                            "onChoreographerCallback", "()V", false);
                    }
                };
            }
        };
        cr.accept(cv, 0);
        if(!patched[0]) {
            throw new IllegalStateException("Method executeSafely not found in " + CHOREOGRAPHER_CALLBACKS_ENTRY);
        }
        writeClass(outDir, CHOREOGRAPHER_CALLBACKS_ENTRY, cw.toByteArray());
        System.out.println("Patched ChoreographerCallbacks.executeSafely -> MessageQueueBridge.");
    }

    private static void patchRenderNode(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, RENDER_NODE_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        int[] patchedCount = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if(mv == null) {
                    return null;
                }
                if("setRenderEffect".equals(name)
                        && "(Landroid/graphics/RenderEffect;)Z".equals(desc)) {
                    patchedCount[0]++;
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitCode() {
                            super.visitCode();
                            mv.visitVarInsn(Opcodes.ALOAD, 0);
                            mv.visitVarInsn(Opcodes.ALOAD, 1);
                            mv.visitMethodInsn(Opcodes.INVOKESTATIC, RE_CACHE, "onSetRenderEffect",
                                "(Landroid/graphics/RenderNode;Landroid/graphics/RenderEffect;)Landroid/graphics/RenderEffect;",
                                false);
                            mv.visitVarInsn(Opcodes.ASTORE, 1);
                        }
                    };
                }
                if("beginRecording".equals(name)
                        && "(II)Landroid/graphics/RecordingCanvas;".equals(desc)) {
                    patchedCount[0]++;
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitCode() {
                            super.visitCode();
                            Label cont = new Label();
                            mv.visitVarInsn(Opcodes.ALOAD, 0);
                            mv.visitVarInsn(Opcodes.ILOAD, 1);
                            mv.visitVarInsn(Opcodes.ILOAD, 2);
                            mv.visitMethodInsn(Opcodes.INVOKESTATIC, RE_CACHE, "onBeginRecording",
                                "(Landroid/graphics/RenderNode;II)Landroid/graphics/RecordingCanvas;",
                                false);
                            mv.visitInsn(Opcodes.DUP);
                            mv.visitJumpInsn(Opcodes.IFNULL, cont);
                            mv.visitInsn(Opcodes.ARETURN);
                            mv.visitLabel(cont);
                            mv.visitInsn(Opcodes.POP);
                        }
                    };
                }
                if("endRecording".equals(name) && "()V".equals(desc)) {
                    patchedCount[0]++;
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitCode() {
                            super.visitCode();
                            Label cont = new Label();
                            mv.visitVarInsn(Opcodes.ALOAD, 0);
                            mv.visitMethodInsn(Opcodes.INVOKESTATIC, RE_CACHE, "onEndRecording",
                                "(Landroid/graphics/RenderNode;)Z", false);
                            mv.visitJumpInsn(Opcodes.IFEQ, cont);
                            mv.visitInsn(Opcodes.RETURN);
                            mv.visitLabel(cont);
                        }
                    };
                }
                if("discardDisplayList".equals(name) && "()V".equals(desc)) {
                    patchedCount[0]++;
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitCode() {
                            super.visitCode();
                            mv.visitVarInsn(Opcodes.ALOAD, 0);
                            mv.visitMethodInsn(Opcodes.INVOKESTATIC, RE_CACHE, "onDiscard",
                                "(Landroid/graphics/RenderNode;)V", false);
                        }
                    };
                }
                return mv;
            }
        };
        cr.accept(cv, ClassReader.SKIP_FRAMES);
        if(patchedCount[0] != 4) {
            throw new IllegalStateException("Expected 4 RenderNode hooks, patched " + patchedCount[0]);
        }
        writeClass(outDir, RENDER_NODE_ENTRY, cw.toByteArray());
        System.out.println("Patched RenderNode (4 methods) -> RenderEffectCache.");
    }

    private static void patchEnvironment(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, ENVIRONMENT_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        int[] patchedCount = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                boolean isLegacy = "isExternalStorageLegacy".equals(name)
                        && ("()Z".equals(desc) || "(Ljava/io/File;)Z".equals(desc));
                boolean isManager = "isExternalStorageManager".equals(name)
                        && ("()Z".equals(desc) || "(Ljava/io/File;)Z".equals(desc));
                if(!isLegacy && !isManager) {
                    return super.visitMethod(access, name, desc, signature, exceptions);
                }
                int locals = "()Z".equals(desc) ? 0 : 1;
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                mv.visitCode();
                mv.visitInsn(isManager ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
                mv.visitInsn(Opcodes.IRETURN);
                mv.visitMaxs(1, locals);
                mv.visitEnd();
                patchedCount[0]++;
                return null;
            }
        };
        cr.accept(cv, 0);
        if(patchedCount[0] != 4) {
            throw new IllegalStateException("Expected 4 Environment hooks, patched " + patchedCount[0]);
        }
        writeClass(outDir, ENVIRONMENT_ENTRY, cw.toByteArray());
        System.out.println("Patched Environment (" + patchedCount[0] + " methods) -> storage flags.");
    }

    private static void patchSplashScreen(ZipFile zf, File outDir) throws Exception {
        byte[] mgrBytes = readEntry(zf, SPLASH_MANAGER_ENTRY);
        ClassReader mgrCr = new ClassReader(mgrBytes);
        ClassWriter mgrCw = new ClassWriter(0);
        boolean[] patched = {false, false};
        ClassVisitor mgrCv = new ClassVisitor(Opcodes.ASM9, mgrCw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if(mv == null || !"<init>".equals(name) || !"()V".equals(desc)) {
                    return mv;
                }
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mName,
                            String mDesc, boolean isInterface) {
                        if(opcode == Opcodes.INVOKEVIRTUAL
                                && "android/app/ActivityThread".equals(owner)
                                && "registerSplashScreenManager".equals(mName)) {
                            //drop arg and null ActivityThread receiver when running outside zygote
                            super.visitInsn(Opcodes.POP);
                            super.visitInsn(Opcodes.POP);
                            patched[0] = true;
                            return;
                        }
                        super.visitMethodInsn(opcode, owner, mName, mDesc, isInterface);
                    }
                };
            }
        };
        mgrCr.accept(mgrCv, 0);
        if(!patched[0]) {
            throw new IllegalStateException("registerSplashScreenManager call not found in " + SPLASH_MANAGER_ENTRY);
        }
        writeClass(outDir, SPLASH_MANAGER_ENTRY, mgrCw.toByteArray());

        byte[] implBytes = readEntry(zf, SPLASH_IMPL_ENTRY);
        ClassReader implCr = new ClassReader(implBytes);
        ClassWriter implCw = new ClassWriter(0);
        ClassVisitor implCv = new ClassVisitor(Opcodes.ASM9, implCw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                if("setSplashScreenTheme".equals(name) && "(I)V".equals(desc)) {
                    MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 2);
                    mv.visitEnd();
                    patched[1] = true;
                    return null;
                }
                return super.visitMethod(access, name, desc, signature, exceptions);
            }
        };
        implCr.accept(implCv, 0);
        if(!patched[1]) {
            throw new IllegalStateException("Method setSplashScreenTheme(I)V not found in " + SPLASH_IMPL_ENTRY);
        }
        writeClass(outDir, SPLASH_IMPL_ENTRY, implCw.toByteArray());
        System.out.println("Patched SplashScreen (SplashScreenManagerGlobal.<init>, SplashScreenImpl.setSplashScreenTheme).");
    }

    private static void patchKeyCharacterMap(ZipFile zf, File outDir) throws Exception {
        byte[] rawBytes = readEntry(zf, KEY_CHARACTER_MAP_ENTRY);
        ClassReader cr = new ClassReader(rawBytes);
        ClassWriter cw = new ClassWriter(0);
        boolean[] patched = {false};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                if("load".equals(name) && "(I)Landroid/view/KeyCharacterMap;".equals(desc)) {
                    MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                    mv.visitCode();
                    mv.visitVarInsn(Opcodes.ILOAD, 0);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, "mapk/layoutlib/ActivityBootstrap",
                        "loadKeyCharacterMap", "(I)Landroid/view/KeyCharacterMap;", false);
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(1, 1);
                    mv.visitEnd();
                    patched[0] = true;
                    return null;
                }
                return super.visitMethod(access, name, desc, signature, exceptions);
            }
        };
        cr.accept(cv, 0);
        if(!patched[0]) {
            throw new IllegalStateException("Method load(I)KeyCharacterMap not found in " + KEY_CHARACTER_MAP_ENTRY);
        }
        writeClass(outDir, KEY_CHARACTER_MAP_ENTRY, cw.toByteArray());
        System.out.println("Patched KeyCharacterMap.load -> ActivityBootstrap.loadKeyCharacterMap.");
    }

    private static byte[] readEntry(ZipFile zf, String entryName) throws Exception {
        ZipEntry entry = zf.getEntry(entryName);
        if(entry == null) {
            throw new IllegalStateException("Missing " + entryName + " in " + zf.getName());
        }
        try(InputStream in = zf.getInputStream(entry)) {
            return in.readAllBytes();
        }
    }

    private static void writeClass(File outDir, String entryName, byte[] bytes) throws Exception {
        File outFile = new File(outDir, entryName);
        File parent = outFile.getParentFile();
        if(parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        Files.write(outFile.toPath(), bytes);
    }
}
