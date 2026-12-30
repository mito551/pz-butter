-- Hands-On Interactions (bag) and View Inventory Animation (pockets), both with their own files, beside XEG's inventory:
-- with a bag on it is always the bag, without one the pockets, and the two never fight over the character.
local W = os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600")
local HO = W .. "/3827791363/mods/HandsOnInteractionsVP/42/media/lua/"
local VIEW = W .. "/3820386920/mods/ViewInventoryAnimation/42/media/lua/"
local PATCH = "mod/PZButter_XensEnhancedGUI/42/media/lua/"
for _, f in ipairs({ HO .. "client/HandsOn/HO_Inventory.lua", VIEW .. "client/ViewInventoryAnimation/VIA_Client.lua" }) do
    local probe = io.open(f)
    if not probe then print("xeg_hands_on_test: skipped (original not installed)") return end
    probe:close()
end
local realPrint = print
function print() end

local clock, mouseX, xegOpen, backpack, opts, handlers, starters = 1000, 50, false, nil, {}, {}, {}
local hand
function getTimestampMs() return clock end
function getNumActivePlayers() return 1 end
function getMouseX() return mouseX end
function getMouseY() return 50 end
function isClient() return false end
function require() end
function instanceof(o, class) return class == "InventoryContainer" and type(o) == "table" and o.bag == true end
function getActivatedMods() return { contains = function(_, id) return id == "\\ViewInventoryAnimation" end } end
SandboxVars = { VIA = { Enabled = true, StartDelay = 0.6, RequireFocus = true } }

local no = function() return false end
local pockets = { getType = function() return "none" end, isInCharacterInventory = function() return true end }
local player = setmetatable({ isLocalPlayer = function() return true end, getPlayerNum = function() return 0 end, getPrimaryHandItem = function() return hand end,
    getVehicle = function() end, getInventory = function() return pockets end, getClothingItem_Back = function() return backpack end },
    { __index = function() return no end })
function getSpecificPlayer() return player end

-- the game's queue, as far as the two mods use it
local q
local function pop(a) if q.queue[1] == a then table.remove(q.queue, 1) if q.queue[1] then q.queue[1]:start() end end end
ISTimedActionQueue = { getTimedActionQueue = function() return q end, add = function(a) q.queue[#q.queue + 1] = a if #q.queue == 1 then a:start() end end }
ISBaseTimedAction = { stop = pop, perform = pop, forceComplete = function(a) a:perform() end, update = function() end, start = function() end,
    setActionAnim = function(a, name) a.anim = name end, setAnimVariable = function(a, k, v) a[k] = v end, setOverrideHandModels = function() end }
function ISBaseTimedAction:derive(name) local c = setmetatable({ Type = name }, { __index = self }) c.__index = c return c end
function ISBaseTimedAction.new(class, chr) return setmetatable({ character = chr }, class) end

-- anything else the player does: ends by itself after ms
local Other = ISBaseTimedAction:derive("ISEatFoodAction")
function Other:start() self.till = clock + self.ms if self.srcContainer then ISInventoryTransferAction.startActionAnim(self) end end
function Other:update() if clock >= self.till then if self.done then self.done() end self:perform() end end
local function other(ms, done, extra)
    local a = Other:new(player)
    a.ms, a.done = ms, done
    for k, v in pairs(extra or {}) do a[k] = v end
    ISTimedActionQueue.add(a)
end

local seen
local function showing()
    local a = q.queue[1]
    if not a then return "nothing" end
    return a.kind and a.phase and a.kind .. " " .. a.phase or a.anim or a.Type
end
local function run(ms)
    for _ = 1, ms / 50 do
        clock = clock + 50
        for _, f in ipairs(handlers) do f(0) end
        if q.queue[1] then q.queue[1]:update() end
        seen[showing()] = true
    end
    return showing()
end
local function is(want, what) local got = showing() assert(got == want, what .. ": " .. got .. " instead of " .. want) end

local function window(visible) return { getIsVisible = function() return visible end, getAbsoluteX = function() return 0 end,
    getAbsoluteY = function() return 0 end, getWidth = function() return 100 end, getHeight = function() return 100 end } end
local function game(with)
    handlers, starters, seen, xegOpen, backpack, opts, mouseX = {}, {}, {}, false, nil, {}, 50
    hand = nil
    q = { queue = {} }
    ISTimedActionQueue.queues = { [player] = q }
    local gamePage = window(false)
    gamePage.isCollapsed = true
    function getPlayerInventory() return gamePage end
    XEG = { dock = window(true), isOpen = function(id) return xegOpen and id == "inventory" end }
    Events = { OnTick = { Add = function(f) handlers[#handlers + 1] = f end }, OnPlayerDeath = { Add = function() end },
        OnGameStart = { Add = function(f) starters[#starters + 1] = f end }, OnCreatePlayer = { Add = function() end } }
    ISInventoryTransferAction = { startActionAnim = function() end, perform = function() end }
    VIA, HandsOn = nil, nil
    dofile(PATCH .. "shared/PZB_XEG_ViewInventory.lua")
    if with.bridge ~= false then dofile(PATCH .. "client/PZButter_XensEnhancedGUI/PZB_XEG_HandsOn.lua") end
    if with.handsOn ~= false then
        dofile(HO .. "shared/HandsOn/HO_Core.lua")
        HandsOn.opt = function(k, d) if opts[k] ~= nil then return opts[k] end return d end
        HandsOn.warn = function(w, e) error(w .. tostring(e)) end
        HandsOn.queueAction = function(a) ISTimedActionQueue.add(a) return true end
        dofile(HO .. "client/HandsOn/HO_Knox.lua")
        dofile(HO .. "shared/TimedActions/ISHORummageAction.lua")
        dofile(HO .. "client/HandsOn/HO_Inventory.lua")
        HandsOn.Inventory.playBagSound = function() end
    end
    if with.view ~= false then
        dofile(VIEW .. "shared/ViewInventoryAnimation/VIA_ViewInventoryAction.lua")
        dofile(VIEW .. "client/ViewInventoryAnimation/VIA_Client.lua")
    end
    for _, f in ipairs(starters) do f() end
    run(4000)
end
local BAG, POCKETS = { bag = true }, "VIA_SearchPockets"
local function open() seen, xegOpen = {}, true run(100) end

-- as it is without the bridge: a backpack on, and the pockets play
game({ bridge = false }); backpack = BAG; open(); run(1000)
is(POCKETS, "without the bridge")

game({}); backpack = BAG; open()
is("Backpack Intro", "opened with a backpack on"); run(1500)
is("Backpack Loop", "and it stays out"); run(10000)
is("Backpack Loop", "for as long as the inventory is open")
other(500); run(100); is("ISEatFoodAction", "eating goes ahead"); run(600)
is("Backpack Intro", "after eating the bag comes round again"); run(1500)
local side = { getType = function() return "bag" end, isInCharacterInventory = function() return true end, getContainingItem = function() return BAG end }
other(500, nil, { srcContainer = pockets, destContainer = side, Type = "ISInventoryTransferAction" }); run(700)
is("Backpack Loop", "moving something into the bag keeps it out")
assert(not seen[POCKETS], "the pockets never play with a backpack on")
other(200, function() backpack = nil end, { Type = "ISUnequipAction" }); run(1500)
is(POCKETS, "backpack taken off: the pockets")
other(200, function() backpack = BAG end, { Type = "ISWearClothing" }); run(600)
is("Backpack Intro", "backpack put on: the bag")
xegOpen = false; run(200); is("nothing", "closed")

game({}); open()
is("Pockets Intro", "no bag: Hands-On pats the pockets once"); run(4000)
is(POCKETS, "then the search goes on"); mouseX = 500; run(300); is("nothing", "until the mouse leaves")

game({}); backpack = BAG; open(); run(1500)
other(200, function() hand = { log = true } end, { Type = "ISEquipWeaponAction" }); run(3000)
is("nothing", "a log taken in the hand: the bag would hide it, so it stays away"); xegOpen = false; run(200); open()
is("Backpack Intro", "opened again with the log in the hand"); run(1500)

game({}); backpack, opts.AnimateInventory = BAG, false; open(); run(1000)
is(POCKETS, "Hands-On's own switch is off: the pockets as before")

game({}); backpack, opts.InventoryRummageSeconds = BAG, 3; open(); run(2000)
is("Backpack Loop", "a time limit is set"); run(3000); is("nothing", "and it is kept")

game({ view = false }); backpack = BAG; open(); is("Backpack Intro", "Hands-On alone")
game({ handsOn = false }); backpack = BAG; open(); run(1000); is(POCKETS, "View Inventory Animation alone")
realPrint("xeg_hands_on_test ok")
