--[[
    PZ Butter for WhoseKeyIsThis — WKT-10

    WKT.isKeyRing, WKT.isKeyItem and Hotwire.isPager answer only from the
    item's script (tag, item type, type name, class), so one getFullType
    call decides the answer for every item of that type. WKTL_Weight
    (companion mod) walks every carried item once a second and asks the
    first two; Hotwire asks the third about twice a second; with this
    memo each type is computed once per session instead.
]]

require "WKT_Shared"
require "WKT_Hotwire"

if WKT.pzbClassifyDone then return end

local origIsKeyRing = WKT.isKeyRing
local origIsKeyItem = WKT.isKeyItem
local Hotwire = WKT.Hotwire
local origIsPager = Hotwire and Hotwire.isPager

if type(origIsKeyRing) ~= "function" or type(origIsKeyItem) ~= "function"
        or type(origIsPager) ~= "function" then
    print("[PZButter_WhoseKeyIsThis] WKT-10 off (WKT_Shared.lua or WKT_Hotwire.lua changed)")
    return
end

WKT.pzbClassifyDone = true

local ringMemo, keyMemo, pagerMemo = {}, {}, {}

function WKT.isKeyRing(item)
    if item == nil then return origIsKeyRing(item) end
    local ft = item:getFullType()
    local r = ringMemo[ft]
    if r == nil then
        r = origIsKeyRing(item) == true
        ringMemo[ft] = r
    end
    return r
end

function WKT.isKeyItem(item)
    if item == nil then return origIsKeyItem(item) end
    local ft = item:getFullType()
    local r = keyMemo[ft]
    if r == nil then
        r = origIsKeyItem(item) == true
        keyMemo[ft] = r
    end
    return r
end

function Hotwire.isPager(item)
    if item == nil then return origIsPager(item) end
    local ft = item:getFullType()
    local r = pagerMemo[ft]
    if r == nil then
        r = origIsPager(item) == true
        pagerMemo[ft] = r
    end
    return r
end

print("[PZButter_WhoseKeyIsThis] WKT-10 on")
