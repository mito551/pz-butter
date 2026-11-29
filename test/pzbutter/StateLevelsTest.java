package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;
import zombie.UpdateSchedulerSimulationLevel;
import zombie.ai.State;

/** stateMachineNoIter: the rewritten class, loaded beside the game's, answers as the game's does for the same states. */
final class StateLevelsTest {
    /** Defines StateMachine and its nested classes itself (the rewritten outer one), everything else comes from the test's loader. */
    static final class Own extends ClassLoader {
        private final byte[] outer;
        Own(byte[] outer) { super(StateLevelsTest.class.getClassLoader()); this.outer = outer; }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.equals("zombie.ai.StateMachine") && !name.startsWith("zombie.ai.StateMachine$")) return super.loadClass(name, resolve);
            Class<?> c = findLoadedClass(name);
            if (c != null) return c;
            byte[] b = name.equals("zombie.ai.StateMachine") ? outer : FastTest.bytes(name.replace('.', '/') + ".class");
            return defineClass(name, b, 0, b.length);
        }
    }

    static final class Level extends State {
        final UpdateSchedulerSimulationLevel level;
        Level(UpdateSchedulerSimulationLevel level) { super(false, false, false, false); this.level = level; }
        @Override public UpdateSchedulerSimulationLevel getMinimumSimulationLevel() { return level; }
    }

    static void run() throws Exception {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = StateLevels.rewrite(FastTest.bytes(StateLevels.OWNER + ".class"), l);
        check(out != null && FastTransform.verifyError(out, l) == null, "rewritten and verifies");
        check(StateLevels.rewrite(out, l) == null, "twice");
        check(StateLevels.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
        // In game StateMachine is loaded before premain (A/B 2026-11-29: "failed: loaded before premain"), so the rewrite has to
        // be one a retransform accepts: same fields, same methods
        check(shape(out).equals(shape(FastTest.bytes(StateLevels.OWNER + ".class"))), "same fields and methods as stock: " + shape(out));
        for (var r : Rewrites.ALL) if (r.key().equals("stateMachineNoIter")) check(!r.addsFields(), "registered as retransformable");
        sameAnswers(new Own(out).loadClass("zombie.ai.StateMachine"), Class.forName("zombie.ai.StateMachine"));
    }

    private static void sameAnswers(Class<?> ours, Class<?> stock) throws Exception {
        Random r = new Random(12);
        var levels = UpdateSchedulerSimulationLevel.values();
        State[] states = new State[levels.length];
        for (int i = 0; i < states.length; i++) states[i] = new Level(levels[i]);
        for (int run = 0; run < 400; run++) {
            State root = r.nextInt(8) == 0 ? null : states[r.nextInt(states.length)];
            State[] subs = new State[r.nextInt(5)];
            for (int i = 0; i < subs.length; i++) subs[i] = r.nextInt(3) == 0 ? null : states[r.nextInt(states.length)];
            Object a = make(ours, root, subs), b = make(stock, root, subs);
            Method get = ours.getMethod("getMinimumSimulationLevel");
            Object want = stock.getMethod("getMinimumSimulationLevel").invoke(b);
            check(get.invoke(a) == want, "run " + run + ": " + want);
        }
    }

    private static java.util.List<String> shape(byte[] cf) {
        var m = ClassFile.of().parse(cf);
        java.util.List<String> out = new java.util.ArrayList<>();
        m.fields().forEach(f -> out.add(f.fieldName().stringValue() + ":" + f.fieldType().stringValue()));
        m.methods().forEach(x -> out.add(x.methodName().stringValue() + x.methodType().stringValue()));
        java.util.Collections.sort(out);
        return out;
    }

    /** A machine holding these states, set up directly: the game's own writers need a whole character. */
    @SuppressWarnings("unchecked")
    private static Object make(Class<?> machine, State root, State[] subs) throws Exception {
        Constructor<?> c = machine.getDeclaredConstructors()[0];
        c.setAccessible(true);
        Object m = c.newInstance((Object) null);
        Field current = machine.getDeclaredField("currentState"), list = machine.getDeclaredField("subStates");
        current.setAccessible(true);
        list.setAccessible(true);
        current.set(m, root);
        Class<?> slot = Class.forName("zombie.ai.StateMachine$SubstateSlot", false, machine.getClassLoader());
        Constructor<?> sc = slot.getDeclaredConstructor(State.class);
        sc.setAccessible(true);
        for (State s : subs) ((List<Object>) list.get(m)).add(sc.newInstance(s));
        return m;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("StateLevelsTest: " + what); }
}
