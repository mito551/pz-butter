if not (PZButter and PZButter.smooth and PZButter.smooth.smbqol) then return end
-- PZ Butter patch for SMB QOL: every 30 ticks its moodle numbers rebuild the text of every moodle at all four levels. The text of a
-- moodle nobody has is made of fixed values and comes out the same each time, so on that tick the mod's list of moodles holds only
-- those a player has or had at the pass before. The mod's own code builds every text; now and then it sees its full list.
local EVERY = 30        -- the mod's own interval
local FULL = 20         -- passes from one with the full list to the next: the game may have read its texts anew
local done = false

Events.OnGameStart.Add(function()
    if done then return end
    done = true
    local C = PZButter.Census
    if not (C and type(SMBQOLExplainMoodles) == "table" and smbQOLLigada and MoodleType and Translator) then return end
    C.finish()
    local stock, why = C.routeByFile("OnTick", "media/lua/client/SMB_QOL_MoodleNumbers.lua")
    if not stock then
        print("[PZButter_SMBQOL] moodle texts left alone (" .. tostring(why) .. ")")
        return
    end

    local tick, passes, had, texts, list = 0, 0, {}, nil, nil

    local function has(def)
        local kind = MoodleType[def.mt]
        if not kind then return false end
        for i = 0, getNumActivePlayers() - 1 do
            local p = getSpecificPlayer(i)
            if p and p:getMoodles():getMoodleLevel(kind) > 0 then return true end
        end
        return false
    end

    -- the moodles whose text can differ from the last pass; nil: all of them
    local function pick(all)
        local on = smbQOLLigada("MoodleNumbers")
        local map = Translator.BY_NAME and Translator.BY_NAME:get("Moodles")
        local full = passes % FULL == 0 or all ~= list or map ~= texts
        passes = on and passes + 1 or 0   -- switched off it takes its texts back: a full pass once it is on again
        texts = map
        list = all
        local now, out = {}, {}
        for _, def in ipairs(all) do
            now[def] = has(def)
            if now[def] or had[def] then out[#out + 1] = def end
        end
        had = now
        return not full and out or nil
    end

    Events.OnTick.Add(function(...)
        tick = tick + 1
        if tick < EVERY then return stock(...) end
        tick = 0
        local all = SMBQOLExplainMoodles
        local ok, few = pcall(pick, all)
        if not ok then few, passes = nil, 0 end
        SMBQOLExplainMoodles = few or all
        local ran, err = pcall(stock, ...)
        SMBQOLExplainMoodles = all
        if not ran then error(err, 0) end
    end)
    print("[PZButter_SMBQOL] moodle texts: only those that can change")
end)
