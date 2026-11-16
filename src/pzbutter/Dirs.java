package pzbutter;

import java.io.File;

/** The one owner of the ~/Zomboid paths. Two directories stay separate: pzbutter (run output) and PZButter (state). */
public final class Dirs {
    private Dirs() {}

    public static File zomboid() { return new File(System.getProperty("user.home", "."), "Zomboid"); }

    public static File out(String name) { return named(new File(zomboid(), "pzbutter"), name); }

    public static File state(String name) { return named(new File(zomboid(), "PZButter"), name); }

    public static File settings() { return new File(zomboid(), "PZButter.properties"); }

    private static File named(File dir, String name) { return name.isEmpty() ? dir : new File(dir, name); }
}
