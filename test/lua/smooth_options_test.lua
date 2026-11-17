-- Butter Smooth Mods options page: the three module switches are registered, and a rejected write reverts the box.
local root = arg[0]:match("^(.*)/test/lua/[^/]+$") or "."
local created, boxes = {}, {}
PZAPI = { ModOptions = { create = function(_, id, title)
    created.id, created.title = id, title
    return { addTickBox = function(_, key, label, default, tip)
        local box = { key = key, label = label, default = default, tip = tip }
        boxes[#boxes + 1] = box
        return box
    end }
end } }
local accept = false
PZButter = { setting = function() return true end, setFromUi = function() return accept end,
    settingDefault = function(key) return key ~= "smoothTsarsLib" end }
dofile(root .. "/mod/PZButter_Mods/42/media/lua/client/PZButter_Mods/Options.lua")

assert(created.id == "PZButter_Mods" and created.title == "Butter Smooth Mods", "page id/title")
local keys = {}
for _, b in ipairs(boxes) do keys[#keys + 1] = b.key end
assert(table.concat(keys, ",") == "smoothDamnLib,smoothKi5,smoothTsarsLib", "ids: " .. table.concat(keys, ","))
assert(boxes[1].label == "DamnLib spawn index", "human name: " .. boxes[1].label)
assert(boxes[3].tip:find("Default: off.", 1, true), "default in tooltip: " .. boxes[3].tip)
assert(boxes[1].tip:find("Default: on.", 1, true), "default in tooltip: " .. boxes[1].tip)

local selected
local box = boxes[1]
box.element = { setSelected = function(_, i, v) selected = v end }
box.onChangeApply(box, true)    -- Java rejects: false comes back
assert(selected == false, "a rejected write must revert the box")
accept = true; selected = nil
box.onChangeApply(box, true)
assert(selected == nil, "an accepted write leaves the box alone")

-- without PZButter the page is not built at all
created = {}; PZButter = nil
dofile(root .. "/mod/PZButter_Mods/42/media/lua/client/PZButter_Mods/Options.lua")
assert(created.id == nil, "no PZButter, no page")
io.write("smooth_options_test: ok\n")
