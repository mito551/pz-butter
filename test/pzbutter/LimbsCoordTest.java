package pzbutter;

import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;

/** Zombies Project Real Limbs owns stay on the stock path: its hooks do nothing off the game thread. */
public final class LimbsCoordTest {
    private LimbsCoordTest() {}

    /** Stands in for reallimbs.Hooks. */
    public static final class Hooks {
        static Object held;
        static boolean boom;
        public static boolean ours(String z) {
            if (boom) throw new IllegalStateException("boom");
            return z == held;
        }
    }

    static void run() throws Exception {
        LimbsCoord.use("no.such.Hooks");
        assert !LimbsCoord.owns("a") : "without Real Limbs no zombie is owned";

        LimbsCoord.use(Hooks.class.getName());
        Hooks.held = "a";
        assert LimbsCoord.owns("a") : "its zombie is owned";
        assert !LimbsCoord.owns("b") : "another zombie is not";
        Hooks.boom = true;
        assert LimbsCoord.owns("b") : "a failing query keeps the zombie on the stock path";
        Hooks.boom = false;
        LimbsCoord.use(String.class.getName());
        assert LimbsCoord.owns("b") : "a Real Limbs without the query keeps every zombie on the stock path";
        LimbsCoord.use("reallimbs.Hooks");

        asks(UpdateBatch.class, "ok");          // entityUpdateParallel
        asks(AnimBatch.class, "eligible");      // animBonesParallel
        asks(ZombiePatches.class, "decideSkip"); // zombieAnimDistantSkip, zombieBoneSkipOffscreen
        asks(ActionBatch.class, "queue");       // animatorParallel
        System.out.println("[LimbsCoordTest] ok");
    }

    private static void asks(Class<?> outer, String method) throws Exception {
        for (Class<?> c : outer.getNestMembers()) {
            try (InputStream in = ClassLoader.getSystemResourceAsStream(c.getName().replace('.', '/') + ".class")) {
                for (var m : ClassFile.of().parse(in.readAllBytes()).methods()) {
                    if (!m.methodName().equalsString(method) || m.code().isEmpty()) continue;
                    for (var e : m.code().get())
                        if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/LimbsCoord")
                                && i.name().equalsString("owns")) return;
                }
            }
        }
        throw new AssertionError(outer.getSimpleName() + "." + method + " does not ask LimbsCoord.owns");
    }
}
