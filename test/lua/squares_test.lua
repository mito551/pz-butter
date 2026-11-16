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
Stubs.realPrint("ok")
