-- Hands-On Interactions swings the backpack round when the inventory opens. It watches the game's own page, which XEG keeps hidden, so nothing
-- played. It has a list for inventory windows of other mods; XEG's goes in there.
Events.OnGameStart.Add(function()
    local screens = HandsOn and HandsOn.Inventory and HandsOn.Inventory.screens
    if not screens or screens.XEG then return end
    screens.XEG = function(pn) return pn == 0 and XEG ~= nil and XEG.isOpen ~= nil and XEG.isOpen("inventory") == true end
end)
