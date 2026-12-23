-- devScene=ui with Xen's Enhanced GUI: a view counts as open when XEG shows a screen, and the next view closes it first.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
dofile(root .. "/test/lua/stubs.lua")
PZButter = PZButter or {}
local never = function() return false end
local log = {}
XEG = { close = function(instant) assert(instant) log[#log + 1] = "close" XEG.dock = nil end }
ISEquippedItem = { instance = {
    inventory = { getIsVisible = never }, infopanel = { isVisible = never },
    onOptionMouseDown = function(_, b) log[#log + 1] = b.internal XEG.dock = b.internal end } }
ISEntityUI = { IsWindowOpen = never }
MainScreen, ISContextMenu = nil, nil
getPlayer = function() return {} end
getPlayerData = function() return nil end
dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/SceneUi.lua")
for _, v in ipairs({ "inventory", "crafting", "character" }) do assert(PZButterSceneUi("ui", v) == true, v) end
assert(table.concat(log, " ") == "INVENTORY close CRAFTING close HEALTH", table.concat(log, " "))
assert(PZButterSceneUi("ui", "close") and XEG.dock == nil)
XEG = nil   -- without it the game's own windows decide, as before
ISEquippedItem.instance.onOptionMouseDown = function() end
local ok, why = PZButterSceneUi("ui", "inventory")
assert(ok == false and why == "inventory did not open", why)
Stubs.realPrint("sceneui_xeg_test ok")
