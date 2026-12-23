package pzbutter;

import java.util.ArrayList;
import zombie.core.textures.TextureCombinerCommand;

/** itemTexKept and uniformScratch: both classes rewrite once and verify; nothing is kept without a loaded texture. */
public final class ItemTexCacheTest {
    private ItemTexCacheTest() {}

    public static void run() throws Exception {
        assert ItemTexCache.ingredients(new ArrayList<>()) == null : "no ingredients";
        var one = new ArrayList<TextureCombinerCommand>();
        one.add(new TextureCombinerCommand());
        assert ItemTexCache.ingredients(one) == null : "a texture that is not there";
        ClassLoader cl = ItemTexCacheTest.class.getClassLoader();
        var cf = FastTransform.classFile(cl);
        byte[] item = ItemTexCache.rewrite(cl.getResourceAsStream(ItemTexCache.CLS + ".class").readAllBytes(), cl);
        assert item != null && cf.verify(item).isEmpty();
        assert ItemTexCache.rewrite(item, cl) == null : "once";
        byte[] uniform = UniformScratch.rewrite(cl.getResourceAsStream(UniformScratch.CLS + ".class").readAllBytes(), cl);
        assert uniform != null && cf.verify(uniform).isEmpty();
        assert UniformScratch.rewrite(uniform, cl) == null : "once";
    }
}
