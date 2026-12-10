-- modopt-24 3.3: the gate answers only what the target would answer without touching anything; clamp is equal.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local TARGET = (os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600"))
    .. "/3777481047/mods/GradualStress/42/media/lua/shared/GradualStress_Config.lua"
require = function() end
local say = print
local minute, calls, hooks = 100, 0, {}
GradualStress = { Engine = {}, MOD_DATA_KEY = "GS", NEW_CHARACTER_PENDING_KEY = "GSPending", PROCESS_INTERVAL_MINUTES = 1.0 }
local GS = GradualStress
function GS.getWorldMinute() return minute end
function GS.isFinite(v) return type(v) == "number" and v == v and v ~= math.huge and v ~= -math.huge end
local f = io.open(TARGET)
local body = f and f:read("*a"):gsub("\r", ""):match("\nfunction GradualStress%.clamp%(.-\nend")
if f then assert(body, "target clamp not found") assert((loadstring or load)(body))()
else function GS.clamp(v, a, b) return v end end

local data = {}
local player = { isDead = function() return false end, getModData = function() return data end }
function GS.Engine.processPlayer(p, opts, now)
    calls = calls + 1
    if not opts or not opts.Enabled then return nil, false end
    data.GS = data.GS or { lastWorldMinute = now or minute }
    now = now or minute
    local s = data.GS
    if now - s.lastWorldMinute < 1 and now >= s.lastWorldMinute then return s, false end
    s.lastWorldMinute = now
    return s, now >= s.lastWorldMinute
end
Events = { OnCreatePlayer = { Add = function(fn) hooks.create = fn end }, OnPlayerDeath = { Add = function(fn) hooks.death = fn end } }
local stockClamp = GS.clamp
print = function() end
PZButter = PZButter or {}; PZButter.smooth = { gradualstress = true }; PZButter.Fix = { owns = function(t, n) return type(t) == "table" and type(t[n]) == "function" end }
dofile(root .. "/mod/PZButter/42/media/lua/shared/PZButter/Mods/GradualStress/PZB_GS_Engine.lua")
print = say
local run = GS.Engine.processPlayer
local on = { Enabled = true }
local s = run(player, on); assert(calls == 1)
minute = 100.9; local a, p = run(player, on); assert(a == s and p == false and calls == 1, "inside the minute: gated")
minute = 101.0; a, p = run(player, on); assert(calls == 2 and p == true, "a minute passed")
minute = 100.5; run(player, on); assert(calls == 3, "time went back: the target decides")
minute = 101.1; data.GSPending = true; run(player, on); assert(calls == 4, "new character pending")
data.GSPending = nil; data.GS = { lastWorldMinute = 101.1 }; run(player, on); assert(calls == 5, "another ledger")
run(player, on); assert(calls == 5)
hooks.create(); run(player, on); assert(calls == 6, "forgotten on create")
run(player, { Enabled = false }); assert(calls == 7, "disabled passes through")
if body then assert(GS.clamp ~= stockClamp, "clamp swapped after its check") end
say("gradualstress_engine_test ok")
