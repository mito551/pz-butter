if not (PZButter and PZButter.smooth and PZButter.smooth.damnlib) then return end
-- PZ Butter patch for damnlib: the vehicle's armor script runs again only when something it reads has changed since a
-- run that changed nothing. The scripts read part state alone (see ArmorQuiet.java); their rules are not touched.
local done = false
Events.OnGameStart.Add(function()
    if done then return end
    done = true
    local function off(why) print("[PZButter_DamnLib] armor skip off (" .. why .. ")") end
    local armor, parts, same = DAMN and DAMN.Armor, DAMN and DAMN.Parts, pzbArmorSame
    if not same then return off("jar not loaded") end
    if not (armor and type(armor.byVehicleScript) == "table" and type(armor.setPartCondition) == "function") then
        return off("target functions not found")
    end
    if not PZButter.Fix.owns(armor, "runArmorCode", "DAMN_Armor_Client.lua") then return end

    -- A run that wrote or sent anything is never the quiet one, even when the values end up equal.
    local acted = false
    local function watch(t, name)
        local fn = t and t[name]
        if type(fn) ~= "function" then return end
        t[name] = function(...) acted = true return fn(...) end
    end
    watch(armor, "setPartCondition")
    watch(parts, "setContainerAmount")
    watch(KI5, "sendVehicleCommandWrapper")

    same(nil)   -- drops the vehicle of the world before this one
    local stock = armor.runArmorCode
    local quietScript   -- the armor script whose last run wrote and sent nothing
    function armor.runArmorCode(self, player, vehicle)
        local script = armor.byVehicleScript[DAMN.currentVehicleScript]
        -- compares with the values just before that run: equal means the run changed none of them, nor has anything since
        local unchanged = same(vehicle)
        if unchanged and script == quietScript and not DAMN.armorEventDebug then return end
        acted, quietScript = false, nil
        stock(self, player, vehicle)
        if not acted then quietScript = script end
    end
    print("[PZButter_DamnLib] armor skip on")
end)
