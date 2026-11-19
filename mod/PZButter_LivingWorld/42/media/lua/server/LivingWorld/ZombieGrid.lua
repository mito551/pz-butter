-- The loaded zombies in a grid of CELL tiles, filled in one pass at most every
-- REFRESH_MS and shared by everyone: going over getZombieList() costs about
-- 1.8 us a zombie, at every decision of every person.

local Body = require("LivingWorld/Body")
local OtherPersons = require("LivingWorld/ModSupport/OtherPersons")
local Clock = require("LivingWorld/Clock")

local ZombieGrid = {}

-- Side of a cell (tiles). Perception asks for 20 tiles around: 5 x 5 cells.
local CELL = 10
-- Longest the grid is used before it is filled again (ms of Clock.ms()).
local REFRESH_MS = 250
-- collect() reaches this much farther than the radius asked (tiles).
local SLACK = 2
-- Cells of places left behind are dropped every this many fills (about a minute).
local PRUNE_EVERY = 240
-- Key of a cell: cx * KEY + cy (the map is far smaller than KEY cells wide).
local KEY = 100000

local floor = math.floor

local cells = {}
local fill = 0
local filledAt = nil
local total = 0
-- Size of the game's list at the last fill (bodies included).
local listSize = -1

local function refill(zombies, size)
    fill = fill + 1
    listSize = size
    local count = 0
    for i = 0, size - 1 do
        local z = zombies:get(i)
        if not Body.isBody(z) and not OtherPersons.is(z) then
            local key = floor(z:getX() / CELL) * KEY + floor(z:getY() / CELL)
            local cell = cells[key]
            if not cell then
                cell = { n = 0, fill = fill }
                cells[key] = cell
            elseif cell.fill ~= fill then
                cell.n, cell.fill = 0, fill
            end
            local n = cell.n + 1
            cell.n = n
            cell[n] = z
            count = count + 1
        end
    end
    total = count
    if fill % PRUNE_EVERY == 0 then
        for key, cell in pairs(cells) do
            if cell.fill ~= fill then cells[key] = nil end
        end
    end
end

function ZombieGrid.collect(x, y, radius, out)
    local now = Clock.ms()
    -- Three Java calls an ask, against one pass over the whole list.
    local zombies = getCell():getZombieList()
    local size = zombies:size()
    -- PZ Butter: LW-2 - the size test is gone: while driving, the list size changes almost every
    -- tick (chunks load and unload), which defeated the 250 ms cache. refill() skips dead and
    -- foreign entries, so a shrunk list only leaves stale entries for <= REFRESH_MS; every
    -- consumer re-reads positions and aliveness live (Driving.inTheWay, Perception.zombiesAround).
    -- (now < filledAt: a clock set back, debug and time tools.)
    if not filledAt or now - filledAt >= REFRESH_MS or now < filledAt then
        filledAt = now
        refill(zombies, size)
    end
    local reach = radius + SLACK
    local n = 0
    local y1, y2 = floor((y - reach) / CELL), floor((y + reach) / CELL)
    for cx = floor((x - reach) / CELL), floor((x + reach) / CELL) do
        local row = cx * KEY
        for cy = y1, y2 do
            local cell = cells[row + cy]
            if cell and cell.fill == fill then
                for i = 1, cell.n do
                    n = n + 1
                    out[n] = cell[i]
                end
            end
        end
    end
    return n
end

function ZombieGrid.state()
    return total, fill, filledAt and Clock.ms() - filledAt
end

return ZombieGrid
