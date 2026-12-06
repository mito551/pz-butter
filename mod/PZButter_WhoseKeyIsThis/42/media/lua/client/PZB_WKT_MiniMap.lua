-- TODO: Variant rounds (V-013)
--[[
    PZ Butter for WhoseKeyIsThis — WKT-9

    WKT.renderMiniMapMarkers runs on every minimap prerender. It read
    isEnabled, a sandbox rule and a mod option before asking the one
    question that decides everything: is any key being tracked at all?
    WKT.getTracked is a pure table read, so the emptiness test moves to
    the front; with nothing tracked (the usual case) the original never
    runs. Anything else: the original, unchanged.
]]

require "WKT_MiniMap"

if WKT.pzbMiniMapDone then return end

local orig = WKT.renderMiniMapMarkers

if type(orig) ~= "function" or type(WKT.getTracked) ~= "function" then
    print("[PZButter_WhoseKeyIsThis] WKT-9 off (WKT_MiniMap.lua or WKT_Pointer.lua changed)")
    return
end

WKT.pzbMiniMapDone = true

function WKT.renderMiniMapMarkers(inner)
    if inner and inner.mapAPI then
        local t = WKT.getTracked(inner.playerNum)
        if not t or #t == 0 then return end
    end
    return orig(inner)
end

print("[PZButter_WhoseKeyIsThis] WKT-9 on")
