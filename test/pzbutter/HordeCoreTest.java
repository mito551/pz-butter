package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.util.IdentityHashMap;

/** horde core glue: the field-add rewrite's shape, the per-zombie state cache, the degrade without the field, the guard trip. */
final class HordeCoreTest {
    static void run() throws Exception {
        try { runAll(); } catch (Exception e) { throw e; } catch (Throwable t) { throw new AssertionError(t); }
    }

    static void runAll() throws Throwable {
        degradeWithoutTheField();
        perInstanceCache();
        fieldRewriteShape();
        guardTrips();
    }

    /** No signed preload start, no field: the engine degrades to off with one log line, no throw. */
    private static void degradeWithoutTheField() {
        pzbutter.horde.ZState.setField(null);
        assert !pzbutter.horde.ZState.initField() : "the stock IsoZombie has no horde$ yet";
        assert !pzbutter.horde.ZState.ready() : "not ready without the field";
        assert pzbutter.horde.ZState.of(new Object()) == null : "of answers null while off";
        assert pzbutter.horde.ZState.of(null) == null;
    }

    /** Two of() calls on one zombie answer one object; clear makes the next of() build again. */
    private static void perInstanceCache() {
        IdentityHashMap<Object, Object> slots = new IdentityHashMap<>();
        pzbutter.horde.ZState.Field fake = new pzbutter.horde.ZState.Field() {
            public Object get(Object z) { return slots.get(z); }
            public void set(Object z, Object v) { if (v == null) slots.remove(z); else slots.put(z, v); }
        };
        pzbutter.horde.ZState.setField(fake);
        try {
            Object z = new Object();
            pzbutter.horde.ZState a = pzbutter.horde.ZState.of(z), b = pzbutter.horde.ZState.of(z);
            assert a != null && a == b : "one state per zombie";
            assert slots.get(z) == a : "the state is stored in the zombie's slot";
            pzbutter.horde.ZState.clear(z);
            assert slots.get(z) == null : "clear drops the state";
            assert pzbutter.horde.ZState.of(z) != a : "a cleared zombie builds again";
        } finally {
            pzbutter.horde.ZState.setField(null);
        }
    }

    /** hordeZState adds the public field at the class's first definition; the installed game's IsoZombie takes it. */
    private static void fieldRewriteShape() throws Throwable {
        for (Rewrites.R r : Rewrites.forClass(pzbutter.horde.HordeRewrites.ZOMBIE))
            if (r.key().equals("hordeZState")) assert r.addsFields() : "hordeZState declares addsFields";
        byte[] synth = ClassFile.of().build(ClassDesc.of("zombie.characters.IsoZombie"), cb -> {});
        byte[] out = pzbutter.horde.HordeRewrites.hordeField(synth, null);
        assert out != null : "the synthetic zombie gains the field";
        boolean found = false;
        for (var f : ClassFile.of().parse(out).fields())
            if (f.fieldName().stringValue().equals("horde$") && (f.flags().flagsMask() & ClassFile.ACC_PUBLIC) != 0) found = true;
        assert found : "horde$ is public";
        assert pzbutter.horde.HordeRewrites.hordeField(out, null) == null : "already added: left alone";
        assert pzbutter.horde.HordeRewrites.hordeField(FastTest.bytes("zombie/GameWindow.class"), null) == null : "another class";
        assert pzbutter.horde.HordeRewrites.hordeField(FastTest.bytes("zombie/characters/IsoZombie.class"), null) != null
            : "the installed game's IsoZombie has the expected shape";
    }

    /** Five world-exit release failures in a row trip HordeCore's guard. */
    private static void guardTrips() {
        HordeCoreTest x = new HordeCoreTest();
        pzbutter.horde.HordeCore.onExit("t", () -> { throw new RuntimeException(x + " boom"); });
        pzbutter.horde.HordeCore.guard.arm();
        for (int i = 0; i < 5; i++) pzbutter.horde.HordeCore.exit(null);
        assert !pzbutter.horde.HordeCore.guard.on : "five failures switch the core off";
    }
}
