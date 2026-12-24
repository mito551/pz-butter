package pzbutter;

import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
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
        return Edit.in(classFile, loader, CLS, "render", Edit.at(1, Edit.call("zombie/iso/sprite/IsoSprite", "renderVehicle", null), (cb, e, _) -> cb.invokestatic(
            ClassDesc.of("pzbutter.HiddenVehicle"), "draw", ((InvokeInstruction) e).typeSymbol().insertParameterTypes(0, ClassDesc.of("zombie.iso.sprite.IsoSprite")))));
    }
}
