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

    /** Production adapter backed by the live PZ game world. */
    SceneWorld LIVE = new SceneWorld() {
        @Override public void quit() { zombie.core.Core.getInstance().quitToDesktop(); }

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
            p.setX(x + 0.5f); p.setY(y + 0.5f); p.setZ(z);
            p.setLastX(x + 0.5f); p.setLastY(y + 0.5f); p.setLastZ(z);
            p.setCurrentSquareFromPosition(x + 0.5f, y + 0.5f, z);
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

        @Override public void setHour(int hour) {
            zombie.GameTime gt = zombie.GameTime.getInstance();
            if (gt != null) gt.setTimeOfDay((float) hour);
        }
    };
}
