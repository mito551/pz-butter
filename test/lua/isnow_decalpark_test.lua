dofile("test/lua/stubs.lua")
local F = "mod/PZButter_ImmersiveSnow/42/media/lua/client/PZB_IS_DecalPark.lua"
function require() end
local function mk() local e = { cbs = {}, log = {} }
    e.Add = function(f) e.cbs[#e.cbs + 1] = f; e.log[#e.log + 1] = "+" .. tostring(f) end
    e.Remove = function(f) e.log[#e.log + 1] = "-" .. tostring(f)
        for i, c in ipairs(e.cbs) do if c == f then table.remove(e.cbs, i) break end end end
    return e end
local function printed(s) for _, l in ipairs(Stubs.prints) do if l:find(s, 1, true) then return true end end end

local NAMES = { "Paths", "TireTracks", "Footprints", "Thaw", "AnimalTracks" }
local function setup(skip)
    Events.OnGameStart, Events.OnTick, Events.RenderOpaqueObjectsInWorld = mk(), mk(), mk()
    PZB_IS_Park = nil
    local Buffer = {}
    Buffer.__index = Buffer
    function Buffer:count() return self.tail - self.head + 1 end
    function Buffer:push(e) self.tail = self.tail + 1; self.last = e; return "pushed" end
    function Buffer:render() self.rendered = (self.rendered or 0) + 1 end
    local env = { Buffer = Buffer, push0 = Buffer.push, render0 = Buffer.render, fns = {}, bufs = {} }
    ISnow = { handlers = {}, Decals = { newBuffer = function() return setmetatable({ head = 1, tail = 0 }, Buffer) end } }
    for _, n in ipairs(NAMES) do
        if n ~= skip then
            local f = function() end
            env.fns[n] = f
            ISnow.handlers[#ISnow.handlers + 1] = { event = "RenderOpaqueObjectsInWorld", module = n, fn = f }
            Events.RenderOpaqueObjectsInWorld.Add(f)
        end
    end
    env.vp = function() end
    ISnow.handlers[#ISnow.handlers + 1] = { event = "RenderOpaqueObjectsInWorld", module = "Viewpoint", fn = env.vp }
    Events.RenderOpaqueObjectsInWorld.Add(env.vp)
    ISnow.handlers[#ISnow.handlers + 1] = { event = "OnTick", module = "Frost", fn = function() end }
    for i = 1, 3 do env.bufs[i] = setmetatable({ head = 1, tail = 0 }, Buffer) end
    Stubs.prints = {}
    dofile(F)
    for _, c in ipairs(Events.OnGameStart.cbs) do c() end
    env.tick = function(n) for _ = 1, n do for _, c in ipairs({ unpack(Events.OnTick.cbs) }) do c() end end end
    env.count = function() return #Events.RenderOpaqueObjectsInWorld.cbs end
    return env
end

local e = setup()
assert(printed("decal park on"))
assert(getmetatable(ISnow.Decals.newBuffer()).__index == e.Buffer and next(PZB_IS_Park.known) == nil, "classFound, probe not known")
for i = 1, 3 do e.bufs[i]:render() end
assert(next(PZB_IS_Park.known) ~= nil and PZB_IS_Park.known[e.bufs[1]], "learnsBuffersFromRender")
e.tick(119); assert(e.Buffer.render ~= e.render0 and not PZB_IS_Park.parked, "noParkBeforeLearningEnds")
e.tick(1); assert(e.Buffer.render == e.render0, "render restored after the learning window")
assert(not PZB_IS_Park.parked)      -- tick 120 is a check: first empty check
e.tick(30); assert(PZB_IS_Park.parked, "parksAfterTwoEmptyChecks")
assert(e.count() == 1 and Events.RenderOpaqueObjectsInWorld.cbs[1] == e.vp, "only Viewpoint stays; OnTick entry untouched")

-- pushUnparks
local ret = e.bufs[1]:push({})
assert(ret == "pushed" and not PZB_IS_Park.parked and PZB_IS_Park.known[e.bufs[1]], "pushUnparks: result passed through")
local cbs = Events.RenderOpaqueObjectsInWorld.cbs
assert(#cbs == 6 and cbs[6] == e.vp, "viewpoint last")
for i, n in ipairs(NAMES) do assert(cbs[i] == e.fns[n], "original order " .. n) end

-- noParkWhileOneHasEntries
e.tick(100); assert(not PZB_IS_Park.parked, "noParkWhileOneHasEntries")
-- entries drained some other way: empty again -> park after two checks
e.bufs[1].tail = 0
e.tick(60); assert(PZB_IS_Park.parked)
-- checkUnparks: entries arrived without push
e.bufs[2].tail = 3
e.tick(30); assert(not PZB_IS_Park.parked, "checkUnparks")

e = setup("Thaw")
assert(printed("off (handlers changed)") and e.Buffer.push == e.push0 and e.Buffer.render == e.render0, "missingHandlerOff")
Stubs.realPrint("ok")
