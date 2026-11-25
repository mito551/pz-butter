dofile("test/lua/stubs.lua")
-- P5 (held): the memo around ViewpointInteract.harvest. A second harvest for the same object, square and epoch inside the TTL returns the first table and
-- sets actions/target back; a new object, a moved player, a bump or an expired TTL runs the original; results with `why` are never kept.
local now = 1000
getTimestampMs = function() return now end
local events = {}
Events = setmetatable({}, { __index = function(t, k) local e = { Add = function(fn) events[k] = fn end, Remove = function(fn) if events[k] == fn then events[k] = nil end end }; rawset(t, k, e); return e end })
local calls = 0
ViewpointInteract = { actions = {}, target = nil }
ViewpointInteract.harvest = function(player, object)
    calls = calls + 1
    if object.why then return { why = "no" } end
    ViewpointInteract.actions = { "a" .. calls }
    ViewpointInteract.target = { object = object }
    return { labels = { "x" }, id = calls }
end
local function player(x, noSquare) return { getPlayerNum = function() return 0 end, getSquare = function() if noSquare then return nil end return { getX = function() return x end, getY = function() return 0 end, getZ = function() return 0 end } end } end

dofile("mod/PZButter_Viewpoint/held/PZB_VP_InteractMemo.lua")
events.OnGameStart()
assert(events.OnTick, "a retry handler is on OnTick")
events.OnTick()
assert(events.OnTick == nil, "it removes itself once wrapped")

local p, o = player(5), {}
local r1 = ViewpointInteract.harvest(p, o)
assert(calls == 1 and r1.id == 1)
ViewpointInteract.actions, ViewpointInteract.target = nil, nil
local r2 = ViewpointInteract.harvest(p, o)
assert(calls == 1 and r2 == r1, "same object, square and time: the memo answers")
assert(ViewpointInteract.actions[1] == "a1" and ViewpointInteract.target.object == o, "the side effects are put back")
ViewpointInteract.harvest(p, {})
assert(calls == 2, "another object runs the original")
ViewpointInteract.harvest(p, o)
assert(calls == 3, "and replaced the entry")
ViewpointInteract.harvest(p, o)
assert(calls == 3)
ViewpointInteract.harvest(player(6), o)
assert(calls == 4, "the player moved to another square")
events.OnContainerUpdate()
ViewpointInteract.harvest(player(6), o)
assert(calls == 5, "an event bumped the epoch")
now = now + 1501
ViewpointInteract.harvest(player(6), o)
assert(calls == 6, "past the TTL")
local bad = { why = true }
ViewpointInteract.harvest(p, bad); ViewpointInteract.harvest(p, bad)
assert(calls == 8, "a result with `why` is not kept")
local calls0 = calls
ViewpointInteract.harvest(player(1, true), o); ViewpointInteract.harvest(player(1, true), o)
assert(calls == calls0 + 1, "a player with no square still memoises under one key")
Stubs.realPrint("ok")
