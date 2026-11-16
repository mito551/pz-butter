package revivalfix;

public class ZombiesTest {
    public static void main(String[] a) {
        assert Zombies.keepTarget(true, null);
        assert Zombies.keepTarget(true, Boolean.FALSE);
        assert !Zombies.keepTarget(true, Boolean.TRUE);
        assert !Zombies.keepTarget(true, "x");
        assert !Zombies.keepTarget(false, null);
        assert !Zombies.broken();
        System.out.println("ZombiesTest ok");
    }
}
