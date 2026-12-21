package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;

/** vehicleParkedSyncSec: oracle (occupied, changed, first and overdue vehicles sync; a parked unchanged one waits) and probe (VehicleManager gets two calls, verifies, rewrites once). */
public final class VehicleParkedSyncTest {
    static void run() throws Exception {
        long t = 1_000_000L, p = 15_000L;
        assert VehicleParkedSync.due(false, 0, null, t, p) : "never synced";
        assert VehicleParkedSync.due(true, 5, new long[] {5, t}, t + 1000, p) : "occupied: every tick";
        assert !VehicleParkedSync.due(false, 0, new long[] {0, t}, t + 1000, p) : "parked and unchanged: waits";
        assert VehicleParkedSync.due(false, 0, new long[] {7, t}, t + 1000, p) : "just emptied: syncs at once";
        assert VehicleParkedSync.due(false, 0, new long[] {0, t}, t + p, p) : "overdue";
        boolean was = VehicleParkedSync.guard.on;
        VehicleParkedSync.guard.on = false;
        try {
            assert VehicleParkedSync.sync(null) : "guard off: always sync"; assert VehicleParkedSync.serverFlags(2, null) == (2 | 16384);
            Settings.load(SelfTest.write("enabled=true\ndefaultsRev=10\nvehicleParkedSyncSec=15\n"));
            VehicleParkedSync.init();
            assert VehicleParkedSync.guard.on : "a number above 0 arms the guard";
            Settings.load(SelfTest.write("enabled=true\ndefaultsRev=10\nvehicleParkedSyncSec=0\n"));
            VehicleParkedSync.init();
            assert !VehicleParkedSync.guard.on : "0 is stock";
        } finally { VehicleParkedSync.guard.on = was; }
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(VehicleParkedSync.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = VehicleParkedSync.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null : "anchors";
        int mine = 0;
        for (var mm : ClassFile.of().parse(out).methods()) if (mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/VehicleParkedSync")) mine++;
        assert mine == 2 : mine;
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert VehicleParkedSync.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        System.out.println("VehicleParkedSyncTest ok");
    }
}
