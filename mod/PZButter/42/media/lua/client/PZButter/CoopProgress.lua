-- PZ Butter: hosting a game in a language whose "number of Workshop items" text has more than two words. The game takes the second word as
-- the number, gets none, and every progress line of the mod download then ends in an error while the bar stands still.
if not PZButter or PZButter.coopProgress then return end
PZButter.coopProgress = true
local added = false
Events.OnMainMenuEnter.Add(function()
    if added then return end
    added = true
    -- the game adds its own listener while it builds the menu, so this one runs after it and before the next line arrives
    Events.OnCoopServerMessage.Add(function(tag, cookie, payload)
        local screen = CoopOptionsScreen and CoopOptionsScreen.instance
        if tag ~= "status" or not screen or screen.workshopCount then return end
        screen.workshopCount = tonumber(tostring(payload):match("%d+")) or 1
    end)
end)
