package pzbutter;


final class VppPhysicsGateTest {
    static void run() throws Exception {
        Addons.VPP.resetForTest();
        checkCounts();
        targetsResolve(jarArg());
        compatRemaps(jarArg());
        remoteFloor(jarArg());
        failurePaths();
        followFailsClosed();
        zombieGuardPredicts();
        stepMemoKeys(); kindMemoKeys(); isolationKnob();
        scanRateEvery4();
        bakeDecision();
        bakeKeepsHidden();
        bakeSkipsTake();
        shapeNumsAsStock();
        oldWorldOnlyAfterAChange(jarArg());
        System.out.println("VppPhysicsGateTest ok");
    }

    /** C-360: the same numbers, and the same exception from the original, as the mod's own split by a text pattern. */
    static void shapeNumsAsStock() {
        String[] bits = {"v", "vt", "0.5", "-1", "1e-3", "x", "", " ", "  ", "\t", "\u000B", "7"};
        var r = new java.util.Random(5);
        int threw = 0;
        for (int i = 0; i < 50_000; i++) {
            StringBuilder sb = new StringBuilder();
            for (int k = r.nextInt(9); k > 0; k--) sb.append(bits[r.nextInt(bits.length)]).append(r.nextInt(4) == 0 ? "" : " ");
            String line = sb.toString();
            int n = 2 + r.nextInt(2);
            float[] want;
            try {
                String[] w = line.split("\\s+");
                want = new float[n];
                for (int k = 0; k < n && k + 1 < w.length; k++) want[k] = Float.parseFloat(w[k + 1]);
            } catch (NumberFormatException e) { want = null; threw++; }
            assert java.util.Arrays.equals(want, VppState.Nums.of(line, n)) : "[" + line + "] " + n;
        }
        assert threw > 1000;
    }

    /** I-186: skipped only while the mod still holds another cell than the game's; the installed mod has the field this reads. */
    static void oldWorldOnlyAfterAChange(String jar) throws Exception {
        Object a = new Object(), b = new Object();
        assert !VppState.OldWorld.stale(null, a) && !VppState.OldWorld.stale(null, null) && !VppState.OldWorld.stale(a, a);
        assert VppState.OldWorld.stale(a, b) && VppState.OldWorld.stale(a, null) : "the last world's cell";
        if (!new java.io.File(jar).isFile()) return;
        try (var z = new java.util.zip.ZipFile(jar)) {
            var world = java.lang.classfile.ClassFile.of().parse(z.getInputStream(z.getEntry("vpp/World.class")).readAllBytes());
            assert world.fields().stream().anyMatch(f -> f.fieldName().equalsString("cell") && f.fieldType().equalsString("Lzombie/iso/IsoCell;")
                && f.flags().has(java.lang.reflect.AccessFlag.STATIC)) : "vpp.World.cell";
        }
    }

    static void checkCounts() {
        AddonGate g = new AddonGate(Addons.VPP, "t"); AddonCheck c = new AddonCheck(g, 3);
        c.observe(true); c.observe(true); assert !c.proven();
        c.observe(true); assert c.proven();
        AddonGate g2 = new AddonGate(Addons.VPP, "t2"); AddonCheck c2 = new AddonCheck(g2, 3);
        c2.observe(true); c2.observe(false); assert !g2.on : "mismatch switches the item off";
        assert !c2.proven();
    }

    static void zombieGuardPredicts() {
        assert VppState.ZombieGuard.predicts(false, false) : "zombie";
        assert VppState.ZombieGuard.predicts(true, false) : "remote player";
        assert !VppState.ZombieGuard.predicts(true, true) : "local player";
    }

    static void stepMemoKeys() {
        int[] frame = {1};
        VppState.StepMemo.frame = () -> frame[0];
        Object c = new Object();
        assert Float.isNaN(VppState.StepMemo.get(c, 1, 2, 0, .3f));
        VppState.StepMemo.put(c, 1, 2, 0, .3f, .1f);
        assert VppState.StepMemo.get(c, 1, 2, 0, .3f) == .1f : "same key and frame";
        assert Float.isNaN(VppState.StepMemo.get(c, 1.5f, 2, 0, .3f)) : "moved";
        assert Float.isNaN(VppState.StepMemo.get(c, 1, 2, 0, .4f)) : "other vanilla";
        assert Float.isNaN(VppState.StepMemo.get(new Object(), 1, 2, 0, .3f)) : "other character";
        frame[0]++;
        assert Float.isNaN(VppState.StepMemo.get(c, 1, 2, 0, .3f)) : "frame advanced";
    }

    static void kindMemoKeys() {
        VppState.KindMemo.clear();
        Object sp = new Object(), other = new Object();
        String n = "props_01_5";
        assert VppState.KindMemo.kind(sp, n) == VppState.KindMemo.MISS : "first ask";
        VppState.KindMemo.putKind(sp, n, null);
        assert VppState.KindMemo.kind(sp, n) == null : "a null kind is an answer";
        Object k = new Object();
        VppState.KindMemo.putKind(sp, n, k);
        assert VppState.KindMemo.kind(sp, n) == k : "same sprite, same name";
        assert VppState.KindMemo.kind(sp, new String(n)) == VppState.KindMemo.MISS : "renamed (other String instance) asks again";
        assert VppState.KindMemo.kind(other, n) == VppState.KindMemo.MISS : "other sprite";
        assert VppState.KindMemo.ride(sp, n) == VppState.KindMemo.RIDE_MISS;
        VppState.KindMemo.putRide(sp, n, 0);
        assert VppState.KindMemo.ride(sp, n) == 0 : "kind 0 is an answer";
        VppState.KindMemo.putRide(sp, n, 7);
        assert VppState.KindMemo.ride(sp, n) == 7 && VppState.KindMemo.kind(sp, n) == k : "the two tables are apart";
        VppState.KindMemo.clear();
    }

    static void isolationKnob() {
        System.setProperty("pzbutter.vpp.isoT", "false");
        try {
            AddonGate g = new AddonGate(Addons.VPP, "isoT");
            assert !g.on : "=false turns a default-on item off";
            Addons.VPP.resetForTest();
            assert !g.on : "and it stays off after a reset";
        } finally { System.clearProperty("pzbutter.vpp.isoT"); }
        assert new AddonGate(Addons.VPP, "isoU").on : "no property: on";
    }

    static void scanRateEvery4() {
        VppState.ScanRate.every = 4;
        VppState.ScanRate.gate.on = false;
        for (int i = 0; i < 8; i++) assert !VppState.ScanRate.skip() : "gate off: stock";
        VppState.ScanRate.gate.on = true;
        int ran = 0;
        for (int i = 0; i < 8; i++) if (!VppState.ScanRate.skip()) ran++;
        assert ran == 2 : ran;
        VppState.ScanRate.gate.on = false;
    }

    static void bakeDecision() {
        assert VppState.Bake.bake(true, false, false, false) : "untouched upright prop";
        assert !VppState.Bake.bake(false, false, false, false) : "not a prop";
        assert !VppState.Bake.bake(true, false, true, false) : "ride";
        assert !VppState.Bake.bake(true, false, false, true) : "lying";
    }

    static void bakeKeepsHidden() { assert !VppState.Bake.bake(true, true, false, false); }

    /** A square's sweep is skipped only when it holds a baked prop and nothing on it still has to be registered. */
    static void bakeSkipsTake() {
        var two = java.util.List.of(0, 1);
        assert !VppState.Bake.skipTake(java.util.List.<Integer>of(), i -> false, i -> false) : "empty square";
        assert !VppState.Bake.skipTake(two, i -> false, i -> false) : "no baked prop: rides and furniture are swept as stock";
        assert VppState.Bake.skipTake(two, i -> i == 1, i -> false) : "only baked props: sweeping would register them again";
        assert !VppState.Bake.skipTake(two, i -> i == 1, i -> i == 0) : "an unregistered lying prop is still found";
        assert !VppState.Bake.skipTake(two, i -> i == 0, i -> i == 1) : "whatever the order";
    }

    static void followFailsClosed() {
        assert !VppState.Follow.call(new Object(), 0, null);
        assert !VppState.Follow.gate.on;
        VppState.Follow.gate.on = true;
    }

    /** Every hooked or borrowed method exists, with that signature, in the installed target jar (skipped without the jar). */
    static void targetsResolve(String jar) throws Exception {
        if (!new java.io.File(jar).isFile()) { System.out.println("targetsResolve skipped: no " + jar); return; }
        try (var zip = new java.util.zip.ZipFile(jar)) {
            for (VppState.Targets.Target t : VppState.Targets.ALL) {
                var e = zip.getEntry(t.cls().replace('.', '/') + ".class");
                assert e != null && VppState.Targets.has(zip.getInputStream(e).readAllBytes(), t.method(), t.desc()) : t;
            }
        }
    }

    /** P0: every shipped class that names PZArrayList is rewritten, keeps no reference to it, and verifies against this game build. */
    static void compatRemaps(String jar) throws Exception {
        if (!new java.io.File(jar).isFile()) { System.out.println("compatRemaps skipped: no " + jar); return; }
        boolean gameHasOld = ClassLoader.getSystemResource("zombie/util/list/PZArrayList.class") != null;
        int named = 0, done = 0;
        try (var zip = new java.util.zip.ZipFile(jar); var loader = new java.net.URLClassLoader(new java.net.URL[] {new java.io.File(jar).toURI().toURL()})) {
            var cf = java.lang.classfile.ClassFile.of(java.lang.classfile.ClassFile.ClassHierarchyResolverOption.of(
                java.lang.classfile.ClassHierarchyResolver.ofResourceParsing(loader)));
            for (var e : java.util.Collections.list(zip.entries())) {
                if (!e.getName().endsWith(".class")) continue;
                byte[] in = zip.getInputStream(e).readAllBytes();
                boolean names = new String(in, java.nio.charset.StandardCharsets.ISO_8859_1).contains("zombie/util/list/PZArrayList");
                byte[] out = VppState.Compat.remap(in, loader);
                if (names) named++;
                assert (out != null) == names : e.getName() + " rewritten exactly when it names PZArrayList";
                if (out == null) continue;
                done++;
                assert !new String(out, java.nio.charset.StandardCharsets.ISO_8859_1).contains("PZArrayList") : e.getName() + " keeps no reference";
                if (!gameHasOld) { var errs = cf.verify(out); assert errs.isEmpty() : e.getName() + ": " + errs.get(0); }
            }
        }
        assert named > 0 && done == named : named + " named, " + done + " rewritten";
        assert VppState.Compat.remap(VppPhysicsGateTest.class.getResourceAsStream("VppPhysicsGateTest.class").readAllBytes(), null) == null : "an unrelated class is left alone";
    }

    /**
     * C-506: the mod's own applies / onFloor, loaded from its jar, answer for another player's copy as for the player at this PC; everything
     * else they ask (car, seat, animal, height) stays the mod's.
     */
    static void remoteFloor(String jar) throws Exception {
        if (!new java.io.File(jar).isFile()) { System.out.println("remoteFloor skipped: no " + jar); return; }
        var uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); uf.setAccessible(true);
        var unsafe = (sun.misc.Unsafe) uf.get(null);
        boolean client = zombie.network.GameClient.client;
        var first = zombie.characters.IsoPlayer.players[0];
        try (var stock = vpp(jar, false); var ours = vpp(jar, true)) {
            var square = (zombie.iso.IsoGridSquare) unsafe.allocateInstance(zombie.iso.IsoGridSquare.class);
            zombie.network.GameClient.client = true;
            var other = person(unsafe, square);
            assert !floor(stock, other, square)[0] && !floor(stock, other, square)[1] : "the mod alone leaves the other player's copy out";
            assert floor(ours, other, square)[0] : "the other player's copy may step onto measured furniture's square";
            assert floor(ours, other, square)[1] : "and under stairs";
            var me = person(unsafe, square);
            zombie.characters.IsoPlayer.players[0] = me;
            assert floor(stock, me, square)[0] && floor(ours, me, square)[0] && floor(ours, me, square)[1] : "the player at this PC as before";
            field(other, zombie.characters.IsoGameCharacter.class, "isSitOnFurniture", true);
            assert !floor(ours, other, square)[0] && !floor(ours, other, square)[1] : "sitting";
            var animal = person(unsafe, square); field(animal, zombie.characters.IsoGameCharacter.class, "animal", true);
            assert !floor(ours, animal, square)[0] : "an animal";
            var onTable = person(unsafe, square); field(onTable, zombie.iso.IsoMovingObject.class, "z", 0.4f);
            assert !floor(ours, onTable, square)[0] : "up on a table";
            var third = person(unsafe, square);
            VppState.RemoteFloor.gate.on = false;
            assert !floor(ours, third, square)[0] : "switched off";
            VppState.RemoteFloor.gate.on = true;
            zombie.network.GameClient.client = false;
            assert !floor(ours, third, square)[0] : "only on a server's client";
        } finally {
            VppState.RemoteFloor.gate.on = true;
            zombie.network.GameClient.client = client;
            zombie.characters.IsoPlayer.players[0] = first;
        }
        assert VppState.RemoteFloor.swap(VppPhysicsGateTest.class.getResourceAsStream("VppPhysicsGateTest.class").readAllBytes(), null) == null : "an unrelated class is left alone";
    }

    private static zombie.characters.IsoPlayer person(sun.misc.Unsafe unsafe, zombie.iso.IsoGridSquare on) throws Exception {
        var p = (zombie.characters.IsoPlayer) unsafe.allocateInstance(zombie.characters.IsoPlayer.class);
        field(p, zombie.iso.IsoMovingObject.class, "current", on);
        return p;
    }

    private static void field(Object o, Class<?> c, String name, Object v) throws Exception {
        var f = c.getDeclaredField(name); f.setAccessible(true); f.set(o, v);
    }

    /** {RealCollision.applies, UnderStairs.onFloor}. */
    private static boolean[] floor(ClassLoader l, zombie.characters.IsoPlayer p, zombie.iso.IsoGridSquare on) throws Exception {
        var a = Class.forName("vpp.RealCollision", true, l).getDeclaredMethod("applies", zombie.characters.IsoGameCharacter.class); a.setAccessible(true);
        var b = Class.forName("vpp.UnderStairs", true, l).getDeclaredMethod("onFloor", zombie.characters.IsoGameCharacter.class, zombie.iso.IsoGridSquare.class); b.setAccessible(true);
        return new boolean[] {(boolean) a.invoke(null, p), (boolean) b.invoke(null, p, on)};
    }

    /** The mod's classes as the game gets them: through the list rewrite, and with {@code swap} through RemoteFloor. */
    private static java.net.URLClassLoader vpp(String jar, boolean swap) throws Exception {
        return new java.net.URLClassLoader(new java.net.URL[] {new java.io.File(jar).toURI().toURL()}, VppPhysicsGateTest.class.getClassLoader()) {
            @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
                if (!name.startsWith("vpp.")) return super.findClass(name);
                try (var in = getResourceAsStream(name.replace('.', '/') + ".class")) {
                    byte[] b = in.readAllBytes(), out = VppState.Compat.remap(b, this);
                    if (out != null) b = out;
                    if (swap && (out = VppState.RemoteFloor.swap(b, this)) != null) b = out;
                    return defineClass(name, b, 0, b.length);
                } catch (java.io.IOException e) { throw new ClassNotFoundException(name, e); }
            }
        };
    }

    /** A missing class and a renamed method each switch the item off. Held items are forced on first so their entry is exercised too. */
    static void failurePaths() throws Exception {
        byte[] unrelated = VppPhysicsGateTest.class.getResourceAsStream("VppPhysicsGateTest.class").readAllBytes();
        for (byte[] bytes : new byte[][] {null, unrelated}) {
            boolean[] was = new boolean[VppState.Targets.ALL.size()];
            for (int i = 0; i < was.length; i++) was[i] = VppState.Targets.ALL.get(i).gate().on;
            for (VppState.Targets.Target t : VppState.Targets.ALL) t.gate().on = true;
            VppState.Targets.check(name -> bytes);
            for (VppState.Targets.Target t : VppState.Targets.ALL) assert !t.gate().on : t;
            for (int i = 0; i < was.length; i++) VppState.Targets.ALL.get(i).gate().on = was[i];
        }
    }

    private static String jarArg() { return System.getenv().getOrDefault("VPPJAR", System.getProperty("user.home")
        + "/.local/share/Steam/steamapps/workshop/content/108600/3817135911/mods/ViewpointPhysicsProps/42/media/java/client/ViewpointPhysicsProps.jar"); }
}
