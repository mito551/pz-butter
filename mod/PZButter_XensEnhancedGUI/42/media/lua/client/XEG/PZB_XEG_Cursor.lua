-- PZ Butter fix for Xen's Enhanced GUI: cursor (XEG-7, XEG-8)
require "XEG/XEG_Cursor"

local C = XEG.Cursor
if C.pzbDone then return end
C.pzbDone = true

-- G4: XEG_QuickAccess.lua and XEG_Hud.lua of this mod are copies of XEG 1.1.3 files. A warning cannot undo them.
local BUILT_FOR = "1.1.3"
if XEG.version ~= BUILT_FOR then
    print("[PZButter_XensEnhancedGUI] WARNING: built for XEG " .. BUILT_FOR .. ", installed is " .. tostring(XEG.version)
        .. "; its file overrides replace newer XEG code. Disable PZButter_XensEnhancedGUI until it is rebuilt.")
end

-- XEG-8: the slow checks answer from a 16-frame memo; fixed bail-outs stay immediate.
-- ponytail: option/gamepad/theme changes show up to 16 frames late; shorten STRIDE if that is noticed.
local STRIDE = 16
local n = 0
-- XEG-9: while the hardware cursor shows, nothing is drawn and only the busy ring moves, one step in 110 ms: every 3rd tick is enough.
-- ponytail: the ring comes and goes up to 2 ticks late, and turns slower below 15 ticks a second (the mod counts at most 200 ms a look).
local LOOK = 3
local hAt, hHave, hV
local tick0 = C.tick
function C.tick(inGame)
    n = n + 1
    if inGame and hV and C.hwKey and n % LOOK ~= 0 then return end
    return tick0(inGame)
end

-- XEG-7: hwSync keeps the raw numbers of the last key and skips string.format when all 11 are equal.
-- Size, colours and the 2 s refresh are looked at every 16th frame, or when the busy animation moves on.
local syncAt, syncFrame
function C.hwSync(J, inGame)
    local busy = inGame and C.playerBusy() or false
    C.advance(busy)
    local frame = busy and (math.floor(C.phase) % 6 + 1) or 0
    if syncAt and n - syncAt < STRIDE and frame == syncFrame and C.hwKey then return end
    syncAt, syncFrame = n, frame
    local s = C.size()
    local fill, tick, base = C.colours()
    local now = getTimestampMs()
    local k = C.pzbRaw
    if C.hwKey and k and C.hwAt and now - C.hwAt < 2000
        and k[1] == s and k[2] == fill.r and k[3] == fill.g and k[4] == fill.b
        and k[5] == tick.r and k[6] == tick.g and k[7] == tick.b
        and k[8] == base.r and k[9] == base.g and k[10] == base.b and k[11] == frame then return end
    local key = string.format("%d|%.3f,%.3f,%.3f|%.3f,%.3f,%.3f|%.3f,%.3f,%.3f|%d", s, fill.r, fill.g, fill.b,
        tick.r, tick.g, tick.b, base.r, base.g, base.b, frame)
    if not k then k = {} C.pzbRaw = k end
    k[1], k[2], k[3], k[4], k[5], k[6], k[7], k[8], k[9], k[10], k[11] =
        s, fill.r, fill.g, fill.b, tick.r, tick.g, tick.b, base.r, base.g, base.b, frame
    if key == C.hwKey and C.hwAt and now - C.hwAt < 2000 then return end
    C.hwKey, C.hwAt = key, now
    local ok, err = pcall(J.show, s, fill.r, fill.g, fill.b, tick.r, tick.g, tick.b, base.r, base.g, base.b, frame)
    if ok then
        if not C.hwOn then print("[XEG] Cursor: using the hardware cursor.") end
        C.hwOn = true
    else
        C.hwBroken = true
        print("[XEG] Cursor: hardware cursor call failed, drawing it instead: " .. tostring(err))
    end
end

local enabled0, hardware0, drawnOk0 = C.enabled, C.hardware, C.drawnOk
local eAt, eV, dAt, dHave, dV

function C.enabled()
    if C.errors >= 3 then return false end
    if eAt and n - eAt < STRIDE then return eV end
    eV = enabled0()
    eAt = n
    return eV
end

function C.hardware()
    if C.hwBroken then return nil end
    if hHave and n - hAt < STRIDE then return hV end
    hV = hardware0()
    hAt, hHave = n, true
    return hV
end

function C.drawnOk()
    if dHave and n - dAt < STRIDE then return dV end
    dV = drawnOk0()
    dAt, dHave = n, true
    return dV
end
print("[PZButter_XensEnhancedGUI] cursor key on")
print("[PZButter_XensEnhancedGUI] cursor slow checks on, hardware cursor looked at every 3rd tick")
