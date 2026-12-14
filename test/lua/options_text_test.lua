-- Butter Smooth Frames options page: every widget has its own human name and a tooltip that states the default.
-- Tick boxes for booleans, number boxes that take digits and are clamped by Java, dropdowns for off/on/auto.
local root = arg[0]:match("^(.*)/test/lua/[^/]+$") or "."
local widgets, ticks, nums, combos, notes, titles = {}, {}, {}, {}, {}, {}
local function add(list, w) list[#list + 1] = w; widgets[#widgets + 1] = w; return w end
PZAPI = { ModOptions = { create = function() return {
    addDescription = function(_, text) notes[#notes + 1] = { text = text, boxesBefore = #ticks } end,
    addTitle = function(_, text) titles[#titles + 1] = text end,
    addTickBox = function(_, key, label, default, tip) return add(ticks, { key = key, label = label, default = default, tip = tip }) end,
    addTextEntry = function(_, key, label, value, tip) return add(nums, { key = key, label = label, value = value, tip = tip }) end,
    addComboBox = function(_, key, label, tip)
        local w = add(combos, { key = key, label = label, tip = tip, items = {} })
        w.addItem = function(self, name, selected) self.items[#self.items + 1] = name; if selected then self.selected = #self.items end end
        return w
    end,
} end } }
local RANGE = { audioLimiterCeilingDb = { -12, 0 } }
local stored = {}
PZButter = {
    -- Keys.pageRows as Java sends it (Plan 38 T7): a section title, the group switch, then the group's trade-offs
    settingRows = function() return table.concat({
        "flag\tenabled\tTOP", "title\tFRAME\tFrame delivery and pacing", "flag\tframeFeatures\tFRAME", "mode\tpresentPacing\tFRAME",
        "mode\tvrr\tFRAME", "title\tRENDER\tRendering", "flag\trenderFeatures\tRENDER", "num\tlightSwitchCheckMs\tRENDER",
        "flag\ttreesInChunkTexture\tRENDER", "title\tSOUND\tSound", "flag\tsoundFeatures\tSOUND", "flag\taudioLimiter\tSOUND",
        "num\taudioLimiterCeilingDb\tSOUND", "title\tMODS\tOther mods", "flag\tmodsFeatures\tMODS", "mode\tmodCompat\tMODS" }, "\n") end,
    setting = function() return false end,
    setFromUi = function() return false end,
    settingDefault = function(key) return key == "enabled" or key == "limiterSleep" end,
    settingValue = function(key) return PZButter.settingChoices(key) and "off" or "0" end,
    settingRange = function(key) local r = RANGE[key] or { 0, 100 }; return r[1], r[2] end,
    settingChoices = function(key)   -- only the mode keys have choices
        if key == "modCompat" then return "off,report,auto" end
        if key == "gcMode" then return "stock,g1,auto" end
        if key == "jitMode" then return "tiered,c1play,c2idle,auto" end
        if key == "presentPacing" then return "off,on,auto,clock" end
        if key == "vrr" or key == "borderlessFullscreen" then return "off,on,auto" end
    end,
    settingDefaultText = function(key) return "0" end,
    setValueFromUi = function(key, text)   -- the Java clamp, for the page's write-back
        local r = RANGE[key] or { 0, 100 }
        local n = tonumber(text)
        if not n then return "0" end
        stored[key] = math.max(r[1], math.min(r[2], n))
        return tostring(stored[key])
    end,
}
dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/Options.lua")

assert(#ticks == 7, "tick box count: " .. #ticks)
assert(#nums == 2, "number box count: " .. #nums)
assert(#combos == 3, "dropdown count: " .. #combos)
assert(#titles == 4 and titles[1] == "Frame delivery and pacing", "one section title per group, in Java's order")
assert(ticks[1].key == "enabled" and ticks[2].key == "frameFeatures", "master switch first, then each group's switch first")
-- the warning is the first thing on the page: large, red, and it names both hazards and the way out of each
assert(#notes == 1 and notes[1].boxesBefore == 0, "one warning, above every tick box")
for _, part in ipairs({ "<SIZE:large>", "<RGB:1,0", "WARNING", "wovenJar", "woven.jar", "ZombieBuddy", "will not start", "unverified", "join" }) do
    assert(notes[1].text:find(part, 1, true), "warning lacks " .. part)
end
local names, seen = {}, {}
for _, w in ipairs(widgets) do
    assert(w.label ~= w.key, "no human name for " .. w.key)
    assert(not seen[w.label], "duplicate name: " .. w.label)
    seen[w.label] = true
    assert(w.tip:find("Default: ", 1, true), "no default in tooltip of " .. w.key)
    assert(w.tip:find("Restart to apply.", 1, true), "no apply note in tooltip of " .. w.key)
    names[#names + 1] = w.label
end
for _, w in ipairs(ticks) do
    assert(w.tip:find("Default: on.", 1, true) or w.tip:find("Default: off.", 1, true), "tick box tooltip without on/off: " .. w.key)
end
for _, w in ipairs(nums) do assert(w.label:find(" [", 1, true) and w.label:find(" to ", 1, true), "no range in the name of " .. w.key) end
local function find(list, key)
    for _, w in ipairs(list) do if w.key == key then return w end end
end
assert(find(ticks, "enabled").tip:find("Default: on.", 1, true), "enabled defaults on")
assert(find(ticks, "treesInChunkTexture").tip:find("Default: off.", 1, true), "treesInChunkTexture defaults off")
assert(find(ticks, "devScene") == nil and find(nums, "devPopulation") == nil, "dev keys are not on the page")
assert(find(nums, "lightSwitchCheckMs").label:find(" [0 to 100]", 1, true), "range in the name")
assert(find(nums, "audioLimiterCeilingDb").label:find(" [-12 to 0]", 1, true), "negative range in the name")
assert(not find(nums, "lightSwitchCheckMs").tip:find("Range", 1, true), "range is not in the tooltip")

-- a dropdown lists Java's choices and starts on the stored one
local mod = find(combos, "modCompat")
assert(mod.items[2] == "Report only" and #mod.items == 3, "modCompat choices")
assert(mod.selected == 1, "modCompat starts on off")

-- a number box takes digits only; a minus only where the range goes below zero
local function box(text)
    local b = { text = text }
    function b:getInternalText() return self.text end
    function b:setText(t) self.text = t end
    function b:setOnlyNumbers() self.only = true end
    return b
end
local plain, signed = find(nums, "lightSwitchCheckMs"), find(nums, "audioLimiterCeilingDb")
local b1, b2 = box("a1-2b"), box("-1x2-")
plain.element = b1
signed.element = b2
assert(b1.only and not b2.only, "setOnlyNumbers only where the range has no minus")
b1.text = "a1-2b"; b1.onTextChangeFunction(nil, b1)
assert(b1.text == "12", "digits only: " .. b1.text)
b2.text = "-1x2-"; b2.onTextChangeFunction(nil, b2)
assert(b2.text == "-12", "leading minus kept: " .. b2.text)
b2.text = "5-3"; b2.onTextChangeFunction(nil, b2)
assert(b2.text == "53", "inner minus dropped: " .. b2.text)

-- Apply writes through Java and shows what Java kept (clamped)
plain:onChangeApply("250")
assert(stored.lightSwitchCheckMs == 100 and b1.text == "100", "clamped to the range: " .. tostring(b1.text))
signed:onChangeApply("-40")
assert(stored.audioLimiterCeilingDb == -12 and b2.text == "-12", "clamped below: " .. tostring(b2.text))
print("options_text_test: ok")
-- the game formats option text with String.format: no bare % may reach it
for _, w in ipairs(widgets) do
    for _, text in ipairs({ w.label or "", w.tip or "" }) do
        assert(not text:gsub("%%%%", ""):find("%%"), "bare % in " .. w.key)
    end
end
print("options_text_test: percent ok")
