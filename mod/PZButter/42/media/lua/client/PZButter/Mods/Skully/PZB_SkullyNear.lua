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
    local near, find = pzbSkullyNear, pzbSkullyHandler
    if not (near and find and maxDistSq) then return end
    local stock = find()
    if not stock then
        if stock == false then print("[PZButter] Skully's hitbox scan left alone (another version of the mod)") end
        return
    end
    Events.OnPlayerUpdate.Remove(stock)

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
