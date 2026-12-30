package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;

/** C-372 on the installed mod: the rewritten contact pass moves every node exactly as the mod's own does. With an argument it also prints the time of both. */
final class VhContactsJarTest {
    static final String P = "wt.immersive.structure.";

    /** The mod's package once more, with these classes replaced. */
    static final class Own extends ClassLoader {
        final Map<String, byte[]> own;
        Own(Map<String, byte[]> own) { super(VhContactsJarTest.class.getClassLoader()); this.own = own; }
        @Override protected Class<?> loadClass(String n, boolean resolve) throws ClassNotFoundException {
            if (!n.startsWith("wt.")) return super.loadClass(n, resolve);
            synchronized (this) {
                Class<?> c = findLoadedClass(n);
                if (c != null) return c;
                if (getResource(n.replace('.', '/') + ".class") == null) throw new ClassNotFoundException(n);   // the mod asks for mods that are not here
                byte[] b = own.containsKey(n) ? own.get(n) : read(n);
                return defineClass(n, b, 0, b.length);
            }
        }
    }

    static byte[] read(String n) {
        try (var s = VhContactsJarTest.class.getClassLoader().getResourceAsStream(n.replace('.', '/') + ".class")) { return s.readAllBytes(); }
        catch (Exception e) { throw new IllegalStateException(n, e); }
    }

    static Field f(Class<?> c, String n) throws Exception { var f = c.getDeclaredField(n); f.setAccessible(true); return f; }

    /** One kind of the pass with its own bodies. */
    static final class Side {
        final Class<?> body, contacts, panel;
        final Object car, door, pass, door0;
        final java.lang.reflect.Method step;

        Side(ClassLoader l, int carNodes, int doorNodes) throws Exception {
            body = l.loadClass(P + "NodeBeamBody"); contacts = l.loadClass(P + "VehicleContacts"); panel = l.loadClass(P + "BreakawayPanel");
            var make = body.getConstructor(int.class, int.class);
            car = make.newInstance(carNodes, 1); door = make.newInstance(doorNodes, 1);
            pass = contacts.getConstructor().newInstance();
            Object bodies = Array.newInstance(body, 1);
            Array.set(bodies, 0, car);
            contacts.getMethod("bind", bodies.getClass(), int.class).invoke(pass, bodies, 1);
            var u = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            u.setAccessible(true);
            door0 = ((sun.misc.Unsafe) u.get(null)).allocateInstance(panel);
            f(panel, "body").set(door0, door);   // no chassis: the door's own opening is not asked, it only takes contacts away
            step = contacts.getMethod("panel", panel, double.class);
        }

        void fill(long seed, double off) throws Exception {
            var r = new Random(seed);
            for (Object b : new Object[] {car, door}) {
                boolean isCar = b == car;
                double[] pos = (double[]) f(body, "position").get(b), old = (double[]) f(body, "old").get(b), rad = (double[]) f(body, "radius").get(b), im = (double[]) f(body, "inverseMass").get(b);
                for (int i = 0; i < pos.length; i++) {
                    int axis = i % 3, n = i / 3;
                    // the car: a grid of 5 x 3 x 9 nodes like the mod's, a little bent; the door: a sheet along one side
                    double at = !isCar ? (axis == 0 ? off : axis == 1 ? (n % 4) * 0.25 : 1 + n / 4 * 0.25) : axis == 0 ? (n % 5) * 0.45 : axis == 1 ? (n / 5 % 3) * 0.5 : (n / 15) * 0.5;
                    pos[i] = at + (r.nextDouble() - 0.5) * 0.04; old[i] = pos[i] + (r.nextDouble() - 0.5) * 0.03;
                }
                for (int i = 0; i < rad.length; i++) { rad[i] = 0.03 + r.nextDouble() * 0.05; im[i] = 0.05 + r.nextDouble() * 0.1; }
            }
        }

        void step() throws Exception { step.invoke(pass, door0, 1 / 600.0); }
        double[] at(Object b) throws Exception { return (double[]) f(body, "position").get(b); }
        long hits() throws Exception { return (long) f(contacts, "panelContacts").get(pass); }
    }

    /** The pass against the game's cars: nothing without one near, the mod's own with one. */
    static void cars(ClassLoader l) throws Exception {
        String w = "wt.immersive.NativeVehicleContacts";
        byte[] b = VhContacts.cars(read(w), l);
        assert b != null : Miss.take("left stock");
        assert ClassFile.of().verify(b).isEmpty();
        var own = new Own(Map.of(w, b));
        Class<?> c = own.loadClass(w), body = own.loadClass(P + "NodeBeamBody");
        var make = c.getDeclaredConstructor(); make.setAccessible(true);
        Object pass = make.newInstance(), bodies = Array.newInstance(body, 1);
        Array.set(bodies, 0, body.getConstructor(int.class, int.class).newInstance(3, 1));
        var project = c.getDeclaredMethod("project", bodies.getClass(), int.class, double.class); project.setAccessible(true);
        double[] bounds = (double[]) f(c, "bounds").get(pass), before = bounds.clone();
        project.invoke(pass, bodies, 1, 0.01);
        assert Arrays.equals(before, bounds) : "no car near: nothing to measure";
        Object targets = f(c, "targets").get(pass);
        if (Array.get(targets, 0) == null) { var t = own.loadClass(w + "$Target").getDeclaredConstructors()[0]; t.setAccessible(true); Array.set(targets, 0, t.newInstance()); }
        f(c, "count").setInt(pass, 1);
        project.invoke(pass, bodies, 1, 0.01);
        assert !Arrays.equals(before, bounds) : "a car near: the mod's own pass";
    }

    /** StructuralWorld.box, original and rewritten, on random points around a tile. */
    static void world(ClassLoader l) throws Exception {
        String w = "wt.immersive.StructuralWorld";
        byte[] b = VhContacts.world(read(w), l);
        assert b != null : Miss.take("left stock");
        assert ClassFile.of().verify(b).isEmpty() && VhContacts.world(b, l) == null;
        var box = new java.lang.reflect.Method[2];
        for (int i = 0; i < 2; i++) for (var m : new Own(i == 0 ? Map.of() : Map.of(w, b)).loadClass(w).getDeclaredMethods()) if (m.getName().equals("box")) { m.setAccessible(true); box[i] = m; }
        var r = new Random(1);
        int hits = 0;
        for (int i = 0; i < 200000; i++) {
            double[] p = {r.nextDouble() * 1.6 - 0.3, r.nextDouble(), r.nextDouble() * 1.6 - 0.3}, q = p.clone(), n = new double[3], o = new double[3];
            double rad = r.nextDouble() * 0.15;
            Object x = box[0].invoke(null, p, 0, rad, n, 0, 0.0, 0.0, 1.0, 1.0), y = box[1].invoke(null, q, 0, rad, o, 0, 0.0, 0.0, 1.0, 1.0);
            assert x.equals(y) && Arrays.equals(p, q) && Arrays.equals(n, o) : "another wall contact in case " + i;
            if ((boolean) x) hits++;
        }
        assert hits > 10000 && hits < 190000 : hits;
    }

    public static void main(String[] a) throws Exception {
        ClassLoader l = VhContactsJarTest.class.getClassLoader();
        byte[] c = VhContacts.contacts(read(P + "VehicleContacts"), l), s = VhContacts.surface(read(P + "VehicleContacts$Surface"), l);
        assert c != null && s != null : Miss.take("left stock");
        assert ClassFile.of().verify(c).isEmpty() && ClassFile.of().verify(s).isEmpty();
        assert VhContacts.contacts(c, l) == null && VhContacts.surface(s, l) == null : "already rewritten";
        cars(l);
        world(l);
        var tri = f(l.loadClass(P + "VehicleContacts"), "TRIANGLES");
        int car = Math.max(135, Arrays.stream((int[]) tri.get(null)).max().getAsInt() + 1);
        Side stock = new Side(new Own(Map.of()), car, 16), ours = new Side(new Own(Map.of(P + "VehicleContacts", c, P + "VehicleContacts$Surface", s)), car, 16);
        for (int i = 0; i < 20000; i++) {
            double off = -0.25 + (i % 100) * 0.005;
            for (Side x : new Side[] {stock, ours}) { x.fill(i, off); x.step(); }
            assert Arrays.equals(stock.at(stock.car), ours.at(ours.car)) && Arrays.equals(stock.at(stock.door), ours.at(ours.door)) : "another motion in case " + i;
        }
        assert stock.hits() == ours.hits() && ours.hits() > 1000 : stock.hits() + " " + ours.hits();
        System.out.println("VhContactsJarTest ok, " + ours.hits() + " contacts, triangles " + ((int[]) tri.get(null)).length / 3);
        if (a.length == 0) return;
        for (int round = 0; round < 6; round++) for (Side x : new Side[] {stock, ours}) {
            x.fill(7, -0.05);
            double[] car1 = x.at(x.car), door1 = x.at(x.door), car0 = car1.clone(), door0 = door1.clone();
            long t = System.nanoTime();
            for (int i = 0; i < 40000; i++) {   // from the same place each time: a contact would push the door out of reach for good
                System.arraycopy(car0, 0, car1, 0, car0.length); System.arraycopy(door0, 0, door1, 0, door0.length);
                x.step();
            }
            System.out.printf("%s %.2f us a step%n", x == stock ? "stock" : "ours ", (System.nanoTime() - t) / 40000e3);
        }
    }
}
