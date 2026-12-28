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

    local _MoodleType, _Translator = MoodleType, Translator
    local _numPlayers, _player = getNumActivePlayers, getSpecificPlayer
    local _ligada, _pcall = smbQOLLigada, pcall
    local tick, passes, had, nowTbl, outTbl, texts, list = 0, 0, {}, {}, {}, nil, nil
    local kinds, listN = {}, 0
    local pMoodles = {}

    -- the moodles whose text can differ from the last pass; nil: all of them
    local function pick(all)
        local on = _ligada("MoodleNumbers")
        local byName = _Translator.BY_NAME
        local map = byName and byName:get("Moodles")
        local sameList = (all == list)
        local full = (passes % FULL == 0) or (not sameList) or (map ~= texts)
        passes = on and (passes + 1) or 0   -- switched off it takes its texts back: a full pass once it is on again
        texts = map
        if not sameList then
            list = all
            listN = #all
            for i = 1, listN do kinds[i] = _MoodleType[all[i].mt] end
            for i = listN + 1, #kinds do kinds[i] = nil end
        end
        -- Hoist player Moodles objects once per pass instead of per moodle.
        local np = _numPlayers()
        local pm = 0
        for i = 0, np - 1 do
            local p = _player(i)
            if p then
                local m = p:getMoodles()
                if m then pm = pm + 1; pMoodles[pm] = m end
            end
        end
        for k in pairs(nowTbl) do nowTbl[k] = nil end
        local outN = 0
        if pm == 1 then
            local m0 = pMoodles[1]
            for i = 1, listN do
                local def = all[i]
                local kind = kinds[i]
                local active = kind ~= nil and m0:getMoodleLevel(kind) > 0
                if active then
                    nowTbl[def] = true
                    outN = outN + 1
                    outTbl[outN] = def
                elseif had[def] then
                    outN = outN + 1
                    outTbl[outN] = def
                end
            end
        elseif pm > 1 then
            for i = 1, listN do
                local def = all[i]
                local kind = kinds[i]
                local active = false
                if kind ~= nil then
                    for j = 1, pm do
                        if pMoodles[j]:getMoodleLevel(kind) > 0 then active = true break end
                    end
                end
                if active then
                    nowTbl[def] = true
                    outN = outN + 1
                    outTbl[outN] = def
                elseif had[def] then
                    outN = outN + 1
                    outTbl[outN] = def
                end
            end
        else
            for i = 1, listN do
                local def = all[i]
                if had[def] then
                    outN = outN + 1
                    outTbl[outN] = def
                end
            end
        end
        for i = outN + 1, #outTbl do outTbl[i] = nil end
        had, nowTbl = nowTbl, had
        return not full and outTbl or nil
    end

    Events.OnTick.Add(function(t)
        tick = tick + 1
        if tick < EVERY then return stock(t) end
        tick = 0
        local all = SMBQOLExplainMoodles
        local ok, few = _pcall(pick, all)
        if not ok then few, passes = nil, 0 end
        SMBQOLExplainMoodles = few or all
        local ran, err = _pcall(stock, t)
        SMBQOLExplainMoodles = all
        if not ran then error(err, 0) end
    end)
    print("[PZButter_SMBQOL] moodle texts: only those that can change")
end)
