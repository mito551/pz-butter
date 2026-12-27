package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayDeque;

/**
 * zombieSpawnSpread (Plan 34 Z-SPAWN, Parity, timing only). ZombiePopulationManager.updateMain turns the native population's new zombies real in
 * one step (addZombieStanding / addZombieMoving: construction and dressing). The two call sites are swapped for the static methods here (the same
 * arguments with the manager in front): a zombie far from every player is queued and created oldest first under a per-frame budget that grows so a
 * backlog drains within zombieSpawnDrainFrames (up to zombieSpawnMaxUs); one within zombieSpawnNear squares of a player is created at once, nothing
 * waits longer than zombieSpawnMaxAgeMs, and for zombieSpawnLoadMs after the first update everything is created at once. The add methods check the
 * square when they run, so a later creation is as valid as an early one (a refused one goes back to the native list). Single player only.
 * Exactness: the same zombies a few frames later; random draws shift in the sequence. With zombieSpawnShells above 0 (and slackWork with a frame cap) spare time also pre-builds zombies for the spawns to take.
 */
public final class ZombieSpawn {
    private ZombieSpawn() {}

    public static final Guard guard = new Guard("zombieSpawnSpread");
    static final String ZPM = "zombie/popman/ZombiePopulationManager";

    record Item(Object self, boolean moving, float x, float y, float z, zombie.iso.IsoDirections dir, int a, zombie.popman.ZombieStateFlags flags, int b, int c, int d, long ns) {}

    static final ArrayDeque<Item> queue = new ArrayDeque<>();
    static long budgetUs = 600, maxUs = 1500, near = 25, maxAgeNs = 3_000_000_000L, loadNs = 3_000_000_000L;
    static int drainFrames = 240;
    static long firstNs, avgCostNs = 150_000;
    /** Test seams. */
    static java.util.function.LongSupplier clock = System::nanoTime;
    static java.util.function.BooleanSupplier single = () -> !zombie.network.GameClient.client && !zombie.network.GameServer.server;
    private static final java.util.function.BiPredicate<Float, Float> DEFAULT_NEAR = ZombieSpawn::nearAnyPlayer;
    private static final java.util.function.Consumer<Item> DEFAULT_CREATOR = ZombieSpawn::create;
    static java.util.function.BiPredicate<Float, Float> nearPlayer = DEFAULT_NEAR;
    static java.util.function.Consumer<Item> creator = DEFAULT_CREATOR;

    // zombieSpawnShells (the plan's Beat): the game takes a new zombie from its reuse queue before it constructs one, so spare frame time
    // fills that queue with never-used zombies, made the way a returned one is left (resetForReuse, then addToReusable).
    static int shells;
    static java.util.function.IntSupplier pooled = () -> zombie.VirtualZombieManager.instance.reusableZombiesSize();
    static Runnable shellMaker = ZombieSpawn::makeShell;
    static final SlackWork.Cost shellCost = new SlackWork.Cost();
    static long shellsMade;

    static final SlackWork.Producer SHELLS = new SlackWork.Producer() {
        @Override public boolean pending() {
            return guard.on && shells > 0 && firstNs != 0 && clock.getAsLong() - firstNs >= loadNs && single.getAsBoolean() && pooled.getAsInt() < shells;
        }
        @Override public long nextCostNs() { return shellCost.seen() ? shellCost.estimate() : avgCostNs; }
        @Override public int ageFrames() { return 0; }
        @Override public int maxWaitFrames() { return Integer.MAX_VALUE; }   // spare time only: a full frame builds no shell

        @Override public void runOne() {
            long t0 = clock.getAsLong();
            shellMaker.run();
            shellCost.learn(clock.getAsLong() - t0);
            shellsMade++;
        }

        @Override public String toString() { return "zombieSpawnShells"; }
    };

    private static void makeShell() {
        var z = new zombie.characters.IsoZombie(zombie.iso.IsoWorld.instance.currentCell);
        z.resetForReuse();
        zombie.VirtualZombieManager.instance.addToReusable(z);
    }

    static void init() {
        WorldExit.join("zombieSpawnSpread", queue::clear).holds(queue::size);
        guard.arm();
        shells = Settings.num("zombieSpawnShells");
        shellCost.forget();
        budgetUs = 600;
        maxUs = 1500;
        drainFrames = 240;
        near = 25;
        maxAgeNs = 3000 * 1_000_000L;
        loadNs = 3000 * 1_000_000L;
        queue.clear();
        firstNs = 0;
        burstOn = guard.on && Settings.flag("burstGovernor");
        heavyNow = false;
        heavyRun = 0;
        lastStepNs = 0;
    }

    // ---- burstGovernor (Plan 34 Z-BURST, Parity) ----

    /** A step is heavy when it began more than 1 ms after the cap slot of the previous one (the previous step ran long). */
    static boolean heavy(long sinceLastStepNs, long capNs) { return capNs > 0 && sinceLastStepNs > capNs + 1_000_000L; }

    static volatile boolean burstOn, heavyNow;
    static long lastStepNs;
    static int heavyRun;
    static final long HEAVY_BUDGET_NS = 150_000;

    /** updateMain entry, once a step: decides heavy, counts the run of heavy steps. */
    static void step(long now, long capNs) {
        boolean h = lastStepNs != 0 && heavy(now - lastStepNs, capNs);
        lastStepNs = now;
        heavyNow = h;
        heavyRun = h ? heavyRun + 1 : 0;
    }

    /** The cull may promote new models in this step: always when light, in every 4th heavy step otherwise. */
    public static boolean modelAddsAllowed() { return !(burstOn && heavyNow) || heavyRun % 4 == 0; }

    /** The frame's budget: the base, raised to what drains the backlog in drainFrames, never over the maximum. */
    static long budgetNs(int backlog, long costNs, int frames, long baseNs, long maxNs) {
        long need = (long) Math.ceil(backlog / (double) Math.max(1, frames)) * costNs;
        return Math.min(maxNs, Math.max(baseNs, need));
    }

    static boolean nearAnyPlayer(float x, float y) {
        for (var p : zombie.characters.IsoPlayer.players) {
            if (p == null) continue;
            float dx = p.getX() - x, dy = p.getY() - y;
            if (dx * dx + dy * dy <= (float) near * near) return true;
        }
        return false;
    }

    private static long deferNow(float x, float y) {
        if (!guard.on || !single.getAsBoolean()) return 0;
        long now = clock.getAsLong();
        if (firstNs == 0) firstNs = now;
        if (now - firstNs < loadNs) return 0;
        var np = nearPlayer;
        boolean near = (np == DEFAULT_NEAR) ? nearAnyPlayer(x, y) : np.test(x, y);
        return near ? 0 : now;
    }

    public static void standing(Object self, float x, float y, float z, zombie.iso.IsoDirections dir, int a, zombie.popman.ZombieStateFlags flags, int b) {
        try {
            long now = deferNow(x, y);
            if (now != 0) { queue.add(new Item(self, false, x, y, z, dir, a, flags, b, 0, 0, now)); return; }
        } catch (Throwable t) { guard.fail(t); }
        var cr = creator;
        if (cr == DEFAULT_CREATOR) createStanding(self, x, y, z, dir, a, flags, b);
        else cr.accept(new Item(self, false, x, y, z, dir, a, flags, b, 0, 0, 0));
    }

    public static void moving(Object self, float x, float y, float z, zombie.iso.IsoDirections dir, int a, zombie.popman.ZombieStateFlags flags, int b, int c, int d) {
        try {
            long now = deferNow(x, y);
            if (now != 0) { queue.add(new Item(self, true, x, y, z, dir, a, flags, b, c, d, now)); return; }
        } catch (Throwable t) { guard.fail(t); }
        var cr = creator;
        if (cr == DEFAULT_CREATOR) createMoving(self, x, y, z, dir, a, flags, b, c, d);
        else cr.accept(new Item(self, true, x, y, z, dir, a, flags, b, c, d, 0));
    }

    /** updateMain entry: create the oldest queued zombies under the budget; the aged ones regardless of it. */
    public static void drain(Object self) {
        if (!burstOn && shells <= 0 && queue.isEmpty()) return;
        try {
            long start = clock.getAsLong();
            if (burstOn && guard.on) step(start, SlackWork.active() ? SlackWork.capNs() : 0);
            if (shells > 0 && guard.on) SlackWork.register(SHELLS);
            if (queue.isEmpty()) return;
            long budget = budgetNs(queue.size(), avgCostNs, drainFrames, budgetUs * 1000L, maxUs * 1000L);
            if (burstOn && heavyNow) budget = Math.min(budget, HEAVY_BUDGET_NS);   // a heavy step creates little, the aged ones still come
            int made = 0;
            long now = start;
            var cr = creator;
            while (!queue.isEmpty()) {
                Item it = queue.peekFirst();
                boolean aged = now - it.ns >= maxAgeNs;
                if (!aged && (now - start >= budget || made > 0 && !FrameBudget.take(FrameBudget.Lane.SPAWN, avgCostNs))) break;
                queue.pollFirst();
                long t0 = now;
                cr.accept(it);
                now = clock.getAsLong();
                long dt = now - t0;
                avgCostNs += (dt - avgCostNs) >> 3;
                FrameBudget.spent(FrameBudget.Lane.SPAWN, dt);
                made++;
            }
        } catch (Throwable t) { guard.fail(t); flush(); }
    }

    /** Off or failed: nothing may stay queued. */
    static void flush() {
        Item it;
        while ((it = queue.pollFirst()) != null) { try { creator.accept(it); } catch (Throwable ignored) { } }
    }

    private static final class H {
        static final java.lang.invoke.MethodHandle STANDING, MOVING;
        static {
            try {
                var l = Game.lookup(zombie.popman.ZombiePopulationManager.class);
                STANDING = l.findVirtual(zombie.popman.ZombiePopulationManager.class, "addZombieStanding", java.lang.invoke.MethodType.methodType(void.class, float.class, float.class, float.class, zombie.iso.IsoDirections.class, int.class, zombie.popman.ZombieStateFlags.class, int.class));
                MOVING = l.findVirtual(zombie.popman.ZombiePopulationManager.class, "addZombieMoving", java.lang.invoke.MethodType.methodType(void.class, float.class, float.class, float.class, zombie.iso.IsoDirections.class, int.class, zombie.popman.ZombieStateFlags.class, int.class, int.class, int.class));
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
    }

    private static void createStanding(Object self, float x, float y, float z, zombie.iso.IsoDirections dir, int a, zombie.popman.ZombieStateFlags flags, int b) {
        try { H.STANDING.invokeExact((zombie.popman.ZombiePopulationManager) self, x, y, z, dir, a, flags, b); }
        catch (Throwable t) { throw new RuntimeException(t); }
    }

    private static void createMoving(Object self, float x, float y, float z, zombie.iso.IsoDirections dir, int a, zombie.popman.ZombieStateFlags flags, int b, int c, int d) {
        try { H.MOVING.invokeExact((zombie.popman.ZombiePopulationManager) self, x, y, z, dir, a, flags, b, c, d); }
        catch (Throwable t) { throw new RuntimeException(t); }
    }

    private static void create(Item it) {
        if (it.moving) createMoving(it.self, it.x, it.y, it.z, it.dir, it.a, it.flags, it.b, it.c, it.d);
        else createStanding(it.self, it.x, it.y, it.z, it.dir, it.a, it.flags, it.b);
    }

    // ---- the rewrite ----

    /** updateMain: the two add calls go to this class, and the queue is drained at entry. Null unless both calls and the method are found once. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ZPM)) return pzbutter.Miss.because("ZombieSpawn.rewrite: !m.thisClass().asInternalName().equals(ZPM)");
        ClassDesc self = ClassDesc.ofInternalName(ZPM), zs = ClassDesc.of("pzbutter.ZombieSpawn");
        int[] seen = new int[3];
        CodeTransform t = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { cb.aload(0).invokestatic(zs, "drain", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object)); seen[2]++; }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof InvokeInstruction ii && ii.opcode() == java.lang.classfile.Opcode.INVOKEVIRTUAL && ii.owner().asInternalName().equals(ZPM)
                        && (ii.name().equalsString("addZombieStanding") || ii.name().equalsString("addZombieMoving"))) {
                    boolean standing = ii.name().equalsString("addZombieStanding");
                    seen[standing ? 0 : 1]++;
                    cb.invokestatic(zs, standing ? "standing" : "moving", ii.typeSymbol().insertParameterTypes(0, ConstantDescs.CD_Object).changeReturnType(ConstantDescs.CD_void));
                    return;
                }
                cb.with(e);
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof MethodModel mm && mm.code().isPresent() && mm.methodName().equalsString("updateMain") && mm.methodType().equalsString("()V")) {
                cb.transformMethod(mm, MethodTransform.transformingCode(t));
                return;
            }
            cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, body);
        return seen[0] == 1 && seen[1] == 1 && seen[2] == 1 ? out : null;
    }
}
