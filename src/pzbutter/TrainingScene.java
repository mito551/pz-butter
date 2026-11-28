package pzbutter;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The training run's script: walk, a dropped item (the game's own hot save follows), a craft, a drive in a spawned car, a horde.
 * Each step acts only in the training world; elsewhere the scene ends without another call.
 */
@On(Threads.Kind.MAIN)
final class TrainingScene implements SceneDriver.Action {
    /** leadMs: between prepare and start, with settleFrame each frame (a new car refuses the driver on its first frame). */
    record Step(String name, long leadMs, long runMs, SceneDriver.Action action) {}

    private static final String[] NAMES = {"walk", "hot save", "craft", "drive", "horde"};
    private static final long[] LEAD_MS = {0, 0, 0, 3000, 0}, RUN_MS = {60_000, 15_000, 15_000, 60_000, 30_000};

    static int seconds() {
        long ms = 0;
        for (int i = 0; i < NAMES.length; i++) ms += LEAD_MS[i] + RUN_MS[i];
        return (int) (ms / 1000);
    }

    private final List<Step> steps;
    private final BooleanSupplier ourWorld;
    private final Consumer<String> end;
    private int at = -1;
    private long since;
    private boolean started, over;

    TrainingScene(List<Step> steps, BooleanSupplier ourWorld, Consumer<String> end) {
        this.steps = steps;
        this.ourWorld = ourWorld;
        this.end = end;
    }

    static TrainingScene game() {
        SceneDriver.Action[] actions = {new SceneWalk(), lua("PZButterTrainingDrop"), lua("PZButterTrainingCraft"), new SceneDrive(), horde()};
        var steps = new java.util.ArrayList<Step>();
        for (int i = 0; i < NAMES.length; i++) steps.add(new Step(NAMES[i], LEAD_MS[i], RUN_MS[i], actions[i]));
        return new TrainingScene(steps, () -> Training.ourWorld(zombie.core.Core.gameSaveWorld, zombie.network.GameClient.client, zombie.network.GameServer.server),
            SceneDriver::end);
    }

    @Override public void start() {
        at = -1;
        started = over = false;
    }

    @Override public void frame(long nowMs) {
        if (over) return;
        if (!ourWorld.getAsBoolean()) {
            over = true;
            end.accept("not the training world");
            return;
        }
        if (at >= 0 && started && nowMs - since >= steps.get(at).leadMs() + steps.get(at).runMs()) {
            steps.get(at).action().stop();
            started = false;
            if (at == steps.size() - 1) { over = true; return; }
            next(nowMs);
        } else if (at < 0) next(nowMs);
        Step s = steps.get(at);
        if (!started) {
            if (nowMs - since < s.leadMs()) { s.action().settleFrame(nowMs); return; }
            started = true;
            s.action().start();
            return;
        }
        s.action().frame(nowMs);
    }

    private void next(long nowMs) {
        at++;
        since = nowMs;
        Step s = steps.get(at);
        Log.say("aotTraining: " + s.name());
        s.action().prepare();
    }

    @Override public void stop() {
        if (!over && started && ourWorld.getAsBoolean()) steps.get(at).action().stop();
        over = true;
        started = false;
    }

    /** One call of a function in PZButter/Training.lua. */
    private static SceneDriver.Action lua(String name) {
        return new SceneDriver.Action() {
            @Override public void start() {
                Object f = zombie.Lua.LuaManager.env.rawget(name);
                if (f == null) { Log.say("aotTraining: " + name + " is not loaded"); return; }
                Object[] r = zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, f);
                if (r == null || r.length == 0 || !Boolean.TRUE.equals(r[0])) Log.say("aotTraining: " + name + ": " + (r != null && r.length > 1 ? r[1] : "no result"));
            }
            @Override public void frame(long nowMs) { }
            @Override public void stop() { }
        };
    }

    private static SceneDriver.Action horde() {
        return new SceneDriver.Action() {
            @Override public void start() {
                var spawner = new SceneDriver.GameSpawner();
                int[] c = spawner.centre();
                if (c == null) return;
                for (int[] p : SceneDriver.ringPoints(200, 10, 16, c[0], c[1])) if (!spawner.spawn(p[0], p[1], c[2], p[2])) return;
            }
            @Override public void frame(long nowMs) { }
            @Override public void stop() { }
        };
    }
}
