-- PZ Butter: XEG-11. Three drawing helpers of XEG's widgets make several Java calls for one thing: the frame of a box (4),
-- a text with a shadow (2), and a label with space between its letters (2 for every letter). Here each is one call that
-- draws the same. Whenever something is not as expected, XEG's own function runs.
require "XEG/XEG_Widgets"

local TY = XEG and XEG.Type
local fadeOf = XEG and XEG.fadeOf
if not (XEGBase and TY and TY.styles and TY.refined and TY.zoom and TY.width and TY.font and fadeOf
        and XEGBase.border and XEGBase.textS and XEGBase.textR and XEGBase.textC and XEGBase.type
        and xegBorder and xegShadowText and xegSpacedText) then
    print("[PZButter_XensEnhancedGUI] drawing helpers off (target functions not found)")
    return
end
if XEG.pzbDrawDone then return end
XEG.pzbDrawDone = true

local floor = math.floor

local border = XEGBase.border
function XEGBase:border(x, y, w, h, c, a)
    local j = self.javaObject
    if j and xegBorder(j, x, y, w, h, c.r, c.g, c.b, (a or 1) * fadeOf(self)) then return end
    return border(self, x, y, w, h, c, a)
end

local function shadowed(name, align)
    local old = XEGBase[name]
    XEGBase[name] = function(self, s, x, y, c, font, a)
        local j = self.javaObject
        if j and s ~= nil and not self.isCollapsed
                and xegShadowText(j, align, font or XEG.FONT_S, s, x, y, c.r, c.g, c.b, (a or 1) * fadeOf(self)) then return end
        return old(self, s, x, y, c, font, a)
    end
end
shadowed("textS", 0)
shadowed("textR", 1)
shadowed("textC", 2)

-- XEG_HeadType.lua and XEG_SafeClean.lua put their own letters on top of this function. They must end up above this one, so it
-- steps aside when they were loaded first (this file's name sorts before theirs).
if XEG.HeadType or XEG.SafeClean then
    print("[PZButter_XensEnhancedGUI] letter-spaced text left to XEG (its fonts were loaded first)")
    return
end

local plain = XEGBase.type
function XEGBase:type(text, x, y, style, col, a, align)
    local st = TY.styles[style] or TY.styles.body
    local j = self.javaObject
    if not (st.track and j and type(text) == "string" and #text > 1 and TY.refined()) then
        return plain(self, text, x, y, style, col, a, align)
    end
    local shown = st.caps and string.upper(text) or text
    local s = self.s
    local w = TY.width(style, s, shown)
    local px = x
    if align == "right" then px = x - w elseif align == "center" then px = x - w / 2 end
    if xegSpacedText(j, TY.font(style), shown, floor(px + 0.5), floor(y + 0.5), TY.zoom(style, s), st.track * s,
            col.r, col.g, col.b, self:A(a)) then return w end
    return plain(self, text, x, y, style, col, a, align)
end
