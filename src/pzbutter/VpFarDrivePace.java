package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.function.IntSupplier;

import zombie.vehicles.BaseVehicle;

/**
 * P7.2 ({@code vpFarDrivePace}): while driving above {@value #DRIVE_KMH} km/h and Viewpoint's near-world waiting mesh
 * count ({@code viewpoint.platform.Profile.chunkWaiting}, published by {@code ChunkCache.update} right before
 * {@code FarWorld.update}) exceeds {@value #NEAR_QUEUE_THRESHOLD}, caps {@code FarWorld}'s main-thread frame budget
 * ({@code FarWorld.BUDGET}) to {@value #DRIVE_BUDGET_MS} ms so far-horizon LOD work does not compete with near road
 * meshes.
 */
@On(Threads.Kind.MAIN)
public final class VpFarDrivePace {
    private VpFarDrivePace() {}

    static final String CLS = "viewpoint/far/FarWorld";
    static final float DRIVE_KMH = 50.0f;
    static final int NEAR_QUEUE_THRESHOLD = 12;
    static final float DRIVE_BUDGET_MS = 0.5f;

    public static final Guard guard = Guard.auto("vpFarDrivePace");

    private static volatile boolean resolved;
    private static VarHandle waitingField;
    static IntSupplier queuedProbe = VpFarDrivePace::liveNearQueued;

    static boolean probeQueued(ClassLoader cl) {
        try {
            Class<?> prof = Class.forName("viewpoint.platform.Profile", false, cl);
            VarHandle vh = AddonGate.staticField(prof, "chunkWaiting", int.class);
            return vh != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int liveNearQueued() {
        if (!resolved) {
            resolved = true;
            try {
                waitingField = AddonGate.staticField(AddonGate.cls("viewpoint.platform.Profile"), "chunkWaiting", int.class);
            } catch (Throwable ignored) {
                waitingField = null;
            }
        }
        VarHandle vh = waitingField;
        if (vh == null) return 0;
        try { return (int) vh.get(); }
        catch (Throwable ignored) { waitingField = null; return 0; }
    }

    /** Pure budget rule: cap FarWorld budget to 0.5 ms when driving fast and near mesh queue is backed up. */
    static float effectiveBudgetMs(float stockMs, boolean drivingFast, int nearQueued) {
        if (drivingFast && nearQueued > NEAR_QUEUE_THRESHOLD) return Math.min(stockMs, DRIVE_BUDGET_MS);
        return stockMs;
    }

    /** Called in {@code FarWorld.updateWorld(Frame)} right after {@code BUDGET.get()}. */
    public static float budgetMs(float stockMs) {
        if (!guard.on) return stockMs;
        try {
            BaseVehicle v = VpDriveAhead.localVehicle();
            boolean fast = v != null && Math.abs(v.getCurrentSpeedKmHour()) > DRIVE_KMH;
            if (!fast) return stockMs;
            return effectiveBudgetMs(stockMs, true, queuedProbe.getAsInt());
        } catch (Throwable t) {
            guard.fail(t);
            return stockMs;
        }
    }

    /** Rewrites {@code FarWorld.updateWorld(Frame)} to clamp {@code BUDGET.get()} via {@link #budgetMs(float)}. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("VpFarDrivePace.rewrite: wrong class");
        int found = 0;
        for (var mm : m.methods()) {
            if (!mm.methodName().equalsString("updateWorld") || mm.code().isEmpty()) continue;
            boolean sawBudget = false;
            for (CodeElement e : mm.code().get()) {
                if (isBudgetField(e)) sawBudget = true;
                else if (sawBudget && isNumberGet(e)) { found++; sawBudget = false; }
                else if (!(e instanceof java.lang.classfile.PseudoInstruction)) sawBudget = false;
            }
        }
        if (found != 1) return Miss.because("VpFarDrivePace.rewrite: BUDGET.get() count=" + found);
        ClassDesc me = ClassDesc.of("pzbutter.VpFarDrivePace");
        MethodTypeDesc f1 = MethodTypeDesc.of(ConstantDescs.CD_float, ConstantDescs.CD_float);
        return Rewrites.apply(m, loader, mm -> mm.methodName().equalsString("updateWorld"), CodeTransform.ofStateful(() -> new CodeTransform() {
            boolean sawBudget;
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                cb.with(e);
                if (isBudgetField(e)) { sawBudget = true; return; }
                if (sawBudget && isNumberGet(e)) {
                    sawBudget = false;
                    cb.invokestatic(me, "budgetMs", f1);
                    return;
                }
                if (!(e instanceof java.lang.classfile.PseudoInstruction)) sawBudget = false;
            }
        }));
    }

    private static boolean isBudgetField(CodeElement e) {
        return e instanceof FieldInstruction f
            && f.opcode() == Opcode.GETSTATIC
            && f.owner().asInternalName().equals(CLS)
            && f.name().equalsString("BUDGET");
    }

    private static boolean isNumberGet(CodeElement e) {
        return e instanceof InvokeInstruction i
            && i.owner().asInternalName().equals("viewpoint/platform/LiveSettings$Number")
            && i.name().equalsString("get")
            && i.type().equalsString("()F");
    }

    static void resetForTest() {
        guard.on = false;
        queuedProbe = VpFarDrivePace::liveNearQueued;
    }
}
