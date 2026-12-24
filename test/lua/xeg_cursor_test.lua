local XEGDIR = (os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600"))
    .. "/3819012597/mods/XensEnhancedGUI/42/media/lua/client/XEG/"
local PATCH = "mod/PZButter_XensEnhancedGUI/42/media/lua/client/XEG/PZB_XEG_Cursor.lua"

local probe = io.open(XEGDIR .. "XEG_Cursor.lua")
if not probe then print("xeg_cursor_test: skipped (original not installed)") return end
probe:close()

dofile("test/lua/stubs.lua")

local clock = 1000
function getTimestampMs() return clock end
function require() end
XEG = { version = "9.9.9", Config = { get = function() return true end },
    T = { accent = {r=.1,g=.2,b=.3}, text = {r=.4,g=.5,b=.6}, base = {r=0,g=0,b=0} } }
Mouse = { isCursorVisible = function() return true end, setCursorVisible = function() end }
local core = { getOptionUIFBO = function() return false end, getOptionUIRenderFPS = function() return 60 end,
    getOptionLockCursorToWindow = function() return false end, getScreenHeight = function() return 1080 end }
function getCore() return core end
function getTexture() return {} end

-- load the real file, keep the originals for comparison
dofile(XEGDIR .. "XEG_Cursor.lua")
local C = XEG.Cursor
local orig = { hwSync = C.hwSync, enabled = C.enabled, hardware = C.hardware, drawnOk = C.drawnOk }
function C.colours() local T = XEG.T return T.accent, T.text, T.base end
C.size = function() return 32 end
C.playerBusy = function() return false end

local formats = 0
local sf = string.format
string.format = function(...) formats = formats + 1 return sf(...) end

dofile(PATCH)
local warned = false
for _, l in ipairs(Stubs.prints) do if l:find("WARNING: built for XEG 1.1.3, installed is 9.9.9", 1, true) then warned = true end end
assert(warned, "G4 version warning")
assert(C.hwSync ~= orig.hwSync, "patch not installed")
local shows = 0
local J = { show = function() shows = shows + 1 end }
local tick = C.tick   -- counts frames
local hwSync = C.hwSync
local ENABLED = C.enabled
C.enabled = function() return false end
local function frames(k) local on = C.hwOn C.hwOn = false for _ = 1, k do tick(false) end C.hwOn = on end
function C.hwSync(...) frames(16) return hwSync(...) end   -- Task 1 asks on frames 16 apart

-- Task 1
C.hwSync(J, false); assert(shows == 1)
clock = clock + 100
local f0 = formats
C.hwSync(J, false)
assert(shows == 1, "sameInputsNoFormat: shows")
assert(formats == f0, "sameInputsNoFormat: format called")
XEG.T.accent.r = 0.9; C.hwSync(J, false); assert(shows == 2, "colourChangeShows")
XEG.T.accent.r = 0.9001; C.hwSync(J, false); assert(shows == 2, "tinyChangeLikeOriginal")
clock = clock + 2001; C.hwSync(J, false); assert(shows == 3, "refreshAfter2s")
C.hwReset(); C.hwSync(J, false); assert(shows == 4, "resetClears")

-- between those frames nothing but the busy animation is looked at
C.hwSync = hwSync
local sized = 0
C.size = function() sized = sized + 1 return 32 end
hwSync(J, false) for _ = 1, 15 do frames(1) hwSync(J, false) end
assert(sized == 0, "size read between the 16th frames: " .. sized)
frames(1) hwSync(J, false) assert(sized == 1, "size read on the 16th")
C.playerBusy = function() return true end
hwSync(J, true) assert(shows == 5, "the busy cursor comes at once")
clock = clock + 200 hwSync(J, true) assert(shows == 6, "its animation moves at once")
C.playerBusy = function() return false end
hwSync(J, true) assert(shows == 7, "and it goes at once")
hwSync(J, false) C.hwReset() hwSync(J, false) assert(shows == 8, "a reset is answered at once")
C.enabled = ENABLED


-- Task 2: memoized slow checks
local gets = 0
XEG.Config.get = function() gets = gets + 1 return true end
local function ticks(n) for _ = 1, n do C.tick(false) end end
C.hwBroken, C.errors = false, 0
gets = 0
ticks(1); local g1 = gets
ticks(15); assert(gets == g1, "enabledOncePer16: refetched inside window")
ticks(1); assert(gets > g1, "enabledOncePer16: not refetched at 17th")
assert(C.enabled() == orig.enabled(), "sameAnswers enabled")
assert(C.drawnOk() == orig.drawnOk(), "sameAnswers drawnOk")
assert(C.hardware() == orig.hardware(), "sameAnswers hardware")
C.errors = 3; assert(C.enabled() == false, "errorsBypassMemo"); C.errors = 0
C.hwBroken = true; assert(C.hardware() == nil, "brokenBypassMemo"); C.hwBroken = false
XEGCursor = { show = function() end, reset = function() end, broken = function() return false end }
ticks(16); assert(C.hardware() == XEGCursor, "hardware memo returns J")
XEGCursor = nil; ticks(16); assert(C.hardware() == nil, "nil answer is stored and refreshed")

-- XEG-9: with the hardware cursor two of three ticks in the world do nothing, the ring still turns at the mod's pace, and the drawn
-- cursor, which has to be armed every tick, is never left out
XEG.Config.get = function() return true end
C.size, C.hwBroken, C.errors = function() return 32 end, false, 0
local seenFrames, looks = {}, 0
XEGCursor = { broken = function() return false end, reset = function() end, show = function(...) seenFrames[#seenFrames + 1] = select(11, ...) end }
C.playerBusy = function() looks = looks + 1 return true end
C.hwReset() ticks(16)
looks, seenFrames = 0, {}
for _ = 1, 300 do clock = clock + 33 C.tick(true) end
assert(looks == 100, "looked at on every 3rd tick: " .. looks)
local steps = 300 * 33 / 110
assert(#seenFrames >= steps - 3 and #seenFrames <= steps + 3, "ring steps in 9.9 s: " .. #seenFrames .. ", the mod's pace is " .. steps)
C.playerBusy = function() return false end
for _ = 1, 3 do clock = clock + 33 C.tick(true) end
assert(seenFrames[#seenFrames] == 0, "the ring is gone within three ticks")
XEGCursor = nil ticks(16) C.viewpointLook = function() return false end
local seq = C.seq
for _ = 1, 30 do C.tick(true) assert(C.armed, "the drawn cursor is armed every tick") end
assert(C.seq == seq + 30, "drawn cursor ticks")

Stubs.realPrint("ok")
