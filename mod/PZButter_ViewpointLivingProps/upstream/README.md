# Viewpoint Living Props: performance contributions (VLP_Perf)

Upstream (workshop 3816442251, modversion 1.0.3): the reviewed original of an overridden file is
recorded in `upstream/client/<name>.lua.sha256` (the file itself is not kept; compare a new
upstream copy against that checksum).

Two files are overridden:

- `ViewpointLivingPropsClocks.lua`: upstream plus a 250 ms per-clock cache of the Viewpoint
  on-screen check (`onScreenCached`).
- `ViewpointLivingPropsSwitches.lua`: upstream plus precomputed overlay sprite names (upstream
  concatenated them per switch update), `isPowered`/`viewChanged` probes without a per-call
  closure, and `scanNear` re-running only when the player's square changed or 10 s passed
  (upstream rescans every 90 ticks regardless).

The earlier map+array rewrites of the other modules were dropped: they allocated a new table per
update for no gain (and leaked/broke clock and fireplace tracking), so those modules now load
from the original mod.

On a VLP update: copy the new upstream files here, re-apply the hunks above and bump the version
in the guard at the top of each override.
