-- KP-3: KI5 handler rows identified by name. Preamble copied from ki5_test.lua.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/ki5_names_test.lua$", "")
if root == "" then root = "." end
dofile(root .. "/test/lua/stubs.lua")
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/HandlerCensus.lua")
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/Fix.lua")
PZButter.smooth = { ki5 = true }   -- PZButter.smooth is published by Java before the Lua files load

local function vehicle(t, seat)
    return {seat = seat, getScriptName = function() return t end,
            getSeat = function(self, p) return self.seat end}
end

-- three handlers: a plain name row, a name row registered through a wrapper, and a name row whose owner is missing
local runs = {rr = 0, cam = 0}
RR91 = {SyncRearWindows = function(p) runs.rr = runs.rr + 1 end}
CAM69 = {SyncRearWindows = function(p) runs.cam = runs.cam + 1 end}
local camWrapper = function(p) CAM69.SyncRearWindows(p) end
Stubs.setSource(RR91.SyncRearWindows, "/mods/modA/rr.lua", 2)
Stubs.setSource(camWrapper, "/mods/modA/cam.lua", 2)
Events.OnPlayerUpdate.Add(RR91.SyncRearWindows)
Events.OnPlayerUpdate.Add(camWrapper)
dofile(root .. "/mod/PZButter_Mods/42/media/lua/client/PZButter_Mods/Ki5.lua")
PZButter.Ki5Table = {}
dofile(root .. "/mod/PZButter_Mods/42/media/lua/client/PZButter_Mods/ki5names.lua")
for _, cb in ipairs(Events.OnGameStart.callbacks) do cb() end
assert(Stubs.count("OnPlayerUpdate", RR91.SyncRearWindows) == 0, "name row: handler not taken off the event")
assert(Stubs.count("OnPlayerUpdate", camWrapper) == 1, "wrapper: must stay on the event")
assert(Stubs.count("OnPlayerUpdate", PZButter.Ki5.dispatch) == 1, "dispatcher not registered")
local now = 0; PZButter.Ki5.now = function() return now end
local car = vehicle("91range2Custom", 0)
local inCar = {getVehicle = function() return car end}
local foot = {getVehicle = function() return nil end}
PZButter.Ki5.dispatch(foot);  assert(runs.rr == 0, "on foot: name row must not run")
PZButter.Ki5.dispatch(inCar); assert(runs.rr == 1, "in a 91range2*: name row must run")
local other = vehicle("69camaro", 0)
PZButter.Ki5.dispatch({getVehicle = function() return other end}); assert(runs.rr == 1, "other vehicle: must not run")
assert(runs.cam == 0, "wrapper handler must not be run by the dispatcher")
Stubs.realPrint("ki5_names_test: ok")
