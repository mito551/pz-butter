if not (PZButter and PZButter.smooth and PZButter.smooth.livingpropsrevived) then return end
-- PZ Butter patch for Living Props Revived, second part. (1) Its campfire and fireplace scripts walk every object of every loaded and
-- unloaded square; both are moved behind PZ Butter's shared square check, so they run on squares that hold a campfire or a fireplace.
-- (2) ViewpointLivingPropsIsActive builds a function and a pcall for each of its thousands of calls; its answer is kept for the rest of
-- the tick, and asked again every 64th call.
if _G.PZBLivingProps then return end
_G.PZBLivingProps = true

local LABEL = "PZButter_LivingPropsRevived"
local FILE = "media/lua/client/ViewpointLivingProps"

local orig, cache, calls = nil, nil, 0
local function readOrig()
    local ok, res = pcall(orig)
    return ok and res == true
end
local function isActive()
    calls = calls + 1
    if cache == nil or calls % 64 == 0 then cache = readOrig() end
    return cache
end

local function squares()
    local C, S = PZButter.Census, PZButterSquares
    if not (C and S and S.add and pzbSquareMask and pzbSquareSprites and pzbSquareType) then
        return "off (needs PZ Butter's handlerCensus and square check)"
    end
    C.finish()
    local unload, on = {}, 0
    local function behind(file, bit)
        if type(bit) ~= "number" or bit <= 0 then return end
        local load = C.routeByFile("LoadGridsquare", FILE .. file)
        if not load then return end
        S.add(bit, load)     -- from here on the check looks for this bit, also for the unloaded squares below
        on = on + 1
        local reuse = C.routeByFile("ReuseGridsquare", FILE .. file)
        if reuse then unload[#unload + 1] = { bit = bit, fn = reuse } end
    end
    behind("Campfire.lua", pzbSquareSprites(LABEL, { camping_01_4 = true, camping_01_5 = true, camping_01_6 = true }))
    behind("Fireplace.lua", pzbSquareType("fireplace"))
    if #unload > 0 then
        Events.ReuseGridsquare.Add(function(square)
            local m = pzbSquareMask(square)
            if m == 0 then return end
            for i = 1, #unload do
                local u = unload[i]
                if m % (2 * u.bit) >= u.bit then u.fn(square) end
            end
        end)
    end
    return on == 2 and #unload == 2 and "on" or "partly on (" .. on .. " of 2 for loaded, " .. #unload .. " of 2 for unloaded squares)"
end

local done = false
Events.OnGameStart.Add(function()
    if done then return end
    done = true
    if _G.PZBVlpSquaresInstalled then     -- it does the same two things
        print("[" .. LABEL .. "] squares off (the old add-on is still on)")
        return
    end
    if type(ViewpointLivingPropsIsActive) == "function" then
        orig = ViewpointLivingPropsIsActive
        ViewpointLivingPropsIsActive = isActive
        Events.OnTick.Add(function() cache = nil end)
    end
    print("[" .. LABEL .. "] squares " .. squares())
end)
