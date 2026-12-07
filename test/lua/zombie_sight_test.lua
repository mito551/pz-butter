-- Plan 40 Task 3: ZombieSight.lua takes the Zombie Visibility Fix mod's handlers off after it has added them.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/zombie_sight_test.lua$", "")
if root == "" then root = "." end

dofile(root .. "/test/lua/stubs.lua")   -- print capture into Stubs.prints

local FILE = root .. "/mod/PZButter/42/media/lua/client/PZButter/ZombieSight.lua"

local function event()
    local list = {}
    return {
        list = list,
        Add = function(f) list[#list + 1] = f end,
        Remove = function(f) for i = #list, 1, -1 do if list[i] == f then table.remove(list, i) end end end,
    }
end

local function run(zvf)
    Events = { OnGameStart = event(), OnTick = event(), OnZombieUpdate = event() }
    ZombieVisibilityFix = zvf
    dofile(FILE)
    if zvf then for name, f in pairs(zvf.events) do Events[name].Add(f) end end
    for _, f in ipairs({ unpack(Events.OnGameStart.list) }) do f() end
    for _, f in ipairs({ unpack(Events.OnTick.list) }) do f() end
end

local function has(ev, f)
    for _, g in ipairs(Events[ev].list) do if g == f then return true end end
    return false
end

local zom, tick, start = function() end, function() end, function() end
run({ events = { OnZombieUpdate = zom, OnTick = tick, OnGameStart = start } })
assert(not has("OnZombieUpdate", zom), "zombie handler stays")
assert(not has("OnTick", tick), "tick handler stays")
assert(has("OnGameStart", start), "start handler removed")
assert(#Events.OnTick.list == 0, "the one-shot stays")

run(nil)
assert(#Events.OnTick.list == 0, "without the mod: the one-shot stays")
