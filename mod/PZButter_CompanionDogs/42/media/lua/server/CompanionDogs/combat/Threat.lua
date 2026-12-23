--[[
    CD_Perf build of Companion Dogs. Same behaviour, much less work per tick.
    Regenerate with tools/build_cd.py after every update of Companion Dogs.
]]
do
    local m = getModInfoByID and getModInfoByID("CompanionDogs")
    local v = m and m:getModVersion()
    if v and v ~= "0.9.2" then
        print("[CD_Perf] WARNING: Companion Dogs is " .. tostring(v) .. ", this override was built from 0.9.2; regenerate CD_Perf with tools/build_cd.py")
    end
end

CompanionDogs = CompanionDogs or {}
local CD = CompanionDogs

local function worldMinutes()
    return getGameTime():getWorldAgeHours() * 60
end

---@param o IsoMovingObject|nil
---@param owner IsoPlayer|nil the dog's owner, passed to the CD.npcChecks
---@return boolean
---@nodiscard
local function isThreatZombie(o, owner)
    if not instanceof(o, "IsoZombie") or o:isDead() then return false end
    if CD.isFriendlyNPC(o, owner) then return false end
    local grappleOnly = o:isReanimatedForGrappleOnly()
    local fake = o:isFakeDead() or o:getVariableBoolean("bfakedead")
    return not grappleOnly and not fake
end

---Zombie threat, a hostile dog under the hostile AI, or an IsoPlayer NPC a CD.npcChecks calls hostile.
---@param o IsoMovingObject|nil
---@param owner IsoPlayer|nil the dog's owner, passed to the CD.npcChecks
---@return boolean
---@nodiscard
local function isCombatThreat(o, owner)
    if isThreatZombie(o, owner) then return true end
    local hd = CD.hdSet
    if hd ~= nil and hd[o] ~= nil then return not o:isDead() end
    return CD.isHostileNpcPlayer(o, owner)
end

---Who the threat is going after: the hostile dog's target, the zombie's, or the owner for a hostile NPC, whose own target is not readable.
---@param o IsoMovingObject
---@param owner IsoPlayer|nil the dog's owner
---@return IsoGameCharacter|nil
---@nodiscard
function CD.threatTargetOf(o, owner)
    local rec = CD.hdSet and CD.hdSet[o]
    if rec then return rec.tgt end
    if instanceof(o, "IsoZombie") then return o:getTarget() end
    if owner ~= nil and CD.isNpcPlayer(o) then return owner end
    return nil
end

-- getSquare() ~= nil nao prova que o zumbi existe a remoçao só o tira de movingObjects e nunca
-- zera o campo. Quem responde e a lista de movingObjects do square.
---@param o IsoMovingObject|nil
---@return boolean
---@nodiscard
function CD.inWorldNow(o)
    if not o then return false end
    local sq = o:getSquare()
    if not sq then return false end
    local mo = sq:getMovingObjects()
    for i = 0, mo:size() - 1 do
        if mo:get(i) == o then return true end
    end
    return false
end

CD.zbox = CD.zbox or {}
CD.zseq = CD.zseq or 0

local function stockThreats(cx, cy, z, R, owner)
    local cell = getCell()
    if not cell then return {} end
    local list = {}
    for dx = -R, R do
        for dy = -R, R do
            local sq = cell:getGridSquare(cx + dx, cy + dy, z)
            local mo = sq and sq:getMovingObjects()
            if mo then
                for i = 0, mo:size() - 1 do
                    local o = mo:get(i)
                    if isCombatThreat(o, owner) then list[#list + 1] = o end
                end
            end
        end
    end
    return list
end

---Threat zombies in the square window of radius R around a tile; reuses this tick's snapshot of the dog when a wider window already covers it.
---@param animal IsoAnimal
---@param cx integer window center tile
---@param cy integer
---@param z integer
---@param R integer radius in tiles
---@param perfKey string|nil
---@return IsoZombie[]
function CD.zsnap(animal, cx, cy, z, R, perfKey)
    local id = CD.animKey(animal)
    local m = CD.zbox[id]
    if m and m.seq == CD.zseq and m.z == z
        and math.abs(cx - m.cx) + R <= m.R and math.abs(cy - m.cy) + R <= m.R then
        if cx == m.cx and cy == m.cy and R == m.R then return m.list end
        local out = {}
        for i = 1, #m.list do
            local o = m.list[i]
            if math.abs(math.floor(o:getX()) - cx) <= R and math.abs(math.floor(o:getY()) - cy) <= R then
                out[#out + 1] = o
            end
        end
        return out
    end

    local owner = CD.getOwnerPlayer(animal)
    -- 0.9.2: with an NPC mod registered, hostile NPC players are threats too, and PerfNear only knows zombies
    if type(CD.npcChecks) == "table" and #CD.npcChecks > 0 then return stockThreats(cx, cy, z, R, owner) end
    local list = CD.PerfNear.zombies(animal, cx, cy, z, R, function(o) return isCombatThreat(o, owner) end)
    for o in pairs(CD.hdSet or {}) do
        if not instanceof(o, "IsoZombie") and o:isExistInTheWorld() and math.floor(o:getZ()) == z
                and math.abs(math.floor(o:getX()) - cx) <= R and math.abs(math.floor(o:getY()) - cy) <= R
                and isCombatThreat(o, owner) then
            list[#list + 1] = o
        end
    end
    CD.zbox[id] = { seq = CD.zseq, cx = cx, cy = cy, z = z, R = R, list = list }
    return list
end

---True when this pass skips the zombie scan; each call spends one of the skips a quiet streak earned.
---@param d table companion ModData
---@return boolean
function CD.scanQuietSkip(d)
    if CD.SCAN_QUIET_SKIP_MAX <= 0 then return false end
    if (d.zSkip or 0) > 0 then
        d.zSkip = d.zSkip - 1
        return true
    end
    return false
end

---After SCAN_QUIET_STREAK empty scans in a row, the next SCAN_QUIET_SKIP_MAX scans are skipped.
---@param d table companion ModData
---@param found boolean the scan saw a zombie
function CD.scanQuietResult(d, found)
    if found then
        d.zQuiet, d.zSkip = 0, 0
        return
    end
    d.zQuiet = (d.zQuiet or 0) + 1
    if d.zQuiet >= CD.SCAN_QUIET_STREAK then
        d.zSkip = CD.SCAN_QUIET_SKIP_MAX
    end
end

---Something is going on: drops the quiet streak and any pending skip, so the next pass scans.
---@param d table companion ModData
function CD.scanAlert(d)
    d.zQuiet, d.zSkip = 0, 0
end

local function pathBlocked(fromObj, toObj)
    local blocked = false
    if fromObj and toObj then
        blocked = LosUtil.lineClearCollide(
            math.floor(toObj:getX()), math.floor(toObj:getY()), math.floor(toObj:getZ()),
            math.floor(fromObj:getX()), math.floor(fromObj:getY()), math.floor(fromObj:getZ()),
            false)
    end
    return blocked
end
CD.isThreatZombie, CD.isCombatThreat, CD.pathBlocked = isThreatZombie, isCombatThreat, pathBlocked

local SCAN_LOS_CAP = 8
local STAIR_DETOUR = 3
local NO_STAIRS = {}

local function regionReach(region, tx, ty, straight)
    if region.truncated then return true end
    if math.abs(tx - region.sx) > region.radius or math.abs(ty - region.sy) > region.radius then return true end
    local depth = region.set[tx * CD.TILEKEY_STRIDE + ty]
    if not depth then return false end
    return depth <= straight * CD.COMBAT_DETOUR_FACTOR + CD.COMBAT_DETOUR_ADD + (region.drift or 0)
end

-- out (opcional) recebe ate outMax zumbis com caminho livre, na mesma ordem de prioridade do retorno.
local function scanZombies(animal, radius, owner, ref, allowNil, stairs, out, outMax)
    local ax = math.floor(animal:getX())
    local ay = math.floor(animal:getY())
    local az = math.floor(animal:getZ())
    local id = CD.animKey(animal)
    local R = math.ceil(radius)
    local refZ = ref and math.floor(ref:getZ()) or az
    local cx, cy, Rwin = ax, ay, R
    local ownerSide = ref ~= nil and ref ~= animal
    if ownerSide then
        local dOR = CD.dist2D(animal, ref)
        if dOR > 1 then
            cx = math.floor((animal:getX() + ref:getX()) / 2)
            cy = math.floor((animal:getY() + ref:getY()) / 2)
            Rwin = math.min(R + math.ceil(dOR / 2), R + 6)
        end
    end
    local region, regionTried
    local unr = CD.combatUnreach[id]
    local unrNow = unr and getTimestampMs() or 0
    local cands, count, threatensUs = {}, 0, false
    -- Alcateia do dono: lobo selvagem que nao esta atras de ninguem nao e alvo, senao o cao o provocaria.
    local truce = owner ~= nil and CD.ownerBoostOn(owner, "packbond")
    local hdSet = CD.hdSet
    local zlist = CD.zsnap(animal, cx, cy, az, Rwin, "sq.zombies")
    local slist = NO_STAIRS
    if stairs then
        slist = CD.stairThreats(animal, id, ax, ay, az)
    end
    local nz = #zlist
    for zi = 1, nz + #slist do
        local st = slist[zi - nz]
        local o = zlist[zi]
        if st then
            o = st.o
        end
        local coolUntil = unr and unr[o]
        if coolUntil and coolUntil <= unrNow then
            unr[o] = nil
            coolUntil = nil
        end
        local hd = truce and hdSet[o]
        local packMate = hd and hd.wolf and hd.tgt == nil
        if not coolUntil and not packMate then
            local dDog, dRef
            if st then
                dDog = st.est
                dRef = ownerSide and (CD.dist2D(ref, o) + STAIR_DETOUR) or dDog
            else
                dDog = CD.dist2D(animal, o)
                dRef = ref and CD.dist2D(ref, o) or dDog
            end
            if dDog <= radius or (ownerSide and dRef <= radius) then
                local tgtOwner, tgtDog = false, false
                local t = CD.threatTargetOf(o, owner)
                if t ~= nil then
                    if owner and t == owner then
                        tgtOwner = true
                    end
                    if t == animal then
                        tgtDog = true
                    end
                end
                if tgtOwner or tgtDog then
                    threatensUs = true
                end
                if not regionTried then
                    regionTried = true
                    region = CD.combatReachRegion(animal)
                end
                local reach = true
                if region then
                    if st then
                        reach = regionReach(region, st.nx, st.ny, st.dNear)
                    elseif math.floor(o:getZ()) == az then
                        reach = regionReach(region, math.floor(o:getX()), math.floor(o:getY()), dDog)
                    end
                end
                if dDog <= radius then
                    count = count + 1
                end
                if reach then
                    cands[#cands + 1] = {
                        o = o, dDog = dDog, dRef = dRef,
                        active = tgtOwner or tgtDog,
                        sameZ = math.floor(o:getZ()) == refZ,
                        stair = st ~= nil,
                    }
                end
            end
        end
    end
    if #cands == 0 then return nil, count, threatensUs end

    table.sort(cands, function(a, b)
        if a.active ~= b.active then return a.active end
        if a.dRef ~= b.dRef then return a.dRef < b.dRef end
        return a.dDog < b.dDog
    end)

    local fallback, tested = nil, 0
    for _, c in ipairs(cands) do
        if c.active or c.sameZ or c.stair then
            if not fallback then
                fallback = c.o
            end
            if tested < SCAN_LOS_CAP then
                tested = tested + 1
                if not pathBlocked(animal, c.o) then
                    if not out then return c.o, count, threatensUs end
                    out[#out + 1] = c.o
                    if #out >= outMax then break end
                end
            end
        end
    end

    if out and out[1] then return out[1], count, threatensUs end
    if fallback then return fallback, count, threatensUs end
    if allowNil then return nil, count, threatensUs end
    return cands[1].o, count, threatensUs
end
CD.scanZombies = scanZombies

local function playerFighting(owner)
    return owner ~= nil and owner:isAttacking()
end
CD.playerFighting = playerFighting

local function warnRefusalInCombat(animal, owner, d)
    if not owner or not playerFighting(owner) then return end
    local now = worldMinutes()
    if d.lastRefuseWarnMin and (now - d.lastRefuseWarnMin) < CD.REFUSE_WARN_COOLDOWN_MIN then return end
    d.lastRefuseWarnMin = now
    CD.notifyOwner(owner, "refused", { reason = CD.refusalReason(animal), name = d.name, breed = CD.getBreed(animal) })
end

local function updatePanicNotify(animal, owner, d)
    local tier = CD.panicTier(animal)
    if tier >= 2 and (d.lastPanicTier or 0) < 2 then
        CD.notifyOwner(owner, "panic", { name = d.name, breed = CD.getBreed(animal) })
    end
    d.lastPanicTier = tier
end

CD.updatePanicNotify = updatePanicNotify
CD.warnRefusalInCombat = warnRefusalInCombat
