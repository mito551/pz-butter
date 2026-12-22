package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.concurrent.locks.LockSupport;

/**
 * loaderCpuFixes, the streamer wait (Plan 33 I6): IsoWorld.init waits for the world streamer to run dry by sleeping 100 ms
 * between asks. Here the loading thread waits at most 2 ms, and the streamer wakes it as soon as it takes a job off its lists.
 * The game's loop asks again after every wait, so an early or spare wake changes nothing.
 */
@On(Threads.Kind.ANY)
public final class LoaderWait {
    private LoaderWait() {}

    static final long LONGEST_NANOS = 2_000_000;
    private static volatile Thread waiter;

    /** Stands where the wait loop called {@code Thread.sleep(millis)}. */
    public static void pause(long millis) throws InterruptedException {
        if (!VehicleZones.guard.on) {
            Thread.sleep(millis);
            return;
        }
        waiter = Thread.currentThread();
        try {
            LockSupport.parkNanos(LONGEST_NANOS);
        } finally {
            waiter = null;
        }
        if (Thread.interrupted()) throw new InterruptedException();   // what the sleep would have done
    }

    /** The streamer's thread, after it takes a job off a list. */
    public static void wake() {
        Thread w = waiter;
        if (w != null) LockSupport.unpark(w);
    }

    static final String WORLD = "zombie/iso/IsoWorld", STREAMER = "zombie/iso/WorldStreamer";
    private static final ClassDesc SELF = ClassDesc.of("pzbutter.LoaderWait");

    /** The sleep that directly follows the {@code isBusy} test becomes {@link #pause}. Null unless there is exactly one. */
    static byte[] world(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(WORLD)) return pzbutter.Miss.because("LoaderWait.world: !m.thisClass().asInternalName().equals(WORLD)");
        int sites = 0;
        for (var x : m.methods()) {
            if (x.code().isEmpty()) continue;
            boolean afterBusy = false;
            for (var e : x.code().get()) {
                if (isBusyTest(e)) afterBusy = true;
                else if (e instanceof InvokeInstruction i) {
                    if (afterBusy && isSleep(i)) sites++;
                    afterBusy = false;
                }
            }
        }
        if (sites != 1) return pzbutter.Miss.because("LoaderWait.world: sites != 1");
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(CodeTransform.ofStateful(() -> new CodeTransform() {
            boolean afterBusy;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, CodeElement e) {
                if (isBusyTest(e)) afterBusy = true;
                else if (e instanceof InvokeInstruction i) {
                    boolean mine = afterBusy && isSleep(i);
                    afterBusy = false;
                    if (mine) {
                        cb.invokestatic(SELF, "pause", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_long));
                        return;
                    }
                }
                cb.with(e);
            }
        })));
    }

    private static boolean isBusyTest(CodeElement e) {
        if (!(e instanceof InvokeInstruction i)) return false;
        String owner = i.owner().asInternalName();
        return owner.equals(STREAMER) && i.name().equalsString("isBusy")
            || owner.equals("pzbutter/CenterFirst") && i.name().equalsString("loadBusy");
    }

    private static boolean isSleep(InvokeInstruction i) {
        return i.owner().asInternalName().equals("java/lang/Thread") && i.name().equalsString("sleep") && i.type().equalsString("(J)V");
    }

    private static boolean isTake(CodeElement e) {
        if (!(e instanceof InvokeInstruction i)) return false;
        String owner = i.owner().asInternalName(), name = i.name().stringValue();
        return (owner.equals("java/util/Stack") || owner.equals("java/util/concurrent/ConcurrentLinkedQueue"))
            && (name.equals("pop") || name.equals("poll") || name.equals("remove") || name.equals("clear"));
    }

    static byte[] streamer(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(STREAMER)) return pzbutter.Miss.because("LoaderWait.streamer: !m.thisClass().asInternalName().equals(STREAMER)");
        var all = m.methods().stream().flatMap(x -> x.code().stream()).flatMap(c -> c.elementList().stream()).toList();
        if (all.stream().noneMatch(LoaderWait::isTake)) return pzbutter.Miss.because("LoaderWait.streamer: all.stream().noneMatch(LoaderWait::isTake)");
        if (all.stream().anyMatch(e -> e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/LoaderWait"))) return pzbutter.Miss.because("LoaderWait.streamer: all.stream().anyMatch(e -> e instanceof InvokeInstruction i && i.owner().asInternalName().");
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies((cb, e) -> {
            cb.with(e);
            if (isTake(e)) cb.invokestatic(SELF, "wake", MethodTypeDesc.of(ConstantDescs.CD_void));
        }));
    }
}
