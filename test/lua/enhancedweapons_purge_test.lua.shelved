-- modopt-24 1.1 + 3.4: the swaps give what the target's own functions give, on generated tables.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local TARGET = (os.getenv("PZ_WORKSHOP") or "/home/mitori/.steam/steam/steamapps/workshop/content/108600")
    .. "/3794558167/mods/EnhancedWeapons/common/media/lua/shared/EnhancedWeapons/"
if not io.open(TARGET .. "Retired.lua") then print("enhancedweapons_purge_test skipped (target not installed)") return end
require = function() end
local realPrint = print

local function body(file, from, to)
    local text = io.open(TARGET .. file):read("*a"):gsub("\r", "")
    local a = assert(text:find(from, 1, true), "not found: " .. from)
    local _, b = text:find(to, a)
    return text:sub(a, assert(b))
end

-- the target's own purge, over a small retired set
EnhancedWeapons = { Retired = {}, AR = {} }
local R, AR = EnhancedWeapons.Retired, EnhancedWeapons.AR
local SET = { ["Base.Old"] = true, Old = true, ["Base.Gone"] = true, Gone = true }
function R.set() return SET end
function R.items() return { "Base.Old", "Base.Gone" } end
local env = setmetatable({ R = R, AR = AR }, { __index = _G })
assert(load(body("Retired.lua", "function R.isRetired", "\nend\n"), "isRetired", "t", env))()
assert(load(body("Retired.lua", "function R.purge", "\nend\n"), "purge", "t", env))()
AR.LOWERS = { ["Base.Pistol"] = {}, ["Base.Shotgun"] = {} }
for _, name in ipairs({ "full", "lower", "isLower" }) do
    assert(load(body("ARPlatform.lua", "function AR." .. name .. "(", "\nend\n"), name, "t", env))()
end
local stockPurge, stockFull, stockLower = R.purge, AR.full, AR.lower

print = function() end
dofile(root .. "/mod/PZButter_EnhancedWeapons/42/media/lua/shared/PZB_EnhancedWeapons.lua")
print = realPrint
local fast = R.purge
assert(fast ~= stockPurge, "purge swapped (install check passed)")
assert(AR.full ~= stockFull, "names swapped")

local function dump(t)
    if type(t) ~= "table" then return tostring(t) end
    local keys = {}
    for k in pairs(t) do keys[#keys + 1] = k end
    table.sort(keys, function(a, b) return tostring(a) < tostring(b) end)
    local out = {}
    for _, k in ipairs(keys) do out[#out + 1] = tostring(k) .. "=" .. dump(t[k]) end
    return "{" .. table.concat(out, ",") .. "}"
end
local NAMES = { "Old", "Base.Old", "Gone", "Keep", "Base.Keep" }
local function world(seed)
    math.randomseed(seed)
    local function node(d)
        local t = {}
        local kind = math.random(3)
        local list = {}
        for _ = 1, math.random(0, 10) do
            list[#list + 1] = NAMES[math.random(#NAMES)]
            if kind == 1 or (kind == 3 and math.random(2) == 1) then list[#list + 1] = math.random(1, 9) end
        end
        if kind == 2 then t = list else t.items = list end
        if d < 3 then for i = 1, math.random(0, 3) do t["c" .. i] = node(d + 1) end end
        return t
    end
    local shared = node(2)
    return { x = node(1), y = shared, z = { shared } }
end
for seed = 1, 500 do
    local a, b = world(seed), world(seed)
    R.purge = stockPurge
    local na = stockPurge(a)
    R.purge = fast
    local nb = fast(b)
    assert(na == nb and dump(a) == dump(b), "seed " .. seed .. ": " .. na .. " " .. nb .. "\n" .. dump(a) .. "\n" .. dump(b))
end
-- 1.1(b): a root purged once is skipped by a later pass while its sentinel (top-level keys, entries of `list`) is unchanged
do
    local root = { list = { a = { items = { "Old", 1, "Keep", 2 } } }, other = { items = { "Gone", 1 } } }
    assert(fast(root, {}) == 2 and #root.list.a.items == 2, "first pass purges")
    root.list.a.items[#root.list.a.items + 1] = "Old"   -- nested edit: the sentinel does not see it (accepted, see the code comment)
    root.list.a.items[#root.list.a.items + 1] = 3
    assert(fast(root, {}) == 0 and #root.list.a.items == 4, "unchanged sentinel: skipped")
    root.later = { items = { "Old", 1 } }                -- a mod adds a root key: fresh walk
    assert(fast(root, {}) == 2 and #root.later.items == 0 and #root.list.a.items == 2, "new key: purged again")
    assert(fast(root, {}) == 0, "and skipped again")
    root.list.b = { items = { "Gone", 1 } }              -- an entry added to `list`: fresh walk
    assert(fast(root, {}) == 1 and #root.list.b.items == 0, "new list entry: purged again")
    local seen = {}
    assert(fast(root, seen) == 0 and seen[root] == true, "a skipped root is still marked seen")
    assert(fast(root) == 0, "no seen table: always walks (nothing left to purge)")
    root.list.c = { items = { "Old", 1 } }
    assert(fast({ list = { x = root.list.c } }) == 1, "no seen table: walks even for a stamped shape")
end
for _, name in ipairs({ "Pistol", "Base.Pistol", "Shotgun", "Nothing", "Mod.Thing" }) do
    assert(AR.full(name) == stockFull(name) and AR.lower(name) == stockLower(name))
    assert(AR.isLower(name) == (stockLower(name) ~= nil))
end
assert(AR.full(nil) == nil and AR.full(12) == "Base.12")
print("enhancedweapons_purge_test ok (500 worlds, sentinel skip)")
