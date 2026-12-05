# PZ Butter — Lugli gap round (mono-42.22-opt)

Port Lugli_FastLoading's measured boot/load parts that pz-butter lacks. Basis: the 2026-12-05
comparison (chat) + Lugli port-spec recon (javap-verified engine targets, zero verification
failures). All defaults follow Lugli (new keys ON, per user decision). Clean room: SPEC.md + game
bytecode + Lugli source (user-directed read, allowed); never pzopt.

Lugli rules this plan copies verbatim (Tuning.java):
- budget: heap < 4 GB → heap/4, else heap/2; clamp [64 MB, 2048 MB]
- pool: cores < 6 → stock; else clamp(cores−2, 5, 12); raise-only, never reverted
- bands: bulk 3 < texture 7 (engine-fixed) < mesh 8 < demand 9; strictly ordered (FileSystemImpl
  inserts on strict `>`; equal priorities never overtake)

Global constraints: hooks never throw (Guard pattern, fail→off); `--release 25`; stdlib only;
ZombieBuddy @Patch holders in LoadPatches with @Uses; every part has its own Guard + resetForTest;
tests flat in test/pzbutter/*Test.java; defaults changes need a defaultsRev bump (next: 4).


## Raise the load buffer to the measured rule {#budget}

- [x] Lugli budget rule in FileKnobs {#budget-rule}
  from: agent
  by: claude
  tech: resolveBuffer auto (-1) → Tuning rule heap<4GB?heap/4:heap/2 clamp [64,2048]MB, no pool-widening
       condition (Lugli applies it regardless of cores); explicit key may exceed 2048 but never < 64 MB;
       update Keys.java:867 doc + boot log line; only inLoad (unchanged)
- [x] liveBytes 20 ms cache {#budget-cache}
  from: agent
  tech: onWaitFileTask caches bytes.getAsLong() for 20 ms (nanoTime) — the call takes the allocator's
       global monitor and contends with render uploads; seam-friendly (test Sleeper/bytes)
- [x] demand stand-down in the gate {#budget-demand}
  from: agent
  tech: while a demand-priority task is pending (DemandPrio.demandPending(), 2000 ms window), the gate
       returns true immediately (does not sleep) so the promoted task gets an in-flight slot
- [x] FileKnobsTest: budget rule table (3 GB→1536, 4 GB→2048... heap/2 cap; 2 GB→512, 8 GB→2048; clamp
  from: agent
      low 64 MB), cache behavior (second read within window hits seam counter), demand stand-down

## Size the file pool like Lugli {#pool}

- [x] poolTarget = 0 if cores<6 else clamp(cores−2, 5, 12) {#pool-rule}
  from: agent
  tech: FileKnobs.autoThreads replacement; raise-only: resize() already guards `target > now`
- [x] no reversion at load exit {#pool-norevert}
  from: agent
  tech: onLoadExit stops resizing back (keep inLoad=false); bootPool pump semantics unchanged;
       update Keys.java:868 doc ("cores minus 2, 5 to 12, never below stock, not reverted")
- [x] FileKnobsTest: poolTarget table (4 cores→0, 6→5, 8→6, 13→11, 16→12), no-revert (onLoadExit leaves
  from: agent
      pool width)

## Route file tasks by demand {#demand}

- [x] DemandPrio part {#demand-part}
  from: agent
  tech: new src/pzbutter/DemandPrio.java + @Patch(zombie.asset.FileTask.setPriority) holder in
       LoadPatches; OnEnter rewrites @Patch.Argument(0,readOnly=false) int: band 7 → 9 when atMenu,
       band 7 → 3 when bulk; other bands untouched; bands as constants bulk=3/texture=7/mesh=8/demand=9;
       key demandPrio FLAG on; demandPending() = lastDemandAt within 2000 ms
- [x] menu heartbeat via Lua {#demand-beat}
  from: agent
  tech: @LuaMethod(name="pzbMenuBeat", global=true) on DemandPrio; atMenu = beat within 1000 ms (Lugli
       MENU_STALE_MS); no Java patch on MainScreenState.update (never installs)
- [x] Lua driver {#demand-lua}
  from: agent
  tech: mod/PZButter/42/media/lua/client/PZButter/MenuBeat.lua — Events.OnFETick → pzbMenuBeat()
       (LateGlobals already re-exposes @LuaMethod classes)
- [x] DemandPrioTest: band mapping (7+atMenu→9, 7+bulk→3, 7 alone→7, 8/9 untouched), bandsOrdered guard,
  from: agent
      demandPending window, atMenu staleness (fake clock seam)

## Warm vehicle textures at the menu {#vehtex}

- [x] VehicleWarm part {#vehtex-part}
  from: agent
  tech: new src/pzbutter/VehicleWarm.java; @LuaMethod(name="pzbVehicleWarm", global=true) driven by lua
       Events.OnFETick after 30 ticks; slices 32 vehicle scripts per 100 ms (time-paced, not tick-paced);
       each slice marks DemandPrio.bulk; BaseVehicle.LoadVehicleTextures(script) on main thread;
       stand-down: live bytes > 75% of budget (FileKnobs), demandPending, first 1500 ms of menu;
       never fatal; unreached scripts fall back to engine world-load call
- [x] Lua driver {#vehtex-lua}
  from: agent
  tech: mod/PZButter/42/media/lua/client/PZButter/VehicleWarm.lua — DELAY_TICKS=30 then call once per
       tick; key vehicleWarm FLAG on
- [x] VehicleWarmTest: slice pacing (time, not call count), stand-down table (budget/demand/startup
  from: agent
      delay), fallback counter

## Port the small Lugli parts {#small}

- [x] StringPool (LuaMatch) {#small-stringpool}
  by: claude
  from: agent
  tech: @Patch(se.krka.kahlua.stdlib.StringLib$Allocations.allocStringPointer) OnEnter skipOn when
       on && !broken && !inPlay, OnExit supplies fresh StringPointer (allocations via VarHandle
       privateLookupIn); StringLib.onLoadingFinished OnExit → inPlay=true; broken → skip()==false
       forever; key stringPoolSkip FLAG on
- [x] QueryCache {#small-querycache}
  by: claude
  from: agent
  tech: Core.allowOptionTextureCompression: first call runs stock + caches, later calls skipOn +
       OnExit returns cached boolean; Core.setDisplayMode(int,int,boolean): skipOn when args equal
       live mode (Display.getWidth/getHeight/isFullscreen/isBorderlessWindow vs
       Core.getInstance().getOptionBorderlessWindow()); key queryCache FLAG on
- [x] TileJit {#small-tilejit}
  by: claude
  from: agent
  tech: new src/pzbutter/TileJit.java; directive verbatim
       [{ match: "zombie/iso/IsoWorld.LoadTileDefinitions", c1: { inline: "-*.*" }, c2: { inline: "-*.*" } }]
       via DiagnosticCommand compilerDirectivesAdd (JitGovernor machinery), reply prefix
       "1 compiler directives added" else defect log; daemon install early (Preload.premain path);
       key tileJit FLAG on; no Guard (non-fatal)
- [x] TileGeo (tileGeometry prefetch) {#small-tilegeo}
  by: claude
  from: agent
  tech: @Patch(zombie.GameWindow.initShared) OnExit → daemon "PZButter-tileGeometry" collects mods
       (ZomboidFileSystem.instance.getModIDs() → ChooseGameInfo.getAvailableModDetails →
       mediaFile.common.absoluteFile/tileGeometry.txt) and runs TileGeometryManager.initGameData() +
       initModData(mod); TileGeometryManager.init() OnEnter skipOn joins worker + skips engine parse;
       TileDepthTextureAssignmentManager.init() OnEnter verify — prefetch never consumed → Reset()+init()
       rebuild; worker Throwable → Reset() then stock; needs ScriptComments.guard.on (thread-safe
       parser); key tileGeoPrefetch FLAG on (auto-off when scriptParserFast off)
- [x] luaRequireIndex default on + mutator hardening {#small-luaindex}
  by: claude
  from: agent
  tech: LuaPatches.IndexList stamps ALL mutators (add/add(i)/addAll×2/remove(Object)/remove(i)/
       removeAll/replaceAll/set/clear) like Lugli overrides; Keys:351 default true; defaultsRev 4
- [x] per-part tests: StringPoolTest (fallback never throws), QueryCacheTest (cache-once, display-equal
  from: agent
      skip), TileJitTest (directive string + reply check with stub MBean), TileGeoTest (verify-fallback
      Reset), LuaIndexTest mutator sweep

## Ship it {#ship}

needs: [budget, pool, demand, vehtex, small]

- [x] Keys table + docs + SETTINGS.md {#ship-keys}
  by: claude
  from: agent
  tech: new table lines + r.key docs; regenerate SETTINGS.md (find the generator in tools/); README
       "cover/inspire" wording for Lugli in the covered-mods list
- [x] build + full test suite green {#ship-build}
  by: claude
  from: agent
  tech: ./build.sh + the project's test runner; fix what breaks
- [~] progress ledger + variant round for hot-path code {#ship-variants}
  by: claude
  from: agent
  tech: standing low-probability-variants rule on onWaitFileTask + DemandPrio enter (in-game frame-log
       benchmark needs the user to confirm the PC is unattended first)

## variant round (onWaitFileTask + DemandPrio.reband)

Inventory (p = how often I would write it that way):

- onWaitFileTask open points:
  - staleness compare shape `now - liveAt > LIVE_MS` (p 0.85)
  - cache-then-return (live() caches getBytesAllocated) vs read-per-call (p 0.70 — I chose cache)
  - demand gate placed before the loop (p 0.80)
  - settled: sleep(20) loop shape, false = run stock wait, true = stock-wait replaced,
    seams (bytes / sleeper / nanos / DemandPrio.demandPending), LIVE_MS = 20, catch → guard.fail
- DemandPrio.reband open points:
  - if-chain vs switch/lookup (p 0.90 — I chose if-chain)
  - demandPending via `lastDemandAt != 0` sentinel (p 0.85)
  - stamp lastDemandAt before returning DEMAND (p 0.90)
  - settled: volatile bulk flag, clockMs seam, band constants 3/7/8/9, TEXTURE=7 engine-fixed,
    reband(int)→int semantics, only band 7 rewritten

Benchmark: one shared microbenchmark (warm-up, 7 runs, median) with two scenarios:
reband stream (mixed 7/8/3 with menu off; and menu-on 7) × 1M calls; waitFileTask fast path
(under cap, demand off) × 100k calls via seams. Win condition: pass all tests, beat median
by ≥5% in ≥1 scenario on two consecutive rounds, not slower elsewhere, identical output.

## decisions

- 2026-12-05: Scope = all five Lugli gaps + small parts, defaults follow Lugli (ON) — user decision.
- 2026-12-05: DepthUpload excluded (out of approved scope list); loot parse-once/Gunworks index out
  (mod-specific); LuaScan already covered by existing luaListWalk (no work).
- 2026-12-05: textureBufferMb auto loses its pool-widening condition: Lugli applies the budget rule
  regardless of cores; the pool rule widens on cores>=6 anyway.
- 2026-12-05: fileInflight/AssetCap refill mechanic NOT ported (not in approved gap list).
- 2026-12-05: Menu detection via Lua OnFETick heartbeat only (MainScreenState.update patches never
  install — game entry point loads before ZB patches).
- 2026-12-05: TileJit installs from its Features row (≈ Lugli's Main.main timing), not Preload.premain:
  the DiagnosticCommand MBean is not guaranteed to be registered during premain; a daemon thread keeps
  JMX startup off the boot thread either way.
- 2026-12-05: small-part test coverage folded into one SmallPartsTest (house style) instead of five
  per-part files; TileJit has no test beyond the reply-string check in install() (MBean stub would
  test itself, not the code).
