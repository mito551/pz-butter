package pzbutter;

import zombie.core.skinnedmodel.model.VertexBufferObject;

/** blendAttribCache: oracle (positions equal the game's two PZArrayUtil.indexOf searches) and guard off. */
public final class BlendAttribCacheTest {
    static void run() {
        var T = VertexBufferObject.VertexType.values();
        var rnd = new java.util.Random(7);
        for (int n = 0; n < 200; n++) {
            var els = new VertexBufferObject.VertexElement[1 + rnd.nextInt(8)];
            for (int i = 0; i < els.length; i++) { els[i] = new VertexBufferObject.VertexElement(); els[i].type = T[rnd.nextInt(T.length)]; }
            int[] s = BlendAttribCache.slots(els);
            assert s[0] == zombie.util.list.PZArrayUtil.indexOf(els, x -> x.type == VertexBufferObject.VertexType.BlendWeightArray);
            assert s[1] == zombie.util.list.PZArrayUtil.indexOf(els, x -> x.type == VertexBufferObject.VertexType.BlendIndexArray);
        }
        boolean was = BlendAttribCache.guard.on;
        BlendAttribCache.guard.on = false;
        try { assert !BlendAttribCache.finish(null, null, true) : "guard off: stock"; } finally { BlendAttribCache.guard.on = was; }
        System.out.println("BlendAttribCacheTest ok");
    }
}
