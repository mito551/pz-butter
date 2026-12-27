package pzbutter;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import zombie.iso.zones.Zone;

/** zoneListTurns: a world save beside a thread that loads chunks (it registers forage zones) on the real IsoMetaGrid: the game's own fails, ours does not. */
public final class ZoneListTurnsTest {
    static final String CLS = "zombie.iso.IsoMetaGrid";

    public static void run() throws Exception {
        byte[] stock;
        try (var s = ClassLoader.getSystemResourceAsStream(CLS.replace('.', '/') + ".class")) { stock = s.readAllBytes(); }
        byte[] ours = Rewrites.ALL.stream().filter(r -> r.key().equals("zoneListTurns")).findFirst().orElseThrow().fn().apply(stock, ClassLoader.getSystemClassLoader());
        assert ours != null;
        String turns = locking(ours);
        assert turns.equals("addZone removeZone saveZone") : "take turns: " + turns;
        assert ownFlags(ours).equals(ownFlags(stock)) : "a class that is already loaded refuses changed method flags";
        assert failures(stock, 10_000) > 0 : "the game's own class no longer fails: is the fix still needed?";
        int f = failures(ours, 1_000);
        assert f == 0 : f + " saves failed";
        System.out.println("ZoneListTurnsTest ok");
    }

    /** The methods whose first two instructions take this object's monitor. */
    static String locking(byte[] bytes) {
        return java.lang.classfile.ClassFile.of().parse(bytes).methods().stream().filter(m -> m.code().isPresent()).filter(m -> {
            var first = m.code().get().elementStream().filter(java.lang.classfile.Instruction.class::isInstance).limit(2)
                .map(i -> ((java.lang.classfile.Instruction) i).opcode().name()).toList();
            return first.equals(java.util.List.of("ALOAD_0", "MONITORENTER"));
        }).map(m -> m.methodName().stringValue()).sorted().collect(java.util.stream.Collectors.joining(" "));
    }

    static java.util.List<String> ownFlags(byte[] bytes) {
        return java.lang.classfile.ClassFile.of().parse(bytes).methods().stream()
            .map(m -> m.methodName().stringValue() + m.methodType().stringValue() + m.flags().flagsMask()).toList();
    }

    /** Failed saves while a second thread adds and removes zones; stops at the first one or after ms. */
    static int failures(byte[] bytes, long ms) throws Exception {
        Class<?> c = new ClassLoader(ZoneListTurnsTest.class.getClassLoader()) { Class<?> define() { return defineClass(CLS, bytes, 0, bytes.length); } }.define();
        Object grid = ModScanTest.unsafe().allocateInstance(c);
        var zones = new ArrayList<Zone>();
        for (int i = 0; i < 2000; i++) zones.add(zone());
        set(c, grid, "zones", zones); set(c, grid, "minX", 1); set(c, grid, "maxX", 0);   // no cells: only the list matters
        var add = c.getMethod("addZone", Zone.class); var remove = c.getMethod("removeZone", Zone.class); var save = c.getMethod("saveZone", ByteBuffer.class);
        boolean[] stop = {false};
        Thread loader = Thread.ofPlatform().daemon().start(() -> {
            try { while (!((boolean) java.lang.invoke.MethodHandles.arrayElementVarHandle(boolean[].class).getVolatile(stop, 0))) { Zone z = zone(); add.invoke(grid, z); remove.invoke(grid, z); } }
            catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
        });
        int failed = 0;
        ByteBuffer out = ByteBuffer.allocate(4 << 20);
        for (long end = System.nanoTime() + ms * 1_000_000; failed == 0 && System.nanoTime() < end; ) {
            out.clear();
            try { save.invoke(grid, out); }
            catch (java.lang.reflect.InvocationTargetException e) {
                if (e.getCause() instanceof ConcurrentModificationException) failed++;
                else if (out.position() < 1000) throw e;   // after the zones the game's save asks for a world, which this test has not
            }
        }
        java.lang.invoke.MethodHandles.arrayElementVarHandle(boolean[].class).setVolatile(stop, 0, true);
        loader.join();
        return failed;
    }

    static Zone zone() { return new Zone("", "Forest", 0, 0, 0, 8, 8); }

    static void set(Class<?> c, Object o, String name, Object v) throws Exception {
        var f = c.getDeclaredField(name); f.setAccessible(true); f.set(o, v);
    }
}
