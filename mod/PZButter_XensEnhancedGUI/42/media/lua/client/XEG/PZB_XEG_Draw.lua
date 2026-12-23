-- PZ Butter: XEG-11. The frame of a box takes XEG four Java calls and a text with a shadow two; here each is one call that
-- draws the same. A label looks its style and font up three times over; here once. Whenever something is not as expected,
-- XEG's own function runs.
require "XEG/XEG_Widgets"

local TY = XEG and XEG.Type
local fadeOf = XEG and XEG.fadeOf
if not (XEGBase and TY and TY.styles and TY.refined and TY.font and XEG.tw and fadeOf
        and XEGBase.border and XEGBase.textS and XEGBase.textR and XEGBase.textC and XEGBase.type
        and xegBorder and xegShadowText) then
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
    print("[PZButter_XensEnhancedGUI] labels left to XEG (its fonts were loaded first)")
    return
end

local tw = XEG.tw
local plain = XEGBase.type
function XEGBase:type(text, x, y, style, col, a, align)
    local j = self.javaObject
    -- refined() is XEG's switch for its own smooth font (off in 1.1.3): zoom and letter spacing count only with it
    if not j or type(text) ~= "string" or text == "" or TY.refined() then
        return plain(self, text, x, y, style, col, a, align)
    end
    local st = TY.styles[style] or TY.styles.body
    if st.caps then text = string.upper(text) end
    local font = TY.font(style)
    local w = floor(tw(font, text) + 0.5)
    if align == "right" then x = x - w elseif align == "center" then x = x - w / 2 end
    if not self.isCollapsed then
        j:DrawText(font, text, floor(x + 0.5), floor(y + 0.5), col.r, col.g, col.b, (a or 1) * fadeOf(self))
    end
    return w
end
