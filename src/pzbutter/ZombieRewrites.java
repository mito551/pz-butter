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
    static final String WSM = "zombie/WorldSoundManager";

    /**
     * worldSoundFast: WorldSoundManager.addSound's chunk loop (for x in [x0, x1) for y in [y0, y1): IsoCell.getChunk(x, y), then the
     * chunk's sound list) is clamped to the chunks a player's chunk map holds. IsoCell.getChunk answers null for any other chunk, so
     * the loop visits the same chunks; an alarm's radius walked ~22,500 chunk coordinates for ~361 loaded ones. The four bound locals
     * are found in the code: the two int loads before getChunk are the loop variables, each is initialised by one "iload a; istore v"
     * and tested by one "iload v; iload b; if_icmpge". The clamp is inserted just before the outer variable's initialisation.
     */
    static byte[] soundClamp(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(WSM)) return null;
        String desc = "(Ljava/lang/Object;IIIIIFFZZZZS)Lzombie/WorldSoundManager$WorldSound;";
        var mm = m.methods().stream().filter(x -> x.methodName().equalsString("addSound") && x.methodType().equalsString(desc)).findFirst().orElse(null);
        if (mm == null || mm.code().isEmpty()) return null;
        var ins = mm.code().get().elementList().stream().filter(e -> e instanceof java.lang.classfile.Instruction).toList();
        int g = -1;
        for (int i = 2; i < ins.size(); i++)
            if (ins.get(i) instanceof InvokeInstruction iv && iv.owner().asInternalName().equals("zombie/iso/IsoCell") && iv.name().equalsString("getChunk")
                && iv.typeSymbol().descriptorString().equals("(II)Lzombie/iso/IsoChunk;")) { if (g >= 0) return null; g = i; }
        if (g < 0) return null;
        int vx = intLoad(ins.get(g - 2)), vy = intLoad(ins.get(g - 1));
        if (vx < 0 || vy < 0 || vx == vy) return null;
        int[] ix = loopBounds(ins, vx), iy = loopBounds(ins, vy);   // {init index, lower-bound slot, upper-bound slot}
        if (ix == null || iy == null || ix[0] > iy[0]) return null;
        int at = ix[0];   // the outer loop's "iload x0" (its initialisation); every bound is computed before it in the stock code
        for (int b : new int[] {ix[1], ix[2], iy[1], iy[2]}) if (!storedBefore(ins, b, at)) return null;
        ClassDesc ws = ClassDesc.of("pzbutter.WorldSounds");
        MethodTypeDesc ii = MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int);
        int[] n = {0}, hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof java.lang.classfile.Instruction && n[0]++ == at) {
                hits[0]++;
                cb.iload(ix[1]).invokestatic(ws, "chunkMinX", ii).istore(ix[1]);
                cb.iload(ix[2]).invokestatic(ws, "chunkEndX", ii).istore(ix[2]);
                cb.iload(iy[1]).invokestatic(ws, "chunkMinY", ii).istore(iy[1]);
                cb.iload(iy[2]).invokestatic(ws, "chunkEndY", ii).istore(iy[2]);
            }
            cb.with(e);
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("addSound") && x.methodType().equalsString(desc), ct));
        return hits[0] == 1 ? out : null;
    }

    private static int intLoad(java.lang.classfile.CodeElement e) {
        return e instanceof java.lang.classfile.instruction.LoadInstruction l && l.typeKind() == java.lang.classfile.TypeKind.INT ? l.slot() : -1;
    }

    /** {index of "iload lo" in "iload lo; istore v", lo, hi from "iload v; iload hi; if_icmpge"}, or null unless each shape occurs once. */
    private static int[] loopBounds(java.util.List<java.lang.classfile.CodeElement> ins, int v) {
        int init = -1, lo = -1, hi = -1;
        for (int i = 0; i + 1 < ins.size(); i++) {
            if (ins.get(i + 1) instanceof java.lang.classfile.instruction.StoreInstruction st && st.slot() == v) {
                int a = intLoad(ins.get(i));
                if (a < 0 || init >= 0) return null;
                init = i; lo = a;
            }
            if (i + 2 < ins.size() && intLoad(ins.get(i)) == v && intLoad(ins.get(i + 1)) >= 0
                && ins.get(i + 2) instanceof java.lang.classfile.instruction.BranchInstruction br && br.opcode() == java.lang.classfile.Opcode.IF_ICMPGE) {
                if (hi >= 0) return null;
                hi = intLoad(ins.get(i + 1));
            }
        }
        return init < 0 || hi < 0 ? null : new int[] {init, lo, hi};
    }

    /** True when local slot is stored somewhere before instruction index at. */
    private static boolean storedBefore(java.util.List<java.lang.classfile.CodeElement> ins, int slot, int at) {
        boolean stored = false;
        for (int i = 0; i < at; i++) if (ins.get(i) instanceof java.lang.classfile.instruction.StoreInstruction st && st.slot() == slot) stored = true;
        return stored;
    }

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

    static final String CHARACTER = "zombie/characters/IsoGameCharacter";

    /**
     * Plan 33 B1 (ecsLookupFast): the final getStateMachineComponent, which every state machine accessor goes through, answers from
     * the field pzb$sm while that component's owner is still this character; the game's lookup (class walk and map probe) fills it.
     * Removing or replacing a component sets its owner to null first, so a stale field is never answered. Adds a field: needs a
     * signed preload start.
     */
    static byte[] stateMachineField(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CHARACTER)) return null;
        String d = "()Lzombie/characters/component/StateMachineComponent;";
        if (m.fields().stream().anyMatch(x -> x.fieldName().equalsString("pzb$sm"))) return null;
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("getStateMachineComponent") && x.methodType().equalsString(d))) return null;
        ClassDesc chr = ClassDesc.of("zombie.characters.IsoGameCharacter"), sm = ClassDesc.of("zombie.characters.component.StateMachineComponent"),
            comp = ClassDesc.of("zombie.characters.ecs.ECSComponent"), ent = ClassDesc.of("zombie.characters.ecs.ECSEntity");
        byte[] body = FastTransform.replaceBody(m, loader, "getStateMachineComponent", d, cb -> {
            java.lang.classfile.Label miss = cb.newLabel();
            cb.aload(0).getfield(chr, "pzb$sm", sm).astore(1)
              .aload(1).ifnull(miss)
              .aload(1).invokevirtual(sm, "getECSOwnerEntity", MethodTypeDesc.of(ent)).aload(0).if_acmpne(miss)
              .aload(1).areturn()
              .labelBinding(miss)
              .aload(0).ldc(sm).invokevirtual(chr, "getECSComponent", MethodTypeDesc.of(comp, ConstantDescs.CD_Class)).checkcast(sm).astore(1)
              .aload(0).aload(1).putfield(chr, "pzb$sm", sm)
              .aload(1).areturn();
        });
        if (body == null) return null;
        return WorkerTransform.classFile(loader).transformClass(java.lang.classfile.ClassFile.of().parse(body), ClassTransform.endHandler(cb ->
            cb.withField("pzb$sm", sm, java.lang.classfile.ClassFile.ACC_PUBLIC | java.lang.classfile.ClassFile.ACC_TRANSIENT | java.lang.classfile.ClassFile.ACC_SYNTHETIC)));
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
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(ct));
        ZombieMemo.ragdollWritesOk = out != null;
        return out;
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

    /**
     * B13: IsoZombie.spottedNew takes a short path once the spot chance is zero (not forced): the nearer-target test, then straight
     * to the failed-roll bookkeeping. Two zero tests: after the vision-radius check, and after the facing block. Skipped: the
     * modifier chain, isVehicleBetween, pow and the Rand roll (so one fewer shared-RNG draw per skipped zombie).
     */
    static byte[] spotFast(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ZOMBIE)) return null;
        var mm = m.methods().stream().filter(x -> x.methodName().equalsString("spottedNew")
            && x.methodType().equalsString("(Lzombie/iso/IsoMovingObject;Z)V")).findFirst().orElse(null);
        if (mm == null || mm.code().isEmpty()) return null;
        var el = mm.code().get().elementList();
        int n = el.size();
        int upd = -1;
        for (int i = 0; i < n && upd < 0; i++)
            if (el.get(i) instanceof InvokeInstruction v && v.name().equalsString("updateVisionRadius") && v.type().equalsString("()V")) upd = i;
        if (upd < 0) return null;
        int st5 = -1;
        for (int i = upd; i < n && st5 < 0; i++)
            if (el.get(i) instanceof java.lang.classfile.instruction.StoreInstruction s && s.slot() == 5 && s.opcode() == java.lang.classfile.Opcode.FSTORE) st5 = i;
        int a = st5 < 0 ? -1 : nextLabel(el, st5, 1);
        if (a < 0) return null;
        // B: the label just before `fload 5; fconst_0; fcmpl; ifle` (the targetedByZombie test, after the facing block)
        int b = -1;
        for (int i = a; i < n && b < 0; i++) {
            if (!(el.get(i) instanceof java.lang.classfile.instruction.LoadInstruction l && l.slot() == 5 && l.opcode() == java.lang.classfile.Opcode.FLOAD)) continue;
            int j = nextIns(el, i), k = j < 0 ? -1 : nextIns(el, j), q = k < 0 ? -1 : nextIns(el, k);
            if (q >= 0 && el.get(j) instanceof java.lang.classfile.instruction.ConstantInstruction c && c.opcode() == java.lang.classfile.Opcode.FCONST_0
                && el.get(k) instanceof java.lang.classfile.instruction.OperatorInstruction o && o.opcode() == java.lang.classfile.Opcode.FCMPL
                && el.get(q) instanceof java.lang.classfile.instruction.BranchInstruction br && br.opcode() == java.lang.classfile.Opcode.IFLE) {
                for (int z = i - 1; z > a && b < 0; z--) {
                    if (el.get(z) instanceof java.lang.classfile.instruction.LabelTarget) b = z;
                    else if (el.get(z) instanceof java.lang.classfile.Instruction) break;
                }
            }
        }
        if (b < 0) return null;
        // the nearer-target exit: aload_0, getfield target, aload_1, if_acmpeq ... return
        int ns = -1, ne = -1;
        for (int i = b; i < n && ns < 0; i++) {
            if (!(el.get(i) instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETFIELD && f.name().equalsString("target"))) continue;
            int p = prevIns(el, i), nx = nextIns(el, i), nx2 = nx < 0 ? -1 : nextIns(el, nx);
            if (p >= 0 && nx2 >= 0 && el.get(p) instanceof java.lang.classfile.instruction.LoadInstruction l0 && l0.slot() == 0
                && el.get(nx) instanceof java.lang.classfile.instruction.LoadInstruction l1 && l1.slot() == 1
                && el.get(nx2) instanceof java.lang.classfile.instruction.BranchInstruction bi && bi.opcode() == java.lang.classfile.Opcode.IF_ACMPEQ) ns = p;
        }
        if (ns < 0) return null;
        for (int i = ns; i < n && ne < 0; i++)
            if (el.get(i) instanceof java.lang.classfile.instruction.ReturnInstruction r && r.opcode() == java.lang.classfile.Opcode.RETURN) ne = i;
        if (ne < 0) return null;
        // CONT: the target of the branch after `sipush 10000` (the roll failed -> bookkeeping)
        java.lang.classfile.Label cont = null;
        for (int i = b; i < n && cont == null; i++) {
            if (!(el.get(i) instanceof java.lang.classfile.instruction.ConstantInstruction c && c.constantValue() instanceof Integer v && v == 10000)) continue;
            for (int j = i; j < n && cont == null; j++)
                if (el.get(j) instanceof java.lang.classfile.instruction.BranchInstruction br && br.opcode() == java.lang.classfile.Opcode.IFGE) cont = br.target();
        }
        if (cont == null) return null;
        java.lang.classfile.Label la = ((java.lang.classfile.instruction.LabelTarget) el.get(a)).label(), lb = ((java.lang.classfile.instruction.LabelTarget) el.get(b)).label();
        java.util.List<java.lang.classfile.instruction.BranchInstruction> br = new java.util.ArrayList<>();
        for (int i = ns; i < ne; i++) {
            if (el.get(i) instanceof java.lang.classfile.instruction.BranchInstruction x) br.add(x);
        }
        if (br.isEmpty()) return null;
        java.lang.classfile.Label exit = br.get(0).target();
        for (var x : br) if (x.target() != exit) return null;
        final java.lang.classfile.Label contF = cont, exitF = exit;
        java.util.List<java.lang.classfile.CodeElement> slice = new java.util.ArrayList<>(el.subList(ns, ne + 1));
        java.lang.classfile.Label[] zero = new java.lang.classfile.Label[1];
        CodeTransform ct = (cb, e) -> {
            cb.with(e);
            if (e instanceof java.lang.classfile.instruction.LabelTarget lt && lt.label() == la) {
                java.lang.classfile.Label sk = cb.newLabel();
                zero[0] = cb.newLabel();
                cb.iload(2).ifne(sk).fload(5).fconst_0().fcmpl().ifne(sk);
                cb.labelBinding(zero[0]).iconst_0().istore(20);
                for (java.lang.classfile.CodeElement s : slice) {
                    if (s instanceof java.lang.classfile.instruction.BranchInstruction x) cb.branch(x.opcode(), x.target() == exitF ? contF : x.target());
                    else if (s instanceof java.lang.classfile.Instruction) cb.with(s);
                }
                cb.goto_(contF).labelBinding(sk);
            } else if (e instanceof java.lang.classfile.instruction.LabelTarget lt && lt.label() == lb) {
                java.lang.classfile.Label sk = cb.newLabel();
                cb.iload(2).ifne(sk).fload(5).fconst_0().fcmpl().ifne(sk).goto_(zero[0]).labelBinding(sk);
            }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("spottedNew") && x.methodType().equalsString("(Lzombie/iso/IsoMovingObject;Z)V"), ct));
    }

    private static int nextIns(java.util.List<java.lang.classfile.CodeElement> el, int i) {
        for (int j = i + 1; j < el.size(); j++) if (el.get(j) instanceof java.lang.classfile.Instruction) return j;
        return -1;
    }

    private static int prevIns(java.util.List<java.lang.classfile.CodeElement> el, int i) {
        for (int j = i - 1; j >= 0; j--) if (el.get(j) instanceof java.lang.classfile.Instruction) return j;
        return -1;
    }

    private static int nextLabel(java.util.List<java.lang.classfile.CodeElement> el, int i, int step) {
        for (int j = i + step; j < el.size(); j++) if (el.get(j) instanceof java.lang.classfile.instruction.LabelTarget) return j;
        return -1;
    }

    /** B14: updateMovementStatistics' StatisticsManager.incrementStatistic becomes ZombiePatches.statsInc (same stack, static). */
    static byte[] statsFold(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ZOMBIE)) return null;
        String d = "(Lzombie/statistics/StatisticType;Lzombie/statistics/StatisticCategory;Ljava/lang/String;F)V";
        java.util.function.Predicate<java.lang.classfile.CodeElement> inc = e -> e instanceof InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKEVIRTUAL
            && i.owner().asInternalName().equals("zombie/statistics/StatisticsManager") && i.name().equalsString("incrementStatistic") && i.type().equalsString(d);
        var mm = m.methods().stream().filter(x -> x.methodName().equalsString("updateMovementStatistics") && x.methodType().equalsString("()V")).findFirst().orElse(null);
        if (mm == null || mm.code().isEmpty() || mm.code().get().elementList().stream().noneMatch(inc)) return null;
        ClassDesc mgr = ClassDesc.of("zombie.statistics.StatisticsManager"), ty = ClassDesc.of("zombie.statistics.StatisticType"),
            ca = ClassDesc.of("zombie.statistics.StatisticCategory");
        CodeTransform ct = (cb, e) -> {
            if (!inc.test(e)) { cb.with(e); return; }
            cb.invokestatic(ClassDesc.of("pzbutter.ZombiePatches"), "statsInc",
                MethodTypeDesc.of(ConstantDescs.CD_void, mgr, ty, ca, ConstantDescs.CD_String, ConstantDescs.CD_float));
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("updateMovementStatistics"), ct));
    }

    /**
     * B11: IsoGameCharacter.getNearVehicle() (radius 4) and isNearSirenVehicle() (radius 5) start with
     * `if (ZombiePatches.nearVehicleEmpty(this, r)) return null / false;`. The player's own override is another class and stays stock.
     */
    static byte[] nearVehicle(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        String chr = "zombie/characters/IsoGameCharacter";
        if (!m.thisClass().asInternalName().equals(chr)) return null;
        var near = m.methods().stream().filter(x -> x.methodName().equalsString("getNearVehicle") && x.methodType().equalsString("()Lzombie/vehicles/BaseVehicle;")).findFirst().orElse(null);
        var siren = m.methods().stream().filter(x -> x.methodName().equalsString("isNearSirenVehicle") && x.methodType().equalsString("()Z")).findFirst().orElse(null);
        if (near == null || siren == null || near.code().isEmpty() || siren.code().isEmpty()) return null;
        boolean done = near.code().get().elementList().stream().anyMatch(e -> e instanceof InvokeInstruction i && i.name().equalsString("nearVehicleEmpty"));
        if (done) return null;
        ClassDesc zc = ClassDesc.of("zombie.characters.IsoGameCharacter");
        MethodTypeDesc q = MethodTypeDesc.of(ConstantDescs.CD_boolean, zc, ConstantDescs.CD_int);
        ClassDesc zp = ClassDesc.of("pzbutter.ZombiePatches");
        ClassTransform a = ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("getNearVehicle") && x.methodType().equalsString("()Lzombie/vehicles/BaseVehicle;"),
            CodeTransform.ofStateful(() -> new CodeTransform() {
                boolean first = true;
                public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                    if (first) {
                        first = false;
                        java.lang.classfile.Label go = cb.newLabel();
                        cb.aload(0).iconst_4().invokestatic(zp, "nearVehicleEmpty", q).ifeq(go).aconst_null().areturn().labelBinding(go);
                    }
                    chunkOrGrid(cb, e);
                }
            }));
        ClassTransform b = ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("isNearSirenVehicle") && x.methodType().equalsString("()Z"),
            CodeTransform.ofStateful(() -> new CodeTransform() {
                boolean first = true;
                public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                    if (first) {
                        first = false;
                        java.lang.classfile.Label go = cb.newLabel();
                        cb.aload(0).iconst_5().invokestatic(zp, "nearVehicleEmpty", q).ifeq(go).iconst_0().ireturn().labelBinding(go);
                    }
                    chunkOrGrid(cb, e);
                }
            }));
        byte[] first = WorkerTransform.classFile(loader).transformClass(m, a);   // one pass per method: a second body transform in a chain restores the first
        return WorkerTransform.classFile(loader).transformClass(java.lang.classfile.ClassFile.of().parse(first), b);
    }

    /** The loops' {@code IsoCell.getChunk} goes through the frame's vehicle grid (B6); everything else is copied. */
    private static void chunkOrGrid(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
        if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("zombie/iso/IsoCell") && i.name().equalsString("getChunk")
                && i.type().equalsString("(II)Lzombie/iso/IsoChunk;")) {
            ClassDesc chunk = ClassDesc.of("zombie.iso.IsoChunk");
            cb.invokestatic(ClassDesc.of("pzbutter.ZombiePatches"), "vehicleChunk",
                MethodTypeDesc.of(chunk, ClassDesc.of("zombie.iso.IsoCell"), ConstantDescs.CD_int, ConstantDescs.CD_int));
        } else cb.with(e);
    }

    /** B12: isVehicleBetween(x, y, z) asks ZombiePatches.vehicleMisses(vehicle, target, this) first and goes to the next vehicle on true. */
    static byte[] vehicleCull(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ZOMBIE)) return null;
        var mm = m.methods().stream().filter(x -> x.methodName().equalsString("isVehicleBetween") && x.methodType().equalsString("(FFF)Z")).findFirst().orElse(null);
        if (mm == null || mm.code().isEmpty()) return null;
        var el = mm.code().get().elementList();
        int store = -1;
        for (int i = 0; i < el.size() && store < 0; i++)
            if (el.get(i) instanceof java.lang.classfile.instruction.StoreInstruction s && s.slot() == 9 && s.opcode() == java.lang.classfile.Opcode.ASTORE) store = i;
        java.lang.classfile.Label head = null;
        java.util.Set<java.lang.classfile.Label> seen = new java.util.HashSet<>();
        for (int i = 0; i < el.size() && head == null; i++) {
            if (el.get(i) instanceof java.lang.classfile.instruction.LabelTarget lt) seen.add(lt.label());
            else if (el.get(i) instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.GOTO && seen.contains(b.target())) head = b.target();
        }
        if (store < 0 || head == null) return null;
        ClassDesc zom = ClassDesc.of("zombie.characters.IsoZombie"), bv = ClassDesc.of("zombie.vehicles.BaseVehicle");
        // Labels and elements of a second elementList() are not the transform's own, so the loop head is found again inside the stream:
        // it is the label just before the Iterator.hasNext call.
        CodeTransform ct = CodeTransform.ofStateful(() -> new CodeTransform() {
            java.lang.classfile.Label last, loopHead;
            boolean done;
            public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.LabelTarget lt) last = lt.label();
                else if (e instanceof InvokeInstruction i && i.name().equalsString("hasNext") && loopHead == null) loopHead = last;
                else if (!done && loopHead != null && e instanceof java.lang.classfile.instruction.StoreInstruction s && s.slot() == 9 && s.opcode() == java.lang.classfile.Opcode.ASTORE) {
                    done = true;
                    cb.aload(9).fload(1).fload(2).aload(0).invokevirtual(zom, "getX", MethodTypeDesc.of(ConstantDescs.CD_float))
                        .aload(0).invokevirtual(zom, "getY", MethodTypeDesc.of(ConstantDescs.CD_float))
                        .invokestatic(ClassDesc.of("pzbutter.ZombiePatches"), "vehicleMisses",
                            MethodTypeDesc.of(ConstantDescs.CD_boolean, bv, ConstantDescs.CD_float, ConstantDescs.CD_float, ConstantDescs.CD_float, ConstantDescs.CD_float))
                        .ifne(loopHead);
                }
            }
        });
        byte[] culled = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("isVehicleBetween"), ct));
        byte[] near = VehicleNear.rewrite(culled, loader);   // B5; an unknown walk keeps the circle test alone
        return near != null ? near : culled;
    }

    static final String GUIDTABLE = "zombie/FileGuidTable";

    /**
     * B8a: FileGuidTable's two getters ask a per-table ZombieMemo.Guid (field pzb$memo, made on first use, game thread only) before the
     * case-insensitive tree; loaded() and clear() drop it, the only methods that change the trees. Needs a signed preload start.
     */
    static byte[] guidMemo(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GUIDTABLE)) return null;
        if (m.fields().stream().anyMatch(x -> x.fieldName().equalsString("pzb$memo"))) return null;
        String[] want = {"getFilePathFromGuid", "getGuidFromFilePath", "loaded", "clear"};
        for (String w : want) if (m.methods().stream().noneMatch(x -> x.methodName().equalsString(w))) return null;
        ClassDesc ft = ClassDesc.of("zombie.FileGuidTable"), guid = ClassDesc.of("pzbutter.ZombieMemo$Guid"), memo = ClassDesc.of("pzbutter.ZombieMemo"),
            map = ClassDesc.of("java.util.Map");
        MethodTypeDesc look = MethodTypeDesc.of(ConstantDescs.CD_String, map, ConstantDescs.CD_String);
        java.util.function.BiFunction<String, String, CodeTransform> getter = (tree, call) -> new CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label stock = cb.newLabel(), have = cb.newLabel();
                cb.invokestatic(memo, "boneMain", MethodTypeDesc.of(ConstantDescs.CD_boolean)).ifeq(stock)
                    .aload(0).getfield(ft, "pzb$memo", guid).dup().ifnonnull(have).pop()
                    .aload(0).new_(guid).dup().invokespecial(guid, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void)).dup_x1().putfield(ft, "pzb$memo", guid)
                    .labelBinding(have)
                    .aload(0).getfield(ft, tree, map).aload(1).invokevirtual(guid, call, look).areturn()
                    .labelBinding(stock);
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        CodeTransform drop = new CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.aload(0).aconst_null().putfield(ft, "pzb$memo", guid); }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm) {
                String n = mm.methodName().stringValue();
                CodeTransform t = n.equals("getFilePathFromGuid") ? getter.apply("guidToPath", "toPath")
                    : n.equals("getGuidFromFilePath") ? getter.apply("pathToGuid", "toGuid") : n.equals("loaded") || n.equals("clear") ? drop : null;
                if (t != null && mm.code().isPresent()) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(t)); return; }
            }
            cb.with(e);
        };
        ClassTransform field = ClassTransform.endHandler(cb -> cb.withField("pzb$memo", guid,
            java.lang.classfile.ClassFile.ACC_PUBLIC | java.lang.classfile.ClassFile.ACC_TRANSIENT | java.lang.classfile.ClassFile.ACC_SYNTHETIC));
        return WorkerTransform.classFile(loader).transformClass(m, body.andThen(field));
    }

    static final String HANDLEPOOL = "zombie/core/skinnedmodel/advancedanimation/AnimationVariableHandlePool";

    /** B8b: AnimationVariableHandlePool.getOrCreate(name) answers from a name -> handle memo first and stores what the stock path returned. */
    static byte[] handleMemo(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(HANDLEPOOL)) return null;
        var mm = m.methods().stream().filter(x -> x.methodName().equalsString("getOrCreate")
            && x.methodType().equalsString("(Ljava/lang/String;)Lzombie/core/skinnedmodel/advancedanimation/AnimationVariableHandle;")).findFirst().orElse(null);
        if (mm == null || mm.code().isEmpty()) return null;
        if (mm.code().get().elementList().stream().filter(e -> e instanceof java.lang.classfile.instruction.ReturnInstruction r && r.opcode() == java.lang.classfile.Opcode.ARETURN).count() != 1) return null;
        ClassDesc memo = ClassDesc.of("pzbutter.ZombieMemo"), h = ClassDesc.of("zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle");
        CodeTransform ct = new CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label miss = cb.newLabel();
                cb.aload(0).invokestatic(memo, "handleGet", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_String)).dup().ifnull(miss)
                    .checkcast(h).areturn().labelBinding(miss).pop();
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.ReturnInstruction r && r.opcode() == java.lang.classfile.Opcode.ARETURN)
                    cb.dup().aload(0).invokestatic(memo, "handleStore", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_String));
                cb.with(e);
            }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("getOrCreate"), ct));
    }

    static final String ECSENTITY = "zombie/characters/ecs/ECSEntity", ISOOBJECT = "zombie/iso/IsoObject";
    private static final MethodTypeDesc OBJ_ARRAY = MethodTypeDesc.of(ConstantDescs.CD_Object.arrayType());

    /**
     * B9a: ECSEntity gets two default methods (pzb$ecsValues() = null, pzb$ecsChanged() = no-op); both visitAllComponents overloads
     * loop over pzb$ecsValues() when it is not null; the two writes to the component map (put in setECSComponent, remove in
     * removeECSComponent(Class)) call pzb$ecsChanged() right after. Adds methods: needs a signed preload start.
     */
    static byte[] ecsEntity(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ECSENTITY)) return null;
        if (m.methods().stream().anyMatch(x -> x.methodName().equalsString("pzb$ecsValues"))) return null;
        String visit1 = "(Ljava/lang/Class;Ljava/util/function/Consumer;)V", visit2 = "(Ljava/lang/Class;Ljava/util/function/BiConsumer;Ljava/lang/Object;)V";
        String set = "(Lzombie/characters/ecs/ECSComponent;)V", rem = "(Ljava/lang/Class;)V";
        int found = 0;
        for (var x : m.methods()) {
            String n = x.methodName().stringValue(), d = x.methodType().stringValue();
            if (n.equals("visitAllComponents") && (d.equals(visit1) || d.equals(visit2))) found++;
            else if (n.equals("setECSComponent") && d.equals(set)) found++;
            else if (n.equals("removeECSComponent") && d.equals(rem)) found++;
        }
        if (found != 4) return null;
        ClassDesc ecs = ClassDesc.of("zombie.characters.ecs.ECSEntity"), memo = ClassDesc.of("pzbutter.ZombieMemo"), cls = ConstantDescs.CD_Class,
            cons = ClassDesc.of("java.util.function.Consumer"), bic = ClassDesc.of("java.util.function.BiConsumer");
        MethodTypeDesc changed = MethodTypeDesc.of(ConstantDescs.CD_void);
        java.util.function.Function<Boolean, CodeTransform> visit = two -> new CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label stock = cb.newLabel();
                int v = cb.allocateLocal(java.lang.classfile.TypeKind.REFERENCE);
                cb.aload(0).invokeinterface(ecs, "pzb$ecsValues", OBJ_ARRAY).astore(v).aload(v).ifnull(stock).aload(v).aload(1).aload(2);
                if (two) cb.aload(3).invokestatic(memo, "ecsVisit2", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object.arrayType(), cls, bic, ConstantDescs.CD_Object));
                else cb.invokestatic(memo, "ecsVisit", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object.arrayType(), cls, cons));
                cb.return_().labelBinding(stock);
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        java.util.function.Function<String, CodeTransform> write = owner -> new CodeTransform() {
            boolean dropPop;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (dropPop && e instanceof java.lang.classfile.instruction.StackInstruction s && s.opcode() == java.lang.classfile.Opcode.POP) {
                    dropPop = false; return;
                }
                cb.with(e);
                if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/util/HashMap") && i.name().equalsString(owner)) {
                    cb.pop().aload(0).invokeinterface(ecs, "pzb$ecsChanged", changed);
                    dropPop = true;
                }
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue(), d = mm.methodType().stringValue();
                CodeTransform t = null;
                if (n.equals("visitAllComponents") && d.equals(visit1)) t = visit.apply(false);
                else if (n.equals("visitAllComponents") && d.equals(visit2)) t = visit.apply(true);
                else if (n.equals("setECSComponent") && d.equals(set)) t = write.apply("put");
                else if (n.equals("removeECSComponent") && d.equals(rem)) t = write.apply("remove");
                if (t != null) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(t)); return; }
            }
            cb.with(e);
        };
        ClassTransform add = ClassTransform.endHandler(cb -> {
            cb.withMethodBody("pzb$ecsValues", MethodTypeDesc.of(ConstantDescs.CD_Object.arrayType()), java.lang.classfile.ClassFile.ACC_PUBLIC, c -> c.aconst_null().areturn());
            cb.withMethodBody("pzb$ecsChanged", changed, java.lang.classfile.ClassFile.ACC_PUBLIC, c -> c.return_());
        });
        return WorkerTransform.classFile(loader).transformClass(m, body.andThen(add));
    }

    /** B9b: IsoObject keeps the values array (field pzb$ecsV, built on first use) and drops it on pzb$ecsChanged(). Needs a signed preload start. */
    static byte[] ecsObject(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ISOOBJECT)) return null;
        if (m.fields().stream().anyMatch(x -> x.fieldName().equalsString("pzb$ecsV"))) return null;
        if (m.fields().stream().noneMatch(x -> x.fieldName().equalsString("ecsComponentMap"))) return null;
        ClassDesc iso = ClassDesc.of("zombie.iso.IsoObject"), memo = ClassDesc.of("pzbutter.ZombieMemo"), hm = ClassDesc.of("java.util.HashMap"),
            map = ClassDesc.of("java.util.Map"), arr = ConstantDescs.CD_Object.arrayType();
        ClassTransform add = ClassTransform.endHandler(cb -> {
            cb.withField("pzb$ecsV", arr, java.lang.classfile.ClassFile.ACC_PUBLIC | java.lang.classfile.ClassFile.ACC_TRANSIENT | java.lang.classfile.ClassFile.ACC_SYNTHETIC);
            cb.withMethodBody("pzb$ecsValues", MethodTypeDesc.of(arr), java.lang.classfile.ClassFile.ACC_PUBLIC, c -> {
                java.lang.classfile.Label have = c.newLabel();
                c.aload(0).getfield(iso, "pzb$ecsV", arr).dup().ifnonnull(have).pop()
                    .aload(0).aload(0).getfield(iso, "ecsComponentMap", hm).invokestatic(memo, "ecsValues", MethodTypeDesc.of(arr, map)).dup_x1()
                    .putfield(iso, "pzb$ecsV", arr).labelBinding(have).areturn();
            });
            cb.withMethodBody("pzb$ecsChanged", MethodTypeDesc.of(ConstantDescs.CD_void), java.lang.classfile.ClassFile.ACC_PUBLIC,
                c -> c.aload(0).aconst_null().putfield(iso, "pzb$ecsV", arr).return_());
        });
        return WorkerTransform.classFile(loader).transformClass(m, add);
    }

    /**
     * B18: PropertyContainer.initSurface walks the map's own state/key/value arrays and calls its per-entry lambda body directly,
     * instead of forEachEntry with a capturing lambda (one allocation per call). Same walk as TShortShortHashMap.forEachEntry.
     * Not built: the spec's per-thread accumulator and publish-last (they apply with the flag on or off).
     * (chunkMapFast, B19, is below this method.)
     */
    static byte[] surfaceWalk(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/core/properties/PropertyContainer")) return null;
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("lambda$initSurface$0") && x.methodType().equalsString("(SS)Z"))) return null;
        var mm = m.methods().stream().filter(x -> x.methodName().equalsString("initSurface") && x.methodType().equalsString("()V")).findFirst().orElse(null);
        if (mm == null || mm.code().isEmpty()) return null;
        var el = mm.code().get().elementList();
        if (el.stream().filter(e -> e instanceof java.lang.classfile.instruction.InvokeDynamicInstruction).count() != 1
            || el.stream().filter(e -> e instanceof InvokeInstruction i && i.name().equalsString("forEachEntry")).count() != 1) return null;
        ClassDesc pc = ClassDesc.of("zombie.core.properties.PropertyContainer"), sa = ConstantDescs.CD_short.arrayType(), ba = ConstantDescs.CD_byte.arrayType();
        CodeTransform ct = (cb, e) -> {
            if (e instanceof java.lang.classfile.instruction.InvokeDynamicInstruction) { cb.pop().pop(); return; }
            if (!(e instanceof InvokeInstruction i && i.name().equalsString("forEachEntry"))) { cb.with(e); return; }
            int s = cb.allocateLocal(java.lang.classfile.TypeKind.REFERENCE), k = cb.allocateLocal(java.lang.classfile.TypeKind.REFERENCE),
                v = cb.allocateLocal(java.lang.classfile.TypeKind.REFERENCE), n = cb.allocateLocal(java.lang.classfile.TypeKind.INT);
            java.lang.classfile.Label head = cb.newLabel(), end = cb.newLabel();
            cb.aload(0).getfield(pc, "_states", ba).astore(s).aload(0).getfield(pc, "_set", sa).astore(k).aload(0).getfield(pc, "_values", sa).astore(v)
                .aload(k).arraylength().istore(n)
                .labelBinding(head).iload(n).iinc(n, -1).ifle(end)
                .aload(s).iload(n).baload().iconst_1().if_icmpne(head)
                .aload(0).aload(k).iload(n).saload().aload(v).iload(n).saload()
                .invokevirtual(pc, "lambda$initSurface$0", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_short, ConstantDescs.CD_short)).ifne(head)
                .labelBinding(end).iconst_1();
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("initSurface"), ct));
    }

    /**
     * B19 (extents half): IsoChunkMap.calculateZExtentsForChunkMap loops the chunk grid up to chunksSwapA.length (width squared) on each
     * axis; getChunk(x, y) answers null for anything at or past chunkGridWidth, so the loops stop at chunkGridWidth instead (same result,
     * width squared fewer calls). The getGridSquareDirect half is gridDirect.
     */
    static byte[] chunkExtents(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/iso/IsoChunkMap")) return null;
        var mm = m.methods().stream().filter(x -> x.methodName().equalsString("calculateZExtentsForChunkMap") && x.methodType().equalsString("()V")).findFirst().orElse(null);
        if (mm == null || mm.code().isEmpty()) return null;
        java.util.function.Predicate<java.lang.classfile.CodeElement> arr = e -> e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETFIELD
            && f.name().equalsString("chunksSwapA");
        if (mm.code().get().elementList().stream().filter(arr).count() != 2) return null;
        ClassDesc icm = ClassDesc.of("zombie.iso.IsoChunkMap");
        CodeTransform ct = new CodeTransform() {
            boolean dropLen;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (dropLen && e instanceof java.lang.classfile.instruction.OperatorInstruction o && o.opcode() == java.lang.classfile.Opcode.ARRAYLENGTH) { dropLen = false; return; }
                if (arr.test(e)) { cb.pop().getstatic(icm, "chunkGridWidth", ConstantDescs.CD_int); dropLen = true; return; }
                cb.with(e);
            }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("calculateZExtentsForChunkMap"), ct));
    }

    /**
     * chunkMapFast, Plan 33 E8: IsoChunkMap.getGridSquareDirect with its helper chain written out in the one method: the XY
     * range on chunkWidthInTiles, z in -32..31, chunk x/y by 8, getChunk's bounds on chunkGridWidth and its buffer pick,
     * chunk.loaded, then IsoChunk.getGridSquare's level range and row index. Refused unless the stock body still makes
     * exactly the calls it replaces.
     */
    static byte[] gridDirect(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/iso/IsoChunkMap")) return null;
        String desc = "(III)Lzombie/iso/IsoGridSquare;";
        var mm = m.methods().stream().filter(x -> x.methodName().equalsString("getGridSquareDirect") && x.methodType().equalsString(desc)).findFirst().orElse(null);
        if (mm == null || mm.code().isEmpty()) return null;
        var calls = mm.code().get().elementList().stream().filter(e -> e instanceof InvokeInstruction)
            .map(e -> ((InvokeInstruction) e).name().stringValue()).toList();
        if (!calls.equals(java.util.List.of("isChunkMapSquareOutOfRangeXY", "isChunkMapSquareOutOfRangeXY", "isWorldSquareOutOfRangeZ",
                "chunkMapSquareToChunkMapChunkXY", "chunkMapSquareToChunkMapChunkXY", "getChunk", "chunkMapSquareToChunkSquareXY",
                "chunkMapSquareToChunkSquareXY", "getGridSquare"))) return null;
        ClassDesc map = ClassDesc.of("zombie.iso.IsoChunkMap"), chunk = ClassDesc.of("zombie.iso.IsoChunk"), sq = ClassDesc.of("zombie.iso.IsoGridSquare");
        return WorkerTransform.classFile(loader).transformClass(m, (cl, el) -> {
            if (!(el instanceof java.lang.classfile.MethodModel x && x.methodName().equalsString("getGridSquareDirect") && x.methodType().equalsString(desc))) { cl.with(el); return; }
            cl.withMethodBody(x.methodName(), x.methodType(), x.flags().flagsMask(), cb -> {
                var none = cb.newLabel(); var bufferB = cb.newLabel(); var picked = cb.newLabel();
                cb.iload(1).iflt(none).iload(1).getstatic(map, "chunkWidthInTiles", ConstantDescs.CD_int).if_icmpge(none)
                  .iload(2).iflt(none).iload(2).getstatic(map, "chunkWidthInTiles", ConstantDescs.CD_int).if_icmpge(none)
                  .iload(3).bipush(-32).if_icmplt(none).iload(3).bipush(31).if_icmpgt(none)
                  // chunk column (local 4) and row (local 5); both are >= 0 here
                  .iload(1).iconst_3().ishr().istore(4).iload(4).getstatic(map, "chunkGridWidth", ConstantDescs.CD_int).if_icmpge(none)
                  .iload(2).iconst_3().ishr().istore(5).iload(5).getstatic(map, "chunkGridWidth", ConstantDescs.CD_int).if_icmpge(none)
                  .aload(0).getfield(map, "readBufferA", ConstantDescs.CD_boolean).ifeq(bufferB)
                  .aload(0).getfield(map, "chunksSwapA", chunk.arrayType()).goto_(picked)
                  .labelBinding(bufferB).aload(0).getfield(map, "chunksSwapB", chunk.arrayType())
                  .labelBinding(picked)
                  .getstatic(map, "chunkGridWidth", ConstantDescs.CD_int).iload(5).imul().iload(4).iadd().aaload().astore(6)
                  .aload(6).ifnull(none).aload(6).getfield(chunk, "loaded", ConstantDescs.CD_boolean).ifeq(none)
                  .iload(3).aload(6).getfield(chunk, "maxLevel", ConstantDescs.CD_int).if_icmpgt(none)
                  .iload(3).aload(6).getfield(chunk, "minLevel", ConstantDescs.CD_int).if_icmplt(none)
                  .iload(3).aload(6).getfield(chunk, "minLevel", ConstantDescs.CD_int).isub().istore(7)
                  .aload(6).getfield(chunk, "squares", sq.arrayType(2)).astore(8)
                  .iload(7).aload(8).arraylength().if_icmpge(none).iload(7).iflt(none)
                  .aload(8).iload(7).aaload()
                  .iload(2).bipush(7).iand().iconst_3().ishl().iload(1).bipush(7).iand().iadd().aaload().areturn()
                  .labelBinding(none).aconst_null().areturn();
            });
        });
    }

    /**
     * B16 (edge cache half): IsoMovingObject.separate()'s one IsoGridSquare.isBlockedTo(IsoGridSquare) call becomes ZombiePatches.blockedTo
     * (same stack, static). Not built: the spec's zombie-specialised separate body (separateFast) and the per-square stamped fields.
     */
    static byte[] separateEdges(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/iso/IsoMovingObject")) return null;
        java.util.function.Predicate<java.lang.classfile.CodeElement> blocked = e -> e instanceof InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKEVIRTUAL
            && i.owner().asInternalName().equals("zombie/iso/IsoGridSquare") && i.name().equalsString("isBlockedTo") && i.type().equalsString("(Lzombie/iso/IsoGridSquare;)Z");
        var mm = m.methods().stream().filter(x -> x.methodName().equalsString("separate") && x.methodType().equalsString("()V")).findFirst().orElse(null);
        if (mm == null || mm.code().isEmpty() || mm.code().get().elementList().stream().filter(blocked).count() != 1) return null;
        ClassDesc sq = ClassDesc.of("zombie.iso.IsoGridSquare");
        CodeTransform ct = (cb, e) -> {
            if (!blocked.test(e)) { cb.with(e); return; }
            cb.invokestatic(ClassDesc.of("pzbutter.ZombiePatches"), "blockedTo", MethodTypeDesc.of(ConstantDescs.CD_boolean, sq, sq));
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("separate"), ct));
    }

    /**
     * K12 playerLosParallel: IsoPlayer.updateLOS()'s three lighting questions (IsoGridSquare.isCouldSee(I), getCanSee(I) and
     * isCanSee(I), each once) become PlayerLos.couldSee / canSee (same stack, static), which return the answer the workers stored
     * for that square or ask the stock call.
     */
    static byte[] losPeek(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/characters/IsoPlayer")) return null;
        java.util.function.Function<String, java.util.function.Predicate<java.lang.classfile.CodeElement>> call = n -> e ->
            e instanceof InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKEVIRTUAL && i.owner().asInternalName().equals("zombie/iso/IsoGridSquare")
                && i.name().equalsString(n) && i.type().equalsString("(I)Z");
        var could = call.apply("isCouldSee"); var get = call.apply("getCanSee"); var is = call.apply("isCanSee");
        var mm = m.methods().stream().filter(x -> x.methodName().equalsString("updateLOS") && x.methodType().equalsString("()V")).findFirst().orElse(null);
        if (mm == null || mm.code().isEmpty()) return null;
        var els = mm.code().get().elementList();
        if (els.stream().filter(could).count() != 1 || els.stream().filter(get).count() != 1 || els.stream().filter(is).count() != 1) return null;
        ClassDesc sq = ClassDesc.of("zombie.iso.IsoGridSquare"), los = ClassDesc.of("pzbutter.PlayerLos");
        MethodTypeDesc t = MethodTypeDesc.of(ConstantDescs.CD_boolean, sq, ConstantDescs.CD_int);
        CodeTransform ct = (cb, e) -> {
            if (could.test(e)) cb.invokestatic(los, "couldSee", t);
            else if (get.test(e) || is.test(e)) cb.invokestatic(los, "canSee", t);
            else cb.with(e);
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("updateLOS") && x.methodType().equalsString("()V"), ct));
    }

    static final String COND = "zombie/characters/action/conditions/CharacterVariableCondition";

    /**
     * B20: CharacterVariableCondition.resolveValue reads a boolean or int animation variable through its typed getter
     * (ZombiePatches.operand) before the stock getValueString + parseValue path. The nested lookup's private field is read through
     * the nest (same access the class already has for the nested class).
     */
    static byte[] condOperand(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(COND)) return null;
        String d = "(Ljava/lang/Object;Lzombie/core/skinnedmodel/advancedanimation/IAnimationVariableSource;)Ljava/lang/Object;";
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("resolveValue") && x.methodType().equalsString(d))) return null;
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("parseValue") && x.methodType().equalsString("(Ljava/lang/String;Z)Ljava/lang/Object;"))) return null;
        String adv = "zombie.core.skinnedmodel.advancedanimation.";
        ClassDesc cond = ClassDesc.of("zombie.characters.action.conditions.CharacterVariableCondition"), lk = ClassDesc.of("zombie.characters.action.conditions.CharacterVariableCondition$CharacterVariableLookup"),
            ref = ClassDesc.of(adv + "AnimationVariableReference"), src = ClassDesc.of(adv + "IAnimationVariableSource"), slot = ClassDesc.of(adv + "IAnimationVariableSlot");
        return FastTransform.replaceBody(m, loader, "resolveValue", d, cb -> {
            java.lang.classfile.Label other = cb.newLabel(), have = cb.newLabel(), stock = cb.newLabel(), nul = cb.newLabel();
            cb.aload(0).instanceOf(lk).ifeq(other)
                .aload(0).checkcast(lk).getfield(lk, "variableReference", ref).aload(1)
                .invokevirtual(ref, "getVariable", MethodTypeDesc.of(slot, src)).astore(2)
                .aload(2).ifnonnull(have).aconst_null().areturn()
                .labelBinding(have).aload(2).invokestatic(ClassDesc.of("pzbutter.ZombiePatches"), "operand", MethodTypeDesc.of(ConstantDescs.CD_Object, slot))
                .dup().ifnull(stock).areturn()
                .labelBinding(stock).pop().aload(2).invokeinterface(slot, "getValueString", MethodTypeDesc.of(ConstantDescs.CD_String)).astore(3)
                .aload(3).ifnull(nul).aload(3).iconst_0()
                .invokestatic(cond, "parseValue", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_String, ConstantDescs.CD_boolean)).areturn()
                .labelBinding(nul).aconst_null().areturn()
                .labelBinding(other).aload(0).areturn();
        });
    }
}
