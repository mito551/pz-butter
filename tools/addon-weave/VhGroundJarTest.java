package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;

/** C-570 on the installed mod: random ground, walls, trees, water and bushes give every point the same answer, place and normal as the mod's own check. With an argument: the time of both on an open road. */
final class VhGroundJarTest {
    static final String WORLD = "wt.immersive.StructuralWorld";

    static final class Side {
        final Object world;
        final byte[] tiles; final double[] height;
        final MethodHandle project;
        final java.lang.reflect.Field versions;

        Side(byte[] changed) throws Exception {
            var l = new VhContactsJarTest.Own(changed == null ? Map.of(WORLD, VhContactsJarTest.read(WORLD)) : Map.of(WORLD, changed));
            Class<?> c = l.loadClass(WORLD);
            var make = c.getDeclaredConstructor(); make.setAccessible(true);
            world = make.newInstance();
            tiles = (byte[]) VhBeamsJarTest.f(c, "tiles").get(world);
            Object ground = VhBeamsJarTest.f(c, "ground").get(world);
            height = (double[]) VhBeamsJarTest.f(ground.getClass(), "height").get(ground);
            for (Object o : new Object[] {world, ground}) { VhBeamsJarTest.f(o.getClass(), "x0").setInt(o, 1000); VhBeamsJarTest.f(o.getClass(), "z0").setInt(o, -20); }
            versions = VhBeamsJarTest.f(c, "versions");
            var m = c.getMethod("project", double[].class, int.class, double.class, double[].class, int.class); m.setAccessible(true);
            project = MethodHandles.lookup().unreflect(m).bindTo(world).asType(MethodType.methodType(boolean.class, double[].class, int.class, double.class, double[].class, int.class));
        }

        void changed() throws Exception { versions.setLong(world, versions.getLong(world) + 1); }
    }

    public static void main(String[] a) throws Throwable {
        ClassLoader l = VhGroundJarTest.class.getClassLoader();
        byte[] c = VhGround.project(VhContacts.world(VhContactsJarTest.read(WORLD), l), l);   // as in the game: after the wall check's own change
        assert c != null : Miss.take("left stock");
        assert ClassFile.of().verify(c).isEmpty() : ClassFile.of().verify(c);
        Side stock = new Side(null), ours = new Side(c), twin = new Side(c);   // two cars at once
        assert stock.world.getClass() != ours.world.getClass();
        Random r = new Random(5);
        double[] p = new double[3], q = new double[3], u = new double[3], n = new double[3], o = new double[3], v = new double[3];
        int hits = 0, alone = 0, calls = 0;
        for (int map = 0; map < 60; map++) {
            double share = map % 4 == 0 ? 0 : map % 4 * 0.03, hill = map % 3 * 0.4;
            for (int i = 0; i < stock.tiles.length; i++) stock.tiles[i] = ours.tiles[i] = (byte) (r.nextDouble() < share ? r.nextInt(128) : r.nextInt(5) == 0 ? 65 : 1);
            for (int i = 0; i < stock.height.length; i++) stock.height[i] = ours.height[i] = r.nextInt(4) == 0 ? 0 : hill * r.nextDouble();
            Arrays.fill(twin.tiles, (byte) 2);
            stock.changed(); ours.changed(); twin.changed();
            for (int k = 0; k < 20_000; k++) {
                p[0] = q[0] = 1000 + r.nextDouble() * 53 - 2; p[1] = q[1] = r.nextDouble() * (r.nextInt(6) == 0 ? 6 : 1.2) - 0.2; p[2] = q[2] = -20 + r.nextDouble() * 53 - 2;
                double radius = 0.03 + r.nextDouble() * 0.2;
                Arrays.fill(n, 7); Arrays.fill(o, 7);
                boolean x = (boolean) stock.project.invokeExact(p, 0, radius, n, 0), y = (boolean) ours.project.invokeExact(q, 0, radius, o, 0);
                assert x == y && Arrays.equals(p, q) && Arrays.equals(n, o) : "another answer on map " + map + ", point " + k + ": " + x + Arrays.toString(p) + " " + y + Arrays.toString(q);
                if (x) hits++;
                calls++;
                if (VhGround.ask(ours.tiles, ours.height, ours.versions.getLong(ours.world), 1000, -20, q, 0, radius) != 0) alone++;
                if (k % 97 == 0) { u[0] = p[0]; u[1] = 0.1; u[2] = p[2]; boolean z = (boolean) twin.project.invokeExact(u, 0, radius, v, 0); }
            }
        }
        assert hits > calls / 10 && alone > calls / 10 && alone < calls * 9 / 10 : hits + " " + alone + " of " + calls;
        System.out.println("VhGroundJarTest ok, " + calls + " points, " + hits + " touched something, " + alone + " with nothing near");
        if (a.length == 0) return;
        for (Side s : new Side[] {stock, ours}) { Arrays.fill(s.tiles, (byte) 1); Arrays.fill(s.height, 0); s.changed(); }
        double[] at = new double[139 * 3], normal = new double[3];
        for (int i = 0; i < at.length; i += 3) { at[i] = 1022 + r.nextDouble() * 5; at[i + 1] = 0.21 + r.nextDouble() * 1.5; at[i + 2] = 2 + r.nextDouble() * 2; }
        for (int round = 0; round < 5; round++) for (Side s : new Side[] {stock, ours}) {
            long t = System.nanoTime(); int touched = 0;
            for (int k = 0; k < 20_000; k++) for (int i = 0; i < at.length; i += 3) if ((boolean) s.project.invokeExact(at, i, 0.2, normal, 0)) touched++;
            System.out.printf("%s %.2f us for the car's 139 points (%d)%n", s == stock ? "mod " : "ours", (System.nanoTime() - t) / 20_000e3, touched);
        }
    }
}
