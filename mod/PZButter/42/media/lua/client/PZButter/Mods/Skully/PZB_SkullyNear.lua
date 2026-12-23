-- SkullysZombieCollision: every 200 ms it reads the state of every zombie in the cell, then drops the far ones. While its handler
-- runs, the global getPlayer it asks answers a stand-in whose cell lists only the zombies it would keep (pzbutter.SkullyNear).
if not PZButter then return end

local maxDistSq
Events.OnInitGlobalModData.Add(function()   -- when the mod reads it; a later change does not reach the mod either
    local dist = SandboxVars.ZCollision and SandboxVars.ZCollision.MaxDistanceFromPlayer or 6
    maxDistSq = dist * dist
end)

local done = false
Events.OnGameStart.Add(function()
    if done or not PZButter.setting("modEventFilters") then return end
    done = true
    local C, near, known = PZButter.Census, pzbSkullyNear, pzbSkullyKnown
    if not (C and near and known and maxDistSq) then return end
    C.finish()
    local ours = false
    local stock, why = C.route("OnPlayerUpdate", function(entry)
        local file = entry.file and entry.file:gsub("\\", "/"):lower()
        if not file or file:sub(-26) ~= "/zombiehitboxcollision.lua" then return false end
        ours = true
        return known(entry.fn)
    end)
    if not stock then
        if ours then print("[PZButter] Skully's hitbox scan left alone (" .. tostring(why) .. ")") end
        return
    end

    local who
    local cell = { getZombieList = function() return near(who, maxDistSq) or who:getCell():getZombieList() end }
    local standIn = {
        isDead = function() return who:isDead() end,
        getX = function() return who:getX() end,
        getY = function() return who:getY() end,
        getPlayerNum = function() return who:getPlayerNum() end,
        getCell = function() return who:getCell() and cell end,
    }
    local function answer() return standIn end
    Events.OnPlayerUpdate.Add(function(player)
        local real = getPlayer
        who = real()
        if not who then return stock(player) end
        getPlayer = answer
        local ok, err = pcall(stock, player)
        getPlayer = real
        if not ok then error(err, 0) end
    end)
    print("[PZButter] Skully's hitbox scan reads near zombies only")
end)
