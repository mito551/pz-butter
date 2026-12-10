# 02 — Cross-feature matrix

Rows = the 17 feature buckets from `tools/featmatrix.tsv` (`class` column; 249 validated rows).
Columns = the shared surfaces a feature can touch. A cell is the number of distinct hooks that bucket has on that surface, followed by the hooking classes.

Every hook below was read. Where a hook lives in a `*Patches` class whose guards are declared in a sibling class (e.g. `GlPatches` handlers read `GlCounts.guard`), the owning guard is named.

## 1. How the matrix was built

- Feature → bucket: `tools/featmatrix.tsv` `class` column.
- Hook → feature: `@Patch(...)` className/methodName in a holder class, cross-referenced with the `Guard` names the file reads (`new Guard("...")` or `X.guard.on`), then mapped through featmatrix's `keys_on` column.
- Counts are per **distinct hook holder**, not per annotation.

## 2. Event surfaces — every handler on the same event

### 2.1 `zombie.GameWindow.frameStep` — 1 holder, 16 calls

`src/pzbutter/Patches.java:14-19`. Single `@Patch` holder `Frame`, no guard of its own; fan-out is a hand-written list.

`@Patch.OnEnter` — `Patches.java:14-17`:
| # | Call | Owning bucket |
|---|---|---|
| 1 | `LuaPatches.onFrameYield` | Lua runtime |
| 2 | `DeliveryPatches.onFrameGate` | frame pacing / delivery |
| 3 | `FrameClock.enter` | frame pacing / delivery |
| 4 | `DeliveryPatches.onFrameStarted` | frame pacing / delivery |
| 5 | `LuaBudget.frameStart` | Lua runtime |

`@Patch.OnExit(onThrowable=Throwable.class, suppress=Throwable.class)` — `Patches.java:18-19`:
| # | Call | Owning bucket | Gate on entry |
|---|---|---|---|
| 1 | `FrameClock.exit` | frame pacing | own guard |
| 2 | `DeliveryPatches.onFrameEnd` | frame pacing | `InputLatch.guard.on` inside |
| 3 | `LuaBudget.frameEnd` | Lua runtime | own guard |
| 4 | `LuaBoundary.frameEnd` | diagnostic | own guard |
| 5 | `LuaPatches.onFrameEndFiles` | Lua runtime | own guard |
| 6 | `Quality.onFrame` | frame pacing (`qualityGovernor`) | `!guard.on \|\| game == null` → return |
| 7 | `MemoryCare.onFrame` | frame pacing | `!softGuard.on && !gcGuard.on` → return |
| 8 | `LogPatches.onFrameEnd` | user-facing (`logDedupe`) | `LogDedupe.due(now)` 2 field reads |
| 9 | `ZombiePatches.onFrameEnd` | zombie sim | 4-call prologue, then guard check |
| 10 | `LuaZombie.frameEnd` | Lua runtime | `if (LuaZombie.on)` at call site |
| 11 | `Census.frameEnd` | diagnostic | `if (Census.guard.on)` at call site + 1-min gate |

**Verdict: no finding.** All 11 exit handlers early-return on a cheap guard read; worst prologue is `ZombiePatches.onFrameEnd` (`ZbAccess.secondPass` field read, `DevMarks.poll()` first-line-guarded, two boolean getters). No per-frame allocation found. Do not propose a dispatch table — a table adds an indirection the JIT already folds.

### 2.2 `zombie.iso.IsoChunk.loadInMainThread` — 4 holders in ONE file

All in `src/pzbutter/StreamPatches.java`, all bucket **chunk streaming / handoff**:
| Line | Holder | Guard | Enter does | Exit does |
|---|---|---|---|---|
| 90 | `RecalcMemoWindow` | `RecalcMemo.guard` | `RecalcMemo.enter(chunk)` | `RecalcMemo.exit(chunk)` |
| 115 | `DeferWindow` | `RecalcDefer.guard` | `RecalcDefer.enter(chunk)` | `RecalcDefer.exit(chunk)` |
| 125 | `PairWindow` | `PairMemo.guard` | `PairMemo.enter(chunk)` | `PairMemo.exit(chunk)` |
| 135 | `BorderWindow` | `BorderBits.guard` | `BorderBits.enter(chunk)` (early-returns unless a completed job exists) | `BorderBits.exit(chunk)` |

Four separate enter/exit pairs on one method. Each of the three memo windows (`RecalcMemo.java:62-105`, `RecalcDefer.java:83-105`, `PairMemo.java:78-99`) is the same shape: synchronized `volatile Thread owner`, `int depth`, nesting counter, `Boolean ready` lazy check, `resetForTest`. `BorderBits` (`BorderBits.java:323-341`) is different (owner/joining/current tri-state).

→ **Consolidation candidate M1** (one holder, one enter/exit, four guarded bodies) and **M2** (one shared `Window` class for the three memos).

### 2.3 Other duplicated patch points (25 pairs, 411 annotations / 379 unique)

| Method | Holders | Note |
|---|---|---|
| `ZomboidFileSystem.loadMod` ×4 | `BootDirPatches:137` LoadModHash, `BootPatches:28` Mod, `LoadPatches:364` ProgressMod, `ModScanPatches:213` ModScan | 3 of 4 do file-name bookkeeping — **M3** |
| `LuaManager.LoadDirBase` ×3 | `BootDirPatches:98`, `LateGlobals:65`, `LuaPatches:348` | boot progress vs Lua load gate |
| `IngameState.enter` ×3 | `BootDirPatches:123`, `WorldPatches:288`, `DeliveryPatches:696` | three buckets on one lifecycle edge |
| `GL20.glUseProgram` ×2 | `GpuPatches:517` (uniformCache), `GpuPatches:714` (NoSync) — **same file** | **M4** |
| `GL11.glActiveTexture`/`glBindTexture`/`GL15.glBindBuffer`/`glBindFramebuffer`/`glViewport`/`glLinkProgram`/`glDeleteBuffers` ×2 each | `GlPatches` (GlCounts) + `GpuPatches` (NoSync) | two features on one hook point, **not** duplicated logic |
| `IsoChunkMap.updateInternal` ×2 | `StreamPatches:70` ChunkUpdate, `:145` BorderPrepare | same bucket |
| `UIElement.update` ×2 | `UiPatches:100`, `:374` — same file | |
| `ZomboidFileSystem.loadMods` ×2 | `BootDirPatches:68`, `LuaPatches:341` | |
| `MainScreenState.enter` ×2 | `BootDirPatches:114`, `BootPatches:61` | |
| `LuaManager.RunLua` ×2 | `BootPatches:34`, `LoadPatches:379` | boot progress vs load gate |
| `ScriptManager.LoadFile` ×2 | `BootPatches:40`, `LoadPatches:371` | same split |
| `GameWindow.mainThreadStep` ×2 | `CpuPatches:75`, `DeliveryPatches:567` | |
| `LightingThread.runInner` ×2 | `CpuPatches:113`, `TelemetryPatches:51` | |
| `LuaEventManager.triggerEvent` ×2 | `SquareDeferPatches:19`, `LuaPatches:471` | |
| `MethodCaller.call` ×2 | `UiPatches:213`, `LuaPatches:1061` | |
| `MovingObjectUpdateScheduler.update` ×2 | `ZombiePatches:463`, `PipePatches:10` | |

**Column rule: any column with 3+ features is a consolidation candidate.** Qualifying columns:
`frameStep` (6 buckets, but justified — see 2.1), `IsoChunk.loadInMainThread` (1 bucket, 4 holders → candidate), `ZomboidFileSystem.loadMod` (3 buckets → candidate), `LuaManager.LoadDirBase` (2), `IngameState.enter` (3 → candidate), GL bind/state (2 buckets, 20 sites).

### 2.4 Non-patch shared surfaces

| Surface | Holders | Buckets owning it |
|---|---|---|
| `Features.ALL` rows | 172 `row(` | all — plus 23 nested `Features.run` calls inside 7 `*Patches` classes (CameraPatches, ClockPatches, GpuPatches ×8, RuntimePatches, StreamPatches ×2, VehiclePatches ×2, ZombiePatches ×3) for features NOT in `ALL` — hidden ordering, no duplicate init |
| `Rewrites.ALL` | 207 entries; `forClass` linear scan | zombie sim, chunk textures, Lua, boot, lighting, GPU |
| Settings keys | 527 declared / 542 META | all |
| Guards | 259 fields / 155 `.arm()` | all |
| Lua files | 160 | Lua runtime, UI, mod optimization |
| Fix mods | 58 `PZButter_*` dirs, 24 jars, 1 duplicate version folder | mod optimization |

## 3. Bucket × surface matrix

`·` = no hook on that surface. Numbers are distinct hook holders. **Bold** = 3+ on a surface that should be shared.

| Bucket | frameStep | chunk load | boot/load | GL | Lua load | world enter | config keys | own class |
|---|---|---|---|---|---|---|---|---|
| frame pacing / delivery | **3** (FrameClock, DeliveryPatches, Quality, MemoryCare→4) | · | · | · | · | · | 15 | DeliveryPatches, CpuPatches, Cores |
| Lua runtime | 3 (Patches, LuaBudget, LuaZombie) | · | 2 (BootPatches, LoadPatches via RunLua) | · | **3** | · | 14 | LuaPatches, LuaTick, LuaBudget |
| zombie sim/render/anim | 1 (ZombiePatches) | · | · | · | · | · | 18 | ZombiePatches, ModelPatches, ZombieRewrites |
| chunk streaming/handoff | · | **4** | · | · | · | · | 6 | StreamPatches, SquareDefer |
| chunk textures/bakes | · | · | · | · | · | 1 | 15 | ChunkPatches, BakeRewrites, BakeHold, Cutaways |
| GPU buffers | · | · | · | **2 features, 20 sites** | · | · | 10 | GlPatches, GpuPatches, PersistentVbo |
| boot/load/asset | · | · | **4 loadMod, 3 LoadDirBase, 3 enter** | · | 3 | 1 | 21 | BootPatches, BootDirPatches, LoadPatches, BootFast |
| lighting/weather | · | · | · | · | · | 1 (WorldPatches) | 9 | WorldPatches, FogPass, PuddleCache |
| UI | · | · | · | · | · | · | 8 | UiPatches, UiRetain |
| sound | · | · | · | · | · | · | 6 | SoundPatches |
| fix/guard | · | · | · | · | · | · | 12 | ModCompat, + scattered |
| server | · | · | · | · | · | · | 5 | ServerPatches |
| multiplayer client | · | · | · | · | · | · | 4 | MpClientPatches |
| world map | · | · | · | · | · | · | 2 | MapPatches |
| diagnostic/dev | 3 (LuaBoundary, Census, + telemetry) | · | 2 (BootSampler, Telemetry) | · | · | · | 27 | Census, Telemetry, DevAudit |
| user-facing change | 1 (LogPatches) | · | · | · | · | · | 14 | LogPatches, QuietLog |
| mod optimization | · | · | · | · | · | · | 41 | `mod/PZButter_*` |

## 4. Near-duplicate classes by method-signature list

Method-signature comparison (same set of `static`/instance method names, ignoring bodies), all read:

| Pair | Shared signatures | Verdict |
|---|---|---|
| `RecalcMemo` / `RecalcDefer` / `PairMemo` | `enter`, `exit`, `resetForTest`, `ready`, `guard`, `owner`, `depth` | **true near-duplicates** → M2 |
| `FileTransform` / `WakeTransform` / `TexTransform` | `transform(Module,…)`, `static transform(byte[])`, `transformState`, `transformReason` | **true near-duplicates** → M1-transform |
| `ChunkSlack` / `SlackWork` | `ageFrames`, `nextCostNs`, `maxWaitFrames`, `runOne` — but one *implements* `SlackWork.Producer` | not duplicates (interface + scheduler) |
| `UpdateBatch` / `PostBatch` / `SepBatch` / `ActionBatch` / `PipeBatch` | `status`, `enter`, `exit`, `bail` + per-class `ThreadLocal` | same shape, **different invariants and hooks** — do not unify; only `status()` string building is shared boilerplate |
| `GlPatches` / `GpuPatches` | `onBindFramebuffer`, `onViewport`, `onUseProgram`, `onDeleteBuffers` names collide | **different features gating on different guards** — merge only the same-file `glUseProgram` pair (M4) |
| `BootPatches` / `BootDirPatches` / `LoadPatches` / `ModScanPatches` | all four hook `loadMod`, three do name bookkeeping | **true overlap** → M3 |

## 5. Notes for Phase 3

- The per-frame fan-out is not a target (2.1).
- The chunk-load quartet is the single most concentrated overlap (2.2).
- The boot `loadMod` quartet is the second (2.3).
- Duplicate GL hooks are two features sharing an entry point; only `GpuPatches`'s own same-file pair is redundant.
- Nothing in the matrix shows a bucket with an unguarded per-frame cost; D-category findings are elsewhere (transform-time `Rewrites.forClass`, uncached `Preload.gameRevision`).
