require "Project_Cook/PJCK_UIScale"
require "Project_Cook/PJCK_Window"
require "Project_Cook/PJCK_CookingEligibility"
require "Project_Cook/PJCK_Config"
require "Project_Cook/PJCK_Viewport"
PJCK_CookingUI = {}
PJCK_CookingUI.players = {}
require "Project_Cook/PJCK_ControllerAccess"
-- print("Reload Lua")

local _pjckTutorialMode = nil
local function PJCK_isTutorialMode()
    if _pjckTutorialMode ~= nil then return _pjckTutorialMode end
    -- Older B42 builds return a String, while B42.22+ returns a GameMode object.
    -- tostring() is compatible with both because GameMode:toString() returns its ID.
    local core = getCore and getCore()
    if not core then return false end

    _pjckTutorialMode = (tostring(core:getGameMode()) == "Tutorial")
    return _pjckTutorialMode
end
Events.OnGameStart.Add(function() _pjckTutorialMode = nil end)   -- the next world may be another mode

function PJCK_CookingUI.GetWindowInstance(playerNum, windowKey)
    windowKey = windowKey or "CookingWindow"
    local playerData = PJCK_CookingUI.players[playerNum]
    if playerData and playerData.windows and playerData.windows[windowKey] then
        return playerData.windows[windowKey].instance
    end
    return nil
end

function PJCK_CookingUI.IsWindowOpen(playerNum, windowKey)
    return PJCK_CookingUI.GetWindowInstance(playerNum, windowKey) ~= nil
end
-- ----------------------------------------------------------------------------------------------------- --
-- SideBar
-- ----------------------------------------------------------------------------------------------------- --

-- Keep Project Cook's ISEquippedItem patch idempotent. This prevents nested wrappers when Lua is reloaded
-- and makes the patch safer when other mods wrap the same vanilla methods.
local PJCK_SidebarPatch = PJCK_SidebarPatch or {}

-- Keep the Cooking flyout available long enough for the pointer to travel from the
-- vanilla Crafting button to Project Cook without relying on perfect per-frame hover state.
local PJCK_SIDEBAR_POPUP_HIDE_DELAY_MS = 1500
local PJCK_SIDEBAR_POPUP_HOVER_PADDING = 4

local function PJCK_getCookingLabel()
    -- Prefer vanilla terminology so Project Cook follows the language selected by the game.
    local vanillaKey = "IGUI_CraftCategory_Cooking"
    local label = nil

    if getTextOrNull then
        label = getTextOrNull(vanillaKey)
    else
        local translated = getText(vanillaKey)
        if translated and translated ~= vanillaKey then
            label = translated
        end
    end

    if not label or label == "" then
        -- Older-build fallback: Project Cook ships this key in every supported language.
        label = getText("IGUI_PJCK_CookingTooltip")
    end

    return label
end

-- PZB override (2026-12-09, alloc walk): upstream pin 291d378e.
-- The sidebar popup ran updatePopupGeometry TWICE per frame (prerender chain +
-- checkSidebarSizeOption chain), each time rebuilding the two Cooking texture paths as
-- strings and calling getTexture. getTextureWidth is memoized by the option pair and the
-- texture paths are memoized per width (static paths, no expiry). The 4 geometry setters
-- stay per-frame so the popup still tracks the vanilla button.
local widthMemo = { size = nil, font = nil, width = 48 }
local cookTexMemo = {}
local function cookTex(w)
    local t = cookTexMemo[w]
    if not t then
        t = {
            off = getTexture("media/ui/Sidebar/" .. w .. "/Cooking_Off_" .. w .. ".png"),
            on = getTexture("media/ui/Sidebar/" .. w .. "/Cooking_On_" .. w .. ".png"),
        }
        cookTexMemo[w] = t
    end
    return t
end

local function getTextureWidth()
    local core = getCore()
    local size = core:getOptionSidebarSize()
    local font = nil
    if size == 6 then
        font = core:getOptionFontSizeReal()
        size = font - 1
    end

    if widthMemo.size == size and widthMemo.font == font then
        return widthMemo.width
    end

    local textureWidth = 48
    if size == 2 then
        textureWidth = 64
    elseif size == 3 then
        textureWidth = 80
    elseif size == 4 then
        textureWidth = 96
    elseif size == 5 then
        textureWidth = 128
    end

    widthMemo.size, widthMemo.font, widthMemo.width = size, font, textureWidth
    return textureWidth
end

local function isCurrentEquippedItemPanel(panel)
    if not panel or not panel.playerNum then
        return false
    end

    local playerData = getPlayerData(panel.playerNum)
    if playerData and playerData.equipped and playerData.equipped ~= panel then
        return false
    end

    return true
end

function PJCK_SidebarPatch.updatePopupGeometry(panel)
    if not panel or not panel.craftingPopup or not panel.craftingBtn then
        return
    end

    local popup = panel.craftingPopup
    local textureWidth = getTextureWidth()
    local absX = panel:getAbsoluteX() + panel.craftingBtn:getX()
    local absY = panel:getAbsoluteY() + panel.craftingBtn:getY()
    if popup._pjckX == absX and popup._pjckY == absY and popup._pjckW == textureWidth then
        return
    end
    popup._pjckX, popup._pjckY, popup._pjckW = absX, absY, textureWidth

    local textureHeight = textureWidth * 0.75

    -- Keep the popup aligned with the vanilla crafting button even after resolution/UI-size changes.
    popup:setX(absX)
    popup:setY(absY)
    popup:setWidth(textureWidth * 2)
    popup:setHeight(textureHeight)
    popup.TEXTURE_WIDTH = textureWidth
    popup.TEXTURE_HEIGHT = textureHeight
    local tex = cookTex(textureWidth)
    popup.cookingIcon = tex.off
    popup.cookingIconOn = tex.on
end

function PJCK_SidebarPatch.ensurePopup(panel, checked)
    if not panel or not panel.chr or not panel.craftingBtn then
        return
    end

    if not checked and not isCurrentEquippedItemPanel(panel) then
        return
    end

    if not panel.craftingPopup then
        local textureWidth = getTextureWidth()
        local textureHeight = textureWidth * 0.75
        local absX = panel:getAbsoluteX() + panel.craftingBtn:getX()
        local absY = panel:getAbsoluteY() + panel.craftingBtn:getY()

        panel.craftingPopup = ISCraftingPopup:new(absX, absY, textureWidth * 2, textureHeight, panel.chr)
        panel.craftingPopup.owner = panel
        panel.craftingPopup:addToUIManager()
        panel.craftingPopup:setVisible(false)
    end

    PJCK_SidebarPatch.updatePopupGeometry(panel)
end

function PJCK_SidebarPatch.updatePopupVisibility(panel, checked)
    if not panel or not panel.craftingBtn or not panel.craftingPopup then
        return
    end

    if not checked and not isCurrentEquippedItemPanel(panel) then
        return
    end

    local popup = panel.craftingPopup
    local showPopup = false
    local wasVisible = popup:getIsVisible()

    if PJCK_isTutorialMode() then
        popup.PJCK_lastHoverTime = 0
    else
        local isCraftingHover = panel.craftingBtn:isMouseOver()
        local isPopupHover = (not isCraftingHover) and wasVisible and popup:isMouseOver()
        local isPopupAreaHover = false

        -- Once the flyout is visible, also use its absolute rectangle as a hover bridge.
        -- This avoids a one-frame mouse-over gap caused by overlapping vanilla tooltips/UI layers.
        if wasVisible and not isCraftingHover and not isPopupHover then
            local mouseX = getMouseX()
            local mouseY = getMouseY()
            local popupX = popup:getAbsoluteX()
            local popupY = popup:getAbsoluteY()
            local padding = PJCK_SIDEBAR_POPUP_HOVER_PADDING

            isPopupAreaHover = mouseX >= popupX - padding and
                               mouseX <= popupX + popup:getWidth() + padding and
                               mouseY >= popupY - padding and
                               mouseY <= popupY + popup:getHeight() + padding
        end

        if isCraftingHover or isPopupHover or isPopupAreaHover then
            popup.PJCK_lastHoverTime = getTimestampMs and getTimestampMs() or 0
            showPopup = true
        elseif PJCK_CookingUI.IsWindowOpen(panel.chr:getPlayerNum()) then
            showPopup = true
        else
            local lastHoverTime = popup.PJCK_lastHoverTime or 0
            if lastHoverTime > 0 then
                local now = getTimestampMs and getTimestampMs() or 0
                if now > 0 and (now - lastHoverTime) < PJCK_SIDEBAR_POPUP_HIDE_DELAY_MS then
                    showPopup = true
                else
                    popup.PJCK_lastHoverTime = 0
                end
            end
        end
    end

    if showPopup ~= wasVisible then
        popup:setVisible(showPopup)
    end

    -- Do not force the popup to the top every frame. Vanilla sidebar tooltips call
    -- bringToTop() themselves; elevating this popup afterwards makes the Cooking
    -- button render over the Crafting tooltip. Keep the short hide grace period
    -- without changing that z-order relationship.
    if not showPopup and popup.tooltip then
        popup:hideTooltip()
    end
end


-- Read the vanilla layout file via the B42.23 storage legacy fallback.
-- This avoids calling deprecated file globals from mod code on B42.23+.
local function PJCK_openEntityLayoutReader()
    if type(getModStorage) == "function" then
        local storage = getModStorage()
        if storage then return storage:reader("entityLayout.ini") end
    end
    return getFileReader("entityLayout.ini", true)
end

local function PJCK_PatchISEntityUIReadIni()
    -- Project Cook calls the vanilla ISEquippedItem prerender method, which in turn can trigger
    -- ISEntityUI.ReadIni() on the first UI frame. If entityLayout.ini contains malformed or
    -- orphaned entries, the vanilla parser can throw before the sidebar finishes rendering.
    if not ISEntityUI then
        pcall(require, "Entity/ISEntityUI")
    end

    if not ISEntityUI or ISEntityUI.PJCK_SafeReadIniApplied then
        return
    end

    ISEntityUI.PJCK_SafeReadIniApplied = true
    ISEntityUI.PJCK_original_ReadIni = ISEntityUI.ReadIni

    function ISEntityUI.ReadIni()
        ISEntityUI.players = {}

        if PJCK_isTutorialMode() then
            return
        end

        local reader = PJCK_openEntityLayoutReader()
        if not reader then
            return
        end

        local currentPlayer = nil
        local currentWindowKey = nil

        -- Parse the vanilla layout file defensively. Valid entries are preserved, while malformed
        -- entries are ignored instead of breaking the whole left-hand equipped-item sidebar.
        local ok, err = pcall(function()
            while true do
                local line = reader:readLine()
                if line == nil then
                    break
                end

                line = string.trim(line)
                if line == "" then
                    -- Ignore blank lines.
                elseif luautils.stringStarts(line, "player") then
                    local values = string.split(line, ":")
                    currentPlayer = tonumber(values[2])
                    currentWindowKey = nil

                    if currentPlayer ~= nil then
                        ISEntityUI.players[currentPlayer] = ISEntityUI.players[currentPlayer] or {}
                        ISEntityUI.players[currentPlayer].windows = ISEntityUI.players[currentPlayer].windows or {}
                    end
                elseif luautils.stringStarts(line, "windowKey") then
                    local values = string.split(line, ":")
                    currentWindowKey = values[2]

                    if currentPlayer ~= nil and currentWindowKey and currentWindowKey ~= "" then
                        ISEntityUI.players[currentPlayer] = ISEntityUI.players[currentPlayer] or {}
                        ISEntityUI.players[currentPlayer].windows = ISEntityUI.players[currentPlayer].windows or {}
                        ISEntityUI.players[currentPlayer].windows[currentWindowKey] = ISEntityUI.players[currentPlayer].windows[currentWindowKey] or {}
                    else
                        currentWindowKey = nil
                    end
                else
                    local values = string.split(line, "=")
                    local key = values[1]
                    local value = values[2]
                    local windowLayout = nil

                    if currentPlayer ~= nil and currentWindowKey ~= nil and ISEntityUI.players[currentPlayer] and ISEntityUI.players[currentPlayer].windows then
                        windowLayout = ISEntityUI.players[currentPlayer].windows[currentWindowKey]
                    end

                    if windowLayout then
                        if key == "x" then windowLayout.x = tonumber(value) end
                        if key == "y" then windowLayout.y = tonumber(value) end
                        if key == "width" then windowLayout.width = tonumber(value) end
                        if key == "height" then windowLayout.height = tonumber(value) end
                        if key == "locked" then windowLayout.locked = (value == "true" and true or false) end
                    end
                end
            end
        end)

        pcall(function()
            reader:close()
        end)

        if not ok then
            -- Keep a valid table so vanilla callers can continue rendering even if the layout file
            -- contains unexpected data.
            ISEntityUI.players = ISEntityUI.players or {}
            print("Project Cook: ignored invalid entityLayout.ini data: " .. tostring(err))
        end
    end
end

local function PJCK_PatchISEquippedItem()
    PJCK_PatchISEntityUIReadIni()

    -- Delay the ISEquippedItem hook until game start. On some Linux MP clients, wrapping this class
    -- while the UI is still booting can leave the vanilla sidebar partially initialised.
    if not ISEquippedItem then
        require "ISUI/ISEquippedItem"
    end

    if not ISEquippedItem or ISEquippedItem.PJCK_ProjectCookPatchApplied then
        return
    end

    ISEquippedItem.PJCK_ProjectCookPatchApplied = true
    ISEquippedItem.PJCK_original_initialise = ISEquippedItem.initialise
    ISEquippedItem.PJCK_original_prerender = ISEquippedItem.prerender
    ISEquippedItem.PJCK_original_removeFromUIManager = ISEquippedItem.removeFromUIManager
    ISEquippedItem.PJCK_original_checkSidebarSizeOption = ISEquippedItem.checkSidebarSizeOption

    function ISEquippedItem:initialise()
        if ISEquippedItem.PJCK_original_initialise then
            ISEquippedItem.PJCK_original_initialise(self)
        end
        PJCK_SidebarPatch.ensurePopup(self)
    end

    function ISEquippedItem:prerender()
        if ISEquippedItem.PJCK_original_prerender then
            ISEquippedItem.PJCK_original_prerender(self)
        end

        -- The vanilla method can rebuild the sidebar when the size option changes; do not touch stale panels.
        if not isCurrentEquippedItemPanel(self) then
            return
        end

        PJCK_SidebarPatch.ensurePopup(self, true)
        PJCK_SidebarPatch.updatePopupVisibility(self, true)
    end

    function ISEquippedItem:removeFromUIManager()
        if self.craftingPopup then
            self.craftingPopup:hideTooltip()
            self.craftingPopup:removeFromUIManager()
            self.craftingPopup = nil
        end

        if ISEquippedItem.PJCK_original_removeFromUIManager then
            ISEquippedItem.PJCK_original_removeFromUIManager(self)
        else
            -- Match the vanilla cleanup path if the original method is unavailable for any reason.
            if self.movablePopup then
                self.movablePopup:removeFromUIManager()
            end
            if self.mapPopup then
                self.mapPopup:removeFromUIManager()
            end
            ISPanel.removeFromUIManager(self)
        end
    end

    function ISEquippedItem:checkSidebarSizeOption()
        if ISEquippedItem.PJCK_original_checkSidebarSizeOption then
            ISEquippedItem.PJCK_original_checkSidebarSizeOption(self)
        end

        if isCurrentEquippedItemPanel(self) then
            PJCK_SidebarPatch.updatePopupGeometry(self)
        end
    end
end

if Events and Events.OnGameStart then
    Events.OnGameStart.Add(PJCK_PatchISEquippedItem)
end

-- ----------------------------------------------------------------------------------------------------- --
-- Popup Button
-- ----------------------------------------------------------------------------------------------------- --

ISCraftingPopup = ISPanel:derive("ISCraftingPopup")
function ISCraftingPopup:initialise()
    ISPanel.initialise(self)
end

function ISCraftingPopup:new(x, y, width, height, chr)
    local TEXTURE_WIDTH = getTextureWidth()
    local TEXTURE_HEIGHT = TEXTURE_WIDTH * 0.75
    
    local o = ISPanel:new(x, y, width, height)
    setmetatable(o, self)
    self.__index = self
    o.chr = chr
    o.playerNum = chr:getPlayerNum()
    o.TEXTURE_WIDTH = TEXTURE_WIDTH
    o.TEXTURE_HEIGHT = TEXTURE_HEIGHT
    o.backgroundColor = {r=0, g=0, b=0, a=0}
    o.borderColor = {r=0, g=0, b=0, a=0}

    local tex = cookTex(TEXTURE_WIDTH)
    o.cookingIcon = tex.off
    o.cookingIconOn = tex.on
    
    return o
end

function ISCraftingPopup:onMouseMove(dx, dy)
    local index = math.floor(self:getMouseX() / self.TEXTURE_WIDTH)
    if index >= 0 and index < 2 then
        local texts = { getText("IGUI_CraftingTooltip"), PJCK_getCookingLabel() }
        local text = texts[index + 1]
        
        if text then
            self:showTooltip(text)
        end
    else
        self:hideTooltip()
    end
    return true
end

function ISCraftingPopup:onMouseDown(x, y)
    self:hideTooltip()
    
    local index = math.floor(x / self.TEXTURE_WIDTH)
    
    if index == 0 then
        if ISEntityUI.players[self.playerNum] and ISEntityUI.players[self.playerNum].windows["HandcraftWindow"] and ISEntityUI.players[self.playerNum].windows["HandcraftWindow"].instance then
            ISEntityUI.players[self.playerNum].windows["HandcraftWindow"].instance:close()
        else
            if isKeyDown(Keyboard.KEY_LMENU) then
                ISEntityUI.OpenHandcraftWindow(self.chr, nil, "*")
            else
                ISEntityUI.OpenHandcraftWindow(self.chr, nil)
            end
        end
    elseif index == 1 then
        if PJCK_CookingUI.IsWindowOpen(self.playerNum) then
            local window = PJCK_CookingUI.GetWindowInstance(self.playerNum)
            window:onCloseClick()
        else
            if PJCK_CookingUI and PJCK_CookingUI.OnOpenPanel then
                PJCK_CookingUI.OnOpenPanel(self.chr)
            end
        end
    end
    
    return true
end

function ISCraftingPopup:onMouseMoveOutside(dx, dy)
    self:hideTooltip()
    return true
end

function ISCraftingPopup:showTooltip(text)
    if not text then return end

    if not self.tooltip then
        self.tooltip = ISToolTip:new()
        self.tooltip:initialise()
        self.tooltip:instantiate()
        self.tooltip:setOwner(self)
    end

    self.tooltip:setName(text)
    self.tooltip:setVisible(true)
    self.tooltip:addToUIManager()
    self.tooltip:bringToTop()
end

function ISCraftingPopup:hideTooltip()
    if self.tooltip and self.tooltip:isVisible() then
        self.tooltip:removeFromUIManager()
        self.tooltip:setVisible(false)
    end
end

function ISCraftingPopup:render()
    local cookingTex = self.cookingIcon
    if PJCK_CookingUI.IsWindowOpen(self.playerNum) then
        cookingTex = self.cookingIconOn
    end

    -- Skip drawing if a texture failed to load instead of breaking the whole sidebar render pass.
    if cookingTex then
        self:drawTexture(cookingTex, self.TEXTURE_WIDTH, 0, 1, 1, 1, 1)
    end
end

-- ----------------------------------------------------------------------------------------------------- --
-- ContextMenu
-- ----------------------------------------------------------------------------------------------------- --

local function PJCK_openFromInventoryContext(player, baseItem)
    if not player then return end

    local playerNum = player:getPlayerNum()
    local joypadData = JoypadState and JoypadState.players and JoypadState.players[playerNum + 1] or nil

    if joypadData and joypadData.focus ~= nil then
        -- Vanilla Y closes Inventory/Loot only after their joypad focus is released.
        -- A context-menu option can jump directly to Project Cook, so close both
        -- inventory pages explicitly before Project Cook takes controller focus.
        local inventory = getPlayerInventory and getPlayerInventory(playerNum) or nil
        local loot = getPlayerLoot and getPlayerLoot(playerNum) or nil
        if inventory and inventory.setVisible then inventory:setVisible(false) end
        if loot and loot.setVisible then loot:setVisible(false) end
    end

    PJCK_CookingUI.OnOpenPanel(player, baseItem)
end

local function onPJCKContextMenu(playerID, context, items)
    if not items or #items < 1 then
        return
    end
    
    local player = getSpecificPlayer(playerID)
    if not player then return end

    local baseItem = items[1]
    if not baseItem then return end
    
    if not instanceof(baseItem, "InventoryItem") then
        if baseItem.items and #baseItem.items > 0 then
            baseItem = baseItem.items[1]
        else
            return
        end
    end

    local containerList = ISInventoryPaneContextMenu.getContainers(player)
    local evorecipes = RecipeManager.getEvolvedRecipe(baseItem, player, containerList, false)
    local hasCookingEntry = PJCK_CookingEligibility.shouldShowContextOption(baseItem, player, containerList)

    if hasCookingEntry then
        local tex = getTexture("media/ui/Project_Cook/ICON/Icon_Option.png")
        local option = context:addOption(PJCK_getCookingLabel(), player, PJCK_openFromInventoryContext, baseItem)
        option.iconTexture = tex
    end
end

Events.OnPreFillInventoryObjectContextMenu.Add(onPJCKContextMenu)


-- ----------------------------------------------------------------------------------------------------- --
-- Panel Manager
-- ----------------------------------------------------------------------------------------------------- --
function PJCK_CookingUI.OnCloseWindow(window)
    local playerNum = window.player:getPlayerNum()
    local windowKey = "CookingWindow"
    
    if window and playerNum ~= nil and PJCK_CookingUI.players[playerNum] and PJCK_CookingUI.players[playerNum].windows[windowKey] then
        if PJCK_CookingUI.players[playerNum].windows[windowKey].instance == window then
            local x, y = window:getX(), window:getY()
            if window.getRememberedWindowPosition then
                x, y = window:getRememberedWindowPosition()
            end
            PJCK_CookingUI.players[playerNum].windows[windowKey].x = x
            PJCK_CookingUI.players[playerNum].windows[windowKey].y = y
            if PJCK_Config and PJCK_Config.setWindowPosition then
                PJCK_Config.setWindowPosition(x, y, true, playerNum)
            end

            PJCK_CookingUI.players[playerNum].windows[windowKey].instance = nil
            PJCK_CookingUI.players[playerNum].windows[windowKey].playerObj = nil
        end
    end
end

function PJCK_CookingUI.OnOpenPanel(player, baseItem)
    local playerNum = player:getPlayerNum()
    local windowKey = "CookingWindow"

    if PJCK_CookingUI.IsWindowOpen(playerNum) then
        local existingPanel = PJCK_CookingUI.GetWindowInstance(playerNum)
        existingPanel:setVisible(true)
        existingPanel:bringToTop()

        local joypadData = JoypadState and JoypadState.players and JoypadState.players[playerNum + 1] or nil
        if joypadData and setJoypadFocus then
            if existingPanel._pjckPreviousJoypadFocus == nil and joypadData.focus ~= existingPanel then
                existingPanel._pjckPreviousJoypadFocus = joypadData.focus
            end
            setJoypadFocus(playerNum, existingPanel)
        end

        if baseItem and existingPanel.EvoPanel then
            local containerList = ISInventoryPaneContextMenu.getContainers(player)
            local evorecipes = RecipeManager.getEvolvedRecipe(baseItem, player, containerList, false)

            if evorecipes and evorecipes:size() > 0 then
                existingPanel.EvoPanel:setBaseItem(baseItem)
            end
        end
        return
    end

    local x = getMouseX() + 10
    local y = getMouseY() + 10
    local adjustPos = true

    PJCK_CookingUI.players[playerNum] = PJCK_CookingUI.players[playerNum] or {}
    PJCK_CookingUI.players[playerNum].windows = PJCK_CookingUI.players[playerNum].windows or {}
    PJCK_CookingUI.players[playerNum].windows[windowKey] = PJCK_CookingUI.players[playerNum].windows[windowKey] or {}

    local windowData = PJCK_CookingUI.players[playerNum].windows[windowKey]
    if windowData.x and windowData.y then
        -- Session position has priority over the persisted position.
        x = windowData.x
        y = windowData.y
        adjustPos = false
    elseif PJCK_Config and PJCK_Config.getWindowPosition then
        local savedX, savedY = PJCK_Config.getWindowPosition(playerNum)
        if savedX and savedY then
            x = savedX
            y = savedY
            adjustPos = false
        end
    end

    -- Apply the saved interface scale only when creating a fresh hierarchy.
    -- Settings can therefore persist size changes without mutating live widgets.
    PJCK_UIScale.refresh()
    local requestedScale = PJCK_UIScale.getRequestedScale()
    PJCK_UIScale.fitGeometryToScreen(900 * requestedScale, 620 * requestedScale, 12, playerNum)

    -- Open Window
    local window = PJCK_Window:new(0, 0, 50, 50, player)
    window:initialise()
    window:instantiate()

    window:setVisible(true)
    window:calculateLayout(0,0)

    local viewportLeft, viewportTop, viewportWidth, viewportHeight = PJCK_Viewport.getBounds(playerNum)
    if adjustPos then
        x = viewportLeft
        y = viewportTop + viewportHeight - window:getHeight()
    end
    -- Keep saved/session positions inside the owning local player's viewport.
    x, y = PJCK_Viewport.clampRect(x, y, window:getWidth(), window:getHeight(), playerNum, 0)
    window:setX(x)
    window:setY(y)
    window:addToUIManager()

    -- If this player has an assigned controller, give the newly opened Project Cook
    -- window joypad focus and remember the UI that owned focus before it opened.
    local joypadData = JoypadState and JoypadState.players and JoypadState.players[playerNum + 1] or nil
    if joypadData and setJoypadFocus then
        window._pjckPreviousJoypadFocus = joypadData.focus
        setJoypadFocus(playerNum, window)
    end

    PJCK_CookingUI.players[playerNum].windows[windowKey].instance = window
    PJCK_CookingUI.players[playerNum].windows[windowKey].playerObj = player

    if baseItem and window.EvoPanel then
        local containerList = ISInventoryPaneContextMenu.getContainers(player)
        local evorecipes = RecipeManager.getEvolvedRecipe(baseItem, player, containerList, false)
        if evorecipes and evorecipes:size() > 0 then
            window.EvoPanel:setBaseItem(baseItem)
        end
    end

end

-- ----------------------------------------------------------------------------------------------------- --
-- Key Binding
-- ----------------------------------------------------------------------------------------------------- --
local PJCK_BIND_GROUP = "[ProjectCook]"
local PJCK_BIND_NAME = "ProjectCook_ToggleWindow"
local PJCK_bindingRegistered = false

local function PJCK_registerCookingKeyBinding()
    if PJCK_bindingRegistered then return true end
    if type(keyBinding) ~= "table" then return false end

    for _, binding in ipairs(keyBinding) do
        if binding.value == PJCK_BIND_NAME then
            PJCK_bindingRegistered = true
            return true
        end
    end

    -- B is vanilla Crafting; Ctrl+B is a distinct binding because Core:isKey()
    -- also evaluates Ctrl/Shift/Alt modifiers registered in keysB42.ini.
    table.insert(keyBinding, { value = PJCK_BIND_GROUP })
    table.insert(keyBinding, { value = PJCK_BIND_NAME, key = Keyboard.KEY_B, ctrl = true })
    PJCK_bindingRegistered = true
    return true
end

local function PJCK_onCookingKeyPressed(key)
    if not PJCK_registerCookingKeyBinding() then return end

    local core = getCore and getCore()
    if not core or not core:isKey(PJCK_BIND_NAME, key) then return end

    local player = getSpecificPlayer and getSpecificPlayer(0) or nil
    if not player and getPlayer then player = getPlayer() end
    if not player then return end

    local playerNum = player:getPlayerNum()
    if PJCK_CookingUI.IsWindowOpen(playerNum) then
        local window = PJCK_CookingUI.GetWindowInstance(playerNum)
        if window then window:onCloseClick() end
        return
    end

    PJCK_CookingUI.OnOpenPanel(player, nil)
end

-- Keep custom bindings available both in the main-menu Options screen and in-game.
PJCK_registerCookingKeyBinding()
Events.OnGameBoot.Add(PJCK_registerCookingKeyBinding)
Events.OnMainMenuEnter.Add(PJCK_registerCookingKeyBinding)
Events.OnGameStart.Add(PJCK_registerCookingKeyBinding)
Events.OnKeyPressed.Add(PJCK_onCookingKeyPressed)

-- ----------------------------------------------------------------------------------------------------- --
-- Player Death Handler
-- ----------------------------------------------------------------------------------------------------- --
function PJCK_CookingUI.onPlayerDeath(player)
    local playerNum = player:getPlayerNum()
    
    if PJCK_CookingUI.IsWindowOpen(playerNum) then
        local window = PJCK_CookingUI.GetWindowInstance(playerNum)
        if window then
            window:onCloseClick()
        end
    end
end

Events.OnPlayerDeath.Add(PJCK_CookingUI.onPlayerDeath)

return PJCK_CookingUI
