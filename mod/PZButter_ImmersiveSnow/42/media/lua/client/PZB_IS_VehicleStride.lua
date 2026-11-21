-- PZ Butter fix for Immersive Snow: ISnow-10. Vehicle snow's OnTickEvenPaused handler asks "am I asleep" every frame. Once it has
-- answered yes 120 calls in a row it is called every 8th frame only, and every frame again at the first call that does not sleep.
require "ImmersiveSnow/ISnow_VehicleSnow"

local SLEEP_RUN, STRIDE = 120, 8

Events.OnGameStart.Add(function()
    local VS = ISnow and ISnow.VehicleSnow
    if VS and VS.pzbStride then return end
    local entry
    for _, h in ipairs(ISnow and ISnow.handlers or {}) do
        if h.event == "OnTickEvenPaused" and h.module == "VehicleSnow" then entry = h end
    end
    if not (VS and type(VS.asleepTicks) == "function" and entry and Events.OnTickEvenPaused) then
        print("[PZButter_ImmersiveSnow] vehicle stride off (handler or counter not found)")
        return
    end
    VS.pzbStride = true
    local orig, asleepTicks = entry.fn, VS.asleepTicks
    local last, run, frame = asleepTicks(), 0, 0

    local function wrapper(...)
        if run >= SLEEP_RUN then
            frame = frame + 1
            if frame % STRIDE ~= 0 then return end
        end
        orig(...)
        local now = asleepTicks()
        if now > last then run = run + 1 else run = 0 end
        last = now
    end

    -- keep the order among the OnTickEvenPaused handlers of Immersive Snow: the ones registered after VehicleSnow move behind the wrapper
    local after, seen = {}, false
    for _, h in ipairs(ISnow.handlers) do
        if h.event == "OnTickEvenPaused" then
            if seen then after[#after + 1] = h end
            if h == entry then seen = true end
        end
    end
    local E = Events.OnTickEvenPaused
    E.Remove(orig)
    for _, h in ipairs(after) do E.Remove(h.fn) end
    E.Add(wrapper)
    for _, h in ipairs(after) do E.Add(h.fn) end
    entry.fn = wrapper
    print("[PZButter_ImmersiveSnow] vehicle stride on")
end)
