package pzbutter;

import java.nio.file.Path;

/**
 * Cohesive seam between the dev scene harness (SceneDriver, SceneWalk, SceneDrive) and the game world:
 * player origin, zombie spawning, weather/time/teleport/wounds, key-binding codes, marks path, and quit.
 */
public interface SceneWorld {
    /** Destination for scene marks.out lines. */
    default Path marksFile() { return DevMarks.defaultMarksFile(); }

    /** Quits the game at scene end when devSceneQuit is on. */
    default void quit() {}
    default void exitToMenu() {}

    /** Player's current tile {x, y, z}, or null when no player exists. */
    default int[] playerOrigin() { return new int[] {0, 0, 0}; }

    /** Spawns count zombies at (x, y, z). */
    default boolean spawnZombies(int x, int y, int z, int count) { return true; }

    /** Key code for a named game key binding ("Forward", "Left", "Right"). */
    default int keyBinding(String name) { return 0; }

    // ---- Weather, time, teleport, wounds ----
    default void storm() {}
    default void fog(float v) {}
    default void puddles(float v) {}
    default void setHour(int hour) {}
    default void wind(float v) {}
    default void teleport(int x, int y, int z) {}
    default int wound(int n) { return 0; }

    // ---- Lua, player, clock, camera (the seam the driver used to bypass) ----
    /** Calls the global Lua function; a missing one is logged, a Lua failure is logged. */
    default void callLua(String fn, Object... args) {}
    /** Makes the local player invincible and god-mode; the cheat set to remember when god mode did not take, else null. */
    default Object protectPlayer() { return null; }
    /** Sets the game speed to 1 when the game is paused. */
    default void unpause(String when) {}
    /** {@link SceneDriver#watchLine} for the zombies in the cell now, or null when there is no player. */
    default String zombieWatch() { return null; }
    /** The camera's {min, max} zoom, or null when there is no camera. */
    default float[] zoomRange() { return null; }
    default void setZoom(int playerIndex, float zoom) {}
    /** For the "nothing moves" logs: game speed, world hours and the player's footing. */
    default String clockSummary() { return ""; }
    /** True in a client or a server: the dev scenes never run in a shared world. */
    default boolean isMultiplayer() { return false; }

    /** Production adapter backed by the live PZ game world. */
    SceneWorld LIVE = new SceneWorld() {
        @Override public void quit() { zombie.core.Core.getInstance().quitToDesktop(); }
        @Override public void exitToMenu() { zombie.core.Core.getInstance().exitToMenu(); }

        @Override public int[] playerOrigin() {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            if (p == null) return null;
            return new int[] {(int) Math.floor(p.getX()), (int) Math.floor(p.getY()), (int) Math.floor(p.getZ())};
        }

        @Override public boolean spawnZombies(int x, int y, int z, int count) {
            try {
                java.util.ArrayList<?> spawned = zombie.Lua.LuaManager.GlobalObject.addZombiesInOutfit(x, y, z, count, null, 50);
                int n = spawned == null ? count : spawned.size();
                Log.say("devPopulation: spawned " + n + " at " + x + "," + y + "," + z);
                return true;
            } catch (Throwable t) { SceneDriver.guard.fail(t); return false; }
        }

        @Override public String zombieWatch() {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
            if (p == null || cell == null) return null;
            var l = cell.getZombieList();
            float[] d = new float[l.size()];
            int targets = 0;
            for (int i = 0; i < d.length; i++) { var z = l.get(i); d[i] = z.DistTo(p); if (z.getTarget() != null) targets++; }
            return SceneDriver.watchLine(d, targets);
        }

        @Override public int keyBinding(String name) {
            return zombie.core.Core.getInstance().getKeyBinding(name).keyValue();
        }

        @Override public void storm() {
            zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
            if (cm == null) return;
            if (!cm.triggerCustomWeatherStage(zombie.iso.weather.WeatherPeriod.STAGE_STORM, 4.0f))
                Log.say("devSceneWeather: storm not started (a weather period is already running)");
        }

        @Override public void fog(float v) {
            zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
            if (cm == null) return;
            var f = cm.getClimateFloat(zombie.iso.weather.ClimateManager.FLOAT_FOG_INTENSITY);
            if (v < 0f) { f.setEnableAdmin(false); return; }
            f.setEnableAdmin(true);
            f.setAdminValue(v);
        }

        @Override public void puddles(float v) {
            zombie.iso.IsoPuddles ip = zombie.iso.IsoPuddles.getInstance();
            if (ip == null) return;
            for (int id : new int[] {zombie.iso.IsoPuddles.FLOAT_PUDDLESSIZE, zombie.iso.IsoPuddles.FLOAT_WETGROUND}) {
                var f = ip.getPuddlesFloat(id);
                if (f == null) continue;
                if (v < 0f) { f.setEnableAdmin(false); continue; }
                f.setEnableAdmin(true);
                f.setAdminValue(v);
            }
        }

        @Override public void wind(float v) {
            zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
            if (cm == null) return;
            var f = cm.getClimateFloat(zombie.iso.weather.ClimateManager.FLOAT_WIND_INTENSITY);
            if (v < 0f) { f.setEnableAdmin(false); return; }
            f.setEnableAdmin(true);
            f.setAdminValue(v);
        }

        @Override public void teleport(int x, int y, int z) {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            if (p == null) return;
            try {   // a player teleported into a car cannot walk: step out first
                var v = p.getVehicle();
                if (v != null) { v.exit(p); p.setVehicle(null); Log.say("devScene: left vehicle " + v + " before the teleport"); }
            } catch (Throwable t) { Log.say("devScene: leaving the vehicle failed " + t); }
            if (Side.mpClient()) { zombie.network.GameClient.SendCommandToServer("/teleportto " + x + "," + y + "," + z); return; }   // the server moves the player and sends the map there
            p.setX(x + 0.5f); p.setY(y + 0.5f); p.setZ(z);
            p.setLastX(x + 0.5f); p.setLastY(y + 0.5f); p.setLastZ(z);
            p.setCurrentSquareFromPosition(x + 0.5f, y + 0.5f, z);
            try {
                var sq = p.getCurrentSquare();
                Log.say("devScene: teleport readback " + p.getX() + "," + p.getY() + "," + p.getZ() + ", square " + (sq == null ? "none" : sq.getX() + "," + sq.getY() + "," + sq.getZ())
                    + ", vehicle " + p.getVehicle() + ", state " + (p.getCurrentState() == null ? "none" : p.getCurrentState().getClass().getSimpleName()));
            } catch (Throwable t) { Log.say("devScene: teleport readback failed " + t); }
        }

        @Override public int wound(int n) {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            if (p == null) return 0;
            java.util.ArrayList<zombie.characters.BodyDamage.BodyPart> parts = p.getBodyDamage().getBodyParts();
            int done = 0;
            for (int i = 0; i < parts.size() && done < n; i++, done++) {
                if (done % 2 == 0) parts.get(i).setScratched(true, true); else parts.get(i).setCut(true, true);
            }
            return done;
        }


        @Override public void callLua(String function, Object... args) {
            Object f = zombie.Lua.LuaManager.env.rawget(function);
            if (f == null) { Log.say(function + " is not defined"); return; }
            Object[] r = zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, f, args);
            if (r.length > 0 && Boolean.FALSE.equals(r[0])) Log.say(function + " failed: " + (r.length > 1 ? r[1] : "?"));
        }

        @Override public Object protectPlayer() {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            if (p == null) return null;
            try {
                p.setInvincible(true);
                if (!p.isInvincible()) {
                    java.lang.reflect.Field f = zombie.characters.IsoGameCharacter.class.getDeclaredField("invincible");
                    f.setAccessible(true);
                    f.setBoolean(p, true);
                }
                try { GameCompat.godMode(p, true); } catch (Throwable t) { Log.say("devScene: god mode " + t); }
                if (!p.isGodMod()) {
                    java.lang.reflect.Field cf = zombie.characters.PlayerCheats.class.getDeclaredField("cheats");
                    cf.setAccessible(true);
                    @SuppressWarnings("unchecked") java.util.EnumSet<zombie.characters.CheatType> set = (java.util.EnumSet<zombie.characters.CheatType>) cf.get(p.getCheats());
                    set.add(zombie.characters.CheatType.GOD_MODE);
                }
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            Log.say("devScene: player invincible " + p.isInvincible() + ", god mode " + p.isGodMod());
            return p.isGodMod() ? null : p.getCheats();
        }

        @Override public void unpause(String when) {
            zombie.ui.SpeedControls sc = zombie.ui.UIManager.getSpeedControls();
            if (sc == null || sc.getCurrentGameSpeed() != 0) return;
            sc.SetCurrentGameSpeed(1);
            Log.say("devScene: game was paused at " + when + "; speed set to 1");
        }

        @Override public float[] zoomRange() {
            var fbo = zombie.core.Core.getInstance().offscreenBuffer;
            return fbo == null ? null : new float[] {fbo.getMinZoom(), fbo.getMaxZoom()};
        }

        @Override public void setZoom(int playerIndex, float zoom) { zombie.core.Core.getInstance().offscreenBuffer.setZoomAndTargetZoom(playerIndex, zoom); }

        @Override public String clockSummary() {
            try {
                zombie.ui.SpeedControls sc = zombie.ui.UIManager.getSpeedControls();
                return ", gameSpeed " + (sc == null ? "?" : sc.getCurrentGameSpeed()) + ", worldHours " + zombie.GameTime.getInstance().getWorldAgeHours() + player();
            } catch (Throwable t) { return ", clock: " + t; }
        }

        /** The player's footing for the same logs: z, state, falling, and whether its square has a solid floor. */
        private String player() {
            try {
                zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
                if (p == null) return ", player null";
                zombie.iso.IsoGridSquare q = p.getCurrentSquare();
                return ", player z " + p.getZ() + " state " + (p.getCurrentState() == null ? null : p.getCurrentState().getClass().getSimpleName()) + " falling " + p.isFalling()
                    + " fallTime " + p.getFallTime() + ", square " + (q == null ? "null" : "solidFloor " + q.isSolidFloor() + " floor " + (q.getFloor() != null));
            } catch (Throwable t) { return ", player: " + t; }
        }

        @Override public boolean isMultiplayer() { return zombie.network.GameClient.client || zombie.network.GameServer.server; }

        @Override public void setHour(int hour) {
            zombie.GameTime gt = zombie.GameTime.getInstance();
            if (gt != null) gt.setTimeOfDay((float) hour);
        }
    };
}
