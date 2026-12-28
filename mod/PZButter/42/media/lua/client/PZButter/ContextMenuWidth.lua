-- PZButter contextMenuWidthCache: ISContextMenu:calcWidth measures every option's text on every addOption, so building an
-- N item menu measures N*N/2 strings. The wrapper remembers the widest text of a menu; an option added at the end is the only one
-- measured, any other change measures all of them once. The stock formula stays.
-- It checks itself against the wrapped function on the first 50 calls and every 64th after; one difference (another mod or a
-- game update changed the formula) puts that function back for the session. Stands down beside Tempo's MenuSnappy.
if not PZButter then return end

local M = { checkFirst = 50, checkEvery = 64 }
PZButter.ContextMenuWidth = M

local max = math.max
local orig, wrapper, calls, checked, disabled

local function width(menu)
    local options, font = menu.options, menu.font
    local n = #options
    local last = options[n]
    local m = menu.pzbWidth
    if m and font == m.font then
        local mn = m.n
        if n == mn + 1 then
            local before = options[n - 1]
            if before == m.last and (not before or before.name == m.lastName) then
                local w = getTextManager():MeasureStringX(font, last.name)
                local widest = m.widest
                if w > widest then widest = w; m.widest = w end
                m.n, m.last, m.lastName = n, last, last.name
                return max(menu.itemHgt + widest + m.arrow + 22, 100)
            end
        elseif n == mn and last == m.last and (not last or last.name == m.lastName) then
            return max(menu.itemHgt + m.widest + m.arrow + 22, 100)
        end
    end
    local tm = getTextManager()
    local widest, arrow = 0, tm:MeasureStringX(font, ">")
    for i = 1, n do
        local w = tm:MeasureStringX(font, options[i].name)
        if w > widest then widest = w end
    end
    if m then
        m.n, m.font, m.widest, m.arrow, m.last, m.lastName = n, font, widest, arrow, last, last and last.name
    else
        menu.pzbWidth = { n = n, font = font, widest = widest, arrow = arrow, last = last, lastName = last and last.name }
    end
    return max(menu.itemHgt + widest + arrow + 22, 100)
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
