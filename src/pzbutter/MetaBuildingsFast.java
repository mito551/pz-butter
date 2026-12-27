package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import zombie.iso.BuildingDef;
import zombie.iso.IsoMetaCell;
import zombie.iso.IsoMetaChunk;
import zombie.iso.IsoMetaGrid;
import zombie.iso.RoomDef;

/**
 * Fast IsoMetaGrid.getBuildingsIntersecting:
 * - Clamps cell and chunk loop bounds directly to each cell's [0..31] range (avoids scanning full query rect per cell).
 * - Deduplicates buildings in O(1) via last-building check + ThreadLocal identity table above 8 entries (replaces O(N) ArrayList.contains).
 * - Checks RoomDef bounding box (x, y, x2, y2) before scanning RoomDef.rects.
 * Preserves exact cell, chunk, and room traversal order so output elements and order match stock identically.
 */
public final class MetaBuildingsFast {
    private MetaBuildingsFast() {}

    static final String META_GRID = "zombie/iso/IsoMetaGrid";

    private static final Map<String, String> TURNS = Map.of(
        "addZone", "(Lzombie/iso/zones/Zone;)V", "removeZone", "(Lzombie/iso/zones/Zone;)V", "saveZone", "(Ljava/nio/ByteBuffer;)V");

    /**
     * zoneListTurns: addZone, removeZone and saveZone run holding the grid's monitor. Inside the body, not as a synchronized flag: another
     * mod can load IsoMetaGrid before PZ Butter starts, and a loaded class accepts new bodies only.
     */
    static byte[] zoneTurns(byte[] bytes, ClassLoader loader) {
        ClassFile cf = FastTransform.classFile(loader);
        int[] matched = {0};
        byte[] out = cf.transformClass(cf.parse(bytes), (cb, e) -> {
            if (e instanceof MethodModel m && m.methodType().equalsString(TURNS.getOrDefault(m.methodName().stringValue(), ""))) {
                matched[0]++;
                cb.transformMethod(m, MethodTransform.transformingCode(holding()));
            } else cb.with(e);
        });
        return matched[0] == TURNS.size() ? out : null;
    }

    /** The body between monitorenter and monitorexit on this, on every way out. */
    private static CodeTransform holding() {
        return new CodeTransform() {
            private Label from, to;
            @Override public void atStart(CodeBuilder c) {
                from = c.newLabel(); to = c.newLabel();
                c.aload(0).monitorenter().labelBinding(from);
            }
            @Override public void accept(CodeBuilder c, CodeElement e) {
                if (e instanceof ReturnInstruction) c.aload(0).monitorexit();
                c.with(e);
            }
            @Override public void atEnd(CodeBuilder c) {
                c.labelBinding(to).aload(0).monitorexit().athrow().exceptionCatchAll(from, to, to);
            }
        };
    }

    /** Loaded by the first call in the game, never by a rewrite: a game class loaded while a class is being patched misses its own patches. */
    private static final class H {
        static final VarHandle VH_GRID = Game.field(IsoMetaGrid.class, "grid", IsoMetaCell[][].class);
        static final VarHandle VH_WIDTH = Game.field(IsoMetaGrid.class, "width", int.class);
        static final VarHandle VH_HEIGHT = Game.field(IsoMetaGrid.class, "height", int.class);
        static final VarHandle VH_CHUNKS = Game.field(IsoMetaCell.class, "chunkMap", IsoMetaChunk[].class);
        static final VarHandle VH_ROOMS = Game.field(IsoMetaChunk.class, "rooms", RoomDef[].class);
        static final VarHandle VH_ROOMS_SIZE = Game.field(IsoMetaChunk.class, "roomsSize", int.class);
    }

    /** Compact open-addressed identity set reused per thread; zero allocation after warm-up. */
    private static final class IdSet {
        Object[] table = new Object[64];
        int mask = 63;
        int size;
        int threshold = 42;

        void clear() {
            if (size > 0) {
                Arrays.fill(table, null);
                size = 0;
            }
        }

        void seed(ArrayList<BuildingDef> existing) {
            for (int i = 0, n = existing.size(); i < n; i++) {
                add(existing.get(i));
            }
        }

        boolean add(Object key) {
            if (size >= threshold) grow();
            Object[] t = table;
            int m = mask;
            int idx = mix(System.identityHashCode(key)) & m;
            while (true) {
                Object cur = t[idx];
                if (cur == null) {
                    t[idx] = key;
                    size++;
                    return true;
                }
                if (cur == key) return false;
                idx = (idx + 1) & m;
            }
        }

        boolean contains(Object key) {
            Object[] t = table;
            int m = mask;
            int idx = mix(System.identityHashCode(key)) & m;
            while (true) {
                Object cur = t[idx];
                if (cur == null) return false;
                if (cur == key) return true;
                idx = (idx + 1) & m;
            }
        }

        private void grow() {
            Object[] old = table;
            int newCap = old.length << 1;
            Object[] nt = new Object[newCap];
            int nm = newCap - 1;
            for (Object k : old) {
                if (k == null) continue;
                int idx = mix(System.identityHashCode(k)) & nm;
                while (nt[idx] != null) idx = (idx + 1) & nm;
                nt[idx] = k;
            }
            table = nt;
            mask = nm;
            threshold = (newCap * 2) / 3;
        }

        private static int mix(int h) { return h ^ (h >>> 16); }
    }

    private static final ThreadLocal<IdSet> TL_SET = ThreadLocal.withInitial(IdSet::new);

    static { WorldExit.join("cutawayFast", TL_SET::remove); }

    public static void getBuildingsIntersecting(IsoMetaGrid mg, int x, int y, int w, int h, boolean includeEmptyOutside, ArrayList<BuildingDef> result) {
        IsoMetaCell[][] grid = (IsoMetaCell[][]) H.VH_GRID.get(mg);
        if (grid == null) return;
        int minX = mg.minX, maxX = mg.maxX, minY = mg.minY, maxY = mg.maxY;
        int gw = (int) H.VH_WIDTH.get(mg);
        int gh = (int) H.VH_HEIGHT.get(mg);

        int cyStart = Math.max(y / 256, minY);
        int cyEnd = Math.min((y + gh) / 256, maxY);
        int cxStart = Math.max(x / 256, minX);
        int cxEnd = Math.min((x + gw) / 256, maxX);
        if (cyStart > cyEnd || cxStart > cxEnd) return;

        int x2 = x + w;
        int y2 = y + h;
        int xmax = x2 / 8;
        if (x2 % 8 == 0) xmax--;
        int ymax = y2 / 8;
        if (y2 % 8 == 0) ymax--;
        int qxMin = x / 8;
        int qyMin = y / 8;
        if (qxMin > xmax || qyMin > ymax) return;

        BuildingDef last = null;
        IdSet set = null;
        try {
            if (result.size() > 8) {
                set = TL_SET.get();
                set.seed(result);
            }

            for (int cy = cyStart; cy <= cyEnd; cy++) {
                int gy = cy - minY;
                for (int cx = cxStart; cx <= cxEnd; cx++) {
                    IsoMetaCell cell = grid[cx - minX][gy];
                    if (cell == null) continue;
                    IsoMetaChunk[] chunks = (IsoMetaChunk[]) H.VH_CHUNKS.get(cell);
                    if (chunks == null) continue;

                    int cellChunkX = cell.getX() << 5;
                    int cellChunkY = cell.getY() << 5;
                    int x0 = Math.max(qxMin, cellChunkX);
                    int x1 = Math.min(xmax, cellChunkX + 31);
                    int y0 = Math.max(qyMin, cellChunkY);
                    int y1 = Math.min(ymax, cellChunkY + 31);
                    if (x0 > x1 || y0 > y1) continue;

                    int lx0 = x0 - cellChunkX, lx1 = x1 - cellChunkX;
                    int ly0 = y0 - cellChunkY, ly1 = y1 - cellChunkY;
                    for (int ly = ly0; ly <= ly1; ly++) {
                        int row = ly << 5;
                        for (int lx = lx0; lx <= lx1; lx++) {
                            IsoMetaChunk chunk = chunks[row + lx];
                            if (chunk == null) continue;
                            int rsz = (int) H.VH_ROOMS_SIZE.get(chunk);
                            if (rsz <= 0) continue;
                            RoomDef[] rooms = (RoomDef[]) H.VH_ROOMS.get(chunk);
                            for (int i = 0; i < rsz; i++) {
                                RoomDef rd = rooms[i];
                                BuildingDef b = rd.building;
                                if (b == last) continue;
                                // Fast bounding-box reject before eligibility/dedup/rect scan
                                if (x2 <= rd.x || x >= rd.x2 || y2 <= rd.y || y >= rd.y2) continue;
                                if (!includeEmptyOutside && rd.isEmptyOutside() && !b.getRooms().isEmpty()) continue;
                                if (set != null) {
                                    if (set.contains(b)) { last = b; continue; }
                                } else {
                                    if (containsRef(result, b)) { last = b; continue; }
                                }
                                if (rd.rects.size() == 1 || rd.intersects(x, y, w, h)) {
                                    result.add(b);
                                    last = b;
                                    if (set != null) {
                                        set.add(b);
                                    } else if (result.size() > 8) {
                                        set = TL_SET.get();
                                        set.seed(result);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            if (set != null) set.clear();
        }
    }

    private static boolean containsRef(ArrayList<BuildingDef> list, BuildingDef target) {
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i) == target) return true;
        }
        return false;
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(META_GRID)) return Miss.because("MetaBuildingsFast.rewrite: wrong class");
        String desc = "(IIIIZLjava/util/ArrayList;)V";
        if (Rewrites.method(m, "getBuildingsIntersecting", desc) == null) return Miss.because("MetaBuildingsFast.rewrite: method missing");
        ClassDesc self = ClassDesc.of("pzbutter.MetaBuildingsFast");
        ClassDesc mg = ClassDesc.of("zombie.iso.IsoMetaGrid");
        ClassDesc al = ClassDesc.of("java.util.ArrayList");
        return FastTransform.replaceBody(m, loader, "getBuildingsIntersecting", desc, cb -> cb
            .aload(0).iload(1).iload(2).iload(3).iload(4).iload(5).aload(6)
            .invokestatic(self, "getBuildingsIntersecting", MethodTypeDesc.of(ConstantDescs.CD_void,
                mg, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_boolean, al))
            .return_());
    }
}
