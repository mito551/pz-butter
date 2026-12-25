# Living Props Revived: performance contributions (VLP_Perf)

Target: `LivingPropsRevived` 1.1.0 (repository pz-mods), which continues "Viewpoint: Living Props" (workshop 3816442251) and its
42.22 community patch (3840916373) as one mod. Until 2026-12-25 this add-on was `PZButter_ViewpointLivingProps`, for those two.
The reviewed original of an overridden file is recorded in `upstream/client/<name>.lua.sha256` (the file itself is not kept).
The target reports a failing update once in the log; the overrides leave that out.

Five files are overridden:

- `ViewpointLivingPropsClocks.lua`: upstream plus a 250 ms per-clock cache of the Viewpoint
  on-screen check (`onScreenCached`).
- `ViewpointLivingPropsSwitches.lua`: upstream plus precomputed overlay sprite names (upstream
  concatenated them per switch update), `isPowered`/`viewChanged` probes without a per-call
  closure, and `scanNear` re-running only when the player's square changed or 10 s passed
  (upstream rescans every 90 ticks regardless).
- `ViewpointLivingPropsDoorCurtains.lua`: upstream plus probes without a per-call closure, the
  legacy clear of the door object (and, while Viewpoint is off, the host sweep) running once
  per door — the script itself never writes those overlays again — and `scanNear` re-running
  only when the player's square changed or 10 s passed.
- `ViewpointLivingPropsAppliances.lua`: upstream plus `onScreen`/`viewChanged` probes without a
  per-call closure and `scanNear` re-running only when the player's square changed or 10 s passed
  (upstream rescans 25x25 squares every 90 ticks regardless).
- `ViewpointLivingPropsContents.lua`: upstream plus `stillThere`/`giveBack` probes without a
  per-call closure (that file is already incremental: it walks the area one row per step and
  only re-checks tracked furniture).

The earlier map+array rewrites of the other modules were dropped: they allocated a new table per
update for no gain (and leaked/broke clock and fireplace tracking), so those modules now load
from the original mod.

On an update of the mod: copy the new upstream files here, re-apply the hunks above and bump the version
in the guard at the top of each override.
