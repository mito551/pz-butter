package pzbutter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** fboPoolTrimFix: oracle (floor kept, only idle excess trimmed) and probe (exact destroy counts). */
public final class FboPoolTrimTest {
    static Map<Integer, List<Object>> store(int n) {
        Map<Integer, List<Object>> m = new HashMap<>();
        List<Object> l = new ArrayList<>();
        for (int i = 0; i < n; i++) l.add(new Object());
        m.put(7, l);
        return m;
    }

    static void run() {
        keepsFloorAndTrimsOnlyIdleExcess();
        reusedChunkResetsIdleAge();
        topUpFloorRaisesKeep();
        System.out.println("FboPoolTrimTest ok");
    }

    static void keepsFloorAndTrimsOnlyIdleExcess() {
        FboPoolTrim.clear();
        try {
            var s = store(20);
            int[] destroyed = {0};
            FboPoolTrim.touch(s, 0);
            assert FboPoolTrim.trim(s, 100, c -> destroyed[0]++) == 0;            // too young
            int ticks = 0;
            while (FboPoolTrim.trim(s, 700, c -> destroyed[0]++) > 0) ticks++;
            assert destroyed[0] == 18 && s.get(7).size() == 2 && ticks == 9 : destroyed[0] + "/" + ticks;
            assert FboPoolTrim.trim(s, 5000, c -> destroyed[0]++) == 0;            // the floor holds
        } finally { FboPoolTrim.clear(); }
    }

    static void reusedChunkResetsIdleAge() {
        FboPoolTrim.clear();
        try {
            var s = store(5);
            Object kept = s.get(7).get(0);
            FboPoolTrim.touch(s, 0);
            s.get(7).remove(kept);                    // taken out of the pool by getFullRenderChunk
            FboPoolTrim.touch(s, 100);
            s.get(7).add(kept);                       // recycled back at frame 650
            FboPoolTrim.touch(s, 650);
            List<Object> gone = new ArrayList<>();
            FboPoolTrim.trim(s, 700, gone::add);
            assert !gone.contains(kept) && gone.size() == 2;
        } finally { FboPoolTrim.clear(); }
    }

    /** renderChunkTopUp wants N free chunks per size: the trim must leave N, not 2. */
    static void topUpFloorRaisesKeep() {
        FboPoolTrim.clear();
        try {
            var s = store(20);
            FboPoolTrim.touch(s, 0);
            FboPoolTrim.keep = 6;
            while (FboPoolTrim.trim(s, 5000, c -> { }) > 0) { }
            assert s.get(7).size() == 6;
        } finally { FboPoolTrim.clear(); }
    }
}
