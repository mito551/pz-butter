-- Butter Smooth Frames options page: every tick box has its own human name and a tooltip that states the default.
local root = arg[0]:match("^(.*)/test/lua/[^/]+$") or "."
local boxes = {}
PZAPI = { ModOptions = { create = function() return { addTickBox = function(_, key, label, default, tip)
    boxes[#boxes + 1] = { key = key, label = label, default = default, tip = tip }
    return {}
end } end } }
PZButter = { setting = function() return false end, setFromUi = function() return false end,
    settingDefault = function(key) return key == "enabled" or key == "limiterSleep" end }
dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/Options.lua")

assert(#boxes == 149, "tick box count: " .. #boxes)
local names, seen = {}, {}
for _, b in ipairs(boxes) do
    assert(b.label ~= b.key, "no human name for " .. b.key)
    assert(not seen[b.label], "duplicate name: " .. b.label)
    seen[b.label] = true
    assert(b.tip:find("Default: on.", 1, true) or b.tip:find("Default: off.", 1, true), "no default in tooltip of " .. b.key)
    assert(b.tip:find("Restart to apply.", 1, true), "no apply note in tooltip of " .. b.key)
    names[#names + 1] = b.label
end
local function tipOf(key)
    for _, b in ipairs(boxes) do if b.key == key then return b.tip end end
end
assert(tipOf("enabled"):find("Default: on.", 1, true), "enabled defaults on")
assert(tipOf("frameLog"):find("Default: off.", 1, true), "frameLog defaults off")
for i = 2, #names do assert(names[i - 1] < names[i], "not sorted by name at " .. names[i]) end
print("options_text_test: ok")
