-- SMB QOL's moodle numbers: the installed mod file, run with and without the patch, leaves the same texts after every tick.
dofile("test/lua/stubs.lua")
local ROOT = os.getenv("HOME") .. "/Samsung/SteamLibrary/steamapps/workshop/content/108600/3771987192/mods/SMB_QOL/"
local DIR, DATA = ROOT .. "42.22/media/lua/client/", ROOT .. "42.22/media/lua/shared/SMB_QOL_ExplainData.lua"
local PATCH = "mod/PZButter/42/media/lua/client/PZButter/Mods/SMBQOL/PZB_SMBQOL_Moodles.lua"
local f = io.open(DIR .. "SMB_QOL_MoodleNumbers.lua") if not f then io.write("smbqol_moodles: mod not installed, skipped\n") return end f:close()

local seed
local function random(n) seed = (seed * 1103515245 + 12345) % 2147483648 return math.floor(seed / 65536) % n end
local nothing = setmetatable({}, { __index = function() return function() return 0 end end })

local function play(patched, first)
    seed = first
    local cost, trace, start, ticks, level, on = 0, {}, {}, {}, {}, true
    require = function() end
    ISUIElement, UIManager, UIFont = nil, nothing, {}
    MoodleType = setmetatable({}, { __index = function(_, k) return k end })
    CharacterStat = setmetatable({}, { __index = function(_, k) return k end })
    getText = function(k, ...) cost = cost + 1 return k .. "(" .. table.concat({ ... }, ",") .. ")" end
    getTextManager = function() return { MeasureStringX = function(_, _, t) return #t * 7 end } end
    local value = 0
    local player = { isDead = function() return false end, getMoodles = function() return { getMoodleLevel = function(_, k) return level[k] or 0 end } end,
        getStats = function() return { get = function() return value end, getNicotineStress = function() return value end } end,
        getBodyDamage = function() return { getApparentInfectionLevel = function() return value end, getNumPartsBleeding = function() return 1 end,
            getColdStrength = function() return value end, getHealth = function() return 90 + value end } end,
        getMaxWeight = function() return 20 end, getInventory = function() return { getCapacityWeight = function() return 10 + value end } end }
    getSpecificPlayer = function() return player end
    getNumActivePlayers = function() return 1 end
    smbQOLLigada = function() return on end
    local texts
    local function vanilla(lang)
        local t = setmetatable({}, { __index = function(_, k) return k:match("^Moodles_.*_desc_lvl%d$") and lang .. k or nil end })
        texts = { get = function(_, k) return t[k] end, put = function(_, k, v) t[k] = v end, raw = t }
    end
    vanilla("EN ")
    Translator = { BY_NAME = { get = function() return texts end } }
    local add = function(to) return { Add = function(fn) to[#to + 1] = fn end } end
    Events = { OnCreatePlayer = add({}), OnGameStart = add(start), OnTick = add(ticks) }
    dofile(DATA)
    dofile(DIR .. "SMB_QOL_MoodleNumbers.lua")
    if patched then
        PZButter = { smooth = { smbqol = true }, Census = { finish = function() end, routeByFile = function(_, file)
            assert(file == "media/lua/client/SMB_QOL_MoodleNumbers.lua")
            return table.remove(ticks, 1)
        end } }
        dofile(PATCH)
    end
    for _, fn in ipairs(start) do fn() end
    assert(#ticks == 1, "one tick handler")
    local all = SMBQOLExplainMoodles
    assert(#all > 10, "the moodle list")
    for tick = 1, 9000 do
        if random(60) == 0 then level[all[random(#all) + 1].mt] = random(3) == 0 and random(4) + 1 or 0 end
        if random(20) == 0 then value = random(100) / 100 end
        if random(900) == 0 then on = not on end
        if tick == 4000 then vanilla("DE ") end
        ticks[1](tick)
        assert(SMBQOLExplainMoodles == all, "the mod's list is back")
        if tick % 30 == 0 then
            local keys = {}
            for k, v in pairs(texts.raw) do keys[#keys + 1] = k .. "=" .. v end
            table.sort(keys)
            trace[#trace + 1] = table.concat(keys, "\n")
        end
    end
    return trace, cost
end

for s = 1, 4 do
    local want, slow = play(false, s)
    local got, fast = play(true, s)
    for i = 1, #want do assert(got[i] == want[i], "the same texts, seed " .. s .. ", pass " .. i) end
    io.write(("smbqol_moodles seed %d: texts looked up %d -> %d\n"):format(s, slow, fast))
    assert(fast < slow / 2)
end
