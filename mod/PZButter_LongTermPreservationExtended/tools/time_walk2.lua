-- LTPE-2 evaluator: times the original Tea and Oat seed-loot registration files against
-- the override files, and compares the resulting distribution multisets (equivalence gate).
-- Run from the repo root: lua mod/PZButter_LongTermPreservationExtended/tools/time_walk2.lua
-- 2026-12-09: created for LTPE-2 (Tea 9 walks, Oat 10 walks -> 3 walks each, one per root).
-- Measured: original tea 87.5 ms, oat 88.3 ms; override tea 13.0 ms, oat 12.5 ms; both multisets MATCH.
local realRequire = require
function require(name) if name:match("^Items/") then return end return realRequire(name) end
local realPrint = print
print = function() end

local ITEMS = "/home/mitori/.local/share/Steam/steamapps/workshop/content/108600/3597673472/mods/LongTermPreservationExtended/42.20/media/lua/server/items"
local OV = ".worktrees/goal-1130-code/mod/PZButter_LongTermPreservationExtended/42/media/lua/server/items"

local SOURCES = { "WheatBagSeed", "WheatSeed", "JalapenoBagSeed", "BasilBagSeed", "BasilSeed", "Basil", "Seasoning_Basil" }

local function world()
    math.randomseed(7)
    local names = {}
    for i = 1, 3000 do names[i] = "Item" .. i end
    local function list()
        local items = {}
        for i = 1, 40 do items[#items + 1] = names[math.random(#names)]; items[#items + 1] = math.random(10) end
        for s = 1, #SOURCES do
            if math.random(60) == 1 then items[#items + 1] = SOURCES[s]; items[#items + 1] = math.random(10) end
        end
        return { rolls = 3, items = items }
    end
    SuburbsDistributions = {}
    for r = 1, 400 do local room = {}; for c = 1, 6 do room["c" .. c] = list() end; SuburbsDistributions["room" .. r] = room end
    ProceduralDistributions = { list = {} }
    for p = 1, 2500 do ProceduralDistributions.list["P" .. p] = list() end
    ProceduralDistributions.list.CrateGardening = list(); ProceduralDistributions.list.CrateFarming = list()
    BagsAndContainers = {}
    for b = 1, 60 do BagsAndContainers["B" .. b] = list() end
end

-- Multiset fingerprint of every (name, weight) entry in all three roots.
local function fingerprint()
    local seen = {}
    local function walk(current)
        if type(current) ~= "table" then return end
        local it = current.items
        if type(it) == "table" then
            for i = 1, #it, 2 do
                if it[i + 1] ~= nil then
                    seen[#seen + 1] = tostring(it[i]) .. "|" .. tostring(it[i + 1])
                end
            end
        end
        for _, v in pairs(current) do
            if type(v) == "table" and v ~= current then walk(v) end
        end
    end
    walk(SuburbsDistributions); walk(ProceduralDistributions.list); walk(BagsAndContainers)
    table.sort(seen)
    return table.concat(seen, ";")
end

local function registerOf(file)
    local register
    Events = { OnPreDistributionMerge = { Add = function(fn) register = fn end } }
    assert(loadfile(file))()
    return register
end

-- Returns best-of-7 run time (ms) and the fingerprint of the state left by the last pass.
local function time(file)
    local best, fp = math.huge
    for _ = 1, 7 do
        world()
        local register = registerOf(file)
        local t0 = os.clock(); register(); local t = os.clock() - t0
        if t < best then best = t end
        fp = fingerprint()
    end
    return best * 1000, fp
end

realPrint("LTPE-2 evaluator (synthetic tree, 4960 lists, best of 7)")
local origTea, fpTeaO = time(ITEMS .. "/SeedDistribution_Tea.lua")
local origOat, fpOatO = time(ITEMS .. "/SeedDistribution_Oat.lua")
realPrint(string.format("original tea %.1f ms, oat %.1f ms", origTea, origOat))

local fpTeaN, fpOatN

local function exists(p)
    local f = io.open(p, "r")
    if f then f:close() return true end
end

if exists(OV .. "/SeedDistribution_Tea.lua") then
    oursTea, fpTeaN = time(OV .. "/SeedDistribution_Tea.lua")
    oursOat, fpOatN = time(OV .. "/SeedDistribution_Oat.lua")
    realPrint(string.format("override tea %.1f ms, oat %.1f ms", oursTea, oursOat))
    realPrint(fpTeaO == fpTeaN and "TEA multiset MATCH" or "TEA multiset MISMATCH")
    realPrint(fpOatO == fpOatN and "OAT multiset MATCH" or "OAT multiset MISMATCH")
    if fpTeaO ~= fpTeaN or fpOatO ~= fpOatN then
        realPrint("fingerprint sizes: tea orig " .. #fpTeaO .. " new " .. #fpTeaN .. "; oat orig " .. #fpOatO .. " new " .. #fpOatN)
    end
else
    realPrint("overrides not present yet (baseline-only run)")
end
