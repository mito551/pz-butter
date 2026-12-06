dofile("test/lua/stubs.lua")
local F = "mod/PZButter/42/media/lua/client/PZButter/Mods/ProjectFullHD/PZB_ProjectFullHD_Squares.lua"
local function printed(s) for _, l in ipairs(Stubs.prints) do if l:find(s, 1, true) then return true end end end

local function setup(o)
    o = o or {}
    local start = { cbs = {} }; start.Add = function(f) start.cbs[#start.cbs + 1] = f end
    Events.OnGameStart = start
    PZButter = { smooth = { projectfullhd = true } }
    local routed, readded
    PZButter.Census = {
        finish = function() end,
        route = function(event, match)
            assert(event == "LoadGridsquare")
            if o.routeFails then return nil end
            assert(match({ file = "/w/3803108123/mods/ProjectFullHD/common/media/lua/client/ProjectFullHD/ProjectFullHD.lua" }))
            assert(not match({ file = "/w/3803108123/mods/ProjectFullHD/common/media/lua/shared/ProjectFullHD/ProjectFullHD_Policy.lua" }))
            routed = function() end
            return routed
        end,
    }
    local added = {}
    PZButterSquares = { MASK_WORLD_ITEMS = 8, add = function(mask, fn) added[#added + 1] = { mask = mask, fn = fn } return true end }
    local lgs = Events.LoadGridsquare
    lgs.readded = {}
    local origAdd = lgs.Add
    lgs.Add = function(fn) readded = readded or {}; readded[#readded + 1] = fn end
    PZAPI = { ModOptions = { getOptions = function(_, id)
        assert(id == "ProjectFullHD")
        if o.noOptions then error("no options") end
        return { getOption = function(_, name)
            assert(name == "environment")
            return { getValue = function() return o.environmentOn end }
        end }
    end } }
    Stubs.prints = {}
    dofile(F)
    for _, c in ipairs(start.cbs) do c() end
    return { added = added, readded = readded, routed = routed }
end

-- environment off: the routed handler is registered under the world-items mask, once
local e = setup({ environmentOn = false })
assert(#e.added == 1 and e.added[1].mask == 8 and e.added[1].fn == e.routed, "mask 8 when environment off")
assert(e.readded == nil, "not re-added to the event")
assert(printed("squares on"), "logs on")
local n = #e.added
-- install once: a second OnGameStart registers and logs nothing
for _, c in ipairs(Events.OnGameStart.cbs) do c() end
assert(#e.added == n and not printed("off"), "install once")

-- environment on: re-added to Events.LoadGridsquare unchanged, nothing masked
e = setup({ environmentOn = true })
assert(#e.added == 0 and #e.readded == 1 and e.readded[1] == e.routed, "re-added unfiltered when environment on")
assert(printed("off (environment on)"), "logs the reason")

-- option unreadable: same safe path as environment on
e = setup({ noOptions = true })
assert(#e.added == 0 and #e.readded == 1, "re-added when the option cannot be read")
assert(printed("option unreadable"), "logs the reason")

-- route returns nil: nothing registered anywhere, off line logged
e = setup({ environmentOn = false, routeFails = true })
assert(#e.added == 0 and e.readded == nil, "nothing registered when route fails")
assert(printed("off (handler not found)"), "logs handler not found")

-- missing census/squares: off line, no error
Stubs.prints = {}
PZButter = { smooth = { projectfullhd = true } }
PZButterSquares = nil
local start = { cbs = {} }; start.Add = function(f) start.cbs[#start.cbs + 1] = f end
Events.OnGameStart = start
dofile(F)
for _, c in ipairs(start.cbs) do c() end
assert(printed("needs PZ Butter handlerCensus"), "off without the core")

Stubs.realPrint("ok")
