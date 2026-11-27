package pzbutter;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** hotsaveWarmup: each serialiser runs three times on an empty buffer; off it does nothing. */
final class HotSaveWarmTest {
    static void run() {
        var runs = new ArrayList<String>();
        var buffers = new java.util.IdentityHashMap<ByteBuffer, Boolean>();
        Consumer<ByteBuffer> a = b -> { check(b.position() == 0 && b.limit() == 64, "from the start"); buffers.put(b, true); runs.add("a"); b.putLong(1); };
        Consumer<ByteBuffer> z = b -> { check(b.position() == 0, "from the start"); runs.add("z"); b.putLong(2); };
        HotSaveWarm.warm(List.of(a, z), 64);
        check(String.join("", runs).equals("azazaz") && buffers.size() == 1, "three passes in order, one buffer: " + runs);
        boolean was = HotSaveWarm.guard.on;
        try {
            HotSaveWarm.guard.on = false;
            HotSaveWarm.onWorldInit();   // off: touches no game class state
        } finally { HotSaveWarm.guard.on = was; }
        for (String m : new String[] {"save", "saveZone", "saveAnimalZones"})
            check(java.util.Arrays.stream(zombie.iso.IsoMetaGrid.class.getMethods()).anyMatch(x -> x.getName().equals(m) && x.getParameterCount() == 1 && x.getParameterTypes()[0] == ByteBuffer.class), "the game has " + m);
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("HotSaveWarmTest: " + what); }
}
