if not (PZButter and PZButter.smooth and PZButter.smooth.neatuigameoptions) then return end
-- TODO: Variant rounds (V-021)
-- PZ Butter patch for NeatUI Game Options (modopt-24 2.1-2.3). The target's own functions still do the work.
require "ISUI/ISUIElement"
require "NeatGameOptions/NGO_Search"
require "NeatGameOptions/NGO_MainOptions"

local NGO = NeatGameOptions
local Search, Main = NGO and NGO.Search, NGO and NGO.Main
if not (Search and Search.buildPage and Search.apply and Search.restore and Search.getIndex
        and Search.refreshSelfPages and Search.invalidateText and Main and Main.applySectionSize) then
    print("[PZButter_NeatUIGameOptions] off (target functions not found)")
    return
end
if Search.pzbDone then return end
for _, name in ipairs({ "buildPage", "apply", "restore", "getIndex", "refreshSelfPages", "invalidateText" }) do
    if not PZButter.Fix.owns(Search, name, "NeatGameOptions/NGO_Search.lua") then return end
end
if not PZButter.Fix.owns(Main, "applySectionSize", "NeatGameOptions/NGO_MainOptions.lua") then return end
Search.pzbDone = true

-- 2.1: one built page per view. A hit needs the same set of children (order may differ: restore appends
-- moved widgets at the end) and the same layout inputs. Pages that lay themselves out are never kept.
local cache = setmetatable({}, { __mode = "k" })

local function sameChildren(set, children)
    for i = 1, #children do
        if not set[children[i]] then return false end
    end
    return true
end

local buildPage = Search.buildPage
function Search.buildPage(viewObject, options)
    local view = viewObject.view
    local children = view.childrenInOrder or {}
    local n, width = #children, view:getWidth()
    local delta, button, pad = NGO.sectionDelta, NGO.buttonHeight, NGO.padding
    local hit = cache[view]
    if hit and hit.n == n and hit.width == width and hit.delta == delta and hit.button == button
            and hit.pad == pad and hit.page.name == viewObject.name and sameChildren(hit.set, children) then
        local rows = hit.page.rows
        for i = 1, #rows do rows[i].fullText = nil end
        return hit.page
    end
    local page = buildPage(viewObject, options)
    if page and not page.self then
        page.name = viewObject.name
        local set = {}
        for i = 1, n do set[children[i]] = true end
        cache[view] = { page = page, set = set, n = n, width = width, delta = delta, button = button, pad = pad }
    else
        cache[view] = nil
    end
    return page
end

-- the target calls this when option texts changed: kept display strings are then out of date
local invalidateText = Search.invalidateText
function Search.invalidateText(options)
    for view in pairs(cache) do cache[view] = nil end
    return invalidateText(options)
end

-- 2.2: while apply/restore run, removeChild leaves childrenInOrder alone and queues the removal; each
-- parent's list is compacted once. A queued entry removes the first occurrences, as stock does one by one.
local depth = 0
local pending = {}   -- parent -> { child -> number of occurrences to drop }
local stockRemove

local function deferredRemove(self, child)
    if self.javaObject == nil then return end
    -- presence by the ID table: only a present child has an occurrence to drop
    if self.children[child.ID] == child then
        local drop = pending[self]
        if not drop then
            drop = {}
            pending[self] = drop
        end
        drop[child] = (drop[child] or 0) + 1
    end
    self.children[child.ID] = nil
    if child.javaObject ~= nil then self.javaObject:RemoveChild(child.javaObject) end
end

local function flush()
    for parent, drop in pairs(pending) do
        local list = parent.childrenInOrder
        local n, w = #list, 0
        for r = 1, n do
            local child = list[r]
            local d = drop[child]
            if d and d > 0 then
                drop[child] = d - 1
            else
                w = w + 1
                list[w] = child
            end
        end
        for i = n, w + 1, -1 do list[i] = nil end
        pending[parent] = nil
    end
end

local function deferred(fn)
    return function(...)
        if depth == 0 then
            stockRemove = ISUIElement.removeChild
            ISUIElement.removeChild = deferredRemove
        end
        depth = depth + 1
        local ok, a = pcall(fn, ...)
        depth = depth - 1
        flush()
        if depth == 0 then ISUIElement.removeChild = stockRemove end
        if not ok then error(a, 0) end
        return a
    end
end

Search.apply = deferred(Search.apply)
Search.restore = deferred(Search.restore)

-- the index readers walk childrenInOrder: they must see the compacted lists
local getIndex, refreshSelfPages = Search.getIndex, Search.refreshSelfPages
function Search.getIndex(options)
    flush()
    return getIndex(options)
end
function Search.refreshSelfPages(options)
    flush()
    return refreshSelfPages(options)
end

-- 2.3: the section layout only moves things when the children, the header size or the scroll shift changed
local applySectionSize = Main.applySectionSize
function Main.applySectionSize(view)
    local n = view.childrenInOrder and #view.childrenInOrder or 0
    local key = view.pzbSecKey
    if key and key.n == n and key.delta == NGO.sectionDelta and key.shift == view.ngoScrollShift then return end
    applySectionSize(view)
    view.pzbSecKey = { n = n, delta = NGO.sectionDelta, shift = view.ngoScrollShift }
end

print("[PZButter_NeatUIGameOptions] search page cache, deferred widget moves, section layout skip on")
