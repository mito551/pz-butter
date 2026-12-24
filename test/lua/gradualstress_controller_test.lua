-- GS-3: the mod's handler is left out only when the Java check says quiet for the ledger that handler last worked on.
dofile("test/lua/stubs.lua")
local F = "mod/PZButter/42/media/lua/client/PZButter/Mods/GradualStress/PZB_GS_Controller.lua"
local start, handler, stock, asked, answer
local P, LEDGER = {}, {}
local slots = { [0] = P }
P.getPlayerNum = function() return 0 end
getSpecificPlayer = function(i) return slots[i] end
isClient, isServer = function() return false end, function() return false end
local function setup(change)
    stock, asked, answer, handler = 0, nil, true, nil
    GradualStress = { ClientContexts = {}, BaseFloorProviders = {}, EPSILON = 0.00001, PROCESS_INTERVAL_MINUTES = 1.0, NicotineMaximum = 0.5,
        MOD_DATA_KEY = "GradualStress", NEW_CHARACTER_PENDING_KEY = "GradualStressNewCharacterPending", getOptions = function() end }
    if change then change() end
    gsStressQuiet = function(...) asked = { ... } return answer end
    Events = { OnGameStart = { Add = function(fn) start = fn end }, OnPlayerUpdate = { Add = function(fn) handler = fn end } }
    PZButter = { smooth = { gradualstress = true }, Fix = { origin = function(fn) return fn == P.floor and "/x/gradualstress_compatetw.lua" or "/other.lua" end },
        Census = { finish = function() end, routeByFile = function() return function(p)
            stock = stock + 1
            GradualStress.Options = { Enabled = true, SmoothNicotine = true }
            GradualStress.ClientContexts[p] = { state = LEDGER }
        end end } }
    dofile(F)
    start()
end
setup(); handler(P); assert(stock == 1 and asked == nil, "the first update is the mod's")
handler(P); assert(stock == 1 and asked[1] == P and asked[2] == LEDGER and asked[5] == true and asked[6] == 0.5, "quiet")
answer = false; handler(P); assert(stock == 2, "not quiet: the mod's handler")
answer = true
-- a survivor of another mod is an IsoPlayer whose player number is 0 too: the mod took it for the player and reset the player's record
local survivor = { getPlayerNum = function() return 0 end }
handler(survivor); assert(stock == 2, "a character that is nobody's player never reaches the mod")
handler(P); assert(stock == 2, "and the player is still quiet after it")
local second = { getPlayerNum = function() return 1 end }
slots[1] = second
handler(second); assert(stock == 3, "a second player on the same screen is the mod's")
handler(P); handler(second); handler(P); assert(stock == 3, "both stay quiet in turn")
GradualStress.Options.Enabled = false; handler(P); assert(stock == 4, "switched off in the sandbox options")
setup(); handler(P); P.floor = function() end; GradualStress.BaseFloorProviders["ETW_Alcoholic.withdrawal"] = P.floor
handler(P); assert(asked[4] == P.floor, "the mod's own floor is named")
GradualStress.BaseFloorProviders["ETW_Alcoholic.withdrawal"] = function() end; handler(P); assert(asked[4] == nil, "a foreign one is not")
setup(function() GradualStress.EPSILON = 0.001 end); assert(handler == nil, "changed constants keep the patch off")
