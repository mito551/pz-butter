-- CD-13: detectChunk gives the same result with the Java cdChunkDefs query as with the Lua square walk.
local src = assert(io.open("42/media/lua/server/CompanionDogs_Spawn.lua")):read("a")
local body = assert(src:match("\n(local function detectChunk%(chunk%).-\nend\n)"))
local calls = 0
local function def(x) return { getX = function() return x end, getY = function() return 1 end,
    getX2 = function() return 2 end, getY2 = function() return 3 end } end
local A, B = def(10), def(20)
local at = { ["0,0"] = false, ["1,0"] = A, ["2,0"] = A, ["3,4"] = B }
local chunk = { getGridSquare = function(_, lx, ly)
    calls = calls + 1
    local d = at[lx .. "," .. ly]
    if d == nil then return nil end
    return { getBuilding = function() return d and { getDef = function() return d end } or nil end }
end }
local env = setmetatable({ classifyPeek = function(k) if k == "10,1,2,3" then return { "police" } end return nil end }, { __index = _G })
local function load_(native)
    env.cdChunkDefs = native
    return assert(load(body .. "return detectChunk", "d", "t", env))()
end
local function show(buckets, pending, any, live)
    local out = {}
    for c, set in pairs(buckets) do for k in pairs(set) do out[#out + 1] = c .. ":" .. k end end
    for k in pairs(pending or {}) do out[#out + 1] = "pending:" .. k end
    table.sort(out)
    return table.concat(out, " ") .. " " .. tostring(any) .. " " .. live
end
local walk = show(load_(nil)(chunk))
calls = 0
local native = show(load_(function() return { 4, A, B } end)(chunk))
assert(calls == 0, "native path still walks squares in Lua")
assert(walk == native, walk .. " ~= " .. native)
print("chunkdefs_harness ok")
