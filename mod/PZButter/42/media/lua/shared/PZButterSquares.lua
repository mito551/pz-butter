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
local BITS = { 1, 2, 4, 8, 16, 32, 64 }

-- true when masks a and b share a bit (no bit library in Kahlua)
local function shares(a, b)
    for i = 1, #BITS do
        local v = BITS[i]
        if a % (2 * v) >= v and b % (2 * v) >= v then return true end
    end
    return false
end
S.shares = shares

local function onSquare(square)
    if not square then return end
    local m = S.MASK_ALL
    if pzbSquareMask then m = pzbSquareMask(square) end
    local hs = S.handlers
    for i = 1, #hs do
        local h = hs[i]
        if h.mask == S.MASK_ALL or shares(h.mask, m) then
            local ok, err = pcall(h.fn, square)
            if not ok and not h.failed then h.failed = true print("[PZButter] square handler error: " .. tostring(err)) end
        end
    end
end

function S.add(mask, fn)
    if type(fn) ~= "function" then return false end
    -- a nil or non-number mask means "every square"
    if type(mask) ~= "number" then mask = S.MASK_ALL end
    S.handlers[#S.handlers + 1] = { mask = mask, fn = fn }
    if not S.registered then
        S.registered = true
        Events.LoadGridsquare.Add(onSquare)
    end
    return true
end
