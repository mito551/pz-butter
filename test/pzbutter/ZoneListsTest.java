package pzbutter;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import zombie.iso.IsoMetaChunk;
import zombie.iso.zones.Zone;

/** metaZoneShare: every chunk reads like the game's own after any order of changes, and equal chunks share one list. */
public final class ZoneListsTest {
    private ZoneListsTest() {}

    private static List<Zone> read(IsoMetaChunk c) {
        List<Zone> l = new ArrayList<>();
        for (int i = 0; i < c.getZonesSize(); i++) l.add(c.getZone(i));
        return l;
    }

    public static void run() throws Exception {
        boolean was = ZoneLists.guard.on;
        try {
            ZoneLists.guard.on = true;
            var alloc = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            alloc.setAccessible(true);
            var unsafe = (sun.misc.Unsafe) alloc.get(null);
            Zone[] z = new Zone[6];
            for (int i = 0; i < z.length; i++) z[i] = (Zone) unsafe.allocateInstance(Zone.class);   // only the identity counts here
            Random r = new Random(3);
            IsoMetaChunk[] ours = new IsoMetaChunk[40], games = new IsoMetaChunk[40];
            for (int i = 0; i < ours.length; i++) { ours[i] = new IsoMetaChunk(); games[i] = new IsoMetaChunk(); }
            for (int n = 0; n < 40_000; n++) {
                int i = r.nextInt(ours.length), what = r.nextInt(12);
                Zone zone = z[r.nextInt(z.length)];
                if (what < 6) { assert ZoneLists.add(ours[i], zone); games[i].addZone(zone); }
                else if (what < 11) { assert ZoneLists.remove(ours[i], zone); games[i].removeZone(zone); }
                else if (r.nextInt(4) == 0) { assert ZoneLists.clear(ours[i]); games[i].clearZones(); }
                else ours[i].compactZoneArray();
                if (n % 50 == 0) for (int k = 0; k < ours.length; k++) assert read(ours[k]).equals(read(games[k])) : "chunk " + k + " after " + n + " changes";
            }
            var f = Game.fieldOf(IsoMetaChunk.class, "zones");
            IsoMetaChunk a = new IsoMetaChunk(), b = new IsoMetaChunk();
            for (Zone zone : new Zone[] {z[0], z[1]}) { ZoneLists.add(a, zone); ZoneLists.add(b, zone); }
            assert f.get(a) == f.get(b) : "the same zones, one list";
            ZoneLists.clear(a);
            assert read(b).equals(List.of(z[0], z[1])) && f.get(a) == null : "emptying one chunk leaves the other alone";
            IsoMetaChunk old = new IsoMetaChunk();
            old.addZone(z[2]);   // the game's list, with spare room
            assert ZoneLists.add(old, z[3]) && read(old).equals(List.of(z[2], z[3])) : "a list from before the switch";
            ZoneLists.guard.on = false;
            assert !ZoneLists.add(a, z[0]) && !ZoneLists.remove(a, z[0]) && !ZoneLists.clear(a) : "off: stock";
        } finally { ZoneLists.guard.on = was; }
    }
}
