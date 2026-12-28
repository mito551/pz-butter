package pzbutter;

/**
 * The vanilla quality options behind a seam (Plan 24g). Targets are a pure function of the baseline and the tier; the tracker
 * remembers what the governor last wrote so a restore never reverts the player's own edit.
 */
final class QualityOptions {
    private QualityOptions() {}

    /** The options, as the game exposes them. */
    interface Game {
        int blood();
        void blood(int v);
        int bloodMax();
        int puddles();
        void puddles(int v);
        int skybox();
        void skybox(int v);
        boolean reflections();
        void reflections(boolean v);
        /** Light updates per second. */
        int lighting();
        void lighting(int v);
    }

    record Values(int blood, int puddles, int skybox, boolean reflections, int lighting) {}

    /** The rates of the game's options screen: it shows any other one as 15 and writes that when the player accepts. */
    private static final int[] RATES = {60, 45, 30, 25, 20, 15, 10, 5};

    /** The player's rate up to tier 2, two thirds of it at tier 3, half from tier 4; in a fast car as one tier further. Never above it. */
    static int lighting(int player, int tier, boolean fastCar) {
        int t = tier > 0 && fastCar ? tier + 1 : tier;
        if (t < 3) return player;
        int want = t == 3 ? player * 2 / 3 : player / 2;
        for (int r : RATES) if (r <= want) return r;
        return Math.min(player, 5);
    }

    /**
     * The tier's target. Puddles and skybox count down (the game's higher number is cheaper), so a tier adds; blood scales
     * across its own range, so a baseline of 0 stays 0. While Viewpoint is active only blood moves.
     */
    static Values target(Values baseline, int tier, boolean viewpoint, boolean scaleBlood, int puddlesMax, int skyboxMax, boolean fastCar) {
        int t = Math.max(0, Math.min(Governor.TIERS - 1, tier));
        int blood = scaleBlood ? (int) Math.floor(baseline.blood() * Governor.BLOOD[t]) : baseline.blood();
        if (viewpoint) return new Values(blood, baseline.puddles(), baseline.skybox(), baseline.reflections(), baseline.lighting());
        int puddles = Math.min(puddlesMax, baseline.puddles() + Governor.PUDDLES_ADD[t]);
        int skybox = Math.min(skyboxMax, baseline.skybox() + Governor.SKY_ADD[t]);
        boolean reflections = baseline.reflections() && !Governor.REFLECTIONS_OFF[t];
        return new Values(blood, puddles, skybox, reflections, lighting(baseline.lighting(), t, fastCar));
    }

    /** A mod id containing "Viewpoint", or its core class on the classpath. */
    static boolean viewpointActive(java.util.Collection<String> mods) {
        for (String m : mods) if (m != null && m.contains("Viewpoint")) return true;
        return Main.classPresent("viewpoint.core.View");
    }

    /** The player's baseline and the last values the governor wrote. */
    static final class Tracker {
        private Values baseline;
        private Values lastWritten;

        void capture(Game g) {
            baseline = new Values(g.blood(), g.puddles(), g.skybox(), g.reflections(), g.lighting());
            lastWritten = baseline;
        }

        Values baseline() { return baseline; }

        void apply(Game g, Values target) {
            if (baseline == null) capture(g);
            if (target.blood() != lastWritten.blood()) g.blood(target.blood());
            if (target.puddles() != lastWritten.puddles()) g.puddles(target.puddles());
            if (target.skybox() != lastWritten.skybox()) g.skybox(target.skybox());
            if (target.reflections() != lastWritten.reflections()) g.reflections(target.reflections());
            if (target.lighting() > 0 && target.lighting() != lastWritten.lighting()) g.lighting(target.lighting());
            // read back: the game may round or clamp, and the baseline must follow what it actually holds
            lastWritten = new Values(g.blood(), g.puddles(), g.skybox(), g.reflections(), g.lighting());
        }

        /**
         * At rest, any live value is the player's edit and becomes the baseline. While reduced, only a move toward higher
         * quality is an edit; the rest is the governor's own writing seen from outside.
         */
        void adopt(Game g) {
            if (baseline == null) { capture(g); return; }
            boolean rest = lastWritten == null || lastWritten.equals(baseline);
            int liveBlood = g.blood(), livePuddles = g.puddles(), liveSkybox = g.skybox(), liveLight = g.lighting();
            boolean liveRefl = g.reflections();
            int blood, puddles, skybox, light;
            boolean refl;
            if (rest) {
                blood = liveBlood; puddles = livePuddles; skybox = liveSkybox; refl = liveRefl; light = liveLight;
            } else {
                // Anything the game holds that we did not write is the player's edit (or the game's own change), in
                // either direction: lastWritten is the read-back of our own write, so a difference is never our pen.
                blood = liveBlood != lastWritten.blood() ? liveBlood : baseline.blood();
                puddles = livePuddles != lastWritten.puddles() ? livePuddles : baseline.puddles();
                skybox = liveSkybox != lastWritten.skybox() ? liveSkybox : baseline.skybox();
                refl = liveRefl != lastWritten.reflections() ? liveRefl : baseline.reflections();
                light = liveLight != lastWritten.lighting() ? liveLight : baseline.lighting();
            }
            baseline = new Values(blood, puddles, skybox, refl, light);
            // the game now holds the live values; the next apply must compare against those, not against what it wrote
            lastWritten = new Values(liveBlood, livePuddles, liveSkybox, liveRefl, liveLight);
        }

        void restore(Game g) {
            adopt(g);
            apply(g, baseline);
        }
    }
}
