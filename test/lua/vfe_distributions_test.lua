-- modopt-24 1.4: the cached removal gives the tables the game's own function gives, appends included.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local GAME = (os.getenv("PZ_GAME") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/common/ProjectZomboid"))
    .. "/media/lua/server/Items/SuburbsDistributions.lua"
local f = io.open(GAME)
if not f then print("vfe_distributions_test skipped (game not installed)") return end
local text = f:read("*a") f:close()
local body = assert(text:match("(\nfunction RemoveItemFromDistribution%(.-\nend)\r?\n"), "game function not found")

require = function() end
local realPrint = print
local function dump(t)
    if type(t) ~= "table" then return tostring(t) end
    local keys = {}
    for k in pairs(t) do keys[#keys + 1] = k end
    table.sort(keys, function(a, b) return tostring(a) < tostring(b) end)
    local out = {}
    for _, k in ipairs(keys) do out[#out + 1] = tostring(k) .. "=" .. dump(t[k]) end
    return "{" .. table.concat(out, ",") .. "}"
end

local NAMES = { "Pistol", "Shotgun", "RifleCase1", "Sling", "Keep", "Other" }
local function world(seed)
    math.randomseed(seed)
    local function list()
        local items = {}
        for _ = 1, math.random(0, 12) do
            items[#items + 1] = NAMES[math.random(#NAMES)]
            items[#items + 1] = math.random(1, 4)
        end
        if math.random(5) == 1 then items[#items + 1] = "Pistol" end   -- odd length
        return items
    end
    local function node(d)
        local t = { rolls = 2 }
        if math.random(3) > 1 then t.items = list() end
        if d < 3 then for i = 1, math.random(0, 3) do t["c" .. i] = node(d + 1) end end
        return t
    end
    return { a = node(1), b = node(1) }
end

-- the VFE shape: a round of removals, then appends that include removed names; sometimes twice on one table
local function drive(w)
    local round = { "Pistol", "Shotgun", "RifleCase1", "Sling", "Missing" }
    for _, target in ipairs({ w.a, w.b, w.b, w.a, w }) do
        for _, name in ipairs(round) do RemoveItemFromDistribution(target, name, nil, true) end
        target.items = target.items or {}
        table.insert(target.items, "RifleCase1") table.insert(target.items, 0.5)
        if target.c1 and target.c1.items then table.insert(target.c1.items, "Sling") table.insert(target.c1.items, 1) end
    end
    RemoveItemFromDistribution(w.a, "Keep", 2, true)   -- with a chance: passed through
end

for seed = 1, 200 do
    Events = nil
    assert(load(body))()
    local stock = RemoveItemFromDistribution
    local want = world(seed) drive(want)
    local restore
    Events = { OnPostDistributionMerge = { Add = function(fn) restore = fn end, Remove = function() end } }
    print = function() end
    PZButter = PZButter or {}; PZButter.smooth = { vfe = true }; PZButter.Fix = { owns = function(t, n) return type(t) == "table" and type(t[n]) == "function" end }; dofile(root .. "/mod/PZButter/42/media/lua/server/PZButter/Mods/VFE/PZB_VFE_Distributions.lua")
    print = realPrint
    assert(RemoveItemFromDistribution ~= stock, "swapped")
    local got = world(seed) drive(got)
    assert(dump(got) == dump(want), "seed " .. seed .. "\n" .. dump(got) .. "\n" .. dump(want))
    restore()
    assert(RemoveItemFromDistribution == stock, "restored after the merge")
end
print("vfe_distributions_test ok (200 worlds)")
