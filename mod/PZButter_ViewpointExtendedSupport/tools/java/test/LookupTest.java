import ves.perf.Lookup;

public class LookupTest {
    public static void main(String[] args) throws Exception {
        Lookup.clear();
        assert Lookup.field("a.B", "x") == null : "a miss";
        var f = String.class.getDeclaredField("value");
        Lookup.storeField("java.lang.String", "value", f);
        assert Lookup.field("java.lang.String", "value") == f : "a success is remembered";
        Lookup.storeField("a.B", "y", null);
        assert Lookup.field("a.B", "y") == null && Lookup.size() == 1 : "a failure is not remembered";

        var m = String.class.getDeclaredMethod("indexOf", int.class);
        var m2 = String.class.getDeclaredMethod("indexOf", String.class);
        Lookup.storeMethod("java.lang.String", "indexOf", new Class<?>[] {int.class}, m);
        assert Lookup.method("java.lang.String", "indexOf", new Class<?>[] {int.class}) == m;
        assert Lookup.method("java.lang.String", "indexOf", new Class<?>[] {String.class}) == null : "the parameter types are part of the key";
        Lookup.storeMethod("java.lang.String", "indexOf", new Class<?>[] {String.class}, m2);
        assert Lookup.method("java.lang.String", "indexOf", new Class<?>[] {String.class}) == m2;
        assert Lookup.method("java.lang.String", "indexOf", null) == null && Lookup.method("java.lang.String", "indexOf", new Class<?>[0]) == null : "no parameters is its own key";
        System.out.println("LookupTest ok");
    }
}
