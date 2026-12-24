package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * vehicleParkedSyncSec (audit N-07): once a second the server flags every loaded vehicle for a passenger update (flag 16384) and a
 * client asks the server for the passengers of every vehicle it has loaded, parked or not. With the key above 0 a vehicle with
 * somebody in it, or whose occupants changed since its last sync, still syncs every second; an empty vehicle that has not changed
 * syncs once every N seconds. Entering or leaving a car is a change and syncs on the next tick.
 */
@On(Threads.Kind.ANY)
public final class VehicleParkedSync {
    private VehicleParkedSync() {}

    public static final Guard guard = new Guard("vehicleParkedSyncSec");
    static final String CLS = "zombie/vehicles/VehicleManager";
    private static final Map<Object, long[]> state = new WeakHashMap<>();   // vehicle -> {occupant hash, time of last sync}
    private static final LongAdder WORK = Work.counter("vehicleParkedSyncSec");

    @Guarded("guard")
    public static void init() {
        guard.on = Rewrites.on(guard.name);   // a number key: Guard.arm reads it as a flag, which "15" is not
        WorldExit.join("vehicleParkedSyncSec", () -> { synchronized (state) { state.clear(); } }).holds(state::size);
    }

    /** Pure decision: sync when occupied, when the occupants changed, when never synced, or when the period passed. */
    static boolean due(boolean occupied, int hash, long[] last, long now, long periodMs) {
        return occupied || last == null || last[0] != hash || now - last[1] >= periodMs;
    }

    private static int hashOf(zombie.vehicles.BaseVehicle v) {
        int h = 0;
        for (int i = 0, n = v.getMaxPassengers(); i < n; i++) { Object c = v.getCharacter(i); h = h * 31 + (c == null ? 0 : System.identityHashCode(c)); }
        return h;
    }

    /** True when {@code vehicle}'s passengers should be synced now. */
    @Guarded(value = "guard", orElse = "true", check = true)
    public static boolean sync(zombie.vehicles.BaseVehicle vehicle) {
        int sec = Settings.num("vehicleParkedSyncSec");
        if (sec <= 0 || vehicle == null) return true;
        try {
            long now = System.currentTimeMillis();
            int h = hashOf(vehicle);
            boolean occupied = h != 0;
            synchronized (state) {
                long[] last = state.get(vehicle);
                if (!due(occupied, h, last, now, sec * 1000L)) { WORK.increment(); return false; }
                if (last == null) state.put(vehicle, new long[] {h, now}); else { last[0] = h; last[1] = now; }
            }
            return true;
        } catch (Throwable t) { guard.fail(t); return true; }
    }

    /** Server: the new updateFlags value. Public: the rewritten class calls it. */
    public static int serverFlags(int flags, zombie.vehicles.BaseVehicle v) { return sync(v) ? flags | 16384 : flags; }

    /** Client: the request for vehicle {@code id}; flag 16384 requests may be skipped. Public: the rewritten class calls it. */
    public static void request(zombie.vehicles.VehicleManager m, short id, short flags) {
        if (flags == 16384 && guard.on) {
            try { if (!sync(m.getVehicleByID(id))) return; } catch (Throwable t) { guard.fail(t); }
        }
        m.sendVehicleRequest(id, flags);
    }

    private static boolean isFlags(CodeElement e) { return e instanceof ConstantInstruction c && c.constantValue() instanceof Integer i && i == 16384; }
    private static boolean isUpdateFlags(CodeElement e) { return e instanceof FieldInstruction f && f.opcode() == Opcode.GETFIELD && f.name().equalsString("updateFlags"); }
    private static boolean isDup(CodeElement e) { return e instanceof java.lang.classfile.instruction.StackInstruction d && d.opcode() == Opcode.DUP; }
    private static boolean isSend(CodeElement e) {
        return e instanceof InvokeInstruction i && i.name().equalsString("sendVehicleRequest") && i.owner().asInternalName().equals(CLS);
    }

    /** Null unless serverUpdate has the flag-or pattern once and clientUpdate one request, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return pzbutter.Miss.because("VehicleParkedSync.rewrite: m == null");
        int or = 0, req = 0;
        for (var mm : m.methods()) {
            if (mm.code().isEmpty()) continue;
            var els = mm.code().get().elementList().stream().filter(e -> e instanceof java.lang.classfile.Instruction).toList();   // no labels or line numbers between
            if (mm.methodName().equalsString("serverUpdate"))
                for (int i = 3; i + 1 < els.size(); i++) if (isFlags(els.get(i)) && isUpdateFlags(els.get(i - 1)) && isDup(els.get(i - 2)) && els.get(i - 3) instanceof LoadInstruction l && l.slot() > 0 && els.get(i + 1) instanceof java.lang.classfile.instruction.OperatorInstruction) or++;
            if (mm.methodName().equalsString("clientUpdate"))
                for (var e : els) if (isSend(e)) req++;
            for (var e : els) if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/VehicleParkedSync")) return pzbutter.Miss.because("VehicleParkedSync.rewrite: for (var e : els) if (e instanceof InvokeInstruction i && i.owner().asInternalName().equal");
        }
        if (or != 1 || req != 1) return pzbutter.Miss.because("VehicleParkedSync.rewrite: or != 1 || req != 1");
        ClassDesc me = ClassDesc.of("pzbutter.VehicleParkedSync");
        ClassDesc bv = ClassDesc.of("zombie.vehicles.BaseVehicle"), vm = ClassDesc.of("zombie.vehicles.VehicleManager");
        MethodTypeDesc server = MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int, bv);
        MethodTypeDesc client = MethodTypeDesc.of(ConstantDescs.CD_void, vm, ConstantDescs.CD_short, ConstantDescs.CD_short);
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("serverUpdate") || x.methodName().equalsString("clientUpdate"), new CodeTransform() {
            CodeElement p1, p2, p3;   // the three instructions before the current one
            boolean drop;             // the OperatorInstruction (ior) after the replaced constant
            @Override public void atStart(CodeBuilder cb) { p1 = p2 = p3 = null; drop = false; }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                CodeElement a = p1, b = p2, c = p3;
                if (e instanceof java.lang.classfile.Instruction) { p3 = p2; p2 = p1; p1 = e; }
                if (drop) { drop = false; if (e instanceof java.lang.classfile.instruction.OperatorInstruction) return; }
                if (isFlags(e) && a != null && isUpdateFlags(a) && isDup(b) && c instanceof LoadInstruction l && l.slot() > 0) {
                    cb.aload(l.slot()).invokestatic(me, "serverFlags", server);   // flags | 16384 becomes serverFlags(flags, vehicle)
                    drop = true;
                    return;
                }
                if (isSend(e)) { cb.invokestatic(me, "request", client); return; }
                cb.with(e);
            }
        });
    }
}
