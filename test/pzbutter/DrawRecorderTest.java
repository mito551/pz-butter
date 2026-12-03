package pzbutter;

import zombie.core.sprite.SpriteRenderState;

final class DrawRecorderTest {
    private DrawRecorderTest() {}

    static void run() throws Exception {
        spliceStockPosition();
        recordedEqualsStock();
        recorderOffIsStock();
        threadsKeepApart();
    }

    /** A draw as the game's render code makes it: a slot of the current state, written in place. */
    private static void draw(float x, int tag) {
        var st = DrawRecorder.state();
        if (st == null) st = REAL;
        st.CheckSpriteSlots();
        var d = st.sprite[st.numSprites];
        d.x0 = x;
        d.x1 = x + 1;
        d.col0 = tag;
        st.numSprites++;
    }

    private static SpriteRenderState REAL;

    private static SpriteRenderState fresh() {
        REAL = new SpriteRenderState(0);
        return REAL;
    }

    private static Runnable unit(int u) {
        return () -> { draw(u * 10f, u); draw(u * 10f + 5, u); };
    }

    static void spliceStockPosition() {
        var st = fresh();
        draw(-1, 99);   // a draw before the units
        int base = st.numSprites;
        for (int u : new int[] {2, 0, 1}) {
            DrawRecorder.begin(u);
            try { unit(u).run(); } finally { DrawRecorder.end(); }
        }
        assert st.numSprites == base : "recorded draws are not in the real list yet";
        DrawRecorder.splice(st, new int[] {0, 1, 2});
        assert st.numSprites == base + 6;
        for (int u = 0; u < 3; u++) {
            assert st.sprite[base + 2 * u].col0 == u && st.sprite[base + 2 * u + 1].col0 == u : "unit " + u + " at its stock place";
            assert st.sprite[base + 2 * u].x0 == u * 10f : "unit " + u;
        }
        assert st.sprite[0].col0 == 99 : "the draw before the units stays first";
        DrawRecorder.dropAll();
    }

    static void recordedEqualsStock() {
        var st = fresh();
        draw(-1, 99);
        int bad = DrawRecorder.check(st, new Runnable[] {unit(0), unit(1), unit(2)});
        assert bad == 0 : bad + " mismatches";
        assert st.numSprites == 7 : st.numSprites;
        // a unit that depends on its own thread's state would differ: the check sees it
        var flaky = new Runnable[] {unit(0), () -> draw(DrawRecorder.active() ? 1f : 2f, 5)};
        assert DrawRecorder.check(fresh(), flaky) > 0 : "the check finds a difference";
    }

    static void recorderOffIsStock() {
        assert DrawRecorder.state() == null && !DrawRecorder.active() && DrawRecorder.open.get() == 0;
        var st = fresh();
        draw(1, 1);
        assert st.numSprites == 1 : "no recording: the draw goes to the real state";
        DrawRecorder.end();   // no unit open: nothing happens
        assert DrawRecorder.open.get() == 0;
    }

    static void threadsKeepApart() throws Exception {
        var st = fresh();
        var t = new Thread(() -> {
            DrawRecorder.begin(1);
            try { unit(1).run(); } finally { DrawRecorder.end(); }
        });
        DrawRecorder.begin(0);
        try {
            t.start();
            t.join();
            unit(0).run();
            assert DrawRecorder.state() != null : "this thread still records";
        } finally { DrawRecorder.end(); }
        DrawRecorder.splice(st, new int[] {0, 1});
        assert st.numSprites == 4 && st.sprite[0].col0 == 0 && st.sprite[2].col0 == 1 : "each thread its own scratch";
        DrawRecorder.dropAll();
    }
}
