--[[
    PZ Butter: ZombieVisibilityFix (Plan 21) — the per-zombie decision in one Java call.

    The target's OnZombieUpdate crosses into Java 4 to 20 times per examined zombie
    (screen test, level, square, distance, view cone, line of sight, sub-tile rays,
    iSeeYou). This patch keeps the mod's stagger timer in Lua (its lines 1040-1082,
    verbatim) and hands everything after that to zvffix.Vis.zvfZombie: one call. The
    tile cache, view cone, stair fade list and jump-scare port live in ZVFFix.jar.

    The original's own OnPlayerUpdate / OnTick / LoadChunk / OnContainerUpdate /
    OnTileRemoved / OnObjectAdded / RenderOpaqueObjectsInWorld keep running (they are
    cheap without the zombie walk and other mods may rely on the mod's public
    functions); ours run beside them and feed the Java state.

    Off (one console line, the mod untouched) when the target file changed, the game
    runs in debug mode (the mod's debug handler shares state we cannot reach), the jar
    is missing, or the mod did not install its handlers. After three Java errors
    zvfTick returns -1: the three originals go back and ours are removed.
]]

local TARGET = "ZombieVisibilityFix"
local TARGET_FILE = "media/lua/client/ZombieVisibilityFix_init.lua"

-- ZombieVisibilityFix_init.lua as it was when this was written, in characters without
-- line ends (the same size golden.sh refuses to run on another version of).
local BUILT_FOR_SIZE = 44054

local function log(s) print("[PZButter_" .. TARGET .. "] " .. s) end

local function targetSize()
    local ok, r = pcall(getModFileReader, TARGET, TARGET_FILE, false)
    if ok and r then
        local n, line = 0, r:readLine()
        while line do n = n + #line; line = r:readLine() end
        r:close()
        return n
    end
end

-- ---- our state: the stagger timer (the target's lines 241, 583 upvalues) ----
local me             -- localPlayer
local aiming         -- ply_aiming
local disabled       -- MOD_DISABLED
local aimingOnly     -- AIMING_ONLY
local interval       -- STAGGER_INTERVAL
local now = 0        -- current_time
local wentDown = 0   -- ply_zWentDown
local chunks = false  -- newchunks (a Java boolean parameter: nil would throw in zvfTick)
local stagger, seed = {}, 0    -- staggerZombies, staggerZombiesSeed

local lastSent = {}                     -- the eight zvfOptions values, sent only on change
local sandboxDetection, sandboxHard      -- read once at install
local originals = {}                    -- the three saved original handlers

local function pollOptions()
    local opts = PZAPI.ModOptions:getOptions(TARGET)
    if not opts then return end

    local values = {}
    for _, name in ipairs { "enabled", "aimingonly", "jumpscare", "subtile", "stairs",
        "alpha", "alpha_stairs", "stagger", "maxdist", "zomvision", "hardmode" } do
        local o = opts:getOption(name)
        values[name] = o and o:getValue()
    end

    -- the mod's own rules (its lines 120-156); enabled, aimingonly and stagger stay here
    disabled = not values.enabled
    aimingOnly = values.aimingonly
    interval = 1 / values.stagger

    local sent = {
        values.jumpscare,                                            -- jumpscares
        values.subtile,                                             -- subtile
        values.stairs,                                              -- stairs
        values.alpha,                                               -- alpha
        values.alpha_stairs,                                        -- alphaStairs
        values.maxdist ~= 0 and values.maxdist * values.maxdist or 0,   -- maxDistSq
        sandboxDetection or values.zomvision,                        -- zombieDetection
        sandboxHard or values.hardmode,                             -- hardMode
    }

    for i = 1, 8 do
        if sent[i] ~= lastSent[i] then
            lastSent = sent
            return zvfOptions(sent[1], sent[2], sent[3], sent[4], sent[5], sent[6], sent[7], sent[8])
        end
    end
end

local restore   -- forward: ourTick hands over to it when Java reports broken

local function ourPlayerUpdate(ply)
    if ply ~= me then
        if ply:getIndex() ~= 0 then return end
        me = ply
    end
    aiming = nil
    zvfPlayer(ply)
end

local function ourTick(ticks)
    pollOptions()
    local t = zvfTick(ticks, chunks)
    chunks = false
    if t < 0 then
        restore()
    else
        now = t
    end
end

local function ourLoadChunk() chunks = true end

local function ourContainerUpdate(obj)
    if obj == nil then zvfDoors() end
end

local function ourObject(obj)
    if obj then zvfObject(obj) end
end

local function ourZombieCreate(zom)
    stagger[zom] = nil
    zvfZombieCreate(zom)
end

local function ourZombieDead(zom)
    stagger[zom] = nil
end

local function ourRender(pIdx, _, _, z)
    if pIdx == 0 then wentDown = zvfRender(z) end
end

local function ourZombieUpdate(zom)
    -- ZombieVisibilityFix_init.lua lines 1040-1082, only the names changed:
    -- MOD_DISABLED=disabled, localPlayer=me, AIMING_ONLY=aimingOnly, ply_aiming=aiming
    -- (me:isAiming()), staggerZombies=stagger, staggerZombiesSeed=seed, current_time=now,
    -- ply_zWentDown=wentDown, STAGGER_INTERVAL=interval
    if disabled then return end

    if not me then return end

    if aimingOnly then
        if aiming == nil then aiming = me:isAiming() end

        if not aiming then
            if stagger[zom] then stagger[zom] = nil end

            return
        end
    end

    local stag = stagger[zom]

    if not stag then
        seed = seed + 1
        stag = now + ((seed * 0.618033988749895) % 1) * interval
        stagger[zom] = stag
    elseif stag < 0 then
        stagger[zom] = nil
    elseif now < stag then
        if now > wentDown then return end
        stag = 0
    else
        stag = stag + interval
        if stag > now then stagger[zom] = stag else stagger[zom] = nil end
    end

    local r = zvfZombie(zom, stag)
    if r ~= 0 then stagger[zom] = r end
end

local function install()
    local zvf = ZombieVisibilityFix

    local size = targetSize()
    if size ~= BUILT_FOR_SIZE then
        return log("off (target changed: " .. tostring(size) .. " characters, expected "
            .. BUILT_FOR_SIZE .. ")")
    end

    if isDebugEnabled() then
        return log("off (debug mode)")
    end

    if not zvfZombie then
        return log("off (jar missing)")
    end

    if type(zvf) ~= "table" or type(zvf.events) ~= "table"
        or type(zvf.events.OnZombieUpdate) ~= "function" then
        return log("off (mod did not install)")
    end

    sandboxDetection = SandboxVars.ZomVisFix.AffectZombieVision
    sandboxHard = SandboxVars.ZomVisFix.HardMode

    pollOptions()   -- sends once: lastSent starts nil

    local ev = zvf.events

    originals.OnZombieUpdate = ev.OnZombieUpdate
    originals.OnZombieCreate = ev.OnZombieCreate
    originals.OnZombieDead = ev.OnZombieDead

    Events.OnZombieUpdate.Remove(ev.OnZombieUpdate)
    Events.OnZombieCreate.Remove(ev.OnZombieCreate)
    Events.OnZombieDead.Remove(ev.OnZombieDead)

    -- ours go where the mod keeps them, so its hot reload replaces them again
    ev.OnZombieUpdate = ourZombieUpdate
    ev.OnZombieCreate = ourZombieCreate
    ev.OnZombieDead = ourZombieDead

    Events.OnZombieUpdate.Add(ourZombieUpdate)
    Events.OnZombieCreate.Add(ourZombieCreate)
    Events.OnZombieDead.Add(ourZombieDead)

    Events.OnPlayerUpdate.Add(ourPlayerUpdate)
    Events.OnTick.Add(ourTick)
    Events.LoadChunk.Add(ourLoadChunk)
    Events.OnContainerUpdate.Add(ourContainerUpdate)
    Events.OnTileRemoved.Add(ourObject)
    Events.OnObjectAdded.Add(ourObject)
    Events.RenderOpaqueObjectsInWorld.Add(ourRender)

    local origClean = zvf._cleancache
    zvf._cleancache = function()
        origClean()
        zvfClean()
        for k in pairs(stagger) do stagger[k] = nil end
        seed = 0
    end

    log("on")
end

function restore()
    Events.OnZombieUpdate.Remove(ourZombieUpdate)
    Events.OnZombieCreate.Remove(ourZombieCreate)
    Events.OnZombieDead.Remove(ourZombieDead)
    Events.OnPlayerUpdate.Remove(ourPlayerUpdate)
    Events.OnTick.Remove(ourTick)
    Events.LoadChunk.Remove(ourLoadChunk)
    Events.OnContainerUpdate.Remove(ourContainerUpdate)
    Events.OnTileRemoved.Remove(ourObject)
    Events.OnObjectAdded.Remove(ourObject)
    Events.RenderOpaqueObjectsInWorld.Remove(ourRender)

    local ev = ZombieVisibilityFix.events

    Events.OnZombieUpdate.Add(originals.OnZombieUpdate)
    Events.OnZombieCreate.Add(originals.OnZombieCreate)
    Events.OnZombieDead.Add(originals.OnZombieDead)

    ev.OnZombieUpdate = originals.OnZombieUpdate
    ev.OnZombieCreate = originals.OnZombieCreate
    ev.OnZombieDead = originals.OnZombieDead

    log("off (errors), original restored")
end

if ZombieVisibilityFix and ZombieVisibilityFix.pzbDone then return end

Events.OnGameStart.Add(function()
    if not ZombieVisibilityFix or ZombieVisibilityFix.pzbDone then return end
    ZombieVisibilityFix.pzbDone = true
    install()
end)
