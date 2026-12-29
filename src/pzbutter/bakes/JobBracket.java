package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.SpriteRenderer;
import zombie.iso.fboRenderChunk.FBORenderChunk;

/**
 * chunkJobsOnce (audit R-13, mipmap half): each corpse, mannequin and 3D item is drawn into its map chunk's picture in a pass of its
 * own, and each pass ends with making all the picture's smaller copies again. Jobs that follow one another on the same chunk now
 * share one pass, so the copies are made once. The jobs, their order and what each draws are the same; only the "end this pass,
 * begin the same one" between them is left out.
 */
@On(Threads.Kind.MAIN)
public final class JobBracket {
    private JobBracket() {}

    public static final Guard guard = Guard.auto("chunkJobsOnce");
    static final String CORPSES = "zombie/iso/fboRenderChunk/FBORenderCorpses", ITEMS = "zombie/iso/fboRenderChunk/FBORenderItems";
    static final String[] CLASSES = {CORPSES, ITEMS};
    private static final LongAdder WORK = Work.counter("chunkJobsOnce");

    /** The five calls around a job, so a test can record them. */
    interface Passes {
        void leaveFrame();
        void flippedFrame(int w, int h, float zoom, int player);
        void begin(Object chunk, boolean clear);
        void end(Object chunk);
        void frame(int w, int h, float zoom, int player);
    }

    static final Passes GAME = new Passes() {
        public void leaveFrame() { SpriteRenderer.instance.glDoEndFrame(); }
        public void flippedFrame(int w, int h, float zoom, int player) { SpriteRenderer.instance.glDoStartFrameFlipY(w, h, zoom, player); }
        public void begin(Object chunk, boolean clear) { ((FBORenderChunk) chunk).beginMainThread(clear); }
        public void end(Object chunk) { ((FBORenderChunk) chunk).endMainThread(); }
        public void frame(int w, int h, float zoom, int player) { SpriteRenderer.instance.glDoStartFrame(w, h, zoom, player); }
    };
    static Passes passes = GAME;

    private static boolean active, hasFrame;          // this update shares passes; hasFrame guards exception cleanup
    private static Object open;             // the chunk whose pass is still open
    private static int w, h, player, openW, openH, openPlayer, fw, fh, fplayer;
    private static float zoom, openZoom, fzoom;

    /** update() starts. */
    @Guarded("guard")
    public static void enter() { active = false; hasFrame = false; open = null; if (guard.on) { Threads.assertMain("chunkJobsOnce update"); active = true; } }

    /** update() ends, also by an exception: the last pass is closed. */
    @Guarded("guard")
    public static void exit() { if (active) Threads.assertMain("chunkJobsOnce update"); active = false; close(); hasFrame = false; }

    private static void close() {
        Object c = open;
        if (c == null) return;
        open = null;
        passes.end(c);
        passes.leaveFrame();
        if (hasFrame) passes.frame(fw, fh, fzoom, fplayer);
    }

    // In place of the calls in update(), receivers first. Public: the rewritten classes call them.

    /** Both glDoEndFrame calls: before the flipped frame and after the pass. They run where their pass begins or closes. */
    public static void endFrame(SpriteRenderer r) { if (!active) passes.leaveFrame(); }

    public static void startFlipped(SpriteRenderer r, int width, int height, float z, int p) {
        if (!active) { passes.flippedFrame(width, height, z, p); return; }
        w = width; h = height; zoom = z; player = p;
    }

    public static void begin(FBORenderChunk chunk, boolean clear) { beginAny(chunk, clear); }

    static void beginAny(Object chunk, boolean clear) {
        if (!active) { passes.begin(chunk, clear); return; }
        if (open == chunk && !clear && w == openW && h == openH && zoom == openZoom && player == openPlayer) { WORK.increment(); return; }
        close();
        passes.leaveFrame();
        passes.flippedFrame(w, h, zoom, player);
        passes.begin(chunk, clear);
        open = chunk;
        openW = w; openH = h; openZoom = zoom; openPlayer = player;
    }

    public static void end(FBORenderChunk chunk) { endAny(chunk); }

    static void endAny(Object chunk) { if (!active) passes.end(chunk); }

    public static void startFrame(SpriteRenderer r, int width, int height, float z, int p) {
        if (!active) { passes.frame(width, height, z, p); return; }
        fw = width; fh = height; fzoom = z; fplayer = p; hasFrame = true;
    }

    private static final String SPRITES = "zombie/core/SpriteRenderer", CHUNK = "zombie/iso/fboRenderChunk/FBORenderChunk", SIZE = "(IIFI)V";

    private static String hook(CodeElement e) {
        if (!(e instanceof InvokeInstruction i)) return null;
        String o = i.owner().asInternalName(), n = i.name().stringValue(), t = i.type().stringValue();
        if (o.equals(SPRITES)) return n.equals("glDoEndFrame") && t.equals("()V") ? "endFrame" : n.equals("glDoStartFrameFlipY") && t.equals(SIZE) ? "startFlipped"
            : n.equals("glDoStartFrame") && t.equals(SIZE) ? "startFrame" : null;
        return !o.equals(CHUNK) ? null : n.equals("beginMainThread") ? "begin" : n.equals("endMainThread") ? "end" : null;
    }

    /** Null unless update() holds the six calls once each, glDoEndFrame twice, in the order the hooks rely on. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls) {
        ClassModel m = Rewrites.parseAs(bytes, cls);
        if (m == null) return Miss.because("JobBracket.rewrite: another class");
        StringBuilder order = new StringBuilder();
        for (var x : m.methods()) if (x.methodName().equalsString("update") && x.code().isPresent())
            for (var e : x.code().get().elementList()) { String k = hook(e); if (k != null) order.append(k).append(' '); }
        if (!order.toString().equals("endFrame startFlipped begin end endFrame startFrame ")) return Miss.because("JobBracket.rewrite: the calls are " + order);
        ClassDesc me = ClassDesc.of("pzbutter.JobBracket");
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("update"), (cb, e) -> {
            String k = hook(e);
            if (k == null) { cb.with(e); return; }
            InvokeInstruction i = (InvokeInstruction) e;
            MethodTypeDesc t = i.typeSymbol().insertParameterTypes(0, ClassDesc.ofInternalName(i.owner().asInternalName()));
            cb.invokestatic(me, k, t);
        });
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCorpses", methodName = "update")
    @Uses({"chunkJobsOnce"})
    public static class Corpses {
        @Patch.OnEnter
        public static void before() { enter(); }

        @Patch.OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void after() { exit(); }
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderItems", methodName = "update")
    @Uses({"chunkJobsOnce"})
    public static class Items {
        @Patch.OnEnter
        public static void before() { enter(); }

        @Patch.OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void after() { exit(); }
    }
}
