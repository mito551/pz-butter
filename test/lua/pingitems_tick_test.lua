-- Ping Items' OnTick handler, the installed file, with and without the check in front of it: the same pings and wheel calls over
-- random key presses. Skipped where the mod is not installed.
dofile("test/lua/stubs.lua")
local print = Stubs.realPrint
local MOD = (os.getenv("PZ_WORKSHOP") or (os.getenv("HOME") .. "/Samsung/SteamLibrary/steamapps/workshop/content/108600"))
local p = io.popen('ls "' .. MOD .. '"/*/mods/PingItemsFriends/common/media/lua/client/WorldPing_Client.lua 2>/dev/null')
local file = p:read("*l") p:close()
if not file then print("pingitems_tick: mod not installed, skipped") return end

local function play(patched, seed)
    math.randomseed(seed)
    local log, now, down, reads = {}, 0, {}, 0
    local binding = { keyboardCode = 34 }
    local start, ticks, keyDown, keyUp = {}, {}, {}, {}
    local function list(t) return { Add = function(f) t[#t + 1] = f end } end
    local none = setmetatable({}, { __index = function() return function() end end })
    Events = setmetatable({ OnGameStart = list(start), OnTick = list(ticks), OnKeyStartPressed = list(keyDown), OnKeyPressed = list(keyUp) }, { __index = function() return none end })
    Keyboard, Mouse = { KEY_F9 = 67 }, { BTN_OFFSET = 10000 }
    isKeyDown = function(k) return down[k] == true end
    isMouseButtonDown = function(b) return down[10000 + b] == true end
    isCtrlKeyDown = function() return false end
    getMousePosition = function() return { rawX = 1, rawY = 2 } end
    require = function() end
    WorldPing = { nowMs = function() return now end, isPingWheelAvailable = function() return true end, clamp = function(v) return v end,
        ClientOptions = { getPingBinding = function() reads = reads + 1 return binding end },
        UI = { cancelWheel = function() log[#log + 1] = now .. " cancel" end, showWheel = function() log[#log + 1] = now .. " show" return true end,
            updateWheel = function() log[#log + 1] = now .. " update" end, hideWheel = function() log[#log + 1] = now .. " hide" return nil end } }
    -- the context needs a whole game: a stand-in for the two locals that reach it
    local f = io.open(file) local src = f:read("*a") f:close()
    local n
    src, n = src:gsub("local function beginPingHold", "capturePingContext = function() return PING_CONTEXT end inputIsAllowed = function() return true end dispatchPing = function(_, s) PING_LOG('ping') end\nlocal function beginPingHold", 1)
    assert(n == 1, "the file still has beginPingHold")
    PING_CONTEXT = { playerIndex = 0, player = {}, mouse = { rawX = 1, rawY = 2 } }
    PING_LOG = function(s) log[#log + 1] = now .. " " .. s end
    assert(loadstring(src, "@" .. file))()
    if patched then
        PZButter = { Census = { finish = function() end, routeByFile = function(_, want) assert(want == "media/lua/client/WorldPing_Client.lua") return table.remove(ticks, 1) end } }
        dofile("mod/PZButter_PingItemsFriends/42/media/lua/client/PZB_PingItemsFriends_Tick.lua")
        for _, fn in ipairs(start) do fn() end
    end
    assert(#ticks == 1, "one tick handler")
    reads = 0
    for step = 1, 4000 do
        now = now + 33
        for _, k in ipairs({ 34, 35, 10003 }) do
            if math.random(25) == 1 then
                down[k] = not down[k] or nil
                for _, fn in ipairs(down[k] and keyDown or keyUp) do if k < 10000 then fn(k) end end
            end
        end
        if step % 1000 == 0 then   -- a new binding, set in the options with no key held; the check may see it 15 updates later
            down = {}
            for _ = 1, 20 do now = now + 33 ticks[1]() end
            binding = ({ { mouseButton = 3 }, { keyboardCode = 35, mouseButton = 3 }, { keyboardCode = 34 } })[step / 1000] or binding
            for i = 1, 20 do now = now + 33 ticks[1]() end
        end
        ticks[1]()
    end
    for i, l in ipairs(log) do if l:find("cancel") then log[i] = "cancel" end end   -- its time is the binding change's
    return table.concat(log, "\n"), #log, reads
end

for s = 1, 5 do
    local want, events, slow = play(false, s)
    local got, _, fast = play(true, s)
    print(("seed %d: %d pings and wheel calls, binding read %d -> %d times"):format(s, events, slow, fast))
    assert(events > 200, "something happens: " .. events)
    assert(got == want, "the same pings, seed " .. s)
    assert(fast < slow, "fewer reads")
end
print("pingitems_tick ok")
