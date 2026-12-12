-- QoLC nutritionist distributions: record once, replay later. Run: lua test/lua/qolc_nutritionist_replay_test.lua
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local SRC = root .. "/mod/PZButter_QoLCompendium/42/media/lua/server/Items/qolc_nutritionist_distributions.lua"

local files = {}
local vanillaTeaches = false
local function mkEnv(rooms, mods)
    local handlers = {}
    local env = {
        require = function() end, print = function() end,
        QolcLootSwitch = { Withhold = function() end },
        QolcVanillaTeachesNutrition = function() return vanillaTeaches end,
        ProceduralDistributions = { list = rooms },
        Events = { OnPreDistributionMerge = { Add = function(f) handlers[#handlers + 1] = f end } },
        getCore = function() return { getVersionNumber = function() return "42.22" end } end,
        getActivatedMods = function() return { size = function() return #mods end, get = function(_, i) return mods[i + 1] end } end,
        getModInfoByID = function(id) return { getModVersion = function() return "1.0" end } end,
        getFileReader = function(name)
            local text = files[name]; if not text then return nil end
            local lines = {}; for l in text:gmatch("([^\n]*)\n") do lines[#lines + 1] = l end
            local i = 0
            return { readLine = function() i = i + 1 return lines[i] end, close = function() end }
        end,
        getFileWriter = function(name, create, append)
            local buf = {}
            return { write = function(_, s) buf[#buf + 1] = s end, close = function() files[name] = table.concat(buf) end }
        end,
    }
    for k, v in pairs(_G) do if env[k] == nil then env[k] = v end end
    env._G = env
    local f = assert(io.open(SRC)); local text = f:read("a"); f:close()
    assert(load(text, "@" .. SRC, "t", env))()
    return handlers[1]
end
local function rooms() return {
    A = { items = { "CookingMagFoo", 2, "Pen", 4 } },
    B = { items = { "Pen", 1 } },
    C = { items = { "Pen", 1, "CookingMagBar", 1.5 } },
} end

local fails = 0
local function check(n, ok) if not ok then fails = fails + 1 print("FAIL: " .. n) else print("ok: " .. n) end end

local r1 = rooms()
mkEnv(r1, { "ModA", "ModB" })()
check("first run scans: A gets the item at weight 1", r1.A.items[5] == "QolcNutritionistMag" and r1.A.items[6] == 1)
check("first run: C gets 0.75, B none", r1.C.items[5] == "QolcNutritionistMag" and r1.C.items[6] == 0.75 and #r1.B.items == 2)
check("record written", files["pzb_nutritionist_rooms.txt"] ~= nil)

local r2 = rooms()
mkEnv(r2, { "ModA", "ModB" })()
check("replay gives the same tables", r2.A.items[6] == 1 and r2.C.items[6] == 0.75 and #r2.B.items == 2)
mkEnv(r2, { "ModA", "ModB" })()
check("a second run on the same tables adds nothing", #r2.A.items == 6 and #r2.C.items == 6)

local r3 = rooms(); r3.D = { items = { "CookingMagBaz", 2 } }
mkEnv(r3, { "ModA", "ModB" })()
check("room count changed: rescan finds D", r3.D.items[3] == "QolcNutritionistMag")
local r4 = rooms()
mkEnv(r4, { "ModA" })()
check("mod list changed: rescan, same answer", r4.A.items[6] == 1 and r4.C.items[6] == 0.75)
vanillaTeaches = true
local r5 = rooms()
mkEnv(r5, { "ModA", "ModB" })()
check("game has its own magazine (42.23): nothing added, record not replayed", #r5.A.items == 4 and #r5.C.items == 4)
if fails > 0 then os.exit(1) end
print("ALL OK")
