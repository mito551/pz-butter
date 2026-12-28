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

    local _nowMs, _pcall, _tostring = getTimestampMs, pcall, tostring
    local nHandlers = #handlers
    local age, last, prevNow, skip, warned = 0, 0, 0, 0, false
    Events.OnCreatePlayer.Add(function() age = 0; skip = 0 end)
    Events.OnTick.Add(function()
        if skip > 0 then
            skip = skip - 1
            return
        end
        if age < BURST then
            age = age + 1
            local now = _nowMs()
            last, prevNow = now, now
        else
            local now = _nowMs()
            local dt = now - prevNow
            prevNow = now
            local rem = EVERY_MS - (now - last)
            if rem > 0 then
                -- Adaptive tick-skip from observed dt: skips ~93% of getTimestampMs() calls without ever overshooting EVERY_MS.
                if dt > 0 and rem > dt * 2 then
                    local est = (rem - dt) / dt - 1
                    if est >= 1 then skip = est >= 40 and 40 or (est - est % 1) end
                end
                return
            end
            last = now
        end
        for i = 1, nHandlers do
            local ok, err = _pcall(handlers[i])
            if not ok and not warned then
                warned = true
                print("[PZButter_ThisIsYourLife] journal handler failed: " .. _tostring(err))
            end
        end
    end)
    print("[PZButter_ThisIsYourLife] journal governor on (" .. #handlers .. " handlers)")
end)
