dofile("test/lua/stubs.lua")
local F = "mod/PZButter/42/media/lua/client/PZButter/Mods/Fletcher/PZB_Fletcher_Squares.lua"
local function printed(s) for _, l in ipairs(Stubs.prints) do if l:find(s, 1, true) then return true end end end
local function setup(o)
    o = o or {}
    local start = { cbs = {} }; start.Add = function(f) start.cbs[#start.cbs + 1] = f end
    Events.OnGameStart = start
    PZButter = { smooth = { fletcher = true }, Census = { finish = function() end, route = function(event, match)
        assert(event == "LoadGridsquare")
        if o.routeFails then return nil end
        assert(match({ file = "/m/42/media/lua/client/Fletcher/FletchLookRefresh.lua" }))
        assert(not match({ file = "/m/42/media/lua/client/Fletcher/Other.lua" }))
        return function() end
    end } }
    local env = { added = {}, got = {} }
    PZButterSquares = not o.noSquares and { MASK_WORLD_ITEMS = 8, add = function(mask, fn) env.added[#env.added + 1] = { mask = mask, fn = fn } return true end } or nil
    Fletcher = { onSquareLoaded = function(sq) env.got[#env.got + 1] = sq end }
    Stubs.prints = {}
    dofile(F)
    for _, c in ipairs(start.cbs) do c() end
    return env
end
local e = setup()
assert(#e.added == 1 and e.added[1].mask == 8 and printed("squares on"), "registers with MASK_WORLD_ITEMS")
e.added[1].fn("SQ"); assert(e.got[1] == "SQ", "calls Fletcher.onSquareLoaded")
e = setup({ routeFails = true }); assert(#e.added == 0 and printed("handler not found"), "routeFailsOff")
e = setup({ noSquares = true }); assert(#e.added == 0 and printed("needs PZ Butter handlerCensus"), "noSquaresOff")
Stubs.realPrint("ok")
