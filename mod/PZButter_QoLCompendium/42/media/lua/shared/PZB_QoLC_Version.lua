-- PZ Butter fix for QoL Compendium: the overridden file is a copy of QoLCompendium BUILT_FOR. A warning cannot switch it off;
-- it tells the player to disable PZButter_QoLCompendium until it is rebuilt.
local BUILT_FOR = "1.6.10"
do
    local m = getModInfoByID and getModInfoByID("QoLCompendium")
    local v = m and m:getModVersion()
    if v and v ~= BUILT_FOR then
        print("[PZButter_QoLCompendium] WARNING: QoL Compendium is " .. tostring(v) .. ", its file override was built from "
            .. BUILT_FOR .. "; disable PZButter_QoLCompendium until it is rebuilt")
    end
end
