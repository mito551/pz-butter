package pzbutter;

import zombie.core.sprite.SpriteRenderState;

final class DrawRecorderTest {
    private DrawRecorderTest() {}

    static void run() throws Exception {
        spliceStockPosition();
        recordedEqualsStock();
        recorderOffIsStock();
        threadsKeepApart();
        stateCarried();
        glCacheCarried();
        oldFieldsAreNoDifference();
        firstDrawIsNotPlain();
    }

    /** The first draw of an object starts its fade, so it is not the same twice and not for another thread. */
    static void firstDrawIsNotPlain() throws Exception {
        var u = ModScanTest.unsafe();
        var o = (zombie.iso.IsoObject) u.allocateInstance(zombie.iso.IsoObject.class);
        o.square = (zombie.iso.IsoGridSquare) u.allocateInstance(zombie.iso.IsoGridSquare.class);
        o.sprite = (zombie.iso.sprite.IsoSprite) u.allocateInstance(zombie.iso.sprite.IsoSprite.class);
        Game.poke(zombie.iso.sprite.IsoSprite.class, "initRoofProperties", o.sprite, true);
        Game.poke(zombie.iso.sprite.IsoSprite.class, "properties", o.sprite, new zombie.core.properties.PropertyContainer());
        Game.poke(zombie.iso.IsoObject.class, "renderInfo", o, new zombie.iso.fboRenderChunk.ObjectRenderInfo[4]);
        o.alpha = new float[] {1, 1, 1, 1};
        Game.poke(zombie.iso.IsoObject.class, "targetAlpha", o, new float[] {1, 1, 1, 1});
        o.getRenderInfo(0).targetAlpha = 1;
        assert pzbutter.bakes.TileRecord.plain(o, 0) : "drawn before, fade finished";
        o.neverDoneAlpha = true;
        assert !pzbutter.bakes.TileRecord.plain(o, 0) : "never drawn";
    }

    /** A GL command leaves the other fields as the slot's last use had them. */
    static void oldFieldsAreNoDifference() {
        var st = fresh();
        draw(7, 42);
        st.numSprites = 0;   // the next frame uses the same slots
        int bad = DrawRecorder.check(st, new Runnable[] {() -> {
            var s = DrawRecorder.state() == null ? REAL : DrawRecorder.state();
            s.CheckSpriteSlots();
            zombie.core.textures.TextureDraw.glDepthMask(s.sprite[s.numSprites], true);
            s.numSprites++;
        }});
        assert bad == 0 : "a command in a slot that held a letter counts as different";
    }

    /** The GL state cache copy: a recording thread drops a value its copy holds, and the cache comes back from a snapshot. */
    static void glCacheCarried() {
        var mask = zombie.core.opengl.GLState.DepthMask;
        int i = DrawRecorder.Gl.index(mask);
        assert i >= 0 && DrawRecorder.Gl.STATES.length > 10 : DrawRecorder.Gl.STATES.length;
        Object[] saved = DrawRecorder.Gl.snapshot();
        try {
            Object[] known = saved.clone();
            assert saved[i] == null || saved[i] != DrawRecorder.Gl.snapshot()[i] : "a snapshot is a copy";
            DrawRecorder.Gl.apply(new Object[known.length]);
            assert DrawRecorder.Gl.snapshot()[i] == null : "dirty stays dirty";
            assert !DrawRecorder.glSet(mask, new Object()) : "not recording: stock runs";
        } finally { DrawRecorder.Gl.apply(saved); }
        assert java.util.Arrays.equals(saved, DrawRecorder.Gl.snapshot()) : "restored";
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

    /** Map ticket 04: the state values go in at begin, the last unit's come out at splice; a stale start is counted; postRender follows. */
    static void stateCarried() {
        var st = fresh();
        st.setUseVertColorsArray((byte) 1, 11, 12, 13, 14);
        long before = DrawRecorder.stateMismatches;
        DrawRecorder.begin(0, st);
        try {
            assert DrawRecorder.values(DrawRecorder.state())[1].equals(11) : "unit starts from main's values";
            DrawRecorder.state().setUseVertColorsArray((byte) 2, 21, 22, 23, 24);
            DrawRecorder.state().CheckSpriteSlots();
            DrawRecorder.state().postRender.add(DrawRecorder.state().sprite[0]);
        } finally { DrawRecorder.end(); }
        DrawRecorder.begin(1, st);   // started from main's old values: a serial run would have given it unit 0's
        try { draw(1, 1); } finally { DrawRecorder.end(); }
        DrawRecorder.splice(st, new int[] {0, 1});
        assert DrawRecorder.stateMismatches == before + 1 : "unit 1's stale start counted";
        assert DrawRecorder.values(st)[1].equals(11) : "main takes the last unit's end values (unit 1 kept the old ones)";
        assert st.postRender.size() == 1 : "postRender entry spliced";
        DrawRecorder.begin(2, st);
        try { DrawRecorder.state().clearUseVertColorsArray(); } finally { DrawRecorder.end(); }
        DrawRecorder.splice(st, new int[] {2});
        assert DrawRecorder.stateMismatches == before + 1 && DrawRecorder.values(st)[0].equals((byte) -1) : "clean unit, values out";
        DrawRecorder.dropAll();
    }
}
