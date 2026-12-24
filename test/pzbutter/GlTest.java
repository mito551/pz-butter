package pzbutter;

/** Plan 24a: GL counters, shadow state, buffer owners. */
final class GlTest {
    private GlTest() {}

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static void run() throws Exception {
        countsAndSwap();
        swapPublishesWhole();
        countsFromTwoThreads();
        namesMatch();
        glHoldersDeclared();
        shadowHitMiss();
        textureUnits();
        bufferTargets();
        uniformPerProgram();
        invalidateMakesMiss();
        blendNeverCounted();
        firstOwnerWins();
        respecImmutable();
        deleteClearsOwner();
        glLine();
        noNativeGlTargets();
    }

    /** ByteBuddy cannot advise a native method: a holder on one is silently dead (24a review). */
    static void noNativeGlTargets() throws Exception {
        for (Class<?> h : GlPatches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = h.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p == null || !p.className().startsWith("org.lwjgl.")) continue;
            java.lang.reflect.Method[] hm = h.getDeclaredMethods();
            int arity = hm[0].getParameterCount();
            for (java.lang.reflect.Method m : Class.forName(p.className()).getDeclaredMethods())
                if (m.getName().equals(p.methodName()) && m.getParameterCount() == arity)
                    check(!java.lang.reflect.Modifier.isNative(m.getModifiers()), h.getSimpleName() + " targets native " + m);
        }
    }

    static void glLine() {
        long[] prev = new long[GlCounts.N], now = new long[GlCounts.N];
        now[GlCounts.DRAW_ELEMENTS] = 6000;
        now[GlCounts.BUFDATA_BYTES] = 120_000_000L;
        now[GlCounts.STATE_HIT] = 3; now[GlCounts.STATE_MISS] = 1;
        String l = GlStats.line(now, prev, 600, 60.0);
        check(l.contains("10.0 draws/frame") && l.contains("uploads 2.0 MB/s"), l);
        check(l.contains("state hits 75.0 % of 0.0/frame") || l.contains("state hits 75.0 %"), l);
    }

    static void firstOwnerWins() {
        GlBuffers.deleted(7);
        check(GlBuffers.own(7, GlBuffers.PERSISTENT), "first owner");
        check(!GlBuffers.own(7, GlBuffers.SUBDATA), "second strategy refused");
        check(GlBuffers.owner(7) == GlBuffers.PERSISTENT && GlBuffers.immutable(7), "owner and immutable");
    }

    static void respecImmutable() {
        GlBuffers.deleted(8);
        long r = GlCounts.C[GlCounts.RESPEC_IMMUTABLE];
        check(!GlBuffers.respec(7), "immutable refuses");
        check(GlCounts.C[GlCounts.RESPEC_IMMUTABLE] == r + 1, "counted");
        check(GlBuffers.respec(8), "unowned id may respec");
    }

    static void deleteClearsOwner() {
        GlBuffers.deleted(7);
        check(GlBuffers.owner(7) == GlBuffers.STOCK && !GlBuffers.immutable(7), "cleared");
        check(GlBuffers.own(7, GlBuffers.SUBDATA), "reused name is free");
        GlBuffers.deleted(7);
    }

    static final int TEX0 = 0x84C0, TEX_2D = 0x0DE1, ARRAY = 0x8892, ELEMENT = 0x8893;

    static long hits() { return GlCounts.C[GlCounts.STATE_HIT]; }

    static long misses() { return GlCounts.C[GlCounts.STATE_MISS]; }

    static void shadowHitMiss() {
        GlShadow.invalidate();
        long h = hits(), m = misses();
        GlShadow.program(3); GlShadow.program(3); GlShadow.program(4);
        check(hits() - h == 1 && misses() - m == 2, "program hit/miss");
    }

    static void textureUnits() {
        GlShadow.invalidate();
        GlShadow.activeTexture(TEX0 + 2);
        long h = hits(), m = misses(), t = GlCounts.C[GlCounts.TEX_BIND_2];
        GlShadow.texture(TEX_2D, 9); GlShadow.texture(TEX_2D, 9);
        check(GlCounts.C[GlCounts.TEX_BIND_2] - t == 2 && hits() - h == 1 && misses() - m == 1, "unit 2 binds");
        GlShadow.activeTexture(TEX0 + 3);
        m = misses();
        GlShadow.texture(TEX_2D, 9);
        check(misses() - m == 1, "same id on unit 3 is a miss");
        long hi = GlCounts.C[GlCounts.TEX_BIND_HIGH];
        GlShadow.activeTexture(TEX0 + 9);
        GlShadow.texture(TEX_2D, 1);
        check(GlCounts.C[GlCounts.TEX_BIND_HIGH] - hi == 1, "unit 9 counts high");
    }

    static void bufferTargets() {
        GlShadow.invalidate();
        long m = misses();
        GlShadow.buffer(ARRAY, 5); GlShadow.buffer(ELEMENT, 5);
        check(misses() - m == 2, "two targets, two misses");
    }

    static void uniformPerProgram() {
        GlShadow.invalidate();
        GlShadow.program(1);
        long h = hits(), m = misses();
        GlShadow.uniform(5, 1f, 0, 0, 0, 1); GlShadow.uniform(5, 1f, 0, 0, 0, 1);
        check(hits() - h == 1 && misses() - m == 1, "uniform hit/miss");
        GlShadow.program(2);
        m = misses();
        GlShadow.uniform(5, 1f, 0, 0, 0, 1);
        check(misses() - m == 1, "other program misses");
    }

    static void invalidateMakesMiss() {
        GlShadow.invalidate();
        long m = misses();
        GlShadow.program(3); GlShadow.invalidate(); GlShadow.program(3);
        check(misses() - m == 2, "invalidate");
    }

    static void blendNeverCounted() {
        long h = hits(), m = misses();
        GlShadow.blendFunc(1, 2); GlShadow.blendFunc(1, 2); GlShadow.blendFunc(3, 4);
        check(hits() == h && misses() == m, "blend is tracked, never counted");
    }

    /** The holders the 24a ledger lists for Task 3 plus 24c's ShaderCompile and unified UseProgram. */
    static final int HOLDERS = 40;

    static void glHoldersDeclared() {
        int n = 0;
        for (Class<?> c : GlPatches.class.getDeclaredClasses()) {
            if (!c.isAnnotationPresent(me.zed_0xff.zombie_buddy.Patch.class)) continue;
            n++;
            check(Threads.of(c) == Threads.Kind.ANY, c + " thread");
            String[] want = c == GlPatches.DeleteBuffers.class ? new String[] {"gpu", "glCounters"}
                    : c == GlPatches.ShaderCompile.class ? new String[] {"spikeSpans"}
                    : c == GlPatches.ActiveTexture.class || c == GlPatches.BindTexture.class ? new String[] {"glCounters", "gpu", "bakes", "bakeNoSyncCheck"}
                    : c == GlPatches.BindBuffer.class || c == GlPatches.BlendFunc.class || c == GlPatches.Scissor.class || c == GlPatches.DepthFunc.class || c == GlPatches.DepthMask.class ? new String[] {"glCounters", "bakes", "bakeNoSyncCheck"}   // vp.glStateShadow asks bakeNoSyncState
                    : c == GlPatches.BindFramebuffer.class || c == GlPatches.Viewport.class || c == GlPatches.LinkProgram.class ? new String[] {"glCounters", "bakes", "bakeNoSyncCheck", "gpuStats"}
                    : c == GlPatches.UseProgram.class ? new String[] {"glCounters", "gpu", "bakes", "bakeNoSyncCheck", "gpuStats"}
                    : new String[] {"glCounters"};
            check(java.util.Arrays.equals(ModCompat.keysOf(c), SelfTest.known(want)), c + " keys");
        }
        check(n == HOLDERS, "holder count " + n);
        check(java.util.Arrays.asList(ModCompat.OUTERS).contains(GlPatches.class), "GlPatches in OUTERS");
    }

    static void countsAndSwap() {
        GlCounts.swap();   // flush whatever earlier tests left
        long[] c = GlCounts.C;
        c[GlCounts.DRAW_ELEMENTS] += 3;
        c[GlCounts.VERTICES] += 12;
        GlCounts.swap();
        check(GlCounts.last()[GlCounts.DRAW_ELEMENTS] == 3 && GlCounts.last()[GlCounts.VERTICES] == 12, "frame deltas");
        long total = GlCounts.total()[GlCounts.DRAW_ELEMENTS];
        GlCounts.swap();
        check(GlCounts.last()[GlCounts.DRAW_ELEMENTS] == 0 && GlCounts.last()[GlCounts.VERTICES] == 0, "second swap zeros");
        check(GlCounts.total()[GlCounts.DRAW_ELEMENTS] == total, "total keeps");
    }

    static void swapPublishesWhole() throws Exception {
        GlCounts.swap();
        boolean[] stop = {false};
        String[] bad = {null};
        Thread reader = new Thread(() -> {
            while (!stop[0]) {
                long[] a = GlCounts.last();
                if (a[GlCounts.DRAW_ARRAYS] != a[GlCounts.DRAW_ELEMENTS]) { bad[0] = a[GlCounts.DRAW_ARRAYS] + " vs " + a[GlCounts.DRAW_ELEMENTS]; return; }
            }
        });
        reader.start();
        for (int i = 0; i < 100_000; i++) {
            GlCounts.C[GlCounts.DRAW_ARRAYS]++;
            GlCounts.C[GlCounts.DRAW_ELEMENTS]++;
            GlCounts.swap();
        }
        stop[0] = true;
        reader.join();
        check(bad[0] == null, "half-copied frame " + bad[0]);
    }

    static void countsFromTwoThreads() throws Exception {
        GlCounts.swap();
        Runnable r = () -> { for (int i = 0; i < 1_000_000; i++) GlCounts.C[GlCounts.PROGRAM]++; };
        Thread a = new Thread(r), b = new Thread(r);
        a.start(); b.start(); a.join(); b.join();
        GlCounts.swap();
        long v = GlCounts.last()[GlCounts.PROGRAM];
        // the counters are unsynchronised on purpose: lost updates have no lower bound (997222 on 2026-11-29)
        check(v > 0 && v <= 2_000_000, "two threads " + v);
    }

    static void namesMatch() {
        check(GlCounts.NAMES.length == GlCounts.N, "names length");
        for (String n : GlCounts.NAMES) check(n != null, "null name");
    }
}
