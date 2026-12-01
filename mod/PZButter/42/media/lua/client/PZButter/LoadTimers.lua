-- PZ Butter dev timers (modopt-24 1.3, 1.7, 1.9): what the main menu screens, the map zones and the XEG
-- front-screen parts cost. Off unless the file Zomboid/Lua/PZButter_loadtimers.on exists. Logs only.
local ok, marker = pcall(getFileReader, "PZButter_loadtimers.on", false)
if not (ok and marker) then return end
pcall(function() marker:close() end)

local unpack = unpack or table.unpack
local function log(text) print("[PZButter] loadtimer " .. text) end

-- wraps owner[name]; report(ms) runs after each call
local function timed(owner, name, report)
    local fn = owner and owner[name]
    if type(fn) ~= "function" then return false end
    owner[name] = function(...)
        local from = getTimestampMs()
        local result = { fn(...) }
        report(getTimestampMs() - from, ...)
        return unpack(result)
    end
    return true
end

local SCREENS = {
    "MainOptions", "ModSelector", "CharacterCreationMain", "CharacterCreationProfession", "ServerSettingsScreen",
    "MultiplayerUI", "WorkshopSubmitScreen", "ServerWorkshopItemScreen", "CreditsScreen", "SandboxOptionsScreen",
    "LoadGameScreen", "NewGameScreen", "WorldSelect", "MapSpawnSelect", "CoopOptionsScreen", "InviteFriends",
    "ServerConnectPopup", "BootstrapConnectPopup", "ConnectToServer", "ISScoreboard", "ISTermsOfServiceUI",
}

-- reloadLuaFile inside doMapZones: the compile and run share of the map zone load
local zonesMs, zonesFiles, inZones = 0, 0, false
local reload = reloadLuaFile
local function wrapZones()
    local stock = doMapZones
    if type(stock) ~= "function" then return end
    doMapZones = function(...)
        zonesMs, zonesFiles, inZones = 0, 0, true
        local from = getTimestampMs()
        local stockReload = reloadLuaFile
        reloadLuaFile = function(...)
            local at = getTimestampMs()
            local result = { reload(...) }
            zonesMs, zonesFiles = zonesMs + (getTimestampMs() - at), zonesFiles + 1
            return unpack(result)
        end
        local done, err = pcall(stock, ...)
        reloadLuaFile, inZones = stockReload, false
        log("doMapZones " .. (getTimestampMs() - from) .. " ms, of it reloadLuaFile " .. zonesMs .. " ms for " .. zonesFiles .. " files")
        if not done then error(err, 0) end
    end
end

local installed = false
local function install()
    if installed then return end
    installed = true
    for _, name in ipairs(SCREENS) do
        timed(_G[name], "create", function(ms) log("create " .. name .. " " .. ms .. " ms") end)
    end
    local FE = XEG and XEG.FE
    if FE and FE.parts then
        for id, part in pairs(FE.parts) do
            timed(part, "attach", function(ms) log("XEG attach " .. tostring(id) .. " " .. ms .. " ms") end)
        end
    end
    log("on")
end

-- after every client file has loaded, before the main menu is built
Events.OnGameBoot.Add(install)
-- server files are read again for each world, so doMapZones is wrapped each time the world starts to load
Events.OnInitGlobalModData.Add(wrapZones)
