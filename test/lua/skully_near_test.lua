-- Skully's hitbox scan: the installed mod file, run with and without the patch over the same random hordes, moves the same zombies to
-- the same places. Skipped where the mod is not installed.
dofile("test/lua/stubs.lua")
local MOD = os.getenv("HOME") .. "/Samsung/SteamLibrary/steamapps/workshop/content/108600/3778511497/mods/SkullysZombieCollision/42/media/lua/shared/ZombieHitboxCollision.lua"
local PATCH = "mod/PZButter/42/media/lua/client/PZButter/Mods/Skully/PZB_SkullyNear.lua"
local BRIDGE = os.getenv("HOME") .. "/Samsung/SteamLibrary/steamapps/workshop/content/108600/3746603021/mods/TrippingZombies/42/media/lua/client/TrippingZombies/TrippingZombiesBridge.lua"
local f = io.open(MOD) if not f then print("skully_near: mod not installed, skipped") return end f:close()

local STATES = { "idle", "walktoward", "staggerback", "falldown", "onground", "thump", "hitreaction", "crawling" }
local reads, now, seed
local function random(n) seed = (seed * 1103515245 + 12345) % 2147483648 return math.floor(seed / 65536) % n end

local function zombie(i, log, isPlayer)
    local wide = random(3) > 0 and 3000 or 300   -- a third crowds around the player, the rest stands all over the cell
    local z = { i = i, x = 15 + (random(wide) - wide / 2) / 100, y = 15 + (random(wide) - wide / 2) / 100, state = STATES[random(#STATES) + 1], target = random(4) > 0 and isPlayer or nil, dead = random(9) == 0 }
    function z:getActionStateName() reads = reads + 1 return self.state end
    function z:isDead() return self.dead end
    function z:isKnockedDown() return false end
    function z:isOnFloor() return false end
    function z:getTarget() return self.target end
    function z:getX() return self.x end
    function z:getY() return self.y end
    function z:setX(v) self.x = v log[#log + 1] = i .. " x " .. v end
    function z:setY(v) self.y = v log[#log + 1] = i .. " y " .. v end
    function z:getCurrentSquare() return nil end
    return z
end

local function play(patched, first)
    seed, now, reads = first, 0, 0
    local log, start, init, handlers = {}, {}, {}, {}
    local me = { dead = false, cellOn = true, x = 15, y = 15, isPlayer = true }
    local list, cell = {}, {}
    function list:size() return #self end
    function list:get(i) return self[i + 1] end
    function cell:getZombieList() return list end
    function me:isDead() return self.dead end
    function me:getX() return self.x end
    function me:getY() return self.y end
    function me:getPlayerNum() return 0 end
    function me:getCell() return self.cellOn and cell or nil end
    local present = true
    getPlayer = function() return present and me or nil end
    getTimeInMillis = function() return now end
    ZombRand = random
    instanceof = function(o, c) return c == "IsoPlayer" and o.isPlayer == true end
    SandboxVars = { ZCollision = { MaxDistanceFromPlayer = 9, MaxHitboxes = 12 } }
    Events = { OnInitGlobalModData = { Add = function(fn) init[#init + 1] = fn end }, OnGameStart = { Add = function(fn) start[#start + 1] = fn end },
        OnPlayerUpdate = { Add = function(fn) handlers[#handlers + 1] = fn end,
            Remove = function(fn) for i = #handlers, 1, -1 do if handlers[i] == fn then table.remove(handlers, i) end end end } }
    dofile(MOD)
    local stock, begun, ended = handlers[1], 0, 0
    TrippingZombiesBridge, pzbSkullyWrapper = nil, nil
    local function bridge()
        Events.OnMainMenuEnter = { Add = function() end }
        TrippingZombiesRealLimbs_skullysHandler = function() return handlers[1] == stock and stock or nil end
        TrippingZombiesRealLimbs_skullysBegin = function() begun = begun + 1 end
        TrippingZombiesRealLimbs_skullysEnd = function() ended = ended + 1 end
        dofile(BRIDGE)
    end
    if patched == "bridge first" then bridge() end
    if patched then
        PZButter = { setting = function() return true end }
        pzbSkullyHandler = function() if patched == "unknown" then return false end return handlers[1] == stock and stock or nil end
        pzbSkullyWrapper = function() return handlers[1] ~= stock and handlers[1] or nil end
        pzbSkullyNear = function(p, max)
            if patched == "null" then return nil end
            local near = { size = list.size, get = list.get }
            for _, z in ipairs(list) do
                local dx, dy = z.x - p.x, z.y - p.y
                if z.target and dx * dx + dy * dy <= max then near[#near + 1] = z end
            end
            return near
        end
        dofile(PATCH)
        if patched == "bridge last" then bridge() end
    end
    for _, fn in ipairs(init) do fn() end
    for _, fn in ipairs(start) do fn() end
    local real = getPlayer
    for i = 1, 60 do list[i] = zombie(i, log, me) end
    for step = 1, 600 do
        now = now + 16
        if random(40) == 0 then list[random(#list) + 1] = zombie(1000 + step, log, me) end
        if random(30) == 0 then local z = list[random(#list) + 1] z.state = STATES[random(#STATES) + 1] end
        me.x = me.x + (random(21) - 10) / 100
        me.dead, me.cellOn, present = random(50) == 0, random(50) > 0, random(50) > 0
        assert(#handlers == 1, "one handler")
        handlers[1](me)
        assert(getPlayer == real, "the game's getPlayer is back")
    end
    if TrippingZombiesBridge then assert(begun == 600 and ended == 600, "Real Limbs' begin and end run once per update: " .. begun .. ", " .. ended) end
    return table.concat(log, "\n"), reads, #log
end

for s = 1, 5 do
    local want, slow, moves = play(false, s)
    local got, fast = play(true, s)
    io.write(("seed %d: %d moves, states read %d -> %d\n"):format(s, moves, slow, fast))
    assert(moves > 100, "the horde is pushed around: " .. moves)
    assert(got == want, "the same moves, seed " .. s)
    assert(fast < slow * 0.8, "fewer states read: " .. fast .. " of " .. slow)
    local b = io.open(BRIDGE)
    if b then
        b:close()
        for _, order in ipairs({ "bridge first", "bridge last" }) do
            local same, few = play(order, s)
            assert(same == want, order .. ": the same moves, seed " .. s)
            assert(few == fast, order .. ": the patch works through the wrapper, states read " .. few .. ", without it " .. fast)
        end
    end
    assert(play("null", s) == want, "no list from Java: the cell's own")
    assert(play("unknown", s) == want, "another version of the mod is left alone")
end
print("skully_near ok")
