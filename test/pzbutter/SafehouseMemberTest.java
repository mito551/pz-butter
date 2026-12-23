package pzbutter;

/** safehouseSecondMember: who belongs, and the rewrite. */
public final class SafehouseMemberTest {
    private SafehouseMemberTest() {}

    public static void run() {
        java.util.List<String> players = java.util.List.of("ann", "bob");
        assert SafehouseMember.member("eve", "eve", players) : "the owner";
        assert SafehouseMember.member("bob", "eve", players) : "a member";
        assert !SafehouseMember.member("mallory", "eve", players) : "a stranger";
        assert !SafehouseMember.member("bob", null, java.util.List.of()) && !SafehouseMember.member(null, null, players) : "nothing known: no";
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = SafehouseMember.rewrite(FastTest.bytes(SafehouseMember.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "the rewrite fits the game class";
    }
}
