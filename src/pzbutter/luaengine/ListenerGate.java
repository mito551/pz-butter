package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.HashMap;

/**
 * luaListenerGate (Plan 34 L-SILENT): an event nobody listens to returns from triggerEvent before its argument array is built,
 * and during parallel entity updates before it is recorded for replay. The event's own handler list is the live count, so a
 * handler added or removed is seen at the next raise, as in the game (whose Event.trigger returns at once for an empty list).
 * Only where the game runs the event right away: on the game thread, or for a batched update's event, which is replayed with
 * the listeners it would have had when raised. An event raised on another thread is queued by the game and stays so.
 */
@On(Threads.Kind.ANY)
public final class ListenerGate {
    private ListenerGate() {}

    static final Guard guard = new Guard("luaListenerGate");

    private static volatile HashMap<?, ?> events;

    /** First thing in each triggerEvent: true returns at once. An event the game does not know yet is the game's business. */
    public static boolean silent(String name) {
        if (!guard.on || name == null || !(Threads.main() || UpdateBatch.capturing())) return false;
        try {
            return quiet(map().get(name));
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    static boolean quiet(Object event) { return event instanceof zombie.Lua.Event e && e.callbacks.isEmpty(); }

    private static HashMap<?, ?> map() throws ReflectiveOperationException {
        HashMap<?, ?> m = events;
        if (m == null) {
            var f = zombie.Lua.LuaEventManager.class.getDeclaredField("EventMap");
            f.setAccessible(true);
            events = m = (HashMap<?, ?>) f.get(null);
        }
        return m;
    }

    /** Goes in front of every plain triggerEvent overload, and of what other rewrites put there (register it after them). */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(PipeRewrites.EVENTS)) return pzbutter.Miss.because("ListenerGate.rewrite: !m.thisClass().asInternalName().equals(PipeRewrites.EVENTS)");
        if (m.methods().stream().noneMatch(PipeRewrites::plainTrigger)) return pzbutter.Miss.because("ListenerGate.rewrite: m.methods().stream().noneMatch(PipeRewrites::plainTrigger)");
        guard.arm();   // the rewrite runs only when the key is on
        return FastTransform.classFile(loader).transformClass(m, java.lang.classfile.ClassTransform.transformingMethods(
            PipeRewrites::plainTrigger, (mb, me) -> {
                if (me instanceof java.lang.classfile.CodeModel code) mb.transformCode(code, new CodeTransform() {
                    @Override public void atStart(CodeBuilder cb) {
                        var go = cb.newLabel();
                        cb.aload(0).invokestatic(ClassDesc.of("pzbutter.ListenerGate"), "silent",
                              MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String))
                          .ifeq(go).return_().labelBinding(go);
                    }
                    @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
                });
                else mb.with(me);
            }));
    }
}
