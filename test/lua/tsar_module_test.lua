-- Butter Smooth Mods: TsarsLib module (the poll).
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/tsar_module_test.lua$", "")
if root == "" then root = "." end

dofile(root .. "/test/lua/stubs.lua")
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/HandlerCensus.lua")

local now = 0
getTimestampMs = function() return now end

-- tsarslib: its OnTick handler only ever sends on a multiplayer client. Single player: taken off
-- OnTick, nothing added, nothing requested. Multiplayer client: left exactly as it is.
local requests = 0
ModData = { request = function(name) requests = requests + 1 end }
local tsarFn = function() end
Stubs.setSource(tsarFn, "/mods/modA/tsarlibModDataRequest.lua", 9)
Events.OnTick.Add(tsarFn)
local client = false
function isClient() return client end
local tsarFile = root .. "/mod/PZButter_Mods/42/media/lua/client/PZButter_Mods/Tsar.lua"
-- flag off: the module does nothing at all
PZButter.smooth = { tsarslib = false }
local startsBefore = #Events.OnGameStart.callbacks
dofile(tsarFile)
assert(PZButter.Tsar == nil and #Events.OnGameStart.callbacks == startsBefore, "flag off: nothing registered")
assert(Stubs.count("OnTick", tsarFn) == 1, "flag off: the tsarslib handler is untouched")
PZButter.smooth = { tsarslib = true }
dofile(tsarFile)
assert(Stubs.count("OnTick", tsarFn) == 1, "Tsar.lua took the handler over before OnGameStart")
local ticksBefore = #Events.OnTick.callbacks
PZButter.Tsar.install()
assert(Stubs.count("OnTick", tsarFn) == 0, "single player: the tsarslib handler was not taken off OnTick")
assert(#Events.OnTick.callbacks == ticksBefore - 1, "single player: nothing may replace the handler")
for _, fn in ipairs(Events.OnTick.callbacks) do fn() end
assert(requests == 0, "single player: no request, as in the original")

client = true
Events.OnTick.Add(tsarFn)
local printsBefore = #Stubs.prints
PZButter.Tsar.install()
assert(Stubs.count("OnTick", tsarFn) == 1, "multiplayer client: the poll must stay")
assert(Stubs.prints[printsBefore + 1] == "[PZButter_TsarsLib] on (multiplayer client): tsaranimations requests limited to one per 5 minutes",
    "multiplayer client: one line says Java throttles the requests")

Stubs.realPrint("tsar_module_test: ok")
