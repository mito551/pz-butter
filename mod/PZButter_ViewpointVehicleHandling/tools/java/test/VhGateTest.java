import vh.perf.*;

public class VhGateTest {
    public static void main(String[] args) throws Throwable {
        checkCounts();
        targetsResolve();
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
        assert n == 1 : "advice classes seen: " + n;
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
