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

Stubs.realPrint("ok")
