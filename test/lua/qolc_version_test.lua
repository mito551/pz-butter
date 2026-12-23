dofile("test/lua/stubs.lua")
local F = "mod/PZButter_QoLCompendium/42/media/lua/shared/PZB_QoLC_Version.lua"
local function run(v, noFn, noInfo)
    Stubs.prints = {}
    getModInfoByID = nil
    if not noFn then
        getModInfoByID = function(id) assert(id == "QoLCompendium") if noInfo then return nil end return { getModVersion = function() return v end } end
    end
    dofile(F)
    return Stubs.prints
end
assert(#run("1.6.10") == 0, "sameVersionSilent")
local p = run("1.7.0")
assert(#p == 1 and p[1]:find("PZButter_QoLCompendium", 1, true) and p[1]:find("1.7.0", 1, true) and p[1]:find("1.6.10", 1, true) and p[1]:find("WARNING", 1, true), "otherVersionWarns")
assert(#run(nil, false, true) == 0, "noModInfoSilent")
assert(#run(nil, true) == 0, "noFunctionSilent")
Stubs.realPrint("ok")
