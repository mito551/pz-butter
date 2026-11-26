import vh.perf.*;

public class VhGateTest {
    public static void main(String[] args) throws Throwable {
        checkCounts();
        targetsResolve();
        fieldInstance();
        fieldInherited();
        fieldStatic();
        fieldMissing();
        fieldClassArgument();
        fieldMatchesTarget();
        dedupSkipsSame();
        dedupKeepAlive();
        dedupChanged();
        dedupPerVehicle();
        System.out.println("VhGateTest ok");
    }

    static void checkCounts() {
        Gate g = new Gate("t"); Check c = new Check(g, 3);
        c.observe(true); c.observe(true); assert !c.proven();
        c.observe(true); assert c.proven();
        Gate g2 = new Gate("t2"); Check c2 = new Check(g2, 3);
        c2.observe(true); c2.observe(false); assert !g2.on : "mismatch switches the item off";
        assert !c2.proven();
    }

    /** Every advised class and method exists in the installed target (0.2.19). */
    static void targetsResolve() throws Exception {
        int n = 0;
        for (Class<?> a : Patches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = a.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p == null) continue;
            Class<?> t = Gate.cls(p.className());
            boolean found = false;
            for (java.lang.reflect.Method m : t.getDeclaredMethods()) if (m.getName().equals(p.methodName())) found = true;
            assert found : p.className() + "." + p.methodName() + " missing in the target";
            n++;
        }
        assert n == 2 : "advice classes seen: " + n;
    }

    static class A { private int x = 7; private String s = "a"; }
    static class B extends A { }
    static class S { private static String st = "static"; private volatile long v = 5L; }

    static void fieldInstance() throws Throwable {
        assert Integer.valueOf(7).equals(FieldCache.read(new A(), "x")) : "boxed primitive";
        assert "a".equals(FieldCache.read(new A(), "s"));
        assert Long.valueOf(5L).equals(FieldCache.read(new S(), "v")) : "volatile long";
    }

    static void fieldInherited() throws Throwable {
        assert Integer.valueOf(7).equals(FieldCache.read(new B(), "x")) : "declared in the superclass";
    }

    static void fieldStatic() throws Throwable {
        assert "static".equals(FieldCache.read(new S(), "st")) : "the instance is ignored for a static field";
    }

    static void fieldMissing() throws Throwable {
        int before = FieldCache.lookups;
        assert FieldCache.read(new A(), "nope") == FieldCache.MISS;
        assert FieldCache.read(new A(), "nope") == FieldCache.MISS;
        assert FieldCache.lookups == before + 2 : "a miss is looked up again";
        FieldCache.read(new A(), "x");
        int hit = FieldCache.lookups;
        FieldCache.read(new A(), "x");
        assert FieldCache.lookups == hit : "a hit is cached";
        assert FieldCache.read(null, "x") == FieldCache.MISS : "null: the original throws, leave it to it";
    }

    /** The target passes a Class to mean "a static field of this class" (Renderer.nativeFrame does). */
    static void fieldClassArgument() throws Throwable {
        assert "static".equals(FieldCache.read(S.class, "st"));
        assert FieldCache.read(A.class, "x") == FieldCache.MISS : "instance field of a Class: the original throws, leave it to it";
        assert FieldCache.read(A.class, "name") == FieldCache.MISS : "never a field of java.lang.Class itself";
    }

    /** Same answers as the target's own Access.field, on the same inputs. */
    static void fieldMatchesTarget() throws Throwable {
        java.lang.reflect.Method m = Gate.cls("wt.immersive.Access").getMethod("field", Object.class, String.class);
        Object[][] in = {{new A(), "x"}, {new B(), "s"}, {new S(), "st"}, {S.class, "st"}, {new S(), "v"}};
        for (Object[] i : in) assert java.util.Objects.equals(m.invoke(null, i), FieldCache.read(i[0], (String) i[1])) : i[1];
    }

    static void dedupSkipsSame() {
        Object car = new Object();
        assert "s1".equals(StateDedup.filter(car, "s1", 0));
        assert StateDedup.filter(car, "s1", 125) == null : "unchanged within the keep-alive";
        assert StateDedup.filter(car, "s1", 1999) == null;
    }

    static void dedupKeepAlive() {
        Object car = new Object();
        StateDedup.filter(car, "s1", 0);
        assert StateDedup.filter(car, "s1", 1000) == null;
        assert "s1".equals(StateDedup.filter(car, "s1", 2000)) : "keep-alive: a player coming into range gets the state";
        assert StateDedup.filter(car, "s1", 2125) == null : "the keep-alive counts from the last send";
    }

    static void dedupChanged() {
        Object car = new Object();
        StateDedup.filter(car, "s1", 0);
        assert "s2".equals(StateDedup.filter(car, "s2", 125)) : "changed state goes out at once";
        assert StateDedup.filter(car, "s2", 250) == null;
        assert "s1".equals(StateDedup.filter(car, "s1", 375)) : "compared with the last send, not any earlier one";
    }

    static void dedupPerVehicle() {
        Object a = new Object(), b = new Object();
        assert "same".equals(StateDedup.filter(a, "same", 0));
        assert "same".equals(StateDedup.filter(b, "same", 10)) : "two cars with equal strings are each sent";
        assert StateDedup.filter(a, "same", 125) == null && StateDedup.filter(b, "same", 135) == null;
    }
}
