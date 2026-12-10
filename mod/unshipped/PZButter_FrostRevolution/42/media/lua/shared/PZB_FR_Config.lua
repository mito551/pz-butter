-- PZ Butter: Frost Revolution patch settings. Held items stay at stock values until the in-game A/B (Plan 31 Phase V) says otherwise.
-- pin: container temperature pin (S1); k: PFR's per-frame freeze pass runs on every k-th frame (S2, needs pin); m: the thaw sweep runs every m-th game minute (S3).
if not PZButter then return end
_G.PZB_FR_Config = _G.PZB_FR_Config or { pin = false, k = 1, m = 1 }
