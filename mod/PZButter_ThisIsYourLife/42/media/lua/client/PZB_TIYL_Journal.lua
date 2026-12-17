-- PZ Butter fix for This Is Your Life: TIYLSurvivorJournal.lua puts three functions on OnTick. One walks the whole
-- inventory looking for an untagged journal on every tick. The three are taken off OnTick and run together from one
-- governor: every tick for the first BURST ticks of a character (the mod's clock settle counts 30 calls), then one
-- tick in EVERY. Their bodies are not touched.
require "PZButter/HandlerCensus"

local SUFFIX = "media/lua/client/thisisyourlife/tiylsurvivorjournal.lua"
local BURST, EVERY = 60, 30

Events.OnGameStart.Add(function()
    local C = PZButter and PZButter.Census
    if not (C and C.route) then
        print("[PZButter_ThisIsYourLife] journal governor off (needs PZ Butter's handlerCensus)")
        return
    end
    C.finish()
    local handlers = {}
    for _ = 1, 8 do
        local taken = false
        local fn = C.route("OnTick", function(entry)
            local file = entry.file and entry.file:gsub("\\", "/"):lower()
            if taken or not file or file:sub(-#SUFFIX) ~= SUFFIX then return false end
            taken = true
            return true
        end)
        if not fn then break end
        handlers[#handlers + 1] = fn
    end
    if #handlers == 0 then
        print("[PZButter_ThisIsYourLife] journal governor off (handlers not found)")
        return
    end

    local age, wait, warned = 0, 0, false
    Events.OnCreatePlayer.Add(function() age = 0 end)
    Events.OnTick.Add(function()
        if age < BURST then
            age = age + 1
        else
            wait = wait + 1
            if wait < EVERY then return end
            wait = 0
        end
        for i = 1, #handlers do
            local ok, err = pcall(handlers[i])
            if not ok and not warned then
                warned = true
                print("[PZButter_ThisIsYourLife] journal handler failed: " .. tostring(err))
            end
        end
    end)
    print("[PZButter_ThisIsYourLife] journal governor on (" .. #handlers .. " handlers)")
end)
