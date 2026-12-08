package mapk.apk;

import com.googlecode.d2j.DexConstants;
import com.googlecode.d2j.DexLabel;
import com.googlecode.d2j.Method;
import com.googlecode.d2j.Proto;
import com.googlecode.d2j.node.DexClassNode;
import com.googlecode.d2j.node.DexCodeNode;
import com.googlecode.d2j.node.DexFileNode;
import com.googlecode.d2j.node.DexMethodNode;
import com.googlecode.d2j.node.TryCatchNode;
import com.googlecode.d2j.node.insn.BaseSwitchStmtNode;
import com.googlecode.d2j.node.insn.ConstStmtNode;
import com.googlecode.d2j.node.insn.DexLabelStmtNode;
import com.googlecode.d2j.node.insn.DexStmtNode;
import com.googlecode.d2j.node.insn.FieldStmtNode;
import com.googlecode.d2j.node.insn.JumpStmtNode;
import com.googlecode.d2j.node.insn.MethodStmtNode;
import com.googlecode.d2j.node.insn.Stmt0RNode;
import com.googlecode.d2j.node.insn.Stmt1RNode;
import com.googlecode.d2j.node.insn.Stmt2R1NNode;
import com.googlecode.d2j.node.insn.Stmt2RNode;
import com.googlecode.d2j.node.insn.Stmt3RNode;
import com.googlecode.d2j.node.insn.TypeStmtNode;
import com.googlecode.d2j.reader.Op;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

public final class R8ConstructorFixer {
    public static final class R8CtorTag {
    }

    private static final String MARKER_PREFIX = "__mapk_r8_ctor__/";
    private static final String TAG_DEX_TYPE = "Lmapk/apk/R8ConstructorFixer$R8CtorTag;";
    private static final String CONFLICT = "<conflict>";
    private static final String THIS_SENTINEL = "<this>";

    private static final class TryRange {
        final int start;
        final int end;
        final int[] handlers;

        TryRange(int start, int end, int[] handlers) {
            this.start = start;
            this.end = end;
            this.handlers = handlers;
        }
    }

    private R8ConstructorFixer() {
    }

    public static int repair(DexFileNode fileNode) {
        if(fileNode == null || fileNode.clzs == null) {
            return 0;
        }
        Map<String, DexClassNode> byName = new HashMap<>();
        Set<String> originalCtors = new HashSet<>();
        for(DexClassNode cls : fileNode.clzs) {
            byName.put(cls.className, cls);
            if(cls.methods == null) {
                continue;
            }
            for(DexMethodNode m : cls.methods) {
                if("<init>".equals(m.method.getName())) {
                    originalCtors.add(cls.className + " " + m.method.getDesc());
                }
            }
        }

        Map<String, String> synthCtors = new HashMap<>();
        int fixCount = 0;

        for(DexClassNode cls : fileNode.clzs) {
            if(cls.methods == null) {
                continue;
            }
            int origMethodCount = cls.methods.size();
            for(int mi = 0; mi < origMethodCount; mi++) {
                DexMethodNode m = cls.methods.get(mi);
                if(m.codeNode == null || m.codeNode.stmts == null) {
                    continue;
                }
                boolean isCtor = "<init>".equals(m.method.getName())
                    && (m.access & DexConstants.ACC_STATIC) == 0;
                int thisReg = isCtor
                    ? m.codeNode.totalRegister - countParamSlots(m.method.getParameterTypes(), true)
                    : -1;
                fixCount += repairMethod(cls, m, isCtor, thisReg, byName, originalCtors, synthCtors);
            }
        }
        return fixCount;
    }

    private static int repairMethod(DexClassNode cls, DexMethodNode m, boolean isCtor, int thisReg,
            Map<String, DexClassNode> byName, Set<String> originalCtors, Map<String, String> synthCtors) {
        int fixCount = 0;
        List<DexStmtNode> stmts = m.codeNode.stmts;
        if(stmts.isEmpty()) {
            return 0;
        }

        Map<DexLabel, Integer> labelToIndex = new HashMap<>();
        for(int i = 0; i < stmts.size(); i++) {
            DexStmtNode s = stmts.get(i);
            if(s instanceof DexLabelStmtNode) {
                labelToIndex.put(((DexLabelStmtNode) s).label, i);
            }
        }

        Map<Integer, Map<Integer, String>> labelInStates = new HashMap<>();
        Deque<Integer> worklist = new ArrayDeque<>();
        labelInStates.put(0, new HashMap<>());
        if(isCtor && thisReg >= 0) {
            labelInStates.get(0).put(thisReg, THIS_SENTINEL);
        }
        worklist.add(0);

        List<TryRange> tryRanges = new ArrayList<>();
        if(m.codeNode.tryStmts != null) {
            for(TryCatchNode tc : m.codeNode.tryStmts) {
                Integer sIdx = labelToIndex.get(tc.start);
                Integer eIdx = labelToIndex.get(tc.end);
                if(sIdx == null || eIdx == null || tc.handler == null || tc.handler.length < 1) {
                    continue;
                }
                List<Integer> valid = new ArrayList<>(tc.handler.length);
                for(DexLabel h : tc.handler) {
                    Integer hIdx = labelToIndex.get(h);
                    if(hIdx != null) {
                        valid.add(hIdx);
                    }
                }
                if(valid.isEmpty()) {
                    continue;
                }
                int[] handlers = new int[valid.size()];
                for(int j = 0; j < valid.size(); j++) {
                    handlers[j] = valid.get(j);
                }
                tryRanges.add(new TryRange(sIdx, eIdx, handlers));
            }
        }

        Map<Integer, String> invokeAllocType = new HashMap<>();
        int maxVisits = Math.max(1024, stmts.size() * 8);
        int visits = 0;

        while(!worklist.isEmpty() && visits < maxVisits) {
            visits++;
            int startIdx = worklist.poll();
            Map<Integer, String> state = new HashMap<>(labelInStates.get(startIdx));

            for(int i = startIdx; i < stmts.size(); i++) {
                DexStmtNode stmt = stmts.get(i);
                if(i > startIdx && stmt instanceof DexLabelStmtNode) {
                    mergeInto(labelInStates, i, state, worklist);
                    break;
                }
                if(!tryRanges.isEmpty()) {
                    for(int ti = 0; ti < tryRanges.size(); ti++) {
                        TryRange tr = tryRanges.get(ti);
                        if(i >= tr.start && i < tr.end) {
                            for(int hIdx : tr.handlers) {
                                mergeInto(labelInStates, hIdx, state, worklist);
                            }
                        }
                    }
                }
                if(stmt.op == Op.RETURN_VOID || stmt.op == Op.RETURN || stmt.op == Op.RETURN_WIDE
                        || stmt.op == Op.RETURN_OBJECT || stmt.op == Op.THROW) {
                    break;
                }
                if(stmt instanceof JumpStmtNode) {
                    JumpStmtNode js = (JumpStmtNode) stmt;
                    Integer target = labelToIndex.get(js.label);
                    if(target != null) {
                        mergeInto(labelInStates, target, state, worklist);
                    }
                    if(stmt.op == Op.GOTO || stmt.op == Op.GOTO_16 || stmt.op == Op.GOTO_32) {
                        break;
                    }
                    continue;
                }
                if(stmt instanceof BaseSwitchStmtNode) {
                    BaseSwitchStmtNode ss = (BaseSwitchStmtNode) stmt;
                    if(ss.labels != null) {
                        for(DexLabel lbl : ss.labels) {
                            Integer target = labelToIndex.get(lbl);
                            if(target != null) {
                                mergeInto(labelInStates, target, state, worklist);
                            }
                        }
                    }
                    continue;
                }
                if(stmt instanceof TypeStmtNode) {
                    TypeStmtNode ts = (TypeStmtNode) stmt;
                    if(ts.op == Op.NEW_INSTANCE) {
                        state.put(ts.a, ts.type);
                    } else {
                        state.remove(ts.a);
                    }
                    continue;
                }
                if(stmt instanceof Stmt2RNode) {
                    Stmt2RNode s2 = (Stmt2RNode) stmt;
                    if(s2.op == Op.MOVE_OBJECT || s2.op == Op.MOVE_OBJECT_FROM16 || s2.op == Op.MOVE_OBJECT_16) {
                        String tracked = state.get(s2.b);
                        if(tracked != null) {
                            state.put(s2.a, tracked);
                        } else {
                            state.remove(s2.a);
                        }
                    } else {
                        state.remove(s2.a);
                    }
                    continue;
                }
                if(stmt instanceof ConstStmtNode) {
                    state.remove(((ConstStmtNode) stmt).a);
                    continue;
                }
                if(stmt instanceof Stmt1RNode) {
                    Stmt1RNode s1 = (Stmt1RNode) stmt;
                    if(s1.op == Op.MOVE_RESULT || s1.op == Op.MOVE_RESULT_WIDE
                            || s1.op == Op.MOVE_RESULT_OBJECT || s1.op == Op.MOVE_EXCEPTION) {
                        state.remove(s1.a);
                    }
                    continue;
                }
                if(stmt instanceof FieldStmtNode) {
                    FieldStmtNode fs = (FieldStmtNode) stmt;
                    String opName = fs.op != null ? fs.op.name() : "";
                    if(opName.startsWith("IGET") || opName.startsWith("SGET")) {
                        state.remove(fs.a);
                    }
                    continue;
                }
                if(stmt instanceof Stmt3RNode) {
                    state.remove(((Stmt3RNode) stmt).a);
                    continue;
                }
                if(stmt instanceof Stmt2R1NNode) {
                    state.remove(((Stmt2R1NNode) stmt).distReg);
                    continue;
                }
                if(stmt instanceof MethodStmtNode
                        && (stmt.op == Op.INVOKE_DIRECT || stmt.op == Op.INVOKE_DIRECT_RANGE)) {
                    MethodStmtNode ms = (MethodStmtNode) stmt;
                    if(!"<init>".equals(ms.method.getName()) || ms.args == null || ms.args.length < 1) {
                        continue;
                    }
                    int recvReg = ms.args[0];
                    String alloc = state.remove(recvReg);
                    if(alloc != null) {
                        if(!invokeAllocType.containsKey(i)) {
                            invokeAllocType.put(i, alloc);
                        } else if(!Objects.equals(invokeAllocType.get(i), alloc)) {
                            invokeAllocType.put(i, CONFLICT);
                        }
                    }
                }
            }
        }

        for(int i = 0; i < stmts.size(); i++) {
            DexStmtNode stmt = stmts.get(i);
            if(!(stmt instanceof MethodStmtNode)
                    || (stmt.op != Op.INVOKE_DIRECT && stmt.op != Op.INVOKE_DIRECT_RANGE)) {
                continue;
            }
            MethodStmtNode ms = (MethodStmtNode) stmt;
            if(!"<init>".equals(ms.method.getName()) || ms.args == null || ms.args.length < 1) {
                continue;
            }
            int recvReg = ms.args[0];
            String allocType = invokeAllocType.get(i);
            boolean isThisRecv = isCtor && (THIS_SENTINEL.equals(allocType)
                || (allocType == null && recvReg == thisReg));
            if(isThisRecv && !cls.className.equals(ms.method.getOwner())
                    && cls.superClass != null && !cls.superClass.equals(ms.method.getOwner())) {
                if(byName.containsKey(cls.superClass)) {
                    String resolved = ensureForwardingCtor(cls.superClass, ms.method.getOwner(),
                        ms.method.getProto(), byName, originalCtors, synthCtors, 0);
                    if(resolved != null) {
                        stmts.set(i, new MethodStmtNode(ms.op, ms.args,
                            new Method(resolved, "<init>", ms.method.getProto())));
                        fixCount++;
                    }
                }
                continue;
            }
            if(allocType != null && !CONFLICT.equals(allocType) && !THIS_SENTINEL.equals(allocType)
                    && !allocType.equals(ms.method.getOwner()) && byName.containsKey(allocType)) {
                String resolved = ensureForwardingCtor(allocType, ms.method.getOwner(),
                    ms.method.getProto(), byName, originalCtors, synthCtors, 0);
                if(resolved != null) {
                    stmts.set(i, new MethodStmtNode(ms.op, ms.args,
                        new Method(resolved, "<init>", ms.method.getProto())));
                    fixCount++;
                }
            }
        }
        return fixCount;
    }

    private static void mergeInto(Map<Integer, Map<Integer, String>> table, int idx,
            Map<Integer, String> incoming, Deque<Integer> worklist) {
        Map<Integer, String> existing = table.get(idx);
        if(existing == null) {
            table.put(idx, new HashMap<>(incoming));
            worklist.add(idx);
            return;
        }
        boolean changed = false;
        for(Map.Entry<Integer, String> entry : existing.entrySet()) {
            String curVal = entry.getValue();
            if(CONFLICT.equals(curVal)) {
                continue;
            }
            String incVal = incoming.get(entry.getKey());
            if(!Objects.equals(curVal, incVal)) {
                entry.setValue(CONFLICT);
                changed = true;
            }
        }
        if(changed) {
            worklist.add(idx);
        }
    }

    private static String ensureForwardingCtor(String clsName, String targetOwner, Proto proto,
            Map<String, DexClassNode> byName, Set<String> originalCtors,
            Map<String, String> synthCtors, int depth) {
        if(depth > 16) {
            return null;
        }
        DexClassNode cls = byName.get(clsName);
        if(cls == null || cls.superClass == null) {
            return null;
        }

        String superCallOwner;
        if(cls.superClass.equals(targetOwner)) {
            superCallOwner = cls.superClass;
        } else if(byName.containsKey(cls.superClass)) {
            superCallOwner = ensureForwardingCtor(cls.superClass, targetOwner, proto,
                byName, originalCtors, synthCtors, depth + 1);
            if(superCallOwner == null) {
                return null;
            }
        } else {
            return null;
        }

        String plainKey = clsName + " " + proto.getDesc();
        if(!originalCtors.contains(plainKey)) {
            String existingTarget = synthCtors.get(plainKey);
            if(existingTarget == null) {
                synthesizeCtor(cls, proto, superCallOwner, false);
                synthCtors.put(plainKey, superCallOwner);
                return clsName;
            }
            if(existingTarget.equals(superCallOwner)) {
                return clsName;
            }
        }

        Proto taggedProto = appendTag(proto);
        String tagKey = clsName + " " + taggedProto.getDesc();
        if(!synthCtors.containsKey(tagKey)) {
            synthesizeCtor(cls, taggedProto, superCallOwner, true);
            synthCtors.put(tagKey, superCallOwner);
        }
        return "L" + MARKER_PREFIX + clsName.substring(1);
    }

    private static void synthesizeCtor(DexClassNode cls, Proto ctorProto, String superCallOwner, boolean dropTrailingTag) {
        if(cls.methods == null) {
            cls.methods = new ArrayList<>();
        }
        int totalSlots = countParamSlots(ctorProto.getParameterTypes(), true);
        int callSlots = dropTrailingTag ? totalSlots - 1 : totalSlots;
        int[] callArgs = new int[callSlots];
        for(int k = 0; k < callSlots; k++) {
            callArgs[k] = k;
        }

        Proto superProto = dropTrailingTag ? stripTag(ctorProto) : ctorProto;
        Op invokeOp = callSlots <= 5 ? Op.INVOKE_DIRECT : Op.INVOKE_DIRECT_RANGE;

        DexMethodNode ctor = new DexMethodNode(
            DexConstants.ACC_PUBLIC | DexConstants.ACC_CONSTRUCTOR | DexConstants.ACC_SYNTHETIC,
            new Method(cls.className, "<init>", ctorProto)
        );
        DexCodeNode code = new DexCodeNode();
        code.totalRegister = totalSlots;
        code.stmts.add(new MethodStmtNode(invokeOp, callArgs, new Method(superCallOwner, "<init>", superProto)));
        code.stmts.add(new Stmt0RNode(Op.RETURN_VOID));
        ctor.codeNode = code;
        cls.methods.add(ctor);
    }

    private static Proto appendTag(Proto proto) {
        String[] orig = proto.getParameterTypes();
        String[] next = new String[orig.length + 1];
        System.arraycopy(orig, 0, next, 0, orig.length);
        next[orig.length] = TAG_DEX_TYPE;
        return new Proto(next, proto.getReturnType());
    }

    private static Proto stripTag(Proto proto) {
        String[] orig = proto.getParameterTypes();
        String[] next = new String[Math.max(0, orig.length - 1)];
        System.arraycopy(orig, 0, next, 0, next.length);
        return new Proto(next, proto.getReturnType());
    }

    private static int countParamSlots(String[] paramTypes, boolean includeThis) {
        int slots = includeThis ? 1 : 0;
        if(paramTypes != null) {
            for(String pt : paramTypes) {
                slots += ("J".equals(pt) || "D".equals(pt)) ? 2 : 1;
            }
        }
        return slots;
    }

    public static ClassVisitor unwrapMarkersVisitor(ClassVisitor delegate) {
        return new ClassVisitor(Opcodes.ASM9, delegate) {
            @Override
            public void visit(int version, int access, String name, String signature,
                    String superName, String[] interfaces) {
                if((version & 0xFFFF) < Opcodes.V1_8) {
                    version = Opcodes.V1_8;
                }
                super.visit(version, access, name, signature, superName, interfaces);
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
                    public void visitTypeInsn(int opcode, String type) {
                        if(type != null && type.startsWith(MARKER_PREFIX)) {
                            type = type.substring(MARKER_PREFIX.length());
                        }
                        super.visitTypeInsn(opcode, type);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mName,
                            String mDesc, boolean isInterface) {
                        if(owner != null && owner.startsWith(MARKER_PREFIX) && "<init>".equals(mName)) {
                            super.visitInsn(Opcodes.ACONST_NULL);
                            owner = owner.substring(MARKER_PREFIX.length());
                            mDesc = mDesc.replace(")V", TAG_DEX_TYPE + ")V");
                        }
                        super.visitMethodInsn(opcode, owner, mName, mDesc, isInterface);
                    }

                    @Override
                    public void visitLocalVariable(String varName, String varDesc, String varSig,
                            org.objectweb.asm.Label start, org.objectweb.asm.Label end, int index) {
                        if(varDesc != null && varDesc.contains(MARKER_PREFIX)) {
                            varDesc = varDesc.replace("L" + MARKER_PREFIX, "L");
                        }
                        super.visitLocalVariable(varName, varDesc, varSig, start, end, index);
                    }
                };
            }
        };
    }
}
