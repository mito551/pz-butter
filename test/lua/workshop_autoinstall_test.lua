-- R18S-T7: workshopAutoInstall delay, Escape, incomplete details, errors, the signed-size / 3 GB boundary and
-- repeat screens. The game builds ServerWorkshopItemScreen once and renders it only while visible.
local root = arg[0]:match("^(.*)/test/lua/[^/]+$") or "."

local NOW, ESC = 100000, false
Calendar = { getInstance = function() return { getTimeInMillis = function() return NOW end } end }
Keyboard = { KEY_ESCAPE = 1 }
isKeyDown = function() return ESC end
local handlers = {}
Events = { OnServerWorkshopItems = { Add = function(f) handlers[#handlers + 1] = f end } }
PZButter = { setting = function() return true end }

local presses = 0
ServerWorkshopItemScreen = {
    render = function() end,
    onButtonInstall = function() presses = presses + 1 end,
}
local screen = setmetatable({ installButton = {}, visible = true, listbox = { items = {} } }, { __index = ServerWorkshopItemScreen })
function screen:getIsVisible() return self.visible end
ServerWorkshopItemScreen.instance = screen

dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/WorkshopAutoInstall.lua")

local function event(flag) for _, f in ipairs(handlers) do f(flag) end end
local function details(state, size)
    return { getState = function() return state end, getFileSize = function() return size end }
end
local function join(...)
    screen.visible = true
    screen.listbox.items = {}
    for i, d in ipairs({ ... }) do screen.listbox.items[i] = { item = { details = d or nil } } end
    event("Required")
end
local function frames(ms) screen:render(); NOW = NOW + ms; screen:render() end

local GB = 1024 * 1024 * 1024

-- delay: nothing at 1199 ms, one press at 1200, never a second one on the same screen
join(details("NotInstalled", 100))
screen:render()
NOW = NOW + 1199; screen:render()
assert(presses == 0, "pressed before the delay")
NOW = NOW + 1; screen:render()
assert(presses == 1, "no press after 1200 ms")
frames(5000)
assert(presses == 1, "pressed twice")

-- repeat screen: hidden without a render, then the next join arms again
screen.visible = false
join(details("NotInstalled", 100))
frames(1200)
assert(presses == 2, "the second join was not auto-installed")

-- Escape holds the press until release
join(details("NotInstalled", 100))
ESC = true; frames(5000)
assert(presses == 2, "pressed while Escape held")
ESC = false; screen:render()
frames(1200)
assert(presses == 3, "no press after Escape was released")

-- incomplete details never arm
join(details("NotInstalled", 100), false)
frames(5000)
assert(presses == 3, "pressed with a missing detail")

-- an error stops this screen; the next join works again
join(details("NotInstalled", 100))
event("Error")
frames(5000)
assert(presses == 3, "pressed after an error")
screen.visible = false
join(details("NotInstalled", 100))
frames(1200)
assert(presses == 4, "an old error blocked the next join")

-- sizes arrive as signed 32-bit: -2^31 is 2 GB; installed items count 0; the limit is strictly under 3 GB
join(details("NotInstalled", -2147483648), details("NotInstalled", GB))
frames(1200)
assert(presses == 4, "3 GB exactly must not auto-install")
join(details("NotInstalled", -2147483648), details("NotInstalled", GB - 1), details("Installed", 2 * GB - 1))
frames(1200)
assert(presses == 5, "just under 3 GB should auto-install")

print("workshop_autoinstall_test: ok")
