package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** FastTransform bodies for the Plan 31 zombie features. Each returns null for another class shape. */
final class ZombieRewrites {
    private ZombieRewrites() {}

    static final String ZOMBIE = "zombie/characters/IsoZombie";

    private static boolean isGetActionGroup(java.lang.classfile.CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKESTATIC
            && i.owner().asInternalName().equals("zombie/characters/action/ActionGroup") && i.name().equalsString("getActionGroup")
            && i.type().equalsString("(Ljava/lang/String;)Lzombie/characters/action/ActionGroup;");
    }

    /** B1: every ActionGroup.getActionGroup(String) in IsoZombie becomes ZombieMemo.actionGroup + a cast. */
    static byte[] actionGroup(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ZOMBIE)) return null;
        long sites = m.methods().stream().flatMap(mm -> mm.code().stream()).flatMap(c -> c.elementList().stream()).filter(ZombieRewrites::isGetActionGroup).count();
        if (sites == 0) return null;
        ClassDesc memo = ClassDesc.of("pzbutter.ZombieMemo"), ag = ClassDesc.of("zombie.characters.action.ActionGroup");
        CodeTransform ct = (cb, e) -> {
            if (!isGetActionGroup(e)) { cb.with(e); return; }
            cb.invokestatic(memo, "actionGroup", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_String)).checkcast(ag);
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(ct));
    }

    private static boolean isParamUpdate(java.lang.classfile.CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKEVIRTUAL
            && i.owner().asInternalName().equals("zombie/audio/FMODParameterList") && i.name().equalsString("update") && i.type().equalsString("()V");
    }

    /** B10: updateEmitter's parameter-list update becomes ZombiePatches.onParams(list, this); the rest of the body is stock. */
    static byte[] emitterParams(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/characters/IsoGameCharacter")) return null;
        var mm = m.methods().stream().filter(x -> x.methodName().equalsString("updateEmitter") && x.methodType().equalsString("()V")).findFirst().orElse(null);
        if (mm == null || mm.code().isEmpty() || mm.code().get().elementList().stream().filter(ZombieRewrites::isParamUpdate).count() != 1) return null;
        ClassDesc list = ClassDesc.of("zombie.audio.FMODParameterList"), chr = ClassDesc.of("zombie.characters.IsoGameCharacter");
        CodeTransform ct = (cb, e) -> {
            if (!isParamUpdate(e)) { cb.with(e); return; }
            cb.aload(0).invokestatic(ClassDesc.of("pzbutter.ZombiePatches"), "onParams", MethodTypeDesc.of(ConstantDescs.CD_void, list, chr));
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("updateEmitter") && x.methodType().equalsString("()V"), ct));
    }

    /** B15: renderlast's inventory walk is skipped when ZombieMemo.renderLastSafe(): the null test that guards the loop also jumps on safe. */
    static byte[] renderLast(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/characters/IsoGameCharacter")) return null;
        var mm = m.methods().stream().filter(x -> x.methodName().equalsString("renderlast") && x.methodType().equalsString("()V")).findFirst().orElse(null);
        if (mm == null || mm.code().isEmpty()) return null;
        var els = mm.code().get().elementList();
        int sites = 0;
        for (int i = 1; i < els.size(); i++)
            if (isInventoryNullTest(els.get(i - 1), els.get(i))) sites++;
        if (sites != 1) return null;
        java.util.concurrent.atomic.AtomicReference<java.lang.classfile.CodeElement> prev = new java.util.concurrent.atomic.AtomicReference<>();
        CodeTransform ct = (cb, e) -> {
            var p = prev.getAndSet(e);
            cb.with(e);
            if (p != null && isInventoryNullTest(p, e)) {
                var br = (java.lang.classfile.instruction.BranchInstruction) e;
                cb.invokestatic(ClassDesc.of("pzbutter.ZombieMemo"), "renderLastSafe", MethodTypeDesc.of(ConstantDescs.CD_boolean)).ifne(br.target());
            }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("renderlast") && x.methodType().equalsString("()V"), ct));
    }

    private static boolean isInventoryNullTest(java.lang.classfile.CodeElement a, java.lang.classfile.CodeElement b) {
        return a instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETFIELD
            && f.owner().asInternalName().equals("zombie/characters/IsoGameCharacter") && f.name().equalsString("inventory")
            && b instanceof java.lang.classfile.instruction.BranchInstruction br && br.opcode() == java.lang.classfile.Opcode.IFNULL;
    }

    /** B4a: State.Param.get(character, supplier) = ZombieMemo.paramGet(character.getStateMachineParams(fromClazz), this, supplier). */
    static byte[] paramGet(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/ai/State$Param")) return null;
        ClassDesc param = ClassDesc.of("zombie.ai.State$Param"), chr = ClassDesc.of("zombie.characters.IsoGameCharacter"),
            map = ClassDesc.of("java.util.Map"), sup = ClassDesc.of("java.util.function.Supplier");
        return FastTransform.replaceBody(m, loader, "get", "(Lzombie/characters/IsoGameCharacter;Ljava/util/function/Supplier;)Ljava/lang/Object;",
            cb -> cb.aload(1).aload(0).getfield(param, "fromClazz", ConstantDescs.CD_Class)
                .invokevirtual(chr, "getStateMachineParams", MethodTypeDesc.of(map, ConstantDescs.CD_Class))
                .aload(0).aload(2)
                .invokestatic(ClassDesc.of("pzbutter.ZombieMemo"), "paramGet", MethodTypeDesc.of(ConstantDescs.CD_Object, map, ConstantDescs.CD_Object, sup))
                .areturn());
    }

    /**
     * B4b: IsoZombie remembers the last (class, map) pair of getStateMachineParams(Class) in two injected fields. The map is only
     * cleared, never replaced, so the pair cannot go stale. Needs ecsLookupFast (the spec's gate); another shape returns null.
     */
    static byte[] paramMemo(byte[] classFile, ClassLoader loader) {
        if (!Settings.flag("ecsLookupFast")) return null;
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ZOMBIE)) return null;
        if (m.methods().stream().anyMatch(x -> x.methodName().equalsString("getStateMachineParams"))) return null;
        if (m.fields().stream().anyMatch(x -> x.fieldName().equalsString("pzb$paramClass"))) return null;
        ClassDesc zom = ClassDesc.of("zombie.characters.IsoZombie"), chr = ClassDesc.of("zombie.characters.IsoGameCharacter"), map = ClassDesc.of("java.util.Map");
        MethodTypeDesc get = MethodTypeDesc.of(map, ConstantDescs.CD_Class);
        ClassTransform add = ClassTransform.endHandler(cb -> {
            cb.withField("pzb$paramClass", ConstantDescs.CD_Class, java.lang.classfile.ClassFile.ACC_PUBLIC | java.lang.classfile.ClassFile.ACC_TRANSIENT | java.lang.classfile.ClassFile.ACC_SYNTHETIC);
            cb.withField("pzb$paramMap", map, java.lang.classfile.ClassFile.ACC_PUBLIC | java.lang.classfile.ClassFile.ACC_TRANSIENT | java.lang.classfile.ClassFile.ACC_SYNTHETIC);
            cb.withMethodBody("getStateMachineParams", get, java.lang.classfile.ClassFile.ACC_PUBLIC, code -> {
                java.lang.classfile.Label miss = code.newLabel();
                code.aload(0).getfield(zom, "pzb$paramClass", ConstantDescs.CD_Class).aload(1).if_acmpne(miss)
                    .aload(0).getfield(zom, "pzb$paramMap", map).areturn()
                    .labelBinding(miss)
                    .aload(0).aload(1).invokespecial(chr, "getStateMachineParams", get).astore(2)
                    .aload(0).aload(1).putfield(zom, "pzb$paramClass", ConstantDescs.CD_Class)
                    .aload(0).aload(2).putfield(zom, "pzb$paramMap", map)
                    .aload(2).areturn();
            });
        });
        return WorkerTransform.classFile(loader).transformClass(m, add);
    }

    static final String ANIMPLAYER = "zombie/core/skinnedmodel/animation/AnimationPlayer";

    private static boolean isControllerPut(java.lang.classfile.CodeElement e) {
        return e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.PUTFIELD
            && f.owner().asInternalName().equals(ANIMPLAYER) && f.name().equalsString("ragdollController");
    }

    /** B5a: each write of AnimationPlayer.ragdollController first reports (new, old) to ZombieMemo.ragdollChanged. */
    static byte[] ragdollWrites(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ANIMPLAYER)) return null;
        long sites = m.methods().stream().flatMap(mm -> mm.code().stream()).flatMap(c -> c.elementList().stream()).filter(ZombieRewrites::isControllerPut).count();
        if (sites != 2) return null;
        ClassDesc ap = ClassDesc.of("zombie.core.skinnedmodel.animation.AnimationPlayer"), rc = ClassDesc.of("zombie.core.physics.RagdollController");
        CodeTransform ct = (cb, e) -> {
            if (!isControllerPut(e)) { cb.with(e); return; }
            cb.dup().aload(0).getfield(ap, "ragdollController", rc)
                .invokestatic(ClassDesc.of("pzbutter.ZombieMemo"), "ragdollChanged", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_Object));
            cb.with(e);
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(ct));
    }

    /** B5b: isRagdoll, isRagdollSimulationActive and isFullyRagdolling return false at once while no controller exists. */
    static byte[] ragdollGate(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/characters/IsoGameCharacter")) return null;
        java.util.Set<String> names = java.util.Set.of("isRagdoll", "isRagdollSimulationActive", "isFullyRagdolling");
        if (m.methods().stream().filter(x -> names.contains(x.methodName().stringValue()) && x.methodType().equalsString("()Z")).count() != 3) return null;
        CodeTransform ct = new CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label go = cb.newLabel();
                cb.invokestatic(ClassDesc.of("pzbutter.ZombieMemo"), "ragdollNone", MethodTypeDesc.of(ConstantDescs.CD_boolean)).ifeq(go).iconst_0().ireturn().labelBinding(go);
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> names.contains(x.methodName().stringValue()) && x.methodType().equalsString("()Z"), ct));
    }

    /** B7: AnimationPlayer.getSkinningBoneIndex(String,int) tries the per-player Bone memo first on the main thread; stock body follows. */
    static byte[] boneIndex(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ANIMPLAYER)) return null;
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("getSkinningBoneIndex") && x.methodType().equalsString("(Ljava/lang/String;I)I"))) return null;
        if (m.fields().stream().anyMatch(x -> x.fieldName().equalsString("pzb$bone"))) return null;
        ClassDesc ap = ClassDesc.of("zombie.core.skinnedmodel.animation.AnimationPlayer"), bone = ClassDesc.of("pzbutter.ZombieMemo$Bone"),
            hm = ClassDesc.of("java.util.HashMap"), memo = ClassDesc.of("pzbutter.ZombieMemo");
        CodeTransform ct = new CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label stock = cb.newLabel(), have = cb.newLabel();
                cb.invokestatic(memo, "boneMain", MethodTypeDesc.of(ConstantDescs.CD_boolean)).ifeq(stock)
                    .aload(0).getfield(ap, "pzb$bone", bone).dup().ifnonnull(have).pop()
                    .aload(0).new_(bone).dup().invokespecial(bone, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void)).dup_x1().putfield(ap, "pzb$bone", bone)
                    .labelBinding(have)
                    .aload(0).invokevirtual(ap, "getSkinningBoneIndices", MethodTypeDesc.of(hm)).aload(1).iload(2)
                    .invokevirtual(bone, "index", MethodTypeDesc.of(ConstantDescs.CD_int, hm, ConstantDescs.CD_String, ConstantDescs.CD_int)).ireturn()
                    .labelBinding(stock);
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        ClassTransform body = ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("getSkinningBoneIndex") && x.methodType().equalsString("(Ljava/lang/String;I)I"), ct);
        ClassTransform field = ClassTransform.endHandler(cb -> cb.withField("pzb$bone", bone,
            java.lang.classfile.ClassFile.ACC_PUBLIC | java.lang.classfile.ClassFile.ACC_TRANSIENT | java.lang.classfile.ClassFile.ACC_SYNTHETIC));
        return WorkerTransform.classFile(loader).transformClass(m, body.andThen(field));
    }

    /** B17: PropertyContainer.get/has(IsoPropertyType) ask ZombieMemo.propId(type) for the id instead of the alias map's name table. */
    static byte[] propId(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/core/properties/PropertyContainer")) return null;
        String getD = "(Lzombie/core/properties/IsoPropertyType;)Ljava/lang/String;", hasD = "(Lzombie/core/properties/IsoPropertyType;)Z";
        ClassDesc pc = ClassDesc.of("zombie.core.properties.PropertyContainer"), map = ClassDesc.of("zombie.core.TilePropertyAliasMap"),
            memo = ClassDesc.of("pzbutter.ZombieMemo");
        MethodTypeDesc idOf = MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_Object);
        byte[] a = FastTransform.replaceBody(m, loader, "get", getD, cb -> {
            java.lang.classfile.Label has = cb.newLabel();
            cb.aload(1).invokestatic(memo, "propId", idOf).istore(2)
                .aload(0).iload(2).i2s().invokevirtual(pc, "containsKey", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_short)).ifne(has)
                .aconst_null().areturn().labelBinding(has)
                .getstatic(map, "instance", map).iload(2).aload(0).iload(2).i2s()
                .invokevirtual(pc, "get", MethodTypeDesc.of(ConstantDescs.CD_short, ConstantDescs.CD_short))
                .invokevirtual(map, "getPropertyValueString", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_int)).areturn();
        });
        if (a == null) return null;
        return FastTransform.replaceBody(java.lang.classfile.ClassFile.of().parse(a), loader, "has", hasD,
            cb -> cb.aload(0).aload(1).invokestatic(memo, "propId", idOf).i2s()
                .invokevirtual(pc, "containsKey", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_short)).ireturn());
    }
}
