package pzbutter;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import java.util.Set;
import java.util.TreeSet;

/**
 * Diagnostic (C-157, A1 early-load), on only with -Dpzbutter.diag.defs=1: logs every zombie.* class this transformer is offered, in order,
 * with the zombie.* classes that appeared in the JVM since the previous offer. A class defined inside another transformer is never offered,
 * so it shows up in "loaded since last" of a later line without an offer line of its own: the window names the class whose definition or
 * transformation loaded it. Full stacks for the three classes the A1 rewrites need at first definition. Never throws, returns null.
 */
final class DefDiag implements ClassFileTransformer {
    private static Instrumentation inst;
    private static Set<String> last = new java.util.HashSet<>();
    private static final Set<String> STACK = Set.of("zombie/iso/IsoGridSquare", "zombie/iso/IsoMovingObject", "zombie/characters/IsoGameCharacter");

    static void maybeStart(Instrumentation i) {
        if (i == null || System.getProperty("pzbutter.diag.defs") == null) return;
        try {
            inst = i;
            last = zombieLoaded();
            i.addTransformer(new DefDiag(), true);
            Log.say("defdiag on: " + last.size() + " zombie classes already loaded");
        } catch (Throwable t) { Log.say("defdiag " + t); }
    }

    private static Set<String> zombieLoaded() {
        Set<String> s = new java.util.HashSet<>();
        for (Class<?> c : inst.getAllLoadedClasses()) { String n = c.getName(); if (n.startsWith("zombie.")) s.add(n); }
        return s;
    }

    @Override public byte[] transform(Module m, ClassLoader l, String name, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        try {
            if (name == null || !name.startsWith("zombie/")) return null;
            Set<String> now = zombieLoaded(), added = new TreeSet<>(now);
            added.removeAll(last);
            last = now;
            added.remove(name.replace('/', '.'));
            Log.say("defdiag offered " + name + (redefining != null ? " RETRANSFORM" : "") + " thread=" + Thread.currentThread().getName()
                + (added.isEmpty() ? "" : " loaded since last: " + added));
            if (STACK.contains(name)) {
                StringBuilder sb = new StringBuilder("defdiag stack " + name + (redefining != null ? " RETRANSFORM" : "") + ":");
                int n = 0;
                for (StackTraceElement e : Thread.currentThread().getStackTrace()) {
                    String c = e.getClassName();
                    if (c.startsWith("java.lang.Thread") || c.startsWith("pzbutter.DefDiag")) continue;
                    sb.append("\n    ").append(e);
                    if (++n >= 40) break;
                }
                Log.say(sb.toString());
            }
        } catch (Throwable t) { /* diagnostic only */ }
        return null;
    }
}
