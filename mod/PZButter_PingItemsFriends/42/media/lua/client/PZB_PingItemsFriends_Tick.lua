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

    local _isKeyDown, _isMouseButtonDown = isKeyDown, isMouseButtonDown
    local _pcall, _tonumber, _type = pcall, tonumber, type
    local getBinding = options.getPingBinding
    local left, known, key, button = 0, false, nil, nil
    local function readBinding()
        local ok, binding = _pcall(getBinding)
        known = ok and _type(binding) == "table"
        local nk = known and _tonumber(binding.keyboardCode) or nil
        local nb = known and _tonumber(binding.mouseButton) or nil
        local changed = nk ~= key or nb ~= button
        key, button = nk, nb
        return changed
    end
    Events.OnTick.Add(function(...)
        if left > 1 then
            left = left - 1
            if known and client.holdState == nil and client.bindingWasSatisfied == false then
                if key ~= nil and _isKeyDown(key) then return stock(...) end
                if button ~= nil and _isMouseButtonDown(button) then return stock(...) end
                return
            end
            return stock(...)
        end
        left = STRIDE
        local changed = readBinding()
        if not changed and known and client.holdState == nil and client.bindingWasSatisfied == false then
            if (key == nil or not _isKeyDown(key)) and (button == nil or not _isMouseButtonDown(button)) then return end
        end
        return stock(...)
    end)
    print("[PZButter] Ping Items: its tick handler runs only while the ping key matters")
end)
