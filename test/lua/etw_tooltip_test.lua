dofile("test/lua/stubs.lua")
local F = "mod/PZButter_EvolvingTraitsWorld/42/media/lua/client/UI/PZB_ETW_Tooltip.lua"
package.loaded["UI/ETW_UIOverride"] = true -- in the game ETW's own wrapper is already installed here

local calls = 0
ISButton = { updateTooltip = function() calls = calls + 1 end }
dofile(F)
assert(#Stubs.prints == 1 and Stubs.prints[1]:find("ETW%-1", 1, false) and Stubs.prints[1]:find("on", 1, true), "install line")

local function call(tooltip, tooltipUI)
    local before = calls
    ISButton.updateTooltip({ tooltip = tooltip, tooltipUI = tooltipUI })
    return calls - before
end
assert(call(nil, nil) == 0, "no tooltip, no tooltipUI: skipped")
assert(call("hello", nil) == 1, "tooltip set: inner called")
assert(call(nil, {}) == 1, "tooltipUI set (tooltip just cleared, must hide): inner called")
assert(call(false, nil) == 0, "tooltip false treated as nil: skipped")

dofile(F) -- install once: the guard must make the second load a no-op
assert(#Stubs.prints == 1, "second load stays silent")
assert(call("hello", nil) == 1, "still one wrapper")
Stubs.realPrint("ok")
