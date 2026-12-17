-- LOS-Z: Camps.readWoods gets only the zone lines that can matter from pzbLosZoneLines (Java); its own parse decides.
-- The function below has the shape of LOS_Camps.readWoods; same result with and without the patch.
local LINES = {
    'objects = {',
    '  { name = "", type = "Forest", x = 10, y = 20, z = 0, width = 30, height = 40 },',
    '  { name = "", type = "Nav", x = 1, y = 2, z = 0, width = 3, height = 4 },',
    '  { name = "", type = "TownZone", x = 100, y = 200, z = 0, width = 5, height = 6 },',
    '  { name = "", type = "ForestEdge", x = 7, y = 8, z = 0, width = 9, height = 9 },',
    '  { name = "", type = "DeepForest", x = 50, y = 60, z = 1, width = 7, height = 8 },',
    '  { name = "", type = "DeepForest", x = 70, y = 80, z = 0, width = 7, height = 8 },',
    '}',
}
local opened, closed = 0, 0
local function fakeInput()
    local i = 0
    return { readLine = function() i = i + 1 return LINES[i] end, all = LINES }
end
getGameFilesInput = function() opened = opened + 1 return fakeInput() end
endFileInput = function() closed = closed + 1 end
fileExists = function() return true end
getLotDirectories = function() return { size = function() return 1 end, get = function() return "Muldraugh, KY" end } end

local LOS = {}
LastOnesStanding = LOS
function LOS.handler(where, fn) return function(...) return fn(...) end end

local function makeReadWoods()
    local out
    local function readWoods()
        out = { woods = {}, town = {}, count = 0 }
        local dirs = getLotDirectories()
        for i = 0, dirs:size() - 1 do
            local input = fileExists("x") and getGameFilesInput("x") or nil
            local line = input:readLine()
            while line do
                local kind = string.match(line, 'type = "(%a+)"')
                if kind == "Forest" or kind == "DeepForest" or kind == "TownZone" then
                    local z = tonumber(string.match(line, "[ {]z = (%-?%d+)")) or 0
                    if z == 0 then
                        local t = kind == "TownZone" and out.town or out.woods
                        t[#t + 1] = string.match(line, "x = (%-?%d+)")
                        if kind ~= "TownZone" then out.count = out.count + 1 end
                    end
                end
                line = input:readLine()
            end
            endFileInput()
        end
    end
    return readWoods, function() return out end
end

local function same(a, b)
    if a.count ~= b.count or #a.woods ~= #b.woods or #a.town ~= #b.town then return false end
    for i = 1, #a.woods do if a.woods[i] ~= b.woods[i] then return false end end
    for i = 1, #a.town do if a.town[i] ~= b.town[i] then return false end end
    return true
end

-- stock
local stockFn, stockOut = makeReadWoods()
LOS.handler("Camps.readWoods", stockFn)()
local want = stockOut()
assert(want.count == 2 and #want.town == 1, "setup: stock parse")

-- the patch, Java helper present: the helper sees the real input and keeps the three kinds
local seen
pzbLosZoneLines = function(input)
    seen = input
    local keep, n = {}, 0
    for _, l in ipairs(input.all) do
        if l:find('type = "Forest"', 1, true) or l:find('type = "DeepForest"', 1, true) or l:find('type = "TownZone"', 1, true) then
            n = n + 1
            keep[n] = l
        end
    end
    return keep
end
PZButter = {}
require = function() end
dofile("mod/PZButter_LastOnesStanding/42/media/lua/shared/PZB_LOS_Zones.lua")
local fn, outOf = makeReadWoods()
local other, otherOut = makeReadWoods()
opened, closed = 0, 0
LOS.handler("Camps.readWoods", fn)()
assert(seen ~= nil, "the helper got the real input")
assert(same(outOf(), want), "patched result equals stock")
assert(opened == 1 and closed == 1, "real input opened and closed once")
assert(getGameFilesInput ~= nil and rawget(_G, "pzbLosZoneLines"), "globals left alone")

-- another handler is not touched
seen = nil
LOS.handler("Other.thing", other)()
assert(seen == nil and same(otherOut(), want), "other handlers keep the real input")

-- helper missing (jar not loaded): the real input
pzbLosZoneLines = nil
local fn2, out2 = makeReadWoods()
LOS.handler("Camps.readWoods", fn2)()
assert(same(out2(), want), "no helper: stock path")

-- helper returns nil: the real input (unread) is used
pzbLosZoneLines = function() return nil end
local fn3, out3 = makeReadWoods()
LOS.handler("Camps.readWoods", fn3)()
assert(same(out3(), want), "helper nil: stock path")
print("ok")
