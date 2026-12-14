package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;

/** K8 postupdateParallel: the hazard rule, the batch outcomes, the unconsumed restore, and the IsoMovingObject rewrite. */
final class PostBatchTest {
    private PostBatchTest() {}

    /** Zombie i is an int[]{i, value}: the body adds 10 to value; i%5==1 bails after writing, i%5==2 throws, i%5==3 is dev-different. */
    static final class Fake implements PostBatch.Access {
        int[][][] bank = new int[2][][];
        int restores;
        @Override public boolean eligible(Object z) { return true; }
        @Override public void ensure(int n) { for (int k = 0; k < 2; k++) if (bank[k] == null || bank[k].length < n) bank[k] = new int[Math.max(n, 64)][1]; }
        @Override public void save(Object z, int b, int s) { bank[b][s][0] = ((int[]) z)[1]; }
        @Override public void restore(Object z, int b, int s) { ((int[]) z)[1] = bank[b][s][0]; synchronized (this) { restores++; } }
        @Override public boolean same(Object z, int b, int s) { return ((int[]) z)[1] == bank[b][s][0]; }
        @Override public void move(Object z) {
            int[] e = (int[]) z;
            e[1] += 10;
            if (e[0] % 5 == 1) PostBatch.hazard();
            if (e[0] % 5 == 2) throw new IllegalStateException("boom");
        }
    }

    static void run() throws Exception {
        bailsSayWhere();
        hazardRule();
        batch();
        rewriteShape();
        sameSquareIsNoHazard();
        collisionIsShared();
        collisionRewrites();
        savedFieldsCoverWrites();
        System.out.println("PostBatchTest ok");
    }

    static void hazardRule() {
        PostBatch.hazard();   // outside a task: nothing
        assert PostBatch.tempo() != null && PostBatch.tempo() == PostBatch.tempo() : "one scratch vector outside a task (the stock static, or the thread's own when it is missing)";
    }

    static void batch() throws Exception {
        LuaGate.resetForTest(); LuaGate.guard.on = true; LuaGate.claim();
        FrameBatch.start(4);
        boolean wasDev = PostBatch.dev;
        try {
            PostBatch.dev = false;
            Fake f = new Fake();
            PostBatch.access = f;
            int n = 100;
            int[][] zs = new int[n][];
            Object[] arr = new Object[n];
            for (int i = 0; i < n; i++) { zs[i] = new int[] {i, 100}; arr[i] = zs[i]; }
            PostBatch.prepareForTest(n);
            System.arraycopy(arr, 0, PostBatch.zsForTest(), 0, n);
            PostBatch.run(f, n);
            for (int i = 0; i < n; i++) {
                int want = i % 5 == 1 || i % 5 == 2 ? 100 : 110;   // a bail or a throw puts the start state back
                assert zs[i][1] == want : "zombie " + i + ": " + zs[i][1];
            }
            // a turn: done zombies are skipped, the rest run stock
            boolean main = Threads.main();
            assert PostBatch.onMove(zs[0]) == main : "a done zombie's body is skipped on the game thread only";
            assert !PostBatch.onMove(zs[0]) : "a body is skipped once";
            assert !PostBatch.onMove(zs[1]) : "a bailed zombie runs stock";
            long skipped0 = PostBatch.skipped;
            // unconsumed done zombies go back to the start state at the end of the bucket
            PostBatch.activeForTest(true);
            PostBatch.finish();
            for (int i = 0; i < n; i++) assert zs[i][1] == (i == 0 && main ? 110 : 100) : "an unconsumed move is undone, a consumed one stays: " + i + " " + zs[i][1];
            assert PostBatch.done == 60 && PostBatch.bailed == 20 && PostBatch.failed == 20 : PostBatch.status();
        } finally { PostBatch.access = null; PostBatch.dev = wasDev; FrameBatch.stopForTest(); LuaGate.resetForTest(); }
    }

    static void rewriteShape() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] in = FastTest.bytes("zombie/iso/IsoMovingObject.class");
        byte[] out = PostRewrites.move(in, cl);
        assert out != null && ZombieMemoTest.verified(out) : "rewritten and verifies";
        int tempoMove = 0, hazMove = 0, hazCollide = 0, hazHit = 0, hazEnsure = 0, tempoCalls = 0, tempoOrig = 0, origHaz = 0;
        for (var m : ClassFile.of().parse(out).methods()) {
            String n = m.methodName().stringValue();
            if (m.code().isEmpty()) continue;
            for (var e : m.code().get().elementList()) {
                boolean haz = e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/PostBatch") && i.name().equalsString("hazard");
                boolean getTempo = e instanceof FieldInstruction f && f.name().equalsString("tempo") && f.opcode() == java.lang.classfile.Opcode.GETSTATIC;
                boolean callTempo = e instanceof InvokeInstruction i2 && i2.owner().asInternalName().equals("pzbutter/PostBatch") && i2.name().equalsString("tempo");
                if (n.equals("pzb$move")) { if (haz) hazMove++; if (getTempo) tempoMove++; if (callTempo) tempoCalls++; }
                else if (n.equals("postupdate") && m.methodType().equalsString("()V")) { if (haz) origHaz++; if (getTempo) tempoOrig++; }
                else if (n.equals("DoCollide") && m.methodType().equalsString("(I)Z") && haz) hazCollide++;
                else if (n.equals("checkHitWall") && haz) hazHit++;
                else if (n.equals("ensureOnTile") && haz) hazEnsure++;
            }
        }
        assert tempoMove == 0 && tempoCalls >= 3 : "the copy reads the per-thread vector: " + tempoMove + " " + tempoCalls;
        assert tempoOrig >= 3 && origHaz == 0 : "the stock postupdate is untouched: " + tempoOrig + " " + origHaz;
        assert hazMove >= 4 && hazCollide >= 4 && hazHit >= 1 && hazEnsure >= 1 : hazMove + " " + hazCollide + " " + hazHit + " " + hazEnsure;
        for (var m : ClassFile.of().parse(out).methods())
            if (m.methodName().equalsString("getFeelerTile") && m.code().isPresent())
                for (var e : m.code().get().elementList())
                    assert !(e instanceof FieldInstruction f && f.name().equalsString("tempo") && f.opcode() == java.lang.classfile.Opcode.GETSTATIC) : "getFeelerTile reads the scratch vector through PostBatch.tempo";
        int cellWrites = 0, guarded = 0;
        for (var m : ClassFile.of().parse(out).methods()) {
            if (!m.methodName().equalsString("DoCollide") || m.code().isEmpty()) continue;
            boolean prevHazard = false;
            for (var e : m.code().get().elementList()) {
                if (e instanceof FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.PUTFIELD && f.name().equalsString("lightUpdateCount")) { cellWrites++; if (prevHazard) guarded++; }
                if (e instanceof java.lang.classfile.instruction.LineNumber || e instanceof java.lang.classfile.instruction.LabelTarget) continue;
                prevHazard = e instanceof InvokeInstruction i && i.name().equalsString("hazard");
            }
        }
        assert cellWrites == guarded : "(42.23 has none: the field is gone) every write of the cell's lightUpdateCount in DoCollide follows a hazard call: " + cellWrites + " " + guarded;
        assert PostRewrites.move(out, cl) == null : "not twice";
        assert PostRewrites.move(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null : "only IsoMovingObject";
    }

    /**
     * The field list the batch saves and restores must cover every field the movement body can write (a field missing here would
     * survive a bail-out and be invisible to devPostupdateCheck, which compares the same list). Starts at postupdate()V of the real
     * class, follows every call into IsoMovingObject's own methods (and the setters of IsoObject it reaches), and collects the
     * PUTFIELD targets of IsoMovingObject and IsoObject.
     */
    static void savedFieldsCoverWrites() {
        // the zombie's overrides count too (IsoZombie.slideHeadAwayFromWalls), and the character class its callees
        String[] classes = {"zombie/iso/IsoMovingObject", "zombie/characters/IsoZombie", "zombie/characters/IsoGameCharacter"};
        java.util.Map<String, java.lang.classfile.MethodModel> methods = new java.util.HashMap<>();
        for (String c : classes)
            for (var m : ClassFile.of().parse(FastTest.bytes(c + ".class")).methods()) methods.put(c + "." + m.methodName().stringValue() + m.methodType().stringValue(), m);
        java.util.Set<String> seen = new java.util.HashSet<>(), writes = new java.util.TreeSet<>();
        java.util.Map<String, String> via = new java.util.HashMap<>(), writer = new java.util.HashMap<>();
        java.util.Set<String> foreign = new java.util.TreeSet<>();
        java.util.ArrayDeque<String> todo = new java.util.ArrayDeque<>();
        todo.add("zombie/iso/IsoMovingObject.postupdate()V");
        todo.add("zombie/characters/IsoZombie.slideHeadAwayFromWalls(Z)V");
        java.util.Set<String> fieldOwners = java.util.Set.of("zombie/iso/IsoMovingObject", "zombie/iso/IsoObject", "zombie/characters/IsoZombie", "zombie/characters/IsoGameCharacter");
        while (!todo.isEmpty()) {
            String k = todo.poll();
            if (!seen.add(k)) continue;
            var m = methods.get(k);
            if (m == null || m.code().isEmpty()) continue;
            for (var e : m.code().get().elementList()) {
                if (e instanceof FieldInstruction g && (g.opcode() == java.lang.classfile.Opcode.PUTSTATIC || g.opcode() == java.lang.classfile.Opcode.PUTFIELD) && !fieldOwners.contains(g.owner().asInternalName()))
                    foreign.add(g.owner().asInternalName() + "." + g.name().stringValue() + " in " + k);
                if (e instanceof FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.PUTFIELD && fieldOwners.contains(f.owner().asInternalName()))
                    { writes.add(f.owner().asInternalName() + "." + f.name().stringValue()); writer.put(f.owner().asInternalName() + "." + f.name().stringValue(), k); }
                else if (e instanceof InvokeInstruction i && java.util.Arrays.asList(classes).contains(i.owner().asInternalName()) && !PostRewrites.HAZARDS.contains(i.name().stringValue())) {
                    String o = i.owner().asInternalName(), n = i.name().stringValue() + i.type().stringValue();
                    todo.add(o + "." + n); via.putIfAbsent(o + "." + n, k);
                    // a virtual call on this may land in the zombie's override
                    if (o.equals("zombie/iso/IsoMovingObject")) { todo.add("zombie/characters/IsoZombie." + n); via.putIfAbsent("zombie/characters/IsoZombie." + n, k); }
                }
            }
        }
        java.util.Set<String> saved = new java.util.HashSet<>();
        for (String[] a2 : new String[][] {PostBatch.Real.F, PostBatch.Real.B, PostBatch.Real.O}) for (String f : a2) saved.add(f);
        saved.add("timeSinceZombieAttack");
        java.util.Set<String> missing = new java.util.TreeSet<>();
        for (String w : writes) if (!saved.contains(w.substring(w.indexOf('.') + 1)) ) missing.add(w);
        StringBuilder why = new StringBuilder();
        // getAnimationPlayer() creates the animation player when it is null; the batch only takes zombies that already have one (Access.eligible)
        missing.remove("zombie/characters/IsoGameCharacter.animPlayer");
        for (String w : missing) { String at = writer.get(w); why.append(w).append(" written by ").append(at); while ((at = via.get(at)) != null) why.append(" <- ").append(at); }
        // handled by the rewrite (rewriteShape checks both): a hazard call before the cell counter write, the scratch vector through PostBatch.tempo()
        foreign.removeIf(w -> w.startsWith("zombie/iso/IsoCell.lightUpdateCount in zombie/iso/IsoMovingObject.DoCollide")
            || w.startsWith("zombie/iso/Vector2.x in zombie/iso/IsoMovingObject.getFeelerTile") || w.startsWith("zombie/iso/Vector2.y in zombie/iso/IsoMovingObject.getFeelerTile"));
        assert foreign.isEmpty() : "the movement body writes fields of other classes (shared state?): " + foreign;
        assert missing.isEmpty() : "fields the movement body writes that the batch does not save: " + why;
    }

    /** In game the two worker features bailed 98 % and 100 % of zombies with nothing in the log to say why. */
    private static void bailsSayWhere() {
        PostBatch.resetWhyForTest();
        PostBatch.hazard();   // outside a task: no bail, nothing counted
        PostBatch.enterTask();
        try {
            for (int i = 0; i < 3; i++) hazardHere();
            PostBatch.note("callback bsomething");
        } finally { PostBatch.leaveTask(); }
        String why = PostBatch.why();
        assert why.startsWith("bailed because: PostBatchTest.hazardHere:") && why.contains(" x3") && why.contains("callback bsomething x1") : why;
        PostBatch.resetWhyForTest();
        assert PostBatch.why().isEmpty();
    }

    private static Object blank(Class<?> c) throws Exception {
        var field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return field.get(null).getClass().getMethod("allocateInstance", Class.class).invoke(field.get(null), c);
    }

    /** setMovingSquare runs on every update; on the same, already listed square it changes nothing. */
    static void sameSquareIsNoHazard() throws Exception {
        var z = (zombie.characters.IsoZombie) blank(zombie.characters.IsoZombie.class);
        var here = (zombie.iso.IsoGridSquare) blank(zombie.iso.IsoGridSquare.class);
        var there = (zombie.iso.IsoGridSquare) blank(zombie.iso.IsoGridSquare.class);
        var list = zombie.iso.IsoGridSquare.class.getDeclaredField("movingObjects");
        list.setAccessible(true);
        var objects = new java.util.ArrayList<zombie.iso.IsoMovingObject>();
        list.set(here, objects);
        var movingSq = zombie.iso.IsoMovingObject.class.getDeclaredField("movingSq");
        movingSq.setAccessible(true);
        movingSq.set(z, here);
        objects.add(z);
        PostBatch.enterTask();
        try {
            PostBatch.setMovingSquare(z, here);   // no change: the task goes on
            for (var to : new zombie.iso.IsoGridSquare[] {there, null})
                try { PostBatch.setMovingSquare(z, to); throw new AssertionError("a move between squares must bail"); }
                catch (RuntimeException e) { assert e == PostBatch.BAIL; }
            objects.clear();
            try { PostBatch.setMovingSquare(z, here); throw new AssertionError("adding to the square's list must bail"); }
            catch (RuntimeException e) { assert e == PostBatch.BAIL; }
            assert objects.isEmpty() && movingSq.get(z) == here : "nothing was written";
        } finally { PostBatch.leaveTask(); }
    }

    /** The collision result goes into a vector argument: one per thread, not the game's shared one. */
    static void collisionIsShared() throws Exception {
        var mine = PostBatch.collideOut();
        var other = new Object[1];
        Thread t = new Thread(() -> other[0] = PostBatch.collideOut());
        t.start();
        t.join();
        assert mine != null && mine == PostBatch.collideOut() && other[0] != mine : "one result vector per thread";
    }

    static void collisionRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] map = PipeRewrites.collisionLock(FastTest.bytes(PipeRewrites.MAP2 + ".class"), cl);
        assert map != null && ZombieMemoTest.verified(map) : "locked and verifies";
        int locked = 0;
        for (var m : ClassFile.of().parse(map).methods())
            if (m.methodName().equalsString("resolveCollision") && (m.flags().flagsMask() & ClassFile.ACC_SYNCHRONIZED) != 0) locked++;
        assert locked == 2 : "both public ways into the one shared checker: " + locked;
        byte[] lines = PipeRewrites.lineCheckLock(map, cl);
        assert lines != null && ZombieMemoTest.verified(lines) : "composes with the entityUpdateParallel locks";

        byte[] out = PostRewrites.collisionHazards(FastTest.bytes(PostRewrites.CWO + ".class"), cl);
        assert out != null && ZombieMemoTest.verified(out) : "hazards in and verifies";
        int polys = 0;
        for (var m : ClassFile.of().parse(out).methods()) {
            if (m.code().isEmpty()) continue;
            boolean hazard = false;
            for (var e : m.code().get().elementList()) {
                if (!(e instanceof InvokeInstruction i)) continue;
                if (i.name().equalsString("getPolyPlusRadius")) { polys++; assert hazard : "a vehicle's outline is rebuilt on first read: " + m.methodName().stringValue(); }
                hazard = i.name().equalsString("hazard");
            }
        }
        assert polys > 0 : "the checker reads vehicle outlines";
        assert PostRewrites.collisionHazards(FastTest.bytes("zombie/GameWindow.class"), cl) == null : "another class";

        byte[] moved = PostRewrites.move(FastTest.bytes("zombie/iso/IsoMovingObject.class"), cl);
        for (var m : ClassFile.of().parse(moved).methods()) {
            if (!m.methodName().equalsString(PostRewrites.MOVE)) continue;
            int vectors = 0, squares = 0;
            boolean hazard = false;
            for (var e : m.code().orElseThrow().elementList()) {
                assert !(e instanceof FieldInstruction f && f.name().equalsString("vector2f")) : "the copy uses the shared result vector";
                if (!(e instanceof InvokeInstruction i)) continue;
                if (i.name().equalsString("collideOut")) vectors++;
                if (i.owner().asInternalName().equals("pzbutter/PostBatch") && i.name().equalsString("setMovingSquare")) squares++;
                assert !i.owner().asInternalName().equals("zombie/iso/IsoMovingObject") || !i.name().equalsString("setMovingSquare") : "unconditional move";
                if (i.name().equalsString("resolveCollision")) assert !hazard : "the locked collision call is no hazard";
                hazard = i.name().equalsString("hazard");
            }
            assert vectors >= 1 && squares >= 1 : vectors + " " + squares;
        }
    }

    private static void hazardHere() {
        try { PostBatch.hazard(); throw new AssertionError("no bail"); }
        catch (RuntimeException e) { assert e == PostBatch.BAIL; }
    }
}
