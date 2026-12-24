-- modopt-24 3.8: one ask per item type and tag, stock answers.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
require = function() end
local asks = 0
function VFEHasTag(item, name) if not item then return false end asks = asks + 1 return item.tags[name] == true end
local realPrint = print
print = function() end
PZButter = PZButter or {}; PZButter.smooth = { vfe = true }; PZButter.Fix = { owns = function(t, n) return type(t) == "table" and type(t[n]) == "function" end }; dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/Mods/VFE/PZB_VFE_Tags.lua")
print = realPrint
local function item(ft, tags) return { tags = tags, getFullType = function() return ft end } end
local light, plain = item("Base.Light", { WeaponLight = true }), item("Base.Plain", {})
for _ = 1, 3 do
    assert(VFEHasTag(light, "WeaponLight") == true and VFEHasTag(plain, "WeaponLight") == false)
end
assert(asks == 2, "one ask each, got " .. asks)
assert(VFEHasTag(item("Base.Light", { WeaponLight = true }), "WeaponLight") == true and asks == 2, "a second item of the type is not asked")
assert(VFEHasTag(light, "Other") == false and asks == 3, "another tag asks again")
assert(VFEHasTag(nil, "WeaponLight") == false)
assert(VFEHasTag(light, nil) == false and VFEHasTag({ tags = { WeaponLight = true } }, "WeaponLight") == true and asks == 5, "no name or no type: stock answers")
print("vfe_tags_test ok")
