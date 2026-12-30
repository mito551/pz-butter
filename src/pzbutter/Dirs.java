package pzbutter;

import java.io.File;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The one owner of the paths in the game's folder. Two directories stay separate: pzbutter (run output) and PZButter (state). */
public final class Dirs {
    private Dirs() {}

    /** From -cachedir=, or null. Asked of the process: premain runs before the game reads its arguments. */
    private static final File CUSTOM = cacheDir(arguments());
    static { if (CUSTOM != null) System.setProperty("pzbutter.folder", CUSTOM.getPath()); }   // for the separate mod patches (mod/_kit Gate.Overrides)

    /** The game's folder: ~/Zomboid, or the one -cachedir= names. */
    public static File zomboid() { return CUSTOM != null ? CUSTOM : home(); }

    /** ~/Zomboid, wherever the game's folder is: other mods keep their files there. */
    public static File home() { return new File(System.getProperty("user.home", "."), "Zomboid"); }

    /** The settings from before the game's folder was followed (rc9 and older): copied once, the old ones stay. */
    static void takeAlong(File from, File to) {
        for (String name : new String[] {"PZButter.properties", "LuaBudget.properties"}) {
            Path was = new File(from, name).toPath(), now = new File(to, name).toPath();
            if (Files.exists(now) || !Files.isRegularFile(was)) continue;
            try { Files.createDirectories(to.toPath()); Files.copy(was, now); Log.say("settings: " + was + " copied to " + now); }
            catch (java.io.IOException e) { Log.say("settings: " + was + " not copied to " + to + ": " + e); }
        }
    }

    /** Read as the game reads it (MainScreenState, GameServer): the last one counts. */
    static File cacheDir(List<String> args) {
        File dir = null;
        for (String a : args) {
            if (!a.startsWith("-cachedir=")) continue;
            String v = a.replace("-cachedir=", "").trim().replace("/", File.separator);
            if (!v.isEmpty()) dir = new File(v).getAbsoluteFile();
        }
        return dir;
    }

    private static List<String> arguments() {
        try {
            if (File.separatorChar == '\\') return split(windowsLine());
            Path linux = Path.of("/proc/self/cmdline");   // whole; ProcessHandle gives up on a long one
            if (Files.exists(linux)) return List.of(new String(Files.readAllBytes(linux), StandardCharsets.UTF_8).split("\0"));
            return List.of(ProcessHandle.current().info().arguments().orElse(new String[0]));
        } catch (Throwable t) {
            Log.say("start arguments not readable, using " + home() + ": " + t);
            return List.of();
        }
    }

    /** ProcessHandle has no arguments on Windows. */
    private static String windowsLine() throws Throwable {
        var get = Linker.nativeLinker().downcallHandle(SymbolLookup.libraryLookup("kernel32", Arena.global()).find("GetCommandLineW").orElseThrow(),
            FunctionDescriptor.of(ValueLayout.ADDRESS));
        return ((MemorySegment) get.invokeExact()).reinterpret(1 << 16).getString(0, StandardCharsets.UTF_16LE);   // Windows allows 32767 characters
    }

    /** A Windows command line in its arguments: blanks part them, except between quotes. No \" inside an argument: no folder name holds one. */
    static List<String> split(String line) {
        List<String> args = new ArrayList<>();
        StringBuilder arg = new StringBuilder();
        boolean quoted = false;
        for (char c : (line + ' ').toCharArray()) {
            if (c == '"') quoted = !quoted;
            else if (quoted || c != ' ' && c != '\t') arg.append(c);
            else if (!arg.isEmpty()) { args.add(arg.toString()); arg.setLength(0); }
        }
        return args;
    }

    public static File out(String name) { return named(new File(zomboid(), "pzbutter"), name); }

    public static File state(String name) { return named(new File(zomboid(), "PZButter"), name); }

    public static File settings() { return new File(zomboid(), "PZButter.properties"); }

    private static File named(File dir, String name) { return name.isEmpty() ? dir : new File(dir, name); }
}
