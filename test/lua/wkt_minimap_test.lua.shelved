local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/wkt_minimap_test.lua$", "")
if root == "" then root = "." end

dofile(root .. "/test/lua/stubs.lua")

local realRequire = require
function require(name)
    if name == "WKT_MiniMap" or name == "WKT_Pointer" or name == "WKT_Shared" then return end
    return realRequire(name)
end

-- target-shaped globals
WKT = {}
local calls, lastInner = 0, nil
WKT.renderMiniMapMarkers = function(inner)
    calls = calls + 1
    lastInner = inner
    return "orig"
end
WKT.getTracked = function(playerNum) return TrackedFor[playerNum] end
TrackedFor = {}

dofile(root .. "/mod/PZButter_WhoseKeyIsThis/42/media/lua/client/PZB_WKT_MiniMap.lua")

-- install-once
dofile(root .. "/mod/PZButter_WhoseKeyIsThis/42/media/lua/client/PZB_WKT_MiniMap.lua")
assert(calls == 0, "install-once guard failed")

local inner = { mapAPI = {}, playerNum = 0 }

-- nothing tracked, or no table at all: the original does not run
TrackedFor[0] = nil
assert(WKT.renderMiniMapMarkers(inner) == nil and calls == 0, "nil tracked must skip")
TrackedFor[0] = {}
assert(WKT.renderMiniMapMarkers(inner) == nil and calls == 0, "empty tracked must skip")

-- something tracked: the original runs with the same argument, result passes through
TrackedFor[0] = { { item = "key" } }
assert(WKT.renderMiniMapMarkers(inner) == "orig" and calls == 1 and lastInner == inner)

-- playerNum is honoured (other player's empty list skips too)
local inner1 = { mapAPI = {}, playerNum = 1 }
TrackedFor[1] = {}
assert(WKT.renderMiniMapMarkers(inner1) == nil and calls == 1, "other player's empty list skips")

-- without a mapAPI the original decides, exactly as before
local bare = { playerNum = 0 }
TrackedFor[0] = {}
assert(WKT.renderMiniMapMarkers(bare) == "orig" and calls == 2 and lastInner == bare,
    "no mapAPI must pass through")

-- inner nil: pass through as well
assert(WKT.renderMiniMapMarkers(nil) == "orig" and calls == 3)

assert(Stubs.prints[1] == "[PZButter_WhoseKeyIsThis] WKT-9 on",
    "install line missing: " .. tostring(Stubs.prints[1]))

Stubs.realPrint("wkt_minimap_test ok")
