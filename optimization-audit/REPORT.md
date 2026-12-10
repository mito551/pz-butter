# PZ Butter — optimization & consolidation audit

Repo: `pz-butter`, worktree `/home/mitori/Projects/coding/pz-butter-wt/mono-42.22`, branch `mono-42.22`, HEAD `72286fb3`.
Read-only audit. Nothing outside `optimization-audit/` was modified.

---

## 1. Summary

**Stack.** Project Zomboid Build 42 (pinned `4a0e9546ec` = 42.21, `3d39148846` = 42.22), loaded by the **ZombieBuddy** preload mod through a signed jar (`ZB-Preload: true`), built by a plain `build.sh` with `javac --release 25` and an *extensive* use of the JDK Class-File API for bytecode rewriting. There is no Gradle/Maven and no `common`/`client`/`server` split — one flat package.

**Size.** 378 Java files / 71,786 LOC in `src/pzbutter` (single package, no subpackages); 193 test files; 160 Lua files under `mod/`; 58 `PZButter_*` fix mods. 411 `@Patch` advice holders over 379 distinct `(class, method)` pairs; 172 startup rows; 527 settings keys; 259 `Guard` fields.

**Feature count.** 249 validated rows in `tools/featmatrix.tsv`, grouped into 17 buckets (140 perf, 42 mod, 28 diag, 15 ux, 13 fix, 10 platform).

**The biggest wins.**

1. `Rewrites.forClass` runs a 207-entry linear scan **and allocates an ArrayList per transformed class** — i.e. per class the game defines. One `HashMap` built in the static block removes it (`P-03`, effort S, risk none).
2. `Preload.gameRevision()` re-opens and re-parses `zombie/GitVersion.class` **on every call**; it is read by 14 revision-gated keys and 9 call sites. It cannot change within a JVM (`P-04`, effort S, risk none).
3. Three `ClassFileTransformer`s (`FileTransform`, `WakeTransform`, `TexTransform`) repeat an identical 12-line shell — one base class removes it (`P-01`).
4. Seven places build executor thread factories by hand — one of them (`BootFast`) bypasses `Threads.daemon` and calls `setDaemon` itself — while `Threads.daemon` is documented as "the one way PZ Butter makes its background threads" (`P-05`, effort S, risk none).

Also worth knowing: the four advice holders on `IsoChunk.loadInMainThread` look like duplicate advice but are load-bearing — `@Uses` is per-holder and drives ModCompat force-off, so merging them would disable five features when one conflicts (`P-10`).

Also cheap and pure deletion: **5 settings keys are declared, documented, templated and rendered in the options page, yet read nowhere** (`P-06`).

Two findings came from the deep files. `UiRetain.infos` is the only genuinely unbounded collection in the repo — an `IdentityHashMap` whose sibling map one line above it is both weakly keyed and pruned every 600 frames (`F-014`, gated behind two opt-in diagnostic keys). And the GPU mip verifier compares against a reference that **rounds where the game truncates** — confirmed by disassembling stock `ImageData.scaleMipLevelAverage` — so the tolerance absorbs its own oracle's error (`F-018`).

**What is deliberately *not* reported.** The per-frame fan-out in `Patches.java` (11 exit handlers) is not fat — every handler early-returns on a guard read; the `PZBClaim.lua` copies across fix mods are required by the engine and enforced byte-equal by tooling; `@Guarded` + an inline `if (guard.on)` is the intended two-part design, not duplication. See §7.

---

## 2. Findings table

| ID | Cat | Feature(s) | Status | Impact | Evidence |
|---|---|---|---|---|---|
| **F-001** | A | boot/load (all transformers) | CONFIRMED | Med (maintainability, −40 LOC) | `FileTransform.java:28-41`, `WakeTransform.java:26-42`, `TexTransform.java:25-38`, `CensusTransform.java:36+`, `WorkerTransform.java:37+`, `ZbTransform.java:67+` |
| **F-002** | A/B | chunk streaming/handoff | CONFIRMED | Med (maintainability, 3 copies) | `RecalcMemo.java:62-105`, `RecalcDefer.java:83-105`, `PairMemo.java:78-99` |
| **F-003** | D | all rewritten features (207 rewrites) | CONFIRMED | Med runtime (per-class-load alloc + 207 compares) | `Rewrites.java:270-274`; callers `FastTransform.java:60,86`, `BakeRewrites.java:626` |
| **F-004** | D/E | 14 revision-gated keys | CONFIRMED | Med load-time (class parse per call) | `Settings.java:267-282`, `Preload.java:234-246` |
| **F-005** | A | boot/load, chunk textures, diagnostics | CONFIRMED | Low-Med (maintainability) | `BootDirs.java:77-82`, `BootFast.java:202`, `ModInfoPrefetch.java:52`, `ScriptPrep.java:56`, `RenderPrep.java:52`, `BorderBits.java:301`, `ZbsKeys.java:162` |
| **F-006** | F | mod optimization (smooth*), diagnostics (devWoven*) | CONFIRMED | Low (dead config, 5 keys × 3 surfaces) | `Keys.java:540-544`, `Keys.java:1119-1123`, `Targets.java:12-15` |
| **F-007** | C | chunk streaming/handoff | CONFIRMED — **merge rejected** | Low (4 holders, but `@Uses` granularity is load-bearing) | `StreamPatches.java:90,115,125,135` |
| **F-008** | C | boot/load | CONFIRMED — **merge rejected** | Low (4 holders, but `@Uses` granularity is load-bearing) | `BootPatches.java:28`, `BootDirPatches.java:137`, `ModScanPatches.java:213`, `LoadPatches.java:364` |
| **F-009** | C | GPU buffers/draw submission | CONFIRMED — **merge rejected** | Low (2 holders, but `@Uses` granularity is load-bearing) | `GpuPatches.java:517`, `GpuPatches.java:714` |
| **F-010** | F | mod optimization (PZButter_BetterGeneratorInfo) | SUSPECTED | Low (shipped bytes) | `mod/PZButter_BetterGeneratorInfo/{42,42.20}` — `diff -r` empty, both `versionMin=42.20` |
| **F-011** | C | boot/load, all `*Patches` | CONFIRMED | Low (hidden ordering) | `StreamPatches.java:19-20`, `GpuPatches.java:15-22`, `ZombiePatches.java:17-25`, `Features.java:205-207` |
| **F-012** | A | GPU buffers / chunk streaming | CONFIRMED (not a defect) | None | `GlPatches.java:16-82` × `GpuPatches.java:376-394` — two features, one hook point |
| **F-014** | B/F | UI windows, Lua UI (`uiRetained`) | CONFIRMED | Low-Med (unbounded, two opt-in keys) | `UiRetain.java:145`, `:1608-1618`, `:954`; caller `UiPatches.java:164` |
| **F-015** | B | boot/load (17 plan items) | CONFIRMED (not worth fixing) | Low (review scope only) | `BootFast.java` sections `E1`–`E19`, `Plan 32` |
| **F-017** | A | all rewritten features (28 sites) | CONFIRMED | Low-Med (maintainability, −28 LOC) | `ActionRewrites.java:42-44`, `PostRewrites.java:114-116`, + 26 inline |
| **F-018** | D | GPU buffers (`texMipsGpu`) | CONFIRMED | Low (oracle drift) | `BootFast.java:329-386` vs `GpuMips.java:238-277`; verifier `:215-236` |

Categories searched per feature bucket: **A** duplicated code, **B** missing abstraction, **C** cross-feature coupling without contract, **D** repeated runtime work, **E** startup/load cost, **F** dead weight, **G** side safety. Results for G are in §3.F-013 and §7.

**F-016 does not exist**: it was a candidate (`BootFast.PRE`/`PRE_KEYS` never drained) that I checked and cleared — both maps remove on every path (`BootFast.java:223`, `:226`, `:236`). Recorded in §7.2 so it is not re-investigated. The numbering was left alone rather than renumbered to avoid churning cross-references.

---

## 3. Detailed findings

### F-001 Transformer wrappers repeat an identical 12-line shell

- **Category** A (duplicated code) · **Status** CONFIRMED · **Impact** Med (maintainability, ~40 LOC) · **Fix** P-01

**Where.** `src/pzbutter/FileTransform.java`, `WakeTransform.java`, `TexTransform.java`; same shape in `CensusTransform.java`, `WorkerTransform.java`, `ZbTransform.java`.

**Evidence** — `FileTransform.java:28-41`:

```java
if (className == null || !className.equals("zombie/fileSystem/FileSystemImpl")) return null;
byte[] out = transform(bytes, loader == null ? ClassLoader.getSystemClassLoader() : loader);
if (out == null) { transformState = false; transformReason = "updateAsyncTransactions not found"; }
else { transformState = true; transformReason = ""; }
Log.say("fileTransform: FileSystemImpl " + (out != null ? "rewritten" : "untouched: " + transformReason) + …);
return out;
} catch (Throwable t) {
transformState = false;
transformReason = String.valueOf(t);
```

`WakeTransform.java:26-42` is the same body with `zombie/iso/WorldStreamer`, `StreamWake.transformState`, and `"wakeTransform " + t`; `TexTransform.java:25-38` with `zombie/core/textures/TextureID`. All three also carry the identical `static byte[] transform(byte[])` test entry that delegates with `ClassLoader.getSystemClassLoader()`.

**Why it's wasteful.** Six classes duplicate the same invariants: target-name guard, loader fallback, `transformState`/`transformReason` bookkeeping, the "swallow-and-log" catch. `transformState`/`transformReason` are declared across **9 files / 35 references** (`FileKnobs`, `FileTransform`, `StreamPatches`, `StreamWake`, `TexTransform`, `WakeTransform`, `TexCompress`, `TexDiskCache`, `Preload`). The shared helpers that *do* exist (`WorkerTransform.classFile(loader)` at `:148`, `WorkerTransform.typeAccessible` at `:159`) show the intended pattern was already recognised but only applied to half the family.

**Recommended fix.** `P-01`.

---

### F-002 Three copies of the same owner/depth window

- **Category** A + B · **Status** CONFIRMED · **Impact** Med · **Fix** P-02

**Where.** `RecalcMemo.java:62-105`, `RecalcDefer.java:83-105`, `PairMemo.java:78-99`.

**Evidence** — `RecalcMemo.java:62-83` and `RecalcDefer.java:83-105`:

```java
static synchronized void enter(Object chunk) {
    if (!guard.on) return;
    Thread t = Thread.currentThread();
    if (owner == null) { owner = t; depth = 0; }
    if (owner != t) { nesting++; return; }
    depth++;
}
static synchronized void exit(Object chunk) {
```

`PairMemo.java:78-99` is the same with a `Boolean ready` lazy check; `RecalcDefer` adds a queued-action list. All three declare `static volatile Thread owner`, `static int depth`, an `active`/`nesting` counter, and a `resetForTest`.

**Why it's wasteful.** Three copies of a re-entrancy state machine is the kind of thing that drifts: a fix to the `owner != t` branch, or to `resetForTest` for tests, has to be applied three times. The classes differ only in *what they do with* the window (memoize a recalc, defer a recalc, memoize a pair), not in the window itself.

**Recommended fix.** `P-02`.

---

### F-003 `Rewrites.forClass` allocates and scans on every class load

- **Category** D (repeated runtime work) · **Status** CONFIRMED · **Impact** Med · **Fix** P-03

**Where.** `src/pzbutter/Rewrites.java:270-274`, called from `FastTransform.java:60`, `FastTransform.java:86`, `BakeRewrites.java:626`.

**Evidence** — `Rewrites.java:270-274`:

```java
static List<R> forClass(String cls) {
    List<R> out = new ArrayList<>(2);
    for (R r : ALL) if (r.cls().equals(cls)) out.add(r);
    return out;
}
```

`ALL` holds **207** entries (`grep -c 'ALL.add(new R(' src/pzbutter/Rewrites.java` → 207).

**Why it's wasteful.** `ClassFileTransformer.transform` runs for **every class the game defines** — thousands of them — and `FastTransform.armsOn` (`:60`) calls `forClass` for each, then `transform0` (`:86`) calls it again for the classes that arm. So each class load pays one `new ArrayList<>(2)` (garbage) plus up to 207 `String.equals` comparisons, twice for rewritten classes. `ALL` is filled in one static block (`Rewrites.java:56-268`) and never mutated afterwards, so this is a pure lookup masquerading as a search.

**Recommended fix.** `P-03`.

---

### F-004 `Preload.gameRevision()` re-parses a class file on every call

- **Category** D + E · **Status** CONFIRMED · **Impact** Med (load/transform time) · **Fix** P-04

**Where.** `Preload.java:234-246`; `Settings.java:279-282`.

**Evidence**:

```java
static String gameRevision() {
    try (var in = ClassLoader.getSystemResourceAsStream("zombie/GitVersion.class")) {
        var cls = ClassFile.of().parse(in.readAllBytes());
        for (var field : cls.fields()) {
            if (!field.fieldName().stringValue().equals("REVISION")) continue;
```

```java
private static boolean revisionVerified() {
    try { return VERIFIED_REVISIONS.contains(Preload.gameRevision()); }
    catch (Throwable t) { return false; }
```

**Why it's wasteful.** No memo anywhere. Every call opens a resource stream, reads the whole class file and parses it with the Class-File API. Callers: `Settings.java:280` (from `revisionVerified`, hit by 14 revision-gated keys), `CacheDir.java:119`, `Census.java:46,124,162,184`, `Telemetry.java:111`, `Preload.java:173-174` (twice in one expression). The value is a compile-time constant of the installed game — it cannot change while the JVM runs.

**Honest scope of the impact.** I checked all 14 revision-gated consumers (`Cutaways`, `LuaFast`, `ModWatch`, `TexCompress`, `Features` startup row, `Rewrites.R.enabled`, `Preload` premain, `LoadPatches`). **Every one reads its key at init/first-use, not per frame.** So this is load-time and transform-time cost, not frame cost. It is still a five-line fix for repeated whole-file parsing, which is why it ranks second, not first.

**Recommended fix.** `P-04`.

---

### F-005 Seven hand-built thread factories, one bypassing `Threads.daemon`

- **Category** A (duplicated code) · **Status** CONFIRMED · **Impact** Low-Med · **Fix** P-05

**Where.** `BootDirs.java:77-82`, `BootFast.java:202`, `ModInfoPrefetch.java:52`, `ScriptPrep.java:56`, `RenderPrep.java:52`, `BorderBits.java:301`, `ZbsKeys.java:162`.

**Evidence** — `BootDirs.java:77-82`:

```java
ExecutorService ex = Executors.newFixedThreadPool(Math.max(1, threads), r -> {
    Thread t = Threads.daemon(r, "PZButter bootDirs");
    t.setPriority(Thread.MIN_PRIORITY);
    return t;
});
```

`BootFast.java:202` — the outlier, which does **not** use the helper:

```java
prePool = java.util.concurrent.Executors.newFixedThreadPool(n, r -> { Thread t = new Thread(r, "PZButter-lua-precompile"); t.setDaemon(true); t.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1)); return t; });
```

**Why it's wasteful.** `Threads.daemon` (`Threads.java:30-34`) documents itself as "the one way PZ Butter makes its background threads" and is used 34×; these seven sites re-implement it. `BootFast` additionally re-implements `setDaemon(true)`, so if the invariant in `Threads.daemon` ever grows (a name registry, an uncaught handler), that thread silently is not covered.

**Recommended fix.** `P-05`.

---

### F-006 Five settings keys are never read

- **Category** F (dead weight) · **Status** CONFIRMED · **Impact** Low · **Fix** P-06

**Where.** `Keys.java:540-544`, META at `Keys.java:1119-1123`, `SETTINGS.md`, the options-page template.

**Evidence** — `Keys.java:540-544`:

```
devWovenDump DEV DEV
devWovenUse DEV DEV
smoothDamnLib MODS TRADEOFF needs=modsFeatures
smoothKi5 MODS TRADEOFF needs=modsFeatures
smoothTsarsLib MODS TRADEOFF needs=modsFeatures
```

**Why it's wasteful.** A grep for each quoted key outside `Keys.java` finds no reader. `devWovenDump`/`devWovenUse` are labelled "trial" in their META rows; the live key in that area is `devWovenCheck` (`WovenJar.java:442,500`). The three `smooth*` keys are documented as switches for the KI5/Tsar/DamnLib dispatchers, but `Targets.java:12-15` states the current contract explicitly:

```java
// No settings key: a module runs whenever its target is enabled (mod patches have no switches).
```

and the Lua side reads `PZButter.smooth.ki5` / `.tsarslib`, fed from `Targets.enabled` via `LuaPatches.smoothTable` (`LuaPatches.java:179-183`, `:290`). So five keys each carry a declared row, a META row, a SETTINGS.md line and an options-page row for behaviour that is now driven elsewhere — and a user toggling `smoothKi5` gets no effect.

**Recommended fix.** `P-06`.

---

### F-007 One method, four advice holders: `IsoChunk.loadInMainThread`

- **Category** C · **Status** CONFIRMED · **Impact** Low · **Fix** none — see P-10

**Where.** `StreamPatches.java:90` (`RecalcMemoWindow`), `:115` (`DeferWindow`), `:125` (`PairWindow`), `:135` (`BorderWindow`).

**Evidence** — four `@Patch` annotations on the same target, each with its own enter/exit:

```java
@Patch(className = "zombie.iso.IsoChunk", methodName = "loadInMainThread")
…
static void enter(IsoChunk chunk) { RecalcMemo.enter(chunk); }
static void exit(IsoChunk chunk) { RecalcMemo.exit(chunk); }
```

**Why it's wasteful.** Four woven call sites on the hottest chunk-loading path, all in one file, all doing "arm/inspect a window around the same call". The four windows also *interact*: `BorderWindow.enter` only participates when a completed border job exists for that chunk, but its `exit` always removes the job and calls `on()` (`BorderBits.java:323-341`). Splitting them across four advices means the relative order of enter/exit is decided by advisory ordering rather than by code a reader can see.

**Why it is nevertheless correct as-is.** Each holder carries its own `@Uses` list, and `ModCompat.apply` force-disables *every* key of a conflicting holder. Merging the four would make one third-party conflict switch off all five features instead of one. See P-10.

**Recommended fix.** None — keep split. Record the ordering in a comment.

---

### F-008 One method, four advice holders: `ZomboidFileSystem.loadMod`

- **Category** C · **Status** CONFIRMED · **Impact** Low · **Fix** none — see P-10

**Where.** `BootPatches.java:28` (`Mod`), `BootDirPatches.java:137` (`LoadModHash`), `ModScanPatches.java:213` (`ModScan`), `LoadPatches.java:364` (`ProgressMod`).

**Evidence** — the progress/boot-screen side, `BootPatches.java:28`:

```java
@Patch(className = "zombie.ZomboidFileSystem", methodName = "loadMod")
```

**Why it's wasteful.** Three of the four do the same thing — record the file name being loaded for a progress readout — from three different classes, each with its own guard (`BootScreen.file`, `BootSampler.guard`, `BootProgress.tick(MOD)`). The same split repeats on `LuaManager.RunLua` (`BootPatches:34` / `LoadPatches:379`) and `ScriptManager.LoadFile` (`BootPatches:40` / `LoadPatches:371`), so the boot-progress path is spread across two classes that must agree on ordering.

**Recommended fix.** None — keep split, for the same `@Uses` reason (P-10).

---

### F-009 `GpuPatches` hooks `glUseProgram` twice from the same file

- **Category** C · **Status** CONFIRMED · **Impact** Low · **Fix** none — see P-10

**Where.** `GpuPatches.java:517` (`UseProgram`, uniformCache) and `GpuPatches.java:714` (`UcUse`, NoSync) — both `@Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUseProgram")`.

**Evidence**: two distinct holder classes in one file on one game method, gated on different guards (`NoSync.guard` vs the uniform-cache guard).

**Why it's wasteful.** Two woven enter/exit pairs where one would do: one advice, two independently guarded bodies. This is the only same-file pair in the GL set. It looks mergeable — one advice, two guarded bodies — but the two holders carry different `@Uses` lists (`bakeNoSync`/`gpuStats`/`glCounters` vs `uniformCache`), so merging broadens ModCompat force-off (P-10). The `GlPatches` × `GpuPatches` overlaps (F-012) are *different features* and were never candidates.

**Recommended fix.** None — keep split (P-10).

---

### F-010 `PZButter_BetterGeneratorInfo` ships two identical version trees

- **Category** F · **Status** SUSPECTED (duplication verified; redundancy not) · **Impact** Low · **Fix** human review only

**Where.** `mod/PZButter_BetterGeneratorInfo/42/` and `mod/PZButter_BetterGeneratorInfo/42.20/`.

**Evidence.** `diff -r 42 42.20` reports no differences; the six Lua files and both `mod.info` files match pairwise by md5 (`f1a560f3`, `c2f2050c`, `c0dd1f94`, `87b9ff75`, `84f6067a`, `579c4796`). Both `mod.info` files declare `versionMin=42.20`. `tools/build_jar.sh` builds both on purpose:

```bash
for v in 42 42.20; do mkdir -p "$v/media/java/client"; jar --create --file "$v/media/java/client/BGI_Perf.jar" -C "$OUT" bgi; done
```

**Why it's suspicious.** The mod folder a Build 42 game picks is the highest `version` folder that satisfies `versionMin`. With `versionMin=42.20` on both, the `42/` tree can only ever be a worse match than `42.20/`, so it is a duplicate jar + duplicate Lua in the shipped workshop item. No other mod in the repo (58 `PZButter_*` dirs) carries two version folders.

**Why it is not a proposal.** I cannot test a 42.0–42.19 install shape, so deleting `42/` could remove the only folder that loads for a user on an older 42 build. **Needs human review.**

---

### F-011 Startup order is decided in two places

- **Category** C (cross-feature coupling without contract) · **Status** CONFIRMED · **Impact** Low · **Fix** document only

**Where.** `Features.java:205-207`, plus 23 nested `Features.run(...)` calls inside 7 `*Patches` classes.

**Evidence**:

```java
static void start(List<Feature> list) { for (Feature f : list) run(f.name(), f.init()); }
```

versus, e.g. `StreamPatches.java:19-20`:

```java
Features.run("ChunkPacer", ChunkPacer::init);
Features.run("StreamWake", StreamWake::init);
```

**Why it matters (and why it is not a bug).** Initialisation happens from `Features.ALL` **and** from inside other features' `init()`s, so the ordered list does not tell the whole story. I cross-checked all 23 nested calls: **none** of those names also appears as a row in `Features.ALL`, so nothing initialises twice. The `after` varargs on `row(...)` are also not used for ordering at runtime — `start` ignores them; they exist for `ArchTest.java:227` to assert ordering statically.

**Recommended fix.** No code change. Document the contract in `Features` ("a feature whose init needs another must call `Features.run` for it, and the callee must not be a row in `ALL`") — and note that `after` is an assertion, not a scheduler. Recorded here because it is the mechanism by which a future duplicate init would appear.

---

### F-012 Two features share each GL entry point — not duplication

- **Category** A · **Status** CONFIRMED — **not a defect** · **Impact** None · **Fix** none

`GlPatches` handlers (`GlPatches.java:16-82`: `onActiveTexture`, `onBindTexture`, `onBindBuffer`, `onBindFramebuffer`, `onViewport`, `onScissor`, `onDepthFunc`, `onDepthMask`, `onBlendFunc`) count GL calls for the diagnostics feature and mirror into `GlShadow` when `Threads.render()`. `GpuPatches` handlers (`GpuPatches.java:376-394`, `:340-359`) maintain the NoSync/bakeNoSync state record. They gate on different guards and serve different features; they merely share entry points. `GlPatches.java:5-7` documents the design intent ("one flag read and array increments, no method call"). Do not merge them.

### F-013 Side safety (category G) — no leak found

`Side.allowed` (`Side.java:68-73`) is consulted inside `Settings.gate`, which every `flag`/`num` read passes through, and `Side.noLoad()` (`:44-53`) prevents resolving game fields during premain or inside a transformer. All eight `Where.SERVER` keys route through that gate. I found no client-only class reference reached from a server-path initialiser. **No finding.**

---

### F-014 `UiRetain.infos` is an `IdentityHashMap` with no eviction

- **Category** B (missing abstraction — the pruning that the sibling map already has) · **Status** CONFIRMED · **Impact** Low-Med · **Fix** P-12

`UiRetain` holds four maps. Three are bounded; one is not:

```java
:144  private static final Map<Object, Record> records = new WeakHashMap<>();
:145  private static final Map<Object, CallInfo> infos = new IdentityHashMap<>();
:1455 private static final Map<String, int[]> checks = new HashMap<>();   // window -> {…}
:1532 private static final Map<String, int[]> writeLogs = new HashMap<>();
```

`records` is both weakly keyed **and** actively pruned every 600 frames (`:954`: `records.values().removeIf(r -> uiFrame - r.lastFrame > PRUNE_EVERY)`) plus cleared on epoch bump (`:1392`). `checks` and `writeLogs` are keyed by window-name `String` (`computeIfAbsent` at `:1372`/`:1463` and `:1545`), so they cannot outgrow the finite window set.

`infos` has neither property. Its complete reference set is the declaration, plus three accesses inside one helper (`info(Object caller)`, `:1608-1618`: `infos.get(caller)`, `!infos.containsKey(caller)`, `infos.put(caller, ci)`). There is no `remove`, no `clear`, no size cap, and `IdentityHashMap` holds its keys **strongly** — so unlike `records` there is no weak-reference fallback either.

**Why it grows.** The only caller is `UiPatches.onJavaCallEnter` (`:164`):

```java
if (UiRetain.noting) { try { UiRetain.noteCall(caller, self, args); } catch (Throwable t) { UiRetain.fail(t); } }
```

`noteCall` (`:1493`) calls `info(caller)` at `:1502`, and `caller` is the **`MethodCaller` instance the game passes into `MethodCaller.call`**. If Kahlua reuses one `MethodCaller` per call site the map is bounded; if it allocates per invocation, this is one permanent entry per call ever made during a recorded UI frame. `CallInfo` retains `Method` + `Object owner` (`:601-606`).

**Why it is not a live bug.** `noteCall` only runs while `UiRetain.noting` (an open recorded render), and that requires `uiRetained`, which is opt-in and off by default (`Keys.java:662`; `init()` at `:169-172` force-disables it when `uiVerify` is off). So this bites only a user who turned on the diagnostic.

**Recommended fix (P-12).** Make it a `WeakHashMap`, matching `records`, or add it to the same 600-frame prune block at `:954`. Either way the retained-value graph collapses as soon as the `MethodCaller` is unreachable. Behaviour risk Low — a re-entered call site would recompute its `CallInfo` instead of reusing it, which is what `records` already accepts.

---

### F-015 `BootFast` is 17 unrelated plan items in one 1,219-line class

- **Category** B · **Status** CONFIRMED — **not worth fixing** · **Impact** Low · **Fix** none proposed

The class is one flat sequence of `// ---- Exx name ----` sections, each a set of static pure helpers called from a matching `BootRewrites` hook:

```
 159 L   9  E10 animClipCache          84 L1046  E9  packIndex
 152 L 168  E11 luaPrecompile          61 L1160  E8  pngPaethFast
 107 L 320  E12 mipmapArrays           70 L 672  E4  earlyTilePacks
  95 L 888  E1  bootPump               69 L 468  E19 noLoadingScreen
  93 L 795  E2 earlyModels/E3 anims    53 L 742  E6  parallelDepthMaps
  50 L 582  E14 fmodAsync              45 L 537  E15 shaderWarmup
  41 L 427  E13 itemParamSwitch        40 L 632  E16 bodyAtlasPrewarm
  39 L 983  E17 noIntroWait/E18 click  30 L1130  E7  depthMapFast
  24 L1022  Plan 32 logoSkip
```

I looked for shared state or shared invariants that would justify a base class and found none: every section is static, side-effect-free except through `CacheDir`, and owns its own settings keys. The cost is purely that a change to one plan item must compile the other sixteen.

**Recorded as a non-proposal on purpose.** A split is mechanical but the class is stateless, so it buys review locality and nothing else — not worth a change-history disturbance unless someone is already editing one section. Note that the class does use the shared cache layer correctly (`CacheDir.of("anims")`, `CacheDir.queueWrite(...)`, `CacheDir.hash64`); its `PRE`/`PRE_KEYS` precompile maps both drain (removal on both success and compile-failure paths, `:223`/`:226`, and `PRE.remove` on read at `:236`), so there is no leak here.

---

### F-017 The bytecode method lookup is written out 28 times

- **Category** A · **Status** CONFIRMED · **Impact** Low-Med (maintainability, −28 LOC) · **Fix** P-11

The same lookup appears as a private helper in two files, byte-identical:

```java
// ActionRewrites.java:42-44 and PostRewrites.java:114-116
private static MethodModel find(ClassModel m, String name, String desc) {
```

and inline **26** more times across 12 files (`ActionRewrites`, `BakeRewrites`, `BootRewrites`, `FastTransform`, `LosFast`, `PostRewrites`, `SkinPalette`, `StateLevels`, `StreamRewrites`, `ZbTransform`, `ZombieMemo`, `ZombieRewrites`):

```java
m.methods().stream()
 .filter(x -> x.methodName().equalsString(name) && x.methodType().equalsString(desc))
 .findFirst().orElse(null)
```

A lenient `noneMatch(name && desc)` presence-check variant also exists (`CondFast.java:98,129,130`, `BodyModel.java:111`, `BootRewrites.java:729`). This is not a bug — every copy is correct — but the bytecode-rewrite surface is the part of the codebase most likely to need a uniform change (e.g. if matching ever has to consult the enclosing class), and today that change is 28 edits.

`FastTransform.replaceBody(...)` (`:184`) already proves the codebase accepts this kind of extraction into a shared helper.

**Recommended fix (P-11).** `static MethodModel Rewrites.method(ClassModel m, String name, String desc)` — the same two lines the existing privates hold — delete `ActionRewrites.find` and `PostRewrites.find`, and substitute the 26 inline copies.

---

### F-018 The GPU mip verifier's reference implementation rounds; the stock path it verifies against truncates

- **Category** D · **Status** CONFIRMED · **Impact** Low (latent oracle drift) · **Fix** P-13

Two independent mip-chain implementations exist, and one is the other's oracle.

`BootFast` reconstructs stock faithfully and says so in its comments — `px` ("stock getPixelClamped"), `neighbor` ("stock sampleNeighborPixelDiscard"), `add` ("stock getPixelDiscard") — ending `for (int c = 0; c < 4; c++) res[c] /= cnt;` (`BootFast.java:329-386`).

`GpuMips.reference` (`:238-277`) does not:

```java
next[o]     = (byte) ((sumR + 2) >> 2);
next[o + 3] = (byte) (max ? maxA : (sumA + 2) >> 2);
```

`(x + 2) >> 2` rounds to nearest; `x / 4` truncates.

**Checked against the real bytecode**, not against my reading of the algorithm: I extracted `zombie/core/textures/ImageData.class` from `/home/mitori/pzo-arm/ProjectZomboid-win/projectzomboid.jar` and disassembled it with `javap -p -c`. Stock `generateMipMaps` calls `scaleMipLevelMaxAlpha` for levels `i < 2` and `scaleMipLevelAverage` from `i >= 2`; `scaleMipLevelAverage` emits `iaload` / `idiv` / `iastore` with no rounding offset — plain integer truncation. So `BootFast` matches the game and `GpuMips.reference` does not.

**Consequence.** `GpuMips.verify` (`:215-236`) compares the GPU result against `reference(raw, w, h, count)` with a `worst > 1` tolerance. Rounding moves each channel by at most 1, which the tolerance absorbs — so the ±1 allowance that exists to tolerate GPU rounding also absorbs this off-by-one in the oracle, and a genuine 1-unit drift on the `i >= 2` levels would not be reported. `texMipsGpu` is opt-in and off by default (`Keys.java:1039`), so no user hits this today; it is a verifier that can no longer prove what it claims.

**Recommended fix (P-13).** Make `GpuMips.reference` truncate (`sum / 4`) so it matches stock and `BootFast`. Behaviour risk None (verifier-only). **Change the oracle and the verifier in separate commits** so the diff shows whether the tolerance still needs to exist.

---

## 4. Consolidation proposals

Ordered by impact ÷ effort, highest first.

### P-03 — Cache rewrite lookup by class name

| | |
|---|---|
| **Resolves** | F-003, (F-011 partly) |
| **Impact** | Runtime **Med**, Load **Med**, Code size **0**, Maintainability **Low** |
| **Effort** | **S** |
| **Behaviour risk** | **None** — pure lookup; same order, same list contents |

**What to merge.** Replace the linear scan in `Rewrites` with a map built once, after `ALL` is complete.

**Concrete change** (`src/pzbutter/Rewrites.java`, replace `:270-274`, plus one field):

```java
    /** One lookup per transformed class instead of a scan of ALL (207 entries) per class load. */
    private static final java.util.Map<String, List<R>> BY_CLASS = byClass();

    private static java.util.Map<String, List<R>> byClass() {
        java.util.HashMap<String, List<R>> m = new java.util.HashMap<>();
        for (R r : ALL) m.computeIfAbsent(r.cls(), k -> new ArrayList<>(2)).add(r);
        java.util.HashMap<String, List<R>> out = new java.util.HashMap<>(m.size() * 2);
        for (var e : m.entrySet()) out.put(e.getKey(), List.copyOf(e.getValue()));
        return java.util.Map.copyOf(out);
    }

    static List<R> forClass(String cls) {
        return BY_CLASS.getOrDefault(cls, List.of());
    }
```

Call sites stay unchanged: `FastTransform.java:60`, `FastTransform.java:86`, `BakeRewrites.java:626`.

**How to verify.** `./build.sh` (runs `SelfTest` and `RewriteChainTest`), then `tools/rewritecheck.sh` if present; assert in a test that `Rewrites.forClass("no/such/Class")` is empty and not null.

---

### P-04 — Memoize the game revision

| | |
|---|---|
| **Resolves** | F-004 |
| **Impact** | Load **Med**, Runtime **Low**, Code size **−0**, Maintainability **Low** |
| **Effort** | **S** |
| **Behaviour risk** | **None** — the value is a constant of the installed game |

**Concrete change** (`src/pzbutter/Preload.java`, wrap `:234-246`):

```java
    /** The revision from zombie/GitVersion.class; a constant of the install, so read once. */
    private static volatile String revision;

    static String gameRevision() {
        String r = revision;
        if (r != null) return r;
        revision = r = readRevision();
        return r;
    }

    private static String readRevision() {   // the old body, unchanged
```

**How to verify.** `./build.sh`; `python3 tools/featmatrix.py`; a `SelfTest` assertion that two calls return the same instance.

---

### P-05 — One daemon-pool factory in `Threads`

| | |
|---|---|
| **Resolves** | F-005 |
| **Impact** | Maintainability **Med**, Code size **−15 LOC**, Load **Low** |
| **Effort** | **S** |
| **Behaviour risk** | **None** — thread names and priorities preserved verbatim |

**What to extract.** `Threads.daemonPool(int n, String name, int priority)` returning an `ExecutorService`, built on `Threads.daemon`.

```java
    /** A fixed daemon pool whose threads carry the PZ Butter name and the given priority. */
    static java.util.concurrent.ExecutorService daemonPool(int n, String name, int priority) {
        return java.util.concurrent.Executors.newFixedThreadPool(Math.max(1, n), r -> {
            Thread t = daemon(r, name);
            t.setPriority(priority);
            return t;
        });
    }
```

**Call sites to change** (7): `BootDirs.java:77`, `BootFast.java:202`, `ModInfoPrefetch.java:52`, `ScriptPrep.java:56`, `RenderPrep.java:52`, `BorderBits.java:301`, `ZbsKeys.java:162`.

`BootFast.java:202` becomes:

```java
prePool = Threads.daemonPool(Math.max(1, Runtime.getRuntime().availableProcessors() - 2), "PZButter-lua-precompile", Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
```

**How to verify.** `./build.sh`; `pzbutter.BootDirsBench`; grep that no `new Thread(` remains outside `Threads.java`.

---

### P-06 — Delete the five unread settings keys

| | |
|---|---|
| **Resolves** | F-006 |
| **Impact** | Code size **Low** (5 keys × key row + META + SETTINGS.md + options row), Correctness **Low** (a switch that lies) |
| **Effort** | **S** |
| **Behaviour risk** | **None** — never read |

**Concrete change.** Remove `devWovenDump`, `devWovenUse` (`Keys.java:540-541`, META `:1119-1120`) and `smoothDamnLib`, `smoothKi5`, `smoothTsarsLib` (`Keys.java:542-544`, META `:1121-1123`); drop their `SETTINGS.md` rows and their featmatrix rows in `tools/featmatrix.tsv`; drop the stale `smoothDamnLib` entry from the `ArchTest.java:205` allowlist.

**How to verify.** `python3 tools/featmatrix.py` (it requires every `Keys.java` key to have exactly one featmatrix row — the roster must shrink together), `tools/doc_row.py --check`, `./build.sh`.

---

### P-11 — One method-lookup helper for bytecode rewrites

| | |
|---|---|
| **Resolves** | F-017 |
| **Impact** | Maintainability **Med**, Code size **−28 LOC** |
| **Effort** | **S** |
| **Behaviour risk** | **None** — pure call substitution; identical body |

**Concrete change.** Add to `Rewrites`:

```java
/** The method with this name and descriptor, or null. */
static MethodModel method(ClassModel m, String name, String desc) {
    return m.methods().stream()
        .filter(x -> x.methodName().equalsString(name) && x.methodType().equalsString(desc))
        .findFirst().orElse(null);
}
```

Then delete the two byte-identical privates and point their callers at it:
- `ActionRewrites.java:42-44` (`find`), call sites at `:198`, `:220`, `:270`
- `PostRewrites.java:114-116` (`find`), call sites at `:99` and others

and substitute the 26 inline copies in `ActionRewrites`, `BakeRewrites`, `BootRewrites`, `FastTransform`, `LosFast`, `PostRewrites`, `SkinPalette`, `StateLevels`, `StreamRewrites`, `ZbTransform`, `ZombieMemo`, `ZombieRewrites`.

Leave the lenient `noneMatch(name && desc)` presence checks alone (`CondFast.java:98,129,130`, `BodyModel.java:111`, `BootRewrites.java:729`) — they answer a different question (does it exist?) and folding them in would change wording.

**How to verify.** `pzbutter.SelfTest`, then `pzbutter.WeaveCheck` (the real weave, which is what actually exercises these helpers), then `python3 tools/advice_access.py`. Because the body is byte-identical, `WeaveCheck` should be bit-for-bit unchanged — if it is not, the substitution was wrong.

---

### P-12 — Give `UiRetain.infos` the eviction its sibling map already has

| | |
|---|---|
| **Resolves** | F-014 |
| **Impact** | Runtime **Low** (diagnostic only), Maintainability **Low-Med** (two maps with the same lifetime, only one pruned) |
| **Effort** | **S** |
| **Behaviour risk** | **Low** — a re-entered call site recomputes `CallInfo` instead of reusing it; `records` already accepts exactly this |

**Concrete change.** One of two, not both:

```java
// Option A — one word, matches records' semantics
:145  private static final Map<Object, CallInfo> infos = new WeakHashMap<>();

// Option B — prune alongside records, inside the existing 600-frame block
:954  if (++uiFrame % PRUNE_EVERY == 0) {
          records.values().removeIf(r -> uiFrame - r.lastFrame > PRUNE_EVERY);
          infos.values().removeIf(ci -> !ci.seenThisEpoch());
      }
```

Option A is the smaller diff and is what `records` already does one line above. Option B is only preferable if `CallInfo` must survive a window that is still alive — I did not establish that it must, so **prefer A**.

**How to verify.** With `uiRetained=true` and `uiVerify=true`, `UiRetain.recordCountForTest` (`:1639`) exists already; add a sibling assertion that `infos` does not grow across two identical recorded frames. Then the S9 `devScene=ui` preset (`tools/run.sh:75-85`) with `uiCensus` on.

---

### P-13 — Make the GPU mip oracle truncate like the game does

| | |
|---|---|
| **Resolves** | F-018 |
| **Impact** | Runtime **None**, Diagnostics **Med** (restores what `verify` can prove) |
| **Effort** | **S** |
| **Behaviour risk** | **None** — verifier-only; `texMipsGpu` output is untouched, defaults off (`Keys.java:1039`) |

**Concrete change.** `GpuMips.reference` (`:238-277`), replace the rounding with truncation to match stock `scaleMipLevelAverage` and `BootFast`'s `res[c] /= cnt`:

```java
next[o]     = (byte) (sumR / 4);
next[o + 3] = (byte) (max ? maxA : (sumA / 4));
```

**Once that lands, re-check the tolerance.** `GpuMips.verify` (`:215-236`) currently fails at `worst > 1`. If the ±1 existed only to absorb the oracle's rounding, it can tighten to `worst > 0`; if it is absorbing genuine GPU rounding, it stays. That is why this is two commits, not one: the second commit's message should state which number the real GPU produced.

**How to verify.** `GpuMipsTest` (if it asserts the reference against a hand-computed chain it will need the same change) plus a run with `texMipsGpu=true`; compare `mips` counters in the in-game log against the `BootFast` CPU path on the same textures.

---

### P-01 — One `ClassFileTransformer` base class

| | |
|---|---|
| **Resolves** | F-001 |
| **Impact** | Maintainability **High**, Code size **−40 LOC**, Runtime **None** |
| **Effort** | **M** |
| **Behaviour risk** | **Low** — log strings must stay byte-identical (`SelfTest` asserts some) |

**What to extract.** `abstract class ClassTransformer implements ClassFileTransformer` in `pzbutter`, with:

```java
abstract class ClassTransformer implements ClassFileTransformer {
    private final String target;      // internal name, e.g. "zombie/iso/WorldStreamer"
    private final String logName;     // e.g. "wakeTransform"
    volatile boolean transformState;
    volatile String transformReason = "";

    ClassTransformer(String target, String logName) { … }

    @Override public final byte[] transform(Module m, ClassLoader loader, String className,
                                            Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        try {
            if (className == null || !className.equals(target)) return null;
            byte[] out = rewrite(bytes, loader == null ? ClassLoader.getSystemClassLoader() : loader);
            … state/reason + one Log.say …      // subclasses supply the reason text via a hook
            return out;
        } catch (Throwable t) { … }
    }

    /** Null when the rewrite did not apply; the reason is recorded by the base. */
    abstract byte[] rewrite(byte[] bytes, ClassLoader loader);
    abstract String notFound();          // "threadLoop not found", "updateAsyncTransactions not found"
    /** The class's existing static test entry stays; one line: new X().transform(null, null, TARGET, null, null, bytes) */
}
```

**Call sites.** `FileTransform`, `WakeTransform`, `TexTransform` extend it (`src/pzbutter/FileTransform.java:27-42`, `WakeTransform.java:26-42`, `TexTransform.java:25-38`). `CensusTransform`/`WorkerTransform`/`ZbTransform` can follow later — they have extra per-site loops and should be converted one at a time.

**Keep** the existing `static byte[] transform(byte[])` test entry on each class (used by `test/pzbutter/*TransformTest`), delegating to the new instance.

**How to verify.** `./build.sh` — `SelfTest` compares the exact `Log.say` text for `fileTransform` and `wakeTransform`; also run `pzbutter.WeaveCheck`.

---

### P-02 — One owner/depth trampoline for the three memo windows

| | |
|---|---|
| **Resolves** | F-002 (partly) |
| **Impact** | Maintainability **Low-Med**, Code size **−25 LOC** (not −60: see the caveat) |
| **Effort** | **M** |
| **Behaviour risk** | **Medium** — each window has a *different admission rule*, and those rules are what the tests assert |

**What is actually shared.** Only the owner/depth/nesting trampoline:

```java
// RecalcMemo.java:62-79
public static synchronized void enter() {
    Thread cur = Thread.currentThread();
    if (active) { if (cur == owner) depth++; return; }
    owner = cur; depth = 1; active = true;
}
public static synchronized void exit() {
    if (!active || Thread.currentThread() != owner) return;
    if (--depth > 0) return;
    active = false; owner = null; forget();
}
```

**What is *not* shared — and this is the caveat.** The three diverge at the moment of admission, not in bookkeeping:

| Window | Admission | Teardown |
|---|---|---|
| `RecalcMemo` (:62-79) | unconditional once `guard` passes; `active` flag | `forget()` |
| `PairMemo` (:78-95) | **refuses the window entirely** if `!ready()`; `guard.on \|\| check.on` | `Arrays.fill(owners, null)`, clears `windowGetter` |
| `RecalcDefer` (:83-105) | computes `delaying = defer.on && hooked` **before** deciding to open; can bail after computing `hooked` | runs or diffs `pending`, clears it, resets `running`/`delaying` |

So a base class can only hold `owner`/`depth` and the two `synchronized` keywords; everything interesting stays in the subclass. **The realistic saving is ~25 lines, not the 60 I first estimated**, and the extraction adds an indirection to three methods that are already correct and covered.

**Honest recommendation: do this last, or not at all.** The duplication is real but the divergent middle means the abstraction is thin, and F-002's real cost is that a fix to the shared trampoline must be applied three times — a maintenance risk, not a bug.

**Concrete shape, if done.** Note the name: `pzbutter.Window` already exists (`Window.java`, Plan 38 T12 — the once-a-period `due`/`ready` timer used by `Quality`, `LogDedupe`, `Census`). Call the new one `MemowWindow` or `OwnerWindow`, or the extraction collides with a live class.

```java
abstract class OwnerWindow {   // NOT "Window": pzbutter.Window.java already exists
    protected volatile Thread owner;
    protected int depth;
    /** Called once per outer enter, on the owner thread, before depth becomes 1. False = do not open. */
    protected abstract boolean admit();
    /** Called once per outer exit, on the owner thread, after depth reaches 0. */
    protected abstract void close();
    protected final synchronized void enterShared() { …trampoline, calling admit()… }
    protected final synchronized void exitShared()  { …trampoline, calling close()… }
}
```

**How to verify.** `RecalcMemoTest`, `PairMemoTest`, `RecalcDeferTest` in `test/pzbutter` — the admission rules are exactly what they assert, so they are the gate. Then `./build.sh` and the S4/S6 scene presets (`tools/run.sh:75-85`), comparing `handoff`, `pairMemo` and `recalcDefer` counters.

---

### P-10 — Rejected: merging advice holders that differ in `@Uses`

| | |
|---|---|
| **Would have resolved** | F-007, F-008, F-009 |
| **Status** | **WITHDRAWN** — the constraint below makes every one of these a behaviour change |
| **Behaviour risk if done anyway** | **Medium-High** |

**Why it cannot be done.** `@Uses` is read **per holder**, not per outer class, and `ModCompat` uses it to force settings off when another mod patches the same game method:

```java
// ModCompat.java:73-77 — the holder's @Uses, else its declaring class's
static String[] keysOf(Class<?> holder) {
    Uses u = holder.getAnnotation(Uses.class);
    if (u == null && holder.getDeclaringClass() != null) u = holder.getDeclaringClass().getAnnotation(Uses.class);
```

`ModCompat.apply` (`:237-252`) collects **every** key held by a conflicting holder and returns them for `Settings.forcedOff`:

```java
for (String[] c : conflicts(ours, theirs)) {
    String[] held = KEYS.get(c[0]);
    if (held == null) held = new String[0];
    …
    keys.addAll(List.of(held));
}
```

So the split is load-bearing, and the four `loadInMainThread` holders prove it — they exist precisely so each carries its own one-key list:

| Holder | `@Uses` |
|---|---|
| `RecalcMemoWindow` (`StreamPatches.java:90`) | `handoffRecalcFast` |
| `DeferWindow` (`:115`) | `devRecalcDeferCheck`, `handoffLinkDefer` |
| `PairWindow` (`:125`) | `handoffPairMemo`, `devPairMemoCheck` |
| `BorderWindow` (`:135`) | `handoffBorderBits`, `devBorderBitsCheck` |

Merging them into one holder would make `@Uses` a single five-key list, so a third-party mod patching `IsoChunk.loadInMainThread` would force **all five** features off instead of the one that actually conflicts. Same for the `loadMod` quartet (`bootSampler`, `modScanWalk`, `bootProgress`, and the outer `BootScreen.COMPAT` pseudo-key on `BootPatches`) and the two `glUseProgram` holders (`bakeNoSync…gpuStats…glCounters` vs `uniformCache`).

The invariant is enforced by `test/pzbutter/LuaGateTest.java:1374-1392` (`keysTableCoversEveryHolder`), which asserts every holder has a non-empty `@Uses` and pins four specific holder→keys mappings.

**What remains valid from these findings.** The *observation* stands: these methods have 2–4 woven advice pairs each, and the ordering between them is advisory rather than visible in the source. That is a maintainability note (§7.2 / F-011), not a consolidation.

**What to do instead.** Leave the holders split. If ordering ever becomes a real bug, the fix is a documented ordering contract in `StreamPatches`/`BootPatches` (which order the holds apply in), not a merge.

---

## 5. Quick wins (effort S, behaviour risk None/Low)

| Order | Proposal | Why first |
|---|---|---|
| 1 | **P-03** `Rewrites.BY_CLASS` | Pure lookup; removes an allocation from every class the game defines |
| 2 | **P-04** revision memo | Five lines; removes repeated whole-class-file parsing |
| 3 | **P-06** delete 5 dead keys | Pure deletion; fixes a switch that lies to the user |
| 4 | **P-05** `Threads.daemonPool` | Mechanical; removes a `setDaemon` bypass |
| 5 | **P-11** `Rewrites.method` | 28 call sites, byte-identical body; `WeaveCheck` proves it |
| 6 | **P-13** mip oracle truncation | Verifier-only; restores a diagnostic that currently can't fail |
| 7 | **P-12** `UiRetain.infos` eviction | One-word change; bounded behind two opt-in keys, so last of the S items |

(P-07, P-08, P-09 were withdrawn — see P-10.)

---

## 6. Suggested order of execution

```
P-03 (no deps)  ─┐
P-04 (no deps)   ├─ independent, Effort S, land first
P-06 (no deps)   │
P-05 (no deps)   │
P-11 (no deps)   │
P-13 (no deps)   │
P-12 (no deps)  ─┘
                 ↓
P-01 (one transformer base; convert one transformer per commit)
                 ↓
P-02 (one window class; prerequisite for anything that touches RecalcMemo/Defer/PairMemo)
```

- All seven S items touch disjoint files and can land together; `./build.sh` runs `SelfTest`, `WeaveCheck` and `advice_access.py`, which is exactly the gate each one needs.
- P-05 before P-01 is for review clarity only, not correctness.
- **P-13 should be two commits**: change the oracle, then decide the tolerance from the measured GPU output.
- P-02 must land alone: it is the only change that touches the three window state machines tests assert on.

**Withdrawn:** P-07, P-08, P-09 (advice-holder merges) — see P-10 for why `@Uses` granularity forbids them.
**Considered and declined:** splitting `BootFast` (F-015) — stateless, 17 independent sections, review locality only.

---

## 7. Coverage check, not-issues, gaps, human review

### 7.1 Every feature bucket accounted for

All 17 buckets from `tools/featmatrix.tsv` appear below. Categories A–F were searched for each; G was searched once (it is a whole-jar property, F-013).

| # | Bucket | Features | Outcome |
|---|---|---|---|
| 1 | boot / load / asset pipeline | 21 | F-001, F-004, F-005, F-008, F-011, F-015, F-017 |
| 2 | diagnostic / dev | 27 | F-005 (Census/Telemetry go through the uncached `gameRevision`), F-006 (`devWoven*`) |
| 3 | frame pacing / delivery | 15 | **No issues found** — the `frameStep` fan-out (16 calls) was read handler by handler; every one early-returns on a cheap guard read and none allocates. Cheapest correct shape already. |
| 4 | Lua runtime / general game thread | 14 | F-008 (shared `RunLua`/`LoadFile` boot observers), F-012 (Lua patches are per-method, no duplicate logic found). `LuaPatches` (1,117 LOC) read end to end: 8 sections → ~9 guards, each holder carries exactly its own `@Uses` keys, no overlap. |
| 5 | zombie simulation, zombie render, animation | 18 | **No issues found** — `ZombiePatches`/`ModelPatches`/`ZombieRewrites` advice roster read; 19+24 holders over mostly distinct methods; the one shared method (`MovingObjectUpdateScheduler.update`, `ZombiePatches:463` + `PipePatches:10`) belongs to two different pipelines (`entityUpdatePipeline` vs particle updates) and does not touch the same state. |
| 6 | chunk textures, bakes, cutaway, trees | 15 | F-001 (`TexTransform`), F-005 (`BorderBits` pool), F-007 (`BorderWindow`) |
| 7 | mod optimization | 41 | F-006 (`smooth*`), F-010 (`BetterGeneratorInfo`), plus the `PZBClaim` copy note in §7 below |
| 8 | user-facing change | 14 | F-006 (5 dead keys are user-visible switches) |
| 9 | fix / guard (no perf intent) | 12 | **No issues found** — `ModCompat` is the single force-off resolver and is consulted from `Settings.gate`, so there is no second path to diverge. |
| 10 | GPU buffers, draw submission | 10 | F-009 (same-file `glUseProgram` pair), F-012 (Gl/Gpu overlap cleared), F-018 (mip oracle drift) |
| 11 | lighting, weather, rain, fog, puddles | 9 | **No issues found** — `WorldPatches` (19 holders) has distinct guards per feature; no two holders on one lighting method beyond the cleared pairs. |
| 12 | UI windows, Lua UI | 8 | F-014 (`UiRetain.infos` unbounded). `UiRetain` read end to end: `records` pruned at `:954`, `checks`/`writeLogs` window-keyed, only `infos` unbounded. `UiPatches`' two `UIElement.update` holders (`:100`, `:374`) gate on different guards and do not duplicate logic. |
| 13 | sound | 6 | **No issues found** — `SoundPatches` 20 holders, 9 guards, one bucket; no duplicate method. |
| 14 | chunk streaming, handoff | 6 | F-002, F-007, F-005 (`BorderBits` pool) |
| 15 | server | 5 | **No issues found** — `Side.allowed` gates all `Where.SERVER` keys (F-013); `ServerPatches` 11 holders on distinct methods. |
| 16 | multiplayer client | 4 | **No issues found** — `MpClientPatches` 10 holders, `mpClient()` resolved without loading game classes (`Side.java:44-53`). |
| 17 | platform not present here | 3 | **No issues found** — `corePlacement`, `gpuPstate`, `workerQosMac` are declared and guarded off on Linux; not reachable in this environment, so nothing to consolidate. |
| 18 | world map | 2 | **No issues found** — `MapPatches` 6 holders, one guard (`map speed-ups`), distinct methods. |


### 7.2 Not issues — checked and cleared, with the reason

| Thing | Why it is not a finding |
|---|---|
| Per-frame fan-out in `Patches.java` (16 calls) | Every exit handler early-returns on a guard read; worst prologue is 4 cheap calls (`ZombiePatches.onFrameEnd`). A dispatch table would add indirection the JIT already folds. |
| `PZBClaim.lua` present 6× (identical md5 `b1fcb014…`) | The engine loads one file per mod path; `tools/fixmods.py:120-136` **enforces byte equality** across all copies. Required duplication. |
| `@Guarded("X.guard")` **plus** inline `if (X.guard.on)` | `@Guarded` defaults `check() = false` (`Guarded.java:19-25`), so it only weaves try/catch→`fail(t)`. The inline check is the off-switch. Intended design. |
| 11 group-switch keys (`frameFeatures` …) never quoted | Generated from `Group.values()` × `Overrides.groupSwitch` (`Keys.java:634-636`, `Overrides.java:30-35`) — one source of truth. |
| `ChunkSlack` vs `SlackWork` | `ChunkSlack` implements `SlackWork.Producer`; the shared method names are the interface. Not duplicates. |
| `UpdateBatch` / `PostBatch` / `SepBatch` / `ActionBatch` / `PipeBatch` (2,762 LOC) | Same shape (Guard + ThreadLocal + `status()` + bail mechanism) but different invariants and game hooks. Only the `status()` string building is shared boilerplate; not worth a base class. |
| `Settings.flag` per-call cost | Memoized (`flagMemo`), and no `Settings` read sits in a per-frame path — the 7 reads inside loops are all init/registration time. |
| `ChunkDump.tick` per-frame | Gated: `if (!on || done) return;` (`ChunkDump.java:30-31`). |
| Dead private methods (23 hits by ≤1-reference scan) | Reflective/override/serialization hooks or test seams (`SpottedStack.readObject`, `ZbsKeys.realFetch`, `RecalcPool.reflectGetter`). |
| 35 sites writing `Settings.enabled && Settings.flag(k)` | `flag()` already checks `enabled`; harmless redundancy, not worth 35 edits. |
| Nested `Features.run` (F-011) | No name overlap with `Features.ALL` — ordering is hidden but nothing initialises twice. Documented, no code change. |
| "Unreferenced methods" scans | Symbol-frequency counting is the wrong tool here and produced three false reports during this audit (807, then 217, then 131 hits). Qualified calls (`Receiver.method(`) were rejected by a lookbehind, `X::method` references were missed, and GLSL functions inside Java string literals (`GpuMips.java:58 imageStore`) were read as declarations. A correct pass leaves ~5 genuinely unused private helpers (`JvmJson.markerItem`, `UpdateBatch.snapY`/`snapZ`, `BootFast.forgetClaims`, `ServerFixes.resetPrewarmForTest`). Not worth a change. |
| `UiRetain.records`, `checks`, `writeLogs` | Bounded: `records` is a `WeakHashMap` **and** pruned every 600 frames; the other two are keyed by window name. Only `infos` is unbounded (F-014). |
| `BootFast.PRE` / `PRE_KEYS` precompile maps | Both drain: `PRE_KEYS` removes on success (`:223`) and on compile failure (`:226`); `PRE` is removed on read (`:236`). No leak. |
| `BootFast` 1,219 LOC | 17 independent `// ---- Exx ----` plan sections, all static and stateless. Splitting buys review locality only — see F-015 (recorded, not proposed). |
| `LuaPatches` 33 advice bodies | Not unread: 8 sections map to ~9 guards, each holder carries exactly its own `@Uses` keys, no overlap. No duplicate logic. |

### 7.3 Not covered (unfinished reading — do not assume clean)

| Area | What is missing |
|---|---|
| Lua sources (160 files) | Only the duplicate-file scan (explained above) and `PZBClaim` were examined; no Lua-level performance audit was done. This is the largest remaining blind spot. |
| Fix-mod jars (24) | Only `advice_access.py`'s contract and the `BetterGeneratorInfo` duplicate tree were examined; the compiled `*_Perf.jar` bodies were not disassembled. |
| `bench/` (12 files) | Not run. All verification steps above are written as commands, not executed — the game is not launched without asking. |
| Mixin/weave internals (`GuardWeave.java`, `WovenJar`) | Read the contract (`WovenJar.checked`, `advice_access.py`), not the transformer internals. |
| `GpuPatches` / `GlPatches` bodies beyond the hooks | Only the duplicated handful of hooks and the guard pattern were read; the remaining ~30 holders were not audited for duplicate *logic*. |

### 7.4 Needs human review

1. **F-010** — whether `mod/PZButter_BetterGeneratorInfo/42/` may be deleted (depends on whether any supported install is 42.0–42.19).
2. **F-006** — confirm the three `smooth*` keys were intentionally superseded by `Targets.enabled`, not left half-migrated.
3. **F-007 / F-008** — the advisory ordering between the split holders is decided by ZombieBuddy, not by this source. If a future bug looks like ordering, log it from a running game before changing anything.
4. **F-018** — whether the `worst > 1` tolerance in `GpuMips.verify` exists to absorb GPU rounding or was only papering over the oracle's own rounding. Only a real GPU run answers that; it decides whether P-13's second commit tightens the tolerance.
5. **F-014** — whether Kahlua allocates a fresh `MethodCaller` per invocation or reuses one per call site. That single fact decides whether `infos` is bounded in practice or leaks; I could not establish it from this source alone.
