# TODO

## In-game checks (need the PC unattended — not run yet)

### Plan 26 — rainTiles (`plan-26-rain-tiles` @7508e82), Task 4

- [ ] Arms: `off=""`, `on="rainTiles=true"`.
- [ ] Console: the `on` arm prints the `[PZButter] rainTiles:` minute line with a rising copy count, and no `[PZButter] rainTiles failed`.
- [ ] Look at it at zoom 1 and at the widest zoom, standing and walking: rain and snow cover the whole screen with no seams between cells, no missing strip at a screen edge, no doubled streaks; clouds and fog unchanged; indoors (weather mask) unchanged. Any visible difference from `off`: the key stays off; record what was seen.
- [ ] Decide by the 2 % rule of Plan 24 Task 5. A win in either setting with no loss in the other and a clean look test → `rainTiles` goes on by default (template, `ON_BY_DEFAULT`, the test's key lists, `SETTINGS.md`). Otherwise it stays off. If the game thread gained but fps did not move, the render thread is the limit in rain: record that, it is the entry condition for stage 2.
- [ ] Write the table and the decision into `docs/plans/2026-11-15-plan-26-progress.md` (private docs worktree).

### Plan 27 — puddleDepthFast (`plan-27-puddle-depth` @3143d25)

- [ ] In-game check owed per the plan's ledger: drive and walk through puddles with the key on and off, at zoom 1 and the widest zoom, in rain and after it; puddle edges, depth fade and reflections must look identical. Any difference → the key goes back off.
- [ ] Confirm the ~15 % bench win shows as no regression in the frame log (puddle rendering is a small share of a frame; a flat frame log is expected and fine).

### Plan 28 — squareDefer (`plan-28-square-defer` @ad749bb), checks (a)–(f)

- [ ] **(a) Single player:** a fast drive on a long road with the full mod list. The frame log shows fewer frames over 33 ms than with `squareDefer=false`, and with `squareDeferTiming=true` the queue depth rises and drains.
- [ ] **(b)** Step out with a backlog; open the world map with a backlog.
- [ ] **(c)** Quit to the menu mid-backlog and load another save.
- [ ] **(d) Generator Hose case:** a generator square's handlers run on arrival.
- [ ] **(e) Dedicated server restart:** the log shows the starting-area line at `OnServerStarted`. With `serverCellSpread=true`, cells still finish.
- [ ] **(f)** With Let Me Drive! enabled, the log shows the off line.
- [ ] **Default:** set `squareDefer`'s default from (a) and (e) (defaults on merits).

## Reviews owed

Command Code credits are exhausted, so no reviewer subagent can run on that provider. Reviews are dispatched on the same model as this session instead.

- [x] Plan 26 phase review — `plan-26/.superpowers/sdd/2026-11-15-pz-butter-plan-26-rain-tiles/review-ff73953..0c6723d.diff` (fixes 7508e82)
- [x] Plan 27 phase review — `plan-27/.superpowers/sdd/2026-11-15-pz-butter-plan-27-puddle-depth/review-ea570fa..402d630.diff` (fixes 3143d25)
- [x] Plan 28 phase review — `plan-28/.superpowers/sdd/2026-11-18-pz-butter-plan-28-square-defer/review-402d630..7a22782.diff` (plus 597abcf, the enterWorld invariant commit)
- [x] 24f world-io — `plan-24f/.superpowers/sdd/2026-11-10-pz-butter-plan-24f-world-io/review-0c6b78f..a20976d.diff`
- [x] 24g quality-governor — `plan-24g/.superpowers/sdd/2026-11-10-pz-butter-plan-24g-quality-governor/review-a20976d..69fb54a.diff` (fixes 800d861)
- [x] 24c+24d spike-spans + bench — `plan-24b/.superpowers/sdd/2026-11-10-pz-butter-plan-24d-bench/review-189d603..82281a6.diff`

## 24c+24d review follow-ups (diagnostics only — no gameplay effect)

- [ ] `SpansTest` writes `~/PZButter.properties` and never restores it, so a plain `./build.sh` replaces a developer's real config. Save the bytes and restore in a `finally`, or point Settings at a temp dir. **Do this one first: it damages the machine.**
- [ ] I1: the spike line and the unexplained share use the frame's work time, not the interval that defined the spike, so a 100 ms interval with 10 ms of work prints 10.0 ms, and the `gc` window never sees a pause that happened during the limiter wait. Pass `frameStartNs + intervalNs` and `intervalNs / 1e6` through `FrameClock`/`SpikeAttribution`.
- [ ] I2: `AllocGc.eventsBetween` steals telemetry's GC queue on the main thread every frame, so `gc_pauses` collapses to ~0 and a monitor is taken on the frame path. One pump, with `drainMinute` counting deltas by a monotonic index.
- [ ] I3: with only `stallCapture` on, one old stall is re-dumped every 60 s (`FrameGap.gapEnd` never resets). Remember `lastGapEnd` and refuse a non-newer gap.
- [ ] I4: the settle's chunk condition is vacuous with `chunkPacing` off (the default), so `settle=auto` starts on frame stability alone. Add `devSceneSettle` to `StreamPatches.Poll`'s `@Uses`.
- [ ] I5: `bench.py` opens its output before `benchjson` can exit 2, leaving a zero-byte JSON that makes `compare.py` raise. Temp name plus `os.replace`.
- [ ] I7: three categories silently need other keys (`gl-upload` needs `glCounters`, `gc` needs `telemetryLevel > 0`, `context` needs `spikeContext`). Report them as unavailable in the line instead.
- [ ] Minors: M1 the minute `dropped` double-counts (reset sets `lastDropped = 0` while `Spans.dropped` is lifetime); M2 overflow spans are in their category but not in the union, so they count twice and are not clipped to the frame; M3 `SpikeAttribution.lines` grows one string per spike line for the session; M5 `Spans.add/addOff` lost variant A's try/bounds checks, so "hooks never throw" depends on every caller; M6 the Lua label uses `prototype.lines[0]`; M7 `PathFindBehavior2` is pinned on both overloads and one static `startNs` makes the inner exit drop the outer span; M8 `benchjson.telemetry` returns partial medians for a truncated CSV; M9 `compare.py --vs` groups all baseline labels into one; M10 `ScenePan.parse` accepts NaN/Infinity; M11 `Spans.begin()` is dead; M12 with the key on the frame path allocates ~10 objects per array per frame, and `FrameGap.add` is `synchronized` every frame.
- [ ] I6 correction (ledger text, not code): the 24c variant section describes the single-CAS-ring design that was rejected; what shipped is the per-thread-ring design the tests and drainer cover.
