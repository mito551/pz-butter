package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.LosUtil.TestResults;

/** lightVisionOnce (SPEC 1118): {@code LightingJNI.updateChunk} asks each square {@code testVisionAdjacent} for its 8 neighbours, and each diagonal
 * answer asks up to six plain ones again, each with its own square lookup. Between squares without special objects (doors, windows, curtains,
 * barricades) a plain answer is one bit of the asking square's {@code visionMatrix}, so the level's 64 squares and the ring around them are read once
 * and such questions are answered from there. With a special object on any square involved the game answers. Nothing {@code updateChunk} does changes
 * the squares. Keeping every answer in a table instead was slower than the game alone (2026-12-24: 35 us a level, 40 with a table, 95 with maps). */
@Uses({"lighting"})
@On(Threads.Kind.ANY)
public final class LightingPatches {

    public static final Guard guard = Guard.auto("lightVisionOnce");

    /** The chunk and one square around it. */
    private static final int SIDE = 10, LAST = SIDE - 1;
    /** Bits 0-8: the square's own level of its visionMatrix, set = blocked; none for a square that is not there. */
    private static final int SPECIAL = 1 << 9, ABSENT = 1 << 10;
    private static final int[] sight = new int[SIDE * SIDE];
    /** The thread inside updateChunk, or null. Any other thread finds that it is not the one, however old the value it reads. */
    private static Thread owner;
    private static int x0, y0, level;

    @Guarded("guard")
    public static void windowBegin(int wx, int wy) {
        if (!guard.on || owner != null && owner != Thread.currentThread()) return;   // a second thread asks the game
        x0 = wx * 8 - 1;
        y0 = wy * 8 - 1;
        level = Integer.MIN_VALUE;
        owner = Thread.currentThread();
    }

    @Guarded("guard")
    public static void windowEnd() { if (owner == Thread.currentThread()) owner = null; }

    private static void read(IsoCell cell, int z) {
        for (int i = 0; i < sight.length; i++) {
            IsoGridSquare s = cell.getGridSquare(x0 + i % SIDE, y0 + i / SIDE, z);
            sight[i] = s == null ? ABSENT : s.visionMatrix >>> 9 & 0x1FF | (s.getSpecialObjects().isEmpty() ? 0 : SPECIAL);
        }
        level = z;
    }

    private static boolean blocked(int at, int dx, int dy) { return (sight[at] >>> dy * 3 + dx + 4 & 1) != 0; }

    /** The game's answer to a question on one level, or null: ask the game. */
    public static TestResults answer(IsoGridSquare s, int dx, int dy, int dz, boolean corners) {
        if (owner != Thread.currentThread() || dz != 0 || (dx + 1 | 1 - dx | dy + 1 | 1 - dy) < 0) return null;
        int x = s.x - x0, y = s.y - y0, tx = x + dx, ty = y + dy;
        if ((x | y | tx | ty | LAST - x | LAST - y | LAST - tx | LAST - ty) < 0) return null;
        if (s.z != level) read(s.getCell(), s.z);
        int at = y * SIDE + x, to = ty * SIDE + tx;
        if ((sight[at] & ABSENT) != 0) return null;   // asked of a square the map does not have
        if (!corners || dx == 0 || dy == 0) return ((sight[at] | sight[to]) & SPECIAL) != 0 ? null : blocked(at, dx, dy) ? TestResults.Blocked : TestResults.Clear;
        int beside = at + dx, below = at + dy * SIDE;
        if (((sight[at] | sight[to] | sight[beside] | sight[below]) & SPECIAL) != 0) return null;
        return blocked(at, dx, 0) || blocked(at, 0, dy) || blocked(at, dx, dy)
            || blocked(to, -dx, 0) || blocked(to, 0, -dy) || blocked(to, -dx, -dy) ? TestResults.Blocked : TestResults.Clear;
    }

    @Patch(className = "zombie.iso.IsoGridSquare", methodName = "testVisionAdjacent")
    public static class VisionMemo {

        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This IsoGridSquare square, @Patch.Argument(0) int dx, @Patch.Argument(1) int dy, @Patch.Argument(2) int dz,
                @Patch.Argument(3) boolean corners, @Patch.Local("v") Object v) {
            if (!guard.on) return false;
            try {
                v = answer(square, dx, dy, dz, corners);
                return v != null;
            } catch (Throwable t) {
                guard.fail(t);
                return false;
            }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) TestResults ret, @Patch.Local("v") Object v) {
            if (v != null) ret = (TestResults) v;   // the game's method was skipped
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
        public static void exit() {   // also when the switch went off meanwhile: what was read is old after this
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
