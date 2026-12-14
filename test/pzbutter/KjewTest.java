package pzbutter;

import java.util.Arrays;
import java.util.Random;

/** C-312: KJ Every Wall 3D's Reveals.close swap: the exact closing, the shadow check, the gate (weave test: tools/addon-weave/KjewWeaveTest.java). */
final class KjewTest {
    private KjewTest() {}

    static boolean[] g;

    static void run() throws Exception {
        g = random(new Random(1), 0.5);
        closeMatchesDefinition();
        closeKnownShapes();
        KjewPatches.resetForTest(); cadence();
        KjewPatches.resetForTest(); skippedReturnsOurs();
        KjewPatches.resetForTest(); mismatchTurnsOff();
        KjewPatches.resetForTest(); gateOffRunsOriginal();
        KjewPatches.resetForTest(); badInputRunsOriginal();
        KjewPatches.resetForTest(); parallelCallsAgree();
        KjewPatches.resetForTest();
        System.out.println("[KjewTest] ok");
    }

    static boolean[] random(Random rnd, double p) {
        boolean[] a = new boolean[12288];
        for (int i = 0; i < a.length; i++) a[i] = rnd.nextDouble() < p;
        return a;
    }

    /** The definition: dilate with outside = false, erode with outside ignored. */
    static boolean[] ref(boolean[] g, int r) {
        boolean[] d = new boolean[12288], out = new boolean[12288];
        for (int y = 0; y < 192; y++) for (int x = 0; x < 64; x++) {
            boolean any = false;
            for (int j = y - r; j <= y + r; j++) for (int i = x - r; i <= x + r; i++)
                if (i >= 0 && j >= 0 && i < 64 && j < 192 && g[j * 64 + i]) any = true;
            d[y * 64 + x] = any;
        }
        for (int y = 0; y < 192; y++) for (int x = 0; x < 64; x++) {
            boolean all = true;
            for (int j = y - r; j <= y + r; j++) for (int i = x - r; i <= x + r; i++)
                if (i >= 0 && j >= 0 && i < 64 && j < 192 && !d[j * 64 + i]) all = false;
            out[y * 64 + x] = all;
        }
        return out;
    }

    static void closeMatchesDefinition() {
        Random rnd = new Random(42);
        for (int t = 0; t < 40; t++) {
            boolean[] a = random(rnd, rnd.nextDouble()), copy = a.clone();
            for (int r = 0; r <= 12; r++) assert Arrays.equals(KjewPatches.close(a, r), ref(a, r)) : "t=" + t + " r=" + r;
            assert Arrays.equals(a, copy) : "input untouched";
        }
    }

    static void closeKnownShapes() {
        boolean[] none = new boolean[12288], all = new boolean[12288];
        Arrays.fill(all, true);
        assert Arrays.equals(KjewPatches.close(none, 4), none);
        assert Arrays.equals(KjewPatches.close(all, 10), all);
        boolean[] bars = new boolean[12288];   // columns 10 and 14, rows 20..169
        for (int y = 20; y < 170; y++) { bars[y * 64 + 10] = true; bars[y * 64 + 14] = true; }
        boolean[] c = KjewPatches.close(bars, 2);
        assert c[96 * 64 + 12] : "the 3-cell gap between the bars is filled";
        assert !c[96 * 64 + 20] : "nothing appears away from the bars";
    }

    /** Checks on calls 0..15, then every 64th: 19 of 200. */
    static void cadence() {
        for (int n = 0; n < 200; n++) {
            Object f = KjewPatches.enter(g, 2);
            boolean check = n < 16 || n % 64 == 0;
            assert check ? f instanceof KjewPatches.Check : f instanceof boolean[] : "n=" + n;
            KjewPatches.exit(check ? ref(g, 2) : null, f);
        }
        assert KjewPatches.checks.get() == 19 && KjewPatches.fastCalls.get() == 181 && KjewPatches.mismatches.get() == 0;
    }

    static void skippedReturnsOurs() {
        boolean[] ours = new boolean[12288];
        assert KjewPatches.exit(null, ours) == ours;
    }

    static void mismatchTurnsOff() {
        Object f = KjewPatches.enter(g, 4);   // call 0: a Check
        boolean[] theirs = KjewPatches.close(g, 4);
        theirs[5] = !theirs[5];
        assert KjewPatches.exit(theirs, f) == theirs : "the original result wins";
        assert !KjewPatches.GATE.on && KjewPatches.mismatches.get() == 1;
        assert KjewPatches.enter(g, 4) == null : "off: the original runs";
    }

    static void gateOffRunsOriginal() {
        Addons.KJEW.refresh(false);
        assert KjewPatches.enter(g, 4) == null;
        Addons.KJEW.refresh(true);
        assert KjewPatches.enter(g, 4) != null;
    }

    static void badInputRunsOriginal() {
        assert KjewPatches.enter(null, 2) == null && KjewPatches.enter(new boolean[100], 2) == null
            && KjewPatches.enter(g, -1) == null && KjewPatches.enter(g, 99) == null;
    }

    /** Four threads, each with its own grid: every result equals the definition and no check fails. */
    static void parallelCallsAgree() throws Exception {
        Thread[] ts = new Thread[4];
        Throwable[] bad = new Throwable[1];
        for (int i = 0; i < ts.length; i++) {
            long seed = i;
            ts[i] = new Thread(() -> {
                try {
                    boolean[] a = random(new Random(seed), 0.4), want = ref(a, 4);
                    for (int n = 0; n < 150; n++) {
                        Object f = KjewPatches.enter(a, 4);
                        boolean[] res = KjewPatches.exit(f instanceof KjewPatches.Check ? want : null, f);
                        assert Arrays.equals(res, want) : "thread " + seed + " call " + n;
                    }
                } catch (Throwable t) { bad[0] = t; }
            });
            ts[i].start();
        }
        for (Thread t : ts) t.join();
        assert bad[0] == null : bad[0];
        assert KjewPatches.mismatches.get() == 0 && KjewPatches.GATE.on;
    }
}
