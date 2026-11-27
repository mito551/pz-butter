dofile("test/lua/stubs.lua")
local F = "mod/PZButter_EvolvingTraitsWorld/42/media/lua/shared/ETW_PerfVersion.lua"
local function run(v, noFn, noInfo)
    Stubs.prints = {}
    getModInfoByID = nil
    if not noFn then
        getModInfoByID = function(id) assert(id == "EvolvingTraitsWorld") if noInfo then return nil end return { getModVersion = function() return v end } end
    end
    dofile(F)
    return Stubs.prints
end
assert(#run("14.6.4") == 0, "sameVersionSilent")
local p = run("14.7.0")
assert(#p == 1 and p[1]:find("PZButter_EvolvingTraitsWorld", 1, true) and p[1]:find("14.7.0", 1, true)
    and p[1]:find("14.6.4", 1, true) and p[1]:find("WARNING", 1, true), "otherVersionWarns")
assert(#run(nil, false, true) == 0, "noModInfoSilent")
assert(#run(nil, true) == 0, "noFunctionSilent")
Stubs.realPrint("ok")
