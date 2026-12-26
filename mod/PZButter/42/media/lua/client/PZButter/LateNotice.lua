-- PZ Butter: says once, in the main menu, that it started late (Main.lateNotice).
if not PZButter then return end
if PZButter.lateNotice then return end
PZButter.lateNotice = true
Events.OnMainMenuEnter.Add(function()
    if not (pzbLateNotice and pzbLateNotice()) then return end
    local w, h = 500, 150
    local text = "Butter Smooth Frames started late, so some of its speedups are off for now.\n"
        .. "Restart the game to get all of them.\n\n"
        .. "This is normal after switching the mod on. It can also happen when Steam was too busy to answer."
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
