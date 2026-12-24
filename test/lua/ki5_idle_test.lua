-- KI5: while no handler is for the player's vehicle the dispatcher asks for the vehicle alone; every change still takes effect.
dofile("test/lua/stubs.lua")
dofile("mod/PZButter/42/media/lua/shared/PZButter/HandlerCensus.lua")
dofile("mod/PZButter/42/media/lua/shared/PZButter/Fix.lua")
PZButter.smooth = { ki5 = true }
local ran = 0
local fn = function() ran = ran + 1 end
Stubs.setSource(fn, "/mods/modA/sync.lua", 1)
Events.OnPlayerUpdate.Add(fn)
dofile("mod/PZButter/42/media/lua/client/PZButter/Mods/Ki5/Ki5.lua")
PZButter.Ki5Table = { { id = "modA:sync.lua:1", name = "Sync", kind = "sync", types = { "carA" }, onFoot = "none" } }
for _, cb in ipairs(Events.OnGameStart.callbacks) do cb() end
local dispatch, now, asked = PZButter.Ki5.dispatch, 0, 0
PZButter.Ki5.now = function() asked = asked + 1 return now end
local function car(t) return { t = t, getScriptName = function(self) asked = asked + 1 return self.t end, getSeat = function() asked = asked + 1 return 0 end } end
local player = { getVehicle = function(self) return self.veh end }

player.veh = car("van")
for _ = 1, 31 do dispatch(player) end
assert(asked == 3 and ran == 0, "a second long: one full look, then the vehicle alone: " .. asked)
dispatch(player)
assert(asked == 6, "then a full look again")
player.veh.t = "carA"   -- the same vehicle becomes one of the handler's types
for _ = 1, 31 do dispatch(player) end
assert(ran == 1, "a changed type is seen within a second")
player.veh = car("van") dispatch(player) dispatch(player)
player.veh = car("carA") now = 10 dispatch(player)
assert(ran == 2, "another vehicle at once")
player.veh = nil dispatch(player) dispatch(player)
assert(ran == 2, "on foot: nothing")
local two = { getVehicle = function() return player.other end }
player.other = car("carA") dispatch(two) dispatch(player)
assert(ran == 3, "each player has a plan of their own")

-- the real table: no handler taken over by it has anything to do on foot, so the walking player costs the vehicle check alone
dofile("mod/PZButter/42/media/lua/client/PZButter/Mods/Ki5/ki5table.lua")
for _, r in ipairs(PZButter.Ki5Table) do
    assert(r.kind == "unchecked" or r.onFoot == "none" or #r.types > 0, r.id .. " would run on foot")
end
