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
local NIL = {}   -- stored for an item that has no condition
PZB_QoLC = PZB_QoLC or {}
PZB_QoLC.memo = {}
local calls = 0

function QolcConditionFraction(Item)
    if not Item or not Item.getConditionMax then return orig(Item) end
    calls = calls + 1
    if calls >= FLUSH then PZB_QoLC.memo = {}; calls = 0 end   -- items that left the game are released
    local memo = PZB_QoLC.memo
    local m = memo[Item]
    if m and m.left > 0 then
        m.left = m.left - 1
        local v = m.v
        if v == NIL then return nil end
        return v
    end
    local v = orig(Item)
    local stored = v
    if v == nil then stored = NIL end
    if m then m.v, m.left = stored, STRIDE - 1 else memo[Item] = { v = stored, left = STRIDE - 1 } end
    return v
end
print("[PZButter_QoLCompendium] condition memo on")
