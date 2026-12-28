-- Living Props Revived: with the patch, the mod's own five scripts end up with the same pictures on the same objects as without it, tick
-- by tick, while the player walks, objects come, go and change, and squares load and unload; and they look at far fewer squares.
local LIB = os.getenv("PZ_WORKSHOP") or os.getenv("HOME") .. "/.steam/steam/steamapps/workshop/content/108600"
local MOD = LIB .. "/3863143404/mods/LivingPropsRevived/42/media/lua/client/ViewpointLivingProps"
local PATCH = "mod/PZButter/42/media/lua/shared/PZButter/Mods/LivingPropsRevived/PZB_LPR_Searches.lua"
local FILES = { "", "Appliances", "Clocks", "Contents", "DoorCurtains", "Switches" }

-- sprite names each script looks for, read from the mod
local function names(file, pattern, max)
    local src, out = assert(io.open(MOD .. file .. ".lua")):read("*a"), {}
    for n in src:gmatch(pattern) do if #out < max then out[#out + 1] = n end end
    assert(#out > 0, "no sprite names found in " .. file)
    return out
end
local KINDS = {}
for _, n in ipairs(names("Clocks", '\n    ([%w_]+) = "%a%a"', 12)) do KINDS[#KINDS + 1] = { "IsoObject", n } end
for _, n in ipairs(names("Contents", '%["([%w_&]+)"%]%s*=%s*{', 20)) do KINDS[#KINDS + 1] = { "IsoObject", n, true } end
for _, id in ipairs({ 0, 5, 12, 24, 40 }) do KINDS[#KINDS + 1] = { "IsoStove", "appliances_cooking_01_" .. id, true } end
KINDS[#KINDS + 1] = { "IsoFireplace", "appliances_cooking_01_16", true }
KINDS[#KINDS + 1] = { "IsoBarbecue", "appliances_cooking_01_35", true }
for id = 0, 3 do KINDS[#KINDS + 1] = { "IsoLightSwitch", "lighting_indoor_01_" .. id } end
for _ = 1, 3 do KINDS[#KINDS + 1] = { "IsoDoor", "fixtures_doors_01_0" } end
for i = 1, 12 do KINDS[#KINDS + 1] = { "IsoObject", "walls_01_" .. i } end

local function world(patched)
    local W = { ms = 1000, asked = 0, squares = {}, handlers = {}, prints = {}, objects = {}, java = 0 }
    local function sprite(n) return n and { getName = function() return n end, getProperties = function() return nil end } or nil end
    local sprites = {}
    local function spr(n) if n and not sprites[n] then sprites[n] = sprite(n) end return sprites[n] end
    local function list(t) return { size = function() return #t end, get = function(_, i) return t[i + 1] end } end
    local function key(x, y, z) return x .. "," .. y .. "," .. z end
    function W.square(x, y, z)
        local s = { objs = {}, x = x, y = y, z = z }
        s.getX = function() return x end s.getY = function() return y end s.getZ = function() return z end
        s.getObjects = function() return list(s.objs) end
        s.getSpecialObjects = function()
            local d = {}
            for _, o in ipairs(s.objs) do if o.class ~= "IsoObject" then d[#d + 1] = o end end
            return list(d)
        end
        s.haveElectricity = function() return true end
        s.invalidateRenderChunkLevel = function() end
        s.getRoom = function() return nil end
        W.squares[key(x, y, z)] = s
        return s
    end
    function W.add(s, kind, id)
        local o = { class = kind[1], name = kind[2], id = id, sq = s, box = kind[3], anims = {} }
        o.getSprite = function() return spr(o.name) end
        o.getSquare = function() return o.sq end
        o.getContainer = function() return o.box and { getItems = function() return { size = function() return id % 7 end } end, isExplored = function() return true end } or nil end
        o.getOverlaySprite = function() return spr(o.overlay) end
        o.setOverlaySprite = function(_, n) o.overlay = n ~= "" and n or nil end
        o.setOnOverlay = function() end o.invalidateRenderChunkLevel = function() end
        o.isActivated = function() return id % 2 == 0 end o.Activated = function() return id % 3 == 0 end
        o.isLit = function() return id % 2 == 1 end o.hasGridPower = function() return true end
        o.HasCurtains = function() return true end o.IsOpen = function() return s.x % 2 == 0 end o.isCurtainOpen = function() return false end
        o.getSheetSquare = function() return o.sq end o.isDoor = function() return o.class == "IsoDoor" end
        o.getNorth = function() return true end
        o.getProperties = function() return { has = function(_, k) return o.name == "walls_01_1" and k == "DoorWallN" end } end   -- the wall around a door
        o.getAttachedAnimSprite = function() return nil end o.RemoveAttachedAnims = function() o.anims = {} end
        o.AttachExistingAnim = function(_, s2) o.anims[#o.anims + 1] = s2:getName() end
        o.getObjectIndex = function() if o.sq then for i, p in ipairs(o.sq.objs) do if p == o then return i - 1 end end end return -1 end
        s.objs[#s.objs + 1] = o
        W.objects[id] = o
        return o
    end
    local E = setmetatable({}, { __index = _G })
    local cell = {
        getGridSquare = function(_, x, y, z) W.asked = W.asked + 1 return W.squares[key(x, y, z)] end,
        addLamppost = function() return { getX = function() return 0 end } end, removeLamppost = function() end,
    }
    W.px, W.py = 0, 0
    local player = {
        getSquare = function() return W.squares[key(W.px, W.py, 0)] end, getX = function() return W.px + 0.5 end,
        getY = function() return W.py + 0.5 end, getZ = function() return 0 end,
    }
    E._G = E
    E.getCell = function() return cell end
    E.getPlayer = function() return player end
    E.getTimestampMs = function() return W.ms end
    E.getFileReader = function() return nil end
    E.getSprite = spr
    E.instanceof = function(o, c) return type(o) == "table" and o.class == c end
    E.isClient = function() return false end
    E.print = function(s) W.prints[#W.prints + 1] = tostring(s) end
    E.IsoFlagType = setmetatable({}, { __index = function(_, k) return k end })
    E.GameTime = { getInstance = function() return { getTimeOfDay = function() return (W.ms / 60000) % 24 end } end }
    E.getContainerOverlays = function() return { hasOverlays = function() return false end, updateContainerOverlaySprite = function() end } end
    E.ViewpointLivingProps = { View = { active = function() return true end, sees = function() return true end, preload = function() return true end } }
    E.Events = setmetatable({}, { __index = function(t, n)
        W.handlers[n] = W.handlers[n] or {}
        local e = { Add = function(f) table.insert(W.handlers[n], f) end }
        rawset(t, n, e)
        return e
    end })
    E.PZButter = { smooth = { livingpropsrevived = patched } }
    -- the same rule as SeenSquares.java, in plain Lua
    local mem, pending = {}, {}
    E.pzbNearFresh = function(name, x0, y0, n, z, out)
        W.java = W.java + 1
        mem[name] = mem[name] or {}
        for _, floor in pairs(mem[name]) do for k in pairs(floor) do
            local x, y = k:match("^(-?%d+),(-?%d+)")
            x, y = x - x0, y - y0
            if x < 0 or y < 0 or x >= n or y >= n then floor[k] = nil end
        end end
        local m = mem[name][z] or {}
        local kept, count = {}, 0
        for i = 0, n - 1 do for j = 0, n - 1 do
            local k = key(x0 + i, y0 + j, z)
            local s = W.squares[k]
            if s and #s.objs > 0 then
                local sig = {}
                for _, o in ipairs(s.objs) do sig[#sig + 1] = o.id .. o.name .. tostring(o.box) end
                sig = table.concat(sig, "|")
                local old = m[k]
                kept[k] = old
                if not (old and old.sig == sig and W.ms - old.at < 10000) then
                    pending[name .. k] = sig
                    out[i * n + j + 1] = s
                    count = count + 1
                end
            end
        end end
        mem[name][z] = kept
        return count
    end
    E.pzbNearSeen = function(name, x, y, z)
        local k = key(x, y, z)
        mem[name][z][k] = { sig = pending[name .. k], at = W.ms }
    end
    local function load(path) local f = assert(loadfile(path)) setfenv(f, E) f() end
    load(PATCH)
    for _, f in ipairs(FILES) do load(MOD .. f .. ".lua") end
    W.E = E
    function W.fire(n, ...) for _, f in ipairs(W.handlers[n] or {}) do f(...) end end
    return W
end

local seed = 7
local function rnd(n) seed = (seed * 1103515245 + 12345) % 2147483648 return math.floor(seed / 65536) % n end

local a, b = world(false), world(true)
local both = { a, b }
local id, R = 0, 20
local function fill(x, y, z)
    if a.squares[x .. "," .. y .. "," .. z] then return end
    for _, w in ipairs(both) do w.square(x, y, z) end
    for _ = 1, rnd(4) do
        id = id + 1
        local kind = KINDS[rnd(3) == 0 and rnd(#KINDS) + 1 or #KINDS - rnd(15)]
        for _, w in ipairs(both) do w.add(w.squares[x .. "," .. y .. "," .. z], kind, id) end
    end
end
local function around(px, py) for x = px - R, px + R do for y = py - R, py + R do for z = 0, 1 do fill(x, y, z) end end end end
around(0, 0)
for _, w in ipairs(both) do w.fire("OnGameStart") end
-- five searches up to version 1.2.0, two since (the player's floor, the other floors)
assert(table.concat(b.prints, "\n"):find("searches on %([25]%)"), "every search wrapped: " .. table.concat(b.prints, "\n"))

local function look(w)
    local out = {}
    for i, o in pairs(w.objects) do out[i] = tostring(o.overlay) .. "/" .. table.concat(o.anims, "+") end
    return out
end
local shown = {}
for tick = 1, 2400 do
    for _, w in ipairs(both) do w.ms = w.ms + 33 end
    if tick % 40 == 0 and tick % 800 < 500 then        -- walk, then stand for a while
        local dx, dy = rnd(3) - 1, rnd(3) - 1
        for _, w in ipairs(both) do w.px, w.py = w.px + dx, w.py + dy end
        around(a.px, a.py)
    end
    if tick % 700 == 350 or tick % 700 == 400 then      -- run off and come back before that floor is searched again
        for _, w in ipairs(both) do w.px = w.px + (tick % 700 == 350 and 17 or -17) end
        around(a.px, a.py)
    end
    if tick % 15 == 0 then                              -- an object comes, goes, or gets another sprite
        local x, y = a.px + rnd(25) - 12, a.py + rnd(25) - 12
        local k, what, kind = x .. "," .. y .. ",0", rnd(3), KINDS[rnd(#KINDS) + 1]
        id = id + 1
        for _, w in ipairs(both) do
            local s = w.squares[k]
            if what == 0 then w.add(s, kind, id)
            elseif what == 1 and #s.objs > 0 then table.remove(s.objs, 1).sq = nil
            elseif #s.objs > 0 and s.objs[1].class == "IsoObject" and kind[1] == "IsoObject" then s.objs[1].name, s.objs[1].box = kind[2], kind[3] end
        end
    end
    for _, w in ipairs(both) do w.fire("OnTick") end
    if tick % 10 == 0 then
        local p, q = look(a), look(b)
        for i, v in pairs(p) do
            if q[i] ~= v then
                error("tick " .. tick .. ", object " .. i .. " (" .. a.objects[i].name .. "): " .. v .. " without the patch, " .. tostring(q[i]) .. " with it")
            end
            local o = a.objects[i]
            if v ~= "nil/" then shown[o.class .. (o.box and "+box" or "") .. (v:find("^lp_dcurt") and " curtain" or "")] = true end
        end
    end
end
for _, want in ipairs({ "IsoObject", "IsoObject+box", "IsoStove+box", "IsoLightSwitch", "IsoObject curtain" }) do assert(shown[want], "the made-up world never showed a picture on " .. want) end
assert(b.asked * 4 < a.asked, "squares asked: " .. a.asked .. " without, " .. b.asked .. " with")
assert(b.E.getCell() ~= nil and b.E.getCell().addLamppost, "the real cell is back")

-- a search that asks the cell for something else runs unchanged from then on
do
    local w = world(true)
    w.square(0, 0, 0)
    local runs = 0
    local f = w.E.ViewpointLivingPropsPerf.fn("New.scanNear", function() runs = runs + 1 w.E.getCell():addLamppost() end)
    f() f()
    assert(runs == 3, "failed once behind the stand-in, then twice for real: " .. runs)
    assert(w.prints[#w.prints]:find("New.scanNear runs unchanged"), w.prints[#w.prints])
end
print("livingprops_searches_test ok: squares asked " .. a.asked .. " without the patch, " .. b.asked .. " with it")
