package pzbutter;

import java.util.ArrayList;
import zombie.core.skinnedmodel.model.ModelInstanceTextureCreator;
import zombie.core.textures.Texture;

/** The log line about an own character that is not drawn names the texture it waits for. */
final class OwnBodyTest {
    private OwnBodyTest() {}

    @SuppressWarnings("unchecked")
    static void run() throws Exception {
        assert OwnBody.unfinishedClothes(null).isEmpty() : "nothing left to make";
        var clothes = new ModelInstanceTextureCreator();
        var f = ModelInstanceTextureCreator.class.getDeclaredField("texturesNotReady");
        f.setAccessible(true);
        var shirt = new Texture();
        Game.poke(Texture.class, "name", shirt, "media/textures/Shirt.png");
        ((ArrayList<Texture>) f.get(clothes)).add(shirt);
        var out = OwnBody.unfinishedClothes(clothes);
        assert out.size() == 2 && out.get(1).equals("texture media/textures/Shirt.png is still loading") : out;
        System.out.println("[test] OwnBodyTest ok");
    }
}
