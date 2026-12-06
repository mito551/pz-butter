package pzbutter;

import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoMovingObject;

/** C4: Nearness answers as the old per-site loops did (copied here as references). */
final class NearnessTest {
    static void run() {
        IsoPlayer[] was = IsoPlayer.players.clone();
        int numWas = IsoPlayer.numPlayers;
        try {
            for (int n : new int[] {0, 1, 4}) { fill(n); sameAsOldLoops(); }
            fill(4);
            for (int i = 0; i < 4; i++) if (IsoPlayer.players[i] != null) ChunkShimTest.set(IsoPlayer.players[i], IsoGameCharacter.class, "health", 0f);
            assert Nearness.dist(zombieAt(1f, 1f), true) == Float.MAX_VALUE : "every player dead: none";
            assert Nearness.distSq(zombieAt(1f, 1f), false, 4) != Float.MAX_VALUE : "dead players count when asked";
            assert Nearness.isLocalPlayer(IsoPlayer.players[0]) && !Nearness.isLocalPlayer(zombieAt(0f, 0f));
        } finally {
            System.arraycopy(was, 0, IsoPlayer.players, 0, was.length);
            IsoPlayer.numPlayers = numWas;
        }
    }

    /** 0 players, or n slots where slot 1 is null (n > 1). */
    private static void fill(int n) {
        java.util.Arrays.fill(IsoPlayer.players, null);
        IsoPlayer.numPlayers = n;
        for (int i = 0; i < n; i++) if (!(n > 1 && i == 1)) IsoPlayer.players[i] = player(3f + 5f * i, 7f - 2f * i);
    }

    private static IsoPlayer player(float x, float y) {
        IsoPlayer p = ChunkShimTest.fakePlayer(false);
        ChunkShimTest.set(p, IsoMovingObject.class, "x", x);
        ChunkShimTest.set(p, IsoMovingObject.class, "y", y);
        ChunkShimTest.set(p, IsoGameCharacter.class, "health", 1f);
        return p;
    }

    private static IsoMovingObject zombieAt(float x, float y) {
        IsoMovingObject z = (IsoMovingObject) ChunkShimTest.allocate(zombie.characters.IsoZombie.class);
        ChunkShimTest.set(z, IsoMovingObject.class, "x", x);
        ChunkShimTest.set(z, IsoMovingObject.class, "y", y);
        return z;
    }

    private static void sameAsOldLoops() {
        for (float[] at : new float[][] {{0f, 0f}, {4.5f, 6f}, {20f, -3f}}) {
            IsoMovingObject z = zombieAt(at[0], at[1]);
            // AnimSkip's loop: non-null players among localPlayers slots, squared
            float best = Float.MAX_VALUE;
            for (int i = 0; i < IsoPlayer.numPlayers; i++) {
                IsoPlayer p = IsoPlayer.players[i];
                if (p == null) continue;
                float dx = z.getX() - p.getX(), dy = z.getY() - p.getY();
                best = Math.min(best, dx * dx + dy * dy);
            }
            assert Nearness.distSq(z, false, IsoPlayer.numPlayers) == best : "distSq " + IsoPlayer.numPlayers;
            // LuaZombie's loop (no dead players here: health is 1, so isDead would read the body damage; skipDead is tested above)
            float len = Float.MAX_VALUE;
            for (int i = 0; i < IsoPlayer.numPlayers; i++) {
                IsoPlayer p = IsoPlayer.players[i];
                if (p == null) continue;
                float dx = p.getX() - z.getX(), dy = p.getY() - z.getY();
                len = Math.min(len, (float) Math.sqrt(dx * dx + dy * dy));
            }
            assert Nearness.dist(z, false) == len : "dist";
            // Calm and onSimLevel: the game's DistTo (|dx| + |dy|)
            float man = Float.MAX_VALUE;
            for (int i = 0; i < IsoPlayer.numPlayers; i++) {
                IsoPlayer p = IsoPlayer.players[i];
                if (p == null) continue;
                man = Math.min(man, z.DistTo(p));
            }
            assert Nearness.distTo(z) == man : "distTo";
        }
    }
}
