-- Living Props Revived: its campfire and fireplace handlers run only on squares that hold one, for loaded and unloaded squares alike;
-- its "is Viewpoint showing" answer is kept for the rest of a tick.
dofile("test/lua/stubs.lua")
local PATCH = "mod/PZButter/42/media/lua/client/PZButter/Mods/LivingPropsRevived/PZB_LPR_Squares.lua"
local CAMP, FIRE = 1024, 256

local function start(missing, old)
    local T = { ran = {}, added = {}, tick = {}, reuse = {}, asked = 0, active = true }
    _G.PZBLivingProps, _G.PZBVlpSquaresInstalled = nil, old
    local boot
    Events = {
        OnGameStart = { Add = function(f) boot = f end }, OnTick = { Add = function(f) T.tick[#T.tick + 1] = f end },
        ReuseGridsquare = { Add = function(f) T.reuse[#T.reuse + 1] = f end },
    }
    PZButter = { smooth = { livingpropsrevived = true }, Census = { finish = function() end, routeByFile = function(event, file)
        local key = event .. " " .. file:match("ViewpointLivingProps(%a+)%.lua$")
        if key == missing then return nil, "no load-phase match" end
        return function(sq) T.ran[#T.ran + 1] = key .. " " .. sq.name end
    end } }
    PZButterSquares = { add = function(bit, fn) T.added[#T.added + 1] = { bit, fn } end }
    pzbSquareSprites = function(_, names) assert(names.camping_01_4 and names.camping_01_5 and names.camping_01_6) return CAMP end
    pzbSquareType = function(kind) assert(kind == "fireplace") return FIRE end
    pzbSquareMask = function(sq) return sq.mask end
    ViewpointLivingPropsIsActive = function() T.asked = T.asked + 1 if T.active == "error" then error("boom") end return T.active end
    T.stock = ViewpointLivingPropsIsActive
    dofile(PATCH)
    boot()
    boot()      -- a second start changes nothing
    return T
end

local T = start()
assert(Stubs.prints[#Stubs.prints] == "[PZButter_LivingPropsRevived] squares on", Stubs.prints[#Stubs.prints])
assert(#T.added == 2 and T.added[1][1] == CAMP and T.added[2][1] == FIRE and #T.reuse == 1)
for _, sq in ipairs({ { name = "bare", mask = 0 }, { name = "door", mask = 1 }, { name = "camp", mask = CAMP + 1 }, { name = "fire", mask = FIRE }, { name = "both", mask = CAMP + FIRE } }) do
    T.reuse[1](sq)
end
assert(table.concat(T.ran, ", ") == "ReuseGridsquare Campfire camp, ReuseGridsquare Fireplace fire, ReuseGridsquare Campfire both, ReuseGridsquare Fireplace both", table.concat(T.ran, ", "))

-- a handler that was not found stays the mod's own, and so does its partner for unloaded squares: the check does not look for that bit
T = start("LoadGridsquare Campfire")
assert(#T.added == 1 and T.added[1][1] == FIRE and Stubs.prints[#Stubs.prints]:find("partly on %(1 of 2"), Stubs.prints[#Stubs.prints])
T.reuse[1]({ name = "camp", mask = CAMP })
assert(#T.ran == 0)

-- the old add-on still on: hands off
T = start(nil, true)
assert(#T.added == 0 and ViewpointLivingPropsIsActive == T.stock and Stubs.prints[#Stubs.prints]:find("old add%-on"))

-- the kept answer: asked once a tick and every 64th call; a changed answer is seen after 64 calls or in the next tick; an error is false
T = start()
local active = ViewpointLivingPropsIsActive
for _ = 1, 100 do assert(active() == true) end
assert(T.asked == 2, "asked " .. T.asked)
T.active = false
for _ = 1, 64 do active() end
assert(active() == false)
T.active = true
for _, f in ipairs(T.tick) do f() end
assert(active() == true and #T.tick == 1)
T.active = "error"
for _, f in ipairs(T.tick) do f() end
assert(active() == false)
Stubs.realPrint("livingprops_squares_test ok")
