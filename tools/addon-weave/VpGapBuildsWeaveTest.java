package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;

/** C-360: Viewpoint's own buildQueued and FixedTick.park with VpGapBuilds woven onto them by the real ZombieBuddy. */
final class VpGapBuildsWeaveTest {
    private static final ClassLoader CL = VpGapBuildsWeaveTest.class.getClassLoader();
    private static final long MS = 1_000_000L;
    private static Class<?> builds, queued, level, tick;
    private static Method queue, buildQueued, park;
    private static sun.misc.Unsafe unsafe;

    private static Field f(Class<?> c, String n) throws Exception { Field f = c.getDeclaredField(n); f.setAccessible(true); return f; }

    private static Object blank(Class<?> c) throws Exception { return unsafe.allocateInstance(c); }

    /** One update: n levels are queued, then Viewpoint builds what it may. The levels. */
    private static Object[] update(int n, zombie.iso.IsoChunk chunk) throws Exception {
        f(tick, "stepStart").setLong(null, System.nanoTime());
        Object[] ls = new Object[n];
        for (int i = 0; i < n; i++) queue.invoke(null, ls[i] = blank(level), chunk, 0, false, (float) (n - i));
        long now = System.nanoTime();
        buildQueued.invoke(null, now + 3 * MS, 0, zombie.iso.IsoWorld.instance.currentCell, now);
        return ls;
    }

    /** Levels still waiting in the queue's entries. */
    private static int waiting() throws Exception {
        int n = 0;
        for (Object q : (ArrayList<?>) f(builds, "queue").get(null)) if (f(queued, "l").get(q) != null) n++;
        return n;
    }

    public static void main(String[] args) throws Throwable {
        VpT.check(VpGapBuilds.need(0) == 3 * MS && VpGapBuilds.need(1 * MS) == 3 * MS && VpGapBuilds.need(4 * MS) == 8 * MS, "room for two of the slowest builds, at least 3 ms");
        VpT.check(VpGapBuilds.expected(0, 5, 1) == 0, "no gap last time: none expected");
        VpT.check(VpGapBuilds.expected(10 * MS, 4 * MS, 9 * MS) == 5 * MS, "this update came 5 ms later to the same point: 5 ms less");

        unsafe = (sun.misc.Unsafe) f(sun.misc.Unsafe.class, "theUnsafe").get(null);
        zombie.iso.IsoWorld.instance = (zombie.iso.IsoWorld) blank(zombie.iso.IsoWorld.class);
        zombie.iso.IsoWorld.instance.currentCell = (zombie.iso.IsoCell) blank(zombie.iso.IsoCell.class);
        zombie.iso.IsoChunk chunk = (zombie.iso.IsoChunk) blank(zombie.iso.IsoChunk.class);
        builds = Class.forName("viewpoint.world.ChunkBuilds", false, CL);
        queued = Class.forName("viewpoint.world.ChunkBuilds$Queued", false, CL);
        level = Class.forName("viewpoint.world.ChunkCache$Level", false, CL);
        tick = Class.forName("viewpoint.game.FixedTick", false, CL);
        for (Method m : builds.getDeclaredMethods()) {
            if (m.getName().equals("queue")) queue = m;
            if (m.getName().equals("buildQueued")) buildQueued = m;
        }
        park = tick.getDeclaredMethod("park", long.class);
        for (Method m : new Method[] {queue, buildQueued, park}) m.setAccessible(true);

        Field ins = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        ins.setAccessible(true);
        ins.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("pzbutter", CL); }
        finally { System.setOut(out); System.setErr(err); }
        String log = buf.toString().replaceAll("(?m)^\\[ZB\\] (patching|Found patch class).*$", "");
        VpT.check(!log.contains("ERROR") && log.contains("Transformed: viewpoint.world.ChunkBuilds") && log.contains("Transformed: viewpoint.game.FixedTick"), log);

        f(builds, "cooking").setInt(null, 1 << 20);   // Viewpoint's workers are full: it empties the queue without building
        VpT.check(!VpGapBuilds.gate.on, "held");
        park.invoke(null, 12 * MS);
        update(2, chunk);
        VpT.check(waiting() == 0, "off: built inside the update");

        VpGapBuilds.gate.on = true;
        update(2, chunk);
        VpT.check(waiting() == 0, "no gap seen yet: built inside the update");
        park.invoke(null, 12 * MS);
        update(3, chunk);
        VpT.check(waiting() == 3 && f(builds, "queued").getInt(null) == 0, "a gap is expected: held");
        park.invoke(null, 12 * MS);
        VpT.check(waiting() == 0 && f(builds, "queued").getInt(null) == 0 && VpGapBuilds.served == 1 && VpGapBuilds.missed == 0, "the gap took the whole queue");
        park.invoke(null, 11 * MS);
        VpT.check(VpGapBuilds.served == 1, "once per update");

        update(2, chunk);
        VpT.check(waiting() == 2, "held again");
        update(1, chunk);                             // no gap came: the next update has its own queue, shorter than the last
        VpT.check(f(queued, "l").get(((ArrayList<?>) f(builds, "queue").get(null)).get(0)) == null && VpGapBuilds.served == 1, "no gap came: the next update builds in place");
        park.invoke(null, 12 * MS);
        VpT.check(VpGapBuilds.served == 1 && VpGapBuilds.missed == 0, "and nothing old is left to build");

        update(2, chunk);
        long t = System.nanoTime();
        park.invoke(null, 1 * MS);
        VpT.check(VpGapBuilds.served == 1 && VpGapBuilds.missed == 1 && System.nanoTime() - t > MS / 4, "the gap is too short: Viewpoint parks, the next update builds");
        update(2, chunk);
        VpT.check(waiting() == 0, "after a gap of 1 ms: in place");

        f(builds, "cooking").setInt(null, 0);
        park.invoke(null, 12 * MS);
        Object[] ls = update(2, null);                // no chunk: Viewpoint's rebuild throws
        VpT.check(waiting() == 2, "held");
        for (Object l : ls) f(level, "dirty").setBoolean(l, false);
        park.invoke(null, 12 * MS);
        VpT.check(waiting() == 0 && f(builds, "queued").getInt(null) == 0 && f(level, "dirty").getBoolean(ls[0]) && f(level, "dirty").getBoolean(ls[1]), "a build that throws: marked again, queue empty, no exception");
        VpT.check(VpGapBuilds.gate.on, "one failure does not switch it off");
        System.out.println("VpGapBuildsWeaveTest ok");
    }
}
