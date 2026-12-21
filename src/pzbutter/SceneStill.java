package pzbutter;

/** Stand scene with one still: half way through the scene window (or at frame devSceneShotFrame) the finished frame is saved (devSceneShotName). Never throws. */
final class SceneStill implements SceneDriver.Action {
    private long startMs = -1;
    private boolean taken;
    private int frames;

    @Override public void start() { startMs = -1; taken = false; frames = 0; }

    @Override public void frame(long nowMs) {
        try {
            if (startMs < 0) startMs = nowMs;
            SceneDrive.shotTick();
            int at = Settings.num("devSceneShotFrame");
            frames++;
            if (!taken && (at > 0 ? frames >= at : nowMs - startMs >= Settings.num("devSceneSec") * 500L)) {
                taken = true;
                SceneDrive.shotAs(Settings.text("devSceneShotName"));
            }
        } catch (Throwable t) { SceneDriver.guard.fail(t); }
    }

    @Override public void stop() { }
}
