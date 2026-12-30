package pzbutter;

/**
 * Dev: the scene action that drives a spawned car toward route waypoints.
 */
public final class SceneDrive implements SceneDriver.Action {
    public static final int FORWARD = 1;
    public static final int LEFT = 2;
    public static final int RIGHT = 4;
    public static final int BACK = 8;

    public SceneDrive() { this.driver = new GameDriver(); }

    public SceneDrive(Driver driver) { this.driver = driver; }

    public interface Driver {
        Object player();
        // returns spawned vehicle or null
        Object spawn(Object player, int targetKmh);
        boolean enter(Object vehicle, Object player);
        void hotwire(Object vehicle);
        boolean startEngine(Object vehicle);
        boolean engineRunning(Object vehicle);
        float speed(Object vehicle);
        float heading(Object vehicle);
        zombie.iso.Vector2 position(Object vehicle);
        boolean inWorld(Object vehicle);
        /** Still one of the cell's vehicles (the game drops a car whose chunk it unloads). */
        boolean alive(Object vehicle);
        void holdForward(boolean on);
        void holdLeft(boolean on);
        void holdRight(boolean on);
        void holdBack(boolean on);
        /** Back on its wheels, same heading. */
        default void upright(Object vehicle) {}
        boolean dead(Object player);
        /** C-564: on a server the car is asked for in {@link #spawn}, which returns null, and comes later. */
        default boolean ordered() { return false; }
        /** The ordered car, null until the server has sent it. */
        default Object arrived() { return null; }
    }

    /**
     * C-373: the speed to hold now so that rolling without gas is enough to be at 30 km/h in the next turns of more than 20 degrees. With the gas held to
     * 120 km/h the car came into the 80 degree turn at 85 and slid off the road. x, y: the car as an offset from the route's start square.
     * ponytail: rolling is taken as 1 m/s2 (a guess, not measured); add the brake key if it still slides.
     */
    static int cap(double x, double y, int[][] route, int index, int targetKmh) {
        double cap = targetKmh, far = 0;
        for (int i = 0; i < 4; i++) {
            int n = SceneWalk.next(index, route.length);
            double ax = route[index][0] - x, ay = route[index][1] - y, bx = route[n][0] - route[index][0], by = route[n][1] - route[index][1];
            far += Math.hypot(ax, ay);
            double turn = Math.toDegrees(Math.abs(Math.atan2(ax * by - ay * bx, ax * bx + ay * by)));
            if (turn > 20) cap = Math.min(cap, 3.6 * Math.sqrt(30 / 3.6 * (30 / 3.6) + 2 * far));
            x = route[index][0];
            y = route[index][1];
            index = n;
        }
        return (int) cap;
    }

    // pure steering decision
    public static int steer(double headingDeg, double targetDeg, double speedKmh, int targetKmh) {
        double diff = targetDeg - headingDeg;
        while (diff > 180) diff -= 360;
        while (diff < -180) diff += 360;
        int bits = 0;
        if (speedKmh < targetKmh) bits |= FORWARD;
        // dead band 3 deg (was 10: the car rode 8-12 deg off the target and drifted 20 tiles off the road, 2026-12-08)
        // both angles are iso angles (y points down the screen), so they grow clockwise: a target at a larger angle is to the RIGHT.
        // S5 2026-12-08: LEFT made the heading fall (46 -> 12) while the target stood at 90, i.e. the old sign steered away from it.
        if (diff > 3) bits |= RIGHT;
        else if (diff < -3) bits |= LEFT;
        return bits;
    }

    /**
     * C-373: in the recorded drives of 2026-12-26 the car hit something in most runs and stood there with the gas held until the end. Below 3 km/h for
     * 2 s with the gas wanted: back up for 3 s, then pass the thing for 1.5 s; the wheel goes to the other side on every try.
     */
    static final class Unstick {
        private long slowSince = -1, backUntil, passUntil;
        int tries;

        /** The keys to hold now: those of the steering, or the recovery's. */
        int bits(long now, double kmh, int steered) {
            if (now < backUntil) return BACK | (tries % 2 == 1 ? LEFT : RIGHT);
            if (now < passUntil) return FORWARD | (tries % 2 == 1 ? RIGHT : LEFT);   // the nose keeps turning the way it did backwards
            if (kmh >= 3 || (steered & FORWARD) == 0) { slowSince = -1; return steered; }
            if (slowSince < 0) slowSince = now;
            if (now - slowSince < 2000) return steered;
            slowSince = -1;
            tries++;
            backUntil = now + 3000;
            passUntil = backUntil + 1500;
            return bits(now, kmh, steered);
        }
    }

    /** At the way point, or past it and at most 15 tiles beside it (a car that went around something would drive back to it). */
    static boolean reached(double x, double y, int[] from, int[] to) {
        double dx = x - to[0], dy = y - to[1], far = Math.hypot(dx, dy);
        return far <= 4 || far <= 15 && dx * (to[0] - from[0]) + dy * (to[1] - from[1]) > 0;
    }

    /** A car is up to 6 tiles long, so two centres 8 tiles apart never touch. */
    private static final float CAR_GAP = 8f;

    static boolean clearOfCars(int x, int y, java.util.List<float[]> cars) {
        for (float[] c : cars) if (Math.hypot(c[0] - x, c[1] - y) < CAR_GAP) return false;
        return true;
    }

    /** The spawned car, for the removeFromWorld diagnostic in DevPatches. */
    public static volatile Object watched;

    private final Driver driver;
    private Object vehicle;
    private int fwdCode, leftCode, rightCode;
    private int[][] route;
    private int originX, originY, originZ;
    private int index;
    private int[] from = {0, 0};   // the way point before this one, as an offset from the start square
    private Unstick unstick = new Unstick();
    private boolean hasRoute;
    private static int[] toward;   // the first way point in world squares, null without a route
    private Object player;
    private int targetKmh;
    private long windowStartMs = -1;
    private boolean windowChecked;

    @Override
    public void prepare() {
        try {
            player = driver.player();
            targetKmh = Settings.num("devDriveKmh");
            route = SceneDriver.parseRoute(Settings.text("devRoute"));
            hasRoute = route != null && route.length > 0;
            originX = originY = originZ = 0;
            int[] orig = SceneDriver.world.playerOrigin();
            if (orig != null) {
                originX = orig[0];
                originY = orig[1];
                originZ = orig[2];
            }
            index = 0;
            from = new int[] {0, 0};
            unstick = new Unstick();
            toward = hasRoute ? new int[] {originX + route[0][0], originY + route[0][1]} : null;

            fwdCode = SceneDriver.world.keyBinding("Forward");
            leftCode = SceneDriver.world.keyBinding("Left");
            rightCode = SceneDriver.world.keyBinding("Right");

            if (player == null) { SceneDriver.end("no player"); return; }

            vehicle = driver.spawn(player, targetKmh);
            if (vehicle == null) { if (!driver.ordered()) SceneDriver.end("no car: spawn"); return; }
            if (!driver.inWorld(vehicle)) { SceneDriver.end("no car: invalid spot"); return; }
            // the route's origin stays the start square, as tools/routes.txt counts it: the car can stand up to 40 tiles from there
        } catch (Throwable t) { SceneDriver.guard.fail(t); SceneDriver.end("no car: " + t); }
    }

    private String lastSteer = "";
    private long nextSteerLog, nextShotMs, nextViewMs;
    private int views;

    private static long shotDueMs;
    private static String shotName;

    /**
     * devSceneShot: zooms all the way out now and, 1.5 s later, reads the last finished frame's offscreen buffer on the render thread and
     * writes it as a PNG in Zomboid/Screenshots. The game's own TakeFullScreenshot reads the front buffer of the window, which is black
     * here (peer 2026-12-08); never throws.
     */
    private static void shot(String why) {
        try {
            if (!Settings.flag("devSceneShot") || shotName != null) return;
            var fbo = zombie.core.Core.getInstance().offscreenBuffer;
            float z = fbo.getMaxZoom();   // the larger value is further out
            fbo.setZoomAndTargetZoom(0, z);
            shotName = "pzb-drive-" + why + "-" + System.currentTimeMillis() / 1000 + ".png";
            shotDueMs = System.currentTimeMillis() + 1500;
            Log.say("devSceneShot: zoomed out to " + z + " for " + shotName);
        } catch (Throwable t) { Log.say("devSceneShot: " + t); }
    }

    /** devSceneShotName (stand scene): the finished frame at the camera as it is, saved as {@code name}.png once; no zoom change. */
    static void shotAs(String name) {
        if (shotName != null) return;
        shotName = name + ".png";
        shotDueMs = System.currentTimeMillis() + 500;
        Log.say("devSceneShot: still " + shotName);
    }

    static void shotTick() {
        if (shotName == null || System.currentTimeMillis() < shotDueMs) return;
        String name = shotName;
        shotName = null;
        try {
            zombie.core.opengl.RenderThread.queueInvokeOnRenderContext(() -> readShot(name));
        } catch (Throwable t) { Log.say("devSceneShot: " + t); }
    }

    /** On the render thread: the finished frame's offscreen FBO, read and saved. */
    private static void readShot(String name) {
        int previous = 0;
        boolean bound = false;
        try {
            var f = zombie.core.Core.getInstance().offscreenBuffer.fboRendered;
            if (f == null) { Log.say("devSceneShot: no finished frame yet"); return; }
            java.lang.reflect.Field idF = f.getClass().getDeclaredField("id");
            idF.setAccessible(true);
            int id = idF.getInt(f), w = f.getTexture().getWidth(), h = f.getTexture().getHeight();
            previous = org.lwjgl.opengl.GL11.glGetInteger(0x8CAA);   // READ_FRAMEBUFFER_BINDING
            org.lwjgl.opengl.GL30.glBindFramebuffer(0x8CA8, id);      // READ_FRAMEBUFFER
            bound = true;
            org.lwjgl.opengl.GL11.glReadBuffer(0x8CE0);               // COLOR_ATTACHMENT0
            org.lwjgl.opengl.GL11.glPixelStorei(3333, 1);             // PACK_ALIGNMENT
            try (var img = zombie.core.utils.NativeImage.allocate(w, h)) {
                org.lwjgl.opengl.GL11.glReadPixels(0, 0, w, h, 6408, 5121, img.pixels());
                org.lwjgl.opengl.GL30.glBindFramebuffer(0x8CA8, previous);
                bound = false;
                String path = new java.io.File(zombie.ZomboidFileSystem.instance.getScreenshotDir() + java.io.File.separator + name).getAbsolutePath();
                boolean ok = img.writePng(path, true);
                Log.say("devSceneShot: " + (ok ? "saved " : "FAILED ") + path + " (" + w + "x" + h + ")");
            }
        } catch (Throwable t) {
            Log.say("devSceneShot: " + t);
        } finally {
            if (bound) org.lwjgl.opengl.GL30.glBindFramebuffer(0x8CA8, previous);
        }
    }
    private long spawnedMs = -1;
    private long speedN;
    private long lastMs, watchedMs, movingMs;   // a standing car renders more frames, so its share is taken in time
    private double speedSum;
    private float speedMin = Float.MAX_VALUE, speedMax;
    private boolean goneReported;
    /** BaseVehicle.chunk: set only when addVehicleDebug really placed the car. */
    static final java.lang.invoke.VarHandle CHUNK = Game.field(zombie.vehicles.BaseVehicle.class, "chunk", zombie.iso.IsoChunk.class);
    private static final java.lang.invoke.VarHandle REMOVED =
        Game.field(zombie.vehicles.BaseVehicle.class, "removedFromWorld", boolean.class);

    /** Diagnostic: the first settle frame the spawned car is no longer one of the cell's vehicles, log its state. */
    @Override
    public void settleFrame(long nowMs) {
        if (vehicle == null || goneReported) return;
        if (spawnedMs < 0) spawnedMs = nowMs;
        if (nowMs - spawnedMs < 500 || driver.alive(vehicle)) return; // a new car joins the cell at the end of its first frame
        goneReported = true;
        if (!(vehicle instanceof zombie.vehicles.BaseVehicle v)) return;
        zombie.characters.IsoPlayer pl = player instanceof zombie.characters.IsoPlayer ip ? ip : null;
        Log.say("devScene drive: car gone " + (nowMs - spawnedMs) + " ms after spawn: square " + v.getSquare()
            + ", chunk " + v.getChunk() + ", in cell " + (v.getCell() != null && v.getCell().getVehicles().contains(v))
            + ", removedFromWorld " + (REMOVED == null ? "?" : (boolean) REMOVED.get(v)) + ", at " + v.getX() + "," + v.getY() + "," + v.getZ()
            + ", player at " + (pl == null ? null : pl.getX() + "," + pl.getY()));
    }

    @Override
    public void start() {
        windowStartMs = -1;
        windowChecked = false;
        // enter and start here, a settle phase after the spawn: a car spawned this frame refuses enter()
        try {
            if (vehicle == null) return;
            if (!driver.alive(vehicle)) { SceneDriver.end("no car: removed from world"); return; }
            if (!driver.enter(vehicle, player)) { SceneDriver.end("no car: enter"); return; }
            driver.hotwire(vehicle);
            if (!driver.startEngine(vehicle)) { SceneDriver.end("no car: engine"); return; }
        } catch (Throwable t) { SceneDriver.guard.fail(t); SceneDriver.end("no car: " + t); }
    }

    private long orderedMs = -1, nextAskMs;

    /** On a server: takes the ordered car once it is there; a scene without one ends after 20 s. */
    private boolean arrive(long nowMs) {
        if (!driver.ordered()) return false;
        if (orderedMs < 0) orderedMs = nowMs;
        vehicle = driver.arrived();
        if (vehicle != null) { Log.say("devScene drive: the server sent the car after " + (nowMs - orderedMs) + " ms"); start(); }
        else if (nowMs - orderedMs > 20_000L) SceneDriver.end("no car: the server sent none");
        return vehicle != null;
    }

    @Override
    public void frame(long nowMs) {
        if (vehicle == null && !arrive(nowMs)) return;
        shotTick();
        if (windowStartMs < 0) windowStartMs = nowMs;
        if (driver.ordered() && !driver.engineRunning(vehicle) && nowMs >= nextAskMs) {   // the server starts it once it knows who sits in the car
            nextAskMs = nowMs + 2000;
            driver.hotwire(vehicle);
            driver.startEngine(vehicle);
        }
        if (!windowChecked && nowMs - windowStartMs >= (driver.ordered() ? 15_000L : 5000L)) {
            windowChecked = true;
            try {
                if (!driver.engineRunning(vehicle) || driver.speed(vehicle) <= 1f) {
                    shot("stopped");
                    if (vehicle instanceof zombie.vehicles.BaseVehicle v) {
                        zombie.characters.IsoPlayer pl = player instanceof zombie.characters.IsoPlayer ip ? ip : null;
                        Log.say("devScene drive: car not moving: engine " + v.getEngineState() + " running " + v.isEngineRunning()
                            + ", hotwired " + v.isHotwired() + ", speed " + v.getCurrentSpeedKmHour() + ", player's vehicle is it " + (pl != null && pl.getVehicle() == v)
                            + ", driver " + (pl != null && v.isDriver(pl)) + ", keyboard " + v.isKeyboardControlled() + ", keys held " + VirtualKeys.heldCount
                            + " (forward code " + fwdCode + " held " + VirtualKeys.held(fwdCode) + ")" + heldCodes() + blockers(pl, v) + controls(v) + lastSteer);
                    }
                    SceneDriver.end("car not moving"); return;
                }
            } catch (Throwable t) { SceneDriver.guard.fail(t); SceneDriver.end("car not moving"); return; }
        }
        try {
            if (player != null && driver.dead(player)) { SceneDriver.end("player dead"); return; }
            if (windowChecked && nowMs >= nextShotMs) { if (nextShotMs != 0) shot("minute"); nextShotMs = nowMs + 60_000L; }
            if (windowChecked && nowMs >= nextViewMs) {   // devSceneShotName: the whole window every 20 s, so Viewpoint's picture too
                String name = Settings.text("devSceneShotName");
                if (nextViewMs != 0 && !name.isEmpty()) zombie.core.Core.getInstance().TakeFullScreenshot(name + "-" + ++views + ".png");
                nextViewMs = nowMs + 20_000L;
            }
            if (windowChecked) { // speed over the window after the 5 s start-up, for the scene's summary line
                float v = driver.speed(vehicle);
                speedN++; speedSum += v; speedMin = Math.min(speedMin, v); speedMax = Math.max(speedMax, v);
                if (lastMs != 0) { watchedMs += nowMs - lastMs; if (v >= 3) movingMs += nowMs - lastMs; }
                lastMs = nowMs;
            }
            // waypoint logic
            if (hasRoute && route != null && route.length > 0) {
                zombie.iso.Vector2 p = driver.position(vehicle);
                int wx = originX + route[index][0];
                int wy = originY + route[index][1];
                if (p != null && reached(p.x - originX, p.y - originY, from, route[index])) {
                    from = route[index];
                    index = SceneWalk.next(index, route.length);
                }
                // target degrees from vehicle heading to waypoint
                double targetDeg = 0;
                if (p != null) {
                    double dx = wx - p.x;
                    double dy = wy - p.y;
                    targetDeg = Math.toDegrees(Math.atan2(dy, dx));
                }
                double headDeg = driver.heading(vehicle);
                int bits = steer(headDeg, targetDeg, driver.speed(vehicle), p == null ? targetKmh : cap(p.x - originX, p.y - originY, route, index, targetKmh));
                int tries = unstick.tries;
                if (driver.engineRunning(vehicle)) bits = unstick.bits(nowMs, driver.speed(vehicle), bits);   // a server starts it a moment after the enter
                if (unstick.tries != tries) {
                    Log.say("devScene drive: stuck at " + (p == null ? "?" : (int) p.x + "," + (int) p.y) + ", backing up (try " + unstick.tries + ")");
                    if (unstick.tries >= 2) driver.upright(vehicle);   // backing up did not help: it lies on its roof (2026-12-28: 62 % of a drive was measured that way)
                }
                lastSteer = " | steer: heading " + (int) headDeg + " target " + (int) targetDeg + " waypoint " + index + " (" + wx + "," + wy + ") bits " + bits;
                long nowS = System.currentTimeMillis();
                if (nowS >= nextSteerLog) { nextSteerLog = nowS + 2000; Log.say("devScene drive:" + lastSteer + ", speed " + driver.speed(vehicle) + " km/h at " + (p == null ? "?" : (int) p.x + "," + (int) p.y)); }
                driver.holdForward((bits & FORWARD) != 0);
                driver.holdLeft((bits & LEFT) != 0);
                driver.holdRight((bits & RIGHT) != 0);
                driver.holdBack((bits & BACK) != 0);
                // also VirtualKeys for real driver? Game driver handles internally.
            } else {
                // straight ahead: just hold forward by speed
                int bits = steer(driver.heading(vehicle), driver.heading(vehicle), driver.speed(vehicle), targetKmh);
                driver.holdForward((bits & FORWARD) != 0);
                driver.holdLeft(false);
                driver.holdRight(false);
            }
        } catch (Throwable t) { SceneDriver.guard.fail(t); VirtualKeys.releaseAll(); }
    }

    /** Everything the game asks before it reads the driving keys (IsoPlayer.updateWhileInVehicle, BaseVehicle.updateControls, GameKeyboard.isKeyDown). */
    private static String blockers(zombie.characters.IsoPlayer p, zombie.vehicles.BaseVehicle v) {
        try {
            return ", game sees forward " + zombie.input.GameKeyboard.isKeyDown(zombie.input.KeybindId.FORWARD) + ", text entry "
                + (zombie.core.Core.currentTextEntryBox != null && zombie.core.Core.currentTextEntryBox.isDoingTextEntry())
                + (p == null ? "" : ", block movement " + p.isBlockMovement() + ", loading " + p.getVariableBoolean("isLoading") + ", aiming " + p.isAiming())
                + ", operational " + v.isOperational();
        } catch (Throwable t) { return ", blockers: " + t; }
    }

    /** Which virtual key codes are down, for the "car not moving" diagnosis. */
    private static String heldCodes() {
        StringBuilder b = new StringBuilder(", codes held");
        for (int i = 0; i < 256; i++) if (VirtualKeys.held(i)) b.append(' ').append(i);
        return b.toString();
    }

    /** 42.23 diagnosis: handBrakeActive is private, read it by field. */
    private static final java.lang.invoke.VarHandle HAND_BRAKE = Game.field(zombie.vehicles.BaseVehicle.class, "handBrakeActive", boolean.class);

    private static Object handBrake(zombie.vehicles.BaseVehicle v) { return HAND_BRAKE == null ? "?" : (Object) (boolean) HAND_BRAKE.get(v); }

    private static String controls(zombie.vehicles.BaseVehicle v) {
        try {
            zombie.core.physics.CarController c = v.getController();
            if (c == null || c.clientControls == null) return ", controller null";
            zombie.core.physics.CarController.ClientControls k = c.clientControls;
            return ", clientControls forward " + k.forward + " backward " + k.backward + " brake " + k.brake + " forceBrake " + k.forceBrake + " steering " + k.steering + ", gasPedal " + c.isGasPedalPressed() + ", engineForce " + c.engineForce + ", brakingForce " + c.brakingForce + ", isBraking " + v.isBraking() + ", mass " + v.getMass() + ", isActive " + v.isActive + ", engineWorking " + v.isEngineWorking() + ", maxSpeed " + v.getMaxSpeed() + ", brakeSpeedBetweenUpdate " + v.getBrakeSpeedBetweenUpdate() + ", gear " + v.getTransmissionNumberLetter() + ", handbrake " + handBrake(v) + SceneDriver.clock() + ", at " + v.getX() + "," + v.getY() + "," + v.getZ();
        } catch (Throwable t) { return ", controls: " + t; }
    }

    @Override
    public void stop() {
        if (speedN > 0) Log.fmt("devScene drive: speed after 5 s: min %.1f mean %.1f max %.1f km/h over %d frames (target %d)",
            speedMin, speedSum / speedN, speedMax, speedN, targetKmh);
        if (watchedMs > 0 && movingMs < watchedMs * 0.8)
            Log.say("devScene drive: THE CAR STOOD for " + (100 - 100 * movingMs / watchedMs) + " % of the scene: not comparable with other drives");
        try { driver.holdForward(false); driver.holdLeft(false); driver.holdRight(false); driver.holdBack(false); }
        catch (Throwable t) { SceneDriver.guard.fail(t); }
        VirtualKeys.releaseAll();
    }

    private static final class GameDriver implements Driver {
        public Object player() { return zombie.characters.IsoPlayer.getInstance(); }
        private int orderedX, orderedY;
        @Override public boolean ordered() { return orderedX != 0; }
        @Override public Object arrived() {
            for (zombie.vehicles.BaseVehicle v : zombie.iso.IsoWorld.instance.currentCell.getVehicles())
                if (v != null && Math.hypot(v.getX() - orderedX, v.getY() - orderedY) < 6 && Settings.text("devDriveCar").equals(v.getScriptName())) { watched = v; return v; }
            return null;
        }
        private static void ask(String command, Object... args) {
            zombie.network.GameClient.instance.sendClientCommandV(zombie.characters.IsoPlayer.getInstance(), "vehicle", command, args);
        }
        public Object spawn(Object playerObj, int targetKmh) {
            try {
                if (!(playerObj instanceof zombie.characters.IsoPlayer player)) return null;
                int[] to = toward;   // C-373: a car set across the road had to turn first and hit the roadside: with a route it stands on it, nose to the first way point
                zombie.iso.IsoDirections nose = to == null ? null : zombie.iso.IsoDirections.fromAngle(to[0] - player.getX(), to[1] - player.getY());
                zombie.iso.IsoDirections facing = nose == null ? player.getDir() : nose;
                zombie.iso.IsoCell cell = player.getCell();
                if (cell == null && zombie.iso.IsoWorld.instance != null) cell = zombie.iso.IsoWorld.instance.getCell();
                if (cell == null) { Log.say("devScene drive: no cell"); return null; }
                zombie.iso.IsoGridSquare ps = player.getSquare();
                Log.say("devScene drive: player at " + player.getX() + "," + player.getY() + "," + player.getZ() + ", indoors "
                    + (ps != null && !ps.isOutside()) + ", room " + (ps == null ? null : ps.getRoom()));
                int sx = (int) Math.floor(player.getX());
                int sy = (int) Math.floor(player.getY());
                int sz = (int) Math.floor(player.getZ());
                String car = Settings.text("devDriveCar");
                // addVehicleDebug returns the car even when the spot is blocked (doSpawnedVehiclesInInvalidPosition false),
                // without placing it: only a placed car gets its chunk. Try the facing direction first, then the others, 3-10 tiles out.
                zombie.iso.IsoDirections[] dirs = {facing, zombie.iso.IsoDirections.N, zombie.iso.IsoDirections.NE, zombie.iso.IsoDirections.E,
                    zombie.iso.IsoDirections.SE, zombie.iso.IsoDirections.S, zombie.iso.IsoDirections.SW, zombie.iso.IsoDirections.W, zombie.iso.IsoDirections.NW};
                // C-373: the player of the full save sits in a car, and a car spawned 3 tiles from it stood on that car and never moved
                java.util.List<float[]> cars = new java.util.ArrayList<>();
                for (zombie.vehicles.BaseVehicle o : cell.getVehicles()) if (o != null) cars.add(new float[] {o.getX(), o.getY()});
                int tries = 0;
                for (int dist = 3; dist <= 40; dist++) {
                    for (zombie.iso.IsoDirections d : dirs) {
                        if (d.dx() == 0 && d.dy() == 0) continue;
                        zombie.iso.IsoGridSquare sq = cell.getGridSquare(sx + d.dx() * dist, sy + d.dy() * dist, sz);
                        if (sq == null || !clearOfCars(sx + d.dx() * dist, sy + d.dy() * dist, cars) || !clearOutdoors(cell, sx + d.dx() * dist, sy + d.dy() * dist, sz)) continue;
                        tries++;
                        if (Side.mpClient()) {
                            orderedX = sx + d.dx() * dist; orderedY = sy + d.dy() * dist;
                            zombie.network.GameClient.SendCommandToServer("/addvehicle " + car + " " + orderedX + "," + orderedY + ",0");
                            Log.say("devScene drive: asked the server for " + car + " at " + orderedX + "," + orderedY);
                            return null;
                        }
                        zombie.vehicles.BaseVehicle v = zombie.Lua.LuaManager.GlobalObject.addVehicleDebug(car, nose == null ? d : nose, null, sq);
                        if (v == null || CHUNK == null || CHUNK.get(v) == null) continue;
                        // a debug spawn has random missing parts (the seat, the battery...); the game's Trailer3 scenarios repair() it
                        v.repair();
                        watched = v;
                        Log.say("devScene drive: car at " + v.getX() + "," + v.getY() + "," + v.getZ() + " isActive " + v.isActive); Log.say("devScene drive: " + car + " placed " + dist + " tiles " + d + " of the player after " + tries + " tries, square outdoors " + (v.getSquare() == null ? "?" : v.getSquare().isOutside() + " room " + v.getSquare().getRoom()));
                        return v;
                    }
                }
                Log.say("devScene drive: no free outdoor spot for " + car + " within 40 tiles (" + tries + " tries)");
                return null;
            } catch (Throwable t) { Log.say("devScene drive: spawn: " + t); SceneDriver.guard.fail(t); return null; }
        }
        /** A car is about 2 x 5 tiles: the 5 x 5 squares around the spot must be outdoors, in no room and free (2026-12-01: S5's car was spawned inside a house, wedged in the walls). */
        private static boolean clearOutdoors(zombie.iso.IsoCell cell, int x, int y, int z) {
            for (int dx = -2; dx <= 2; dx++) for (int dy = -2; dy <= 2; dy++) {
                zombie.iso.IsoGridSquare q = cell.getGridSquare(x + dx, y + dy, z);
                if (q == null || !q.isOutside() || q.getRoom() != null || !q.isFree(false)) return false;
            }
            return openArea(cell, x, y, z);
        }
        /** A fenced-off garden or a yard is a dead end for a car: from the spot, 800 free outdoor squares must be reachable (4-neighbour flood fill). */
        private static boolean openArea(zombie.iso.IsoCell cell, int x, int y, int z) {
            java.util.HashSet<Long> seen = new java.util.HashSet<>();
            java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
            q.add(new int[] {x, y}); seen.add(((long) x << 32) ^ (y & 0xffffffffL));
            int[][] nb = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            while (!q.isEmpty() && seen.size() < 800) {
                int[] c = q.poll();
                for (int[] n : nb) {
                    int nx = c[0] + n[0], ny = c[1] + n[1];
                    if (!seen.add(((long) nx << 32) ^ (ny & 0xffffffffL))) continue;
                    zombie.iso.IsoGridSquare sq = cell.getGridSquare(nx, ny, z);
                    if (sq == null || !sq.isOutside() || sq.getRoom() != null || !sq.isFree(false)) continue;
                    q.add(new int[] {nx, ny});
                }
            }
            return seen.size() >= 800;
        }
        public boolean enter(Object vehicle, Object playerObj) {
            try {
                zombie.characters.IsoPlayer player = (zombie.characters.IsoPlayer) playerObj;
                boolean ok = ((zombie.vehicles.BaseVehicle) vehicle).enter(0, player);
                if (player.isBlockMovement()) {   // knocked down by zombies a moment ago: the state that would release it ends with the enter, the car then reads no keys
                    Log.say("devScene drive: the player's movement was blocked, released");
                    player.setBlockMovement(false);
                }
                // as ISEnterVehicle.perform: the driver sits "inside", so the car controller reads the keys
                if (ok) ((zombie.vehicles.BaseVehicle) vehicle).setCharacterPosition(player, 0, "inside");
                if (!ok) {
                    zombie.vehicles.BaseVehicle v = (zombie.vehicles.BaseVehicle) vehicle;
                    zombie.vehicles.VehiclePart seat = v.getPartForSeatContainer(0);
                    Log.say("devScene drive: enter(0, player) returned false; seat part " + seat
                        + ", seat item " + (seat == null ? null : seat.getInventoryItem())
                        + ", outside position " + v.getPassengerPosition(0, "outside")
                        + ", player in vehicle " + player.getVehicle() + ", seats " + v.getMaxPassengers());
                }
                return ok;
            } catch (Throwable t) { Log.say("devScene drive: enter: " + t); SceneDriver.guard.fail(t); return false; }
        }
        public void hotwire(Object vehicle) {
            try {
                var v = (zombie.vehicles.BaseVehicle) vehicle;
                if (ordered()) ask("cheatHotwire", "vehicle", v.getId(), "hotwired", true, "broken", false); else v.setHotwired(true);
            }
            catch (Throwable t) { SceneDriver.guard.fail(t); }
        }
        public boolean startEngine(Object vehicle) {
            try { if (ordered()) ask("startEngine", "haveKey", true); else ((zombie.vehicles.BaseVehicle) vehicle).tryStartEngine(); return true; }
            catch (Throwable t) { Log.say("devScene drive: start: " + t); SceneDriver.guard.fail(t); return false; }
        }
        public boolean engineRunning(Object vehicle) {
            try { return ((zombie.vehicles.BaseVehicle) vehicle).isEngineRunning(); }
            catch (Throwable t) { SceneDriver.guard.fail(t); return false; }
        }
        public float speed(Object vehicle) {
            // signed along the car's own axis (a spawned car can drive "backwards" on it): the hold and the checks use the magnitude
            try { return Math.abs(((zombie.vehicles.BaseVehicle) vehicle).getCurrentSpeedKmHour()); }
            catch (Throwable t) { SceneDriver.guard.fail(t); return 0; }
        }
        public float heading(Object vehicle) {
            try {
                org.joml.Vector3f v = new org.joml.Vector3f();
                ((zombie.vehicles.BaseVehicle) vehicle).getForwardVector(v);
                // map the forward vector's world X/Z plane to iso X/Y: isoX = X, isoY = Z; heading = atan2(isoY, isoX)
                return (float) Math.toDegrees(Math.atan2(v.z, v.x));
            } catch (Throwable t) { SceneDriver.guard.fail(t); return 0; }
        }
        public boolean alive(Object vehicle) {
            try {
                zombie.vehicles.BaseVehicle v = (zombie.vehicles.BaseVehicle) vehicle;
                return v.getSquare() != null && v.getCell() != null && v.getCell().getVehicles().contains(v);
            } catch (Throwable t) { SceneDriver.guard.fail(t); return false; }
        }
        public boolean inWorld(Object vehicle) {
            try { return CHUNK != null && CHUNK.get((zombie.vehicles.BaseVehicle) vehicle) != null; }
            catch (Throwable t) { SceneDriver.guard.fail(t); return false; }
        }
        public zombie.iso.Vector2 position(Object vehicle) {
            try {
                zombie.vehicles.BaseVehicle v = (zombie.vehicles.BaseVehicle) vehicle;
                return new zombie.iso.Vector2(v.getX(), v.getY());
            } catch (Throwable t) { SceneDriver.guard.fail(t); return new zombie.iso.Vector2(0, 0); }
        }
        private int code(String name) {
            try { return SceneDriver.world.keyBinding(name); }
            catch (Throwable t) { SceneDriver.guard.fail(t); return 0; }
        }
        public void holdForward(boolean on) {
            int c = code("Forward");
            if (on) VirtualKeys.hold(c); else VirtualKeys.release(c);
        }
        public void holdLeft(boolean on) {
            int c = code("Left");
            if (on) VirtualKeys.hold(c); else VirtualKeys.release(c);
        }
        public void holdRight(boolean on) {
            int c = code("Right");
            if (on) VirtualKeys.hold(c); else VirtualKeys.release(c);
        }
        @Override
        public void upright(Object vehicle) {
            var v = (zombie.vehicles.BaseVehicle) vehicle;
            var f = new org.joml.Vector3f();
            v.getForwardVector(f);   // getAngleY is ambiguous for a car on its roof
            v.setAngles(0, (float) Math.toDegrees(Math.atan2(f.x, f.z)), 0);
        }

        public void holdBack(boolean on) {
            int c = code("Backward");
            if (on) VirtualKeys.hold(c); else VirtualKeys.release(c);
        }
        public boolean dead(Object playerObj) {
            try { return !(playerObj instanceof zombie.characters.IsoPlayer player) || player.isDead(); }
            catch (Throwable t) { SceneDriver.guard.fail(t); return false; }
        }
    }
}
