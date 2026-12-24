-- VisualSoundsKA: the mod's handler leaves the event only when the Java side takes over; a winner goes to the mod's OnWorldSound.
dofile("test/lua/stubs.lua")
local F = "mod/PZButter/42/media/lua/client/PZButter/Mods/VisualSoundsKA/PZB_SoundCue.lua"
local start, list, hit, marker, cue
local function setup(known, takes)
    start, list, hit, marker, cue = nil, {}, nil, nil, nil
    SDI = { ZUpdate = function() end, OnWorldSound = function(...) cue = { ... } end }
    list[1] = SDI.ZUpdate
    Events = { OnGameStart = { Add = function(fn) start = fn end }, OnZombieUpdate = { Add = function(fn) list[#list + 1] = fn end,
        Remove = function(fn) for i = #list, 1, -1 do if list[i] == fn then table.remove(list, i) end end end } }
    PZButter = { setting = function(k) return k == "modEventFilters" end, Census = { finish = function() end, route = function(event, match)
        assert(event == "OnZombieUpdate")
        for i, fn in ipairs(list) do if match({ fn = fn }) then return table.remove(list, i) end end
        return nil, "none"
    end } }
    pzbSoundCueKnown = function(fn) return known and fn == SDI.ZUpdate end
    pzbSoundCue = function(a, b) if takes then marker, hit = a, b end return takes end
    dofile(F)
    start()
end
setup(true, true)
assert(#list == 1 and list[1] == marker and marker ~= SDI.ZUpdate, "the marker keeps the event alive")
local useless = false
local z = { isUseless = function() return useless end, getX = function() return 1 end, getY = function() return 2 end, getZ = function() return 0 end }
hit(z)
assert(cue[1] == 1 and cue[2] == 2 and cue[3] == 0 and cue[4] == 15 and cue[5] == 7 and cue[6] == z, "the mod's own arguments")
cue, useless = nil, true
hit(z)
assert(cue == nil, "not for a useless zombie")
start()
assert(#list == 1, "only once")
setup(false, true) assert(#list == 1 and list[1] == SDI.ZUpdate, "another version is left alone")
setup(true, false) assert(#list == 1 and list[1] == SDI.ZUpdate, "no Java side: the mod's handler is back")
