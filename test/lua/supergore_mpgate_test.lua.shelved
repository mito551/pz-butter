dofile("test/lua/stubs.lua")
local M = "mod/PZButter_SuperGore/42/media/lua/"
function require() end
function getTimestampMs() return 5000 end

local function mkEvent()
    local e = { cbs = {}, removed = {} }
    e.Add = function(f) e.cbs[#e.cbs + 1] = f end
    e.Remove = function(f) e.removed[#e.removed + 1] = f
        for i, c in ipairs(e.cbs) do if c == f then table.remove(e.cbs, i) break end end end
    return e
end
local function fire(e, ...) for _, c in ipairs({ unpack(e.cbs) }) do c(...) end end

local function setup(opts)
    Events.OnZombieUpdate, Events.OnGameStart, Events.OnTick = mkEvent(), mkEvent(), mkEvent()
    Events.OnReceiveGlobalModData, Events.OnInitGlobalModData = mkEvent(), mkEvent()
    PZB_SG = nil; PZButter = nil
    function isClient() return false end
    function isServer() return false end
    local env = { calls = 0, D = { zombies = {}, revision = 0 } }
    ZombieDismemberment = { getData = function() return env.D end }
    ZD_Runtime = { update = function(z) z.md.ZD_trueID = z.md.ZD_trueID or "77" end }
    Events.OnZombieUpdate.Add(ZD_Runtime.update)
    local mpOrig = function(z) env.calls = env.calls + 1 end
    Events.OnZombieUpdate.Add(mpOrig)
    if not opts.noPZB then
        PZButter = { Census = { finish = function() end,
            route = function(event, match)
                assert(event == "OnZombieUpdate")
                if match({ file = "media/lua/server/SuperGore_MP.lua" }) and not match({ file = "x/other.lua" }) then
                    Events.OnZombieUpdate.Remove(mpOrig)
                    return mpOrig
                end
            end } }
    end
    if not opts.noGate then
        dofile(M .. "shared/PZB_SG_Pristine.lua"); dofile(M .. "shared/PZB_SG_ZombieGate.lua")
    else
        PZB_SG = { pristine = function() return false end }
    end
    dofile(M .. "server/PZB_SG_MPGate.lua")
    Stubs.prints = {}
    fire(Events.OnGameStart)
    env.z = { md = {}, getModData = function(self) return self.md end }
    env.call = function() fire(Events.OnZombieUpdate, env.z) end
    return env
end
local function printed(s) for _, l in ipairs(Stubs.prints) do if l:find(s, 1, true) then return true end end end

local e = setup({})
assert(printed("mp gate on"))
e.call(); assert(e.calls == 0, "pristineSkips (stamped by the gate before it)")
e.call(); e.call(); assert(e.calls == 0, "pristineSkips")
e.z.md.SGLegsOnly = true; e.call(); assert(e.calls == 1, "legsOnlyRuns")
e.z.md.SGLegsOnly = nil; e.z.md.SGBleeds = {}; e.call(); assert(e.calls == 2, "bleedsRuns")
e.z.md.SGBleeds = nil; e.z.md.SGHeadOff = true; e.call(); assert(e.calls == 3, "headOffRuns")
e.z.md.SGHeadOff = nil; e.z.md.ZD_LegL = "WholeLeg"; e.call(); assert(e.calls == 4, "notPristineRuns")
e.z.md.ZD_LegL = nil

-- order: dismemberment gate, then mp gate
local cbs = Events.OnZombieUpdate.cbs
assert(#cbs == 2 and cbs[1] == PZB_SG.gate and cbs[2] == PZB_SG.mpGate, "orderRestored")

e = setup({ noPZB = true })
assert(printed("mp gate off (needs PZ Butter handlerCensus)") and #Events.OnZombieUpdate.cbs == 2, "noPZButterOff")
Stubs.realPrint("ok")
