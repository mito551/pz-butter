dofile("test/lua/stubs.lua")
-- BI-1: Bicycle's spawn decisions once per chunk, not once per square. Both the Workshop original and
-- the fix mod's override are loaded with an evaluate spy injected at the same anchor and run over the
-- same stub world (chunk A, chunk B, a room spanning both, one on level 1, one far outside); the
-- (room, chunk) evaluate call sets must be equal, the outside room never evaluated, nothing
-- registered on a client.
local WORKSHOP = os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600")
local ORIG = WORKSHOP .. "/3461415167/mods/Bicycle/42.20/media/lua/shared/Bicycle/SpawnEngine.lua"
local MINE = "mod/PZButter_Bicycle/42/media/lua/shared/Bicycle/SpawnEngine.lua"

local squares = {}
local rooms = {}
local roomDefs = {}

local function jlist(items)
    return {
        size = function() return #items end,
        get = function(_, i) return items[i + 1] end,
        add = function(_, v) items[#items + 1] = v end,
        clear = function() for i = #items, 1, -1 do items[i] = nil end end,
        contains = function(_, v) for _, x in ipairs(items) do if x == v then return true end end return false end,
    }
end
ArrayList = { new = function() return jlist({}) end }

local function makeRoom(name, rx, ry, w, h, level)
    local rect = { getX = function() return rx end, getY = function() return ry end, getW = function() return w end, getH = function() return h end }
    local id = #roomDefs + 1
    local roomDef = {
        name = name, level = level, id = id,
        getZ = function() return level end,
        getX = function() return rx end, getY = function() return ry end,
        getX2 = function() return rx + w - 1 end, getY2 = function() return ry + h - 1 end,
        getID = function() return id end,
        getName = function() return name end,
        getBuilding = function() return nil end,
        getRects = function() return jlist({ rect }) end,
    }
    roomDefs[#roomDefs + 1] = roomDef
    local room = { name = name, getRoomDef = function() return roomDef end }
    rooms[name] = room
    for y = ry, ry + h - 1 do
        for x = rx, rx + w - 1 do
            local sq = squares[x .. "," .. y .. "," .. level]
            if sq then sq.owner = room end
        end
    end
    return roomDef
end

local function squareStub(x, y, z)
    local sq = {
        getX = function() return x end, getY = function() return y end, getZ = function() return z end,
        getRoom = function(self) return self.owner end,
        getChunk = function() return (x < 808 and chunks.A or chunks.B) end,
        isFree = function() return true end, isFreeOrMidair = function() return true end,
        isSolid = function() return false end, isSolidTrans = function() return false end,
        HasStairs = function() return false end,
        getObjects = function() return jlist({}) end,
        getWorldObjects = function() return jlist({}) end,
    }
    squares[x .. "," .. y .. "," .. z] = sq
    return sq
end

chunks = {}
local POS = {}
local function makeChunk(wx, wy)
    -- like the game's IsoChunk as Lua sees it: methods only, the Java fields wx/wy read as nil
    local c = {
        getMinLevel = function() return 0 end, getMaxLevel = function() return 1 end,
        isNewChunk = function() return true end,
        getGridSquare = function(_, lx, ly, z) return squares[(wx * 8 + lx) .. "," .. (wy * 8 + ly) .. "," .. z] end,
    }
    POS[c] = { x = wx, y = wy }
    return c
end
chunks.A = makeChunk(100, 200)   -- squares 800..807, 1600..1607
chunks.B = makeChunk(101, 200)   -- squares 808..815

for _, c in pairs({ chunks.A, chunks.B }) do
    for z = 0, 1 do
        for y = 0, 7 do
            for x = 0, 7 do squareStub(POS[c].x * 8 + x, POS[c].y * 8 + y, z) end
        end
    end
end

-- three rooms: span crosses the A/B boundary, upper sits on level 1 of A, outside is far away
local spanDef = makeRoom("span", 806, 1602, 4, 3, 0)     -- x 806..809: 806,807 in A, 808,809 in B
local upperDef = makeRoom("upper", 802, 1604, 3, 3, 1)
local outsideDef = makeRoom("outside", 900, 1700, 2, 2, 0)

local metaGrid = {
    getRoomsIntersecting = function(_, x, y, w, h, out)
        for _, rd in ipairs(roomDefs) do
            local rx, ry = rd.getX(), rd.getY()
            if rx <= x + w - 1 and rd.getX2() >= x and ry <= y + h - 1 and rd.getY2() >= y then
                out:add(rd)
            end
        end
    end,
}

function isClient() return CLIENT end
CLIENT = false
getWorld = function() return { getMetaGrid = function() return metaGrid end, getWorld = function() return "testworld" end } end
getCell = function() return { getGridSquare = function(_, x, y, z) return squares[x .. "," .. y .. "," .. z] end } end

local placed = {}
package.preload["Bicycle/Utils"] = function()
    return { addPersistentWorldItem = function(_, square, fullType) placed[#placed + 1] = fullType end }
end

local function freshEvents()
    local ev = {}
    for _, name in ipairs({ "LoadGridsquare", "LoadChunk", "OnGameStart" }) do
        local cbs = {}
        ev[name] = { Add = function(fn) cbs[#cbs + 1] = fn end, cbs = cbs }
    end
    return ev
end

local function spec()
    return {
        id = "bicycle", salt = 7,
        itemTypes = { ["Base.Bicycle"] = true },
        pickFullType = function() return "Base.Bicycle" end,
        buildRoomChances = function() return { span = 100, upper = 100, outside = 100 } end,
    }
end

local function loadFile(path)
    local f = assert(io.open(path, "r"))
    local src = f:read("*a")
    f:close()
    local anchor = "local function evaluate(spec, roomDef, chunkX, chunkY, chunkIsNew)"
    assert(src:find(anchor, 1, true), "evaluate anchor missing in " .. path)
    src = src:gsub("(local function evaluate%(spec, roomDef, chunkX, chunkY, chunkIsNew%))(\r?\n)",
        "%1%2    EVAL_LOG[#EVAL_LOG + 1] = roomDef.name .. \"@\" .. chunkX .. \",\" .. chunkY%2", 1)
    assert(loadstring(src, path))()
end

local function keySet(log)
    local t = {}
    for _, v in ipairs(log) do t[#t + 1] = v end
    table.sort(t)
    return table.concat(t, ";")
end

-- the Workshop original, one handler call per square in natural load order
EVAL_LOG = {}
Events = freshEvents()
SpawnEngine = nil
loadFile(ORIG)
SpawnEngine.register(spec())
local lgs = Events.LoadGridsquare.cbs
assert(#lgs == 1, "original registers one LoadGridsquare handler")
for _, c in pairs({ chunks.A, chunks.B }) do
    for z = 0, 1 do
        for y = 0, 7 do
            for x = 0, 7 do
                local sq = squares[(POS[c].x * 8 + x) .. "," .. (POS[c].y * 8 + y) .. "," .. z]
                if sq then for _, fn in ipairs(lgs) do fn(sq) end end
            end
        end
    end
end
local origLog = keySet(EVAL_LOG)
assert(origLog == "span@100,200;span@101,200;upper@100,200", "original call set, got " .. origLog)
assert(not origLog:find("outside"), "outside room never evaluated")
local origPlaced = { table.unpack(placed) }

-- the fix mod's override, one handler call per chunk
EVAL_LOG = {}
Events = freshEvents()
SpawnEngine = nil
placed = {}
loadFile(MINE)
SpawnEngine.register(spec())
local lc = Events.LoadChunk.cbs
assert(#lc == 1, "override registers one LoadChunk handler")
assert(#Events.LoadGridsquare.cbs == 0, "override registers nothing on LoadGridsquare")
for _, c in pairs({ chunks.A, chunks.B }) do
    for _, fn in ipairs(lc) do fn(c) end
end
local mineLog = keySet(EVAL_LOG)
assert(mineLog == origLog, "per-chunk call set equals the per-square one: " .. mineLog .. " vs " .. origLog)
assert(#placed == #origPlaced, "same placements as the original, got " .. #placed)

-- B42 room and building IDs exceed 2^53: neighbouring ones reach Lua as the same number. Two such rooms
-- are still two rooms.
spanDef.getID = function() return 2 ^ 53 end
upperDef.getID = function() return 2 ^ 53 end
EVAL_LOG = {}
Events = freshEvents()
SpawnEngine = nil
placed = {}
loadFile(MINE)
SpawnEngine.register(spec())
for _, c in pairs({ chunks.A, chunks.B }) do
    for _, fn in ipairs(Events.LoadChunk.cbs) do fn(c) end
end
assert(keySet(EVAL_LOG) == origLog, "equal-looking IDs: every room still evaluated, got " .. keySet(EVAL_LOG))
assert(#placed == #origPlaced, "equal-looking IDs: same placements, got " .. #placed .. " want " .. #origPlaced)

-- client: nothing registered at all
CLIENT = true
Events = freshEvents()
SpawnEngine = nil
loadFile(MINE)
SpawnEngine.register(spec())
assert(#Events.LoadChunk.cbs == 0 and #Events.OnGameStart.cbs == 0, "client registers nothing")

Stubs.realPrint("ok")
