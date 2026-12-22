package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** Phase F bake and render rewrites of FBORenderCell and neighbours. Each returns null unless every anchor was found as expected. */
final class BakeRewrites {
    private BakeRewrites() {}

    static final String CELL = LightRewrites.CELL;

    /** Runs a body transform on one method; the transform counts what it found. */
    static byte[] on(byte[] cf, ClassLoader loader, String cls, String method, String desc, CodeTransform ct) {
        try {
            ClassModel m = ClassFile.of().parse(cf);
            if (!m.thisClass().asInternalName().equals(cls)) return pzbutter.Miss.because("BakeRewrites.on: !m.thisClass().asInternalName().equals(cls)");
            return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
                x -> x.methodName().equalsString(method) && x.methodType().equalsString(desc), ct));
        } catch (Throwable t) { if (System.getProperty("pzb.dbg") != null) t.printStackTrace();
            return pzbutter.Miss.because("BakeRewrites.on: catch (Throwable t)");
        }
    }

    /** checkNewlyOnScreenChunks(int): RenderTopUp.tick(player) before the first instruction. */
    static byte[] topUp(byte[] cf, ClassLoader loader) {
        int[] first = {0};
        CodeTransform ct = (cb, e) -> {
            if (first[0]++ == 0) {
                cb.iload(1);
                cb.invokestatic(ClassDesc.of("pzbutter.RenderTopUp"), "tick", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int));
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, CELL, "checkNewlyOnScreenChunks", "(I)Z", ct);
        return out;
    }

    private static final ClassDesc ZR = ClassDesc.of("pzbutter.ZoomRetain"), LEVELS = ClassDesc.of("zombie.iso.fboRenderChunk.FBORenderLevels"),
        CHUNK = ClassDesc.of("zombie.iso.IsoChunk"), MGR = ClassDesc.of("zombie.iso.fboRenderChunk.FBORenderChunkManager");

    private static boolean call(java.lang.classfile.CodeElement e, String owner, String name) {
        return e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString(name) && i.owner().asInternalName().equals(owner);
    }

    /**
     * zoomRetain (1/2), checkNewlyOnScreenChunks: both freeFBOsForLevel calls become ZoomRetain.release(levels, level, chunk, player) (chunk is local 8,
     * player local 1), the invalidateLevel(level, 1024) of a level coming back on screen becomes ZoomRetain.returned(..., chunk, player, zoom) (zoom is
     * local 3), and ZoomRetain.plan(player) comes first.
     */
    static byte[] zoomCheck(byte[] cf, ClassLoader loader) {
        int[] first = {0}, free = {0}, ret = {0};
        boolean[] saw1024 = {false};
        CodeTransform ct = (cb, e) -> {
            if (first[0]++ == 0) {
                cb.iload(1);
                cb.invokestatic(ZR, "plan", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int));
            }
            if (e instanceof java.lang.classfile.instruction.ConstantInstruction k && k.constantValue() instanceof Long v) saw1024[0] = v == 1024L;
            if (call(e, "zombie/iso/fboRenderChunk/FBORenderLevels", "freeFBOsForLevel")) {
                free[0]++;
                cb.aload(8); cb.iload(1);
                cb.invokestatic(ZR, "release", MethodTypeDesc.of(ConstantDescs.CD_void, LEVELS, ConstantDescs.CD_int, CHUNK, ConstantDescs.CD_int));
                return;
            }
            if (saw1024[0] && call(e, "zombie/iso/fboRenderChunk/FBORenderLevels", "invalidateLevel")) {
                ret[0]++; saw1024[0] = false;
                cb.aload(8); cb.iload(1); cb.fload(3);
                cb.invokestatic(ZR, "returned", MethodTypeDesc.of(ConstantDescs.CD_void, LEVELS, ConstantDescs.CD_int, ConstantDescs.CD_long, CHUNK, ConstantDescs.CD_int, ConstantDescs.CD_float));
                return;
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, CELL, "checkNewlyOnScreenChunks", "(I)Z", ct);
        return out != null && free[0] == 2 && ret[0] == 1 ? out : null;
    }

    /**
     * zoomRetain (2/2), renderOneLevel: its first freeFBOsForLevel (the off-screen early exit) and its beginRenderChunkLevel call. 42.23 dropped
     * the IsoCell$PerPlayerRender parameter, so the int after it moved from local 4 to local 3: both shapes are tried.
     */
    static byte[] zoomLevel(byte[] cf, ClassLoader loader) {
        byte[] out = zoomLevel(cf, loader, "(Lzombie/iso/IsoChunk;IIJLzombie/core/opengl/Shader;Lzombie/core/opengl/Shader;)V", 3);
        return out != null ? out : zoomLevel(cf, loader, "(Lzombie/iso/IsoChunk;ILzombie/iso/IsoCell$PerPlayerRender;IJLzombie/core/opengl/Shader;Lzombie/core/opengl/Shader;)V", 4);
    }

    private static byte[] zoomLevel(byte[] cf, ClassLoader loader, String desc, int intSlot) {
        int[] free = {0}, begin = {0};
        CodeTransform ct = (cb, e) -> {
            if (call(e, "zombie/iso/fboRenderChunk/FBORenderLevels", "freeFBOsForLevel")) {
                cb.aload(1); cb.iload(intSlot);
                cb.invokestatic(ZR, free[0]++ == 0 ? "release" : "drop", MethodTypeDesc.of(ConstantDescs.CD_void, LEVELS, ConstantDescs.CD_int, CHUNK, ConstantDescs.CD_int));
                return;
            }
            if (call(e, "zombie/iso/fboRenderChunk/FBORenderChunkManager", "beginRenderChunkLevel")) {
                begin[0]++;
                cb.invokestatic(ZR, "begin", MethodTypeDesc.of(ConstantDescs.CD_boolean, MGR, CHUNK, ConstantDescs.CD_int, ConstantDescs.CD_float, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean));
                return;
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, CELL, "renderOneLevel", desc, ct);
        return out != null && free[0] == 2 && begin[0] == 1 ? out : null;
    }

    /**
     * translucentOrderCache, renderOneLevel_Translucent: after the scratch list (local 9) is cleared, TranslucentOrder.reuse(chunk 2, player 1, level 3,
     * scratch, list 6, list 7, list 8) decides to jump past the merge and the sort; after the sort the result is stored.
     */
    static byte[] translucentOrder(byte[] cf, ClassLoader loader) {
        int[] clear = {0}, sort = {0};
        java.lang.classfile.Label[] end = new java.lang.classfile.Label[1];
        ClassDesc to = ClassDesc.of("pzbutter.TranslucentOrder"), list = ClassDesc.of("java.util.List"), al = ClassDesc.of("java.util.ArrayList");
        CodeTransform ct = (cb, e) -> {
            cb.with(e);
            if (clear[0] == 0 && call(e, "java/util/ArrayList", "clear")) {
                clear[0]++;
                end[0] = cb.newLabel();
                cb.aload(2); cb.iload(1); cb.iload(3); cb.aload(9); cb.aload(6); cb.aload(7); cb.aload(8);
                cb.invokestatic(to, "reuse", MethodTypeDesc.of(ConstantDescs.CD_boolean, CHUNK, ConstantDescs.CD_int, ConstantDescs.CD_int, al, list, list, list));
                cb.ifne(end[0]);
            } else if (clear[0] == 1 && sort[0] == 0 && call(e, "java/util/ArrayList", "sort")) {
                sort[0]++;
                cb.labelBinding(end[0]);
            }
        };
        byte[] out = on(cf, loader, CELL, "renderOneLevel_Translucent", "(ILzombie/iso/IsoChunk;I)V", ct);
        return out != null && clear[0] == 1 && sort[0] == 1 ? out : null;
    }

    /**
     * treeRebakeLazy: checkTreeTranslucency gets TreeLazy.before(tree) after the first store to local 9, its two "iconst_1; istore 5" become
     * istore 5 of TreeLazy.changed(local 5, tree), and the "iload 9" that gates the neighbour invalidation goes through TreeLazy.neighbour(flag, tree)
     * (tree is local 8); checkChunksWithTrees starts with TreeLazy.expire(player).
     */
    static byte[] treeLazy(byte[] cf, ClassLoader loader) {
        ClassDesc tl = ClassDesc.of("pzbutter.TreeLazy"), tree = ClassDesc.of("zombie.iso.objects.IsoTree");
        int[] before = {0}, changed = {0}, neighbour = {0};
        boolean[] held = {false};
        CodeTransform a = (cb, e) -> {
            if (held[0]) {
                held[0] = false;
                if (e instanceof java.lang.classfile.instruction.StoreInstruction st && st.slot() == 5) {
                    changed[0]++;
                    cb.iload(5); cb.aload(8);
                    cb.invokestatic(tl, "changed", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, tree));
                    cb.istore(5);
                    return;
                }
                cb.iconst_1();
            }
            if (e instanceof java.lang.classfile.instruction.ConstantInstruction c && c.opcode() == java.lang.classfile.Opcode.ICONST_1) { held[0] = true; return; }
            if (e instanceof java.lang.classfile.instruction.LoadInstruction l && l.opcode() == java.lang.classfile.Opcode.ILOAD && l.slot() == 9) {
                neighbour[0]++;
                cb.iload(9); cb.aload(8);
                cb.invokestatic(tl, "neighbour", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, tree));
                return;
            }
            cb.with(e);
            if (before[0] == 0 && e instanceof java.lang.classfile.instruction.StoreInstruction st && st.slot() == 9) {
                before[0]++;
                cb.aload(8);
                cb.invokestatic(tl, "before", MethodTypeDesc.of(ConstantDescs.CD_void, tree));
            }
        };
        int[] first = {0};
        CodeTransform b = (cb, e) -> {
            if (first[0]++ == 0) {
                cb.iload(1);
                cb.invokestatic(tl, "expire", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int));
            }
            cb.with(e);
        };
        byte[] one = on(cf, loader, CELL, "checkTreeTranslucency", "(ILzombie/iso/fboRenderChunk/FBORenderLevels;)Z", a);
        if (one == null || before[0] != 1 || changed[0] != 2 || neighbour[0] != 1) return pzbutter.Miss.because("BakeRewrites.treeLazy: one == null || before[0] != 1 || changed[0] != 2 || neighbour[0] != 1");
        return on(one, loader, CELL, "checkChunksWithTrees", "(I)V", b);
    }

    /** treeCutawayReach: every ireturn of isTranslucentTree becomes CutawayReach.filter(result, tree). */
    static byte[] reach(byte[] cf, ClassLoader loader) {
        int[] seen = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof java.lang.classfile.instruction.ReturnInstruction r && r.opcode() == java.lang.classfile.Opcode.IRETURN) {
                seen[0]++;
                cb.aload(1);
                cb.invokestatic(ClassDesc.of("pzbutter.CutawayReach"), "filter", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, CELL, "isTranslucentTree", "(Lzombie/iso/IsoObject;)Z", ct);
        return out != null && seen[0] >= 2 ? out : null;
    }

    /**
     * treeBakeDirect: renderMinusFloor_NotDoorOrWall(object) starts with TreeDirect.enter(object); every return and a catch-all handler call
     * TreeDirect.exit() first. (static void calls, so the handler keeps the exception on the stack.)
     */
    static byte[] treeDirect(byte[] cf, ClassLoader loader) {
        ClassDesc td = ClassDesc.of("pzbutter.TreeDirect");
        int[] rets = {0};
        java.lang.classfile.Label[][] l = new java.lang.classfile.Label[1][];
        CodeTransform ct = new CodeTransform() {
            boolean first = true;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (first) {
                    first = false;
                    l[0] = new java.lang.classfile.Label[] {cb.newLabel(), cb.newLabel(), cb.newLabel()};
                    cb.aload(1);
                    cb.invokestatic(td, "enter", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object));
                    cb.labelBinding(l[0][0]);
                }
                if (e instanceof java.lang.classfile.instruction.ReturnInstruction) {
                    rets[0]++;
                    cb.invokestatic(td, "exit", MethodTypeDesc.of(ConstantDescs.CD_void));
                }
                cb.with(e);
            }
            @Override public void atEnd(java.lang.classfile.CodeBuilder cb) {
                if (l[0] == null) return;
                cb.labelBinding(l[0][1]);
                cb.labelBinding(l[0][2]);
                cb.invokestatic(td, "exit", MethodTypeDesc.of(ConstantDescs.CD_void));
                cb.athrow();
                cb.exceptionCatchAll(l[0][0], l[0][1], l[0][2]);
            }
        };
        byte[] out = on(cf, loader, CELL, "renderMinusFloor_NotDoorOrWall", "(Lzombie/iso/IsoObject;)V", ct);
        return out != null && rets[0] >= 1 ? out : null;
    }

    /** stencilMaskProgram: renderInternal gets ProgramGuards.beforeStencilMask() right before its IsoCell.drawStencilMask() call. */
    static byte[] stencilProgram(byte[] cf, ClassLoader loader) {
        int[] seen = {0};
        CodeTransform ct = (cb, e) -> {
            if (call(e, "zombie/iso/IsoCell", "drawStencilMask") && ((java.lang.classfile.instruction.InvokeInstruction) e).type().equalsString("()V")) {
                seen[0]++;
                cb.invokestatic(ClassDesc.of("pzbutter.ProgramGuards"), "beforeStencilMask", MethodTypeDesc.of(ConstantDescs.CD_void));
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, CELL, "renderInternal", "()V", ct);
        return out != null && seen[0] == 1 ? out : null;
    }

    /** weatherNoGlGet: WeatherParticleDrawer.render's one GL11.glGetInteger(int) becomes ProgramGuards.getInteger(int). */
    static byte[] weatherProgram(byte[] cf, ClassLoader loader) {
        int[] seen = {0};
        CodeTransform ct = (cb, e) -> {
            if (call(e, "org/lwjgl/opengl/GL11", "glGetInteger") && ((java.lang.classfile.instruction.InvokeInstruction) e).type().equalsString("(I)I") && seen[0]++ == 0) {
                cb.invokestatic(ClassDesc.of("pzbutter.ProgramGuards"), "getInteger", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                return;
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, "zombie/iso/weather/fx/WeatherParticleDrawer", "render", "()V", ct);
        return out != null && seen[0] >= 1 ? out : null;
    }

    private static final String LEVELS_CLS = "zombie/iso/fboRenderChunk/FBORenderLevels";

    /**
     * puddleCache (1/2), renderPuddles: after the guards and the top level are known (the second store to local 3, the label behind it), a true from
     * PuddleCache.render(onScreenChunks, player, maxZ) ends the method.
     */
    static byte[] puddleEntry(byte[] cf, ClassLoader loader) {
        int[] stores = {0}, injected = {0};
        boolean[] armed = {false};
        ClassDesc cell = ClassDesc.of("zombie.iso.fboRenderChunk.FBORenderCell"), per = ClassDesc.of("zombie.iso.fboRenderChunk.FBORenderCell$PerPlayerData");
        CodeTransform ct = (cb, e) -> {
            if (armed[0] && e instanceof java.lang.classfile.Instruction) {
                armed[0] = false;
                injected[0]++;
                cb.aload(0);
                cb.getfield(cell, "perPlayerData", per.arrayType());
                cb.iload(1);
                cb.aaload();
                cb.getfield(per, "onScreenChunks", ClassDesc.of("java.util.ArrayList"));
                cb.iload(1);
                cb.iload(3);
                cb.invokestatic(ClassDesc.of("pzbutter.PuddleCache"), "render",
                    MethodTypeDesc.of(ConstantDescs.CD_boolean, ClassDesc.of("java.util.ArrayList"), ConstantDescs.CD_int, ConstantDescs.CD_int));
                cb.ifThen(b -> b.return_());
            }
            cb.with(e);
            if (e instanceof java.lang.classfile.instruction.StoreInstruction s && s.slot() == 3 && s.typeKind() == java.lang.classfile.TypeKind.INT && ++stores[0] == 2) armed[0] = true;
        };
        byte[] out = on(cf, loader, CELL, "renderPuddles", "(I)V", ct);
        return out != null && injected[0] == 1 ? out : null;
    }

    /** puddleCache (2/2), FBORenderLevels.clearCachedSquares(level): PuddleCache.invalidate(this, level) first. */
    static byte[] puddleClear(byte[] cf, ClassLoader loader) {
        int[] first = {0};
        CodeTransform ct = (cb, e) -> {
            if (first[0]++ == 0) {
                cb.aload(0);
                cb.iload(1);
                cb.invokestatic(ClassDesc.of("pzbutter.PuddleCache"), "invalidate", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_int));
            }
            cb.with(e);
        };
        return on(cf, loader, LEVELS_CLS, "clearCachedSquares", "(I)V", ct);
    }

    private static final String PUDDLES_CLS = "zombie/iso/IsoPuddles";

    /**
     * puddleVbo IsoPuddles.puddlesGeometry(start, count): a true from PuddleVbo.draw(start, count) restores the sprite ring's buffers (the
     * stock tail) and returns before the stock loop.
     */
    static byte[] puddleGeometry(byte[] cf, ClassLoader loader) {
        int[] first = {0};
        ClassDesc sr = ClassDesc.of("zombie.core.SpriteRenderer"), ring = ClassDesc.of("zombie.core.SpriteRenderer$RingBuffer");
        CodeTransform ct = (cb, e) -> {
            if (first[0]++ == 0) {
                cb.iload(1);
                cb.iload(2);
                cb.invokestatic(ClassDesc.of("pzbutter.PuddleVbo"), "draw", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int, ConstantDescs.CD_int));
                cb.ifThen(b -> {
                    b.getstatic(sr, "ringBuffer", ring);
                    b.iconst_1();
                    b.putfield(ring, "restoreVbos", ConstantDescs.CD_boolean);
                    b.return_();
                });
            }
            cb.with(e);
        };
        return on(cf, loader, PUDDLES_CLS, "puddlesGeometry", "(II)V", ct);
    }

    /**
     * fogMaskCache, ImprovedFog.renderRowsBehind: the span "chunkMap.getGridSquare(x, y, zLayer) .. covers (local 7, the check's last store)" becomes
     * FogMask.covers(chunkMap, x, y, zLayer). The square (local 2) is not read after the span. Null unless the span is exactly there once.
     */
    static byte[] fogMask(byte[] cf, ClassLoader loader) {
        ClassDesc fog = ClassDesc.of("zombie.iso.weather.fog.ImprovedFog"), map = ClassDesc.of("zombie.iso.IsoChunkMap");
        int[] state = {0, 0, 0};   // 0 before the span, 1 inside it; spans replaced; stores of local 7 seen in the span
        CodeTransform ct = (cb, e) -> {
            if (state[0] == 0 && e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC
                    && f.name().equalsString("chunkMap")) {
                state[0] = 1;
                return;
            }
            if (state[0] == 1) {
                if (e instanceof java.lang.classfile.instruction.LabelTarget || e instanceof java.lang.classfile.instruction.LineNumber
                    || e instanceof java.lang.classfile.instruction.LocalVariable || e instanceof java.lang.classfile.instruction.LocalVariableType) {
                    cb.with(e);   // debug tables point at the span's labels; keep them
                    return;
                }
                if (e instanceof java.lang.classfile.instruction.StoreInstruction s && s.slot() == 7 && ++state[2] == 2) {   // the second store: "iconst_0, istore 7" ends the null / room check
                    state[2] = 0;
                    cb.getstatic(fog, "chunkMap", map);
                    cb.iload(5);
                    cb.iload(6);
                    cb.getstatic(fog, "zLayer", ConstantDescs.CD_int);
                    cb.invokestatic(ClassDesc.of("pzbutter.FogMask"), "covers", MethodTypeDesc.of(ConstantDescs.CD_boolean, map,
                        ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int));
                    cb.istore(7);
                    state[0] = 0;
                    state[1]++;
                }
                return;
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, "zombie/iso/weather/fog/ImprovedFog", "renderRowsBehind", "(Lzombie/iso/IsoGridSquare;)V", ct);
        return out != null && state[0] == 0 && state[1] >= 1 ? out : null;
    }

    /** fogMaskCache (2/2): a cleared chunk level asks again. */
    static byte[] fogMaskClear(byte[] cf, ClassLoader loader) {
        int[] first = {0};
        CodeTransform ct = (cb, e) -> {
            if (first[0]++ == 0) {
                cb.aload(0);
                cb.iload(1);
                cb.invokestatic(ClassDesc.of("pzbutter.FogMask"), "invalidate", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_int));
            }
            cb.with(e);
        };
        return on(cf, loader, LEVELS_CLS, "clearCachedSquares", "(I)V", ct);
    }

    /** fogPass, ImprovedFogDrawer.render(): a true from FogPass.render(this) ends the method before the stock per-rectangle draw. */
    static byte[] fogEntry(byte[] cf, ClassLoader loader) {
        int[] first = {0};
        ClassDesc drawer = ClassDesc.of("zombie.iso.weather.fog.ImprovedFogDrawer");
        CodeTransform ct = (cb, e) -> {
            if (first[0]++ == 0) {
                cb.aload(0);
                cb.invokestatic(ClassDesc.of("pzbutter.FogPass"), "render", MethodTypeDesc.of(ConstantDescs.CD_boolean, drawer));
                cb.ifThen(b -> b.return_());
            }
            cb.with(e);
        };
        return on(cf, loader, "zombie/iso/weather/fog/ImprovedFogDrawer", "render", "()V", ct);
    }

    // ---- Phase H ----

    private static final ClassDesc RP = ClassDesc.of("pzbutter.RenderPrep"), DRAWER = ClassDesc.of("zombie.vispoly.VisibilityPolygon2$Drawer");

    /** visPolyAsync (1/3), FBORenderCell.performRenderTiles(PerPlayerRender, int, long): RenderPrep.visStart(player) before the first instruction. */
    static byte[] visEntry(byte[] cf, ClassLoader loader) {
        int[] first = {0};
        CodeTransform ct = (cb, e) -> {
            if (first[0]++ == 0) {
                cb.iload(2);
                cb.invokestatic(RP, "visStart", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int));
            }
            cb.with(e);
        };
        return on(cf, loader, CELL, "performRenderTiles", "(Lzombie/iso/IsoCell$PerPlayerRender;IJ)V", ct);
    }

    /**
     * visPolyAsync (2/3), VisibilityPolygon2.renderMain(int): the one drawer.calculateVisibilityPolygon(player) call is skipped when
     * RenderPrep.visJoin(drawer, player) says the worker computed it.
     */
    static byte[] visJoin(byte[] cf, ClassLoader loader) {
        int[] n = {0};
        CodeTransform ct = (cb, e) -> {
            if (call(e, "zombie/vispoly/VisibilityPolygon2$Drawer", "calculateVisibilityPolygon")) {
                n[0]++;
                cb.dup2();
                cb.invokestatic(RP, "visJoin", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object, ConstantDescs.CD_int));
                cb.ifThenElse(b -> b.pop2(), b -> b.with(e));
                return;
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, "zombie/vispoly/VisibilityPolygon2", "renderMain", "(I)V", ct);
        return out != null && n[0] == 1 ? out : null;
    }

    /** visPolyAsync (3/3), Drawer: each chunk.getRenderLevels(player) becomes RenderPrep.levels(chunk, player) (no render levels made on the worker). */
    static byte[] visWalk(byte[] cf, ClassLoader loader) {
        int[] n = {0};
        ClassDesc chunk = ClassDesc.of("zombie.iso.IsoChunk");
        try {
            ClassModel m = ClassFile.of().parse(cf);
            if (!m.thisClass().asInternalName().equals("zombie/vispoly/VisibilityPolygon2$Drawer")) return pzbutter.Miss.because("BakeRewrites.visWalk: !m.thisClass().asInternalName().equals(\"zombie/vispoly/VisibilityPolygon2$Drawer\")");
            CodeTransform ct = (cb, e) -> {
                if (call(e, "zombie/iso/IsoChunk", "getRenderLevels")) {
                    n[0]++;
                    cb.invokestatic(RP, "levels", MethodTypeDesc.of(LEVELS, chunk, ConstantDescs.CD_int));
                    return;
                }
                cb.with(e);
            };
            byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(ct));
            return n[0] == 2 ? out : null;
        } catch (Throwable t) {
            return pzbutter.Miss.because("BakeRewrites.visWalk: catch (Throwable t)");
        }
    }

    /**
     * occlusionCountParallel (1/2), performRenderTiles: RenderPrep.countStart(onScreenChunks, occlusionChanged, player) before the first instruction.
     * 42.23 dropped the IsoCell$PerPlayerRender parameter: (int player, long) instead of (PerPlayerRender, int player, long), the player moves from local 2 to 1.
     */
    static byte[] countEntry(byte[] cf, ClassLoader loader) {
        byte[] out = countEntry(cf, loader, "(IJ)V", 1);
        return out != null ? out : countEntry(cf, loader, "(Lzombie/iso/IsoCell$PerPlayerRender;IJ)V", 2);
    }

    private static byte[] countEntry(byte[] cf, ClassLoader loader, String desc, int playerSlot) {
        int[] first = {0};
        ClassDesc cell = ClassDesc.of("zombie.iso.fboRenderChunk.FBORenderCell"), per = ClassDesc.of("zombie.iso.fboRenderChunk.FBORenderCell$PerPlayerData"), list = ClassDesc.of("java.util.ArrayList");
        CodeTransform ct = (cb, e) -> {
            if (first[0]++ == 0) {
                cb.aload(0); cb.getfield(cell, "perPlayerData", per.arrayType()); cb.iload(playerSlot); cb.aaload(); cb.getfield(per, "onScreenChunks", list);
                cb.aload(0); cb.getfield(cell, "perPlayerData", per.arrayType()); cb.iload(playerSlot); cb.aaload(); cb.getfield(per, "occlusionChanged", ConstantDescs.CD_boolean);
                cb.iload(playerSlot);
                cb.invokestatic(RP, "countStart", MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("java.util.ArrayList"), ConstantDescs.CD_boolean, ConstantDescs.CD_int));
            }
            cb.with(e);
        };
        return on(cf, loader, CELL, "performRenderTiles", desc, ct);
    }

    /**
     * occlusionCountParallel (2/2), renderOneLevel: its read of occlusionChanged becomes RenderPrep.keep(occlusionChanged, levels, level, player).
     * 42.23 shapes (no PerPlayerRender): levels in local 9, player in local 3; before: levels 10, player 4.
     */
    static byte[] countKeep(byte[] cf, ClassLoader loader) {
        byte[] out = countKeep(cf, loader, "(Lzombie/iso/IsoChunk;IIJLzombie/core/opengl/Shader;Lzombie/core/opengl/Shader;)V", 9, 3);
        return out != null ? out : countKeep(cf, loader, "(Lzombie/iso/IsoChunk;ILzombie/iso/IsoCell$PerPlayerRender;IJLzombie/core/opengl/Shader;Lzombie/core/opengl/Shader;)V", 10, 4);
    }

    private static byte[] countKeep(byte[] cf, ClassLoader loader, String desc, int levelsSlot, int playerSlot) {
        int[] n = {0};
        ClassDesc per = ClassDesc.of("zombie.iso.fboRenderChunk.FBORenderCell$PerPlayerData");
        CodeTransform ct = (cb, e) -> {
            cb.with(e);
            if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.name().equalsString("occlusionChanged") && f.owner().asSymbol().equals(per)) {
                n[0]++;
                cb.aload(levelsSlot); cb.iload(2); cb.iload(playerSlot);
                cb.invokestatic(RP, "keep", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, LEVELS, ConstantDescs.CD_int, ConstantDescs.CD_int));
            }
        };
        byte[] out = on(cf, loader, CELL, "renderOneLevel", desc, ct);
        return out != null && n[0] == 1 ? out : null;
    }

    // ---- charDrawPrep ----

    private static final ClassDesc TD = ClassDesc.of("zombie.core.textures.TextureDraw"), GD = ClassDesc.of("zombie.core.textures.TextureDraw$GenericDrawer"),
        MSRD = ClassDesc.of("zombie.core.skinnedmodel.model.ModelSlotRenderData"), SLOT = ClassDesc.of("zombie.core.skinnedmodel.ModelManager$ModelSlot"),
        MI = ClassDesc.of("zombie.core.skinnedmodel.model.ModelInstance"), COLOR = ClassDesc.of("zombie.core.Color"), CINFO = ClassDesc.of("zombie.core.textures.ColorInfo");

    /** charDrawPrep (1/5), FBORenderCell.renderMovingObjects(): RenderPrep.charStart() first, RenderPrep.charFinish() before the renderQueued call. */
    static byte[] charEntry(byte[] cf, ClassLoader loader) {
        int[] first = {0}, fin = {0};
        CodeTransform ct = (cb, e) -> {
            if (first[0]++ == 0) cb.invokestatic(RP, "charStart", MethodTypeDesc.of(ConstantDescs.CD_void));
            if (call(e, "zombie/core/SpriteRenderer", "renderQueued")) { fin[0]++; cb.invokestatic(RP, "charFinish", MethodTypeDesc.of(ConstantDescs.CD_void)); }
            cb.with(e);
        };
        byte[] out = on(cf, loader, CELL, "renderMovingObjects", "()V", ct);
        return out != null && fin[0] == 1 ? out : null;
    }

    /**
     * charDrawPrep (2/5), TextureDraw.drawModel(draw, slot): data prepared for the slot becomes the draw's drawer and the method ends; otherwise the stock
     * allocation, initModel and init follow.
     */
    static byte[] charTake(byte[] cf, ClassLoader loader) { return charTake(cf, loader, "drawModel", "alloc"); }

    private static byte[] charTake(byte[] cf, ClassLoader loader, String method, String anchor) {
        int[] n = {0};
        CodeTransform ct = (cb, e) -> {
            if (call(e, "zombie/core/skinnedmodel/model/ModelSlotRenderData", anchor) && n[0]++ == 0) {
                var stock = cb.newLabel();
                cb.aload(1);
                cb.invokestatic(RP, "prepared", MethodTypeDesc.of(MSRD, SLOT));
                cb.dup();
                cb.ifnull(stock);
                cb.astore(2);
                cb.aload(0);
                cb.aload(2);
                cb.putfield(TD, "drawer", GD);
                cb.return_();
                cb.labelBinding(stock);
                cb.pop();
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, "zombie/core/textures/TextureDraw", method, "(Lzombie/core/textures/TextureDraw;Lzombie/core/skinnedmodel/ModelManager$ModelSlot;)V", ct);
        return out != null && n[0] == 1 ? out : null;
    }

    /** charDrawPrep (3/5), ModelInstance.updateLights(): returns at once when a worker already made this frame's update. */
    static byte[] charLights(byte[] cf, ClassLoader loader) {
        int[] first = {0};
        CodeTransform ct = (cb, e) -> {
            if (first[0]++ == 0) {
                cb.aload(0);
                cb.invokestatic(RP, "lightsDone", MethodTypeDesc.of(ConstantDescs.CD_boolean, MI));
                cb.ifThen(b -> b.return_());
            }
            cb.with(e);
        };
        return on(cf, loader, "zombie/core/skinnedmodel/model/ModelInstance", "updateLights", "()V", ct);
    }

    /** The statics of one method read through a per-thread array: each getstatic of owner.name (names in order) becomes local[array][index]. */
    private static byte[] scratch(byte[] cf, ClassLoader loader, String cls, String method, String desc, String owner, String[] names, String getter, ClassDesc arr, int expect) {
        int[] local = {-1}, seen = {0};
        CodeTransform ct = (cb, e) -> {
            if (local[0] < 0) {
                local[0] = cb.allocateLocal(java.lang.classfile.TypeKind.REFERENCE);
                cb.invokestatic(RP, getter, MethodTypeDesc.of(arr));
                cb.astore(local[0]);
            }
            if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC && f.owner().asInternalName().equals(owner)) {
                for (int i = 0; i < names.length; i++) {
                    if (f.name().equalsString(names[i])) {
                        seen[0]++;
                        cb.aload(local[0]);
                        cb.ldc(i);
                        cb.aaload();
                        return;
                    }
                }
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, cls, method, desc, ct);
        return out != null && seen[0] == expect ? out : null;
    }

    /** charDrawPrep (4/5), ModelInstance$PlayerData.updateLights: its two temporary ColorInfo statics are per-thread. */
    static byte[] charPlayerData(byte[] cf, ClassLoader loader) {
        return scratch(cf, loader, "zombie/core/skinnedmodel/model/ModelInstance$PlayerData", "updateLights", "(Lzombie/characters/IsoGameCharacter;Z)V",
            "zombie/core/skinnedmodel/model/ModelInstance", new String[] {"tempColorInfo", "tempColorInfo2"}, "infos", CINFO.arrayType(), 10);
    }

    /** charDrawPrep (5/5), IsoGridSquare.interpolateLight: its seven Color statics are per-thread. */
    static byte[] charGrid(byte[] cf, ClassLoader loader) {
        return scratch(cf, loader, "zombie/iso/IsoGridSquare", "interpolateLight", "(Lzombie/core/textures/ColorInfo;FF)V",
            "zombie/iso/IsoGridSquare", new String[] {"tl", "bl", "tr", "br", "interp1", "interp2", "finalCol"}, "cols", COLOR.arrayType(), 17);
    }

    // ---- zombieAtlasFast ----

    private static final String IGC = "zombie/characters/IsoGameCharacter", ZOMBIE = "zombie/characters/IsoZombie";
    private static final String RENDER_DESC = "(FFFLzombie/core/textures/ColorInfo;ZZLzombie/core/opengl/Shader;)V";
    private static final java.util.Set<String> IGC_PRIVATE = java.util.Set.of("ballisticsController", "ballisticsTarget", "doDefer", "tempVectorBonePos");

    /** zombieAtlasFast (1/2), IsoGameCharacter: the four private members render() uses become package-private, so the copy of its body in IsoZombie can reach them. */
    static byte[] atlasFields(byte[] cf, ClassLoader loader) {
        try {
            ClassModel m = ClassFile.of().parse(cf);
            if (!m.thisClass().asInternalName().equals(IGC)) return pzbutter.Miss.because("BakeRewrites.atlasFields: !m.thisClass().asInternalName().equals(IGC)");
            int[] n = {0};
            byte[] out = ClassFile.of().transformClass(m, (cb, ce) -> {
                if (ce instanceof java.lang.classfile.FieldModel fm && IGC_PRIVATE.contains(fm.fieldName().stringValue()) && (fm.flags().flagsMask() & java.lang.reflect.AccessFlag.PRIVATE.mask()) != 0) {
                    n[0]++;
                    cb.transformField(fm, (fb, fe) -> {
                        if (fe instanceof java.lang.classfile.AccessFlags af) fb.withFlags(af.flagsMask() & ~java.lang.reflect.AccessFlag.PRIVATE.mask());
                        else fb.with(fe);
                    });
                } else cb.with(ce);
            });
            return n[0] == IGC_PRIVATE.size() ? out : null;
        } catch (Throwable t) {
            return pzbutter.Miss.because("BakeRewrites.atlasFields: catch (Throwable t)");
        }
    }

    /** The character class is defined first (its field rewrite is made then) and must have applied: the copy in IsoZombie reaches those fields. Tests skip the gate. */
    static boolean gateOff;

    private static boolean loadedGate(ClassLoader loader) {
        if (gateOff) return true;
        try { Class.forName("zombie.characters.IsoGameCharacter", false, loader); } catch (Throwable t) { return false; }
        return FastTransform.applied.contains("zombieAtlasFast|zombie/characters/IsoGameCharacter");
    }

    /** The stock bytes of a game class next to the one being transformed, with the enabled rewrites of that class applied (the copy must carry them too). */
    private static byte[] siblingWithRewrites(String cls, ClassLoader loader, String exceptKey) throws Exception {
        byte[] b;
        try (var in = loader.getResourceAsStream(cls + ".class")) { b = in == null ? null : in.readAllBytes(); }
        if (b == null) return null;
        for (Rewrites.R r : Rewrites.forClass(cls)) {
            if (!r.enabled() || r.key().equals(exceptKey) || r.addsFields()) continue;
            byte[] o = r.fn().apply(b, loader);
            if (o != null) b = o;
        }
        return b;
    }

    /**
     * zombieAtlasFast (2/2), IsoZombie.render(...): the call of IsoGameCharacter.render(...) (invokespecial) is replaced by that method's own body, taken from
     * the game's bytes: its arguments are the caller's own locals 0..7, which are still there, so the eight values pushed for the call are dropped and the
     * body runs in place; each of its returns jumps past it. The chain from the object loop to the sprite call has one call fewer per zombie.
     */
    static byte[] atlasInline(byte[] cf, ClassLoader loader) {
        try {
            ClassModel m = ClassFile.of().parse(cf);
            if (!m.thisClass().asInternalName().equals(ZOMBIE)) return pzbutter.Miss.because("BakeRewrites.atlasInline: !m.thisClass().asInternalName().equals(ZOMBIE)");
            if (!loadedGate(loader)) return pzbutter.Miss.because("BakeRewrites.atlasInline: !loadedGate(loader)");
            byte[] igc = siblingWithRewrites(IGC, loader, "zombieAtlasFast");
            if (igc == null) return pzbutter.Miss.because("BakeRewrites.atlasInline: igc == null");
            var render = Rewrites.method(ClassFile.of().parse(igc), "render", RENDER_DESC);
            if (render == null || render.code().isEmpty()) return pzbutter.Miss.because("BakeRewrites.atlasInline: render == null || render.code().isEmpty()");
            var body = render.code().get();
            if (body.exceptionHandlers().size() != 0) return pzbutter.Miss.because("BakeRewrites.atlasInline: body.exceptionHandlers().size() != 0");
            int[] n = {0};
            CodeTransform ct = (cb, e) -> {
                if (call(e, IGC, "render") && ((java.lang.classfile.instruction.InvokeInstruction) e).opcode() == java.lang.classfile.Opcode.INVOKESPECIAL
                        && ((java.lang.classfile.instruction.InvokeInstruction) e).type().equalsString(RENDER_DESC)) {
                    n[0]++;
                    for (int i = 0; i < 8; i++) cb.pop();
                    var end = cb.newLabel();
                    CodeTransform inline = (b, el) -> {
                        if (el instanceof java.lang.classfile.instruction.ReturnInstruction) b.goto_(end);
                        else if (el instanceof java.lang.classfile.instruction.LocalVariable || el instanceof java.lang.classfile.instruction.LocalVariableType
                            || el instanceof java.lang.classfile.instruction.LineNumber) { }
                        else b.with(el);
                    };
                    cb.transform(body, inline);
                    cb.labelBinding(end);
                    return;
                }
                cb.with(e);
            };
            byte[] out = on(cf, loader, ZOMBIE, "render", RENDER_DESC, ct);
            return out != null && n[0] == 1 ? out : null;
        } catch (Throwable t) {
            return pzbutter.Miss.because("BakeRewrites.atlasInline: catch (Throwable t)");
        }
    }

    // ---- hordeBatch ----

    private static final ClassDesc HB = ClassDesc.of("pzbutter.HordeBatch");

    /** hordeBatch, Model.SwapInstancedBasic(Model, int): the game's debug gate `Core.debug && zombieRenderInstanced.getValue()` becomes HordeBatch.swapOn(). */
    static byte[] hordeSwap(byte[] cf, ClassLoader loader) {
        int[] dbg = {0}, opt = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC && f.name().equalsString("debug")
                    && f.owner().asInternalName().equals("zombie/core/Core") && dbg[0]++ == 0) { cb.iconst_1(); return; }
            if (call(e, "zombie/debug/BooleanDebugOption", "getValue") && opt[0]++ == 0) {
                cb.pop();
                cb.invokestatic(HB, "swapOn", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                return;
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, "zombie/core/skinnedmodel/model/Model", "SwapInstancedBasic", "(Lzombie/core/skinnedmodel/model/Model;I)Z", ct);
        return out != null && dbg[0] >= 1 && opt[0] >= 1 ? out : null;
    }

    /**
     * hordeBatch, FBORenderCell.renderMovingObjects(): HordeBatch.openWindow() first. The game flushes its draw queue once, at the end of this pass; a model
     * drawn anywhere else must not be queued (HordeBatch.immediate), or its data is recycled before the next flush reads it.
     */
    static byte[] hordeWindow(byte[] cf, ClassLoader loader) {
        int[] first = {0};
        CodeTransform ct = (cb, e) -> {
            if (first[0]++ == 0) cb.invokestatic(HB, "openWindow", MethodTypeDesc.of(ConstantDescs.CD_void));
            cb.with(e);
        };
        return on(cf, loader, CELL, "renderMovingObjects", "()V", ct);
    }

    // ---- cutawayFast ----

    static final String CUT_LEVEL = "zombie/iso/fboRenderChunk/FBORenderCutaways$ChunkLevelData";

    /** cutawayFast: ChunkLevelData gets the field that holds its Cutaways.Fast, in place of a map lookup per level. */
    static byte[] cutawayField(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CUT_LEVEL) || m.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$cut"))) return pzbutter.Miss.because("BakeRewrites.cutawayField: !m.thisClass().asInternalName().equals(CUT_LEVEL) || m.fields().stream().anyMatch(f -> f.f");
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.endHandler(cb ->
            cb.withField("pzb$cut", ConstantDescs.CD_Object, java.lang.classfile.ClassFile.ACC_PUBLIC | java.lang.classfile.ClassFile.ACC_TRANSIENT | java.lang.classfile.ClassFile.ACC_SYNTHETIC)));
    }

    // ---- atlasBatch ----

    private static final ClassDesc AB = ClassDesc.of("pzbutter.AtlasBatch");
    static final String ATLAS_DRAWER = "zombie/core/skinnedmodel/DeadBodyAtlas$BodyTextureDepthDrawer";

    /** atlasBatch (1/2), SpriteRenderer.drawGeneric(drawer): AtlasBatch.queued(drawer) first. */
    static byte[] atlasQueue(byte[] cf, ClassLoader loader) {
        int[] first = {0};
        ClassDesc gd = ClassDesc.of("zombie.core.textures.TextureDraw$GenericDrawer");
        CodeTransform ct = (cb, e) -> {
            if (first[0]++ == 0) {
                cb.aload(1);
                cb.invokestatic(AB, "queued", MethodTypeDesc.of(ConstantDescs.CD_void, gd));
            }
            cb.with(e);
        };
        return on(cf, loader, "zombie/core/SpriteRenderer", "drawGeneric", "(Lzombie/core/textures/TextureDraw$GenericDrawer;)Lzombie/core/textures/TextureDraw;", ct);
    }

    /**
     * atlasBatch (2/2), the depth drawer's render(): AtlasBatch.begin(this) first (kept in a local); each of the two returns before the flush pays the owed
     * tail first; after VBORenderer.flush(), a true from AtlasBatch.skip(this) returns before the game's GL tail.
     */
    static byte[] atlasRender(byte[] cf, ClassLoader loader) {
        int[] state = {0, -1, 0, 0, 0};   // [0] first seen, [1] local, [2] flush seen, [3] early returns, [4] endRun seen
        CodeTransform ct = (cb, e) -> {
            if (state[0]++ == 0) {
                state[1] = cb.allocateLocal(java.lang.classfile.TypeKind.INT);
                cb.aload(0);
                cb.invokestatic(AB, "begin", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cb.istore(state[1]);
            }
            if (e instanceof java.lang.classfile.instruction.ReturnInstruction && state[2] == 0) {
                state[3]++;
                cb.iload(state[1]);
                cb.ifThen(b -> b.invokestatic(AB, "tail", MethodTypeDesc.of(ConstantDescs.CD_void)));
                cb.with(e);
                return;
            }
            cb.with(e);
            if (call(e, "zombie/core/opengl/VBORenderer", "endRun") && state[4]++ == 0) {   // before the flush: a quad of the same atlas next leaves its run queued
                cb.aload(0);
                cb.invokestatic(AB, "skipFlush", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cb.ifThen(b -> b.return_());
            }
            if (call(e, "zombie/core/opengl/VBORenderer", "flush") && state[2]++ == 0) {
                cb.aload(0);
                cb.invokestatic(AB, "skip", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cb.ifThen(b -> b.return_());
            }
        };
        byte[] out = on(cf, loader, ATLAS_DRAWER, "render", "()V", ct);
        return out != null && state[2] == 1 && state[3] == 2 && state[4] == 1 ? out : null;
    }

    /**
     * windGate: IsoObject.getWindRenderEffects() / getObjectRenderEffectsToApply() inside the two FBORenderCell render-layer predicates and
     * FBORenderObjectHighlight.isRenderedEveryFrame become WindGate.wind / WindGate.apply (same stack shape: receiver in, effect out).
     * Each swap is counted per method; any other count returns null.
     */
    static byte[] windCall(byte[] cf, ClassLoader loader, String cls, String method, String desc, int wind, int apply) {
        ClassDesc wg = ClassDesc.of("pzbutter.WindGate"), obj = ClassDesc.of("zombie.iso.IsoObject"), fx = ClassDesc.of("zombie.iso.objects.ObjectRenderEffects");
        int[] n = {0, 0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKEVIRTUAL
                    && i.owner().asInternalName().equals("zombie/iso/IsoObject") && i.type().equalsString("()Lzombie/iso/objects/ObjectRenderEffects;")) {
                String name = i.name().stringValue();
                if (name.equals("getWindRenderEffects")) { n[0]++; cb.invokestatic(wg, "wind", MethodTypeDesc.of(fx, obj)); return; }
                if (name.equals("getObjectRenderEffectsToApply")) { n[1]++; cb.invokestatic(wg, "apply", MethodTypeDesc.of(fx, obj)); return; }
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, cls, method, desc, ct);
        return out != null && n[0] == wind && n[1] == apply ? out : null;
    }

    static final String HIGHLIGHT = "zombie/iso/fboRenderChunk/FBORenderObjectHighlight";

    static byte[] windCell(byte[] cf, ClassLoader loader) {
        byte[] a = windCall(cf, loader, CELL, "isObjectRenderLayer_MinusFloor", "(Lzombie/iso/IsoObject;)Z", 1, 1);
        byte[] out = a == null ? null : windCall(a, loader, CELL, "isObjectRenderLayer_Translucent", "(Lzombie/iso/IsoObject;)Z", 1, 1);
        if (out != null) WindGate.applied(1);
        return out;
    }

    static byte[] windHighlight(byte[] cf, ClassLoader loader) {
        byte[] out = windCall(cf, loader, HIGHLIGHT, "isRenderedEveryFrame", "(ILzombie/iso/IsoObject;)Z", 1, 0);
        if (out != null) WindGate.applied(2);
        return out;
    }
}
