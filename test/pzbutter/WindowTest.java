package pzbutter;

/** Plan 38 T10/T12: Window's due/ready rule and Threads.daemon. */
final class WindowTest {
    private WindowTest() {}

    static void run() {
        Window w = new Window(60_000);
        assert w.due(0) == Window.FIRST : "first call starts the window";
        assert w.due(59_999) == Window.NOT_DUE;
        assert w.due(60_000) == 60_000 : "due at exactly one period, returns the elapsed time";
        assert w.due(60_001) == Window.NOT_DUE : "restarted at that call";
        assert w.due(125_000) == 65_000;
        Window r = new Window(10);
        r.ready(0);
        assert r.ready(15) == 15 && r.ready(16) == 16 : "ready keeps the window open until restart";
        r.restart(16);
        assert r.ready(20) == Window.NOT_DUE;
        r.reset();
        assert r.ready(100) == Window.FIRST : "reset starts over";

        Thread t = Threads.daemon(() -> {}, "PZButter x");
        assert t.isDaemon() && t.getName().equals("PZButter x") && t.getState() == Thread.State.NEW : "unstarted daemon";
    }
}
