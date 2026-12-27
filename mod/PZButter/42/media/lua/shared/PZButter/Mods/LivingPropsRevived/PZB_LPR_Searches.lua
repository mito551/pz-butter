if not (PZButter and PZButter.smooth and PZButter.smooth.livingpropsrevived) then return end
-- PZ Butter patch for Living Props Revived (was the add-on PZButter_LivingPropsRevived). Five of its scripts walk every object within 12
-- to 14 squares of the player again and again, to find clocks, switches, stoves, door curtains and shelves they do not know yet. While
-- such a search runs, the cell it asks answers only for squares that are new or changed since its last look; the search itself, what it
-- looks for and when it runs stay the mod's. The mod hands these functions to ViewpointLivingPropsPerf.fn(name, f), its timing hook,
-- when its files load: they are wrapped there. In shared, because every shared file loads before the mod's client files.
if _G.PZBLivingPropsSearches or not (pzbNearFresh and pzbNearSeen) then return end
_G.PZBLivingPropsSearches = true

local LABEL = "[PZButter_LivingPropsRevived] "
local wrapped = 0

local function freshOnly(name, search)
    local reach, broken = 0, false             -- reach: how far from the player it was seen to look
    local cell, px, py, x0, y0, n, floor, count
    local out, near = {}, {}

    function near:getGridSquare(x, y, z)
        local dx, dy = x - x0, y - y0
        if dx < 0 or dy < 0 or dx >= n or dy >= n then
            reach = math.max(reach, math.abs(x - px), math.abs(y - py))
            return cell:getGridSquare(x, y, z)
        end
        if z ~= floor then
            floor = z
            count = pzbNearFresh(name, x0, y0, n, z, out)
        end
        if count == 0 then return nil end
        if count < 0 then return cell:getGridSquare(x, y, z) end
        local square = out[dx * n + dy + 1]
        if square then pzbNearSeen(name, x, y, z) end
        return square
    end
    local function nearCell() return near end

    wrapped = wrapped + 1
    return function()
        local player = not broken and getPlayer()
        local square = player and player:getSquare()
        if not square then return search() end
        local real = getCell
        cell, px, py = real(), square:getX(), square:getY()
        x0, y0, n, floor, count = px - reach, py - reach, 2 * reach + 1, nil, 0
        getCell = nearCell
        local ok, err = pcall(search)
        getCell = real
        cell = nil
        for k in pairs(out) do out[k] = nil end   -- keeps no square
        if ok then return end
        broken = true
        print(LABEL .. name .. " runs unchanged from now on (" .. tostring(err) .. ")")
        search()
    end
end

-- the mod's first file sets the hook and registers for OnGameStart right after it, before the files that use the hook
local add = Events.OnGameStart.Add
add(function()
    print(LABEL .. (wrapped > 0 and "searches on (" .. wrapped .. ")" or "searches off (the mod's hook was not found)"))
end)
local done = false
local function watch(fn)
    local hook = ViewpointLivingPropsPerf
    if not done and hook and hook.fn then
        done = true
        local stock = hook.fn
        hook.fn = function(name, f)
            if type(f) == "function" and (name == "Contents.step" or tostring(name):find("%.scanNear$")) then f = freshOnly(name, f) end
            return stock(name, f)
        end
        if Events.OnGameStart.Add == watch then Events.OnGameStart.Add = add end
    end
    return add(fn)
end
Events.OnGameStart.Add = watch
