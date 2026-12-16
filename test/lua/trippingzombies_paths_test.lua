dofile("test/lua/stubs.lua")
-- TZ-collide: with the marker file present, every OnCharacterCollide event is counted under the exit path it took.
local MINE = "mod/PZButter_TrippingZombies/42/media/lua/server/TrippingZombies/TrippingZombies.lua"
local function run(marker)
    local cbs = {}
    Events = setmetatable({}, { __index = function(t, n)
        local e = { Add = function(fn) cbs[n] = cbs[n] or {}; table.insert(cbs[n], fn) end }
        t[n] = e
        return e
    end })
    SandboxVars = { TrippingZombies = {} }
    getFileReader = function(name) return marker and name == "PZButter_tzpaths.on" and { close = function() end } or nil end
    getTimestampMs = function() return 0 end
    getGameTime = function() return { getWorldAgeHours = function() return 0 end } end
    instanceof = function() return false end
    getNumLocalPlayers = function() return 0 end
    getWorldSoundManager = function() return nil end
    local lines = {}
    local realPrint = print
    print = function(s) lines[#lines + 1] = tostring(s) end
    dofile(MINE)
    for i = 1, 5000 do cbs.OnCharacterCollide[1]({}, {}) end
    print = realPrint
    for _, l in ipairs(lines) do if l:find("tzpaths") then return l end end
end
local on = run(true)
assert(on and on:find("other 5000/"), "path line missing or wrong: " .. tostring(on))
assert(not run(false), "no marker: no counting")
Stubs.realPrint("trippingzombies_paths_test ok")
