dofile("test/lua/stubs.lua")
local F = "mod/PZButter_SuperGore/42/media/lua/client/PZB_SG_Squares.lua"
function require() end
local function mkEvent()
    local e = { cbs = {} }
    e.Add = function(f) e.cbs[#e.cbs + 1] = f end
    e.Remove = function(f) for i, c in ipairs(e.cbs) do if c == f then table.remove(e.cbs, i) break end end end
    return e
end
local function setup(reg)
    Events.LoadGridsquare, Events.OnGameStart = mkEvent(), mkEvent()
    PZButter = nil
    function isClient() return false end
    function isServer() return false end
    local env = { order = {} }
    local fns, list = {}, {}
    for _, r in ipairs(reg) do
        local f = function(sq) env.order[#env.order + 1] = r.name; if r.throws then error("boom") end end
        fns[r.file] = f
        list[#list + 1] = { file = r.file, fn = f }
        Events.LoadGridsquare.Add(f)
    end
    PZButter = { Census = { finish = function() end,
        list = function() return list end,
        route = function(event, match)
            assert(event == "LoadGridsquare")
            for _, e in ipairs(list) do
                if match(e) then Events.LoadGridsquare.Remove(e.fn) return e.fn end
            end
        end } }
    dofile(F)
    Stubs.prints = {}
    for _, c in ipairs(Events.OnGameStart.cbs) do c() end
    return env
end
local D = { name = "debris", file = "x/media/lua/shared/ZD_Debris.lua" }
local B = { name = "blood", file = "x/media/lua/client/SuperGore_BloodFx.lua" }
local function sq(n) return { getWorldObjects = function() if n == nil then return nil end return { size = function() return n end } end } end
local function fire(sqr) for _, c in ipairs({ unpack(Events.LoadGridsquare.cbs) }) do c(sqr) end end
local function printed(s) for _, l in ipairs(Stubs.prints) do if l:find(s, 1, true) then return true end end end

local e = setup({ D, B })
assert(printed("squares on") and #Events.LoadGridsquare.cbs == 1)
fire(sq(0)); assert(#e.order == 0, "emptySquareCallsNeither")
fire(sq(2)); assert(e.order[1] == "debris" and e.order[2] == "blood" and #e.order == 2, "itemSquareCallsBothInOrder")
e.order = {}; fire(sq(nil)); assert(#e.order == 2, "nilListCallsBoth")

e = setup({ B, D })
fire(sq(1)); assert(e.order[1] == "blood" and e.order[2] == "debris", "keeps census order")

e = setup({ D })
assert(printed("squares off") and #Events.LoadGridsquare.cbs == 1, "onlyOneRouted: put back")
fire(sq(0)); assert(#e.order == 1, "restored handler is the original")
-- one failing handler does not skip the other, and its first error is printed once
e = setup({ { name = "debris", file = D.file, throws = true }, B })
fire(sq(1)); fire(sq(1))
assert(#e.order == 4 and e.order[2] == "blood", "errorIsolation")
local n = 0
for _, l in ipairs(Stubs.prints) do if l:find("square handler error", 1, true) then n = n + 1 end end
assert(n == 1, "first error printed once")

-- with the shared mask present the two handlers are registered through it, nothing of our own on the event
PZButterSquares = { MASK_WORLD_ITEMS = 8, added = {}, add = function(m, f) PZButterSquares.added[#PZButterSquares.added + 1] = { m, f } return true end }
pzbSquareMask = function() return 0 end
e = setup({ D, B })
assert(#Events.LoadGridsquare.cbs == 0 and #PZButterSquares.added == 1 and PZButterSquares.added[1][1] == 8, "maskPath")
PZButterSquares.added[1][2](sq(1)); assert(e.order[1] == "debris" and e.order[2] == "blood", "maskPath calls both in order")
PZButterSquares, pzbSquareMask = nil, nil
Stubs.realPrint("ok")
