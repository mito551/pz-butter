-- Butter Smooth Frames options page: every box carries a human name, and a tooltip that states the default and the setting's own name.
-- What the page shows is the settings file (Java), not the copy the game keeps in ModOptions.ini.
local root = arg[0]:match("^(.*)/test/lua/[^/]+$") or "."
local PAGE = root .. "/mod/PZButter/42/media/lua/client/PZButter/Options.lua"
local widgets, ticks, combos, notes, order = {}, {}, {}, {}, {}
local function add(list, w) list[#list + 1] = w; widgets[#widgets + 1] = w; order[#order + 1] = w.key; return w end
PZAPI = { ModOptions = { create = function() return {   -- the fields the game's own ModOptions.lua gives an option
    addDescription = function(_, text) notes[#notes + 1] = text; order[#order + 1] = "note" end,
    addTitle = function(_, text) order[#order + 1] = text end,
    addTickBox = function(_, key, label, value, tip) return add(ticks, { key = key, label = label, value = value, tip = tip }) end,
    addComboBox = function(_, key, label, tip)
        local w = add(combos, { key = key, label = label, tip = tip, values = {}, selected = 1 })
        w.addItem = function(self, name, selected) self.values[#self.values + 1] = name; if selected then self.selected = #self.values end end
        return w
    end,
} end } }

-- every row the page can have: the names in its own TEXT table (Keys.pageRows never sends another, KeysMetaTest)
local MODES = { bootScreen = "butter,lugli", preset = "off,auto,low,balanced,fps", modCompat = "off,report,auto", jitMode = "tiered,c1play,c2idle,auto",
    luajitMode = "off,on,auto", zbsKeyCacheHours = "0,1,2,3,4,5,6", physicsStepHz = "0,60,100,120,144,200,240,300,400", driveStrength = "1,2,3", presentPacing = "off,on,auto,clock" }
local rows = { "title\tTOP\tGeneral" }
for line in io.lines(PAGE) do
    local key = line:match("^\t([%w_]+) = { \"")
    if key == "presentPacing" then rows[#rows + 1] = "title\tFRAME\tFrame delivery and pacing" end
    if key then rows[#rows + 1] = (MODES[key] and "mode\t" or "flag\t") .. key .. "\tX" end
end
local file = { squareDefer = "true", modCompat = "report", preset = "off" }   -- the settings file, as Java holds it
local writes = 0
PZButter = {
    settingRows = function() return table.concat(rows, "\n") end,
    setting = function(key) return file[key] == "true" end,
    setFromUi = function(key, v) writes = writes + 1; if key ~= "horde" then file[key] = v end; return file[key] == "true" end,   -- horde stands for a rejected write
    settingDefault = function(key) return key == "squareDefer" end,
    settingValue = function(key) return file[key] or MODES[key]:match("^[^,]+") end,
    settingChoices = function(key) return MODES[key] end,
    settingDefaultText = function(key) return key == "modCompat" and "report" or key == "physicsStepHz" and "0" or key == "driveStrength" and "2" or "off" end,
    setValueFromUi = function(key, text) writes = writes + 1; if key ~= "preset" then file[key] = text end; return PZButter.settingValue(key) end,
}
dofile(PAGE)

assert(#ticks > 55 and #combos == 9, "boxes " .. #ticks .. ", dropdowns " .. #combos)
assert(order[1] == "note" and order[2] == "note" and order[3] == "General" and #notes == 2, "both texts above everything")
-- the warning names both hazards and the way out of each; the second text says that the rest runs without a tick
for _, part in ipairs({ "<SIZE:large>", "<RGB:1,0", "WARNING", "wovenJar", "woven.jar", "ZombieBuddy", "will not start", "unverified", "join" }) do
    assert(notes[1]:find(part, 1, true), "warning lacks " .. part)
end
for _, part in ipairs({ "already on", "PZButter.properties" }) do assert(notes[2]:find(part, 1, true), "second text lacks " .. part) end

local seen = {}
for _, w in ipairs(widgets) do
    local named = w.key == "wovenJar" or w.key == "aotUnsigned" or w.key == "modCompat"   -- the Workshop page names them
    local name = named and w.label:match("^(.+) %(" .. w.key .. "%)$") or not named and w.label
    assert(name and name ~= w.key and (named or not name:find("(" .. w.key .. ")", 1, true)), "setting name missing or in the wrong place: " .. w.label)
    assert(w.tip:find("Setting: " .. w.key .. "$"), "the tooltip ends with the setting's name: " .. w.key)
    assert(not seen[name], "duplicate name: " .. name)
    seen[name] = true
    assert(#w.label <= 60, "the page has a third of its width for a name: " .. w.label)
    assert(w.tip:find("Default: ", 1, true) and w.tip:find("Restart to apply.", 1, true), "no default or apply note: " .. w.key)
    for _, text in ipairs({ w.label, w.tip }) do assert(not text:gsub("%%%%", ""):find("%%"), "the game formats this text, bare % in " .. w.key) end
end
local function find(key) for _, w in ipairs(widgets) do if w.key == key then return w end end end
assert(find("wovenJar").tip:find("^WARNING") and find("wovenJar").label:find("(wovenJar)", 1, true))
assert(find("squareDefer").tip:find("Default: on.", 1, true) and find("horde").tip:find("Default: off.", 1, true))
assert(find("modCompat").tip:find("Default: Report only.", 1, true), "a dropdown's default reads as in its list")
assert(find("physicsStepHz").values[1] == "Auto" and find("physicsStepHz").tip:find("Default: Auto.", 1, true), "physicsStepHz 0 reads as Auto")
assert(find("driveStrength").values[2] == "Balanced" and find("driveStrength").tip:find("Default: Balanced.", 1, true), "driveStrength 2 reads as Balanced")
assert(find("zbsKeyCacheHours").values[1] == "Off", "zbsKeyCacheHours 0 still reads as Off")

-- the page follows the settings file, whatever the game read back from ModOptions.ini (its load() assigns value and selected)
local box, list = find("squareDefer"), find("modCompat")
assert(box.value == true and list.selected == 2 and list.values[2] == "Report only", "the file's values")
box.value, list.selected = false, 3
assert(box.value == true and list.selected == 2, "the ini's copy does not count")
file.squareDefer, file.modCompat = "false", "off"
assert(box.value == false and list.selected == 1, "a file changed by hand shows")

-- the game's Accept: write when the box differs from the option, then store the box in it
local function acceptTick(option, ticked)
    if option.value ~= ticked then option:onChangeApply(ticked) end
    option.value = ticked
end
acceptTick(box, false)
assert(writes == 0, "nothing changed, nothing written")
acceptTick(box, true)
assert(writes == 1 and file.squareDefer == "true" and box.value == true, "a tick reaches the file")
if list.selected ~= 3 then list:onChangeApply(3) end
list.selected = 3
assert(file.modCompat == "auto" and list.selected == 3, "a choice reaches the file")

-- a rejected write puts the box back
local shown
find("horde").element = { setSelected = function(_, _, v) shown = v end }
acceptTick(find("horde"), true)
assert(shown == false and find("horde").value == false, "rejected tick")
local combo = { setToolTipMap = function(self, map) self.map = map end }
find("preset").element = combo
find("preset"):onChangeApply(3)
assert(combo.selected == 1, "rejected choice")
assert(combo.map.defaultTooltip == find("preset").tip, "a dropdown shows its explanation")
print("options_text_test: ok")
