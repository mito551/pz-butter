-- contextMenuWidthCache (E2): same widths as the stock formula, one measurement per distinct text, off on any difference.
local root = arg[0]:match("^(.*)/test/lua/[^/]+$") or "."

local measures = 0
getTextManager = function()
    return { MeasureStringX = function(_, font, text) measures = measures + 1; return #text * (font == "big" and 9 or 7) end }
end
local function stock(self)
    local widest = 0
    for _, k in ipairs(self.options) do
        local w = getTextManager():MeasureStringX(self.font, k.name)
        if w > widest then widest = w end
    end
    return math.max((self.itemHgt - 12) + 6 + widest + 24 + getTextManager():MeasureStringX(self.font, ">") + 4, 100)
end
ISContextMenu = { calcWidth = stock }
Events = { OnGameBoot = { Add = function() end }, OnResolutionChange = { Add = function() end } }
local on = true
PZButter = { setting = function() return on end }
dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/ContextMenuWidth.lua")
local M = PZButter.ContextMenuWidth

local function menu(n, font)
    local m = { options = {}, font = font or "small", itemHgt = 24 }
    for i = 1, n do m.options[i] = { name = "option " .. string.rep("x", i % 13) .. i } end
    return m
end

local function fresh() M.resetForTest(); ISContextMenu.calcWidth = stock; M.install() end

-- same numbers as stock
fresh()
for _, n in ipairs({ 0, 1, 20, 80 }) do
    for _, font in ipairs({ "small", "big" }) do
        local m = menu(n, font)
        assert(ISContextMenu.calcWidth(m) == stock(m), "width differs at " .. n .. " " .. font)
    end
end

-- after warmup one measurement per distinct text
fresh(); M.checkFirst, M.checkEvery = 0, 1e9
local m = menu(40)
measures = 0
for _ = 1, 10 do ISContextMenu.calcWidth(m) end
assert(measures == 41, "40 names and the arrow, once: " .. measures)

-- self check: the first 50 calls and every 64th
fresh(); M.checkFirst, M.checkEvery = 50, 64
for _ = 1, 178 do ISContextMenu.calcWidth(m) end
assert(M.stats().checked == 52, "checked " .. M.stats().checked)

-- a changed formula switches it off and puts the function back
local shift = 0
local function changed(self) return stock(self) + shift end
M.resetForTest(); ISContextMenu.calcWidth = changed; M.install()
for _ = 1, 9 do ISContextMenu.calcWidth(m) end
shift = 1
assert(ISContextMenu.calcWidth(m) == stock(m) + 1, "the stock value wins")
assert(M.stats().disabled and ISContextMenu.calcWidth == changed, "off and restored")

-- the switch off means the stock function
fresh(); on = false; measures = 0
ISContextMenu.calcWidth(m)
assert(measures == 41 and M.stats().calls == 0, "stock path")
on = true

-- beside Tempo's MenuSnappy nothing is wrapped
M.resetForTest(); ISContextMenu.calcWidth = stock; Tempo = { MenuSnappy = true }; M.install()
assert(ISContextMenu.calcWidth == stock, "stands down")
print("context_menu_width_test ok")
