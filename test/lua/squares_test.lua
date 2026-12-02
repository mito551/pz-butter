dofile("test/lua/stubs.lua")
local F = "mod/PZButter/42/media/lua/shared/PZButterSquares.lua"
local function fire(sq) for _, c in ipairs({ unpack(Events.LoadGridsquare.callbacks) }) do c(sq) end end
local function newEvent() local e = { callbacks = {} }; e.Add = function(f) e.callbacks[#e.callbacks + 1] = f end return e end

local function setup(withJava)
    Events.LoadGridsquare = newEvent()
    PZButterSquares = nil
    pzbSquareMask = nil
    if withJava then pzbSquareMask = function(sq) return sq.mask end end
    dofile(F)
    return PZButterSquares
end
local S = setup(true)
local log = {}
local items = function(sq) log[#log + 1] = "items" end
local door = function(sq) log[#log + 1] = "door" end
local both = function(sq) log[#log + 1] = "both" end
assert(S.add(S.MASK_WORLD_ITEMS, items) and S.add(S.MASK_DOOR, door) and S.add(S.MASK_DOOR + S.MASK_WORLD_ITEMS, both))
assert(#Events.LoadGridsquare.callbacks == 1, "one LoadGridsquare handler")

local function run(mask) log = {}; fire({ mask = mask }); return table.concat(log, ",") end
assert(run(0) == "", "empty square calls nobody")
assert(run(S.MASK_WORLD_ITEMS) == "items,both", "item square, registration order")
assert(run(S.MASK_DOOR) == "door,both", "door square")
assert(run(S.MASK_WINDOW + S.MASK_VEHICLE) == "", "unrelated bits")
assert(run(31) == "items,door,both", "all bits, registration order")

-- a throwing handler does not stop the next one
S = setup(true); log = {}
S.add(S.MASK_ALL, function() error("boom") end)
S.add(S.MASK_ALL, function() log[#log + 1] = "after" end)
fire({ mask = 1 }); fire({ mask = 1 }); assert(log[1] == "after", "throwing handler isolated")
local errs = 0
for _, l in ipairs(Stubs.prints) do if l:find("square handler error", 1, true) then errs = errs + 1 end end
assert(errs == 1, "first error printed once")

-- missing global: everything runs
S = setup(false); log = {}
S.add(S.MASK_WORLD_ITEMS, function() log[#log + 1] = "x" end)
fire({}); assert(#log == 1, "missing global runs everything")

-- bad arguments
S = setup(true)
assert(S.add(1, "notfn") == false)
log = {}; S.add(nil, function() log[#log + 1] = "nilmask" end); fire({ mask = 8 }); assert(log[1] == "nilmask", "nil mask means every square")

-- the container and static-mover bits (Plan 35 Task 3)
S = setup(true); log = {}
assert(S.MASK_STATIC_MOVERS == 32 and S.MASK_CONTAINER == 64 and S.MASK_ALL == 127, "bit values")
S.add(S.MASK_CONTAINER, function() log[#log + 1] = "box" end)
fire({ mask = 8 }); assert(#log == 0, "container handler skipped without the bit")
fire({ mask = 72 }); assert(#log == 1, "container handler runs with the bit")
for old = 1, 31 do
    for answer = 0, 31 do
        local want = false
        for _, v in ipairs({ 1, 2, 4, 8, 16 }) do
            if old % (2 * v) >= v and answer % (2 * v) >= v then want = true end
        end
        assert(S.shares(old, answer) == want and S.shares(old, answer + 96) == want, "old mask " .. old .. " answer " .. answer)
    end
end

-- a "every square" handler runs on a square with nothing on it
S = setup(true); log = {}
S.add(nil, function() log[#log + 1] = "nil" end)
S.add(S.MASK_ALL, function() log[#log + 1] = "all" end)
fire({ mask = 0 }); assert(table.concat(log, ",") == "nil,all", "every-square handlers run on an empty square")

-- modopt-24 3.1: the memo answers what shares answers, for every answer of the low seven bits and bits above them
S = setup(true)
local masks = { 1, 2, 4, 8, 16, 32, 64, 3, 12, 128, 256, 1024, 1024 + 8, 127 }
local hit = {}
for i, mask in ipairs(masks) do S.add(mask, function() hit[#hit + 1] = i end) end
for answer = 0, 2047 do
    for _ = 1, 2 do   -- first sight and memo
        hit = {}; fire({ mask = answer })
        local want = {}
        for i, mask in ipairs(masks) do
            if mask == 127 or S.shares(mask, answer) then want[#want + 1] = i end
        end
        assert(table.concat(hit, ",") == table.concat(want, ","), "answer " .. answer)
    end
end
-- a handler added after answers were memoised is seen
local late = false
S.add(8, function() late = true end); fire({ mask = 8 }); assert(late)

-- reloading the file keeps the registered dispatcher's memo in sync with later handlers
S = setup(true); log = {}
S.add(1, function() log[#log + 1] = "old" end)
fire({ mask = 2 })   -- memoise an empty answer in the registered closure
dofile(F)
S = PZButterSquares
S.add(2, function() log[#log + 1] = "new" end)
log = {}; fire({ mask = 2 })
assert(table.concat(log, ",") == "new", "reload does not leave a stale memo in the registered dispatcher")

-- S.route: takes the routed file's handler at game start, leaves it alone without a bit
local function routeCase(mask, census)
    S = setup(true)
    Events.OnGameStart = newEvent()
    local added, taken = 0, 0
    local target = function() added = added + 1 end
    PZButter = { Census = census ~= false and { finish = function() end,
        routeByFile = function() taken = taken + 1 return target end } or nil }
    S.route("L", "x.lua", mask)
    for _, c in ipairs(Events.OnGameStart.callbacks) do c() end
    if S.registered then fire({ mask = 8 }) end
    return taken, added
end
local t, a = routeCase(8); assert(t == 1 and a == 1)
t, a = routeCase(function() return 8 end); assert(t == 1 and a == 1)
t = routeCase(function() return 0 end); assert(t == 0, "no bit: not taken")
t = routeCase(function() error("x") end); assert(t == 0)
t = routeCase(8, false); assert(t == 0, "no census: not taken")

-- chunkDispatch: one LoadChunk entry; Java hands over the squares a handler wants, with their masks
local function chunkRun(on)
    Events.LoadGridsquare, Events.LoadChunk = newEvent(), newEvent()
    PZButterSquares = nil
    pzbSquareMask = function(sq) return sq.mask end
    pzbChunkDispatch = function() return on end
    local asked
    pzbChunkSquares = function(chunk, wanted, out)
        asked = wanted
        for k in pairs(out) do out[k] = nil end
        local n = 0
        for _, sq in ipairs(chunk) do
            local w = wanted == -1
            if not w then
                local v = 1
                while v <= 536870912 do
                    if wanted % (2 * v) >= v and sq.mask % (2 * v) >= v then w = true break end
                    v = v * 2
                end
            end
            if w then out[2 * n + 1] = sq; out[2 * n + 2] = sq.mask; n = n + 1 end
        end
        return n
    end
    dofile(F)
    local S2 = PZButterSquares
    local out = {}
    S2.add(1, function(sq) out[#out + 1] = "door" .. sq.mask end)
    S2.add(2 + 1024, function(sq) out[#out + 1] = "other" .. sq.mask end)
    local chunk = { { mask = 0 }, { mask = 1 }, { mask = 4 }, { mask = 1026 }, { mask = 3 } }
    if on then
        assert(#Events.LoadChunk.callbacks == 1 and #Events.LoadGridsquare.callbacks == 0, "chunk mode listens to LoadChunk only")
        assert(S2.wanted == 1027, "wanted = union of handler masks, extended bits too: " .. tostring(S2.wanted))
        for _, c in ipairs(Events.LoadChunk.callbacks) do c(chunk) end
        assert(asked == 1027)
    else
        assert(#Events.LoadGridsquare.callbacks == 1 and #Events.LoadChunk.callbacks == 0, "off: per-square")
        for _, sq in ipairs(chunk) do for _, c in ipairs(Events.LoadGridsquare.callbacks) do c(sq) end end
    end
    return table.concat(out, ","), S2
end
local onOut, S2 = chunkRun(true)
assert(onOut == "door1,other1026,door3,other3", onOut)
assert(onOut == (chunkRun(false)), "chunk dispatch makes the per-square dispatcher's calls")
-- a handler for every square: all squares come over (wanted -1), even an empty one
Events.LoadGridsquare, Events.LoadChunk = newEvent(), newEvent()
PZButterSquares = nil
pzbChunkDispatch = function() return true end
local seenWanted
pzbChunkSquares = function(chunk, wanted, out) seenWanted = wanted; out[1] = chunk[1]; out[2] = 0; return 1 end
dofile(F)
local all = 0
PZButterSquares.add(nil, function() all = all + 1 end)
Events.LoadChunk.callbacks[1]({ { mask = 0 } })
assert(seenWanted == -1 and all == 1, "a MASK_ALL handler asks for every square")
pzbChunkDispatch, pzbChunkSquares = nil, nil
Events.LoadGridsquare = newEvent()

Stubs.realPrint("ok")
