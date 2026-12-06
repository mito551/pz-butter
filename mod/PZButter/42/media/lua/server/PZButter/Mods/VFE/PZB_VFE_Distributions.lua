if not (PZButter and PZButter.smooth and PZButter.smooth.vfe) then return end
-- PZ Butter patch for Vanilla Firearms Expansion (modopt-24 1.4). VFE removes 34 vanilla items from each of its
-- target tables with 34 calls of the game's RemoveItemFromDistribution, and each call walks the whole table again.
-- Here the first call for a table notes its item lists and the names in each; every call then runs the game's own
-- function, at once and non-recursive, only on the lists that hold the name. Until the distribution merge ends.
require "Items/SuburbsDistributions"

if not PZButter.Fix.owns(_G, "RemoveItemFromDistribution", "Items/SuburbsDistributions.lua") then return end
local stock = RemoveItemFromDistribution
if type(stock) ~= "function" or not (Events and Events.OnPostDistributionMerge) then
    print("[PZButter_VFE] distribution removal off (game function not found)")
    return
end

local cached   -- { dist = table, used = { name -> true }, lists = { { items = t, names = set, n = length } } }

local function note(items)
    local names = {}
    for i = 1, #items do
        if type(items[i]) == "string" then names[items[i]] = true end
    end
    return { items = items, names = names, n = #items }
end

local function collect(t, lists)
    for k, v in pairs(t) do
        if type(v) == "table" then
            if k == "items" then lists[#lists + 1] = note(v)
            else collect(v, lists) end
        end
    end
end

local one = {}   -- the one-list table handed to the game's function

local function fast(dist, item, chance, recursive)
    if chance ~= nil or recursive == false or type(dist) ~= "table" then
        cached = nil
        return stock(dist, item, chance, recursive)
    end
    -- a name asked twice means a new round on this table: its lists may have gained entries and tables since
    if not cached or cached.dist ~= dist or cached.used[item] then
        local lists = {}
        collect(dist, lists)
        cached = { dist = dist, used = {}, lists = lists }
    end
    cached.used[item] = true
    local lists = cached.lists
    for i = 1, #lists do
        local list = lists[i]
        local items = list.items
        if #items > list.n then   -- appended to since it was noted
            list = note(items)
            lists[i] = list
        end
        if list.names[item] then
            one.items = items
            stock(one, item, nil, false)
            list.n = #items
        end
    end
    one.items = nil
end

RemoveItemFromDistribution = fast

local function restore()
    cached = nil
    if RemoveItemFromDistribution == fast then RemoveItemFromDistribution = stock end
    Events.OnPostDistributionMerge.Remove(restore)
end
Events.OnPostDistributionMerge.Add(restore)

print("[PZButter_VFE] distribution removal on (one walk per table)")
