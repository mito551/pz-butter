--[[
    PZ Butter for WhoseKeyIsThis — WKT-12

    The carried set of keys, key rings and pagers changes only on inventory
    events, yet three Lua scans a second re-derived it from scratch: a full
    recursive walk per question (rings, pagers — keys were already memoised
    by WKT_Perf), each calling a Lua predicate per item. WKTPerf.jar answers
    all three from one native traversal (wktCarried); this file keeps that
    snapshot for 250 ms and invalidates it wherever the inventory can have
    moved: ISInventoryTransferAction:perform, WKT.refreshPointers and
    Hotwire.invalidate. Without the jar the originals run, unchanged.
    The isCarriedBy filter stays in Lua, as before.
]]

require "WKT_Shared"
require "WKT_Hotwire"
require "WKT_Pointer"
require "TimedActions/ISInventoryTransferAction"

if WKT.pzbCarriedDone then return end

local origRings = WKT.getPlayerKeyRings
local Hotwire = WKT.Hotwire
local origPagers = Hotwire and Hotwire.pagers
local origRefreshPointers = WKT.refreshPointers
local origInvalidate = Hotwire and Hotwire.invalidate
local origPerform = ISInventoryTransferAction and ISInventoryTransferAction.perform

if type(origRings) ~= "function" or type(origPagers) ~= "function"
        or type(origRefreshPointers) ~= "function"
        or type(origInvalidate) ~= "function"
        or type(origPerform) ~= "function" then
    print("[PZButter_WhoseKeyIsThis] WKT-12 off (WKT_Shared.lua, WKT_Hotwire.lua, WKT_Pointer.lua or ISInventoryTransferAction changed)")
    return
end

WKT.pzbCarriedDone = true

local TTL_MS = 250
local memo = {}   -- playerObj -> { at = ms, rings = list, pagers = list }

local function clearCarried() memo = {} end

local function snapshot(playerObj)
    local now = getTimestampMs()
    local m = memo[playerObj]
    if m and (now - m.at) < TTL_MS then return m end
    local inv = playerObj:getInventory()
    if not inv then return nil end
    local snap = nil
    if type(wktCarried) == "function" then
        local ok, t = pcall(wktCarried, inv)
        if ok and t ~= nil and t.rings ~= nil and t.pagers ~= nil then snap = t end
    end
    if snap == nil then return nil end   -- no jar, or it refused: the originals
    m = { at = now, rings = snap.rings, pagers = snap.pagers }
    memo[playerObj] = m
    return m
end

function WKT.getPlayerKeyRings(playerObj)
    if playerObj == nil then return origRings(playerObj) end
    local m = snapshot(playerObj)
    if m == nil then return origRings(playerObj) end
    local out = {}
    for i = 1, #m.rings do
        local item = m.rings[i]
        if item and WKT.isCarriedBy(playerObj, item) then out[#out + 1] = item end
    end
    return out
end

function Hotwire.pagers(playerObj)
    if playerObj == nil then return origPagers(playerObj) end
    local m = snapshot(playerObj)
    if m == nil then return origPagers(playerObj) end
    local out = {}
    for i = 1, #m.pagers do
        local item = m.pagers[i]
        if item and WKT.isCarriedBy(playerObj, item) then out[#out + 1] = item end
    end
    return out
end

function WKT.refreshPointers()
    clearCarried()
    return origRefreshPointers()
end

function Hotwire.invalidate()
    clearCarried()
    return origInvalidate()
end

function ISInventoryTransferAction:perform()
    clearCarried()
    return origPerform(self)
end

print("[PZButter_WhoseKeyIsThis] WKT-12 on")
