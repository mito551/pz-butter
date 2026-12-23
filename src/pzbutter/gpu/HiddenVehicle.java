package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.concurrent.atomic.LongAdder;

/**
 * hiddenVehicleSkip: a vehicle on a seen square whose own body the player cannot see fades out, and is then still drawn every frame, fully
 * see-through. While it is and stays fully see-through its model is not drawn. Its fade goes on, so it comes back as before.
 */
public final class HiddenVehicle {
    private HiddenVehicle() {}

    public static final Guard guard = new Guard("hiddenVehicleSkip");
    static final String CLS = "zombie/vehicles/BaseVehicle";
    private static final LongAdder WORK = Work.counter("hiddenVehicleSkip");

    @Guarded("guard")
    static void init() { guard.arm(); }

    /** Fully see-through now, and not on its way back. */
    static boolean hidden(float alpha, float target) { return alpha <= 0f && target <= 0f; }

    @Guarded(value = "guard", orElse = "false", check = true)
    private static boolean skip(zombie.iso.IsoObject v) {
        int p = zombie.iso.IsoCamera.frameState.playerIndex;
        if (!hidden(v.getAlpha(p), v.getTargetAlpha(p))) return false;
        WORK.increment();
        return true;
    }

    /** In place of sprite.renderVehicle in BaseVehicle.render. Public: the rewritten class calls it. */
    public static void draw(zombie.iso.sprite.IsoSprite s, zombie.iso.sprite.IsoSpriteInstance inst, zombie.iso.IsoObject v, float x, float y, float z, float ox, float oy,
                            zombie.core.textures.ColorInfo c, boolean prep) {
        if (!skip(v)) s.renderVehicle(inst, v, x, y, z, ox, oy, c, prep);
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("HiddenVehicle.rewrite: not BaseVehicle");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.name().equalsString("renderVehicle") && i.owner().asInternalName().equals("zombie/iso/sprite/IsoSprite")) {
                hits[0]++;
                cb.invokestatic(ClassDesc.of("pzbutter.HiddenVehicle"), "draw",
                    MethodTypeDesc.ofDescriptor("(Lzombie/iso/sprite/IsoSprite;" + i.type().stringValue().substring(1)));
            } else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("render"), ct);
        return hits[0] == 1 ? out : Miss.because("HiddenVehicle.rewrite: expected 1 renderVehicle, found " + hits[0]);
    }
}
