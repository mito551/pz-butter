if not (PZButter and PZButter.smooth and PZButter.smooth.vfe) then return end
-- PZ Butter patch for Vanilla Firearms Expansion (modopt-24 3.8). The weapon-light handler asks VFEHasTag for
-- every inventory item on every player update, and each ask goes into Java. Script tags belong to the item's type,
-- so the answer is kept per type and tag.
require "VFE_WeaponScriptOverwrite_Shared"

if not PZButter.Fix.owns(_G, "VFEHasTag", "VFE_WeaponScriptOverwrite_Shared.lua") then return end
local stock = VFEHasTag
if type(stock) ~= "function" then
    print("[PZButter_VFE] tag cache off (VFEHasTag not found)")
    return
end

local cache = {}
local itemType, itemTypeCount = {}, 0
local lastFt, lastTags
if Events and Events.OnGameStart and Events.OnGameStart.Add then
    Events.OnGameStart.Add(function() itemType, itemTypeCount = {}, 0 end)
end

function VFEHasTag(item, name)
    if not item or name == nil then return stock(item, name) end
    local ft = itemType[item]
    if not ft then
        local getType = item.getFullType
        if type(getType) ~= "function" then return stock(item, name) end
        ft = getType(item)
        if not ft then return stock(item, name) end
        if itemTypeCount >= 512 then itemType, itemTypeCount = {}, 0 end
        itemType[item] = ft
        itemTypeCount = itemTypeCount + 1
    end
    local tags
    if ft == lastFt then
        tags = lastTags
    else
        tags = cache[ft]
        if not tags then
            tags = {}
            cache[ft] = tags
        end
        lastFt, lastTags = ft, tags
    end
    local answer = tags[name]
    if answer == nil then
        answer = stock(item, name)
        tags[name] = answer
    end
    return answer
end

print("[PZButter_VFE] tag cache on")
