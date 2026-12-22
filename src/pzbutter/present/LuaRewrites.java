package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** FastTransform bodies for the Plan 31 Lua VM features. Each returns null for another class shape. */
public final class LuaRewrites {
    private LuaRewrites() {}

    static final String ALLOCS = "se/krka/kahlua/stdlib/StringLib$Allocations";

    /**
     * C1 luaStringFast: allocStringPointer returns a fresh StringPointer (allocations set, so getClone still works) instead of
     * one from the synchronized pool, and it is not added to the per-call release list.
     */
    static byte[] stringFast(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ALLOCS)) return pzbutter.Miss.because("LuaRewrites.stringFast: !m.thisClass().asInternalName().equals(ALLOCS)");
        ClassDesc sp = ClassDesc.of("se.krka.kahlua.stdlib.StringLib$StringPointer"), al = ClassDesc.of("se.krka.kahlua.stdlib.StringLib$Allocations");
        return FastTransform.replaceBody(m, loader, "allocStringPointer", "()Lse/krka/kahlua/stdlib/StringLib$StringPointer;",
            cb -> cb.new_(sp).dup().invokespecial(sp, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void)).astore(1)
                .aload(1).aload(0).putfield(sp, "allocations", al).aload(1).areturn());
    }

    static final String STRINGLIB = "se/krka/kahlua/stdlib/StringLib";
    private static final String FRAME = "Lse/krka/kahlua/vm/LuaCallFrame;", ALLOC = "Lse/krka/kahlua/stdlib/StringLib$Allocations;";

    /**
     * C2 luaPatternFast: findAux, findAuxInner and both gsub start by asking LuaPattern, which answers the call (result count, results
     * already pushed) or returns -1 for the stock body. Outer methods skip the pooled Allocations; inner ones run after the pool.
     */
    static byte[] patternFast(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(STRINGLIB)) return pzbutter.Miss.because("LuaRewrites.patternFast: !m.thisClass().asInternalName().equals(STRINGLIB)");
        // name + descriptor -> {slot of the call frame, slot of the find flag (-1: gsub), outer}
        java.util.Map<String, int[]> sites = java.util.Map.of(
            "findAux(" + FRAME + "Z)I", new int[] {0, 1, 1},
            "findAuxInner(" + ALLOC + FRAME + "Z)I", new int[] {1, 2, 0},
            "gsub(" + FRAME + "I)I", new int[] {0, -1, 1},
            "gsub(" + ALLOC + FRAME + "I)I", new int[] {1, -1, 0});
        if (m.methods().stream().filter(x -> sites.containsKey(x.methodName().stringValue() + x.methodType().stringValue())).count() != sites.size()) return pzbutter.Miss.because("LuaRewrites.patternFast: m.methods().stream().filter(x -> sites.containsKey(x.methodName().stringValue() + x.method");
        ClassDesc pat = ClassDesc.of("pzbutter.LuaPattern"), frame = ClassDesc.of("se.krka.kahlua.vm.LuaCallFrame");
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                int[] s = sites.get(mm.methodName().stringValue() + mm.methodType().stringValue());
                if (s != null) {
                    cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(new java.lang.classfile.CodeTransform() {
                        @Override public void atStart(java.lang.classfile.CodeBuilder b) {
                            java.lang.classfile.Label stock = b.newLabel();
                            b.aload(s[0]);
                            if (s[1] >= 0) b.iload(s[1]);
                            b.loadConstant(s[2]);
                            b.invokestatic(pat, s[1] >= 0 ? "find" : "gsub", s[1] >= 0
                                ? MethodTypeDesc.of(ConstantDescs.CD_int, frame, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean)
                                : MethodTypeDesc.of(ConstantDescs.CD_int, frame, ConstantDescs.CD_boolean))
                                .dup().iflt(stock).ireturn().labelBinding(stock).pop();
                        }
                        @Override public void accept(java.lang.classfile.CodeBuilder b, java.lang.classfile.CodeElement el) { b.with(el); }
                    }));
                    return;
                }
            }
            cb.with(e);
        };
        return FastTransform.classFile(loader).transformClass(m, body);
    }

    /** C3 luaEventDispatchFast helper (folded from LuaDispatch): build profiler label only while profiler runs. */
    public static zombie.GameProfiler.ProfileArea area(zombie.GameProfiler gp, String name) {
        return zombie.GameProfiler.isRunning() ? gp.profile("Lua - " + name) : null;
    }

    /** C3 luaEventDispatchFast helper (folded from LuaDispatch): check the handler's own slot before scanning. */
    public static boolean present(java.util.ArrayList<?> cbs, Object called, int slot) {
        return slot < cbs.size() && cbs.get(slot) == called || cbs.contains(called);
    }

    static final String EVENT = "zombie/Lua/Event";

    // TODO: Variant rounds (V-004)
    /**
     * C3 luaEventDispatchFast: in Event.trigger's two handler loops, "Lua - " + name is built only while the profiler runs and
     * callbacks.contains(handler) asks the handler's own slot first (LuaDispatch).
     */
    static byte[] eventFast(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(EVENT)) return pzbutter.Miss.because("LuaRewrites.eventFast: !m.thisClass().asInternalName().equals(EVENT)");
        String desc = "(Lse/krka/kahlua/vm/KahluaTable;Lse/krka/kahlua/integration/LuaCaller;[Ljava/lang/Object;)Z";
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("trigger") && x.methodType().equalsString(desc))) return pzbutter.Miss.because("LuaRewrites.eventFast: m.methods().stream().noneMatch(x -> x.methodName().equalsString(\"trigger\") && x.methodType");
        ClassDesc disp = ClassDesc.of("pzbutter.LuaRewrites"), gp = ClassDesc.of("zombie.GameProfiler"), area = ClassDesc.of("zombie.GameProfiler$ProfileArea"),
            al = ClassDesc.of("java.util.ArrayList");
        int[] seen = {0, 0};
        boolean[] bad = {false};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            boolean dropped;
            // The loop index and the handler are found, not assumed: the index is the int local loaded right before callbacks.get(i),
            // the handler the local the checkcast result of that get is stored to; contains(handler) must load that same local.
            java.lang.classfile.CodeElement prev;
            int idxSlot = -1, handlerSlot = -1, stage;   // stage 1: after get, 2: after its checkcast
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (!(e instanceof java.lang.classfile.Instruction)) { handle(cb, e, prev); return; }
                java.lang.classfile.CodeElement before = prev;
                track(e, before);
                prev = e;
                handle(cb, e, before);
            }
            private void track(java.lang.classfile.CodeElement e, java.lang.classfile.CodeElement prev) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("java/util/ArrayList") && i.name().equalsString("get")) {
                    idxSlot = prev instanceof java.lang.classfile.instruction.LoadInstruction l && l.typeKind() == java.lang.classfile.TypeKind.INT ? l.slot() : -1;
                    handlerSlot = -1; stage = 1; return;
                }
                if (stage == 1) { stage = e instanceof java.lang.classfile.instruction.TypeCheckInstruction ? 2 : 0; return; }
                if (stage == 2) { handlerSlot = e instanceof java.lang.classfile.instruction.StoreInstruction st && st.typeKind() == java.lang.classfile.TypeKind.REFERENCE ? st.slot() : -1; stage = 0; }
            }
            private void handle(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e, java.lang.classfile.CodeElement before) {
                if (e instanceof java.lang.classfile.instruction.InvokeDynamicInstruction d && d.name().equalsString("makeConcatWithConstants")
                    && d.type().equalsString("(Ljava/lang/String;)Ljava/lang/String;")) { dropped = true; return; }
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && dropped && i.owner().asInternalName().equals("zombie/GameProfiler") && i.name().equalsString("profile")) {
                    dropped = false; seen[0]++;
                    cb.invokestatic(disp, "area", MethodTypeDesc.of(area, gp, ConstantDescs.CD_String));
                    return;
                }
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("java/util/ArrayList") && i.name().equalsString("contains")) {
                    seen[1]++;
                    boolean handlerArg = handlerSlot >= 0 && before instanceof java.lang.classfile.instruction.LoadInstruction l
                        && l.typeKind() == java.lang.classfile.TypeKind.REFERENCE && l.slot() == handlerSlot;
                    if (idxSlot < 0 || !handlerArg) { bad[0] = true; cb.with(e); return; }
                    cb.iload(idxSlot).invokestatic(disp, "present", MethodTypeDesc.of(ConstantDescs.CD_boolean, al, ConstantDescs.CD_Object, ConstantDescs.CD_int));
                    return;
                }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("trigger") && x.methodType().equalsString(desc), ct));
        return seen[0] == 2 && seen[1] == 2 && !bad[0] ? out : null;   // anything but the two stock loops: leave the class alone
    }

    static final String RETVALS = "se/krka/kahlua/integration/expose/ReturnValues", CONVMGR = "se/krka/kahlua/converter/KahluaConverterManager";

    // TODO: Variant rounds (V-004)
    /** C4 luaJavaConvertCache (1/2): ReturnValues.push asks LuaConvert.toLua(manager, result) instead of manager.fromJavaToLua(result). */
    static byte[] convertPush(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(RETVALS)) return pzbutter.Miss.because("LuaRewrites.convertPush: !m.thisClass().asInternalName().equals(RETVALS)");
        ClassDesc mgr = ClassDesc.of("se.krka.kahlua.converter.KahluaConverterManager"), conv = ClassDesc.of("pzbutter.LuaConvert");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = (cb, e) -> {
            if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals(CONVMGR) && i.name().equalsString("fromJavaToLua")) {
                seen[0]++;
                cb.invokestatic(conv, "toLua", MethodTypeDesc.of(ConstantDescs.CD_Object, mgr, ConstantDescs.CD_Object));
            } else cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("push") && x.methodType().equalsString("(Ljava/lang/Object;)Lse/krka/kahlua/integration/expose/ReturnValues;"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** C4 luaJavaConvertCache (2/2): addJavaConverter bumps LuaConvert's epoch on entry and before every return. */
    static byte[] convertEpoch(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CONVMGR)) return pzbutter.Miss.because("LuaRewrites.convertEpoch: !m.thisClass().asInternalName().equals(CONVMGR)");
        String desc = "(Lse/krka/kahlua/converter/JavaToLuaConverter;)V";
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("addJavaConverter") && x.methodType().equalsString(desc))) return pzbutter.Miss.because("LuaRewrites.convertEpoch: m.methods().stream().noneMatch(x -> x.methodName().equalsString(\"addJavaConverter\") && x.m");
        ClassDesc conv = ClassDesc.of("pzbutter.LuaConvert");
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(conv, "bump", MethodTypeDesc.of(ConstantDescs.CD_void)); }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.ReturnInstruction) cb.invokestatic(conv, "bump", MethodTypeDesc.of(ConstantDescs.CD_void));
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("addJavaConverter") && x.methodType().equalsString(desc), ct));
        if (out != null) LuaConvert.armed = true;
        return out;
    }

    static final String TABLE = "se/krka/kahlua/j2se/KahluaTableImpl";

    /**
     * G1 uiWriteCounter: KahluaTableImpl gets the int fields pzb$writes and pzb$watched (a retained window read the table: a bump then also moves UiWrites.epoch). rawset(Object,Object) bumps it only when the stored value changes
     * (the Map.put answer against the new value, or a Map.remove that found a key); wipe, setMetatable and the load methods bump on entry.
     * Needs a signed preload start (a new field).
     */
    /**
     * luaIndexCache: KahluaTableImpl gets pzb$meta (a table the index walk read) and pzb$icache (a metatable's answers); every write path of a
     * marked table tells LuaIndex: rawset the key's bucket, wipe/load/setMetatable the global version.
     */
    static byte[] indexMarks(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(TABLE)) return pzbutter.Miss.because("LuaRewrites.indexMarks: !m.thisClass().asInternalName().equals(TABLE)");
        if (m.fields().stream().anyMatch(x -> x.fieldName().equalsString("pzb$meta"))) return pzbutter.Miss.because("LuaRewrites.indexMarks: m.fields().stream().anyMatch(x -> x.fieldName().equalsString(\"pzb$meta\"))");
        String rawset = "(Ljava/lang/Object;Ljava/lang/Object;)V";
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("rawset") && x.methodType().equalsString(rawset))) return pzbutter.Miss.because("LuaRewrites.indexMarks: m.methods().stream().noneMatch(x -> x.methodName().equalsString(\"rawset\") && x.methodType(");
        ClassDesc self = ClassDesc.of("se.krka.kahlua.j2se.KahluaTableImpl"), li = ClassDesc.of("pzbutter.LuaIndex");
        boolean[] done = new boolean[2];
        java.util.function.BiFunction<Boolean, Integer, java.lang.classfile.CodeTransform> at = (global, idx) -> new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label quiet = cb.newLabel();
                cb.aload(0).getfield(self, "pzb$meta", ConstantDescs.CD_int).ifeq(quiet);
                if (global) cb.invokestatic(li, "bump", MethodTypeDesc.of(ConstantDescs.CD_void));
                else cb.aload(1).invokestatic(li, "touch", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object));
                cb.labelBinding(quiet);
                done[idx] = true;
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue();
                java.lang.classfile.CodeTransform t = n.equals("rawset") && mm.methodType().equalsString(rawset) ? at.apply(false, 0)
                    : n.equals("wipe") || n.equals("setMetatable") || n.equals("load") ? at.apply(true, 1) : null;
                if (t != null) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(t)); return; }
            }
            cb.with(e);
        };
        ClassTransform field = ClassTransform.endHandler(cb -> cb.withField("pzb$meta", ConstantDescs.CD_int, ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC)
            .withField("pzb$icache", ConstantDescs.CD_Object, ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC));
        byte[] out = FastTransform.classFile(loader).transformClass(m, body.andThen(field));
        return done[0] && done[1] ? out : null;
    }

    static byte[] writeCounter(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(TABLE)) return pzbutter.Miss.because("LuaRewrites.writeCounter: !m.thisClass().asInternalName().equals(TABLE)");
        if (m.fields().stream().anyMatch(x -> x.fieldName().equalsString("pzb$writes"))) return pzbutter.Miss.because("LuaRewrites.writeCounter: m.fields().stream().anyMatch(x -> x.fieldName().equalsString(\"pzb$writes\"))");
        String rawset = "(Ljava/lang/Object;Ljava/lang/Object;)V";
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("rawset") && x.methodType().equalsString(rawset))) return pzbutter.Miss.because("LuaRewrites.writeCounter: m.methods().stream().noneMatch(x -> x.methodName().equalsString(\"rawset\") && x.methodType(");
        ClassDesc self = ClassDesc.of("se.krka.kahlua.j2se.KahluaTableImpl"), uw = ClassDesc.of("pzbutter.UiWrites"), map = ClassDesc.of("java.util.Map");
        java.util.function.Consumer<java.lang.classfile.CodeBuilder> bump = cb -> {
            java.lang.classfile.Label quiet = cb.newLabel();
            cb.aload(0).dup().getfield(self, "pzb$writes", ConstantDescs.CD_int).iconst_1().iadd().putfield(self, "pzb$writes", ConstantDescs.CD_int)
                .aload(0).getfield(self, "pzb$watched", ConstantDescs.CD_int).ifeq(quiet)
                .invokestatic(uw, "dirty", MethodTypeDesc.of(ConstantDescs.CD_void)).labelBinding(quiet);
        };
        java.lang.classfile.CodeTransform entry = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { bump.accept(cb); }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        int[] seen = new int[2];   // the Map.put and Map.remove sites found in rawset
        java.lang.classfile.CodeTransform set = new java.lang.classfile.CodeTransform() {
            String pending;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (pending != null) {
                    String p = pending;
                    pending = null;
                    if (e instanceof java.lang.classfile.instruction.StackInstruction si && si.opcode() == java.lang.classfile.Opcode.POP) {
                        java.lang.classfile.Label skip = cb.newLabel();
                        if (p.equals("put")) cb.aload(2).invokestatic(uw, "changed", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object, ConstantDescs.CD_Object));
                        else cb.invokestatic(uw, "removed", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                        cb.ifeq(skip);
                        bump.accept(cb);
                        cb.labelBinding(skip);
                        return;   // the pop is replaced: the answer was consumed above
                    }
                }
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction ii && ii.owner().asInternalName().equals("java/util/Map")
                        && ii.opcode() == java.lang.classfile.Opcode.INVOKEINTERFACE) {
                    if (ii.name().equalsString("put")) { pending = "put"; seen[0]++; }
                    else if (ii.name().equalsString("remove")) { pending = "remove"; seen[1]++; }
                }
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue();
                java.lang.classfile.CodeTransform t = n.equals("rawset") && mm.methodType().equalsString(rawset) ? set
                    : n.equals("wipe") || n.equals("setMetatable") || n.equals("load") ? entry : null;
                if (t != null) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(t)); return; }
            }
            cb.with(e);
        };
        ClassTransform field = ClassTransform.endHandler(cb -> cb.withField("pzb$writes", ConstantDescs.CD_int, ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC)
            .withField("pzb$watched", ConstantDescs.CD_int, ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC));
        byte[] out = FastTransform.classFile(loader).transformClass(m, body.andThen(field));
        return seen[0] > 0 && seen[1] > 0 ? out : null;   // a class with no put or no remove in rawset has another shape
    }

    /**
     * luaZombieReadSkip: every write path of KahluaTableImpl (rawset, wipe, setMetatable, load) tells LuaZombie.wrote() first, so a handler
     * run that wrote any table anywhere is seen. No field is added. A write of an unchanged value counts too: that only costs a skip.
     */
    static byte[] tableWrites(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(TABLE)) return pzbutter.Miss.because("LuaRewrites.tableWrites: !m.thisClass().asInternalName().equals(TABLE)");
        String rawset = "(Ljava/lang/Object;Ljava/lang/Object;)V";
        for (java.lang.classfile.MethodModel mm : m.methods()) {
            if (mm.methodName().equalsString("rawset") && mm.methodType().equalsString(rawset) && mm.code().isPresent()
                    && mm.code().get().elementList().stream().anyMatch(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction ii
                        && ii.owner().asInternalName().equals("pzbutter/LuaZombie") && ii.name().equalsString("wrote"))) return pzbutter.Miss.because("LuaRewrites.tableWrites: && ii.owner().asInternalName().equals(\"pzbutter/LuaZombie\") && ii.name().equalsString(\"wro");   // done
        }
        ClassDesc lz = ClassDesc.of("pzbutter.LuaZombie");
        int[] hits = {0};
        java.lang.classfile.CodeTransform entry = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(lz, "wrote", MethodTypeDesc.of(ConstantDescs.CD_void)); hits[0]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue();
                if (n.equals("rawset") && mm.methodType().equalsString(rawset) || n.equals("wipe") || n.equals("setMetatable") || n.equals("load")) {
                    cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(entry));
                    return;
                }
            }
            cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, body);
        return hits[0] >= 2 ? out : null;
    }
}
