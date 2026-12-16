-- PZ Butter fix for Xen's Enhanced GUI: the XEG customization screen keeps its options (XEG-10)
-- XEG's Customize panel rewrites ModOptions.ini with getFileWriter / getFileReader. Since 42.23 the game sends those
-- calls from a mod into the mod's own storage folder (mod_storage/xensenhancedgui/), but loads the options from
-- Lua/ModOptions.ini (GameFile.MOD_OPTIONS). So what is set on that screen goes to a file the game never reads back.
-- Here it reads and writes through GameFile.MOD_OPTIONS, the file the game itself uses. A game without GameFile keeps
-- the stock calls.
require "XEG/XEG_FrontCustomize"

local XC = XEG.Customize
if XC.pzbFile then return end
if not (GameFile and GameFile.MOD_OPTIONS) then return end
XC.pzbFile = true

function XC.readLines()
    local out = {}
    for _, l in iter(GameFile.MOD_OPTIONS:lines()) do
        if l ~= "" then table.insert(out, l) end
    end
    return out
end

function XC.save()
    local CFG = XEG.Config
    if not CFG.options then return false, "no options" end
    local ok, err = pcall(function()
        local lines = XC.merge(XC.readLines(), XC.ourLines())
        local w = GameFile.MOD_OPTIONS:writer()
        for _, l in ipairs(lines) do w:write(l .. "\r\n") end
        w:close()
    end)
    if not ok then print("[XEG] Could not save the XEG options: " .. tostring(err)) end
    return ok, err
end
