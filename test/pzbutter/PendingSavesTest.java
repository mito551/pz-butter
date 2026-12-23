package pzbutter;

/** pendingSaveIndex: counts per chunk, never below what is queued; the task classes say where their chunk is. */
public final class PendingSavesTest {
    private PendingSavesTest() {}

    public static final class Task { public int wx() { return -3; } public int wy() { return 7; } }

    public static void run() throws Exception {
        boolean was = PendingSaves.guard.on;
        PendingSaves.guard.on = true;
        PendingSaves.reset();
        try {
            assert PendingSaves.none(-3, 7) && PendingSaves.skip(-3, 7) : "nothing queued";
            PendingSaves.add(-3, 7);
            PendingSaves.add(-3, 7);
            assert !PendingSaves.skip(-3, 7) && PendingSaves.skip(7, -3) && PendingSaves.skip(-3, 8) : "this chunk only";
            PendingSaves.release(new Task());
            assert !PendingSaves.skip(-3, 7) : "one of two is done";
            PendingSaves.release(new Task());
            assert PendingSaves.skip(-3, 7) : "both are done";
            PendingSaves.release(new Task());
            PendingSaves.add(-3, 7);
            assert !PendingSaves.skip(-3, 7) : "one release too many does not hide the next save";
            for (String c : new String[] {"SaveUnloadedTask", "SaveLoadedTask"}) {
                Class<?> k = Class.forName("zombie.network.ServerChunkLoader$" + c, false, PendingSavesTest.class.getClassLoader());
                assert k.getMethod("wx").getReturnType() == int.class && k.getMethod("wy").getReturnType() == int.class && k.getMethod("release") != null : c;
            }
        } finally { PendingSaves.reset(); PendingSaves.guard.on = was; }
    }
}
