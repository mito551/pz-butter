-- KP-4, case 3 (Ki5 first, then KI5PerfPatch): defer mode skips the name row at install, so the handler stays
-- on the event for KI5PerfPatch to remove; after KI5PerfPatch's install and one tick, the takeover owns the row.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/ki5_legacy_ki5first_test.lua$", "")
if root == "" then root = "." end
dofile(root .. "/test/lua/stubs.lua")
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/HandlerCensus.lua")
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/Fix.lua")
PZButter.smooth = { ki5 = true }

getActivatedMods = function()
    local ids = { "modA", "modB", "KI5PerfPatch" }
    return { size = function(self) return #ids end, get = function(self, i) return ids[i + 1] end,
        contains = function(self, x) for _, v in ipairs(ids) do if v == x then return true end end return false end }
end

local runs = {rr = 0}
RR91 = {SyncRearWindows = function(p) runs.rr = runs.rr + 1 end}
Stubs.setSource(RR91.SyncRearWindows, "/mods/modA/rr.lua", 2)
Events.OnPlayerUpdate.Add(RR91.SyncRearWindows)

local dispatch = function(p) RR91.SyncRearWindows(p) end
Stubs.setSource(dispatch, "/mods/KI5PerfPatch/42/media/lua/shared/KI5PerfPatch_VehicleUpdates.lua", 2)
local SHA = "92a85972f6c7c1386db39508ed231895d10e733423238ff2346c01e8f39ea369"
PZButter.findCallback = function(ev, suffix)
    if ev == "OnPlayerUpdate" and suffix == "ki5perfpatch_vehicleupdates.lua" and Stubs.count("OnPlayerUpdate", dispatch) == 1 then
        return dispatch, SHA
    end
    return nil, nil
end

dofile(root .. "/mod/PZButter_Mods/42/media/lua/client/PZButter_Mods/Ki5.lua")
PZButter.Ki5Table = {}
dofile(root .. "/mod/PZButter_Mods/42/media/lua/client/PZButter_Mods/ki5names.lua")
for _, cb in ipairs(Events.OnGameStart.callbacks) do cb() end

assert(Stubs.count("OnPlayerUpdate", RR91.SyncRearWindows) == 1, "defer mode: the name row stays on the event")

-- now KI5PerfPatch's OnGameStart install runs: it removes the handler and adds its dispatcher
Events.OnPlayerUpdate.Remove(RR91.SyncRearWindows)
Events.OnPlayerUpdate.Add(dispatch)
for _, cb in ipairs(Events.OnTick.callbacks) do cb() end

assert(Stubs.count("OnPlayerUpdate", dispatch) == 0, "tick: KI5PerfPatch's dispatcher was removed")
assert(Stubs.count("OnPlayerUpdate", RR91.SyncRearWindows) == 0, "the handler is not put back on the event")
local now = 0; PZButter.Ki5.now = function() return now end
local function vehicle(t, seat)
    return {seat = seat, getScriptName = function() return t end,
            getSeat = function(self, p) return self.seat end}
end
local car = vehicle("91range2Custom", 0)
local inCar = {getVehicle = function() return car end}
PZButter.Ki5.dispatch(inCar)
assert(runs.rr == 1, "after the takeover, the name row runs exactly once from the dispatcher")
local replaced
for _, l in ipairs(Stubs.prints) do if l:find("KI5PerfPatch's dispatcher replaced", 1, true) then replaced = true end end
assert(replaced, "one printed line reports the replacement")
Stubs.realPrint("ki5_legacy_ki5first_test: ok")
