-- modopt-24 2.4: both front-screen walks at most once a second; changes pass through at once.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:match("^(.*)/test/lua/") or "."
require = function() end
local now, refreshes, walks, wanted = 10000, 0, 0, true
XEG = { now = function() return now end, FrontScreens = { on = true, GROUPS = { { id = "g" } }, groupOn = {} } }
local FS = XEG.FrontScreens
function FS.groupWanted() return wanted end
function FS.markRoot(el, group) el.xegRootGroup = group end
function FS.refresh(ms)
    refreshes = refreshes + 1
    FS.groupOn.g = FS.on and wanted
    if ms.newRoot then FS.markRoot(ms.newRoot, "g") end
end
function FS.rootPrerender(self)   -- the target's own 250 ms gate
    if now - (rawget(self, "xegWalked") or 0) > 250 then self.xegWalked = now walks = walks + 1 end
end
dofile(root .. "/mod/PZButter_XensEnhancedGUI/42/media/lua/client/XEG/PZB_XEG_FrontWalk.lua")

local ms = { newRoot = {} }
FS.refresh(ms); assert(refreshes == 1)
now = now + 250; FS.refresh(ms); assert(refreshes == 1, "held inside a second (a root marked by refresh itself does not count)")
now = now + 750; FS.refresh(ms); assert(refreshes == 2, "due")
wanted = false; now = now + 10; FS.refresh(ms); assert(refreshes == 3, "group switched off")
now = now + 10; FS.refresh(ms); assert(refreshes == 3, "settled")
FS.on = false; FS.refresh(ms); assert(refreshes == 4, "part switched")
FS.markRoot({}, "g"); FS.refresh(ms); assert(refreshes == 5, "root marked from outside")
FS.refresh({}); assert(refreshes == 6, "other main screen")

local r = {}
local frames = 0
for _ = 1, 600 do now = now + 16; FS.rootPrerender(r); frames = frames + 16 end   -- 9.6 s of frames
assert(walks >= 9 and walks <= 10, "one walk a second, got " .. walks)
print("xeg_frontwalk_test ok")
