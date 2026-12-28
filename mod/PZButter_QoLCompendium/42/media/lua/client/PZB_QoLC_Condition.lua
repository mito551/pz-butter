-- PZ Butter fix for QoL Compendium: QoLC-4b. QolcConditionFraction asks Java twice per item on every draw (hotbar slots and both
-- hands). A weapon's condition changes on a hit; a fill that is up to 8 UI frames late cannot be seen. The answer is
-- remembered for 8 calls per item.
require "qolc_weapon_condition"

if PZB_QoLC_ConditionDone then return end
PZB_QoLC_ConditionDone = true

local orig = QolcConditionFraction
if type(orig) ~= "function" then
    print("[PZButter_QoLCompendium] condition memo off (QolcConditionFraction not found)")
    return
end

local STRIDE, FLUSH = 8, 4000
local memoV, memoL = {}, {}
PZB_QoLC = PZB_QoLC or {}
PZB_QoLC.memo = memoV
local flushLeft = FLUSH

function QolcConditionFraction(Item)
    flushLeft = flushLeft - 1
    if flushLeft <= 0 then
        memoV, memoL = {}, {}
        PZB_QoLC.memo = memoV
        flushLeft = FLUSH
    end
    local left = memoL[Item]
    if left and left > 0 then
        memoL[Item] = left - 1
        return memoV[Item]
    end
    if not Item or not Item.getConditionMax then return orig(Item) end
    local v = orig(Item)
    memoV[Item] = v
    memoL[Item] = STRIDE - 1
    return v
end
print("[PZButter_QoLCompendium] condition memo on")
