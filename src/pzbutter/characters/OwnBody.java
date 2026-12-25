package pzbutter;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.util.vector.Matrix4f;
import org.lwjgl.util.vector.Vector3f;
import zombie.asset.Asset;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.skinnedmodel.HelperFunctions;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.ModelInstance;
import zombie.core.skinnedmodel.model.ModelInstanceTextureCreator;
import zombie.core.textures.Texture;

/**
 * C-438b: some players' own character is invisible from the second start on, and the game does not say why. It draws no body while the model,
 * the skeleton or one texture of the clothes is missing, and a file that failed to load stays missing. 20 s after a world starts, one log line
 * says that the body can be drawn, or what is missing.
 */
public final class OwnBody {
    private OwnBody() {}

    /** Game thread, at world start. The check itself runs on the game thread too: the bone positions use the game's shared scratch. */
    public static void checkLater() {
        Threads.daemon(() -> {
            try {
                Thread.sleep(20_000);
                zombie.MainThread.invokeOnMainThread(OwnBody::check);
            } catch (Throwable t) { Log.say("own character: not checked: " + t); }
        }, "PZButter-own-body").start();
    }

    private static void check() {
        for (IsoPlayer p : IsoPlayer.players) {
            if (p == null) continue;
            try {
                var facts = new ArrayList<String>();
                var missing = missing(p, facts);
                Log.say("own character " + (missing.isEmpty() ? "can be drawn" : "is NOT drawn: " + String.join("; ", missing)) + " (" + String.join(", ", facts) + ")");
            } catch (Throwable t) { Log.say("own character: not checked: " + t); }
        }
    }

    private static List<String> missing(IsoPlayer p, List<String> facts) {
        var out = new ArrayList<String>();
        float alpha = p.getAlpha(p.getPlayerNum());
        facts.add("alpha " + alpha);
        if (p.isInvisible()) facts.add("invisible mode");
        if (p.getVehicle() != null) facts.add("in a vehicle");
        if (alpha <= 0) out.add("faded out");
        if (!Core.getInstance().isDisplayPlayerModel()) out.add("the player model is switched off");
        ModelInstance body = p.getModel();
        if (body == null || body.model == null || !p.hasActiveModel()) {
            out.add("no body model");
            return out;
        }
        need(out, "body model " + body.model.name, body.model);
        if (body.model.mesh != null) {
            need(out, "body mesh", body.model.mesh);
            if (body.model.mesh.vb == null) out.add("the body mesh is not on the graphics card");
        }
        if (body.tex == null) out.add("no skin texture");
        AnimationPlayer bones = body.animPlayer;
        if (bones == null || !bones.hasSkinningData()) out.add("no skeleton");
        else {
            facts.add(bones.getSkinningData().animationClips.size() + " animations");
            float size = extent(bones);
            facts.add("bones " + size + " apart");
            if (!(size > 0.1f && size < 10f)) out.add("the bones are in one point, far apart or not a number");
        }
        for (ModelInstance m : body.sub) if (m.model != null) need(out, "model " + m.model.name, m.model);
        facts.add(body.sub.size() + " worn models");
        out.addAll(unfinishedClothes(p.getTextureCreator()));
        return out;
    }

    private static void need(List<String> out, String what, Asset a) {
        if (!a.isReady()) out.add(what + (a.isFailure() ? " failed to load" : " is still loading"));
    }

    /** The largest distance between two bones along one axis; NaN when one is not a number. */
    private static float extent(AnimationPlayer bones) {
        float[] lo = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE}, hi = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        var m = new Matrix4f();
        var v = new Vector3f();
        for (int i = 0, n = bones.getNumBones(); i < n; i++) {
            HelperFunctions.getPosition(bones.getBoneModelTransform(i, m), v);
            float[] at = {v.x, v.y, v.z};
            for (int k = 0; k < 3; k++) { lo[k] = Math.min(lo[k], at[k]); hi[k] = Math.max(hi[k], at[k]); }
        }
        return Math.max(hi[0] - lo[0], Math.max(hi[1] - lo[1], hi[2] - lo[2]));
    }

    /** What the picture of skin and clothes waits for: the game draws nothing of the character before it is made. Null: it is made. */
    static List<String> unfinishedClothes(ModelInstanceTextureCreator clothes) {
        var out = new ArrayList<String>();
        if (clothes == null || clothes.isRendered()) return out;
        out.add("the picture of its skin and clothes is not made");
        try {
            Field f = ModelInstanceTextureCreator.class.getDeclaredField("texturesNotReady");
            f.setAccessible(true);
            for (Object t : (List<?>) f.get(clothes)) need(out, "texture " + ((Texture) t).getName(), (Texture) t);
        } catch (ReflectiveOperationException e) { out.add(e.toString()); }
        return out;
    }
}
