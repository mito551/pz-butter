package pzbutter;

import java.util.ArrayList;
import zombie.asset.AssetPath;
import zombie.core.skinnedmodel.model.ModelInstanceTextureCreator;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureAssetManager;

/** The log line about an own character that is not drawn names the texture it waits for. */
final class OwnBodyTest {
    private OwnBodyTest() {}

    @SuppressWarnings("unchecked")
    static void run() throws Exception {
        assert OwnBody.unfinishedClothes(null).isEmpty() : "nothing left to make";
        var clothes = new ModelInstanceTextureCreator();
        var f = ModelInstanceTextureCreator.class.getDeclaredField("texturesNotReady");
        f.setAccessible(true);
        ((ArrayList<Texture>) f.get(clothes)).add(new Texture(new AssetPath("media/textures/Shirt.png"), TextureAssetManager.instance, null));
        var out = OwnBody.unfinishedClothes(clothes);
        assert out.size() == 2 && out.get(1).equals("texture media/textures/Shirt.png is still loading") : out;
        System.out.println("[test] OwnBodyTest ok");
    }
}
