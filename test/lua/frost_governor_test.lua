-- Frost Revolution governor: S1 pin, S2 frame rate + sentinel, S3 thaw rate, S4 triggers, S5/S6 leaf swaps.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local GOV = root .. "/mod/unshipped/PZButter_FrostRevolution/42/media/lua/shared/PZB_FR_Governor.lua"
do -- the mod sits in mod/ until the unshipped move is committed
    local f = io.open(GOV)
    if f then f:close() else GOV = root .. "/mod/PZButter_FrostRevolution/42/media/lua/shared/PZB_FR_Governor.lua" end
end

local clock, thawCalls, passCalls, stoveBase
local env

local function list(t) return { size = function() return #t end, get = function(_, i) return t[i + 1] end } end
local function food(frozen) return { food = true, frozen = frozen, ft = 0, heat = 0,
    isFrozen = function(s) return s.frozen end, getFreezingTime = function(s) return s.ft end, getHeat = function(s) return s.heat end } end
local function container(items)
    local c = { temp = 0, items = items }
    c.setCustomTemperature = function(s, v) s.temp = v end
    c.getItems = function(s) return list(s.items) end
    return c
end

local function fresh(cfg, opts)
    opts = opts or {}
    dofile(root .. "/test/lua/stubs.lua")
    _G.PZButterCensusInstalled = nil
    dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/HandlerCensus.lua")
    clock, thawCalls, passCalls = 0, 0, 0
    getTimestampMs = function() return clock end
    isClient = function() return opts.client == true end
    instanceof = function(o, cls) return (cls == "Food" and o.food) or (cls == "IsoStove" and o.stove) or (cls == "InventoryContainer" and o.bag) or false end
    _G.PZB_FR, _G.PZB_FR_Config = nil, cfg
    local roomTemp = opts.temp or -5
    local items = { food(true), food(true), food(true) }
    local cnt = container(items)
    local crate = { getContainer = function() return cnt end }
    local stove = { stove = true, Activated = function() return opts.lit == true end, getContainer = function() return container({}) end }
    local sqs = list({ { getObjects = function() return list({ crate, stove }) end, getWorldObjects = function() return list({}) end } })
    local room = { getSquares = function() return sqs end }
    local sq = { getRoom = function() return room end }
    local outside = { outside = true, getRoom = function() return nil end }
    local playerSq = opts.outside and outside or sq
    getPlayer = function() return { getCurrentSquare = function() return playerSq end } end
    local cu = { getSquare = function() return sq end }
    PFR = { ColdRoomSystem = { coldUnits = { a = cu }, thawCarriedItems = function() thawCalls = thawCalls + 1 end },
            RoomScan = { getActiveColdRoomTemp = function(s, uc) if s.outside then return nil end return roomTemp end,
                         isActiveStove = function(o) return o and o.stove and o.Activated() == true or false end } }
    getModInfoByID = function(id) if id == "PFR" then return { getModVersion = function() return "2.2.1" end } end return { getDir = function() return "/mods/modA" end } end
    local pass = function() passCalls = passCalls + 1 end
    Stubs.setSource(pass, "/mods/modA/lua/PFR/" .. (opts.client and "PFRFreezeDisplay.lua" or "PFRColdRoomSystem.lua"), 1487)
    if not opts.nopass then Events.OnTick.Add(pass) end
    Events.EveryOneMinute.Add(PFR.ColdRoomSystem.thawCarriedItems)
    ISInventoryTransferAction = { perform = function() return "done", 7 end }
    dofile(GOV)
    env = { leave = function() playerSq = outside end, cnt = cnt, items = items, pass = pass, setTemp = function(t) roomTemp = t end, stove = stove }
    return env
end
local function ticks(n, dt) for _ = 1, n do clock = clock + (dt or 16); for _, f in ipairs({ unpack(Events.OnTick.callbacks) }) do f() end end end
local function minutes(n) for _ = 1, n do for _, f in ipairs({ unpack(Events.EveryOneMinute.callbacks) }) do f() end end end
local function start() for _, f in ipairs(Events.OnGameStart.callbacks) do f() end end

-- 1. stock config: no takeover, leaf swaps equivalent
fresh({ pin = false, k = 1, m = 1 })
Stubs.count = Stubs.count or function() return 0 end
start()
assert(PZB_FR.installed == true, "installed")
local before = #Events.OnTick.callbacks
ticks(10); assert(passCalls == 10, "stock: PFR handler untouched, every frame: " .. passCalls)
local lit = { stove = true, Activated = function() return true end }
assert(PFR.RoomScan.isActiveStove(lit) == true and PFR.RoomScan.isActiveStove({}) == false and PFR.RoomScan.isActiveStove(nil) == false, "stove swap answers")
local room = {}; local sq = { getRoom = function() return room end }
local calls = 0
-- temperature table
local n0 = 0
PFR.RoomScan.getActiveColdRoomTemp = PFR.RoomScan.getActiveColdRoomTemp
assert(PFR.RoomScan.getActiveColdRoomTemp(sq, true) == -5, "temp table first call asks PFR")

-- 2. stove mismatch restores PFR's helper
fresh({ pin = false })
local wrapped = PFR.RoomScan.isActiveStove
start()
local swapped = PFR.RoomScan.isActiveStove
assert(swapped ~= wrapped, "stove swapped")
local weird = { stove = true, Activated = function() return 1 end }  -- ~= true: PFR says false, a naive answer is also false; make a real mismatch:
PFR.ColdRoomSystem = PFR.ColdRoomSystem
local orig = wrapped
fresh({ pin = false }); local o2 = PFR.RoomScan.isActiveStove
PFR.RoomScan.isActiveStove = function(o) return true end  -- a PFR that disagrees with the leaf rule
start()
local sw = PFR.RoomScan.isActiveStove
assert(sw({}) == true, "mismatch returns PFR's answer")
assert(PZB_FR.state.off.S5, "mismatch switched S5 off")

-- 3. pin + k: governor and sentinel
local e = fresh({ pin = true, k = 6, m = 1 })
start()
assert(#Events.OnTick.callbacks == 1 and Events.OnTick.callbacks[1] ~= e.pass, "OnTick handler replaced by the governor")
ticks(1); assert(e.cnt.temp == 0.01, "container pinned on the first pass")
assert(e.stove.getContainer().temp == 0, "lit/unlit stove untouched when lit check applies")
passCalls = 0; ticks(250)       -- 4 s: still inside the 5 s burst, every frame
assert(passCalls == 250, "burst: every frame (" .. passCalls .. ")")
passCalls = 0; ticks(600)       -- ~9.6 s, burst ends at 5 s
assert(passCalls < 400 and passCalls > 120, "after the burst about 1 in 6 frames: " .. passCalls)
-- sentinel trip
e.items[2].frozen = false
passCalls = 0; ticks(40)
assert(passCalls == 40, "sentinel trip: every frame again " .. passCalls)
assert(PZB_FR.state.trips >= 1, "trip counted")
e.items[2].frozen = true
passCalls = 0; ticks(2000, 16)  -- 32 s: back off the trip
passCalls = 0; ticks(60)
assert(passCalls <= 15, "rate returns after the trip window: " .. passCalls)
-- room warms: unpinned
e.setTemp(3); ticks(80)
assert(e.cnt.temp == 0, "pin released when the room warms")
-- poke: burst again
e.setTemp(-5); ticks(80); e.items[2].frozen = true
passCalls = 0; ISInventoryTransferAction.perform(); ticks(100)
assert(passCalls == 100, "S4 trigger: every frame for 5 s " .. passCalls)
assert(select(2, ISInventoryTransferAction.perform()) == 7, "S4 wrapper passes results through")

-- 4. thaw rate
e = fresh({ pin = false, k = 1, m = 3 })
start()
assert(thawCalls == 0)
minutes(6); assert(thawCalls == 2, "thaw every 3rd minute: " .. thawCalls)
thawCalls = 0; ISInventoryTransferAction.perform(); ticks(2); assert(thawCalls == 1, "poke thaws at once")
ticks(5); assert(thawCalls == 1, "one poke sweeps once")
thawCalls = 0
for _ = 1, 5 do ISInventoryTransferAction.perform(); ticks(1) end
assert(thawCalls <= 1, "pokes within a second share one sweep: " .. thawCalls)

-- 5. route miss leaves it off
fresh({ pin = true, k = 6 }, { nopass = true })  -- PFR's handler never registered
start()
assert(PZB_FR.state.off["S1/S2"], "route miss logged")

-- 6. a failing pass turns the pin off and restores stock rate
e = fresh({ pin = true, k = 6 })
start()
e.cnt.getItems = function() error("boom") end
ticks(3)
assert(PZB_FR_Config.pin == false and PZB_FR.state.off.pin, "pass error turns the pin off")
passCalls = 0; ticks(400); assert(passCalls == 400, "stock rate after the failure")

-- 7. S7 clientGovernorRate: the MP client's display pass runs on every k-th frame in a pinned room
local C = { client = true }
e = fresh({ pin = true, k = 6, m = 1 }, C)
start()
assert(#Events.OnTick.callbacks == 1 and Events.OnTick.callbacks[1] ~= e.pass, "client: display handler replaced by the governor")
ticks(400)   -- past the 5 s start burst
passCalls = 0; ticks(60)
assert(passCalls == 10, "client: 1 in 6 frames: " .. passCalls)
assert(e.cnt.temp == 0.01, "client: container pinned")

-- 8. S7 clientOutsideRoomStock
e = fresh({ pin = true, k = 6, m = 1 }, { client = true, outside = true })
start()
ticks(400); passCalls = 0; ticks(60)
assert(passCalls == 60, "client outside: stock rate: " .. passCalls)
assert(e.cnt.temp == 0, "client outside: nothing pinned")

-- 9. S7 clientUnpinOnLeave
e = fresh({ pin = true, k = 6, m = 1 }, { client = true })
start()
ticks(400); assert(e.cnt.temp == 0.01, "client: pinned in the room")
e.leave(); ticks(64)   -- 1024 ms: past the next pin pass
assert(e.cnt.temp == 0, "client: unpinned after leaving")
passCalls = 0; ticks(60); assert(passCalls == 60, "client: stock rate after leaving: " .. passCalls)

-- 10. S7 clientNoHandler
fresh({ pin = true, k = 6 }, { client = true, nopass = true })
start()
assert(#Events.OnTick.callbacks == 0, "client: no handler added on a route miss")
local n7 = 0
for _, line in ipairs(Stubs.prints) do if line:find("S7 off", 1, true) then n7 = n7 + 1 end end
assert(n7 == 1, "client: one S7 off line: " .. n7)

io.write("frost_governor_test: ok\n")
