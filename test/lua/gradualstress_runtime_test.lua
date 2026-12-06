dofile("test/lua/stubs.lua")
local F = "mod/PZButter/42/media/lua/shared/PZButter/Mods/GradualStress/PZB_GS_Runtime.lua"
function require() end
local function printed(s) for _, l in ipairs(Stubs.prints) do if l:find(s, 1, true) then return true end end end

local origCalls, javaArgs, javaRet
local R
local function setup(noJar)
    origCalls, javaArgs, javaRet = 0, nil, true
    R = { primed = true,
        baseline = { StressDecrease = 1, StressFromSoundsMultiplier = 2, StressFromDiscomfort = 3, StressFromHemophobic = 4 },
        options = { Enabled = true, SoundStressMultiplier = 5, HemophobicStressMultiplier = 6, DiscomfortStressMultiplier = 7 } }
    R.updatePlayer = function(p) origCalls = origCalls + 1 end
    GradualStress = { Runtime = R }
    gsStressUpdate = nil
    if not noJar then gsStressUpdate = function(...) javaArgs = { n = select("#", ...), ... } return javaRet end end
    Stubs.prints = {}
    PZButter = PZButter or {}; PZButter.smooth = { gradualstress = true }; PZButter.Fix = { owns = function(t, n) return type(t) == "table" and type(t[n]) == "function" end }
    dofile(F)
end
local function same(got, want) assert(got and got.n == #want); for i = 1, #want do assert(got[i] == want[i], "arg " .. i) end end

local P = {}
setup(); R.updatePlayer(P)
same(javaArgs, { P, true, 5, 6, 7, 2, 4, 3, 1 }); assert(origCalls == 0, "passesScalesWhenEnabled / javaTrueSkipsOriginal")

setup(); R.options.Enabled = false; R.updatePlayer(P)
same(javaArgs, { P, false, 1, 1, 1, 2, 4, 3, 1 })
setup(); R.options = nil; R.updatePlayer(P)
same(javaArgs, { P, false, 1, 1, 1, 2, 4, 3, 1 })

setup(); javaRet = false; R.updatePlayer(P); assert(origCalls == 1, "javaFalseFallsBack")
setup(); R.primed = false; R.updatePlayer(P); assert(origCalls == 1 and javaArgs == nil, "notPrimedGoesToOriginal")
setup(); R.updatePlayer(nil); assert(origCalls == 1 and javaArgs == nil, "nilPlayerGoesToOriginal")
setup(); R.options.SoundStressMultiplier = "x"; R.updatePlayer(P); assert(origCalls == 1 and javaArgs == nil, "nonNumberOptionGoesToOriginal")

setup(true)
local stub = R.updatePlayer
assert(printed("runtime off (jar not loaded)"))
R.updatePlayer(P); assert(origCalls == 1, "noJarLeavesOriginal")
setup(); assert(printed("runtime on (java)"))
Stubs.realPrint("ok")
