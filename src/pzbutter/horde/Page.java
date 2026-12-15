package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.nio.ByteBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

/** One atlas page: colour + depth 2048x2048, tiles of one size.
 *  The safe slot release (a delayed return over RETIRE_FRAMES=5 frames) guarantees no MainThread <-> RenderThread race.
 *  Both colour and depth are GL_NEAREST - no filter mismatch on the silhouette's edges. */
final class Page {
    static final int SIZE = 2048;
    static final int RETIRE_FRAMES = 5;
    static final int W = 192, UP = 88, DOWN = 128, H = UP + DOWN;
    static final float[] SCALE = {1.5f, 1f, 0.75f, 0.5f};
    final int level, tw, th, cols, count; final Slot[] slots; final int[] free; int nfree, emptySince;
    // The ring queue of delayed slot releases (MainThread only)
    private final int[] retIx, retFrame; private int retHead, retTail, retCnt;
    int fbo, color, depth;                           // the render thread
    volatile boolean gone;                           // thrown away: not drawn in older frames' orders
    int n, at;                                       // the batch's layout counters (the game thread)
    private Page from;                               // whose textures to take (only a fully empty page)

    static int cap(int l) { return (SIZE / (int) (W * SCALE[l])) * (SIZE / (int) (H * SCALE[l])); }

    Page(int level, Page from) {
        this.level = level; this.from = from;
        tw = (int) (W * SCALE[level]); th = (int) (H * SCALE[level]);
        cols = SIZE / tw; count = cols * (SIZE / th);
        slots = new Slot[count]; free = new int[count];
        retIx = new int[count]; retFrame = new int[count];
        for (int i = 0; i < count; i++) { slots[i] = new Slot(this, i); free[i] = count - 1 - i; }
        nfree = count;
    }

    Slot take() { return nfree == 0 ? null : slots[free[--nfree]]; }

    boolean isFullyEmpty() { return nfree == count && retCnt == 0; }

    /** Release a slot safely: unpin at once (gen++ blocks old Jobs), return into free[] after RETIRE_FRAMES frames. */
    void retire(Slot s, int fno) {
        Slot x = s.next; s.next = null;
        if (x != null && x.gen == s.nextGen && x.zombie != null) x.page.retire(x, fno);
        s.gen++;
        s.zombie = null; s.z = null; s.ready = s.bad = s.miss = false; s.lent = null;
        if (retCnt < count) {
            retIx[retTail] = s.ix; retFrame[retTail] = fno + RETIRE_FRAMES;
            retTail = (retTail + 1) % count; retCnt++;
        } else {
            free[nfree++] = s.ix;
        }
    }

    /** At the start of the MainThread's frame: return into the pool the slots the RenderThread has surely finished with. */
    void drainRetired(int fno) {
        while (retCnt > 0 && fno >= retFrame[retHead]) {
            free[nfree++] = retIx[retHead];
            retHead = (retHead + 1) % count; retCnt--;
        }
    }

    /** Used ONLY at the world's exit or a full render shutdown (600+ idle frames). */
    void releaseAll() {
        for (Slot s : slots)
            if (s.zombie != null) { if (s.z.r == s) s.z.r = null; s.gen++; s.zombie = null; s.z = null; s.ready = s.bad = s.miss = false; s.lent = null; }
        retHead = retTail = retCnt = 0;
        for (int i = 0; i < count; i++) free[i] = count - 1 - i;
        nfree = count;
    }

    void bind() {
        boolean old = from != null;
        if (old) {
            Page o = from; from = null;
            while (o.fbo == 0 && o.from != null) o = o.from;
            fbo = o.fbo; color = o.color; depth = o.depth; o.fbo = 0;
        }
        if (fbo == 0 || !GL30.glIsFramebuffer(fbo)) create();
        else { GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo); if (old) wipe(); }
    }

    private static void wipe() {
        GL11.glDisable(GL11.GL_SCISSOR_TEST); GL11.glColorMask(true, true, true, true); GL11.glDepthMask(true);
        GL11.glClearColor(0, 0, 0, 0); GL11.glClearDepth(1);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
    }

    private static int tex(int ifmt, int fmt, int type, int filter) {
        int t = GL11.glGenTextures(); GL11.glBindTexture(GL11.GL_TEXTURE_2D, t);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, filter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, ifmt, SIZE, SIZE, 0, fmt, type, (ByteBuffer) null);
        return t;
    }

    private void create() {
        if (fbo != 0) { fbo = 0; GL11.glDeleteTextures(color); GL11.glDeleteTextures(depth); for (Slot s : slots) s.ready = false; }
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL21.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        // Both GL_NEAREST: rules out the colour/depth desync and dark halos at the tiles' edges
        color = tex(GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, GL11.GL_NEAREST);
        depth = tex(GL14.GL_DEPTH_COMPONENT24, GL14.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
        CrowdDrawer.created = true; fbo = GL30.glGenFramebuffers(); GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, color, 0);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depth, 0);
        int st = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
        if (st != GL30.GL_FRAMEBUFFER_COMPLETE) { delete(); throw new IllegalStateException("atlas: FBO 0x" + Integer.toHexString(st)); }
        wipe();
    }

    void delete() {
        if (from != null) { from.delete(); from = null; }
        if (fbo != 0) { GL30.glDeleteFramebuffers(fbo); GL11.glDeleteTextures(color); GL11.glDeleteTextures(depth); fbo = 0; }
    }
}
