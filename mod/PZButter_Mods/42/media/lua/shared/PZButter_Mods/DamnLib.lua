if not (PZButter and PZButter.smooth and PZButter.smooth.damnlib) then return end
-- Butter Smooth Mods: DamnLib module. damnlib checks every loaded square against its spawn locations; this keeps an
-- index of the locations and answers a square with none at once. Installs at OnGameStart / OnServerStarted because
-- damnlib's DAMN_Spawns.lua lives in server/, which loads after OnGameBoot (client) and after the shared files.
if _G.PZButterDamnLib then return end   -- a second copy of this file in the same Lua env must not install twice
local Damn = {}
_G.PZButterDamnLib = Damn

local original
local originalAdd
local byLocation
local index
local dirty = true

-- idx[x][y] = true, from the mod's x_y keys. nil when a key is not x_y.
function Damn.index(by)
    local out = {}
    for key in pairs(by or {}) do
        local x, y = string.match(key, "^(-?%d+)_(-?%d+)$")
        if not x then return nil end
        x, y = tonumber(x), tonumber(y)
        out[x] = out[x] or {}
        out[x][y] = true
    end
    return out
end

function Damn.check(self, square)
    if dirty then
        index = Damn.index(byLocation)
        dirty = false
    end
    if index then
        -- most squares share no x with any location, so they cost one engine call
        local row = index[square:getX()]
        if not (row and row[square:getY()]) then return true end
    end
    return original(self, square)
end

function Damn.add(self, ...)
    local result = { originalAdd(self, ...) }
    dirty = true
    Damn.feed()
    return unpack(result)
end

-- KP-5 Tier B: keep Java's copy of the spawn index current and (re)bind damnlib's square handler.
-- Prints only when the outcome changes, so repeated installs stay quiet.
local lastSkipLine
function Damn.feed()
    if not PZButter.damnAdd then return end
    local spawns = DAMN and DAMN.Spawns
    if not spawns or spawns.checkSquare ~= Damn.check then
        PZButter.damnClear()   -- the skip is safe only around our own check
        return
    end
    PZButter.damnClear()
    for key in pairs(byLocation or {}) do
        local x, y = string.match(key, "^(-?%d+)_(-?%d+)$")
        if not x then return end   -- the index stays empty and unbound
        PZButter.damnAdd(tonumber(x), tonumber(y))
    end
    local ok, why = PZButter.damnBind()
    local line = ok and "[PZButter_DamnLib] native square skip on"
        or "[PZButter_DamnLib] native square skip off (" .. tostring(why) .. ")"
    if line ~= lastSkipLine then print(line) lastSkipLine = line end
end

-- Returns true when both functions are ours afterwards, false and untouched otherwise. A function that is already our
-- wrapper is left alone; one damnlib redefined since (its file ran again) is wrapped again around the new definition.
function Damn.install()
    local spawns = DAMN and DAMN.Spawns
    if not (spawns and type(spawns.checkSquare) == "function"
            and type(spawns.addInternal) == "function") then
        print("[PZButter_DamnLib] off (no damnlib)")
        return false
    end
    local wrapped = false
    if spawns.checkSquare ~= Damn.check then
        local file = PZButter.Fix.origin(spawns.checkSquare)
        -- never wrap another mod's wrapper of checkSquare: it may already call Damn.check (endless recursion)
        if not (file and file:match("/damn_spawns%.lua$")) then
            print("[PZButter_DamnLib] off (not DAMN_Spawns.lua)")
            return false
        end
        local built = Damn.index(spawns.byLocation)
        if not built then
            print("[PZButter_DamnLib] off (key is not x_y)")
            return false
        end
        original, byLocation = spawns.checkSquare, spawns.byLocation
        index, dirty = built, false
        spawns.checkSquare = Damn.check
        wrapped = true
    end
    if spawns.addInternal ~= Damn.add then
        originalAdd = spawns.addInternal
        spawns.addInternal = Damn.add
        wrapped = true
    end
    if wrapped then
        local n = 0
        for _ in pairs(spawns.byLocation or {}) do n = n + 1 end   -- x_y keys: # would read 0
        print("[PZButter_DamnLib] on, " .. n .. " locations")
    end
    Damn.feed()
    return true
end

Events.OnGameBoot.Add(Damn.install)
if Events.OnGameStart then Events.OnGameStart.Add(Damn.install) end
if Events.OnServerStarted then Events.OnServerStarted.Add(Damn.install) end
