package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * Plan 31: the body rewrites FastTransform applies after its own per-class cases. One entry per key; several keys may share a
 * class (each pass re-parses the previous pass's bytes, since a second method-body transform in one chain restores the first).
 * fn returns the new bytes, or null when the class has another shape (the key then shows "failed" in FastTransform.status).
 * addsFields: the rewrite adds a field or a method or changes a method's flags (synchronized), which only works at the class's first
 * definition (needs a signed preload start; a retransform can only change method bodies). RewriteChainTest checks that every rewrite
 * that changes the class's shape says so.
 */
final class Rewrites {
    /**
     * Keys that also switch a rewrite on besides its own key: one call-site swap serves both, or a dev check compares at the
     * same hooks.
     */
    static final Map<String, List<String>> ALSO_BY = Map.ofEntries(
            Map.entry("modScanWalk", List.of("bootDirCache")),
            Map.entry("lightingBudget", List.of("lightInfoChunkGate")),
            Map.entry("noClickToStart", List.of("fastRejoin")),   // C-353: the same early continue, also on a multiplayer client
            Map.entry("hotsaveStaged", List.of("hotsaveSlack")),
            Map.entry("chunkSaveBulkWrite", List.of("hotsaveIntervalSec", "hotsaveStaged", "hotsaveSlack")),
            Map.entry("vehicleSmooth", List.of("physicsStepHz", "devPhysicsStepLog", "physicsHitchClamp")),
            Map.entry("chunkPreRead", List.of("serverParallelChunkLoad")),
            Map.entry("handoffLinkDefer", List.of("devRecalcDeferCheck")),
            Map.entry("flatPairFast", List.of("devFlatPairCheck")),
            Map.entry("handoffPairMemo", List.of("devPairMemoCheck")),
            Map.entry("handoffBorderBits", List.of("devBorderBitsCheck")),
            Map.entry("separateEdgeBits", List.of("devEdgeBitsCheck")),
            Map.entry("zombieStatsFold", List.of("entityUpdateParallel")),   // the batch's statistics hand-off is this call swap
            Map.entry("puddleEarlyZ", List.of("fogEarlyZ")),
            Map.entry("fileInflight", List.of("bootPump")),
            Map.entry("texCompress", List.of("texCompressDiskCache")),
            Map.entry("glCounters", List.of("fogPass", "rainTilesInstanced", "bakeNoSyncState", "texParamCache")));   // C-317: whoever feeds or reads shadowed GL state

    record R(String key, String cls, boolean addsFields, BiFunction<byte[], ClassLoader, byte[]> fn, List<String> alsoBy) {
        R(String key, String cls, boolean addsFields, BiFunction<byte[], ClassLoader, byte[]> fn) {
            this(key, cls, addsFields, fn, ALSO_BY.getOrDefault(key, List.of()));
        }

        boolean enabled() {
            if (cls.equals(LuaPrecompile.GS)) return Settings.enabled && Settings.bool(Settings.raw(key), false);   // the rule's own key, raw, read as Settings.flag reads a value (luaPrecompile for the Lua rewrite); GameServer is being defined: Settings.flag would resolve Side, which loads GameServer again (the hook checks the key at run time)
            if (LuajitCoord.skips(cls)) return false;   // H3: pz-luajit swapped this class
            if ("fileInflight".equals(key))
                return Settings.enabled && (Settings.flag("bootPump")
                    || FileKnobs.resolveInflight(Settings.num("fileInflight"), Runtime.getRuntime().availableProcessors()) > 0);
            boolean own = on(key);
            if (own) return true;
            for (String k : alsoBy) if (on(k)) return true;
            return false;
        }
    }

    /** A number key is on above 0, any other key when Settings.flag says so. */
    static boolean on(String k) {
        Keys.Key key = Keys.BY_NAME.get(k);
        return key != null && key.type() == Keys.Type.NUM ? Settings.enabled && Settings.num(k) > 0 : Settings.flag(k);
    }

    static final List<R> ALL = new ArrayList<>();

    private Rewrites() {}

    /** The rewrite of a held Viewpoint item: listed only when that item is switched on (pzbutter.vp.&lt;id&gt; or overrides), otherwise a start says nothing about it. */
    private static void vp(String id, String cls, BiFunction<byte[], ClassLoader, byte[]> fn) {
        if (AddonGate.heldOn("vp", id)) ALL.add(new R("modViewpoint", cls, false, fn));
    }

    static {
        ALL.add(new R("serverDisconnectLeakFix", ServerLeakFixes.WORKER, false, ServerLeakFixes::stripFreeBuffersClear));
        ALL.add(new R("regionWorkerFast", RegionWorkerFast.CLS, false, RegionWorkerFast::rewrite));
        for (String c : ScriptTokenHeader.CLASSES) ALL.add(new R("scriptHeaderFast", c, false, (b, l) -> ScriptTokenHeader.rewrite(b, l, c)));
        ALL.add(new R("basementsFast", BasementsFast.CLS, false, BasementsFast::rewrite));
        for (String c : XmlShare.CLASSES) ALL.add(new R("xmlShareFast", c, false, (b, l) -> XmlShare.rewrite(b, l, c)));
        for (String c : RegexSwap.PATH_CLASSES) ALL.add(new R("pathSlashNoRegex", c, false, (b, l) -> RegexSwap.rewrite(b, l, c)));
        ALL.add(new R("worldMapFast", WorldMapFast.BINARY, false, WorldMapFast::rewriteBinary));
        ALL.add(new R("worldMapFast", WorldMapFast.PYRAMID, false, WorldMapFast::rewritePyramid));
        ALL.add(new R("downloadDeflateFast", DownloadDeflate.CLS, false, DownloadDeflate::rewrite));
        for (String c : new String[] {EnumValuesCache.ANTI, EnumValuesCache.SERVER}) ALL.add(new R("enumValuesCache", c, false, (b, l) -> EnumValuesCache.rewrite(b, l, c)));
        ALL.add(new R("modScanWalk", ModScanCalls.CLS, false, ModScanCalls::rewrite));
        ALL.add(new R("playerSaveBuf", PlayerSaveBuf.CLS, false, PlayerSaveBuf::rewrite));
        ALL.add(new R("mpZeroDebugPing", ZeroDebugPing.CLS, false, ZeroDebugPing::rewrite));
        ALL.add(new R("mpStreamWakeFast", MpStreamWake.CLS, false, MpStreamWake::rewrite));
        ALL.add(new R("vehicleParkedSyncSec", VehicleParkedSync.CLS, false, VehicleParkedSync::rewrite));
        ALL.add(new R("bloodRelevanceCull", BloodCull.CLS, false, BloodCull::rewrite));
        ALL.add(new R("serverTickFast", ServerTickFast.MAP, false, (b, l) -> ServerTickFast.rewriteContains(b, l)));
        ALL.add(new R("metaEntitySaveSec", ServerTickFast.MAP, false, (b, l) -> ServerTickFast.rewriteSave(b, l)));
        for (String c : ZombieParseFast.CLASSES) ALL.add(new R("mpZombieParseFast", c, false, (b, l) -> ZombieParseFast.rewrite(b, l, c)));
        for (String c : MatchesCache.CLASSES) ALL.add(new R("worldGenRegexCache", c, false, (b, l) -> MatchesCache.rewrite(b, l, c)));
        ALL.add(new R("emptyActionTick", EmptyTick.TX, false, EmptyTick::rewrite));
        ALL.add(new R("tileVertexDepth", TileVertexDepth.CLS, false, TileVertexDepth.Weave::rewrite));
        for (String c : new String[] {CarryWeight.MOODLE, CarryWeight.WARMTH}) ALL.add(new R("carryWeightShare", c, false, (b, l) -> CarryWeight.rewrite(b, l, c)));
        ALL.add(new R("uiUpdateOnce", FastTransform.UI_ELEMENT, false, UiUpdateOnce::rewrite));
        ALL.add(new R("itemIdRange", ItemIds.CLS, false, ItemIds::rewrite));
        ALL.add(new R("luaCompactTables", CompactTables.CLS, false, CompactTables::rewrite));
        ALL.add(new R("lootOddsFast", LootOdds.ENTRY, true, LootOdds::entryField));
        ALL.add(new R("lootOddsFast", LootOdds.PICKER, false, LootOdds::rolls));
        for (String c : VboCursor.CLASSES) ALL.add(new R("vboQueueFast", c, false, (b, l) -> VboCursor.rewrite(b, l, c)));
        ALL.add(new R("shaderResetFast", ShaderResetFast.CLS, false, ShaderResetFast::rewrite));
        ALL.add(new R("downloadNoWait", DownloadDestroy.CLS, false, DownloadDestroy::rewrite));
        ALL.add(new R("downloadDedupeFast", DownloadDedupe.CLS, false, DownloadDedupe::rewrite));
        ALL.add(new R("downloadOneCopy", DownloadOneCopy.CLS, false, DownloadOneCopy::rewrite));
        ALL.add(new R("serverDownloadPriority", ServerDownloadPipe.PDS, false, ServerDownloadPipe::rewriteServer));
        ALL.add(new R("serverDownloadPriority", ServerDownloadPipe.WORKER, false, ServerDownloadPipe::rewriteWorker));
        ALL.add(new R("serverParallelChunkLoad", ChunkPreRead.SERVER_LOADER, false, ChunkPreRead::rewriteServerLoader));
        ALL.add(new R("mpSpeedCheckerSmooth", SpeedCheckerSmooth.CLS, false, SpeedCheckerSmooth::rewrite));
        ALL.add(new R("playerDbBatch", PlayerDbBatch.CLS, false, PlayerDbBatch::rewrite));
        ALL.add(new R("serverLosFast", LosColumns.CLS, false, LosColumns::rewrite));
        for (String c : JobBracket.CLASSES) ALL.add(new R("chunkJobsOnce", c, false, (b, l) -> JobBracket.rewrite(b, l, c)));
        ALL.add(new R("itemTexKept", ItemTexCache.CLS, false, ItemTexCache::rewrite));
        ALL.add(new R("uniformScratch", UniformScratch.CLS, false, UniformScratch::rewrite));
        ALL.add(new R("shadowBatch", ShadowBatch.CLS, false, ShadowBatch::rewrite));
        ALL.add(new R("vehicleSaveBatch", VehicleBatch.CLS, false, VehicleBatch::rewrite));
        ALL.add(new R("flatPairFast", FlatPair.CLS, false, FlatPair::rewrite));
        ALL.add(new R("renderJobPace", RenderJobPace.CLS, false, RenderJobPace::rewrite));
        ALL.add(new R("texDeleteLater", TexDeleteLater.THREAD, false, TexDeleteLater::rewriteThread));
        ALL.add(new R("texDeleteLater", TexDeleteLater.TEXTURE, false, TexDeleteLater::rewriteTexture));
        ALL.add(new R("hiddenVehicleSkip", HiddenVehicle.CLS, false, HiddenVehicle::rewrite));
        ALL.add(new R("logFileBuffer", LogBuffer.CLS, false, LogBuffer::rewrite));
        ALL.add(new R("netSendNow", NetSendNow.CLS, false, NetSendNow::rewrite));
        ALL.add(new R("luaPairsEmpty", EmptyPairs.CLS, false, EmptyPairs::rewrite));
        ALL.add(new R("tilePropertySet", TileValues.CLS, false, TileValues::rewrite));
        ALL.add(new R("mapCollisionFast", MapCells.CLS, false, MapCells::rewrite));
        ALL.add(new R("recipeItemLists", RecipeItems.CLS, false, RecipeItems::rewrite));
        ALL.add(new R("animReloadOnce", AnimReload.CLS, false, AnimReload::rewrite));
        ALL.add(new R("checksumReadOnce", ChecksumFiles.CLS, false, ChecksumFiles::rewrite));
        ALL.add(new R("zombieAuthGuard", ZombieAuthGuard.MANAGER, false, ZombieAuthGuard::rewriteManager));
        ALL.add(new R("zombieAuthGuard", ZombieAuthGuard.PACKER, false, ZombieAuthGuard::rewritePacker));
        ALL.add(new R("zoneOutfitFallback", ZoneOutfit.CLS, false, ZoneOutfit::rewrite));
        ALL.add(new R("modDataSaveGrow", ModDataGrow.CLS, false, ModDataGrow::rewrite));
        ALL.add(new R("safehouseSecondMember", SafehouseMember.CLS, false, SafehouseMember::rewrite));
        ALL.add(new R("playerUpdateTimeoutSec", PlayerTimeout.CLS, false, PlayerTimeout::rewrite));
        ALL.add(new R("serverQuitFast", ServerQuitFast.CLS, false, ServerQuitFast::rewrite));
        ALL.add(new R("fakeDeadFirst", FakeDead.CLS, false, FakeDead::rewrite));
        ALL.add(new R("vehicleChatSkip", ChatShowing.LINES, false, ChatShowing::rewriteLines));
        ALL.add(new R("vehicleChatSkip", ChatShowing.CLS, false, ChatShowing::rewrite));
        ALL.add(new R("knownRecipesIndex", KnownRecipes.CLS, false, KnownRecipes::rewrite));
        ALL.add(new R("lootDefer", LootDefer.STORY, false, LootDefer::rewriteStory));
        ALL.add(new R("lootDefer", LootDefer.STASH, false, LootDefer::rewriteStash));
        for (String c : SqliteWal.CLASSES) ALL.add(new R("sqliteWal", c, false, (b, l) -> SqliteWal.rewrite(b, l, c)));
        ALL.add(new R("lightCheckFast", "zombie/iso/LightingJNI", false, LightCheckFast::rewrite));
        ALL.add(new R("lightPagesBack", "zombie/iso/LightingJNI", false, LightPages::rewrite));   // C-573
        for (String c : MissingFileFast.CLASSES) ALL.add(new R("missingFileFast", c, false, (b, l) -> MissingFileFast.rewrite(b, l, c)));
        ALL.add(new R("natureFindFast", NatureFind.CLS, false, NatureFind::rewrite));
        ALL.add(new R("worldGenAttachFast", AttachStreams.CLS, false, AttachStreams::rewrite));
        ALL.add(new R("cutawayNoRegex", RegexSwap.CLS, false, RegexSwap::rewrite));
        ALL.add(new R("regionJobLeakFix", RegionLeakFixes.CLS, false, RegionLeakFixes::rewrite));
        ALL.add(new R("ecsLookupFast", FastTransform.ECS, false, FastTransform::ecs));
        // before GlPops: it replaces the glPopAttrib these anchor on
        String slot = "zombie/core/skinnedmodel/model/ModelSlotRenderData";
        ALL.add(new R("devGlAttribProbe", slot, false, swap(slot, "performRenderCharacter", "org/lwjgl/opengl/GL11.glPushAttrib(I)V", 1, "pzbutter/GlAttribProbe", "pushAttrib")));
        ALL.add(new R("devGlAttribProbe", slot, false, swap(slot, "performRenderCharacter", "org/lwjgl/opengl/GL11.glPopAttrib()V", 1, "pzbutter/GlAttribProbe", "popAttrib")));
        for (String c : GlPops.CLASSES) ALL.add(new R("glCounters", c, false, GlPops::rewrite));   // C-317
        ALL.add(new R("profilerThreadMemo", FastTransform.PROFILER, false, FastTransform::profiler));
        ALL.add(new R("uiTickStagger", FastTransform.UI_ELEMENT, false, FastTransform::uiElementUpdate));
        ALL.add(new R("sleepCheckMemo", FastTransform.PLAYER, false, FastTransform::sleep));
        ALL.add(new R("windowFocusMemo", WindowFocus.DISPLAY, false, (b, l) -> WindowFocus.rewrite(b, l, WindowFocus.DISPLAY)));
        ALL.add(new R("modViewpoint", WindowFocus.MOUSE, false, (b, l) -> WindowFocus.rewrite(b, l, WindowFocus.MOUSE)));
        ALL.add(new R("lightSwitchCheckMs", FastTransform.SWITCH, true, FastTransform::lightSwitch));
        ALL.add(new R("animBonesParallel", FastTransform.ANIM, true, FastTransform::anim));
        ALL.add(new R("puddleDepthFast", FastTransform.PUDDLE, false, FastTransform::puddle));
        ALL.add(new R("wake", FastTransform.WORLD_STREAMER, false, FastTransform::wake));
        ALL.add(new R("bootScreens", "zombie/GameWindow", false, Rewrites::loadingText));
        ALL.add(new R("fileInflight", FastTransform.FILE_SYSTEM, false, FastTransform::fileInflight));
        ALL.add(new R("texCompress", FastTransform.TEXTURE_ID, false, FastTransform::texCompress));
        ALL.add(new R("cutawayFast", BakeRewrites.CUT_LEVEL, true, BakeRewrites::cutawayField));
        ALL.add(new R("entityUpdatePipeline", "zombie/GameTime", false, PipeRewrites::pomReads));
        ALL.add(new R("entityUpdatePipeline", "zombie/characters/IsoZombie", false, PipeRewrites::pomReads));
        ALL.add(new R("entityUpdatePipeline", "zombie/util/FrameDelay", false, PipeRewrites::pomReads));
        ALL.add(new R("actionGroupCache", "zombie/characters/IsoZombie", false, ZombieRewrites::actionGroup));
        ALL.add(new R("emitterParamSkip", "zombie/characters/IsoGameCharacter", false, ZombieRewrites::emitterParams));
        ALL.add(new R("renderLastFast", "zombie/characters/IsoGameCharacter", false, ZombieRewrites::renderLast));
        ALL.add(new R("worldSoundFast", ZombieRewrites.WSM, false, ZombieRewrites::soundClamp));
        ALL.add(new R("puddleEarlyZ", EarlyZ.UNIT, false, EarlyZ::compileHook));   // also fogEarlyZ (enabled())
        ALL.add(new R("luaIndexCache", LuaRewrites.TABLE, true, LuaRewrites::indexMarks));
        ALL.add(new R("luaZombieReadSkip", LuaRewrites.TABLE, false, LuaRewrites::tableWrites));
        ALL.add(new R("zombieSpawnSpread", ZombieSpawn.ZPM, false, ZombieSpawn::rewrite));
        ALL.add(new R("bodyModelCache", BodyModel.CHR, true, BodyModel::character));
        ALL.add(new R("bodyModelCache", "zombie/characters/SurvivorDesc", false, BodyModel::desc));
        ALL.add(new R("bodyModelCache", "zombie/characters/IsoZombie", false, BodyModel::skeleton));
        ALL.add(new R("bodyModelCache", "zombie/core/skinnedmodel/ModelManager", false, BodyModel::models));
        ALL.add(new R("animBatchAsync", "zombie/core/physics/BallisticsTarget", false, FastTransform::ballisticsReaders));
        ALL.add(new R("skinPalettePrecompute", SkinPalette.SET, true, SkinPalette::set));
        ALL.add(new R("skinPalettePrecompute", SkinPalette.DATA, false, SkinPalette::data));
        ALL.add(new R("luaStringFast", LuaRewrites.ALLOCS, false, LuaRewrites::stringFast));
        ALL.add(new R("luaPatternFast", LuaRewrites.STRINGLIB, false, LuaRewrites::patternFast));
        ALL.add(new R("luaEventDispatchFast", LuaRewrites.EVENT, false, LuaRewrites::eventFast));
        ALL.add(new R("luaLoadPrefilter", LuaLoadGate.THREAD, false, LuaLoadGate::rewriteThread));
        ALL.add(new R("luaLoadPrefilter", LuaRewrites.EVENT, false, LuaLoadGate::rewriteEvent));
        ALL.add(new R("luaJavaConvertCache", LuaRewrites.RETVALS, false, LuaRewrites::convertPush));
        ALL.add(new R("luaJavaConvertCache", LuaRewrites.CONVMGR, false, LuaRewrites::convertEpoch));
        ALL.add(new R("stateParamMemo", "zombie/ai/State$Param", false, ZombieRewrites::paramGet));
        ALL.add(new R("stateParamMemo", ZombieRewrites.ZOMBIE, true, ZombieRewrites::paramMemo));
        ALL.add(new R("ragdollGate", ZombieRewrites.ANIMPLAYER, false, ZombieRewrites::ragdollWrites));
        ALL.add(new R("ragdollGate", "zombie/characters/IsoGameCharacter", false, ZombieRewrites::ragdollGate));
        ALL.add(new R("boneIndexCache", ZombieRewrites.ANIMPLAYER, true, ZombieRewrites::boneIndex));
        ALL.add(new R("zombieSpotFast", ZombieRewrites.ZOMBIE, false, ZombieRewrites::spotFast));
        ALL.add(new R("zombieStatsFold", ZombieRewrites.ZOMBIE, false, ZombieRewrites::statsFold));
        ALL.add(new R("nearVehicleGrid", "zombie/characters/IsoGameCharacter", false, ZombieRewrites::nearVehicle));
        ALL.add(new R("vehicleCull", ZombieRewrites.ZOMBIE, false, ZombieRewrites::vehicleCull));
        ALL.add(new R("lookupMemo", ZombieRewrites.GUIDTABLE, true, ZombieRewrites::guidMemo));
        ALL.add(new R("lookupMemo", ZombieRewrites.HANDLEPOOL, false, ZombieRewrites::handleMemo));
        ALL.add(new R("ecsValuesCache", ZombieRewrites.ECSENTITY, false, ZombieRewrites::ecsEntity));
        ALL.add(new R("ecsValuesCache", ZombieRewrites.ISOOBJECT, true, ZombieRewrites::ecsObject));
        ALL.add(new R("propertySurfaceNoAlloc", "zombie/core/properties/PropertyContainer", false, ZombieRewrites::surfaceWalk));
        ALL.add(new R("chunkMapFast", "zombie/iso/IsoChunkMap", false, ZombieRewrites::chunkExtents));
        ALL.add(new R("chunkMapFast", "zombie/iso/IsoChunkMap", false, ZombieRewrites::gridDirect));
        ALL.add(new R("chunkIdleSkip", StreamRewrites.CHUNKMAP, false, StreamRewrites::idleMap));
        ALL.add(new R("chunkIdleSkip", StreamRewrites.ISOCHUNK, false, StreamRewrites::idleChunk));
        ALL.add(new R("wallTestOnce", "zombie/iso/IsoGridSquare", false, EdgeOnce::rewrite));
        ALL.add(new R("actionConditionFast", ZombieRewrites.COND, false, ZombieRewrites::condOperand));
        ALL.add(new R("actionConditionFast", CondFast.CONDITION, false, CondFast::condition));
        ALL.add(new R("actionConditionFast", CondFast.REFERENCE, true, CondFast::reference));
        ALL.add(new R("separateEdgeCache", "zombie/iso/IsoMovingObject", false, ZombieRewrites::separateEdges));
        for (String writer : EdgeBits.CLASSES) ALL.add(new R("separateEdgeBits", writer, false, EdgeBits::rewrite));
        ALL.add(new R("postupdateParallel", PostRewrites.IMO, true, PostRewrites::move));
        ALL.add(new R("postupdateParallel", PipeRewrites.MAP2, true, PipeRewrites::collisionLock));
        ALL.add(new R("postupdateParallel", PostRewrites.CWO, false, PostRewrites::collisionHazards));
        ALL.add(new R("actionEvalParallel", ActionRewrites.IGC, true, ActionRewrites::split));
        ALL.add(new R("actionEvalParallel", ActionRewrites.CTX, false, ActionRewrites::context));
        ALL.add(new R("actionEvalParallel", ActionRewrites.SLOT + "", false, ActionRewrites::slots));
        ALL.add(new R("actionEvalParallel", ActionRewrites.SLOT + "Bool", false, ActionRewrites::slots));
        ALL.add(new R("actionEvalParallel", ActionRewrites.SLOT + "Float", false, ActionRewrites::slots));
        ALL.add(new R("actionEvalParallel", ActionRewrites.SLOT + "Int", false, ActionRewrites::slots));
        ALL.add(new R("actionEvalParallel", ActionRewrites.SLOT + "String", false, ActionRewrites::slots));
        ALL.add(new R("actionEvalParallel", ActionRewrites.LUACALL, false, ActionRewrites::luaCall));
        // delayed square links: every reader and writer of the links runs the delayed updates first (RecalcDefer)
        ALL.add(new R("handoffLinkDefer", RecalcDefer.SQUARE, false, RecalcDefer::gridSquare));
        ALL.add(new R("handoffLinkDefer", RecalcDefer.CHUNK, false, RecalcDefer::chunk));
        ALL.add(new R("handoffLinkDefer", RecalcDefer.MOVING, false, RecalcDefer::movingObject));
        ALL.add(new R("handoffLinkDefer", RecalcDefer.CHARACTER, false, RecalcDefer::character));
        // C-191: hit counters on the writers of the 240 unverified entity-update fields (dev census)
        for (String cls : WriterCensus.LIST.keySet()) ALL.add(new R("devWriterCensus", cls, false, WriterCensus::rewrite));   // @dev
        // E4 step 3: a pair's collide, path and vision bits computed once per join window (PairMemo)
        ALL.add(new R("handoffPairMemo", PairMemo.SQUARE, false, PairMemo::rewrite));
        // E4 Beat: a joining chunk's edge pairs computed ahead on a worker from copies (BorderBits)
        ALL.add(new R("handoffBorderBits", BorderBits.CHUNK, false, BorderBits::rewrite));
        ALL.add(new R("handoffBorderBits", BorderBits.SQUARE, false, BorderBits::rewrite));
        // the nine transition-rule values that are not plain reads (ActionGuards)
        ALL.add(new R("actionEvalParallel", ActionGuards.ZOMBIE, false, ActionGuards::zombie));
        ALL.add(new R("actionEvalParallel", ActionGuards.MOVING, false, ActionGuards::movingObject));
        ALL.add(new R("actionEvalParallel", ActionGuards.VEHICLE, false, ActionGuards::vehicle));
        ALL.add(new R("actionEvalParallel", ActionGuards.PLAYER, false, ActionGuards::animationPlayer));
        ALL.add(new R("actionEvalParallel", PipeRewrites.MAP2, true, PipeRewrites::lineCheckLock));
        ALL.add(new R("animatorParallel", ActionRewrites.IGC, false, ActionRewrites::events));
        ALL.add(new R("animatorParallel", "zombie/core/skinnedmodel/advancedanimation/LiveAnimNode", true, ActionRewrites::nodeIds));
        ALL.add(new R("animatorParallel", ActionRewrites.SLOT, false, ActionRewrites::slotSnapshot));
        ALL.add(new R("playerLosParallel", "zombie/characters/IsoPlayer", false, ZombieRewrites::losPeek));
        ALL.add(new R("worldgenPatternCache", StreamRewrites.WGU, false, StreamRewrites::canPlace));
        ALL.add(new R("zoneEdgePrefilter", StreamRewrites.ZONE, false, StreamRewrites::zoneEdges));
        ALL.add(new R("kidsRoomMemo", StreamRewrites.RBTRASHED, false, StreamRewrites::kidsPass));
        ALL.add(new R("kidsRoomMemo", StreamRewrites.ROOMDEF, false, StreamRewrites::kidsRoom));
        ALL.add(new R("voronoiFast", StreamRewrites.VORONOI, false, StreamRewrites::voronoi));
        ALL.add(new R("chunkGridWidth", StreamRewrites.CHUNKMAP, false, StreamRewrites::gridWidth));
        ALL.add(new R("chunkGridFollowView", StreamRewrites.CHUNKMAP, false, StreamRewrites::followView));
        ALL.add(new R("driveCorridorLead", DriveCorridor.CHUNKMAP, false, DriveCorridor::rewriteChunkMap));
        ALL.add(new R("driveCorridorLead", DriveCorridor.COMPARATOR, false, DriveCorridor::rewriteComparator));
        ALL.add(new R("chunkHandoffSlackWork", StreamRewrites.CHUNKMAP, false, StreamRewrites::handoffGate));
        ALL.add(new R("luaLoadStream", StreamRewrites.CHUNKMAP, false, StreamRewrites::handoffGate));
        ALL.add(new R("luaLoadStream", StreamRewrites.CHUNKMAP, false, StreamRewrites::joinLoadAll));
        ALL.add(new R("luaLoadStream", StreamRewrites.ISOCHUNK, false, StreamRewrites::joinChunk));
        ALL.add(new R("luaLoadStream", StreamRewrites.ISOCHUNK, false, StreamRewrites::joinFinish));
        ALL.add(new R("parallel", StreamRewrites.ISOCHUNK, false, StreamRewrites::recalcChunk));
        ALL.add(new R("parallel", StreamRewrites.WSTREAMER, false, StreamRewrites::recalcStreamer));
        ALL.add(new R("centerFirstLoad", StreamRewrites.ISOWORLD, false, StreamRewrites::centerWorld));
        ALL.add(new R("centerFirstJoin", "zombie/gameStates/GameLoadingState", false, StreamRewrites::centerScreen));
        ALL.add(new R("centerFirstLoad", StreamRewrites.COMPARATOR, false, StreamRewrites::centerComparator));
        ALL.add(new R("centerFirstLoad", StreamRewrites.CHUNKMAP, false, StreamRewrites::centerHandoff));
        ALL.add(new R("centerFirstLoad", StreamRewrites.LIGHTING, false, StreamRewrites::centerLighting));
        ALL.add(new R("lightingBudget", LightRewrites.CELL, false, LightRewrites::budgetCell));
        ALL.add(new R("lightInfoChunkGate", LightRewrites.CELL, false, LightRewrites::gateCell));
        ALL.add(new R("lightingFlush", StreamRewrites.LIGHTING, false, LightRewrites::flushLight));
        ALL.add(new R("lightingNewChunkBudget", StreamRewrites.LIGHTING, false, LightRewrites::newChunkLight));
        ALL.add(new R("renderChunkTopUp", LightRewrites.CELL, false, BakeRewrites::topUp));
        ALL.add(new R("zoomRetain", LightRewrites.CELL, false, BakeRewrites::zoomCheck));
        ALL.add(new R("zoomRetain", LightRewrites.CELL, false, BakeRewrites::zoomLevel));
        ALL.add(new R("offScreenIdle", LightRewrites.CELL, false, BakeRewrites::offScreenIdle));
        ALL.add(new R("dryWaterShared", "zombie/iso/IsoGridSquare", false, DryWater::rewrite));
        ALL.add(new R("smartTextureRelease", "zombie/core/skinnedmodel/model/ModelInstanceTextureCreator", false, (b, l) -> SmartRelease.noteOwners(b, l, "zombie/core/skinnedmodel/model/ModelInstanceTextureCreator", "render()V", 3)));
        ALL.add(new R("smartTextureRelease", "zombie/characters/EquippedTextureCreator", false, (b, l) -> SmartRelease.noteOwners(b, l, "zombie/characters/EquippedTextureCreator", "updateTexture(Lzombie/core/skinnedmodel/model/ModelInstance;F)V", 1)));
        ALL.add(new R("translucentOrderCache", LightRewrites.CELL, false, BakeRewrites::translucentOrder));
        ALL.add(new R("translucentOrderCache", "zombie/iso/fboRenderChunk/FBORenderCutaways", false, BakeRewrites::groundNotForced));
        ALL.add(new R("translucentMarks", "zombie/iso/fboRenderChunk/FBORenderLevels$NLevels", false, BakeRewrites::seeThroughList));
        ALL.add(new R("translucentMarks", LightRewrites.CELL, false, BakeRewrites::seeThroughLoops));
        ALL.add(new R("treeRebakeLazy", LightRewrites.CELL, false, BakeRewrites::treeLazy));
        ALL.add(new R("windGate", LightRewrites.CELL, false, BakeRewrites::windCell));
        ALL.add(new R("windGate", BakeRewrites.HIGHLIGHT, false, BakeRewrites::windHighlight));
        ALL.add(new R("roomSquareIndex", RoomRewrites.ROOM, false, RoomRewrites::squares));
        ALL.add(new R("treeCutawayReach", LightRewrites.CELL, false, BakeRewrites::reach));
        ALL.add(new R("treeBakeDirect", LightRewrites.CELL, false, BakeRewrites::treeDirect));
        ALL.add(new R("weatherFxAuto", "zombie/iso/weather/fx/WeatherFxMask", false, WeatherFxScale::rewrite));   // Plan 38 T28
        ALL.add(new R("puddleCache", LightRewrites.CELL, false, BakeRewrites::puddleEntry));
        ALL.add(new R("puddleCache", "zombie/iso/fboRenderChunk/FBORenderLevels", false, BakeRewrites::puddleClear));
        ALL.add(new R("puddleVbo", "zombie/iso/IsoPuddles", false, BakeRewrites::puddleGeometry));
        ALL.add(new R("fogPass", "zombie/iso/weather/fog/ImprovedFogDrawer", false, BakeRewrites::fogEntry));
        ALL.add(new R("fogMaskCache", "zombie/iso/weather/fog/ImprovedFog", false, BakeRewrites::fogMask));
        ALL.add(new R("fogMaskCache", "zombie/iso/fboRenderChunk/FBORenderLevels", false, BakeRewrites::fogMaskClear));
        ALL.add(new R("zombieAtlasFast", "zombie/characters/IsoGameCharacter", true, BakeRewrites::atlasFields));
        ALL.add(new R("zombieAtlasFast", "zombie/characters/IsoZombie", false, BakeRewrites::atlasInline));
        ALL.add(new R("entityUpdateParallel", "zombie/Lua/LuaEventManager", false, PipeRewrites::eventCapture));
        ALL.add(new R("luaListenerGate", PipeRewrites.EVENTS, false, ListenerGate::rewrite));   // after the capture, so it comes first
        ALL.add(new R("luaErrorThrottle", LuaErrorThrottle.THREAD, false, LuaErrorThrottle::rewriteThread));
        ALL.add(new R("fastDebugLua", "se/krka/kahlua/vm/KahluaThread", false, LuaDebugGate::rewrite));
        ALL.add(new R("luaFrameKeep", LuaFrameKeep.COROUTINE, false, LuaFrameKeep::rewrite));
        ALL.add(new R("luaFrameKeep", LuaFrameKeep.FRAME, false, LuaFrameKeep::rewriteFrame));
        ALL.add(new R("devLuaOpCensus", LuaErrorThrottle.THREAD, false, LuaOpCensus::rewrite));   // @dev
        ALL.add(new R("luaJit", LuaErrorThrottle.THREAD, false, LuaJitRewrite::thread));   // the luaMainloop hooks only: a body rewrite, so a retransform works
        ALL.add(new R("scriptParserParallel", ScriptPrep.MANAGER, false, ScriptPrep::rewrite));
        ALL.add(new R("lazyPose", LazyPose.TRACK, true, LazyPose::rewrite));
        ALL.add(new R("shadowPrep", "zombie/characters/IsoGameCharacter", false, ShadowPrep::rewrite));
        ALL.add(new R("animalLosFast", AnimalLos.ANIMAL, false, AnimalLos::rewrite));
        ALL.add(new R("mapObjectsFast", MapGate.OBJECTS, false, MapGate::rewrite));
        ALL.add(new R("mapObjectsFast", MapGate.SPRITE, true, MapGate::stamps));
        ALL.add(new R("driveLookSmooth", CameraPixels.CAMERA, false, CameraPixels::rewrite));
        ALL.add(new R("driveLookSmooth", "zombie/iso/IsoUtils", false, CameraPixels::rewritePicking));
        ALL.add(new R("luaErrorThrottle", LuaErrorThrottle.LOGGER, false, LuaErrorThrottle::rewriteLogger));
        ALL.add(new R("entityUpdateParallel", PipeRewrites.GROUPS, true, PipeRewrites::groupLock));
        ALL.add(new R("entityUpdateParallel", PipeRewrites.MAP2, true, PipeRewrites::lineCheckLock));
        ALL.add(new R("entityUpdateParallel", PipeRewrites.NATIVE, true, PipeRewrites::nativeRequestLock));
        ALL.add(new R("entityUpdateParallel", PipeRewrites.PUDDLES, true, PipeRewrites::puddleLock));
        ALL.add(new R("entityUpdateParallel", PipeRewrites.PROPS, true, PipeRewrites::surfaceCacheLock));
        ALL.add(new R("entityUpdateParallel", PipeRewrites.SQUARE, true, PipeRewrites::freeCacheLock));
        ALL.add(new R("entityUpdateParallel", PipeRewrites.REGIONS, true, PipeRewrites::regionSelectLock));
        for (String state : PipeRewrites.STATE_TEMPS.keySet()) ALL.add(new R("entityUpdateParallel", state, false, PipeRewrites::stateTemps));
        ALL.add(new R("entityUpdateParallel", PipeRewrites.ZOMBIE_SOUNDS, true, PipeRewrites::soundQueueLock));
        ALL.add(new R("modelLockPerInstance", PipeRewrites.MODELINST, false, PipeRewrites::modelLock));
        ALL.add(new R("charDrawPrep", LightRewrites.CELL, false, BakeRewrites::charEntry));
        ALL.add(new R("charDrawPrep", "zombie/core/textures/TextureDraw", false, BakeRewrites::charTake));
        ALL.add(new R("atlasBatch", "zombie/core/SpriteRenderer", false, BakeRewrites::atlasQueue));
        ALL.add(new R("atlasBatch", BakeRewrites.ATLAS_DRAWER, false, BakeRewrites::atlasRender));
        ALL.add(new R("hordeBatch", "zombie/core/skinnedmodel/model/Model", false, BakeRewrites::hordeSwap));
        ALL.add(new R("hordeBatch", LightRewrites.CELL, false, BakeRewrites::hordeWindow));
        ALL.add(new R("charDrawPrep", "zombie/core/skinnedmodel/model/ModelInstance", false, BakeRewrites::charLights));
        ALL.add(new R("charDrawPrep", "zombie/core/skinnedmodel/model/ModelInstance$PlayerData", false, BakeRewrites::charPlayerData));
        ALL.add(new R("charDrawPrep", "zombie/iso/IsoGridSquare", false, BakeRewrites::charGrid));
        ALL.add(new R("occlusionCountParallel", LightRewrites.CELL, false, BakeRewrites::countEntry));
        ALL.add(new R("occlusionCountParallel", LightRewrites.CELL, false, BakeRewrites::countKeep));
        ALL.add(new R("visPolyAsync", LightRewrites.CELL, false, BakeRewrites::visEntry));
        ALL.add(new R("visPolyAsync", "zombie/vispoly/VisibilityPolygon2", false, BakeRewrites::visJoin));
        ALL.add(new R("visPolyAsync", "zombie/vispoly/VisibilityPolygon2$Drawer", false, BakeRewrites::visWalk));
        ALL.add(new R("stencilMaskProgram", LightRewrites.CELL, false, BakeRewrites::stencilProgram));
        ALL.add(new R("uniformNames", UniformNames.PROGRAM, false, UniformNames::rewrite));
        ALL.add(new R("weatherNoGlGet", "zombie/iso/weather/fx/WeatherParticleDrawer", false, BakeRewrites::weatherProgram));
        ALL.add(new R("depthMapFast", DepthDecode.TDT, false, DepthDecode::depthLoad));
        ALL.add(new R("nativeMemPlain", PlainMem.CLS, false, PlainMem::rewrite));
        ALL.add(new R("pngPaethFast", PngDecode.PNG, false, Rewrites.both(PngDecode::paeth, PngDecode::palette)));
        ALL.add(new R("packIndex", PackIndex.TPD, false, PackIndex::packIndex));
        ALL.add(new R("tileDefPreload", Rewrites.ISOWORLD, false, TileDefs::tileWorld));
        ALL.add(new R("tileDefPreload", TileDefs.SPRITEMGR, false, TileDefs::tileSprites));
        ALL.add(new R("tileDefPreload", Rewrites.MAINSCREEN, false, TileDefs::tileMenu));
        ALL.add(new R("tileDefPreload", Rewrites.GW, false, TileDefs::tileStart));
        ALL.add(new R("noIntroWait", IntroSkip.GLS, false, IntroSkip::introWait));
        ALL.add(new R("noClickToStart", IntroSkip.GLS, false, IntroSkip::noClick));
        ALL.add(new R("bootPump", Rewrites.GW, false, BootPump::bootPump));
        ALL.add(new R("bootPump", "zombie/fileSystem/FileSystemImpl", false, BootPump::pumpSubmit));
        ALL.add(new R("preloadAnimSets", Rewrites.GW, false, AnimSetPreload::animSetStart));
        ALL.add(new R("preloadAnimSets", IntroSkip.GLS, false, AnimSetPreload::animSetJoin));
        ALL.add(new R("preloadAnimSets", AnimSetPreload.ANIMSET, true, AnimSetPreload::animSetLock));
        ALL.add(new R("parallelDepthMaps", TilePacks.LOADTASK, false, TilePacks::depthTask));
        ALL.add(new R("chunkSaveBulkWrite", ChunkSave.CHUNKSAVE, false, ChunkSave::chunkSave));
        ALL.add(new R("earlyTilePacks", Rewrites.GW, false, Rewrites.both(TilePacks::earlyPacks, TilePacks::packsOnce)));
        ALL.add(new R("earlyModels", Rewrites.GW, false, AnimSetPreload::earlyModels));   // applied after the tile packs' pass, so its call comes first
        ALL.add(new R("earlyTilePacks", TilePacks.TDM, false, TilePacks::finishDefer));
        ALL.add(new R("earlyTilePacks", Rewrites.ISOWORLD, false, TilePacks::spriteWindow));
        ALL.add(new R("bodyAtlasPrewarm", Rewrites.ISOWORLD, false, AtlasPrewarm::prewarm));
        ALL.add(new R("fmodAsync", Rewrites.GW, false, Rewrites.both(FmodAsync::fmodStart, FmodAsync::fmodJoin)));
        ALL.add(new R("shaderWarmup", IntroSkip.GLS, false, ShaderWarmup::shaderWarmup));
        ALL.add(new R("vboQuadFast", VboQuad.CLASS, false, VboQuad::rewrite));
        ALL.add(new R("noLoadFade", LoadScreen.MENU, false, LoadScreen::noMenuFade));
        ALL.add(new R("noLoadingScreen", IntroSkip.GLS, false, LoadScreen::blackFrame));
        ALL.add(new R("noLoadingScreen", LoadScreen.INGAME, false, LoadScreen::noFade));
        ALL.add(new R("noLoadingScreen", Rewrites.GW, false, LoadScreen::noLoadTick));
        ALL.add(new R("noLoadingScreen", "zombie/iso/LightingJNI", false, LoadScreen::litCount));
        ALL.add(new R("itemParamSwitch", ItemParams.ITEM, false, ItemParams::itemParam));
        ALL.add(new R("outlineBox", OutlineBox.OUTLINES, false, OutlineBox::outlines));
        ALL.add(new R("outlineBox", OutlineBox.SLOT, false, OutlineBox::slot));
        ALL.add(new R("characterStateLean", OutlineBox.SLOT, false, Rewrites::characterStateLean));
        ALL.add(new R("mipmapArrays", MipArrays.IMAGEDATA, false, MipArrays::mipmaps));
        ALL.add(new R("luaPrecompile", LuaPrecompile.LUACOMP, false, LuaPrecompile::precompileLoad));
        ALL.add(new R("luaPrecompile", Rewrites.GW, false, LuaPrecompile::precompileStart));
        ALL.add(new R("luaPrecompile", LuaPrecompile.GS, false, LuaPrecompile::precompileStartServer));
        ALL.add(new R("animClipCache", ClipCache.LOADANIM, false, ClipCache::clipCache));
        ALL.add(new R("propIdCache", "zombie/core/properties/PropertyContainer", false, ZombieRewrites::propId));
        ALL.add(new R("vehicleSmooth", "zombie/core/physics/WorldSimulation", false, PhysicsStep::rewrite));
        ALL.add(new R("vehicleSmooth", "zombie/vehicles/BaseVehicle", false, PhysicsStep::rewritePush));
        ALL.add(new R("vehicleChunkGuard", VehicleChunkGuard.WORLD_SIM, false, VehicleChunkGuard::rewriteWorldSim));
        ALL.add(new R("vehicleChunkGuard", VehicleChunkGuard.BASE_VEHICLE, false, VehicleChunkGuard::rewriteVehicle));
        ALL.add(new R("vehiclePartSpread", VehiclePartSpread.CLS, false, VehiclePartSpread::rewrite));
        ALL.add(new R("vehicleSpawnPace", VehicleSpawnPace.ISO_CHUNK, false, VehicleSpawnPace::rewrite));
        ALL.add(new R("corpseNoRagdoll", CorpseRagdoll.CHARACTER, false, CorpseRagdoll::rewrite));
        ALL.add(new R("carPartsInOrder", InOrderMap.PARTS, false, InOrderMap::parts));
        ALL.add(new R("carSearchFast", "zombie/vehicles/BaseVehicle", false, CarSearch.Weave::rewrite));
        ALL.add(new R("hotsaveStaged", HotSaveStages.OWNER, false, HotSaveStages::rewrite));
        ALL.add(new R("hotsaveIntervalSec", HotSaveFast.WORKER, false, HotSaveFast::rewrite));
        ALL.add(new R("corpseFliesCap", CorpseFliesFast.CORPSE_COUNT, false, CorpseFliesFast::rewriteCorpseCount));
        ALL.add(new R("corpseFliesCap", CorpseFliesFast.FLIES_LEVEL, false, CorpseFliesFast::rewriteFliesLevel));
        ALL.add(new R("cutawayFast", MetaBuildingsFast.META_GRID, false, MetaBuildingsFast::rewrite));
        // the world save walks the zone list while the thread that loads chunks adds forage zones to it: both wait for each other
        ALL.add(new R("zoneListTurns", MetaBuildingsFast.META_GRID, false, MetaBuildingsFast::zoneTurns));
        ALL.add(new R("cutawayFast", IsoCellListFast.CLS, false, IsoCellListFast::rewrite));
        ALL.add(new R("cutawayFast", GridSquareListFast.CLS, false, GridSquareListFast::rewrite));
        ALL.add(new R("findItemOnce", ItemContainerFast.CLS, false, ItemContainerFast::rewrite));
        ALL.add(new R("textWidthCache", UiDrawTextFast.UI_ELEMENT, false, UiDrawTextFast::rewrite));
        ALL.add(new R("poolStatsBatched", PoolStats.OWNER, false, PoolStats::rewrite));
        ALL.add(new R("zombieCullSortFast", CullSort.OWNER, false, CullSort::rewrite));
        ALL.add(new R("stateMachineNoIter", StateLevels.OWNER, false, StateLevels::rewrite));
        ALL.add(new R("loaderCpuFixes", LoaderWait.WORLD, false, LoaderWait::world));
        ALL.add(new R("loaderCpuFixes", LoaderWait.STREAMER, false, LoaderWait::streamer));
        ALL.add(new R("loaderCpuFixes", DepthSprites.OWNER, false, DepthSprites::rewrite));
        ALL.add(new R("worldSoundFast", FishNoise.OWNER, false, FishNoise::rewrite));
        ALL.add(new R("playerLosFast", LosFast.PLAYER, false, LosFast::list));
        ALL.add(new R("playerLosFast", LosFast.ZOMBIE, false, LosFast::sneak));
        ALL.add(new R("playerLosFast", LosFast.MOVING, true, LosFast::stamps));
        ALL.add(new R("worldSoundCleanupFast", WorldSounds.OWNER, false, WorldSounds::rewrite));
        ALL.add(new R("hordeSched", pzbutter.horde.HordeSchedRewrites.MOVING, false, pzbutter.horde.HordeSchedRewrites::ecsSwap));   // before EcsFast on IsoMovingObject so separate() gets Fast.ecs and EcsFast rewrites the rest
        ALL.add(new R("ecsLookupFast", ZombieRewrites.CHARACTER, true, ZombieRewrites::stateMachineField));
        for (String c : EcsFast.SITE_CLASSES) ALL.add(new R("ecsLookupFast", c, false, EcsFast::rewrite));
        ALL.add(new R("lightingReadParallel", LightRead.SQUARE, false, LightRead::rewriteSquare));
        ALL.add(new R("lightingReadParallel", LightRead.CELL, false, LightRead::rewriteLoop));
        ALL.add(new R("directBufFast", DirectBufFast.ALLOCATOR, false, DirectBufFast::rewriteAllocator));
        ALL.add(new R("directBufFast", DirectBufFast.WRAPPED, false, DirectBufFast::rewriteWrapped));
        ALL.add(new R("fileQueueFast", FileQueueFast.FS_IMPL, false, FileQueueFast::rewrite));
        ALL.add(new R("asyncChunkSave", AsyncChunkSave.WORLD_STREAMER, false, AsyncChunkSave::rewriteStreamer));
        ALL.add(new R("mpChunkPipeline", MpChunkPipeline.WORLD_STREAMER, false, MpChunkPipeline::rewrite));
        ALL.add(new R("asyncChunkSave", AsyncChunkSave.CHUNK_SAVE, false, AsyncChunkSave::rewriteSaveWorker));
        ALL.add(new R("chunkPreRead", ChunkPreRead.ISO_CHUNK, false, ChunkPreRead::rewrite));
        ALL.add(new R("drivingJoinFast", DrivingJoinFast.CHUNK_MAP, false, DrivingJoinFast::rewriteChunkMap));
        ALL.add(new R("drivingJoinFast", DrivingJoinFast.POLY_MAP, false, DrivingJoinFast::rewritePolyMap));
        ALL.add(new R("modViewpoint", VpTableMiss.CLS, false, VpTableMiss::rewrite));   // F-028
        ALL.add(new R("modViewpoint", VpItemRing.CLS, false, VpItemRing::rewrite));
        ALL.add(new R("vpServerExtraFrames", VpServerFrames.CLS, false, VpServerFrames::rewrite));
        ALL.add(new R("vpDriveAhead", VpDriveAhead.CLS, false, VpDriveAhead::rewrite));
        ALL.add(new R("vpFarDrivePace", VpFarDrivePace.CLS, false, VpFarDrivePace::rewrite));
        ALL.add(new R("vpBudgetHysteresis", VpBudgetHysteresis.BUDGET, false, VpBudgetHysteresis::rewriteBudget));
        ALL.add(new R("vpBudgetHysteresis", VpBudgetHysteresis.WALK, false, VpBudgetHysteresis::rewriteWalk));
        vp("skeletonNanos", VpSkeletonNanos.CLS, VpSkeletonNanos::rewrite);
        vp("relativePathsFast", VpRelativePaths.CLS, VpRelativePaths::rewrite);
        vp("traceLogGuard", VpTraceGuard.CASCADE, VpTraceGuard::rewriteCascade);
        vp("traceLogGuard", VpTraceGuard.LAMPS, VpTraceGuard::rewriteLamps);
        vp("chunkWalkFast", VpChunkWalk.CLS, VpChunkWalk::rewrite);
        vp("drawListFast", VpDrawList.CLS, VpDrawList::rewrite);
        vp("namesInOrder", InOrderMap.UNIFORMS, InOrderMap::uniforms);
        vp("floorPlansDirty", VpFloorPlans.LAYOUTS, VpFloorPlans::rewriteLayouts);
        vp("floorPlansDirty", VpFloorPlans.PLANS, VpFloorPlans::rewritePlans);
        vp("lightsFast", VpLightsFast.CLS, VpLightsFast::rewrite);
        vp("bloodFast", VpBloodFast.CLS, VpBloodFast::rewrite);
        vp("bloodFast", VpBloodFast.LEVEL, VpBloodFast::rewriteLevel);
        vp("entitiesFast", VpEntitiesFast.HEADLIGHTS, VpEntitiesFast::rewriteHeadlights);
        vp("entitiesFast", VpEntitiesFast.CORPSES, VpEntitiesFast::rewriteCorpses);
        vp("entitiesFast", VpEntitiesFast.SOUND, VpEntitiesFast::rewriteSound);
        vp("meshesFast", VpMeshesFast.CLS, VpMeshesFast::rewrite);
        if (AddonGate.shippedOn("vp", "glProgramFast")) ALL.add(new R("modViewpoint", VpGlProgramFast.CLS, false, VpGlProgramFast::rewrite));
        if (AddonGate.shippedOn("vp", "readbacksMapped")) {
            for (String c : VpReadbacks.READERS) ALL.add(new R("modViewpoint", c, false, (b, l) -> VpReadbacks.rewriteReader(b, l, c)));
            ALL.add(new R("modViewpoint", VpReadbacks.FLASH, false, VpReadbacks::rewriteFlash));
            ALL.add(new R("modViewpoint", VpReadbacks.AIR, false, VpReadbacks::rewriteAir));
        }
        if (AddonGate.shippedOn("vp", "uniformsKept")) ALL.add(new R("modViewpoint", VpUniformsKept.CLS, false, VpUniformsKept::rewrite));
        vp("modelPassFast", VpModelPassFast.PASS, VpModelPassFast::rewritePass);
        vp("modelPassFast", VpModelPassFast.BATCHES, VpModelPassFast::rewriteBatches);
        if (GlPops.MORE) ALL.add(new R("modViewpoint", "viewpoint/render/SnowLayer", false, (b, l) -> Edit.in(b, l, "viewpoint/render/SnowLayer", "laysReliefFlat", Edit.at(1, Edit.call("org/lwjgl/opengl/GL30", "glGetFragDataLocation", "(ILjava/lang/CharSequence;)I"),
            (cb, e, n) -> cb.invokestatic(java.lang.constant.ClassDesc.of("pzbutter.VpGlShadow"), "output", ((java.lang.classfile.instruction.InvokeInstruction) e).typeSymbol())))));
        ALL.add(new R("modViewpointVehicleHandling", VhContacts.CONTACTS, false, VhContacts::contacts));   // C-372
        ALL.add(new R("modViewpointVehicleHandling", VhContacts.SURFACE, false, VhContacts::surface));
        ALL.add(new R("modViewpointVehicleHandling", VhContacts.WORLD, false, VhContacts::world));
        ALL.add(new R("modViewpointVehicleHandling", VhBeams.BODY, false, VhBeams::solve));   // C-568
        ALL.add(new R("modViewpointVehicleHandling", VhContacts.WORLD, false, VhGround::project));   // C-570
        ALL.add(new R("modViewpointVehicleHandling", VhContacts.CARS, false, VhContacts::cars));   // C-571
        ALL.add(new R("modViewpointVehicleHandling", VhSteps.CLS, false, VhSteps::advance));   // C-564
        ALL.add(new R("modMegapack", ModMegapack.INDIE_LOADER, false, ModMegapack::rewrite));
        ALL.add(new R("ghostChunk", GhostChunk.ISO_CHUNK, false, GhostChunk::rewrite));
        ALL.add(new R("kinematicCoast", KinematicCoast.ISO_ZOMBIE, false, KinematicCoast::rewrite));
        ALL.add(new R("hordeZState", pzbutter.horde.HordeRewrites.ZOMBIE, true, pzbutter.horde.HordeRewrites::hordeField));
        ALL.add(new R("hordePerf", "zombie/core/Core", false, pzbutter.horde.HordePerfRewrites::coreStartFrameUI));
        ALL.add(new R("hordePerf", "zombie/core/Core", false, pzbutter.horde.HordePerfRewrites::coreEndFrameUI));
        ALL.add(new R("hordePerf", "zombie/ui/UIManager", false, pzbutter.horde.HordePerfRewrites::uiManagerRender));
        ALL.add(new R("hordePerf", "zombie/iso/IsoChunk", false, pzbutter.horde.HordePerfRewrites::chunkBloodSplat));
        ALL.add(new R("hordePerf", "zombie/iso/fboRenderChunk/FBORenderCell", false, pzbutter.horde.HordePerfRewrites::bloodSplatCall));
        ALL.add(new R("hordePerf", "zombie/iso/objects/IsoMannequin", false, pzbutter.horde.HordePerfRewrites::mannequinRender));
        ALL.add(new R("hordeTab", "se/krka/kahlua/j2se/KahluaTableImpl", false, pzbutter.horde.HordePerfRewrites::kahluaTable));
        for (var e : pzbutter.horde.HordeOpen.plan().entrySet())
            ALL.add(new R("hordeOpen", e.getKey(), true, (bytes, l) -> pzbutter.horde.HordeOpen.widen(e.getKey(), e.getValue(), bytes, l)));
    }

    /** Rewrites keyed by class name so each transformed class pays a map lookup, not a scan of ALL (207 entries). */
    private static final Map<String, List<R>> BY_CLASS = byClass();

    private static Map<String, List<R>> byClass() {
        Map<String, List<R>> m = new java.util.HashMap<>();
        for (R r : ALL) m.computeIfAbsent(r.cls(), k -> new ArrayList<>(2)).add(r);
        for (Map.Entry<String, List<R>> e : m.entrySet()) e.setValue(List.copyOf(e.getValue()));
        return java.util.Map.copyOf(m);
    }

    public static List<R> forClass(String cls) {
        List<R> out = BY_CLASS.get(cls);
        return out == null ? List.of() : out;
    }

    /** The method with this name and descriptor, or null. */
    static MethodModel method(ClassModel m, String name, String desc) {
        return m.methods().stream()
            .filter(x -> x.methodName().equalsString(name) && x.methodType().equalsString(desc))
            .findFirst().orElse(null);
    }

    /** The parsed class when its internal name is {@code cls}, else null (a rewrite's first line: wrong class means stock). */
    static ClassModel parseAs(byte[] bytes, String cls) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(bytes);
        return m.thisClass().asInternalName().equals(cls) ? m : null;
    }

    /** How many code elements in the whole class satisfy {@code anchor}: a rewrite proceeds only on the exact count it expects. */
    static int count(ClassModel m, java.util.function.Predicate<java.lang.classfile.CodeElement> anchor) {
        int n = 0;
        for (MethodModel mm : m.methods()) if (mm.code().isPresent()) for (var e : mm.code().get().elementList()) if (anchor.test(e)) n++;
        return n;
    }

    /**
     * Every call of {@code call} ({@code owner.name(desc)ret}, owner with slashes) in {@code method} (null: every method) of {@code cls}
     * becomes a call of the static {@code hookClass.hook}, which takes the receiver first (none for a static call), then the arguments.
     */
    static BiFunction<byte[], ClassLoader, byte[]> swap(String cls, String method, String call, int expected, String hookClass, String hook) {
        int dot = call.indexOf('.'), paren = call.indexOf('(');
        String owner = call.substring(0, dot), name = call.substring(dot + 1, paren), desc = call.substring(paren);
        var target = java.lang.constant.ClassDesc.of(hookClass.replace('/', '.'));
        var plain = java.lang.constant.MethodTypeDesc.ofDescriptor(desc);
        var withReceiver = plain.insertParameterTypes(0, java.lang.constant.ClassDesc.ofInternalName(owner));
        return (bytes, loader) -> Edit.in(bytes, loader, cls, method, Edit.at(expected, Edit.call(owner, name, desc),
            (cb, e, _) -> cb.invokestatic(target, hook, ((java.lang.classfile.instruction.InvokeInstruction) e).opcode() == java.lang.classfile.Opcode.INVOKESTATIC ? plain : withReceiver)));
    }

    /** The class with {@code ct} applied to every method body {@code which} accepts (null: all). */
    static byte[] apply(ClassModel m, ClassLoader loader, java.util.function.Predicate<MethodModel> which, java.lang.classfile.CodeTransform ct) {
        return FastTransform.classFile(loader).transformClass(m, java.lang.classfile.ClassTransform.transformingMethodBodies(which == null ? x -> true : which, ct));
    }

    static final String GW = "zombie/GameWindow";
    static final String ISOWORLD = "zombie/iso/IsoWorld", MAINSCREEN = "zombie/gameStates/MainScreenState";   // several classes rewrite these

    /** The boot screen hears the first stage too ("Loading Mods" begins before Main.main has armed a hook). */
    static byte[] loadingText(byte[] cf, ClassLoader loader) {
        return Edit.in(cf, loader, GW, "DoLoadingText(Ljava/lang/String;)V", Edit.start(cb -> cb.aload(0).invokestatic(java.lang.constant.ClassDesc.of("pzbutter.BootScreen"), "first",
            java.lang.constant.MethodTypeDesc.ofDescriptor("(Ljava/lang/String;)V"))));
    }

    /** Two passes over one class as one rewrite: both apply or neither does (a half-applied key would leave the game inconsistent). */
    static java.util.function.BiFunction<byte[], ClassLoader, byte[]> both(java.util.function.BiFunction<byte[], ClassLoader, byte[]> a, java.util.function.BiFunction<byte[], ClassLoader, byte[]> b) {
        return (cf, l) -> { byte[] x = a.apply(cf, l); return x == null ? null : b.apply(x, l); };
    }

    /**
     * characterStateLean (C-416): around each character the game saves all 20 groups of drawing state. devGlAttribProbe saw nine states change; these
     * are the groups they and the calls inside belong to: current colour, polygon, depth, stencil, viewport, transform, enables, colour buffer, texture,
     * scissor. Left out: points, lines, stipple, pixel transfer, lighting, fog, accumulation, hints, evaluators, lists, multisample.
     */
    static final int CHARACTER_GROUPS = 0x1 | 0x8 | 0x100 | 0x400 | 0x800 | 0x1000 | 0x2000 | 0x4000 | 0x40000 | 0x80000;

    static byte[] characterStateLean(byte[] bytes, ClassLoader loader) {
        return Edit.in(bytes, loader, OutlineBox.SLOT, "performRenderCharacter", Edit.at(1, Edit.constant(0xFFFFF), (cb, _, _) -> cb.loadConstant(CHARACTER_GROUPS)));
    }
}
