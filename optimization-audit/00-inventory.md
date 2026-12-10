# 00 — Inventory

Worktree: `/home/mitori/Projects/coding/pz-butter-wt/mono-42.22`, branch `mono-42.22`, HEAD `72286fb3`.
All numbers below measured in this worktree.

## 1. Game, loader, version

| Item | Value | Evidence |
|---|---|---|
| Game | Project Zomboid Build 42 | `Settings.VERIFIED_REVISIONS` |
| Pinned revisions | `4a0e9546ec` (42.21), `3d39148846` (42.22) | `src/pzbutter/Settings.java:274-275` |
| Loader | ZombieBuddy preload mod (`ZB-Preload: true` manifest entry) | `build.sh:49`, `src/pzbutter/PreMain.java` |
| Loader contract | only preloads **signed** jars of trusted authors; `.zbs` signature check; keys/SteamID outside the repo (`$HOME/.config/pz-butter/`) | `tools/ZbsSign.java`, `src/pzbutter/ZbsKeys.java` |
| Entry points | `pzbutter.PreMain.premain` → agent install; `pzbutter.Main.main` → retransform already-loaded targets, then `Features.start(Features.ALL)` | `src/pzbutter/Main.java:5-21` |
| Patching model | ZombieBuddy `@Patch(className, methodName)` + `@Patch.OnEnter` / `@Patch.OnExit` advice on holder classes; `@On(Threads.Kind)`; `@Uses({keys})` for ModCompat force-off | `src/pzbutter/Patches.java:1-25` |
| Custom transformers | `FileTransform`, `WakeTransform`, `TexTransform`, `CensusTransform`, `WorkerTransform`, `ZbTransform`, `FastTransform` | each file |

## 2. Build system and language

- **Plain `build.sh`** — no Gradle, no Maven, no POM.
- `javac --release 25`, JDK `/usr/lib/jvm/java-25-openjdk` (`build.sh:4`).
- Classpath `$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar` (`build.sh:8`).
- Uses the JDK 24+ **`java.lang.classfile` Class-File API** pervasively for bytecode rewriting (every `*Rewrites` and `*Transform` class).
- Build-time enforcement greps (keep, do not remove):
  - no literal `"[PZButter]"` outside `Log.java` (`build.sh:11-12`)
  - no literal `"Zomboid/"` outside `Dirs.java` (`build.sh:13`)
- Build-time code generation: `tools/GuardWeave.java` weaves `@Guarded` guard checks + catch-all into both `classes` and `test-classes` so tests run what ships (`build.sh:18`).
- Test battery inside `build.sh`: `Footprints --selftest`, `pzbutter.SelfTest` (`-ea`), `pzbutter.WeaveCheck` (real ZombieBuddy weave in its own JVM), `tools/test_lua.sh`, `Dump`, `check_arm.py`, `doc_row.py --check`, `fixmods.py`, `test_workshop.sh`, `advice_access.py`.

## 3. Package tree and size

Single flat package. `src/pzbutter/` holds **everything**; there are no subpackages (`find src -type d` → `src/pzbutter` only).

| Set | Files | LOC |
|---|---|---|
| `src/pzbutter/*.java` | **378** | **71,786** |
| `test/pzbutter/*.java` | **193** | 41,756 |
| `bench/pzbutter/*.java` | **12** | — |
| Lua under `mod/**` | **160** | — |
| `mod/` dirs (58 `PZButter*`, 1 other) | **59** | — |
| fix-mod jars | 24 | — |
| `tools/` | 94 entries | — |

Resources carried inside the jar (in `src/pzbutter/`, parsed at runtime):
`census-3d39148846.txt` (2.8 MB), `census-4a0e9546ec.txt` (2.9 MB), `workers-3d39148846.txt` (225 KB), `workers-4a0e9546ec.txt` (222 KB).

Source sets: one set only — `src/pzbutter` compiled into `build/classes`, then packed into `PZButter.jar` and copied into `mod/PZButter/42/media/java/`. There is no `common`/`client`/`server` split; client/server separation is runtime (`src/pzbutter/Side.java:5-12`, `Keys.Where.SERVER` / `Where.BOTH`).

## 4. Feature list

`tools/featmatrix.tsv` is the authoritative, machine-checked feature list (**249 rows**; columns `id kind keys_on parents class scenes list save pzo notes`; `tools/featmatrix.py` cross-checks that every `Keys.java` key has exactly one row, every shipped mod has a row, and `scenes` is valid). Rows are grouped by the `class` column into 17 buckets:

| Bucket | Features |
|---|---|
| boot / load / asset pipeline | 21 |
| diagnostic / dev | 27 |
| frame pacing / delivery | 15 |
| Lua runtime / general game thread | 14 |
| zombie simulation, zombie render, animation | 18 |
| chunk textures, bakes, cutaway, trees | 15 |
| mod optimization | 41 |
| user-facing change | 14 |
| fix / guard (no perf intent) | 12 |
| GPU buffers, draw submission | 10 |
| lighting, weather, rain, fog, puddles | 9 |
| UI windows, Lua UI | 8 |
| sound | 6 |
| chunk streaming, handoff | 6 |
| server | 5 |
| multiplayer client | 4 |
| platform not present here | 3 |
| world map | 2 |

By `kind`: 140 `perf`, 42 `mod`, 28 `diag`, 15 `ux`, 13 `fix`, 10 `platform`.

One line each — the buckets are the features; individual keys inside a bucket are its sub-features. Representative membership (full list in `tools/featmatrix.tsv`):

- **boot / load**: `zbsFetchParallel`, `zbsKeyCacheHours`, `skipIdChecks`, `noLoadFade`, `shaderCache`, `lotReadFast`, `loaderCpuFixes`, `scriptParserFast`, `textureBufferMb`, `fileThreads`, `fileInflight`, `modWatchAsync`, `luaPrecompile`, `modOptionsFast`, …
- **frame pacing / delivery**: `limiterSleep`, `lowerCpuMode`, `renderIdleWait`, `presentPacing`, `vsyncAdaptive`, `gpuMaxFrames`, `reflexSleep`, `reflexBoost`, `vblankLock`, `inputLatch`, `keyboardFresh`, `frameStartGate`, `cursorLatch`, `qualityGovernor`, `frameClockSmooth`
- **Lua runtime**: `luaBudget`, `luaSkipEmpty`, `luaRawgetFast`, `luaInternConstants`, `luaWorkerGate`, `luaGcNoop`, `luaFastGlobals`, `profilerThreadMemo`, `findItemOnce`, `findItemKept`, `findItemMiss`, `luaBreakpointSkip`, `kahluaTailCalls`
- **zombie sim/render/anim**: `numberZombiesBlended`, `zombieLodFixed3d`, `zombieModelAddBudgetUs`, `zombieSimLodTiles`, `playerLosFast`, `zombieCullSortFast`, `statsNoBox`, `zombieFovAwareness`, `zombieVocalSet`, `indexedHotLoops`, `animBonesParallel`, `zombieAnimDistantSkip`, `zombieBoneSkipOffscreen`, `entityTiming`, `ecsLookupFast`
- **chunk textures/bakes**: `gridStackInterval`, `roofHideDebounceFrames`, `cutawayInvalidateChanged`, `cutawayVisitPrefilter`, `cutawayRadius`, `cutawayFast`, `treesInChunkTexture`, `translucentTilesInChunkTexture`, `edgeTestFast`, `bakeNoSync`
- **GPU buffers**: `lightingSyncPark`, `glBufferBindCache`, `skinnedUniformSkip`, `uniformCache`, `texParamCache`, `persistentVbo`, `vboBatchKb`, `vboSizeClasses`, `smartTextureRelease`, `spriteDrawReuse`
- **lighting/weather**: `occlusionSkipLightingOnly`, `lightInfoOncePerFrame`, `lightSwitchCheckFrames`, `rainSplashesFast`, `rainTiles`, `weatherMaskIdleSkip`, `puddleEarlyZ`, `fogEarlyZ`, `puddleDepthFast`, `lightVisionOnce`
- **UI**: `uiRetained`, `uiRetainedChildren`, `uiTickStagger`, `uiLuaFast`, `textWidthCache`, `bodyLocationOnce`, `translatorPlainText`, `uiElementUpdateSkip`, `invTooltipCache`
- **sound**: `soundTickHz`, `emitterIdleSkip`, `worldSoundCleanupFast`, `hearingHoist`, `worldSoundFast`, `soundZoneCache`, `electricityLevelRange`
- **chunk streaming/handoff**: `squareDefer`, `vehicleAnimIdleSkip`, `chunkHandoffDivisor`, `handoffRecalcFast`, `wake`, `hotsaveIntervalSec`, `chunkZExtentsFast`
- **server**: `containerSendGuard`, `processItemsMerge`, `serverPrewarm`, `serverClassPrewarm`, `serverCellSpread`, `serverNioPool`
- **multiplayer client**: `hostZombieBuddy`, `hostJvmArgs`, `vehicleEarlyParse`, `chunkRefill`, `vehicleSendMs`
- **world map**: `mapStreetMemo`, `mapStreetCache`, `mapVisitedFast`
- **mod optimization**: 41 rows, one per shipped `PZButter_*` fix mod (each fixes/accelerates a third-party mod).

## 5. Registration and config surfaces

| Surface | Count | Evidence |
|---|---|---|
| `@Patch(` advice holders | **411** annotations (379 unique `(class, method)` pairs; 25 pairs patched by 2+ holders) | script over `src/pzbutter` |
| `Rows in Features.ALL` | **172** `row(` declarations, ~200 executed inits (some rows call several) | `src/pzbutter/Features.java` |
| Settings keys | **527** `r.key(` declarations; 542 META rows | `src/pzbutter/Keys.java` |
| Guards | **259** `new Guard(` fields; **155** `.arm()` calls | `src/pzbutter/Guard.java` + script |
| Revision-gated keys | 14 | `Settings.java:267-272` |
| Group-switch keys (computed) | 11, generated from `Group.values()` × `Overrides.groupSwitch` | `Keys.java:634-636`, `Overrides.java:30-35` |
| `Settings.flag/num` call sites | **331** across 140 files | script |
| Lua files | 160 under `mod/` | `find mod -name '*.lua'` |

## 6. Existing shared infrastructure

Already-consolidated infra — the repo is not flat-bare; do not propose re-creating these:

| Helper | Responsibility |
|---|---|
| `Log` | console prefix owner; build-enforced single writer |
| `Dirs` | path owner; build-enforced single place holding `"Zomboid/"` |
| `Fmt` | `toMs` / `ms` / `f1` formatting |
| `Settings` | properties, per-key memos, revision gate, UI write, upgrade/render/fold, `DEFAULT_RESETS` |
| `Keys` | 527 key declarations + 542 META rows; `LAYOUT`, `BY_NAME`; computed template/side/default sets |
| `Side` | runtime client/server/mp-client detection without initialising game classes |
| `Guard` | `volatile boolean on`, failure counting, `off()` after 5 failures, `ALL` list |
| `Threads` | `daemon(Runnable, name)`, `onExit` |
| `On` / `Uses` / `Guarded` | annotations consumed by ZombieBuddy weave and ModCompat |
| `PatchTable` | declared-key/patch bookkeeping |
| `Features` | ordered startup list, per-feature failure isolation |
| `ModCompat` | per-mod force-off resolution |
| `Targets` | which fix-mod targets are enabled (module runs iff target enabled; **no settings key** — see `Targets.java:12-15`) |
| `Overrides` | group switch, resolve, render, parse |
| `Game` | private-lookup VarHandle/MethodHandle helpers |
| `CacheDir` | cache root + revision-keyed stamp |
| `ZbAccess` | reflection into ZombieBuddy |
| `WorkerTransform.classFile(loader)` / `.typeAccessible` | package-private helpers already shared by Wake/Tex/Census transforms |

## 7. Package tree file count

Flat: 378 java files in one package. Top 35 by LOC:
`UiRetain` 1655, `Keys` 1248, `BootFast` 1219, `LuaPatches` 1117, `BootRewrites` 1048, `ZombiePatches` 958, `GpuPatches` 938, `ZombieRewrites` 897, `DeliveryPatches` 825, `BakeRewrites` 799, `BakeHold` 780, `TexDiskCache` 712, `VehTrack` 642, `ModelPatches` 629, `UpdateBatch` 625, `WovenJar` 610, `LuaTick` 606, `SceneDriver` 590, `StreamRewrites` 572, `StreamPatches` 563, `ChunkPatches` 563, `RenderPrep` 539, `Cutaways` 532, `TexCompress` 525, `ActionBatch` 512, `BorderBits` 506, `FogPass` 504, `LuaSuperOps` 497, `LuaBudget` 484, `Settings` 473, `ZombieMemo` 453, `PersistentVbo` 426, `SquareDefer` 418, `GlPatches` 414, `LuaLoadGate` 403, `LuaPattern` 400, `PostBatch` 397, `LoadPatches` 393, `WorldPatches` 392, `PuddleCache` 388, `LuaGate` 385, `SceneDrive` 383, `Cores` 383, `UiPatches` 381, `ModCompat` 381.
