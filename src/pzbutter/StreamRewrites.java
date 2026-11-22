package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** FastTransform bodies for the Plan 31 phase D features. Each returns null for another class shape. */
final class StreamRewrites {
    private StreamRewrites() {}

    static final String WGU = "zombie/iso/worldgen/WorldGenUtils";

    static final String ZONE = "zombie/iso/zones/Zone", ROOMDEF = "zombie/iso/RoomDef", RBTRASHED = "zombie/randomizedWorld/randomizedBuilding/RBTrashed";

    /** D11 kidsRoomMemo (1/2): randomizeBuilding is begin, trashHouse, end (end also when it throws). */
    static byte[] kidsPass(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(RBTRASHED)) return null;
        ClassDesc sf = ClassDesc.of("pzbutter.StreamFast"), self = ClassDesc.of("zombie.randomizedWorld.randomizedBuilding.RBTrashed"), bd = ClassDesc.of("zombie.iso.BuildingDef");
        MethodTypeDesc v = MethodTypeDesc.of(ConstantDescs.CD_void);
        return FastTransform.replaceBody(m, loader, "randomizeBuilding", "(Lzombie/iso/BuildingDef;)V", cb -> {
            cb.invokestatic(sf, "kidsBegin", v);
            cb.trying(b -> b.aload(0).aload(1).invokevirtual(self, "trashHouse", MethodTypeDesc.of(ConstantDescs.CD_void, bd)),
                c -> c.catchingAll(h -> h.invokestatic(sf, "kidsEnd", v).athrow()));
            cb.invokestatic(sf, "kidsEnd", v).return_();
        });
    }

    /** D11 kidsRoomMemo (2/2): isKidsRoom answers from the pass's memo first and stores what the stock scan answered. */
    static byte[] kidsRoom(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ROOMDEF)) return null;
        ClassDesc sf = ClassDesc.of("pzbutter.StreamFast");
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label ask = cb.newLabel();
                cb.aload(0).invokestatic(sf, "kidsAnswer", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_Object)).dup().iflt(ask).ireturn().labelBinding(ask).pop();
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.ReturnInstruction r && r.opcode() == java.lang.classfile.Opcode.IRETURN)
                    cb.dup().aload(0).swap().invokestatic(sf, "kidsStore", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_boolean));
                cb.with(e);
            }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("isKidsRoom") && x.methodType().equalsString("()Z"), ct));
    }

    /**
     * D10 zoneEdgePrefilter: in Zone.lineSegmentIntersects and polylineOutlineSegmentIntersects, an edge whose bounding box (plus a tile) misses
     * the tested segment's skips the intersection arithmetic. Stock fall-through stays.
     */
    static byte[] zoneEdges(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ZONE)) return null;
        ClassDesc sf = ClassDesc.of("pzbutter.StreamFast");
        MethodTypeDesc t8 = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_float, ConstantDescs.CD_float, ConstantDescs.CD_float, ConstantDescs.CD_float,
            ConstantDescs.CD_float, ConstantDescs.CD_float, ConstantDescs.CD_float, ConstantDescs.CD_float);
        int[] seen = {0};
        // {first edge point slot (x), last slot of the edge, loop counter slot}
        java.util.function.Function<int[], java.lang.classfile.CodeTransform> mk = s -> new java.lang.classfile.CodeTransform() {
            java.lang.classfile.Label skip;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.IncrementInstruction i && i.slot() == s[2] && i.constant() == 2 && skip != null) cb.labelBinding(skip);
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.StoreInstruction st && st.slot() == s[1] && st.typeKind() == java.lang.classfile.TypeKind.FLOAT && skip == null) {
                    skip = cb.newLabel();
                    seen[0]++;
                    cb.fload(1).fload(2).fload(3).fload(4).fload(s[0]).fload(s[0] + 1).fload(s[0] + 2).fload(s[0] + 3)
                        .invokestatic(sf, "edgeOutside", t8).ifne(skip);
                }
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent() && mm.methodType().equalsString("(FFFF)Z")) {
                String n = mm.methodName().stringValue();
                int[] s = n.equals("lineSegmentIntersects") ? new int[] {9, 12, 8} : n.equals("polylineOutlineSegmentIntersects") ? new int[] {10, 13, 9} : null;
                if (s != null) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(mk.apply(s))); return; }
            }
            cb.with(e);
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, body);
        return seen[0] == 2 ? out : null;
    }

    /** D8 worldgenPatternCache: canPlace(List, String) answers from StreamFast.canPlace. */
    static byte[] canPlace(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(WGU)) return null;
        ClassDesc sf = ClassDesc.of("pzbutter.StreamFast"), list = ClassDesc.of("java.util.List");
        return FastTransform.replaceBody(m, loader, "canPlace", "(Ljava/util/List;Ljava/lang/String;)Z",
            cb -> cb.aload(1).aload(2).invokestatic(sf, "canPlace", MethodTypeDesc.of(ConstantDescs.CD_boolean, list, ConstantDescs.CD_String)).ireturn());
    }
}
