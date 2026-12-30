package pzbutter;

/**
 * Dev: devScene=ui and devScene=map. Every 5 s the next view of a fixed cycle is opened through the Lua global
 * PZButterSceneUi(kind, view) (SceneUi.lua, which uses the game's own UI entry points). A failed or throwing call is
 * counted and logged, never rethrown.
 */
public final class SceneUi implements SceneDriver.Action {
    /** The Lua call; returns pcall's result array. Tests replace it. */
    public interface Lua { Object[] call(String fn, Object... args); }

    static final String[] UI_CYCLE = {"inventory", "crafting", "character", "menu", "options"};
    static final String[] HOP_CYCLE = {"hop"};       // every step: jump 60 tiles on, so new chunks load
    static final String[] HORSE_CYCLE = {"mount"};   // every step: still mounted, else spawn and mount
    static final String[] MAP_CYCLE = {"open", "panN", "panE", "panS", "panW", "zoomIn", "zoomOut"};
    static final long STEP_MS = 5000;

    private final String kind;
    private final Lua lua;
    private long startMs;
    private long lastStep = -1, lastShot = -1;
    private int failed;

    /** devSceneShotName: every view of the first round is saved once as name-view.png, 3 s after it opened. The game's own full screenshot: it holds the windows too. */
    static java.util.function.Consumer<String> shooter = f -> zombie.core.Core.getInstance().TakeFullScreenshot(f);

    /** Settings constructor used by SceneDriver: kind is "ui" or "map". */
    public SceneUi(String kind) {
        this(kind, (fn, args) -> {
            Object f = zombie.Lua.LuaManager.env.rawget(fn);
            if (f == null) return new Object[] {Boolean.TRUE, Boolean.FALSE, fn + " not loaded"};
            return zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, f, args);
        });
    }

    SceneUi(String kind, Lua lua) {
        this.kind = kind;
        this.lua = lua;
    }

    static int cycleIndex(long elapsedMs, int len) {
        return (int) ((elapsedMs / STEP_MS) % len);
    }

    int failed() { return failed; }

    private String[] cycle() { return "map".equals(kind) ? MAP_CYCLE : "horse".equals(kind) ? HORSE_CYCLE : "hop".equals(kind) ? HOP_CYCLE : UI_CYCLE; }

    public void start() {
        startMs = 0;
        lastStep = lastShot = -1;
    }

    public void frame(long nowMs) {
        if (startMs == 0) startMs = nowMs;
        long step = (nowMs - startMs) / STEP_MS;
        if (step > lastShot && step < cycle().length && (nowMs - startMs) % STEP_MS >= 3000) {
            lastShot = step;
            String name = Settings.text("devSceneShotName");
            try { if (!name.isEmpty()) shooter.accept(name + "-" + cycle()[(int) step] + ".png"); } catch (Throwable t) { SceneDriver.guard.fail(t); }
        }
        if (step == lastStep) return;
        lastStep = step;
        String view = cycle()[cycleIndex(nowMs - startMs, cycle().length)];
        try {
            Object[] r = lua.call("PZButterSceneUi", kind, view);
            boolean ok = r != null && r.length > 1 && Boolean.TRUE.equals(r[0]) && !Boolean.FALSE.equals(r[1]);
            if (ok) Log.say("devScene " + kind + ": " + view + " ok");
            else {
                failed++;
                Log.say("devScene " + kind + ": " + view + " failed: " + (r != null && r.length > 2 ? r[2] : r != null && r.length > 1 ? r[1] : "no result"));
            }
        } catch (Throwable t) {
            failed++;
            SceneDriver.guard.fail(t);
            Log.say("devScene " + kind + ": " + view + " threw: " + t);
        }
    }

    public void stop() {
        try { lua.call("PZButterSceneUi", kind, "close"); } catch (Throwable t) { SceneDriver.guard.fail(t); }
        if (failed > 0) Log.say("devScene " + kind + ": " + failed + " view failure(s)");
    }
}
