package pzbutter;

import java.util.Arrays;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.LosUtil.TestResults;

/** lightVisionOnce (SPEC 1118): {@code LightingJNI.updateChunk} asks each square {@code testVisionAdjacent} for its 8 neighbours, and each diagonal
 * answer asks up to six plain ones again, of this square and of the neighbour: up to 28 plain questions a square where 8 have different answers.
 * Nothing {@code updateChunk} does changes the squares or their special objects, so an answer holds until it returns. The plain answers of one level
 * (no height difference, doors counted) are kept by place in the chunk; everything else is asked once anyway and goes to the game. */
@Uses({"lighting"})
@On(Threads.Kind.ANY)
public final class LightingPatches {

    public static final Guard guard = Guard.auto("lightVisionOnce");

    /** The chunk and one square around it. */
    private static final int SIDE = 10, LAST = SIDE - 1;
    private static final TestResults[] ANSWERS = TestResults.values();
    /** Per square 4 bits for each of the nine directions: the answer + 1, 0 = not asked yet. */
    private static final long[] kept = new long[SIDE * SIDE];
    /** The thread inside updateChunk, or null. Any other thread finds that it is not the one, however old the value it reads. */
    private static Thread owner;
    private static int x0, y0, level;

    @Guarded("guard")
    public static void windowBegin(int wx, int wy) {
        if (!guard.on || owner != null) return;   // a second thread asks the game
        Arrays.fill(kept, 0L);
        x0 = wx * 8 - 1;
        y0 = wy * 8 - 1;
        level = Integer.MIN_VALUE;
        owner = Thread.currentThread();
    }

    @Guarded("guard")
    public static void windowEnd() { if (owner == Thread.currentThread()) owner = null; }

    /** The place of a plain question on this chunk's current level, or -1. */
    private static int place(IsoGridSquare s, int dx, int dy, int dz, boolean corners, boolean ignoreDoors) {
        if (dz != 0 || ignoreDoors || corners && dx != 0 && dy != 0 || (dx + 1 | 1 - dx | dy + 1 | 1 - dy) < 0) return -1;
        int x = s.x - x0, y = s.y - y0;
        if ((x | y | LAST - x | LAST - y) < 0) return -1;
        if (s.z != level) { Arrays.fill(kept, 0L); level = s.z; }
        return y * SIDE + x;
    }

    private static int shift(int dx, int dy) { return (dy * 3 + dx + 4) * 4; }

    public static TestResults memoGet(IsoGridSquare s, int dx, int dy, int dz, boolean corners, boolean ignoreDoors) {
        if (owner != Thread.currentThread()) return null;
        int at = place(s, dx, dy, dz, corners, ignoreDoors);
        int v = at < 0 ? 0 : (int) (kept[at] >>> shift(dx, dy)) & 15;
        return v == 0 ? null : ANSWERS[v - 1];
    }

    public static void memoStore(IsoGridSquare s, int dx, int dy, int dz, boolean corners, boolean ignoreDoors, TestResults answer) {
        if (owner != Thread.currentThread() || answer == null) return;
        int at = place(s, dx, dy, dz, corners, ignoreDoors);
        if (at >= 0) kept[at] = kept[at] & ~(15L << shift(dx, dy)) | (long) (answer.ordinal() + 1) << shift(dx, dy);
    }

    @Patch(className = "zombie.iso.IsoGridSquare", methodName = "testVisionAdjacent")
    public static class VisionMemo {

        @Patch.OnEnter(skipOn = true)
        public static boolean enter(
                @Patch.This IsoGridSquare square,
                @Patch.Argument(0) int dx,
                @Patch.Argument(1) int dy,
                @Patch.Argument(2) int dz,
                @Patch.Argument(3) boolean corners,
                @Patch.Argument(4) boolean ignoreDoors,
                @Patch.Local("v") Object v) {
            if (!guard.on) {
                return false;
            }
            try {
                v = memoGet(square, dx, dy, dz, corners, ignoreDoors);
                return v != null;
            } catch (Throwable t) {
                guard.fail(t);
                return false;
            }
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit(
                @Patch.This IsoGridSquare square,
                @Patch.Argument(0) int dx,
                @Patch.Argument(1) int dy,
                @Patch.Argument(2) int dz,
                @Patch.Argument(3) boolean corners,
                @Patch.Argument(4) boolean ignoreDoors,
                @Patch.Return(readOnly = false) TestResults ret,
                @Patch.Local("v") Object v) {
            if (v != null) {
                ret = (TestResults) v;   // the game's method was skipped
                return;
            }
            try {
                // ret stays null on the thrown path; null is never stored
                memoStore(square, dx, dy, dz, corners, ignoreDoors, ret);
            } catch (Throwable t) {
                guard.fail(t);
            }
        }
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "updateChunkLighting")
    @Uses({"lighting", "frameThreads"})
    public static class ReadParallel {
        @Patch.OnEnter
        public static void enter() {
            if (!LightRead.guard.on) return;
            try { LightRead.begin(); }
            catch (Throwable t) { LightRead.guard.fail(t); }
        }

        @Patch.OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void exit() { LightRead.end(); }
    }

    @Patch(className = "zombie.iso.LightingJNI", methodName = "updateChunk")
    public static class VisionOnce {

        @Patch.OnEnter
        public static void enter(@Patch.Argument(1) IsoChunk chunk) {
            if (!guard.on) {
                return;
            }
            try {
                windowBegin(chunk.wx, chunk.wy);
            } catch (Throwable t) {
                guard.fail(t);
            }
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            if (!guard.on) {
                return;
            }
            try {
                windowEnd();
            } catch (Throwable t) {
                guard.fail(t);
            }
        }
    }

    private LightingPatches() {
    }
}
