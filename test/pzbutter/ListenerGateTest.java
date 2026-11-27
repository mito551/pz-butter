package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.reflect.Constructor;

/** luaListenerGate: only a known event with an empty handler list is quiet; every overload is gated, also over the capture. */
final class ListenerGateTest {
    static void run() throws Exception {
        quietFollowsTheList();
        rewrites();
        ListenerGate.guard.on = false;
        check(!ListenerGate.silent("OnTick"), "off: nothing is quiet");
    }

    @SuppressWarnings("unchecked")
    private static void quietFollowsTheList() throws Exception {
        Constructor<zombie.Lua.Event> make = zombie.Lua.Event.class.getDeclaredConstructor(String.class, int.class);
        make.setAccessible(true);
        zombie.Lua.Event e = make.newInstance("pzbTest", 0);
        check(ListenerGate.quiet(e), "no handler");
        ((java.util.ArrayList<Object>) (java.util.ArrayList<?>) e.callbacks).add(null);
        check(!ListenerGate.quiet(e), "a handler, seen at once");
        e.callbacks.clear();
        check(ListenerGate.quiet(e) && !ListenerGate.quiet(null) && !ListenerGate.quiet("x"), "removed; an unknown event is the game's");
    }

    private static void rewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] stock = FastTest.bytes(PipeRewrites.EVENTS + ".class");
        byte[] out = ListenerGate.rewrite(stock, l);
        check(out != null && FastTransform.verifyError(out, l) == null, "verifies");
        check(gated(out) == 9, "all nine overloads: " + gated(out));
        byte[] both = ListenerGate.rewrite(PipeRewrites.eventCapture(stock, l), l);
        check(both != null && FastTransform.verifyError(both, l) == null && gated(both) == 9, "over the capture");
        for (var m : ClassFile.of().parse(both).methods())
            if (PipeRewrites.plainTrigger(m)) {
                var first = m.code().orElseThrow().elementList().stream().filter(x -> x instanceof InvokeInstruction).findFirst().orElseThrow();
                check(((InvokeInstruction) first).name().equalsString("silent"), "the gate comes first");
            }
        check(ListenerGate.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
    }

    private static int gated(byte[] cf) {
        int n = 0;
        for (var m : ClassFile.of().parse(cf).methods())
            if (PipeRewrites.plainTrigger(m) && m.code().orElseThrow().elementList().stream().anyMatch(e -> e instanceof InvokeInstruction i && i.name().equalsString("silent"))) n++;
        return n;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("ListenerGateTest: " + what); }
}
