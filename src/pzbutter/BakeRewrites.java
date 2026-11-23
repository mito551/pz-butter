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
            if (!m.thisClass().asInternalName().equals(cls)) return null;
            return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
                x -> x.methodName().equalsString(method) && x.methodType().equalsString(desc), ct));
        } catch (Throwable t) {
            return null;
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

    /** zoomRetain (2/2), renderOneLevel: its first freeFBOsForLevel (the off-screen early exit) and its beginRenderChunkLevel call. */
    static byte[] zoomLevel(byte[] cf, ClassLoader loader) {
        int[] free = {0}, begin = {0};
        CodeTransform ct = (cb, e) -> {
            if (call(e, "zombie/iso/fboRenderChunk/FBORenderLevels", "freeFBOsForLevel") && free[0]++ == 0) {
                cb.aload(1); cb.iload(4);
                cb.invokestatic(ZR, "release", MethodTypeDesc.of(ConstantDescs.CD_void, LEVELS, ConstantDescs.CD_int, CHUNK, ConstantDescs.CD_int));
                return;
            }
            if (call(e, "zombie/iso/fboRenderChunk/FBORenderChunkManager", "beginRenderChunkLevel")) {
                begin[0]++;
                cb.invokestatic(ZR, "begin", MethodTypeDesc.of(ConstantDescs.CD_boolean, MGR, CHUNK, ConstantDescs.CD_int, ConstantDescs.CD_float, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean));
                return;
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, CELL, "renderOneLevel", "(Lzombie/iso/IsoChunk;ILzombie/iso/IsoCell$PerPlayerRender;IJLzombie/core/opengl/Shader;Lzombie/core/opengl/Shader;)V", ct);
        return out != null && free[0] == 2 && begin[0] == 1 ? out : null;
    }
}
