if not (PZButter and PZButter.smooth and PZButter.smooth.thisisyourlife) then return end
-- PZ Butter patch for This Is Your Life (was the add-on PZButter_ThisIsYourLife): TIYLSurvivorJournal.lua puts three functions on OnTick. One walks the whole
-- inventory looking for an untagged journal on every tick. The three are taken off OnTick and run together from one
-- governor: every tick for the first BURST ticks of a character (the mod's clock settle counts 30 calls), then once
-- every EVERY_MS (a time, not a tick count: OnTick follows the frame rate). Their bodies are not touched.
if _G.PZBTiylJournal then return end
_G.PZBTiylJournal = true

local SUFFIX = "media/lua/client/thisisyourlife/tiylsurvivorjournal.lua"
local BURST, EVERY_MS = 60, 1000

Events.OnGameStart.Add(function()
    local C = PZButter and PZButter.Census
    if not (C and C.route) then
        print("[PZButter_ThisIsYourLife] journal governor off (needs PZ Butter's handlerCensus)")
        return
    end
    C.finish()
    local handlers, missed = {}, nil
    for _ = 1, 8 do
        local taken = false
        local fn, why = C.route("OnTick", function(entry)
            local file = entry.file and entry.file:gsub("\\", "/"):lower()
            if taken or not file or file:sub(-#SUFFIX) ~= SUFFIX then return false end
            taken = true
            return true
        end)
        if not fn then missed = why break end
        handlers[#handlers + 1] = fn
    end
    if #handlers == 0 then
        print("[PZButter_ThisIsYourLife] journal governor off (handlers not found: " .. tostring(missed) .. ")")
        return
    end

    local age, last, warned = 0, 0, false
    Events.OnCreatePlayer.Add(function() age = 0 end)
    Events.OnTick.Add(function()
        if age < BURST then
            age = age + 1
            last = getTimestampMs()
        else
            local now = getTimestampMs()
            if now - last < EVERY_MS then return end
            last = now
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
