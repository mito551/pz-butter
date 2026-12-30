package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * C-568, Viewpoint Immersive Weathers: the driven car is a net of over a thousand beams, and all of them are solved 7 times in each of the 600 steps
 * a second. The mod takes them in the order they were built, where nearly every beam shares a node with the one before it, so the processor
 * waits for each before it can start the next. Here beams that share no node are taken side by side; two that share one keep their order, so
 * every number comes out the same to the last bit. A division whose result never changes is kept as well.
 * Off for a comparison: {@code -Dpzbutter.vh.beamOrder=false}.
 */
public final class VhBeams {
    private VhBeams() {}

    static final String BODY = "wt/immersive/structure/NodeBeamBody";

    /** One body's beams in working order. */
    private static final class Plan {
        final int[] endA, endB, beam, a, b;   // the ends as they were; then by place in the order: the beam, and where its two nodes begin
        final double[] stiffness, give;       // as it was; 1 / (stiffness * h2) by place in the order
        double h2 = Double.NaN;

        Plan(int[] endA, int[] endB, int n) {
            this.endA = endA.clone(); this.endB = endB.clone();
            beam = new int[n]; a = new int[n]; b = new int[n]; stiffness = new double[n]; give = new double[n];
            int nodes = 0, rounds = 0;
            for (int i = 0; i < n; i++) nodes = Math.max(nodes, Math.max(endA[i], endB[i]) + 1);
            int[] free = new int[nodes], round = new int[n], start = new int[n + 1];   // round: the first one in which both nodes are done with earlier beams
            for (int i = 0; i < n; i++) {
                int r = round[i] = Math.max(free[endA[i]], free[endB[i]]);
                free[endA[i]] = free[endB[i]] = r + 1;
                rounds = Math.max(rounds, r + 1);
                start[r + 1]++;
            }
            for (int r = 1; r < rounds; r++) start[r] += start[r - 1];
            for (int i = 0; i < n; i++) { int at = start[round[i]]++; beam[at] = i; a[at] = endA[i] * 3; b[at] = endB[i] * 3; }
        }
    }

    private static final IdentityHashMap<int[], Plan> PLANS = new IdentityHashMap<>();
    private static final int MOST = 256;   // bodies: cars, doors, hoods
    private static int[] lastKey;
    private static Plan last;
    static { WorldExit.join("modViewpointVehicleHandling", VhBeams::clear).holds(PLANS::size); }

    private static Plan plan(int[] endA, int[] endB, double[] stiffness, int beams, double h2, int sweep) {
        Plan p = endA == lastKey ? last : PLANS.get(endA);
        if (sweep == 0 || p == null) {   // the ends of a beam and its stiffness are looked at once per step
            if (p == null || p.beam.length != beams || !Arrays.equals(p.endA, endA) || !Arrays.equals(p.endB, endB)) {
                if (PLANS.size() >= MOST) PLANS.clear();
                PLANS.put(endA, p = new Plan(endA, endB, beams));
            }
            if (p.h2 != h2 || !Arrays.equals(p.stiffness, 0, beams, stiffness, 0, beams)) {
                System.arraycopy(stiffness, 0, p.stiffness, 0, beams);
                for (int i = 0; i < beams; i++) p.give[i] = 1.0 / (stiffness[p.beam[i]] * h2);
                p.h2 = h2;
            }
        }
        lastKey = endA; last = p;
        return p;
    }

    /** One pass over the beams, forwards in even passes, backwards in odd ones. Returns the beam at which the mod's own loop goes on: none left, or 0 for all. Game thread only, like the solver. */
    public static int sweep(double[] pos, int[] endA, int[] endB, double[] inverseMass, double[] rest, double[] stiffness, double[] lambda, boolean[] broken, int beams, double h2, int sweep) {
        Plan p;
        try { p = plan(endA, endB, stiffness, beams, h2, sweep); }
        catch (RuntimeException e) { return 0; }
        int[] order = p.beam, as = p.a, bs = p.b;
        double[] gives = p.give;
        boolean back = (sweep & 1) != 0;
        for (int n = 0; n < beams; n++) {
            int at = back ? beams - 1 - n : n, i = order[at];
            if (broken[i]) continue;
            int a = as[at], b = bs[at];
            double x = pos[b] - pos[a], y = pos[b + 1] - pos[a + 1], z = pos[b + 2] - pos[a + 2];
            double len = Math.sqrt(x * x + y * y + z * z);
            if (len < 1.0E-9) continue;
            double give = gives[at], ma = inverseMass[a / 3], mb = inverseMass[b / 3], w = ma + mb;
            if (w <= 0) continue;
            double push = (-(len - rest[i]) - give * lambda[i]) / (w + give);
            lambda[i] += push;
            double k = push / len, ka = ma * k, kb = mb * k;
            pos[a] -= x * ka; pos[a + 1] -= y * ka; pos[a + 2] -= z * ka;
            pos[b] += x * kb; pos[b + 1] += y * kb; pos[b + 2] += z * kb;
        }
        return beams;
    }

    /** The world is left: no car of it is needed any more. */
    static void clear() { PLANS.clear(); lastKey = null; last = null; }

    /** The mod's loop as text, from its counter's start to the counter's step: another version with another formula is left alone. */
    static String text(List<Instruction> code, Opcode last) {
        var s = new StringBuilder();
        for (Instruction e : code) {
            s.append(e.opcode().name());
            switch (e) {
                case LoadInstruction l -> s.append(l.slot());
                case StoreInstruction l -> s.append(l.slot());
                case FieldInstruction f -> s.append(f.name().stringValue());
                case InvokeInstruction c -> s.append(c.name().stringValue());
                case ConstantInstruction c -> s.append(c.constantValue());
                default -> { }
            }
            s.append(' ');
            if (e.opcode() == last) break;
        }
        return s.toString();
    }

    static final int LOOP = 868025381;   // Immersive Weathers of 2026-12-30

    /** solveStep(h, world, sweep): h * h goes to slot 5, slot 7 counts the beams from 0. */
    static byte[] solve(byte[] bytes, ClassLoader loader) {
        if ("false".equalsIgnoreCase(System.getProperty("pzbutter.vh.beamOrder"))) return Miss.because("VhBeams.solve: switched off");
        ClassModel m = Rewrites.parseAs(bytes, BODY);
        if (m == null) return Miss.because("VhBeams.solve: m == null");
        var code = VhContacts.code(m, "solveStep", 3);
        int loop = text(code, Opcode.IINC).hashCode();
        if (loop != LOOP) return Miss.because("VhBeams.solve: another loop, " + loop);
        ClassDesc body = ClassDesc.ofInternalName(BODY), ds = ConstantDescs.CD_double.arrayType(), is = ConstantDescs.CD_int.arrayType(), zs = ConstantDescs.CD_boolean.arrayType(), i = ConstantDescs.CD_int, d = ConstantDescs.CD_double;
        boolean[] done = {false};
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("solveStep"), (cb, e) -> {
            if (!done[0] && e instanceof StoreInstruction s && s.slot() == 7) {
                done[0] = true;
                cb.pop().aload(0).getfield(body, "position", ds).aload(0).getfield(body, "endA", is).aload(0).getfield(body, "endB", is).aload(0).getfield(body, "inverseMass", ds)
                    .aload(0).getfield(body, "rest", ds).aload(0).getfield(body, "stiffness", ds).aload(0).getfield(body, "lambda", ds).aload(0).getfield(body, "broken", zs)
                    .aload(0).getfield(body, "beams", i).dload(5).iload(4)
                    .invokestatic(ClassDesc.of("pzbutter.VhBeams"), "sweep", MethodTypeDesc.of(i, ds, is, is, ds, ds, ds, ds, zs, i, d, i));
            }
            cb.with(e);
        });
    }
}
