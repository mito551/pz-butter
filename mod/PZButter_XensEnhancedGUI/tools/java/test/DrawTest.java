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
        System.out.println("DrawTest ok");
    }
}
