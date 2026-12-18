-- C-374: a mod that wraps Events.<Name>.Add on top of the census (the Performance Profiler) hands the census its own
-- wrapper, whose file is the profiler's. The census must still file the handler under the mod that registered it.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
dofile(root .. "/test/lua/stubs.lua")
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/HandlerCensus.lua")
local Census = PZButter.Census

local PROFILER = "/mods/modB/42/media/lua/shared/PerformanceProfilerCore.lua"
local MODFILE = "/mods/modA/42/media/lua/client/SMB_QOL_GeneratorRange.lua"
local CENSUS = "/mods/PZButter/42/media/lua/shared/PZButter/HandlerCensus.lua"

-- the call stack the game would show, bottom (index 0) to top
local frames = {}
function getCurrentCoroutine() return "co" end
function getCallframeTop(co) return #frames end
function getCoroutineCallframeStack(co, i) return i end
function getFilenameOfCallframe(i) return frames[i + 1] end

-- the profiler: wraps every Add, the wrapper (and its Add) live in the profiler's file
local ev = Events.LoadGridsquare
local censusAdd = ev.Add
local wrapperOf = {}
local profAdd = function(fn)
    local w = function(...) return fn(...) end
    Stubs.setSource(w, PROFILER, 10)
    wrapperOf[fn] = w
    frames = { MODFILE, PROFILER, CENSUS }
    censusAdd(w)
    frames = {}
end
Stubs.setSource(profAdd, PROFILER, 5)
ev.Add = profAdd

local handler = function() end
Stubs.setSource(handler, MODFILE, 273)
Events.LoadGridsquare.Add(handler)

-- a plain handler of another file, added straight to the census (no wrapper): unchanged behaviour
local plain = function() end
Stubs.setSource(plain, "/mods/modA/other.lua", 1)
frames = { "/mods/modA/other.lua", CENSUS }
censusAdd(plain)
frames = {}

Census.finish()
local got, why = Census.routeByFile("LoadGridsquare", "SMB_QOL_GeneratorRange.lua")
assert(got == wrapperOf[handler], "wrapped handler not found: " .. tostring(why))
assert(Stubs.count("LoadGridsquare", wrapperOf[handler]) == 0, "wrapper still registered with the engine")
local got2 = Census.routeByFile("LoadGridsquare", "other.lua")
assert(got2 == plain, "plain handler lost")

-- no call-stack functions (pz-luajit: getCurrentCoroutine() is nil): no error, closure file as before
Stubs.realPrint("census_wrapped_add_test: ok")
