if not (PZButter and PZButter.smooth and PZButter.smooth.sizematter) then return end
-- PZ Butter fix for Size Matters 0.4.4 and 0.4.4.1: SM-1 and SM-2. VSMPolicy.assignZombie (height) and VSMMorphPolicy.assignZombie (body)
-- are wrapped in a memo that skips a zombie once two consecutive real runs changed nothing, so every caller is covered (the
-- per-update handler and the once-a-second scan). The A-Life and morph handlers are replaced by one gate that goes straight to
-- the memo (SM-3 below: the model handler is skipped while it has nothing to do). The stamps live in the zombie's mod data: Kahlua has no weak tables. Single player only.
local BUILT_FOR = { ["0.4.4"] = true, ["0.4.4.1"] = true }

Events.OnGameStart.Add(function()
    local C = PZButter.Census
    if not C then print("[PZButter sizeMatter] zombie gate off (needs PZ Butter census)") return end
    if isClient() or isServer() then print("[PZButter sizeMatter] zombie gate off (multiplayer)") return end
    local info = getModInfoByID and getModInfoByID("SizeMatter")
    local v = info and info:getModVersion()
    if not BUILT_FOR[v] then
        print("[PZButter sizeMatter] zombie gate off (Size Matters is " .. tostring(v) .. ", built for 0.4.4.1)")
        return
    end
    if PZButter.smGate then return end
    C.finish()
    local function file(name)
        return function(e)
            return type(e.file) == "string" and e.file:gsub("\\", "/"):lower():find(name, 1, true) ~= nil
        end
    end
    local okP, Height = pcall(require, "VSMPolicy")
    local okM, Morph = pcall(require, "VSMMorphPolicy")
    if not (okP and okM and type(Height) == "table" and type(Morph) == "table" and Height.assignZombie and Morph.assignZombie) then
        print("[PZButter sizeMatter] zombie gate off (module not found)")
        return
    end
    local alife, whyAlife = C.route("OnZombieUpdate", file("/shared/vsmalifeevents.lua"))
    local morph, whyMorph = C.route("OnZombieUpdate", file("/client/vsmmorphzombies.lua"))
    if not (alife and morph) then
        if alife then Events.OnZombieUpdate.Add(alife) end
        if morph then Events.OnZombieUpdate.Add(morph) end
        print("[PZButter sizeMatter] zombie gate off (handler not found): a-life " .. tostring(whyAlife or "ok")
            .. "; morph " .. tostring(whyMorph or "ok"))
        -- what the census holds for the event, so the cause is readable from one log
        local list = C.list and C.list("OnZombieUpdate") or {}
        for i = 1, math.min(#list, 12) do
            local e = list[i]
            print("[PZButter sizeMatter]   OnZombieUpdate handler " .. i .. ": " .. tostring(e.file) .. " x" .. tostring(e.count)
                .. " owner " .. tostring(e.owner))
        end
        return
    end
    PZButter.smGate = true
    -- SM-3: VSMZombieModels' handler reads Size Matters' options on every zombie update and then does nothing unless its own
    -- state.enabled is set (Tomb's Player Body active). While that holds it is skipped; sample() re-checks once a second and
    -- lets it through at once when the state is on or the Tomb option no longer matches the state it keeps.
    local models = C.route("OnZombieUpdate", file("/client/vsmzombiemodels.lua"))
    local modelsHot = models ~= nil
    -- SM-4: VSMServer's OnTick scan runs every tick (initControls, a clock read) and does its work once a second behind its own
    -- 1000 ms check. Single player only (the gate is off in multiplayer): it is called every SCAN-th tick, its check still decides.
    -- ponytail: a scan can come up to SCAN ticks after it was due.
    local scan = C.route("OnTick", file("/server/vsmserver.lua"))
    local SCAN = 20

    -- counters for the once-a-minute log line: memo hits (skipped real runs) and real runs, per policy; model handler skips
    local stat = { hH = 0, rH = 0, hB = 0, rB = 0, mS = 0 }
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
        if models then
            local st = VSMZombieModelState
            local okC, Ctl = pcall(require, "VSMControls")
            local okO, opts = false, nil
            if okC and type(Ctl) == "table" and Ctl.options then okO, opts = pcall(Ctl.options) end
            modelsHot = type(st) ~= "table" or st.enabled ~= false or not okO or type(opts) ~= "table"
                or (opts.ZombieTombBodies == true) ~= st.tomb
        end
    end
    sample()
    Events.OnTick.Add(function()
        ticks = ticks + 1
        if scan and ticks % SCAN == 1 then scan() end
        if ticks % SAMPLE == 0 then sample() end
        if ticks % 3600 == 0 then
            print(string.format("[PZButter sizeMatter] per minute: height memo %d skipped / %d run; body memo %d skipped / %d run; model handler %d skipped",
                stat.hH, stat.rH, stat.hB, stat.rB, stat.mS))
            stat.hH, stat.rH, stat.hB, stat.rB, stat.mS = 0, 0, 0, 0, 0
        end
    end)

    -- What each original writes. With a zombie profile pool both of them write every field, so both watch all of them.
    local POOLED = { HEIGHT, "VSM_BodyShape", "VSM_Muscular", "VSM_Details", "VSM_ZombieProfile", "VSM_ZombieProfileSlot",
        "VSM_ZombieProfileToken", "VSM_MorphZombieToken", "VSM_ProfessionMorphToken" }
    local HEIGHT_OWN = { HEIGHT, "VSM_ZombieProfile" }
    local BODY_OWN = { "VSM_BodyShape", "VSM_Muscular", "VSM_Details", "VSM_ZombieProfile", "VSM_MorphZombieToken",
        "VSM_ProfessionMorphToken" }

    -- the stamp is saved with the zombie: it holds values only, no field list
    local function unchanged(st, md, fields, id, female, ret)
        if st.gen ~= gen or st.id ~= id or st.female ~= female or st.pooled ~= (fields == POOLED) or st.ret ~= ret then return false end
        for i = 1, #fields do
            if st[i] ~= md[fields[i]] then return false end
        end
        return true
    end

    local function memo(original, key, own, body)
        local hit, run = body and "hB" or "hH", body and "rB" or "rH"
        return function(z)
            if not z then return original(z) end
            local md = z:getModData()
            if md.ProjectALifeOwned == true or md.ProjectALifeActor == true then return original(z) end
            local id, female = z:getPersistentOutfitID(), z:isFemale()
            local fields = md.VSM_ZombieProfile ~= nil and POOLED or own
            local st = md[key]
            if type(st) == "table" and st.n >= 2 and unchanged(st, md, fields, id, female, st.ret) then
                stat[hit] = stat[hit] + 1
                return st.ret
            end
            stat[run] = stat[run] + 1
            local ret = original(z)

            -- compare with what the previous real run left
            id, female = z:getPersistentOutfitID(), z:isFemale()
            fields = md.VSM_ZombieProfile ~= nil and POOLED or own
            if type(st) ~= "table" then st = { n = 0 }; md[key] = st end
            if unchanged(st, md, fields, id, female, ret) then
                st.n = st.n + 1
            else
                st.gen, st.id, st.female, st.pooled, st.ret = gen, id, female, fields == POOLED, ret
                st.skip = 0
                for i = 1, #fields do st[i] = md[fields[i]] end
                st.n = 1
            end
            -- a zombie still waiting for its outfit name to load has to be asked again every update
            if body and prof and md.VSM_ZombieProfile == nil then
                local token = md.VSM_ProfessionMorphToken
                if token == nil or token ~= md.VSM_MorphZombieToken then st.n = 0 end
            end
            return ret
        end
    end

    Height.assignZombie = memo(Height.assignZombie, "VSM_pzbHeight", HEIGHT_OWN, false)
    Morph.assignZombie = memo(Morph.assignZombie, "VSM_pzbBody", BODY_OWN, true)

    local STRIDE = tonumber(PZButter.smGateStride) or 6   -- the Lua tests set 1 (every update checks)
    local function gate(z)
        local md = z:getModData()
        if md.ProjectALifeOwned == true or md.ProjectALifeActor == true then
            alife(z); morph(z)
            if modelsHot then models(z) end
            return
        end
        -- for other zombies the A-Life handler does nothing, and the morph handler is this call behind a side check.
        -- A zombie whose body memo held on two real runs in a row is looked at once in STRIDE of its own updates: the other
        -- updates cost one mod-data read and a counter (the memo's hit path reads the outfit id, the sex and up to nine fields).
        -- ponytail: a changed option or outfit shows up to STRIDE zombie updates late (about 0.1 s); the stamp's gen still decides.
        local st = md.VSM_pzbBody
        if type(st) == "table" and st.n >= 2 and (st.skip or 0) > 0 then
            st.skip = st.skip - 1
            stat.hB = stat.hB + 1
            if modelsHot then models(z) else stat.mS = stat.mS + 1 end
            return
        end
        Morph.assignZombie(z)
        st = md.VSM_pzbBody
        if type(st) == "table" and st.n >= 2 then st.skip = STRIDE - 1 end
        if modelsHot then models(z) else stat.mS = stat.mS + 1 end
    end
    Events.OnZombieUpdate.Add(gate)
    print("[PZButter sizeMatter] zombie gate on")
end)
