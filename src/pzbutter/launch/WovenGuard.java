package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.regex.Pattern;
import javax.swing.JOptionPane;

/**
 * C-521: with the saved jar (wovenJar) on the launcher's class path, unsubscribing removes PZ Butter's jar but not that entry, and the
 * saved classes call code that is gone. This is a -javaagent in the game folder, so it outlives the mod. PZ Butter's folder gone: take
 * our entries out of the launcher file, delete our caches, tell the player, end this start. Else it does nothing.
 * Runs from its own small jar with JvmJson only (install): no other PZ Butter class may be used here.
 */
public final class WovenGuard {
    private WovenGuard() {}

    static final String JAR = "pzbutter-guard.jar";
    private static final String TITLE = "Butter Smooth Frames";
    private static final String REMOVED = "Butter Smooth Frames was removed. Clean-up complete.\n\nPlease restart the game now!";
    private static final String STUCK = "Butter Smooth Frames was removed, but its entries in the game's launcher file could not be taken out.\n\n"
        + "Run Steam's \"Verify integrity of game files\", then start the game again.";

    /** args: PZ Butter's mod folder | its cache folder. The working directory is the game folder. */
    public static void premain(String args) {
        try {
            String[] a = args.split("\\|");
            if (Files.isDirectory(Path.of(a[0]))) return;
            boolean clean = restore(Path.of(System.getProperty("user.dir", "."), "ProjectZomboid64.json"));
            if (clean) for (String folder : new String[] {"woven", "aot"}) empty(Path.of(a[1], folder));
            tell(clean ? REMOVED : STUCK);
            Runtime.getRuntime().halt(0);   // this start still has the saved jar on its class path
        } catch (Throwable t) { System.out.println("PZ Butter guard: " + t); }   // a guard fault never stops a start
    }

    /** Every launcher edit of ours undone, as JvmJson does it when a key is turned off. */
    private static boolean restore(Path file) {
        try {
            String json = Files.readString(file);
            var markers = new LinkedHashSet<String>();
            var m = Pattern.compile("\"-Dpzbutter\\.([A-Za-z0-9]+)(?:\\.was)?=").matcher(json);
            while (m.find()) markers.add(m.group(1));
            var undo = new ArrayList<JvmJson.Edit>();
            for (String marker : markers) undo.add(new JvmJson.Edit(marker, List.of(), item -> false));
            Files.writeString(file, JvmJson.apply(json, undo));   // in place: Proton's launcher holds the file open
            return true;
        } catch (Exception x) {
            System.out.println("PZ Butter guard: " + x);
            return false;
        }
    }

    /** Best effort: Windows keeps a jar on this class path open, and that file stays. */
    private static void empty(Path folder) {
        var files = folder.toFile().listFiles();
        if (files != null) for (var f : files) if (f.isFile()) f.delete();
    }

    private static void tell(String text) {
        System.out.println("PZ Butter guard: " + text);
        if (System.getProperty("pzbutter.harness") != null) return;   // unattended: a window would stall the run
        try {
            System.setProperty("java.awt.headless", "false");   // the launcher starts the game headless
            var dialog = new JOptionPane(text, JOptionPane.INFORMATION_MESSAGE).createDialog(TITLE);
            dialog.setAlwaysOnTop(true);
            dialog.setVisible(true);
            dialog.dispose();
        } catch (Throwable t) { System.out.println("PZ Butter guard: no window: " + t); }
    }

    /** Writes the guard jar into the game folder when it differs; the launcher flag that runs it. */
    static String install(Path gameDir, Path modJar, Path cacheDir) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new JarOutputStream(bytes)) {
            entry(out, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nPremain-Class: pzbutter.WovenGuard\r\n\r\n".getBytes());
            for (Class<?> top : new Class<?>[] {WovenGuard.class, JvmJson.class})
                for (Class<?> c : Arrays.stream(top.getNestMembers()).sorted(java.util.Comparator.comparing(Class::getName)).toList()) {
                    String name = c.getName().replace('.', '/') + ".class";
                    try (var in = WovenGuard.class.getClassLoader().getResourceAsStream(name)) { entry(out, name, in.readAllBytes()); }
                }
        }
        Path jar = gameDir.resolve(JAR);
        if (!Files.isRegularFile(jar) || !Arrays.equals(Files.readAllBytes(jar), bytes.toByteArray())) {
            Path tmp = gameDir.resolve(JAR + ".tmp");
            try {
                Files.write(tmp, bytes.toByteArray());
                Files.move(tmp, jar, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException x) {
                Files.deleteIfExists(tmp);
                if (!Files.isRegularFile(jar)) throw x;   // Windows keeps the running one open: the older guard does the same job
            }
        }
        return "-javaagent:" + JAR + "=" + modFolder(modJar) + "|" + cacheDir.toAbsolutePath();
    }

    /** The folder under mods/ that holds this jar (unsubscribing removes it), or the jar itself. */
    private static Path modFolder(Path jar) {
        for (Path p = jar.toAbsolutePath(); p.getParent() != null && p.getParent().getFileName() != null; p = p.getParent())
            if (p.getParent().getFileName().toString().equals("mods")) return p;
        return jar.toAbsolutePath();
    }

    private static void entry(JarOutputStream out, String name, byte[] data) throws IOException {
        var e = new JarEntry(name);
        e.setTime(946_684_800_000L);   // same input, same bytes
        out.putNextEntry(e);
        out.write(data);
        out.closeEntry();
    }
}
