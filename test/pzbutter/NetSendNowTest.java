package pzbutter;

/** netSendNow: stock off a client, and the rewrite. */
public final class NetSendNowTest {
    private NetSendNowTest() {}

    public static void run() throws Exception {
        boolean was = NetSendNow.guard.on;
        try {
            NetSendNow.guard.on = true;
            assert NetSendNow.priority() == 1 : "not a client here: stock";
            ClassLoader cl = ClassLoader.getSystemClassLoader();
            byte[] out = NetSendNow.rewrite(FastTest.bytes(NetSendNow.CLS + ".class"), cl);
            assert out != null && FastTransform.verifyError(out, cl) == null : "rewrite fits the game class";
        } finally { NetSendNow.guard.on = was; }
    }
}
