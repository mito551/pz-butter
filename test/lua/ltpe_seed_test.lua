local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/ltpe_seed_test.lua$", "")
if root == "" then root = "." end

-- The LTPE seed-loot overrides (Oat and Tea) must leave every distribution with the same entries
-- (item, weight, count) as the installed originals, and must always mirror expected entries even
-- when the Workshop original is absent.
local HOME = os.getenv("HOME") or ""
local WORKSHOP = os.getenv("PZ_WORKSHOP") or (HOME .. "/.steam/steam/steamapps/workshop/content/108600")
local ORIG_DIR = WORKSHOP .. "/3597673472/mods/LongTermPreservationExtended/42.20/media/lua/server/items/"
local OVER_DIR = root .. "/mod/PZButter_LongTermPreservationExtended/42/media/lua/server/items/"

local realRequire = require
function require(name) if name:match("^Items/") then return end return realRequire(name) end
local realPrint = print

local function world()
    local shared = { items = {
        "WheatBagSeed", 4, "Base.JalapenoBagSeed", 4, "JalapenoBagSeed", 4,
        "BasilBagSeed", 4, "Base.Basil", 2, "Hammer", 1,
    } }
    SuburbsDistributions = {
        all = {
            Outfit_Farmer = { items = {} },
            shelves = { rolls = 1, items = {
                "WheatBagSeed", 2, "WheatBagSeed", 2, "JalapenoBagSeed", 2,
                "LTPE.OatBagSeed", 2, "WheatSeed", 1, "WheatSheafDried", 6,
                "BasilBagSeed", 2, "BasilSeed", 1, "Basil", 3, "Seasoning_Basil", 5,
            } },
        },
        farm = { crate = shared, other = { junk = { items = { "Base.WheatSeed", 3, "Base.WheatSeed", 3, "Base.BasilSeed", 3 } } } },
        loop = {},
    }
    SuburbsDistributions.loop.back = SuburbsDistributions   -- a cycle, as real tables may alias
    ProceduralDistributions = { list = {
        CrateGardening = { rolls = 4, items = { "WheatBagSeed", 10, "WheatSeed", 2, "WheatSheafDried", 1, "BasilBagSeed", 4 } },
        CrateFarming = { rolls = 4, items = { "JalapenoBagSeed", 8, "Seasoning_Basil", 2 } },
        GardenStoreSeeds = { items = { "WheatBagSeed", 6, "JalapenoBagSeed", 6, "JalapenoBagSeed", 6, "BasilBagSeed", 6 } },
        Shared = shared,
    } }
    BagsAndContainers = { Gardening = { items = { "WheatBagSeed", 1, "JalapenoBagSeed", 1, "WheatSeed", 5, "BasilBagSeed", 1 } } }
end

-- every items list reachable from the three roots, as "item|weight" -> count
local function snapshot()
    local out, seen = {}, {}
    local function visit(t, path)
        if type(t) ~= "table" or seen[t] then return end
        seen[t] = true
        if type(t.items) == "table" then
            local counts = {}
            for i = 1, #t.items, 2 do
                local k = tostring(t.items[i]) .. "|" .. tostring(t.items[i + 1])
                counts[k] = (counts[k] or 0) + 1
            end
            out[path] = counts
        end
        local keys = {}
        for k, v in pairs(t) do if type(v) == "table" and k ~= "items" then keys[#keys + 1] = tostring(k) end end
        table.sort(keys)
        for _, k in ipairs(keys) do visit(t[k], path .. "." .. k) end
    end
    visit(SuburbsDistributions, "S"); visit(ProceduralDistributions, "P"); visit(BagsAndContainers, "B")
    return out
end

local function run(file)
    world()
    local register
    Events = { OnPreDistributionMerge = { Add = function(fn) register = fn end } }
    print = function() end
    local ok, err = pcall(function()
        assert(loadfile(file))()
        assert(register, "no OnPreDistributionMerge handler in " .. file)
        register()
    end)
    print = realPrint
    assert(ok, err)
    return snapshot()
end

local function checkFile(name, prefix)
    local overPath = OVER_DIR .. name
    local got = run(overPath)
    local added = 0
    for _, counts in pairs(got) do
        for k, n in pairs(counts) do
            if k:sub(1, #prefix) == prefix then added = added + n end
        end
    end
    assert(added > 5, name .. ": override mirrored too few entries (" .. added .. ")")

    local origPath = ORIG_DIR .. name
    local probe = io.open(origPath)
    if not probe then return added, false end
    probe:close()

    local want = run(origPath)
    for path, counts in pairs(want) do
        assert(got[path], name .. ": override lost list " .. path)
        for k, n in pairs(counts) do
            assert(got[path][k] == n, name .. " " .. path .. ": " .. k .. " x" .. tostring(got[path][k]) .. ", original x" .. n)
        end
        for k, n in pairs(got[path]) do
            assert(counts[k] == n, name .. " " .. path .. ": extra " .. k .. " x" .. n)
        end
    end
    for path in pairs(got) do assert(want[path], name .. ": override has extra list " .. path) end
    return added, true
end

local oatN, oatDiff = checkFile("SeedDistribution_Oat.lua", "LTPE.Oat")
local teaN, teaDiff = checkFile("SeedDistribution_Tea.lua", "LTPE.Tea")
print("ltpe_seed_test: ok (oat=" .. oatN .. (oatDiff and " diffed" or " standalone")
    .. ", tea=" .. teaN .. (teaDiff and " diffed" or " standalone") .. ")")
