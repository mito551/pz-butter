package pzbutter;

import zombie.network.GameClient;
import zombie.network.GameServer;

/** Viewpoint's own FixedTick, asked why it does not run: on a server it names multiplayer, with vpServerExtraFrames it goes on to its other conditions. */
public final class VpServerFramesTest {
    public static void run() throws Exception {
        if (VpJar.missing("VpServerFramesTest")) return;
        boolean client = GameClient.client, server = GameServer.server;
        try {
            GameClient.client = true;
            GameServer.server = false;
            assert why(new VpJar.Loader()).contains("multiplayer") : "Viewpoint as it is";
            var l = new VpJar.Loader().with(VpServerFrames.CLS, VpServerFrames::rewrite);
            assert why(l).equals("not in play") : why(l);
            GameServer.server = true;
            assert why(l).contains("multiplayer") : "a server itself stays out";
        } finally { GameClient.client = client; GameServer.server = server; }
        assert Settings.flag("vpServerExtraFrames") : "on since 2026-12-30: played with on a server, better than without";
    }

    private static String why(VpJar.Loader l) throws Exception {
        return (String) VpJar.method(l.load(VpServerFrames.CLS), "why", boolean.class).invoke(null, true);
    }
}
