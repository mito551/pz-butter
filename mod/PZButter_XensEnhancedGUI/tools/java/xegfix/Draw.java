package xegfix;

import se.krka.kahlua.integration.annotations.LuaMethod;
import zombie.ui.UIElement;

/** XEG-9: the 8 corner-bracket rectangles of one hotbar slot in one Lua-to-Java call. */
public final class Draw {
    private Draw() {}

    /** The 8 {x, y, w, h} rows, in the order of XEG_Hud.lua's corners(). */
    static double[][] rects(double X, double Y, double w, double h, double len, double th) {
        return new double[][] {
            {X, Y, len, th},
            {X, Y, th, len},
            {X + w - len, Y, len, th},
            {X + w - th, Y, th, len},
            {X, Y + h - th, len, th},
            {X, Y + h - len, th, len},
            {X + w - len, Y + h - th, len, th},
            {X + w - th, Y + h - len, th, len},
        };
    }

    /** false: nothing was drawn, Lua draws itself. true: the 8 calls were made. */
    @LuaMethod(name = "xegCorners", global = true)
    public static boolean corners(Object j, double X, double Y, double w, double h, double len, double th,
                                  double r, double g, double b, double a) {
        boolean started = false;
        try {
            if (!(j instanceof UIElement)) return false;
            UIElement ui = (UIElement) j;
            double[][] rs = rects(X, Y, w, h, len, th);
            Double R = r, G = g, B = b, A = a;
            for (double[] q : rs) {
                started = true;
                ui.DrawTextureScaledColor(null, q[0], q[1], q[2], q[3], R, G, B, A);
            }
            return true;
        } catch (Throwable t) {
            return started;
        }
    }
}
