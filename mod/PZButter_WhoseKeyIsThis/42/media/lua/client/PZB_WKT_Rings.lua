--[[
    PZ Butter for WhoseKeyIsThis — WKT-8

    WKT.Rings.follow runs every frame from the pointer tick. With no lost
    key ring on record it still read two sandbox options, built a stop
    closure and walked ModData through a pcall just to loop an empty
    table. This keeps a reference to the store table, refreshed on the
    mod-data events (in MP the table instance is replaced wholesale):
    empty store -> follow returns before calling the original, anything
    on record -> the original runs unchanged. WKT.getLostRings answers
    from the same reference; when the reference is missing (no event has
    fired yet, ModData absent) both fall back to the originals.
]]

require "WKT_KeyRings"

if WKT.pzbRingsDone then return end

local origFollow = WKT.Rings and WKT.Rings.follow
local origGetLostRings = WKT.getLostRings

if type(origFollow) ~= "function" or type(origGetLostRings) ~= "function" then
    print("[PZButter_WhoseKeyIsThis] WKT-8 off (WKT_KeyRings.lua or WKT_Shared.lua changed)")
    return
end

WKT.pzbRingsDone = true

local store = nil

local function refreshStore()
    store = nil
    if ModData == nil then return end
    local ok, data = pcall(function() return ModData.getOrCreate("WKT_LostRings") end)
    if ok and data ~= nil then
        if data.rings == nil then data.rings = {} end
        store = data.rings
    end
end

Events.OnGameStart.Add(refreshStore)
if Events.OnInitGlobalModData then Events.OnInitGlobalModData.Add(refreshStore) end
if Events.OnReceiveGlobalModData then
    Events.OnReceiveGlobalModData.Add(function(name)
        if name == "WKT_LostRings" then refreshStore() end
    end)
end

function WKT.getLostRings()
    if store ~= nil then return store end
    return origGetLostRings()
end

-- TODO: Variant rounds (V-013)
function WKT.Rings.follow()
    if store ~= nil then
        for _ in pairs(store) do return origFollow() end
        return  -- nothing on record: the original would only loop an empty table
    end
    return origFollow()
end

print("[PZButter_WhoseKeyIsThis] WKT-8 on")
