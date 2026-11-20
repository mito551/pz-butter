-- KP-4, case 2 (unknown hash): a KI5PerfPatch file the module does not know is left completely alone.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/ki5_legacy_unknown_test.lua$", "")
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
Events.OnPlayerUpdate.Remove(RR91.SyncRearWindows)
Events.OnPlayerUpdate.Add(dispatch)

local SHA = "00"   -- a version the module has never seen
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
for _, cb in ipairs(Events.OnTick.callbacks) do cb() end

assert(Stubs.count("OnPlayerUpdate", dispatch) == 1, "unknown hash: the dispatcher stays registered")
local now = 0; PZButter.Ki5.now = function() return now end
local function vehicle(t, seat)
    return {seat = seat, getScriptName = function() return t end,
            getSeat = function(self, p) return self.seat end}
end
local car = vehicle("91range2Custom", 0)
local inCar = {getVehicle = function() return car end}
PZButter.Ki5.dispatch(inCar)
assert(runs.rr == 0, "unknown hash: the name row stays with the foreign dispatcher")
local notKnown
for _, l in ipairs(Stubs.prints) do if l:find("not known", 1, true) then notKnown = true end end
assert(notKnown, "one printed line says the file is not known")
Stubs.realPrint("ki5_legacy_unknown_test: ok")
