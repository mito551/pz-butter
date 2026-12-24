#!/usr/bin/env python3
"""
Generates the CD_Perf overrides from the installed Companion Dogs files.

    build_cd.py <CompanionDogs/42/media/lua dir> <CD_Perf/42/media/lua dir>

Every replacement is asserted to match exactly once, so a changed original fails loudly.
"""
import sys, os, difflib, hashlib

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
    write_upstream_patch(p, rel, t)


UPSTREAM = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "upstream")


def write_upstream_patch(orig_path, rel, new_text):
    """Unified diff original -> override, in the original's line endings.
    Apply from the Companion Dogs 42/media/lua folder with: patch -p1 < <file>"""
    raw = open(orig_path, encoding="utf-8", newline="").read()
    eol = "\r\n" if "\r\n" in raw else "\n"
    new_raw = new_text.replace("\r\n", "\n").replace("\n", eol)
    diff = difflib.unified_diff(raw.splitlines(True), new_raw.splitlines(True),
                                "a/" + rel, "b/" + rel)
    name = "perf-" + rel.replace("/", "_") + ".patch"
    os.makedirs(UPSTREAM, exist_ok=True)
    sums = os.path.join(UPSTREAM, rel + ".sha256")   # tools/fixmods.py stops a build when the installed file is not this one
    os.makedirs(os.path.dirname(sums), exist_ok=True)
    open(sums, "w", encoding="ascii").write(hashlib.sha256(open(orig_path, "rb").read()).hexdigest() + "\n")
    open(os.path.join(UPSTREAM, name), "w", encoding="utf-8", newline="").write("".join(diff))


def built_version():
    for line in open(os.path.join(SRC, "..", "..", "mod.info"), encoding="utf-8"):
        if line.startswith("modversion="):
            return line.split("=", 1)[1].strip()
    raise AssertionError("modversion not found in the original mod.info")


HOOK_HEADER = '''--[[
    CD_Perf build of Companion Dogs. Same behaviour, much less work per tick.
    Regenerate with tools/build_cd.py after every update of Companion Dogs.
]]
do
    local m = getModInfoByID and getModInfoByID("CompanionDogs")
    local v = m and m:getModVersion()
    if v and v ~= "@VERSION@" then
        print("[CD_Perf] WARNING: Companion Dogs is " .. tostring(v) .. ", this override was built from @VERSION@; regenerate CD_Perf with tools/build_cd.py")
    end
end

'''

# The window's zombies come from CD.PerfNear, filtered with the original's owner-aware test; hostile dogs
# (CD.hdSet) are not zombies, so they are added from that set with the same window test.
THREAT_SCAN = '''    local owner = CD.getOwnerPlayer(animal)
    local list = CD.PerfNear.zombies(animal, cx, cy, z, R, function(o) return isCombatThreat(o, owner) end)
    for o in pairs(CD.hdSet or {}) do
        if not instanceof(o, "IsoZombie") and o:isExistInTheWorld() and math.floor(o:getZ()) == z
                and math.abs(math.floor(o:getX()) - cx) <= R and math.abs(math.floor(o:getY()) - cy) <= R
                and isCombatThreat(o, owner) then
            list[#list + 1] = o
        end
    end
'''


def threat(rep, between):
    between('    local cell = getCell()\n    if not cell then return {} end\n    local list = {}\n    local owner = CD.getOwnerPlayer(animal)\n'
            '    CD.perfCount(perfKey or "sq.zombies", (2 * R + 1) * (2 * R + 1))\n    for dx = -R, R do',
            '    CD.zbox[id] = { seq = CD.zseq, cx = cx, cy = cy, z = z, R = R, list = list }',
            THREAT_SCAN)
    return HOOK_HEADER.replace("@VERSION@", built_version())


CFG = '''local function cfgOn(key)
    local c = rawget(_G, "CD_PerfPatchConfig")
    return not (type(c) == "table" and c[key] == false)
end
'''


def hunting(rep, between):
    between('    CD.perfCount("sq.wildanimals", (2 * R + 1) * (2 * R + 1))\n    for dx = -R, R do',
            '    return best, count\nend',
            '''    local animals = CD.PerfNear.animals(animal, R)
    for ai = 1, #animals do
        local o = animals[ai]
        if isHuntablePrey(animal, o, classes) then
            local dd = CD.dist2D(animal, o)
            if dd <= radius then
                count = count + 1
                if dd <= bestDist then
                    best, bestDist = o, dd
                end
            end
        end
    end
''')
    return HOOK_HEADER.replace("@VERSION@", built_version())


COMPANION_TICK = '''-- Idle gate: with no dog loaded (CD.dogReg.dogs empty) these only walk their own per-dog
-- tables, which then hold nothing live; stale entries are cleaned when a dog loads again.
-- SKIP: processAnimClears, tickFenceHops, tickFenceSteer, tickFollowSteer, tickFenceLandPush, tickLandGlide, tickCareWatch, tickFallGuard, tickGunGuard, tickCompanionFire, tickDenseSync
-- NEVER: tickMountedDogs (mounted dogs may be outside the animal list), tickCarriedGuard (carried dogs are found by id), tickNetAuthority (holds must expire), maintainFollowers + maintainCombat + tickFollowStream + tickLandStream (together they drop dogs that left and tell clients to stop streaming them), eachPlayerSlice (its ghost scan finds unregistered dogs), everything on the COMPANION_TICK_INTERVAL beat
--
-- Server gate: tickLandStream, tickNetAuthority and tickFollowStream only ever do work on a
-- dedicated server (each begins `if not isServer() then ... end` and every landStreaming writer
-- is isServer()-guarded), and GameServer.server is only ever set in the dedicated server's
-- main(), so in SP they are no-ops anyway; the call sites skip them there. tickHostileDowned is
-- gated on (CD.hdDownCount or 0) > 0, its own first check, so it is only called while a hostile
-- dog is actually downed (hdDownCount is maintained by events, never by the tick).
--
-- CD-11 tick stride (CD_PerfPatchConfig.tickStride = false switches it off):
--   bringActiveOnTeleport runs every 4th tick per player, and passes through when the
--   player's tile changed or a bring can be pending. TELEPORT_BRING_TRIES counts calls,
--   not time (Presence.lua), so the pending window is mirrored here, armed by what arms the
--   mod's own (a jump, leaving an RV interior, rvexit, rventer), CD.TELEPORT_BRING_TRIES long.
--   Until 2026-12-24 any tile change armed it, so a walking player was never strided.
--   tickHostile runs every 2nd tick while no hostile record is active; an engaged dog
--   must step every tick, so skip-candidate ticks scan hdSet (early break) and pass
--   through as soon as one record is not dormant.
--   tickFallGuard runs every 2nd tick and never on the slow-lane tick, so its
--   ownerCache handling stays as it was.

local counter = 0
local followCounter = 0
local strideN = 0                       -- one tick counter shared by all three strides
local brTX, brTY, brPend = {}, {}, {}   -- per player: last tile, mirrored pending window
local armedCmd = {}
-- the two commands that make a bring wait without a jump
local function armOnCommand(name)
    local fn = CD.Server and CD.Server[name]
    if not fn or armedCmd[name] == fn then return end
    armedCmd[name] = function(p, ...)
        if p then brPend[p] = CD.TELEPORT_BRING_TRIES end
        return fn(p, ...)
    end
    CD.Server[name] = armedCmd[name]
end
local function bringStrided(p)
    local px, py = math.floor(p:getX()), math.floor(p:getY())
    local ox, oy = brTX[p], brTY[p]
    if ox ~= px or oy ~= py then
        brTX[p], brTY[p] = px, py
        if ox == nil then
            armOnCommand("rvexit")
            armOnCommand("rventer")
        else
            local dx, dy, jump = px - ox, py - oy, CD.TELEPORT_JUMP_MIN
            local minx, miny = CD.RV_INTERIOR_MIN_X, CD.RV_INTERIOR_MIN_Y
            if dx * dx + dy * dy > jump * jump or (ox > minx and oy > miny and not (px > minx and py > miny)) then
                brPend[p] = CD.TELEPORT_BRING_TRIES
            end
        end
        return CD.bringActiveOnTeleport(p)   -- every tile change, so the mod measures the same distance
    end
    local pend = brPend[p]
    if pend then
        brPend[p] = (pend > 1) and (pend - 1) or nil
        return CD.bringActiveOnTeleport(p)
    end
    if strideN % 4 == 1 then return CD.bringActiveOnTeleport(p) end
end
local function companionTick()
    local t0 = CD.PERF_DEBUG and getTimestampMs() or nil
    local strided = cfgOn("tickStride")
    strideN = strideN + 1
    CD.zseq = (CD.zseq or 0) + 1
    CD._regCounter = (CD._regCounter or 0) + 1
    if CD._regCounter >= CD.DOG_REG_TICKS then
        CD._regCounter = 0
        CD._regTickDriven = true
        CD.pz("srv.dogreg", CD.rebuildDogRegIfChanged)
    end
    local busy = #CD.dogReg.dogs > 0 or not cfgOn("idleGate")
    if busy then CD.pz("srv.animclears", CD.processAnimClears) end
    CD.pz("srv.mounted", CD.tickMountedDogs)
    if busy then
        CD.pz("srv.fencehop", CD.tickFenceHops)
        CD.pz("srv.fencesteer", CD.tickFenceSteer)
        CD.pz("srv.followsteer", CD.tickFollowSteer)
        CD.pz("srv.fencelandpush", CD.tickFenceLandPush)
        CD.pz("srv.landglide", CD.tickLandGlide)
    end
    if isServer() then CD.pz("srv.landstream", CD.tickLandStream) end
    if busy then
        CD.pz("srv.carewatch", CD.tickCareWatch)
        if not strided or (strideN % 2 == 1 and counter < CD.COMPANION_TICK_INTERVAL - 1) then
            CD.pz("srv.fallguard", CD.tickFallGuard)
        end
        CD.pz("srv.gunguard", CD.tickGunGuard)
        CD.pz("srv.fire", CD.tickCompanionFire)
    end
    if strided then
        CD.pz("srv.teleportbring", eachOnlinePlayer, bringStrided)
    else
        CD.pz("srv.teleportbring", eachOnlinePlayer, CD.bringActiveOnTeleport)
    end
    followCounter = followCounter + 1
    if followCounter >= CD.FOLLOW_TICK_INTERVAL then
        followCounter = 0
        CD.pz("srv.followmaint", CD.maintainFollowers)
        CD.pz("srv.combatmaint", CD.maintainCombat)
        CD.pz("srv.carriedguard", CD.tickCarriedGuard)
    end
    if not strided or strideN % 2 == 1 then
        CD.pz("srv.hd.tick", CD.tickHostile)
    elseif CD.hdSet then  -- Kahlua has no next(); an empty set makes the loop below a no-op
        for _, rec in pairs(CD.hdSet) do
            if rec.st ~= "dormant" then
                CD.pz("srv.hd.tick", CD.tickHostile)
                break
            end
        end
    end
    if (CD.hdDownCount or 0) > 0 then CD.pz("srv.hd.down", CD.hdTickDowned) end
    if isServer() then CD.pz("srv.netauth", CD.tickNetAuthority) end
    if busy then CD.pz("srv.densesync", CD.tickDenseSync) end
    if isServer() then CD.pz("srv.followstream", CD.tickFollowStream) end
    CD.pz("srv.companion", CD.eachPlayerSlice, CD.processNearbyDogs, CD.reapPhantomCompanions)
    counter = counter + 1
    if counter < CD.COMPANION_TICK_INTERVAL then
        CD.perfSample(t0)
        return
    end
    counter = 0
    pruneMoveStream()
    CD.pz("srv.zdmgsweep", CD.zdmgSweep)
    CD.pz("srv.invincible", CD.tickCompanionInvincible)
    CD.pz("srv.vet", CD.tickVet)
    CD.pz("srv.breedapproach", CD.tickBreedingApproach)
    CD.pz("srv.gestation", CD.tickGestation)
    CD.pz("srv.passivebreed", CD.tickPassiveBreeding)
    CD.pz("srv.maturation", CD.tickMaturation)
    CD.pz("srv.prunefire", CD.pruneFireState)
    CD.pz("srv.prunegone", pruneGoneDogs)
    CD.pz("srv.adoptorphans", CD.tickAdoptOrphans)
    CD.pz("srv.ownerrename", CD.healOwnerRenames)
    CD.pz("srv.repairowner", CD.repairOwnership)
    CD.pz("srv.splitidentity", CD.repairSplitIdentity)
    CD.pz("srv.reclaimkennel", eachOnlinePlayer, CD.reclaimKennelFromGlobal)
    CD.pz("srv.recoverstash", CD.recoverStashedDogs)
    CD.pz("srv.recoverofflinestash", CD.recoverOfflineStashes)
    CD.pz("srv.recovercarried", CD.recoverCarriedDogs)
    CD.pz("srv.recovertrailer", CD.recoverTraileredDogs)
    CD.pz("srv.reapclones", CD.reapClonesCellWide)
    CD.pz("srv.caretaker", CD.tickCareDogs, worldMinutes())
    CD.perfSample(t0)
end
if cfgOn("tickStride") then
    print("[PZButter_CompanionDogs] CD-11 tick stride on")
else
    print("[PZButter_CompanionDogs] CD-11 tick stride off (CD_PerfPatchConfig.tickStride = false)")
end
'''


def companion(rep, between):
    between('local counter = 0\nlocal followCounter = 0\nlocal function companionTick()',
            'if not isClient() then',
            COMPANION_TICK + '\n')
    # inject cfgOn helper
    rep('CompanionDogs = CompanionDogs or {}\nlocal CD = CompanionDogs\n',
        'CompanionDogs = CompanionDogs or {}\nlocal CD = CompanionDogs\n' + CFG, 1)
    return HOOK_HEADER.replace("@VERSION@", built_version())


HALF_DECL = "local halfN = 0 -- D-047: every-2nd-tick gate (CD_PerfPatchConfig.cadenceHalve = false switches it off)\n"
HALF_GATE = '''    if cfgOn("cadenceHalve") then
        halfN = halfN + 1
        if halfN % 2 == 0 then return end
    end
'''


def cadence(head_old, head_new):
    """D-047: halve an upstream event handler's cadence (every 2nd tick), behind
    CD_PerfPatchConfig.cadenceHalve (default on). Injects the cfgOn helper and the
    gate counter into the file header, then gates the handler head."""
    def build(rep, between):
        rep("CompanionDogs = CompanionDogs or {}\nlocal CD = CompanionDogs\n",
            "CompanionDogs = CompanionDogs or {}\nlocal CD = CompanionDogs\n" + CFG + HALF_DECL, 1)
        rep(head_old, head_new, 1)
        return HOOK_HEADER.replace("@VERSION@", built_version())
    return build


edit("client/CompanionDogs_ForageScout.lua", cadence(
    "local function onForageScout(player)\n    if not player or player:isNpc() then return end\n",
    "local function onForageScout(player)\n    if not player or player:isNpc() then return end\n" + HALF_GATE))
edit("client/CompanionDogs_Bonding.lua", cadence(
    "local function onPlayerUpdate(player)\n    if not player or player:isNpc() then return end\n",
    "local function onPlayerUpdate(player)\n    if not player or player:isNpc() then return end\n" + HALF_GATE))
# CD-13: the 64-square building walk runs in Java (cd.perf.ChunkDefs) when the jar is loaded.
DETECT = """local function detectChunk(chunk)
    local buckets, pending, anyBuilding, seen, live = {}, nil, false, {}, 0
    local function take(def)
        local key = def:getX()..","..def:getY()..","..def:getX2()..","..def:getY2()
        if seen[key] then return end
        seen[key] = true
        local hit = classifyPeek(key)
        if hit == nil then
            pending = pending or {}
            pending[key] = def
        else
            for i = 1, #hit do
                local cname = hit[i]
                buckets[cname] = buckets[cname] or {}
                buckets[cname][key] = def
                anyBuilding = true
            end
        end
    end
    if cdChunkDefs then
        local found = cdChunkDefs(chunk) -- { live squares, distinct BuildingDefs... }
        live = found[1]
        local i = 2
        while found[i] do
            take(found[i])
            i = i + 1
        end
    else
        for ly = 0, 7 do
            for lx = 0, 7 do
                local sq = chunk:getGridSquare(lx, ly, 0)
                if sq then
                    live = live + 1
                    local b = sq:getBuilding()
                    local def = b and b:getDef()
                    if def then take(def) end
                end
            end
        end
    end
    return buckets, pending, anyBuilding, live
end

"""


def spawn(rep, between):
    between("local function detectChunk(chunk)\n", "local function resolveChunk(", DETECT)
    return cadence("local function drainPendingChunks()\n",
                   "local function drainPendingChunks()\n" + HALF_GATE)(rep, between)


edit("server/CompanionDogs_Spawn.lua", spawn)



# Every zombie state change asked for the zombie's target and whether that is a dog before looking at the state's name.
# The states are single objects: one whose name is not the thrown-out one is remembered, and answers with one lookup.
def climb_guard(rep, between):
    rep("local thrownOut = nil\n", "local thrownOut = nil\nlocal other = {}  -- CD_Perf: states seen that are none of the three\n")
    rep("    if not known and thrownOut ~= nil then return end\n", """    if not known then
        if thrownOut ~= nil or other[cur] then return end
        if not string.find(tostring(cur), "GrappledThrownOutWindowState", 1, true) then
            other[cur] = true
            return
        end
    end
""")
    rep("""        if not string.find(tostring(cur), "GrappledThrownOutWindowState", 1, true) then return end
        thrownOut = cur
""", "        thrownOut = cur\n")
    return HOOK_HEADER.replace("@VERSION@", built_version())


edit("shared/CompanionDogs/ZombieClimbGuard.lua", climb_guard)
