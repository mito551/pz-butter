-- PZ Butter speedup for Last Ones Standing (plan LOS-Z): Camps.readWoods reads every map's objects.lua line by line in Lua
-- on each world load (3.8 MB, ~41,000 lines for the base map; 4.1 s in the 12-16 profile). pzbLosZoneLines (PZ Butter's jar)
-- reads the stream in Java and hands back only the lines with type = "Forest" / "DeepForest" / "TownZone"; readWoods still
-- runs its own parse on each of them, so its lists and count are unchanged. Its body is not touched: it gets an environment
-- whose getGameFilesInput returns a reader over the kept lines. Without the jar's global the real stream is used.
if not PZButter then return end
require "LastOnesStanding/LOS_Core"
local LOS = LastOnesStanding
if not (LOS and type(LOS.handler) == "function" and setfenv) then
    print("[PZButter_LastOnesStanding] zone read off (LOS.handler or setfenv not found)")
    return
end

local function linesReader(lines)
    local i = 0
    return { readLine = function() i = i + 1 return lines[i] end }
end

local env = setmetatable({
    getGameFilesInput = function(file)
        local input = getGameFilesInput(file)
        local zoneLines = pzbLosZoneLines
        if input == nil or zoneLines == nil then return input end
        local lines = zoneLines(input)
        if lines == nil then return input end
        return linesReader(lines)
    end,
}, { __index = _G, __newindex = _G })

local realHandler = LOS.handler
LOS.handler = function(where, fn, ...)
    if where == "Camps.readWoods" and type(fn) == "function" then
        setfenv(fn, env)
        print("[PZButter_LastOnesStanding] zone read on")
    end
    return realHandler(where, fn, ...)
end
