package pzbutter;

import java.nio.file.Path;

/** Test doubles for the dev scene harness (moved out of src/ into test/). */
final class SceneFakes {
    private SceneFakes() {}

    static class FakeWorld implements SceneWorld {
        Path marks;
        int quits, exits, spawnCalls, storms, hours, fogs, puddles;
        float lastFog = -1f, lastPuddles = -1f, lastWind = -9f;
        int lastHour = -99;
        int[] origin = {0, 0, 0};
        int[] lastTeleport;

        FakeWorld() {}
        FakeWorld(Path marks) { this.marks = marks; }

        @Override public Path marksFile() { return marks != null ? marks : DevMarks.defaultMarksFile(); }
        @Override public void quit() { quits++; }
        @Override public void exitToMenu() { exits++; }
        @Override public int[] playerOrigin() { return origin; }
        @Override public boolean spawnZombies(int x, int y, int z, int count) { spawnCalls++; return true; }
        @Override public int keyBinding(String name) { return "Forward".equals(name) ? 17 : "Left".equals(name) ? 30 : 32; }
        @Override public void storm() { storms++; }
        @Override public void fog(float v) { fogs++; lastFog = v; }
        @Override public void puddles(float v) { puddles++; lastPuddles = v; }
        @Override public void setHour(int h) { hours++; lastHour = h; }
        @Override public void wind(float v) { lastWind = v; }
        @Override public void teleport(int x, int y, int z) { lastTeleport = new int[] {x, y, z}; }
        @Override public int wound(int n) { return n; }

        // the seam the driver used to bypass (Arch Task 11)
        float[] zoom;   // null: no camera
        boolean zoomFails;
        int zoomSets, protects, unpauses, luas;
        float lastZoom = -1f;
        @Override public void callLua(String fn, Object... args) { luas++; }
        @Override public Object protectPlayer() { protects++; return null; }
        @Override public void unpause(String when) { unpauses++; }
        @Override public float[] zoomRange() { if (zoomFails) throw new IllegalStateException("no camera"); return zoom; }
        @Override public void setZoom(int player, float z) { zoomSets++; lastZoom = z; }
        @Override public String clockSummary() { return ", fake clock"; }
    }

    static class FakeWalk implements SceneWalk.Walker {
        private final SceneWalk.Result first;
        private boolean once;
        double x, y;
        int lastX, lastY;

        FakeWalk() { this(SceneWalk.Result.FAILED); }
        FakeWalk(SceneWalk.Result first) { this.first = first; }

        @Override public void pathTo(int x, int y, int z) { lastX = x; lastY = y; once = false; }
        @Override public SceneWalk.Result update() {
            if (!once) { once = true; return first; }
            return SceneWalk.Result.RUNNING;
        }
        @Override public void cancel() {}
        @Override public boolean dead() { return false; }
        @Override public double x() { return x; }
        @Override public double y() { return y; }
    }

    static class FakeDrive implements SceneDrive.Driver {
        Object playerVal = new Object();
        Object vehicle = new Object();
        boolean enterOk = true, engineOk = true, inWorldOk = true, engineRunningOk = true, deadVal;
        float speedVal, headingVal;
        zombie.iso.Vector2 pos = new zombie.iso.Vector2(0, 0);
        boolean heldF, heldL, heldR, heldB;

        @Override public Object player() { return playerVal; }
        @Override public Object spawn(Object player, int targetKmh) { return vehicle; }
        @Override public boolean inWorld(Object vehicle) { return inWorldOk; }
        @Override public boolean alive(Object vehicle) { return inWorldOk; }
        @Override public boolean enter(Object vehicle, Object player) { return enterOk; }
        @Override public void hotwire(Object vehicle) {}
        @Override public boolean startEngine(Object vehicle) { return engineOk; }
        @Override public boolean engineRunning(Object vehicle) { return engineRunningOk; }
        @Override public float speed(Object vehicle) { return speedVal; }
        @Override public float heading(Object vehicle) { return headingVal; }
        @Override public zombie.iso.Vector2 position(Object vehicle) { return pos; }
        @Override public void holdForward(boolean on) { heldF = on; }
        @Override public void holdLeft(boolean on) { heldL = on; }
        @Override public void holdRight(boolean on) { heldR = on; }
        @Override public void holdBack(boolean on) { heldB = on; }
        @Override public boolean dead(Object player) { return deadVal; }
    }
}
