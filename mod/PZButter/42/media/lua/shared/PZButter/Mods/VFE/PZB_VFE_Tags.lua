if not (PZButter and PZButter.smooth and PZButter.smooth.vfe) then return end
-- PZ Butter patch for Vanilla Firearms Expansion (modopt-24 3.8). The weapon-light handler asks VFEHasTag for
-- every inventory item on every player update, and each ask goes into Java. An item's script tags do not change,
-- so the answer is kept per item and tag. The cache is bounded and emptied when full.
require "VFE_WeaponScriptOverwrite_Shared"

if not PZButter.Fix.owns(_G, "VFEHasTag", "VFE_WeaponScriptOverwrite_Shared.lua") then return end
local stock = VFEHasTag
if type(stock) ~= "function" then
    print("[PZButter_VFE] tag cache off (VFEHasTag not found)")
    return
end

local LIMIT = 2048
local cache, size = {}, 0
local typeCache = {}

function VFEHasTag(item, name)
    if not item or name == nil then return stock(item, name) end
    -- Real InventoryItems: script tags are constant per fullType (eliminates 2048-entry wipe thrashing).
    local getFT = item.getFullType
    if type(getFT) == "function" then
        local ft = getFT(item)
        if ft ~= nil then
            local tags = typeCache[ft]
            if tags then
                local answer = tags[name]
                if answer ~= nil then return answer end
            else
                tags = {}
                typeCache[ft] = tags
            end
            local answer = stock(item, name)
            tags[name] = answer
            return answer
        end
    end
    local tags = cache[item]
    if tags then
        local answer = tags[name]
        if answer ~= nil then return answer end
    end
    local answer = stock(item, name)
    if size >= LIMIT then cache, size, tags = {}, 0, nil end
    if not tags then
        tags = {}
        cache[item] = tags
        size = size + 1
    end
    tags[name] = answer
    return answer
end

print("[PZButter_VFE] tag cache on")
