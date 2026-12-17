-- PZ Butter fix for Size Matters 0.4.4 and 0.4.4.1. Two census takeovers, single player only:
--  1. VSMModOrderGuard + VSMVersionWarning answer OnPreUIDraw for the whole session; the
if not (PZButter and PZButter.smooth and PZButter.smooth.sizematter) then return end
--     guard only matters while the mod selector exists and the warning is a one-shot.
--     They are routed away and dispatched once more on the first frame after game
--     start, then unregistered (the target's own OnMainMenuEnter install stays).
--  2. VSMZombieModels' OnZombieUpdate handler is routed and skipped while TombBody is
--     absent (state.enabled can only be true with TombBody); when it is present the
--     routed handler runs unchanged. The TombBody answer is sampled every 60 ticks,
--     so installing or removing TombBody is noticed up to a second late.
local BUILT_FOR = { ["0.4.4"] = true, ["0.4.4.1"] = true }

Events.OnGameStart.Add(function()
    local C = PZButter and PZButter.Census
    if not C then print("[PZButter sizeMatter] census gates off (needs PZ Butter census)") return end
    if isClient() or isServer() then print("[PZButter sizeMatter] census gates off (multiplayer)") return end
    local info = getModInfoByID and getModInfoByID("SizeMatter")
    local v = info and info:getModVersion()
    if not BUILT_FOR[v] then
        print("[PZButter sizeMatter] census gates off (Size Matters is " .. tostring(v) .. ", built for 0.4.4.1)")
        return
    end
    C.finish()
    if PZButter.smCensusGates then return end

    -- 1. the zombie-models route
    local zmD, zmWhy = C.routeByFile("OnZombieUpdate", "/client/vsmzombiemodels.lua")
    if zmD then
        local tomb, tick = false, 0
        local function sampleTomb()
            local ok, m = pcall(getActivatedMods)
            local has = false
            if ok and m then
                local okc, c = pcall(m.contains, m, "TombBody")
                has = okc and c == true
            end
            tomb = has
        end
        sampleTomb()
        Events.OnTick.Add(function()
            tick = tick + 1
            if tick % 60 == 0 then sampleTomb() end
        end)
        Events.OnZombieUpdate.Add(function(z)
            if tomb then zmD(z) end
        end)
    else
        print("[PZButter sizeMatter] zombie-models takeover off (" .. tostring(zmWhy) .. ")")
    end

    -- 2. the OnPreUIDraw pair: one more dispatch after game start, then gone
    local guardD, guardWhy = C.routeByFile("OnPreUIDraw", "/client/vsmmodorderguard.lua")
    local warnD, warnWhy = C.routeByFile("OnPreUIDraw", "/client/vsmversionwarning.lua")
    if guardD and warnD then
        local function uiTick()
            guardD()
            warnD()
            Events.OnPreUIDraw.Remove(uiTick)
        end
        Events.OnPreUIDraw.Add(uiTick)
    else
        -- fail-safe: hand back whatever was routed when the other half is missing
        if guardD then Events.OnPreUIDraw.Add(guardD) end
        if warnD then Events.OnPreUIDraw.Add(warnD) end
        print("[PZButter sizeMatter] PreUIDraw takeover off (guard " .. tostring(guardWhy or "ok")
            .. ", warning " .. tostring(warnWhy or "ok") .. ")")
    end

    PZButter.smCensusGates = true
    print("[PZButter sizeMatter] census gates on")
end)
