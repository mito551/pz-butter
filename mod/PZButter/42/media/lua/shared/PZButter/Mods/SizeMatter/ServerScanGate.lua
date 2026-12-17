-- PZ Butter fix for Size Matters 0.4.4 and 0.4.4.1 (SM-1 server half). VSMServer's scan asks
-- P.assignZombie and Morph.assignZombie for every managed zombie once a second; the
-- two assignments are deterministic, so each zombie is stamped in its modData and the
if not (PZButter and PZButter.smooth and PZButter.smooth.sizematter) then return end
-- calls are skipped once two consecutive runs changed nothing under the same sandbox
-- generation. A-Life-owned zombies always run. Single player and dedicated servers.
local BUILT_FOR = { ["0.4.4"] = true, ["0.4.4.1"] = true }

if PZButter and PZButter.smServerGate then return end
PZButter = PZButter or {}

local okP, P = pcall(require, "VSMPolicy")
local okM, Morph = pcall(require, "VSMMorphPolicy")
if not (okP and type(P) == "table" and type(P.assignZombie) == "function"
        and okM and type(Morph) == "table" and type(Morph.assignZombie) == "function") then
    print("[PZButter sizeMatter] server scan gate off (policy modules not found)")
    return
end
local info = getModInfoByID and getModInfoByID("SizeMatter")
local v = info and info:getModVersion()
if not BUILT_FOR[v] then
    print("[PZButter sizeMatter] server scan gate off (Size Matters is " .. tostring(v) .. ", built for 0.4.4.1)")
    return
end

local HEIGHT = P.KEY or "ZomboidTest1_HeightCm_v1"
local op, om = P.assignZombie, Morph.assignZombie

-- gen: changes when the sandbox options or the performance/profession switches change;
-- sampled once now and then every 60th tick (the signature joins every Zombie*/NPC*
-- option). ponytail: a change is seen up to a second late; sample more often if that
-- ever shows.
local gen = 0
local lastSig = nil
local profOn = false
local function signature()
    local sv = SandboxVars and SandboxVars.ViewpointSizeMatters
    local parts = {}
    if type(sv) == "table" then
        local keys = {}
        for k in pairs(sv) do
            if type(k) == "string" and (k:sub(1, 6) == "Zombie" or k:sub(1, 3) == "NPC" or k == "FunMode") then keys[#keys + 1] = k end
        end
        table.sort(keys)
        for _, k in ipairs(keys) do parts[#parts + 1] = k .. "=" .. tostring(sv[k]) end
    end
    local okPerf, perf = pcall(require, "VSMZombiePerformance")
    parts[#parts + 1] = "perf=" .. tostring(okPerf and type(perf) == "table" and perf.enabled and perf.enabled() or false)
    local okProf, prof = pcall(require, "VSMZombieProfession")
    parts[#parts + 1] = "prof=" .. tostring(okProf and type(prof) == "table" and prof.enabled and prof.enabled() or false)
    profOn = okProf and type(prof) == "table" and prof.enabled and prof.enabled() or false
    return table.concat(parts, "|")
end
local function sample()
    local sig = signature()
    if sig ~= lastSig then
        if lastSig ~= nil then gen = gen + 1 end
        lastSig = sig
    end
end
sample()
local ticks = 0
Events.OnTick.Add(function()
    ticks = ticks + 1
    if ticks % 60 == 0 then sample() end
end)

-- one gate per assignment. stamp key prefix: the wrapper compares the fields it read
-- before the run with what the run left behind; two unchanged runs under one gen let
-- the call be skipped. A-Life ownership is a stamped field: a zombie handed to A-Life
-- (or handed back) is re-run at once.
local function gate(orig, prefix, readFields, N, skipValue, pending)
    return function(z)
        local okm, md = pcall(z.getModData, z)
        if not okm or type(md) ~= "table" then return orig(z) end
        -- A-Life zombies always run: their height is not one of the stamped fields
        if md.ProjectALifeOwned == true or md.ProjectALifeActor == true or (pending and pending(md)) then return orig(z) end
        local genKey, nKey = prefix .. "Gen", prefix .. "N"
        if md[genKey] == gen then
            local same = (md[prefix .. "N"] or 0) >= 2
            if same then
                for i = 1, N do
                    local cur = readFields(i, z, md)
                    if cur ~= md[prefix .. i] then same = false break end
                end
            end
            if same then return skipValue(md) end
            local pre = {}
            for i = 1, N do pre[i] = readFields(i, z, md) end
            local res = orig(z)
            local changed = false
            for i = 1, N do
                local post = readFields(i, z, md)
                if post ~= pre[i] then changed = true end
                md[prefix .. i] = post
            end
            md[genKey] = gen
            md[nKey] = changed and 1 or (md[nKey] or 0) + 1
            return res
        end
        -- first sight (or a generation change): run, then start counting
        local res = orig(z)
        for i = 1, N do md[prefix .. i] = readFields(i, z, md) end
        md[genKey] = gen
        md[nKey] = 1
        return res
    end
end

local function pField(i, z, md)
    if i == 1 then return z:getPersistentOutfitID() end
    if i == 2 then return z:isFemale() end
    if i == 3 then return md.ProjectALifeOwned end
    if i == 4 then return md.ProjectALifeActor end
    if i == 5 then return md[HEIGHT] end
    if i == 6 then return md.VSM_ZombieProfile end
    if i == 7 then return md.VSM_ZombieProfileSlot end
    if i == 8 then return md.VSM_ZombieProfileToken end
    return md.VSM_Details
end

local function mField(i, z, md)
    if i == 1 then return z:getPersistentOutfitID() end
    if i == 2 then return z:isFemale() end
    if i == 3 then return md.ProjectALifeOwned end
    if i == 4 then return md.ProjectALifeActor end
    if i == 5 then return md.VSM_BodyShape end
    if i == 6 then return md.VSM_Muscular end
    if i == 7 then return md.VSM_MorphZombieToken end
    if i == 8 then return md.VSM_ProfessionMorphToken end
    return md.VSM_MorphProfession
end

P.assignZombie = gate(op, "VSM_pzbA", pField, 9, function(md) return md[HEIGHT] end)
Morph.assignZombie = gate(om, "VSM_pzbB", mField, 9, function() return nil end,
    -- the profession is resolved some time after the zombie appears; unchanged answers until then mean "not yet"
    function(md) return profOn and md.VSM_ProfessionMorphToken == nil end)
PZButter.smServerGate = true
print("[PZButter sizeMatter] server scan gate on")
