if not PZButter then return end
-- PZB-XEG-Cadence (D-052): "XEG target fps" (Off / 10 / 30 / 60) is a budget for the
-- always-open XEG panel cluster (MiniHealth, Compass, XpFeed, MiniMap). The ENGINE already
-- renders the whole UI into an offscreen buffer at a configurable rate and composites it
-- every frame (vanilla options "UI Offscreen Rendering" + "UI Render FPS", MainOptions),
-- so budgeting costs nothing per panel and never strobes. This adapter sets the engine's
-- rate to budget / open-panels (floored to the engine's allowed set): fewer panels on
-- screen = higher per-panel Hz. Off (default) = engine options untouched.
if _G.PZBXEGCadence then return end
_G.PZBXEGCadence = true

local PZBC = PZBXEGCadenceState or {}
PZBXEGCadenceState = PZBC

local PANEL_CLASSES = { "XEGMiniHealth", "XEGCompass", "XEGXpFeed", "XEGMiniMap" }
-- the engine's own allowed values for UI Render FPS (MainOptions combo, largest first)
local ALLOWED = { 120, 60, 30, 25, 20, 15, 10 }
local BUDGETS = { nil, 10, 30, 60 } -- combo index -> budget (1 = Off)

PZBC.origFBO = nil
PZBC.origFPS = nil
PZBC.controlled = false
PZBC.option = nil
PZBC.ticks = 0
PZBC.broken = false
PZBC.logged = false

local function restore()
    if not PZBC.controlled then return end
    pcall(function()
        if PZBC.origFBO ~= nil then Core.setOptionUIFBO(PZBC.origFBO) end
        if PZBC.origFPS ~= nil then Core.setOptionUIRenderFPS(PZBC.origFPS) end
    end)
    PZBC.controlled = false
    PZBC.origFBO = nil
    PZBC.origFPS = nil
end

local function floored(t)
    for _, a in ipairs(ALLOWED) do
        if a <= t then return a end
    end
    return ALLOWED[#ALLOWED]
end

local function budget()
    if not PZBC.option then return nil end
    local ok, v = pcall(function() return PZBC.option:getValue() end)
    if not ok then return nil end
    return BUDGETS[tonumber(v) or 1]
end

local function openPanels()
    local n = 0
    local list = UIManager.getUI()
    for i = 0, list:size() - 1 do
        local el = list:get(i)
        for _, c in ipairs(PANEL_CLASSES) do
            if instanceof(el, c) then n = n + 1 break end
        end
    end
    return n
end

local function interactBusy()
    return isContextMenuOpen() or isDayZUiOpen()
end

local function apply()
    local b = budget()
    if not b then restore() return end
    local panels = openPanels()
    if panels == 0 then restore() return end
    local target = interactBusy() and 60 or floored(b / panels)
    if not PZBC.controlled then
        local ok, f, f2 = pcall(function()
            return Core.getOptionUIFBO(), Core.getOptionUIRenderFPS()
        end)
        if not ok then PZBC.broken = true restore() return end
        PZBC.origFBO, PZBC.origFPS = f, f2
        PZBC.controlled = true
    end
    pcall(function()
        Core.setOptionUIFBO(true)
        Core.setOptionUIRenderFPS(target)
    end)
    if not PZBC.logged then
        PZBC.logged = true
        print("[PZButter XEG] cadence adapter: engine UI Render FPS now follows the XEG target fps setting (" .. tostring(b) .. " / panels)")
    end
end

local function onTick()
    if PZBC.broken then return end
    PZBC.ticks = PZBC.ticks + 1
    if PZBC.ticks % 60 ~= 1 then return end -- 1 Hz
    local ok, err = pcall(apply)
    if not ok then
        PZBC.broken = true
        restore()
        print("[PZButter XEG] cadence adapter off: " .. tostring(err))
    end
end

local function install()
    if PZBC.installed or PZBC.broken then return end
    if not (PZAPI and PZAPI.ModOptions) then return end
    local ok, err = pcall(function()
        local o = PZAPI.ModOptions:create("Butter Smooth for XEG", "PZ Butter: XEG target fps")
        local combo = o:addComboBox("targetFps", "XEG target fps",
            "Budget for the always-open XEG panels (mini health, compass, XP feed, minimap). The whole UI is redrawn at budget divided by how many panels are open: close panels and the rest get a higher rate. The game composites the last UI frame between redraws, so nothing flickers. While a menu or DayZ UI is open everything runs at full rate. Off: the game's own UI settings are used.")
        combo:addItem("Off", true)
        combo:addItem("10", false)
        combo:addItem("30", false)
        combo:addItem("60", false)
        PZBC.option = o:getOption("targetFps")
    end)
    if not ok or not PZBC.option then return end
    Events.OnTick.Add(onTick)
    PZBC.installed = true
end

install()
