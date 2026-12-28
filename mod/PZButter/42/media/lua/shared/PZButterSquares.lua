-- TODO: Variant rounds (V-021)
-- PZ Butter shared LoadGridsquare prefilter (G3). Other mods register handlers with a mask instead of
-- Events.LoadGridsquare directly. One Java call per square (pzbSquareMask) answers which kinds of thing lie on it, and a
-- handler runs only when its mask shares a bit with the answer. Without the Java global every handler runs for every square.
PZButterSquares = PZButterSquares or {
    MASK_DOOR = 1,
    MASK_WINDOW = 2,
    MASK_VEHICLE = 4,
    MASK_WORLD_ITEMS = 8,
    MASK_SPECIAL = 16,
    MASK_STATIC_MOVERS = 32,
    MASK_CONTAINER = 64,
    MASK_ALL = 127,
    handlers = {},
    registered = false,
}

local S = PZButterSquares

-- true when masks a and b share a bit (no bit library in Kahlua)
local function shares(a, b)
    local v = 1
    while v <= a and v <= b do
        if a % (2 * v) >= v and b % (2 * v) >= v then return true end
        v = v * 2
    end
    return false
end
S.shares = shares

-- answer -> the handlers that run for it, in registration order; built on first sight, dropped by S.add.
-- Kept on S so a Lua reload shares the registered dispatcher's cache.
local run = S.run or {}
S.run = run

local function runFor(m)
    local list = {}
    local hs = S.handlers
    for i = 1, #hs do
        local h = hs[i]
        if h.mask == S.MASK_ALL or shares(h.mask, m) then list[#list + 1] = h end
    end
    run[m] = list
    return list
end

local _pcall = pcall
local _tostring = tostring

local function call(h, square)
    local ok, err = _pcall(h.fn, square)
    if not ok and not h.failed then h.failed = true print("[PZButter] square handler error: " .. _tostring(err)) end
end

-- Safety net (dev): with the file Zomboid/Lua/PZButter_squaresaudit.on, one skipped handler call in 1000 is made
-- anyway and logged when it changed the number of objects on the square.
local audit = false
if getFileReader then
    local ok, marker = pcall(getFileReader, "PZButter_squaresaudit.on", false)
    if ok and marker then
        pcall(function() marker:close() end)
        audit = true
    end
end

local function objectCount(square)
    return square:getObjects():size() + square:getWorldObjects():size()
end

local function auditSkipped(square, ran)
    local hs, r = S.handlers, 1
    for i = 1, #hs do
        local h = hs[i]
        if ran[r] == h then
            r = r + 1
        elseif ZombRand(1000) == 0 then
            local before = objectCount(square)
            call(h, square)
            if objectCount(square) ~= before then
                print("[PZButter] squares audit: a handler with mask " .. h.mask .. " changed a square it would have skipped at "
                    .. square:getX() .. "," .. square:getY() .. "," .. square:getZ())
            end
        end
    end
end

local function dispatch(square, m)
    local list
    if m then list = run[m] or runFor(m) else list = S.handlers end
    for i = 1, #list do call(list[i], square) end
    if audit then auditSkipped(square, list) end
end

local maskFn, chunkFn
local function onSquare(square)
    if not square then return end
    local fn = maskFn or pzbSquareMask
    if fn then
        maskFn = fn
        local m = fn(square)
        if m == 0 and not S.wantAll then return end
        local list = run[m] or runFor(m)
        for i = 1, #list do
            local h = list[i]
            local ok, err = _pcall(h.fn, square)
            if not ok and not h.failed then h.failed = true print("[PZButter] square handler error: " .. _tostring(err)) end
        end
        if audit then auditSkipped(square, list) end
    else
        dispatch(square, nil)
    end
end

-- Key chunkDispatch: one LoadChunk entry per chunk; Java returns the squares some handler wants, with their masks.
-- A handler then sees a square after the whole chunk has loaded, not during the load.
local pairsOut = {}
local function onChunk(chunk)
    if not chunk then return end
    local fn = chunkFn or pzbChunkSquares
    chunkFn = fn
    local n = fn(chunk, S.wantAll and -1 or S.wanted, pairsOut)
    if n == 0 then return end
    local lim = n * 2
    if audit then
        for j = 2, lim, 2 do
            local sq = pairsOut[j - 1]
            if sq then dispatch(sq, pairsOut[j]) end
        end
        return
    end
    for j = 2, lim, 2 do
        local sq = pairsOut[j - 1]
        if sq then
            local m = pairsOut[j]
            local list = run[m] or runFor(m)
            for k = 1, #list do
                local h = list[k]
                local ok, err = _pcall(h.fn, sq)
                if not ok and not h.failed then h.failed = true print("[PZButter] square handler error: " .. _tostring(err)) end
            end
        end
    end
end

-- the bits any handler waits for (no bit library in Kahlua); a handler for every square makes it all of them
S.wanted = S.wanted or 0
local function addWanted(mask)
    if mask == S.MASK_ALL then S.wantAll = true return end
    local w, v = 0, 1
    while v <= 536870912 do
        if S.wanted % (2 * v) >= v or mask % (2 * v) >= v then w = w + v end
        v = v * 2
    end
    S.wanted = w
end

function S.add(mask, fn)
    if type(fn) ~= "function" then return false end
    -- a nil or non-number mask means "every square"
    if type(mask) ~= "number" then mask = S.MASK_ALL end
    S.handlers[#S.handlers + 1] = { mask = mask, fn = fn }
    addWanted(mask)
    if pzbSquareSetWanted then pzbSquareSetWanted(S.wantAll and -1 or S.wanted) end
    for m in pairs(run) do run[m] = nil end
    if not S.registered then
        S.registered = true
        if pzbChunkDispatch and pzbChunkSquares and pzbChunkDispatch() then
            Events.LoadChunk.Add(onChunk)
        else
            Events.LoadGridsquare.Add(onSquare)
        end
    end
    return true
end

-- For mod patches: at game start, take the one load-phase LoadGridsquare handler of fileSuffix and run it only on
-- squares whose answer shares a bit with the mask. mask is a number, or a function called then that returns one
-- (nil: leave the handler alone). The handler is not changed. Prints one on/off line under label.
function S.route(label, fileSuffix, mask)
    Events.OnGameStart.Add(function()
        local function off(why) print("[" .. label .. "] squares off (" .. why .. ")") end
        local C = PZButter and PZButter.Census
        if not (C and pzbSquareMask) then off("needs PZ Butter's handlerCensus and square mask") return end
        local bits = mask
        if type(mask) == "function" then
            local ok, v = pcall(mask)
            bits = ok and v or nil
        end
        if type(bits) ~= "number" or bits <= 0 then off("no mask bit for this handler") return end
        C.finish()
        local fn, why = C.routeByFile("LoadGridsquare", fileSuffix)
        if not fn then off("handler not found: " .. tostring(why)) return end
        S.add(bits, fn)
        print("[" .. label .. "] squares on (mask " .. bits .. ")")
    end)
end
