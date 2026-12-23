dofile("test/lua/stubs.lua")
-- PFHD-2: a move plan keeps only the chunks whose liveAt flipped (the entering and leaving rings);
-- an unchanged move is empty; radius 0 is empty; policy and periodic plans are never filtered; the
-- kept set equals the unpatched plan filtered by "liveAt differs"; the marker never leaks.
local WORKSHOP = os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600")
local POLICY = WORKSHOP .. "/3803108123/mods/ProjectFullHD/common/media/lua/shared/ProjectFullHD/ProjectFullHD_Policy.lua"
local MINE = "mod/PZButter/42/media/lua/shared/PZButter/Mods/ProjectFullHD/PZB_ProjectFullHD_Delta.lua"

local now = 0
getTimestampMs = function() return now end
table.newarray = function(...) return { ... } end

local function loadPolicy()
    ProjectFullHD = nil
    local f = assert(io.open(POLICY, "r"))
    local src = f:read("*a")
    f:close()
    assert(loadstring(src:gsub("\r\n", "\n"), POLICY))()
    return ProjectFullHD.Policy
end

-- the pristine policy, for the reference plan and liveAt arithmetic
local pristine = loadPolicy()

-- the patched policy
PZButter = PZButter or { handlerCensus = true }
PZButter.smooth = { projectfullhd = true }
local patched = loadPolicy()
assert(patched ~= pristine)
local prints = {}
local realPrint = print
print = function(s) prints[#prints + 1] = s end
dofile(MINE)
print = realPrint
assert(prints[1] == "[PZButter_ProjectFullHD] delta on", "install line")

-- 60 s after the last plan: its sweep is done
local function movePlan(P, centres, radius, allowed, items)
    now = now + 60000
    return P.plan(centres, radius, allowed, P.moveExtent2(radius, items or radius, 2))
end
local function key(e) return e[1] .. "," .. e[2] end
local function keySet(plan)
    local t = {}
    for i = 1, #plan do t[key(plan[i])] = plan[i][3] end
    return t
end

-- seed the previous state with a policy plan, then move one chunk east with radius 1
local centresA = { { 10, 10 } }
patched.plan(centresA, 1, true, 10)   -- a policy plan: full, remembered, never filtered
local moved = movePlan(patched, { { 11, 10 } }, 1, true)

-- reference: the unpatched plan for the same move, filtered by "liveAt under the previous differs"
local refFull = pristine.plan({ { 11, 10 } }, 1, true, pristine.moveExtent2(1, 1, 2))
local refKeep = {}
for i = 1, #refFull do
    local e = refFull[i]
    if pristine.liveAt(pristine.distance(e[1], e[2], centresA), 1, true) ~= e[3] then
        refKeep[#refKeep + 1] = e
    end
end
assert(#moved == #refKeep, "kept exactly the flipped chunks: " .. #moved .. " vs " .. #refKeep)
local mk, rk = keySet(moved), keySet(refKeep)
for k, v in pairs(mk) do assert(rk[k] == v, "same chunks, same liveness: " .. k) end
for k in pairs(rk) do assert(mk[k] ~= nil, "missing chunk " .. k) end

-- the flipped set is the entering and leaving columns only: x = 12..12+radius live-in, x = 9-radius..9
local entering, leaving = 0, 0
for i = 1, #moved do
    local e = moved[i]
    if e[3] then entering = entering + 1 else leaving = leaving + 1 end
end
assert(entering > 0 and leaving > 0, "both directions present")
for i = 1, #moved do
    local x = moved[i][1]
    assert(x == 12 or x <= 9, "only the entering (12) and leaving (<=9) columns, got " .. x)
end

-- the same move again: nothing flips, the plan is empty
local again = movePlan(patched, { { 11, 10 } }, 1, true)
assert(#again == 0, "unchanged centres give an empty move plan, got " .. #again)

-- radius 0 (unlimited): liveAt is true everywhere before and after, nothing flips
patched.plan({ { 20, 20 } }, 0, true, 10)
local wide = movePlan(patched, { { 21, 20 } }, 0, true)
assert(#wide == 0, "radius 0 gives an empty move plan, got " .. #wide)

-- a policy plan after moves is never filtered, and does not inherit the marker
local pol = patched.plan({ { 30, 30 } }, 1, true, 10)
assert(#pol > 0, "policy plan unfiltered")
local polRef = pristine.plan({ { 30, 30 } }, 1, true, 10)
assert(#pol == #polRef, "policy plan length equals the unpatched one")

-- a periodic plan after a move is never filtered either (same path, direct plan call)
local per = patched.plan({ { 30, 30 } }, 1, true, 2)
assert(#per == #pristine.plan({ { 30, 30 } }, 1, true, 2), "periodic plan unfiltered")

-- items have their own radius: a chunk where only that answer flips stays in the plan (2026-12-23)
for _, r in ipairs({ { 1, 4 }, { 4, 1 }, { 0, 2 }, { 2, 0 } }) do
    local from, to = { { 50, 50 } }, { { 51, 51 } }
    patched.plan(from, r[1], true, 10)
    local got = keySet(movePlan(patched, to, r[1], true, r[2]))
    local all = pristine.plan(to, r[1], true, pristine.moveExtent2(r[1], r[2], 2))
    local flips = 0
    for i = 1, #all do
        local was, is = pristine.distance(all[i][1], all[i][2], from), all[i][4]
        local flip = pristine.liveAt(was, r[1], true) ~= pristine.liveAt(is, r[1], true)
            or pristine.liveAt(was, r[2], true) ~= pristine.liveAt(is, r[2], true)
        assert((got[key(all[i])] ~= nil) == flip, "radius " .. r[1] .. "/" .. r[2] .. " chunk " .. key(all[i]))
        if flip then flips = flips + 1 end
    end
    assert(flips > 0 and flips < #all, "the case tests something")
end

-- a second move before the first one's sweep is done: its chunks stay in the plan, since the target drops the old queue
patched.plan({ { 70, 70 } }, 2, true, 10)
local first = movePlan(patched, { { 71, 70 } }, 2, true)
now = now + 1
local second = keySet(patched.plan({ { 72, 70 } }, 2, true, patched.moveExtent2(2, 2, 2)))
local reach = pristine.moveExtent2(2, 2, 2)
for i = 1, #first do
    if pristine.distance(first[i][1], first[i][2], { { 72, 70 } }) <= reach then
        assert(second[key(first[i])] ~= nil, "chunk of the unfinished move lost: " .. key(first[i]))
    end
end

-- policy without a previous (fresh world): a move plan passes through unfiltered
local fresh = loadPolicy()
print = function(s) prints[#prints + 1] = s end
dofile(MINE)
print = realPrint
assert(#movePlan(fresh, { { 11, 10 } }, 1, true) == #pristine.plan({ { 11, 10 } }, 1, true, pristine.moveExtent2(1, 1, 2)),
    "no previous state: the move plan passes through")

Stubs.realPrint("ok")
