-- C-207: AutoProtect queue-shape sentinel equivalence harness.
-- The override (CompanionDogs_AutoProtect.lua) must answer exactly like stock
-- CompanionDogs_AutoProtect.lua on every scenario EXCEPT the known-lossy
-- same-shape middle splice (first/last refs and count unchanged), which the
-- sentinel cannot see — that is the documented kill criterion, measured
-- in-game by R-229 (hit rate below ~80% turns the sentinel off).
-- Each scenario runs twice with fresh state: once driving the stock handler,
-- once the override; the "setprotectactive" request logs must match.
-- Run from PZButter_CompanionDogs/: lua tools/test/ap_sentinel_harness.lua

local W = (os.getenv("PZ_WORKSHOP") or (os.getenv("HOME") .. "/.steam/steam/steamapps/workshop/content/108600"))
  .. "/3740052292/mods/CompanionDogs/42/media/lua/client/CompanionDogs_AutoProtect.lua"
local O = "42/media/lua/client/CompanionDogs_AutoProtect.lua"

local results, failures = {}, 0
local function check(name, ok, detail)
  results[#results + 1] = (ok and "PASS " or "FAIL ") .. name .. ((not ok and detail) and ("  " .. tostring(detail)) or "")
  if not ok then failures = failures + 1 end
end

-- shared stubs -------------------------------------------------------------
local CD  -- rebuilt per scenario
local registered -- rebuilt per scenario (per-load recorders)

local function makePlayer(pn, state)
  local p = {
    pn = pn, queue = nil,
    asleep = false, reading = false, sit = false, npc = false,
  }
  function p:getPlayerNum() return self.pn end
  function p:isAsleep() return self.asleep end
  function p:isReading() return self.reading end
  function p:isSitOnGround() return self.sit end
  function p:isNpc() return self.npc end
  state = state or {}
  p.asleep, p.reading, p.sit = state.asleep or false, state.reading or false, state.sit or false
  return p
end

Events = { OnPlayerUpdate = {}, OnTick = {} }
ISTimedActionQueue = { getTimedActionQueue = function(p) return p.queue end }
isClient = function() return true end
isServer = function() return false end

local function makeAction(t)
  return { Type = t, setTimer = function() end }
end

-- load one variant fresh; returns its registered OnPlayerUpdate function
local function loadVariant(path)
  registered = nil
  CD = {
    evAdd = function(ev, fn, key)
      registered = { fn = fn, key = key }
    end,
    AUTO_PROTECT_ACTIONS = { Crafting = true, Cooking = true },
    autoProtectEnabled = function() return true end,
    getCompanionAnimal = function(p) return p.dog end,
    getAutoProtect = function() return true end,
    worldMinutes = function() return 100 end, -- constant: one send per "on" episode
    request = function(cmd, dog, opts, p) -- upstream dot-call: CD.request(cmd, ...)
      table.insert(CompanionDogs.log, cmd .. (opts.off and ":off" or ":on"))
    end,
    log = {},
  }
  CompanionDogs = CD -- both files do `CompanionDogs = CompanionDogs or {}`
  assert(loadfile(path))()
  return registered.fn, registered.key
end

local function runScenario(steps, variantPath)
  local fn = loadVariant(variantPath)
  local P = makePlayer(0)
  P.dog = { name = "rex" }
  CD.log = {}
  for _, step in ipairs(steps) do
    step(P) -- mutate the world, then tick the handler (interleaved)
    fn(P)
  end
  return CD.log
end

-- step helpers: table steps mutate the world, then the handler runs
local function appendBlocking(P) P.queue = P.queue or { queue = {} }; table.insert(P.queue.queue, makeAction("Crafting")) end
local function appendPlain(P) P.queue = P.queue or { queue = {} }; table.insert(P.queue.queue, makeAction("WalkAround")) end
local function popAction(P)
  if P.queue and P.queue.queue and #P.queue.queue > 0 then table.remove(P.queue.queue, #P.queue.queue) end
end
local function cancelAll(P) if P.queue then P.queue.queue = {} end end
local function dropQueue(P) P.queue = nil end
local function freshQueue(P) P.queue = { queue = {} } end
-- the known-lossy case: 3+ items, swap the MIDDLE one (first/last/count unchanged)
local function spliceMiddleBlockOn(P)
  if P.queue and #P.queue.queue >= 3 then P.queue.queue[2] = makeAction("Cooking") end
end
local function spliceMiddleBlockOff(P)
  if P.queue and #P.queue.queue >= 3 then P.queue.queue[2] = makeAction("WalkAround") end
end
-- timer-set without a Type change: the sentinel's cached answer stays correct
local function retimer(P) if P.queue and P.queue.queue[1] then P.queue.queue[1].timer = 5 end end

local scenarios = {
  { name = "idle empty",           steps = { freshQueue } },
  { name = "nil queue",            steps = { function() end } },
  { name = "append blocking",      steps = { appendBlocking } },
  { name = "append then pop",      steps = { appendBlocking, popAction } },
  { name = "append two, pop one",  steps = { appendBlocking, appendPlain, popAction } },
  { name = "cancel clears",        steps = { appendBlocking, appendPlain, cancelAll } },
  { name = "queue dropped",        steps = { appendBlocking, dropQueue } },
  { name = "queue recreated",      steps = { appendBlocking, freshQueue, appendPlain } },
  { name = "plain only",           steps = { appendPlain, appendPlain } },
  { name = "no Type actions",      steps = { function(P) P.queue = { queue = { {} } } end } },
  { name = "timer set same type",  steps = { appendBlocking, retimer } },
  { name = "asleep overrides",     steps = { function(P) P.asleep = true end, appendBlocking } },
  { name = "sit then queue grows", steps = { function(P) P.sit = true end, appendBlocking, popAction } },
  { name = "blocking then cancel", steps = { appendBlocking, popAction, cancelAll, appendPlain } },
  -- KNOWN MISS: blocking action sits in the MIDDLE, 3 items; swapping it for a
  -- plain action leaves first/last/count identical -> the sentinel keeps the
  -- stale answer until the next shape change. Asserted separately below.
  { name = "known-miss middle splice", steps = { appendPlain, appendBlocking, appendPlain, spliceMiddleBlockOff }, expectDiff = true },
}

-- equivalence --------------------------------------------------------------
for _, s in ipairs(scenarios) do
  local a = runScenario(s.steps, W)
  local b = runScenario(s.steps, O)
  local same = #a == #b
  if same then
    for i = 1, #a do if a[i] ~= b[i] then same = false; break end end
  end
  if s.expectDiff then
    check(s.name .. " [known miss]", not same,
      same and "override unexpectedly matched stock on the lossy case" or nil)
  else
    check(s.name, same, "stock=" .. table.concat(a, ",") .. " override=" .. table.concat(b, ","))
  end
end

-- sentinel self-correction after a known miss ------------------------------
do
  local a = runScenario({ appendPlain, appendBlocking, appendPlain, spliceMiddleBlockOff, popAction }, W)
  local b = runScenario({ appendPlain, appendBlocking, appendPlain, spliceMiddleBlockOff, popAction }, O)
  check("self-corrects after known miss", #a == #b and a[#a] == b[#b],
    "stock=" .. table.concat(a, ",") .. " override=" .. table.concat(b, ","))
end

-- counters + stats surface -------------------------------------------------
do
  local fn = loadVariant(O)
  local P = makePlayer(0); P.dog = { name = "rex" }
  local i = 0
  while i < 12 do i = i + 1; if i == 6 then appendBlocking(P) end; if i == 9 then popAction(P) end; fn(P) end
  check("hit counter fires", _G.PZB_CD_AutoProtect_stats():find("hits=([1-9])") ~= nil, _G.PZB_CD_AutoProtect_stats())
  check("miss counter fires", _G.PZB_CD_AutoProtect_stats():find("misses=([1-9])") ~= nil, _G.PZB_CD_AutoProtect_stats())
end

-- stock-fallback path: sentinel disabled via config walks fully -------------
do
  CD_PerfPatchConfig = { apSentinel = false }
  local a = runScenario({ appendBlocking, retimer, popAction }, W)
  local b = runScenario({ appendBlocking, retimer, popAction }, O)
  local same = #a == #b
  if same then
    for i = 1, #a do if a[i] ~= b[i] then same = false; break end end
  end
  check("apSentinel=false falls back to stock walk", same, "stock=" .. table.concat(a, ",") .. " override=" .. table.concat(b, ","))
  CD_PerfPatchConfig = nil
end

for _, r in ipairs(results) do print(r) end
print(failures == 0 and "ALL PASS (" .. #results .. " checks)" or (failures .. " FAILURES"))
os.exit(failures == 0 and 0 or 1)
