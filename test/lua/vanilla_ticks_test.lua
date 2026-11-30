-- modopt-24 3.10: the joypad tick is registered exactly while a slot is connected; digging only while digging.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
require = function() end
local function event()
    local e = { list = {} }
    e.Add = function(f) e.list[#e.list + 1] = f end
    e.Remove = function(f) for i = #e.list, 1, -1 do if e.list[i] == f then table.remove(e.list, i) end end end
    e.fire = function(a) for _, f in ipairs({ unpack(e.list) }) do f(a) end end
    return e
end
Events = {}
for _, n in ipairs({ "OnRenderTick", "OnTick", "OnGamepadConnect", "OnGamepadDisconnect", "OnGameBoot", "OnGameStart" }) do Events[n] = event() end
local pads, digs = 0, 0
function onJoypadRenderTick() pads = pads + 1 end
JoypadState = { controllers = {} }
for i = 0, 15 do JoypadState.controllers[i] = { connected = false } end
DiggingUtil = { excavatingStairs = false, tick = function() digs = digs + 1 end }
Events.OnRenderTick.Add(onJoypadRenderTick)
Events.OnTick.Add(DiggingUtil.tick)
Events.OnGamepadConnect.Add(function(id) JoypadState.controllers[id].connected = true end)
Events.OnGamepadDisconnect.Add(function(id) JoypadState.controllers[id].connected = false end)
PZButter = {}
dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/VanillaTicks.lua")

Events.OnGameBoot.fire(); Events.OnRenderTick.fire(); assert(pads == 0, "no pad: off")
Events.OnGamepadConnect.fire(2); Events.OnRenderTick.fire(); assert(pads == 1 and #Events.OnRenderTick.list == 1, "plugged in: on once")
Events.OnGamepadConnect.fire(3); Events.OnGameStart.fire(); assert(#Events.OnRenderTick.list == 1, "never twice")
Events.OnGamepadDisconnect.fire(2); assert(#Events.OnRenderTick.list == 1, "one pad left")
Events.OnGamepadDisconnect.fire(3); assert(#Events.OnRenderTick.list == 0, "all unplugged: off")
Events.OnTick.fire(); assert(digs == 0)
DiggingUtil.excavatingStairs = true; Events.OnTick.fire(); assert(digs == 1)
print("vanilla_ticks_test ok")
