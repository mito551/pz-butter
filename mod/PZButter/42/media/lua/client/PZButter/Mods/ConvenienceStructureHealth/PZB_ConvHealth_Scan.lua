if not (PZButter and PZButter.smooth and PZButter.smooth.conveniencestructurehealth) then return end
-- PZ Butter patch for Convenience: Structure Health Bars (modopt-24 3.11). The target walks every square in its
-- radius on a short timer. While the player stays on one square the last answer is handed back for up to a
-- second; a new object or a hit on a structure brings the next scan forward. Bars still read health every frame.
require "ConvHealth_Client"

local M = ConvHealth
if not (M and type(M.scan) == "function" and getTimestampMs) then
    print("[PZButter_ConvenienceStructureHealth] scan cache off (ConvHealth.scan not found)")
    return
end
if M.pzbDone then return end
if not PZButter.Fix.owns(M, "scan", "ConvHealth_Client.lua") then return end
M.pzbDone = true

local KEEP_MS = 1000
local scan = M.scan
local last = setmetatable({}, { __mode = "k" })   -- player -> { x, y, z, radius, at, list }
local floor = math.floor

function M.scan(player, cfg)
    local now = getTimestampMs()
    local x, y, z = floor(player:getX()), floor(player:getY()), floor(player:getZ())
    local c = last[player]
    if c and c.x == x and c.y == y and c.z == z and c.radius == cfg.Radius and now >= c.at and now - c.at < KEEP_MS then
        return c.list
    end
    local list = scan(player, cfg)
    last[player] = { x = x, y = y, z = z, radius = cfg.Radius, at = now, list = list }
    return list
end

local function changed()
    last = setmetatable({}, { __mode = "k" })
end
for _, name in ipairs({ "OnObjectAdded", "OnWeaponHitThumpable" }) do
    if Events[name] then Events[name].Add(changed) end
end

print("[PZButter_ConvenienceStructureHealth] scan cache on")
