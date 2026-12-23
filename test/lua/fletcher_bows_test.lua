-- modFletcher: a tick without a listed item moves the mod's cursor as its own step does; any other runs that step.
dofile("test/lua/stubs.lua")
local start, answer, stock, args
Events = { OnGameStart = { Add = function(fn) start = fn end } }
PZButter = { smooth = { fletcher = true }, Fix = { owns = function(t, n) return type(t[n]) == "function" end } }
pzbFletcherSlice = function(...) args = { ... } return answer end
Fletcher = { BACK_SPRITES = {}, ZOMBIE_SPRITE_MS = 1000, zombieBowCursor = 5, zombieBowsStep = function() stock = (stock or 0) + 1 return 7 end }
dofile("mod/PZButter/42/media/lua/client/PZButter/Mods/Fletcher/PZB_Fletcher_Bows.lua")
start() start()
answer = 3; assert(Fletcher.zombieBowsStep() == 0 and Fletcher.zombieBowCursor == 8 and not stock)
assert(args[1] == 5 and args[2] == 1000 and args[3] == Fletcher.BACK_SPRITES)
answer = 0; Fletcher.zombieBowsStep(); assert(Fletcher.zombieBowCursor == 8, "no zombies: the cursor stays")
answer = -1; assert(Fletcher.zombieBowsStep() == 7 and stock == 1 and Fletcher.zombieBowCursor == 8, "the mod's own step")
answer = 3; Fletcher.zombieBowCursor = 999999; Fletcher.zombieBowsStep(); assert(Fletcher.zombieBowCursor == 0, "reset as the mod does")
