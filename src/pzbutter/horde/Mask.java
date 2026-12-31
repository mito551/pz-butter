package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import zombie.IndieGL;
import zombie.characters.IsoPlayer;
import zombie.core.SpriteRenderer;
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

    /** True when the last drawn mask still matches and is within KEEP ns. */
    static boolean hit(long t, int epoch, float fOx, float fOy, float fZoom, float fCz, int fW, int fH, Object plrSq, int ptr, Object fboMask) {
        return at != 0 && t - at >= 0 && t - at < KEEP && ep == epoch && fOx == ox && fOy == oy && fZoom == zoom && fCz == cz
            && fW == w && fH == h && plrSq != null && plrSq == sq && ptr == n && fboMask != null && fboMask == fbo;
    }

    /** drawFxMask; false lets the game's own body answer. */
    public static Boolean draw(int p) {
        if (p != 0 || IsoPlayer.numPlayers > 1) return Boolean.FALSE;
        var f = IsoCamera.frameState; long t = System.nanoTime();
        var m = WeatherFxMask.playerMasks[p];
        if (hit(t, HordeCore.epoch, f.offX, f.offY, f.zoom, f.camCharacterZ, f.offscreenWidth, f.offscreenHeight, m.plrSquare, m.maskPointer, WeatherFxMask.fboMask)) {
            kept++;
            IndieGL.glDepthMask(false); IndieGL.disableDepthTest();
            SpriteRenderer.instance.StartShader(0, p);   // drawFxLayered follows without binding shader 0 itself
            IndieGL.enableAlphaTest(); IndieGL.glAlphaFunc(516, .02f); IndieGL.glBlendFunc(770, 771);
            return Boolean.TRUE;
        }
        return Boolean.FALSE;   // the game's body redraws; we remember its answer's state after
    }

    /** After the game's own draw: remember what the next frame compares against. */
    public static void drawn(int p) {
        if (p != 0 || IsoPlayer.numPlayers > 1) return;
        var f = IsoCamera.frameState; long t = System.nanoTime();
        var m = WeatherFxMask.playerMasks[p];
        drawn++; at = t; ep = HordeCore.epoch; ox = f.offX; oy = f.offY; zoom = f.zoom; cz = f.camCharacterZ;
        w = f.offscreenWidth; h = f.offscreenHeight; sq = m.plrSquare; n = m.maskPointer; fbo = WeatherFxMask.fboMask;
    }
}
