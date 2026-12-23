-- PZButter contextMenuWidthCache: ISContextMenu:calcWidth measures every option's text on every addOption, so building an
-- N item menu measures N*N/2 strings. The wrapper keeps the measured widths per (font, text) and applies the stock formula.
-- It checks itself against the wrapped function on the first 50 calls and every 64th after; one difference (another mod or a
-- game update changed the formula) puts that function back for the session. Stands down beside Tempo's MenuSnappy.
if not PZButter then return end

local M = { checkFirst = 50, checkEvery = 64, max = 4096 }
PZButter.ContextMenuWidth = M

local orig, wrapper, cache, size, calls, checked, disabled

local function clear() cache, size = {}, 0 end

local function measure(font, text)
    if text == nil then return getTextManager():MeasureStringX(font, text) end
    local byFont = cache[font]
    if not byFont then byFont = {}; cache[font] = byFont end
    local w = byFont[text]
    if not w then
        if size >= M.max then clear(); byFont = {}; cache[font] = byFont end
        w = getTextManager():MeasureStringX(font, text)
        byFont[text] = w
        size = size + 1
    end
    return w
end

local function cachedWidth(menu)
    local widest = 0
    for _, option in ipairs(menu.options) do
        local w = measure(menu.font, option.name)
        if w > widest then widest = w end
    end
    local textForIconShift = (menu.itemHgt - 12) + 2 * 2 + 2
    return math.max(textForIconShift + widest + 24 + measure(menu.font, ">") + 4, 100)
end

function M.calcWidth(menu)
    if disabled or not PZButter.setting("contextMenuWidthCache") then return orig(menu) end
    calls = calls + 1
    if calls == 1 then print("[PZButter] contextMenuWidthCache: measuring menus from the cache") end
    local mine = cachedWidth(menu)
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
    clear()
    calls, checked, disabled = 0, 0, false
    wrapper = function(menu) return M.calcWidth(menu) end
    ISContextMenu.calcWidth = wrapper
end

function M.stats() return { calls = calls, checked = checked, disabled = disabled, size = size } end

function M.resetForTest()
    if wrapper and ISContextMenu.calcWidth == wrapper then ISContextMenu.calcWidth = orig end
    orig, wrapper = nil, nil
end

Events.OnGameBoot.Add(M.install)
Events.OnResolutionChange.Add(function() if wrapper then clear() end end)
