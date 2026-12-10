local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/wkt_classify_test.lua$", "")
if root == "" then root = "." end

dofile(root .. "/test/lua/stubs.lua")

local realRequire = require
function require(name)
    -- the target's files are loaded by hand from the Workshop path below
    return nil
end

-- globals the target's originals read
instanceof = function(obj, cls) return obj.__class == cls end
ItemTag = { KEY_RING = "KEY_RING" }
ItemType = { KEY_RING = "KEY_RING" }
ISHotwireVehicle = { complete = function(self) end }   -- wrapped at WKT_Hotwire load
local WORKSHOP = os.getenv("PZ_WORKSHOP")
    or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600")
local WKTDIR = WORKSHOP .. "/3784348098/mods/WhoseKeyIsThis/42/media/lua"
dofile(WKTDIR .. "/shared/WKT_Shared.lua")
dofile(WKTDIR .. "/client/WKT_Hotwire.lua")

-- capture the unpatched answers, then count calls through wrappers
local realRing, realKey, realPager =
    WKT.isKeyRing, WKT.isKeyItem, WKT.Hotwire.isPager
local ringCalls, keyCalls, pagerCalls = 0, 0, 0
WKT.isKeyRing = function(item) ringCalls = ringCalls + 1; return realRing(item) end
WKT.isKeyItem = function(item) keyCalls = keyCalls + 1; return realKey(item) end
WKT.Hotwire.isPager = function(item) pagerCalls = pagerCalls + 1; return realPager(item) end

local function item(fullType, over)
    local t = { getFullType = function(self) return fullType end }
    for k, v in pairs(over or {}) do t[k] = v end
    if t.getType == nil then t.getType = function(self) return "Plain" end end
    if t.hasTag == nil then t.hasTag = function(self, tag) return false end end
    if t.isItemType == nil then t.isItemType = function(self, it) return false end end
    return t
end

local items = {
    taggedRing = item("Base.KeyringLeather",
        { hasTag = function(self, tag) return tag == "KEY_RING" end,
          getType = function(self) return "KeyringLeather" end }),
    typedRing = item("Mod.SomeRing",
        { isItemType = function(self, it) return it == "KEY_RING" end,
          getType = function(self) return "SomeRing" end }),
    namedRing = item("Base.Antique",
        { getType = function(self) return "AntiqueKeyring" end }),
    plainKey = item("Base.Key", { __class = "Key", getType = function(self) return "Key" end }),
    pager = item("Base.Pager", { getType = function(self) return "Pager" end }),
    plain = item("Base.Apple"),
}

dofile(root .. "/mod/PZButter_WhoseKeyIsThis/42/media/lua/client/PZB_WKT_Classify.lua")

-- install-once
dofile(root .. "/mod/PZButter_WhoseKeyIsThis/42/media/lua/client/PZB_WKT_Classify.lua")
assert(ringCalls + keyCalls + pagerCalls == 0, "install-once guard failed")

-- (1) same type twice: one call of the expensive original per classifier
-- (3) the answer equals the unpatched function's answer
for _, name in ipairs({ "taggedRing", "typedRing", "namedRing" }) do
    local it = items[name]
    local want = realRing(it)
    local first = WKT.isKeyRing(it)
    assert(first == want, name)
    assert(WKT.isKeyRing(it) == want, name)
end
assert(ringCalls == 3, "one original call per ring type: " .. ringCalls)
for _, name in ipairs({ "plain", "pager", "taggedRing" }) do
    local want = realRing(items[name])
    assert(WKT.isKeyRing(items[name]) == want, name)
end
assert(ringCalls == 5, "a new type calls the original again: " .. ringCalls)

-- same instance of the same type: still one call; second instance of a seen type: none
assert(WKT.isKeyRing(items.plainKey) == realRing(items.plainKey))
assert(ringCalls == 6)
local twin = item("Base.Key", { __class = "Key" })
assert(WKT.isKeyRing(twin) == realRing(twin))
assert(ringCalls == 6, "twin of a seen type must not call the original")

-- (2) changed input gives a second call; keys and pagers classify likewise
assert(WKT.isKeyItem(items.plainKey) == true and WKT.isKeyItem(items.plainKey))
assert(keyCalls == 1, "one original call for the key type")
assert(WKT.isKeyItem(items.taggedRing) == realKey(items.taggedRing))
assert(keyCalls == 2)
assert(WKT.Hotwire.isPager(items.pager) == true and WKT.Hotwire.isPager(items.pager))
assert(pagerCalls == 1)
assert(WKT.Hotwire.isPager(items.plain) == realPager(items.plain))
assert(pagerCalls == 2)

-- nil passes through to the originals, exactly as before
assert(WKT.isKeyRing(nil) == false and WKT.isKeyItem(nil) == false
    and WKT.Hotwire.isPager(nil) == false)

assert(Stubs.prints[1] == "[PZButter_WhoseKeyIsThis] WKT-10 on",
    "install line missing: " .. tostring(Stubs.prints[1]))

Stubs.realPrint("wkt_classify_test ok")
