-- CPD-8: forced-opening keys are polled only while a chord key is held down.
dofile("test/lua/stubs.lua")
local WORKSHOP = os.getenv("PZ_WORKSHOP") or "/home/mitori/.local/share/Steam/steamapps/workshop/content/108600"
local ORIG = WORKSHOP .. "/3780683663/mods/CyesPushDoors/42/media/lua/client/CyesPushDoors/ForcedOpening.lua"
local NEW = "mod/PZButter_CyesPushDoors/42/media/lua/client/CyesPushDoors/ForcedOpening.lua"

-- one sandboxed copy of ForcedOpening.lua; Hook.lua's onTick calls CPD.updateForcedOpeningInput
-- directly, so the test's tick does the same (the file's own OnTick handler only runs captures)
local function loadForced(path, chordFile, keysDown)
    local env = setmetatable({}, { __index = _G })
    env.down = keysDown or {}
    env.keyPolls, env.mousePolls, env.tryStart = 0, 0, 0
    function env.isKeyDown(code) env.keyPolls = env.keyPolls + 1 return env.down[code] == true end
    function env.isMouseButtonDown(b) env.mousePolls = env.mousePolls + 1 return env.down["m" .. b] == true end
    function env.require() end
    function env.getPlayer() return nil end
    function env.getTimestampMs() return 100000 end
    if chordFile then
        local i = 0
        env.getFileReader = function() return { readLine = function() i = i + 1 return chordFile[i] end, close = function() end } end
    end
    local keyStarts = {}
    env.Events = {
        OnKeyStartPressed = { Add = function(f) keyStarts[#keyStarts + 1] = f end },
        OnTick = { Add = function() end },
        OnPreUIDraw = { Add = function() end },
    }
    env.CyesPushDoors = {
        Config = {},
        log = function() end,
        tryStartForcedOpening = function() env.tryStart = env.tryStart + 1 return true end,
    }
    local chunk = assert(loadfile(path))
    setfenv(chunk, env)
    chunk()
    local CPD = env.CyesPushDoors
    CPD.tryStartForcedOpening = function() env.tryStart = env.tryStart + 1 return true end   -- the file defines its own; count instead
    env.tick = function(n)
        local k0, m0, t0 = env.keyPolls, env.mousePolls, env.tryStart
        for _ = 1, n do
            for _, f in ipairs(keyStarts) do f() end        -- stale presses are ignored: same both sides
            CPD.updateForcedOpeningInput()                  -- what Hook.lua's onTick does
        end
        return env.keyPolls - k0, env.mousePolls - m0, env.tryStart - t0
    end
    env.press = function(code) for _, f in ipairs(keyStarts) do f(code) end end
    return env
end

-- keyboard chord (default Alt+E, no chord file)
local o, n = loadForced(ORIG), loadForced(NEW)

-- idle: the original polls every tick; the build burns its load-time pass, then stops
local ok0 = select(1, o.tick(10))
local nk1 = select(1, n.tick(1))
assert(nk1 == 2, "initialArmMakesOnePass")                  -- both Alt halves probed; E short-circuits
assert(select(1, n.tick(10)) == 0, "idleStopsPolling")
assert(ok0 > 0 and select(2, o.tick(1)) == select(2, n.tick(1)) and true or false, "origStillPolls")

-- Alt held and pressed: one polling pass, no interaction with E up
o.down[56] = true; n.down[56] = true
o.press(56); n.press(56)
local _, _, t = n.tick(1)
assert(t == 0, "halfChordDoesNotStart")

-- E pressed too (every key-down carries OnKeyStartPressed): starts exactly once, latched
o.down[18] = true; n.down[18] = true
o.press(18); n.press(18)
assert(select(3, o.tick(1)) == 1, "origStartsOnce")
assert(select(3, n.tick(1)) == 1, "newStartsOnce")
assert(select(3, n.tick(5)) == 0, "latchedWhileHeld")

-- release: both unlatch; the build then goes back to sleep
o.down[56], o.down[18] = nil, nil
n.down[56], n.down[18] = nil, nil
assert(select(3, o.tick(1)) == 0 and select(3, n.tick(1)) == 0, "releaseUnlatches")
assert(select(1, n.tick(10)) == 0, "asleepAfterRelease")
assert(select(1, o.tick(10)) > 0, "origPollsForever")

-- right-hand modifier half matches the chord's left-hand code (inputDown accepts both)
n.down[184] = true; n.press(184)                             -- RMENU pairs with the chord's LMENU
assert(select(1, n.tick(1)) > 0, "modifierHalfArmsPolling")
assert(select(3, n.tick(1)) == 0, "modifierHalfAloneDoesNotStart")
n.down[18] = true; n.press(18)
assert(select(3, n.tick(1)) == 1, "modifierPairMatch")
n.down[184], n.down[18] = nil, nil
n.tick(2)

-- a chord key pressed with capture active, then capture cancelled: one polling pass after
n.CyesPushDoors = n.CyesPushDoors                            -- (keep luacheck quiet; CPD is the same table)
n.CyesPushDoors.beginForcedOpeningChordCapture()
assert(select(2, n.tick(1)) > 0, "capturePollsMouse")
n.press(56)                                                  -- swallowed: capture is active
n.CyesPushDoors.cancelForcedOpeningChordCapture("test")
assert(select(1, n.tick(10)) == 2, "cancelRearmsOnePass")   -- one pass, then asleep again

-- mouse chord: both sides keep the original polling
local om, nm = loadForced(ORIG, { "format=3", "input1=mouse:2", "input2=key:18" }),
                       loadForced(NEW, { "format=3", "input1=mouse:2", "input2=key:18" })
om.tick(1); nm.tick(1)                                       -- burn the load-time pass
local okk, omm = om.tick(10)
local nkk, nmm = nm.tick(10)
assert(nkk == okk and nmm == omm, "mouseChordPollsSame")
assert(nmm > 0, "mouseChordStillPollsMouse")

-- chord loaded while both its keys are already held: the interaction fires on the first tick,
-- exactly like the original (the load re-arms one polling pass)
local oh, nh = loadForced(ORIG, { "format=3", "input1=key:42", "input2=key:18" }, { [42] = true, [18] = true }),
                       loadForced(NEW, { "format=3", "input1=key:42", "input2=key:18" }, { [42] = true, [18] = true })
assert(select(3, oh.tick(1)) == 1, "origHeldKeysStart")
assert(select(3, nh.tick(1)) == 1, "heldKeysStillStart")
Stubs.realPrint("ok")
