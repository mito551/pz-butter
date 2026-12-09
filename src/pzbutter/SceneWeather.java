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
        /** Holds puddle size and wet ground at v (0..1) with IsoPuddles' admin override, so puddles form at once; v below 0 releases it (C-104). */
        default void puddles(float v) {}
        void setHour(int hour);
        /** Holds the wind intensity at v (0..1) with the admin override; v below 0 releases it. */
        default void wind(float v) {}
        /** Moves the player to world coordinates. */
        default void teleport(int x, int y, int z) {}
        /** Scratches (and cuts every other one) the first n body parts of the player, so injury UI has something to show. */
        default int wound(int n) { return 0; }
    }

    /** devWounds: a number 1..15 = that many body parts get a scratch or a cut; anything else is ignored. Returns the log text, empty for off. */
    public static String applyWounds(String spec, Weather w) {
        String k = spec == null ? "off" : spec.trim();
        if (k.isEmpty() || "off".equalsIgnoreCase(k)) return "";
        try {
            int n = Integer.parseInt(k);
            if (n < 1 || n > 15) return k + " ignored";
            return "wounds " + w.wound(n);
        } catch (NumberFormatException e) { return k + " ignored"; }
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
        } else if ("puddles".equalsIgnoreCase(k)) {
            w.puddles(1.0f);
            out = "puddles";
        } else {
            out = wOff ? "off" : k + " (only storm, fog and puddles are built)";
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

        /**
         * Puddles render only with shaders on, a puddle quality other than off (Core.getPerfPuddles) and the debug option
         * weather.waterPuddles on (the default), and once wet ground or puddle size is above 0: this sets those two.
         */
        public void puddles(float v) {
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

        public int wound(int n) {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            if (p == null) return 0;
            java.util.ArrayList<zombie.characters.BodyDamage.BodyPart> parts = p.getBodyDamage().getBodyParts();
            int done = 0;
            for (int i = 0; i < parts.size() && done < n; i++, done++) {
                if (done % 2 == 0) parts.get(i).setScratched(true, true); else parts.get(i).setCut(true, true);
            }
            return done;
        }

        public void setHour(int hour) {
            zombie.GameTime gt = zombie.GameTime.getInstance();
            if (gt != null) gt.setTimeOfDay((float) hour);
        }
    }
}
