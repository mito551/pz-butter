-- Viewpoint Wind Sway: options to the Java side, and the wind sound.
--
-- PZ Butter perf patch (VWS_Perf), built from upstream ViewpointWindSway 1.3.1, with:
--  - scanOpenings skipped while its answer is discarded (option off or player not indoor)
--  - a fresh leaf-scan cycle only starts when the player's square, the loaded-chunk count
--    (via WSPerf.jar) or the 30 s sentinel changed (upstream rescans every 3 s standing still)
--  - the tree scans read a per-chunk tree cache in WSPerf.jar (WS_Trees_rect) when that is
--    loaded, with the upstream per-square loops as fallback
do local m = getModInfoByID and getModInfoByID("ViewpointWindSway"); local v = m and m:getModVersion()
   if v and v ~= "1.3.1" then print("[VWS_Perf] WARNING: ViewpointWindSway is " .. tostring(v) .. ", this override was built from 1.3.1; disable VWS_Perf until it is rebuilt") end end
--
-- The sway itself is drawn by the Java bridge (WindSway), which reads the
-- game's wind every frame. This file hands it the options and mixes the wind
-- sound from the same strength and gusts, through WindSound's own emitters:
--   breeze  - 2D, outside, from a light wind up (three takes, crossfaded)
--   howl    - 2D, outside, medium and high (three takes, crossfaded)
--   leaves  - 2D, outside, a quiet bed louder among trees
--   indoor  - 2D, inside a building, high wind only: the storm through walls (two takes)
--   trees   - 3D, a few trees near you rustle from where they stand
-- It also tells LeafFall which trees near you can drop leaves.
-- Outside sounds fade out as you go in; an open door or broken window nearby
-- lets some of them back in.

ViewpointWindSway = ViewpointWindSway or {}

-- Each bed has takes the mixer crossfades between, two emitter slots apiece,
-- so a long blow never sounds like one loop.
local BEDS = {
    { key = "breeze", slots = { 0, 1 }, takes = { "VWS_Breeze", "VWS_BreezeB", "VWS_BreezeC" } },
    { key = "howl", slots = { 2, 3 }, takes = { "VWS_Howl", "VWS_HowlB", "VWS_HowlC" },
      shrill = { VWS_HowlC = true } },  -- left out by the "Remove high-pitched noises" option
    { key = "leaves", slots = { 4 }, takes = { "VWS_Leaves" } },
    { key = "indoor", slots = { 5, 6 }, takes = { "VWS_Indoor", "VWS_IndoorB" } },
}
local TAKE_MIN, TAKE_MAX = 25, 55  -- seconds a take plays before the next fades in
local CROSSFADE = 8                -- seconds
local MIX_EVERY_MS = 50          -- ms between sound mixes (C-370); 30 was every tick at 30 updates a second
local OPTIONS_EVERY = 500          -- ms between option reads
local TREE_SOUNDS = { "VWS_TreeA", "VWS_TreeB" }
local FADE_SECONDS = 0.4      -- volume glide, also the step from outside to inside
local OPENING_RANGE = 4       -- tiles searched for open doors and windows
local BED_TREE_RANGE = 6      -- tiles counted for the leaves bed
local TREE_RANGE = 14         -- tiles searched for rustling trees
local LEAF_RANGE = 36         -- tiles searched for trees that drop leaves
local LEAF_ROWS_PER_TICK = 6  -- the leaf scan is spread over ticks: about 13 of them
local LEAF_RESCAN_MS = 3000   -- a fresh leaf scan this long after the last finished
local LEAF_COVER_RANGE = 56   -- squares mapped as indoors or open air (LeafFall.COVER_RANGE)
local LEAF_COVER_ROWS = 9     -- rows of that map per tick, finishing with the tree scan
-- Trees that keep their needles or leaves all year (as Viewpoint's own list).
local EVERGREENS = { "e_americanholly", "e_canadianhemlock", "e_virginiapine" }
local TREE_APART = 5          -- tiles between two rustling trees

local state = {
    volume = {},
    beds = {},
    nextOptions = 0,
    outdoor = 1,
    leak = 0,
    trees = 0.5,
    slots = {},
    lastMs = nil,
    nextOpenings = 0,
    nextTrees = 0,
    warned = false,
    startedMs = nil,
}

local function bridge()
    return WindSway
end

local function sound()
    return WindSound
end

local function leafFall()
    return LeafFall
end

local function opt(id, fallback)
    return ViewpointWindSway.option(id, fallback)
end

local function clamp(x, a, b)
    if x < a then return a elseif x > b then return b end
    return x
end

local function smoothstep(a, b, x)
    local t = clamp((x - a) / (b - a), 0, 1)
    return t * t * (3 - 2 * t)
end

-- ------------------------------------------------------------ options -> Java

local options = {}

--- Options are read twice a second, not every tick, and handed to Java then.
local function pushOptions(b, now)
    if now < state.nextOptions then return end
    state.nextOptions = now + OPTIONS_EVERY
    options.sound = opt("sound", true)
    options.volume = opt("volume", 15) / 100
    options.noShrill = opt("noShrill", false)
    options.openings = opt("openings", true)
    options.leaves = opt("leaves", true)
    options.show = opt("show", false)
    options.fall = opt("fallingLeaves", true)
    local fall = leafFall()
    if fall then fall.setOptions(options.fall, opt("fallAmount", 100) / 100) end
    local function on(id) return opt(id, true) and 1 or 0 end
    b.setEnabled(opt("sway", true))
    b.setScales(opt("swayMultiplier", 1), on("grass"), on("bushes"), on("trees"), on("far"))
    b.setTrees3d(opt("trees3d", true))
    b.setRainFollows(opt("rain", true))
    b.setShadowsFollow(opt("shadows", true))
    b.setThresholds(opt("calmKph", 3), opt("lowKph", 20), opt("highKph", 45))
end

-- ------------------------------------------------------------ surroundings

local function isOpening(obj)
    if instanceof(obj, "IsoDoor") then return obj:IsOpen() end
    if instanceof(obj, "IsoWindow") then
        return obj:IsOpen() or obj:isSmashed() or obj:isDestroyed()
    end
    return false
end

--- 0..0.25: how much outside sound reaches an indoor player through openings.
local function scanOpenings(p)
    local cell = getCell()
    local px, py, pz = math.floor(p:getX()), math.floor(p:getY()), math.floor(p:getZ())
    local best = 0
    for dx = -OPENING_RANGE, OPENING_RANGE do
        for dy = -OPENING_RANGE, OPENING_RANGE do
            local sq = cell:getGridSquare(px + dx, py + dy, pz)
            if sq then
                local objects = sq:getObjects()
                for i = 0, objects:size() - 1 do
                    if isOpening(objects:get(i)) then
                        local d = math.sqrt(dx * dx + dy * dy)
                        best = math.max(best, 0.25 * (1 - d / (OPENING_RANGE + 1)))
                    end
                end
            end
        end
    end
    return best
end

local function isEvergreen(tree)
    local sprite = tree:getSprite()
    local name = sprite and sprite:getName()
    if not name then return false end
    for _, e in ipairs(EVERGREENS) do
        if string.sub(name, 1, #e) == e then return true end
    end
    return false
end

--- Trees near the player: the leaves bed's level (0.25..1) and up to
--- WindSound.TREES trees to rustle, nearest first and spread apart.
local treeBuf = {}
local function scanTrees(p)
    local cell = getCell()
    local px, py = math.floor(p:getX()), math.floor(p:getY())
    local near, found = 0, {}
    local tr2, btr2 = TREE_RANGE * TREE_RANGE, BED_TREE_RANGE * BED_TREE_RANGE
    -- PZ Butter: flat numeric table from WSPerf.jar when loaded (zero StringBuilder / gmatch regex).
    local nTbl = WS_Trees_rectTbl and WS_Trees_rectTbl(cell, px - TREE_RANGE, py - TREE_RANGE, px + TREE_RANGE, py + TREE_RANGE, treeBuf)
    if nTbl and nTbl >= 0 then
        for i = 1, nTbl, 4 do
            local x, y = treeBuf[i], treeBuf[i + 1]
            local dx, dy = x - px, y - py
            local d2 = dx * dx + dy * dy
            if d2 <= tr2 then
                if d2 <= btr2 then near = near + 1 end
                found[#found + 1] = { x = x, y = y, d2 = d2 }
            end
        end
    else
        local rect = WS_Trees_rect and WS_Trees_rect(cell, px - TREE_RANGE, py - TREE_RANGE, px + TREE_RANGE, py + TREE_RANGE)
        if rect then
            for xs, ys in string.gmatch(rect, "(-?%d+),(-?%d+),(%d+),(%d+)") do
                local dx, dy = xs - px, ys - py
                local d2 = dx * dx + dy * dy
                if d2 <= tr2 then
                    if d2 <= btr2 then near = near + 1 end
                    found[#found + 1] = { x = xs + 0, y = ys + 0, d2 = d2 }
                end
            end
        else
            for dx = -TREE_RANGE, TREE_RANGE do
                for dy = -TREE_RANGE, TREE_RANGE do
                    local d2 = dx * dx + dy * dy
                    if d2 <= tr2 then
                        local sq = cell:getGridSquare(px + dx, py + dy, 0)
                        if sq and sq:HasTree() then
                            if d2 <= btr2 then near = near + 1 end
                            found[#found + 1] = { x = px + dx, y = py + dy, d2 = d2 }
                        end
                    end
                end
            end
        end
    end
    table.sort(found, function(a, b) return a.d2 < b.d2 end)
    local chosen = {}
    for _, t in ipairs(found) do
        local apart = true
        for _, c in ipairs(chosen) do
            local ax, ay = t.x - c.x, t.y - c.y
            if ax * ax + ay * ay < TREE_APART * TREE_APART then apart = false break end
        end
        if apart then
            chosen[#chosen + 1] = t
            if #chosen >= 4 then break end
        end
    end
    return 0.25 + 0.75 * math.min(1, near / 25), chosen
end

--- The leaf-dropping trees within LEAF_RANGE, handed to LeafFall. The disc is
--- scanned a few rows per tick so the wide range never costs a hitch; a new
--- scan starts LEAF_RESCAN_MS after the last one finished.
local leafScan = { row = nil, cx = 0, cy = 0, nextAt = 0 }

-- PZ Butter: a fresh leaf-scan cycle only when the surroundings changed -- the player's
-- square, the loaded-chunk count from WSPerf.jar, or the 30 s sentinel (picks up chopped
-- trees and unloaded-area changes even while nothing else moved).
local leafGate = { x = nil, y = nil, z = nil, chunks = nil, forcedAt = 0 }
local _getTimestampMs = getTimestampMs
local _getSpecificPlayer = getSpecificPlayer
local _getCell = getCell
local _floor = math.floor
local _pcall = pcall
local function chunkStamp()
    local f = WS_Trees_chunkCount
    if not f then return nil end
    local ok, n = _pcall(f, _getCell())
    return ok and n or nil
end

local function leafScanStep(p, fall, now)
    local s = leafScan
    if not s.row then
        if now < s.nextAt then return end
        local px, py, pz = _floor(p:getX()), _floor(p:getY()), _floor(p:getZ())
        local stamp = chunkStamp()
        local moved = px ~= leafGate.x or py ~= leafGate.y or pz ~= leafGate.z
        local changed = stamp ~= nil and stamp ~= leafGate.chunks
        if not moved and not changed and now < leafGate.forcedAt then
            -- Re-check surroundings at 4 Hz while standing still instead of hammering chunkCount at 60 Hz for 27 s.
            s.nextAt = now + 250
            return
        end
        leafGate.x, leafGate.y, leafGate.z = px, py, pz
        leafGate.chunks = stamp
        leafGate.forcedAt = now + 30000
        s.row = -LEAF_RANGE
        s.cx, s.cy = px, py
        fall.beginTrees()
        fall.beginCover(s.cx, s.cy)
        s.coverRow = -LEAF_COVER_RANGE
    end
    -- buildings around you, so leaves stay out of them: a wider disc, the same ticks
    local coverLast = s.coverRow + LEAF_COVER_ROWS - 1
    fall.coverRows(s.coverRow, coverLast)
    s.coverRow = coverLast + 1
    local cell = getCell()
    local r2 = LEAF_RANGE * LEAF_RANGE
    local last = math.min(s.row + LEAF_ROWS_PER_TICK - 1, LEAF_RANGE)
    -- PZ Butter: trees from WSPerf.jar's per-chunk cache when loaded; the disc cut and the
    -- evergreen filter stay here (the cache answers the full row strip, the disc is narrower).
    local nTbl = WS_Trees_rectTbl and WS_Trees_rectTbl(cell, s.cx - LEAF_RANGE, s.cy + s.row, s.cx + LEAF_RANGE, s.cy + last, treeBuf)
    if nTbl and nTbl >= 0 then
        local cx, cy = s.cx, s.cy
        for i = 1, nTbl, 4 do
            if treeBuf[i + 3] == 0 then
                local x, y = treeBuf[i], treeBuf[i + 1]
                local dx, dy = x - cx, y - cy
                if dx * dx + dy * dy <= r2 then fall.addTree(x, y, 0, treeBuf[i + 2]) end
            end
        end
    else
        local rect = WS_Trees_rect and WS_Trees_rect(cell, s.cx - LEAF_RANGE, s.cy + s.row, s.cx + LEAF_RANGE, s.cy + last)
        if rect then
            for xs, ys, size, ev in string.gmatch(rect, "(-?%d+),(-?%d+),(%d+),(%d+)") do
                local x, y, ever = xs + 0, ys + 0, ev + 0
                if ever == 0 then
                    local dx, dy = x - s.cx, y - s.cy
                    if dx * dx + dy * dy <= r2 then fall.addTree(x, y, 0, size + 0) end
                end
            end
        else
            for dy = s.row, last do
                local span = math.floor(math.sqrt(r2 - dy * dy))
                for dx = -span, span do
                    local sq = cell:getGridSquare(s.cx + dx, s.cy + dy, 0)
                    if sq and sq:HasTree() then
                        local tree = sq:getTree()
                        if tree and not isEvergreen(tree) then
                            fall.addTree(s.cx + dx, s.cy + dy, 0, tree:getSize())
                        end
                    end
                end
            end
        end
    end
    s.row = last + 1
    if s.row > LEAF_RANGE then
        if s.coverRow <= LEAF_COVER_RANGE then fall.coverRows(s.coverRow, LEAF_COVER_RANGE) end
        fall.endCover()
        fall.endTrees()
        s.row = nil
        s.nextAt = now + LEAF_RESCAN_MS
    end
end

--- Keeps a slot on a tree that is still chosen; frees the rest to move.
local function assignTrees(chosen)
    local slots = state.slots
    local free = {}
    for i = 1, 4 do
        slots[i] = slots[i] or { volume = 0 }
        local s = slots[i]
        local kept = false
        if s.x then
            for k, c in ipairs(chosen) do
                if c.x == s.x and c.y == s.y then
                    table.remove(chosen, k)
                    kept = true
                    break
                end
            end
        end
        if not kept then free[#free + 1] = s end
        s.wanted = kept
    end
    for _, s in ipairs(free) do
        local c = table.remove(chosen, 1)
        if c then
            s.nextX, s.nextY = c.x, c.y
            s.wanted = true
        else
            s.nextX, s.nextY = nil, nil
        end
    end
end

-- ------------------------------------------------------------ sound

-- PZ Butter C-370: WindSound stops a layer at SILENT or below, so telling it again only costs the call into Java.
local SILENT = 0.002
local quietLayer, quietTree = {}, {}

local function setLayer(w, slot, take, volume)
    local quiet = volume <= SILENT
    if quiet and quietLayer[slot] then return end
    quietLayer[slot] = quiet
    w.setLayer(slot, take, volume)
end

local function stopAll()
    local w = sound()
    if w then w.stopAll() end
    quietLayer, quietTree = {}, {}
    state.volume = {}
    state.beds = {}
    for _, s in ipairs(state.slots) do s.volume = 0 end
end

local function allowed(bed, i)
    return not (options.noShrill and bed.shrill and bed.shrill[bed.takes[i]])
end

--- A random allowed take of the bed other than `avoid`, or nil if there is none.
local function pickTake(bed, avoid)
    local choices = {}
    for i = 1, #bed.takes do
        if i ~= avoid and allowed(bed, i) then choices[#choices + 1] = i end
    end
    if #choices == 0 then return nil end
    return choices[ZombRand(#choices) + 1]
end

--- Plays a bed at `volume`, moving between its takes with a slow crossfade.
local function mixBed(bed, volume, w, dt, now)
    local st = state.beds[bed.key]
    if not st then
        st = { cur = pickTake(bed) or 1, slot = 1, fade = 0, nextAt = now + 1000 * ZombRand(TAKE_MIN, TAKE_MAX) }
        state.beds[bed.key] = st
    end
    if #bed.slots == 1 or #bed.takes == 1 then
        setLayer(w, bed.slots[1], bed.takes[1], volume)
        return
    end
    -- A take just ruled out by an option fades out at once.
    if not st.next and (now >= st.nextAt or not allowed(bed, st.cur)) then
        st.next = pickTake(bed, st.cur)
        if st.next then
            st.fade = volume < 0.01 and 1 or 0   -- silent: just switch
        else
            st.nextAt = now + 1000 * ZombRand(TAKE_MIN, TAKE_MAX)
        end
    end
    if st.next then
        st.fade = math.min(1, st.fade + dt / CROSSFADE)
        if st.fade >= 1 then
            setLayer(w, bed.slots[st.slot], bed.takes[st.cur], 0)
            st.cur, st.next, st.fade = st.next, nil, 0
            st.slot = 3 - st.slot
            st.nextAt = now + 1000 * ZombRand(TAKE_MIN, TAKE_MAX)
        end
    end
    local other = bed.slots[3 - st.slot]
    setLayer(w, bed.slots[st.slot], bed.takes[st.cur], volume * math.sqrt(1 - st.fade))
    if st.next then
        setLayer(w, other, bed.takes[st.next], volume * math.sqrt(st.fade))
    else
        setLayer(w, other, bed.takes[st.cur], 0)
    end
end

local mixTargets = { breeze = 0, howl = 0, leaves = 0, indoor = 0 }

local function mix(p, b, w, dt, now)
    local s, g = b.getStrength(), b.getGust()

    local sq = p:getCurrentSquare()
    local target = 1
    if p:getVehicle() then target = 0.25
    elseif sq and not sq:isOutside() then target = 0 end
    local glide = clamp(dt / FADE_SECONDS, 0, 1)
    state.outdoor = state.outdoor + (target - state.outdoor) * glide

    if now >= state.nextOpenings then
        state.nextOpenings = now + 1000
        -- PZ Butter F5: the answer only matters for an indoor player with the option on;
        -- skip the 9x9 walk and stay at the settled value otherwise.
        if options.openings and target == 0 then
            local ok, leak = pcall(scanOpenings, p)
            state.leak = ok and leak or 0
        else
            state.leak = 0
        end
    end
    if state.chosen then
        assignTrees(state.chosen)
        state.chosen = nil
    end

    local o = state.outdoor
    local through = o + (1 - o) * state.leak
    local master = options.volume
    mixTargets.breeze = 0.55 * smoothstep(0.02, 1.0, s) ^ 1.2 * (0.8 + 0.4 * g) * through
    mixTargets.howl = 0.9 * smoothstep(0.4, 1.05, s) * (0.35 + 0.65 * g) * through
    mixTargets.leaves = 0.25 * smoothstep(0.1, 0.8, s) * state.trees * (0.6 + 0.4 * g) * through
    mixTargets.indoor = 0.85 * smoothstep(0.72, 1.1, s) * (0.4 + 0.6 * g) * (1 - o)
    for i = 1, #BEDS do
        local bed = BEDS[i]
        local k = bed.key
        local v = state.volume[k] or 0
        v = v + (mixTargets[k] * master - v) * glide
        state.volume[k] = v
        mixBed(bed, v, w, dt, now)
    end

    -- Trees: fade out, move to the new tree, fade back in.
    local treeVolume = options.leaves
        and 0.8 * smoothstep(0.08, 0.8, s) * (0.4 + 0.6 * g) * through * master or 0
    for i, slot in ipairs(state.slots) do
        local moving = slot.nextX ~= nil
        local want = (slot.wanted and not moving and slot.x) and treeVolume or 0
        slot.volume = slot.volume + (want - slot.volume) * glide
        if moving and slot.volume < 0.01 then
            slot.x, slot.y, slot.nextX, slot.nextY = slot.nextX, slot.nextY, nil, nil
            slot.volume = 0
        end
        local quiet = slot.volume <= SILENT
        if slot.x and not (quiet and quietTree[i]) then
            quietTree[i] = quiet
            w.setTree(i - 1, TREE_SOUNDS[(i - 1) % 2 + 1], slot.x + 0.5, slot.y + 0.5, 0, slot.volume)
        end
    end

    w.tick(p:getX(), p:getY(), p:getZ())
end

-- ------------------------------------------------------------ season refresh
--
-- Viewpoint builds the trees near you into its chunk meshes once and does not
-- rebuild them when the season recolours them, so near trees kept their old
-- colours until you walked away and back (far trees update by themselves).
-- Each new game day in spring, autumn and early winter, and whenever the
-- season changes, the chunks around you are marked "trees changed" through
-- the game's own redraw call, which Viewpoint listens to; a few per tick,
-- nearest first, so nothing hitches.

local REFRESH_CHUNKS = 6                -- chunk radius (8 squares each) around you
local DIRTY_TREES = 4096 + 256          -- FBORenderChunk.DIRTY_TREES | DIRTY_OBJECT_MODIFY
local refresh = { queue = {}, lastSeason = nil }

local function seasonNow()
    local ok, season = pcall(function() return getClimateManager():getSeasonName() end)
    return ok and season or nil
end

local refreshTickActive = false
local function refreshTick()
    local q = refresh.queue
    if #q == 0 then
        if refreshTickActive then
            refreshTickActive = false
            Events.OnTick.Remove(refreshTick)
        end
        return
    end
    local c = table.remove(q)
    local cell = getCell()
    local chunk = cell and cell:getChunkForGridSquare(c.x, c.y, 0)
    if chunk then pcall(function() chunk:invalidateRenderChunkLevels(DIRTY_TREES) end) end
    if #q == 0 and refreshTickActive then
        refreshTickActive = false
        Events.OnTick.Remove(refreshTick)
    end
end

local function queueRefresh()
    local p = getSpecificPlayer(0)
    if not p then return end
    local cx, cy = math.floor(p:getX() / 8), math.floor(p:getY() / 8)
    local q = {}
    for dx = -REFRESH_CHUNKS, REFRESH_CHUNKS do
        for dy = -REFRESH_CHUNKS, REFRESH_CHUNKS do
            q[#q + 1] = { x = (cx + dx) * 8, y = (cy + dy) * 8, d = dx * dx + dy * dy }
        end
    end
    table.sort(q, function(a, b) return a.d > b.d end)   -- nearest last: popped first
    refresh.queue = q
    if #q > 0 and not refreshTickActive then
        refreshTickActive = true
        Events.OnTick.Add(refreshTick)
    end
end

local function onEveryDay()
    local season = seasonNow()
    local changed = season ~= refresh.lastSeason
    refresh.lastSeason = season
    local turning = season and (string.find(season, "Spring") or string.find(season, "Autumn")
        or string.find(season, "Winter"))
    if changed or turning then queueRefresh() end
end

-- ------------------------------------------------------------ events

local function onTick()
    local b, w = WindSway, WindSound
    if not b or not w then return end
    local now = _getTimestampMs()

    if now >= state.nextOptions then pushOptions(b, now) end
    b.tick()

    if not state.warned then
        state.startedMs = state.startedMs or now
        if now - state.startedMs > 15000 then
            state.warned = true
            if not b.isShaderReady() then
                print("[ViewpointWindSway] plant shader not patched yet: is Viewpoint's 3D view on? See earlier [ViewpointWindSway] lines.")
            end
        end
    end

    local p = _getSpecificPlayer(0)
    local alive = p ~= nil and not p:isDead()
    if alive then
        if options.fall and (leafScan.row ~= nil or now >= leafScan.nextAt) then
            local fall = LeafFall
            if fall then
                local ok, err = _pcall(leafScanStep, p, fall, now)
                if not ok then
                    leafScan.row = nil
                    leafScan.nextAt = now + LEAF_RESCAN_MS
                    if not state.leafWarned then
                        state.leafWarned = true
                        print("[ViewpointWindSway] leaf tree scan failed: " .. tostring(err))
                    end
                end
            end
        end
        if now >= state.nextTrees and options.sound then
            state.nextTrees = now + 1500
            local ok, level, chosen = _pcall(scanTrees, p)
            if ok then
                state.trees = options.leaves and level or 0.6
                state.chosen = chosen
            elseif not state.scanWarned then
                state.scanWarned = true
                print("[ViewpointWindSway] tree scan failed: " .. tostring(level))
            end
        end
    end
    if not alive or not options.sound then
        stopAll()
        return
    end
    -- PZ Butter C-370: the volume glide and the per-slot calls into Java run at most 20 times a second, not once per tick
    -- (the glide is time based, so the sound is the same; the profile had this handler at 0.11 ms a tick).
    local lastMs = state.lastMs
    if lastMs and now - lastMs < MIX_EVERY_MS then return end
    local dt = lastMs and clamp((now - lastMs) / 1000, 0, 0.25) or 0
    state.lastMs = now
    mix(p, b, w, dt, now)
end

local LEVEL_KEYS = { [0] = "UI_VWS_Level_None", "UI_VWS_Level_Low", "UI_VWS_Level_Medium", "UI_VWS_Level_High" }

local function onPostUIDraw()
    if not options.show then return end
    local b = bridge()
    if not b then return end
    local text = getText("UI_VWS_Readout", getText(LEVEL_KEYS[b.getLevel()] or "UI_VWS_Level_None"),
        string.format("%.0f", b.getKph()), string.format("%.2f", b.getStrength()),
        string.format("%.2f", b.getGust()))
    getTextManager():DrawString(UIFont.Small, 20, 120, text, 1, 1, 1, 0.9)
end

local function onGameStart()
    if not bridge() or not sound() then
        print("[ViewpointWindSway] Java part did not load: is ZombieBuddy enabled?")
        return
    end
    Events.OnTick.Add(onTick)
    refresh.lastSeason = seasonNow()
    Events.EveryDays.Add(onEveryDay)
    Events.OnPostUIDraw.Add(onPostUIDraw)
end

local function onPlayerDeath(p)
    if p == getSpecificPlayer(0) then stopAll() end
end

Events.OnGameStart.Add(onGameStart)
Events.OnPlayerDeath.Add(onPlayerDeath)
