if not (PZButter and PZButter.smooth and PZButter.smooth.gradualstress) then return end
-- PZ Butter patch for Gradual Stress (modopt-24 3.3). Two swaps; the target's rules are not touched.
require "GradualStress_Engine"

local GS = GradualStress
local Engine = GS and GS.Engine
local function say(text) print("[PZButter_GradualStress] " .. text) end
if not Engine or Engine.pzbDone then return end
Engine.pzbDone = true

-- processPlayer does nothing until a game minute has passed since the ledger's last step, but reads the ledger
-- through getState first, on every player update. While the same ledger is still the one on the player and no new
-- character is pending, that call is answered here.
local function installGate()
    if not PZButter.Fix.owns(Engine, "processPlayer", "GradualStress_Engine.lua") then return end
    local stock = Engine.processPlayer
    if type(stock) ~= "function" or type(GS.getWorldMinute) ~= "function"
            or type(GS.MOD_DATA_KEY) ~= "string" or type(GS.NEW_CHARACTER_PENDING_KEY) ~= "string"
            or type(GS.PROCESS_INTERVAL_MINUTES) ~= "number" then
        return say("update gate off (target functions not found)")
    end
    local ledgers = setmetatable({}, { __mode = "k" })

    function Engine.processPlayer(player, opts, now)
        local cached = player and ledgers[player]
        if cached and opts and opts.Enabled and not player:isDead() then
            local minute = now or GS.getWorldMinute()
            local last = cached.lastWorldMinute
            if last and minute >= last and minute - last < GS.PROCESS_INTERVAL_MINUTES then
                local data = player:getModData()
                if data[GS.MOD_DATA_KEY] == cached and not data[GS.NEW_CHARACTER_PENDING_KEY] then
                    return cached, false
                end
            end
        end
        local state, progressed = stock(player, opts, now)
        if player then ledgers[player] = state end
        return state, progressed
    end

    local function forget()
        ledgers = setmetatable({}, { __mode = "k" })
    end
    if Events then
        if Events.OnCreatePlayer then Events.OnCreatePlayer.Add(forget) end
        if Events.OnPlayerDeath then Events.OnPlayerDeath.Add(forget) end
    end
    say("update gate on")
end

-- clamp calls isFinite up to three times; the same test, written in.
local function installClamp()
    if not PZButter.Fix.owns(GS, "clamp", "GradualStress_Config.lua") then return end
    local stock = GS.clamp
    if type(stock) ~= "function" then return say("clamp off (target function not found)") end
    local abs, huge = math.abs, math.huge
    local function fast(value, minValue, maxValue)
        if not (type(minValue) == "number" and minValue == minValue and abs(minValue) ~= huge) then minValue = 0 end
        if not (type(maxValue) == "number" and maxValue == maxValue and abs(maxValue) ~= huge) then maxValue = minValue end
        if minValue > maxValue then
            minValue, maxValue = maxValue, minValue
        end
        if not (type(value) == "number" and value == value and abs(value) ~= huge) then return minValue end
        if value < minValue then return minValue end
        if value > maxValue then return maxValue end
        return value
    end
    local inputs = { 0 / 0, huge, -huge, -2, -1, -0.25, 0, 0.5, 1, 3, "1", false }
    local ok, equal = pcall(function()
        for i = 0, #inputs do
            for j = 0, #inputs do
                for k = 0, #inputs do
                    local v, lo, hi = inputs[i], inputs[j], inputs[k]
                    if stock(v, lo, hi) ~= fast(v, lo, hi) then return false end
                end
            end
        end
        return true
    end)
    if not (ok and equal) then return say("clamp off (check differs from the target: " .. tostring(equal) .. ")") end
    GS.clamp = fast
    say("clamp on")
end

installGate()
installClamp()
