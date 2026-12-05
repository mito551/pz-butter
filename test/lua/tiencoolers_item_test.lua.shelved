dofile("test/lua/stubs.lua")
-- TC-2: CF.processItem memoizes the fullType classification and reads ModData only when present. The
-- Workshop original and the patched mod run over the same stub items; the sequence of calls into
-- processCooler, tickIce, tickFreezing, stopCatching and processContainer must be the same, except
-- that a plain item without ModData no longer reaches tickFreezing (it was a no-op there) and never
-- has getModData called. processTopLevel's "work" boolean must stay truthful (it gates server nudges).
local WORKSHOP = "/home/mitori/.local/share/Steam/steamapps/workshop/content/108600"
local ORIG = WORKSHOP .. "/3794455791/mods/TienCoolers/42/media/lua/shared/TienCoolers/TienCooler_Shared.lua"
local MINE = "mod/PZButter_TienCoolers/42/media/lua/shared/PZB_TienCoolers_Item.lua"

-- Events the target file registers on at load
Events = {}
for _, name in ipairs({ "OnCreatePlayer", "OnPlayerUpdate", "OnGameStart" }) do
    local cbs = {}
    Events[name] = { Add = function(fn) cbs[#cbs + 1] = fn end, cbs = cbs }
end

local OPTS = { UseColdpacks = true }
local LOG = {}
GameTime = { getInstance = function() return { getWorldAgeHours = function() return 100 end } end }

local function item(tag, o)
    o = o or {}
    o.tag = tag
    o.getModDataCalls = 0
    o.getFullType = function() return o.fullType end
    o.hasModData = function() return o.md ~= nil end
    o.getModData = function(self)
        self.getModDataCalls = self.getModDataCalls + 1
        if o.md == nil then o.md = {} end   -- the game's getModData creates on read
        return o.md
    end
    o.IsInventoryContainer = function() return o.inventory ~= nil end
    o.getInventory = function() return o.inventory end
    return o
end

local function inventory(tag, items)
    return {
        tag = tag,
        getType = function() return "bag" end,
        isFridge = function() return false end,
        isFreezer = function() return false end,
        isPowered = function() return false end,
        getParent = function() return nil end,
        getItems = function()
            local t = {}
            for i = 1, #items do t[i] = items[i] end
            return { size = function() return #t end, get = function(_, i) return t[i + 1] end }
        end,
    }
end

local function setup(patched, wrap)
    TienCoolers = nil
    local f = assert(io.open(ORIG, "r"))
    local src = f:read("*a")
    f:close()
    assert(loadstring(src, ORIG))()
    if patched then dofile(MINE) end

    local CF = TienCoolers
    CF.opt = function(name, d)
        local v = OPTS[name]
        if v == nil then return d end
        return v
    end
    -- record every call the plan names; the bodies do not run
    if wrap ~= false then
        local names = { "processCooler", "tickIce", "tickFreezing", "stopCatching", "processContainer" }
        for _, n in ipairs(names) do
            CF[n] = function(it, cold, depth)
                LOG[#LOG + 1] = n .. ":" .. it.tag
            end
        end
    end
    LOG = {}
    return CF
end

local function items(OPTS_USE_COLDPACKS)
    OPTS.UseColdpacks = OPTS_USE_COLDPACKS
    local plainNoMd = item("plain", { fullType = "Base.Apple" })
    local plainFreezing = item("freezing", { fullType = "Base.Water", md = { tcFreezing = true } })
    local plainCatch = item("catching", { fullType = "Base.WaterFull", md = { tcCatch = 1 } })
    local cooler = item("cooler", { fullType = "Base.Cooler" })
    local ice = item("ice", { fullType = "TienCoolers.IceBag" })
    local coldpack = item("coldpack", { fullType = "Base.Coldpack", md = { tcCharge = 0.5 } })
    local nested = inventory("nested", { item("iceInBag", { fullType = "TienCoolers.IceBag" }) })
    local bag = item("bag", { fullType = "Base.Sack", md = { tcFreezing = true }, inventory = nested })
    return { plainNoMd, plainFreezing, plainCatch, cooler, ice, coldpack, bag }
end

local function run(CF, list)
    for _, it in ipairs(list) do
        local ok, err = pcall(CF.processItem, it, false, 0)
        assert(ok, "processItem threw on " .. tostring(it.tag) .. ": " .. tostring(err))
    end
end

-- original: the sequence the mod produces today, and its ModData reads
local list = items(true)
local CF = setup(false)
run(CF, list)
local origLog = { table.unpack(LOG) }

-- patched: same sequence (the no-ModData plain item no longer calls the no-op tickFreezing)
LOG = {}
list = items(true)
CF = setup(true)
run(CF, list)
local mineLog = { table.unpack(LOG) }

local expected = {
    "tickFreezing:plain", "tickFreezing:freezing", "stopCatching:catching", "tickFreezing:catching",
    "processCooler:cooler", "tickIce:ice", "tickIce:coldpack",
    "tickFreezing:bag", "processContainer:nested",
}
local expectedPatched = {
    "tickFreezing:freezing", "stopCatching:catching", "tickFreezing:catching",
    "processCooler:cooler", "tickIce:ice", "tickIce:coldpack",
    "tickFreezing:bag", "processContainer:nested",
}
local function same(a, b)
    if #a ~= #b then return false end
    for i = 1, #a do if a[i] ~= b[i] then return false end end
    return true
end
assert(same(origLog, expected), "original sequence, got " .. table.concat(origLog, ";"))
assert(same(mineLog, expectedPatched),
    "patched sequence equals the original's minus the no-ModData no-op, got " .. table.concat(mineLog, ";"))
assert(list[1].getModDataCalls == 0, "plain item without ModData never gets getModData called")
assert(list[7].getModDataCalls > 0, "item with ModData still read")

-- coldpack with the option off: original falls to the else branch, patched matches
OPTS.UseColdpacks = false
LOG = {}
local coldOnly = { item("coldpackOff", { fullType = "Base.Coldpack", md = { tcCharge = 0.5 } }) }
CF = setup(false)
run(CF, coldOnly)
local origOff = { table.unpack(LOG) }
LOG = {}
CF = setup(true)
run(CF, coldOnly)
local mineOff = { table.unpack(LOG) }
assert(same(origOff, mineOff) and #mineOff == 1 and mineOff[1] == "tickFreezing:coldpackOff",
    "coldpack option off matches, got " .. table.concat(mineOff, ";"))

-- memo cleared at game start: a full type re-classified after another mod adds it to the lists
LOG = {}
local added = item("added", { fullType = "Modded.Cooler" })
CF = setup(true)
CF.processItem(added, false, 0)   -- classified "other"
TienCoolers.CoolerBags["Modded.Cooler"] = true
for _, c in ipairs(Events.OnGameStart.cbs) do c() end
LOG = {}
CF.processItem(added, false, 0)   -- re-classified "cooler" after the clear
assert(LOG[1] == "processCooler:added", "memo clears on OnGameStart, got " .. tostring(LOG[1]))

-- processTopLevel's work boolean: a cooler found by the walk still reports work, a plain
-- container does not (this gates the server nudge)
LOG = {}
CF = setup(true, false)
local coolerInv = inventory("coolerInv", { item("cooler2", { fullType = "Base.Cooler" }) })
coolerInv.getContainingItem = function() return nil end
assert(CF.processTopLevel(coolerInv) == true, "work=true for a cooler")
local plainInv = inventory("plainInv", { item("apple2", { fullType = "Base.Apple" }) })
plainInv.getContainingItem = function() return nil end
assert(CF.processTopLevel(plainInv) == false, "work=false for plain items")
assert(CF.processTopLevel(nil) == false, "nil inventory stays false")

Stubs.realPrint("ok")
