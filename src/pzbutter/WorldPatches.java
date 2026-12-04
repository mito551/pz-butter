package pzbutter;

import java.util.ArrayList;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkLevel;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * World hooks (Plan 5a), one holder per game method; each advice is one call to a public static method here
 * (advice is inlined into the game class, so it may only reach public members).
 */
@On(Threads.Kind.ANY)
public final class WorldPatches {
    private WorldPatches() {}

    static final Guard occlusionGuard = new Guard("occlusionSkipLightingOnly");
    static final Guard infoGuard = new Guard("lightInfoOncePerFrame");
    static final Guard switchGuard = new Guard("lightSwitchCheckFrames");
    static final Guard fpsGuard = new Guard("lightingFps");
    static final Guard gridGuard = new Guard("gridStackInterval");
    static final Guard roofGuard = new Guard("roofHideDebounceFrames");
    static final Guard cutawayGuard = new Guard("cutawayVisit");
    static final Guard fastGuard = new Guard("cutawayFast");
    static final Guard splashGuard = new Guard("rainSplashesFast");
    static final Guard maskGuard = new Guard("weatherMaskIdleSkip");
    public static final Guard doorGuard = new Guard("doorToggleNpeGuard");

    /**
     * FBORenderCell.hasAnyDirtyChunkTextures entry: the answer when occlusionSkipLightingOnly or (with bakeScheduler)
     * occlusionGrantedOnly is on, null runs stock. The two compose: lighting-only dirt ignored, held pairs ignored, either, both.
     */
    public static Boolean onDirtyEnter(Object cell, int p) {
        boolean lighting = occlusionGuard.on;
        boolean granted = ChunkPatches.holdGuard.on && BakeHold.occlusionGranted && FrameClock.on;
        if (!lighting && !granted) return null;
        try { return LightChecks.anyDirty(cell, p, lighting ? LightChecks.NON_LIGHT : -1L, granted); }
        catch (Throwable t) {
            if (lighting) occlusionGuard.fail(t);
            if (granted) ChunkPatches.holdGuard.fail(t);
            return null;
        }
    }

    /** JNILighting.updateFBORenderChunk exit: stamps a clean square with the current lighting counter. */
    @Guarded(value = "infoGuard", check = true)
    public static void onLightInfoExit(Object jni) {
        LightChecks.lightInfoStamp(jni);
    }

    /** IsoLightSwitch.hasElectricityAround entry: a fresh stored answer, or null (stock runs). */
    public static Boolean onSwitchEnter(Object sw) {
        if (!switchGuard.on || !FrameClock.on) return null;
        try { return LightChecks.switchMemo(sw, FrameClock.frameNo, LightChecks.switchTtl); }
        catch (Throwable t) { switchGuard.fail(t); return null; }
    }

    /** IsoLightSwitch.hasElectricityAround exit on a miss: stores the answer the stock body computed. */
    public static void onSwitchExit(Object sw, boolean answer) {
        if (!switchGuard.on || !FrameClock.on) return;
        try { LightChecks.switchStore(sw, FrameClock.frameNo, answer); }
        catch (Throwable t) { switchGuard.fail(t); }
    }

    /** IngameState.enter exit: applies lightingFps once. */
    @Guarded(value = "fpsGuard", check = true)
    public static void onIngameEnter() {
        LightChecks.applyLightingFps();
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "hasAnyDirtyChunkTextures")
    @Uses({"occlusionSkipLightingOnly", "occlusionGrantedOnly", "bakeScheduler"})
    public static class DirtyChunks {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) int p, @Patch.Local("v") Object v) {
            v = onDirtyEnter(self, p);
            return v != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.Local("v") Object v) {
            if (v != null) ret = (Boolean) v;
        }
    }

    /** CalculatePointsOfInterest entry: true skips it, and the two scans after it. */
    @Guarded(value = "gridGuard", orElse = "false")
    public static boolean onPointsEnter() {
        if (gridGuard.on && FrameClock.on) return GridGate.decide(FrameClock.frameNo);
        GridGate.runAll();
        return false;
        // the guard is then off, so the other two run too
    }

    /** CalculateBuildingsToCollapse and checkHiddenBuildingLevels entry: Boolean.FALSE (nothing changed) skips; null runs stock. */
    public static Boolean onGridEnter() {
        if (!gridGuard.on || !FrameClock.on) return null;
        try { return GridGate.skipped(zombie.iso.IsoCamera.frameState.playerIndex) ? Boolean.FALSE : null; }
        catch (Throwable t) { gridGuard.fail(t); return null; }
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCutaways", methodName = "CalculatePointsOfInterest")
    @Uses({"gridStackInterval"})
    public static class PointsOfInterest {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return onPointsEnter(); }
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCutaways", methodName = "checkHiddenBuildingLevels")
    @Uses({"gridStackInterval"})
    public static class HiddenLevels {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Local("v") Object v) {
            v = onGridEnter();
            return v != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.Local("v") Object v) {
            if (v != null) ret = (Boolean) v;
        }
    }

    /** CalculateBuildingsToCollapse exit after a real scan: the cell's roof flag takes the debounced value. */
    public static void onGridScanExit(Object cutaways) {
        if (!roofGuard.on && !gridGuard.on || !FrameClock.on) return;
        try { GridGate.scanned(cutaways, FrameClock.frameNo); }
        catch (Throwable t) { roofGuard.fail(t); }
    }

    /** CalculateBuildingsToCollapse skipped: the cell's roof flag goes back to this player's held value. */
    @Guarded(value = "gridGuard", check = true)
    public static void onGridScanSkipped(Object cutaways) {
        GridGate.skippedScan(cutaways);
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCutaways", methodName = "CalculateBuildingsToCollapse")
    @Uses({"gridStackInterval", "roofHideDebounceFrames", "roofHideSpatial"})
    public static class BuildingsInFront {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Local("v") Object v) {
            v = onGridEnter();
            return v != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Return(readOnly = false) boolean ret, @Patch.Local("v") Object v) {
            if (v != null) { ret = (Boolean) v; onGridScanSkipped(self); }   // skipped scan: the debounce stays as it is
            else onGridScanExit(self);
        }
    }

    @Patch(className = "zombie.iso.LightingJNI$JNILighting", methodName = "updateFBORenderChunk")
    @Uses({"lightInfoOncePerFrame"})
    public static class LightInfoStamp {
        @Patch.OnExit
        public static void exit(@Patch.This Object self) { onLightInfoExit(self); }
    }

    /**
     * doorToggleNpeGuard (SPEC 1126): IsoDoor.ToggleDoorActual ends with a music-intensity call on
     * player.isLocalPlayer(); when a zombie opens a door player is null and ThumpState logs the NPE after the door
     * is already toggled and synced. Only that NPE is dropped; a woven local name spells the message differently,
     * so the text is matched without it.
     */
    public static boolean isToggleNpe(Throwable t) {
        if (!(t instanceof NullPointerException)) return false;
        String m = String.valueOf(t.getMessage());
        return m.contains("isLocalPlayer()") && m.contains("because") && m.contains("is null");
    }

    @Guarded("doorGuard")
    static void initDoorNpe() {
        doorGuard.arm();
    }

    /** ShaderUnit.preProcessShaderFile exit: the file's text, includes already inlined, goes through ShaderEdits (early-Z for puddles and fog). */
    @Patch(className = "zombie.core.opengl.ShaderUnit", methodName = "preProcessShaderFile")
    @Uses({"puddleEarlyZ", "fogEarlyZ"})
    public static class ShaderSource {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) String fileName, @Patch.Return(readOnly = false) String ret) {
            ret = ShaderEdits.edit(fileName, ret);
        }
    }

    @Patch(className = "zombie.iso.objects.IsoDoor", methodName = "ToggleDoorActual")
    @Uses({"doorToggleNpeGuard"})
    public static class DoorNpe {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = NullPointerException.class)
        public static void exit(@Patch.Thrown(readOnly = false) Throwable thrown) {
            if (!doorGuard.on) return;
            if (isToggleNpe(thrown)) thrown = null;   // writable binding: dropping it suppresses
        }
    }

    @Patch(className = "zombie.iso.objects.IsoLightSwitch", methodName = "hasElectricityAround")
    @Uses({"lightSwitchCheckFrames"})
    public static class SwitchPower {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Local("v") Object v) {
            v = onSwitchEnter(self);
            return v != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Return(readOnly = false) boolean ret, @Patch.Local("v") Object v) {
            if (v != null) ret = (Boolean) v;
            else onSwitchExit(self, ret);
        }
    }

    /** FBORenderCutaways.doCutawayVisitSquares(int, ArrayList) entry: true when the rewrite ran (stock skipped); false runs stock. */
    public static boolean onCutawayEnter(Object cutaways, int p, ArrayList<?> chunks) {
        if (!cutawayGuard.on) return false;
        try { return Cutaways.visit(cutaways, p, chunks); }
        catch (Throwable t) { cutawayGuard.fail(t); return false; }
    }

    /** Public overload only: the private (IsoGridSquare, long, ArrayList) overload fails the int/ArrayList argument filter. */
    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCutaways", methodName = "doCutawayVisitSquares")
    @Uses({"cutawayInvalidateChanged", "cutawayVisitPrefilter", "cutawayRadius"})
    public static class CutawayVisit {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) int p, @Patch.Argument(1) ArrayList<?> chunks) {
            return onCutawayEnter(self, p, chunks);
        }
    }

    /** ChunkLevelData.calculateOccludingSquares entry: stock's answer when a current stored mask was replayed (stock skipped); null runs stock. */
    @Guarded(value = "fastGuard", orElse = "null", check = true)
    public static Boolean onOccludingEnter(Object level, int p, int gx1, int gy1, int gx2, int gy2, int[] grid) {
        return Cutaways.occludingEnter(level, p, gx1, gy1, gx2, gy2, grid);
    }

    /** calculateOccludingSquares exit after a stock compute: marks the stored mask current for its box. */
    @Guarded(value = "fastGuard", check = true)
    public static void onOccludingExit(Object level, int p) {
        Cutaways.occludingExit(level, p);
    }

    /** prepareChunkForUpdating exit: the chunk's stored masks for player p are stale. */
    public static void onChunkPrepared(int p, IsoChunk chunk) {
        if (!fastGuard.on || chunk == null) return;
        try { Cutaways.markChunkStale(p, chunk); }
        catch (Throwable t) { fastGuard.fail(t); }
    }

    /** ChunkLevelData.calculateOccludingSquares: a replayed mask skips stock (returns false); a stock compute marks its box. */
    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCutaways$ChunkLevelData", methodName = "calculateOccludingSquares")
    @Uses({"cutawayFast"})
    public static class OccluderReplay {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) int p, @Patch.Argument(1) int gx1,
                                    @Patch.Argument(2) int gy1, @Patch.Argument(3) int gx2, @Patch.Argument(4) int gy2,
                                    @Patch.Argument(5) int[] grid, @Patch.Local("v") Object v) {
            v = onOccludingEnter(self, p, gx1, gy1, gx2, gy2, grid);
            return v != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Argument(0) int p, @Patch.Return(readOnly = false) boolean ret,
                                @Patch.Local("v") Object v) {
            if (v != null) ret = (Boolean) v;   // replayed: whether the field changed
            else onOccludingExit(self, p);
        }
    }

    /**
     * FBORenderCell.prepareChunkForUpdating: a pair the bake-hold planner holds this frame is not prepared (enter skips
     * the body); a prepared chunk's stored masks are stale for that player (exit, only when the body ran).
     */
    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "prepareChunkForUpdating")
    @Uses({"cutawayFast", "bakeScheduler"})
    public static class ChunkPrepared {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int p, @Patch.Argument(1) IsoChunk chunk, @Patch.Argument(2) int level,
                                    @Patch.Local("s") Object s) {
            s = ChunkPatches.onPrepareEnter(p, chunk, level) ? Boolean.TRUE : null;
            return s != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) int p, @Patch.Argument(1) IsoChunk chunk, @Patch.Local("s") Object s) {
            if (s == null) onChunkPrepared(p, chunk);
        }
    }

    @Patch(className = "zombie.gameStates.IngameState", methodName = "enter")
    @Uses({"lightingFps"})
    public static class IngameEnter {
        @Patch.OnExit
        public static void exit() { onIngameEnter(); }
    }

    /** IsoChunkLevel.updateRainSplashes entry: true when the rewrite ran (stock skipped); false runs stock. */
    @Guarded(value = "splashGuard", orElse = "false", check = true)
    public static boolean onSplashEnter(IsoChunkLevel level) {
        Weather.splashes(level); return true;
    }

    /** WeatherFxMask.renderFxMask entry: true when no weather is active (stock skipped); false runs stock. */
    @Guarded(value = "maskGuard", orElse = "false", check = true)
    public static boolean onMaskEnter() {
        return Weather.maskSkip();
    }

    @Patch(className = "zombie.iso.IsoChunkLevel", methodName = "updateRainSplashes")
    @Uses({"rainSplashesFast"})
    public static class RainSplashes {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This IsoChunkLevel self) { return onSplashEnter(self); }
    }

    // weatherFxAuto (Plan 38 T28): one decision a second while weather effects draw; the viewport fix after each effects frame start
    @Patch(className = "zombie.iso.weather.fx.WeatherFxMask", methodName = "drawFxLayered")
    @Uses({"weatherFxAuto"})
    public static class WeatherFxTick {
        @Patch.OnEnter
        public static void enter() { WeatherFxScale.tick(); }
    }

    @Patch(className = "zombie.core.Core", methodName = "DoStartFrameStuffSmartTextureFx")
    @Uses({"weatherFxAuto"})
    @On(Threads.Kind.RENDER)
    public static class WeatherFxViewport {
        @Patch.OnExit
        public static void exit() { WeatherFxScale.viewport(); }
    }

    @Patch(className = "zombie.iso.weather.fx.WeatherFxMask", methodName = "renderFxMask")
    @Uses({"weatherMaskIdleSkip"})
    public static class WeatherMask {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return onMaskEnter(); }
    }

    // Plan 26 (rainTiles)

    static final Guard rainGuard = RainTiles.guard;

    /** ParticleRectangle.render entry: true skips stock's cell loop (the particles were packed once). */
    @Guarded(value = "rainGuard", orElse = "false", check = true)
    public static boolean onRainRect(zombie.iso.weather.fx.ParticleRectangle self) {
        return RainTiles.pack(self);
    }

    /** WeatherParticleDrawer.startFrame entry: a new frame drops a grid nobody used. */
    @Guarded(value = "rainGuard", check = true)
    public static void onRainStart(Object self) {
        RainTiles.startFrame(self);
    }

    /** WeatherParticleDrawer.render entry (render thread): expand the packed template. */
    @Guarded(value = "rainGuard", check = true)
    public static void onRainDraw(Object self) {
        if (RainInstanced.guard.on) {
            var c = RainTiles.take(self);
            if (c != null && RainInstanced.prepare(self, c)) return;
            if (c != null) RainTiles.cells.put(self, c);   // stage 1 expands its copies as before
        }
        RainTiles.draw(self);
    }

    /** WeatherParticleDrawer.render exit (render thread): the instanced draw. */
    @Guarded(value = "RainInstanced.guard", check = true)
    public static void onRainDrawEnd(Object self) {
        RainInstanced.draw(self);
    }

    @Patch(className = "zombie.iso.weather.fx.ParticleRectangle", methodName = "render")
    @Uses({"rainTiles"})
    public static class RainRect {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This zombie.iso.weather.fx.ParticleRectangle self) { return onRainRect(self); }
    }

    @Patch(className = "zombie.iso.weather.fx.WeatherParticleDrawer", methodName = "startFrame")
    @Uses({"rainTiles"})
    public static class RainStart {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { onRainStart(self); }
    }

    @Patch(className = "zombie.iso.weather.fx.WeatherParticleDrawer", methodName = "render")
    @Uses({"rainTiles", "rainTilesInstanced"})
    public static class RainDraw {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { onRainDraw(self); }
        @Patch.OnExit
        public static void exit(@Patch.This Object self) { onRainDrawEnd(self); }
    }
}
