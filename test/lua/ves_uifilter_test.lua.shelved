-- Plan 10, VES-5: pre-filtered UI list handed to the Viewpoint Extended Support tick.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local PATCH = root .. "/mod/PZButter_ViewpointExtendedSupport/42/media/lua/client/PZB_VES_UiFilter.lua"

local version = "0.4.57"
local routeHandler, routeCalls, finishCalls, getTableCalls
local realList, realGetUI

-- Fake element: getTable returns t; a throw flag makes it blow up like a
-- broken Java object would.
local function el(t)
    return {
        getTable = function(self)
            getTableCalls = getTableCalls + 1
            if self.throw then error("getTable boom", 0) end
            return self.t
        end,
        t = t,
    }
end

-- Shaped like the game's java.util.List: size()/get(i), zero-based.
local function fakeList(items)
    return {
        items = items,
        size = function(self) return #self.items end,
        get = function(self, i) return self.items[i + 1] end,
    }
end

local function bigList()
    local items = {}
    for i = 1, 100 do items[i] = el({ Type = "ISPanel" }) end
    items[4] = el({ Type = "ISWorldMap" })     -- index 3, zero-based
    items[41] = el({ Type = "ISCDNameTag" })  -- index 40
    items[78] = el({ Type = "ISCraftingUI" }) -- index 77
    return fakeList(items)
end

-- Fresh stubs + fresh patch state (stubs.lua builds new Events tables; the
-- patch file's own globals reset here).
local function fresh(opts)
    opts = opts or {}
    dofile(root .. "/test/lua/stubs.lua")
    version = opts.version or "0.4.57"
    if opts.handler == nil then routeHandler = function() end else routeHandler = opts.handler end
    routeCalls, finishCalls, getTableCalls = 0, 0, 0
    realList = opts.list or bigList()
    getModInfoByID = function(id)
        if id ~= "ViewpointExtendedSupport" or opts.noInfo then return nil end
        return { getModVersion = function() return version end }
    end
    PZButter.Census = {
        finish = function() finishCalls = finishCalls + 1 end,
        route = function(event, matchFn)
            routeCalls = routeCalls + 1
            assert(event == "OnTick", "route must take over OnTick")
            assert(matchFn({ file = "media/lua/client/ViewpointExtendedSupport.lua" }),
                "match accepts the target's client file")
            assert(matchFn({ file = "X:\\mods\\media\\lua\\client\\ViewpointExtendedSupport.lua" }),
                "match lower-cases and normalises backslashes")
            assert(not matchFn({ file = "/mods/ViewpointExtendedSupport/PlayerHudVisibility.lua" }),
                "match rejects PlayerHudVisibility.lua")
            return routeHandler
        end,
    }
    realGetUI = function() return realList end
    UIManager = { getUI = realGetUI }
    PZB_VES = nil
    if not opts.noPatch then dofile(PATCH) end
end

local function start()
    for _, cb in ipairs(Events.OnGameStart.callbacks) do cb() end
end

local function lastLog() return Stubs.prints[#Stubs.prints] or "" end

-- keepsWantedOnly (+ WANT set, OnGameStart wiring, install once)
fresh()
local n = 0
for _ in pairs(PZB_VES.WANT) do n = n + 1 end
assert(n == 8, "WANT holds the eight window types")
assert(#Events.OnGameStart.callbacks == 1, "install runs at OnGameStart")
start()
assert(PZB_VES.install() == true, "install is once and reports true")
local v = PZB_VES.view(realList, 1)
assert(v:size() == 3, "keepsWantedOnly: three elements kept")
assert(v:get(0) == realList.items[4] and v:get(1) == realList.items[41]
    and v:get(2) == realList.items[78], "keepsWantedOnly: original order")

-- inheritedTypeFound
fresh({ list = fakeList({
    el(setmetatable({}, { __index = { Type = "ISBuildWindow" } })),
    el({ Type = "ISPanel" }),
}) })
v = PZB_VES.view(realList, 1)
assert(v:size() == 1 and v:get(0) == realList.items[1],
    "inheritedTypeFound: metatable __index Type kept (t.Type, never rawget)")

-- noTableDropped
fresh({ list = fakeList({ el(nil), el({ Type = "ISWorldMap" }) }) })
v = PZB_VES.view(realList, 1)
assert(v:size() == 1 and v:get(0) == realList.items[2],
    "noTableDropped: element with nil table dropped")

-- cachedUntilSizeChanges
fresh()
PZB_VES.view(realList, 1)
local built = getTableCalls
assert(built == 100, "first view walks every element")
PZB_VES.view(realList, 2)
assert(getTableCalls == built, "cachedUntilSizeChanges: no getTable on the cached call")
realList.items[101] = el({ Type = "ISPanel" })
PZB_VES.view(realList, 3)
assert(getTableCalls > built, "cachedUntilSizeChanges: appending an element rebuilds")

-- rebuildEvery30
fresh()
PZB_VES.view(realList, 1)
built = getTableCalls
PZB_VES.view(realList, 30)
assert(getTableCalls == built, "rebuildEvery30: 29 ticks later still cached")
PZB_VES.view(realList, 31)
assert(getTableCalls > built, "rebuildEvery30: 30 ticks later rebuilds")

-- rebuildErrorFallsBack
local thrower = el({ Type = "ISWorldMap" })
thrower.throw = true
fresh({ list = fakeList({ thrower, el({ Type = "ISCraftingUI" }) }) })
assert(PZB_VES.view(realList, 1) == realList,
    "rebuildErrorFallsBack: view returns the real list")

-- swappedOnlyDuringHandler
fresh()
local seen
routeHandler = function() seen = UIManager.getUI() end
start()
assert(#Events.OnTick.callbacks == 1, "one OnTick wrapper installed")
Events.OnTick.callbacks[1]()
assert(seen and seen ~= realList, "swappedOnlyDuringHandler: handler sees the filtered list")
assert(type(seen.size) == "function" and seen:size() == 3,
    "swappedOnlyDuringHandler: filtered list is Java-list-shaped")
assert(UIManager.getUI == realGetUI, "swappedOnlyDuringHandler: real function restored")

-- ...and the same when the handler throws: swap active, restore, re-raise.
fresh()
routeHandler = function()
    assert(UIManager.getUI ~= realGetUI, "swap active while the handler runs")
    error("tick boom", 0)
end
start()
local ok, err = pcall(Events.OnTick.callbacks[1])
assert(not ok and err == "tick boom",
    "wrapper re-raises the same error: " .. tostring(ok) .. " " .. tostring(err))
assert(UIManager.getUI == realGetUI, "real function restored after the throw")

-- wrongVersionOff
fresh({ version = "0.4.58" })
assert(PZB_VES.install() == false, "wrongVersionOff: install off")
assert(routeCalls == 0 and finishCalls == 0, "wrongVersionOff: census untouched")
assert(lastLog():find("off (built for 0.4.57, found 0.4.58)", 1, true),
    "wrongVersionOff log: " .. lastLog())
assert(#Events.OnTick.callbacks == 0, "wrongVersionOff: nothing added")

-- unknown version (no mod info) reads "found unknown"
fresh({ noInfo = true })
assert(PZB_VES.install() == false, "no mod info: install off")
assert(lastLog():find("off (built for 0.4.57, found unknown)", 1, true),
    "no mod info log: " .. lastLog())

-- noPZButterOff: without PZ Butter the file installs nothing at all.
fresh()
PZButter, PZB_VES = nil, nil
dofile(PATCH)
assert(PZB_VES == nil, "noPZButterOff: file returns before installing")
assert(#Events.OnTick.callbacks == 0 and #Events.OnGameStart.callbacks == 1,
    "noPZButterOff: no new registrations")

-- ...and PZ Butter without a Census is an explicit off.
fresh()
PZButter.Census = nil
assert(PZB_VES.install() == false, "Census missing: install off")
assert(#Events.OnTick.callbacks == 0, "Census missing: nothing added")
assert(lastLog():find("off", 1, true), "Census missing: logs off")

-- routeFailsOff
fresh({ handler = false })
assert(PZB_VES.install() == false, "routeFailsOff: install off")
assert(routeCalls == 1 and finishCalls == 1, "routeFailsOff: census was consulted")
assert(#Events.OnTick.callbacks == 0, "routeFailsOff: nothing added")

-- notAssignableOff
fresh()
UIManager = setmetatable({}, {
    __index = function(_, k) if k == "getUI" then return realGetUI end end,
    __newindex = function() error("sealed", 0) end,
})
assert(PZB_VES.install() == false, "notAssignableOff: install off")
assert(lastLog():find("off (UIManager.getUI cannot be replaced)", 1, true),
    "notAssignableOff log: " .. lastLog())
assert(#Events.OnTick.callbacks == 0, "notAssignableOff: nothing added")

Stubs.realPrint("ves_uifilter_test: ok")
