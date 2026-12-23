# Viewpoint Living Props: performance contributions (VLP_Perf)

Upstream (workshop 3816442251, modversion 1.0.3): the reviewed original of an overridden file is
recorded in `upstream/client/<name>.lua.sha256` (the file itself is not kept; compare a new
upstream copy against that checksum).

The 42.22 community patch (workshop 3840916373, version 1.0.3-b42.22-communitypatch, same mod id) changes three of these
files. Its behaviour is in the overrides too, switched by the installed version (`COMMUNITY`): clocks move at 0.5 s / 0.25 s
and show the game time without power, a switch redraws at once. Its error prints are left out. Checksums hold both versions.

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

On a VLP update: copy the new upstream files here, re-apply the hunks above and bump the version
in the guard at the top of each override.
