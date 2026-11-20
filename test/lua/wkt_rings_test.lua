local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/wkt_rings_test.lua$", "")
if root == "" then root = "." end

dofile(root .. "/test/lua/stubs.lua")

-- the patch requires the target's files; in the test they are "already loaded"
local realRequire = require
function require(name)
    if name == "WKT_KeyRings" or name == "WKT_Shared" then return end
    return realRequire(name)
end

-- stubs for the three mod-data events the patch registers on
for _, name in ipairs({ "OnGameStart", "OnInitGlobalModData", "OnReceiveGlobalModData" }) do
    if not Events[name] then
        local cb = {}
        Events[name] = { Add = function(fn) cb[#cb + 1] = fn end, callbacks = cb }
    end
end
local function fire(name, arg)
    for _, fn in ipairs(Events[name].callbacks) do fn(arg) end
end

-- target-shaped globals: WKT, its two fields, and ModData
WKT = { Rings = {} }
local calls = 0
WKT.Rings.follow = function() calls = calls + 1; return "orig" end
local moddata = nil
WKT.getLostRings = function()          -- same shape as ringStore() or {}
    if ModData == nil then return {} end
    if moddata == nil then return {} end
    if moddata.rings == nil then moddata.rings = {} end
    return moddata.rings
end
ModData = { getOrCreate = function(name)
    assert(name == "WKT_LostRings", name)
    return moddata
end }

dofile(root .. "/mod/PZButter_WhoseKeyIsThis/42/media/lua/client/PZB_WKT_Rings.lua")

-- install-once
dofile(root .. "/mod/PZButter_WhoseKeyIsThis/42/media/lua/client/PZB_WKT_Rings.lua")
assert(calls == 0, "install-once guard failed")

-- before any event, the cache is empty: original path
assert(WKT.Rings.follow() == "orig" and calls == 1)
assert(#WKT.getLostRings() == 0)

-- empty store after OnGameStart: original not called
moddata = { rings = {} }
fire("OnGameStart")
WKT.Rings.follow()
assert(calls == 1, "empty store must not call the original")
assert(WKT.getLostRings() == moddata.rings, "must return the same table the original returns")

-- one ring on record: original called, its result passed through
moddata.rings["r1"] = { name = "ring" }
assert(WKT.Rings.follow() == "orig" and calls == 2)

-- MP: the whole mod-data table is replaced; OnReceiveGlobalModData must follow
local newStore = {}
moddata = { rings = newStore }
fire("OnReceiveGlobalModData", "WKT_LostRings")
assert(WKT.getLostRings() == newStore, "replaced store must be picked up")
WKT.Rings.follow()
assert(calls == 2, "new empty store must not call the original")
fire("OnReceiveGlobalModData", "SomeOtherMod")   -- other mod data: no refresh
assert(WKT.getLostRings() == newStore)
newStore["r2"] = {}
assert(WKT.Rings.follow() == "orig" and calls == 3)

-- ModData missing at refresh: both fall back to the original path
ModData = nil
fire("OnInitGlobalModData")
assert(WKT.getLostRings() ~= newStore, "no cache without ModData")
assert(#WKT.getLostRings() == 0)
WKT.Rings.follow()
assert(calls == 4, "missing ModData must call the original")

assert(Stubs.prints[1] == "[PZButter_WhoseKeyIsThis] WKT-8 on",
    "install line missing: " .. tostring(Stubs.prints[1]))

Stubs.realPrint("wkt_rings_test ok")
