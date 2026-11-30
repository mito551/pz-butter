-- PZ Butter: two vanilla handlers that run every frame to find nothing to do (modopt-24 3.10). Their own
-- functions still do the work; they are only registered, or called, when there can be any.
if not PZButter then return end
if PZButter.vanillaTicks then return end
PZButter.vanillaTicks = true
require "ISUI/Gamepad/JoyPadSetup"
require "Mining/DiggingUtil"

-- onJoypadRenderTick updates 16 controller slots every frame; a slot that is not connected returns at once.
-- With no connected slot the handler is taken off, and the connect event (after vanilla's own handler, which
-- marks the slot) puts it back.
local joypadTick = onJoypadRenderTick
if type(joypadTick) == "function" and JoypadState and JoypadState.controllers
        and Events.OnGamepadConnect and Events.OnGamepadDisconnect then
    local registered = true
    local function anyConnected()
        for i = 0, 15 do
            local c = JoypadState.controllers[i]
            if c and c.connected then return true end
        end
        return false
    end
    local function sync()
        local want = anyConnected() or JoypadState.controllerTest == true
        if want == registered then return end
        registered = want
        if want then Events.OnRenderTick.Add(joypadTick) else Events.OnRenderTick.Remove(joypadTick) end
    end
    Events.OnGamepadConnect.Add(sync)
    Events.OnGamepadDisconnect.Add(sync)
    -- the slots are filled when the file loads and again when a game starts
    Events.OnGameBoot.Add(sync)
    Events.OnGameStart.Add(sync)
end

-- DiggingUtil.tick turns the mouse position into world coordinates twice before it looks whether stairs are
-- being dug.
local digTick = DiggingUtil and DiggingUtil.tick
if type(digTick) == "function" then
    Events.OnTick.Remove(digTick)
    Events.OnTick.Add(function()
        if DiggingUtil.excavatingStairs then digTick() end
    end)
end
