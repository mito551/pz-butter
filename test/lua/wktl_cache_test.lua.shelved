-- modopt-24 1.6: same items written with the cache as by the target's own function; a changed key scans again.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
local TARGET = (os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600"))
    .. "/3784348098/mods/WhoseKeyIsThisLightKeys/42/media/lua/shared/WKTL_Weight.lua"
if not io.open(TARGET) then print("wktl_cache_test skipped (target not installed)") return end
local say = print

local files, asked, written = {}, 0, {}
function getFileReader(name)
    local text = files[name]
    if not text then return nil end
    local next_ = text:gmatch("([^\n]*)\n")
    return { readLine = function() return next_() end, close = function() end }
end
function getFileWriter(name)
    local parts = {}
    return { write = function(_, s) parts[#parts + 1] = s end, close = function() files[name] = table.concat(parts) end }
end
local function item(name, kind)
    return {
        getFullName = function() return name end,
        getItemType = function() asked = asked + 1 return { toString = function() return kind end } end,
        DoParam = function(_, line) written[#written + 1] = name .. " " .. line end,
    }
end
local items = { item("Base.Key1", "base:key"), item("Base.Axe", "base:weapon"), item("Base.KeyRing", "base:container"),
    item("Base.Wallet_Brown", "base:container"), item("Mod.DoorKey", "Key"), item("Base.Nail", "base:normal") }
function getAllItems() return { size = function() return #items end, get = function(_, i) return items[i + 1] end } end
function getScriptManager()
    return { getItem = function(_, n) for _, it in ipairs(items) do if it.getFullName() == n then return it end end end }
end
local version = "42.22"
function getCore() return { getVersionNumber = function() return version end } end
function getActivatedMods() return { size = function() return 1 end, get = function() return "WhoseKeyIsThisLightKeys" end,
    contains = function(_, id) return id == "WhoseKeyIsThisLightKeys" end } end
require = function() end
Events = nil
dofile(TARGET)
local stock = WKTL.apply
local values = { key = 0, ring = 0.5, wallet = 0.1 }
assert(stock(values) == 4)
local want = table.concat(written, "\n")
local stockList = getAllItems

print = function() end
dofile(root .. "/mod/PZButter_WhoseKeyIsThis/42/media/lua/shared/PZB_WKTL_Cache.lua")
print = say
local function run(v)
    written, asked = {}, 0
    local done = WKTL.apply(v or values)
    assert(getAllItems == stockList, "getAllItems restored")
    return done, table.concat(written, "\n"), asked
end
local done, got = run()
assert(done == 4 and got == want, "first run: " .. got)
done, got, asked = run()
assert(done == 4 and got == want and asked <= 2, "cached run asks only the remembered items: " .. asked)
version = "42.23"
done, got, asked = run()
assert(done == 4 and got == want and asked == 4, "new game version scans again: " .. asked)
done = run({ key = 0 })
assert(done == 2, "another set of kinds scans again")
run()
items[#items] = nil   -- item count changes
done, got, asked = run()
assert(done == 4 and asked == 3, "changed item count scans again: " .. asked)
files["PZButter_WhoseKeyIsThisLightKeys.txt"] = files["PZButter_WhoseKeyIsThisLightKeys.txt"]:gsub("end\n$", "")
done, got, asked = run()
assert(done == 4 and asked == 3, "a cut-off file is not trusted")
assert(WKTL.apply(nil) == -1)
say("wktl_cache_test ok")
