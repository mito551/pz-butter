-- modDamnlib: the armor script is left out only after a run that changed nothing, while its values stay the same.
dofile("test/lua/stubs.lua")
local start, runs, act, value, kept
PZButter = { smooth = { damnlib = true }, Fix = { owns = function(t, n) return type(t[n]) == "function" end } }
Events = { OnGameStart = { Add = function(fn) start = fn end } }
pzbArmorSame = function(v) if v == nil then kept = nil return false end local s = kept == value kept = value return s end
KI5 = { sendVehicleCommandWrapper = function() end }
local function script() runs = runs + 1 if act then act() end end
local function setup()
    runs, act, value, kept = 0, nil, 1, nil
    DAMN = { currentVehicleScript = "car", Parts = { setContainerAmount = function() end },
        Armor = { byVehicleScript = { car = script }, setPartCondition = function() end } }
    function DAMN.Armor:runArmorCode(p, v) DAMN.Armor.byVehicleScript[DAMN.currentVehicleScript](p, v) end
    dofile("mod/PZButter/42/media/lua/client/PZButter/Mods/DamnLib/PZB_DamnArmor.lua")
    start()
end
local function step() DAMN.Armor:runArmorCode("p", "v") return runs end

setup(); assert(step() == 1); assert(step() == 1 and step() == 1, "nothing changed: left out")
value = 2; assert(step() == 2, "a part changed"); assert(step() == 2)
setup(); act = function() value = value + 1 end; step(); assert(step() == 2 and step() == 3, "a run that changed a part is followed by another")
setup(); act = function() if runs == 1 then value = 9 end end; step(); assert(step() == 2 and step() == 2, "one change, one more run, then quiet")
setup(); act = function() DAMN.Armor:setPartCondition("x", 1) end; step(); assert(step() == 2, "a write that leaves equal values is not quiet")
setup(); act = function() KI5:sendVehicleCommandWrapper() end; step(); assert(step() == 2, "a command sent is not quiet")
setup(); step(); DAMN.Armor.byVehicleScript.car = function() runs = runs + 10 end; assert(step() == 11, "another script for the car")
setup(); step(); DAMN.armorEventDebug = true; assert(step() == 2, "the mod's debug output keeps running")
