-- AZ glowstick ground scan: the scan interval is 60 ticks while no ground glowstick light
-- is tracked (Java LIGHTS count, or the Lua fallback table), 30 once one exists.
dofile("test/lua/stubs.lua")
local F = "mod/PZButter_AuthenticZ/42/media/lua/client/AuthenticZ_GlowstickGround.lua"
function require() end

local function loadGlowstick(java)
    AZ_Perf_scanGroundGlowsticks = java and function() end or nil
    AZ_Perf_groundLightsCount = java and function() return java.count end or nil
    if java then setmetatable(java, { __index = { count = 0 } }) end
    IsoLightSource = { new = function() return setmetatable({}, { __index = function() return function() end end }) end }
    getCell = function() return {} end
    getPlayer = function()
        return { getX = function() return 10.5 end, getY = function() return 10.5 end, getZ = function() return 0 end }
    end
    local captured
    Events = { OnTick = { Add = function(fn) captured = fn end } }
    dofile(F)
    return captured
end

-- java path: the LIGHTS count flips the interval
do
    local java = {}
    local tick = loadGlowstick(java)
    local scans = 0
    AZ_Perf_scanGroundGlowsticks = function() scans = scans + 1 end
    for _ = 1, 59 do tick() end
    tick(); assert(scans == 1, "java idle 60: scans=" .. scans)          -- count 0 -> every 60
    java.count = 1
    for _ = 1, 29 do tick() end
    tick(); assert(scans == 2, "java active 30: scans=" .. scans)        -- count 1 -> every 30
end

-- lua fallback: each scan is one getCell call; addGroundLight adds one more when it
-- creates a light. The scan itself discovers the glowstick, so the light appears at the
-- second scan and only then the interval drops to 30.
do
    local tick = loadGlowstick(nil)
    local scans = 0
    local lit = {}
    local glowObj = {}
    local function square()
        return { getX = function() return 10 end, getY = function() return 10 end, getZ = function() return 0 end,
            getWorldObjects = function()
                return { size = function() return lit.glow and 1 or 0 end,
                    get = function() return glowObj end }
            end }
    end
    getCell = function() scans = scans + 1
        return { getGridSquare = function() return square() end,
            addLamppost = function() end, removeLamppost = function() end } end
    getPlayer = function()
        return { getX = function() return 10.5 end, getY = function() return 10.5 end, getZ = function() return 0 end }
    end
    glowObj.getSquare = square
    glowObj.getItem = function()
        return { getType = function() return "AuthenticGlowstick_Red_On" end,
            getCurrentUsesFloat = function() return lit.glow and 0.5 or 0 end }
    end

    for _ = 1, 59 do tick() end
    tick(); assert(scans == 1, "lua idle 60: scans=" .. scans)           -- nothing tracked yet
    lit.glow = true
    for _ = 1, 59 do tick() end
    tick(); assert(scans == 3, "lua second scan adds the light: scans=" .. scans)  -- scan + addGroundLight
    for _ = 1, 29 do tick() end
    tick(); assert(scans == 4, "lua active 30: scans=" .. scans)         -- light tracked -> every 30
end
Stubs.realPrint("ok")
