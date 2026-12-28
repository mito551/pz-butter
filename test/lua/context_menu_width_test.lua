-- contextMenuWidthCache (E2): same widths as the stock formula, one measurement per added option, off on any difference.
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

-- a menu filled option by option: one measurement each (and the arrow once)
fresh(); M.checkFirst, M.checkEvery = 0, 1e9
local function add(menu, name, at)
    table.insert(menu.options, at or #menu.options + 1, { name = name })
    return ISContextMenu.calcWidth(menu)
end
local function exact(menu, got, why) assert(got == stock(menu), why .. ": " .. got .. ", not " .. stock(menu)) end
local a, b = menu(0), menu(0, "big")
measures = 0
for i = 1, 300 do add(a, "option " .. string.rep("x", i % 13) .. i) end
assert(measures == 301, "300 options and the arrow: " .. measures)
exact(a, ISContextMenu.calcWidth(a), "filled")

-- every other change
exact(a, add(a, string.rep("w", 90)), "a wide one")
table.remove(a.options)
exact(a, ISContextMenu.calcWidth(a), "the wide one removed")
table.remove(a.options)
exact(a, add(a, "short"), "one removed, another added")
exact(a, add(a, string.rep("t", 60), 1), "added on top")
exact(a, add(a, "x"), "added after that")
a.options[#a.options].name = string.rep("r", 80)
exact(a, add(a, "y"), "the last one renamed")
a.options[3].name = string.rep("m", 120)
exact(a, ISContextMenu.calcWidth(a), "one in the middle renamed")
a.font = "big"
exact(a, add(a, "z"), "another font")
for i = 1, 20 do   -- a submenu filled in between
    exact(a, add(a, "a" .. string.rep("q", i * 5)), "menu a")
    exact(b, add(b, "b" .. string.rep("p", 40 - i)), "menu b")
end
a.options = {}
exact(a, ISContextMenu.calcWidth(a), "cleared")
exact(a, add(a, "first"), "filled again")
local m = menu(40)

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
