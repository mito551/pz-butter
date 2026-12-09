-- PZ Butter fix for Long Term Preservation Extended: the overridden SeedDistribution_Tea/Oat files are copies of the upstream files pinned by
-- upstream/server/items/*.sha256 (checked at build time against the installed mod). LTPE was not installed when LTPE-2 was written, so its
-- version is unrecorded: BUILT_FOR stays "unrecorded" and no warning can fire until it is filled in (open point: housekeeping, update-check row U-103).
local BUILT_FOR = "unrecorded"
if BUILT_FOR ~= "unrecorded" then
    local m = getModInfoByID and getModInfoByID("LongTermPreservationExtended")
    local v = m and m:getModVersion()
    if v and v ~= BUILT_FOR then
        print("[PZButter_LongTermPreservationExtended] WARNING: Long Term Preservation Extended is " .. tostring(v) .. ", its file overrides were built from "
            .. BUILT_FOR .. "; disable PZButter_LongTermPreservationExtended until it is rebuilt")
    end
end
