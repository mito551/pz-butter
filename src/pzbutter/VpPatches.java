package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/** One holder per Viewpoint item. PackPath.real(Path) answered from Memo. Every advice body is swallowed on failure: it never reaches Viewpoint's code. */
@Uses({"modViewpoint"})
@On(Threads.Kind.ANY)
public final class VpPatches {
    private VpPatches() {}

    /** PackPath.real(Path) memo with 1-in-64 verification. */
    public static final class Memo {
        private Memo() {}
        private record Entry(Path result, AtomicInteger hits) {}
        private static final ConcurrentHashMap<String, Entry> MAP = new ConcurrentHashMap<>();
        private static final AtomicLong DIFFER = new AtomicLong();
        private static final ThreadLocal<String> VERIFYING = new ThreadLocal<>();

        static String key(Path p) {
            if (p.isAbsolute()) {
                String s = p.toString();
                if (s.indexOf("/.") < 0 && s.indexOf("\\.") < 0 && s.indexOf("//") < 0 && (s.length() <= 1 || s.charAt(s.length() - 1) != '/')) return s;
            }
            return p.toAbsolutePath().normalize().toString();
        }

        private static final AtomicLong DERIVED = new AtomicLong(), CHECKED = new AtomicLong();
        private static final ThreadLocal<Object[]> CHECK = new ThreadLocal<>();   // {key, derived answer}: stock answers this one, store() compares

        public static Path lookup(Path p) {
            String k = key(p);
            Entry e = MAP.get(k);
            if (e != null) {
                if (e.hits().incrementAndGet() % 64 == 0) { VERIFYING.set(k); return null; }
                return e.result();
            }
            Path d = derive(k);
            if (d == null) return null;
            if (DERIVED.incrementAndGet() % 64 == 0) { CHECK.set(new Object[] {k, d}); return null; }
            MAP.put(k, new Entry(d, new AtomicInteger()));
            return d;
        }

        /**
         * C-294: the folder's real path (known) plus the name bootDirCache listed for it; a name the folder does not hold keeps its
         * spelling, as stock (the folder is then the nearest existing path). Null: take stock.
         */
        static Path derive(String k) {
            Path path = Path.of(k), parent = path.getParent(), name = path.getFileName();
            if (parent == null || name == null) return null;
            Entry pe = MAP.get(parent.toString());
            if (pe == null) return null;
            String disk = BootDirs.diskName(parent.toString(), name.toString());
            if (disk == null) return null;
            return pe.result().resolve(disk.isEmpty() ? name.toString() : disk).normalize();
        }

        public static void store(Path p, Path result) {
            String k = key(p);
            Object[] check = CHECK.get();
            CHECK.remove();
            if (check != null && k.equals(check[0])) { CHECKED.incrementAndGet(); if (!check[1].equals(result)) DIFFER.incrementAndGet(); }
            String v = VERIFYING.get();
            VERIFYING.remove();
            Entry old = MAP.get(k);
            if (old != null && k.equals(v)) {
                CHECKED.incrementAndGet();
                if (!old.result().equals(result)) { DIFFER.incrementAndGet(); MAP.put(k, new Entry(result, old.hits())); }
                return;
            }
            if (result == null || !Files.exists(Path.of(k), LinkOption.NOFOLLOW_LINKS)) return;   // ponytail: one OS call per missed path
            MAP.put(k, new Entry(result, new AtomicInteger()));
            // inside a clean bootDirCache root (no links), the folder's real path is the parent of this one: its other names derive from it
            Path parent = Path.of(k).getParent();
            if (parent != null && result.getParent() != null && BootDirs.isDir(k) >= 0 && BootDirs.isDir(parent.toString()) == 1)
                MAP.putIfAbsent(parent.toString(), new Entry(result.getParent(), new AtomicInteger()));
        }

        static void reset() { MAP.clear(); DIFFER.set(0); DERIVED.set(0); CHECKED.set(0); VERIFYING.remove(); CHECK.remove(); }

        /** C-297: what the memo did, logged at the main menu when it answered anything. */
        public static String report(String why) {
            String line = "vpPackPath: " + MAP.size() + " paths kept, derived " + DERIVED.get() + ", checked " + CHECKED.get() + " against stock, differ " + DIFFER.get() + " (" + why + ")";
            if (!MAP.isEmpty()) Log.say(line);
            return line;
        }

        public static long differ() { return DIFFER.get(); }
    }

    /** SkeletonPort.read / modelsRead gate: skip when SkeletonSlots.stale == 0. */
    public static final class SkeletonGate {
        private SkeletonGate() {}
        public static final AddonGate gate = new AddonGate(Addons.VP, "vpSkeletonRead");
        public static volatile IntSupplier stale = SkeletonGate::liveStale;
        private static java.lang.invoke.MethodHandle staleGet;
        private static Object slotsObj;
        private static boolean resolved;

        public static void reset() { gate.on = true; stale = SkeletonGate::liveStale; }
        public static boolean skip() { return gate.on && stale.getAsInt() == 0; }

        static int liveStale() {
            try {
                if (!resolved) {
                    Class<?> port = AddonGate.cls("viewpoint.sim.SkeletonPort");
                    Class<?> slots = AddonGate.cls("viewpoint.sim.SkeletonSlots");
                    slotsObj = AddonGate.staticField(port, "slots", slots).get();
                    staleGet = AddonGate.field(slots, "stale", int.class).toMethodHandle(java.lang.invoke.VarHandle.AccessMode.GET)
                        .asType(java.lang.invoke.MethodType.methodType(int.class, Object.class));
                    resolved = true;
                }
                return (int) staleGet.invokeExact(slotsObj);
            } catch (Throwable t) {
                gate.off("the SkeletonPort slots are missing: " + t);
                return 1;
            }
        }
    }

    /**
     * The game reuses a removed zombie: its animation player goes back to the pool (its bones become null) and may come straight back to the
     * same zombie. Viewpoint's skeleton slot for it still says "posed" and threw on the missing bones every tick, so the zombie's model stood
     * still. Such a slot is dropped before it is used, and nothing is handed back to a player without bones.
     */
    public static final class LostBones {
        private LostBones() {}
        public static final AddonGate gate = new AddonGate(Addons.VP, "vpLostBones");
        private static java.lang.invoke.VarHandle player, slots;
        private static java.lang.invoke.MethodHandle drop;

        static void resolve(Class<?> all, Class<?> slot) throws ReflectiveOperationException {
            player = AddonGate.field(slot, "player", zombie.core.skinnedmodel.animation.AnimationPlayer.class);
            slots = AddonGate.field(all, "slots", java.util.Map.class);
            drop = java.lang.invoke.MethodHandles.privateLookupIn(all, java.lang.invoke.MethodHandles.lookup())
                .findVirtual(all, "drop", java.lang.invoke.MethodType.methodType(void.class, slot));
        }

        private static void resolve() throws ReflectiveOperationException {
            if (drop == null) resolve(AddonGate.cls("viewpoint.sim.SkeletonSlots"), AddonGate.cls("viewpoint.sim.SkeletonSlots$Slot"));
        }

        private static boolean lost(Object slot) {
            var p = (zombie.core.skinnedmodel.animation.AnimationPlayer) player.get(slot);
            return p != null && p.boneTransforms == null;
        }

        /** Before SkeletonSlots.get: a slot whose player lost its bones goes. */
        public static void asked(Object self, Object owner) throws Throwable {
            if (!gate.on) return;
            resolve();
            Object slot = ((java.util.Map<?, ?>) slots.get(self)).get(owner);
            if (slot != null && lost(slot)) drop.invoke(self, slot);
        }

        /** SkeletonApply.handBack: true skips it. */
        public static boolean skip(Object slot) throws ReflectiveOperationException {
            if (!gate.on) return false;
            resolve();
            return lost(slot);
        }
    }

    /** Held: skip ChunkCache.clear during FP.switchView on the same thread. */
    public static final class KeepChunks {
        private KeepChunks() {}
        public static final AddonGate gate = AddonGate.held(Addons.VP, "vpKeepChunks");
        private static final ThreadLocal<Boolean> SWITCHING = ThreadLocal.withInitial(() -> false);
        public static void enter() { SWITCHING.set(true); }
        public static void exit() { SWITCHING.set(false); }
        public static boolean skipClear() { return gate.on && SWITCHING.get(); }
        public static boolean enabled() { return gate.on; }
    }

    /** Held: hold IsoAnimal setSceneCulled(true) for 2 s after un-cull. */
    public static final class AnimalHold {
        private AnimalHold() {}
        public static final AddonGate gate = AddonGate.held(Addons.VP, "animalCullHold");
        static final long HOLD_MS = 2000;
        public static volatile LongSupplier clock = System::nanoTime;
        private static final Map<Object, Long> UNCULLED = java.util.Collections.synchronizedMap(new WeakHashMap<>());

        public static boolean skip(Object animal, boolean culled) {
            if (!gate.on || animal == null) return false;
            long now = clock.getAsLong();
            if (!culled) { UNCULLED.put(animal, now); return false; }
            Long at = UNCULLED.get(animal);
            return at != null && (now - at) / 1_000_000 < HOLD_MS;
        }

        public static boolean enabled() { return gate.on; }
        public static void forceOn() { gate.on = true; }
    }

    /** Held: shader-pack mesh_fragment lamp-field edit. */
    public static final class PackLamp {
        private PackLamp() {}
        public static final AddonGate gate = AddonGate.held(Addons.VP, "packLampFix");
        static final String PIECE = "iris/mesh_fragment.glsl";
        static final String STOCK = "return min(vp_lampField(i, pos, n), vp_lampShadow(i, pos, n));";
        static final String EDIT = "return vp_lampShadow(i, pos, n);";
        private static boolean said;

        public static String patch(String piece, String text) {
            if (!gate.on || text == null || !PIECE.equals(piece)) return text;
            int at = text.indexOf(STOCK);
            boolean once = at >= 0 && text.indexOf(STOCK, at + 1) < 0;
            if (!said) {
                said = true;
                System.out.println("[PZ Butter Viewpoint] packLampFix " + (once ? "on" : "NOT applied: the lamp line changed"));
            }
            return once ? text.substring(0, at) + EDIT + text.substring(at + STOCK.length()) : text;
        }
    }

    /**
     * Viewpoint pins the game build by hashing the jar Core was loaded from. Served from our woven jar (or the unsigned
     * copy under it), that is our file, not the game's: answer with the installed game jar it was made from, so the
     * pin still checks the real game. A game jar newer than our copy is left to fail the pin.
     */
    public static File pinJar(File from, File installed) {
        String n = from.getName();
        File dir = from.getParentFile();
        boolean ours = dir != null && WovenManifest.isPinnedJarPath(n, dir.getName());
        return ours && installed.isFile() && installed.lastModified() <= from.lastModified() ? installed : from;
    }

    @Patch(className = "viewpoint.platform.BuildPin", methodName = "gameJar")
    public static class BuildPinJar {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) File ret) {
            try { ret = pinJar(ret, new File(System.getProperty("user.dir", "."), "projectzomboid.jar")); }
            catch (Throwable ignored) { }
        }
    }

    @Patch(className = "viewpoint.platform.PackPath", methodName = "real")
    @Uses({"modViewpoint", "bootDirCache"})
    public static class PackPathReal {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Path p, @Patch.Local("r") Path r) {
            try { r = Memo.lookup(p); } catch (Throwable ignored) { r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Path p, @Patch.Return(readOnly = false) Path ret, @Patch.Local("r") Path r) {
            try {
                if (r != null) ret = r;
                else Memo.store(p, ret);
            } catch (Throwable ignored) { }
        }
    }

    /** VpLuaGate: timing of Lua handler calls only while the overlay asks. */
    @Patch(className = "viewpoint.game.LuaTimes", methodName = "calling")
    public static class LuaCalling {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return VpLuaGate.skip(); } catch (Throwable t) { VpLuaGate.gate.fail(t); return false; }
        }
    }

    @Patch(className = "viewpoint.game.LuaTimes", methodName = "called")
    public static class LuaCalled {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return VpLuaGate.skip(); } catch (Throwable t) { VpLuaGate.gate.fail(t); return false; }
        }
    }

    /**
     * C-381: Viewpoint's UiBetween.run throws "the played state's index is being filled" when the render state it was handed is the
     * one the game is filling now: the main thread recycled it as the populating state before the between-step ran (Viewpoint's own
     * race, early frames). Skip that one between-step instead of crashing; the next played state brings the next one.
     */
    @Patch(className = "viewpoint.UiBetween", methodName = "run")
    public static class UiBetweenRace {
        public static final AtomicInteger skipped = new AtomicInteger();

        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) zombie.core.sprite.SpriteRenderState st) {
            try {
                if (st == null || st.index != zombie.core.SpriteRenderer.instance.states.getPopulating().index) return false;
                if (skipped.getAndIncrement() == 0) Log.say("Viewpoint: skipped a UI between-step whose render state is being filled (C-381 race; was a crash)");
                return true;
            } catch (Throwable t) { return false; }
        }
    }

    /**
     * Viewpoint draws its in-between frames inside acquireStateForRendering's exit, where the render thread still counts as idle: inputLatch
     * then waited its full bound for a thread that was drawing (5,583 of 8,162 waits, CMP 2026-12-22). The next acquire marks it idle again.
     */
    @Patch(className = "viewpoint.FrameBetween", methodName = "play")
    @Uses({"modViewpoint", "inputLatch"})
    public static class BetweenDraw {
        @Patch.OnEnter
        public static void enter() {
            DeliveryPatches.onBetweenDraw();
        }
    }

    @Patch(className = "viewpoint.game.LuaTimes", methodName = "frame")
    public static class LuaFrame {
        @Patch.OnEnter
        public static void enter() {
            try { VpLuaGate.frame(); } catch (Throwable t) { VpLuaGate.gate.fail(t); }
            try { VpQuality.frame(); } catch (Throwable t) { VpQuality.gate.off("cannot start or run: " + t); }
            try { VpLadders.frame(); } catch (Throwable t) { VpLadders.gate.fail(t); }
            try { VpPoolCaps.onTick(); } catch (Throwable t) { VpPoolCaps.gate.fail(t); }
            try { VpDynRes.frame(); } catch (Throwable t) { VpDynRes.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.game.LuaTimes", methodName = "line")
    public static class LuaLine {
        @Patch.OnEnter
        public static void enter() {
            try { VpLuaGate.asked(); } catch (Throwable t) { VpLuaGate.gate.fail(t); }
        }
    }

    /** VpTelemetryGate (held): Viewpoint's timers run only while something shows them. This runs once a frame, also in menus and while paused. */
    @Patch(className = "viewpoint.platform.ProfilerWindow", methodName = "update")
    public static class TelemetryFrame {
        @Patch.OnExit
        public static void exit() { try { VpTelemetryGate.frame(); } catch (Throwable t) { VpTelemetryGate.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.platform.ScopeHistory", methodName = "take")
    public static class ScopesTaken {
        @Patch.OnEnter
        public static void enter() { VpTelemetryGate.asked(); }
    }

    @Patch(className = "viewpoint.platform.Profile", methodName = "report")
    public static class ProfileReportAsk {
        @Patch.OnEnter
        public static void enter() { VpTelemetryGate.asked(); }
    }

    @Patch(className = "viewpoint.game.LuaTimes", methodName = "triggering")
    public static class LuaTriggering {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return VpTelemetryGate.skipLuaEvent(); }
    }

    @Patch(className = "viewpoint.game.LuaTimes", methodName = "triggered")
    public static class LuaTriggered {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return VpTelemetryGate.skipLuaEvent(); }
    }

    @Patch(className = "viewpoint.platform.GpuParts", methodName = "begin")
    public static class GpuPartsBegin {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return VpTelemetryGate.gpuSkipped(); }
    }

    @Patch(className = "viewpoint.platform.GpuParts", methodName = "end")
    public static class GpuPartsEnd {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return VpTelemetryGate.gpuSkipped(); }
    }

    @Patch(className = "viewpoint.platform.GpuParts", methodName = "frameEnded")
    public static class GpuPartsFrameEnded {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return VpTelemetryGate.gpuSkipped(); }
    }

    @Patch(className = "viewpoint.platform.GpuTriangles", methodName = "begin")
    public static class GpuTrianglesBegin {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return VpTelemetryGate.gpuSkipped(); }
    }

    @Patch(className = "viewpoint.platform.GpuTriangles", methodName = "end")
    public static class GpuTrianglesEnd {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return VpTelemetryGate.gpuSkipped(); }
    }

    /** The last timer call of a frame. */
    @Patch(className = "viewpoint.platform.GpuTriangles", methodName = "frameEnded")
    public static class GpuTrianglesFrameEnded {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return VpTelemetryGate.gpuSkipped(); }

        @Patch.OnExit
        public static void exit() { VpTelemetryGate.gpuFrameEnded(); }
    }

    @Patch(className = "viewpoint.IsoUpkeep", methodName = "frame")
    public static class IsoUpkeepFrame {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return VpIsoUpkeep.skip(System.nanoTime()); }
    }

    /** Both overloads; every mod that opens an ImGui window. */
    @Patch(className = "imgui.ImGui", methodName = "createContext")
    public static class ImGuiCreate {
        @Patch.OnEnter
        public static void enter() { VpImGui.beforeCreate(); }
    }

    @Patch(className = "viewpoint.platform.ImGuiFrame", methodName = "draw")
    public static class ImGuiFrameDraw {
        @Patch.OnEnter
        public static void enter() { VpImGui.beforeDraw(); }
        @Patch.OnExit
        public static void exit() { VpImGui.afterDraw(); }
    }

    /** Its end(span) needs no hook: it returns for the answer a skipped begin gives. */
    @Patch(className = "viewpoint.render.OwnerTimers", methodName = "begin")
    public static class OwnerTimersBegin {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Local("skipped") boolean skipped) { return skipped = VpTelemetryGate.gpuSkipped(); }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret, @Patch.Local("skipped") boolean skipped) { if (skipped) ret = VpTelemetryGate.beginSkipReturn(); }
    }

    @Patch(className = "viewpoint.render.OwnerTimers", methodName = "hook")
    public static class OwnerTimersHook {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return VpTelemetryGate.gpuSkipped(); }
    }

    @Patch(className = "viewpoint.render.OwnerTimers", methodName = "frameEnded")
    public static class OwnerTimersFrameEnded {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return VpTelemetryGate.gpuSkipped(); }
    }

    /** VpIrisExprFast (held): a shader pack's formulas without new arrays. */
    @Patch(className = "viewpoint.iris.UniformExpression", methodName = "evaluate")
    public static class IrisFormula {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object names, @Patch.Argument(1) Object state, @Patch.Local("r") double[] r) {
            r = VpIrisExprFast.evaluate(self, names, state);
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) double[] ret, @Patch.Local("r") double[] r) { if (r != null) ret = r; }
    }

    /** SkeletonGate: the per-bone read hooks do nothing when no slot is stale. */
    @Patch(className = "viewpoint.sim.SkeletonPort", methodName = "read")
    public static class SkeletonRead {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return SkeletonGate.skip(); } catch (Throwable t) { SkeletonGate.gate.fail(t); return false; }
        }
    }

    @Patch(className = "viewpoint.sim.SkeletonPort", methodName = "modelsRead")
    public static class SkeletonModelsRead {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return SkeletonGate.skip(); } catch (Throwable t) { SkeletonGate.gate.fail(t); return false; }
        }
    }

    @Patch(className = "viewpoint.sim.SkeletonSlots", methodName = "get")
    public static class SlotAsked {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Argument(0) Object owner) {
            try { LostBones.asked(self, owner); } catch (Throwable t) { LostBones.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.sim.SkeletonApply", methodName = "handBack")
    public static class HandBack {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(1) Object slot) {
            try { return LostBones.skip(slot); } catch (Throwable t) { LostBones.gate.fail(t); return false; }
        }
    }

    /** VpCardGate (held, off unless -Dpzbutter.vp.vpCards=true): the card list of a chunk leaves out bodies Viewpoint's own corpse view rejects. */
    @Patch(className = "viewpoint.world.BodyCards", methodName = "into")
    public static class CardsInto {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object scene, @Patch.Argument(1) int mesh) {
            if (!VpCardGate.gate.on) {
                try { VpLightSplit.count(self); } catch (Throwable t) { VpLightSplit.gate.off("card counter: " + t); }
                return false;
            }
            try { return VpCardGate.into(self, scene, mesh); }
            catch (Throwable t) { VpCardGate.gate.off("cannot resolve or run: " + t); return false; }
        }
    }

    /** KeepChunks (held): FP.switchView marks the thread, ChunkCache.clear checks the mark. */
    @Patch(className = "viewpoint.FP", methodName = "switchView")
    public static class SwitchView {
        @Patch.OnEnter
        public static void enter() { try { KeepChunks.enter(); } catch (Throwable t) { KeepChunks.gate.fail(t); } }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { try { KeepChunks.exit(); } catch (Throwable t) { KeepChunks.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.world.ChunkCache", methodName = "clear")
    public static class ChunkClear {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            VpFboRelease.reset();
            try { VpPoolCaps.reset(); } catch (Throwable t) { VpPoolCaps.gate.fail(t); }
            try { VpDynRes.reset(); } catch (Throwable t) { VpDynRes.gate.fail(t); }
            try { return KeepChunks.skipClear(); } catch (Throwable t) { KeepChunks.gate.fail(t); return false; }
        }
    }

    /** VpFboRelease (held): idle 2D chunk framebuffers freed after a VRAM-tier wait, or under pressure. */
    @Patch(className = "viewpoint.game.IsoChunkTextures", methodName = "update")
    public static class FboReleaseUpdate {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) boolean in3d, @Patch.Return(readOnly = false) int ret) {
            ret = VpFboRelease.onUpdate(in3d, ret);
        }
    }

    /** packCache (default on, -Dpzbutter.vp.packCache=false for the A/B): a pack loaded twice through different path strings
     *  (DGVWindows3D re-registers at game start via "./package.properties") re-adds the remembered Pack instead of re-reading,
     *  re-parsing and re-resolving the manifest. */
    @Patch(className = "viewpoint.packs.ModelPacks", methodName = "load")
    public static class PacksLoad {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String name, @Patch.Argument(1) String path, @Patch.Argument(2) Object located, @Patch.Argument(3) boolean legacy) {
            try { return PackCache.hit(name, located, legacy); }
            catch (Throwable t) { PackCache.gate.fail(t); return false; }
        }
    }

    @Patch(className = "viewpoint.packs.ModelPacks", methodName = "read")
    public static class PacksRead {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) String name, @Patch.Argument(1) String path, @Patch.Argument(2) Object root, @Patch.Argument(3) Object file, @Patch.Argument(4) Object manifest, @Patch.Return(readOnly = true) Object ret) {
            try { PackCache.store(name, file, ret); }
            catch (Throwable t) { PackCache.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.packs.ModelPacks", methodName = "unregister")
    public static class PacksUnregister {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) String name) {
            try { PackCache.forget(name); }
            catch (Throwable t) { PackCache.gate.fail(t); }
        }
    }

    /** AnimalHold (held): setSceneCulled on an animal. */
    @Patch(className = "zombie.characters.IsoGameCharacter", methodName = "setSceneCulled")
    public static class SceneCulled {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) boolean culled) {
            try {
                return AnimalHold.enabled() && self instanceof zombie.characters.animals.IsoAnimal && AnimalHold.skip(self, culled);
            } catch (Throwable t) { AnimalHold.gate.fail(t); return false; }
        }
    }

    /** VpQuality (held): Viewpoint's save must write the player's values. */
    @Patch(className = "viewpoint.platform.LiveSettings", methodName = "save")
    public static class SettingsSave {
        @Patch.OnEnter
        public static void enter() { try { VpTiers.Swap.restoreAll(); } catch (Throwable t) { } try { VpQuality.beforeSave(); } catch (Throwable t) { VpQuality.gate.fail(t); } try { VpLadders.assistBeforeSave(); } catch (Throwable t) { VpLadders.assistGate.fail(t); } }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { try { VpQuality.afterSave(); } catch (Throwable t) { VpQuality.gate.fail(t); } try { VpLadders.assistAfterSave(); } catch (Throwable t) { VpLadders.assistGate.fail(t); } }
    }

    /** PackLamp (held): the shader-pack mesh piece as Viewpoint's loader returns it. */
    @Patch(className = "viewpoint.render.IrisLibrary", methodName = "load")
    public static class IrisLoad {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) String piece, @Patch.Return(readOnly = false) String ret) {
            if (!PackLamp.gate.on) return;
            try { ret = PackLamp.patch(piece, ret); } catch (Throwable t) { PackLamp.gate.fail(t); }
        }
    }

    /** VpLightSplit (held): the seven snapshot calls of Viewpoint's lights part. */
    @Patch(className = "viewpoint.light.Lights", methodName = "snapshot")
    public static class LampsSnapshot {
        @Patch.OnEnter
        public static void enter() { try { VpLightSplit.begin(0); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { VpLightSplit.end(0); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.light.FloorPlans", methodName = "snapshot")
    public static class FloorPlansSnapshot {
        @Patch.OnEnter
        public static void enter() { try { VpLightSplit.begin(1); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { VpLightSplit.end(1); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.light.Torches", methodName = "snapshot")
    public static class TorchesSnapshot {
        @Patch.OnEnter
        public static void enter() { try { VpLightSplit.begin(2); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { VpLightSplit.end(2); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.light.Headlights", methodName = "snapshot")
    public static class HeadlightsSnapshot {
        @Patch.OnEnter
        public static void enter() { try { VpLightSplit.begin(3); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { VpLightSplit.end(3); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.world.Flames", methodName = "snapshot")
    public static class FlamesSnapshot {
        @Patch.OnEnter
        public static void enter() { try { VpLightSplit.begin(4); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { VpLightSplit.end(4); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.world.Blood", methodName = "snapshot")
    public static class BloodSnapshot {
        @Patch.OnEnter
        public static void enter() { try { VpLightSplit.begin(5); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { VpLightSplit.end(5); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.light.Daylight", methodName = "snapshot")
    public static class DaylightSnapshot {
        @Patch.OnEnter
        public static void enter() { try { VpLightSplit.begin(6); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { VpLightSplit.end(6); } catch (Throwable t) { VpLightSplit.gate.fail(t); } }
    }

    /** speedCull and the frame count of poseThin. */
    @Patch(className = "viewpoint.models.CharacterRate", methodName = "begin")
    public static class CharactersBegin {
        @Patch.OnEnter
        public static void enter() {
            try { VpCharacters.onBegin(); } catch (Throwable t) { VpCharacters.cullGate.fail(t); }
        }
    }

    /** poseThin. Pose is Viewpoint's own enum, so the return is written with ByteBuddy's dynamic typing. */
    @Patch(className = "viewpoint.models.CharacterRate", methodName = "pose")
    public static class CharactersPose {
        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Argument(0) Object character, @net.bytebuddy.asm.Advice.Argument(1) Object slot,
                                @net.bytebuddy.asm.Advice.Argument(2) float distance, @net.bytebuddy.asm.Advice.Argument(3) boolean flag,
                                @net.bytebuddy.asm.Advice.Return(readOnly = false, typing = net.bytebuddy.implementation.bytecode.assign.Assigner.Typing.DYNAMIC) Object ret) {
            try { ret = VpCharacters.pose(character, slot, distance, flag, ret); } catch (Throwable t) { VpCharacters.poseGate.fail(t); }
        }
    }

    /** VpPacing (held): a main-thread tick mark from the chunk cache, and Viewpoint's build budget rescaled. */
    @Patch(className = "viewpoint.world.ChunkCache", methodName = "keep")
    public static class CacheKeepEnter {
        @Patch.OnEnter
        public static void enter() { try { VpPacing.onCacheEnter(); } catch (Throwable t) { VpPacing.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.world.ChunkCache", methodName = "update")
    public static class CacheUpdateEnter {
        @Patch.OnEnter
        public static void enter() { try { VpPacing.onCacheEnter(); } catch (Throwable t) { VpPacing.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.world.ChunkBuilds", methodName = "buildBudget")
    public static class BuildBudget {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) int arg0, @Patch.Argument(1) boolean arg1,
                                @Patch.Return(readOnly = false) long ret) {
            ret = VpArrival.onBuildBudget(VpPacing.onBuildBudget(arg0, arg1, ret));   // C-355 raises what pacing left; one patch per method
        }
    }

    /** VpGapBuilds (held): the queued chunk builds wait for the idle gap after the update. */
    @Patch(className = "viewpoint.world.ChunkBuilds", methodName = "buildQueued")
    public static class GapHold {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) long deadline, @Patch.Argument(1) int player) {
            try { VpFirstMeshes.update(); } catch (Throwable t) { VpFirstMeshes.gate.fail(t); }   // one patch per method
            try { return VpGapBuilds.hold(deadline, player); } catch (Throwable t) { VpGapBuilds.gate.fail(t); return false; }
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            try { VpGapBuilds.afterBuild(); } catch (Throwable t) { VpGapBuilds.gate.fail(t); }
        }
    }

    /** VpFirstMeshes (held): a chunk level that shows nothing yet is built before refreshes. */
    @Patch(className = "viewpoint.world.ChunkBuilds", methodName = "queue")
    public static class FirstMeshes {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object level, @Patch.Argument(value = 4, readOnly = false) float priority) {
            try { priority = VpFirstMeshes.order(level, priority); } catch (Throwable t) { VpFirstMeshes.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.game.FixedTick", methodName = "park")
    public static class GapPark {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) long ns) {
            try { return VpGapBuilds.onPark(ns); } catch (Throwable t) { VpGapBuilds.gate.fail(t); return false; }
        }
    }

    /** VpLampCopies: equal lamp texture copies share one array. */
    @Patch(className = "viewpoint.render.LampReadbacks", methodName = "copy")
    public static class LampCopy {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.nio.ByteBuffer bytes, @Patch.Argument(1) long from, @Patch.Argument(2) long to, @Patch.Local("r") byte[] r) {
            try { r = VpLampCopies.same(bytes, from, to); } catch (Throwable t) { VpLampCopies.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) byte[] ret, @Patch.Local("r") byte[] r) {
            if (r != null) ret = r;
            else try { VpLampCopies.made(ret); } catch (Throwable t) { VpLampCopies.gate.fail(t); }
        }
    }

    /**
     * C-360: Viewpoint Visual Fixes asks for every object of a chunk build whether Viewpoint is a 0.1.6 build, and compiles the text pattern anew each time:
     * 0.3 to 0.5 % of the game thread on the move, a tenth of the chunk builds (2026-12-26). The version is a constant of that mod, so the first answer stays.
     */
    @Patch(className = "boundaryfix.RuntimeProfile", methodName = "legacy")
    public static class FixVersion {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return VpPatches.fixVersion != 0; }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret) {
            if (VpPatches.fixVersion != 0) ret = VpPatches.fixVersion == 2;
            else if (VpPatches.fixVersionGate.on) VpPatches.fixVersion = ret ? 2 : 1;
        }
    }

    public static final AddonGate fixVersionGate = AddonGate.shipped(Addons.VP, "fixVersion");
    /** RuntimeProfile.legacy(): 0 not asked yet, 1 no, 2 yes. */
    public static volatile int fixVersion;

    /**
     * C-577, on by default: Viewpoint draws a shader pack with live sliders only while its settings window is open and with every value compiled in
     * otherwise, so closing the window built the whole pack again for each new set of values: 2 to 5 minutes for a large pack on a PC short of memory
     * (2026-12-30). Once the window was open, a player's pack keeps its live sliders until the game ends. Viewpoint's own packs stay as they are:
     * they build in seconds. Off: {@code overrides=-vp.packLive}.
     */
    @Patch(className = "viewpoint.platform.Graphics", methodName = "changed")
    public static class PackChanged {
        @Patch.OnEnter
        public static void enter() { VpPatches.packAsker = Thread.currentThread(); }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { VpPatches.packAsker = null; }
    }

    /** Graphics.changed asks this for the kind of build; every other caller gets the plain answer. */
    @Patch(className = "viewpoint.platform.SettingsWindow", methodName = "shown")
    public static class PackLive {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret) {
            if (VpPatches.packAsker == Thread.currentThread()) try { ret = VpPatches.packLive(ret); } catch (Throwable t) { VpPatches.packLiveGate.fail(t); }
        }
    }

    public static final AddonGate packLiveGate = AddonGate.shipped(Addons.VP, "packLive");
    public static volatile Thread packAsker;
    private static Object livePack;   // ShaderPack.id the window was open for; game thread

    /** Whether the pack in use is drawn with live sliders. */
    public static boolean packLive(boolean windowOpen) throws ReflectiveOperationException {
        if (!packLiveGate.on) return windowOpen;
        java.lang.reflect.Method inUse = Class.forName("viewpoint.platform.Graphics").getDeclaredMethod("inUse");
        inUse.setAccessible(true);
        Object pack = inUse.invoke(null);
        if (pack.getClass().getField("builtIn").getBoolean(pack)) return windowOpen;
        Object id = pack.getClass().getField("id").get(pack);
        if (windowOpen) livePack = id;
        return windowOpen || id.equals(livePack);
    }

    /** VpPacing (held): the far-world budget shrinks while the frame is hot, restored on exit. */
    @Patch(className = "viewpoint.far.FarWorld", methodName = "update")
    public static class FarBudget {
        @Patch.OnEnter
        public static void enter() { try { VpPacing.onFarEnter(); VpArrival.onFarEnter(); } catch (Throwable t) { VpPacing.gate.fail(t); } }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { try { VpArrival.onFarExit(); VpPacing.onFarExit(); } catch (Throwable t) { VpPacing.gate.fail(t); } }
    }

    /** VpOutlines (held): far outline alphas are negated through the pass and restored exactly on exit. */
    @Patch(className = "viewpoint.render.ModelPass", methodName = "outlines")
    public static class OutlinePrune {
        @Patch.OnEnter
        public static void enter(@Patch.This Object pass, @Patch.Argument(0) Object fc) {
            try { VpOutlines.onOutlines(pass, fc); } catch (Throwable t) { VpOutlines.pruneGate.fail(t); }
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { try { VpOutlines.afterOutlines(); } catch (Throwable t) { VpOutlines.pruneGate.fail(t); } }
    }

    /** VpOutlines (held): a silhouette group whose every candidate lies outside the frustum draws nothing. */
    @Patch(className = "viewpoint.render.ModelPass", methodName = "silhouettes")
    public static class SilhouetteSkip {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object fc, @Patch.Argument(1) Object draws,
                                    @Patch.Argument(2) int first, @Patch.Argument(3) int end) {
            try { return VpOutlines.skipSilhouettes(fc, draws, first, end); } catch (Throwable t) { VpOutlines.silhouetteGate.fail(t); return false; }
        }
    }

    /** VpOutlines (held): the outline target renders at half size on the two weakest GPU tiers. */
    @Patch(className = "viewpoint.render.TargetOutline", methodName = "ensure")
    public static class OutlineHalf {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(value = 0, readOnly = false) int w,
                                 @Patch.Argument(value = 1, readOnly = false) int h) {
            try { int[] r = VpOutlines.onEnsure(w, h); if (r != null) { w = r[0]; h = r[1]; } }
            catch (Throwable t) { VpOutlines.halfGate.fail(t); }
        }
    }

    /** VpPackChoice (held): the Low-preset model ring guard. */
    @Patch(className = "viewpoint.packs.ModelPacks", methodName = "ring")
    public static class RingGuard {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret) {
            ret = VpPackChoice.onRing(ret);
        }
    }

    /** VpPackChoice (held): pack gathering skips while vanilla mode draws no 3D models. */
    @Patch(className = "viewpoint.world.PackGather", methodName = "object")
    public static class PackObject {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return VpPackChoice.skipGather(); } catch (Throwable t) { VpPackChoice.ringGate.fail(t); return false; }
        }
    }

    @Patch(className = "viewpoint.world.PackGather", methodName = "part")
    public static class PackPart {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return VpPackChoice.skipGather(); } catch (Throwable t) { VpPackChoice.ringGate.fail(t); return false; }
        }
    }

    /** VpPackChoice (held): a pack the player disabled is never put. */
    @Patch(className = "viewpoint.packs.ModelPacks", methodName = "put")
    public static class PackPut {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object pack) {
            try { return VpPackChoice.skipPut(pack); } catch (Throwable t) { VpPackChoice.toggleGate.fail(t); return false; }
        }
    }

    /** VpPackChoice (held): after a rebind, disabled mods' models retire and the key list is logged. */
    @Patch(className = "viewpoint.packs.ModelPacks", methodName = "rebind")
    public static class RebindExit {
        @Patch.OnExit
        public static void exit() { try { VpPackChoice.afterRebind(); } catch (Throwable t) { VpPackChoice.toggleGate.fail(t); } }
    }

    /** G10 ddsArt: BC7 beside the .png names, decoded before Viewpoint's reader sees it. */
    @Patch(className = "viewpoint.packs.ArtReader", methodName = "read")
    public static class ArtRead {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.io.File f, @Patch.Local("r") Object r) {
            try { r = VpDds.onArt(f); } catch (Throwable t) { VpDds.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false, typing = net.bytebuddy.implementation.bytecode.assign.Assigner.Typing.DYNAMIC) Object ret, @Patch.Local("r") Object r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = "viewpoint.packs.ArtReader", methodName = "decode")
    public static class ArtDecode {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.io.File f, @Patch.Local("r") Object r) {
            try { r = VpDds.onImage(f); } catch (Throwable t) { VpDds.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false, typing = net.bytebuddy.implementation.bytecode.assign.Assigner.Typing.DYNAMIC) Object ret, @Patch.Local("r") Object r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = "viewpoint.packs.ArtReader", methodName = "size")
    public static class ArtSize {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.io.File f, @Patch.Local("r") int[] r) {
            try { r = VpDds.onSize(f); } catch (Throwable t) { VpDds.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false, typing = net.bytebuddy.implementation.bytecode.assign.Assigner.Typing.DYNAMIC) Object ret, @Patch.Local("r") int[] r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = "viewpoint.packs.PackLoads", methodName = "frame")
    public static class PackFrameExit {
        @Patch.OnExit
        public static void exit() {
            try { VpPackPump.onFrame(); } catch (Throwable t) { VpPackPump.gate.fail(t); }
            try { VpModelCache.tick(System.currentTimeMillis()); } catch (Throwable t) { VpModelCache.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.PackModels", methodName = "upload")
    public static class PackUploadEnter {
        @Patch.OnEnter
        public static void enter() {
            try { VpPackPump.onUploadEnter(); } catch (Throwable t) { VpPackPump.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.PackModels", methodName = "upload")
    public static class PackUploadExit {
        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            try { VpPackPump.onUploadExit(); } catch (Throwable t) { VpPackPump.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.PackData", methodName = "bytes")
    public static class PackBytesExit {
        @Patch.OnExit
        public static void exit(@Patch.This Object data, @net.bytebuddy.asm.Advice.Return(readOnly = false, typing = net.bytebuddy.implementation.bytecode.assign.Assigner.Typing.DYNAMIC) long ret) {
            try { ret = VpPackPump.onBytes(data, ret); } catch (Throwable t) { VpPackPump.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.PackModels", methodName = "ceiling")
    public static class PackCeilingExit {
        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) long ret) {
            try { ret = VpPackPump.onCeiling(ret); } catch (Throwable t) { VpPackPump.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.platform.Shaders", methodName = "read")
    public static class ShadersRead {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) String path, @net.bytebuddy.asm.Advice.Return(readOnly = false) String ret) {
            try { ret = VpShellPack.noteVert(path, ret); } catch (Throwable t) { VpShellPack.gate.fail(t); }
            try { ret = VpShaderFast.patch(path, ret); } catch (Throwable ignored) { }   // the stock text then
        }
    }

    @Patch(className = "viewpoint.render.IrisLibrary", methodName = "piece")
    public static class IrisPiece {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) String name, @net.bytebuddy.asm.Advice.Return(readOnly = false) String ret) {
            try { ret = VpShellPack.noteIris(name, ret); } catch (Throwable t) { VpShellPack.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.ShellArena", methodName = "pack")
    public static class ShellPackPack {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.nio.FloatBuffer src, @Patch.Local("r") java.nio.ByteBuffer r) {
            try { r = VpShellPack.onPack(src); } catch (Throwable t) { VpShellPack.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) java.nio.ByteBuffer ret, @Patch.Local("r") java.nio.ByteBuffer r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = "viewpoint.render.ShellArena", methodName = "upload")
    public static class ShellUpload {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.nio.ByteBuffer data, @Patch.Argument(1) int vertices, @Patch.Local("r") Integer r) {
            try { r = VpShellPack.onUpload(data, vertices); } catch (Throwable t) { VpShellPack.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) int ret, @Patch.Local("r") Integer r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = "viewpoint.render.ShellArena", methodName = "pageBytes")
    public static class ShellPageBytes {
        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) long ret) {
            try { ret = VpShellPack.onPageBytes(ret); } catch (Throwable t) { VpShellPack.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.ShellArena", methodName = "pointAttributes")
    public static class ShellPointAttrs {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) int vao, @Patch.Argument(1) int vbo) {
            try { VpShellPack.onPointAttrs(vao, vbo); } catch (Throwable t) { VpShellPack.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.FarGpu$Shell", methodName = "bytes")
    public static class ShellFarBytes {
        @Patch.OnExit
        public static void exit(@Patch.This Object shell, @net.bytebuddy.asm.Advice.Return(readOnly = false) long ret) {
            try { ret = VpShellPack.onShellBytes(shell, ret); } catch (Throwable t) { VpShellPack.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.KeptShell", methodName = "cells")
    public static class KeptCells {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object shell, @Patch.Local("r") int[] r) {
            try { r = VpShellPack.onKeptCells(shell); } catch (Throwable t) { VpShellPack.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) int[] ret, @Patch.Local("r") int[] r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = "viewpoint.render.KeptShell", methodName = "read")
    public static class KeptRead {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.nio.ByteBuffer bb, @Patch.Argument(1) java.util.function.IntFunction pageFn,
                                    @Patch.Argument(2) java.util.function.IntUnaryOperator cellFn, @Patch.Local("r") Object r) {
            try { r = VpShellPack.onKeptRead(bb, pageFn, cellFn); } catch (Throwable t) { VpShellPack.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false, typing = net.bytebuddy.implementation.bytecode.assign.Assigner.Typing.DYNAMIC) Object ret, @Patch.Local("r") Object r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = "viewpoint.far.ShellCache", methodName = "key")
    public static class ShellCacheKey {
        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) long ret) {
            try { ret = VpShellPack.onCacheKey(ret); } catch (Throwable t) { VpShellPack.gate.fail(t); }
        }
    }

    /** WallArray.most (wallGrowth): mostLayers raised to the wall cap's layer count. */
    @Patch(className = "viewpoint.render.WallArray", methodName = "most")
    public static class MostExit {
        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) int ret) {
            try { ret = VpPoolCaps.onMost(ret); } catch (Throwable t) { VpPoolCaps.wallGate.fail(t); }
        }
    }

    /** TargetFit.fit (dynamicRes): the scale value swaps to min(user, controller pct) while fit runs. */
    @Patch(className = "viewpoint.render.TargetFit", methodName = "fit")
    public static class FitEnter {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object fc, @Patch.Argument(2) Object frameEnd) {
            try { VpDynRes.onFitEnter(fc, frameEnd); } catch (Throwable t) { VpDynRes.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.TargetFit", methodName = "fit")
    public static class FitExit {
        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            try { VpDynRes.onFitExit(); } catch (Throwable t) { VpDynRes.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.PackDraws", methodName = "multiDraw")
    @Uses({"modViewpoint", "glCounters"})
    public static class GpuCullDispatch {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object program, @Patch.Argument(1) long runOffset, @Patch.Argument(2) long cmdOffset) {
            try { VpGpuCull.onMultiDraw(program, runOffset, cmdOffset); } catch (Throwable t) { VpGpuCull.gate.fail(t); }
        }
    }

    /** PackLoads.load (modelCache): a cache or staging hit returns a placeholder PackData without parsing. */
    @Patch(className = "viewpoint.packs.PackLoads", methodName = "load")
    public static class PackLoadsLoad {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.io.File obj, @Patch.Argument(1) Path root, @Patch.Local("r") Object r) {
            try { r = VpModelCache.onLoadEnter(obj, root); } catch (Throwable t) { VpModelCache.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) java.io.File obj, @Patch.Argument(1) Path root,
                                @net.bytebuddy.asm.Advice.Return(readOnly = false, typing = net.bytebuddy.implementation.bytecode.assign.Assigner.Typing.DYNAMIC) Object ret,
                                @Patch.Local("r") Object r) {
            try {
                if (r == null) ret = VpModelCache.onLoadExit(obj, root, ret);
            } catch (Throwable t) { VpModelCache.gate.fail(t); }
        }
    }

    /** PackArena.put (modelCache): ucache models place all three LODs as one block; the stock put is replaced. */
    @Patch(className = "viewpoint.render.PackArena", methodName = "put")
    public static class PackArenaPut {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object model, @Patch.Argument(1) Object data, @Patch.Argument(2) long cap, @Patch.Local("r") Boolean r) {
            try { r = VpModelCache.onArenaPut(model, data, cap); } catch (Throwable t) { VpModelCache.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) boolean ret, @Patch.Local("r") Boolean r) {
            if (r != null) ret = r.booleanValue();
        }
    }

    @Patch(className = "viewpoint.render.PackArena", methodName = "free")
    public static class PackArenaFree {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object model) {
            try { return VpModelCache.onArenaFree(model); } catch (Throwable t) { VpModelCache.gate.fail(t); return false; }
        }
    }

    /** PackArt.put (modelCache): ucache art uploads through our compressed/raw page path. */
    @Patch(className = "viewpoint.render.PackArt", methodName = "put")
    public static class PackArtPut {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object model, @Patch.Argument(1) Object data, @Patch.Argument(2) long cap, @Patch.Local("r") Boolean r) {
            try { r = VpModelCache.onArtPut(model, data, cap); } catch (Throwable t) { VpModelCache.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) boolean ret, @Patch.Local("r") Boolean r) {
            if (r != null) ret = r.booleanValue();
        }
    }

    @Patch(className = "viewpoint.render.PackArt", methodName = "free")
    public static class PackArtFree {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object model) {
            try { return VpModelCache.onArtFree(model); } catch (Throwable t) { VpModelCache.gate.fail(t); return false; }
        }
    }

    /** FloorSlices.make (floorBc): eligible arrays are allocated as BC3 blocks instead of RGBA8. */
    @Patch(className = "viewpoint.render.FloorSlices", methodName = "make")
    public static class FloorMake {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object s, @Patch.Local("r") Integer r) {
            try { r = VpFloorBc.onMake(s); } catch (Throwable t) { VpFloorBc.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.This Object s, @net.bytebuddy.asm.Advice.Return(readOnly = false) int ret, @Patch.Local("r") Integer r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = "viewpoint.render.FloorSlices", methodName = "sliceBytes")
    public static class FloorBytes {
        @Patch.OnExit
        public static void exit(@Patch.This Object s, @net.bytebuddy.asm.Advice.Return(readOnly = false) long ret) {
            try { ret = VpFloorBc.onSliceBytes(s, ret); } catch (Throwable t) { VpFloorBc.gate.fail(t); }
        }
    }

    /** FloorBaker.copy (floorBc): the bake's mips are BC3-encoded on the GPU into layer index % 32. */
    @Patch(className = "viewpoint.render.FloorBaker", methodName = "copy")
    @Uses({"modViewpoint", "glCounters"})
    public static class FloorCopy {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int srcTex, @Patch.Argument(1) int arrayTex, @Patch.Argument(2) Object slices, @Patch.Argument(3) int index) {
            try { return VpFloorBc.onCopy(srcTex, arrayTex, slices, index); } catch (Throwable t) { VpFloorBc.gate.fail(t); return false; }
        }
    }

    /** Cached flag for advice inlined into Viewpoint's TableReads.ours (single volatile load on every rawget). */
    public static volatile boolean luajitTableYield;

    /**
     * When pz-luajit is active, Viewpoint's TableReads.rawget intercepts KahluaTableImpl.rawget and replaces
     * pz-luajit's single-C-call rawGetWithMetatable with Java delegate.get + containsKey + recursive metatable.rawget
     * (measured 7.95%-9.80% of MainThread in CMP-mod-pzb-lj / CMP2-mod-pzb-lj). Returning false from TableReads.ours
     * (by skipping its boolean body) lets pz-luajit's native C-side metatable walk run directly.
     */
    @Patch(className = "viewpoint.game.TableReads", methodName = "ours")
    @Uses({"modViewpoint", "luajitCoord"})
    public static class TableReadsYieldToLuajit {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            return VpPatches.luajitTableYield;
        }
    }
}
