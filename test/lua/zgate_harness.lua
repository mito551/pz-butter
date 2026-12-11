-- STALE (2026-12-11): written for the pre-memo gate; the shipped ZombieGate.lua now wraps VSMPolicy/VSMMorphPolicy.assignZombie. Paths are fixed, the stub world still needs Policy modules (see docs/todo/code.txt C-276).
-- V-041 sealed evaluator for PZB_SM_ZombieGate.lua (the per-zombie-tick gate).
-- Part 1 equivalence: the gated world must end every tick with the same VSM_* and
-- ProjectALife* mod-data state as a stock world that calls both handlers every update,
-- under a scripted mix of state changes (stable, id flip, shape change, sandbox gen
-- bump, a-life takeover, profession edge, route not found, version mismatch, no census).
-- Part 2 benchmark: per-zombie-update microseconds for gate vs stock handlers,
-- scenarios: stable-heavy, 5 % churn, profession edge. Median of 5 passes.
-- Run from the repo root: lua test/lua/zgate_harness.lua
local FILE = "mod/PZButter/42/media/lua/client/PZButter/Mods/SizeMatter/ZombieGate.lua"
local HEIGHT = "ZomboidTest1_HeightCm_v1"

local results, failures = {}, 0
local function check(name, ok, detail)
  results[#results + 1] = (ok and "PASS " or "FAIL ") .. name .. ((not ok) and ("  " .. tostring(detail)) or "")
  if not ok then failures = failures + 1 end
end

local function clone(t)
  local c = {}
  for k, v in pairs(t) do c[k] = v end
  return c
end

-- ---- stub world ------------------------------------------------------------
local function makeZombie(id, female, s)
  local z = { state = clone(s) }
  z.state.id, z.state.female = id, female
  z.md = {}
  function z:getModData() return self.md end
  function z:getPersistentOutfitID() return self.state.id end
  function z:isFemale() return self.state.female end
  return z
end

-- deterministic handlers: writes are pure functions of z.state (idempotent while stable).
-- Modeling assumption (mirrors the real VSM mod): every body/shape field the gate snapshots
-- is derived from the zombie's outfit id / sex, which the gate also reads live — so any
-- state change flows through pzb1/pzb2. Independently mutating shape fields is not
-- representable and is NOT tested (the gate cannot see them without a handler run).
-- Calibrated body: t20SM measures ~45 ms/s of handler Lua over ~4-5k zombie-updates/s,
-- i.e. ~10 us per handler call — far more than the gate's ~0.3 us skip path. Without this,
-- the stub handlers are cheaper than the gate and a degenerate "no gate" variant would win
-- the benchmark. Allocation-free (no tables, no strings) so GC pauses do not pollute the
-- spread; identical in both worlds, so equivalence is unaffected; absolute numbers are
-- interpreter-bound (harness runs plain lua, the game runs LuaJIT).
local HANDLER_WORK = 400
local function handlerWork()
  local acc = 0
  for k = 1, HANDLER_WORK do
    acc = acc + (k * 7) % 13
  end
  return acc
end

local function makeHandlers()
  local calls = { alife = 0, morph = 0 }
  local function alife(z)
    calls.alife = calls.alife + 1
    local md = z:getModData()
    handlerWork()
    md.ProjectALifeOwned = z.state.owned and true or nil
    md.ProjectALifeActor = z.state.actor and true or nil
  end
  local function morph(z)
    calls.morph = calls.morph + 1
    handlerWork()
    local md = z:getModData()
    local st = z.state
    md.VSM_BodyShape = st.female and "atlas_female" or "atlas_male"
    md.VSM_Muscular = st.female and 1 or 0
    md[HEIGHT] = st.female and 165 or 175
    md.VSM_Details = 5
    md.VSM_MorphZombieToken = st.s7
    md.VSM_ProfessionMorphToken = st.s8
    md.VSM_ZombieProfile, md.VSM_ZombieProfileSlot = st.s9, st.s10
  end
  return { alife = alife, morph = morph, calls = calls }
end

local REG = {} -- filled per load: { {file=..., fn=...} }

-- stub Census: route(event, pred) -> first handler whose predicate accepts the file tag
local function makeCensus()
  return {
    finish = function() end,
    route = function(_, pred)
      for _, h in ipairs(REG) do
        if pred({ file = h.file }) then return h.fn end
      end
      return nil, "not-found"
    end,
  }
end

local function evlist()
  local l = {}
  function l.Add(f) l[#l + 1] = f end
  return l
end

-- loads the real gate file into a fresh env; returns the env with events collected
local function loadGateEnv()
  REG = {
    { file = "/shared/vsmalifeevents.lua", fn = nil }, -- fn filled after makeHandlers
    { file = "/client/vsmmorphzombies.lua", fn = nil },
  }
  local handlers = makeHandlers()
  REG[1].fn, REG[2].fn = handlers.alife, handlers.morph
  local env
  env = {
    PZButter = { Census = makeCensus() },
    Events = { OnGameStart = evlist(), OnTick = evlist(), OnZombieUpdate = evlist() },
    isClient = function() return false end,
    isServer = function() return false end,
    getModInfoByID = function(_) return { getModVersion = function() return "0.4.4" end } end,
    getTimestampMs = function() return env.ms + 1 end,
    SandboxVars = { ViewpointSizeMatters = { ZombieA = "1", ZombieB = "2", FunMode = true } },
    require = function(name)
      if name == "VSMZombieProfession" then
        return { enabled = function() return env.profMode == true end }
      end
      return nil
    end,
    type = type, tostring = tostring, pairs = pairs, ipairs = ipairs,
    table = { sort = table.sort, concat = table.concat },
    string = { find = string.find, sub = string.sub },
    pcall = pcall, print = function() end, setmetatable = setmetatable,
  }
  env._G = env
  env.ms = 1000
  local chunk = loadfile(FILE, "t", env)
  if not chunk then error("cannot load " .. FILE) end
  chunk()
  return { env = env, handlers = handlers }
end

local function fireList(list, ...)
  for _, f in ipairs(list) do f(...) end
end

local function install(w)
  fireList(w.env.Events.OnGameStart)
end

-- stable state template for a plain zombie
local function baseState()
  return { s3 = "atlas_male", s4 = 0, s5 = 175, s6 = 5, s7 = "tok1", s8 = "prof1", s9 = "face1", s10 = 1 }
end

-- one driver step for both worlds; step(ticks, world) applies state changes at scripted ticks
local function scriptStep(tick, zombies)
  -- all scripted changes flow through id/female/owned: per the modeling comment above,
  -- shape fields derive from those, so this is the only state the gate can see.
  if tick == 10 then zombies[2].state.id = "outfitB" end
  if tick == 20 then zombies[3].state.female = true end
  if tick == 30 then zombies[1].state.owned = true end
  if tick == 44 then zombies[4].state.id = "outfitC" end
end

local function snapMd(md)
  return {
    ProjectALifeOwned = md.ProjectALifeOwned, ProjectALifeActor = md.ProjectALifeActor,
    s3 = md.VSM_BodyShape, s4 = md.VSM_Muscular, s5 = md[HEIGHT], s6 = md.VSM_Details,
    s7 = md.VSM_MorphZombieToken, s8 = md.VSM_ProfessionMorphToken,
    s9 = md.VSM_ZombieProfile, s10 = md.VSM_ZombieProfileSlot,
  }
end

local function mdEqual(a, b, i, tick)
  local sa, sb = snapMd(a.md), snapMd(b.md)
  for k, v in pairs(sa) do
    if v ~= sb[k] then return false, ("zombie %d tick %d field %s: %s vs %s"):format(i, tick, k, tostring(v), tostring(sb[k])) end
  end
  return true
end

-- build two driven worlds; mode gates how the stock world runs handlers
local function runScenarios(zDefs, ticks, samplerTicks)
  local gw = loadGateEnv()
  install(gw)
  local gate = gw.env.Events.OnZombieUpdate[#gw.env.Events.OnZombieUpdate]
  local gz, sz = {}, {}
  for i, d in ipairs(zDefs) do
    gz[i] = makeZombie(d[1], d[2], d[3])
    sz[i] = makeZombie(d[1], d[2], d[3])
  end
  local mismatch
  for tick = 1, ticks do
    scriptStep(tick, gz, false); scriptStep(tick, sz, true)
    if gw.env.SandboxVarsBumpTick == tick then
      gw.env.SandboxVars.ViewpointSizeMatters.ZombieB = "changed"
    end
    -- the game fires OnTick every tick; the sampler's own counter relies on that cadence
    fireList(gw.env.Events.OnTick)
    for i = 1, #gz do
      if gate then gate(gz[i]) end
      gw.handlers.alife(sz[i]); gw.handlers.morph(sz[i])
    end
    for i = 1, #gz do
      local ok, why = mdEqual(gz[i], sz[i], i, tick)
      if not ok then mismatch = (mismatch and (mismatch .. "; ") or "") .. why end
    end
  end
  return { gate = gate, gw = gw, gz = gz, sz = sz, mismatch = mismatch,
    gateCalls = gw.handlers.calls, -- gate-world handler calls are not counted directly;
    -- count via stock-world calls minus expected skips is not needed: equivalence is md equality
  }
end

-- ---- part 1: equivalence scenarios ------------------------------------------
local TCK = 70
local defs = {
  { "outfitA", false, baseState() },
  { "outfitA", false, baseState() },
  { "outfitA", false, baseState() },
  { "outfitA", false, baseState() },
}
local r = runScenarios(defs, TCK, 60)
check("equivalence: md state matches stock every tick", r.mismatch == nil, r.mismatch)
check("equivalence: gate is registered", r.gate ~= nil)

-- gen bump: mutate sandbox at tick 15 equivalent (drive directly)
do
  local gw = loadGateEnv(); install(gw)
  local gate = gw.env.Events.OnZombieUpdate[#gw.env.Events.OnZombieUpdate]
  local z = makeZombie("o", false, baseState())
  local callsAt60
  for tick = 1, 130 do
    if tick == 20 then gw.env.SandboxVars.ViewpointSizeMatters.ZombieB = "bumped" end
    fireList(gw.env.Events.OnTick) -- every game tick, like the real event
    gate(z)
    if tick == 60 then callsAt60 = gw.handlers.calls.alife end
  end
  -- observable contract: after a sandbox change the handlers must run again (no stale skip);
  -- the internal bookkeeping counter is not part of the contract
  check("gen bump: handlers resume after sandbox change", gw.handlers.calls.alife > (callsAt60 or 0),
    ("calls %d -> %d"):format(callsAt60 or -1, gw.handlers.calls.alife))
end

-- profession edge: token changes every call while profile stays nil -> never skipped
do
  local gw = loadGateEnv(); gw.env.profMode = true; install(gw)
  local gate = gw.env.Events.OnZombieUpdate[#gw.env.Events.OnZombieUpdate]
  local z = makeZombie("o", false, { s3 = "a", s4 = 0, s5 = 175, s6 = 5, s7 = nil, s8 = nil, s9 = nil, s10 = 1 })
  -- morph stub writes s8 from state; make the "handler" churn the token itself: emulate by
  -- changing state.s8 before each call (the real handler would)
  for tick = 1, 20 do
    z.state.s8 = "tok" .. tick
    gate(z)
  end
  -- observable contract: a profession-token zombie is never skipped while its token churns
  check("prof edge: never skipped while token churns", gw.handlers.calls.morph == 20,
    "morph calls " .. gw.handlers.calls.morph)
end

-- route not found (morph): the gate's install registers the found handler raw and no gate
do
  local w = loadGateEnv()
  w.env.PZButter.Census.route = function(_, pred)
    if pred({ file = "/client/vsmmorphzombies.lua" }) then return nil, "not-found" end
    for _, h in ipairs(REG) do
      if pred({ file = h.file }) then return h.fn end
    end
    return nil, "not-found"
  end
  install(w)
  check("route not-found (morph): alife registered raw, no gate", #w.env.Events.OnZombieUpdate == 1, tostring(#w.env.Events.OnZombieUpdate))
end

-- version mismatch / no census: gate off, nothing registered
do
  local w = loadGateEnv()
  w.env.getModInfoByID = function(_) return { getModVersion = function() return "0.4.5" end } end
  install(w)
  check("version mismatch: nothing registered", #w.env.Events.OnZombieUpdate == 0)
end
do
  local w = loadGateEnv()
  w.env.PZButter.Census = nil
  install(w)
  check("no census: nothing registered", #w.env.Events.OnZombieUpdate == 0)
end

-- ---- part 2: benchmark -------------------------------------------------------
-- mode "gate": the installed gate. mode "stock": both handlers every call (the reference
-- the gate must beat; cheap stubs, so stock ≈ 2× handler cost, but it anchors the scale).
local function bench(scenario, n, ticks, setup, mode)
  -- n zombies, ticks updates; returns median microseconds per zombie-update
  local times = {}
  for pass = 1, 5 do
    local gw = loadGateEnv(); install(gw)
    local gate = gw.env.Events.OnZombieUpdate[#gw.env.Events.OnZombieUpdate]
    local zs = {}
    for i = 1, n do zs[i] = makeZombie("o" .. i, i % 2 == 0, setup(i)) end
    local t0 = os.clock()
    for tick = 1, ticks do
      scenario(tick, zs)
      for i = 1, n do
        if mode == "stock" then
          gw.handlers.alife(zs[i]); gw.handlers.morph(zs[i])
        else
          gate(zs[i])
        end
      end
    end
    times[#times + 1] = (os.clock() - t0) * 1e6 / (n * ticks) -- us per zombie-update
  end
  table.sort(times)
  return times[3], times[1], times[5]
end

local stableSetup = function() return baseState() end
local profSetup = function(i)
  local s = baseState()
  if i % 20 == 0 then s.s7, s.s8, s.s9 = nil, "tok", nil end
  return s
end
local churnScenario = function(tick, zs)
  -- ~5 % churners flip their outfit id every 3rd tick: the gate must re-run them
  if tick % 3 == 0 then
    local z = zs[((tick * 7) % #zs) + 1]
    z.state.id = (z.state.id == "outfitA") and "outfitC" or "outfitA"
  end
end
local profScenario = function(tick, zs)
  -- profession edge churners only: token changes every call -> never skippable
  for i = 20, #zs, 20 do
    zs[i].state.s8 = "tok" .. tick
  end
end

local N, TK = 400, 300 -- 120k gate calls/pass: long enough to average machine wobble
  -- (a concurrent build pollutes caches; short light windows bounce up to 2x)
local b = {}
b.stable, b.stableLo, b.stableHi = bench(function() end, N, TK, stableSetup)
b.churn, b.churnLo, b.churnHi = bench(churnScenario, N, TK, stableSetup)
b.prof, b.profLo, b.profHi = bench(profScenario, N, TK, profSetup)
local s = {}
s.stable = select(1, bench(function() end, N, TK, stableSetup, "stock"))
s.churn = select(1, bench(churnScenario, N, TK, stableSetup, "stock"))
s.prof = select(1, bench(profScenario, N, TK, profSetup, "stock"))

print(("%s stable %.3f us/z-update (spread %.0f%%)  churn %.3f (spread %.0f%%)  prof %.3f (spread %.0f%%)"):format(
  "BENCH gate", b.stable, 100 * (b.stableHi - b.stableLo) / b.stable,
  b.churn, 100 * (b.churnHi - b.churnLo) / b.churn,
  b.prof, 100 * (b.profHi - b.profLo) / b.prof))
print(("BENCH stock stable %.3f  churn %.3f  prof %.3f"):format(s.stable, s.churn, s.prof))
for _, line in ipairs(results) do print(line) end
print(failures == 0 and ("ALL OK (%d checks)"):format(#results) or ("FAILURES: %d/%d"):format(failures, #results))
os.exit(failures == 0 and 0 or 1)
