-- PZ Butter: Viewpoint Extended Support — pre-filtered UI list for the tick (VES-5).
--
-- The target's OnTick handler (registered anonymously in
-- media/lua/client/ViewpointExtendedSupport.lua) walks every element of
-- UIManager.getUI() looking for the eight window types it cares about. PZ
-- Butter's census routes that one handler to us; while it runs we swap
-- UIManager.getUI for a function that returns a short list holding only the
-- wanted elements, rebuilt when the real list's size changes and at least
-- every 30 ticks. Off on any other target version than BUILT_FOR.
if not PZButter then return end
local PZB_VES = _G.PZB_VES or {}
if PZB_VES.pzbDone then return end
PZB_VES.pzbDone = true
_G.PZB_VES = PZB_VES

local BUILT_FOR = "0.4.57"
local TARGET_ID = "ViewpointExtendedSupport"
local LOG = "[PZButter_ViewpointExtendedSupport] ui filter "
local SUFFIX = "/client/viewpointextendedsupport.lua"
local WANT = {
    ISRadialMenu = true,
    ISWorldMap = true,
    ISMapWrapper = true,
    ISCraftingUI = true,
    ISHandcraftWindow = true,
    ISBuildWindow = true,
    ISCharacterInfoWindow = true,
    ISCDNameTag = true,
}
PZB_VES.WANT = WANT

-- The filtered list is a Lua table shaped like the Java list the target walks.
local function makeList(items)
    return {
        size = function(self) return #items end,
        get = function(self, i) return items[i + 1] end,
    }
end

-- A throw anywhere in here fails the whole rebuild; view then hands out the
-- real list and the target walks it unfiltered, exactly as it does today.
local function build(realList, size)
    local items = {}
    for i = 0, size - 1 do
        local el = realList:get(i)
        if el then
            local t = el
            if type(el.getTable) == "function" then
                local tab = el:getTable()
                if tab then t = tab end
            end
            if WANT[t.Type] then items[#items + 1] = el end
        end
    end
    return makeList(items)
end

local cached, cachedSize, builtAt

function PZB_VES.view(realList, tick)
    if not realList then return realList end
    local okS, size = pcall(realList.size, realList)
    if not okS or type(size) ~= "number" then return realList end
    if cached and size == cachedSize and tick - builtAt < 30 then
        return cached
    end
    local ok, list = pcall(build, realList, size)
    if not ok then
        cached = nil
        return realList
    end
    cached, cachedSize, builtAt = list, size, tick
    return cached
end

local function off(reason)
    print(LOG .. "off (" .. reason .. ")")
    return false
end

-- The routed handler is the one registered in .../client/ViewpointExtendedSupport.lua.
local function match(entry)
    if type(entry) ~= "table" or type(entry.file) ~= "string" then return false end
    return entry.file:lower():gsub("\\", "/"):sub(-#SUFFIX) == SUFFIX
end

local installed

function PZB_VES.install()
    if installed ~= nil then return installed end
    local found = "unknown"
    local okI, info = pcall(getModInfoByID, TARGET_ID)
    if okI and info then
        local okV, v = pcall(info.getModVersion, info)
        if okV and type(v) == "string" then found = v end
    end
    if found ~= BUILT_FOR then
        installed = off("built for " .. BUILT_FOR .. ", found " .. found)
        return installed
    end
    if type(UIManager) ~= "table" or type(UIManager.getUI) ~= "function" then
        installed = off("UIManager.getUI cannot be replaced")
        return installed
    end
    local real = UIManager.getUI
    local okP = pcall(function() UIManager.getUI = real end)
    if not okP then
        installed = off("UIManager.getUI cannot be replaced")
        return installed
    end
    local Census = PZButter and PZButter.Census
    if type(Census) ~= "table" or type(Census.finish) ~= "function"
            or type(Census.route) ~= "function" then
        installed = off("PZButter.Census missing")
        return installed
    end
    Census.finish()
    local orig = Census.route("OnTick", match)
    if type(orig) ~= "function" then
        installed = off("OnTick handler not found")
        return installed
    end
    local tick = 0
    local function fake() return PZB_VES.view(real(), tick) end
    Events.OnTick.Add(function()
        tick = tick + 1
        UIManager.getUI = fake
        local ok, err = pcall(orig)
        UIManager.getUI = real
        if not ok then error(err, 0) end
    end)
    installed = true
    print(LOG .. "on")
    return true
end

if Events and Events.OnGameStart and Events.OnGameStart.Add then
    Events.OnGameStart.Add(function() PZB_VES.install() end)
end
