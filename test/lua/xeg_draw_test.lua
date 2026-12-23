-- XEG-11: the bundled drawing helpers ask for exactly what XEG's own functions draw, and step aside when the jar says no.
local DIR = (os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600"))
    .. "/3819012597/mods/XensEnhancedGUI/42/media/lua/client/XEG/"
local probe = io.open(DIR .. "XEG_Widgets.lua")
if not probe then print("xeg_draw_test: skipped (original not installed)") return end
local src = probe:read("*a")
probe:close()
dofile("test/lua/stubs.lua")

-- the drawing part of XEG_Widgets.lua: from fadeOf to the end of XEGBase:type
local a = assert(src:find("local function fadeOf(self)", 1, true))
local b = assert(src:find("function XEGBase:typeC(", 1, true))
local FONT = "small"

local function world()
    local log = {}
    local function draw(name) return function(self, ...) local t = { name, ... } for i = 1, #t do t[i] = tostring(t[i]) end log[#log + 1] = table.concat(t, " ") end end
    local j = { DrawTextureScaledColor = draw("rect"), DrawText = draw("text"), DrawTextRight = draw("right"), DrawTextCentre = draw("centre") }
    local width = { MeasureStringX = function(_, font, s) return #s * 7 + (s:find("I") and -4 or 0) end }
    getTextManager = function() return width end
    XEG = { FONT_S = FONT, T = {}, A = {}, opacity = function() return 1 end,
        Type = { styles = { body = {}, label = { caps = true, track = 0.8 } }, refined = function() return true end, zoom = function() return 1.5 end,
            width = function(_, s, t) return #t * 11 * s end, font = function() return FONT end } }
    XEGBase = { fade = 0.5, s = 2, javaObject = j, drawTextZoomed = function(self, s, x, y, z, r, g, bl, al, font) j:DrawText(font, s, x, y, z, r, g, bl, al) end }
    XEGBase.__index = XEGBase
    assert(loadstring("local S = XEG.FONT_S local floor = math.floor local TY, TK, AL\n" .. src:sub(a, b - 1):gsub("local TY, TK, AL = ", "TY, TK, AL = ")))()
    return log, j
end

local C = { r = .1, g = .2, b = .3 }
local function use(ui)
    ui:border(10, 20, 40, 30, C, .8)
    ui:textS("a", 1, 2, C) ui:textR("b", 3, 4, C, FONT, .5) ui:textC("c", 5, 6, C)
    local w1 = ui:type("Win", 100.2, 7, "label", C, 1)
    local w2 = ui:type("Win", 100.2, 7, "label", C, 1, "center")
    local w3 = ui:type("plain", 9, 7, "body", C, 1, "right")
    return w1 .. " " .. w2 .. " " .. w3
end

local log = world()
local widths = use(setmetatable({}, XEGBase))
local want = table.concat(log, "\n")
assert(#log == 17, "XEG draws 17 times: " .. #log)

-- the jar's three functions, written out in Lua from tools/java/xegfix/Draw.java
local function jar(answer)
    xegBorder = function(j, x, y, w, h, r, g, b, al)
        if not answer then return false end
        j:DrawTextureScaledColor(nil, x, y, 1, h, r, g, b, al) j:DrawTextureScaledColor(nil, x + 1, y, w - 2, 1, r, g, b, al)
        j:DrawTextureScaledColor(nil, x + w - 1, y, 1, h, r, g, b, al) j:DrawTextureScaledColor(nil, x + 1, y + h - 1, w - 2, 1, r, g, b, al)
        return true
    end
    xegShadowText = function(j, align, f, s, x, y, r, g, b, al)
        if not answer then return false end
        local m = ({ [0] = "DrawText", [1] = "DrawTextRight", [2] = "DrawTextCentre" })[align]
        j[m](j, f, s, x + 1, y + 1, 0, 0, 0, al * 0.65) j[m](j, f, s, x, y, r, g, b, al)
        return true
    end
    xegSpacedText = function(j, f, s, x, y, z, gap, r, g, b, al)
        if not answer then return false end
        for i = 1, #s do local ch = s:sub(i, i) j:DrawText(f, ch, x, y, z, r, g, b, al) x = x + getTextManager():MeasureStringX(f, ch) * z + gap end
        return true
    end
end

local require0 = require
require = function() end
for _, answer in ipairs({ true, false }) do
    jar(answer)
    local l = world()
    dofile("mod/PZButter_XensEnhancedGUI/42/media/lua/client/XEG/PZB_XEG_Draw.lua")
    assert(XEG.pzbDrawDone, "installed")
    assert(use(setmetatable({}, XEGBase)) == widths, "the same widths come back")
    assert(table.concat(l, "\n") == want, "the same draws, jar says " .. tostring(answer) .. "\n" .. table.concat(l, "\n") .. "\n--\n" .. want)
end
world()
XEG.HeadType = {}
local own = XEGBase.type
dofile("mod/PZButter_XensEnhancedGUI/42/media/lua/client/XEG/PZB_XEG_Draw.lua")
assert(XEGBase.type == own, "XEG's own letters stay on top")
require = require0
xegBorder, xegShadowText, xegSpacedText = nil, nil, nil
Stubs.realPrint("ok")
