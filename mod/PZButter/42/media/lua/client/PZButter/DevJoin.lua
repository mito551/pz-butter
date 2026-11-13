-- PZ Butter dev: devJoin. SceneDriver.autoContinueTick calls PZButterDevJoin("host:port:user:password") once on the built
-- main menu, then PZButterDevJoinTick() every frame until it returns true (in game). It connects with the menu's own
-- ConnectToServer:connect and, for an account without a character, presses NEXT on the profession and character screens
-- the way a player would. tools/mp.sh sets the key.
if not PZButter then return end

local phase = "idle"
local waited = 0

function PZButterDevJoin(spec)
    local host, port, user, pass = string.match(tostring(spec or ""), "^([^:]+):(%d+):([^:]+):(.*)$")
    if not host then
        print("[PZButter] devJoin: off (expected host:port:user:password, got " .. tostring(spec) .. ")")
        return
    end
    print("[PZButter] devJoin: connecting to " .. host .. ":" .. port .. " as " .. user)
    phase = "connecting"
    ConnectToServer.instance:connect(MainScreen.instance.bottomPanel, "", user, pass, host, "", port, "", false, true, 1)
end

local function visible(ui)
    return ui and ui.getIsVisible and ui:getIsVisible()
end

-- true once the world is running
function PZButterDevJoinTick()
    if phase == "idle" or phase == "done" then return phase == "done" end
    if getPlayer() then phase = "done"; print("[PZButter] devJoin: in game"); return true end
    waited = waited + 1
    local ms = MainScreen.instance
    if phase == "connecting" and ms then
        local cp, cm = ms.charCreationProfession, ms.charCreationMain
        if visible(cp) then
            print("[PZButter] devJoin: profession screen, next")
            cp:onOptionMouseDown({ internal = "NEXT" }, 0, 0)
        elseif visible(cm) then
            print("[PZButter] devJoin: character screen, next")
            pcall(function() cm:onRandomCharacter() end)
            cm:onOptionMouseDown({ internal = "NEXT" }, 0, 0)
            phase = "loading"
        end
    end
    return false
end
