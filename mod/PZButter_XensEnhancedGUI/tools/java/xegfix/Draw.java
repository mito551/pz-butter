package xegfix;

import se.krka.kahlua.integration.annotations.LuaMethod;
import zombie.ui.TextManager;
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

    // XEG-11: the three drawing helpers of XEG_Widgets.lua that need several calls for one thing. Same calls, same numbers, same order.

    /** What the helpers draw with. Replaced in tests. */
    interface Pen {
        void rect(UIElement ui, double x, double y, double w, double h, double r, double g, double b, double a);
        void text(UIElement ui, int align, UIFont font, String s, double x, double y, double r, double g, double b, double a);
        void zoomed(UIElement ui, UIFont font, String s, double x, double y, double zoom, double r, double g, double b, double a);
        int width(UIFont font, String s);
    }

    static Pen pen = new Pen() {
        @Override public void rect(UIElement ui, double x, double y, double w, double h, double r, double g, double b, double a) { ui.DrawTextureScaledColor(null, x, y, w, h, r, g, b, a); }
        @Override public void text(UIElement ui, int align, UIFont font, String s, double x, double y, double r, double g, double b, double a) {
            if (align == 0) ui.DrawText(font, s, x, y, r, g, b, a);
            else if (align == 1) ui.DrawTextRight(font, s, x, y, r, g, b, a);
            else ui.DrawTextCentre(font, s, x, y, r, g, b, a);
        }
        @Override public void zoomed(UIElement ui, UIFont font, String s, double x, double y, double zoom, double r, double g, double b, double a) { ui.DrawText(font, s, x, y, zoom, r, g, b, a); }
        @Override public int width(UIFont font, String s) { return TextManager.instance.MeasureStringX(font, s); }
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

    /** The letter by letter loop of XEGBase:type for styles with extra space between the letters. */
    @LuaMethod(name = "xegSpacedText", global = true)
    public static boolean spacedText(Object j, Object font, Object text, double x, double y, double zoom, double gap, double r, double g, double b, double a) {
        if (!(j instanceof UIElement ui) || !(font instanceof UIFont f) || !(text instanceof String s)) return false;
        boolean started = false;
        try {
            double cx = x;
            for (int i = 0; i < s.length(); i++) {
                String ch = s.substring(i, i + 1);
                started = true;
                pen.zoomed(ui, f, ch, cx, y, zoom, r, g, b, a);
                cx = cx + pen.width(f, ch) * zoom + gap;
            }
            return true;
        } catch (Throwable t) { return started; }
    }
}
