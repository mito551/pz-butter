package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.Random;
import java.util.Stack;

/** playerLosFast's rest: stamped stacks answer as plain stacks, also when two share a slot; the collected adds; the rewrites. */
final class LosFastTest {
    static final class Thing implements Stamped {
        private final int[] stamps = new int[SpottedStack.SLOTS];
        @Override public int[] pzb$spotGen() { return stamps; }
    }

    static void run() throws Exception {
        stampedStacksMatch();
        collectsInOrder();
        rewrites();
    }

    private static void stampedStacksMatch() {
        Random r = new Random(33);
        Object[] pool = new Object[30];
        for (int i = 0; i < pool.length; i++) pool[i] = i % 5 == 0 ? new Object() : new Thing();
        for (int run = 0; run < 150; run++) {
            Stack<Object>[] want = stacks(new Stack<>(), new Stack<>(), new Stack<>());
            Stack<Object>[] got = stacks(new SpottedStack<>(new Stack<>(), 0), new SpottedStack<>(new Stack<>(), 0), new SpottedStack<>(new Stack<>(), 1));
            for (int step = 0; step < 300; step++) {
                int k = r.nextInt(3), n = want[k].size();
                Object o = pool[r.nextInt(pool.length)];
                switch (r.nextInt(7)) {
                    case 0, 1 -> { want[k].add(o); got[k].add(o); }
                    case 2 -> { check(want[k].remove(o) == got[k].remove(o), "remove"); }
                    case 3 -> { if (n > 0) { int i = r.nextInt(n); want[k].set(i, o); got[k].set(i, o); } }
                    case 4 -> { if (r.nextInt(8) == 0) { want[k].clear(); got[k].clear(); } }
                    case 5 -> { var l = java.util.List.of(o, pool[r.nextInt(pool.length)]); want[k].addAll(l); got[k].addAll(l); }
                    default -> { if (r.nextInt(10) == 0) { @SuppressWarnings("unchecked") Stack<Object> c = (Stack<Object>) got[k].clone(); check(c.equals(want[k]) && c.contains(o) == want[k].contains(o), "clone"); } }
                }
                for (int j = 0; j < 3; j++) {
                    check(want[j].equals(got[j]), "elements " + run + "/" + step);
                    Object q = pool[r.nextInt(pool.length)];
                    check(want[j].contains(q) == got[j].contains(q) && want[j].indexOf(q) == got[j].indexOf(q), "membership " + run + "/" + step + " stack " + j);
                }
            }
        }
        SpottedStack<Object> own = new SpottedStack<>(new Stack<>(), 2);
        long before = SpottedStack.rebuilds;
        for (int i = 0; i < 200; i++) { Thing t = new Thing(); check(!own.contains(t), "fresh"); own.add(t); check(own.contains(t), "added"); if (i % 40 == 0) own.clear(); }
        check(SpottedStack.rebuilds == before, "the game's own operations never rebuild an owning stack");
    }

    @SafeVarargs
    private static Stack<Object>[] stacks(Stack<Object>... s) { return s; }

    private static void collectsInOrder() {
        boolean was = ZombiePatches.losGuard.on;
        Thread main = FrameClock.mainThread;
        try {
            ZombiePatches.losGuard.on = true;
            FrameClock.mainThread = Thread.currentThread();
            Stack<Object> list = new Stack<>(), other = new Stack<>();
            LosFast.collect(list, "a");
            LosFast.collect(list, "b");
            check(list.isEmpty(), "held until the flush");
            LosFast.flush();
            check(list.equals(java.util.List.of("a", "b")), "in order");
            LosFast.collect(list, "c");
            LosFast.collect(other, "d");
            check(list.equals(java.util.List.of("a", "b", "c")) && other.isEmpty(), "another list flushes the first");
            LosFast.flush();
            LosFast.flush();
            check(other.equals(java.util.List.of("d")), "once");
            ZombiePatches.losGuard.on = false;
            LosFast.collect(list, "e");
            check(list.size() == 4, "off: added at once");
        } finally {
            ZombiePatches.losGuard.on = was;
            FrameClock.mainThread = main;
        }
    }

    private static void rewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] player = LosFast.list(FastTest.bytes(LosFast.PLAYER + ".class"), l);
        verified(player, l, "player");
        check(count(player, "collect") >= 2 && count(player, "flush") >= 2, "collect " + count(player, "collect") + " flush " + count(player, "flush"));
        check(LosFast.list(player, l) == null, "twice");
        byte[] zombie = LosFast.sneak(FastTest.bytes(LosFast.ZOMBIE + ".class"), l);
        verified(zombie, l, "zombie");
        check(count(zombie, "sneakSpotMod") == 2 && count(zombie, "getSneakSpotMod") == 0, "both sight tests");
        byte[] moving = LosFast.stamps(FastTest.bytes(LosFast.MOVING + ".class"), l);
        verified(moving, l, "moving");
        var cm = ClassFile.of().parse(moving);
        check(cm.interfaces().stream().anyMatch(i -> i.asInternalName().equals("pzbutter/Stamped"))
            && cm.interfaces().size() == ClassFile.of().parse(FastTest.bytes(LosFast.MOVING + ".class")).interfaces().size() + 1, "interface added, the others kept");
        check(LosFast.stamps(moving, l) == null, "twice");
    }

    private static void verified(byte[] b, ClassLoader l, String what) {
        check(b != null, what + " rewritten");
        String bad = FastTransform.verifyError(b, l);
        check(bad == null, what + " verifies: " + bad);
    }

    private static int count(byte[] cf, String name) {
        int n = 0;
        for (var m : ClassFile.of().parse(cf).methods())
            if (m.code().isPresent()) for (var e : m.code().get()) if (e instanceof InvokeInstruction i && i.name().equalsString(name)) n++;
        return n;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("LosFastTest: " + what); }
}
