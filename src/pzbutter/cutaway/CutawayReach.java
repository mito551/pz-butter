package pzbutter;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import zombie.iso.IsoCell;

/**
 * F7 treeCutawayReach: FBORenderCell.isTranslucentTree says a tree is see-through when its square is in the cutaway's stencil rectangle (and while
 * driving every such tree). Only the mask's marked texels (about a fifth of the rectangle) are stencilled, so a see-through tree whose sprite box is
 * further than treeCutawayReachPx from them is answered as a plain opaque one: it stays in the chunk texture. The mask boxes come from the two mask
 * PNGs, read once on a worker started at init; until they are read, or when one cannot be read, a mask counts as its whole texture.
 * Needs treeRebakeLazy and treesInChunkTexture; off while wind sprite effects are on.
 */
public final class CutawayReach {
    private CutawayReach() {}

    static volatile boolean on;
    static int marginPx = 256;
    static final String[] MASKS = {"mask_transparency_player.png", "mask_transparency_cursor.png"};
    /** Per mask: {x1, y1, x2, y2, texWidth, texHeight} of the marked texels; null until read (then the whole texture). */
    static final int[][] boxes = new int[MASKS.length][];
    static long kept, reachedCount;

    static void init() {
        on = Settings.flag("treeCutawayReach") && Settings.flag("treeRebakeLazy") && Settings.flag("treesInChunkTexture");
        marginPx = 256;
        java.util.Arrays.fill(boxes, null);
        kept = 0; reachedCount = 0;
        if (on) {
            Thread t = Threads.daemon(CutawayReach::prefetch, "PZB CutawayMask");
            t.start();
        }
    }

    static void prefetch() {
        for (int i = 0; i < MASKS.length; i++) {
            try {
                File f = new File(zombie.ZomboidFileSystem.instance.getMediaPath(MASKS[i]));
                BufferedImage img = javax.imageio.ImageIO.read(f);
                int w = img.getWidth(), h = img.getHeight();
                byte[] a = new byte[w * h];
                for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) a[y * w + x] = (byte) (img.getRGB(x, y) >>> 24);
                int[] b = ChunkTrees.markedBox(a, w, h);
                boxes[i] = b == null ? new int[] {0, 0, 0, 0, w, h} : new int[] {b[0], b[1], b[2], b[3], w, h};
            } catch (Throwable t) {
                Log.say("cutaway reach: " + MASKS[i] + " not read, the whole texture counts (" + t + ")");
            }
        }
    }

    /** Test seams: the stencil areas the game drew this frame as {x1, y1, x2, y2, texWidth, texHeight} in draw order (player mask first), and the tile scale. */
    static java.util.function.Supplier<List<int[]>> areas = CutawayReach::gameAreas;
    static java.util.function.IntSupplier tileScale = () -> zombie.core.Core.getTileScale();
    static java.util.function.BooleanSupplier windSprites = () -> zombie.core.Core.getInstance().getOptionDoWindSpriteEffects();

    private static java.lang.invoke.VarHandle areasH;
    private static final ArrayList<int[]> AREA_SCRATCH = new ArrayList<>(4);
    @SuppressWarnings("unchecked")
    private static List<int[]> gameAreas() {
        if (areasH == null) areasH = Game.field(IsoCell.class, "stencilAreas", List.class);
        var cell = zombie.iso.IsoWorld.instance.currentCell;
        List<IsoCell.StencilArea> as = (List<IsoCell.StencilArea>) areasH.get(cell);
        int n = as.size();
        while (AREA_SCRATCH.size() < n) AREA_SCRATCH.add(new int[6]);
        for (int i = 0; i < n; i++) {
            var a = as.get(i);
            int[] dst = AREA_SCRATCH.get(i);
            dst[0] = a.stencilX1(); dst[1] = a.stencilY1(); dst[2] = a.stencilX2(); dst[3] = a.stencilY2(); dst[4] = a.texWidth(); dst[5] = a.texHeight();
        }
        return n == AREA_SCRATCH.size() ? AREA_SCRATCH : AREA_SCRATCH.subList(0, n);
    }

    /** The marked boxes in screen space for the current areas: each mask's box scaled by 2 (the game draws a mask at twice its size) and moved to its area. */
    static int[][] marked() {
        List<int[]> as = areas.get();
        int[][] out = new int[as.size()][];
        for (int i = 0; i < out.length; i++) {
            int[] a = as.get(i);
            int[] b = i < boxes.length ? boxes[i] : null;
            if (b == null) out[i] = new int[] {a[0], a[1], a[2], a[3]};   // not read: the whole area
            else out[i] = new int[] {a[0] + b[0] * 2, a[1] + b[1] * 2, a[0] + b[2] * 2, a[1] + b[3] * 2};
        }
        return out;
    }

    private static int[][] frameBoxes;
    private static long frameOf = -1;
    private static int frameMargin;

    private static void refreshFrameBoxes() {
        List<int[]> as = areas.get();
        int n = as.size();
        int[][] out = frameBoxes;
        if (out == null || out.length != n) {
            out = new int[n][4];
            frameBoxes = out;
        }
        for (int i = 0; i < n; i++) {
            int[] a = as.get(i), dst = out[i];
            int[] b = i < boxes.length ? boxes[i] : null;
            if (b == null) { dst[0] = a[0]; dst[1] = a[1]; dst[2] = a[2]; dst[3] = a[3]; }
            else { dst[0] = a[0] + b[0] * 2; dst[1] = a[1] + b[1] * 2; dst[2] = a[0] + b[2] * 2; dst[3] = a[1] + b[3] * 2; }
        }
        frameMargin = marginPx * Math.max(1, tileScale.getAsInt()) / 2;
    }

    /** isTranslucentTree's result: stock's true is kept only when the tree's box comes within the margin of a marked box. */
    public static boolean filter(boolean stock, Object tree) {
        try {
            if (!on || !stock || !(tree instanceof zombie.iso.objects.IsoTree t) || windSprites.getAsBoolean()) return stock;
            long frame = zombie.iso.IsoWorld.instance.getFrameNo();
            if (frame != frameOf || frameBoxes == null) { refreshFrameBoxes(); frameOf = frame; }
            var sq = t.square;
            if (sq == null) return stock;
            float sx = sq.cachedScreenX - zombie.iso.IsoCamera.frameState.offX, sy = sq.cachedScreenY - zombie.iso.IsoCamera.frameState.offY;
            boolean r = ChunkTrees.reaches(sx, sy, frameBoxes, frameMargin);
            if (r) reachedCount++; else kept++;
            return r;
        } catch (Throwable e) {
            on = false;
            Log.say("cutaway reach off: " + e);
            return stock;
        }
    }
}
