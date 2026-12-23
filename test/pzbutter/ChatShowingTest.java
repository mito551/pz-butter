package pzbutter;

/** vehicleChatSkip: the count of showing texts, and both rewrites. */
public final class ChatShowingTest {
    private ChatShowingTest() {}

    public static void run() {
        boolean was = ChatShowing.guard.on;
        try {
            ClassLoader cl = ClassLoader.getSystemClassLoader();
                byte[] out = ChatShowing.rewrite(FastTest.bytes(ChatShowing.CLS + ".class"), cl);
                assert out != null && FastTransform.verifyError(out, cl) == null : "the rewrite fits the game class";
            assert ChatShowing.counted : "ChatElement reports";
            byte[] lines = ChatShowing.rewriteLines(FastTest.bytes(ChatShowing.LINES + ".class"), cl);
            assert lines != null && FastTransform.verifyError(lines, cl) == null : "the inner class too";
            ChatShowing.guard.on = true;
            ChatShowing.resetForTest();
            assert ChatShowing.none() : "nothing shows";
            ChatShowing.note(false, true);
            assert !ChatShowing.none() : "a text starts";
            ChatShowing.note(true, true);
            assert !ChatShowing.none() : "a second line in it";
            ChatShowing.note(true, false);
            assert ChatShowing.none() : "it ends";
            ChatShowing.counted = false;
            assert !ChatShowing.none() : "without the report the game walks the parts itself";
        } finally { ChatShowing.guard.on = was; ChatShowing.counted = false; ChatShowing.resetForTest(); }
    }
}
