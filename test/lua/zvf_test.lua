-- Plan 21 Task 3: PZB_ZVF.lua. The stagger timer, the option polling, the three
-- replaced handlers, the off conditions, the clean wrap and the self-repair.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/zvf_test.lua$", "")
if root == "" then root = "." end

dofile(root .. "/test/lua/stubs.lua")   -- print capture into Stubs.prints

local PATCH = root .. "/mod/PZButter_ZombieVisibilityFix/42/media/lua/client/PZB_ZVF.lua"
local REAL = (os.getenv("PZ_WORKSHOP") or os.getenv("HOME") .. "/.local/share/Steam/steamapps/workshop/content/108600")
    .. "/3814073243/mods/ZombieVisibilityFix/42/media/lua/client/ZombieVisibilityFix_init.lua"

local function assertEq(got, want, msg)
    if got ~= want then error(msg .. ": got " .. tostring(got) .. ", want " .. tostring(want), 2) end
end

-- the real target's size check (skipped when it is not installed)
do
    local f = io.open(REAL, "rb")
    if f then
        local n, l = 0, f:read("*l")
        while l do n = n + #l; l = f:read("*l") end
        f:close()
        assertEq(n, 44054, "BUILT_FOR_SIZE does not match the installed ZombieVisibilityFix_init.lua")
    else
        Stubs.realPrint("zvf_test: real-file size check skipped (original not installed)")
    end
end

local EVENT_NAMES = { "OnGameStart", "OnPlayerUpdate", "OnTick", "LoadChunk", "OnContainerUpdate",
    "OnTileRemoved", "OnObjectAdded", "OnZombieUpdate", "OnZombieCreate", "OnZombieDead",
    "RenderOpaqueObjectsInWorld" }

-- per-case state
local removes, calls
local optValues, debugMode, stubFile
local rec   -- { fn -> calls }, ret = { fn -> return value }
local f1, f2, f3, origClean, origCleanCount
local ply0, ply1, zom1

local function fresh(preSetup)
    removes, calls = {}, 0
    debugMode = false
    stubFile = string.rep("x", 44054)   -- BUILT_FOR_SIZE chars, so install proceeds
    optValues = {
        enabled = true, aimingonly = false, jumpscare = true, subtile = true, stairs = true,
        alpha = 0.6, alpha_stairs = 0.6, stagger = 8, maxdist = 0, zomvision = true, hardmode = false,
    }

    Events = {}
    for _, name in ipairs(EVENT_NAMES) do
        local cbs = {}
        Events[name] = {
            callbacks = cbs,
            Add = function(fn) cbs[#cbs + 1] = fn end,
            Remove = function(fn)
                removes[#removes + 1] = { name = name, fn = fn }
                for i = 1, #cbs do if cbs[i] == fn then table.remove(cbs, i) return end end
            end,
        }
    end

    rec = { ret = { zvfTick = 10, zvfZombie = 0, zvfRender = 0 } }
    for _, name in ipairs { "zvfOptions", "zvfPlayer", "zvfTick", "zvfZombie", "zvfZombieCreate",
        "zvfRender", "zvfDoors", "zvfObject", "zvfClean" } do
        _G[name] = function(...)
            rec[name] = rec[name] or {}
            local log = rec[name]
            log[#log + 1] = { ... }
            if name == "zvfTick" then assert(type(select(2, ...)) == "boolean", "zvfTick wants a boolean chunks flag, Kahlua passes nil as null") end
            return rec.ret[name]
        end
        rec[name] = nil
    end

    PZAPI = { ModOptions = {
        getOptions = function()
            return {
                getOption = function(_, name)
                    return { getValue = function() return optValues[name] end }
                end,
            }
        end,
    } }
    SandboxVars = { ZomVisFix = { AffectZombieVision = false, HardMode = false } }
    isDebugEnabled = function() return debugMode end

    function getModFileReader(mod, path, create)
        local lines = {}
        for l in (stubFile .. "\n"):gmatch("([^\n]*)\n") do lines[#lines + 1] = l end
        local i = 0
        return { readLine = function() i = i + 1 return lines[i] end, close = function() end }
    end

    f1, f2, f3 = function() end, function() end, function() end
    origCleanCount = 0
    origClean = function() origCleanCount = origCleanCount + 1 end
    ZombieVisibilityFix = { events = { OnZombieUpdate = f1, OnZombieCreate = f2, OnZombieDead = f3 },
        _cleancache = origClean }

    ply0 = { getIndex = function() return 0 end, isAiming = function() return false end }
    ply1 = { getIndex = function() return 1 end, isAiming = function() return false end }
    zom1 = {}

    Stubs.prints = {}

    if preSetup then preSetup() end

    dofile(PATCH)   -- registers OnGameStart
    Events.OnGameStart.callbacks[1]()   -- the game started; the mod's init() has run
end

local function callsOf(name) return rec[name] or {} end
local function countOf(name) return #callsOf(name) end
local function lastCall(name) return callsOf(name)[#callsOf(name)] end
local function H(name) return Events[name].callbacks[1] end   -- our handler

-- installRemovesThreeOnly
fresh()
assertEq(#removes, 3, "installRemovesThreeOnly: Remove count")
assertEq(removes[1].fn, f1, "installRemovesThreeOnly: removed f1")
assertEq(removes[2].fn, f2, "installRemovesThreeOnly: removed f2")
assertEq(removes[3].fn, f3, "installRemovesThreeOnly: removed f3")
assertEq(H("OnZombieUpdate"), ZombieVisibilityFix.events.OnZombieUpdate, "installRemovesThreeOnly: ours stored in events")
assertEq(countOf("zvfOptions"), 1, "installRemovesThreeOnly: initial options sent")

-- wrongSizeOff / debugOff / noJarOff / noModOff: no Remove, no Add, one console line
for _, case in ipairs {
    { name = "wrongSizeOff", setup = function() stubFile = "changed" end },
    { name = "debugOff", setup = function() debugMode = true end },
    { name = "noJarOff", setup = function() zvfZombie = nil end },
    { name = "noModOff", setup = function() ZombieVisibilityFix.events.OnZombieUpdate = nil end },
} do
    fresh(case.setup)
    assertEq(#removes, 0, case.name .. ": Remove count")
    assertEq(#Events.OnZombieUpdate.callbacks, 0, case.name .. ": no Add")
    assertEq(#Stubs.prints, 1, case.name .. ": one console line")
    assert(Stubs.prints[1]:find("off", 1, true), case.name .. ": the line says off: " .. Stubs.prints[1])
end

-- staggerSkipsJava: first update stores a time and does call Java; the same-time update does not
fresh()
H("OnPlayerUpdate")(ply0)
H("OnTick")(1)                       -- now = 10
H("OnZombieUpdate")(zom1)
assertEq(countOf("zvfZombie"), 1, "staggerSkipsJava: first update calls")
local stag1 = lastCall("zvfZombie")[2]
assert(stag1 > 10 and stag1 <= 10.125, "staggerSkipsJava: staggered into the interval")
H("OnZombieUpdate")(zom1)
assertEq(countOf("zvfZombie"), 1, "staggerSkipsJava: same-time update does not call")

-- staggerDue: past the stored time Java gets the advanced value
fresh()
H("OnPlayerUpdate")(ply0)
H("OnTick")(1)
H("OnZombieUpdate")(zom1)
rec.ret.zvfZombie = 0
rec.ret.zvfTick = 11
H("OnTick")(2)                      -- now = 11 > stag1
H("OnZombieUpdate")(zom1)
local due = lastCall("zvfZombie")
assertEq(due[1], zom1, "staggerDue: the zombie")
assertEq(due[2], stag1 + 0.125, "staggerDue: the advanced stagger value")

-- negativeStagPassedOn: -3 clears the entry, is passed on, and a -3 return is stored again
fresh()
H("OnPlayerUpdate")(ply0)
H("OnTick")(1)
H("OnZombieUpdate")(zom1)            -- stores stag1
rec.ret.zvfTick = 11
rec.ret.zvfZombie = -3
H("OnTick")(2)                       -- now = 11
H("OnZombieUpdate")(zom1)            -- due: Java returns -3, stored
H("OnZombieUpdate")(zom1)            -- stag = -3 < 0: cleared, passed on
assertEq(lastCall("zvfZombie")[2], -3, "negativeStagPassedOn: -3 passed on")
H("OnZombieUpdate")(zom1)            -- still -3 (was stored again), not a fresh seed value
assertEq(lastCall("zvfZombie")[2], -3, "negativeStagPassedOn: stored again")

-- wentDownForcesCheck: now < wentDown and not yet due calls Java with 0
fresh()
H("OnPlayerUpdate")(ply0)
H("OnTick")(1)
H("OnZombieUpdate")(zom1)            -- stores stag1 (10, 10.125]
rec.ret.zvfRender = 12
H("RenderOpaqueObjectsInWorld")(0, nil, nil, 3)   -- wentDown = 12
H("OnZombieUpdate")(zom1)            -- now(10) < stag1, now <= wentDown: stag = 0
assertEq(lastCall("zvfZombie")[2], 0, "wentDownForcesCheck: called with 0")

-- returnZeroLeavesTable: a 0 return leaves the seeded entry alone (no clear, no rewrite)
fresh()
H("OnPlayerUpdate")(ply0)
H("OnTick")(1)
H("OnZombieUpdate")(zom1)            -- seeds and stores stag1, Java returns 0
assertEq(countOf("zvfZombie"), 1, "returnZeroLeavesTable: first call")
H("OnZombieUpdate")(zom1)            -- entry still there: not due, so no second call
assertEq(countOf("zvfZombie"), 1, "returnZeroLeavesTable: the entry was left alone")

-- returnMinusTwoStored
fresh()
H("OnPlayerUpdate")(ply0)
H("OnTick")(1)
H("OnZombieUpdate")(zom1)
rec.ret.zvfZombie = -2
rec.ret.zvfTick = 11
H("OnTick")(2)                       -- now = 11
H("OnZombieUpdate")(zom1)            -- due, Java returns -2, stored
H("OnZombieUpdate")(zom1)            -- -2 < 0: cleared and passed on, then stored again
assertEq(lastCall("zvfZombie")[2], -2, "returnMinusTwoStored")

-- disabledDoesNothing
fresh(function() optValues.enabled = false end)
H("OnPlayerUpdate")(ply0)
H("OnTick")(1)
H("OnZombieUpdate")(zom1)
assertEq(countOf("zvfZombie"), 0, "disabledDoesNothing")

-- noPlayerDoesNothing
fresh()
H("OnTick")(1)
H("OnZombieUpdate")(zom1)
assertEq(countOf("zvfZombie"), 0, "noPlayerDoesNothing")

-- aimingOnlyNotAimingClears
fresh()
H("OnPlayerUpdate")(ply0)
H("OnTick")(1)
H("OnZombieUpdate")(zom1)            -- creates the entry
optValues.aimingonly = true
H("OnTick")(2)                       -- poll picks aimingOnly up
H("OnZombieUpdate")(zom1)            -- not aiming: clears the entry
assertEq(countOf("zvfZombie"), 1, "aimingOnlyNotAimingClears: no call while not aiming")
optValues.aimingonly = false
H("OnTick")(3)
H("OnZombieUpdate")(zom1)            -- entry was cleared: a fresh seed call happens
assertEq(countOf("zvfZombie"), 2, "aimingOnlyNotAimingClears: the entry was cleared")

-- optionsSentOnChangeOnly
fresh()
H("OnTick")(1)
H("OnTick")(2)
assertEq(countOf("zvfOptions"), 1, "optionsSentOnChangeOnly: equal values send once")
optValues.alpha = 0.7
H("OnTick")(3)
assertEq(countOf("zvfOptions"), 2, "optionsSentOnChangeOnly: a change sends again")
assertEq(lastCall("zvfOptions")[4], 0.7, "optionsSentOnChangeOnly: the new alpha")

-- sandboxForcesDetection
fresh(function() SandboxVars.ZomVisFix.AffectZombieVision = true end)
assertEq(lastCall("zvfOptions")[7], true, "sandboxForcesDetection")

-- maxDistZeroIsNoLimit / maxDistSquared
fresh()
assertEq(lastCall("zvfOptions")[6], 0, "maxDistZeroIsNoLimit")
optValues.maxdist = 10
H("OnTick")(1)
assertEq(lastCall("zvfOptions")[6], 100, "maxDistSquared")

-- secondPlayerIgnored
fresh()
H("OnPlayerUpdate")(ply1)
assertEq(countOf("zvfPlayer"), 0, "secondPlayerIgnored: no zvfPlayer")
H("OnZombieUpdate")(zom1)            -- me is still nil
assertEq(countOf("zvfZombie"), 0, "secondPlayerIgnored: no zombie call")

-- brokenRestores: zvfTick returns -1, the originals go back and ours come off
fresh()
H("OnPlayerUpdate")(ply0)
rec.ret.zvfTick = -1
H("OnTick")(1)
assertEq(#removes, 13, "brokenRestores: 3 from install + 10 from restore")
assertEq(H("OnZombieUpdate"), f1, "brokenRestores: f1 back in the event")
assertEq(ZombieVisibilityFix.events.OnZombieUpdate, f1, "brokenRestores: f1 back in events")
for _, l in ipairs(Stubs.prints) do
    if l:find("original restored", 1, true) then
        goto restored
    end
end
error("brokenRestores: no restore console line")
::restored::

-- cleanCallsBoth: the wrapped _cleancache calls the original and zvfClean, wipes stagger and seed
fresh()
H("OnPlayerUpdate")(ply0)
H("OnTick")(1)
H("OnZombieUpdate")(zom1)            -- stores stag1 with seed 1
ZombieVisibilityFix._cleancache()
assertEq(origCleanCount, 1, "cleanCallsBoth: original called")
assertEq(countOf("zvfClean"), 1, "cleanCallsBoth: zvfClean called")
H("OnZombieUpdate")(zom1)            -- wiped: seed restarts at 1, same value again
assertEq(lastCall("zvfZombie")[2], stag1, "cleanCallsBoth: stagger and seed wiped")

Stubs.realPrint("zvf_test ok")
