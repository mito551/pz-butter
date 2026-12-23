package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ghostChunk (0.1% tier): two-phase chunk streaming while driving >25 km/h.
 * Phase-A (visual shell: terrain, walls, roads, road vehicles) always runs immediately in IsoChunk.doLoadGridsquare().
 * Phase-B (simulation hydration: zombie zone stories, ranch animals, grass regrowth, blood) is deferred for chunks
 * laterally >16 tiles off the projected vehicle corridor. If the chunk unloads (resetForStore) before the player
 * slows down (<20 km/h) or approaches, Phase-B is discarded at zero cost and never dirties the chunk for hot-save.
 */
public final class GhostChunk {
    private GhostChunk() {}

    static final String ISO_CHUNK = "zombie/iso/IsoChunk";
    static final Guard guard = new Guard("ghostChunk");

    static final float DRIVE_ENTER_KMH = 25.0f;
    static final float DRIVE_EXIT_KMH = 20.0f;
    static final float CORRIDOR_HALF_WIDTH_TILES = 16.0f;
    static final long HYDRATE_BUDGET_NS = 2_000_000L;   // 2 ms/frame

    static final int FLAG_STORY = 1;
    static final int FLAG_ANIMALS = 2;
    static final int FLAG_GRASS = 4;
    static final int FLAG_BLOOD = 8;

    static final class Deferred {
        final zombie.iso.IsoChunk chunk;
        final int wx, wy;
        int flags;
        Deferred(zombie.iso.IsoChunk chunk, int wx, int wy) {
            this.chunk = chunk; this.wx = wx; this.wy = wy;
        }
    }

    private static final ConcurrentHashMap<Object, Deferred> PENDING = new ConcurrentHashMap<>();
    private static volatile boolean bound, bindOk;
    private static MethodHandle mhStory, mhAnimals, mhGrass;

    static long deferredChunks, hydratedChunks, discardedChunks;

    static void init() {
        WorldExit.join("ghostChunk", PENDING::clear).holds(PENDING::size);
        guard.arm();
        PENDING.clear();
    }

    private static boolean bind() {
        if (bound) return bindOk;
        synchronized (GhostChunk.class) {
            if (bound) return bindOk;
            try {
                Class<?> c = zombie.iso.IsoChunk.class;
                MethodType v = MethodType.methodType(void.class);
                mhStory = Game.method(c, "AddZombieZoneStory", v);
                mhAnimals = Game.method(c, "AddRanchAnimals", v);
                mhGrass = Game.method(c, "CheckGrassRegrowth", v);
                bindOk = mhStory != null && mhAnimals != null && mhGrass != null;
            } catch (Throwable t) {
                bindOk = false;
            }
            bound = true;
            return bindOk;
        }
    }

    /**
     * Pure geometric classifier: true when driving above DRIVE_ENTER_KMH and chunk center is farther than
     * CORRIDOR_HALF_WIDTH_TILES laterally from the vehicle's forward ray (or behind the vehicle).
     */
    static boolean isGhostCandidate(float speedKmh, float px, float py, float dirX, float dirY, int chunkWx, int chunkWy) {
        if (speedKmh < DRIVE_ENTER_KMH) return false;
        float cx = chunkWx * 8.0f + 4.0f;
        float cy = chunkWy * 8.0f + 4.0f;
        float dx = cx - px, dy = cy - py;
        float distSq = dx * dx + dy * dy;
        if (distSq <= CORRIDOR_HALF_WIDTH_TILES * CORRIDOR_HALF_WIDTH_TILES) return false;
        float len = (float) Math.hypot(dirX, dirY);
        if (len < 1e-4f) return distSq > CORRIDOR_HALF_WIDTH_TILES * CORRIDOR_HALF_WIDTH_TILES;
        float nx = dirX / len, ny = dirY / len;
        float along = dx * nx + dy * ny;
        if (along < -8.0f) return true;   // behind the vehicle: will unload shortly
        float perp = Math.abs(dx * (-ny) + dy * nx);
        return perp > CORRIDOR_HALF_WIDTH_TILES;
    }

    private static boolean shouldDeferNow(zombie.iso.IsoChunk c) {
        if (!guard.on || Side.server() || Side.mpClient() || c == null || !bind()) return false;
        zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
        if (p == null) return false;
        zombie.vehicles.BaseVehicle v = p.getVehicle();
        if (v == null) return false;
        float speed = Math.abs(v.getCurrentSpeedKmHour());
        if (speed < DRIVE_ENTER_KMH) return false;
        var fwd = p.getForwardDirection();
        float dx = fwd != null ? fwd.x : 1f, dy = fwd != null ? fwd.y : 0f;
        return isGhostCandidate(speed, p.getX(), p.getY(), dx, dy, c.wx, c.wy);
    }

    private static void record(zombie.iso.IsoChunk c, int flag) {
        Deferred d = PENDING.computeIfAbsent(c, k -> {
            deferredChunks++;
            return new Deferred(c, c.wx, c.wy);
        });
        d.flags |= flag;
    }

    // ---- hooks called from rewritten IsoChunk.doLoadGridsquare & resetForStore ----

    public static void onZombieZoneStory(zombie.iso.IsoChunk c) {
        if (shouldDeferNow(c)) { record(c, FLAG_STORY); return; }
        runStory(c);
    }

    public static void onRanchAnimals(zombie.iso.IsoChunk c) {
        if (shouldDeferNow(c)) { record(c, FLAG_ANIMALS); return; }
        runAnimals(c);
    }

    public static void onGrassRegrowth(zombie.iso.IsoChunk c) {
        if (shouldDeferNow(c)) { record(c, FLAG_GRASS); return; }
        runGrass(c);
    }

    public static void onAddBlood(zombie.iso.IsoChunk c, int wx, int wy) {
        if (shouldDeferNow(c)) { record(c, FLAG_BLOOD); return; }
        c.AddBlood(wx, wy);
    }

    public static void onResetForStore(zombie.iso.IsoChunk c) {
        if (c != null && PENDING.remove(c) != null) discardedChunks++;
    }

    private static void runStory(zombie.iso.IsoChunk c) {
        try { if (bind()) mhStory.invoke(c); } catch (Throwable t) { guard.fail(t); }
    }

    private static void runAnimals(zombie.iso.IsoChunk c) {
        try { if (bind()) mhAnimals.invoke(c); } catch (Throwable t) { guard.fail(t); }
    }

    private static void runGrass(zombie.iso.IsoChunk c) {
        try { if (bind()) mhGrass.invoke(c); } catch (Throwable t) { guard.fail(t); }
    }

    /** Called from FrameClock.end(): hydrates deferred chunks when player slows (<20 km/h) or approaches within 16 tiles. */
    static void drainHydration() {
        if (!guard.on || PENDING.isEmpty()) return;
        try {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            if (p == null) return;
            zombie.vehicles.BaseVehicle v = p.getVehicle();
            boolean slowOrOnFoot = v == null || Math.abs(v.getCurrentSpeedKmHour()) < DRIVE_EXIT_KMH;
            float px = p.getX(), py = p.getY();
            long deadline = System.nanoTime() + HYDRATE_BUDGET_NS;
            Iterator<Map.Entry<Object, Deferred>> it = PENDING.entrySet().iterator();
            while (it.hasNext() && System.nanoTime() < deadline) {
                Deferred d = it.next().getValue();
                float cx = d.wx * 8.0f + 4.0f, cy = d.wy * 8.0f + 4.0f;
                float distSq = (cx - px) * (cx - px) + (cy - py) * (cy - py);
                if (!slowOrOnFoot && distSq > CORRIDOR_HALF_WIDTH_TILES * CORRIDOR_HALF_WIDTH_TILES) continue;
                it.remove();
                if (!d.chunk.loaded) { discardedChunks++; continue; }
                int f = d.flags;
                if ((f & FLAG_STORY) != 0) runStory(d.chunk);
                if ((f & FLAG_ANIMALS) != 0) runAnimals(d.chunk);
                if ((f & FLAG_GRASS) != 0) runGrass(d.chunk);
                if ((f & FLAG_BLOOD) != 0) d.chunk.AddBlood(d.wx, d.wy);
                hydratedChunks++;
            }
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    static int pendingCount() { return PENDING.size(); }

    // ---- bytecode rewrite (body-only, addsFields = false) ----

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ISO_CHUNK)) return pzbutter.Miss.because("GhostChunk.rewrite: !m.thisClass().asInternalName().equals(ISO_CHUNK)");
        if (Rewrites.method(m, "doLoadGridsquare", "()V") == null
                || Rewrites.method(m, "resetForStore", "()V") == null) return pzbutter.Miss.because("GhostChunk.rewrite: || Rewrites.method(m, \"resetForStore\", \"()V\") == null)");
        ClassDesc gc = ClassDesc.of("pzbutter.GhostChunk");
        ClassDesc ic = ClassDesc.of("zombie.iso.IsoChunk");
        int[] hits = new int[4];
        CodeTransform loadT = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKEVIRTUAL
                    && i.owner().asInternalName().equals(ISO_CHUNK)) {
                if (i.name().equalsString("AddZombieZoneStory") && i.type().equalsString("()V")) {
                    hits[0]++; cb.invokestatic(gc, "onZombieZoneStory", MethodTypeDesc.of(ConstantDescs.CD_void, ic)); return;
                }
                if (i.name().equalsString("AddRanchAnimals") && i.type().equalsString("()V")) {
                    hits[1]++; cb.invokestatic(gc, "onRanchAnimals", MethodTypeDesc.of(ConstantDescs.CD_void, ic)); return;
                }
                if (i.name().equalsString("CheckGrassRegrowth") && i.type().equalsString("()V")) {
                    hits[2]++; cb.invokestatic(gc, "onGrassRegrowth", MethodTypeDesc.of(ConstantDescs.CD_void, ic)); return;
                }
                if (i.name().equalsString("AddBlood") && i.type().equalsString("(II)V")) {
                    hits[3]++; cb.invokestatic(gc, "onAddBlood", MethodTypeDesc.of(ConstantDescs.CD_void, ic, ConstantDescs.CD_int, ConstantDescs.CD_int)); return;
                }
            }
            cb.with(e);
        };
        CodeTransform resetT = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                cb.aload(0).invokestatic(gc, "onResetForStore", MethodTypeDesc.of(ConstantDescs.CD_void, ic));
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        ClassFile cf = FastTransform.classFile(loader);
        byte[] out = cf.transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("doLoadGridsquare") && mm.methodType().equalsString("()V"), loadT));
        out = cf.transformClass(cf.parse(out), ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("resetForStore") && mm.methodType().equalsString("()V"), resetT));
        return hits[0] == 1 && hits[1] == 1 && hits[2] == 1 && hits[3] == 1 ? out : null;
    }
}
