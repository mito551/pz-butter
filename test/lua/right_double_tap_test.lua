-- R18S-T6: rightDoubleTap quick pair, held second press, the 500 ms boundary, and reload / reinstall.
local root = arg[0]:match("^(.*)/test/lua/[^/]+$") or "."
local path = root .. "/mod/PZButter/42/media/lua/client/PZButter/RightDoubleTap.lua"

local NOW, on = 100000, true
getTimestampMs = function() return NOW end
PZButter = { setting = function() return on end }

local stockCalls, menus = 0, 0
local function vanilla() -- what a world load leaves behind: fresh functions, no stamp
    ISObjectClickHandler = {
        doRDoubleClick = function() stockCalls = stockCalls + 1 end,
        doRClick = function() menus = menus + 1 end,
    }
end
local function pressAfter(ms)
    ISObjectClickHandler.lastRClickTime = NOW
    NOW = NOW + ms
    ISObjectClickHandler.doRDoubleClick({}, 1, 2)
end

vanilla()
dofile(path)
pressAfter(100)
assert(stockCalls == 1 and menus == 1, "quick pair: stock runs and the menu opens")
pressAfter(499)
assert(menus == 2, "499 ms is still a tap")
pressAfter(500)
assert(menus == 2 and stockCalls == 3, "500 ms is a held aim: no menu, stock still runs")

on = false
pressAfter(100)
assert(menus == 2 and stockCalls == 4, "key off: stock only")
on = true

ISObjectClickHandler.lastRClickTime = nil
ISObjectClickHandler.doRDoubleClick({}, 1, 2)
assert(menus == 2, "no previous click, no menu")

-- the script runs again in the same world: one wrapper, not two
dofile(path)
pressAfter(100)
assert(stockCalls == 6 and menus == 3, "a second load must not wrap twice: stock " .. stockCalls .. ", menus " .. menus)

-- another mod on top of ours: its chain stays
local ours = ISObjectClickHandler.doRDoubleClick
local top = function(...) return ours(...) end
ISObjectClickHandler.doRDoubleClick = top
dofile(path)
assert(ISObjectClickHandler.doRDoubleClick == top, "another mod's wrapper was replaced")

-- world reload restores vanilla and drops the stamp: install fresh
vanilla()
dofile(path)
pressAfter(100)
assert(stockCalls == 7 and menus == 4, "fresh install after a reload")

print("right_double_tap_test: ok")
