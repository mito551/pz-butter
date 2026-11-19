-- CPD-10: the options handler is registered only while the options screen is shown (or a
-- shortcut capture runs); every show/hide goes through MainOptions setVisible.
dofile("test/lua/stubs.lua")
local F = "mod/PZButter_CyesPushDoors/42/media/lua/client/CyesPushDoors_ModOptions.lua"
function require() end

local captureActive = true
local noop = function() end
CyesPushDoors = setmetatable({ Config = {}, Settings = setmetatable({}, { __index = function() return noop end }),
    isForcedOpeningChordCaptureActive = function() return captureActive end },
    { __index = function() return noop end })
local gets = 0
local clicked
local opts = setmetatable({
    getOption = function(self, id) if id == "ImpactFeedback" then gets = gets + 1 end return nil end,
    addButton = function(self, id, label, tip, cb) clicked = cb return {} end,
}, { __index = function() return noop end })
PZAPI = { ModOptions = { create = function() return opts end, Data = {}, Dict = {} } }
function getPlayer() return nil end
local pre, adds, removes = {}, 0, 0
local function drop(f) for i = 1, #pre do if pre[i] == f then table.remove(pre, i) return end end end
Events.OnPreUIDraw = { Add = function(f) adds = adds + 1 pre[#pre + 1] = f end,
    Remove = function(f) removes = removes + 1 drop(f) end }
Events.OnMainMenuEnter = { Add = noop }
Events.OnGameBoot = { Add = noop }
local startCbs = {}
Events.OnGameStart = { Add = function(f) startCbs[#startCbs + 1] = f end }

local shown = false
MainOptions = { setVisible = function(_, visible) shown = visible end }
local screen = setmetatable({}, { __index = MainOptions })
function screen:getIsVisible() return shown end
screen.javaObject = {}
MainOptions.instance = screen

dofile(F)
assert(Stubs.prints[#Stubs.prints] == "[PZButter_CyesPushDoors] CPD-10 on", "install log")
for _, f in ipairs(startCbs) do f() end
local function frames(n) gets = 0 for _ = 1, n do for _, f in ipairs(pre) do f() end end return gets end

assert(adds == 0 and removes == 0, "notRegisteredAtLoad")

screen:setVisible(true)                                     -- show
assert(adds == 1, "showAddsOnce")
assert(shown == true, "inheritedSetVisibleRan")
screen:setVisible(true)                                     -- second show
assert(adds == 1, "secondShowAddsNothing")
assert(frames(10) == 10, "handlerRunsWhileShown")

clicked()                                                   -- start a shortcut capture: guard set
captureActive = true
screen:setVisible(false)                                    -- hide during the capture
assert(removes == 0, "captureKeepsRegistration")
assert(frames(3) == 3, "captureRunsHidden")

captureActive = false                                       -- capture ends: the handler clears the guard
assert(frames(1) == 1, "captureEndSeen")
assert(frames(3) == 0, "hiddenAndIdleAfterCapture")

screen:setVisible(false)                                    -- hide with no capture
assert(removes == 1, "hideRemoves")
screen:setVisible(true)
assert(adds == 2, "showAfterHideAddsAgain")
assert(frames(2) == 2, "worksAfterReAdd")
screen:setVisible(false)
assert(removes == 2, "hideRemovesAgain")
Stubs.realPrint("ok")
