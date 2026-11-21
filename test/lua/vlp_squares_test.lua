-- Plan 13 VLP-2: one native look per square (PZB_VLP_Squares).
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
dofile(root .. "/test/lua/stubs.lua")

local PATCH = root .. "/mod/PZButter_ViewpointLivingProps/42/media/lua/client/PZB_VLP_Squares.lua"
local calls = {}    -- name of every original handler called, in order
local maskArg      -- the square the stub mask last saw

local function targetFn(name) return function() calls[#calls + 1] = name end end
local campLoad, campReuse = targetFn("campLoad"), targetFn("campReuse")
local fireLoad, fireReuse = targetFn("fireLoad"), targetFn("fireReuse")

local CAMP = "/steamapps/workshop/content/108600/3816442251/mods/ViewpointLivingProps/42/media/lua/client/ViewpointLivingPropsCampfire.lua"
local FIRE = CAMP:gsub("Campfire", "Fireplace")

-- stubs.lua wraps only the census's tick events; the square events are plain ones
for _, name in ipairs({ "LoadGridsquare", "ReuseGridsquare" }) do
    local callbacks = {}
    Events[name] = {
        callbacks = callbacks,
        Add = function(fn) callbacks[#callbacks + 1] = fn end,
        Remove = function(fn)
            for i = 1, #callbacks do
                if callbacks[i] == fn then table.remove(callbacks, i); return end
            end
        end,
    }
end

local recs = {
    { key = "campLoad",  event = "LoadGridsquare",  file = CAMP, fn = campLoad },
    { key = "campReuse", event = "ReuseGridsquare", file = CAMP, fn = campReuse },
    { key = "fireLoad",  event = "LoadGridsquare",  file = FIRE, fn = fireLoad },
    { key = "fireReuse", event = "ReuseGridsquare", file = FIRE, fn = fireReuse },
}

local routeCalls, missKey = {}, nil
PZButter.Census = {
    finish = function() end,
    route = function(event, match)
        routeCalls[#routeCalls + 1] = event
        for _, r in ipairs(recs) do
            if r.event == event then
                local ok, hit = pcall(match, { file = r.file, line = 1, count = 1, owner = "ViewpointLivingProps" })
                if ok and hit then
                    if r.key == missKey then return nil end
                    Events[event].Remove(r.fn)   -- the real census removes what it routes out
                    return r.fn
                end
            end
        end
        return nil
    end,
}

local maskValue = 0
vlpSquareMask = function(sq) maskArg = sq return maskValue end

local function reset()
    _G.PZBVlpSquaresInstalled = nil
    routeCalls, missKey, maskArg = {}, nil, nil
    calls = {}
    for _, name in ipairs({ "OnGameStart", "LoadGridsquare", "ReuseGridsquare" }) do
        local cbs = Events[name].callbacks
        for i = #cbs, 1, -1 do cbs[i] = nil end
    end
end

local function registerTargets()
    Events.LoadGridsquare.Add(campLoad)
    Events.LoadGridsquare.Add(fireLoad)
    Events.ReuseGridsquare.Add(campReuse)
    Events.ReuseGridsquare.Add(fireReuse)
end

local function fire(name, arg)
    for _, cb in ipairs(Events[name].callbacks) do cb(arg) end
end

local function start()
    dofile(PATCH)
    fire("OnGameStart")
end

local function count(t, v)
    local n = 0
    for _, x in ipairs(t) do if x == v then n = n + 1 end end
    return n
end

-- noPZButterOff: without PZ Butter the file returns before doing anything.
do
    local saved = PZButter
    PZButter = nil
    reset()
    dofile(PATCH)
    assert(#Events.OnGameStart.callbacks == 0, "noPZButterOff: nothing registered")
    assert(#Stubs.prints == 0, "noPZButterOff: no log line")
    PZButter = saved
end

-- All four handlers routed: one dispatcher per event, originals called per mask bit.
do
    reset()
    registerTargets()
    start()
    assert(#routeCalls == 4, "all four routed: " .. #routeCalls)
    local last = Stubs.prints[#Stubs.prints]
    assert(last == "[PZButter_ViewpointLivingProps] squares on", "on line: " .. tostring(last))
    assert(Stubs.count("LoadGridsquare", campLoad) == 0 and Stubs.count("LoadGridsquare", fireLoad) == 0,
        "originals removed from LoadGridsquare")
    assert(Stubs.count("ReuseGridsquare", campReuse) == 0 and Stubs.count("ReuseGridsquare", fireReuse) == 0,
        "originals removed from ReuseGridsquare")

    local sq = { "square" }
    maskValue = 0
    fire("LoadGridsquare", sq)
    fire("ReuseGridsquare", sq)
    assert(#calls == 0, "maskZeroCallsNothing")
    assert(maskArg == sq, "the square is passed to the mask")

    maskValue = 1
    fire("LoadGridsquare", sq)
    assert(#calls == 1 and calls[1] == "campLoad", "maskOneCallsCampOnly (load)")
    fire("ReuseGridsquare", sq)
    assert(#calls == 2 and calls[2] == "campReuse", "reuseUsesReuseHandlers (camp)")

    calls = {}
    maskValue = 2
    fire("LoadGridsquare", sq)
    assert(#calls == 1 and calls[1] == "fireLoad", "maskTwoCallsFireOnly (load)")
    fire("ReuseGridsquare", sq)
    assert(#calls == 2 and calls[2] == "fireReuse", "reuseUsesReuseHandlers (fire)")

    calls = {}
    maskValue = 3
    fire("LoadGridsquare", sq)
    assert(#calls == 2 and calls[1] == "campLoad" and calls[2] == "fireLoad",
        "maskThreeCallsCampThenFire (campfire first)")
    fire("ReuseGridsquare", sq)
    assert(#calls == 4 and calls[3] == "campReuse" and calls[4] == "fireReuse",
        "maskThree reuse order (campfire first)")
end

-- partialRouteRestores: one handler not found -> the three routed ones go back, nothing else is added.
do
    reset()
    registerTargets()
    missKey = "fireLoad"
    start()
    local last = Stubs.prints[#Stubs.prints]
    assert(last:find("squares off %(handlers changed%)"), "partialRouteRestores log: " .. tostring(last))
    local load = Events.LoadGridsquare.callbacks
    assert(count(load, campLoad) == 1 and count(load, fireLoad) == 1,
        "restore: both Load originals back on the event")
    assert(#load == 2, "restore: nothing else added to LoadGridsquare")
    local reuse = Events.ReuseGridsquare.callbacks
    assert(count(reuse, campReuse) == 1 and count(reuse, fireReuse) == 1,
        "restore: both Reuse originals back on the event")
    assert(#reuse == 2, "restore: nothing else added to ReuseGridsquare")
end

-- noJarOff: without the jar nothing is routed at all.
do
    reset()
    registerTargets()
    vlpSquareMask = nil
    start()
    assert(#routeCalls == 0, "noJarOff: routes nothing")
    local last = Stubs.prints[#Stubs.prints]
    assert(last:find("squares off %(", 1, false), "noJarOff: off line with reason: " .. tostring(last))
    assert(#Events.LoadGridsquare.callbacks == 2 and #Events.ReuseGridsquare.callbacks == 2,
        "noJarOff: originals untouched")
end

Stubs.realPrint("vlp_squares_test: ok")
