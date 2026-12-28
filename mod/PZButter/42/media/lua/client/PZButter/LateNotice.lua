-- PZ Butter: says once, in the main menu, that it started late (Main.lateNotice), or that the graphics card's memory was nearly full.
if not PZButter then return end
if PZButter.lateNotice then return end
PZButter.lateNotice = true
Events.OnMainMenuEnter.Add(function()
    local w, h = 500, 150
    local text
    if pzbLateNotice and pzbLateNotice() then
        text = "Butter Smooth Frames started late, so some of its speedups are off for now.\n"
            .. "Restart the game to get all of them.\n\n"
            .. "This is normal after switching the mod on. It can also happen when Steam was too busy to answer."
    elseif pzbVideoMemoryHint and pzbVideoMemoryHint() then
        text = "Your graphics card's memory was almost full while you played. That can make the game stutter.\n\n"
            .. "Options > Display > Texture Compression saves some of it, for slightly coarser textures.\n"
            .. "It needs a restart. Butter Smooth Frames says this only once."
    else return end
    local dialog = ISModalDialog:new((getCore():getScreenWidth() - w) / 2, (getCore():getScreenHeight() - h) / 2, w, h, text, false)
    dialog:initialise()
    dialog:setCapture(true)
    dialog:setAlwaysOnTop(true)
    dialog:addToUIManager()
    local pad = JoypadState and JoypadState.getMainMenuJoypad()
    if pad then   -- as MainScreen's own dialogs: a controller player must be able to close it
        dialog.prevFocus = pad.focus
        pad.focus = dialog
        updateJoypadFocus(pad)
    end
end)
