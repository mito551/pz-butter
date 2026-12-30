package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.Instruction;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * C-372, Viewpoint Immersive Weathers: a car's doors and hood are soft bodies, and up to 24 times a tick every node of each is compared with every
 * triangle of the whole car body, whose surface is computed anew each time (12.6 % of the game thread on a drive, 2026-12-24). The triangles
 * that lie away from the panel are found first, once per step, and both loops step over them. Such a triangle fails the box test of every node
 * of the panel, so the contacts, and with them the motion, stay the same.
 * Off for a comparison: {@code -Dpzbutter.vh.panelNear=false}.
 */
public final class VhContacts {
    private VhContacts() {}

    static final String CONTACTS = "wt/immersive/structure/VehicleContacts", SURFACE = CONTACTS + "$Surface", WORLD = "wt/immersive/StructuralWorld";
    private static final String BODY = "wt/immersive/structure/NodeBeamBody";
    /** The skin the mod adds to a node's radius in its own box test. */
    private static final double SKIN = 0.025;
    /**
     * A contact moves the panel by 0.044 at most before the next node is looked at.
     * ponytail: a node pushed further than this within one 1/600 s step misses the triangles beyond until the next step.
     */
    private static final double ROOM = 0.1;

    private static boolean active;
    private static int[] next = {0};   // by place in the triangle list: the first place at or after it whose triangle is near
    private static byte[] side = {};

    /** Before the surface is built. Game thread only, like the solver. */
    public static void begin(double[] pos, double[] old, double[] radius, int nodes, double[] carPos, double[] carOld, int[] triangles) {
        active = false;
        try {
            double pad = 0;
            for (int i = 0; i < nodes; i++) pad = Math.max(pad, radius[i]);
            pad += SKIN + ROOM;
            int n = carPos.length / 3;
            if (side.length < n) side = new byte[n];
            Arrays.fill(side, 0, n, (byte) 0);
            for (int axis = 0; axis < 3; axis++) {
                double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
                for (int i = axis; i < nodes * 3; i += 3) { lo = Math.min(lo, Math.min(pos[i], old[i])); hi = Math.max(hi, Math.max(pos[i], old[i])); }
                lo -= pad; hi += pad;
                int above = 1 << axis, below = 8 << axis;
                for (int i = 0, k = axis; i < n; i++, k += 3)
                    side[i] |= (byte) ((Math.min(carPos[k], carOld[k]) > hi ? above : 0) | (Math.max(carPos[k], carOld[k]) < lo ? below : 0));
            }
            int len = triangles.length;
            if (next.length < len + 1) next = new int[len + 1];
            next[len] = len;
            for (int i = len - 3, near = len; i >= 0; i -= 3) {
                if ((side[triangles[i]] & side[triangles[i + 1]] & side[triangles[i + 2]]) == 0) near = i;
                next[i] = near;
            }
            active = true;
        } catch (RuntimeException e) { active = false; }   // every triangle, as the mod does it
    }

    public static void end() { active = false; }

    public static int next(int i) { return active ? next[i] : i; }

    /** The car against car pass has no panel and looks at every triangle. */
    public static int next(int i, Object panel) { return panel != null && active ? next[i] : i; }

    /**
     * StructuralWorld.box asks "is the distance to this wall or tile below the node's radius" for up to nine tiles per node and step; most lie
     * too far along one axis already. Then that axis answers (the caller only sees "not below r"), otherwise the same Math.hypot as before.
     */
    public static double hypot(double x, double z, double r) {
        double ax = Math.abs(x), az = Math.abs(z), far = r * (1 + 1e-12);   // above any rounding of the real one
        return ax > far ? ax : az > far ? az : Math.hypot(x, z);
    }

    private static final ClassDesc SELF = ClassDesc.of("pzbutter.VhContacts"), OBJ = ConstantDescs.CD_Object;
    private static final ClassDesc I = ConstantDescs.CD_int, D = ConstantDescs.CD_double;

    private static boolean call(CodeElement e, String owner, String name) {
        return e instanceof InvokeInstruction c && c.owner().asInternalName().equals(owner) && c.name().equalsString(name);
    }

    private static boolean load(CodeElement e, int slot) { return e instanceof LoadInstruction l && l.slot() == slot; }

    private static boolean triangles(CodeElement e) { return e instanceof FieldInstruction f && f.opcode() == Opcode.GETSTATIC && f.name().equalsString("TRIANGLES"); }

    /** The places of "i < TRIANGLES.length" with i in this slot: load, getstatic, arraylength, if_icmpge. */
    private static List<Integer> loops(List<Instruction> code, int slot) {
        var at = new ArrayList<Integer>();
        for (int i = 0; i + 3 < code.size(); i++)
            if (load(code.get(i), slot) && triangles(code.get(i + 1)) && code.get(i + 2).opcode() == Opcode.ARRAYLENGTH && code.get(i + 3).opcode() == Opcode.IF_ICMPGE) at.add(i);
        return at;
    }

    static List<Instruction> code(ClassModel m, String name, int params) {
        List<Instruction> r = null;
        for (var mm : m.methods()) if (mm.methodName().equalsString(name) && mm.methodTypeSymbol().parameterCount() == params && mm.code().isPresent()) {
            if (r != null) return List.of();
            r = new ArrayList<>();
            for (var e : mm.code().get().elementList()) if (e instanceof Instruction in) r.add(in);
        }
        return r == null ? List.of() : r;
    }

    private static long count(List<Instruction> code, String owner, String name) { return code.stream().filter(e -> call(e, owner, name)).count(); }

    private static boolean off() { return "false".equalsIgnoreCase(System.getProperty("pzbutter.vh.panelNear")); }

    /** Surface.build(body): slot 2 walks the triangles, slot 3 their numbers, 24 to a triangle. */
    static byte[] surface(byte[] bytes, ClassLoader loader) {
        if (off()) return Miss.because("VhContacts.surface: switched off");
        ClassModel m = Rewrites.parseAs(bytes, SURFACE);
        if (m == null) return Miss.because("VhContacts.surface: m == null");
        var build = code(m, "build", 1);
        var at = loops(build, 2);
        if (at.size() != 1 || count(build, "pzbutter/VhContacts", "next") != 0) return Miss.because("VhContacts.surface: another shape");
        var before = new CodeElement[1];
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("build"), (cb, e) -> {
            if (triangles(e) && load(before[0], 2)) cb.invokestatic(SELF, "next", MethodTypeDesc.of(I, I)).istore(2).iload(2).bipush(8).imul().istore(3).iload(2);
            if (e instanceof Instruction) before[0] = e;
            cb.with(e);
        });
    }

    /** box(position, at, radius, ...): the one distance in it. */
    static byte[] world(byte[] bytes, ClassLoader loader) {
        if (off()) return Miss.because("VhContacts.world: switched off");
        ClassModel m = Rewrites.parseAs(bytes, WORLD);
        if (m == null) return Miss.because("VhContacts.world: m == null");
        var box = code(m, "box", 9);
        int at = -1;
        for (int i = 0; i < box.size(); i++) if (call(box.get(i), "java/lang/Math", "hypot")) at = i;
        // hypot, store d, load d, load radius, compare, "d < radius": go on
        if (count(box, "java/lang/Math", "hypot") != 1 || at + 5 >= box.size() || !load(box.get(at + 3), 2) || box.get(at + 4).opcode() != Opcode.DCMPL || box.get(at + 5).opcode() != Opcode.IFLT)
            return Miss.because("VhContacts.world: another shape");
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("box"), (cb, e) -> {
            if (call(e, "java/lang/Math", "hypot")) cb.dload(2).invokestatic(SELF, "hypot", MethodTypeDesc.of(D, D, D, D));
            else cb.with(e);
        });
    }

    /** C-571: the pass against the game's other cars measures the driven car's box first, also when no other car is near (count 0): then there is nothing to do. */
    static byte[] cars(byte[] bytes, ClassLoader loader) {
        if ("false".equalsIgnoreCase(System.getProperty("pzbutter.vh.openGround"))) return Miss.because("VhContacts.cars: switched off");   // the switch of VhGround
        ClassModel m = Rewrites.parseAs(bytes, CARS);
        if (m == null) return Miss.because("VhContacts.cars: m == null");
        int shape = VhBeams.text(code(m, "project", 3), null).hashCode();
        if (shape != CARS_SHAPE) return Miss.because("VhContacts.cars: another shape, " + shape);
        boolean[] done = {false};
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("project"), (cb, e) -> {
            if (!done[0]) {
                done[0] = true;
                var go = cb.newLabel();
                cb.aload(0).getfield(ClassDesc.ofInternalName(CARS), "count", I).ifgt(go).return_().labelBinding(go);
            }
            cb.with(e);
        });
    }

    static final String CARS = "wt/immersive/NativeVehicleContacts";
    static final int CARS_SHAPE = -915153260;   // Immersive Weathers of 2026-12-30

    /** panel(panel, dt): slot 4 the panel's body, 6 the car's; nodes(a, b, surface, dt, panel): slots 12 and 13 as above, 6 the panel. */
    static byte[] contacts(byte[] bytes, ClassLoader loader) {
        if (off()) return Miss.because("VhContacts.contacts: switched off");
        ClassModel m = Rewrites.parseAs(bytes, CONTACTS);
        if (m == null) return Miss.because("VhContacts.contacts: m == null");
        var panel = code(m, "panel", 2);
        var nodes = code(m, "nodes", 5);
        var at = loops(nodes, 12);
        int b = -1;
        for (int i = 1; i < panel.size(); i++) if (call(panel.get(i), SURFACE, "build")) b = i;
        if (at.size() != 1 || b < 0 || !load(panel.get(b - 1), 6) || count(panel, SURFACE, "build") != 1 || count(panel, CONTACTS, "nodes") != 1
            || !(panel.get(2) instanceof StoreInstruction st && st.slot() == 4) || count(panel, "pzbutter/VhContacts", "begin") != 0)
            return Miss.because("VhContacts.contacts: another shape");
        var before = new CodeElement[1];   // the loop's test is the only place where TRIANGLES follows the counter
        ClassDesc body = ClassDesc.ofInternalName(BODY), ds = D.arrayType(), is = I.arrayType();
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("panel") || x.methodName().equalsString("nodes") && x.methodTypeSymbol().parameterCount() == 5, (cb, e) -> {
            if (call(e, SURFACE, "build"))
                cb.aload(4).getfield(body, "position", ds).aload(4).getfield(body, "old", ds).aload(4).getfield(body, "radius", ds).aload(4).getfield(body, "nodes", I)
                    .aload(6).getfield(body, "position", ds).aload(6).getfield(body, "old", ds).getstatic(ClassDesc.ofInternalName(CONTACTS), "TRIANGLES", is)
                    .invokestatic(SELF, "begin", MethodTypeDesc.of(ConstantDescs.CD_void, ds, ds, ds, I, ds, ds, is));
            if (triangles(e) && load(before[0], 12)) cb.aload(6).invokestatic(SELF, "next", MethodTypeDesc.of(I, I, OBJ)).istore(12).iload(12).bipush(8).imul().istore(13).iload(12);
            if (e instanceof Instruction) before[0] = e;
            cb.with(e);
            if (call(e, CONTACTS, "nodes") && ((InvokeInstruction) e).typeSymbol().parameterCount() == 5) cb.invokestatic(SELF, "end", ConstantDescs.MTD_void);
        });
    }
}
