if not PZButter then return end
-- PZ Butter fix for Size Matters 0.4.4: SM-1. The A-Life assign handler and the morph handler are replaced by one gate that
-- skips a zombie once two consecutive real runs changed nothing. Single player only.
local BUILT_FOR = "0.4.4"

Events.OnGameStart.Add(function()
    local C = PZButter.Census
    if not C then print("[PZButter_SizeMatter] zombie gate off (needs PZ Butter census)") return end
    if isClient() or isServer() then print("[PZButter_SizeMatter] zombie gate off (multiplayer)") return end
    local info = getModInfoByID and getModInfoByID("SizeMatter")
    local v = info and info:getModVersion()
    if v ~= BUILT_FOR then
        print("[PZButter_SizeMatter] zombie gate off (Size Matters is " .. tostring(v) .. ", built for " .. BUILT_FOR .. ")")
        return
    end
    if PZButter.smGate then return end
    C.finish()
    local function file(name)
        return function(e)
            return type(e.file) == "string" and e.file:gsub("\\", "/"):lower():find(name, 1, true) ~= nil
        end
    end
    local alife, alifeWhy = C.route("OnZombieUpdate", file("/shared/vsmalifeevents.lua"))
    local morph, morphWhy = C.route("OnZombieUpdate", file("/client/vsmmorphzombies.lua"))
    if not (alife and morph) then
        if alife then Events.OnZombieUpdate.Add(alife) end
        if morph then Events.OnZombieUpdate.Add(morph) end
        print("[PZButter_SizeMatter] zombie gate off (handler not found: alife " .. tostring(alifeWhy or "ok")
            .. ", morph " .. tostring(morphWhy or "ok") .. ")")
        return
    end
    PZButter.smGate = true

    local HEIGHT = "ZomboidTest1_HeightCm_v1"
    -- gen: changes when the sandbox options change; prof: body-by-profession on this tick
    local gen = getTimestampMs()
    local lastSig, prof = nil, false
    local function signature()
        local sv = SandboxVars and SandboxVars.ViewpointSizeMatters
        if type(sv) ~= "table" then return "none" end
        local keys = {}
        for k in pairs(sv) do
            if type(k) == "string" and (k:sub(1, 6) == "Zombie" or k:sub(1, 3) == "NPC" or k == "FunMode") then keys[#keys + 1] = k end
        end
        table.sort(keys)
        local parts = { tostring(sv) }
        for _, k in ipairs(keys) do parts[#parts + 1] = k .. "=" .. tostring(sv[k]) end
        return table.concat(parts, "|")
    end
    -- sandbox options change rarely: sampled once at install and then every 60th tick, not every tick
    -- (the signature sorts and joins every Zombie*/NPC* option). ponytail: a change is seen up to a
    -- second late; sample more often if that ever shows.
    local SAMPLE, ticks = 60, 0
    local function sample()
        local sig = signature()
        if sig ~= lastSig then
            if lastSig ~= nil then gen = gen + 1 end
            lastSig = sig
        end
        local ok, P = pcall(require, "VSMZombieProfession")
        prof = ok and type(P) == "table" and P.enabled and P.enabled() == true or false
    end
    sample()
    Events.OnTick.Add(function()
        ticks = ticks + 1
        if ticks % SAMPLE == 0 then sample() end
    end)

    local function gate(z)
        local md = z:getModData()
        if md.ProjectALifeOwned == true or md.ProjectALifeActor == true then
            alife(z); morph(z)
            return
        end
        local id, female = z:getPersistentOutfitID(), z:isFemale()
        local s3, s4, s5, s6 = md.VSM_BodyShape, md.VSM_Muscular, md[HEIGHT], md.VSM_Details
        local s7, s8, s9, s10 = md.VSM_MorphZombieToken, md.VSM_ProfessionMorphToken, md.VSM_ZombieProfile, md.VSM_ZombieProfileSlot
        local same = md.VSM_pzbGen == gen and id == md.VSM_pzb1 and female == md.VSM_pzb2
            and s3 == md.VSM_pzb3 and s4 == md.VSM_pzb4 and s5 == md.VSM_pzb5 and s6 == md.VSM_pzb6
            and s7 == md.VSM_pzb7 and s8 == md.VSM_pzb8 and s9 == md.VSM_pzb9 and s10 == md.VSM_pzb10
        if same and (md.VSM_pzbN or 0) >= 2 then return end

        alife(z); morph(z)

        -- snapshot after the real run
        id, female = z:getPersistentOutfitID(), z:isFemale()
        s3, s4, s5, s6 = md.VSM_BodyShape, md.VSM_Muscular, md[HEIGHT], md.VSM_Details
        s7, s8, s9, s10 = md.VSM_MorphZombieToken, md.VSM_ProfessionMorphToken, md.VSM_ZombieProfile, md.VSM_ZombieProfileSlot
        local n
        if md.VSM_pzbGen == gen and id == md.VSM_pzb1 and female == md.VSM_pzb2
            and s3 == md.VSM_pzb3 and s4 == md.VSM_pzb4 and s5 == md.VSM_pzb5 and s6 == md.VSM_pzb6
            and s7 == md.VSM_pzb7 and s8 == md.VSM_pzb8 and s9 == md.VSM_pzb9 and s10 == md.VSM_pzb10 then
            n = (md.VSM_pzbN or 0) + 1
        else
            md.VSM_pzb1, md.VSM_pzb2, md.VSM_pzb3, md.VSM_pzb4, md.VSM_pzb5 = id, female, s3, s4, s5
            md.VSM_pzb6, md.VSM_pzb7, md.VSM_pzb8, md.VSM_pzb9, md.VSM_pzb10 = s6, s7, s8, s9, s10
            md.VSM_pzbGen = gen
            n = 1
        end
        -- a zombie still waiting for its outfit name to load has to be asked again every update
        if prof and s9 == nil and (s8 == nil or s8 ~= s7) then n = 0 end
        md.VSM_pzbN = n
    end
    Events.OnZombieUpdate.Add(gate)
    print("[PZButter_SizeMatter] zombie gate on")
end)
