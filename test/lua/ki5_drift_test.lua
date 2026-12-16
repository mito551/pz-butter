-- KI5 table rows: a handler is found by its global name when the mod update moved its line and folder;
-- the seat fallback rows run every 250 ms, the other sync rows every 100 ms.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/ki5_drift_test.lua$", "")
if root == "" then root = "." end
dofile(root .. "/test/lua/stubs.lua")
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/HandlerCensus.lua")
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/Fix.lua")
PZButter.smooth = { ki5 = true }

local runs = {mst = 0, old = 0, other = 0}
MST69 = {SyncRearWindows = function(p) runs.mst = runs.mst + 1 end}
OLD84 = {pvFixFallback = function(p) runs.old = runs.old + 1 end}
-- a foreign global of the table's name, registered from another mod's file: must stay untouched
FRB82 = {popupLights = function(p) runs.other = runs.other + 1 end}
Stubs.setSource(MST69.SyncRearWindows, "/mods/modA/media/lua/client/69fordMustang_client.lua", 40)   -- row says 42.13/..., line 17
Stubs.setSource(OLD84.pvFixFallback, "/mods/modA/media/lua/client/84oldsmobile.lua", 5)
Stubs.setSource(FRB82.popupLights, "/mods/modA/media/lua/server/other_mod.lua", 3)
Events.OnPlayerUpdate.Add(MST69.SyncRearWindows)
Events.OnPlayerUpdate.Add(OLD84.pvFixFallback)
Events.OnPlayerUpdate.Add(FRB82.popupLights)
dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/Mods/Ki5/Ki5.lua")
PZButter.Ki5Table = {
    {id="69fordMustang:42.13/media/lua/client/69fordMustang_client.lua:17", name="MST69.SyncRearWindows", kind="sync", types={"69fordMustang"}, onFoot="none", last=50},
    {id="82firebird:42.13/media/lua/server/82firebird_server.lua:121", name="FRB82.popupLights", kind="sync", types={"82firebird"}, onFoot="none", last=143},
}
dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/Mods/Ki5/ki5names.lua")
for _, cb in ipairs(Events.OnGameStart.callbacks) do cb() end
assert(Stubs.count("OnPlayerUpdate", MST69.SyncRearWindows) == 0, "moved line and folder: handler must be taken over by name")
assert(Stubs.count("OnPlayerUpdate", FRB82.popupLights) == 1, "same global name, other file: must stay on the event")

local now = 0; PZButter.Ki5.now = function() return now end
local car = {getScriptName = function() return "69fordMustang" end, getSeat = function() return 0 end}
local p = {getVehicle = function() return car end}
PZButter.Ki5.dispatch(p); assert(runs.mst == 1, "first call in the car runs at once")
now = 99;  PZButter.Ki5.dispatch(p); assert(runs.mst == 1, "sync row: not before 100 ms")
now = 100; PZButter.Ki5.dispatch(p); assert(runs.mst == 2, "sync row: due at 100 ms")

local old = {getScriptName = function() return "84oldsmobile98" end, getSeat = function() return 0 end}
local q = {getVehicle = function() return old end}
now = 1000; PZButter.Ki5.dispatch(q); assert(runs.old == 1, "seat fallback: first call runs at once")
now = 1249; PZButter.Ki5.dispatch(q); assert(runs.old == 1, "seat fallback: not before 250 ms")
now = 1250; PZButter.Ki5.dispatch(q); assert(runs.old == 2, "seat fallback: due at 250 ms")
Stubs.realPrint("ki5_drift_test: ok")
