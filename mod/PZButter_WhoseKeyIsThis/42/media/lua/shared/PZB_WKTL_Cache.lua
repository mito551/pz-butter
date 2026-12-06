if not getActivatedMods():contains("WhoseKeyIsThisLightKeys") then return end
-- PZ Butter patch for Whose Key Is This? [Light Keys] (modopt-24 1.6). WKTL.apply classifies every item script on
-- each run. The target's function still does all of the classifying and writing; here it is only handed a shorter
-- list. First run: every item through recording stand-ins, and the names it wrote to are saved. Later runs with the
-- same game version, mod list, item count and set of kinds: only those items.
require "WKTL_Weight"

if not (WKTL and type(WKTL.apply) == "function") then
    print("[PZButter_WhoseKeyIsThisLightKeys] item cache off (WKTL.apply not found)")
    return
end
if WKTL.pzbDone then return end
WKTL.pzbDone = true

local FILE = "PZButter_WhoseKeyIsThisLightKeys.txt"
local apply = WKTL.apply

local function cacheKey(values, count)
    local mods, parts = getActivatedMods(), {}
    for i = 0, mods:size() - 1 do parts[#parts + 1] = tostring(mods:get(i)) end
    local kinds = {}
    for _, kind in ipairs({ "key", "ring", "wallet" }) do
        if values[kind] ~= nil then kinds[#kinds + 1] = kind end
    end
    return tostring(getCore():getVersionNumber()) .. "|" .. count .. "|" .. table.concat(kinds, ",") .. "|" .. table.concat(parts, ";")
end

local function read(key)
    local reader = getFileReader(FILE, false)
    if not reader then return nil end
    local names, first = {}, reader:readLine()
    if first == key then
        local line = reader:readLine()
        while line ~= nil do
            names[#names + 1] = line
            line = reader:readLine()
        end
    end
    reader:close()
    if first ~= key or names[#names] ~= "end" then return nil end   -- "end": the file was written whole
    names[#names] = nil
    return names
end

local function write(key, names)
    local writer = getFileWriter(FILE, true, false)
    if not writer then return end
    writer:write(key .. "\n")
    for i = 1, #names do writer:write(names[i] .. "\n") end
    writer:write("end\n")
    writer:close()
end

local function listOf(items)
    return {
        size = function() return #items end,
        get = function(_, i) return items[i + 1] end,
    }
end

-- stands in for one item script: the three methods the target uses, with DoParam noted
local function recorder(item, names)
    if item == nil then return nil end
    return {
        getFullName = function() return item:getFullName() end,
        getItemType = function() return item:getItemType() end,
        DoParam = function(_, line)
            item:DoParam(line)
            names[#names + 1] = item:getFullName()
        end,
    }
end

local function runOn(list, values)
    local stockAll = getAllItems
    getAllItems = function() return list end
    local ok, done = pcall(apply, values)
    getAllItems = stockAll
    if not ok then error(done, 0) end
    return done
end

function WKTL.apply(values)
    if values == nil then return apply(values) end
    local ok, all, key, names = pcall(function()
        local list = getAllItems()
        local k = cacheKey(values, list:size())
        return list, k, read(k)
    end)
    if not ok then return apply(values) end

    if names then
        local items, manager = {}, getScriptManager()
        for i = 1, #names do
            local item = manager:getItem(names[i])
            if item == nil then
                items = nil
                break
            end
            items[i] = item
        end
        if items then return runOn(listOf(items), values) end
    end

    local written = {}
    local done = runOn({
        size = function() return all:size() end,
        get = function(_, i) return recorder(all:get(i), written) end,
    }, values)
    -- a run that wrote nothing (scripts not loaded yet) is not worth remembering
    if done and done > 0 and #written == done then pcall(write, key, written) end
    return done
end

print("[PZButter_WhoseKeyIsThisLightKeys] item cache on")
