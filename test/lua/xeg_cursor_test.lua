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

Stubs.realPrint("ok")
