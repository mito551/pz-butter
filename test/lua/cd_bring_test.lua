-- CD-11: the mod's own bringActiveOnTeleport (cut out of the Workshop file) called every tick, against our strided calls, over the same
-- walk with jumps, RV interiors, vehicles and RV commands: a waiting bring must be tried on the same number of ticks, starting at most
-- three ticks later, and a player who only walks must leave three of four calls out.
next = nil
local WORKSHOP = os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600")
local f = assert(io.open(WORKSHOP .. "/3740052292/mods/CompanionDogs/42/media/lua/server/systems/CompanionDogs_Presence.lua"))
local src = f:read("*a"):gsub("\r", ""); f:close()
local body = assert(src:match("\n(local function bringActiveOnTeleport%(player%).-\nend\n)"), "the mod's function")
f = assert(io.open("mod/PZButter_CompanionDogs/42/media/lua/server/CompanionDogs_Companion.lua"))
local ours = f:read("*a"); f:close()
ours = assert(ours:match("\n(local strideN = 0.-)\nlocal function companionTick"), "our stride")

local function side(strided)
    local CD = { RV_INTERIOR_MIN_X = 22500, RV_INTERIOR_MIN_Y = 12000, TELEPORT_JUMP_MIN = 6, TELEPORT_BRING_TRIES = 300, Server = {} }
    local S = { calls = 0, tries = {}, tick = 0, CD = CD }
    CD.playerKey = function() return "p" end
    CD.playerData = function() return { token = "t" } end
    CD.isMounted = function() return false end
    local env = setmetatable({ CD = CD, attemptTeleportBring = function() S.tries[#S.tries + 1] = S.tick; return S.succeed and S.succeed() end }, { __index = _G })
    local fn = assert(loadstring("local lastOwnerTile, pendingTeleportBring, rvExitBring = {}, {}, {}\n" .. body
        .. "CD.Server.rvexit = function(p) rvExitBring.p = CD.TELEPORT_BRING_TRIES end\n"
        .. "CD.Server.rventer = function(p) pendingTeleportBring.p = CD.TELEPORT_BRING_TRIES end\nreturn bringActiveOnTeleport"))
    local stock = setfenv(fn, env)()
    CD.bringActiveOnTeleport = function(p) S.calls = S.calls + 1; return stock(p) end
    if strided then
        S.step = setfenv(assert(loadstring(ours .. "\nreturn function(p) strideN = strideN + 1; return bringStrided(p) end")), env)()
    else S.step = CD.bringActiveOnTeleport end
    return S
end

local P = { x = 100.5, y = 100.5 }
function P:getX() return self.x end
function P:getY() return self.y end
function P:getUsername() return "u" end
function P:getVehicle() return self.car end

-- each case: what happens on which tick; walking is 0.06 tiles a tick (1.6 tiles a second at 26 fps)
local cases = {
    { name = "walk" },
    { name = "car", speed = 1.2 },
    { name = "jump", at = { [500] = function() P.x = P.x + 40 end } },
    { name = "two jumps", at = { [500] = function() P.x = P.x + 40 end, [650] = function() P.y = P.y - 9 end } },
    { name = "into an interior and out", at = { [500] = function() P.x, P.y = 23000, 13000 end, [1200] = function() P.x, P.y = 100, 100 end } },
    { name = "rventer after the jump", at = { [500] = function() P.x, P.y = 23000, 13000 end, [600] = function(S) S.CD.Server.rventer(P) end } },
    { name = "rvexit after the jump", at = { [300] = function() P.x, P.y = 23000, 13000 end, [800] = function() P.x, P.y = 100, 100 end,
        [900] = function(S) S.CD.Server.rvexit(P) end } },
}
for _, c in ipairs(cases) do
    local r = {}
    for i, strided in ipairs({ false, true }) do
        P.x, P.y = 100.5, 100.5
        local S = side(strided)
        for t = 1, 2000 do
            S.tick = t
            P.x = P.x + (c.speed or 0.06)
            if c.at and c.at[t] then c.at[t](S) end
            S.step(P)
        end
        r[i] = S
    end
    local a, b = r[1].tries, r[2].tries
    if os.getenv("CD_SHOW") then print(c.name, "calls " .. r[1].calls .. " -> " .. r[2].calls, "tries " .. #a .. " / " .. #b) end
    assert(#a == #b, c.name .. ": tries " .. #a .. " against " .. #b)
    for i = 1, #a do assert(b[i] - a[i] >= 0 and b[i] - a[i] <= 3, c.name .. ": try " .. i .. " on tick " .. b[i] .. " instead of " .. a[i]) end
    if c.name == "walk" then assert(r[2].calls <= 2000 * 0.35, "walking leaves calls out: " .. r[2].calls .. " of 2000") end
end
print("ok")
