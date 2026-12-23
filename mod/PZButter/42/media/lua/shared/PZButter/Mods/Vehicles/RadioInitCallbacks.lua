-- PZButter radioInitCallbacks: vehicle scripts name Vehicles.Init.Radio and Vehicles.Init.Default, which the game does not
-- define. Create what is missing, never replace. Vehicles.lua is in server/, which loads after OnGameBoot on a client, so
-- this waits for OnInitGlobalModData: before the first vehicle of a world.
if not PZButter then return end

local M = {}

function M.radio(vehicle, part)
    local ok, err = pcall(function()
        if part:getDeviceData() then return end   -- saved channel, volume and power stay
        local item = part:getInventoryItem()
        local data = item and item.getDeviceData and item:getDeviceData()
        if not data then return end
        part:createSignalDevice()
        part:setDeviceData(data:getClone())
    end)
    if not ok then print("[PZButter] radioInitCallbacks: " .. tostring(err)) end
end

function M.default() end

function M.install()
    if not PZButter.setting("radioInitCallbacks") then return end
    local init = Vehicles and Vehicles.Init
    if not init then return end
    if init.Radio == nil then init.Radio = M.radio end
    if init.Default == nil then init.Default = M.default end
    print("[PZButter] radioInitCallbacks: radio and default init functions in place")
end

PZButter.RadioInit = M
Events.OnInitGlobalModData.Add(M.install)
