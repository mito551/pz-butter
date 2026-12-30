package pzbutter;

/** Plan 5a world checks (Task 1: occlusionSkipLightingOnly, lightInfoOncePerFrame, lightSwitchCheckMs). Run from SelfTest.main. */
final class WorldTest {
    private WorldTest() {}

    static void run() throws Exception {
        occlusionIgnoresLightingOnlyDirt();
        stampOnlyNewCounter();
        switchMemoExpires();
        plan5aKeysOffByDefault();
        puddleFragDepthRemoved();
        puddleVertexDepthSet();
        fogEditsPair();
        shaderEditsOffOrOtherFileUntouched();
        coneReadsGone();
        shaderEditUnexpectedTextLeftStock();
        fragmentKeptUntilVertexIsOurs();
        gridGateRunsOnDirtyOrMove();
        debounceFlipsAfterN();
        debounceIgnoresShortFlicker();
        debounceSparseScansUseFrames();
        debouncePerPlayer();
        debounceSpatial();
        skippedScanKeepsOwnFlag();
        changedChunksOnlyWhereFlagsDiffer();
        prefilterKeepsPossibleCuts();
        radiusInChunks();
        cutawayHandlesResolve();
        restoreOnFailureKeepsSets();
        lossyMatchesStockIntShift();
        replayMatchesHandWrittenStock();
        replayBoxDecidesSquares();
        replayEqualsRecomputeUnderSlidingBox();
        replayRefusesWhenNotCurrent();
        cutawayFieldRewrite();
        splashIdleRateMatches();
        splashEveryIdleWhenNAtMostOne();
        splashTriggerSetsFlagBit();
        splashOverloadsAgree();
        doorToggleNpe();
        skipCountClamps();
        splashActiveAdvancesAndResets();
        splashResetOnStop();
        maskIdleOnlyWithoutWeather();
        maskScanOnlyWhenDue();
        maskScanShape();
        // Plan 26 (rainTiles)
        rainGridMatchesStockMath();
        rainInstancedMatchesCopies();
        rainExpandCopiesPerVisibleCell();
        rainRotatedStreakCullsLikeStock();
        rainHiddenEverywhere();
        rainBufferGrows();
        rainExpansionMatchesDirectPack();
        rainGridDisarmedAtFrameStart();
    }

    // Plan 26 Task 1 (rainTiles)
    static java.nio.ByteBuffer rainBuf(int capacity, float[]... entries) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(capacity);
        for (float[] e : entries) for (float f : e) b.putFloat(f);
        b.clear();
        return b;
    }

    static float[] rainQuad(float x, float y) { return new float[] {x, y, x + 10, y, x + 10, y + 20, x, y + 20, 0.1f, 0.2f, 0.3f, 0.4f}; }

    /** A qw x qh quad turned about its centre: what the game packs for an angled rain streak. */
    static float[] rainQuadAbout(float cx, float cy, float qw, float qh, float a) {
        float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
        float[] dx = {-qw / 2, qw / 2, qw / 2, -qw / 2}, dy = {-qh / 2, -qh / 2, qh / 2, qh / 2};
        float[] q = new float[12];
        for (int i = 0; i < 4; i++) {
            q[i * 2] = cx + dx[i] * cos - dy[i] * sin;
            q[i * 2 + 1] = cy + dx[i] * sin + dy[i] * cos;
        }
        q[8] = 0.1f; q[9] = 0.2f; q[10] = 0.3f; q[11] = 0.4f;
        return q;
    }

    /** The unrotated rectangle stock culls on, rebuilt from a packed quad the way expandEntry does. */
    static float[] stockRect(float[] q) {
        float cx = (q[0] + q[2] + q[4] + q[6]) / 4f, cy = (q[1] + q[3] + q[5] + q[7]) / 4f;
        float hw = (float) (0.5 * Math.hypot(q[2] - q[0], q[3] - q[1]));
        float hh = (float) (0.5 * Math.hypot(q[4] - q[2], q[5] - q[3]));
        return new float[] {cx - hw, cx + hw, cy - hh, cy + hh};
    }

    /** An angled streak is culled on its one-pixel column, not on the box its turned body sweeps. */
    static void rainRotatedStreakCullsLikeStock() {
        java.nio.ByteBuffer b = rainBuf(4096, rainQuadAbout(-5f, 50f, 1f, 20f, (float) (Math.PI / 4)));
        java.util.ArrayList<Integer> added = new java.util.ArrayList<>();
        int end = RainTiles.expandEntry(b, 0, 48, new int[] {2, 2, 0, 0}, 100, 100, 200, 200, added::add);
        // the column is x in [-5.5, -4.5]: on screen only through the cell at origin 100, so two copies over y, and the
        // swept box the old predicate used would have covered four
        assert end == 96 && added.equals(java.util.List.of(48)) : "end " + end + " added " + added;
    }

    static float[] rainRead(java.nio.ByteBuffer b, int pos) {
        float[] f = new float[12];
        for (int k = 0; k < 12; k++) f[k] = b.getFloat(pos + 4 * k);
        return f;
    }

    static void rainGridMatchesStockMath() {
        assert java.util.Arrays.equals(RainTiles.grid(1920, 1080, 512, 512, 100.7f, -30.2f), new int[] {5, 4, -100, -482});
        assert java.util.Arrays.equals(RainTiles.grid(1920, 1080, 512, 512, 0f, 0f), new int[] {5, 4, 0, 0});
        assert java.util.Arrays.equals(RainTiles.grid(500, 500, 512, 512, 600f, -600f), new int[] {2, 2, -88, -424});   // 500/512 is 0 before the ceil
    }

    /** The instanced draw's quads and origins are the stage-1 copies: every copy expandEntry makes is the template moved by one instance origin. */
    static void rainInstancedMatchesCopies() {
        java.nio.ByteBuffer b = rainBuf(4096, rainQuad(10, 10));
        float[] v = new float[32];
        RainInstanced.quad(b, 0, 0.25f, 0.5f, 0.75f, 1f, v, 0);
        float[] q = rainQuad(10, 10);
        for (int k = 0; k < 4; k++) {
            assert v[8 * k] == q[2 * k] && v[8 * k + 1] == q[2 * k + 1] : "position of vertex " + k;
            assert v[8 * k + 4] == q[8] && v[8 * k + 7] == q[11] : "colour of vertex " + k;
        }
        assert v[2] == 0.25f && v[3] == 0.5f && v[10] == 0.75f && v[11] == 0.5f && v[18] == 0.75f && v[19] == 1f && v[26] == 0.25f && v[27] == 1f : "uv corners as the drawer's addQuad passes them";
        int[] grid = RainTiles.grid(1920, 1080, 512, 512, 100.7f, -30.2f), o = new int[2];
        java.util.Set<String> origins = new java.util.HashSet<>();
        for (int id = 0; id < RainInstanced.instances(grid[0], grid[1]); id++) {
            RainInstanced.origin(id, grid[0], grid[2], grid[3], 512, 512, o);
            origins.add(o[0] + "," + o[1]);
        }
        assert origins.size() == (grid[0] + 1) * (grid[1] + 1) : "every instance has its own origin";
        java.nio.ByteBuffer c = rainBuf(1 << 16, rainQuad(300f, 200f));
        java.util.ArrayList<Integer> added = new java.util.ArrayList<>();
        int end = RainTiles.expandEntry(c, 0, 48, grid, 512, 512, 1920, 1080, added::add);
        for (int pos = 0; pos < end; pos += 48) {
            float dx = c.getFloat(pos) - 300f, dy = c.getFloat(pos + 4) - 200f;   // first vertex of the template is (300, 200) in rainQuad(300, 200)
            assert origins.contains((int) dx + "," + (int) dy) : "a stage-1 copy at " + dx + "," + dy + " is not an instance origin";
        }
    }

    static void rainExpandCopiesPerVisibleCell() {
        java.nio.ByteBuffer b = rainBuf(4096, rainQuad(10, 10));
        java.util.ArrayList<Integer> added = new java.util.ArrayList<>();
        // cells at origins -100, 0, 100 on each axis; screen 200x200: the four cells with origin 0 or 100 are visible
        int end = RainTiles.expandEntry(b, 0, 48, new int[] {2, 2, 0, 0}, 100, 100, 200, 200, added::add);
        assert end == 48 + 3 * 48 && added.equals(java.util.List.of(48, 96, 144));
        assert java.util.Arrays.equals(rainRead(b, 0), rainQuad(10, 10));            // first visible cell is origin (0, 0): in place
        assert java.util.Arrays.equals(rainRead(b, 48), rainQuad(110, 10));
        assert java.util.Arrays.equals(rainRead(b, 96), rainQuad(10, 110));
        assert java.util.Arrays.equals(rainRead(b, 144), rainQuad(110, 110));
    }

    static void rainHiddenEverywhere() {
        java.nio.ByteBuffer b = rainBuf(4096, rainQuad(5000, 5000));
        int end = RainTiles.expandEntry(b, 0, 48, new int[] {2, 2, 0, 0}, 100, 100, 200, 200, p -> { throw new AssertionError(p); });
        assert end == 48 && b.getFloat(44) == 0f && b.getFloat(0) == 5000f;
    }

    static void rainBufferGrows() {
        java.nio.ByteBuffer b = rainBuf(96, rainQuad(1, 2), rainQuad(3, 4)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assert RainTiles.ensure(b, 96, 96) == b;
        java.nio.ByteBuffer g = RainTiles.ensure(b, 96, 97);
        assert g != b && g.capacity() == 192 && g.order() == java.nio.ByteOrder.LITTLE_ENDIAN && g.position() == 0 && g.limit() == 192;
        for (int i = 0; i < 96; i++) assert g.get(i) == b.get(i) : i;
        assert RainTiles.ensure(b, 96, 1000).capacity() == 1000;
    }

    static void rainExpansionMatchesDirectPack() {
        java.util.SplittableRandom r = new java.util.SplittableRandom(26);
        int w = 64, h = 48, sw = 300, sh = 200;
        int[] grid = RainTiles.grid(sw, sh, w, h, 37.5f, -11f);
        float[][] quads = new float[50][];
        for (int i = 0; i < quads.length; i++)
            quads[i] = i % 2 == 0 ? rainQuad(r.nextInt(w), r.nextInt(h))
                    : rainQuadAbout(r.nextFloat() * w, r.nextFloat() * h, 1f, 20f, (float) (r.nextDouble() * Math.PI));
        java.util.ArrayList<String> want = new java.util.ArrayList<>(), got = new java.util.ArrayList<>();
        for (float[] q : quads) {
            float[] rect = stockRect(q);
            for (int iy = -1; iy < grid[1]; iy++) for (int ix = -1; ix < grid[0]; ix++) {
                float ox = grid[2] + ix * w, oy = grid[3] + iy * h;
                if (rect[0] + ox < sw && rect[1] + ox > 0 && rect[2] + oy < sh && rect[3] + oy > 0) {
                    float[] moved = q.clone();
                    for (int k = 0; k < 8; k += 2) { moved[k] += ox; moved[k + 1] += oy; }
                    want.add(java.util.Arrays.toString(moved));
                }
            }
        }
        java.nio.ByteBuffer b = rainBuf(1 << 20, quads);
        java.util.ArrayList<Integer> pos = new java.util.ArrayList<>();
        for (int i = 0; i < quads.length; i++) pos.add(i * 48);
        int end = quads.length * 48;
        for (int i = 0; i < quads.length; i++) end = RainTiles.expandEntry(b, i * 48, end, grid, w, h, sw, sh, pos::add);
        for (int p : pos) if (b.getFloat(p + 44) != 0f) got.add(java.util.Arrays.toString(rainRead(b, p)));
        java.util.Collections.sort(want); java.util.Collections.sort(got);
        assert want.equals(got) : want.size() + " vs " + got.size();
    }

    // Plan 26 Task 2: a grid is used once, and a new frame drops an unused one
    static void rainGridDisarmedAtFrameStart() {
        try {
            Object drawer = new Object();
            assert RainTiles.take(drawer) == null;
            RainTiles.arm(drawer, new int[] {5, 4, -100, -482}, 512, 256, 1920, 1080);
            RainTiles.Cells c = RainTiles.take(drawer);
            assert c != null && c.equals(new RainTiles.Cells(5, 4, -100, -482, 512, 256, 1920, 1080));
            assert RainTiles.take(drawer) == null;                 // used once
            RainTiles.arm(drawer, new int[] {5, 4, 0, 0}, 512, 256, 1920, 1080);
            RainTiles.startFrame(drawer);                          // the frame ended without a draw
            assert RainTiles.take(drawer) == null;
        } finally { RainTiles.cells.clear(); }
    }

    // stock's int-shifted store: square i sets bit (i & 31) of an int, which sign-extends into the long
    static long stockStored(int[] squares) {
        long acc = 0;
        for (int i : squares) acc |= (long) (1 << (i % 8 + (i / 8) * 8));
        return acc;
    }

    // lossy(true mask) is the stored field stock writes: rows 4-7 alias rows 0-3, and bit 31 spreads into 31..63
    static void lossyMatchesStockIntShift() {
        assert Cutaways.lossy(1L << 0) == 1L;
        assert Cutaways.lossy(1L << 32) == 1L;                       // square (0,4) aliases (0,0)
        assert Cutaways.lossy(1L << 31) == 0xFFFFFFFF80000000L;      // square (7,3)
        assert Cutaways.lossy(1L << 63) == 0xFFFFFFFF80000000L;      // square (7,7)
        int[] sq = {0, 32, 31, 63};
        assert Cutaways.lossy((1L << 0) | (1L << 32) | (1L << 31) | (1L << 63)) == stockStored(sq);
        java.util.Random r = new java.util.Random(5);
        for (int n = 0; n < 2000; n++) {
            long t = r.nextLong();
            assert Cutaways.lossy(t) == stockStored(java.util.stream.IntStream.range(0, 64).filter(i -> (t & (1L << i)) != 0).toArray());
        }
    }

    // a hand-written copy of stock's loop over the squares that pass its tests writes the same cells as the replay of their mask
    static void replayMatchesHandWrittenStock() {
        int wx = 2, wy = 3, z = 1, gx1 = 0, gy1 = 0, gx2 = 39, gy2 = 39, w = gx2 - gx1 + 1;
        int[] pass = {0, 9, 32, 45, 31, 63, 39};                    // includes rows 4-7 and square 63
        int[] stock = new int[w * 40]; java.util.Arrays.fill(stock, -32);
        long truth = 0;
        for (int i : pass) {
            int dx = wx * 8 + i % 8 - 3 * z - gx1, dy = wy * 8 + i / 8 - 3 * z - gy1;
            if (dx < 0 || dy < 0 || dx > gx2 - gx1 || dy > gy2 - gy1) continue;
            stock[dx + dy * w] = Math.max(stock[dx + dy * w], z);
            truth |= 1L << i;
        }
        int[] got = new int[w * 40]; java.util.Arrays.fill(got, -32);
        Cutaways.replay(truth, wx, wy, z, gx1, gy1, gx2, gy2, w, got);
        assert java.util.Arrays.equals(stock, got);
        int set = 0; for (int v : got) if (v != -32) set++;
        assert set == pass.length;
        Cutaways.replay(1L, 2, 3, 0, 0, 0, 39, 39, w, got);  // a lower level never lowers a cell
        assert got[(16) + (24) * w] == 0 && got[(16 - 3) + (24 - 3) * w] == 1;
    }

    // stock's cell writes for one box, by hand: returns the true mask of the squares inside it
    static long stockWrites(long squares, int wx, int wy, int z, int gx1, int gy1, int gx2, int gy2, int[] grid) {
        long in = 0;
        for (int i = 0; i < 64; i++) {
            if ((squares & (1L << i)) == 0) continue;
            int dx = wx * 8 + i % 8 - 3 * z - gx1, dy = wy * 8 + i / 8 - 3 * z - gy1;
            if (dx < 0 || dy < 0 || dx > gx2 - gx1 || dy > gy2 - gy1) continue;
            grid[dx + dy * (gx2 - gx1 + 1)] = Math.max(grid[dx + dy * (gx2 - gx1 + 1)], z);
            in |= 1L << i;
        }
        return in;
    }

    // one box-free mask replays under a sliding box exactly as a stock compute would: same cells, same field, same "changed"
    static void replayEqualsRecomputeUnderSlidingBox() {
        java.util.Random r = new java.util.Random(11);
        for (int n = 0; n < 200; n++) {
            long squares = r.nextLong();
            int wx = 2, wy = 3, z = r.nextInt(3), p = r.nextInt(4);
            Cutaways.Fast f = new Cutaways.Fast();
            long[] field = new long[4], stockField = new long[4];
            int gx1 = r.nextInt(30), gy1 = r.nextInt(30);
            // the compute that fills the mask, in some first box
            stockField[p] = Cutaways.lossy(stockWrites(squares, wx, wy, z, gx1, gy1, gx1 + 9, gy1 + 9, new int[100]));
            field[p] = stockField[p];
            Cutaways.endCompute(f, p, squares, wx, wy, field[p]);
            for (int step = 0; step < 12; step++) {
                gx1 += r.nextInt(5) - 2; gy1 += r.nextInt(5) - 2;
                int[] want = new int[100], got = new int[100];
                java.util.Arrays.fill(want, -32); java.util.Arrays.fill(got, -32);
                long now = Cutaways.lossy(stockWrites(squares, wx, wy, z, gx1, gy1, gx1 + 9, gy1 + 9, want));
                boolean changed = now != stockField[p];
                stockField[p] = now;
                Boolean res = Cutaways.replayInto(f, p, wx, wy, z, gx1, gy1, gx1 + 9, gy1 + 9, got, field);
                assert res != null && res == changed : n + "/" + step;
                assert field[p] == now && java.util.Arrays.equals(want, got) : n + "/" + step;
            }
        }
    }

    // the rewrite puts the mask field on the game's ChunkLevelData, verifies, and refuses a second pass or another class
    static void cutawayFieldRewrite() {
        byte[] stock = FastTest.bytes(BakeRewrites.CUT_LEVEL + ".class");
        byte[] out = BakeRewrites.cutawayField(stock, ClassLoader.getSystemClassLoader());
        assert out != null && ZombieMemoTest.verified(out);
        assert java.lang.classfile.ClassFile.of().parse(out).fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$cut"));
        assert BakeRewrites.cutawayField(out, ClassLoader.getSystemClassLoader()) == null;
        assert BakeRewrites.cutawayField(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    // a mask never answers for another player, a stale player, a field someone else wrote (removeFromWorld) or a reused chunk
    static void replayRefusesWhenNotCurrent() {
        Cutaways.Fast f = new Cutaways.Fast();
        long[] field = new long[4];
        int[] grid = new int[40 * 40];
        assert Cutaways.replayInto(f, 1, 0, 0, 0, 0, 0, 39, 39, grid, field) == null;   // never computed
        field[1] = 1L;
        Cutaways.endCompute(f, 1, 1L, 0, 0, 1L);
        assert Cutaways.replayInto(f, 0, 0, 0, 0, 0, 0, 39, 39, grid, field) == null;   // other player
        assert Cutaways.replayInto(f, 1, 4, 0, 0, 0, 0, 39, 39, grid, field) == null;   // other chunk
        field[1] = 0L;
        assert Cutaways.replayInto(f, 1, 0, 0, 0, 0, 0, 39, 39, grid, field) == null;   // field zeroed
        field[1] = 1L;
        assert Cutaways.replayInto(f, 1, 0, 0, 0, 0, 0, 39, 39, grid, field) != null;
        Cutaways.markStale(f, 1);
        assert Cutaways.replayInto(f, 1, 0, 0, 0, 0, 0, 39, 39, grid, field) == null;   // dirty
        Cutaways.endCompute(f, 1, 1L, 0, 0, 1L);
        Cutaways.beginCompute(f, 1);
        assert Cutaways.replayInto(f, 1, 0, 0, 0, 0, 0, 39, 39, grid, field) == null;   // computing
    }

    // a square outside the box (stock's check on x - 3z - gx1 and y - 3z - gy1) writes nothing
    static void replayBoxDecidesSquares() {
        int w = 22; int[] grid = new int[w * 22]; java.util.Arrays.fill(grid, -32);
        Cutaways.replay(1L, 2, 3, 1, 17, 0, 38, 21, w, grid);   // square (16,24) at z=1 maps to x-3-17 = -4: outside
        int set = 0; for (int v : grid) if (v != -32) set++;
        assert set == 0;
    }

    // squares in chunks 0,0,1,2: chunk 0 same flags, chunk 1 north->west, chunk 2 new cut square
    static void changedChunksOnlyWhereFlagsDiffer() {
        boolean[] c = {true, false, false, true};   // reused from an older visit: only the first three count
        Cutaways.changedChunks(4, new int[] {0, 0, 1, 2, 0}, new int[] {1, 2, 1, 0, 1}, new int[] {1, 2, 2, 1, 2}, 3, c);   // the fifth entry is an older visit's
        assert !c[0] && c[1] && c[2];
    }

    // a wall is visited unless it cannot cut: outdoors with nothing to collapse, in a room with no occluding room and no peeking
    static void prefilterKeepsPossibleCuts() {
        assert !Cutaways.mayCut(true, false, false, false);
        assert Cutaways.mayCut(true, true, false, false);
        assert !Cutaways.mayCut(false, false, false, false);
        assert Cutaways.mayCut(false, false, true, false);
        assert Cutaways.mayCut(false, false, false, true);
    }

    static void radiusInChunks() {
        assert Cutaways.inRadius(10, 10, 16, 10, 6) && !Cutaways.inRadius(10, 10, 17, 10, 6) && Cutaways.inRadius(10, 10, 99, 99, 0);
    }

    // the private helpers and fields the rewrite reaches exist in the game jar (needs the game classes on the classpath)
    static void cutawayHandlesResolve() {
        assert Cutaways.resolveHandles();
    }

    // dirt that is only lighting (32) does not count; any other flag on an on-screen level does
    static void occlusionIgnoresLightingOnlyDirt() {
        assert !LightChecks.anyDirtyIgnoringLighting(new long[] {32}, new boolean[] {true}, new boolean[] {true});
        assert LightChecks.anyDirtyIgnoringLighting(new long[] {32 | 2048}, new boolean[] {true}, new boolean[] {true});
        assert !LightChecks.anyDirtyIgnoringLighting(new long[] {2048}, new boolean[] {true}, new boolean[] {false}); // off screen
        assert !LightChecks.anyDirtyIgnoringLighting(new long[] {2048}, new boolean[] {false}, new boolean[] {true}); // clean
    }

    // a square is stamped once per lighting counter: a new counter stamps, the same counter and no counter do not
    static void stampOnlyNewCounter() {
        assert LightChecks.stampClean(5, 6) && !LightChecks.stampClean(6, 6) && !LightChecks.stampClean(5, -1);
        assert !LightChecks.stampClean(-1, 6);   // never had lighting data: stock invalidates the level first, so no stamp
    }

    // an answer is reused for fewer than ttl (ms in the game), then asked again; an unknown switch always misses
    static void switchMemoExpires() {
        LightChecks.resetForTest();
        Object sw = new Object();
        assert LightChecks.switchMemo(sw, 100, 15) == null;
        LightChecks.switchStore(sw, 100, true);
        assert LightChecks.switchMemo(sw, 114, 15) == Boolean.TRUE;
        assert LightChecks.switchMemo(sw, 115, 15) == null;     // 15 frames old: ask again
        assert LightChecks.switchMemo(new Object(), 101, 15) == null;
    }

    static void plan5aKeysOffByDefault() {
        SelfTest.load("enabled=true\n");
        for (String k : new String[] {"occlusionSkipLightingOnly", "lightInfoOncePerFrame", "cutawayInvalidateChanged", "cutawayVisitPrefilter",
                                      "rainSplashesFast", "rainTiles", "weatherMaskIdleSkip", "puddleEarlyZ", "fogEarlyZ"})
            assert !Settings.flag(k) : k;
        assert Settings.flag("cutawayFast");    // on since defaultsRev 3
        for (String k : new String[] {"lightSwitchCheckMs", "gridStackInterval", "roofHideDebounceFrames", "cutawayRadius"})
            assert Settings.num(k) == 0 : k;
    }

    static final String PUD_VERT = "void main(){ gl_Position = ModelViewProjection * vec4(vertex.xy, 0, 1);\n vDepth = aFragDepth; }";

    static void puddleFragDepthRemoved() {
        ShaderEdits.resetForTest(true, false);
        ShaderEdits.edit("media/shaders/puddles_common.vert.glsl", PUD_VERT);
        String src = "void puddlesMain(){ x();\n    gl_FragDepth = vDepth;\n}\nvoid b(){ gl_FragDepth = vDepth; }\n";
        String out = ShaderEdits.edit("media/shaders/puddles_common.frag.glsl", src);
        assert !out.contains("gl_FragDepth") && out.contains("x();") : out;
    }

    static void puddleVertexDepthSet() {
        ShaderEdits.resetForTest(true, false);
        String out = ShaderEdits.edit("media/shaders/puddles_common.vert.glsl", PUD_VERT);
        assert out.indexOf("gl_Position.z = aFragDepth * 2.0 - 1.0;") > out.indexOf("gl_Position =") : out;
        assert out.contains("vDepth = aFragDepth;");
    }

    static void fogEditsPair() {
        ShaderEdits.resetForTest(false, true);
        String vert = "void main(){\n\tgl_Position = ModelViewProjection * vec4(aPosition.xyz, 1);\n\tvDepth = aDepth;\n}";
        String v = ShaderEdits.edit("fog.vert", vert);
        assert v.contains("gl_Position.z = aDepth * 2.0 - 1.0;") : v;
        String f = ShaderEdits.edit("media/shaders/fog.frag", "if (a) { gl_FragDepth = vDepth; return; }\n    gl_FragDepth = vDepth;\n    gl_FragColor = c;");
        assert !f.contains("gl_FragDepth") && f.contains("gl_FragColor = c;") && f.contains("return;") : f;
    }

    static void shaderEditsOffOrOtherFileUntouched() {
        ShaderEdits.resetForTest(false, false);
        String src = "gl_FragDepth = vDepth;";
        assert ShaderEdits.edit("media/shaders/puddles_common.frag.glsl", src).equals(src);
        assert ShaderEdits.edit("media/shaders/puddles_common.vert.glsl", PUD_VERT).equals(PUD_VERT);
        ShaderEdits.resetForTest(true, true);
        assert ShaderEdits.edit("media/shaders/visibilityBlur.frag", src).equals(src) : "viewConeReads off";
        assert ShaderEdits.edit("media/shaders/water_hq.frag", src).equals(src);
        assert ShaderEdits.edit(null, src) == src;
    }

    /** The view cone's shader as the game ships it: the sum of 25 ones is written down, all else stays; another text stays as it is. */
    static void coneReadsGone() throws Exception {
        ShaderEdits.resetForTest(false, false);
        ShaderEdits.cone.on = true;
        try {
            String loops = "    for (int y = -BLUR_RANGE; y <= BLUR_RANGE; y++)\n    {\n        for (int x = -BLUR_RANGE; x <= BLUR_RANGE; x++)\n        {\n"
                + "            vec2 samUV = min((pixel + ivec2(x, y)) * pixelStep, maxUV);\n            vec4 sam = texture2D(tex, samUV, 0.0);\n"
                + "            alpha += sam.a;\n        }\n    }\n";
            String src = "void main()\n{\n    float alpha = 0.0;\n" + loops + "    alpha -= BLUR_SAMPLES * 0.5;\n}\n";
            assert ShaderEdits.edit("media/shaders/visibilityBlur.frag", src).equals(src.replace(loops, "    alpha = BLUR_SAMPLES;\n")) : ShaderEdits.edit("media/shaders/visibilityBlur.frag", src);
            String other = src.replace("sam.a", "sam.r");   // a blur that really reads the texture
            assert ShaderEdits.edit("media/shaders/visibilityBlur.frag", other).equals(other);
            java.nio.file.Path game = java.nio.file.Path.of(String.valueOf(System.getenv("PZ_GAME")), "media/shaders/visibilityBlur.frag");
            if (java.nio.file.Files.exists(game)) assert !ShaderEdits.edit(game.toString(), java.nio.file.Files.readString(game)).contains("sam.a") : "the game's file changed";
            String vert = "void main (void)\n{\n\tvDepth = aDepth - 0.0001;\n\n\tgl_Position = ModelViewProjection * vec4(aPosition, 1.0);\n}\n";
            String frag = "void main()\n{\n    gl_FragDepth = vDepth;\n    gl_FragColor = vec4(d, d, d, 1.0);\n}\n";
            assert ShaderEdits.edit("media/shaders/visPolygon.frag", frag).equals(frag) : "the vertex stage was not seen yet";
            String v = ShaderEdits.edit("media/shaders/visPolygon.vert", vert);
            assert v.indexOf("gl_Position.z = vDepth * 2.0 - 1.0;") > v.indexOf("gl_Position = ") && v.indexOf("gl_Position = ") > v.indexOf("vDepth = aDepth") : v;
            assert ShaderEdits.edit("media/shaders/visPolygon.frag", frag).equals(frag.replace("    gl_FragDepth = vDepth;\n", ""));
        } finally { ShaderEdits.cone.on = false; }
    }

    static void shaderEditUnexpectedTextLeftStock() {
        ShaderEdits.resetForTest(true, false);
        String src = "void main(){}";
        assert ShaderEdits.edit("media/shaders/puddles_common.vert.glsl", src).equals(src);
        ShaderEdits.edit("media/shaders/puddles_common.vert.glsl", PUD_VERT);   // vertex stage ours now
        assert ShaderEdits.edit("media/shaders/puddles_common.frag.glsl", src).equals(src);   // no depth write to remove
    }

    // a fragment stage seen before its vertex stage keeps the depth write: removing it alone would leave the depth wrong
    static void fragmentKeptUntilVertexIsOurs() {
        ShaderEdits.resetForTest(true, true);
        String src = "gl_FragDepth = vDepth;";
        assert ShaderEdits.edit("media/shaders/puddles_common.frag.glsl", src).equals(src);
        assert ShaderEdits.edit("fog.frag", src).equals(src);
    }

    // the buildings-in-front scan runs on the first frame, after interval frames, or when the camera square, facing or dirty flag changes
    static void gridGateRunsOnDirtyOrMove() {
        GridGate.resetForTest();
        assert GridGate.shouldRun(0, 1, 10, 10, 0, 2, false, 8);       // first frame
        assert !GridGate.shouldRun(0, 2, 10, 10, 0, 2, false, 8);
        assert GridGate.shouldRun(0, 3, 11, 10, 0, 2, false, 8);       // camera square moved
        assert GridGate.shouldRun(0, 4, 11, 10, 0, 2, true, 8);        // dirtyRecalcGridStack
        assert GridGate.shouldRun(0, 5, 11, 10, 0, 3, false, 8);       // facing changed
        assert !GridGate.shouldRun(0, 12, 11, 10, 0, 3, false, 8);
        assert GridGate.shouldRun(0, 13, 11, 10, 0, 3, false, 8);      // 8 frames since the last run
        assert GridGate.shouldRun(1, 13, 11, 10, 0, 3, false, 8);      // other player: own state
        assert GridGate.shouldRun(0, 20, 11, 10, 0, 8, false, 8);      // facing 8: the last facing value changed (from 3)
        assert !GridGate.shouldRun(0, 21, 11, 10, 0, 0, false, 8);     // 360° (8) and 0° are the same octant (G2-39)
    }

    // the roof flag flips once a reading has differed from the held value for n frames (time counts frames, not calls)
    static void debounceFlipsAfterN() {
        GridGate.resetForTest();
        assert !GridGate.debounce(0, false, 1, 3, 0f, 0f, false);
        assert !GridGate.debounce(0, true, 2, 3, 0f, 0f, false);       // first differing reading at frame 2
        assert !GridGate.debounce(0, true, 4, 3, 0f, 0f, false);       // 2 frames: not yet
        assert GridGate.debounce(0, true, 5, 3, 0f, 0f, false);        // 3 frames since it first differed: flips
        assert GridGate.debounce(0, true, 6, 3, 0f, 0f, false);
    }

    // a reading that agrees with the held value clears the pending difference, so a short flicker never flips the flag
    static void debounceIgnoresShortFlicker() {
        GridGate.resetForTest();
        GridGate.debounce(0, false, 1, 3, 0f, 0f, false);
        GridGate.debounce(0, true, 2, 3, 0f, 0f, false);
        assert !GridGate.debounce(0, false, 3, 3, 0f, 0f, false);      // agreement clears it
        assert !GridGate.debounce(0, true, 4, 3, 0f, 0f, false);       // starts again from frame 4
        assert !GridGate.debounce(0, true, 6, 3, 0f, 0f, false);
        assert GridGate.debounce(0, true, 7, 3, 0f, 0f, false);
    }

    // skipped frames make no call, so one real scan after 8 skipped frames is a first difference, not 8 readings
    static void debounceSparseScansUseFrames() {
        GridGate.resetForTest();
        GridGate.debounce(0, false, 0, 8, 0f, 0f, false);
        assert !GridGate.debounce(0, true, 8, 8, 0f, 0f, false);       // one real scan after 8 skipped frames: first differ, no flip
        assert GridGate.debounce(0, true, 16, 8, 0f, 0f, false);       // still differs 8 frames later: flips
    }

    // split screen: one player's agreeing readings never reset the other's pending flip
    static void debouncePerPlayer() {
        GridGate.resetForTest();
        for (int f = 1; f <= 5; f++) {
            assert !GridGate.debounce(0, false, f, 3, 0f, 0f, false);
            boolean b = GridGate.debounce(1, true, f, 3, 9f, 9f, false);
            assert b == (f >= 4) : f;
        }
        assert !GridGate.held(0) && GridGate.held(1);
    }

    // spatial: jitter within 0.6 tiles of the last agreeing point waits for the frames; a real crossing flips at 0.6 tiles
    static void debounceSpatial() {
        GridGate.resetForTest();
        GridGate.debounce(0, false, 1, 100, 10.9f, 5f, true);
        for (int f = 2; f < 40; f += 2) {                                    // doorway jitter across x = 11
            assert !GridGate.debounce(0, true, f, 100, 11.2f, 5f, true);
            assert !GridGate.debounce(0, false, f + 1, 100, 10.8f, 5f, true);
        }
        assert !GridGate.debounce(0, true, 41, 100, 11.3f, 5f, true);       // 0.5 from 10.8
        assert GridGate.debounce(0, true, 42, 100, 11.45f, 5f, true);       // 0.65: flips, one frame after
        assert GridGate.debounce(0, false, 43, 100, 11.2f, 5f, true);       // the anchor moved with the flip
        assert !GridGate.debounce(0, false, 44, 100, 10.7f, 5f, true);      // 0.75 back: shows again
        // a reading that changes while the player stands still flips by frames, as without the rule
        assert !GridGate.debounce(0, true, 50, 4, 10.7f, 5f, true);
        assert !GridGate.debounce(0, true, 53, 4, 10.7f, 5f, true);
        assert GridGate.debounce(0, true, 54, 4, 10.7f, 5f, true);
    }

    // a skipped scan leaves the cell flag at this player's own held value, not the other player's
    static void skippedScanKeepsOwnFlag() {
        GridGate.resetForTest();
        GridGate.debounce(0, true, 1, 0, 0f, 0f, false);
        GridGate.debounce(0, true, 2, 0, 0f, 0f, false);
        GridGate.debounce(1, false, 2, 0, 0f, 0f, false);
        assert GridGate.held(0) && !GridGate.held(1);
    }

    // a throw in the visit's work restores the sets to their saved contents and the throw still reaches the caller
    static void restoreOnFailureKeepsSets() {
        java.util.HashSet<Object> north = new java.util.HashSet<>(java.util.List.of("a"));
        java.util.HashSet<Object> west = new java.util.HashSet<>(java.util.List.of("b"));
        java.util.ArrayList<Object> snapN = new java.util.ArrayList<>(north), snapW = new java.util.ArrayList<>(west);
        boolean threw = false;
        try {
            Cutaways.withRestore(() -> { north.clear(); west.clear(); throw new IllegalStateException("boom"); },
                                 () -> { Cutaways.restore(north, snapN); Cutaways.restore(west, snapW); });
        } catch (IllegalStateException e) {
            threw = true;
        } catch (Throwable t) {
            throw new AssertionError(t);
        }
        assert threw;
        assert north.equals(java.util.Set.of("a")) && west.equals(java.util.Set.of("b"));
        // a clean run leaves the work's changes alone
        north.clear();
        try {
            Cutaways.withRestore(() -> north.add("c"), () -> { throw new AssertionError("restore must not run"); });
        } catch (Throwable t) {
            throw new AssertionError(t);
        }
        assert north.equals(java.util.Set.of("c"));
    }

    // Task 5 (rainSplashesFast, weatherMaskIdleSkip)
    static void splashIdleRateMatches() {
        java.util.SplittableRandom r = new java.util.SplittableRandom(7);
        long triggered = 0, idle = 0;
        for (int f = 0; f < 20000; f++) {
            float[] frame = new float[64]; java.util.Arrays.fill(frame, -1f);
            byte[] flags = new byte[64];
            Weather.updateSplashes(frame, flags, 50, 0.08f, r::nextDouble);
            for (float v : frame) { idle++; if (v == 0f) triggered++; }
        }
        double rate = triggered / (double) idle;
        assert Math.abs(rate - 1.0 / 50) < 0.00025 : rate;
    }

    // n <= 1 (and n = 0 or negative): every idle square triggers, and the generator is never called
    static void splashEveryIdleWhenNAtMostOne() {
        for (int n : new int[] {1, 0, -5}) {
            float[] frame = new float[64]; java.util.Arrays.fill(frame, -1f); frame[9] = 0.3f;
            byte[] flags = new byte[64];
            int[] calls = {0};
            Weather.updateSplashes(frame, flags, n, 0.08f, () -> { calls[0]++; return 0.5; });
            assert calls[0] == 0 : n;
            for (int k = 0; k < 64; k++) {
                if (k == 9) assert Math.abs(frame[k] - 0.38f) < 1e-6 : n;   // active square advances, not triggered
                else { assert frame[k] == 0f : n + " " + k; assert flags[k] == 2 : n + " " + k; }
            }
        }
    }

    // a trigger sets flags |= 2 and keeps the other bits; squares that do not trigger keep their flags
    static void splashTriggerSetsFlagBit() {
        float[] frame = new float[64]; java.util.Arrays.fill(frame, -1f); frame[5] = 0.1f;
        byte[] flags = new byte[64]; java.util.Arrays.fill(flags, (byte) 1);
        Weather.updateSplashes(frame, flags, 1, 0.08f, () -> 0.5);
        assert flags[0] == 3 && flags[63] == 3;          // triggered: bit 1 added, bit 0 kept
        assert flags[5] == 1;                             // active: flags untouched
        float[] none = new float[64]; java.util.Arrays.fill(none, 0.2f);
        byte[] f2 = new byte[64]; java.util.Arrays.fill(f2, (byte) 1);
        Weather.updateSplashes(none, f2, 1, 0.08f, () -> 0.5);
        for (byte b : f2) assert b == 1;                  // no idle square: nothing set
    }

    // the SplittableRandom overload draws in the same order as the DoubleSupplier overload
    static void splashOverloadsAgree() {
        float[] a = new float[64], b = new float[64];
        java.util.Arrays.fill(a, -1f); java.util.Arrays.fill(b, -1f);
        byte[] fa = new byte[64], fb = new byte[64];
        java.util.SplittableRandom r1 = new java.util.SplittableRandom(3), r2 = new java.util.SplittableRandom(3);
        java.util.function.DoubleSupplier ds = r2::nextDouble;
        for (int f = 0; f < 50; f++) {
            Weather.updateSplashes(a, fa, 7, 0.08f, r1);
            Weather.updateSplashes(b, fb, 7, 0.08f, ds);
            assert java.util.Arrays.equals(a, b) && java.util.Arrays.equals(fa, fb) : f;
        }
    }

    // skipCount: 0 at u = 0, clamped to Integer.MAX_VALUE at u = 1 (never negative), finite for n = Integer.MAX_VALUE
    static void skipCountClamps() {
        double logQ = Math.log1p(-1.0 / 50);
        assert Weather.skipCount(1 / logQ, 0.0) == 0;
        assert Weather.skipCount(1 / logQ, 1.0) == Integer.MAX_VALUE;
        int near = Weather.skipCount(1 / logQ, 0.999999999999);
        assert near >= 0 && near < Integer.MAX_VALUE;
        double logHuge = Math.log1p(-1.0 / Integer.MAX_VALUE);
        assert Double.isFinite(logHuge) && logHuge < 0;
        int big = Weather.skipCount(1 / logHuge, 0.5);
        assert big > 0 && big < Integer.MAX_VALUE : big;
        assert Weather.skipCount(1 / logHuge, 0.999999) >= 0;
        assert Weather.skipCount(1 / logHuge, 1.0) == Integer.MAX_VALUE;
    }

    static void splashActiveAdvancesAndResets() {
        float[] frame = new float[64]; java.util.Arrays.fill(frame, -1f); frame[3] = 0.95f; frame[4] = 0.5f;
        Weather.updateSplashes(frame, new byte[64], Integer.MAX_VALUE, 0.08f, () -> 0.999);
        assert frame[3] == -1f && Math.abs(frame[4] - 0.58f) < 1e-6;
    }

    static void splashResetOnStop() {
        // covered by the hook: not raining → stock fill with -1 (asserted on the helper Weather.stopSplashes(float[]))
        float[] frame = {0.2f, -1f, 0.7f};
        Weather.stopSplashes(frame);
        assert frame[0] == -1f && frame[2] == -1f;
    }

    // precipitation draws only while its option is 2 or lower (IsoWeatherFX.render: option > 2 skips rain and snow)
    static void maskIdleOnlyWithoutWeather() {
        assert Weather.maskIdle(false, false, 1, false);
        assert Weather.maskIdle(false, false, 3, true);          // option 3: render() skips precipitation
        assert Weather.maskIdle(false, false, 9, true);
        assert !Weather.maskIdle(false, false, 2, true);         // option 2 still draws
        assert !Weather.maskIdle(false, false, 0, true);
        assert !Weather.maskIdle(true, false, 3, false);
        assert !Weather.maskIdle(false, true, 3, false);
    }

    /** The squares behind the mask are looked up only while the game marks the mask as due; a mark that comes without weather is not lost. */
    static void maskScanOnlyWhenDue() throws Exception {
        var masks = (zombie.iso.weather.fx.WeatherFxMask.PlayerFxMask[]) Game.peek(zombie.iso.weather.fx.WeatherFxMask.class, "playerMasks", null);
        int player = (int) Game.peek(zombie.iso.weather.fx.WeatherFxMask.class, "curPlayerIndex", null);
        var was = masks[player];
        var mask = new zombie.iso.weather.fx.WeatherFxMask.PlayerFxMask();
        boolean on = WorldPatches.maskGuard.on;
        try {
            masks[player] = mask;
            WorldPatches.maskGuard.on = true;
            assert !WorldPatches.onMaskScan() : "nothing bound: the scan runs";
            Weather.bindMask();
            assert WorldPatches.onMaskScan() : "not due: skipped";
            Game.poke(mask.getClass(), "requiresUpdate", mask, true);
            assert !WorldPatches.onMaskScan() : "due: runs";

            var here = ModScanTest.unsafe().allocateInstance(zombie.iso.IsoGridSquare.class);
            Game.poke(mask.getClass(), "plrSquare", mask, here);
            assert Weather.maskSkip(true, player) : "no weather: not drawn, a door just emptied the mask";
            Game.poke(mask.getClass(), "requiresUpdate", mask, false);
            assert Weather.maskSkip(true, player);
            assert Game.peek(mask.getClass(), "plrSquare", mask) == here : "no weather yet: nothing to ask for";
            assert !Weather.maskSkip(false, player) : "rain starts";
            assert Game.peek(mask.getClass(), "plrSquare", mask) == null : "the next initMask fills the mask again";
            Game.poke(mask.getClass(), "plrSquare", mask, here);
            assert !Weather.maskSkip(false, player);
            assert Game.peek(mask.getClass(), "plrSquare", mask) == here : "asked for once";
        } finally { masks[player] = was; WorldPatches.maskGuard.on = on; }
    }

    /** What scanDue relies on: addMaskLocation asks requiresUpdate before it writes, and scanForTiles itself writes the view's bounds only. */
    static void maskScanShape() {
        var m = java.lang.classfile.ClassFile.of().parse(FastTest.bytes("zombie/iso/weather/fx/WeatherFxMask.class"));
        boolean asked = false;
        for (var e : m.methods().stream().filter(x -> x.methodName().equalsString("addMaskLocation")).findFirst().get().code().get()) {
            if (!(e instanceof java.lang.classfile.instruction.FieldInstruction f)) { assert asked || !(e instanceof java.lang.classfile.instruction.InvokeInstruction) : "a call before the check: " + e; continue; }
            if (f.name().equalsString("requiresUpdate")) { asked = true; break; }
            assert f.opcode() == java.lang.classfile.Opcode.GETSTATIC : "a write before the check: " + f;
        }
        assert asked;
        var written = new java.util.TreeSet<String>();
        for (var e : m.methods().stream().filter(x -> x.methodName().equalsString("scanForTiles")).findFirst().get().code().get())
            if (e instanceof java.lang.classfile.instruction.FieldInstruction f && (f.opcode() == java.lang.classfile.Opcode.PUTSTATIC || f.opcode() == java.lang.classfile.Opcode.PUTFIELD))
                written.add(f.name().stringValue());
        assert written.equals(java.util.Set.of("rasterizeChunkMap", "rasterizeZ")) : written;
    }

    // doorToggleNpeGuard: only the isLocalPlayer() on null player NPE matches (message carries the woven local name)
    static void doorToggleNpe() {
        assert WorldPatches.isToggleNpe(new NullPointerException(
            "Cannot invoke \"zombie.characters.IsoGameCharacter.isLocalPlayer()\" because \"<localN>\" is null"));
        assert !WorldPatches.isToggleNpe(new NullPointerException("because something is null"));
        assert !WorldPatches.isToggleNpe(new IllegalStateException("isLocalPlayer() because x is null"));
        assert !WorldPatches.isToggleNpe(null);
    }
}
