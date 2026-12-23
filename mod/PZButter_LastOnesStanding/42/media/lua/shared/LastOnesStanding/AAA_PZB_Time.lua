-- Diagnostic (devLosTiming): the time of each part LastOnesStanding runs on a tick, printed every 10 s. Changes nothing it times.
if not (PZButter and PZButter.setting and PZButter.setting("devLosTiming")) then return end
require "LastOnesStanding/LOS_Core"
local LOS = LastOnesStanding
if not (LOS and LOS.onTick and LOS.onTickMP and LOS.ticks) then
    print("[PZButter_LastOnesStanding] tick timing off (LOS.onTick not found)")
    return
end

local sum, parts, last = {}, 0, getTimestampMs()
local function timed(register)
    return function(where, fn)
        parts = parts + 1
        -- whole milliseconds, summed over many calls: the parts that cost are the ones that add up
        return register(where, function(a)
            local t = getTimestampMs()
            fn(a)
            sum[where] = (sum[where] or 0) + getTimestampMs() - t
        end)
    end
end
LOS.onTick, LOS.onTickMP = timed(LOS.onTick), timed(LOS.onTickMP)

Events.OnTick.Add(function()
    local now = getTimestampMs()
    local span = now - last
    if span < 10000 then return end
    local list = {}
    for where, ms in pairs(sum) do list[#list + 1] = { where, ms } end
    table.sort(list, function(a, b) return a[2] > b[2] end)
    local out = {}
    for i = 1, math.min(#list, 12) do out[i] = string.format("%s %.2f", list[i][1], list[i][2] * 1000 / span) end
    print(string.format("[PZButter_LastOnesStanding] tick parts timed %d of %d, ms/s: %s", parts, (LOS.ticks()), table.concat(out, ", ")))
    sum, last = {}, now
end)
