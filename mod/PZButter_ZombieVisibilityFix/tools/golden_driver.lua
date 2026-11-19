-- golden_driver.lua: the cases. golden.sh runs this after the prelude and the
-- extracted target lines; it prints one tab-separated line per case into the
-- four files under tools/java/test/golden/. The inputs are printed too, so the
-- Java test rebuilds the exact scene from the file alone.

local mathx = math
mathx.randomseed(21)

local W = 12                 -- the grid is 12x12, row-major, cell (x, y) = f[y * 12 + x]
local function g(v) return string.format("%.17g", v) end
local function d(v) return string.format("%d", v) end
local function b(v) return v and "1" or "0" end
local function join(t) return table.concat(t, "\t") end

local out = {}

-- ============================ subtile ============================

local function seedGrid(cells, z)
    tileInfoCache = {}
    for gy = 0, W - 1 do
        for gx = 0, W - 1 do
            local f = cells[gy * W + gx + 1]
            if f >= 0 then
                tileInfoCache[gx * 0x20000000 + gy * 0x40 + z + 0x10000010000020] = f
            end
        end
    end
end

local function subtileCase(x1, y1, x2, y2, z, cells)
    seedGrid(cells, z)
    local r = lineClearSubtile(x1, y1, x2, y2, z)
    local cols = { g(x1), g(y1), g(x2), g(y2), d(z) }
    for i = 1, W * W do cols[#cols + 1] = d(cells[i]) end
    cols[#cols + 1] = r and g(r) or "clear"
    out[#out + 1] = join(cols)
end

local function clearGrid()
    local cells = {}
    for i = 1, W * W do cells[i] = 0 end
    return cells
end

-- the ten fixed cases
do
    local c
    c = clearGrid(); subtileCase(3.4, 5.6, 3.9, 5.2, 0, c)             -- same tile
    c = clearGrid(); c[5 * W + 3 + 1] = 4; subtileCase(3.5, 5.5, 7.5, 5.5, 0, c)  -- start in a solid tile
    c = clearGrid(); subtileCase(1.2, 5.5, 8.7, 5.5, 0, c)             -- purely horizontal
    c = clearGrid(); subtileCase(5.5, 1.2, 5.5, 8.7, 0, c)             -- purely vertical
    c = clearGrid(); subtileCase(1.3, 1.3, 6.3, 6.3, 0, c)             -- exact 45 degrees
    c = clearGrid(); c[8 * W + 8 + 1] = 4; subtileCase(6.5, 8.5, 8.5, 8.5, 0, c)  -- end tile solid, the i ~= 1 rule
    c = clearGrid(); c[6 * W + 3 + 1] = -1; subtileCase(2.5, 6.5, 7.5, 6.5, 0, c)  -- missing tile on the way
    c = clearGrid(); c[2 * W + 5 + 1] = 3; subtileCase(5.5, 2.5, 2.7, 2.5, 0, c)    -- start behind WALL_BOTH, moving west
    c = clearGrid(); c[8 * W + 5 + 1] = 1; subtileCase(5.5, 8.5, 5.5, 3.5, 0, c)    -- north wall of the start tile
    c = clearGrid(); subtileCase(2.2, 2.8, 6.6, 5.4, 0, c)             -- mixed diagonal over clear tiles
end

for i = 1, 2000 do
    local cells = {}
    for j = 1, W * W do
        cells[j] = mathx.random() < 0.1 and -1 or (mathx.random(0, 4))
    end
    subtileCase(0.05 + mathx.random() * 11.9, 0.05 + mathx.random() * 11.9,
        0.05 + mathx.random() * 11.9, 0.05 + mathx.random() * 11.9,
        (i % 11) - 1, cells)
end

local f = assert(io.open(arg and arg[1] or "tools/java/test/golden/subtile.txt", "w"))
f:write(table.concat(out, "\n"), "\n")
f:close()
out = {}

-- ============================ hard ============================

local function hardCase(x1, y1, x2, y2, z, dx, dy, distSq, cells)
    seedGrid(cells, z)
    local r = lineClearHardMode(x1, y1, x2, y2, z, dx, dy, distSq, lineClearSubtile)
    local cols = { g(x1), g(y1), g(x2), g(y2), d(z), g(dx), g(dy), g(distSq) }
    for i = 1, W * W do cols[#cols + 1] = d(cells[i]) end
    cols[#cols + 1] = r and "true" or "false"
    out[#out + 1] = join(cols)
end

do
    local c
    c = clearGrid(); hardCase(3.2, 3.4, 3.35, 3.55, 0, 0.15, 0.15, 0.045, c)   -- short, same tile: false
    c = clearGrid(); c[3 * W + 4 + 1] = 2
    hardCase(3.9, 3.4, 4.1, 3.6, 0, 0.2, 0.2, 0.08, c)                          -- short, crossing a west wall: true
    c = clearGrid(); hardCase(10.9, 10.4, 10.95, 10.6, 0, 0.05, 0.2, 0.0425, c)  -- short, clear
    c = clearGrid(); c[3 * W + 9 + 1] = 4
    hardCase(8.9, 3.4, 9.05, 3.5, 0, 0.15, 0.1, 0.0325, c)                       -- short, end tile solid, i == 1: false
    c = clearGrid(); hardCase(0.05, 0.05, 0.4, 0.3, 0, 0.35, 0.25, 0.185, c)    -- short, corner tile clear
end

for i = 1, 495 do
    local cells = {}
    for j = 1, W * W do
        cells[j] = mathx.random() < 0.1 and -1 or (mathx.random(0, 4))
    end
    local x1, y1 = 0.05 + mathx.random() * 11.9, 0.05 + mathx.random() * 11.9
    local x2, y2 = 0.05 + mathx.random() * 11.9, 0.05 + mathx.random() * 11.9
    local dx, dy = x2 - x1, y2 - y1
    hardCase(x1, y1, x2, y2, (i % 7) - 1, dx, dy, dx * dx + dy * dy, cells)
end

f = assert(io.open(arg and arg[2] or "tools/java/test/golden/hard.txt", "w"))
f:write(table.concat(out, "\n"), "\n")
f:close()
out = {}

-- ============================ stairs ============================

-- kind 0..5 = TN, MN, BN (run along x), TW, MW, BW (run along y); lens 1, 2, 5, 40 plus two 80s for the 32-tile scan cap
local function stairCase(kind, x, y, len)
    GRID = {}
    local halfL = floor((len - 1) / 2)
    local halfR = len - 1 - halfL
    local n = 0
    for i = -halfL, halfR do
        local cx, cy = kind <= 2 and (x + i) or x, kind <= 2 and y or (y + i)
        GRID[cx .. "," .. cy] = kind
        n = n + 1
    end
    local a, b2, c2, d2, e, f2, g2, h = calculateStairBounds(kind, x, y, 0)
    local cols = { d(kind), d(x), d(y), d(n) }
    for i = -halfL, halfR do
        local cx, cy = kind <= 2 and (x + i) or x, kind <= 2 and y or (y + i)
        cols[#cols + 1] = d(cx); cols[#cols + 1] = d(cy); cols[#cols + 1] = d(kind)
    end
    for _, v in ipairs { a, b2, c2, d2, e, f2, g2, h } do cols[#cols + 1] = d(v) end
    out[#out + 1] = join(cols)
end

for kind = 0, 5 do
    stairCase(kind, 100, 200, 1)
    stairCase(kind, 101, 201, 2)
    stairCase(kind, 102, 202, 5)
    stairCase(kind, 103, 203, 40)
end
stairCase(0, 110, 210, 80)
stairCase(3, 111, 211, 80)

f = assert(io.open(arg and arg[3] or "tools/java/test/golden/stairs.txt", "w"))
f:write(table.concat(out, "\n"), "\n")
f:close()
out = {}

-- ============================ cone ============================

local function coneCase(inVehicle, fatigue, fatigueAtMax, drunk, intoxication, panic,
                        luma, inRoom, dayStr, eagle, night, headlightsOn, headlightsCanEmit, worn)
    P.inVehicle = inVehicle
    P.fatigue = fatigue
    P.fatigueAtMax = fatigueAtMax
    P.drunk = drunk
    P.intoxication = intoxication
    P.panic = panic
    P.luma = luma
    P.inRoom = inRoom
    P.dayStr = dayStr
    P.eagle = eagle
    P.night = night
    P.headlightsOn = headlightsOn
    P.headlightCanEmit = headlightsCanEmit
    P.worn = worn
    ply_sqr = P.luma
    local r = calculateCone(P, 0)
    out[#out + 1] = join {
        b(inVehicle), g(fatigue), b(fatigueAtMax), d(drunk), g(intoxication), d(panic),
        g(luma), b(inRoom), g(dayStr), b(eagle), b(night),
        b(headlightsOn and headlightsCanEmit), g(worn), g(r),
    }
end

-- the clamps: 18, 180 on foot before traits, 360
coneCase(false, 0, true, 0, 0, 4, 0, true, 0, false, false, false, false, 1)    -- 18
coneCase(false, 0, false, 0, 0, 0, 2, true, 0, false, false, false, false, 1)   -- 180 on foot before traits
coneCase(true, 0, false, 0, 0, 0, 0, false, 1, false, false, false, false, 2)    -- 360

for i = 1, 1000 do
    coneCase(i % 2 == 0, mathx.random(), mathx.random() < 0.2, mathx.random(0, 4), mathx.random(),
        mathx.random(0, 4), mathx.random(), mathx.random() < 0.5, mathx.random(),
        mathx.random() < 0.2, mathx.random() < 0.2, mathx.random() < 0.5, mathx.random() < 0.5,
        0.5 + mathx.random())
end

f = assert(io.open(arg and arg[4] or "tools/java/test/golden/cone.txt", "w"))
f:write(table.concat(out, "\n"), "\n")
f:close()
