dofile("test/lua/stubs.lua")
local F = "mod/PZButter/42/media/lua/client/PZButter/Mods/SMBSteps/PZB_SMB_Net.lua"
local function mk() local e = { cbs = {}, removed = {} }
    e.Add = function(f) e.cbs[#e.cbs + 1] = f end
    e.Remove = function(f) e.removed[#e.removed + 1] = f end return e end
local function setup(client, noApply)
    Events.OnGameStart, Events.OnPlayerUpdate, Events.OnTick = mk(), mk(), mk()
    function isClient() return client end
    smbStepsNetSend = function() end
    smbStepsNetApply = (not noApply) and function() end or nil
    PZB_SMB_NetDone = nil
    PZButter.smooth = { smbsteps = true }
    Stubs.prints = {}
    dofile(F)
end
local function start() for _, c in ipairs(Events.OnGameStart.cbs) do c() end end
local function printed(s) for _, l in ipairs(Stubs.prints) do if l:find(s, 1, true) then return true end end end

setup(false); start()
assert(#Events.OnPlayerUpdate.removed == 1 and Events.OnPlayerUpdate.removed[1] == smbStepsNetSend, "singlePlayerRemovesBoth send")
assert(#Events.OnTick.removed == 1 and Events.OnTick.removed[1] == smbStepsNetApply, "singlePlayerRemovesBoth apply")
start(); assert(#Events.OnPlayerUpdate.removed == 1, "onceOnly (same install)")
setup(false); start(); start(); assert(#Events.OnTick.removed == 1 and #Events.OnPlayerUpdate.removed == 1, "onceOnly")
setup(true); start(); assert(#Events.OnPlayerUpdate.removed == 0 and #Events.OnTick.removed == 0, "clientKeepsBoth")
setup(false, true); start()
assert(#Events.OnPlayerUpdate.removed == 0 and #Events.OnTick.removed == 0 and printed("off (functions changed)"), "missingFunctionOff")
Stubs.realPrint("ok")
