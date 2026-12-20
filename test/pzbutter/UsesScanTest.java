package pzbutter;

import java.util.Set;
import java.util.TreeSet;

/** Arch Task 5: every Key a Patch Holder's bytecode reads is named by its @Uses (directly or through its unit's key). */
final class UsesScanTest {
    private UsesScanTest() {}

    /** Holders whose @Uses is deliberately short: LoadMods is read-only on exit, so an overlap must not switch the modules it calls into off. */
    private static final Set<String> READ_ONLY = Set.of("LuaPatches.LoadMods");

    static void run() {
        java.util.List<String> bad = new java.util.ArrayList<>();
        for (Class<?> outer : ModCompat.OUTERS)
            for (Class<?> c : outer.getDeclaredClasses()) {
                if (!c.isAnnotationPresent(me.zed_0xff.zombie_buddy.Patch.class) || READ_ONLY.contains(outer.getSimpleName() + "." + c.getSimpleName())) continue;
                Set<String> uses = Set.of(ModCompat.keysOf(c));
                Set<String> missing = new TreeSet<>();
                for (String k : HolderKeys.reads(c)) {
                    if (uses.contains(k)) continue;
                    Keys.Key key = Keys.BY_NAME.get(k);
                    if (key != null && key.unit() != null && uses.contains(key.unit().key())) continue;
                    missing.add(k);
                }
                if (!missing.isEmpty()) bad.add(outer.getSimpleName() + "." + c.getSimpleName() + ": missing " + String.join(",", missing));
            }
        if (!bad.isEmpty()) throw new AssertionError("UsesScanTest: " + bad.size() + " holders read Keys their @Uses does not name:\n  " + String.join("\n  ", bad));
        System.out.println("[test] UsesScanTest ok");
    }
}
