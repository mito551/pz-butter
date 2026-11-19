-- CD-12: the corpse-repair square handler routes through PZButterSquares' shared
-- static-movers bit (MASK_STATIC_MOVERS = 32) when the core knows it; with the old
-- core (bits 1/2/4 only), no PZButterSquares, or no handler, nothing changes.
dofile("test/lua/stubs.lua")
local PATCH = "mod/PZButter_CompanionDogs/42/media/lua/server/PZB_CD_CorpseSquares.lua"
function require() end

local function clear()
    local cbs = Events.LoadGridsquare.callbacks
    for i = #cbs, 1, -1 do cbs[i] = nil end
    return cbs
end

local function hasOffLine()
    for _, line in ipairs(Stubs.prints) do
        if line:find("corpse repair routing off", 1, true) then return true end
    end
    return false
end

-- (1) no PZButterSquares at all -> the handler stays registered
local handler = function() end
CompanionDogs = { repairRagdollCorpses = handler }
Events.LoadGridsquare.Add(handler)
dofile(PATCH)
assert(Stubs.count("LoadGridsquare", handler) == 1, "no PZButterSquares: nothing changes")
assert(hasOffLine(), "staying off is logged")

-- (2) the old core (no static-movers bit) -> the handler stays registered
local recorded = {}
local function freshCore(withBit)
    local S = {
        MASK_DOOR = 1, MASK_WINDOW = 2, MASK_VEHICLE = 4,
        handlers = {},
        add = function(mask, fn) recorded[#recorded + 1] = { mask = mask, fn = fn } end,
    }
    if withBit then S.MASK_STATIC_MOVERS = 32 end
    return S
end
clear()
CompanionDogs = { repairRagdollCorpses = handler }
Events.LoadGridsquare.Add(handler)
recorded = {}
PZButterSquares = freshCore(false)
dofile(PATCH)
assert(Stubs.count("LoadGridsquare", handler) == 1 and #recorded == 0,
    "old core: the handler stays on Events.LoadGridsquare")

-- (3) the core knows bit 32 -> removed from the event exactly once, added with the bit
clear()
CompanionDogs = { repairRagdollCorpses = handler }
Events.LoadGridsquare.Add(handler)
recorded = {}
PZButterSquares = freshCore(true)
dofile(PATCH)
assert(Stubs.count("LoadGridsquare", handler) == 0, "removed from Events.LoadGridsquare")
assert(#recorded == 1 and recorded[1].mask == 32 and recorded[1].fn == handler,
    "registered through PZButterSquares.add with the static-movers bit")
dofile(PATCH)   -- installs once
assert(Stubs.count("LoadGridsquare", handler) == 0 and #recorded == 1,
    "the removal happens exactly once")

-- (4) the routing contract: the handler runs only for squares with static movers
local ran = 0
local routed = function(sq) ran = ran + 1 end
recorded = { { mask = 32, fn = routed } }
local function fire(sq)
    local m = sq.hasStaticMovers and 32 or 0
    for _, h in ipairs(recorded) do
        if h.mask % 64 >= 32 and m % 64 >= 32 then h.fn(sq) end
    end
end
fire({ hasStaticMovers = false })
assert(ran == 0, "not called for a square without the bit")
fire({ hasStaticMovers = true })
assert(ran == 1, "called for a square with the bit")

-- (5) no handler (an MP client) -> nothing changes, nothing throws
CompanionDogs = {}
recorded = {}
dofile(PATCH)
assert(#recorded == 0, "no handler: nothing is registered")
Stubs.realPrint("ok")
