package pzbutter;

import java.util.Map;

/** K9: the callback classifier over the game's own registerVariableCallbacks (headless, real class bytes). */
final class CallbackPurityTest {
    private CallbackPurityTest() {}

    static void run() {
        Map<String, Boolean> z = CallbackPurity.classify(FastTest.bytes("zombie/characters/IsoZombie.class"));
        Map<String, Boolean> g = CallbackPurity.classify(FastTest.bytes("zombie/characters/IsoGameCharacter.class"));
        assert z.size() > 20 && g.size() > 30 : "the registrations were found: " + z.size() + " " + g.size();
        long zp = z.values().stream().filter(b -> b).count(), gp = g.values().stream().filter(b -> b).count();
        assert zp > 0 && gp > 0 && zp < z.size() + 1 : "some callbacks are pure: " + zp + "/" + z.size() + " " + gp + "/" + g.size();
        // the first IsoZombie callback in the registration list reads one field
        assert Boolean.TRUE.equals(z.get("bClient")) : "bClient reads GameClient.client";
        assert Boolean.TRUE.equals(z.get("bMultiplayer")) : "bMultiplayer";
        System.out.println("CallbackPurityTest ok (zombie " + zp + "/" + z.size() + " pure, character " + gp + "/" + g.size() + " pure)");
    }
}
