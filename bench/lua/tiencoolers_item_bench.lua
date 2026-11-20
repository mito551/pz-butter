-- TC-2 microbenchmark: one processItem pass over a container's items, original vs fix vs variants.
-- Usage: luajit bench/lua/tiencoolers_item_bench.lua <path to PZB_TienCoolers_Item.lua, or "none" for the original>
-- Scenarios: 50 plain items without ModData; 50 items = 5 ice + 1 cooler + 44 plain.
-- The five functions processItem dispatches to are replaced with no-ops, so the measured difference is
-- the classification and ModData traffic alone (what the task changes).
local path = arg[1]
local ORIG = "/home/mitori/.local/share/Steam/steamapps/workshop/content/108600/3794455791/mods/TienCoolers/42/media/lua/shared/TienCoolers/TienCooler_Shared.lua"
local WARMUP, RUNS, ITERS = 6, 30, 200

Events = { OnGameStart = { Add = function() end }, OnCreatePlayer = { Add = function() end }, OnPlayerUpdate = { Add = function() end } }
GameTime = { getInstance = function() return { getWorldAgeHours = function() return 100 end } end }

local f = assert(io.open(ORIG, "r"))
local src = f:read("*a")
f:close()
assert(loadstring(src, ORIG))()
if path and path ~= "none" then dofile(path) end
local CF = TienCoolers
CF.opt = function(name, d) if name == "UseColdpacks" then return true end return d end
for _, n in ipairs({ "processCooler", "tickIce", "tickFreezing", "stopCatching", "processContainer" }) do
    CF[n] = function() end
end

local function item(fullType, md)
    return {
        getFullType = function() return fullType end,
        hasModData = function() return md ~= nil end,
        getModData = function(self)
            if md == nil then md = { pzb = true } end
            self.created = true
            return md
        end,
        IsInventoryContainer = function() return false end,
        getInventory = function() return nil end,
    }
end

local function scenario(mix)
    local t = {}
    for i = 1, 50 do t[i] = item("Base.Item" .. i) end
    if mix then
        for i = 1, 5 do t[i] = item("TienCoolers.IceBag") end
        t[6] = item("Base.Cooler")
    end
    return t
end

local function pass(list)
    for i = 1, ITERS do
        for j = 1, #list do
            CF.processItem(list[j], false, 0)
        end
    end
end

local function bench(name, list)
    for _ = 1, WARMUP do pass(list) end
    local times = {}
    for r = 1, RUNS do
        collectgarbage("collect")
        local t0 = os.clock()
        pass(list)
        times[#times + 1] = (os.clock() - t0) * 1000
    end
    table.sort(times)
    io.write(string.format("%s %s median %.4f ms per %d-pass (min %.4f max %.4f)\n",
        name, path or "none", times[math.ceil(#times / 2)], ITERS, times[1], times[#times]))
    local created = 0
    for _, it in ipairs(list) do if it.created then created = created + 1 end end
    io.write(string.format("   ModData created on %d of %d items\n", created, #list))
end

bench("plain", scenario(false))
bench("mixed", scenario(true))
