if not (PZButter and PZButter.smooth and PZButter.smooth.gradualstress) then return end
-- TODO: Variant rounds (V-012)
-- PZ Butter fix for Gradual Stress: GS-1. Runtime.updatePlayer as one Java call (GSFix.jar).
require "GradualStress_Runtime"

local R = GradualStress.Runtime
if R.pzbDone then return end
if not PZButter.Fix.owns(R, "updatePlayer", "GradualStress_Runtime.lua") then return end
R.pzbDone = true

if not gsStressUpdate then print("[PZButter_GradualStress] runtime off (jar not loaded)") return end

local orig = R.updatePlayer
local java = gsStressUpdate

function R.updatePlayer(player)
    if not R.primed or not player then return orig(player) end
    local opts = R.options or { Enabled = false }
    local enabled = opts.Enabled == true
    local b = R.baseline
    if type(b) ~= "table" then return orig(player) end
    local soundScale = enabled and opts.SoundStressMultiplier or 1
    local bloodScale = enabled and opts.HemophobicStressMultiplier or 1
    local discomfortScale = enabled and opts.DiscomfortStressMultiplier or 1
    local bSounds, bBlood, bDisc, bDec = b.StressFromSoundsMultiplier, b.StressFromHemophobic, b.StressFromDiscomfort, b.StressDecrease
    if type(soundScale) ~= "number" or type(bloodScale) ~= "number" or type(discomfortScale) ~= "number"
        or type(bSounds) ~= "number" or type(bBlood) ~= "number" or type(bDisc) ~= "number" or type(bDec) ~= "number" then
        return orig(player)
    end
    if java(player, enabled, soundScale, bloodScale, discomfortScale, bSounds, bBlood, bDisc, bDec) then return end
    return orig(player)
end
print("[PZButter_GradualStress] runtime on (java)")
