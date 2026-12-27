package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** Plan 11 world-load hooks: one holder per game method; each advice calls one public static shim here. */
@On(Threads.Kind.ANY)
public final class LoadPatches {
    private LoadPatches() {}

    /** BuildingRoomsEditor.checkBuildingAndRoomIDs entry (both overloads): true skips the walk. */
    @Guarded(value = "LoadFixes.idGuard", orElse = "false", check = true)
    public static boolean onIdCheck() {
        return LoadFixes.skipIdCheck(zombie.core.Core.debug);
    }

    /** ScreenFader.startFadeToBlack entry: true skips the pre-load fade (only inside GameLoadingState.exit). */
    @Guarded(value = "LoadFixes.noLoadFadeGuard", orElse = "false", check = true)
    public static boolean onLoadFade() {
        return LoadFixes.skipLoadFade();
    }

    @Patch(className = "zombie.iso.IsoWorld", methodName = "init")
    @Uses({"streaming", "hordePerf"})
    public static class WorldInit {
        @Patch.OnExit
        public static void exit(@Patch.This Object self) { HotSaveWarm.onWorldInit(); pzbutter.horde.HordeHooks.earlyBeasts(self); }
    }

    @Patch(className = "zombie.buildingRooms.BuildingRoomsEditor", methodName = "checkBuildingAndRoomIDs")
    @Uses({"parsers"})
    public static class CheckBuildingAndRoomIDs {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return LoadPatches.onIdCheck(); }
    }

    @Patch(className = "zombie.ui.ScreenFader", methodName = "startFadeToBlack")
    @Uses({"bootScreens"})
    public static class FadeToBlack {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return LoadPatches.onLoadFade(); }
    }

    @Patch(className = "zombie.gameStates.GameLoadingState", methodName = "enter")
    @Uses({"parsers"})
    public static class GameLoadingEnter {
        @Patch.OnEnter
        public static void enter() { try { FileKnobs.onLoadEnter(); } catch (Throwable t) { FileKnobs.guard.fail(t); } }
    }

    @Patch(className = "zombie.gameStates.GameLoadingState", methodName = "exit")
    @Uses({"bootScreens", "loadCache", "parsers", "qualityGovernor", "launch", "memory", "luaEngine", "modWatchAsync"})
    public static class GameLoadingExit {
        @Patch.OnEnter
        public static void enter() { LoadFixes.loadExitEnter(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { LoadFixes.loadExitLeave(); FileKnobs.onLoadExit(); Quality.onWorldStart(); MemoryCare.onWorldStart(); JitGovernor.onWorldStart(); ShaderReuse.printSummaryOnce(); ShaderBinaryCache.printSummaryOnce(); LuaJit.printSummaryOnce(); ScriptComments.printSummaryOnce(); ModWatch.printSummaryOnce(); TexCompress.printSummaryOnce(); OwnBody.checkLater(); }
    }

    /** demandPrio: the engine queues every texture at band 7; at the menu it becomes 9, bulk slices mark it 3. */
    @Patch(className = "zombie.fileSystem.FileTask", methodName = "setPriority")
    @Uses({"loadParallel"})
    public static class FileTaskSetPriority {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(value = 0, readOnly = false) int priority) {
            try { priority = DemandPrio.reband(priority); }
            catch (Throwable t) { DemandPrio.guard.fail(t); }
        }
    }

    /** TextureIDAssetManager.waitFileTask entry: true skips stock wait. */
    @Guarded(value = "FileKnobs.guard", orElse = "false")
    public static boolean onWaitFileTask() {
        return FileKnobs.onWaitFileTask();
    }

    @Patch(className = "zombie.core.textures.TextureIDAssetManager", methodName = "startLoading")
    @Uses({"parsers", "hordePerf"})
    public static class TextureStartLoading {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Argument(0) Object asset) {
            pzbutter.horde.HordeHooks.earlyAsk(self, asset);   // the horde early ask (one patch per method)
            try { LoaderMips.onStartLoading(asset); }
            catch (Throwable t) { LoaderMips.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.core.textures.TextureIDAssetManager", methodName = "waitFileTask")
    @Uses({"parsers"})
    public static class WaitFileTask {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return LoadPatches.onWaitFileTask(); }
    }

    @Patch(className = "zombie.core.skinnedmodel.model.Model", methodName = "CreateShader")
    @Uses({"loadCache"})
    public static class CreateShader {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) String name) {
            try { return ShaderReuse.onCreateShader(self, name); }
            catch (Throwable t) { ShaderReuse.guard.fail(t); return false; }
        }
    }

    /** Vehicle zones: true skips stock. */
    @Guarded(value = "VehicleZones.guard", orElse = "false", check = true)
    public static boolean onVehicleZones(Object self) {
        if (!(self instanceof zombie.iso.IsoMetaGrid grid)) return false;
        java.util.List<zombie.iso.zones.VehicleZone> zones = grid.vehiclesZones;
        java.util.function.BiConsumer<zombie.iso.zones.VehicleZone, zombie.iso.zones.VehicleZone> debug = null;
        // stock's debugln prints only with Core.debug and Vehicle at Debug severity (DebugLogStream.debuglnWithTraceOffset 0-3, writeWithCallerPrefixln 0-5);
        // the line's caller prefix names this holder instead of IsoMetaGrid.checkVehiclesZones (debug runs only)
        if (zombie.core.Core.debug && zombie.debug.DebugLog.isLogEnabled(zombie.debug.DebugType.Vehicle, zombie.debug.LogSeverity.Debug)) {
            debug = (removed, kept) -> zombie.debug.DebugType.Vehicle.debugln(
                "checkVehiclesZones: ERROR! Zone '" + removed.name + "':'" + removed.type + "' (" + removed.x + ", " + removed.y
                    + ") duplicate with Zone '" + kept.name + "':'" + kept.type + "' (" + kept.x + ", " + kept.y + ")");
        }
        VehicleZones.dedupe(zones,
            z -> (((long) z.x) << 32) | (z.y & 0xffffffffL),
            z -> (((long) z.h) << 32) | (z.w & 0xffffffffL),
            debug);
        return true;
    }

    @Patch(className = "zombie.iso.IsoMetaGrid", methodName = "checkVehiclesZones")
    @Uses({"loaderCpuFixes"})
    public static class CheckVehiclesZones {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            try { return LoadPatches.onVehicleZones(self); }
            catch (Throwable t) { VehicleZones.guard.fail(t); return false; }
        }
    }

    /** Inputs below this run stock: its replace loop only goes quadratic on large commented files (tileGeometry.txt: 6.4 MB, 21,523 comments, 1.2 s vs 15-45 ms). */
    static final int STRIP_MIN_CHARS = 1 << 16;

    public static String onScriptComments(String s) {
        if (!ScriptComments.guard.on || s == null) return null;
        try {
            String ahead = ScriptPrep.takeStripped(s);
            if (ahead != null) return ahead;
            // stock strips in one static StringBuilder, so it is only safe on one thread: every other thread (tileGeoPrefetch parses a mod's small
            // tileGeometry.txt next to the main thread's script load) takes the private-buffer path whatever the size (R-231: StringIndexOutOfBounds)
            if (s.length() < STRIP_MIN_CHARS && Threads.main()) return null;
            long t0 = System.nanoTime();
            String r = ScriptComments.strip(s);
            ScriptComments.count(System.nanoTime() - t0);
            return r;
        } catch (Throwable t) { ScriptComments.guard.fail(t); return null; }
    }

    /** Only tokens scriptParserParallel prepared ahead: splitting on the loading thread itself made world load 9.0 % slower (I5ab, S2, 2026-11-30). */
    public static Object onParseTokens(String s) {
        if (!ScriptComments.guard.on || s == null) return null;
        try {
            return ScriptPrep.takeTokens(s);
        } catch (Throwable t) { ScriptComments.guard.fail(t); return null; }
    }

    @Patch(className = "zombie.scripting.ScriptParser", methodName = "parseTokens")
    @Uses({"parsers"})
    public static class ParseTokens {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String s, @Patch.Local("v") Object v) {
            try {
                v = LoadPatches.onParseTokens(s);
                return v != null;
            } catch (Throwable t) { ScriptComments.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) java.util.ArrayList<String> ret, @Patch.Local("v") Object v) {
            if (v != null) ret = (java.util.ArrayList<String>) v;
        }
    }

    @Patch(className = "zombie.scripting.ScriptParser", methodName = "stripComments")
    @Uses({"parsers"})
    public static class StripComments {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String s, @Patch.Local("v") Object v) {
            try {
                v = LoadPatches.onScriptComments(s);
                return v != null;
            } catch (Throwable t) { ScriptComments.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) String ret, @Patch.Local("v") Object v) {
            if (v != null) ret = (String) v;
        }
    }

    /** DebugFileWatcher maps: take the shared lock only while modWatchAsync is on. */
    @Patch(className = "zombie.DebugFileWatcher", methodName = "registerDir")
    @Uses({"loadParallel"})
    public static class DFWRegisterDir {
        @Patch.OnEnter
        public static void enter(@Patch.Local("locked") boolean locked) { try { locked = ModWatch.lockEnter(); } catch (Throwable t) { locked = false; } }
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("locked") boolean locked) { ModWatch.lockExit(locked); }
    }

    @Patch(className = "zombie.DebugFileWatcher", methodName = "update")
    @Uses({"loadParallel"})
    public static class DFWUpdate {
        @Patch.OnEnter
        public static void enter(@Patch.Local("locked") boolean locked) { try { locked = ModWatch.lockEnter(); } catch (Throwable t) { locked = false; } }
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("locked") boolean locked) { ModWatch.lockExit(locked); }
    }

    /** addDirectoryRecurse: hand the path to the background worker when the key is on. */
    @Patch(className = "zombie.DebugFileWatcher", methodName = "addDirectoryRecurse")
    @Uses({"loadParallel"})
    public static class DFWAddDirectoryRecurse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String path) {
            try { return ModWatch.onAddDirectoryRecurse(path); }
            catch (Throwable t) { ModWatch.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.asset.FileTask_LoadPackImage", methodName = "call")
    @Uses({"parsers", "loadCache"})
    public static class FileTaskLoadPackImageCall {
        /** texCompressSkipDecode: a page whose compressed blocks are cached gets a placeholder ImageData and call() is skipped. */
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Local("stub") Object stub) {
            stub = TexDiskCache.onPackEnter(self);
            return stub != null;
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) Object ret, @Patch.This Object self, @Patch.Local("stub") Object stub) {
            if (stub != null) { ret = stub; return; }
            try { TexDiskCache.onPackDecodedKey(self, ret); }
            catch (Throwable t) { TexDiskCache.skipGuard.fail(t); }
            try { TexCompress.onPackImageExit(self, ret); }
            catch (Throwable t) { TexCompress.guard.fail(t); }
            try { TexCompress.onPackDecoded(self, ret); }
            catch (Throwable t) { TexDiskCache.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.asset.FileTask_LoadImageData", methodName = "call")
    @Uses({"parsers", "loadCache", "devTexMipsGpuCheck", "hordePerf"})
    public static class FileTaskLoadImageDataCall {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.This Object self, @Patch.Return(readOnly = false) Object ret) {
            ret = pzbutter.horde.HordeHooks.earlyMips(ret, self);   // the horde early mip step first (one patch per method)
            boolean mips = false;
            try { if (TexCompress.yields(ret, 0, TexCompress.imageName(self))) return; }
            catch (Throwable t) { TexCompress.guard.fail(t); }
            try { mips = LoaderMips.onImageExit(self, ret); }
            catch (Throwable t) { LoaderMips.guard.fail(t); }
            try { Object small = LoaderMips.shrinkLate(ret); if (small != null) ret = small; }   // before the encoder: it must see the image the game uploads
            catch (Throwable t) { LoaderMips.guard.fail(t); }
            try { TexCompress.onImageExit(ret, mips, TexCompress.imageName(self)); }
            catch (Throwable t) { TexCompress.guard.fail(t); }
            try { TexDiskCache.prepare(ret, mips); }
            catch (Throwable t) { TexDiskCache.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.model.jassimp.JAssImpImporter", methodName = "takeOutTheTrash")
    @Uses({"parsers"})
    public static class TakeOutTheTrash {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object scene) {
            // the method is overloaded (AiScene, AiNode, vertex arrays): only a scene is walked
            try { if (scene instanceof jassimp.AiScene) MeshFree.onTrash(scene); }
            catch (Throwable t) { MeshFree.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.ZomboidFileSystem", methodName = "resolveRelativePath")
    @Uses({"xmlPathCase"})
    public static class ResolveRelativePath {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) String src, @Patch.Argument(1) String rel, @Patch.Return(readOnly = false) String ret) { ret = PathCase.onResolved(src, rel, ret); }
    }

    @Patch(className = "zombie.characters.animals.AnimalDefinitions", methodName = "loadAnimalDefinitions")
    @Uses({"loadParallel"})
    public static class AnimalDefinitionsLoad {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() {
            try { AnimSetPreload.startAnimalSets(); }
            catch (Throwable t) { Log.say("preload anim sets (animals): " + t); }
        }
    }

    @Patch(className = "zombie.core.textures.ImageData", methodName = "dispose")
    @Uses({"parsers", "loadCache"})
    public static class ImageDataDispose {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            try { TexCompress.onDispose(self); }
            catch (Throwable t) { TexCompress.guard.fail(t); }
            try { TexDiskCache.onDispose(self); }
            catch (Throwable t) { TexDiskCache.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.core.textures.TextureID", methodName = "setData")
    @Uses({"parsers"})
    public static class TextureIDSetData {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Local("rebuild") boolean rebuild) {
            try { rebuild = TexCompress.onSetData(self); }
            catch (Throwable t) { TexCompress.guard.fail(t); }
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("rebuild") boolean rebuild) {
            try { TexCompress.afterSetData(rebuild); }
            catch (Throwable t) { TexCompress.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.core.textures.TextureID", methodName = "generateHwId")
    @Uses({"parsers", "spikeSpans", "loadCache", "texMipsGpu"})
    public static class TextureIDGenerateHwId {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Argument(0) boolean arg) {
            try { TexCompress.onGenerateEnter(self, arg); }
            catch (Throwable t) { TexCompress.guard.fail(t); }
            try { TexDiskCache.onGenerateEnter(self, arg); }
            catch (Throwable t) { TexDiskCache.guard.fail(t); }
        }
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() {
            try { TexCompress.onGenerateExit(); }
            catch (Throwable t) { TexCompress.guard.fail(t); }
            try { TexDiskCache.endUpload(); }
            catch (Throwable t) { TexDiskCache.guard.fail(t); }
        }
    }

    // ---- lotReadFast: the value is taken in the shim and handed back at the exit, since the stock method has no local table to bind.

    @Patch(className = "zombie.iso.IsoLot", methodName = "readInt")
    @Uses({"parsers"})
    public static class LotReadInt {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.io.RandomAccessFile f) { return LotRead.onReadInt(f); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = LotRead.onTakenExit(ret); }
    }

    @Patch(className = "zombie.iso.IsoLot", methodName = "readShort")
    @Uses({"parsers"})
    public static class LotReadShort {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.io.RandomAccessFile f) { return LotRead.onReadShort(f); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = LotRead.onTakenExit(ret); }
    }

    /** logoSkip: after TISLogoState.enter the state is set to the stage a click ends it at. */
    @Patch(className = "zombie.gameStates.TISLogoState", methodName = "enter")
    @Uses({"bootScreens", "modReadAhead"})
    public static class LogoEnter {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.This Object self) {
            ModReadAhead.preMenu();
            IntroSkip.skipLogos(self);
        }
    }

    /** logoSkip: the state's one remaining frame draws nothing, so no logo flashes beside the boot progress bar. */
    @Patch(className = "zombie.gameStates.TISLogoState", methodName = "render")
    @Uses({"bootScreens"})
    public static class LogoRender {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return IntroSkip.logoDrawSkipped(self); }
    }

    /** textureCap: the largest texture the game allows is at most the cap (textures the game already limits; tile packs are not flagged). */
    @Patch(className = "zombie.core.Core", methodName = "getMaxTextureSize")
    @Uses({"parsers"})
    public static class MaxTextureSize {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = TextureCap.max(ret); }
    }

    /** tileGeoPrefetch: started from initShared, the first point the mod tree is resolvable. */
    @Patch(className = "zombie.GameWindow", methodName = "initShared")
    @Uses({"loadParallel", "scriptParserFast"})
    public static class TileGeoStart {
        @Patch.OnEnter public static void enter() { TileGeo.start(); }
    }

    /** tileGeoPrefetch: true skips the engine's parse because the worker already did it. */
    @Patch(className = "zombie.tileDepth.TileGeometryManager", methodName = "init")
    @Uses({"loadParallel"})
    public static class TileGeoJoin {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return TileGeo.join(); }
    }

    /** tileGeoPrefetch: rebuild cleanly if the prefetch was never consumed (its data would be duplicated). */
    @Patch(className = "zombie.tileDepth.TileDepthTextureAssignmentManager", methodName = "init")
    @Uses({"loadParallel"})
    public static class TileGeoVerify {
        @Patch.OnEnter public static void enter() { TileGeo.verify(); }
    }
}
