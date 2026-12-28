-- View Inventory Animation's own client file beside XEG: XEG hides the game's page and shows its own window. The animation has to start there.
local VIA_FILE = (os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600"))
    .. "/3820386920/mods/ViewInventoryAnimation/42/media/lua/client/ViewInventoryAnimation/VIA_Client.lua"
local PATCH = "mod/PZButter_XensEnhancedGUI/42/media/lua/shared/PZB_XEG_ViewInventory.lua"

local probe = io.open(VIA_FILE)
if not probe then print("xeg_view_inventory_test: skipped (original not installed)") return end
probe:close()

local clock, mouseX, xegOpen, viaOn, started, handlers = 1000, 50, false, true, 0, {}
function getTimestampMs() return clock end
function getNumActivePlayers() return 1 end
function getMouseX() return mouseX end
function getMouseY() return 50 end
function require() end
function getActivatedMods() return { contains = function(_, id) return viaOn and id == "\\ViewInventoryAnimation" end } end
SandboxVars = { VIA = { Enabled = true, StartDelay = 0.6, RequireFocus = true } }
local no = function() return false end
local player = setmetatable({ isLocalPlayer = function() return true end, getPrimaryHandItem = function() end, getVehicle = function() end },
    { __index = function() return no end })
function getSpecificPlayer() return player end
local function window(visible, x)
    return { getIsVisible = function() return visible end, getAbsoluteX = function() return x end, getAbsoluteY = function() return 0 end,
        getWidth = function() return 100 end, getHeight = function() return 100 end }
end
local gamePage = window(false, 0)
gamePage.isCollapsed = true
function getPlayerInventory() return gamePage end
XEG = { dock = window(true, 0), isOpen = function(id) return xegOpen and id == "inventory" end }
ISTimedActionQueue = { queues = {}, add = function(a) started = started + 1; ISTimedActionQueue.queues[player] = { queue = { a } } end }
VIA_ViewInventoryAction = { new = function() return { requestEnd = function(a) a.viaEnded = true; ISTimedActionQueue.queues[player] = nil end } end }

local function load()
    handlers, VIA, started = {}, nil, 0
    ISTimedActionQueue.queues = {}
    Events = { OnTick = { Add = function(f) handlers[#handlers + 1] = f end }, OnPlayerDeath = { Add = function() end } }
end
local function run(ms) for _ = 1, ms / 100 do clock = clock + 100; for _, f in ipairs(handlers) do f(0) end end end

-- as it is without the patch: XEG's window is open, nothing plays
load(); dofile(VIA_FILE); xegOpen = true; run(2000)
assert(started == 0, "without the patch the mod does not see XEG's window")

load(); dofile(PATCH)
local early = 0
Events.OnTick.Add(function() early = early + 1 end)     -- another mod's handler, added before the mod's own
dofile(VIA_FILE)
local page = getPlayerInventory
xegOpen = false; run(2000)
assert(started == 0 and early == 20, "closed: nothing plays, other handlers run")
xegOpen = true; run(500)
assert(started == 0, "not before the mod's own delay")
run(500)
assert(started == 1, "XEG's inventory is open and under the mouse: the animation starts once")
assert(getPlayerInventory == page and getPlayerInventory(0) == gamePage, "everyone else still gets the game's page")
xegOpen = false; run(200)
assert(ISTimedActionQueue.queues[player] == nil, "closing the window ends it")
xegOpen = true; mouseX = 500; run(2000)
assert(started == 1, "the mouse is elsewhere: the mod's own rule holds")

-- someone wraps Add after the patch, as HandlerCensus does: it stays, and still sees what later mods add
load(); dofile(PATCH)
local below, seen = Events.OnTick.Add, 0
local census = function(f) seen = seen + 1 return below(f) end
Events.OnTick.Add = census
dofile(VIA_FILE)
assert(Events.OnTick.Add == census, "the later wrapper is kept")
Events.OnTick.Add(function() end)
assert(seen == 2 and #handlers == 2, "it sees the next handler too, which goes through once")
load(); dofile(PATCH); dofile(VIA_FILE); xegOpen = true; mouseX = 50; run(1000)
assert(started == 1, "and without such a wrapper as before")
page = getPlayerInventory

-- an error inside the mod: the game's function is back, the error is reported as before
mouseX = 50; XEG.dock.getIsVisible = function() error("boom") end
assert(not pcall(run, 1000) and getPlayerInventory == page, "restored after an error")

-- the mod is not in the list: nothing is touched
load(); viaOn = false
local add = Events.OnTick.Add
dofile(PATCH)
assert(Events.OnTick.Add == add)
print("xeg_view_inventory_test ok")
