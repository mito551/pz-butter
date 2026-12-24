package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Every frame Viewpoint copies the walls, floors and rooms of 1,280 chunk levels around the camera into the frame's floor plan. Here a plan that was
 * filled for the same place keeps its content while no layout was put, taken away or cleared since. Each of the three frames has its own plan.
 * Held (off): {@code -Dpzbutter.vp.floorPlansDirty=true} or {@code overrides=+vp.floorPlansDirty}.
 */
public final class VpFloorPlans {
    private VpFloorPlans() {}

    static final String PLANS = "viewpoint/light/FloorPlans", LAYOUTS = "viewpoint/light/LightLayouts", PLAN = "viewpoint/render/PlanSnapshot";
    public static final AddonGate gate = AddonGate.held(Addons.VP, "floorPlansDirty");

    /** 0 until the first change: should LightLayouts keep its own code while FloorPlans got ours, nothing is ever skipped. */
    private static volatile long generation;
    private static final Object[] plans = new Object[4];
    private static final long[] filled = new long[4 * 4];
    private static int next;

    static { WorldExit.join("modViewpoint", VpFloorPlans::reset).holds(() -> plans[0] == null ? 0 : 1); }

    /** After any change of LightLayouts' two maps. */
    public static void bump() { generation++; }

    /** The plan holds this place already. Otherwise it is noted as holding it: the caller fills it now. Main thread. */
    public static boolean unchanged(Object plan, int x, int y, int level) {
        long g = generation;
        if (!gate.on || g == 0) return false;
        int i = 0;
        while (i < plans.length && plans[i] != plan) i++;
        if (i == plans.length) {
            i = next;
            next = (next + 1) % plans.length;
            plans[i] = plan;
            filled[i * 4 + 3] = 0;
        }
        i *= 4;
        if (filled[i + 3] == g && filled[i] == x && filled[i + 1] == y && filled[i + 2] == level) return true;
        filled[i] = x; filled[i + 1] = y; filled[i + 2] = level; filled[i + 3] = g;
        return false;
    }

    static void reset() { java.util.Arrays.fill(plans, null); java.util.Arrays.fill(filled, 0); next = 0; generation = 0; }

    private static final ClassDesc SELF = ClassDesc.of("pzbutter.VpFloorPlans");

    /** Every method that changes the maps says so before it returns. */
    static byte[] rewriteLayouts(byte[] bytes, ClassLoader loader) {
        var m = Rewrites.parseAs(bytes, LAYOUTS);
        if (m == null) return Miss.because("VpFloorPlans: not " + LAYOUTS);
        var changes = java.util.Set.of("put", "remove", "removeIf", "clear", "putAll", "replace");
        var writers = new java.util.TreeSet<String>();
        for (var mm : m.methods()) if (mm.code().isPresent()) for (var e : mm.code().get().elementList())
            if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("viewpoint/platform/LongMap") && changes.contains(i.name().stringValue())) writers.add(mm.methodName().stringValue());
        if (!writers.toString().equals("[clear, forget, mapped, put, unmapped]")) return Miss.because("VpFloorPlans: the layouts are changed in " + writers);
        for (String w : writers) bytes = Edit.in(bytes, loader, LAYOUTS, w, Edit.at(Edit.atLeast(1), new Edit.Spot("return", e -> e instanceof java.lang.classfile.instruction.ReturnInstruction),
            (cb, e, n) -> cb.invokestatic(SELF, "bump", ConstantDescs.MTD_void).with(e)));
        return bytes;
    }

    /** snapshot: slot 2 the plan; the copying lies between "level = ..." and BuildingInterior.rooms. */
    static byte[] rewritePlans(byte[] bytes, ClassLoader loader) {
        var m = Rewrites.parseAs(bytes, PLANS);
        if (m == null) return Miss.because("VpFloorPlans: not " + PLANS);
        var code = VpSteps.code(m, "snapshot");
        int from = VpSteps.find(code, 0, Edit.field(Opcode.PUTFIELD, PLAN, "level")) + 1, to = VpSteps.find(code, from, Edit.call("viewpoint/light/BuildingInterior", "rooms", null)) - 2;
        if (from < 1 || to < from || code.get(from).opcode() != Opcode.ICONST_0 || code.get(to).opcode() != Opcode.ALOAD_2 || code.get(to - 1).opcode() != Opcode.GOTO
            || code.subList(from, to).stream().filter(e -> e.opcode() == Opcode.AASTORE).count() != 4) return Miss.because("VpFloorPlans: another shape of snapshot");
        var i = ConstantDescs.CD_int;
        var plan = ClassDesc.ofInternalName(PLAN);
        return VpSteps.apply(m, loader, "snapshot", () -> new VpSteps.Step() {
            java.lang.classfile.Label filled;
            @Override public boolean keep(java.lang.classfile.CodeBuilder cb, int n) {
                if (n == from) cb.aload(2).aload(2).getfield(plan, "chunkX", i).aload(2).getfield(plan, "chunkY", i).aload(2).getfield(plan, "level", i)
                    .invokestatic(SELF, "unchanged", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object, i, i, i)).ifne(filled = cb.newLabel());
                if (n == to) cb.labelBinding(filled);
                return true;
            }
        });
    }
}
