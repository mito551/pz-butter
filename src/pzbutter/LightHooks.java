package pzbutter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;

/** F1 and F2 hooks, called from the rewritten FBORenderCell and LightingJNI (LightRewrites). None throws. */
public final class LightHooks {
    private LightHooks() {}

    static int player(int p) { return p >= 0 && p < LightQueue.PLAYERS ? p : 0; }

    /** FBORenderCell.updateChunkLighting, first getUpdateCounter: a changed counter reads every on-screen level's mark once into the queue; work left over makes the pass run. */
    public static int counter(int p) {
        int cur = zombie.iso.LightingJNI.getUpdateCounter(p);
        try {
            if (!LightQueue.active() || p < 0 || p >= LightQueue.PLAYERS) return cur;
            var q = LightQueue.queues[p];
            if (cur != LightQueue.seen[p]) {
                LightQueue.seen[p] = cur;
                var chunks = LightChecks.onScreen(zombie.iso.fboRenderChunk.FBORenderCell.instance, p);
                if (chunks == null) throw new IllegalStateException("no on-screen chunk list");
                LightQueue.collect(q, chunks, c -> markOf(p, (IsoChunk) c), c -> LightQueue.key(((IsoChunk) c).wx, ((IsoChunk) c).wy));
            }
            if (q.isEmpty()) {
                var sel = LightQueue.selected[p];
                if (!sel.isEmpty()) sel.clear();
                return cur;
            }
            LightQueue.selected[p] = q.select(LightQueue.budget, (c, m) -> onScreenMask(p, (IsoChunk) c, m));
            return LightQueue.selected[p].isEmpty() ? cur : cur + 1;
        } catch (Throwable t) {
            failed(t);
            return cur;
        }
    }

    private static long markOf(int p, IsoChunk c) {
        var rl = c.getRenderLevels(p);
        long m = 0;
        for (int l = c.minLevel; l <= c.maxLevel; l++)
            if (rl.isOnScreen(l) && LightQueue.jni.chunkDirty(p, c.wx, c.wy, l + 32)) m |= 1L << (l + 32 & 63);
        return m;
    }

    private static long onScreenMask(int p, IsoChunk c, long mask) {
        var rl = c.getRenderLevels(p);
        long out = 0;
        for (int l = c.minLevel; l <= c.maxLevel; l++) {
            long bit = 1L << (l + 32 & 63);
            if ((mask & bit) != 0 && rl.isOnScreen(l)) out |= bit;
        }
        return out;
    }

    /** FBORenderCell.updateChunkLevelLighting, in place of getChunkDirty: answered from the queue's selection. */
    public static boolean dirty(int p, int wx, int wy, int level) {
        try {
            if (!LightQueue.active() || p < 0 || p >= LightQueue.PLAYERS) return zombie.iso.LightingJNI.getChunkDirty(p, wx, wy, level);
            return LightQueue.take(LightQueue.selected[p], LightQueue.key(wx, wy), level - 32);
        } catch (Throwable t) {
            failed(t);
            return false;
        }
    }

    /** FBORenderCell.prepareChunkForUpdating, in place of cacheLightInfo: clean squares that already have light info are skipped. */
    public static void cache(IsoGridSquare sq, int p) {
        try {
            if (LightQueue.gateOn && sq.getLightInfo(p) != null) return;
        } catch (Throwable t) { failed(t); }
        sq.cacheLightInfo();
    }

    /** LightingJNI.update, before a player's native pass: the chunks still waiting are refreshed now. */
    public static void flush(int p) {
        try {
            if (!LightQueue.flushOn || LightQueue.budget <= 0 || p < 0 || p >= LightQueue.PLAYERS) return;
            var q = LightQueue.queues[p];
            if (q.isEmpty()) return;
            var sel = q.select(0, (c, m) -> onScreenMask(p, (IsoChunk) c, m));
            var cell = zombie.iso.fboRenderChunk.FBORenderCell.instance;
            var tmp = new HashMap<Long, LightQueue.Entry>(sel);
            LightQueue.selected[p] = tmp;
            for (var e : sel.values()) {
                IsoChunk c = (IsoChunk) e.chunk;
                for (int l = c.minLevel; l <= c.maxLevel; l++)
                    if ((e.mask & 1L << (l + 32 & 63)) != 0 && LightQueue.refreshLevel(p, c, l)) c.lightingUpdateCounter = LightQueue.seen[p];
            }
            LightQueue.selected[p] = new HashMap<>();
        } catch (Throwable t) {
            failed(t);
        }
    }

    // ---- F2 ----

    /** LightingJNI.update, after updatePlayer: counts the never-lit chunks and picks this pass's nearest ones. */
    public static void passBegin(int p, IsoChunkMap map) {
        try {
            if (LightQueue.newBudget <= 0 || p < 0 || p >= LightQueue.PLAYERS) { if (p >= 0 && p < LightQueue.PLAYERS) LightQueue.passOff[p] = true; return; }
            int w = IsoChunkMap.chunkGridWidth;
            List<IsoChunk> cand = new ArrayList<>();
            int pending = 0;
            for (int y = 0; y < w; y++)
                for (int x = 0; x < w; x++) {
                    IsoChunk c = map.getChunk(x, y);
                    if (c == null || !c.loaded || !c.lightingNeverDone[p]) continue;
                    pending++;
                    if (c.lightCheck[p]) cand.add(c);
                }
            LightQueue.off[p] = LightQueue.backlogOff(LightQueue.off[p], pending, LightQueue.backlog);
            LightQueue.passOff[p] = LightQueue.off[p];
            var set = LightQueue.nearestSet[p];
            set.clear();
            if (LightQueue.passOff[p]) return;
            int[] xs = new int[cand.size()], ys = new int[cand.size()];
            for (int i = 0; i < xs.length; i++) { xs[i] = cand.get(i).wx; ys[i] = cand.get(i).wy; }
            int[] pick = LightQueue.nearest(xs, ys, centre(map, true), centre(map, false), LightQueue.newBudget);
            for (int i : pick) set.add(cand.get(i));
        } catch (Throwable t) {
            failed(t);
            LightQueue.passOff[p] = true;
        }
    }

    private static int centre(IsoChunkMap map, boolean x) {
        return (x ? map.getWorldXMin() : map.getWorldYMin()) + IsoChunkMap.chunkGridWidth / 2;
    }

    /** LightingJNI.update, after the lightCheck read: a never-lit chunk outside this pass's nearest set waits. */
    public static boolean gate(boolean check, IsoChunk c, int p) {
        try {
            if (!check || LightQueue.newBudget <= 0 || p < 0 || p >= LightQueue.PLAYERS) return check;
            return LightQueue.litThisPass(c.lightingNeverDone[p], LightQueue.nearestSet[p].contains(c), LightQueue.passOff[p]);
        } catch (Throwable t) {
            failed(t);
            return check;
        }
    }

    private static boolean warned;
    private static void failed(Throwable t) {
        if (!warned) { warned = true; Log.say("lighting queue: " + t); }
        LightQueue.budget = 0; LightQueue.gateOn = false; LightQueue.newBudget = 0; LightQueue.flushOn = false;
    }
}
