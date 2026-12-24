if not (PZButter and PZButter.smooth and PZButter.smooth.gradualstress) then return end
-- PZ Butter patch for Gradual Stress: GS-3. Its per-update handler makes about fifteen game calls to find that stress
-- did not move. One Java call answers that; every other update runs the mod's own handler, untouched.
local done = false
Events.OnGameStart.Add(function()
    if done then return end
    done = true
    local function off(why) print("[PZButter_GradualStress] quiet updates off (" .. why .. ")") end
    local GS, C = GradualStress, PZButter.Census
    local quiet = gsStressQuiet
    if not quiet then return off("jar not loaded") end
    if isClient() or isServer() then return off("multiplayer") end
    if not (C and GS and type(GS.ClientContexts) == "table" and type(GS.BaseFloorProviders) == "table"
            and type(GS.getOptions) == "function") then
        return off("target tables not found")
    end
    -- the Java side compares with these values
    if GS.EPSILON ~= 0.00001 or GS.PROCESS_INTERVAL_MINUTES ~= 1.0 or GS.MOD_DATA_KEY ~= "GradualStress"
            or GS.NEW_CHARACTER_PENDING_KEY ~= "GradualStressNewCharacterPending" then
        return off("target constants changed")
    end
    C.finish()
    local stock, why = C.routeByFile("OnPlayerUpdate", "media/lua/client/GradualStress_Controller.lua")
    if not stock then return off("handler not found: " .. tostring(why)) end

    local seen = {}       -- per player: the ledger the mod's own handler last worked on
    local asked, known    -- the withdrawal floor registered now, and the same when it is the mod's own
    Events.OnPlayerUpdate.Add(function(player)
        local opts, ledger = GS.Options, seen[player]
        -- Survivors of other mods are IsoPlayers whose player number is 0 as well. The mod took each one for the player and rebuilt
        -- the player's stress record at every switch, several times a tick. Only somebody's player goes on.
        if not ledger and player and getSpecificPlayer(player:getPlayerNum()) ~= player then return end
        if ledger and opts and opts.Enabled then
            local floors = GS.BaseFloorProviders
            local etw = floors["ETW_Alcoholic.withdrawal"]
            if etw ~= asked then
                asked = etw
                local file = etw and PZButter.Fix.origin(etw)
                known = file and file:find("gradualstress_compatetw.lua", 1, true) and etw or nil
            end
            if quiet(player, ledger, floors, known, opts.SmoothNicotine and true or false, GS.NicotineMaximum or 0) then return end
        end
        stock(player)
        local context = player and GS.ClientContexts[player]
        if player then seen[player] = context and context.state end
    end)
    print("[PZButter_GradualStress] quiet updates on")
end)
