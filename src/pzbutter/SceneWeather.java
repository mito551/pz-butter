package pzbutter;

/**
 * Dev: scene weather (S8), applied once at the settle start. Off by default.
 * "off"/-1 call nothing; a build that is already stormy refuses the trigger - the scene still runs.
 */
public final class SceneWeather {
    private SceneWeather() {}

    /** Seam so the tests answer without a game world; the real one calls the game. */
    public interface Weather {
        void storm();
        /** Holds the fog intensity at v (0..1) with the admin override (a fog day for the fog A/Bs); v below 0 releases it. */
        default void fog(float v) {}
        void setHour(int hour);
        /** Holds the wind intensity at v (0..1) with the admin override; v below 0 releases it. */
        default void wind(float v) {}
        /** Moves the player to world coordinates. */
        default void teleport(int x, int y, int z) {}
    }

    /** devWind: "calm" = 0, "windy" = 0.5, a number 0..1 = that intensity; anything else is ignored. Returns the log text, empty for off. */
    public static String applyWind(String kind, Weather w) {
        String k = kind == null ? "off" : kind.trim();
        if (k.isEmpty() || "off".equalsIgnoreCase(k)) return "";
        float v;
        if ("calm".equalsIgnoreCase(k)) v = 0f;
        else if ("windy".equalsIgnoreCase(k)) v = 0.5f;
        else {
            try { v = Float.parseFloat(k); } catch (NumberFormatException e) { return k + " ignored"; }
            if (!(v >= 0f && v <= 1f)) return k + " ignored";
        }
        w.wind(v);
        return "wind " + v;
    }

    /** devTeleport: "x,y,z" (z may be left out = 0). Returns the log text, empty for off. */
    public static String applyTeleport(String spec, Weather w) {
        String k = spec == null ? "off" : spec.trim();
        if (k.isEmpty() || "off".equalsIgnoreCase(k)) return "";
        String[] a = k.split(",");
        try {
            if (a.length < 2 || a.length > 3) return k + " ignored";
            int x = Integer.parseInt(a[0].trim()), y = Integer.parseInt(a[1].trim()), z = a.length == 3 ? Integer.parseInt(a[2].trim()) : 0;
            if (z < 0 || z > 7) return k + " ignored";
            w.teleport(x, y, z);
            return "teleport " + x + "," + y + "," + z;
        } catch (NumberFormatException e) { return k + " ignored"; }
    }

    public static volatile Weather weather = new GameWeather();

    /** Acts and returns the log text: empty when nothing is asked, else what was set (or "ignored"). */
    public static String apply(String kind, int hour, Weather w) {
        String k = kind == null ? "off" : kind.trim();
        boolean wOff = k.isEmpty() || "off".equalsIgnoreCase(k);
        if (wOff && hour == -1) return "";
        String out;
        if ("storm".equalsIgnoreCase(k)) {
            w.storm();
            out = "storm";
        } else if ("fog".equalsIgnoreCase(k)) {
            w.fog(1.0f);
            out = "fog";
        } else {
            out = wOff ? "off" : k + " (only storm and fog are built)";
        }
        if (hour >= 0 && hour <= 23) {
            w.setHour(hour);
            out += ", hour " + hour + " set";
        } else if (hour != -1) {
            out += ", hour " + hour + " ignored";
        }
        return out;
    }

    static final class GameWeather implements Weather {
        public void storm() {
            zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
            if (cm == null) return;
            // the game's own single-player debug path (ISAdmPanelWeather "TriggerStorm"); false when a
            // weather period already runs, which the console line then reports
            if (!cm.triggerCustomWeatherStage(zombie.iso.weather.WeatherPeriod.STAGE_STORM, 4.0f))
                Log.say("devSceneWeather: storm not started (a weather period is already running)");
        }

        public void fog(float v) {
            zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
            if (cm == null) return;
            var f = cm.getClimateFloat(zombie.iso.weather.ClimateManager.FLOAT_FOG_INTENSITY);
            if (v < 0f) { f.setEnableAdmin(false); return; }
            f.setEnableAdmin(true);
            f.setAdminValue(v);
        }

        public void wind(float v) {
            zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
            if (cm == null) return;
            var f = cm.getClimateFloat(zombie.iso.weather.ClimateManager.FLOAT_WIND_INTENSITY);
            if (v < 0f) { f.setEnableAdmin(false); return; }
            f.setEnableAdmin(true);
            f.setAdminValue(v);
        }

        public void teleport(int x, int y, int z) {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            if (p == null) return;
            p.setX(x + 0.5f); p.setY(y + 0.5f); p.setZ(z);
            p.setLastX(x + 0.5f); p.setLastY(y + 0.5f); p.setLastZ(z);
            p.setCurrentSquareFromPosition(x + 0.5f, y + 0.5f, z);
        }

        public void setHour(int hour) {
            zombie.GameTime gt = zombie.GameTime.getInstance();
            if (gt != null) gt.setTimeOfDay((float) hour);
        }
    }
}
