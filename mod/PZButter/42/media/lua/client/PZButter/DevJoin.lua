-- PZ Butter dev: devJoin. SceneDriver.autoContinueTick calls PZButterDevJoin("host:port:user:password") once on the built
-- main menu, then PZButterDevJoinTick() every frame until it returns true (in game). It connects with the menu's own
-- ConnectToServer:connect and, for an account without a character, presses NEXT on the profession and character screens
-- the way a player would. tools/mp.sh sets the key.
if not PZButter then return end

local phase = "idle"
local waited = 0
local pressed = 0
local blocked = 0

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
function PZButterDevJoinTick(connecting)
    -- the connect reloads the mods and with them this file: the phase starts over as idle, so a client that is connecting resumes it
    if phase == "idle" and (connecting or (isClient and isClient())) then
        phase = "connecting"
        print("[PZButter] devJoin: Lua reloaded by the connect, resuming")
    end
    if phase == "idle" or phase == "done" then return phase == "done" end
    if getPlayer() then phase = "done"; print("[PZButter] devJoin: in game"); return true end
    waited = waited + 1
    local ms = MainScreen.instance
    if waited % 180 == 1 and ms then
        local vis = {}
        for k, v in pairs(ms) do
            if type(v) == "table" and visible(v) then vis[#vis + 1] = tostring(k) end
        end
        table.sort(vis)
        print("[PZButter] devJoin: waited " .. waited .. " frames, phase " .. phase .. ", visible: " .. table.concat(vis, ","))
    end
    -- the server asks for Workshop mods this PC does not have or has in another version: press Install once, and end the game when that does not help
    if phase == "connecting" and ms and visible(ms.serverWorkshopItem) then
        blocked = blocked + 1
        -- the button a player presses. The start script made sure that no mod is missing here, so this only fetches updates of subscribed mods
        if blocked == 120 then
            print("[PZButter] devJoin: Workshop window, install (updates only)")
            ms.serverWorkshopItem:onButtonInstall()
        end
        if blocked == 7200 then
            print("[PZButter] devJoin: stopped, a Workshop mod of the server is missing here or has another version: the WorkshopConfirm lines of the DebugLog that do not say Subscribed|Installed")
            getCore():quit()
        end
        return false
    end
    -- a server with several spawn regions asks for one before character creation: the first, as a player would click it
    local mss = MapSpawnSelect and MapSpawnSelect.instance
    if phase == "connecting" and visible(mss) and mss.listbox and mss.listbox.items and #mss.listbox.items > 0 then
        print("[PZButter] devJoin: spawn region screen, first region, next")
        mss.listbox.selected = 1
        mss:onOptionMouseDown({ internal = "NEXT" }, 0, 0)
        return false
    end
    -- NEXT is pressed once per screen; a character screen that is still up 10 s later did not take it (one join sat there for 11 min)
    if phase == "loading" and ms and visible(ms.charCreationMain) and waited - pressed > 600 then
        print("[PZButter] devJoin: character screen still up, pressing next again")
        phase = "connecting"
    end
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
            pressed = waited
        end
    end
    return false
end
