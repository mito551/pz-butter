package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * mpZombieParseFast (audit N-01): NetworkZombiePacker (server) and NetworkZombieSimulator (client) ask
 * {@code cell.getZombieList().contains(zombie)} for every zombie of every packet; the list holds thousands of zombies, so each ask
 * walks it. A zombie is nearly always in it already. The answer comes from a remembered index per zombie: if
 * {@code list.get(index) == zombie} the zombie is in the list, exactly. When the hint is missing or stale (a removal shifted the list)
 * the real {@code contains} runs, and on a hit the index is refreshed by one {@code indexOf}, so a shift costs one scan per zombie, once.
 * The answer is always the stock answer. (The cell's objectList is a HashSet in 42.23: its contains was already O(1).)
 */
@On(Threads.Kind.ANY)
public final class ZombieParseFast {
    private ZombieParseFast() {}

    public static final Guard guard = new Guard("mpZombieParseFast");
    static final String[] CLASSES = {"zombie/popman/NetworkZombiePacker", "zombie/popman/NetworkZombieSimulator"};
    /** One remembered-index table per question site, so two lists never overwrite each other's hints. */
    static final class Hints {
        private final IdentityHashMap<Object, Integer> hint = new IdentityHashMap<>();
        private final Guard g;
        private final LongAdder work;
        Hints(Guard g, LongAdder work) { this.g = g; this.work = work; }

        synchronized void clear() { hint.clear(); }

        synchronized boolean has(ArrayList<?> list, Object o) {
            if (!g.on || o == null) return list.contains(o);
            Integer i = hint.get(o);
            int n = list.size();
            if (i != null && i < n && list.get(i) == o) { work.increment(); return true; }
            int at = list.indexOf(o);   // the stock answer (and where the element is, for next time)
            if (at < 0) { hint.remove(o); return false; }
            if (hint.size() > 4 * n + 1024) hint.clear();   // elements that left the list: the table does not grow without bound
            hint.put(o, at);
            return true;
        }
    }

    private static final Hints ZOMBIES = new Hints(guard, Work.counter("mpZombieParseFast"));

    @Guarded("guard")
    public static void init() { guard.arm(); WorldExitCleanup.register(ZombieParseFast::clear); }

    static void clear() { ZOMBIES.clear(); }

    /** {@code cell.getZombieList().contains(zombie)}. Public: the rewritten classes call it. */
    public static boolean has(ArrayList<?> list, Object zombie) { return ZOMBIES.has(list, zombie); }

    private static boolean isContains(java.lang.classfile.CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/util/ArrayList") && i.name().equalsString("contains")
            && i.type().equalsString("(Ljava/lang/Object;)Z");
    }

    /** Null unless parseZombie has exactly one ArrayList.contains call (the zombie list ask; the cell's object list is a HashSet), or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls) {
        ClassModel m = Rewrites.parseAs(bytes, cls);
        if (m == null) return null;
        int n = 0;
        for (var mm : m.methods())
            if (mm.methodName().equalsString("parseZombie") && mm.code().isPresent())
                for (var e : mm.code().get().elementList()) if (isContains(e)) n++;
        if (n != 1) return null;
        ClassDesc me = ClassDesc.of("pzbutter.ZombieParseFast");
        MethodTypeDesc t = MethodTypeDesc.of(ConstantDescs.CD_boolean, ClassDesc.of("java.util.ArrayList"), ConstantDescs.CD_Object);
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("parseZombie"), (cb, e) -> { if (isContains(e)) cb.invokestatic(me, "has", t); else cb.with(e); });
    }
}
