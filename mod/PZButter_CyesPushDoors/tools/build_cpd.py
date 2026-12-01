#!/usr/bin/env python3
"""
Generates the CPD_Perf overrides from the installed Cye's Push Doors files.

    build_cpd.py <CyesPushDoors/42/media/lua dir> <CPD_Perf/42/media/lua dir>

Every replacement is asserted to match exactly once, so a changed original fails loudly.
"""
import sys, os

SRC, DST = sys.argv[1], sys.argv[2]


def edit(rel, fn):
    p = os.path.join(SRC, rel)
    t = open(p, encoding="utf-8").read()

    def rep(old, new, count=1):
        nonlocal t
        n = t.count(old)
        assert n == count, f"{rel}: expected {count} got {n}: {old[:70]!r}"
        t = t.replace(old, new)

    def between(start, end, new):
        nonlocal t
        assert t.count(start) == 1, f"{rel}: start {start[:50]!r} x{t.count(start)}"
        a = t.index(start)
        b = t.index(end, a)
        t = t[:a] + new + t[b:]

    header = fn(rep, between)
    t = header + t
    out = os.path.join(DST, rel)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    open(out, "w", encoding="utf-8", newline="").write(t)
    print("wrote", rel, len(t.splitlines()), "lines")


HOOK_HEADER = '''--[[
    CPD_Perf build of CyesPushDoors/Hook.lua. Same behaviour, much less work per tick.
    It replaces the original at the same path because the scanner is file-local.
    Regenerate with tools/build_cpd.py after every update of Cye's Push Doors.

      N1  the doors around the player are collected when the player changes square or
          every DOOR_CACHE_TICKS, not on every scan; a scan then only looks at those doors
      N2  no pcall(function() ... end) closures in the scan or in isAttachedDoor
      N3  the object walk tests CPD.isSupportedDoor first, so floors, walls and furniture
          cost one check instead of five calls each
      --  captureScannerGeometry is no longer called: it computed an impact context for
          every observed door on every scan, and nothing ever read the result
      V1  with CPDPerf.jar, cpdDoorsNear() does the collection natively in one call
      U1  with CPDPerf.jar, doors toggled through IsoDoor/IsoThumpable are reported by
          cpdDrainDoorToggles() and observed at once; the poll then runs every 4 ticks
          instead of every 2 to pick up changes that arrive another way (network sync,
          double/garage doors, IsoThumpable.ToggleDoorSilent)
      C1  updateDoorCrowdBlockedFeedback and updatePendingZombieDamage run only while
          their Core-owned tables are non-empty; a pairs scan is the emptiness test
]]

do
    local m = getModInfoByID and getModInfoByID("CyesPushDoors")
    local v = m and m:getModVersion()
    if v and v ~= "@VERSION@" then
        print("[CPD_Perf] WARNING: Cye's Push Doors is " .. tostring(v) .. ", this override was built from @VERSION@; regenerate CPD_Perf with tools/build_cpd.py")
    end
end

'''

DOOR_SCAN = '''local DOOR_CACHE_TICKS = 30
local SCAN_PERIOD_POLLING = 2        -- no Java helper: same cadence as the original
local SCAN_PERIOD_EVENTS = 4         -- toggles are reported as they happen; the poll catches the rest
local doorCache = { square = nil, tick = -1000, doors = {} }

--- Same test as the original's per-object check: has a square and is still in its list.
local function isAttachedObject(object)
    local okSquare, objectSquare = pcall(object.getSquare, object)
    if not okSquare or objectSquare == nil then return false end
    local okIndex, objectIndex = pcall(object.getObjectIndex, object)
    return not okIndex or objectIndex == nil or tonumber(objectIndex) == nil or tonumber(objectIndex) >= 0
end

--- N2/N3: every supported door in the 5x5 block of squares around psq, on psq's floor.
local function collectDoorsLua(psq)
    local doors, count = {}, 0
    local cell = getCell()
    local px, py, pz = psq:getX(), psq:getY(), psq:getZ()
    for x = px - 2, px + 2 do
        for y = py - 2, py + 2 do
            local sq = cell:getGridSquare(x, y, pz)
            local objects = sq and sq:getObjects() or nil
            if objects then
                for i = 0, objects:size() - 1 do
                    local object = objects:get(i)
                    if object and CPD.isSupportedDoor(object) then
                        count = count + 1
                        doors[count] = object
                    end
                end
            end
        end
    end
    return doors
end

local function collectNearbyDoors(psq)
    local fast = cpdDoorsNear                    -- V1, from CPDPerf.jar
    if type(fast) == "function" then
        local ok, list = pcall(fast, psq:getX(), psq:getY(), psq:getZ(), 2)
        if ok and type(list) == "table" then return list end
    end
    local ok, doors = pcall(collectDoorsLua, psq)
    if ok then return doors end
    CPD.log("Nearby door collection failed: " .. tostring(doors))
    return nil
end

local function observeList(doors, playerObj, priors)
    local n = #doors
    if n == 0 then return end
    local scanSeen = n > 1 and {} or nil
    for i = 1, n do
        local object = doors[i]
        if isAttachedObject(object) then
            local okObserve, err = pcall(observeDoor, object, playerObj, scanSeen, priors and priors[i])
            if not okObserve then
                CPD.log("Nearby door observer skipped an invalid/stale object: " .. tostring(err))
            end
        end
    end
end

local function scanNearbyDoors()
    local playerObj = getPlayer and getPlayer() or nil
    if not playerObj or not playerObj:isAlive() then return end
    local psq = playerObj:getCurrentSquare()
    if not psq then return end

    if doorCache.square ~= psq or CPD._hookTick - doorCache.tick >= DOOR_CACHE_TICKS then
        local doors = collectNearbyDoors(psq)
        if not doors then return end         -- not cached: retry on the next scan
        doorCache.square, doorCache.tick = psq, CPD._hookTick
        doorCache.doors = doors
    end
    observeList(doorCache.doors, playerObj)
end

--- U1: doors the game toggled since the last tick, if they are inside the scan window.
local function observeToggledDoors(toggled)
    local playerObj = getPlayer and getPlayer() or nil
    if not playerObj or not playerObj:isAlive() then return end
    local psq = playerObj:getCurrentSquare()
    if not psq then return end
    local px, py, pz = psq:getX(), psq:getY(), psq:getZ()

    local priors = toggled.priors            -- state each door had before the toggle
    local inWindow, inWindowPriors = {}, {}
    for i = 1, #toggled do
        local door = toggled[i]
        local okSq, sq = pcall(door.getSquare, door)
        if okSq and sq and sq:getZ() == pz
                and math.abs(sq:getX() - px) <= 2 and math.abs(sq:getY() - py) <= 2 then
            local n = #inWindow + 1
            inWindow[n] = door
            inWindowPriors[n] = priors and priors[i]
        end
    end
    observeList(inWindow, playerObj, inWindowPriors)
end

local function pruneObservedDoors()
    for key, state in pairs(CPD._observedDoors) do
        if not state or (CPD._hookTick - (state.lastSeen or 0)) > 600 then
            CPD._observedDoors[key] = nil
        end
    end
end

'''


SERVER_HEADER = '''--[[
    CPD_Perf build of CyesPushDoors_Server.lua. Same behaviour, no idle work per tick.
    It replaces the original at the same path because the pending-door queues are file-local.
    Regenerate with tools/build_cpd.py after every update of Cye's Push Doors.

      CPD-7  onTick returns at once while every queue it walks is empty: with nothing
             pending the original only read the clock, walked empty tables and built a
             strength snapshot no ready client received. Queues: pendingDoors,
             doorCooldowns, forcedOpeningCooldowns, playerStrengthDoorLocks,
             playerStrengthSnapshotRequests, playerStrengthReadyClients (file-local),
             CPD._pendingZombieDamage and CPD._pendingZombieNetworkVerify (Core).
             Any entry added by a command or by the game reopens the gate next tick.
]]

do
    local m = getModInfoByID and getModInfoByID("CyesPushDoors")
    local v = m and m:getModVersion()
    if v and v ~= "@VERSION@" then
        print("[CPD_Perf] WARNING: Cye's Push Doors is " .. tostring(v) .. ", this override was built from @VERSION@; regenerate CPD_Perf with tools/build_cpd.py")
    end
end

'''


def built_version():
    for line in open(os.path.join(SRC, "..", "..", "mod.info"), encoding="utf-8"):
        if line.startswith("modversion="):
            return line.split("=", 1)[1].strip()
    raise AssertionError("modversion not found in the original mod.info")


def hook(rep, between):
    # N2: isAttachedDoor without closures
    rep('''    local okSquare, square = pcall(function() return door:getSquare() end)
    if not okSquare or not square then return false end
    local okIndex, index = pcall(function() return door:getObjectIndex() end)
    if okIndex and index ~= nil and tonumber(index) ~= nil and tonumber(index) < 0 then''',
        '''    local okSquare, square = pcall(door.getSquare, door)
    if not okSquare or not square then return false end
    local okIndex, index = pcall(door.getObjectIndex, door)
    if okIndex and index ~= nil and tonumber(index) ~= nil and tonumber(index) < 0 then''')
    # dead computation: the geometry captured here is never read
    rep('''        CPD._observedDoors[key] = state
        captureScannerGeometry(state, playerObj, reportDoor)
        return''', '''        CPD._observedDoors[key] = state
        return''')
    rep('''    state.open = current
    captureScannerGeometry(state, playerObj, reportDoor)
end''', '''    state.open = current
end''')
    # U1: a door first seen at the moment it is toggled still gets its transition
    rep('local function observeDoor(door, playerObj, scanSeen)', 'local function observeDoor(door, playerObj, scanSeen, hintOpen)')
    rep('''    local state = CPD._observedDoors[key]
    if state == nil then
        state = {
            open = current,
            lastSeen = CPD._hookTick,
            lastTransitionMs = 0,
        }
        CPD._observedDoors[key] = state
        return
    end''', '''    local state = CPD._observedDoors[key]
    if state == nil then
        -- hintOpen is what the game says the door was before it was toggled; it is only
        -- trusted for a single door (a double or garage door has several parts)
        local prior = nil
        if hintOpen ~= nil and idDoor == door and not CPD.isGarageDoor(idDoor) and not CPD.isDoubleDoor(idDoor) then
            prior = hintOpen
        end
        local baseline = current
        if prior ~= nil then baseline = prior end
        state = {
            open = baseline,
            lastSeen = CPD._hookTick,
            lastTransitionMs = 0,
        }
        CPD._observedDoors[key] = state
        if prior == nil then return end
    end''')
    # scanner
    between('local function scanNearbyDoors()', 'local function onTick()', DOOR_SCAN)
    rep('''    if (CPD._hookTick % 2) == 0 then
        scanNearbyDoors()
    end
''', '''    local drain = cpdDrainDoorToggles           -- U1, from CPDPerf.jar
    if type(drain) == "function" then
        local toggled = drain()
        if toggled then
            local ok, err = pcall(observeToggledDoors, toggled)
            if not ok then CPD.log("Toggled door observer failed: " .. tostring(err)) end
        end
    end

    if (CPD._hookTick % (type(drain) == "function" and SCAN_PERIOD_EVENTS or SCAN_PERIOD_POLLING)) == 0 then
        scanNearbyDoors()
    end
    if (CPD._hookTick % 600) == 0 then pruneObservedDoors() end
''')
    # C1: both updaters scan Core-owned tables and are no-ops while those are empty
    rep('''    if CPD.updateDoorCrowdBlockedFeedback then
        CPD.updateDoorCrowdBlockedFeedback()
    end
    updatePendingDoorOpens()
    CPD.updatePendingZombieDamage()
''', '''    -- PZ Butter: C1 -- the two updaters only iterate their Core-owned tables; run them
    -- just while those are non-empty (a pairs scan is the emptiness test). The tables are
    -- read fresh each tick: Core.lua replaces _doorCrowdRenderPulses when it clears it.
    if CPD._doorCrowdRenderPulses then
        for _ in pairs(CPD._doorCrowdRenderPulses) do
            if CPD.updateDoorCrowdBlockedFeedback then CPD.updateDoorCrowdBlockedFeedback() end
            break
        end
    end
    updatePendingDoorOpens()
    if CPD._pendingZombieDamage then
        for _ in pairs(CPD._pendingZombieDamage) do
            CPD.updatePendingZombieDamage()
            break
        end
    end
''')
    return HOOK_HEADER.replace("@VERSION@", built_version())


FORCED_HEADER = '''--[[
    CPD_Perf build of CyesPushDoors/ForcedOpening.lua. Same behaviour, far fewer key polls.
    It replaces the original at the same path because inputDown/chord are file-local.
    Regenerate with tools/build_cpd.py after every update of Cye's Push Doors.

      CPD-8  with a keyboard chord, updateForcedOpeningInput polls only from one chord key
             press (OnKeyStartPressed, left/right halves of a modifier both match) to the
             release of the chord, instead of every tick. Mouse chords keep the original
             per-tick polling. A capture, a capture cancel, a chord load and a rebind each
             re-arm one polling pass, so keys already held when the chord changes are seen.
]]

do
    local m = getModInfoByID and getModInfoByID("CyesPushDoors")
    local v = m and m:getModVersion()
    if v and v ~= "@VERSION@" then
        print("[CPD_Perf] WARNING: Cye's Push Doors is " .. tostring(v) .. ", this override was built from @VERSION@; regenerate CPD_Perf with tools/build_cpd.py")
    end
end

'''


def forced(rep, between):
    rep('''local chordLatched = false
local chordButtonOption = nil''', '''local chordLatched = false
local chordPollUntilRelease = true
local chordButtonOption = nil''')
    rep('''    local bothDown = inputDown(chord.first) and inputDown(chord.second)
    if not bothDown then
        chordLatched = false
        return
    end
    if chordLatched then return end''', '''    -- PZ Butter: CPD-8 -- a keyboard chord needs polling only from one key press to its
    -- release; onChordKeyStart (OnKeyStartPressed) raises the flag, the release clears it
    if not chordPollUntilRelease
            and chord.first.kind == "key" and chord.second.kind == "key" then
        return
    end

    local bothDown = inputDown(chord.first) and inputDown(chord.second)
    if not bothDown then
        chordLatched = false
        chordPollUntilRelease = false
        return
    end
    if chordLatched then return end''')
    rep('''local function captureKeyFromMenus(keyCode)
    if not captureActive then return end''', '''-- PZ Butter: CPD-8 -- match a key press against a chord part; inputDown accepts either
-- half of a modifier, so the match does too
local function chordKeyMatches(part, keyCode)
    if part.kind ~= "key" then return false end
    local code = tonumber(part.code)
    if code == nil then return false end
    if keyCode == code then return true end
    for i = 1, #MODIFIER_KEY_PAIRS do
        local pair = MODIFIER_KEY_PAIRS[i]
        if code == pair.left or code == pair.right then
            return keyCode == pair.left or keyCode == pair.right
        end
    end
    return false
end

local function onChordKeyStart(keyCode)
    if captureActive then return end
    keyCode = tonumber(keyCode)
    if keyCode == nil then return end
    if chordKeyMatches(chord.first, keyCode) or chordKeyMatches(chord.second, keyCode) then
        chordPollUntilRelease = true
    end
end

local function captureKeyFromMenus(keyCode)
    if not captureActive then return end''')
    rep('''if Events and Events.OnKeyStartPressed then
    Events.OnKeyStartPressed.Add(captureKeyFromMenus)
end''', '''if Events and Events.OnKeyStartPressed then
    Events.OnKeyStartPressed.Add(captureKeyFromMenus)
    Events.OnKeyStartPressed.Add(onChordKeyStart)
end''')
    rep('    if loadedChord then chord = loadedChord end',
        '    if loadedChord then chord = loadedChord; chordPollUntilRelease = true end')
    rep('''    chord = captured
    captureActive = false''', '''    chord = captured
    chordPollUntilRelease = true
    captureActive = false''')
    rep('''    if not captureActive then return false end
    captureActive = false
    captureStartedAt = 0''', '''    if not captureActive then return false end
    captureActive = false
    chordPollUntilRelease = true
    captureStartedAt = 0''')
    return FORCED_HEADER.replace("@VERSION@", built_version())


def server(rep, between):
    # CPD-7 variant B: a combined counter of non-empty file-local queues, kept exact by
    # cpdSet at every write; the two Core-owned tables stay as pairs-probes.
    rep('local lastPlayerStrengthSnapshotAt = 0', '''local lastPlayerStrengthSnapshotAt = 0

-- PZ Butter: CPD-7 (variant B) -- cpdFilledQueues counts the non-empty file-local queues;
-- cpdSet maintains it at every write (nil/non-nil transition). The two Core-owned tables
-- stay probed here: their writes live in Core.lua, outside this override.
local cpdFilledQueues = 0
local function cpdSet(t, key, value)
    if (t[key] == nil) == (value == nil) then
        t[key] = value
        return
    end
    if value == nil then cpdFilledQueues = cpdFilledQueues - 1 else cpdFilledQueues = cpdFilledQueues + 1 end
    t[key] = value
end''')
    rep('pendingDoors[doorKey] = nil', 'cpdSet(pendingDoors, doorKey, nil)', 4)
    rep('doorCooldowns[doorKey] = now', 'cpdSet(doorCooldowns, doorKey, now)', 4)
    rep('pendingDoors[key] = nil', 'cpdSet(pendingDoors, key, nil)', 2)
    rep('pendingDoors[key] = pending', 'cpdSet(pendingDoors, key, pending)')
    rep('doorCooldowns[key] = now', 'cpdSet(doorCooldowns, key, now)')
    rep('doorCooldowns[key] = nil', 'cpdSet(doorCooldowns, key, nil)')
    rep('forcedOpeningCooldowns[key] = nil', 'cpdSet(forcedOpeningCooldowns, key, nil)')
    rep('forcedOpeningCooldowns[pKey] = now', 'cpdSet(forcedOpeningCooldowns, pKey, now)')
    rep('playerStrengthDoorLocks[key] = nil', 'cpdSet(playerStrengthDoorLocks, key, nil)', 2)
    rep('playerStrengthDoorLocks[lockKey] = nil', 'cpdSet(playerStrengthDoorLocks, lockKey, nil)')
    rep('''playerStrengthDoorLocks[playerStrengthDoorLockKey(player, door)] = {
        desiredOpen = canonicalOpen,
        expiresAt = now + playerStrengthDoorLockDurationMs(),
        player = player,
        door = door,
        doorKey = doorKey,
        transition = transition,
    }''', '''cpdSet(playerStrengthDoorLocks, playerStrengthDoorLockKey(player, door), {
        desiredOpen = canonicalOpen,
        expiresAt = now + playerStrengthDoorLockDurationMs(),
        player = player,
        door = door,
        doorKey = doorKey,
        transition = transition,
    })''')
    rep('playerStrengthSnapshotRequests[key] = nil', 'cpdSet(playerStrengthSnapshotRequests, key, nil)')
    rep('playerStrengthSnapshotRequests[key] = now', 'cpdSet(playerStrengthSnapshotRequests, key, now)')
    rep('playerStrengthReadyClients[key] = true', 'cpdSet(playerStrengthReadyClients, key, true)', 2)
    rep('if online[key] ~= true then playerStrengthReadyClients[key] = nil end',
        'if online[key] ~= true then cpdSet(playerStrengthReadyClients, key, nil) end')
    rep('''local function onTick()
    CPD.updatePendingZombieDamage()
    processPendingDoors()
end''', '''local function onTick()
    -- PZ Butter: CPD-7 (variant B) -- one integer compare while the file-local queues are
    -- empty, plus a probe of the two Core-owned tables
    if cpdFilledQueues == 0 then
        local idle = true
        for _ in pairs(CPD._pendingZombieDamage) do idle = false end
        if idle then for _ in pairs(CPD._pendingZombieNetworkVerify) do idle = false end end
        if idle then return end
    end
    CPD.updatePendingZombieDamage()
    processPendingDoors()
end''')
    return SERVER_HEADER.replace("@VERSION@", built_version())


def options(rep, between):
    header = '''-- CPD_Perf build of CyesPushDoors_ModOptions.lua: refreshFeedbackBinding runs only while the
-- game's options screen is visible (or while a shortcut capture is going on), and with the
-- MainOptions class present it is registered on OnPreUIDraw only for that time too (CPD-10:
-- every show/hide ends in setVisible on the one MainOptions instance). Regenerate with
-- tools/build_cpd.py after every update of Cye's Push Doors.

'''
    rep('''if Events.OnPreUIDraw then
    Events.OnPreUIDraw.Add(refreshFeedbackBinding)
elseif Events.OnTick then''', '''local function throttledFeedbackBinding()
    if not forcedOpeningCaptureGuard then
        local mo = MainOptions and MainOptions.instance
        if mo and mo.javaObject and not mo:getIsVisible() then return end
    end
    refreshFeedbackBinding()
end

-- CPD-10: register the handler only while the screen is shown or a capture runs.
-- throttledFeedbackBinding keeps CPD-5's visibility test as the safety net, so a stale
-- registration costs one dispatch, and without the MainOptions class the handler stays
-- registered (the CPD-5 behaviour).
local pzbHandlerOn = false
local function pzbSyncRegistration(shown)
    if shown or forcedOpeningCaptureGuard then
        if not pzbHandlerOn then
            Events.OnPreUIDraw.Add(throttledFeedbackBinding)
            pzbHandlerOn = true
        end
    elseif pzbHandlerOn then
        Events.OnPreUIDraw.Remove(throttledFeedbackBinding)
        pzbHandlerOn = false
    end
end

if Events.OnPreUIDraw and MainOptions and type(MainOptions.setVisible) == "function" then
    local pzbInheritedSetVisible = MainOptions.setVisible
    function MainOptions:setVisible(visible, ...)
        pzbInheritedSetVisible(self, visible, ...)
        pzbSyncRegistration(visible == true)
    end
    print("[PZButter_CyesPushDoors] CPD-10 on")
elseif Events.OnPreUIDraw then
    Events.OnPreUIDraw.Add(throttledFeedbackBinding)
    print("[PZButter_CyesPushDoors] CPD-10 off (no MainOptions class)")
elseif Events.OnTick then''')
    return header


edit("shared/CyesPushDoors/Hook.lua", hook)
edit("client/CyesPushDoors/ForcedOpening.lua", forced)
edit("server/CyesPushDoors_Server.lua", server)
edit("client/CyesPushDoors_ModOptions.lua", options)
