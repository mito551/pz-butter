package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E16 bodyAtlasPrewarm (split from BootFast and BootRewrites, C-442). */
public final class AtlasPrewarm {
    private AtlasPrewarm() {}

    static void init() {
        prewarmPerFrame = 2;
        prewarmDelay = 60;
        resetPrewarm();
    }

    static int prewarmPerFrame = 2, prewarmDelay = 60;

    static int prewarmTicks, prewarmNext;

    static boolean prewarmDone;

    /** The 128 generic body textures in a fixed order: sex (male, female), state (idle, walk toward), the 8 directions, frames 0-3. Encoded sex*64 + state*32 + dir*4 + frame. */
    static int[] prewarmOrder() {
        int[] o = new int[128];
        for (int i = 0; i < 128; i++) o[i] = i;   // the nesting above is the numeric order
        return o;
    }

    /** The track time IsoZombie.renderTextureInsteadOfModel asks for: 0.67 (walk toward) or 1.0 times frame / 4. */
    static float prewarmTrackTime(boolean walk, int frame) { return (walk ? 0.67f : 1.0f) * (frame / 4.0f); }

    /** IsoWorld.render, just before the DeadBodyAtlas render: after the delay, two textures a frame until all 128 exist. Any throw ends it for the session. */
    public static void prewarmTick() {
        if (prewarmDone) return;
        try {
            if (prewarmTicks++ < prewarmDelay) return;
            var atlas = zombie.core.skinnedmodel.DeadBodyAtlas.instance;
            if (atlas == null) return;
            for (int n = 0; n < prewarmPerFrame && prewarmNext < 128; n++) {
                int c = prewarmOrder()[prewarmNext++];
                boolean female = (c & 64) != 0, walk = (c & 32) != 0;
                int dir = (c >> 2) & 7, frame = c & 3;
                atlas.getBodyTexture(female, "zombie", walk ? "walktoward" : "idle", prewarmDir(dir), frame, prewarmTrackTime(walk, frame));
            }
            if (prewarmNext >= 128) { prewarmDone = true; Log.say("body atlas prewarm: 128 textures requested"); }
        } catch (Throwable t) {
            prewarmDone = true;
            Log.say("body atlas prewarm stopped: " + t);
        }
    }

    static zombie.iso.IsoDirections prewarmDir(int i) { return zombie.iso.IsoDirections.fromIndex(i); }

    static void resetPrewarm() { prewarmTicks = 0; prewarmNext = 0; prewarmDone = false; }

    /** E16 bodyAtlasPrewarm: IsoWorld.render calls AtlasPrewarm.prewarmTick right before its first DeadBodyAtlas.render. */
    static byte[] prewarm(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.ISOWORLD)) return pzbutter.Miss.because("AtlasPrewarm.prewarm: !m.thisClass().asInternalName().equals(Rewrites.ISOWORLD)");
        ClassDesc bf = ClassDesc.of("pzbutter.AtlasPrewarm");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            java.lang.classfile.CodeElement held;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                // "getstatic DeadBodyAtlas.instance; invokevirtual render": the tick goes before the getstatic
                if (seen[0] == 0 && e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC
                    && f.owner().asInternalName().equals("zombie/core/skinnedmodel/DeadBodyAtlas") && f.name().equalsString("instance")) {
                    cb.invokestatic(bf, "prewarmTick", MethodTypeDesc.of(ConstantDescs.CD_void));
                    seen[0]++;
                }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("renderInternal") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }
}
