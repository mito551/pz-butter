package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.Arrays;
import java.util.IdentityHashMap;
import zombie.core.skinnedmodel.advancedanimation.AnimatedModel;
import zombie.core.skinnedmodel.model.ModelInstance;
import zombie.core.skinnedmodel.visual.BaseVisual;
import zombie.core.skinnedmodel.visual.HumanVisual;
import zombie.core.skinnedmodel.visual.ItemVisual;
import zombie.core.skinnedmodel.visual.ItemVisuals;

/** Mannequins the game draws without the tile cache (translucent ones near the hero): the game reassembles the model and the
 *  clothing's texture every frame. With the same body, clothing and pose, what was assembled stays. Any difference, clothing not
 *  ready and once in REDO frames - the game's full path. */
public final class Dolls {
    private Dolls() {}

    static final int REDO = 600;

    static final class D { long sig; ModelInstance mi; int at; }

    static final IdentityHashMap<AnimatedModel, D> map = new IdentityHashMap<>(); static int made, kept;

    public static void init() { pzbutter.WorldExit.join("hordeDolls", Dolls::clear).holds(map::size); }

    static void clear() { map.clear(); }

    /** The setModelData call inside IsoMannequin.render. */
    public static void set(AnimatedModel a, BaseVisual b, ItemVisuals v) {
        if (!pzbutter.Settings.flag("hordeDolls") || !(b instanceof HumanVisual h)) { a.setModelData(b, v); return; }
        D d = map.get(a); long s = 0;
        try { s = sig(a, h, v); } catch (Throwable t) { Events.guard.fail(t); }
        if (d != null && s != 0 && d.sig == s && d.mi != null && d.mi == a.modelInstance && HordeCore.frame - d.at < REDO && HordeCore.frame >= d.at) { kept++; return; }
        a.setModelData(b, v); made++;
        if (d == null) { if (map.size() > 500) map.clear(); map.put(a, d = new D()); }
        d.sig = s; d.at = HordeCore.frame; d.mi = s != 0 && a.isReadyToRender() ? a.modelInstance : null;
    }

    static long m(long h, Object o) { return h * 31 + (o == null ? 0 : o.hashCode()); }
    static long m(long h, byte[] b) { return h * 31 + Arrays.hashCode(b); }

    /** 0 = the clothing is still loading. */
    static long sig(AnimatedModel a, HumanVisual h, ItemVisuals v) {
        long s = v.size() + 1;
        s = m(s, h.skinTextureName); s = s * 31 + h.skinTexture;
        s = m(s, h.skinColor); s = m(s, h.hairModel); s = m(s, h.beardModel); s = m(s, h.hairColor); s = m(s, h.beardColor);
        s = s * 31 + h.bodyHair; s = s * 31 + h.zombieRotStage; s = m(s, h.forceModelScript); s = s * 31 + System.identityHashCode(h.getModel());
        s = m(s, h.blood); s = m(s, h.dirt); s = m(s, h.holes);
        s = m(s, a.state); s = m(s, a.animSetName);
        s = s * 31 + (h.isFemale() ? 1 : 2);
        for (int i = 0, n = v.size(); i < n; i++) { s = one(s, v.get(i)); if (s == 0) return 0; }
        ItemVisuals q = h.getBodyVisuals(); s = s * 31 + q.size();
        for (int i = 0, n = q.size(); i < n; i++) { s = one(s, q.get(i)); if (s == 0) return 0; }
        return s == 0 ? 1 : s;
    }

    static long one(long s, ItemVisual i) {
        var c = i.getClothingItem(); if (c != null && !c.isReady()) return 0;
        s = s * 31 + System.identityHashCode(i); s = s * 31 + System.identityHashCode(c);
        s = m(s, i.alternateModelName); s = s * 31 + Float.floatToRawIntBits(i.hue); s = m(s, i.tint);
        s = s * 31 + i.baseTexture; s = s * 31 + i.textureChoice;
        s = m(s, i.decal); s = m(s, i.blood); s = m(s, i.dirt); s = m(s, i.holes);
        s = m(s, i.basicPatches); s = m(s, i.denimPatches); s = m(s, i.leatherPatches);
        return s == 0 ? 1 : s;
    }

    /** The pose changes with the Pose variable; without resetting the model it is invisible. */
    public static void sync(zombie.iso.objects.IsoMannequin q) {
        AnimatedModel a = q.animatedModel;
        if (a != null) { D d = map.get(a); if (d != null) d.mi = null; }
    }
}
