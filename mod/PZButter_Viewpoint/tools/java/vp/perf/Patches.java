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
            try { VpQuality.frame(); } catch (Throwable t) { VpQuality.gate.off("cannot start or run: " + t); }
            try { Ladders.frame(); } catch (Throwable t) { Ladders.gate.fail(t); }
            try { PoolCaps.onTick(); } catch (Throwable t) { PoolCaps.gate.fail(t); }
            try { DynRes.frame(); } catch (Throwable t) { DynRes.gate.fail(t); }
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
            if (!CardGate.gate.on) {
                try { LightSplit.count(self); } catch (Throwable t) { LightSplit.gate.off("card counter: " + t); }
                return false;
            }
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
            FboRelease.reset();
            try { PoolCaps.reset(); } catch (Throwable t) { PoolCaps.gate.fail(t); }
            try { DynRes.reset(); } catch (Throwable t) { DynRes.gate.fail(t); }
            try { return KeepChunks.skipClear(); } catch (Throwable t) { KeepChunks.gate.fail(t); return false; }
        }
    }

    /** FboRelease (held): idle 2D chunk framebuffers freed after a VRAM-tier wait, or under pressure. */
    @Patch(className = "viewpoint.game.IsoChunkTextures", methodName = "update")
    public static class FboReleaseUpdate {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) boolean in3d, @Patch.Return(readOnly = false) int ret) {
            ret = FboRelease.onUpdate(in3d, ret);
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

    /** VpQuality (held): Viewpoint's save must write the player's values. */
    @Patch(className = "viewpoint.platform.LiveSettings", methodName = "save")
    public static class SettingsSave {
        @Patch.OnEnter
        public static void enter() { try { Swap.restoreAll(); } catch (Throwable t) { } try { VpQuality.beforeSave(); } catch (Throwable t) { VpQuality.gate.fail(t); } try { Ladders.assistBeforeSave(); } catch (Throwable t) { Ladders.assistGate.fail(t); } }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { try { VpQuality.afterSave(); } catch (Throwable t) { VpQuality.gate.fail(t); } try { Ladders.assistAfterSave(); } catch (Throwable t) { Ladders.assistGate.fail(t); } }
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

    /** LightSplit (held): the seven snapshot calls of Viewpoint's lights part. */
    @Patch(className = "viewpoint.light.Lights", methodName = "snapshot")
    public static class LampsSnapshot {
        @Patch.OnEnter
        public static void enter() { try { LightSplit.begin(0); } catch (Throwable t) { LightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { LightSplit.end(0); } catch (Throwable t) { LightSplit.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.light.FloorPlans", methodName = "snapshot")
    public static class FloorPlansSnapshot {
        @Patch.OnEnter
        public static void enter() { try { LightSplit.begin(1); } catch (Throwable t) { LightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { LightSplit.end(1); } catch (Throwable t) { LightSplit.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.light.Torches", methodName = "snapshot")
    public static class TorchesSnapshot {
        @Patch.OnEnter
        public static void enter() { try { LightSplit.begin(2); } catch (Throwable t) { LightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { LightSplit.end(2); } catch (Throwable t) { LightSplit.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.light.Headlights", methodName = "snapshot")
    public static class HeadlightsSnapshot {
        @Patch.OnEnter
        public static void enter() { try { LightSplit.begin(3); } catch (Throwable t) { LightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { LightSplit.end(3); } catch (Throwable t) { LightSplit.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.world.Flames", methodName = "snapshot")
    public static class FlamesSnapshot {
        @Patch.OnEnter
        public static void enter() { try { LightSplit.begin(4); } catch (Throwable t) { LightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { LightSplit.end(4); } catch (Throwable t) { LightSplit.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.world.Blood", methodName = "snapshot")
    public static class BloodSnapshot {
        @Patch.OnEnter
        public static void enter() { try { LightSplit.begin(5); } catch (Throwable t) { LightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { LightSplit.end(5); } catch (Throwable t) { LightSplit.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.light.Daylight", methodName = "snapshot")
    public static class DaylightSnapshot {
        @Patch.OnEnter
        public static void enter() { try { LightSplit.begin(6); } catch (Throwable t) { LightSplit.gate.fail(t); } }

        @Patch.OnExit
        public static void exit() { try { LightSplit.end(6); } catch (Throwable t) { LightSplit.gate.fail(t); } }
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

    /** Pacing (held): a main-thread tick mark from the chunk cache, and Viewpoint's build budget rescaled. */
    @Patch(className = "viewpoint.world.ChunkCache", methodName = "keep")
    public static class CacheKeepEnter {
        @Patch.OnEnter
        public static void enter() { try { Pacing.onCacheEnter(); } catch (Throwable t) { Pacing.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.world.ChunkCache", methodName = "update")
    public static class CacheUpdateEnter {
        @Patch.OnEnter
        public static void enter() { try { Pacing.onCacheEnter(); } catch (Throwable t) { Pacing.gate.fail(t); } }
    }

    @Patch(className = "viewpoint.world.ChunkBuilds", methodName = "buildBudget")
    public static class BuildBudget {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) int arg0, @Patch.Argument(1) boolean arg1,
                                @Patch.Return(readOnly = false) long ret) {
            ret = Pacing.onBuildBudget(arg0, arg1, ret);
        }
    }

    /** Pacing (held): the far-world budget shrinks while the frame is hot, restored on exit. */
    @Patch(className = "viewpoint.far.FarWorld", methodName = "update")
    public static class FarBudget {
        @Patch.OnEnter
        public static void enter() { try { Pacing.onFarEnter(); } catch (Throwable t) { Pacing.gate.fail(t); } }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { try { Pacing.onFarExit(); } catch (Throwable t) { Pacing.gate.fail(t); } }
    }

    /** Outlines (held): far outline alphas are negated through the pass and restored exactly on exit. */
    @Patch(className = "viewpoint.render.ModelPass", methodName = "outlines")
    public static class OutlinePrune {
        @Patch.OnEnter
        public static void enter(@Patch.This Object pass, @Patch.Argument(0) Object fc) {
            try { Outlines.onOutlines(pass, fc); } catch (Throwable t) { Outlines.pruneGate.fail(t); }
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { try { Outlines.afterOutlines(); } catch (Throwable t) { Outlines.pruneGate.fail(t); } }
    }

    /** Outlines (held): a silhouette group whose every candidate lies outside the frustum draws nothing. */
    @Patch(className = "viewpoint.render.ModelPass", methodName = "silhouettes")
    public static class SilhouetteSkip {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object fc, @Patch.Argument(1) Object draws,
                                    @Patch.Argument(2) int first, @Patch.Argument(3) int end) {
            try { return Outlines.skipSilhouettes(fc, draws, first, end); } catch (Throwable t) { Outlines.silhouetteGate.fail(t); return false; }
        }
    }

    /** Outlines (held): the outline target renders at half size on the two weakest GPU tiers. */
    @Patch(className = "viewpoint.render.TargetOutline", methodName = "ensure")
    public static class OutlineHalf {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(value = 0, readOnly = false) int w,
                                 @Patch.Argument(value = 1, readOnly = false) int h) {
            try { int[] r = Outlines.onEnsure(w, h); if (r != null) { w = r[0]; h = r[1]; } }
            catch (Throwable t) { Outlines.halfGate.fail(t); }
        }
    }

    /** PackChoice (held): the Low-preset model ring guard. */
    @Patch(className = "viewpoint.packs.ModelPacks", methodName = "ring")
    public static class RingGuard {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret) {
            ret = PackChoice.onRing(ret);
        }
    }

    /** PackChoice (held): pack gathering skips while vanilla mode draws no 3D models. */
    @Patch(className = "viewpoint.world.PackGather", methodName = "object")
    public static class PackObject {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return PackChoice.skipGather(); } catch (Throwable t) { PackChoice.ringGate.fail(t); return false; }
        }
    }

    @Patch(className = "viewpoint.world.PackGather", methodName = "part")
    public static class PackPart {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return PackChoice.skipGather(); } catch (Throwable t) { PackChoice.ringGate.fail(t); return false; }
        }
    }

    /** PackChoice (held): a pack the player disabled is never put. */
    @Patch(className = "viewpoint.packs.ModelPacks", methodName = "put")
    public static class PackPut {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object pack) {
            try { return PackChoice.skipPut(pack); } catch (Throwable t) { PackChoice.toggleGate.fail(t); return false; }
        }
    }

    /** PackChoice (held): after a rebind, disabled mods' models retire and the key list is logged. */
    @Patch(className = "viewpoint.packs.ModelPacks", methodName = "rebind")
    public static class RebindExit {
        @Patch.OnExit
        public static void exit() { try { PackChoice.afterRebind(); } catch (Throwable t) { PackChoice.toggleGate.fail(t); } }
    }

    /** G10 ddsArt: BC7 beside the .png names, decoded before Viewpoint's reader sees it. */
    @Patch(className = "viewpoint.packs.ArtReader", methodName = "read")
    public static class ArtRead {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.io.File f, @Patch.Local("r") Object r) {
            try { r = Dds.onArt(f); } catch (Throwable t) { Dds.gate.fail(t); r = null; }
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
            try { r = Dds.onImage(f); } catch (Throwable t) { Dds.gate.fail(t); r = null; }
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
            try { r = Dds.onSize(f); } catch (Throwable t) { Dds.gate.fail(t); r = null; }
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
            try { PackPump.onFrame(); } catch (Throwable t) { PackPump.gate.fail(t); }
            try { ModelCache.tick(System.currentTimeMillis()); } catch (Throwable t) { ModelCache.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.PackModels", methodName = "upload")
    public static class PackUploadEnter {
        @Patch.OnEnter
        public static void enter() {
            try { PackPump.onUploadEnter(); } catch (Throwable t) { PackPump.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.PackModels", methodName = "upload")
    public static class PackUploadExit {
        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            try { PackPump.onUploadExit(); } catch (Throwable t) { PackPump.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.PackData", methodName = "bytes")
    public static class PackBytesExit {
        @Patch.OnExit
        public static void exit(@Patch.This Object data, @net.bytebuddy.asm.Advice.Return(readOnly = false, typing = net.bytebuddy.implementation.bytecode.assign.Assigner.Typing.DYNAMIC) long ret) {
            try { ret = PackPump.onBytes(data, ret); } catch (Throwable t) { PackPump.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.PackModels", methodName = "ceiling")
    public static class PackCeilingExit {
        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) long ret) {
            try { ret = PackPump.onCeiling(ret); } catch (Throwable t) { PackPump.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.platform.Shaders", methodName = "read")
    public static class ShadersRead {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) String path, @net.bytebuddy.asm.Advice.Return(readOnly = false) String ret) {
            try { ret = ShellPack.noteVert(path, ret); } catch (Throwable t) { ShellPack.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.IrisLibrary", methodName = "piece")
    public static class IrisPiece {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) String name, @net.bytebuddy.asm.Advice.Return(readOnly = false) String ret) {
            try { ret = ShellPack.noteIris(name, ret); } catch (Throwable t) { ShellPack.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.ShellArena", methodName = "pack")
    public static class ShellPackPack {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.nio.FloatBuffer src, @Patch.Local("r") java.nio.ByteBuffer r) {
            try { r = ShellPack.onPack(src); } catch (Throwable t) { ShellPack.gate.fail(t); r = null; }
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
            try { r = ShellPack.onUpload(data, vertices); } catch (Throwable t) { ShellPack.gate.fail(t); r = null; }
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
            try { ret = ShellPack.onPageBytes(ret); } catch (Throwable t) { ShellPack.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.ShellArena", methodName = "pointAttributes")
    public static class ShellPointAttrs {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) int vao, @Patch.Argument(1) int vbo) {
            try { ShellPack.onPointAttrs(vao, vbo); } catch (Throwable t) { ShellPack.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.FarGpu$Shell", methodName = "bytes")
    public static class ShellFarBytes {
        @Patch.OnExit
        public static void exit(@Patch.This Object shell, @net.bytebuddy.asm.Advice.Return(readOnly = false) long ret) {
            try { ret = ShellPack.onShellBytes(shell, ret); } catch (Throwable t) { ShellPack.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.KeptShell", methodName = "cells")
    public static class KeptCells {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object shell, @Patch.Local("r") int[] r) {
            try { r = ShellPack.onKeptCells(shell); } catch (Throwable t) { ShellPack.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) int[] ret, @Patch.Local("r") int[] r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = "viewpoint.render.KeptShell", methodName = "bytes")
    public static class KeptBytes {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object shell, @Patch.Argument(1) int[] cells, @net.bytebuddy.asm.Advice.Return(readOnly = false) long ret) {
            try { ret = ShellPack.onKeptBytes(shell, cells, ret); } catch (Throwable t) { ShellPack.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.KeptShell", methodName = "read")
    public static class KeptRead {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.nio.ByteBuffer bb, @Patch.Argument(1) java.util.function.IntFunction pageFn,
                                    @Patch.Argument(2) java.util.function.IntUnaryOperator cellFn, @Patch.Local("r") Object r) {
            try { r = ShellPack.onKeptRead(bb, pageFn, cellFn); } catch (Throwable t) { ShellPack.gate.fail(t); r = null; }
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
            try { ret = ShellPack.onCacheKey(ret); } catch (Throwable t) { ShellPack.gate.fail(t); }
        }
    }

    /** WallArray.most (wallGrowth): mostLayers raised to the wall cap's layer count. */
    @Patch(className = "viewpoint.render.WallArray", methodName = "most")
    public static class MostExit {
        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) int ret) {
            try { ret = PoolCaps.onMost(ret); } catch (Throwable t) { PoolCaps.wallGate.fail(t); }
        }
    }

    /** TargetFit.fit (dynamicRes): the scale value swaps to min(user, controller pct) while fit runs. */
    @Patch(className = "viewpoint.render.TargetFit", methodName = "fit")
    public static class FitEnter {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object fc, @Patch.Argument(2) Object frameEnd) {
            try { DynRes.onFitEnter(fc, frameEnd); } catch (Throwable t) { DynRes.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.TargetFit", methodName = "fit")
    public static class FitExit {
        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            try { DynRes.onFitExit(); } catch (Throwable t) { DynRes.gate.fail(t); }
        }
    }

    @Patch(className = "viewpoint.render.PackDraws", methodName = "multiDraw")
    public static class GpuCullDispatch {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object program, @Patch.Argument(1) long runOffset, @Patch.Argument(2) long cmdOffset) {
            try { GpuCull.onMultiDraw(program, runOffset, cmdOffset); } catch (Throwable t) { GpuCull.gate.fail(t); }
        }
    }

    /** PackLoads.load (modelCache): a cache or staging hit returns a placeholder PackData without parsing. */
    @Patch(className = "viewpoint.packs.PackLoads", methodName = "load")
    public static class PackLoadsLoad {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.io.File obj, @Patch.Argument(1) Path root, @Patch.Local("r") Object r) {
            try { r = ModelCache.onLoadEnter(obj, root); } catch (Throwable t) { ModelCache.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) java.io.File obj, @Patch.Argument(1) Path root,
                                @net.bytebuddy.asm.Advice.Return(readOnly = false, typing = net.bytebuddy.implementation.bytecode.assign.Assigner.Typing.DYNAMIC) Object ret,
                                @Patch.Local("r") Object r) {
            try {
                if (r == null) ret = ModelCache.onLoadExit(obj, root, ret);
            } catch (Throwable t) { ModelCache.gate.fail(t); }
        }
    }

    /** PackArena.put (modelCache): ucache models place all three LODs as one block; the stock put is replaced. */
    @Patch(className = "viewpoint.render.PackArena", methodName = "put")
    public static class PackArenaPut {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object model, @Patch.Argument(1) Object data, @Patch.Argument(2) long cap, @Patch.Local("r") Boolean r) {
            try { r = ModelCache.onArenaPut(model, data, cap); } catch (Throwable t) { ModelCache.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) boolean ret, @Patch.Local("r") Boolean r) {
            if (r != null) ret = Boolean.TRUE.equals(r);
        }
    }

    @Patch(className = "viewpoint.render.PackArena", methodName = "free")
    public static class PackArenaFree {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object model) {
            try { return ModelCache.onArenaFree(model); } catch (Throwable t) { ModelCache.gate.fail(t); return false; }
        }
    }

    /** PackArt.put (modelCache): ucache art uploads through our compressed/raw page path. */
    @Patch(className = "viewpoint.render.PackArt", methodName = "put")
    public static class PackArtPut {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object model, @Patch.Argument(1) Object data, @Patch.Argument(2) long cap, @Patch.Local("r") Boolean r) {
            try { r = ModelCache.onArtPut(model, data, cap); } catch (Throwable t) { ModelCache.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@net.bytebuddy.asm.Advice.Return(readOnly = false) boolean ret, @Patch.Local("r") Boolean r) {
            if (r != null) ret = Boolean.TRUE.equals(r);
        }
    }

    @Patch(className = "viewpoint.render.PackArt", methodName = "free")
    public static class PackArtFree {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object model) {
            try { return ModelCache.onArtFree(model); } catch (Throwable t) { ModelCache.gate.fail(t); return false; }
        }
    }

    /** FloorSlices.make (floorBc): eligible arrays are allocated as BC3 blocks instead of RGBA8. */
    @Patch(className = "viewpoint.render.FloorSlices", methodName = "make")
    public static class FloorMake {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object s, @Patch.Local("r") Integer r) {
            try { r = FloorBc.onMake(s); } catch (Throwable t) { FloorBc.gate.fail(t); r = null; }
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
            try { ret = FloorBc.onSliceBytes(s, ret); } catch (Throwable t) { FloorBc.gate.fail(t); }
        }
    }

    /** FloorBaker.copy (floorBc): the bake's mips are BC3-encoded on the GPU into layer index % 32. */
    @Patch(className = "viewpoint.render.FloorBaker", methodName = "copy")
    public static class FloorCopy {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int arrayTex, @Patch.Argument(1) int srcTex, @Patch.Argument(2) Object slices, @Patch.Argument(3) int index) {
            try { return FloorBc.onCopy(arrayTex, srcTex, slices, index); } catch (Throwable t) { FloorBc.gate.fail(t); return false; }
        }
    }
}
