-- Companion Dogs: the climb guard drops the same targets with fewer questions; the carry check leaves out only walks that find nothing.
dofile("test/lua/stubs.lua")
local MOD = os.getenv("HOME") .. "/Samsung/SteamLibrary/steamapps/workshop/content/108600/3740052292/mods/CompanionDogs/42/media/lua/"
local OURS = "mod/PZButter_CompanionDogs/42/media/lua/"
local f = io.open(MOD .. "shared/CompanionDogs/ZombieClimbGuard.lua") if not f then return end f:close()

local function state(name) return setmetatable({}, { __tostring = function() return "zombie.ai.states." .. name .. "@1f" end }) end
local names = { "WalkTowardState", "LungeState", "GrappledThrownOutWindowState", "IdleState", "ThumpState" }
local function guard(file, seed)
    local window, fence, states = state("ClimbThroughWindowState"), state("ClimbOverFenceState"), {}
    for i, n in ipairs(names) do states[i] = state(n) end
    states[#states + 1], states[#states + 2] = window, fence
    ClimbThroughWindowState, ClimbOverFenceState = { instance = function() return window end }, { instance = function() return fence end }
    local handler, asked, log = nil, 0, {}
    instanceof = function(o, c) return o.kind == c end
    CompanionDogs = { isDog = function(t) return t.dog end, perfCount = function() end, evAdd = function(_, fn) handler = fn end }
    Events = { OnAIStateChange = {} }
    dofile(file)
    local function random(n) seed = (seed * 16807) % 2147483647 return seed % n end
    for i = 1, 3000 do
        local target = ({ nil, { dog = true }, { dog = false } })[random(3) + 1]
        local chr = { kind = random(5) > 0 and "IsoZombie" or "IsoPlayer", getTarget = function() asked = asked + 1 return target end,
            setTarget = function(_, t) assert(t == nil) log[#log + 1] = i end }
        local r = random(200)
        handler(chr, r == 0 and states[3] or r == 1 and nil or r < 8 and states[6 + r % 2] or states[({ 1, 2, 4, 5 })[random(4) + 1]])
    end
    return table.concat(log, ","), asked, #log
end
for seed = 1, 5 do
    local want, slow, n = guard(MOD .. "shared/CompanionDogs/ZombieClimbGuard.lua", seed)
    local got, fast = guard(OURS .. "shared/CompanionDogs/ZombieClimbGuard.lua", seed)
    assert(n > 5 and want == got, "the same targets dropped")
    assert(fast < slow, "fewer targets asked for: " .. fast .. " of " .. slow)
end

-- the carry gate
function require() end
CompanionDogs = { isMounted = function(p) return p.mounted end }
Events = setmetatable({}, { __index = function() return { Add = function() end, Remove = function() end } end })
local carries = false
pzbHasAnimalItem = function(p) return carries end
dofile(OURS .. "shared/CD_PerfPatch.lua")
local handler, ran
local ev = { Add = function(fn) handler = fn end }
CompanionDogs.evAdd(ev, function(p) ran = (ran or 0) + 1 end, "cli.carry")
handler({ mounted = true }) assert(ran == nil, "in a vehicle without an animal: nothing to do")
carries = true handler({ mounted = true }) assert(ran == 1, "with one: the mod's handler")
carries = false handler({ mounted = false }) assert(ran == 2, "on foot: the mod's handler")
local plain = function() end
CompanionDogs.evAdd(ev, plain, "cli.other") assert(handler == plain, "other handlers are registered as they are")
