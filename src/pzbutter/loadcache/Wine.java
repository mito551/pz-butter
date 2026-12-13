package pzbutter;

import java.io.File;
import java.util.function.Function;

/** Plan boot-io-wine: is the game running under Wine (Proton), and how its drives map to Unix folders. */
public final class Wine {
    private Wine() {}

    private static volatile Boolean detected;

    /** A backslash system with a Linux /proc on Z:. Computed once. */
    public static boolean detected() {
        Boolean d = detected;
        if (d == null) {
            try { d = File.separatorChar == '\\' && new File("Z:\\proc\\self\\status").isFile(); }
            catch (Throwable t) { d = false; }
            detected = d;
        }
        return d;
    }

    /**
     * {@code S:\a\b} as {@code s:/a/b}, the path below the prefix's dosdevices folder (Proton maps S: to the Steam library,
     * C: to drive_c, Z: to /); null for a UNC path or a path with a line break (the paths travel one per line).
     */
    public static String driveForm(String winAbs) {
        if (winAbs == null || winAbs.length() < 3 || winAbs.indexOf('\n') >= 0 || winAbs.indexOf('\r') >= 0) return null;
        char d = Character.toLowerCase(winAbs.charAt(0));
        if (d < 'a' || d > 'z' || winAbs.charAt(1) != ':' || winAbs.charAt(2) != '\\') return null;
        return d + ":" + winAbs.substring(2).replace('\\', '/');
    }

    /** The prefix's dosdevices folder (a Unix path) from the environment: WINEPREFIX, else Proton's STEAM_COMPAT_DATA_PATH/pfx. */
    static String dosdevices(Function<String, String> env) {
        String p = env.apply("WINEPREFIX");
        if (p == null || p.isEmpty()) {
            String c = env.apply("STEAM_COMPAT_DATA_PATH");
            if (c == null || c.isEmpty()) return null;
            p = c + "/pfx";
        }
        return p.replaceAll("/+$", "") + "/dosdevices";
    }

    /** This process's dosdevices folder when it exists, else null. */
    static String dosdevices() {
        try {
            String dd = dosdevices(System::getenv);
            return dd != null && new File(winPath(dd)).isDirectory() ? dd : null;
        } catch (Throwable t) { return null; }
    }

    public static String winPath(String unix) { return "Z:" + unix.replace('/', '\\'); }
}
