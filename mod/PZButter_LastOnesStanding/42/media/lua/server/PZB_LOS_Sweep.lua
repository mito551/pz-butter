-- Second half of the iterator fix (shared/PZB_LOS_Pairs.lua): Records.sweep and, once LOS's live world is on,
-- LOS.livePairs.
require "LastOnesStanding/LOS_Records"
require "LastOnesStanding/LOS_Live"
local LOS = LastOnesStanding
if not (LOS and LOS.pzbEnv) then return end

local R = LOS.Records
if R and type(R.sweep) == "function" then setfenv(R.sweep, LOS.pzbEnv) end

local live = LOS.livePairs
if type(live) == "function" and live ~= pairs and LOS.Live and LOS.Live.on then
    setfenv(live, LOS.pzbEnv)
    -- off: the original hands out pairs(t) for a for-in loop, which works; no key copy for that
    LOS.livePairs = function(t)
        if LOS.Live.on() then return live(t) end
        return pairs(t)
    end
end
print("[PZButter_LastOnesStanding] iterator fix on")
