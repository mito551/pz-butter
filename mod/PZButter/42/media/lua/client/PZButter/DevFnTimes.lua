-- Dev: with Zomboid/Lua/PZButter_fntimes.txt, times the Lua functions it names, one a line, and prints them once a minute:
--   Fletcher.syncBow                          a global table's function
--   HorseMod/HorseManager!systems.1.update    a module's, by path
-- getTimestampMs is whole milliseconds: a call of d ms crosses a boundary with probability d, so the sum over a minute is right on
-- average. A function the target holds in a local is not reached. Without the file nothing is changed.
local ok, file = pcall(getFileReader, "PZButter_fntimes.txt", false)
if not (ok and file) then return end
local names = {}
while true do
    local line = file:readLine()
    if not line then break end
    line = line:gsub("%s", "")
    if line ~= "" and line:sub(1, 1) ~= "#" then names[#names + 1] = line end
end
file:close()

local total, count = {}, {}
local function wrap(name)
    local module, path = name:match("^(.-)!(.+)$")
    local at = _G
    if module then
        local got, value = pcall(require, module)
        at = got and value or nil
    end
    local keys = {}
    for key in (path or name):gmatch("[^.]+") do keys[#keys + 1] = tonumber(key) or key end
    for i = 1, #keys - 1 do at = type(at) == "table" and at[keys[i]] or nil end
    local last = keys[#keys]
    local fn = type(at) == "table" and at[last]
    if type(fn) ~= "function" then print("[PZButter] fnTimes: not found " .. name) return end
    total[name], count[name] = 0, 0
    at[last] = function(...)
        local t = getTimestampMs()
        local a, b, c, d = fn(...)
        total[name] = total[name] + getTimestampMs() - t
        count[name] = count[name] + 1
        return a, b, c, d
    end
end

local since
local function tick()
    local now = getTimestampMs()
    if not since then   -- the first tick: every patch has done its work at game start
        for _, name in ipairs(names) do wrap(name) end
        since = now
        print("[PZButter] fnTimes: on, " .. #names .. " names")
        return
    end
    if now - since < 60000 then return end
    since = now
    for _, name in ipairs(names) do
        if count[name] and count[name] > 0 then
            print(("[PZButter] fnTimes: %s %d ms, %d calls, %.1f us a call"):format(name, total[name], count[name], total[name] * 1000 / count[name]))
            total[name], count[name] = 0, 0
        end
    end
end
Events.OnTick.Add(tick)
