package pzbutter;

import java.io.File;

/** Plan boot-io-wine: is the game running under Wine (Proton), and its Z: drive (the Unix root) as paths. */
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

    /** {@code Z:\a\b} as {@code /a/b}; null for another drive, a UNC path, or a path with a quote (it goes into a shell line). */
    public static String unixPath(String winAbs) {
        if (winAbs == null || winAbs.length() < 3 || winAbs.indexOf('\'') >= 0) return null;
        if ((winAbs.charAt(0) != 'Z' && winAbs.charAt(0) != 'z') || winAbs.charAt(1) != ':' || winAbs.charAt(2) != '\\') return null;
        return winAbs.substring(2).replace('\\', '/');
    }

    public static String winPath(String unix) { return "Z:" + unix.replace('/', '\\'); }
}
