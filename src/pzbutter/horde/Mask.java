package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import zombie.IndieGL;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoCamera;
import zombie.iso.weather.fx.WeatherFxMask;

/** The weather mask inside a building lives in its own texture. While the camera, the hero's square and the mask's square set are
 *  the same, it redraws once in KEEP ms, not every frame. */
public final class Mask {
    private Mask() {}

    static final long KEEP = 66_000_000L;
    static long at; static int ep = -1, w, h, n; static float ox, oy, zoom, cz;
    static Object sq, fbo; static int drawn, kept;

    public static void init() { pzbutter.WorldExit.join("hordeMask", () -> { at = 0; sq = null; fbo = null; }); }

    /** drawFxMask; false lets the game's own body answer. */
    public static Boolean draw(int p) {
        if (p != 0 || IsoPlayer.numPlayers > 1) return Boolean.FALSE;
        var f = IsoCamera.frameState; long t = System.nanoTime();
        var m = WeatherFxMask.playerMasks[p];
        if (at != 0 && t - at < KEEP && ep == HordeCore.epoch && f.offX == ox && f.offY == oy && f.zoom == zoom && f.camCharacterZ == cz
            && f.offscreenWidth == w && f.offscreenHeight == h && m.plrSquare == sq && m.maskPointer == n && WeatherFxMask.fboMask == fbo) {
            kept++;
            IndieGL.glDepthMask(false); IndieGL.disableDepthTest(); IndieGL.enableAlphaTest();
            IndieGL.glAlphaFunc(516, .02f); IndieGL.glBlendFunc(770, 771);
            return Boolean.TRUE;
        }
        return Boolean.FALSE;   // the game's body redraws; we remember its answer's state after
    }

    /** After the game's own draw: remember what the next frame compares against. */
    public static void drawn(int p) {
        var f = IsoCamera.frameState; long t = System.nanoTime();
        var m = WeatherFxMask.playerMasks[p];
        drawn++; at = t; ep = HordeCore.epoch; ox = f.offX; oy = f.offY; zoom = f.zoom; cz = f.camCharacterZ;
        w = f.offscreenWidth; h = f.offscreenHeight; sq = m.plrSquare; n = m.maskPointer; fbo = WeatherFxMask.fboMask;
    }
}
