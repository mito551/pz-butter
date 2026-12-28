package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.SplittableRandom;
import java.util.function.DoubleSupplier;
import zombie.core.Core;
import zombie.core.PerformanceSettings;
import zombie.core.math.PZMath;
import zombie.core.random.Rand;
import zombie.iso.IsoCamera;
import zombie.iso.IsoChunkLevel;
import zombie.iso.IsoWorld;
import zombie.iso.objects.RainManager;
import zombie.iso.weather.fx.IsoWeatherFX;
import zombie.iso.weather.fx.WeatherFxMask;

/**
 * Plan 5a weather checks (Task 5): rainSplashesFast and weatherMaskIdleSkip. The holders in WorldPatches call the
 * package-private bodies here; the pure cores (updateSplashes, maskIdle) are tested in WorldTest.
 */
final class Weather {
    private Weather() {}

    private static final byte SPLASH_BIT = 2;
    private static final ThreadLocal<SplittableRandom> RNG = ThreadLocal.withInitial(SplittableRandom::new);

    // IsoWeatherFX.instance is protected: static-final VarHandle so C2 folds reads to a single mov
    private static final class FxF {
        static final VarHandle INSTANCE = Game.staticField(IsoWeatherFX.class, "instance", IsoWeatherFX.class);
    }
    private static boolean fxBound;

    static void init() {
        WorldPatches.splashGuard.arm();
        WorldPatches.maskGuard.arm();
        if (WorldPatches.splashGuard.on) Main.classPresent("zombie.iso.IsoChunkLevel");
        if (WorldPatches.maskGuard.on) {
            Main.classPresent("zombie.iso.weather.fx.WeatherFxMask");
            fxBound = FxF.INSTANCE != null;
            bindMask();
        }
        RainTiles.init();
        RainInstanced.init();
    }

    /**
     * Stock's per-square pass. Idle squares trigger by geometric skipping: each idle square triggers with p = 1/n
     * (n <= 1 triggers every idle square). Active squares advance by step and reset to -1 at >= 1.
     */
    static void updateSplashes(float[] frame, byte[] flags, int n, float step, DoubleSupplier u) {
        boolean all = n <= 1;
        double invLogQ = all ? 0.0 : 1.0 / Math.log1p(-1.0 / n);
        int skip = all ? 0 : skipCount(invLogQ, u.getAsDouble());
        for (int k = frame.length - 1; k >= 0; k--) {
            float v = frame[k];
            if (v < 0f) {
                if (skip == 0) {
                    frame[k] = 0f;
                    flags[k] |= SPLASH_BIT;
                    if (!all) skip = skipCount(invLogQ, u.getAsDouble());
                } else {
                    skip--;
                }
            } else {
                float t = v + step;
                frame[k] = t >= 1f ? -1f : t;
            }
        }
    }

    /** The hot-path overload (Weather.splashes passes a thread-local generator). The DoubleSupplier overload above is the same loop and draws in the same order. */
    static void updateSplashes(float[] frame, byte[] flags, int n, float step, SplittableRandom r) {
        boolean all = n <= 1;
        double invLogQ = all ? 0.0 : 1.0 / Math.log1p(-1.0 / n);
        int skip = all ? 0 : skipCount(invLogQ, r.nextDouble());
        for (int k = frame.length - 1; k >= 0; k--) {
            float v = frame[k];
            if (v < 0f) {
                if (skip == 0) {
                    frame[k] = 0f;
                    flags[k] |= SPLASH_BIT;
                    if (!all) skip = skipCount(invLogQ, r.nextDouble());
                } else {
                    skip--;
                }
            } else {
                float t = v + step;
                frame[k] = t >= 1f ? -1f : t;
            }
        }
    }

    /**
     * Idle squares to pass before the next trigger, invLogQ = 1 / ln(1 - p): ln(1 - u) <= 0 and invLogQ < 0, so the
     * product is >= 0, the cast floors it, and u = 1 saturates to Integer.MAX_VALUE.
     */
    static int skipCount(double invLogQ, double u) {
        return (int) (Math.log(1.0 - u) * invLogQ);
    }

    /** Stock's not-raining fill. */
    static void stopSplashes(float[] frame) {
        Arrays.fill(frame, -1f);
    }

    /**
     * True when stock's layered pass would draw nothing: no clouds, no particle fog (quality 2), and no precipitation
     * (IsoWeatherFX.render draws it while the option is 2 or lower).
     */
    static boolean maskIdle(boolean clouds, boolean fogQuality2AndFog, int precipOption, boolean precipitating) {
        return !clouds && !fogQuality2AndFog && !(precipOption <= 2 && precipitating);
    }

    /** IsoChunkLevel.updateRainSplashes body: stock's memo, raining test, pause and not-raining steps; the idle trigger is ours. */
    static void splashes(IsoChunkLevel level) {
        if (level.rainSplashFrameNum == IsoCamera.frameState.frameCount) return;
        level.rainSplashFrameNum = IsoCamera.frameState.frameCount;
        int cellRain = IsoWorld.instance.currentCell.getRainIntensity();
        boolean raining = cellRain > 0 || (RainManager.isRaining().booleanValue() && RainManager.rainIntensity > 0);
        if (!raining) {
            if (level.raining) {
                level.raining = false;
                stopSplashes(level.rainSplashFrame);
            }
            return;
        }
        level.raining = true;
        if (IsoCamera.frameState.paused) return;
        int i = cellRain;
        if (i == 0) i = Math.min(PZMath.fastfloor(RainManager.rainIntensity / 0.2f) + 1, 5);
        int n = Rand.AdjustForFramerate((int) (5.0f / i) * 100);   // stock's odds: NextBool(n) is p = 1/n
        float step = 0.08f * (30.0f / (float) PerformanceSettings.getLockFPS());
        updateSplashes(level.rainSplashFrame, level.rainFlags, n, step, RNG.get());
    }

    /**
     * WeatherFxMask.renderFxMask body: true when stock's layered pass has nothing to draw, so stock is skipped. The
     * skipped tile scan only feeds that pass; PlayerFxMask.hasMaskToDraw (read by IsoWeatherFX.update) is set in
     * initMask, which FBORenderCell drives, so it stays as stock.
     */
    static boolean maskSkip() {
        if (!fxBound) return false;
        IsoWeatherFX fx = (IsoWeatherFX) FxF.INSTANCE.get();
        if (fx == null) return false;
        boolean clouds = fx.hasCloudsToRender();
        boolean fog = PerformanceSettings.fogQuality == 2 && fx.hasFogToRender();
        return maskSkip(maskIdle(clouds, fog, Core.getInstance().getOptionRenderPrecipitation(), fx.hasPrecipitationToRender()), IsoCamera.frameState.playerIndex);
    }

    /** One bit per player: a scan fell due while the mask was not drawn. */
    private static int owed;

    /**
     * initMask empties the mask when it asks for a scan (another square, a door). If that scan is skipped with the rest, the mask stays empty
     * until the next step, also when rain starts meanwhile. So the first frame with weather asks for it again.
     */
    static boolean maskSkip(boolean idle, int player) {
        if (idle) {
            if (scanDue()) owed |= 1 << player;
        } else if ((owed >> player & 1) != 0) {
            owed &= ~(1 << player);
            WeatherFxMask.forceMaskUpdate(player);
        }
        return idle;
    }

    /** Static-final VarHandles so C2 compiles field reads to single mov instructions (no VarHandleGuards). */
    private static final class MaskF {
        static final VarHandle OF = Game.staticField(WeatherFxMask.class, "playerMasks", WeatherFxMask.PlayerFxMask[].class);
        static final VarHandle PLAYER = Game.staticField(WeatherFxMask.class, "curPlayerIndex", int.class);
        static final VarHandle DUE = Game.field(WeatherFxMask.PlayerFxMask.class, "requiresUpdate", boolean.class);
        static final boolean OK = OF != null && PLAYER != null && DUE != null;
    }
    private static boolean maskBound;

    static void bindMask() { maskBound = MaskF.OK; }

    /**
     * Whether WeatherFxMask.scanForTiles has anything to do: it hands every square on screen to addMaskLocation, which returns at once unless
     * the mask is due. The scan also stores the bounds of the view, but checkVisibleSquares marks the mask as due in every frame in which
     * those differ from the stored ones, so without a mark they are the same.
     */
    static boolean scanDue() {
        if (!maskBound) return true;
        return (boolean) MaskF.DUE.get(((WeatherFxMask.PlayerFxMask[]) MaskF.OF.get())[(int) MaskF.PLAYER.get()]);
    }
}
