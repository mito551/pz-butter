-- LateNotice: one dialog in the main menu after a late start, none otherwise.
dofile("test/lua/stubs.lua")
local enter, shown, late = nil, {}, false
PZButter = PZButter or {}
Events = { OnMainMenuEnter = { Add = function(fn) enter = fn end } }
getCore = function() return { getScreenWidth = function() return 1920 end, getScreenHeight = function() return 1080 end } end
ISModalDialog = { new = function(_, x, y, w, h, text, yesno)
    return { initialise = function() end, setAlwaysOnTop = function() end, setCapture = function() end, addToUIManager = function() shown[#shown + 1] = text; assert(not yesno and x >= 0 and y > 0) end }
end }
dofile("mod/PZButter/42/media/lua/client/PZButter/LateNotice.lua")
enter(); assert(#shown == 0, "an older jar without the function: nothing")
pzbLateNotice = function() local was = late; late = false; return was end
enter(); assert(#shown == 0, "a normal start: nothing")
late = true
enter(); enter()
assert(#shown == 1 and shown[1]:find("Restart the game", 1, true), "told once")
local hint = true
pzbVideoMemoryHint = function() local was = hint; hint = false; return was end
late = true
enter(); assert(#shown == 2 and hint, "one dialog at a time: the hint waits for the next menu")
enter(); enter()
assert(#shown == 3 and shown[3]:find("Texture Compression", 1, true), "the full graphics card, told once")
