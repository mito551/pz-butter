-- Dev only: a lit hand torch in the primary hand from the first ticks, for unattended flashlight runs.
local tries = 0
local function equip()
    tries = tries + 1
    local p = getPlayer()
    if not p then return end
    local ok, err = pcall(function()
        local held = p:getPrimaryHandItem()
        local t = (held and held:getFullType() == "Base.HandTorch") and held or p:getInventory():AddItem("Base.HandTorch")
        p:setPrimaryHandItem(t)
        t:setActivated(true)
    end)
    print("[PZB_DevTorch] " .. (ok and "lit torch in hand" or ("failed: " .. tostring(err))))
end
Events.OnTick.Add(function() if tries == 0 then equip() end end)
