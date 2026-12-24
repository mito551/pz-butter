-- DevFnTimes: silent without its file; with it, the named functions are timed and answer as before.
dofile("test/lua/stubs.lua")
local tick, lines, out, clock = nil, nil, {}, 0
print = function(s) out[#out + 1] = s end
getTimestampMs = function() return clock end
getFileReader = function() if not lines then return nil end local i = 0 return { readLine = function() i = i + 1 return lines[i] end, close = function() end } end
Events = { OnTick = { Add = function(fn) tick = fn end } }
local F = "mod/PZButter/42/media/lua/client/PZButter/DevFnTimes.lua"
dofile(F); assert(tick == nil, "no file, no handler")
Fletch = { step = function(a, b) clock = clock + 2 return a + b, nil, "third" end }
local M = { systems = { { update = function(self, x) clock = clock + 1 return x end } } }
require = function(n) return n == "Horse/Manager" and M or nil end
lines = { "# comment", "Fletch.step", "Horse/Manager!systems.1.update", "Nope.fn", "" }
dofile(F); tick()
local a, b, c = Fletch.step(1, 2); assert(a == 3 and b == nil and c == "third", "same answers")
assert(M.systems[1]:update(7) == 7)
clock = clock + 60000; tick()
local all = table.concat(out, "\n")
assert(all:find("not found Nope.fn", 1, true) and all:find("Fletch.step 2 ms, 1 calls, 2000.0 us", 1, true) and all:find("systems.1.update 1 ms, 1 calls", 1, true), all)
