-- ETW-4: updateGourmandFoods walks only the candidates etwGourmandCandidates returns, and the
-- outcome is identical to walking the full process list: the body is unchanged, the filtered
-- walk must not change any decision. Items: A marked food (cooking already applied? no:
-- applied cooking branch), B fresh heating cookable food attributed to the gourmand chef,
-- C cooked uninteresting food, D not food, E cookable but cold and unmarked (candidate that
-- the body itself then skips).
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/etw_gourmand_test.lua$", "")
if root == "" then root = "." end
local base = root .. "/mod/PZButter_EvolvingTraitsWorld/42/media/lua/"

local any = {}
setmetatable(any, {__index = function() return any end, __call = function() return any end})

local minuteRouted = {}
etwPerfMinuteRegister = function(fn) minuteRouted[#minuteRouted + 1] = fn end
etwPerfMinuteUnregister = function(fn) for i = #minuteRouted, 1, -1 do if minuteRouted[i] == fn then table.remove(minuteRouted, i) end end end
etwPerfTickRegister, etwPerfTickUnregister = function() end, function() end

Events = {}
setmetatable(Events, {__index = function(t, name)
    local cbs = {}
    t[name] = { Add = function(fn) cbs[#cbs + 1] = fn end,
                Remove = function(fn) for i = #cbs, 1, -1 do if cbs[i] == fn then table.remove(cbs, i) end end end }
    return t[name]
end})

local GameMode = { SP = 0, MP_CLIENT = 1, MP_SERVER = 2 }
local chef = { hasTrait = function(_, t) return t == "GOURMAND" end, getUsername = function() return "chef1" end,
              getFullName = function() return "Chef One" end, getOnlineID = function() return 1 end }
package.loaded.ETW_CommonFunctions = {
    GameMode = GameMode, gameMode = function() return GameMode.SP end, gameModeSafeguard = function() return true end,
    log = function() end, getETWModData = function() return any end,
    playersList = function() return { size = function() return 1 end, get = function() return chef end } end,
}
package.loaded.ETW_Registry = { traits = { GOURMAND = "GOURMAND" } }
SandboxVars = { EvolvingTraitsWorld = { GourmandCookingTimeMultiplier = 0.5, GourmandBurnTimeMultiplier = 2, GourmandCookedFoodBenefitMultiplier = 1.5 } }
getPlayer = function() return chef end
function instanceof(o, class) return o.class == class end
package.loaded.ETW_PerfTick = dofile(base .. "shared/ETW_PerfTick.lua")

local function javaList(items)
    return { size = function() return #items end, get = function(_, i) return items[i + 1] end }
end

-- one fresh world per run: A marked, B heating+cookable, C done, D weapon, E cookable-cold
local function makeWorld()
    local function item(name, class)
        local it = { class = class, name = name, modData = {}, spy = {} }
        function it:getModData() return self.modData end
        function it:getExtraItems() return nil end
        function it:getSpices() return nil end
        function it:getFullType() return self.name end
        function it:getContainer() return self.container end
        function it:getChef() return self.chef end
        function it:isIsCookable() return self.cookable end
        function it:isCooked() return self.cooked end
        function it:isRotten() return false end
        function it:getMinutesToCook() return self.minutesToCook or 20 end
        function it:getMinutesToBurn() return self.minutesToBurn or 40 end
        function it:getHungChange() return -20 end
        function it:getUnhappyChangeUnmodified() return -5 end
        function it:getBoredomChangeUnmodified() return -10 end
        function it:getThirstChangeUnmodified() return -10 end
        function it:isGoodHot() return true end
        function it:isBadInMicrowave() return false end
        function it:isBadCold() return true end
        function it:setMinutesToCook(v) self.spy.setMinutesToCook = (self.spy.setMinutesToCook or 0) + 1; self.minutesToCook = v end
        function it:setMinutesToBurn(v) self.spy.setMinutesToBurn = (self.spy.setMinutesToBurn or 0) + 1; self.minutesToBurn = v end
        function it:setHungChange(v) self.spy.setHungChange = (self.spy.setHungChange or 0) + 1 end
        function it:setUnhappyChange() end
        function it:setBoredomChange() end
        function it:setThirstChange() end
        function it:setGoodHot() end
        function it:setBadInMicrowave() end
        function it:setBadCold() end
        function it:syncItemFields() self.spy.sync = (self.spy.sync or 0) + 1 end
        return it
    end
    local A = item("A", "Food")
    A.modData.ETWGourmand = { Applied = true, CookingTimeMultiplier = 0.5, BurnTimeMultiplier = 2, BenefitMultiplier = 1.5,
        AuthorIdentifier = "chef1 (OnlineID=1)", OriginalMinutesToCook = 20, OriginalMinutesToBurn = 40 }
    A.cookable, A.cooked = true, false
    local B = item("B", "Food")
    B.cookable, B.cooked, B.chef = true, false, "chef1"
    B.container = { getTemprature = function() return 2 end }
    local C = item("C", "Food")
    C.cookable, C.cooked = false, true
    local D = item("D", "Weapon")
    D.cookable = true -- even so, not Food
    local E = item("E", "Food")
    E.cookable, E.cooked = true, false -- cold and unmarked: a candidate the body itself skips
    E.container = { getTemprature = function() return 0 end }
    return { A = A, B = B, C = C, D = D, E = E }, { A, B, C, D, E }
end

local function outcomes(items)
    local out = {}
    for k, it in pairs(items) do
        out[k] = string.format("%s/%s/%s/%s/%s", tostring(it.spy.setMinutesToCook or 0), tostring(it.spy.setMinutesToBurn or 0),
            tostring(it.spy.setHungChange or 0), tostring(it.spy.sync or 0), tostring(it.modData.ETWGourmand ~= nil))
    end
    return out
end

local function runWorld(useJava)
    local items, full = makeWorld()
    etwGourmandCandidates = nil
    if useJava then etwGourmandCandidates = function(cell) return javaList({ items.A, items.B, items.E }) end end
    getCell = function() return { getProcessItems = function() return javaList(full) end } end
    minuteRouted[1]() -- gourmand's everyOneMinute, captured on the lane
    return outcomes(items)
end

dofile(base .. "shared/TraitSpecific/ETW_Gourmand.lua")
assert(#minuteRouted == 1, "gourmand registered once on the minute lane")

local fallback = runWorld(false)
local viaJava = runWorld(true)
for k, v in pairs(fallback) do
    assert(viaJava[k] == v, "item " .. k .. " differs: fallback " .. v .. " java " .. tostring(viaJava[k]))
end
assert(fallback.A ~= nil and fallback.B ~= nil and fallback.C ~= nil and fallback.D ~= nil and fallback.E ~= nil, "all five items were visited")
assert(fallback.A:find("^1/1/0/1/true"), "A: cooking branch applied on the existing ETWGourmand table, got " .. fallback.A)
assert(fallback.B:find("^1/1/0/1/true"), "B: attributed to the chef, cooking applied and synced, got " .. fallback.B)
assert(fallback.C == "0/0/0/0/false" and fallback.D == "0/0/0/0/false" and fallback.E == "0/0/0/0/false", "C, D, E untouched")

print("etw_gourmand_test: ok")
