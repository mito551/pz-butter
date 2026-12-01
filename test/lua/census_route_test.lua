-- modopt-24 0.2: a nil answer from Census.route names its reason.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
dofile(root .. "/test/lua/stubs.lua")
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/HandlerCensus.lua")
local Census = PZButter.Census

local function handler(file, line)
    local fn = function() end
    Stubs.setSource(fn, file, line)
    return fn
end
local function why(suffix, event)
    local fn, reason = Census.routeByFile(event or "OnTick", suffix)
    assert(fn == nil, "expected nil for " .. suffix)
    return reason
end
local function has(s, part) assert(s and s:find(part, 1, true), tostring(s) .. " lacks " .. part) end

has(why("a.lua"), "census not finished")
local once, twice = handler("/mods/modA/once.lua", 1), handler("/mods/modA/twice.lua", 2)
Events.OnTick.Add(once)
Events.OnTick.Add(twice); Events.OnTick.Add(twice)
Events.OnTick.Add(handler("/mods/modA/dup.lua", 3)); Events.OnTick.Add(handler("/mods/modB/dup.lua", 4))
Events.OnTick.Add(handler("/elsewhere/orphan.lua", 5))
Census.finish()

has(why("a.lua", "OnPreUIDraw"), "no handler registered")
has(why("missing.lua"), "no load-phase match")
Events.OnTick.Add(handler("/mods/modA/late.lua", 6))
has(why("late.lua"), "1 added at run time")
has(why("dup.lua"), "more than one match")
has(why("twice.lua"), "registered 2 times")
has(why("orphan.lua"), "no owner for /elsewhere/orphan.lua")
local fn, reason = Census.routeByFile("OnTick", "once.lua")
assert(fn == once and reason == nil, "success has no reason")
print("census_route_test ok")
