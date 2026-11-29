-- Butter Smooth Frames options page: every tick box has its own human name and a tooltip that states the default.
local root = arg[0]:match("^(.*)/test/lua/[^/]+$") or "."
local boxes, notes = {}, {}
PZAPI = { ModOptions = { create = function() return {
    addTickBox = function(_, key, label, default, tip)
        boxes[#boxes + 1] = { key = key, label = label, default = default, tip = tip }
        return {}
    end,
    addDescription = function(_, text) notes[#notes + 1] = { text = text, boxesBefore = #boxes } end,
} end } }
PZButter = { setting = function() return false end, setFromUi = function() return false end,
    settingDefault = function(key) return key == "enabled" or key == "limiterSleep" end }
dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/Options.lua")

assert(#boxes == 154, "tick box count: " .. #boxes)
-- the warning is the first thing on the page: large, red, and it names both hazards and the way out of each
assert(#notes == 1 and notes[1].boxesBefore == 0, "one warning, above every tick box")
local warn = notes[1].text
for _, part in ipairs({ "<SIZE:large>", "<RGB:1,0", "WARNING", "wovenJar", "woven.jar", "ZombieBuddy", "will not start", "unverified", "join" }) do
    assert(warn:find(part, 1, true), "warning lacks " .. part)
end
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
-- the two switches the cache and the training run need are on the page, and say what they change
assert(tipOf("jvmJson"):find("ProjectZomboid64.json", 1, true) and tipOf("jvmJson"):find("half", 1, true), "jvmJson names the file and the memory limit")
assert(tipOf("aotCache"):find("Needs", 1, true), "aotCache names what it needs")
assert(not tipOf("aotTraining"):find("PZButter.properties", 1, true), "training no longer sends the player to the settings file")
assert(tipOf("frameLog"):find("Default: off.", 1, true), "frameLog defaults off")
for i = 2, #names do assert(names[i - 1] < names[i], "not sorted by name at " .. names[i]) end
print("options_text_test: ok")
