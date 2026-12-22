package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Consumer;
import zombie.iso.IsoCell;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;

/**
 * Plan 33 E4: setBlockedGridPointers (a square's ten neighbour links) put off to the square's last call in a chunk's join
 * window. The delayed update runs before RecalcAllWithNeighbour writes a link of the square, before any other method of the
 * game reads or writes a link (all pending squares then), and when the window ends. {@link #gridSquare} and its siblings put
 * those hooks in; the list of readers and writers is every getfield and putfield of the ten fields in the 42.22 jar
 * (DebugChunkState.drawCursor, debug drawing, is left out).
 *
 * <p>handoffLinkDefer delays the update. devRecalcDeferCheck runs the game unchanged and, at each of the same points, runs the
 * update again, compares its links with the ones the game has and puts those back; it wins over handoffLinkDefer. Window
 * thread only. ponytail: another thread reading a joining square's links sees them not yet updated (stock: half updated);
 * and a mod's Java code reading the public fields is not covered.
 */
public final class RecalcDefer {
    private RecalcDefer() {}

    public static final Guard guard = new Guard("devRecalcDeferCheck");
    public static final Guard defer = new Guard("handoffLinkDefer");

    interface Links {
        Object[] read(Object square);
        void recompute(Object square, Object getter) throws Throwable;
        void write(Object square, Object[] links);
        String describe(Object square);
    }

    static Links links = new GameLinks();

    static long chunks, checked, checkedRead, differFlush, differRead, differEnd;   // chunks: join windows closed; checkedRead: comparisons at reader or writer entries
    static long held, ranWrite, ranRead, ranEnd;                       // handoffLinkDefer: calls put off, updates run
    private static int described;

    private static final OwnerWindow WIN = new OwnerWindow() {
        @Override protected boolean admit() {
            boolean hooked = ready();   // devRecalcDeferCheck goes on without them, and the log says it misses points
            delaying = defer.on && hooked;
            return guard.on || delaying;
        }
        @Override protected void close() {
            try {
                if (delaying) { ranEnd += pending.size(); runAll(); }
                else for (var e : pending.entrySet()) if (differs(e.getKey(), e.getValue())) differEnd++;
                if (++chunks % 500 == 0 && !delaying) Log.say(line());
            } catch (Throwable t) { guard.fail(t); }
            finally { pending.clear(); running = false; delaying = false; }
        }
    };
    private static boolean delaying;   // this window puts updates off
    private static final IdentityHashMap<Object, Object> pending = new IdentityHashMap<>();   // square -> its last call's getter
    private static boolean running;    // inside a delayed or repeated update: the hooks stand aside

    static Boolean ready;   // null = not looked yet; tests set it

    static void init() {
        guard.on = Settings.enabled && Settings.flag("devRecalcDeferCheck");
        defer.on = !guard.on && Settings.enabled && Settings.flag("handoffLinkDefer");
    }

    /** Every hook is in the loaded classes: one missing would leave a reader or writer on stale links. */
    private static boolean ready() {
        Boolean r = ready;
        if (r != null) return r;
        boolean ok = false;
        try {
            for (Class<?> c : List.of(IsoGridSquare.class, zombie.iso.IsoChunk.class, zombie.iso.IsoMovingObject.class, zombie.characters.IsoGameCharacter.class))
                Class.forName(c.getName(), false, c.getClassLoader());   // loaded, so its rewrite has run
            ok = true;
            for (String c : List.of(SQUARE, CHUNK, MOVING, CHARACTER)) ok &= FastTransform.applied.contains("handoffLinkDefer|" + c);
        } catch (Throwable t) {
            ok = false;
        }
        if (!ok) Log.say("handoffLinkDefer: a hook did not apply; the links are updated at once, and devRecalcDeferCheck misses that point");
        return ready = ok;
    }

    public static synchronized void enter() {
        if (!guard.on && !defer.on) return;
        try { WIN.enterShared(); } catch (Throwable t) { guard.fail(t); }
    }

    public static synchronized void exit() { WIN.exitShared(); }

    /** At setBlockedGridPointers' start: true puts this call off (the method returns at once). */
    public static boolean hold(Object square, Object getter) {
        if (WIN.owner == null || !delaying || !defer.on || running || WIN.owner != Thread.currentThread()) return false;
        try { pending.put(square, getter); held++; return true; }
        catch (Throwable t) { defer.fail(t); return false; }
    }

    /** devRecalcDeferCheck: setBlockedGridPointers ran for the square. */
    public static void pointed(Object square, Object getter) {
        if (!guard.on || WIN.owner != Thread.currentThread() || running) return;
        try { pending.put(square, getter); }
        catch (Throwable t) { guard.fail(t); }
    }

    /** At the start of every other method that reads or writes a link: all pending updates are due. */
    public static void flushAll() {
        if (WIN.owner == null || WIN.owner != Thread.currentThread() || running || pending.isEmpty()) return;
        if (delaying) { ranRead += pending.size(); runAll(); return; }
        try {
            for (var e : pending.entrySet()) {
                checkedRead++;
                if (differs(e.getKey(), e.getValue())) differRead++;
            }
        } catch (Throwable t) { guard.fail(t); }
        pending.clear();
    }

    /** A link of the square is about to be written directly: its delayed update has to run first. */
    public static void flush(Object square) {
        if (WIN.owner == null || WIN.owner != Thread.currentThread() || running || square == null) return;
        Object getter = pending.remove(square);
        if (getter == null) return;
        if (delaying) { ranWrite++; run(square, getter); return; }
        try { if (differs(square, getter)) differFlush++; }
        catch (Throwable t) { guard.fail(t); }
    }

    /** RecalcAllWithNeighbour(square, dir, dz) writes links of both squares: finds the neighbour the way it does. */
    public static void beforeDirectWrite(IsoGridSquare square, IsoDirections dir, int dz) {
        if (WIN.owner == null || WIN.owner != Thread.currentThread() || running || square == null) return;
        try {
            IsoCell cell = IsoWorld.instance.currentCell;
            IsoGridSquare other = dz == 0 ? square.getAdjacentSquare(dir)
                    : cell.getGridSquare(square.getX() + dir.dx(), square.getY() + dir.dy(), square.getZ() + dz);
            flush(square);
            flush(other);
        } catch (Throwable t) {   // neighbour unknown: everything is due
            (delaying ? defer : guard).fail(t);
            flushAll();
        }
    }

    /** Runs every pending update, also after a failure: a square left out would keep stale links. */
    private static void runAll() {
        for (var e : pending.entrySet()) run(e.getKey(), e.getValue());
        pending.clear();
    }

    private static void run(Object square, Object getter) {
        running = true;
        try { links.recompute(square, getter); }
        catch (Throwable t) { defer.fail(t); }
        finally { running = false; }
    }

    private static boolean differs(Object square, Object getter) throws Throwable {
        Object[] game = links.read(square), later;
        running = true;
        try {
            links.recompute(square, getter);
            later = links.read(square);
        } finally {
            links.write(square, game);
            running = false;
        }
        checked++;
        for (int i = 0; i < game.length; i++) {
            if (game[i] == later[i]) continue;
            if (described++ < 10) Log.say("devRecalcDeferCheck: link " + i + " differs on " + links.describe(square));
            return true;
        }
        return false;
    }

    static String line() { return "devRecalcDeferCheck: " + chunks + " chunks, " + checked + " delayed updates checked, " + differFlush + " differ before a direct write, " + differRead + " of " + checkedRead + " before another reader or writer, " + differEnd + " at the window's end"; }

    static String deferLine() { return "handoffLinkDefer: " + chunks + " chunks, " + held + " updates put off; run " + ranWrite + " before a direct write, " + ranRead + " before another reader or writer, " + ranEnd + " at the window's end"; }

    static void reset() {
        pending.clear();
        WIN.owner = null;
        WIN.depth = 0;
        running = false;
        delaying = false;
        described = 0;
        chunks = checked = checkedRead = differFlush = differRead = differEnd = 0;
        held = ranWrite = ranRead = ranEnd = 0;
    }

    static final String SQUARE = "zombie/iso/IsoGridSquare", CHUNK = "zombie/iso/IsoChunk", MOVING = "zombie/iso/IsoMovingObject",
        CHARACTER = "zombie/characters/IsoGameCharacter";
    private static final ClassDesc SELF = ClassDesc.of("pzbutter.RecalcDefer");
    private static final Consumer<CodeBuilder> ALL_DUE = cb -> cb.invokestatic(SELF, "flushAll", MethodTypeDesc.of(ConstantDescs.CD_void));

    private record Hook(String name, String desc, Consumer<CodeBuilder> code) {}

    static byte[] gridSquare(byte[] cf, ClassLoader loader) {
        var hooks = new java.util.ArrayList<Hook>();
        hooks.add(new Hook("setBlockedGridPointers", "(Lzombie/iso/IsoGridSquare$GetSquare;)V", cb -> {
            var go = cb.newLabel();
            cb.aload(0).aload(1).invokestatic(SELF, "hold", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object, ConstantDescs.CD_Object));
            cb.ifeq(go).return_().labelBinding(go);
        }));
        String link = "()Lzombie/iso/IsoGridSquare;", set = "(Lzombie/iso/IsoGridSquare;)V";
        for (String n : List.of("getN", "getS", "getW", "getE")) hooks.add(new Hook(n, link, ALL_DUE));
        for (String n : List.of("setN", "setS", "setW", "setE")) hooks.add(new Hook(n, set, ALL_DUE));
        hooks.add(new Hook("getAdjacentPathSquare", "(Lzombie/iso/IsoDirections;)Lzombie/iso/IsoGridSquare;", ALL_DUE));
        hooks.add(new Hook("getOpenAir", "()Z", ALL_DUE));
        hooks.add(new Hook("isSafeToSpawn", "(Lzombie/iso/IsoGridSquare;I)V", ALL_DUE));
        hooks.add(new Hook("softClear", "()V", ALL_DUE));
        hooks.add(new Hook("discard", "()V", ALL_DUE));
        return hook(cf, loader, SQUARE, hooks);
    }

    static byte[] chunk(byte[] cf, ClassLoader loader) {
        ClassDesc dirs = ClassDesc.of("zombie.iso.IsoDirections"), square = ClassDesc.of("zombie.iso.IsoGridSquare");
        return hook(cf, loader, CHUNK, List.of(
            new Hook("RecalcAllWithNeighbour", "(Lzombie/iso/IsoGridSquare;Lzombie/iso/IsoDirections;I)V", cb -> cb.aload(cb.parameterSlot(0))
                .aload(cb.parameterSlot(1)).iload(cb.parameterSlot(2)).invokestatic(SELF, "beforeDirectWrite", MethodTypeDesc.of(ConstantDescs.CD_void, square, dirs, ConstantDescs.CD_int))),
            new Hook("disconnectFromAdjacentChunks", "(Lzombie/iso/IsoGridSquare;)V", ALL_DUE)));
    }

    static byte[] movingObject(byte[] cf, ClassLoader loader) { return hook(cf, loader, MOVING, List.of(new Hook("doStairs", "()V", ALL_DUE))); }

    static byte[] character(byte[] cf, ClassLoader loader) {
        return hook(cf, loader, CHARACTER, List.of(new Hook("getSurroundingAttackingZombies", "(Z)I", ALL_DUE)));
    }

    /** Each hook's code at the start of its method. Null unless every method was there. */
    private static byte[] hook(byte[] cf, ClassLoader loader, String cls, List<Hook> hooks) {
        var model = ClassFile.of().parse(cf);
        if (!model.thisClass().asInternalName().equals(cls)) return pzbutter.Miss.because("RecalcDefer.hook: !model.thisClass().asInternalName().equals(cls)");
        int[] n = {0};
        byte[] out = FastTransform.classFile(loader).transformClass(model, (cb, e) -> {
            if (e instanceof MethodModel mm && mm.code().isPresent()) {
                for (Hook h : hooks) {
                    if (!mm.methodName().equalsString(h.name()) || !mm.methodType().equalsString(h.desc())) continue;
                    n[0]++;
                    cb.transformMethod(mm, (mb, el) -> {
                        if (el instanceof CodeModel code) mb.transformCode(code, new CodeTransform() {
                            @Override public void atStart(CodeBuilder b) { h.code().accept(b); }
                            @Override public void accept(CodeBuilder b, CodeElement ce) { b.with(ce); }
                        });
                        else mb.with(el);
                    });
                    return;
                }
            }
            cb.with(e);
        });
        return n[0] == hooks.size() ? out : null;
    }

    /** The ten link fields, in the order a difference names them: n nw w sw s se e ne u d. */
    private static final class GameLinks implements Links {
        private static final String[] NAMES = {"n", "nw", "w", "sw", "s", "se", "e", "ne", "u", "d"};
        private static final class H {
            static final VarHandle[] F = new VarHandle[NAMES.length];
            static final MethodHandle UPDATE = Game.method(IsoGridSquare.class, "setBlockedGridPointers",
                    java.lang.invoke.MethodType.methodType(void.class, IsoGridSquare.GetSquare.class));
            static { for (int i = 0; i < F.length; i++) F[i] = Game.field(IsoGridSquare.class, NAMES[i], IsoGridSquare.class); }
        }

        public Object[] read(Object square) {
            Object[] out = new Object[NAMES.length];
            for (int i = 0; i < out.length; i++) out[i] = (IsoGridSquare) H.F[i].get((IsoGridSquare) square);
            return out;
        }

        public void recompute(Object square, Object getter) throws Throwable { H.UPDATE.invoke((IsoGridSquare) square, (IsoGridSquare.GetSquare) getter); }

        public void write(Object square, Object[] links) {
            for (int i = 0; i < links.length; i++) H.F[i].set((IsoGridSquare) square, (IsoGridSquare) links[i]);
        }

        public String describe(Object square) {
            IsoGridSquare s = (IsoGridSquare) square;
            return "square " + s.getX() + "," + s.getY() + "," + s.getZ() + " (links in the order n nw w sw s se e ne u d)";
        }
    }
}
