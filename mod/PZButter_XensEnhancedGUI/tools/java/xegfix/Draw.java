package xegfix;

import se.krka.kahlua.integration.annotations.LuaMethod;
import zombie.ui.UIElement;
import zombie.ui.UIFont;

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
        if (!(j instanceof UIElement ui)) return false;
        boolean started = false;
        try {
            Double R = r, G = g, B = b, A = a;
            double xLen = X + w - len, xTh = X + w - th, yTh = Y + h - th, yLen = Y + h - len;
            started = true;
            ui.DrawTextureScaledColor(null, X, Y, len, th, R, G, B, A);
            ui.DrawTextureScaledColor(null, X, Y, th, len, R, G, B, A);
            ui.DrawTextureScaledColor(null, xLen, Y, len, th, R, G, B, A);
            ui.DrawTextureScaledColor(null, xTh, Y, th, len, R, G, B, A);
            ui.DrawTextureScaledColor(null, X, yTh, len, th, R, G, B, A);
            ui.DrawTextureScaledColor(null, X, yLen, th, len, R, G, B, A);
            ui.DrawTextureScaledColor(null, xLen, yTh, len, th, R, G, B, A);
            ui.DrawTextureScaledColor(null, xTh, yLen, th, len, R, G, B, A);
            return true;
        } catch (Throwable t) {
            return started;
        }
    }

    // XEG-11: the drawing helpers of XEG_Widgets.lua that need several calls for one thing. Same calls, same numbers, same order.

    /** What the helpers draw with. Replaced in tests. */
    interface Pen {
        void rect(UIElement ui, double x, double y, double w, double h, double r, double g, double b, double a);
        void text(UIElement ui, int align, UIFont font, String s, double x, double y, double r, double g, double b, double a);
    }

    static Pen pen = new Pen() {
        @Override public void rect(UIElement ui, double x, double y, double w, double h, double r, double g, double b, double a) { ui.DrawTextureScaledColor(null, x, y, w, h, r, g, b, a); }
        @Override public void text(UIElement ui, int align, UIFont font, String s, double x, double y, double r, double g, double b, double a) {
            if (align == 0) ui.DrawText(font, s, x, y, r, g, b, a);
            else if (align == 1) ui.DrawTextRight(font, s, x, y, r, g, b, a);
            else ui.DrawTextCentre(font, s, x, y, r, g, b, a);
        }
    };

    /** The four sides of XEGBase:border. */
    @LuaMethod(name = "xegBorder", global = true)
    public static boolean border(Object j, double x, double y, double w, double h, double r, double g, double b, double a) {
        if (!(j instanceof UIElement ui)) return false;
        boolean started = false;
        try {
            started = true;
            pen.rect(ui, x, y, 1, h, r, g, b, a);
            pen.rect(ui, x + 1, y, w - 2, 1, r, g, b, a);
            pen.rect(ui, x + w - 1, y, 1, h, r, g, b, a);
            pen.rect(ui, x + 1, y + h - 1, w - 2, 1, r, g, b, a);
            return true;
        } catch (Throwable t) { return started; }
    }

    /** XEGBase:textS (align 0), textR (1) and textC (2): the shadow, then the text. */
    @LuaMethod(name = "xegShadowText", global = true)
    public static boolean shadowText(Object j, double align, Object font, Object text, double x, double y, double r, double g, double b, double a) {
        if (!(j instanceof UIElement ui) || !(font instanceof UIFont f) || !(text instanceof String s)) return false;
        boolean started = false;
        try {
            started = true;
            pen.text(ui, (int) align, f, s, x + 1, y + 1, 0, 0, 0, a * 0.65);
            pen.text(ui, (int) align, f, s, x, y, r, g, b, a);
            return true;
        } catch (Throwable t) { return started; }
    }
}
