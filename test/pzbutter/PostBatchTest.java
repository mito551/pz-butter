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
        hazardRule();
        batch();
        rewriteShape();
        System.out.println("PostBatchTest ok");
    }

    static void hazardRule() {
        PostBatch.hazard();   // outside a task: nothing
        assert PostBatch.tempo() != null && PostBatch.tempo() == PostBatch.tempo() : "one scratch vector per thread";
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
        assert PostRewrites.move(out, cl) == null : "not twice";
        assert PostRewrites.move(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null : "only IsoMovingObject";
    }
}
