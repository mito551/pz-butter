import atm.perf.*;

public class AtmGateTest {
    public static void main(String[] args) throws Exception {
        checkCounts();
        frameAdvances();
        System.out.println("AtmGateTest ok");
    }

    static void checkCounts() {
        Gate g = new Gate("t"); Check c = new Check(g, 3);
        c.observe(true); c.observe(true); assert !c.proven();
        c.observe(true); assert c.proven();
        Gate g2 = new Gate("t2"); Check c2 = new Check(g2, 3);
        c2.observe(true); c2.observe(false); assert !g2.on : "mismatch switches the item off";
        assert !c2.proven();
    }

    static void frameAdvances() {
        long a = Frame.no; Frame.next(); assert Frame.no == a + 1;
    }
}
