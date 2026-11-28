package pzbutter;

import java.lang.invoke.VarHandle;
import org.lwjgl.opengl.GL11;

/**
 * F14 stencilMaskProgram: a queued generic draw right before IsoCell.drawStencilMask binds the default program through ShaderHelper (after it
 * forgets its bound record), so the mask quad is drawn with it whatever raw GL pass ran earlier in the frame.
 * F15 weatherNoGlGet: WeatherParticleDrawer.render asks ShaderHelper's own record of the bound program instead of the driver; unknown (<= 0) asks the driver.
 */
public final class ProgramGuards {
    private ProgramGuards() {}

    static volatile boolean stencilOn, weatherOn;
    static boolean check;
    static long recorded, fallbacks, checks, mismatches;

    static void init() {
        stencilOn = Settings.flag("stencilMaskProgram");
        weatherOn = Settings.flag("weatherNoGlGet");
        check = Settings.flag("devGlStateCheck");
        recorded = fallbacks = checks = mismatches = 0;
        boundH = null; boundBroken = false;
    }

    // ---- F14 ----

    /** Test seams. */
    static Runnable restore = () -> { zombie.core.ShaderHelper.forgetCurrentlyBound(); zombie.core.ShaderHelper.glUseProgramObjectARB(0); };
    static java.util.function.Consumer<Runnable> queue = r -> zombie.core.SpriteRenderer.instance.drawGeneric(new zombie.core.textures.TextureDraw.GenericDrawer() {
        @Override public void render() { r.run(); }
    });
    static int queued;

    /** FBORenderCell.renderInternal, right before IsoCell.drawStencilMask. */
    public static void beforeStencilMask() {
        try {
            if (!stencilOn) return;
            queue.accept(() -> { try { restore.run(); } catch (Throwable t) { stencilOn = false; Log.say("stencil mask program off: " + t); } });
            queued++;
        } catch (Throwable t) {
            stencilOn = false;
            Log.say("stencil mask program off: " + t);
        }
    }

    // ---- F15 ----

    private static VarHandle boundH;
    private static boolean boundBroken;
    static java.util.function.IntSupplier record = () -> {
        if (boundH == null && !boundBroken) {
            boundH = Game.staticField(zombie.core.ShaderHelper.class, "currentlyBound", int.class);
            if (boundH == null) boundBroken = true;
        }
        return boundH == null ? 0 : (int) boundH.get();
    };
    static java.util.function.IntUnaryOperator driver = GL11::glGetInteger;

    /** In place of GL11.glGetInteger(pname) in WeatherParticleDrawer.render: GL_CURRENT_PROGRAM (35725) comes from the record when it is known. */
    public static int getInteger(int pname) {
        try {
            if (!weatherOn || pname != 35725) return driver.applyAsInt(pname);
            int r = record.getAsInt();
            if (r <= 0) { fallbacks++; return driver.applyAsInt(pname); }
            recorded++;
            if (check) {
                checks++;
                int d = driver.applyAsInt(pname);
                if (d != r && mismatches++ < 10) Log.say("gl state check: ShaderHelper says program " + r + ", the driver says " + d);
            }
            return r;
        } catch (Throwable t) {
            weatherOn = false;
            Log.say("weather no gl get off: " + t);
            return driver.applyAsInt(pname);
        }
    }
}
