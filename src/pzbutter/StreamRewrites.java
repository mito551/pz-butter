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
        if (!m.thisClass().asInternalName().equals(RBTRASHED)) return pzbutter.Miss.because("StreamRewrites.kidsPass: !m.thisClass().asInternalName().equals(RBTRASHED)");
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
        if (!m.thisClass().asInternalName().equals(ROOMDEF)) return pzbutter.Miss.because("StreamRewrites.kidsRoom: !m.thisClass().asInternalName().equals(ROOMDEF)");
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
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("isKidsRoom") && x.methodType().equalsString("()Z"), ct));
    }

    // TODO: Variant rounds (V-007)
    /**
     * D10 zoneEdgePrefilter: in Zone.lineSegmentIntersects and polylineOutlineSegmentIntersects, an edge whose bounding box (plus a tile) misses
     * the tested segment's skips the intersection arithmetic. Stock fall-through stays.
     */
    static byte[] zoneEdges(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ZONE)) return pzbutter.Miss.because("StreamRewrites.zoneEdges: !m.thisClass().asInternalName().equals(ZONE)");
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
        byte[] out = FastTransform.classFile(loader).transformClass(m, body);
        return seen[0] == 2 ? out : null;
    }

    static final String CHUNKMAP = "zombie/iso/IsoChunkMap";

    /** D4 chunkGridWidth: CalcChunkWidth's final cap (the "bipush 19; PZMath.min" step) is followed by StreamFast.gridWidthNow(width). */
    static byte[] gridWidth(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CHUNKMAP)) return pzbutter.Miss.because("StreamRewrites.gridWidth: !m.thisClass().asInternalName().equals(CHUNKMAP)");
        ClassDesc sf = ClassDesc.of("pzbutter.StreamFast");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            boolean after19;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.ConstantInstruction c && c.constantValue() instanceof Integer i && i == 19) after19 = true;
                else if (after19 && e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("min") && i.owner().asInternalName().equals("zombie/core/math/PZMath")) {
                    cb.invokestatic(sf, "gridWidthNow", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                    after19 = false; seen[0]++;
                } else if (!(e instanceof java.lang.classfile.PseudoInstruction)) after19 = false;
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("CalcChunkWidth") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /**
     * D4 chunkGridFollowView: ProcessChunkPos moves the target x and y north and west by StreamFast.followShift(z) after the driving
     * look-ahead and before the division by 8 (the branch target of its first null check on the player).
     */
    private static void floor(java.lang.classfile.CodeBuilder cb) {
        cb.aload(1).invokevirtual(ClassDesc.of("zombie.characters.IsoGameCharacter"), "getZ", MethodTypeDesc.of(ConstantDescs.CD_float))
          .invokestatic(ClassDesc.of("zombie.core.math.PZMath"), "fastfloor", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_float));
    }

    static byte[] followView(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CHUNKMAP)) return pzbutter.Miss.because("StreamRewrites.followView: !m.thisClass().asInternalName().equals(CHUNKMAP)");
        ClassDesc sf = ClassDesc.of("pzbutter.StreamFast");
        MethodTypeDesc shift = MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int);
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            java.lang.classfile.Label target;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (target == null && e instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.IFNULL) target = b.target();
                cb.with(e);
                if (target != null && e instanceof java.lang.classfile.instruction.LabelTarget lt && lt.label() == target && seen[0] == 0) {
                    seen[0]++;
                    // the player's floor, read here: 42.22 kept it in local 4, 42.23 no longer reads it in this method (local 4 is another int there)
                    cb.fload(2); floor(cb); cb.invokestatic(sf, "followShift", shift).i2f().fsub().fstore(2)
                      .fload(3); floor(cb); cb.invokestatic(sf, "followShift", shift).i2f().fsub().fstore(3);
                }
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("ProcessChunkPos") && x.methodType().equalsString("(Lzombie/characters/IsoGameCharacter;)V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** D5 chunkHandoffSlackWork: updateInternal's chunk count (the store after "1 + queued * 3 / width") goes through ChunkSlack.handoffCount. */
    static byte[] handoffGate(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CHUNKMAP)) return pzbutter.Miss.because("StreamRewrites.handoffGate: !m.thisClass().asInternalName().equals(CHUNKMAP)");
        ClassDesc cs = ClassDesc.of("pzbutter.ChunkSlack");
        for (var mm : m.methods()) if (mm.methodName().equalsString("updateInternal") && mm.code().isPresent())   // another key already put the gate in
            for (var e : mm.code().get()) if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/ChunkSlack")) return classFile;
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            boolean afterAdd;
            java.lang.classfile.Label lastIfeq, join;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (afterAdd && e instanceof java.lang.classfile.instruction.StoreInstruction st && st.slot() == 3 && st.typeKind() == java.lang.classfile.TypeKind.INT) {
                    cb.aload(0).invokestatic(cs, "handoffCount", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_Object));
                    seen[0]++;
                    afterAdd = false;
                    cb.with(e);
                    return;
                }
                afterAdd = e instanceof java.lang.classfile.instruction.OperatorInstruction o && o.opcode() == java.lang.classfile.Opcode.IADD;
                if (e instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.IFEQ) lastIfeq = b.target();
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("calculateZExtentsForChunkMap")) join = lastIfeq;
                cb.with(e);
                if (join != null && e instanceof java.lang.classfile.instruction.LabelTarget lt && lt.label() == join) {
                    java.lang.classfile.Label cont = cb.newLabel();
                    cb.invokestatic(cs, "inRun", MethodTypeDesc.of(ConstantDescs.CD_boolean)).ifeq(cont).return_().labelBinding(cont);
                    join = null; seen[0]++;
                }
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("updateInternal") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 2 ? out : null;
    }

    static final String VORONOI = "zombie/iso/worldgen/zombie/ZombieVoronoi";

    // TODO: Variant rounds (V-007)
    /**
     * D9 voronoiFast: evaluateCellNoise asks StreamFast.cellNoise before its sample loop; an answer replaces the loop (the cell cache
     * handling after it stays), null runs the stock loop.
     */
    static byte[] voronoi(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(VORONOI)) return pzbutter.Miss.because("StreamRewrites.voronoi: !m.thisClass().asInternalName().equals(VORONOI)");
        ClassDesc sf = ClassDesc.of("pzbutter.StreamFast"), self = ClassDesc.of("zombie.iso.worldgen.zombie.ZombieVoronoi"), sel = ClassDesc.of("zombie.iso.worldgen.zombie.ClosestSelection");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            java.lang.classfile.Label after, stock;
            int phase;   // 0: before Random is stored, 1: in the loop, 2: loop's goto seen, 3: done
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (phase == 2 && e instanceof java.lang.classfile.instruction.LoadInstruction) { cb.labelBinding(after); phase = 3; seen[0]++; }
                cb.with(e);
                if (phase == 0 && e instanceof java.lang.classfile.instruction.StoreInstruction st && st.slot() == 5) {
                    after = cb.newLabel(); stock = cb.newLabel(); phase = 1;
                    cb.aload(0).getfield(self, "seed", ConstantDescs.CD_long).aload(0).getfield(self, "numberPoints", ConstantDescs.CD_int)
                        .aload(0).getfield(self, "closestPoint", sel).aload(0).getfield(self, "scale", ConstantDescs.CD_double).iload(1).iload(2)
                        .invokestatic(sf, "cellNoise", MethodTypeDesc.of(ConstantDescs.CD_double.arrayType(), ConstantDescs.CD_long, ConstantDescs.CD_int, ConstantDescs.CD_Object,
                            ConstantDescs.CD_double, ConstantDescs.CD_int, ConstantDescs.CD_int))
                        .dup().ifnull(stock).astore(3).goto_(after).labelBinding(stock).pop();
                }
                if (phase == 1 && e instanceof java.lang.classfile.instruction.IncrementInstruction i && i.slot() == 6 && i.constant() == 1) phase = 2;
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("evaluateCellNoise") && x.methodType().equalsString("(II)[D"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** D8 worldgenPatternCache: canPlace(List, String) answers from StreamFast.canPlace. */
    static byte[] canPlace(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(WGU)) return pzbutter.Miss.because("StreamRewrites.canPlace: !m.thisClass().asInternalName().equals(WGU)");
        ClassDesc sf = ClassDesc.of("pzbutter.StreamFast"), list = ClassDesc.of("java.util.List");
        return FastTransform.replaceBody(m, loader, "canPlace", "(Ljava/util/List;Ljava/lang/String;)Z",
            cb -> cb.aload(1).aload(2).invokestatic(sf, "canPlace", MethodTypeDesc.of(ConstantDescs.CD_boolean, list, ConstantDescs.CD_String)).ireturn());
    }

    static final String ISOCHUNK = "zombie/iso/IsoChunk", WSTREAMER = "zombie/iso/WorldStreamer";

    /**
     * D1 parallel (1/2), IsoChunk.loadInWorldStreamerThread: a worker that continues the pass skips the square creation (jumps to the first
     * assert check, the start of the roof pass); there the streamer hands the rest to the pool and returns. Every read of the shared
     * chunkGetter goes through RecalcPool.getter, which answers a worker's own getter.
     */
    static byte[] recalcChunk(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ISOCHUNK)) return pzbutter.Miss.because("StreamRewrites.recalcChunk: !m.thisClass().asInternalName().equals(ISOCHUNK)");
        ClassDesc rp = ClassDesc.of("pzbutter.RecalcPool"), chunk = ClassDesc.of("zombie.iso.IsoChunk"), getter = ClassDesc.of("zombie.iso.IsoChunk$ChunkGetter");
        int[] seen = {0, 0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            java.lang.classfile.Label head;
            boolean anchored;
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                head = cb.newLabel();
                cb.invokestatic(rp, "skipHead", MethodTypeDesc.of(ConstantDescs.CD_boolean)).ifne(head);
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                boolean stat = e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC;
                if (!anchored && stat && ((java.lang.classfile.instruction.FieldInstruction) e).name().equalsString("$assertionsDisabled")) {
                    anchored = true; seen[0]++;
                    java.lang.classfile.Label go = cb.newLabel();
                    cb.labelBinding(head).aload(0).invokestatic(rp, "offload", MethodTypeDesc.of(ConstantDescs.CD_boolean, chunk)).ifeq(go).return_().labelBinding(go);
                }
                cb.with(e);
                if (stat && ((java.lang.classfile.instruction.FieldInstruction) e).name().equalsString("chunkGetter")
                        && ((java.lang.classfile.instruction.FieldInstruction) e).owner().asInternalName().equals(ISOCHUNK)) {
                    seen[1]++;
                    cb.invokestatic(rp, "getter", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object)).checkcast(getter);
                }
            }
        };
        try {
            byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
                x -> x.methodName().equalsString("loadInWorldStreamerThread") && x.methodType().equalsString("()V"), ct));
            return seen[0] == 1 && seen[1] == 4 ? out : null;
        } catch (RuntimeException ex) {
            return pzbutter.Miss.because("StreamRewrites.recalcChunk: catch (RuntimeException ex)");
        }
    }

    /**
     * D1 parallel (2/2), WorldStreamer: threadLoop starts with RecalcPool.tick; DoChunkAlways' add to loadGridSquare becomes RecalcPool.publish;
     * isBusy counts the pool's chunks; stop publishes what the pool holds once the thread has ended.
     */
    static byte[] recalcStreamer(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(WSTREAMER)) return pzbutter.Miss.because("StreamRewrites.recalcStreamer: !m.thisClass().asInternalName().equals(WSTREAMER)");
        ClassDesc rp = ClassDesc.of("pzbutter.RecalcPool"), chunk = ClassDesc.of("zombie.iso.IsoChunk");
        MethodTypeDesc v = MethodTypeDesc.of(ConstantDescs.CD_void);
        int[] seen = {0, 0, 0, 0};
        java.lang.classfile.CodeTransform loop = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(rp, "tick", v); seen[0]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        java.lang.classfile.CodeTransform doChunk = new java.lang.classfile.CodeTransform() {
            int st;   // 0: scanning; 1: after getstatic loadGridSquare; 2: after aload_1; 3: after the add
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.PseudoInstruction) { cb.with(e); return; }
                if (st == 0) {
                    if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC
                            && f.name().equalsString("loadGridSquare") && f.owner().asInternalName().equals(ISOCHUNK)) { st = 1; return; }
                    cb.with(e); return;
                }
                if (st == 1 && e instanceof java.lang.classfile.instruction.LoadInstruction l && l.slot() == 1) { st = 2; return; }
                if (st == 2 && e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("add")) { st = 3; return; }
                if (st == 3 && e instanceof java.lang.classfile.instruction.StackInstruction s && s.opcode() == java.lang.classfile.Opcode.POP) {
                    cb.aload(1).invokestatic(rp, "publish", MethodTypeDesc.of(ConstantDescs.CD_void, chunk));
                    st = 4; seen[1]++; return;
                }
                if (st != 4) seen[1] = -100;   // an unexpected shape: the output is dropped
                cb.with(e);
            }
        };
        java.lang.classfile.CodeTransform busy = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.ReturnInstruction r && r.opcode() == java.lang.classfile.Opcode.IRETURN) {
                    cb.invokestatic(rp, "busy", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean)); seen[2]++;
                }
                cb.with(e);
            }
        };
        java.lang.classfile.CodeTransform stop = new java.lang.classfile.CodeTransform() {
            boolean done;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (!done && e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETFIELD && f.name().equalsString("jobList")) {
                    done = true; seen[3]++;
                    cb.invokestatic(rp, "stopped", v);
                }
                cb.with(e);
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue(), d = mm.methodType().stringValue();
                java.lang.classfile.CodeTransform c = n.equals("threadLoop") && d.equals("()V") ? loop
                    : n.equals("DoChunkAlways") ? doChunk : n.equals("isBusy") && d.equals("()Z") ? busy : n.equals("stop") && d.equals("()V") ? stop : null;
                if (c != null) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(c)); return; }
            }
            cb.with(e);
        };
        try {
            byte[] out = FastTransform.classFile(loader).transformClass(m, body);
            return seen[0] == 1 && seen[1] == 1 && seen[2] >= 1 && seen[3] == 1 ? out : null;
        } catch (RuntimeException ex) {
            return pzbutter.Miss.because("StreamRewrites.recalcStreamer: catch (RuntimeException ex)");
        }
    }

    static final String ISOWORLD = "zombie/iso/IsoWorld", COMPARATOR = "zombie/iso/WorldStreamer$ChunkComparator", LIGHTING = "zombie/iso/LightingJNI";

    /**
     * D3 centerFirstLoad (1/4), IsoWorld.init: CenterFirst.centerSet runs before WorldStreamer.create; the streamer-idle wait asks
     * CenterFirst.loadBusy(streamer) in place of isBusy.
     */
    static byte[] centerWorld(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ISOWORLD)) return pzbutter.Miss.because("StreamRewrites.centerWorld: !m.thisClass().asInternalName().equals(ISOWORLD)");
        ClassDesc cf = ClassDesc.of("pzbutter.CenterFirst"), ws = ClassDesc.of("zombie.iso.WorldStreamer");
        int[] seen = {0, 0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals(WSTREAMER)) {
                    if (i.name().equalsString("create") && i.type().equalsString("()V")) { cb.invokestatic(cf, "centerSet", MethodTypeDesc.of(ConstantDescs.CD_void)); seen[0]++; }
                    else if (i.name().equalsString("isBusy") && i.type().equalsString("()Z")) { cb.invokestatic(cf, "loadBusy", MethodTypeDesc.of(ConstantDescs.CD_boolean, ws)); seen[1]++; return; }
                }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("init") && x.methodType().stringValue().startsWith("()V"), ct));
        return seen[0] == 1 && seen[1] == 1 ? out : null;
    }

    /** D3 (2/4), WorldStreamer.ChunkComparator.init: CenterFirst.comparatorFill(pos) before its return. */
    static byte[] centerComparator(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(COMPARATOR)) return pzbutter.Miss.because("StreamRewrites.centerComparator: !m.thisClass().asInternalName().equals(COMPARATOR)");
        ClassDesc cf = ClassDesc.of("pzbutter.CenterFirst"), self = ClassDesc.of("zombie.iso.WorldStreamer$ChunkComparator"), vec = ClassDesc.of("zombie.iso.Vector2").arrayType();
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.ReturnInstruction) {
                    cb.aload(0).getfield(self, "pos", vec).invokestatic(cf, "comparatorFill", MethodTypeDesc.of(ConstantDescs.CD_void, vec)); seen[0]++;
                }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("init") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** D3 (3/4), IsoChunkMap.processAllLoadGridSquare: each "loadGridSquare.poll()" becomes CenterFirst.pollLoad(). */
    static byte[] centerHandoff(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CHUNKMAP)) return pzbutter.Miss.because("StreamRewrites.centerHandoff: !m.thisClass().asInternalName().equals(CHUNKMAP)");
        ClassDesc cf = ClassDesc.of("pzbutter.CenterFirst");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            java.lang.classfile.CodeElement pending;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (pending != null) {
                    java.lang.classfile.CodeElement p = pending; pending = null;
                    if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("poll") && i.owner().asInternalName().equals("zombie/util/CappedConcurrentQueue")) {
                        cb.invokestatic(cf, "pollLoad", MethodTypeDesc.of(ConstantDescs.CD_Object)); seen[0]++; return;
                    }
                    cb.with(p);
                }
                if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC && f.name().equalsString("loadGridSquare")) { pending = e; return; }
                cb.with(e);
            }
            @Override public void atEnd(java.lang.classfile.CodeBuilder cb) { if (pending != null) { cb.with(pending); pending = null; } }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("processAllLoadGridSquare") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 2 ? out : null;
    }

    /** D3 (4/4), LightingJNI.update: the grid walk's IsoChunkMap.getChunk(x, y) becomes CenterFirst.lightChunk(map, x, y). */
    static byte[] centerLighting(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(LIGHTING)) return pzbutter.Miss.because("StreamRewrites.centerLighting: !m.thisClass().asInternalName().equals(LIGHTING)");
        ClassDesc cf = ClassDesc.of("pzbutter.CenterFirst"), map = ClassDesc.of("zombie.iso.IsoChunkMap"), chunk = ClassDesc.of("zombie.iso.IsoChunk");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("getChunk") && i.owner().asInternalName().equals(CHUNKMAP)
                        && i.type().equalsString("(II)Lzombie/iso/IsoChunk;")) {
                    cb.invokestatic(cf, "lightChunk", MethodTypeDesc.of(chunk, map, ConstantDescs.CD_int, ConstantDescs.CD_int)); seen[0]++; return;
                }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("update") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    // ---- D7 luaLoadStream ----

    static final String JS = "pzbutter.JoinSteps";

    /**
     * D7 (1/3): makes a method that walks squares in a z / y / x loop pair resumable. At the header of the innermost x loop of each walk (slot
     * innerSlot, "x < 8") the method asks JoinSteps.yieldHere; when it says yes the live locals of that frame are boxed into an array, handed to
     * JoinSteps.park and the method returns. A second call asks JoinSteps.resumeState first: a non-zero answer restores the locals and jumps to the
     * anchor. Returns null unless exactly walks anchors are found (IsoChunk.doLoadGridsquare has two).
     */
    static byte[] joinSteps(byte[] classFile, ClassLoader loader, String owner, String method, String desc, int innerSlot, int walks) {
        try {
            ClassModel m = ClassFile.of().parse(classFile);
            if (!m.thisClass().asInternalName().equals(owner)) return pzbutter.Miss.because("StreamRewrites.joinSteps: !m.thisClass().asInternalName().equals(owner)");
            java.lang.classfile.MethodModel mm = Rewrites.method(m, method, desc);
            if (mm == null || mm.code().isEmpty()) return pzbutter.Miss.because("StreamRewrites.joinSteps: mm == null || mm.code().isEmpty()");
            java.lang.classfile.CodeModel code = mm.code().get();
            var smt = code.findAttribute(java.lang.classfile.Attributes.stackMapTable()).orElse(null);
            if (smt == null) return pzbutter.Miss.because("StreamRewrites.joinSteps: smt == null");
            java.util.Map<java.lang.classfile.Label, java.util.List<java.lang.classfile.attribute.StackMapFrameInfo.VerificationTypeInfo>> frames = new java.util.HashMap<>();
            for (var f : smt.entries()) frames.put(f.target(), f.locals());
            java.util.List<java.lang.classfile.CodeElement> els = code.elementList();
            java.util.List<java.lang.classfile.Label> anchors = new java.util.ArrayList<>();
            for (int i = 0; i < els.size(); i++) {
                if (!(els.get(i) instanceof java.lang.classfile.instruction.LabelTarget lt) || !frames.containsKey(lt.label())) continue;
                java.util.List<java.lang.classfile.CodeElement> next = new java.util.ArrayList<>();
                for (int j = i + 1; j < els.size() && next.size() < 3; j++) if (!(els.get(j) instanceof java.lang.classfile.PseudoInstruction)) next.add(els.get(j));
                if (next.size() == 3 && next.get(0) instanceof java.lang.classfile.instruction.LoadInstruction l && l.slot() == innerSlot && l.typeKind() == java.lang.classfile.TypeKind.INT
                        && next.get(1) instanceof java.lang.classfile.instruction.ConstantInstruction c && c.constantValue() instanceof Integer n && n == 8
                        && next.get(2) instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.IF_ICMPGE) anchors.add(lt.label());
            }
            if (anchors.size() != walks) return pzbutter.Miss.because("StreamRewrites.joinSteps: anchors.size() != walks");
            // restorable locals of each anchor: {slot, kind, class}
            java.util.List<java.util.List<Object[]>> locals = new java.util.ArrayList<>();
            for (var a : anchors) {
                java.util.List<Object[]> ls = new java.util.ArrayList<>();
                int slot = 0;
                for (var vt : frames.get(a)) {
                    String kind; Object cls = null; int size = 1;
                    if (vt instanceof java.lang.classfile.attribute.StackMapFrameInfo.SimpleVerificationTypeInfo s) {
                        switch (s) {
                            case INTEGER -> kind = "I";
                            case FLOAT -> kind = "F";
                            case LONG -> { kind = "J"; size = 2; }
                            case DOUBLE -> { kind = "D"; size = 2; }
                            case NULL -> kind = "N";
                            case TOP -> kind = null;
                            default -> { return null; }
                        }
                    } else if (vt instanceof java.lang.classfile.attribute.StackMapFrameInfo.ObjectVerificationTypeInfo o) { kind = "L"; cls = o.classSymbol(); }
                    else return pzbutter.Miss.because("StreamRewrites.joinSteps: else");
                    if (slot > 0 && kind != null) ls.add(new Object[] {slot, kind, cls});
                    slot += size;
                }
                locals.add(ls);
            }
            ClassDesc js = ClassDesc.of(JS), obj = ConstantDescs.CD_Object, objs = obj.arrayType();
            ClassDesc cInt = ConstantDescs.CD_Integer, cFloat = ConstantDescs.CD_Float, cLong = ConstantDescs.CD_Long, cDouble = ConstantDescs.CD_Double;
            java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
                int stateSlot, arrSlot;
                @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                    stateSlot = cb.allocateLocal(java.lang.classfile.TypeKind.INT);
                    arrSlot = cb.allocateLocal(java.lang.classfile.TypeKind.REFERENCE);
                    java.lang.classfile.Label fresh = cb.newLabel();
                    cb.aload(0).invokestatic(js, "resumeState", MethodTypeDesc.of(ConstantDescs.CD_int, obj)).istore(stateSlot);
                    cb.iload(stateSlot).ifeq(fresh);
                    cb.aload(0).invokestatic(js, "savedFor", MethodTypeDesc.of(objs, obj)).astore(arrSlot);
                    for (int k = 0; k < anchors.size(); k++) {
                        java.lang.classfile.Label next = cb.newLabel();
                        cb.iload(stateSlot).ldc(k + 1).if_icmpne(next);
                        var ls = locals.get(k);
                        for (int i = 0; i < ls.size(); i++) {
                            int slot = (Integer) ls.get(i)[0]; String kind = (String) ls.get(i)[1];
                            if (kind.equals("N")) { cb.aconst_null().astore(slot); continue; }
                            cb.aload(arrSlot).ldc(i).aaload();
                            switch (kind) {
                                case "I" -> cb.checkcast(cInt).invokevirtual(cInt, "intValue", MethodTypeDesc.of(ConstantDescs.CD_int)).istore(slot);
                                case "F" -> cb.checkcast(cFloat).invokevirtual(cFloat, "floatValue", MethodTypeDesc.of(ConstantDescs.CD_float)).fstore(slot);
                                case "J" -> cb.checkcast(cLong).invokevirtual(cLong, "longValue", MethodTypeDesc.of(ConstantDescs.CD_long)).lstore(slot);
                                case "D" -> cb.checkcast(cDouble).invokevirtual(cDouble, "doubleValue", MethodTypeDesc.of(ConstantDescs.CD_double)).dstore(slot);
                                default -> cb.checkcast((ClassDesc) ls.get(i)[2]).astore(slot);
                            }
                        }
                        cb.goto_(anchors.get(k)).labelBinding(next);
                    }
                    cb.labelBinding(fresh);
                }
                @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                    cb.with(e);
                    if (e instanceof java.lang.classfile.instruction.LabelTarget lt) {
                        int k = anchors.indexOf(lt.label());
                        if (k < 0) return;
                        java.lang.classfile.Label go = cb.newLabel();
                        var ls = locals.get(k);
                        cb.aload(0).invokestatic(js, "yieldHere", MethodTypeDesc.of(ConstantDescs.CD_boolean, obj)).ifeq(go);
                        cb.ldc(ls.size()).anewarray(obj).astore(arrSlot);
                        for (int i = 0; i < ls.size(); i++) {
                            int slot = (Integer) ls.get(i)[0]; String kind = (String) ls.get(i)[1];
                            cb.aload(arrSlot).ldc(i);
                            switch (kind) {
                                case "I" -> cb.iload(slot).invokestatic(cInt, "valueOf", MethodTypeDesc.of(cInt, ConstantDescs.CD_int));
                                case "F" -> cb.fload(slot).invokestatic(cFloat, "valueOf", MethodTypeDesc.of(cFloat, ConstantDescs.CD_float));
                                case "J" -> cb.lload(slot).invokestatic(cLong, "valueOf", MethodTypeDesc.of(cLong, ConstantDescs.CD_long));
                                case "D" -> cb.dload(slot).invokestatic(cDouble, "valueOf", MethodTypeDesc.of(cDouble, ConstantDescs.CD_double));
                                case "N" -> cb.aconst_null();
                                default -> cb.aload(slot);
                            }
                            cb.aastore();
                        }
                        cb.aload(0).ldc(k + 1).aload(arrSlot).invokestatic(js, "park", MethodTypeDesc.of(ConstantDescs.CD_void, obj, ConstantDescs.CD_int, objs)).return_().labelBinding(go);
                    }
                }
            };
            return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
                x -> x.methodName().equalsString(method) && x.methodType().equalsString(desc), ct));
        } catch (RuntimeException ex) {
            return pzbutter.Miss.because("StreamRewrites.joinSteps: catch (RuntimeException ex)");
        }
    }

    /** D7: IsoChunk.doLoadGridsquare, x loop in slot 7, two walks. */
    static byte[] joinChunk(byte[] classFile, ClassLoader loader) { return joinSteps(classFile, loader, ISOCHUNK, "doLoadGridsquare", "()V", 7, 2); }

    /** D7 (2/3): the paths that take a chunk away start with JoinSteps.finishNow(this). */
    static byte[] joinFinish(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ISOCHUNK)) return pzbutter.Miss.because("StreamRewrites.joinFinish: !m.thisClass().asInternalName().equals(ISOCHUNK)");
        ClassDesc js = ClassDesc.of(JS);
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.aload(0).invokestatic(js, "finishNow", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object)); seen[0]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> {
            String n = x.methodName().stringValue(), d = x.methodType().stringValue();
            return n.equals("removeFromWorld") && d.equals("()V") || n.equals("resetForStore") && d.equals("()V") || n.equals("Save") && (d.equals("(Z)V") || d.startsWith("(Ljava/nio/ByteBuffer;"));
        }, ct));
        return seen[0] == 4 ? out : null;
    }

    /** D7 (3/3): processAllLoadGridSquare starts with JoinSteps.loadAll(). */
    static byte[] joinLoadAll(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CHUNKMAP)) return pzbutter.Miss.because("StreamRewrites.joinLoadAll: !m.thisClass().asInternalName().equals(CHUNKMAP)");
        ClassDesc js = ClassDesc.of(JS);
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(js, "loadAll", MethodTypeDesc.of(ConstantDescs.CD_void)); seen[0]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("processAllLoadGridSquare") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }
}
