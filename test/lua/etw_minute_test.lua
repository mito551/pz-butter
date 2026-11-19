-- ETW-3: the three overridden minute files route Events.EveryOneMinute through the ETW_PerfTick
-- minute lane. With the Java globals present the registrations go to Java and Events is untouched;
-- firing a captured handler runs the target's own minute logic.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/etw_minute_test.lua$", "")
if root == "" then root = "." end
local base = root .. "/mod/PZButter_EvolvingTraitsWorld/42/media/lua/"

local any = {}
setmetatable(any, {__index = function() return any end, __call = function() return any end})

local minuteRouted, minuteRemoved = {}, {}
etwPerfMinuteRegister = function(fn) minuteRouted[#minuteRouted + 1] = fn end
etwPerfMinuteUnregister = function(fn) for i = #minuteRouted, 1, -1 do if minuteRouted[i] == fn then table.remove(minuteRouted, i) end end end
etwPerfTickRegister, etwPerfTickUnregister = function() end, function() end

local added = {}
Events = {}
setmetatable(Events, {__index = function(t, name)
    local cbs = {}
    t[name] = { Add = function(fn) cbs[#cbs + 1] = fn; added[#added + 1] = name end,
                Remove = function(fn) for i = #cbs, 1, -1 do if cbs[i] == fn then table.remove(cbs, i) end end end }
    return t[name]
end})

local GameMode = { SP = 0, MP_CLIENT = 1, MP_SERVER = 2 }
package.loaded.ETW_CommonFunctions = {
    GameMode = GameMode, gameMode = function() return GameMode.SP end, gameModeSafeguard = function() return true end,
    log = function() end, getETWModData = function() return any end,
    playersList = function() return { size = function() return 0 end, get = function() return any end } end,
}
package.loaded.ETW_Registry = { traits = any }
package.loaded.ETW_CombinedTraitFunctions = any
package.loaded.ETW_CommonServerFunctions = any
SandboxVars = any
Commands = {}
getPlayer = function() return any end
newrandom = function() return any end
setmetatable(_G, {__index = function() return any end}) -- absorb every other engine global at load time
local processItemsSeen = false
getCell = function() return { getProcessItems = function() processItemsSeen = true; return { size = function() return 0 end } end } end
package.loaded.ETW_PerfTick = dofile(base .. "shared/ETW_PerfTick.lua")

local gourmand = dofile(base .. "shared/TraitSpecific/ETW_Gourmand.lua")
assert(type(gourmand) == "table", "the override still returns ETW_Gourmand")
dofile(base .. "shared/TraitsLogic/ETW_ItemTraits.lua")

-- every minute registration of both files went to the lane, none to Events
assert(#minuteRouted == 2, "expected gourmand+itemtraits handlers in the lane, got " .. #minuteRouted)
for _, name in ipairs(added) do
    assert(name ~= "EveryOneMinute", "EveryOneMinute still receives " .. name .. " with the jar loaded")
end

-- the routed fns are the files' own minute bodies
processItemsSeen = false
etwGourmandCandidates = function(cell) return cell:getProcessItems() end -- jar present: the filtered list
minuteRouted[1]() -- gourmand's everyOneMinute: SP -> local player -> (empty) process items
assert(processItemsSeen, "the routed gourmand handler walks the process items")

print("etw_minute_test: ok")
