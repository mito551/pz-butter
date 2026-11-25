package vp.perf;

import me.zed_0xff.zombie_buddy.Patch;

import java.nio.file.Path;

/** One holder per Viewpoint item. PackPath.real(Path) answered from Memo. Every advice body is swallowed on failure: it never reaches Viewpoint's code. */
public final class Patches {
    private Patches() {}

    @Patch(className = "viewpoint.platform.PackPath", methodName = "real")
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

    /** LuaGate: timing of Lua handler calls only while the overlay asks. */
    @Patch(className = "viewpoint.game.LuaTimes", methodName = "calling")
    public static class LuaCalling {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return LuaGate.skip(); } catch (Throwable t) { LuaGate.gate.fail(t); return false; }
        }
    }

    @Patch(className = "viewpoint.game.LuaTimes", methodName = "called")
    public static class LuaCalled {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return LuaGate.skip(); } catch (Throwable t) { LuaGate.gate.fail(t); return false; }
        }
    }

    @Patch(className = "viewpoint.game.LuaTimes", methodName = "frame")
    public static class LuaFrame {
        @Patch.OnEnter
        public static void enter() {
            try { LuaGate.frame(); } catch (Throwable t) { LuaGate.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.game.LuaTimes", methodName = "line")
    public static class LuaLine {
        @Patch.OnEnter
        public static void enter() {
            try { LuaGate.asked(); } catch (Throwable t) { LuaGate.gate.fail(t); }
        }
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

    /** CardGate (held, off unless -Dpzbutter.vp.vpCards=true): the card list of a chunk leaves out bodies Viewpoint's own corpse view rejects. */
    @Patch(className = "viewpoint.world.BodyCards", methodName = "into")
    public static class CardsInto {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object scene, @Patch.Argument(1) int mesh) {
            if (!CardGate.gate.on) return false;
            try { return CardGate.into(self, scene, mesh); }
            catch (Throwable t) { CardGate.gate.off("cannot resolve or run: " + t); return false; }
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
            try { return KeepChunks.skipClear(); } catch (Throwable t) { KeepChunks.gate.fail(t); return false; }
        }
    }

    /** AnimalHold (held): setSceneCulled on an animal. */
    @Patch(className = "zombie.characters.IsoGameCharacter", methodName = "setSceneCulled")
    public static class SceneCulled {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) boolean culled) {
            try {
                return AnimalHold.enabled() && self.getClass().getName().equals("zombie.characters.animals.IsoAnimal") && AnimalHold.skip(self, culled);
            } catch (Throwable t) { AnimalHold.gate.fail(t); return false; }
        }
    }
}
