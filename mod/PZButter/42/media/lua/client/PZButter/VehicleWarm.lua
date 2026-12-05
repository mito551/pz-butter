-- PZ Butter: warms car textures at the menu (vehicleWarm). After a short delay each OnFETick hands Java
-- one slice; Java paces itself (32 scripts per 100 ms) and stands down when the texture budget fills or
-- a menu click is waiting, so pzbVehicleWarm is safe to call every tick.
if not PZButter then return end
if PZButter.vehicleWarm then return end
PZButter.vehicleWarm = true
if pzbVehicleWarm then
    local ticks = 0
    Events.OnFETick.Add(function()
        ticks = ticks + 1
        if ticks >= 30 then pzbVehicleWarm() end
    end)
end
