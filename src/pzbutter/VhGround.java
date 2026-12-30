package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.IdentityHashMap;

/**
 * C-570, Viewpoint Immersive Weathers: every point of the driven car asks the slope of the ground below it and the nine floor squares around it for
 * walls, trees, water and unknown land, 7 times in each of the 600 steps a second. On a road all nine are empty and the ground is flat. Here every
 * square remembers that, until the mod reads the squares again (it counts its {@code versions} up then). With nothing near, the ground's answer is
 * the whole answer; over ground of height 0 on all four corners it is "radius - y", without the slope. Both are the mod's own result, bit by bit.
 * Off for a comparison: {@code -Dpzbutter.vh.openGround=false}.
 */
public final class VhGround {
    private VhGround() {}

    static final String WORLD = VhContacts.WORLD, GRID = "wt/immersive/structure/TerrainGrid";
    static final int SHAPE = 1667580844;   // Immersive Weathers of 2026-12-30
    private static final int SIZE = 49, KNOWN = 1, MATTERS = 0x3F;   // known, solid, north and west wall, tree, water; a bush (64) stops nothing
    private static final int GROUND = 1, FREE = 2, MOST = 64;

    /** The mod's squares at one version: 0 = something is near, GROUND = nothing but ground, FLAT = and that at height 0. */
    private static final class Near {
        static final byte FLAT = 2;
        long version;
        int x0, z0;
        final byte[] kind = new byte[SIZE * SIZE];

        Near read(byte[] tiles, double[] height, long v, int x, int z) {
            version = v; x0 = x; z0 = z;
            if (tiles.length != SIZE * SIZE || height.length != (SIZE + 1) * (SIZE + 1)) return this;   // another map: every square "near", the mod's own check
            for (int c = 1; c < SIZE - 1; c++) for (int a = 1; a < SIZE - 1; a++) {
                boolean open = true;
                for (int i = c * SIZE + a, n = -SIZE; open && n <= SIZE; n += SIZE)
                    open = (tiles[i + n - 1] & MATTERS) == KNOWN && (tiles[i + n] & MATTERS) == KNOWN && (tiles[i + n + 1] & MATTERS) == KNOWN;
                int h = c * (SIZE + 1) + a;   // the corners: one more in each row
                boolean flat = height[h] == 0 && height[h + 1] == 0 && height[h + SIZE + 1] == 0 && height[h + SIZE + 2] == 0;
                kind[c * SIZE + a] = (byte) (!open ? 0 : flat ? FLAT : GROUND);
            }
            return this;
        }
    }

    private static final IdentityHashMap<byte[], Near> NEAR = new IdentityHashMap<>();   // one map of squares per simulated car
    private static byte[] lastKey;
    private static Near last;
    static { WorldExit.join("modViewpointVehicleHandling", VhGround::clear).holds(NEAR::size); }

    static void clear() { NEAR.clear(); lastKey = null; last = null; }

    /** 0: the mod's own check; GROUND: only the ground has to be asked; FREE: the point touches nothing. */
    public static int ask(byte[] tiles, double[] height, long version, int x0, int z0, double[] pos, int at, double radius) {
        Near n = last;
        if (lastKey != tiles || n.version != version || n.x0 != x0 || n.z0 != z0) n = read(tiles, height, version, x0, z0);
        int x = (int) Math.floor(pos[at]) - x0, z = (int) Math.floor(pos[at + 2]) - z0;
        if (x <= 0 || x >= SIZE - 1 || z <= 0 || z >= SIZE - 1) return 0;
        int k = n.kind[z * SIZE + x];
        return k == Near.FLAT ? radius - pos[at + 1] <= 0 ? FREE : GROUND : k;
    }

    private static Near read(byte[] tiles, double[] height, long version, int x0, int z0) {
        if (NEAR.size() >= MOST && !NEAR.containsKey(tiles)) NEAR.clear();
        Near n = NEAR.computeIfAbsent(tiles, k -> new Near()).read(tiles, height, version, x0, z0);
        lastKey = tiles;
        return last = n;
    }

    /** boolean project(double[] position, int at, double radius, double[] normal, int n), with the question first. */
    static byte[] project(byte[] bytes, ClassLoader loader) {
        if ("false".equalsIgnoreCase(System.getProperty("pzbutter.vh.openGround"))) return Miss.because("VhGround.project: switched off");
        ClassModel m = Rewrites.parseAs(bytes, WORLD);
        if (m == null) return Miss.because("VhGround.project: m == null");
        ClassModel grid = null;   // the slope is left out only where this very formula says "radius - y"
        try (var in = loader.getResourceAsStream(GRID + ".class")) { if (in != null) grid = Rewrites.parseAs(in.readAllBytes(), GRID); } catch (Exception e) { return Miss.because("VhGround.project: " + e); }
        if (grid == null) return Miss.because("VhGround.project: no TerrainGrid");
        int shape = (VhBeams.text(VhContacts.code(m, "project", 5), null) + VhBeams.text(VhContacts.code(m, "tile", 2), null) + VhBeams.text(VhContacts.code(grid, "project", 5), null)).hashCode();
        if (shape != SHAPE) return Miss.because("VhGround.project: another shape, " + shape);
        ClassDesc w = ClassDesc.ofInternalName(WORLD), g = ClassDesc.ofInternalName(GRID), i = ConstantDescs.CD_int, l = ConstantDescs.CD_long, d = ConstantDescs.CD_double, z = ConstantDescs.CD_boolean;
        ClassDesc bs = ConstantDescs.CD_byte.arrayType(), ds = d.arrayType();
        boolean[] done = {false};
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("project"), (cb, e) -> {
            if (!done[0]) {
                done[0] = true;
                Label own = cb.newLabel(), ground = cb.newLabel();
                cb.aload(0).getfield(w, "tiles", bs).aload(0).getfield(w, "ground", g).getfield(g, "height", ds).aload(0).getfield(w, "versions", l)
                    .aload(0).getfield(w, "x0", i).aload(0).getfield(w, "z0", i).aload(1).iload(2).dload(3)
                    .invokestatic(ClassDesc.of("pzbutter.VhGround"), "ask", MethodTypeDesc.of(i, bs, ds, l, i, i, ds, i, d))
                    .istore(7).iload(7).ifeq(own).iload(7).iconst_1().if_icmpeq(ground).iconst_0().ireturn()
                    .labelBinding(ground).aload(0).getfield(w, "ground", g).aload(1).iload(2).dload(3).aload(5).iload(6)
                    .invokevirtual(g, "project", MethodTypeDesc.of(z, ds, i, d, ds, i)).ireturn().labelBinding(own);
            }
            cb.with(e);
        });
    }
}
