package pzbutter;

import java.util.IdentityHashMap;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.math.PZMath;
import zombie.iso.IsoCamera;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.fboRenderChunk.ObjectRenderLayer;
import zombie.iso.objects.IsoCurtain;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoFire;
import zombie.iso.objects.IsoLightSwitch;
import zombie.iso.objects.IsoMannequin;
import zombie.iso.objects.IsoTree;
import zombie.iso.objects.IsoWindow;
import zombie.iso.sprite.IsoSprite;

/**
 * Plan 6 Task 4: translucentTilesInChunkTexture, glassTilesPerFrame, translucentLightsPerFrame. calculateObjectRenderLayer
 * puts every tile with the Translucent flag (IsoSprite.depthFlags & 2) in the per-frame layers Translucent /
 * TranslucentSE; an object that none of stock's reasons to stay per frame (or ours for glass and lights) applies to is
 * moved to MinusFloor / MinusFloorSE so the bake draws it into the chunk texture. Game thread, no locking.
 */
final class TranslucentBake {
    private TranslucentBake() {}

    // Reasons an object stays per frame. FIRE..MANNEQUIN are stock's own reasons (bakeable checks them as one mask).
    static final int TRANS = 1;
    static final int FIRE = 1 << 1, ANIM = 1 << 2, WIND = 1 << 3, TREE = 1 << 4, FX = 1 << 5, WINDOW = 1 << 6,
        DOOR_TRANS = 1 << 7, SOLID = 1 << 8, CURTAIN = 1 << 9, MANNEQUIN = 1 << 10;
    static final int GLASS = 1 << 11, LIGHT = 1 << 12;
    // Plan 33 D2: a floor decal z-fights the puddle overlay once baked; a piece of a multi-square sprite grid shows seams.
    static final int DECAL = 1 << 22, GRID = 1 << 23;
    // C-189: a character stands behind the tile (translucentCharacterGate), so it stays in the per-frame layer
    static final int CHAR_BEHIND = 1 << 24;
    private static final int STAY_MASK = FIRE | ANIM | WIND | TREE | FX | WINDOW | DOOR_TRANS | SOLID | CURTAIN | MANNEQUIN | DECAL | GRID | CHAR_BEHIND;

    // Flags of stock's isObjectRenderLayer_MinusFloor offsets 122-521 (FIRE is shared with the reasons above).
    static final int FLOORISH = 1 << 13, ALWAYS_DRAW = 1 << 14, BUSHLIKE = 1 << 15, FLATTEN = 1 << 16, WEST_ROOF = 1 << 17,
        CLIMBING_NOT_SOLIDFLOOR = 1 << 18, SE_WALL = 1 << 19, WINDOWISH = 1 << 20, MANNEQUIN_EACH_FRAME = 1 << 21;

    static boolean glassPerFrame, lightsPerFrame;

    static void init() {
        WorldExit.join("translucentTilesInChunkTexture", TranslucentBake::clearSpriteBits).holds(() -> sbSize);
        ChunkPatches.translucentGuard.arm();
        glassPerFrame = Settings.flag("glassTilesPerFrame");
        lightsPerFrame = Settings.flag("translucentLightsPerFrame");
        clearSpriteBits();
    }

    /** True when the Translucent flag is the only reason the object is per frame (and the key's glass / light rules allow it). */
    static boolean bakeable(int reasons, boolean glassPerFrame, boolean lightsPerFrame) {
        if ((reasons & TRANS) == 0 || (reasons & STAY_MASK) != 0) return false;
        if (glassPerFrame && (reasons & GLASS) != 0) return false;
        return !(lightsPerFrame && (reasons & LIGHT) != 0);
    }

    /** Our rule for glass (no stock flag says "glass"): transparency flags, or a tileset named glass or window. */
    static boolean isGlass(String tilesetName, boolean transparentN, boolean transparentW, boolean wallNTrans, boolean wallWTrans) {
        if (transparentN || transparentW || wallNTrans || wallWTrans) return true;
        if (tilesetName == null) return false;
        String n = tilesetName.toLowerCase(java.util.Locale.ROOT);
        return n.contains("glass") || n.contains("window");
    }

    /** Our rule for lit fixtures: a light flag or switch, or a lighting_ tileset, or a tileset ending in _on. */
    static boolean isLight(String tilesetName, boolean hasLightOnSprite, boolean lightSwitch) {
        if (hasLightOnSprite || lightSwitch) return true;
        if (tilesetName == null) return false;
        String n = tilesetName.toLowerCase(java.util.Locale.ROOT);
        return n.startsWith("lighting_") || n.endsWith("_on");
    }

    /**
     * Stock isObjectRenderLayer_MinusFloor offsets 122-521, in order, without the depthFlags test: the result starts true;
     * a mannequin that renders each frame and a bush that is flattened return false at once; the climbing rule overrides
     * the falses before it; the later rules override it.
     */
    static boolean minusFloorRest(int flags, int z, int camZ) {
        if ((flags & MANNEQUIN_EACH_FRAME) != 0) return false;
        boolean result = true;
        if ((flags & FLOORISH) != 0) result = false;
        if ((flags & FIRE) != 0) result = false;
        if (z >= 1000 && (flags & ALWAYS_DRAW) == 0) result = false;
        if ((flags & BUSHLIKE) != 0 && (flags & FLATTEN) != 0) return false;
        if ((flags & WEST_ROOF) != 0 && z == 999 && z == camZ) result = false;
        if ((flags & CLIMBING_NOT_SOLIDFLOOR) != 0) result = true;
        if ((flags & SE_WALL) != 0) result = false;
        if ((flags & WINDOWISH) != 0) result = false;
        return result;
    }

    // GLASS / LIGHT / DECAL / GRID bits per sprite: flat open-addressed identity table (zero Integer boxing). Game thread only.
    private static IsoSprite[] sbKeys = new IsoSprite[512];
    private static int[] sbVals = new int[512];
    private static int sbSize;

    private static void clearSpriteBits() {
        java.util.Arrays.fill(sbKeys, null);
        sbSize = 0;
    }

    private static void growSpriteBits() {
        IsoSprite[] ok = sbKeys;
        int[] ov = sbVals;
        int n = ok.length << 1, mask = n - 1;
        IsoSprite[] nk = new IsoSprite[n];
        int[] nv = new int[n];
        for (int i = 0; i < ok.length; i++) {
            IsoSprite sp = ok[i];
            if (sp == null) continue;
            int s = (System.identityHashCode(sp) * 0x9E3779B9) & mask;
            while (nk[s] != null) s = (s + 1) & mask;
            nk[s] = sp;
            nv[s] = ov[i];
        }
        sbKeys = nk;
        sbVals = nv;
    }

    private static int spriteBits(IsoSprite sprite) {
        IsoSprite[] ks = sbKeys;
        int mask = ks.length - 1;
        int s = (System.identityHashCode(sprite) * 0x9E3779B9) & mask;
        for (;;) {
            IsoSprite k = ks[s];
            if (k == sprite) return sbVals[s];
            if (k == null) break;
            s = (s + 1) & mask;
        }
        var props = sprite.getProperties();
        int bits = 0;
        if (isGlass(sprite.tilesetName, props.has(IsoFlagType.transparentN), props.has(IsoFlagType.transparentW),
                    props.has(IsoFlagType.WallNTrans), props.has(IsoFlagType.WallWTrans))) bits |= GLASS;
        if (isLight(sprite.tilesetName, props.has(IsoFlagType.HasLightOnSprite), false)) bits |= LIGHT;
        // every attached or overlay floor sprite stays per frame, whether or not it fits the floor diamond: per frame is stock
        if (props.has(IsoFlagType.attachedFloor) || props.has(IsoFlagType.FloorOverlay)) bits |= DECAL;
        if (sprite.getSpriteGrid() != null) bits |= GRID;
        if ((sbSize + 1) * 2 >= ks.length) {
            growSpriteBits();
            ks = sbKeys; mask = ks.length - 1;
            s = (System.identityHashCode(sprite) * 0x9E3779B9) & mask;
            while (ks[s] != null) s = (s + 1) & mask;
        }
        ks[s] = sprite;
        sbVals[s] = bits;
        sbSize++;
        return bits;
    }

    /** The stay-per-frame reasons of an object whose sprite has the Translucent flag (stock's order, cheap tests first). */
    static int reasons(IsoObject obj, IsoSprite sprite) {
        int r = TRANS;
        if (obj instanceof IsoTree) r |= TREE;
        if (obj instanceof IsoFire) r |= FIRE;
        if (obj instanceof IsoWindow) r |= WINDOW;
        if (obj instanceof IsoCurtain) r |= CURTAIN;
        if (obj instanceof IsoMannequin) r |= MANNEQUIN;
        if (obj instanceof IsoDoor d && d.getProperties() != null && d.getProperties().has("doorTrans")) r |= DOOR_TRANS;
        if (sprite.solid || sprite.solidTrans) r |= SOLID;
        if (obj.isAnimating()) r |= ANIM;
        if (obj.getObjectRenderEffects() != null || obj.getObjectRenderEffectsToApply() != null) r |= FX;
        if (Core.getInstance().getOptionDoWindSpriteEffects() && (obj instanceof IsoTree || obj.getWindRenderEffects() != null)) r |= WIND;
        r |= spriteBits(sprite);
        if (SeeThroughBehind.holds(obj)) r |= CHAR_BEHIND;
        if (obj instanceof IsoLightSwitch) r |= LIGHT;
        // Plan 33 D2.3: a curtain is always per frame, so glass baked beside one would be ordered by the baked depth instead of by
        // stock's draw order. Holding that glass back keeps stock's order exactly; a depth nudge would need a by-eye amount.
        if (!glassPerFrame && (r & GLASS) != 0 && byCurtain(obj.square)) r |= CURTAIN;
        return r;
    }

    private static final IsoDirections[] SIDES = {IsoDirections.N, IsoDirections.W, IsoDirections.S, IsoDirections.E};

    /** A curtain on the square or on one of its four neighbours (a window's curtain may hang on the other side of the edge). */
    private static boolean byCurtain(IsoGridSquare sq) {
        if (sq == null) return false;
        if (hasCurtain(sq)) return true;
        for (IsoDirections side : SIDES) if (hasCurtain(sq.getAdjacentSquare(side))) return true;
        return false;
    }

    private static boolean hasCurtain(IsoGridSquare sq) {
        if (sq == null) return false;
        var objects = GridObjects.list(sq);
        for (int i = 0; i < objects.size(); i++) if (objects.get(i) instanceof IsoCurtain) return true;
        return false;
    }

    /** The flags minusFloorRest reads, for an object that already passed bakeable (window, solid, fire and mannequin reasons are out). */
    static int restFlags(IsoObject obj, IsoSprite sprite, IsoGridSquare sq) {
        int f = 0;
        if ((sprite.solidfloor || sprite.renderLayer == 1) && sprite.getProperties().getSlopedSurfaceDirection() == null) f |= FLOORISH;
        if (sprite.alwaysDraw) f |= ALWAYS_DRAW;
        if (sprite.isBush || sprite.canBeRemoved || sprite.attachedFloor) f |= BUSHLIKE;
        if (sq.flattenGrassEtc) f |= FLATTEN;
        IsoObjectType t = sprite.getTileType();
        if (t == IsoObjectType.WestRoofB || t == IsoObjectType.WestRoofM || t == IsoObjectType.WestRoofT) f |= WEST_ROOF;
        if (!sprite.solidfloor) {
            IsoPlayer p = IsoPlayer.getInstance();
            if (p != null && p.isClimbing()) f |= CLIMBING_NOT_SOLIDFLOOR;
        }
        if (sq.isSpriteOnSouthOrEastWall(obj)) f |= SE_WALL;
        return f;
    }

    /**
     * calculateObjectRenderLayer exit: Translucent / TranslucentSE objects that can bake move to the baked layers; every
     * other layer, and every object that cannot bake, keeps the stock answer. (Because bakeable already rules out windows,
     * doorTrans doors, solid sprites, fire and mannequins, stock's WINDOWISH, FIRE and MANNEQUIN_EACH_FRAME branches cannot
     * fire here and are not computed.)
     */
    /** Fast short-circuiting equivalent of bakeable(reasons(obj, sprite), glassPerFrame, lightsPerFrame) — avoids spriteBits/SeeThroughBehind/byCurtain on trees/solid/windows/etc. */
    private static boolean canBake(IsoObject obj, IsoSprite sprite) {
        if (sprite.solid || sprite.solidTrans) return false;
        if (obj instanceof IsoTree || obj instanceof IsoWindow || obj instanceof IsoCurtain || obj instanceof IsoFire || obj instanceof IsoMannequin) return false;
        if (lightsPerFrame && obj instanceof IsoLightSwitch) return false;
        if (obj instanceof IsoDoor d && d.getProperties() != null && d.getProperties().has("doorTrans")) return false;
        if (obj.isAnimating() || obj.getObjectRenderEffects() != null || obj.getObjectRenderEffectsToApply() != null) return false;
        if (Core.getInstance().getOptionDoWindSpriteEffects() && obj.getWindRenderEffects() != null) return false;
        int sb = spriteBits(sprite);
        if ((sb & (DECAL | GRID)) != 0) return false;
        if (glassPerFrame && (sb & GLASS) != 0) return false;
        if (lightsPerFrame && (sb & LIGHT) != 0) return false;
        if (SeeThroughBehind.holds(obj)) return false;
        if (!glassPerFrame && (sb & GLASS) != 0 && byCurtain(obj.square)) return false;
        return true;
    }

    static ObjectRenderLayer layer(IsoObject obj, ObjectRenderLayer stock) {
        boolean se = stock == ObjectRenderLayer.TranslucentSE;
        if (!se && stock != ObjectRenderLayer.Translucent) return stock;
        IsoSprite sprite = obj.getSprite();
        if (sprite == null || (sprite.depthFlags & 2) == 0) return stock;
        if (!canBake(obj, sprite)) return stock;
        if (se) return ObjectRenderLayer.MinusFloorSE;
        IsoGridSquare sq = obj.square;
        if (sq == null) return stock;
        int camZ = PZMath.fastfloor(IsoCamera.getCameraCharacterZ());
        return minusFloorRest(restFlags(obj, sprite, sq), sq.z, camZ) ? ObjectRenderLayer.MinusFloor : stock;
    }
}
