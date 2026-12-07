dofile("test/lua/stubs.lua")
local M = "mod/PZButter_SuperGore/42/media/lua/shared/"
function require() end
function getTimestampMs() return 5000 end

local function mkEvent()
    local e = { cbs = {}, removed = {}, added = {} }
    e.Add = function(f) e.cbs[#e.cbs + 1] = f; e.added[#e.added + 1] = f end
    e.Remove = function(f)
        e.removed[#e.removed + 1] = f
        for i, c in ipairs(e.cbs) do if c == f then table.remove(e.cbs, i) break end end
    end
    return e
end
local function fire(e, ...) for _, c in ipairs({ table.unpack and table.unpack(e.cbs) or unpack(e.cbs) }) do c(...) end end

local function setup(mp)
    Events.OnZombieUpdate, Events.OnReceiveGlobalModData, Events.OnInitGlobalModData = mkEvent(), mkEvent(), mkEvent()
    Events.OnGameStart = mkEvent(); Events.OnTick = mkEvent()
    PZB_SG = nil
    function isClient() return mp end
    function isServer() return false end
    local env = { D = { zombies = {}, revision = 0 }, orig = 0 }
    ZombieDismemberment = { getData = function() return env.D end }
    ZD_Runtime = { update = function(z) env.orig = env.orig + 1; z.md.ZD_trueID = z.md.ZD_trueID or env.id or "77" end }
    Events.OnZombieUpdate.Add(ZD_Runtime.update)
    dofile(M .. "PZB_SG_Pristine.lua"); dofile(M .. "PZB_SG_ZombieGate.lua")
    Stubs.prints = {}
    fire(Events.OnGameStart)
    local z = { md = {}, getModData = function(self) return self.md end }
    env.z = z
    env.call = function() fire(Events.OnZombieUpdate, z) end
    return env
end

local e = setup(false)
e.call(); assert(e.orig == 1 and e.z.md.ZD_pzbGen, "firstCallRunsOriginal")
e.call(); assert(e.orig == 1, "secondCallSkips")
e.z.md.ZD_LegL = "WholeLeg"; e.call(); assert(e.orig == 2, "cutFieldRunsOriginal")
e.call(); assert(e.orig == 3, "cut zombie runs every call")

e = setup(false); e.call()
e.D.zombies["77"] = {}; e.D.revision = 1
e.call(); e.call(); e.call(); assert(e.orig == 4, "savedEntryRunsOriginal")  -- 1 + 3

e = setup(false); e.call(); e.call(); assert(e.orig == 1)
e.D.revision = e.D.revision + 1
fire(Events.OnTick)
e.call(); assert(e.orig == 2, "revisionBumpRechecks"); e.call(); assert(e.orig == 2, "skipped again")

e = setup(false); e.call(); e.z.md.ZD_trueID = "88"; e.call(); assert(e.orig == 2, "idChangeRunsOriginal")

e = setup(false)
e.id = nil
Events.OnZombieUpdate.Remove(PZB_SG.gate)
-- original that never sets an id
local calls = 0
local noId = function(z) calls = calls + 1 end
Events.OnZombieUpdate = mkEvent(); Events.OnGameStart = mkEvent(); Events.OnTick = mkEvent()
Events.OnReceiveGlobalModData = mkEvent(); Events.OnInitGlobalModData = mkEvent()
PZB_SG = nil
ZD_Runtime = { update = noId }; Events.OnZombieUpdate.Add(noId)
dofile(M .. "PZB_SG_Pristine.lua"); dofile(M .. "PZB_SG_ZombieGate.lua"); fire(Events.OnGameStart)
local z = { md = {}, getModData = function(self) return self.md end }
fire(Events.OnZombieUpdate, z); fire(Events.OnZombieUpdate, z); fire(Events.OnZombieUpdate, z)
assert(calls == 3, "noIdNeverStamped")

e = setup(false); e.call(); e.call(); assert(e.orig == 1)
fire(Events.OnReceiveGlobalModData); e.call(); assert(e.orig == 2, "receiveBumpsGen")

e = setup(true)
assert(#Events.OnZombieUpdate.removed == 0 and PZB_SG.gate == nil, "multiplayerOff")
local off = false
for _, l in ipairs(Stubs.prints) do if l:find("zombie gate off (multiplayer)", 1, true) then off = true end end
assert(off, "multiplayerOff log")

e = setup(false)
assert(#Events.OnZombieUpdate.removed == 1 and Events.OnZombieUpdate.removed[1] == ZD_Runtime.update, "removedOriginal")
assert(#Events.OnZombieUpdate.added == 2 and Events.OnZombieUpdate.added[2] == PZB_SG.gate, "gate added")
Stubs.realPrint("ok")
