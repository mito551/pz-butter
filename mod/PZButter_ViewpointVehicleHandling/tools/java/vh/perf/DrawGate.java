package vh.perf;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * C1: `wt.immersive.SoftBody.uniforms(program, draws, index)` runs for every draw of Viewpoint's model pass (zombies and
 * players included). A draw with neither a structural snapshot nor a soft-body binding only writes the "off" uniforms
 * (zeros); when the previous call on this thread was such a draw on the same program, the call rewrites the same values
 * and is skipped. Proven at runtime: until `check` passes, those calls run and Viewpoint's uniform cache is compared
 * before and after (UniformState); one change switches C1 off.
 */
public final class DrawGate {
    public static final Gate gate = new Gate("drawGate");
    public static final Check check = new Check(gate, 2000);

    private static final MethodType LOOKUP = MethodType.methodType(Object.class, Object.class, int.class);
    private static MethodHandle snapshot, binding;

    /** Only the render thread draws; a call from another thread starts from no state. */
    private static Thread owner;
    private static Object lastProgram;
    private static boolean lastZero;

    private DrawGate() {}

    /** No structural snapshot and no soft-body binding for this draw: the target's own lookups. */
    public static boolean zero(Object draws, int index) throws Throwable {
        if (snapshot == null) init();
        return (Object) snapshot.invokeExact(draws, index) == null && (Object) binding.invokeExact(draws, index) == null;
    }

    private static void init() throws ReflectiveOperationException {
        Class<?> sr = Gate.cls("wt.immersive.StructuralRender"), sb = Gate.cls("wt.immersive.SoftBody");
        binding = MethodHandles.privateLookupIn(sb, MethodHandles.lookup())
                .findStatic(sb, "binding", MethodType.methodType(Gate.cls("wt.immersive.SoftBody$Binding"), Object.class, int.class)).asType(LOOKUP);
        snapshot = MethodHandles.privateLookupIn(sr, MethodHandles.lookup())
                .findStatic(sr, "snapshot", MethodType.methodType(Gate.cls("wt.immersive.StructuralRender$Snapshot"), Object.class, int.class)).asType(LOOKUP);
    }

    /** This zero draw follows a zero draw on the same program on this thread: it would write nothing new. */
    public static boolean repeat(Object program, boolean zero) {
        return zero && lastZero && lastProgram == program && owner == Thread.currentThread();
    }

    /** After a call that ran: what the program's "off" uniforms now hold. */
    public static void record(Object program, boolean zero) {
        owner = Thread.currentThread();
        lastProgram = program;
        lastZero = zero;
    }
}
