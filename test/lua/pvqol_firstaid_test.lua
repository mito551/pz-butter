-- modProjectViewpointQOL: a first-aid pass is left out only after a full pass without a wound, and never with one.
dofile("test/lua/stubs.lua")
local hurt, dead, passes, speed = false, false, 0, 1
require = function() end
getGameSpeed = function() return speed end
getSpecificPlayer = function() return { isDead = function() return dead end } end
pzbOpenWound = function() return hurt end
PZButter = { smooth = { projectviewpointqol = true }, Fix = { owns = function(t, n) return type(t[n]) == "function" end } }
ProjectViewpointQOL = { updateUiCloseLock = function() end, tickViewActive = true, faHudHadInjury = true }
local Q = ProjectViewpointQOL
dofile("mod/PZButter/42/media/lua/client/PZButter/Mods/ProjectViewpointQOL/PZB_PVQOL_FirstAid.lua")
local now = 1000
local function tick(ms)
    now = now + (ms or 100)
    Q.updateUiCloseLock(now)
    if now - (Q.faHudAt or 0) >= 100 then Q.faHudAt = now passes = passes + 1 if not dead and Q.tickViewActive and speed ~= 0 then Q.faHudHadInjury = hurt end end
    return passes
end
assert(tick() == 1, "the first pass is the mod's"); assert(tick() == 1 and tick() == 1, "nothing to find: left out")
assert(tick(16) == 1); hurt = true; assert(tick() == 2 and tick() == 3, "a wound: every pass runs")
hurt = false; assert(tick() == 4, "healed: one full pass clears the display"); assert(tick() == 4)
dead = true; assert(tick() == 5); dead = false; assert(tick() == 6 and tick() == 6, "after death a full pass comes first")
hurt = true; tick(); hurt = false; Q.tickViewActive = false; local p = tick(); Q.tickViewActive = true
assert(tick() == p + 1, "a pass outside the view does not count as clean")
