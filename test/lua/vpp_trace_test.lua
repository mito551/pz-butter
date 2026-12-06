-- P1 of PZButter_ViewpointPhysicsProps: the target's trail is off in normal play, on in debug mode and for admins.
dofile("test/lua/stubs.lua")
local FILE = "mod/PZButter/42/media/lua/client/PZButter/Mods/ViewpointPhysicsProps/PZB_VPP_Trace.lua"

local function run(debug, admin, api)
    local calls, started = {}, nil
    Stubs.prints = {}
    Events.OnGameStart = { Add = function(f) started = f end }
    VPP_traceOn = api ~= false and function(v) calls[#calls + 1] = v; return v end or nil
    isDebugEnabled = function() return debug end
    isAdmin = function() return admin end
    PZButter = { smooth = { viewpointphysicsprops = true } }
    dofile(FILE)
    started()
    return calls
end

local c = run(false, false) -- traceOffInPlay
assert(#c == 1 and c[1] == false, "traceOffInPlay")
assert(#run(true, false) == 0, "traceStaysOnInDebug")
assert(#run(false, true) == 0, "traceStaysOnForAdmin")

run(false, false, false) -- missingApi
local off = 0
for _, line in ipairs(Stubs.prints) do if line:find("P1 off", 1, true) then off = off + 1 end end
assert(off == 1, "missingApi")
Stubs.realPrint("vpp_trace_test ok")
