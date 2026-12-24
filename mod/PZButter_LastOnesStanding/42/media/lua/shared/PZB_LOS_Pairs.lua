-- PZ Butter fix for Last Ones Standing: it calls pairs() iterators by hand (`it = pairs(t); it()`), which works in the
-- game's own Lua but not under LuaJIT (pz-luajit): "table expected, got no value". The affected functions get a pairs whose iterator needs no argument;
-- their bodies are not touched. This file covers LOS.walker: it runs after LOS_Core and before the server files
-- that build their walkers, and a closure takes the environment of the function that made it.
require "LastOnesStanding/LOS_Core"
local LOS = LastOnesStanding
if not (LOS and type(LOS.walker) == "function" and setfenv) then
    print("[PZButter_LastOnesStanding] iterator fix off (LOS.walker or setfenv not found)")
    return
end

local realPairs = pairs
-- The game's own iterator answers a call by hand and copies the keys as well; ours is Lua and only makes Records.sweep, the mod's
-- dearest part, dearer. So it is taken only where the call fails.
local works, first = pcall(function() local it = realPairs({ true }) return (it()) end)
if works and first == 1 then
    print("[PZButter_LastOnesStanding] iterator fix not needed")
    return
end
-- the keys are copied first: Kahlua has no next(), and a walk spans ticks while records come and go
local function selfPairs(t)
    local keys, n, i = {}, 0, 0
    for k in realPairs(t) do
        n = n + 1
        keys[n] = k
    end
    return function()
        while i < n do
            i = i + 1
            local k = keys[i]
            local v = t[k]
            if v ~= nil then return k, v end
        end
    end
end

LOS.pzbEnv = setmetatable({ pairs = selfPairs }, { __index = _G, __newindex = _G })
setfenv(LOS.walker, LOS.pzbEnv)
