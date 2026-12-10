-- PZ Butter patch for Enhanced Weapons 3.1 (modopt-24 1.1, 3.4). Two swaps, each checked against the target's own
-- function at install and left alone on any difference.
require "EnhancedWeapons/Retired"
require "EnhancedWeapons/ARPlatform"

local EW = EnhancedWeapons
local R, AR = EW and EW.Retired, EW and EW.AR
local function say(text) print("[PZButter_EnhancedWeapons] " .. text) end
if not R or R.pzbDone then return end
R.pzbDone = true

local function same(a, b)
    if type(a) ~= "table" or type(b) ~= "table" then return a == b end
    for k, v in pairs(a) do if not same(v, b[k]) then return false end end
    for k in pairs(b) do if a[k] == nil then return false end end
    return true
end

-- 1.1: the retired-item purge. Stock asks R.isRetired (two calls) per string and shifts the list on each removal.
local function installPurge()
    if type(R.purge) ~= "function" or type(R.set) ~= "function" or type(R.items) ~= "function" then
        return say("purge off (target functions not found)")
    end
    local stock = R.purge

    local function walk(t, seen, set)
        if type(t) ~= "table" or seen[t] then return 0 end
        seen[t] = true
        local removed = 0
        local n = #t
        if n > 0 then
            local pairsList = type(t[1]) == "string" and type(t[2]) == "number"
            local r, w = 1, 1
            while r <= n do
                local v = t[r]
                local isString = type(v) == "string"
                if isString and set[v] == true then
                    r = r + 1
                    if pairsList and r <= n and type(t[r]) == "number" then r = r + 1 end
                    removed = removed + 1
                else
                    if w ~= r then t[w] = v end
                    r, w = r + 1, w + 1
                    if pairsList and isString and r <= n then
                        if w ~= r then t[w] = t[r] end
                        r, w = r + 1, w + 1
                    end
                end
            end
            for i = n, w, -1 do t[i] = nil end
        end
        for _, v in pairs(t) do
            if type(v) == "table" then removed = removed + walk(v, seen, set) end
        end
        return removed
    end

    -- 1.1(b): the game's own passes (OnPostDistributionMerge, OnInitWorld, OnServerStarted, boot) all walk the same seven
    -- roots with one shared `seen`. After a root was purged once, a later pass skips it while its sentinel (top-level key
    -- count, and the entry count of its `list` table) is unchanged. A mod that adds loot to a root adds a key or a list
    -- entry there, which changes the sentinel and gives the root a fresh walk. Calls without `seen` always walk.
    local stamp = setmetatable({}, { __mode = "k" })
    local function sentinel(t)
        local n, m = 0, 0
        for _ in pairs(t) do n = n + 1 end
        local list = t.list
        if type(list) == "table" then for _ in pairs(list) do m = m + 1 end end
        return n * 1000003 + m
    end
    local function fast(t, seen)
        if seen == nil or type(t) ~= "table" then return walk(t, seen or {}, R.set()) end
        local before = sentinel(t)
        if stamp[t] == before and not seen[t] then
            seen[t] = true
            return 0
        end
        local removed = walk(t, seen, R.set())
        stamp[t] = sentinel(t)
        return removed
    end

    -- both list shapes, runs of retired entries, a retired name without a weight, junk lists, a table reached twice
    local function sample()
        local old = R.items()[1]
        local bare = old:gsub("^Base%.", "")
        local shared = { items = { old, 1, "Keep", 2, bare, 3, bare, 4 } }
        return {
            a = { items = { "Keep", 1, old, 2, old, 3, "Keep2", 4 }, junk = { items = { old, 1 } }, rolls = 2 },
            b = { "Keep", old, bare, "Keep2", old },
            c = shared, d = { again = shared },
            e = { items = { "Keep", 1, old } },
            f = { items = { old, "Keep", 1 } },
        }
    end
    local ok, equal = pcall(function()
        local a, b = sample(), sample()
        local na, nb = stock(a), fast(b)
        return na == nb and na > 0 and same(a, b)
    end)
    if not (ok and equal) then return say("purge off (check differs from the target: " .. tostring(equal) .. ")") end
    R.purge = fast
    say("purge on (one pass per list, a root unchanged since its last purge is skipped)")
end

-- 3.4: AR.full builds a string per call; item types are a small fixed set of strings.
local function installNames()
    if not (AR and type(AR.full) == "function" and type(AR.LOWERS) == "table"
            and type(AR.lower) == "function" and type(AR.isLower) == "function") then
        return say("item names off (target functions not found)")
    end
    local stockFull, stockLower = AR.full, AR.lower
    local memo = {}
    local function full(t)
        if type(t) ~= "string" then return stockFull(t) end
        local out = memo[t]
        if out == nil then
            out = stockFull(t)
            memo[t] = out
        end
        return out
    end
    local function lower(itemType)
        local key = full(itemType)
        if key == nil then return nil end
        return AR.LOWERS[key]
    end
    local ok, equal = pcall(function()
        local names = { "NoSuchItem", "Base.NoSuchItem" }
        for key in pairs(AR.LOWERS) do
            names[#names + 1] = key
            names[#names + 1] = (key:gsub("^Base%.", ""))
        end
        for _, name in ipairs(names) do
            if full(name) ~= stockFull(name) or lower(name) ~= stockLower(name) then
                return false
            end
        end
        return full(nil) == stockFull(nil)
    end)
    if not (ok and equal) then return say("item names off (check differs from the target: " .. tostring(equal) .. ")") end
    AR.full = full
    AR.lower = lower
    AR.isLower = function(itemType) return lower(itemType) ~= nil end
    say("item names on")
end

installPurge()
installNames()
