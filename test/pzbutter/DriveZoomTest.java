package pzbutter;

/** {@link DriveZoom}: in above the speed, back in every way a drive can end. */
final class DriveZoomTest {
    private static final float[] LEVELS = {2.5f, 2.25f, 2f, 1.75f, 1.5f, 1.25f, 1f, 0.75f, 0.5f};

    private static final class Fake implements DriveZoom.Cam {
        int at;            // index in LEVELS
        boolean option, working;

        Fake(int at, boolean auto) { this.at = at; option = working = auto; }

        public float target() { return LEVELS[at]; }
        public void target(float level) { for (int i = 0; i < LEVELS.length; i++) if (LEVELS[i] == level) at = i; }
        public void scroll(int del) { at = Math.clamp(at - del, 0, LEVELS.length - 1); }
        public boolean auto() { return option; }
        public void rest(boolean on) { working = !on && option; }
    }

    private static void ticks(int n, float kmh, Fake c) { for (int i = 0; i < n; i++) DriveZoom.tick(kmh, c); }

    static void run() {
        DriveZoom.limit = 60;
        DriveZoom.cap = 1f;

        Fake c = new Fake(0, false);
        ticks(20, 59, c);
        assert c.at == 0 : "below the speed nothing moves";
        ticks(1, 60, c);
        assert c.at == 1 : "one level per step";
        ticks(20, 80, c);
        assert LEVELS[c.at] == 1f : "stops at the cap, got " + LEVELS[c.at];
        ticks(20, 51, c);
        assert LEVELS[c.at] == 1f : "a little slower is still the same drive";
        ticks(1, 49, c);
        assert LEVELS[c.at] == 1.25f : "back one level at a time";
        ticks(20, 30, c);
        assert c.at == 0 : "the player's level is back, got " + LEVELS[c.at];

        ticks(20, 80, c);
        ticks(20, -1, c);
        assert c.at == 0 : "out of the car, or dead";

        c = new Fake(7, false);
        ticks(20, 80, c);
        assert c.at == 7 : "closer than the cap already: left alone";

        c = new Fake(2, false);
        ticks(3, 80, c);
        c.at = 0;                                  // the wheel, during the drive
        ticks(20, 80, c);
        assert c.at == 0 : "the player's choice during the drive wins";
        ticks(20, 20, c);
        assert c.at == 0 : "and stays afterwards";
        ticks(20, 80, c);
        assert LEVELS[c.at] == 1f : "the next drive starts anew";
        ticks(20, 20, c);

        c = new Fake(0, true);
        ticks(20, 80, c);
        assert !c.working && c.option && LEVELS[c.at] == 1f : "the automatic zoom rests, the option stays";
        ticks(1, 20, c);
        assert c.working : "slower: the automatic zoom works again at once";

        c.at = 0;                                  // which goes wide by itself in a car
        ticks(20, 80, c);
        DriveZoom.leave(c);
        assert c.working && c.at == 0 : "to the main menu while driving: zoom and automatic zoom are back";
        ticks(20, 20, c);
        assert c.at == 0;
    }
}
