-- TODO: Variant rounds (V-021)
-- PZ Butter: modopt-24 2.4. The front-screen skinner re-walks the whole widget tree under every screen root
-- every 250 ms, as a safety net behind its addChild hook. Here both walks run at most once a second.
-- A switched part or group, another main screen, or a root marked from outside passes through at once.
require "XEG/XEG_FrontScreens"

local FS = XEG and XEG.FrontScreens
if not (FS and FS.refresh and FS.rootPrerender and FS.markRoot and FS.groupWanted and FS.GROUPS and FS.groupOn and XEG.now) then
    print("[PZButter_XensEnhancedGUI] front-screen walk limiter off (target functions not found)")
    return
end
if FS.pzbWalkDone then return end
FS.pzbWalkDone = true

local WALK_MS = 1000
local lastAt, lastMs, lastOn
local marked = false
local inside = false

local function groupsChanged()
    local on, groupOn, groups = FS.on, FS.groupOn, FS.GROUPS
    for i = 1, #groups do
        local id = groups[i].id
        local want = (on and FS.groupWanted(id)) and true or false
        if want ~= (groupOn[id] and true or false) then return true end
    end
    return false
end

local refresh = FS.refresh
function FS.refresh(ms)
    local now = XEG.now()
    if lastAt and not marked and ms == lastMs and FS.on == lastOn and now - lastAt < WALK_MS
            and now >= lastAt and not groupsChanged() then
        return
    end
    inside = true
    local ok, err = pcall(refresh, ms)
    inside = false
    if not ok then
        lastAt = nil
        error(err, 0)
    end
    lastAt, lastMs, lastOn, marked = now, ms, FS.on, false
end

local markRoot = FS.markRoot
function FS.markRoot(el, group)
    if not inside and not rawget(el, "xegRootGroup") then marked = true end
    return markRoot(el, group)
end

-- roots take FS.rootPrerender by value when they are marked, so this must be in place before the first mark
local rootPrerender = FS.rootPrerender
function FS.rootPrerender(self)
    local now = XEG.now()
    local at = rawget(self, "pzbWalkAt")
    if at and now >= at and now - at < WALK_MS and rawget(self, "xegWalked") then
        self.xegWalked = now   -- the target walks only when its own stamp is older than 250 ms
    else
        self.pzbWalkAt = now
        self.xegWalked = nil   -- due: our bumps left it fresh
    end
    return rootPrerender(self)
end

print("[PZButter_XensEnhancedGUI] front-screen walk limiter on")
