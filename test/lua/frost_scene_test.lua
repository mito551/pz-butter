-- tools/frost_scene.lua against stubs: fill counts, second-fill refusal, report categories.
local root = debug.getinfo(1, "S").source:sub(2):match("^(.*)/test/lua/") or "."
local function list(t) return { size = function() return #t end, get = function(_, i) return t[i + 1] end } end
local function container()
    local c = { items = {} }
    c.getItems = function() return list(c.items) end
    c.getCustomTemperature = function() return 0 end
    c.setType, c.setCapacity = function() end, function() end
    c.AddItem = function(_, id)
        local it
        if id == "Base.Steak" then
            it = { food = true, isFrozen = function() return true end, getFreezingTime = function() return 0 end, getHeat = function() return 0 end }
        else
            local inv = container(); it = { bag = true, getInventory = function() return inv end }
        end
        c.items[#c.items + 1] = it
        return it
    end
    return c
end
local function object(cnt)
    local md = {}
    return { getModData = function() return md end, getContainer = function() return cnt end, setIsContainer = function() end }
end
local squares = {}
local room = { getSquares = function() return list(squares) end }
for _ = 1, 30 do
    local objs, world = {}, {}
    squares[#squares + 1] = {
        getRoom = function() return room end, isFree = function() return #objs == 0 end,
        getObjects = function() return list(objs) end, getWorldObjects = function() return list(world) end,
        AddTileObject = function(_, o) objs[#objs + 1] = o end,
        AddWorldInventoryItem = function(_, id) local it = container():AddItem(id); world[#world + 1] = { getItem = function() return it end }; return it end,
    }
end
IsoObject = { new = function() return object(nil) end }
IsoThumpable = { new = function() return object(container()) end }
getCell = function() end
local pinv = container()
getPlayer = function() return { getCurrentSquare = function() return squares[1] end, getInventory = function() return pinv end } end
instanceof = function(o, cls) return (cls == "Food" and o.food) or (cls == "InventoryContainer" and o.bag) or false end
local registered = 0
PFR = { ColdRoomSystem = { registerCU = function() registered = registered + 1 end }, RoomScan = { getActiveColdRoomTemp = function() return -18 end } }
local log = {}
local realPrint = print
print = function(s) log[#log + 1] = s end
dofile(root .. "/tools/frost_scene.lua")
PZB_FrostScene.fill()
local rows = PZB_FrostScene.report()
assert(registered == 1, "one cold unit")
assert(rows.crate.boxes == 20 and rows.crate.food == 400 and rows.crate.frozen == 400 and rows.crate.drift == 0, "20 crates, 400 food")
assert(rows["bag in crate"].food == 5 and rows["floor bag"].food == 5 and rows.carried.food == 0, "bags")
PZB_FrostScene.fill()
assert(registered == 1 and log[#log]:find("already filled", 1, true), "second fill refused")
print = realPrint
print("frost_scene_test: ok")
