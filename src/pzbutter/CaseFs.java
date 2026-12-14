package pzbutter;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * C-319: mod art is named for Windows, where "Smoltvnew.png" finds smoltvnew.png; on a case-sensitive file system (native Linux) it does
 * not. {@link #fix} returns the path of the one entry that matches ignoring case when the exact path is missing, else the path as it
 * was. Viewpoint's resolver, PackPath.inside, runs its result through the patch below. Never on Windows or Wine (they match by
 * themselves), never when two entries differ only in case.
 */
@Uses({"modViewpoint"})
@On(Threads.Kind.ANY)
public final class CaseFs {
    private CaseFs() {}

    static final AddonGate GATE = new AddonGate(Addons.VP, "caseFs");
    static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    /** folder -> lower-cased name -> the names that lower-case to it; a folder is listed once per session. */
    private static final Map<Path, Map<String, List<String>>> LISTED = new ConcurrentHashMap<>();
    private static final int MAX_FOLDERS = 4096;
    public static final java.util.concurrent.atomic.AtomicLong fixed = new java.util.concurrent.atomic.AtomicLong();

    static Path fix(Path p) {
        if (WINDOWS || p == null || Files.exists(p)) return p;
        return fixCaseSensitive(p);
    }

    /** The case-insensitive match of p, component by component from the first missing one; p itself when there is none or it is ambiguous. */
    static Path fixCaseSensitive(Path p) {
        try {
            Path cur = p.isAbsolute() ? p.getRoot() : null;
            for (Path part : p) {
                Path next = cur == null ? part : cur.resolve(part);
                if (!Files.exists(next)) {
                    List<String> hits = cur == null ? List.of() : names(cur).getOrDefault(part.toString().toLowerCase(Locale.ROOT), List.of());
                    if (hits.size() != 1) return p;
                    next = cur.resolve(hits.get(0));
                }
                cur = next;
            }
            if (cur != null && !cur.equals(p)) fixed.incrementAndGet();
            return cur == null ? p : cur;
        } catch (IOException | RuntimeException e) {
            return p;
        }
    }

    private static Map<String, List<String>> names(Path dir) throws IOException {
        Map<String, List<String>> m = LISTED.get(dir);
        if (m != null) return m;
        m = new java.util.HashMap<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path e : ds) m.computeIfAbsent(e.getFileName().toString().toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(e.getFileName().toString());
        }
        if (LISTED.size() < MAX_FOLDERS) LISTED.put(dir, m);
        return m;
    }

    static void resetForTest() { LISTED.clear(); fixed.set(0); }

    /** Viewpoint's last step in resolving a pack file name: the file it asks for, found whatever its case. */
    @Patch(className = "viewpoint.platform.PackPath", methodName = "inside")
    public static class Inside {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) Path ret) {
            ret = CaseFs.inside(ret);
        }
    }

    public static Path inside(Path ret) {
        try { return GATE.on ? fix(ret) : ret; }
        catch (Throwable t) { GATE.fail(t); return ret; }
    }
}
