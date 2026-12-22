package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** F1/F2: the call swaps that put the lighting queue into FBORenderCell and LightingJNI. Each returns null unless every anchor was found exactly once. */
final class LightRewrites {
    private LightRewrites() {}

    static final String CELL = "zombie/iso/fboRenderChunk/FBORenderCell", JNI = "zombie/iso/LightingJNI";
    private static final ClassDesc HOOKS = ClassDesc.of("pzbutter.LightHooks"), CHUNK = ClassDesc.of("zombie.iso.IsoChunk"),
        MAP = ClassDesc.of("zombie.iso.IsoChunkMap"), SQUARE = ClassDesc.of("zombie.iso.IsoGridSquare");

    private static boolean call(CodeElement e, String owner, String name, String desc) {
        return e instanceof InvokeInstruction i && i.name().equalsString(name) && i.owner().asInternalName().equals(owner) && i.type().equalsString(desc);
    }

    private static byte[] run(byte[] classFile, ClassLoader loader, String cls, String method, String desc, CodeTransform ct) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(cls)) return pzbutter.Miss.because("LightRewrites.run: !m.thisClass().asInternalName().equals(cls)");
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString(method) && x.methodType().equalsString(desc), ct));
    }

    /** updateChunkLighting: the first of its two getUpdateCounter calls; updateChunkLevelLighting: its getChunkDirty. Both or none. */
    static byte[] budgetCell(byte[] cf, ClassLoader loader) {
        int[] counter = {0}, dirty = {0};
        CodeTransform a = (cb, e) -> {
            if (call(e, JNI, "getUpdateCounter", "(I)I")) {
                if (counter[0]++ == 0) { cb.invokestatic(HOOKS, "counter", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int)); return; }
            }
            cb.with(e);
        };
        CodeTransform b = (cb, e) -> {
            if (call(e, JNI, "getChunkDirty", "(IIII)Z")) {
                dirty[0]++;
                cb.invokestatic(HOOKS, "dirty", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int));
                return;
            }
            cb.with(e);
        };
        try {
            byte[] one = run(cf, loader, CELL, "updateChunkLighting", "(I)V", a);
            if (one == null || counter[0] != 2) return pzbutter.Miss.because("LightRewrites.budgetCell: one == null || counter[0] != 2");
            byte[] two = run(one, loader, CELL, "updateChunkLevelLighting", "(ILzombie/iso/IsoChunk;I)Z", b);
            return two != null && dirty[0] == 1 ? two : null;
        } catch (Throwable t) {
            return pzbutter.Miss.because("LightRewrites.budgetCell: catch (Throwable t)");
        }
    }

    /** prepareChunkForUpdating: its cacheLightInfo call becomes LightHooks.cache(square, player). */
    static byte[] gateCell(byte[] cf, ClassLoader loader) {
        int[] seen = {0};
        CodeTransform ct = (cb, e) -> {
            if (call(e, "zombie/iso/IsoGridSquare", "cacheLightInfo", "()V")) {
                seen[0]++;
                cb.iload(1);
                cb.invokestatic(HOOKS, "cache", MethodTypeDesc.of(ConstantDescs.CD_void, SQUARE, ConstantDescs.CD_int));
                return;
            }
            cb.with(e);
        };
        try {
            byte[] out = run(cf, loader, CELL, "prepareChunkForUpdating", "(ILzombie/iso/IsoChunk;I)V", ct);
            return out != null && seen[0] == 1 ? out : null;
        } catch (Throwable t) {
            return pzbutter.Miss.because("LightRewrites.gateCell: catch (Throwable t)");
        }
    }

    /** LightingJNI.update: after RenderSettings.getPlayerSettings(p) (the loop's player is local 5) comes LightHooks.flush(p). */
    static byte[] flushLight(byte[] cf, ClassLoader loader) {
        int[] seen = {0};
        CodeTransform ct = (cb, e) -> {
            cb.with(e);
            if (call(e, "zombie/core/opengl/RenderSettings", "getPlayerSettings", "(I)Lzombie/core/opengl/RenderSettings$PlayerRenderSettings;")) {
                seen[0]++;
                cb.iload(5);
                cb.invokestatic(HOOKS, "flush", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int));
            }
        };
        try {
            byte[] out = run(cf, loader, JNI, "update", "()V", ct);
            return out != null && seen[0] == 1 ? out : null;
        } catch (Throwable t) {
            return pzbutter.Miss.because("LightRewrites.flushLight: catch (Throwable t)");
        }
    }

    /**
     * LightingJNI.update: after updatePlayer(p) comes LightHooks.passBegin(p, chunkMap) (local 6); the read of chunk.lightCheck[p] that decides
     * whether a chunk is lit goes through LightHooks.gate(value, chunk, p). The second lightCheck access (the reset write) is left alone.
     */
    static byte[] newChunkLight(byte[] cf, ClassLoader loader) {
        int[] begin = {0}, gate = {0};
        int[] state = {0, -1, -1};   // 0 idle, 1 after getfield lightCheck, 2 after the player load; [1] chunk slot, [2] player slot
        int[] lastAload = {-1};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof LoadInstruction l && l.opcode() == Opcode.ALOAD) lastAload[0] = l.slot();
            if (state[0] == 2 && e instanceof java.lang.classfile.instruction.ArrayLoadInstruction al && al.opcode() == Opcode.BALOAD) {
                cb.with(e);
                if (gate[0]++ == 0) {
                    cb.aload(state[1]);
                    cb.iload(state[2]);
                    cb.invokestatic(HOOKS, "gate", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, CHUNK, ConstantDescs.CD_int));
                }
                state[0] = 0;
                return;
            }
            if (e instanceof FieldInstruction f && f.opcode() == Opcode.GETFIELD && f.name().equalsString("lightCheck") && f.owner().asInternalName().equals("zombie/iso/IsoChunk")) {
                state[0] = 1; state[1] = lastAload[0];
            } else if (state[0] == 1 && e instanceof LoadInstruction l && l.opcode() == Opcode.ILOAD) {
                state[0] = 2; state[2] = l.slot();
            } else if (state[0] != 0 && !(e instanceof java.lang.classfile.instruction.LineNumber) && !(e instanceof java.lang.classfile.instruction.LabelTarget)) {
                state[0] = 0;
            }
            cb.with(e);
            if (call(e, JNI, "updatePlayer", "(I)V")) {
                begin[0]++;
                cb.iload(5);
                cb.aload(6);
                cb.invokestatic(HOOKS, "passBegin", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, MAP));
            }
        };
        try {
            byte[] out = run(cf, loader, JNI, "update", "()V", ct);
            return out != null && begin[0] == 1 && gate[0] >= 1 ? out : null;
        } catch (Throwable t) {
            return pzbutter.Miss.because("LightRewrites.newChunkLight: catch (Throwable t)");
        }
    }
}
