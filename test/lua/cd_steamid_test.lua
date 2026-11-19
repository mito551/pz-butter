-- CD-6: the Steam ID is read once per process. nil and "" (Steam not up yet,
-- non-Steam build) are never cached; the first non-empty answer is returned forever.
dofile("test/lua/stubs.lua")
local PATCH = "mod/PZButter_CompanionDogs/42/media/lua/shared/CD_PerfPatch.lua"
function require() end

local n = 0
function getCurrentUserSteamID()
    n = n + 1
    if n <= 2 then return nil end   -- Steam not up yet: never cached
    if n <= 4 then return "" end   -- non-Steam answer: never cached
    return "76561198000000000"
end

dofile(PATCH)
assert(getCurrentUserSteamID() == nil and n == 1, "nil passes through")
assert(getCurrentUserSteamID() == nil and n == 2, "nil is never cached")
assert(getCurrentUserSteamID() == "" and n == 3, "empty passes through")
assert(getCurrentUserSteamID() == "" and n == 4, "empty is never cached")
assert(getCurrentUserSteamID() == "76561198000000000" and n == 5, "first non-empty value is read")
assert(getCurrentUserSteamID() == "76561198000000000" and n == 5, "then cached forever")

local logged = false
for _, line in ipairs(Stubs.prints) do if line:find("Steam ID memo on", 1, true) then logged = true end end
assert(logged, "one on-line is printed")

local memo = getCurrentUserSteamID
dofile(PATCH)                                  -- second load must not wrap again
assert(getCurrentUserSteamID == memo, "the patch installs once")
assert(getCurrentUserSteamID() == "76561198000000000" and n == 5, "still the same memo")
Stubs.realPrint("ok")
