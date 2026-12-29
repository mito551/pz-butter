package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/** Side gate: client keys inert on a server, server keys inert on a client, one line when suppressed. */
final class SideTest {
    private SideTest() {}

    static void run() {
        clientKeyOffOnServer();
        serverKeyOffOnClient();
        bothKeyEverywhere();
        serverStartIsBundledToo();
        noLoadInsideTransformer();
        startedByTheGamesLauncher();
        Side.resetForTest();
    }

    /** C-157: inside a transformer call the side comes from the command line and no game class is touched. */
    private static void noLoadInsideTransformer() {
        Side.resetForTest();
        assert !Side.noLoad();
        Side.enterTransform();
        try {
            assert Side.noLoad();
            assert Side.server() == Side.serverCommand(System.getProperty("sun.java.command")) && !Side.mpClient();
            Side.enterTransform(); Side.exitTransform();
            assert Side.noLoad() : "nested exit must keep the outer call's guard";
        } finally { Side.exitTransform(); }
        assert !Side.noLoad();
    }

    /** 2026-12-26: the game's own launcher makes Java without a command line, so a Linux server passed for a client while its classes were rewritten. */
    private static void startedByTheGamesLauncher() {
        try {
            java.nio.file.Path f = java.nio.file.Files.createTempFile("launcher", ".json");
            java.nio.file.Files.writeString(f, "{\n\t\"mainClass\": \"zombie/network/GameServer\",\n\t\"classpath\": [\"java/.\"]\n}");
            assert Side.serverStart(null, f) && Side.serverStart("", f) : "the launcher file names the server";
            assert !Side.serverStart("zombie.gameStates.MainScreenState", f) : "a command line wins over the file";
            java.nio.file.Files.writeString(f, "{\"mainClass\": \"zombie/gameStates/MainScreenState\"}");
            assert !Side.serverStart(null, f) : "the game itself";
            assert Side.serverStart("zombie.network.GameServer -servername x", f);
            java.nio.file.Files.delete(f);
            assert !Side.serverStart(null, f) : "no file: a client, as before";
        } catch (java.io.IOException e) { throw new RuntimeException(e); }
    }

    private static void clientKeyOffOnServer() {
        Side.forTest(true, false);
        assert Side.server() && !Side.mpClient();
        String out = capture(() -> { assert !Side.allowed("texCompress"); });
        assert out.contains("texCompress: off (server)") : out;
        String again = capture(() -> { assert !Side.allowed("texCompress"); });
        assert again.isEmpty() : "second ask must not log again: " + again;
    }

    private static void serverKeyOffOnClient() {
        Side.forTest(false, true);
        assert !Side.server() && Side.mpClient();
        String out = capture(() -> { assert !Side.allowed("containerSendGuard"); });
        assert out.contains("containerSendGuard: off (client)") : out;
        assert Side.allowed("vehicleEarlyParse");   // plain client key stays readable

        Side.forTest(false, false);
        assert !Side.server() && !Side.mpClient();
        String single = capture(() -> { assert !Side.allowed("serverTickLog"); });
        assert single.contains("serverTickLog: off (client)") : single;
    }

    private static void bothKeyEverywhere() {
        for (boolean server : new boolean[] {true, false}) {
            for (boolean mp : new boolean[] {true, false}) {
                Side.forTest(server, mp);
                assert Side.allowed("frameLog");
                assert Side.allowed("loaderCpuFixes");
            }
        }
        // A client key is readable in single player too.
        Side.forTest(false, false);
        assert Side.allowed("texCompress");
    }

    /** C-549: a server loads the same Java mods and script files; hooking them one by one was 110 of its 150 s start. */
    private static void serverStartIsBundledToo() {
        Side.forTest(true, false);
        for (String k : new String[] {"zbPatchBatch", "zbRetransformBatch", "scriptHeaderFast", "xmlShareFast"}) assert Side.allowed(k) : k;
        SelfTest.load("enabled=true\n");
        assert Settings.flag("zbPatchBatch") && Settings.flag("zbRetransformBatch") : "on by default on a server";
    }

    private static String capture(Runnable r) {
        PrintStream old = System.out;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(buf, true, StandardCharsets.UTF_8));
            r.run();
        } finally {
            System.setOut(old);
        }
        return buf.toString(StandardCharsets.UTF_8);
    }
}
