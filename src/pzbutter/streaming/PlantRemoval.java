package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;
import zombie.core.properties.PropertyContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.IsoTree;

/**
 * plantRemovalFast: a fresh map area swaps the bushes and small trees of the map for growing ones, and after each one removed the
 * game works out collision, paths and sight anew between the square and its 26 neighbours (17 % of a server's main thread with
 * eight players in new areas, 2026-12-23). Those answers come from the squares' tile properties and stairs only. A removed plant
 * with nothing but properties from the two lists below changes none of them, so only the square's own properties are read again.
 * Anything else (a solid tree, a property not listed, an object of another class) takes the game's way.
 *
 * <p>devPlantRemovalCheck runs the game's way each time and counts the squares where it changed something for a listed plant.
 */
@On(Threads.Kind.ANY)
public final class PlantRemoval {
    private PlantRemoval() {}

    public static final Guard guard = new Guard("plantRemovalFast");
    static final Guard check = new Guard("devPlantRemovalCheck");
    static final String CLS = "zombie/iso/IsoGridSquare";
    private static final LongAdder WORK = Work.counter("plantRemovalFast");
    static final LongAdder kept = new LongAdder(), stock = new LongAdder(), checked = new LongAdder(), differ = new LongAdder();
    private static final Window minute = new Window(60_000);

    /** None of these is read by CalculateCollide, CalculateVisionBlocked, testPathFindAdjacent or setBlockedGridPointers. */
    private static final Set<IsoFlagType> FLAGS = EnumSet.of(IsoFlagType.vegitation, IsoFlagType.canBeRemoved, IsoFlagType.canBeCut,
        IsoFlagType.attachedFloor, IsoFlagType.FloorOverlay);
    private static final Set<String> PROPERTIES = Set.of("BlocksPlacement", "MoveWithWind", "WindType", "tree", "Bush", "MaterialType", "Material", "Material2",
        "CustomName", "GroupName", "CanBreak", "IsLow", "IsMoveAble", "MoveType", "Movement", "PickUpLevel", "PickUpTool", "PickUpWeight", "PlaceTool", "BurntTile",
        "vegitation", "canBeRemoved", "canBeCut", "attachedFloor", "FloorOverlay");

    static void init() {
        guard.arm();
        check.on = Settings.enabled && Settings.flag("devPlantRemovalCheck");
    }

    /** In place of square.RecalcAllWithNeighbours(reverse) after obj was removed. Public: the rewritten class calls it. */
    public static void recalc(IsoGridSquare square, boolean reverse, IsoObject obj) {
        boolean plain = false;
        if (guard.on || check.on) try { plain = harmless(obj) && square.chunk != null && square.chunk.preventHotSave; } catch (Throwable t) { guard.fail(t); }
        if (check.on && plain) { compare(square, reverse); return; }
        if (guard.on && plain) {
            square.RecalcPropertiesIfNeeded();
            kept.increment();
            WORK.increment();
            return;
        }
        stock.increment();
        square.RecalcAllWithNeighbours(reverse);
    }

    /** A plant whose properties no collision, path or sight rule reads. */
    static boolean harmless(IsoObject obj) {
        if (obj == null || obj.getClass() != IsoObject.class && obj.getClass() != IsoTree.class) return false;
        return harmless(obj.getProperties());
    }

    static boolean harmless(PropertyContainer p) {
        return p == null || FLAGS.containsAll(p.getFlagsList()) && PROPERTIES.containsAll(p.getPropertyNames());
    }

    private static void compare(IsoGridSquare square, boolean reverse) {
        Object[][] before = null;
        try { before = around(square); } catch (Throwable t) { check.fail(t); }
        square.RecalcAllWithNeighbours(reverse);
        if (before == null) return;
        try {
            checked.increment();
            Object[][] after = around(square);
            if (!Arrays.deepEquals(before, after)) { differ.increment(); describe(square, before, after); }
            if (checked.sum() % 2000 == 0 || minute.ready(System.currentTimeMillis()) > 0) { Log.say(line()); minute.restart(System.currentTimeMillis()); }
        } catch (Throwable t) { check.fail(t); }
    }

    private static final String[] LINKS = {"n", "nw", "w", "sw", "s", "se", "e", "ne", "u", "d"};   // RecalcDefer.links' order
    static final java.util.TreeMap<String, Integer> kinds = new java.util.TreeMap<>();

    /** Which of the 27 squares and which value changed, counted by place: on the edge of its map chunk, or inside. */
    private static void describe(IsoGridSquare s, Object[][] before, Object[][] after) {
        int cx = s.x & 7, cy = s.y & 7;
        String where = (cx == 0 || cx == 7 || cy == 0 || cy == 7 ? "edge" : "inside") + ((s.x & 63) % 63 == 0 || (s.y & 63) % 63 == 0 ? " of cell" : "");
        java.util.TreeSet<String> seen = new java.util.TreeSet<>();
        for (int i = 0; i < 27; i++) {
            if (before[i] == null || after[i] == null) { if (before[i] != after[i]) seen.add("square appeared"); continue; }
            for (int k = 0; k < before[i].length; k++) if (!before[i][k].equals(after[i][k])) {
                int m = before[i].length - 3;
                String what = k < 10 ? "link " + LINKS[k] : k < m ? "nav" : k == m ? "collide" : k == m + 1 ? "path" : "sight";
                seen.add((i == 13 ? "own " : i / 9 == 1 ? "side " : "above/below ") + what + (k < m && before[i][k].equals(0) ? " was empty" : ""));
            }
        }
        synchronized (kinds) { for (String x : seen) kinds.merge(where + ": " + x, 1, Integer::sum); }
    }

    static String line() { return "devPlantRemovalCheck: " + checked.sum() + " plants checked, " + differ.sum() + " where the game's way changed something, " + stock.sum() + " others; " + kinds; }

    /** Everything the game's recalculation writes on the 27 squares: three matrices, ten links, eight neighbours. */
    private static Object[][] around(IsoGridSquare s) {
        Object[][] out = new Object[27][];
        IsoCell cell = s.getCell();
        for (int i = 0; i < 27; i++) {
            IsoGridSquare q = i == 13 ? s : cell.getGridSquare(s.x + i % 3 - 1, s.y + i / 3 % 3 - 1, s.z + i / 9 - 1);
            if (q == null) continue;
            Object[] links = RecalcDefer.links.read(q), nav = q.getSurroundingSquares();
            Object[] all = Arrays.copyOf(links, links.length + nav.length + 3);
            System.arraycopy(nav, 0, all, links.length, nav.length);
            all[all.length - 3] = q.collideMatrix;
            all[all.length - 2] = q.pathMatrix;
            all[all.length - 1] = q.visionMatrix;
            for (int k = 0; k < all.length - 3; k++) all[k] = System.identityHashCode(all[k]);   // squares by identity
            out[i] = all;
        }
        return out;
    }

    private static boolean isRecalc(CodeElement e) {
        return e instanceof InvokeInstruction i && i.name().equalsString("RecalcAllWithNeighbours") && i.type().equalsString("(Z)V");
    }

    /** Null unless RemoveTileObject(IsoObject, boolean) holds the call exactly once. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("PlantRemoval.rewrite: another class");
        java.util.function.Predicate<java.lang.classfile.MethodModel> which = x -> x.methodName().equalsString("RemoveTileObject")
            && x.methodType().equalsString("(Lzombie/iso/IsoObject;Z)I");
        long n = m.methods().stream().filter(which).flatMap(x -> x.code().stream()).flatMap(c -> c.elementStream()).filter(PlantRemoval::isRecalc).count();
        if (n != 1) return Miss.because("PlantRemoval.rewrite: " + n + " calls instead of 1");
        ClassDesc me = ClassDesc.of("pzbutter.PlantRemoval"), square = ClassDesc.of("zombie.iso.IsoGridSquare"), object = ClassDesc.of("zombie.iso.IsoObject");
        MethodTypeDesc t = MethodTypeDesc.of(ConstantDescs.CD_void, square, ConstantDescs.CD_boolean, object);
        return Rewrites.apply(m, loader, which, (cb, e) -> { if (isRecalc(e)) cb.aload(1).invokestatic(me, "recalc", t); else cb.with(e); });
    }
}
