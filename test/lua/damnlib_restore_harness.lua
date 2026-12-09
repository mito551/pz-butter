-- DamnLib RestoreFloorZ throttle (D-048): the wrapper must keep damnlib's open-top restore semantics
-- and only skip ticks under 60 fps. Loads damnlib's real DAMN_DepthSortingBase.lua for the behaviour
-- under test. Run from this directory: lua damnlib_restore_harness.lua
local HERE = (arg and arg[0] and arg[0]:match("^(.*)/[^/]+$") or ".") .. "/"
local MOD = HERE .. "../../mod/PZButter/"
local DAMNLIB_SRC = MOD .. "42/media/lua/shared/PZButter/Mods/DamnLib/DamnLib.lua"
local WORKSHOP = (os.getenv("PZ_WORKSHOP")
  or (os.getenv("HOME") .. "/.steam/steam/steamapps/workshop/content/108600"))
local DEPTH_SRC = WORKSHOP .. "/3171167894/mods/damnlib/42.20/media/lua/client/Fixes/DAMN_DepthSortingBase.lua"
local DEPTH_FILE = "/media/lua/client/Fixes/DAMN_DepthSortingBase.lua"

local results, failures = {}, 0
local function check(name, ok, detail)
  results[#results + 1] = (ok and "PASS " or "FAIL ") .. name .. ((not ok and detail) and ("  " .. tostring(detail)) or "")
  if not ok then failures = failures + 1 end
end

local dt, paused = 1 / 60, false
local DAMN = {}
local registry = setmetatable({}, { __mode = "k" })   -- fn -> origin path (functions hold no fields)
local function fixOrigin(fn) return fn and registry[fn] or nil end

local function eventStub()
  local e = { handlers = {} }
  function e.Add(fn) e.handlers[#e.handlers + 1] = fn return fn end
  function e.Remove(fn)
    for i, h in ipairs(e.handlers) do
      if h == fn then table.remove(e.handlers, i) return end
    end
    error("Remove: handler not registered")   -- a real LuaEvent errors when the ref is unknown
  end
  return e
end
local Events = {
  OnGameBoot = eventStub(), OnGameStart = eventStub(), OnServerStarted = eventStub(),
  OnPlayerUpdate = eventStub(), OnTick = eventStub(), OnTickEvenPaused = eventStub(),
}
local eventsNoRemove = {
  OnGameBoot = eventStub(), OnGameStart = eventStub(), OnServerStarted = eventStub(),
  OnPlayerUpdate = eventStub(), OnTick = eventStub(), OnTickEvenPaused = eventStub(),
}
eventsNoRemove.OnTickEvenPaused.Remove = nil

local gameClock = { getRealworldSecondsSinceLastUpdate = function() return dt end }
function getGameTime() return gameClock end
function isGamePaused() return paused end

local function player(n)
  return { n = n, z = 0, veh = nil,
    getVehicle = function(p) return p.veh end, setZ = function(p, z) p.z = z end, getZ = function(p) return p.z end }
end

-- damnlib's real depth-sorting file defines the behaviour under test and registers the events
local depthEnv = setmetatable({ DAMN = DAMN, isGamePaused = isGamePaused, Events = Events }, { __index = _G })
depthEnv._G = depthEnv
assert(loadfile(DEPTH_SRC, "t", depthEnv))()
local ds = DAMN.DepthSorting
registry[ds.RestoreFloorZ] = DEPTH_FILE
check("upstream registered RestoreFloorZ", ds.RestoreFloorZ ~= nil
  and #Events.OnTickEvenPaused.handlers == 1)

-- DamnLib module, loaded once against the same world
local damnEnv = setmetatable({
  PZButter = { smooth = { damnlib = true }, Fix = { origin = fixOrigin } },
  DAMN = DAMN, Events = Events, getGameTime = getGameTime, isGamePaused = isGamePaused,
}, { __index = _G })
damnEnv._G = damnEnv
assert(loadfile(DAMNLIB_SRC, "t", damnEnv))()
local Damn = damnEnv._G.PZButterDamnLib
local install = Events.OnGameBoot.handlers[1]
check("install collected", type(install) == "function")

install()
check("wrapper in place", ds.RestoreFloorZ == Damn.restoreThrottle)
check("original kept", Damn.restoreOriginal ~= nil and Damn.restoreOriginal ~= Damn.restoreThrottle)
check("event re-registered once", #Events.OnTickEvenPaused.handlers == 1
  and Events.OnTickEvenPaused.handlers[1] == Damn.restoreThrottle)

local function tick(n)
  for _ = 1, n do
    for _, h in ipairs(Events.OnTick.handlers) do h() end
    for _, h in ipairs(Events.OnTickEvenPaused.handlers) do h() end
  end
end

-- S1: healthy fps keeps the stock rate (count through to the real restore, not instead of it)
local origCalls = 0
local realRestore = Damn.restoreOriginal
Damn.restoreOriginal = function() origCalls = origCalls + 1 realRestore() end
tick(90)
check("healthy fps keeps stock rate", origCalls == 90, origCalls)

-- S2: 25 fps -> every 4th tick after the EMA converges (~2 ticks here)
dt = 1 / 40
origCalls = 0
tick(88)
check("slow fps runs every 4th tick", origCalls >= 22 and origCalls <= 24, origCalls)

-- back to healthy: the EMA needs ~17 ticks to drop under the slow threshold
dt = 1 / 60
origCalls = 0
tick(64)
check("ema flips slow off", origCalls >= 45 and origCalls <= 64, origCalls)

-- S4: restore semantics survive the throttle. The throttle only skips the RestoreFloorZ event, so the
-- checks inject an applied offset (OpenTop/QueueOpenTop are unthrottled) and watch the real restore.
local p1 = player(1)
p1.veh = { getScript = function() return { getFullName = function() return "Base.85clubMan" end } end }
local AFZ = DAMN.DepthSorting.AppliedFloorZ
local function lift() p1.z = 0.2 AFZ[p1] = 0.0 end
lift()
tick(1)
check("healthy fps restores at once", p1.z == 0 and AFZ[p1] == nil, p1.z)

-- slow fps: restored within the 4-tick stride
dt = 1 / 40
tick(64)                                      -- EMA to slow
lift()
local restoredSlow = false
for _ = 1, 5 do
  tick(1)
  if p1.z == 0 then restoredSlow = true break end
end
check("slow fps restores within 4 ticks", restoredSlow)

-- S3: paused keeps the offset (upstream early-return; the wrapper still passes through)
dt = 1 / 60
tick(64)                                      -- EMA back to healthy
lift()
paused = true
tick(2)
check("paused does not restore", p1.z ~= 0, p1.z)
paused = false

-- S7: a second install is idempotent
local addsBefore = #Events.OnTickEvenPaused.handlers
install()
check("second install idempotent", #Events.OnTickEvenPaused.handlers == addsBefore
  and ds.RestoreFloorZ == Damn.restoreThrottle)

-- S6: a foreign (untagged) RestoreFloorZ is left alone
local foreignDs = { RestoreFloorZ = function() end }
local foreignEnv = setmetatable({
  PZButter = { smooth = { damnlib = true }, Fix = { origin = fixOrigin } },
  DAMN = { DepthSorting = foreignDs }, Events = Events,
  getGameTime = getGameTime, isGamePaused = isGamePaused,
}, { __index = _G })
foreignEnv._G = foreignEnv
assert(loadfile(DAMNLIB_SRC, "t", foreignEnv))()
foreignEnv._G.PZButterDamnLib.install()
check("foreign restore left alone", foreignDs.RestoreFloorZ ~= foreignEnv._G.PZButterDamnLib.restoreThrottle
  and #Events.OnTickEvenPaused.handlers == addsBefore)

-- S5: no Events.OnTickEvenPaused.Remove -> stock, event untouched
local events = eventsNoRemove
local tagged = function() end
registry[tagged] = DEPTH_FILE
local noRemoveDs = { RestoreFloorZ = tagged }
local noRemoveEnv = setmetatable({
  PZButter = { smooth = { damnlib = true }, Fix = { origin = fixOrigin } },
  DAMN = { DepthSorting = noRemoveDs }, Events = events,
  getGameTime = getGameTime, isGamePaused = isGamePaused,
}, { __index = _G })
noRemoveEnv._G = noRemoveEnv
assert(loadfile(DAMNLIB_SRC, "t", noRemoveEnv))()
noRemoveEnv._G.PZButterDamnLib.install()
check("no Remove keeps stock", noRemoveDs.RestoreFloorZ == tagged)
check("no Remove leaves event", #events.OnTickEvenPaused.handlers == 0)

for _, line in ipairs(results) do print(line) end
print(failures == 0 and ("ALL OK (" .. #results .. " checks)") or (failures .. " FAILURES"))
os.exit(failures == 0 and 0 or 1)
