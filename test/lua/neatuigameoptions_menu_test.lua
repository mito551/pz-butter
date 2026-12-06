-- modopt-24 2.1-2.3: NeatUI Game Options page cache, deferred childrenInOrder removal, section layout skip.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local say = print
require = function() end

-- vanilla removeChild / addChild, as ISUIElement and luautils ship them
local function indexOf(t, v) for i, x in ipairs(t) do if x == v then return i end end return -1 end
ISUIElement = {}
ISUIElement.__index = ISUIElement
local nextId = 0
local function element(name)
    nextId = nextId + 1
    local e = setmetatable({ name = name, ID = nextId, children = {}, childrenInOrder = {} }, ISUIElement)
    local java = {}
    e.javaObject = { AddChild = function(_, c) java[#java + 1] = c end,
        RemoveChild = function(_, c) local i = indexOf(java, c) if i > 0 then table.remove(java, i) end end, list = java }
    return e
end
function ISUIElement:removeChild(o)
    local i = indexOf(self.childrenInOrder, o)
    if i > -1 then table.remove(self.childrenInOrder, i) end
    self.children[o.ID] = nil
    self.javaObject:RemoveChild(o.javaObject)
end
function ISUIElement:addChild(o)
    if o.parent ~= self and o.parent ~= nil then o.parent:removeChild(o) end
    self.children[o.ID] = o
    table.insert(self.childrenInOrder, o)
    self.javaObject:AddChild(o.javaObject)
    o.parent = self
end
local stockRemove = ISUIElement.removeChild
local function names(p) local r = {} for _, c in ipairs(p.childrenInOrder) do r[#r + 1] = c.name end return table.concat(r, ",") end

local builds, sizes, seenByIndex = 0, 0, nil
local script
NeatGameOptions = { sectionDelta = 0, buttonHeight = 20, padding = 4, Search = {}, Main = {} }
local NGO, Search = NeatGameOptions, NeatGameOptions.Search
function Search.buildPage(vo) builds = builds + 1 return { view = vo.view, self = vo.selfPage, rows = { { fullText = "old" } } } end
function Search.getIndex(options) seenByIndex = names(options.watch) return {} end
function Search.refreshSelfPages(options) return Search.getIndex(options) end
function Search.invalidateText() end
function Search.restore(options) if script and script.restore then script.restore(options) end end
function Search.apply(options, q) Search.restore(options) return script.apply(options, q) end
function NGO.Main.applySectionSize(view) sizes = sizes + 1 view.ngoScrollShift = view.shiftTo end

PZButter = PZButter or {}; PZButter.smooth = { neatuigameoptions = true }; PZButter.Fix = { owns = function(t, n) return type(t) == "table" and type(t[n]) == "function" end }; dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/Mods/NeatUIGameOptions/PZB_NeatUIGameOptions_Menu.lua")

-- 2.1 cache
local view = element("view")
view.getWidth = function() return view.w or 500 end
view:addChild(element("a")); view:addChild(element("b"))
local vo = { view = view, name = "Mods" }
local first = Search.buildPage(vo, {})
first.rows[1].fullText = "stale"
local again = Search.buildPage(vo, {})
assert(again == first and builds == 1, "same inputs: one build")
assert(again.rows[1].fullText == nil, "cached rows forget their search text")
view:addChild(element("c")); Search.buildPage(vo, {}); assert(builds == 2, "child added")
view.w = 600; Search.buildPage(vo, {}); assert(builds == 3, "width changed")
NGO.sectionDelta = 3; Search.buildPage(vo, {}); assert(builds == 4, "section delta changed")
local c = view.childrenInOrder[3]
view:removeChild(c); view:addChild(element("d")); Search.buildPage(vo, {}); assert(builds == 5, "same count, other child")
local moved = view.childrenInOrder[1]
view:removeChild(moved); view:addChild(moved); Search.buildPage(vo, {}); assert(builds == 5, "order alone keeps the page")
Search.invalidateText({}); Search.buildPage(vo, {}); assert(builds == 6, "text change drops the cache")
vo.selfPage = true
NGO.sectionDelta = 0
Search.buildPage(vo, {}); Search.buildPage(vo, {}); assert(builds == 8, "self-laid-out pages are never cached")

-- 2.2 deferred removal: same end state as stock, flushed before getIndex and on error
local function run(deferred)
    local P, panel = element("P"), element("panel")
    local kids = {}
    for _, n in ipairs({ "1", "2", "3", "4" }) do kids[n] = element(n) P:addChild(kids[n]) end
    local opts = { watch = P }
    local steps = {
        restore = function() end,
        apply = function()
            panel:addChild(kids["2"]); panel:addChild(kids["4"])
            P:addChild(kids["2"])            -- back again inside the same call
            panel:addChild(kids["2"])
            P:addChild(kids["2"])
            P:removeChild(element("never"))  -- not a child: nothing happens
            Search.refreshSelfPages(opts)
            panel:addChild(kids["1"])
        end,
    }
    if deferred then
        script = steps
        Search.apply(opts, "q")
    else
        steps.apply()
    end
    return names(P) .. "|" .. names(panel), seenByIndex, #P.javaObject.list, P.children[kids["1"].ID]
end
script = { apply = function() end }
local stockState = { run(false) }
local fastState = { run(true) }
for i = 1, 4 do assert(stockState[i] == fastState[i], "end state " .. i .. ": " .. tostring(stockState[i]) .. " vs " .. tostring(fastState[i])) end
assert(ISUIElement.removeChild == stockRemove, "swap removed after apply")

local P, other = element("P"), element("other")
local k = element("k"); P:addChild(k)
script = { apply = function() other:addChild(k) error("boom") end }
assert(not pcall(Search.apply, { watch = P }, "q"), "errors pass through")
assert(ISUIElement.removeChild == stockRemove and names(P) == "" and names(other) == "k", "flushed and restored after an error")

-- 2.3 section layout
local sv = element("sv"); sv:addChild(element("x")); sv.shiftTo = 5
NGO.Main.applySectionSize(sv); NGO.Main.applySectionSize(sv); assert(sizes == 1, "unchanged view skipped")
sv:addChild(element("y")); NGO.Main.applySectionSize(sv); assert(sizes == 2, "child added")
NGO.sectionDelta = 2; NGO.Main.applySectionSize(sv); assert(sizes == 3, "delta changed")
sv.ngoScrollShift = 0; NGO.Main.applySectionSize(sv); assert(sizes == 4, "scroll shift changed by someone else")
say("neatuigameoptions_menu_test ok")
