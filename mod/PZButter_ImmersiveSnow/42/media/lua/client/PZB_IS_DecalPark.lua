-- PZ Butter fix for Immersive Snow: ISnow-9. The five decal renderers (Paths, TireTracks, Footprints, Thaw, AnimalTracks) only call
-- Buffer:render, which returns at once while a buffer is empty. While every known decal buffer is empty they come off
-- RenderOpaqueObjectsInWorld; the first Buffer:push puts them back before the next frame is drawn.
require "ImmersiveSnow/ISnow_Decals"

PZB_IS_Park = PZB_IS_Park or { parked = false, known = setmetatable({}, { __mode = "k" }) }
local P = PZB_IS_Park
if P.installed ~= nil then return end
P.installed = false

local EVENT = "RenderOpaqueObjectsInWorld"
local NAMES = { "Paths", "TireTracks", "Footprints", "Thaw", "AnimalTracks" }
local LEARN, EVERY = 120, 30

local entries, viewpoint = {}, nil
local ticks, emptyChecks = 0, 0

function P.unpark()
    if not P.parked then return end
    P.parked = false
    emptyChecks = 0
    for i = 1, #entries do Events[EVENT].Add(entries[i].fn) end
    if viewpoint then Events[EVENT].Remove(viewpoint.fn); Events[EVENT].Add(viewpoint.fn) end   -- stays last
    print("[PZButter_ImmersiveSnow] decal renderers back on")
end

local function park()
    for i = 1, #entries do Events[EVENT].Remove(entries[i].fn) end
    P.parked = true
    print("[PZButter_ImmersiveSnow] decal renderers parked")
end

-- called every EVERY-th tick
function P.check()
    if ticks < LEARN then return end
    local any = false
    for b in pairs(P.known) do
        if b:count() > 0 then any = true break end
    end
    if P.parked then
        if any then P.unpark() end
        return
    end
    if any then emptyChecks = 0 return end
    emptyChecks = emptyChecks + 1
    if emptyChecks >= 2 then park() end
end

Events.OnGameStart.Add(function()
    if P.installed then return end
    local found, vp = {}, nil
    if ISnow and ISnow.handlers and ISnow.Decals and ISnow.Decals.newBuffer and Events[EVENT] then
        for _, h in ipairs(ISnow.handlers) do
            if h.event == EVENT then
                if h.module == "Viewpoint" then vp = h end
                for _, n in ipairs(NAMES) do if h.module == n then found[n] = h end end
            end
        end
    end
    local ok = true
    for _, n in ipairs(NAMES) do if not found[n] then ok = false end end
    if not ok then print("[PZButter_ImmersiveSnow] decal park off (handlers changed)") return end

    local probe = ISnow.Decals.newBuffer(function() return 1 end)
    local mt = getmetatable(probe)
    local Buffer = mt and mt.__index
    if type(Buffer) ~= "table" or type(Buffer.push) ~= "function" or type(Buffer.render) ~= "function" then
        print("[PZButter_ImmersiveSnow] decal park off (buffer class not found)")
        return
    end
    P.installed = true
    -- original order of the five, as registered
    for _, h in ipairs(ISnow.handlers) do
        for _, n in ipairs(NAMES) do if h.module == n and h.event == EVENT then entries[#entries + 1] = h end end
    end
    viewpoint = vp

    local push0, render0 = Buffer.push, Buffer.render
    function Buffer.push(self, e)
        P.known[self] = true
        if P.parked then P.unpark() end
        return push0(self, e)
    end
    local function learn(self, ...)
        P.known[self] = true
        return render0(self, ...)
    end
    Buffer.render = learn

    Events.OnTick.Add(function()
        ticks = ticks + 1
        if ticks == LEARN and Buffer.render == learn then Buffer.render = render0 end
        if ticks % EVERY == 0 then P.check() end
    end)
    print("[PZButter_ImmersiveSnow] decal park on")
end)
