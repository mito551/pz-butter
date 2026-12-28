-- PZButter contextMenuWidthCache: ISContextMenu:calcWidth measures every option's text on every addOption, so building an
-- N item menu measures N*N/2 strings. The wrapper remembers the widest text of a menu; an option added at the end is the only one
-- measured, any other change measures all of them once. The stock formula stays.
-- It checks itself against the wrapped function on the first 50 calls and every 64th after; one difference (another mod or a
-- game update changed the formula) puts that function back for the session. Stands down beside Tempo's MenuSnappy.
if not PZButter then return end

local M = { checkFirst = 50, checkEvery = 64 }
PZButter.ContextMenuWidth = M

local orig, wrapper, calls, checked, disabled

local function width(menu)
    local options, font = menu.options, menu.font
    local m = menu.pzbWidth
    if not m then m = { n = -2 }; menu.pzbWidth = m end
    local n = #options
    local from, before = n, options[n - 1]
    if n ~= m.n + 1 or font ~= m.font or before ~= m.last or before and before.name ~= m.lastName then
        from, m.font, m.widest, m.arrow = 1, font, 0, getTextManager():MeasureStringX(font, ">")
    end
    for i = from, n do
        local w = getTextManager():MeasureStringX(font, options[i].name)
        if w > m.widest then m.widest = w end
    end
    local last = options[n]
    m.n, m.last, m.lastName = n, last, last and last.name
    local textForIconShift = (menu.itemHgt - 12) + 2 * 2 + 2
    return math.max(textForIconShift + m.widest + 24 + m.arrow + 4, 100)
end

function M.calcWidth(menu)
    if disabled or not PZButter.setting("contextMenuWidthCache") then return orig(menu) end
    calls = calls + 1
    if calls == 1 then print("[PZButter] contextMenuWidthCache: measuring only the added option") end
    local mine = width(menu)
    if calls > M.checkFirst and calls % M.checkEvery ~= 0 then return mine end
    checked = checked + 1
    local stock = orig(menu)
    if stock ~= mine then
        disabled = true
        if ISContextMenu.calcWidth == wrapper then ISContextMenu.calcWidth = orig end
        print("[PZButter] contextMenuWidthCache off: the menu width is " .. tostring(stock) .. ", not " .. tostring(mine))
    end
    return stock
end

function M.install()
    if wrapper or not ISContextMenu or not ISContextMenu.calcWidth then return end
    if Tempo and Tempo.MenuSnappy then return end
    orig = ISContextMenu.calcWidth
    calls, checked, disabled = 0, 0, false
    wrapper = function(menu) return M.calcWidth(menu) end
    ISContextMenu.calcWidth = wrapper
end

function M.stats() return { calls = calls, checked = checked, disabled = disabled } end

function M.resetForTest()
    if wrapper and ISContextMenu.calcWidth == wrapper then ISContextMenu.calcWidth = orig end
    orig, wrapper = nil, nil
end

Events.OnGameBoot.Add(M.install)
