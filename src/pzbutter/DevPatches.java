package pzbutter;

/** Plan 13 dev hooks (devMark, devScene, ...). */
@On(Threads.Kind.ANY)
public final class DevPatches {
    private DevPatches() {}

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.gameStates.IngameState", methodName = "enter")
    @Uses({"devScene", "devMark"})
    public static class IngameEnter {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter() {
            if (!SceneDriver.guard.on && !SceneDriver.sceneSet()) return;
            try { SceneDriver.onWorldReady(); } catch (Throwable t) { SceneDriver.guard.fail(t); }
        }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.gameStates.IngameState", methodName = "exit")
    @Uses({"devScene"})
    public static class IngameExit {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter() {
            try { SceneDriver.onWorldExit(); } catch (Throwable t) { SceneDriver.guard.fail(t); }
        }
    }

    /** Diagnostic: who removes the drive scene's car from the world (prints one stack trace for that car only). */
    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.vehicles.BaseVehicle", methodName = "removeFromWorld")
    @Uses({"devScene"})
    public static class VehicleRemoved {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.This Object self) {
            if (SceneDrive.watched == null || SceneDrive.watched != self) return;
            try {
                SceneDrive.watched = null;
                Log.say("devScene drive: car removed from world by:");
                new Throwable().printStackTrace(System.out);
            } catch (Throwable t) { SceneDriver.guard.fail(t); }
        }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.gameStates.GameLoadingState", methodName = "update")
    @Uses({"devAutoContinue"})
    public static class GameLoadingUpdate {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.This Object self) {
            try { DevAutoBoot.clickToStart(self); } catch (Throwable t) { DevAutoBoot.guard.fail(t); }
        }
    }


    /**
     * Diagnostic: who pauses a scene. On the full list something sets game speed 0 on every frame of the settle
     * (823 re-pauses in one S4 run); the first three calls during a scene print their Lua and Java callers.
     */
    public static int pauseTraces;
    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.ui.SpeedControls", methodName = "SetCurrentGameSpeed")
    @Uses({"devScene"})
    public static class SpeedSet {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Argument(0) int speed) {
            if (speed != 0 || pauseTraces >= 3 || !SceneDriver.sceneSet() || !SceneDriver.guard.on) return;
            try {
                pauseTraces++;
                StringBuilder sb = new StringBuilder(Log.PREFIX + "devScene: speed 0 set by:");
                String[] lua = zombie.Lua.LuaManager.getLuaStackTraceStrings(zombie.Lua.LuaManager.thread.getCurrentCoroutine());
                if (lua != null) for (String l : lua) sb.append("\n  lua ").append(l);
                StackTraceElement[] java = new Throwable().getStackTrace();
                for (int i = 1; i < Math.min(java.length, 9); i++) sb.append("\n  java ").append(java[i]);
                System.out.println(sb);
            } catch (Throwable t) { SceneDriver.guard.fail(t); }
        }
    }

    /** isKeyDown(int) only: strictMatch makes ZombieBuddy match the advice's argument list exactly (as GpuPatches.GenTextures relies on). */
    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.input.GameKeyboard", methodName = "isKeyDown", strictMatch = true)
    @Uses({"devScene"})
    public static class KeyDown {
        @me.zed_0xff.zombie_buddy.Patch.OnExit
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Argument(0) int key,
                                @me.zed_0xff.zombie_buddy.Patch.Return(readOnly = false) boolean ret) {
            if (VirtualKeys.heldCount == 0) return;
            try { if (VirtualKeys.held(key)) ret = true; } catch (Throwable t) { SceneDriver.guard.fail(t); }
        }
    }

    /** The scene player's god mode: PlayerCheats.isSet is false whenever the game is not in debug, a client or a server, whatever the cheat set holds. */
    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.characters.PlayerCheats", methodName = "isSet")
    @Uses({"devScene"})
    public static class GodModeSet {
        @me.zed_0xff.zombie_buddy.Patch.OnExit
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.This Object self,
                                @me.zed_0xff.zombie_buddy.Patch.Argument(0) Object cheat,
                                @me.zed_0xff.zombie_buddy.Patch.Return(readOnly = false) boolean ret) {
            if (ret || self != SceneDriver.godCheats()) return;
            if (cheat == zombie.characters.CheatType.GOD_MODE) ret = true;
        }
    }

    /** The recorder's scratch state stands in for the populating state on a thread that is recording (DrawRecorder). */   // @dev-begin
    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.core.sprite.SpriteRendererStates", methodName = "getPopulatingActiveState")
    @Uses({"devBakeRecordCheck"})
    public static class RecorderState {
        @me.zed_0xff.zombie_buddy.Patch.OnExit(suppress = Throwable.class)
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Return(readOnly = false) zombie.core.sprite.GenericSpriteRenderState ret) {
            if (DrawRecorder.open.get() == 0) return;
            try {
                zombie.core.sprite.GenericSpriteRenderState s = DrawRecorder.state();
                if (s != null) ret = s;
            } catch (Throwable t) { DrawRecorder.guard.fail(t); }
        }
    }

    /** A recording thread dedupes GL state commands against its own copy of the game's cache (DrawRecorder.glSet). */
    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.core.opengl.IOpenGLState", methodName = "set")
    @Uses({"devBakeRecordCheck"})
    public static class RecorderGlState {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter(skipOn = true)
        public static boolean enter(@me.zed_0xff.zombie_buddy.Patch.This Object self, @me.zed_0xff.zombie_buddy.Patch.Argument(0) Object value) {
            return DrawRecorder.glSet(self, value);
        }
    }

    /**
     * devBakeRecordCheck's unit source (C-005 10.2a): each floor draw of a chunk bake. After the stock call, the same call is made
     * again recorded and spliced, and the two draw lists are compared.
     */
    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderFloor", strictMatch = true)
    @Uses({"devBakeRecordCheck"})
    public static class FloorCheck {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("start") int start) {
            start = DrawRecorder.floorStart();
        }

        @me.zed_0xff.zombie_buddy.Patch.OnExit(suppress = Throwable.class)
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.This Object self,
                                @me.zed_0xff.zombie_buddy.Patch.Argument(0) zombie.iso.IsoGridSquare square,
                                @me.zed_0xff.zombie_buddy.Patch.Local("start") int start) {
            if (start >= 0) DrawRecorder.floorCheck(self, square, start);
        }
    }

    /** devBakeRecordCheck on the see-through pass (Task 2.9): each object a worker may draw is drawn again recorded, and the draws compared. */
    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderMinusFloor_NotDoorOrWall", strictMatch = true)
    @Uses({"devBakeRecordCheck"})
    public static class ObjectCheck {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.This Object self,
                                 @me.zed_0xff.zombie_buddy.Patch.Argument(0) zombie.iso.IsoObject object,
                                 @me.zed_0xff.zombie_buddy.Patch.Local("start") int start) {
            start = DrawRecorder.objectStart(self, object);
        }

        @me.zed_0xff.zombie_buddy.Patch.OnExit(suppress = Throwable.class)
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.This Object self,
                                @me.zed_0xff.zombie_buddy.Patch.Argument(0) zombie.iso.IsoObject object,
                                @me.zed_0xff.zombie_buddy.Patch.Local("start") int start) {
            if (start >= 0) DrawRecorder.objectCheck(self, object, start);
        }
    }   // @dev-end

    /** F12 probe (tileVertexDepth): how many per-tile depth shader starts the stock draws make, logged once a minute (devTileStartCount). */   // @dev-begin
    public static volatile long tileStarts, tileStartsSeam, nextTileStartLogNs;

    /** A dev probe's switch, read once: the advice is applied whatever the key says, so each probe checks first. */
    private static Boolean tileOn, shaderOn, runOn;

    private static boolean probe(String key) {
        Boolean b = switch (key) { case "devTileStartCount" -> tileOn; case "devShaderCompileTime" -> shaderOn; default -> runOn; };
        if (b == null) {
            b = Settings.flag(key);
            switch (key) { case "devTileStartCount" -> tileOn = b; case "devShaderCompileTime" -> shaderOn = b; default -> runOn = b; }
        }
        return b;
    }

    public static void tileStart(boolean second) {
        try {
            if (!probe("devTileStartCount")) return;
            if (second) tileStartsSeam++; else tileStarts++;
            long now = System.nanoTime();
            if (now < nextTileStartLogNs) return;
            if (nextTileStartLogNs != 0) Log.say("devTileStartCount: " + tileStarts + " startTileDepthShader and " + tileStartsSeam + " startTileDepthShader2 calls in the last minute (stock: one shader start with four uniforms each)");
            nextTileStartLogNs = now + 60_000_000_000L;
            tileStarts = tileStartsSeam = 0;
        } catch (Throwable t) { /* never throws */ }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.sprite.IsoSprite", methodName = "startTileDepthShader")
    @Uses({"devTileStartCount"})
    public static class TileStart1 {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter() { tileStart(false); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.sprite.IsoSprite", methodName = "startTileDepthShader2")
    @Uses({"devTileStartCount"})
    public static class TileStart2 {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter() { tileStart(true); }
    }

    /** Shader compile and link time on every thread, logged at most every 20 s (devShaderCompileTime): sizes a compiled-program cache. */
    static final java.util.concurrent.atomic.AtomicLong compileNs = new java.util.concurrent.atomic.AtomicLong(), linkNs = new java.util.concurrent.atomic.AtomicLong(),
        compiles = new java.util.concurrent.atomic.AtomicLong(), links = new java.util.concurrent.atomic.AtomicLong();
    static volatile long nextShaderLogNs;

    public static void shaderDone(boolean link, long start) {
        try {
            if (!probe("devShaderCompileTime")) return;
            long now = System.nanoTime();
            (link ? linkNs : compileNs).addAndGet(now - start);
            (link ? links : compiles).incrementAndGet();
            if (now < nextShaderLogNs) return;
            nextShaderLogNs = now + 20_000_000_000L;
            Log.say("devShaderCompileTime: " + compiles.get() + " glCompileShader " + compileNs.get() / 1_000_000 + " ms, " + links.get() + " glLinkProgram " + linkNs.get() / 1_000_000 + " ms (on " + Thread.currentThread().getName() + ")");
        } catch (Throwable t) { /* never throws */ }
    }   // @dev-end

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.IsoChunk", methodName = "doLoadGridsquare")   // @dev-begin
    @Uses({"devLootTiming"})
    public static class LootJoin {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("start") long start) { start = LootTiming.begin(); }

        @me.zed_0xff.zombie_buddy.Patch.OnExit
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("start") long start) { LootTiming.done(LootTiming.JOIN, start); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.IsoChunk", methodName = "loadGridSquareIfNeeded")
    @Uses({"devLootTiming"})
    public static class LootSquare {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("start") long start) { start = LootTiming.begin(); }

        @me.zed_0xff.zombie_buddy.Patch.OnExit
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("start") long start) { LootTiming.done(LootTiming.SQUARE, start); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.inventory.ItemPickerJava", methodName = "fillContainer")
    @Uses({"devLootTiming"})
    public static class LootRoll {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("start") long start) { start = LootTiming.begin(); }

        @me.zed_0xff.zombie_buddy.Patch.OnExit
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("start") long start) { LootTiming.done(LootTiming.ROLL, start); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.randomizedWorld.randomizedBuilding.RandomizedBuildingBase", methodName = "ChunkLoaded")
    @Uses({"devLootTiming"})
    public static class LootStory {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("start") long start) { start = LootTiming.begin(); }

        @me.zed_0xff.zombie_buddy.Patch.OnExit
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("start") long start) { LootTiming.done(LootTiming.STORY, start); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "org.lwjgl.opengl.GL20", methodName = "glCompileShader")
    @Uses({"devShaderCompileTime"})
    public static class ShaderCompile {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("start") long start) { start = System.nanoTime(); }

        @me.zed_0xff.zombie_buddy.Patch.OnExit
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("start") long start) { shaderDone(false, start); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "org.lwjgl.opengl.GL20", methodName = "glLinkProgram")
    @Uses({"devShaderCompileTime"})
    public static class ShaderLink {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("start") long start) { start = System.nanoTime(); }

        @me.zed_0xff.zombie_buddy.Patch.OnExit
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("start") long start) { shaderDone(true, start); }
    }   // @dev-end

    /** devRunCount (C-216): state-run breaks of the SpriteRenderer by reason; "tex mergeable" = a different Texture object on the same GL texture. */   // @dev-begin
    static long runCalls, runBreaks, runTexBreaks, runTexMergeable, nextRunLogNs;

    /** devRunCount by draw layer (C-238): the outermost layer method on the stack names the layer; 0 = anything else (UI, shadows, models). */
    static final String[] LAYERS = {"other", "floor", "minusFloor", "items", "corpses", "blood", "translucent", "moving"};
    static int layer;
    static final long[] layCalls = new long[8], layBreaks = new long[8], layTexBreaks = new long[8], layMergeable = new long[8];

    /** C-240: every 1024th quad outside the layer methods names the first six callers outside the sprite plumbing; the top ones are logged a minute. */
    static final java.util.HashMap<String, long[]> otherCallers = new java.util.HashMap<>();

    static void sampleOther() {
        String key = StackWalker.getInstance().walk(st -> st
            .filter(f -> !f.getClassName().startsWith("zombie.core.SpriteRenderer") && !f.getClassName().startsWith("zombie.core.textures.Texture")
                && !f.getClassName().startsWith("zombie.core.sprite") && !f.getClassName().startsWith("pzbutter."))
            .limit(6).map(f -> f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1) + "." + f.getMethodName())
            .collect(java.util.stream.Collectors.joining(" < ")));
        otherCallers.computeIfAbsent(key, k -> new long[1])[0]++;
    }

    static void logOther() {
        var top = otherCallers.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0])).limit(8).toList();
        var sb = new StringBuilder("devRunCount other callers (samples of 1 in 1024 quads):");
        for (var e : top) sb.append("  ").append(e.getValue()[0]).append(' ').append(e.getKey());
        Log.say(sb.toString());
        otherCallers.clear();
    }

    public static int layerIn(int l) {
        try { return layer == 0 && probe("devRunCount") ? (layer = l) : -1; } catch (Throwable t) { return -1; }
    }

    public static void layerOut(int token) { if (token > 0) layer = 0; }
    static java.lang.invoke.VarHandle curTex0;
    static boolean curTex0Tried;

    public static void runChecked(Object self, zombie.core.textures.Texture t0, boolean broke) {
        try {
            if (!probe("devRunCount")) return;
            runCalls++;
            int l = layer;
            layCalls[l]++;
            if (l == 0 && (layCalls[0] & 1023) == 0) sampleOther();
            if (broke) {
                runBreaks++;
                layBreaks[l]++;
                if (!curTex0Tried) { curTex0Tried = true; curTex0 = Game.field(self.getClass(), "currentTexture0", zombie.core.textures.Texture.class); }
                var cur = curTex0 == null ? null : (zombie.core.textures.Texture) curTex0.get(self);
                if (cur != t0) {
                    runTexBreaks++;
                    layTexBreaks[l]++;
                    if (cur != null && t0 != null && cur.getTextureId() != null && cur.getTextureId() == t0.getTextureId()) { runTexMergeable++; layMergeable[l]++; }
                }
            }
            long now = System.nanoTime();
            if (now < nextRunLogNs) return;
            if (nextRunLogNs != 0) Log.say("devRunCount: " + runCalls + " quads, " + runBreaks + " state runs, " + runTexBreaks + " of them from a changed texture object, " + runTexMergeable + " of those on the same GL texture (mergeable), in the last minute");
            if (nextRunLogNs != 0) {
                var sb = new StringBuilder("devRunCount by layer (quads/state runs/changed-texture runs/mergeable):");
                for (int i = 0; i < LAYERS.length; i++) sb.append(' ').append(LAYERS[i]).append(' ').append(layCalls[i]).append('/').append(layBreaks[i]).append('/').append(layTexBreaks[i]).append('/').append(layMergeable[i]);
                Log.say(sb.toString());
                logOther();
            }
            nextRunLogNs = now + 60_000_000_000L;
            runCalls = runBreaks = runTexBreaks = runTexMergeable = 0;
            java.util.Arrays.fill(layCalls, 0); java.util.Arrays.fill(layBreaks, 0); java.util.Arrays.fill(layTexBreaks, 0); java.util.Arrays.fill(layMergeable, 0);
        } catch (Throwable t) { /* never throws */ }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.core.SpriteRenderer$RingBuffer", methodName = "isStateChanged")
    @Uses({"devRunCount"})
    public static class RunCount {
        @me.zed_0xff.zombie_buddy.Patch.OnExit(suppress = Throwable.class)
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.This Object self, @me.zed_0xff.zombie_buddy.Patch.Argument(3) zombie.core.textures.Texture t0,
                                @me.zed_0xff.zombie_buddy.Patch.Return boolean broke) { runChecked(self, t0, broke); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderFloor")
    @Uses({"devRunCount"})
    public static class LayerFloor {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { l = DevPatches.layerIn(1); }

        @me.zed_0xff.zombie_buddy.Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { DevPatches.layerOut(l); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderMinusFloor")
    @Uses({"devRunCount"})
    public static class LayerMinusFloor {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { l = DevPatches.layerIn(2); }

        @me.zed_0xff.zombie_buddy.Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { DevPatches.layerOut(l); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderWorldInventoryObjects")
    @Uses({"devRunCount"})
    public static class LayerItems {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { l = DevPatches.layerIn(3); }

        @me.zed_0xff.zombie_buddy.Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { DevPatches.layerOut(l); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderCorpses")
    @Uses({"devRunCount"})
    public static class LayerCorpses {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { l = DevPatches.layerIn(4); }

        @me.zed_0xff.zombie_buddy.Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { DevPatches.layerOut(l); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderOneLevel_Blood")
    @Uses({"devRunCount"})
    public static class LayerBlood {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { l = DevPatches.layerIn(5); }

        @me.zed_0xff.zombie_buddy.Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { DevPatches.layerOut(l); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderTranslucentObjects")
    @Uses({"devRunCount"})
    public static class LayerTranslucent {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { l = DevPatches.layerIn(6); }

        @me.zed_0xff.zombie_buddy.Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { DevPatches.layerOut(l); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderTranslucentFloorObjects")
    @Uses({"devRunCount"})
    public static class LayerTranslucentFloor {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { l = DevPatches.layerIn(6); }

        @me.zed_0xff.zombie_buddy.Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { DevPatches.layerOut(l); }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderMovingObjects")
    @Uses({"devRunCount", "hordeAtlas", "hordeFirst", "hordeMdl", "hordeRender", "hordeThin", "hordeTurn"})
    public static class LayerMoving {
        /** The horde crowd's pass first (one patch per method): its answer skips the game's; the layer counter brackets either. */
        @me.zed_0xff.zombie_buddy.Patch.OnEnter(skipOn = true)
        public static boolean enter(@me.zed_0xff.zombie_buddy.Patch.This Object self, @me.zed_0xff.zombie_buddy.Patch.Local("l") int l) {
            l = DevPatches.layerIn(7);
            return pzbutter.horde.HordeHooks.renderMoving(self);
        }

        @me.zed_0xff.zombie_buddy.Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@me.zed_0xff.zombie_buddy.Patch.Local("l") int l) { DevPatches.layerOut(l); }
    }

    /** C-242: the first poisoned (null) entry of a sprite state's postRender list, logged once; nulls are dropped so the frame does not repeat its NPE for ever. */
    private static Boolean nullGuardOn;
    private static volatile boolean nullGuardSaid;

    public static void nullGuard(java.util.List<?> l) {
        try {
            if (nullGuardOn == null) nullGuardOn = Settings.flag("devSpriteNullGuard");
            if (!nullGuardOn || l == null) return;
            int first = -1, n = 0;
            for (int i = 0; i < l.size(); i++) if (l.get(i) == null) { if (first < 0) first = i; n++; }
            if (n == 0) return;
            if (!nullGuardSaid) {
                nullGuardSaid = true;
                Log.say("devSpriteNullGuard: " + n + " null entries in a list of " + l.size() + " (first at " + first + "), thread " + Thread.currentThread().getName()
                    + ", before " + (first > 0 ? String.valueOf(l.get(first - 1)) : "-") + ", after " + (first + 1 < l.size() ? String.valueOf(l.get(first + 1)) : "-"));
                new Throwable("devSpriteNullGuard stack").printStackTrace(System.out);
            }
            l.removeIf(java.util.Objects::isNull);
        } catch (Throwable t) { /* diagnostic only */ }
    }

    @me.zed_0xff.zombie_buddy.Patch(className = "zombie.core.sprite.GenericSpriteRenderState", methodName = "clearSprites")
    @Uses({"devSpriteNullGuard"})
    public static class SpriteNullGuard {
        @me.zed_0xff.zombie_buddy.Patch.OnEnter
        public static void enter(@me.zed_0xff.zombie_buddy.Patch.Argument(0) java.util.List<?> l) { DevPatches.nullGuard(l); }
    }   // @dev-end
}
