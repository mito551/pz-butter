-- radioInitCallbacks: only missing entries are created; a part with device data keeps it.
local root = arg[0]:match("^(.*)/test/lua/[^/]+$") or "."
local on = true
PZButter = { setting = function() return on end }
Events = { OnInitGlobalModData = { Add = function() end } }
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/Mods/Vehicles/RadioInitCallbacks.lua")
local M = PZButter.RadioInit

local mine = function() end
Vehicles = { Init = { Default = mine } }
on = false; M.install(); assert(Vehicles.Init.Radio == nil, "off: nothing created")
on = true; M.install()
assert(Vehicles.Init.Radio == M.radio and Vehicles.Init.Default == mine, "created, not replaced")

local function part(data, item)
    local p = { data = data, devices = 0 }
    function p:getDeviceData() return self.data end
    function p:getInventoryItem() return item end
    function p:createSignalDevice() self.devices = self.devices + 1 end
    function p:setDeviceData(d) self.data = d end
    return p
end
local item = { getDeviceData = function() return { getClone = function() return "clone" end } end }
local p = part(nil, item); M.radio(nil, p); assert(p.data == "clone" and p.devices == 1)
p = part("saved", item); M.radio(nil, p); assert(p.data == "saved" and p.devices == 0)
p = part(nil, nil); M.radio(nil, p); assert(p.data == nil)
M.radio(nil, {})   -- an error is printed, not passed on
print("radio_init_callbacks_test ok")
