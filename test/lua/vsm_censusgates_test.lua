-- PZB_SM_CensusGates: after the census, the VSM ModOrderGuard/VersionWarning OnPreUIDraw
-- pair runs once more after game start and is then unregistered; VSMZombieModels'
-- OnZombieUpdate handler is routed and skipped while TombBody is absent.
dofile("test/lua/stubs.lua")

local registered = { OnPreUIDraw = {}, OnZombieUpdate = {}, OnTick = {} }
local function mkEvent(list)
    return {
        Add = function(fn) list[#list + 1] = fn end,
        Remove = function(fn)
            for i = 1, #list do
                if list[i] == fn then table.remove(list, i) return end
            end
        end,
    }
end
Events = { OnPreUIDraw = mkEvent(registered.OnPreUIDraw), OnZombieUpdate = mkEvent(registered.OnZombieUpdate), OnTick = mkEvent(registered.OnTick) }

-- the handlers VSM registered at load (simulated); functions can't hold fields, so
-- the stub census looks their source up here (like getFilenameOfClosure would)
local srcOf = {}
local guardCalls, warnCalls, zmCalls = 0, 0, 0
local function guardFn() guardCalls = guardCalls + 1 end
local function warnFn() warnCalls = warnCalls + 1 end
local function zmFn() zmCalls = zmCalls + 1 end
srcOf[guardFn] = "/mods/SizeMatter/42/media/lua/client/vsmmodorderguard.lua"
srcOf[warnFn] = "/mods/SizeMatter/42/media/lua/client/vsmversionwarning.lua"
srcOf[zmFn] = "/mods/SizeMatter/42/media/lua/client/vsmzombiemodels.lua"
Events.OnPreUIDraw.Add(guardFn)
Events.OnPreUIDraw.Add(warnFn)
Events.OnZombieUpdate.Add(zmFn)

-- a census stub behaving like ours: finish() marks the phase; routeByFile removes
-- the one load-phase handler whose file matches and returns it
local finished = false
local function norm(f) return type(f) == "string" and f:gsub("\\", "/"):lower() or nil end
local function routeByFile(event, suffix)
    assert(finished, "census not finished")
    local list = registered[event]
    local found
    for i = 1, #list do
        local f = norm(srcOf[list[i]])
        if f and f:sub(-#suffix) == suffix then
            if found then return nil, "more than one match" end
            found = list[i]
        end
    end
    if not found then return nil, "no match" end
    Events[event].Remove(found)
    return found
end
local finishCalls = 0
PZButter = { smooth = { sizematter = true }, Census = { routeByFile = routeByFile, finish = function() finishCalls = finishCalls + 1 finished = true end } }

function isClient() return false end
function isServer() return false end
function getModInfoByID() return { getModVersion = function() return "0.4.4.1" end } end
local tombOn = false
function getActivatedMods() return { contains = function(_, id) return id == "TombBody" and tombOn end } end

local startFns = {}
Events.OnGameStart = { Add = function(fn) startFns[#startFns + 1] = fn end }

dofile("mod/PZButter/42/media/lua/client/PZButter/Mods/SizeMatter/CensusGates.lua")

-- nothing taken before the game starts
assert(#registered.OnPreUIDraw == 2 and #registered.OnZombieUpdate == 1, "untouched before game start")

for _, fn in ipairs(startFns) do fn() end
assert(finishCalls == 1, "census finished once")

-- the originals are routed away; our two wrappers are registered
assert(#registered.OnPreUIDraw == 1, "one PreUIDraw wrapper: " .. #registered.OnPreUIDraw)
assert(#registered.OnZombieUpdate == 1, "one ZombieUpdate wrapper")
local uiTick, zmGate = registered.OnPreUIDraw[1], registered.OnZombieUpdate[1]

-- menu frames before the game started were served by the originals (fired directly here)
guardFn(); guardFn()
warnFn(); warnFn()
assert(guardCalls == 2 and warnCalls == 2, "menu frames ran the originals")

-- TombBody absent: the zombie-models handler is never asked
zmGate("z")
assert(zmCalls == 0, "TombBody absent: handler skipped, got " .. zmCalls)

-- the first post-start frame dispatches the routed pair once and then unregisters
uiTick()
assert(guardCalls == 3 and warnCalls == 3, "first post-start frame dispatches: " .. guardCalls .. "/" .. warnCalls)
assert(#registered.OnPreUIDraw == 0, "unregistered after the first post-start frame: " .. #registered.OnPreUIDraw)

-- TombBody present: the routed handler runs (after the 60-tick resample notices)
tombOn = true
assert(#registered.OnTick == 1, "one OnTick sampler")
for _ = 1, 60 do registered.OnTick[1]() end
zmGate("z")
assert(zmCalls == 1, "TombBody present: routed handler runs, got " .. zmCalls)

-- gone again: noticed at the next sample
tombOn = false
zmGate("z")
assert(zmCalls == 2, "mid-interval answer holds: " .. zmCalls)
for _ = 1, 60 do registered.OnTick[1]() end
zmGate("z")
assert(zmCalls == 2, "resampled: handler skipped again: " .. zmCalls)

Stubs.realPrint("ok")
