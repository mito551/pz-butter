-- PZButter.Fix.owns: true only while the function still comes from the expected file.
local root = os.getenv("PZB_ROOT") or "."
PZButter = {}
local from = "C:\\mods\\x\\42\\media\\lua\\client\\Target.lua"
function getFilenameOfClosure() return from end
local said = {}
local real = print
print = function(s) said[#said + 1] = s end
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/Fix.lua")
local t = { f = function() end }
assert(PZButter.Fix.owns(t, "f", "Target.lua"), "own file")
assert(not PZButter.Fix.owns(t, "g", "Target.lua"), "missing function")
assert(not PZButter.Fix.owns(t, "f", "Other.lua"), "another mod's wrapper")
assert(said[1] == "[PZButter] g: off (missing function)" and said[2]:find("off (patched by", 1, true), "says why")
real("fix_owns_test ok")
