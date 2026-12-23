-- PZ Butter patch for Ping Items! Friends!: the client's OnTick handler rebuilds its key binding four times and joins two
-- strings on every update, only to find that the ping key is up and was up. This check in front runs the mod's own handler
-- while a ping is held, on the update the key goes up, whenever a key or button of the binding is down, and on every
-- 16th update, where the handler sees a changed binding.
local STRIDE = 16
local done = false

Events.OnGameStart.Add(function()
    if done then return end
    done = true
    local census = PZButter and PZButter.Census
    local client, options = WorldPing and WorldPing.Client, WorldPing and WorldPing.ClientOptions
    if not (census and census.routeByFile and client and options and options.getPingBinding) then return end
    census.finish()
    local stock, why = census.routeByFile("OnTick", "media/lua/client/WorldPing_Client.lua")
    if not stock then print("[PZButter] Ping Items: tick check off (" .. tostring(why) .. ")") return end

    local left, known, key, button = 0, false, nil, nil
    local function readBinding()
        local ok, binding = pcall(options.getPingBinding)
        known = ok and type(binding) == "table"
        key, button = known and tonumber(binding.keyboardCode) or nil, known and tonumber(binding.mouseButton) or nil
    end
    Events.OnTick.Add(function(...)
        left = left - 1
        if left > 0 and known and client.holdState == nil and client.bindingWasSatisfied == false
            and not (key and isKeyDown(key)) and not (button and isMouseButtonDown(button)) then return end
        if left <= 0 then
            left = STRIDE
            readBinding()
        end
        return stock(...)
    end)
    print("[PZButter] Ping Items: its tick handler runs only while the ping key matters")
end)
