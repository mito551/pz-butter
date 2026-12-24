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

function VFEHasTag(item, name)
    local getType = item and item.getFullType
    local ft = name ~= nil and type(getType) == "function" and getType(item)
    if not ft then return stock(item, name) end
    local tags = cache[ft]
    if not tags then
        tags = {}
        cache[ft] = tags
    end
    local answer = tags[name]
    if answer == nil then
        answer = stock(item, name)
        tags[name] = answer
    end
    return answer
end

print("[PZButter_VFE] tag cache on")
