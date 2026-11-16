-- CPD-5: refreshFeedbackBinding runs only while the options screen is visible.
dofile("test/lua/stubs.lua")
local F = "mod/PZButter_CyesPushDoors/42/media/lua/client/CyesPushDoors_ModOptions.lua"
function require() end

local noop = function() end
CyesPushDoors = setmetatable({ Config = {}, Settings = setmetatable({}, { __index = function() return noop end }),
    isForcedOpeningChordCaptureActive = function() return true end },
    { __index = function() return noop end })
local gets = 0
local clicked
local opts = setmetatable({
    getOption = function(self, id) if id == "ImpactFeedback" then gets = gets + 1 end return nil end,
    addButton = function(self, id, label, tip, cb) clicked = cb return {} end,
}, { __index = function() return noop end })
PZAPI = { ModOptions = { create = function() return opts end, Data = {}, Dict = {} } }
function getPlayer() return nil end
local pre = {}
Events.OnPreUIDraw = { Add = function(f) pre[#pre + 1] = f end, Remove = noop }
Events.OnMainMenuEnter = { Add = noop }
Events.OnGameBoot = { Add = noop }
local startCbs = {}
Events.OnGameStart = { Add = function(f) startCbs[#startCbs + 1] = f end }
dofile(F)

-- build the options table (what OnGameStart does), then count
for _, f in ipairs(startCbs) do f() end
local function frames(n) gets = 0; for _ = 1, n do for _, f in ipairs(pre) do f() end end return gets end

MainOptions = nil
assert(frames(10) == 10, "noScreenRuns")
MainOptions = { instance = { javaObject = {}, getIsVisible = function() return false end } }
assert(frames(10) == 0, "hiddenScreenSkips")
MainOptions.instance.getIsVisible = function() return true end
assert(frames(10) == 10, "visibleScreenRunsEveryFrame")
MainOptions.instance.getIsVisible = function() return false end
clicked()                       -- starts a shortcut capture: guard set
assert(frames(10) == 10, "captureGuardRuns")
Stubs.realPrint("ok")
