-- Expanded Storage: its square handler moves behind the shared square mask while the files load; the container list comes
-- from the target itself, and nothing of the target is touched when a piece is missing.
dofile("test/lua/stubs.lua")
local PATCH = "mod/PZButter/42/media/lua/shared/PZButter/Mods/ExpandedStorage/PZB_ExpandedStorage.lua"
local TARGET = "/mods/ExpandedStorage/42/media/lua/shared/ExpandedStorage/ExpandedStorage.lua"

local function run(opt)
    local env = { asked = 0, set = 0, added = {}, lines = {} }
    local sprite = { getProperties = function() return { set = function() env.set = env.set + 1 end } end }
    local manager = { instance = { getSprite = function() env.asked = env.asked + 1 return sprite end } }
    IsoSpriteManager = manager
    local CAP = opt.empty and {} or { crate_1 = 80, crate_2 = 60 }
    local function init()
        for name, cap in pairs(CAP) do
            local s = IsoSpriteManager.instance:getSprite(name)
            if s then s:getProperties():set("ContainerCapacity", tostring(cap)) end
        end
        if opt.throws then error("target changed") end
    end
    local handler = function() end
    env.init, env.handler = init, handler
    Stubs.setSource(init, opt.old and TARGET:gsub("/ExpandedStorage/42", "/PZButter_ExpandedStorage/42") or TARGET)
    local taken
    PZBExpandedStorage = nil
    PZButter = { smooth = { expandedstorage = not opt.off },
        findCallback = function(event, file)
            assert(event == "OnGameStart" and ("/mods/x/" .. file):find("shared/ExpandedStorage/ExpandedStorage.lua", 1, true))
            return not opt.noInit and init or nil
        end,
        Census = not opt.noCensus and { take = function(event)
            assert(event == "LoadGridsquare")
            if opt.noHandler then return nil, "no load-phase match" end
            taken = true
            return handler
        end } or nil }
    PZButterSquares = { add = function(bits, fn) env.added[#env.added + 1] = { bits, fn } return true end }
    pzbSquareMask = function() return 0 end
    pzbSquareSprites = function(_, names) env.names = names return opt.noBit and 0 or 1024 end
    local realRequire, realPrint = require, print
    require, print = function() end, function(s) env.lines[#env.lines + 1] = s end
    dofile(PATCH)
    dofile(PATCH)
    require, print = realRequire, realPrint
    assert(IsoSpriteManager == manager, "the sprite manager is back")
    assert(env.asked == 0 and env.set == 0, "no sprite touched at load")
    env.taken = taken
    return env
end

local e = run({})
assert(e.names.crate_1 and e.names.crate_2, "both containers noted")
assert(#e.added == 1 and e.added[1][1] == 1024 and e.added[1][2] == e.handler, "one takeover, also when the file loads twice")
assert(#e.lines == 1 and e.lines[1]:find("squares on (2 containers)", 1, true), e.lines[1])
e.init()
assert(e.asked == 2 and e.set == 2, "the target's own start still sets the sizes")

e = run({ throws = true })
assert(#e.added == 1, "names noted before the error still count")

for _, k in ipairs({ "noInit", "old", "empty", "noBit", "noHandler", "noCensus" }) do
    e = run({ [k] = true })
    assert(#e.added == 0 and not e.taken, k .. ": the target's handler stays")
    assert(#e.lines == 1 and e.lines[1]:find("squares off", 1, true), k)
end
e = run({ off = true })
assert(#e.added == 0 and #e.lines == 0, "switched off: silent")
Stubs.realPrint("expandedstorage_squares_test ok")
