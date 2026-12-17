-- VLP-3: each scan tracks the same objects with the Java vlpFind query as with its own Lua square walk.
local D = "mod/PZButter_ViewpointLivingProps/42/media/lua/client/ViewpointLivingProps"
local function cut(file, name)
    local src = assert(io.open(D .. file .. ".lua")):read("*a"):gsub("\r", "")
    return assert(src:match("\n(local function " .. name .. "%b().-\nend\n)"), file .. ": " .. name)
end
local function obj(class, sprite, x, y)
    return { class = class, x = x, y = y, getSprite = function() return { getName = function() return sprite end } end,
        getContainer = function() return true end }
end
local world = {
    obj("IsoObject", "clock", 1, 1), obj("IsoLightSwitch", "sw", 2, -3), obj("IsoStove", "stove", -4, 0),
    obj("IsoFireplace", "fire_lit", 0, 5), obj("IsoBarbecue", "bbq_off", 3, 3), obj("IsoObject", "shelf", -2, -2),
    obj("IsoObject", "wall", 1, 1),
}
local walked = 0
local cell = { getGridSquare = function(_, x, y, z)
    walked = walked + 1
    local list = {}
    for _, o in ipairs(world) do if o.x == x and o.y == y and z == 0 then list[#list + 1] = o end end
    return { getObjects = function() return { size = function() return #list end, get = function(_, i) return list[i + 1] end } end }
end }
local function native(x0, y0, x1, y1, z, what)
    local out = {}
    for x = x0, x1 do
        for y = y0, y1 do
            for _, o in ipairs(world) do
                local hit
                if type(what) == "table" then hit = what[o:getSprite():getName()] ~= nil
                elseif what == "switch" then hit = o.class == "IsoLightSwitch"
                else hit = o.class == "IsoStove" or o.class == "IsoFireplace" or o.class == "IsoBarbecue" end
                if hit and o.x == x and o.y == y and z == 0 then out[#out + 1] = o end
            end
        end
    end
    return out
end
local square = { getX = function() return 0 end, getY = function() return 0 end, getZ = function() return 0 end }
local function run(body, call, find)
    local tracked = {}
    local env = setmetatable({
        tracked = tracked, vlpFind = find, getPlayer = function() return { getSquare = function() return square end } end,
        getCell = function() return cell end, getTimestampMs = function() return 100000 end,
        instanceof = function(o, c) return o.class == c end, switchId = function() return "id" end,
        litName = function(o) return o:getSprite():getName():find("_lit") ~= nil end, clean = function() end,
        viewState = function() return true end, sync = function() end,
        CLOCKS = { clock = "c1" }, SPR = { shelf = { 1, 2 } }, RANGE = 6, FLOOR_RANGE = 0, RESCAN_MS = 1, walked = {},
        scanFloor = 0, lastSqX = nil, lastScanAt = 0, scans = 0, MAX_FLOOR_DIFF = 0, AREA = 6, ROWS_PER_STEP = 13, rowIdx = 0,
    }, { __index = _G })
    local f = assert(loadstring(body .. "\nreturn " .. call)); setfenv(f, env); f()()
    local keys = {}
    for o in pairs(tracked) do keys[#keys + 1] = o:getSprite():getName() end
    table.sort(keys)
    return table.concat(keys, ",")
end
local cases = {
    { "Clocks", cut("Clocks", "adoptClock") .. cut("Clocks", "scanNear"), "scanNear", "clock" },
    { "Switches", cut("Switches", "scanNear"), "scanNear", "sw" },
    { "Appliances", cut("Appliances", "scanNear"), "scanNear", "fire_lit,stove" },
    { "Contents", cut("Contents", "adopt") .. cut("Contents", "lookObject") .. cut("Contents", "look") .. cut("Contents", "step"), "step", "shelf" },
}
for _, c in ipairs(cases) do
    walked = 0
    local lua = run(c[2], c[3], nil)
    assert(walked > 0 and lua == c[4], c[1] .. " Lua walk: " .. lua)
    walked = 0
    local java = run(c[2], c[3], native)
    assert(walked == 0, c[1] .. ": the native path still walks squares")
    assert(java == lua, c[1] .. ": " .. java .. " ~= " .. lua)
end
print("viewpointlivingprops_find_test ok")
