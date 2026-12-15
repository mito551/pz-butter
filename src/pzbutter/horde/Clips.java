package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import org.lwjgl.util.vector.Matrix4f;
import zombie.core.skinnedmodel.animation.AnimationClip;
import zombie.core.skinnedmodel.animation.Keyframe;
import zombie.core.skinnedmodel.model.SkinningBone;
import zombie.core.skinnedmodel.model.SkinningData;

/** Flat copies of the game's unchanging data: clip frames, skeleton, skin offsets. Made on the game thread, read from any. */
final class Clips {
    private Clips() {}

    static final class Clip { final int[] at = new int[61]; float[] t; float[] v; }   // v: pos3 rot4 per frame

    static final class Skel { int n; int[] parent; boolean ok; }

    static final class Skin { int id; float[] off; int[] map; int n; SkinningData from; boolean ok; }

    private static final IdentityHashMap<AnimationClip, Clip> clips = new IdentityHashMap<>();
    private static final IdentityHashMap<SkinningData, Skel> skels = new IdentityHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<SkinningData, Skin> skins = new java.util.concurrent.ConcurrentHashMap<>();   // a palette is prepared off the game thread too
    private static final ArrayList<Skin> uniq = new ArrayList<>();
    static final Clip NONE = new Clip();

    static Clip clip(AnimationClip c) { Clip r = clips.get(c); if (r == null) clips.put(c, r = make(c)); return r; }

    private static Clip make(AnimationClip c) {
        if (c.isRagdoll) return NONE;
        Clip r = new Clip(); int n = 0;
        for (int b = 0; b < 60; b++) { r.at[b] = n; n += c.getBoneFramesAt(b).length; }
        r.at[60] = n;
        r.t = new float[n]; r.v = new float[n * 7]; int i = 0;
        for (int b = 0; b < 60; b++)
            for (Keyframe k : c.getBoneFramesAt(b)) {
                int o = i * 7; r.t[i] = k.time;
                if (k.position != null) { r.v[o] = k.position.x; r.v[o + 1] = k.position.y; r.v[o + 2] = k.position.z; }
                if (k.rotation != null) { r.v[o + 3] = k.rotation.x; r.v[o + 4] = k.rotation.y; r.v[o + 5] = k.rotation.z; r.v[o + 6] = k.rotation.w; }
                else r.v[o + 6] = 1;
                i++;
            }
        return r;
    }

    static Skel skel(SkinningData d) {
        Skel s = skels.get(d);
        if (s != null) return s;
        s = new Skel(); s.n = d.numBones(); s.parent = new int[s.n]; s.ok = s.n > 0 && s.n <= 60;
        for (int i = 0; i < s.n && s.ok; i++) {
            SkinningBone b = d.getBoneAt(i);
            if (b == null || b.index != i) { s.ok = false; break; }
            s.parent[i] = b.parent == null ? -1 : b.parent.index;
            if (i == 0 ? s.parent[0] != -1 : (s.parent[i] < 0 || s.parent[i] >= i)) s.ok = false;
        }
        skels.put(d, s);
        return s;
    }

    static Skin known(Object to) { return to == null ? null : skins.get(to); }

    static Skin skin(SkinningData to, SkinningData from) { Skin s = skins.get(to); return s != null && s.from == from ? s : make(to, from); }

    private static synchronized Skin make(SkinningData to, SkinningData from) {
        Skin s;
        s = new Skin(); s.from = from; s.n = to.numBones(); s.off = new float[s.n * 12]; s.ok = true;
        int fn = from.numBones(); s.map = new int[fn];
        for (int i = 0; i < fn; i++) {
            Integer x = to.boneIndices.get(from.getBoneAt(i).name);
            s.map[i] = x == null ? -1 : x;
            if (s.map[i] >= s.n) s.ok = false;
        }
        if (to.boneOffset == null || to.boneOffset.size() < s.n) s.ok = false;
        else for (int i = 0; i < s.n; i++) {
            Matrix4f m = to.boneOffset.get(i);
            if (m == null || m.m30 != 0 || m.m31 != 0 || m.m32 != 0 || m.m33 != 1) { s.ok = false; break; }
            M.put(m, s.off, i * 12);
        }
        // clothing with the body's own skeleton takes the same number: the palette need not be sent
        for (Skin q : uniq)
            if (q.ok && s.ok && q.n == s.n && q.from == from && Arrays.equals(q.map, s.map) && Arrays.equals(q.off, s.off)) { s.id = q.id; break; }
        if (s.id == 0) { uniq.add(s); s.id = uniq.size(); }
        skins.put(to, s);
        return s;
    }
}
