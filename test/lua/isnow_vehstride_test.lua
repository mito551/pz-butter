dofile("test/lua/stubs.lua")
local F = "mod/PZButter_ImmersiveSnow/42/media/lua/client/PZB_IS_VehicleStride.lua"
function require() end
local function mk() local e = { cbs = {} }
    e.Add = function(f) e.cbs[#e.cbs + 1] = f end
    e.Remove = function(f) for i, c in ipairs(e.cbs) do if c == f then table.remove(e.cbs, i) break end end end
    return e end
local function printed(s) for _, l in ipairs(Stubs.prints) do if l:find(s, 1, true) then return true end end end

local function setup(noCounter)
    Events.OnGameStart, Events.OnTickEvenPaused = mk(), mk()
    local env = { calls = 0, asleep = 0, sleeping = false, order = {} }
    local function vs() env.calls = env.calls + 1; env.order[#env.order + 1] = "vs"; if env.sleeping then env.asleep = env.asleep + 1 end end
    local cfg = function() env.order[#env.order + 1] = "cfg" end
    local shovel = function() env.order[#env.order + 1] = "shovel" end
    local other = function() env.order[#env.order + 1] = "other" end   -- a later handler not from Immersive Snow
    ISnow = { VehicleSnow = { asleepTicks = (not noCounter) and function() return env.asleep end or nil }, handlers = {
        { event = "OnTickEvenPaused", module = "Config", fn = cfg },
        { event = "OnTickEvenPaused", module = "VehicleSnow", fn = vs },
        { event = "OnTickEvenPaused", module = "Shovel", fn = shovel } } }
    for _, h in ipairs(ISnow.handlers) do Events.OnTickEvenPaused.Add(h.fn) end
    Events.OnTickEvenPaused.Add(other)
    Stubs.prints = {}
    dofile(F)
    for _, c in ipairs(Events.OnGameStart.cbs) do c() end
    env.frame = function() env.order = {}; for _, c in ipairs({ unpack(Events.OnTickEvenPaused.cbs) }) do c() end end
    return env
end

local e = setup()
assert(printed("vehicle stride on"))
for _ = 1, 50 do e.frame() end
assert(e.calls == 50, "awakeEveryFrame")
e = setup(); e.sleeping = true
for _ = 1, 120 do e.frame() end
assert(e.calls == 120)
e.calls = 0; for _ = 1, 80 do e.frame() end
assert(e.calls == 10, "sleepingAfter120: every 8th frame, got " .. e.calls)
e.sleeping = false
e.calls = 0
for _ = 1, 8 do e.frame() end          -- up to 8 frames until the next real call
assert(e.calls >= 1)
e.calls = 0; for _ = 1, 20 do e.frame() end
assert(e.calls == 20, "wakesAtOnce: every frame again")
e.sleeping = true
e.calls = 0; for _ = 1, 119 do e.frame() end
assert(e.calls == 119, "the 120 count restarts")

e = setup(); e.frame()
local own = {}
for _, v in ipairs(e.order) do if v ~= "other" then own[#own + 1] = v end end
assert(table.concat(own, ",") == "cfg,vs,shovel", "orderKept among Immersive Snow's own handlers: " .. table.concat(e.order, ","))
assert(ISnow.handlers[2].fn ~= nil and ISnow.handlers[2].module == "VehicleSnow")
e = setup(true); assert(printed("vehicle stride off"), "missingCounterOff")
e.frame(); assert(e.calls == 1)
Stubs.realPrint("ok")
