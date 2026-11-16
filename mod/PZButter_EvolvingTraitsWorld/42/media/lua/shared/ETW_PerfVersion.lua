-- PZ Butter fix for Evolving Traits World: the overridden files are copies of ETW BUILT_FOR. A warning cannot switch
-- them off; it tells the player to disable PZButter_EvolvingTraitsWorld until it is rebuilt.
local BUILT_FOR = "14.6.3"
do
    local m = getModInfoByID and getModInfoByID("EvolvingTraitsWorld")
    local v = m and m:getModVersion()
    if v and v ~= BUILT_FOR then
        print("[PZButter_EvolvingTraitsWorld] WARNING: Evolving Traits World is " .. tostring(v) .. ", its file overrides were built from "
            .. BUILT_FOR .. "; disable PZButter_EvolvingTraitsWorld until it is rebuilt")
    end
end
