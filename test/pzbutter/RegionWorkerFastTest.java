package pzbutter;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;

/** regionWorkerFast: oracle (same header bytes both ways) and probe (one underlying write, one underlying read, no spin). */
public final class RegionWorkerFastTest {
    static void run() throws Exception {
        headerBytesIdenticalAndFewCalls();
        stopWaitsWithoutSpinning();
        rewriteAnchors();
        System.out.println("RegionWorkerFastTest ok");
    }

    static void headerBytesIdenticalAndFewCalls() throws Exception {
        int[] writes = {0}, reads = {0};
        ByteArrayOutputStream stock = new ByteArrayOutputStream(), fast = new ByteArrayOutputStream();
        try (DataOutputStream a = new DataOutputStream(stock)) { a.writeInt(1); a.writeInt(10_000); for (int i = 0; i < 10_000; i++) a.writeInt(i * 31); }
        OutputStream counting = new OutputStream() {
            public void write(int b) { writes[0]++; fast.write(b); }
            public void write(byte[] b, int o, int l) { writes[0]++; fast.write(b, o, l); }
        };
        try (DataOutputStream b = new DataOutputStream(RegionWorkerFast.bufOut(counting))) { b.writeInt(1); b.writeInt(10_000); for (int i = 0; i < 10_000; i++) b.writeInt(i * 31); }
        assert java.util.Arrays.equals(stock.toByteArray(), fast.toByteArray());
        assert writes[0] <= 2 : writes[0];                       // stock: 40,000 single-byte writes
        InputStream src = new ByteArrayInputStream(stock.toByteArray()) {
            public int read() { reads[0]++; return super.read(); }
            public int read(byte[] b, int o, int l) { reads[0]++; return super.read(b, o, l); }
        };
        try (DataInputStream in = new DataInputStream(RegionWorkerFast.bufIn(src))) {
            in.readInt(); int n = in.readInt();
            for (int i = 0; i < n; i++) assert in.readInt() == i * 31;
        }
        assert reads[0] <= 4 : reads[0];                          // stock: 40,000
        InputStream already = new java.io.BufferedInputStream(src);
        assert RegionWorkerFast.bufIn(already) == already;
    }

    static void stopWaitsWithoutSpinning() throws Exception {
        Thread t = new Thread(() -> { try { Thread.sleep(300); } catch (InterruptedException e) { } });
        t.start();
        long spins = 0, t0 = System.nanoTime();
        while (RegionWorkerFast.alive(t)) spins++;
        assert spins <= 12 : spins;                               // 300 ms in 50 ms waits, not millions of spins
        assert !t.isAlive() && !RegionWorkerFast.alive(t);        // stop() twice: already finished
    }

    static void rewriteAnchors() throws Exception {
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(RegionWorkerFast.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = RegionWorkerFast.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null;
        int mine = 0, isAlive = 0;
        for (var mm : ClassFile.of().parse(out).methods()) if (mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i) {
                if (i.owner().asInternalName().equals("pzbutter/RegionWorkerFast")) mine++;
                if (i.name().equalsString("isAlive")) isAlive++;
            }
        assert mine == 3 && isAlive == 0 : mine + "/" + isAlive;
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert RegionWorkerFast.rewrite(out, ClassLoader.getSystemClassLoader()) == null;
        assert RegionWorkerFast.rewrite(RegionWorkerFastTest.class.getResourceAsStream("RegionWorkerFastTest.class").readAllBytes(), null) == null;
    }
}
