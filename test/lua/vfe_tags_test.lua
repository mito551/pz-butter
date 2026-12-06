-- modopt-24 3.8: one ask per item and tag, stock answers, bounded.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
require = function() end
local asks = 0
function VFEHasTag(item, name) if not item then return false end asks = asks + 1 return item.tags[name] == true end
local realPrint = print
print = function() end
PZButter = PZButter or {}; PZButter.smooth = { vfe = true }; PZButter.Fix = { owns = function(t, n) return type(t) == "table" and type(t[n]) == "function" end }; dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/Mods/VFE/PZB_VFE_Tags.lua")
print = realPrint
local light, plain = { tags = { WeaponLight = true } }, { tags = {} }
for _ = 1, 3 do
    assert(VFEHasTag(light, "WeaponLight") == true and VFEHasTag(plain, "WeaponLight") == false)
end
assert(asks == 2, "one ask each, got " .. asks)
assert(VFEHasTag(light, "Other") == false and asks == 3, "another tag asks again")
assert(VFEHasTag(nil, "WeaponLight") == false)
for _ = 1, 5000 do assert(VFEHasTag({ tags = {} }, "WeaponLight") == false) end
local before = asks
assert(VFEHasTag(light, "WeaponLight") == true and asks == before + 1, "emptied when full, then asked again")
print("vfe_tags_test ok")
