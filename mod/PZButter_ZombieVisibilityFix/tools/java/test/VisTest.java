import zvffix.Vis;

/** Plan 21 Task 2: what runs without a game must not throw, and the third error trips the breaker. */
public class VisTest {
    public static void main(String[] args) {
        // none of these throw; the first two count as Java errors 1 and 2
        Vis.zvfZombie(null, 0);
        Vis.zvfZombie("x", 0);
        Vis.zvfPlayer(null);
        Vis.zvfObject(null);
        Vis.zvfZombieCreate(null);
        Vis.zvfClean();

        // a third error sets broken: zvfTick reports -1 and keeps reporting it after a clean
        Vis.zvfZombie("x", 0);
        assert Vis.zvfTick(0, false) == -1;

        Vis.zvfClean();
        assert Vis.zvfTick(0, false) == -1;

        System.out.println("VisTest ok");
    }
}
