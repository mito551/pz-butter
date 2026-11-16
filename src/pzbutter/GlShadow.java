package pzbutter;

/**
 * Shadow of the GL state the game sets, to count redundant calls (OWN 7.2). Hits and misses only: nothing is skipped.
 * Render thread, no allocation. A value of UNKNOWN makes the next call of its kind a miss. Blend is tracked, never counted.
 */
final class GlShadow {
    private GlShadow() {}

    private static final int UNKNOWN = Integer.MIN_VALUE;
    private static final int TEXTURE0 = 0x84C0, UNITS = 16, SLOTS = 4096, MASK = SLOTS - 1;

    private static int program = UNKNOWN, unit = UNKNOWN, depthFunc = UNKNOWN, depthMask = UNKNOWN, alphaFunc = UNKNOWN, alphaRef = UNKNOWN;
    private static int blendS = UNKNOWN, blendD = UNKNOWN;
    private static final int[][] tex = new int[UNITS][5];
    private static final int[] buf = new int[4], fbo = new int[3];
    private static final int[] view = new int[4], scis = new int[4];
    // uniforms: open-addressed on (program, location); a slot is live when gen[i] == epoch
    private static final long[] ukey = new long[SLOTS];
    private static final int[] uval = new int[SLOTS * 4], ugen = new int[SLOTS];
    private static int epoch = 1;

    static { invalidate(); }

    private static void count(boolean hit) { GlCounts.C[hit ? GlCounts.STATE_HIT : GlCounts.STATE_MISS]++; }

    static void invalidate() {
        program = unit = depthFunc = depthMask = alphaFunc = alphaRef = blendS = blendD = UNKNOWN;
        for (int[] t : tex) java.util.Arrays.fill(t, UNKNOWN);
        java.util.Arrays.fill(buf, UNKNOWN);
        java.util.Arrays.fill(fbo, UNKNOWN);
        java.util.Arrays.fill(view, UNKNOWN);
        java.util.Arrays.fill(scis, UNKNOWN);
        if (++epoch == 0) { java.util.Arrays.fill(ugen, 0); epoch = 1; }   // clear by epoch; a wrap clears for real
    }

    static void program(int id) { count(program == id); program = id; }

    static void activeTexture(int unitEnum) { int u = unitEnum - TEXTURE0; count(unit == u); unit = u; }

    private static int targetSlot(int target) {
        return switch (target) { case 0x0DE1 -> 0; case 0x806F -> 1; case 0x8513 -> 2; case 0x8C1A -> 3; default -> 4; };
    }

    static void texture(int target, int id) {
        int u = unit == UNKNOWN ? 0 : unit;
        GlCounts.C[u >= 0 && u < 8 ? GlCounts.TEX_BIND_0 + u : GlCounts.TEX_BIND_HIGH]++;
        int[] row = u >= 0 && u < UNITS ? tex[u] : tex[UNITS - 1];
        int s = targetSlot(target);
        count(row[s] == id);
        row[s] = id;
    }

    static void buffer(int target, int id) {
        int s = switch (target) { case 0x8892 -> 0; case 0x8893 -> 1; case 0x8A11 -> 2; default -> 3; };
        count(buf[s] == id);
        buf[s] = id;
    }

    static void framebuffer(int target, int id) {
        int s = switch (target) { case 0x8CA9 -> 0; case 0x8CA8 -> 1; default -> 2; };
        count(fbo[s] == id);
        fbo[s] = id;
    }

    private static void rect(int[] a, int x, int y, int w, int h) {
        count(a[0] == x && a[1] == y && a[2] == w && a[3] == h);
        a[0] = x; a[1] = y; a[2] = w; a[3] = h;
    }

    static void viewport(int x, int y, int w, int h) { rect(view, x, y, w, h); }

    static void scissor(int x, int y, int w, int h) { rect(scis, x, y, w, h); }

    static void alphaFunc(int func, float ref) {
        int r = Float.floatToRawIntBits(ref);
        count(alphaFunc == func && alphaRef == r);
        alphaFunc = func; alphaRef = r;
    }

    static void depthFunc(int func) { count(depthFunc == func); depthFunc = func; }

    static void depthMask(boolean on) { int v = on ? 1 : 0; count(depthMask == v); depthMask = v; }

    static void blendFunc(int s, int d) { blendS = s; blendD = d; }

    static void uniform(int location, float a, float b, float c, float d, int n) {
        int ia = Float.floatToRawIntBits(a), ib = Float.floatToRawIntBits(b), ic = Float.floatToRawIntBits(c), id = Float.floatToRawIntBits(d);
        long key = ((long) program << 32) | (location & 0xFFFFFFFFL);
        int i = (int) ((key * 0x9E3779B97F4A7C15L) >>> 52) & MASK;   // 12 bits of the golden-ratio hash
        for (int probe = 0; probe < SLOTS; probe++, i = (i + 1) & MASK) {
            int v = i << 2;
            if (ugen[i] != epoch) {   // free slot: first sight of this uniform
                ugen[i] = epoch; ukey[i] = key;
                uval[v] = ia; uval[v + 1] = ib; uval[v + 2] = ic; uval[v + 3] = id;
                count(false);
                return;
            }
            if (ukey[i] == key) {
                boolean same = uval[v] == ia && (n < 2 || uval[v + 1] == ib) && (n < 3 || uval[v + 2] == ic) && (n < 4 || uval[v + 3] == id);
                uval[v] = ia; uval[v + 1] = ib; uval[v + 2] = ic; uval[v + 3] = id;
                count(same);
                return;
            }
        }
        count(false);   // table full: count a miss, never skip
    }

    static void uniformI(int location, int a, int b, int c, int d, int n) {
        uniform(location, Float.intBitsToFloat(a), Float.intBitsToFloat(b), Float.intBitsToFloat(c), Float.intBitsToFloat(d), n);
    }
}
