-- BI-1 microbenchmark: cost of one chunk's spawn-decision work, my version vs variants.
-- Usage: luajit bench/lua/bicycle_bench.lua <path to SpawnEngine.lua>
-- The world: 300 chunks, each with three single-chunk rooms on level 0, one room on level 1,
-- and every 10th chunk a multi-rect room whose bounding box overhangs the next chunk.
-- 10 warm-up passes + 20 measured passes over all 300 chunks; prints the median ms per pass.
local path = assert(arg[1], "usage: luajit bench/lua/bicycle_bench.lua <SpawnEngine.lua>")
local CHUNKS, WARMUP, RUNS = 300, 6, 30
local CHUNK_SIZE = 8

local squares = {}
local chunks = {}
local roomDefs = {}

local function jlist(items)
    return {
        size = function() return #items end,
        get = function(_, i) return items[i + 1] end,
        add = function(_, v) items[#items + 1] = v end,
        clear = function() for i = #items, 1, -1 do items[i] = nil end end,
    }
end
ArrayList = { new = function() return jlist({}) end }

local function addRect(roomDef, rx, ry, w, h)
    local rects = roomDef.rects
    rects[#rects + 1] = { getX = function() return rx end, getY = function() return ry end,
        getW = function() return w end, getH = function() return h end }
    if not roomDef.minX or rx < roomDef.minX then roomDef.minX = rx end
    if not roomDef.minY or ry < roomDef.minY then roomDef.minY = ry end
    roomDef.maxX = math.max(roomDef.maxX or rx, rx + w - 1)
    roomDef.maxY = math.max(roomDef.maxY or ry, ry + h - 1)
end

local function makeRoom(name, level)
    local roomDef = {}
    local room = { getRoomDef = function() return roomDef end }
    roomDef.name = name
    roomDef.level = level
    roomDef.rects = {}
    roomDef.getZ = function() return level end
    roomDef.getX = function() return roomDef.minX end
    roomDef.getY = function() return roomDef.minY end
    roomDef.getX2 = function() return roomDef.maxX end
    roomDef.getY2 = function() return roomDef.maxY end
    roomDef.getID = function() return roomDef.id end
    roomDef.getName = function() return name end
    roomDef.getBuilding = function() return nil end
    roomDef.getRects = function()
        local out = {}
        for _, r in ipairs(roomDef.rects) do out[#out + 1] = r end
        return jlist(out)
    end
    roomDef.id = #roomDefs + 1
    roomDefs[#roomDefs + 1] = roomDef
    roomDefs.room = roomDefs.room or {}
    roomDefs.room[roomDef.id] = room
    return roomDef
end

local function assign(roomDef, rx, ry, w, h, level)
    addRect(roomDef, rx, ry, w, h)
    for y = ry, ry + h - 1 do
        for x = rx, rx + w - 1 do
            local sq = squares[x .. "," .. y .. "," .. level]
            if sq then sq.owner = roomDefs.room[roomDef.id] end
        end
    end
end

for ci = 1, CHUNKS do
    local wx, wy = 100 + ci, 200
    local c = {
        wx = wx, wy = wy,
        isNewChunk = function() return true end,
        getGridSquare = function(_, lx, ly, z) return squares[(wx * 8 + lx) .. "," .. (wy * 8 + ly) .. "," .. z] end,
    }
    chunks[ci] = c
    for z = 0, 1 do
        for y = 0, 7 do
            for x = 0, 7 do
                local xw, yw = wx * 8 + x, wy * 8 + y
                squares[xw .. "," .. yw .. "," .. z] = {
                    getX = function() return xw end, getY = function() return yw end, getZ = function() return z end,
                    getRoom = function(self) return self.owner end,
                    getChunk = function() return c end,
                    isFree = function() return true end, isFreeOrMidair = function() return true end,
                    isSolid = function() return false end, isSolidTrans = function() return false end,
                    HasStairs = function() return false end,
                    getObjects = function() return jlist({}) end,
                    getWorldObjects = function() return jlist({}) end,
                }
            end
        end
    end
    local x0 = wx * 8
    -- two plain level-0 rooms, one level-1 room, one room reaching into the next chunk
    assign(makeRoom("garage" .. ci, 0), x0 + 1, wy * 8 + 1, 3, 2, 0)
    assign(makeRoom("shed" .. ci, 0), x0 + 4, wy * 8 + 4, 3, 3, 0)
    assign(makeRoom("attic" .. ci, 1), x0 + 1, wy * 8 + 5, 2, 2, 1)
    assign(makeRoom("reach" .. ci, 0), x0 + 6, wy * 8 + 1, 3, 2, 0)   -- last column lies in the NEXT chunk
    if ci % 10 == 0 then
        -- bounding-box overhang: two disjoint rects, the gap column is not room space
        local ho = makeRoom("hoist" .. ci, 0)
        assign(ho, x0 + 0, wy * 8 + 6, 1, 2, 0)
        assign(ho, x0 + 2, wy * 8 + 6, 1, 2, 0)
    end
end

local metaGrid = {
    -- precomputed per chunk, so the stub costs what the real Java call costs: filling the list
    getRoomsIntersecting = function(_, x, y, w, h, out)
        local list = roomDefs.byChunk[x .. "," .. y]
        if list then for _, rd in ipairs(list) do out:add(rd) end end
    end,
}
roomDefs.byChunk = {}
local function indexRooms()
    for ci = 1, CHUNKS do
        local x0, y0 = chunks[ci].wx * 8, chunks[ci].wy * 8
        local list = {}
        for _, rd in ipairs(roomDefs) do
            if rd.minX <= x0 + CHUNK_SIZE - 1 and rd.maxX >= x0 and rd.minY <= y0 + CHUNK_SIZE - 1 and rd.maxY >= y0 then
                list[#list + 1] = rd
            end
        end
        roomDefs.byChunk[x0 .. "," .. y0] = list
    end
end

indexRooms()

function isClient() return false end
getWorld = function() return { getMetaGrid = function() return metaGrid end, getWorld = function() return "benchworld" end } end
getCell = function() return { getGridSquare = function(_, x, y, z) return squares[x .. "," .. y .. "," .. z] end } end
package.preload["Bicycle/Utils"] = function() return { addPersistentWorldItem = function() end } end

local events = {}
for _, name in ipairs({ "LoadGridsquare", "LoadChunk", "OnGameStart" }) do
    local cbs = {}
    events[name] = { Add = function(fn) cbs[#cbs + 1] = fn end, cbs = cbs }
end
Events = events

SpawnEngine = nil
local f = assert(io.open(path, "r"))
local src = f:read("*a")
f:close()
assert(loadstring(src, path))()

SpawnEngine.register({
    id = "bicycle", salt = 7,
    itemTypes = { ["Base.Bicycle"] = true },
    pickFullType = function() return "Base.Bicycle" end,
    buildRoomChances = function() return setmetatable({}, { __index = function() return 5 end }) end,
})

local handlers = events.LoadChunk.cbs
assert(#handlers == 1, "one LoadChunk handler")

local PASSES = 3   -- per measured run: steadier than one pass
local function pass()
    for _ = 1, PASSES do
        for i = 1, CHUNKS do handlers[1](chunks[i]) end
    end
end

for _ = 1, WARMUP do pass() end
local times = {}
for r = 1, RUNS do
    collectgarbage("collect")
    local t0 = os.clock()
    pass()
    times[#times + 1] = (os.clock() - t0) * 1000 / PASSES
end
table.sort(times)
io.write(string.format("%s median %.4f ms per %d-chunk pass (min %.4f max %.4f)\n",
    path, times[math.ceil(#times / 2)], CHUNKS, times[1], times[#times]))
