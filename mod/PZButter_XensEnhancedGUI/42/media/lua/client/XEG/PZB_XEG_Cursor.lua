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
local LOOK = 3
local n = 0
local look = 1
local hAt, hHave, hV = -STRIDE, false, nil
local eAt, eV = -STRIDE, false
local dAt, dHave, dV = -STRIDE, false, false
local bAt, bAllow = -STRIDE, true
local syncAt, syncFrame = -STRIDE, -1
local rS, rFr, rFg, rFb, rTr, rTg, rTb, rBr, rBg, rBb, rFrame
local _getTimestampMs = getTimestampMs
local _getSpecificPlayer = getSpecificPlayer
local _floor = math.floor
local _format = string.format
local _pcall = pcall
local _tostring = tostring

local tick0 = C.tick
local enabled0, hardware0, drawnOk0, playerBusy0, hwReset0 = C.enabled, C.hardware, C.drawnOk, C.playerBusy, C.hwReset
local hwActive = false
local lastMsSet = false

if hwReset0 then
    function C.hwReset()
        hwActive = false
        return hwReset0()
    end
end

-- XEG-7: hwSync keeps the raw numbers in flat locals and skips string.format when all 11 are equal.
-- Size, colours and the 2 s refresh are looked at every 16th frame, or when the busy animation moves on.
function C.hwSync(J, inGame)
    local busy = false
    if inGame then
        local pb = C.playerBusy
        if pb == playerBusy0 then
            if n - bAt >= STRIDE then
                local cfg = XEG.Config
                bAllow = not (cfg and cfg.get and cfg.get("cursorBusy") == false)
                bAt = n
            end
            if bAllow then
                local p = _getSpecificPlayer and _getSpecificPlayer(0)
                if p then
                    local q = ISTimedActionQueue
                    local fn = q and q.isPlayerDoingAction
                    if fn then
                        local ok, v = _pcall(fn, p)
                        if ok and v then busy = true end
                    end
                end
            end
        else
            busy = pb()
        end
    end
    local frame
    if busy then
        C.advance(true)
        lastMsSet = true
        frame = _floor(C.phase) % 6 + 1
    else
        if lastMsSet then C.lastMs = nil; lastMsSet = false end
        frame = 0
    end
    if n - syncAt < STRIDE and frame == syncFrame and hwActive then return end
    syncAt, syncFrame = n, frame
    local s = C.size()
    local fill, tick, base = C.colours()
    local now = _getTimestampMs()
    local fr, fg, fb = fill.r, fill.g, fill.b
    local tr, tg, tb = tick.r, tick.g, tick.b
    local br, bg, bb = base.r, base.g, base.b
    if C.hwKey and C.hwAt and now - C.hwAt < 2000
        and rS == s and rFr == fr and rFg == fg and rFb == fb
        and rTr == tr and rTg == tg and rTb == tb
        and rBr == br and rBg == bg and rBb == bb and rFrame == frame then
        hwActive = true
        return
    end
    local key = _format("%d|%.3f,%.3f,%.3f|%.3f,%.3f,%.3f|%.3f,%.3f,%.3f|%d", s, fr, fg, fb, tr, tg, tb, br, bg, bb, frame)
    rS, rFr, rFg, rFb, rTr, rTg, rTb, rBr, rBg, rBb, rFrame = s, fr, fg, fb, tr, tg, tb, br, bg, bb, frame
    if key == C.hwKey and C.hwAt and now - C.hwAt < 2000 then
        hwActive = true
        return
    end
    C.hwKey, C.hwAt = key, now
    local ok, err = _pcall(J.show, s, fr, fg, fb, tr, tg, tb, br, bg, bb, frame)
    if ok then
        if not C.hwOn then print("[XEG] Cursor: using the hardware cursor.") end
        C.hwOn = true
        hwActive = true
    else
        C.hwBroken = true
        hwActive = false
        print("[XEG] Cursor: hardware cursor call failed, drawing it instead: " .. _tostring(err))
    end
end

local hwSync = C.hwSync

function C.tick(inGame)
    n = n + 1
    if inGame and hwActive and hV then
        look = look - 1
        if look > 0 then return end
        look = LOOK
        if eV and n - eAt < STRIDE and n - hAt < STRIDE and C.errors < 3 and not C.hwBroken and C.hwKey then
            return hwSync(hV, true)
        end
    end
    return tick0(inGame)
end

function C.enabled()
    if C.errors >= 3 then return false end
    if n - eAt < STRIDE then return eV end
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
