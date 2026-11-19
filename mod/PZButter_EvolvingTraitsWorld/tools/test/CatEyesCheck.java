import etw.perf.CatEyes;

/**
 * ETW-2 arithmetic check: the Java sum over the same 5x5 stub grid the Lua test walks
 * (test/lua/etw_cateyes_test.lua) must equal the identical double, and the per-square call
 * pattern must match the Lua loop: one fetch per offset, visible only on non-null squares,
 * light/room only on visible squares.
 * Run: java -ea -cp tools/java/out:<game>/projectzomboid.jar tools/test/CatEyesCheck.java
 */
public class CatEyesCheck {
    static int at, visible, light, room;

    static final CatEyes.Grid GRID = new CatEyes.Grid() {
        public Object at(int dx, int dy) {
            at++;
            return dx >= -2 && dx <= 2 && dy >= -2 && dy <= 2 ? new int[]{dx, dy} : null;
        }
        public boolean visible(Object sq, int playerNum) {
            visible++;
            int d = ((int[]) sq)[0] + ((int[]) sq)[1];
            return (d & 1) == 0; // (dx+dy) even: 13 of the 25 squares
        }
        public float light(Object sq, int playerNum) { light++; return 0.1f; }
        public boolean room(Object sq) { room++; return false; }
    };

    public static void main(String[] args) {
        // the same 5x5 stub grid as test/lua/etw_cateyes_test.lua: 13 visible squares,
        // each 0.5 * (1 - (double)0.1f) * 0.01, progressive sum over uniform terms
        final double CATEYES_SUM = 0.058499999903142468;

        CatEyes.Result r = CatEyes.sum(GRID, 30, 0.5, 0, true, false);
        // uniform contributions: every iteration order sums to the same double
        assert r.sum == CATEYES_SUM : "java sum " + r.sum + " != lua loop " + CATEYES_SUM;
        assert r.visible == 13 : "visible " + r.visible;
        assert at == 61 * 61 : "fetches " + at;
        assert visible == 25 && light == 13 && room == 13 : "call pattern " + visible + "/" + light + "/" + room;
        System.out.println("ok");
    }
}
