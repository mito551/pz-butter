package pzbutter;

final class VpArrivalTest {
    public static void main(String[] args) {
        VpT.check(!VpArrival.jumped(0, 0, 40, 40) && VpArrival.jumped(0, 0, 60, 41) && VpArrival.jumped(500, 500, 0, 0), "a jump is more than 100 tiles (manhattan)");
        VpT.check(VpArrival.boosted(1_000_000, 5, 10) == VpArrival.BOOST_NS, "during the boost: at least 4 ms");
        VpT.check(VpArrival.boosted(9_000_000, 5, 10) == 9_000_000, "raise only: Viewpoint's larger value stays");
        VpT.check(VpArrival.boosted(1_000_000, 10, 10) == 1_000_000 && VpArrival.boosted(1_000_000, 11, 10) == 1_000_000, "after the boost: Viewpoint's own value");
        System.out.println("ArrivalTest ok");
    }
}
