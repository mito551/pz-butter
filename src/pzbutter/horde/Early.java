package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import zombie.asset.Asset;
import zombie.asset.FileTask_LoadImageData;
import zombie.characters.animals.AnimalDefinitions;
import zombie.core.Core;
import zombie.core.skinnedmodel.advancedanimation.AnimationSet;
import zombie.core.textures.ImageData;
import zombie.core.textures.TextureID;
import zombie.core.textures.TextureIDAssetManager;
import zombie.iso.IsoWorld;

/** One-off stops of the game, moved to where they are not seen. The game's code computes everything; only the timing changes. */
public final class Early {
    private Early() {}

    private static volatile int bad;
    private static boolean on(int b) { return (bad & b) == 0 && bit(b); }   // after its own error - the game's ordinary path until the restart

    private static boolean bit(int b) {
        return switch (b) { case MIPS -> pzbutter.Settings.flag("hordeMips"); case BEASTS -> pzbutter.Settings.flag("hordeBeasts"); default -> false; };
    }

    static final int MIPS = 1, BEASTS = 2;

    private static final ConcurrentHashMap<String, Integer> big = new ConcurrentHashMap<>();

    /** The start of TextureIDAssetManager.startLoading: which size limit the game will later shrink the picture by. */
    public static void ask(TextureIDAssetManager m, Asset a) {
        if (!on(MIPS)) return;
        try {
            if (a instanceof TextureID t && t.assetParams != null && t.assetParams.subTexture == null && (t.assetParams.flags & 384) != 0) {
                if (big.size() > 20000) big.clear();
                big.put(a.getPath().getPath(), t.assetParams.flags);
            }
        } catch (Throwable t) { bad |= MIPS; Events.guard.fail(t); }
    }

    /** The end of the file read, the loading thread: the shrunk copies that TextureID.limitMaxSize asks for first on the game thread. */
    public static Object mips(Object v, FileTask_LoadImageData f) {
        Integer g = f.imageName == null ? null : big.remove(f.imageName);
        if (g == null || !on(MIPS) || !(v instanceof ImageData d)) return v;
        try {
            int max = Core.getInstance().getMaxTextureSizeFromFlags(g);
            if (max <= 0 || d.getData() == null || d.getWidth() <= max && d.getHeight() <= max) return v;
            long t = System.nanoTime();
            d.preserveTransparentColor = true; d.getMipMapData(1);
            pzbutter.Log.say("horde perf: shrunk copies " + d.getWidth() + "x" + d.getHeight() + " in advance, " + (System.nanoTime() - t) / 1_000_000 + " ms, " + f.imageName.substring(f.imageName.replace('\\', '/').lastIndexOf('/') + 1));
        } catch (Throwable t) { bad |= MIPS; Events.guard.fail(t); }
        return v;
    }

    /** The end of IsoWorld.init, the world loading thread: the animals' animation sets. */
    public static void beasts(IsoWorld w) {
        if (!on(BEASTS)) return;
        try {
            long t = System.nanoTime(); int n = 0;
            TreeSet<String> s = new TreeSet<>(); s.add("cow");
            for (AnimalDefinitions d : AnimalDefinitions.getAnimalDefs().values()) if (d.animset != null) s.add(d.animset);
            for (String a : s) if (!AnimationSet.setMap.containsKey(a)) { AnimationSet.GetAnimationSet(a, false); n++; }
            if (n > 0) pzbutter.Log.say("horde perf: the animals' animation sets in advance: " + n + " of " + s.size() + ", " + (System.nanoTime() - t) / 1_000_000 + " ms");
        } catch (Throwable t) { bad |= BEASTS; Events.guard.fail(t); }
    }
}
