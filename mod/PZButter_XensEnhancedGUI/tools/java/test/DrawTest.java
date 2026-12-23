package xegfix;

public class DrawTest {
    public static void main(String[] a) {
        double[][] e = {
            {10, 20, 6, 1}, {10, 20, 1, 6}, {44, 20, 6, 1}, {49, 20, 1, 6},
            {10, 59, 6, 1}, {10, 54, 1, 6}, {44, 59, 6, 1}, {49, 54, 1, 6}};
        double[][] g = Draw.rects(10, 20, 40, 40, 6, 1);
        assert g.length == 8;
        for (int i = 0; i < 8; i++) assert java.util.Arrays.equals(g[i], e[i]) : "row " + i;
        assert !Draw.corners("not a UIElement", 0, 0, 1, 1, 1, 1, 0, 0, 0, 1);
        helpers();
        System.out.println("DrawTest ok");
    }

    /** The draw calls XEG_Widgets.lua makes, written out here a second time, against the ones the helpers make. */
    static void helpers() {
        java.util.List<String> log = new java.util.ArrayList<>();
        Draw.pen = new Draw.Pen() {
            public void rect(zombie.ui.UIElement ui, double x, double y, double w, double h, double r, double g, double b, double a) { log.add("rect " + x + " " + y + " " + w + " " + h + " " + r + g + b + a); }
            public void text(zombie.ui.UIElement ui, int al, zombie.ui.UIFont f, String s, double x, double y, double r, double g, double b, double a) { log.add("text" + al + " " + f + s + " " + x + " " + y + " " + r + g + b + a); }
            public void zoomed(zombie.ui.UIElement ui, zombie.ui.UIFont f, String s, double x, double y, double z, double r, double g, double b, double a) { log.add("zoom " + s + " " + x + " " + y + " " + z + " " + a); }
            public int width(zombie.ui.UIFont f, String s) { return s.equals("I") ? 3 : 7; }
        };
        zombie.ui.UIElement ui;
        try {
            var u = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            u.setAccessible(true);
            ui = (zombie.ui.UIElement) ((sun.misc.Unsafe) u.get(null)).allocateInstance(zombie.ui.UIElement.class);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        assert Draw.border(ui, 10, 20, 40, 30, 1, 1, 1, .5);
        assert log.equals(java.util.List.of("rect 10.0 20.0 1.0 30.0 1.01.01.00.5", "rect 11.0 20.0 38.0 1.0 1.01.01.00.5", "rect 49.0 20.0 1.0 30.0 1.01.01.00.5", "rect 11.0 49.0 38.0 1.0 1.01.01.00.5")) : log;
        log.clear();
        assert Draw.shadowText(ui, 1, zombie.ui.UIFont.Small, "ab", 5, 6, 1, 1, 1, 1);
        assert log.equals(java.util.List.of("text1 Smallab 6.0 7.0 0.00.00.00.65", "text1 Smallab 5.0 6.0 1.01.01.01.0")) : log;
        log.clear();
        assert Draw.spacedText(ui, zombie.ui.UIFont.Small, "WIN", 100, 6, 2, .5, 1, 1, 1, 1);
        assert log.equals(java.util.List.of("zoom W 100.0 6.0 2.0 1.0", "zoom I 114.5 6.0 2.0 1.0", "zoom N 121.0 6.0 2.0 1.0")) : log;
        assert !Draw.border("x", 0, 0, 1, 1, 0, 0, 0, 1) && !Draw.shadowText(ui, 0, zombie.ui.UIFont.Small, 5.0, 0, 0, 0, 0, 0, 1) && !Draw.spacedText(ui, null, "a", 0, 0, 1, 1, 0, 0, 0, 1) : "anything unexpected stays with the mod";
    }
}
