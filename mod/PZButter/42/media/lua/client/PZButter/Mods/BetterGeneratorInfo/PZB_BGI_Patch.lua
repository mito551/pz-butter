if not (PZButter and PZButter.smooth and PZButter.smooth.bettergeneratorinfo) then return end
-- PZ Butter patch for Better Generator Info (C-316). It replaces the old PZButter_BetterGeneratorInfo mod, which carried six
-- full-file copies of the target that went stale with every update. Nothing of the target is copied here:
--  1. Its LoadGridsquare handler only looks at a square's generator, a special object, so it is moved behind PZ Butter's
--     shared square mask; its body is not touched.
--  2. H.getLphOrPctPerHour returns getTotalPowerUsing() alone, but IsoGenerator burns that times the sandbox option
--     GeneratorFuelConsumption per hour, so every hours-left figure is off by that factor. The function is wrapped once,
--     after a probe shows the target still returns the raw value; a target that fixes it itself is left alone.
if _G.PZBBgiPatch then return end
_G.PZBBgiPatch = true

if PZButterSquares and PZButterSquares.route then
    PZButterSquares.route("BetterGeneratorInfo", "BGI_PowerRange.lua", PZButterSquares.MASK_SPECIAL)
end

local fuelOpt, cachedMul, mulAt = nil, 0.1, -1e18
local _nowMs = getTimestampMs
local _type = type

local function multiplier()
    local now = _nowMs and _nowMs() or 0
    if now - mulAt < 1000 then return cachedMul end
    mulAt = now
    if fuelOpt == nil then
        local so = getSandboxOptions and getSandboxOptions()
        fuelOpt = so and so:getOptionByName("GeneratorFuelConsumption") or false
    end
    local v = fuelOpt and fuelOpt:getValue()
    cachedMul = _type(v) == "number" and v or 0.1
    return cachedMul
end

local function fuelFix()
    local H = BGI and BGI.Helpers
    if not (H and _type(H.getLphOrPctPerHour) == "function") or H.pzbFuelFix then return end
    local orig = H.getLphOrPctPerHour
    local ok, v = pcall(orig, { getTotalPowerUsing = function() return 1 end })
    if not (ok and v == 1) then
        print("[BetterGeneratorInfo] fuel factor left to the target (its consumption figure is not the raw power use)")
        return
    end
    H.pzbFuelFix = true
    H.getLphOrPctPerHour = function(gen)
        local value, unit = orig(gen)
        if unit == "lph" and _type(value) == "number" and value > 0 then value = value * multiplier() end
        return value, unit
    end
    print("[BetterGeneratorInfo] fuel factor on (hours left use GeneratorFuelConsumption)")
end

Events.OnGameStart.Add(fuelFix)
