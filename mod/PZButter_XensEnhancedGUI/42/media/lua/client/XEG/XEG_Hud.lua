-- Xen's Enhanced GUI : Survival HUD
require "Hotbar/ISHotbar"
require "XEG/XEG_Core"
require "XEG/XEG_Widgets"
require "XEG/XEG_Status"
require "XEG/XEG_WeaponContext"

XEG.Hud = XEG.Hud or {}
local H = XEG.Hud
local T, TY = XEG.T, XEG.Type
local floor = math.floor

function H.enabled() return XEG.Config.get("hud") ~= false end

local REF_SCALE = 1440 / 1080 * 0.82
local SIZES = { 1.0, 1.3, 1.6 }

local metricsAt, metricsVal = -1e9, nil
function H.metrics()
    local now = XEG.now()
    if metricsVal and now - metricsAt < 50 and now >= metricsAt then return metricsVal end
    local base = XEG.fixedScale() or XEG.heightScale()
    local k = SIZES[XEG.Config.get("hudSize") or 2] or 1.3
    local r = XEG.clamp(base / REF_SCALE, 0.6, 1.25)
    metricsAt = now
    metricsVal = { k = k, r = r, s = base * k, big = k * r >= 1.2, c = 0.8 + 0.2 * math.min(r, 1),
        slotPad = math.max(4, math.floor(10 * r ^ 1.5 + 0.5)) }
    return metricsVal
end

local DURA = {
    { 0.75, XEG.themed({ r = 0.88, g = 0.86, b = 0.82 }) }, { 0.50, { r = 0.83, g = 0.76, b = 0.45 } },
    { 0.25, { r = 0.83, g = 0.57, b = 0.33 } }, { -1, { r = 0.76, g = 0.37, b = 0.37 } },
}
local function duraColor(f) for _, d in ipairs(DURA) do if f > d[1] then return d[2] end end return DURA[4][2] end

local FLUID = XEG.themed({ r = 0.45, g = 0.66, b = 0.86 })
local CHARGE = XEG.themed({ r = 0.90, g = 0.74, b = 0.36 })
local OFFW = XEG.themed({ r = 0.92, g = 0.90, b = 0.86 })

-- obj:name() guarded like XEG.try, without building a closure for every call (the hotbar asks this for
-- each slot several times a second).
local function index(obj, name) return obj[name] end
local function ask(obj, name)
    local okF, f = pcall(index, obj, name)
    if not okF or not f then return nil end
    local ok, v = pcall(f, obj)
    if ok then return v end
    return nil
end
H.ask = ask

function H.itemMeter(item)
    if not item then return nil end
    local fc = ask(item, "getFluidContainer")
    if fc then
        local cap = ask(fc, "getCapacity") or 0
        if cap > 0 then
            local amt = ask(fc, "getAmount") or 0
            return XEG.clamp(amt / cap, 0, 1), FLUID, XEG.tr("Fluid")
        end
    end
    if instanceof(item, "DrainableComboItem") then
        local u = ask(item, "getCurrentUsesFloat")
        if u then return XEG.clamp(u, 0, 1), CHARGE, XEG.tr("Remaining") end
    end
    local cm = ask(item, "getConditionMax") or 0
    if cm > 0 then
        local f = XEG.clamp((ask(item, "getCondition") or 0) / cm, 0, 1)
        return f, duraColor(f), XEG.tr("Condition")
    end
    return nil
end

function H.heldInfo(item)
    local try = XEG.try
    if not item then return nil end
    local fc = try(function() return item:getFluidContainer() end)
    if fc then
        local cap = try(function() return fc:getCapacity() end) or 0
        if cap > 0 then
            local amt = math.max(0, try(function() return fc:getAmount() end) or 0)
            local value
            if cap <= 2 then value = XEG.tr("%s / %s mL", floor(amt * 1000 + 0.5), floor(cap * 1000 + 0.5))
            else value = XEG.tr("%s / %s L", string.format("%.1f", amt), string.format("%.1f", cap)) end
            local sub = amt <= 0.0005 and XEG.tr("Empty") or try(function() return fc:getPrimaryFluid():getTranslatedName() end)
            return { f = XEG.clamp(amt / cap, 0, 1), col = FLUID, value = value, sub = sub, kind = "fluid" }
        end
    end
    if instanceof(item, "DrainableComboItem") then
        local u = try(function() return item:getCurrentUsesFloat() end)
        if u then
            local sub
            if try(function() return item:canBeActivated() end) then
                sub = try(function() return item:isActivated() end) and "On" or "Off"
            end
            return { f = XEG.clamp(u, 0, 1), col = CHARGE, value = floor(XEG.clamp(u, 0, 1) * 100 + 0.5) .. "%", sub = sub, kind = "charge" }
        end
    end
    return nil
end

function H.held(p)
    local out, seen = {}, {}
    local hands = { XEG.try(function() return p:getPrimaryHandItem() end) or false, XEG.try(function() return p:getSecondaryHandItem() end) or false }
    for _, item in ipairs(hands) do
        if item and not seen[item] then
            seen[item] = true
            local info = H.heldInfo(item)
            if info then
                info.item = item
                info.name = XEG.try(function() return item:getDisplayName() end) or "?"
                info.tex = XEG.try(function() return item:getTex() end)
                out[#out + 1] = info
            end
        end
    end
    return out
end

local function meter(ui, x, y, w, f, col, r)
    local th = math.max(2, floor(3 * (r or H.metrics().r) + 0.5))
    ui:drawRect(x, y, w, th, 0.55, 0, 0, 0)
    ui:drawRect(x, y, w, th, 0.12, 0.92, 0.90, 0.86)
    local fw = floor(w * f + 0.5)
    if f > 0 and fw < 1 then fw = 1 end
    if fw > 0 then ui:drawRect(x, y, fw, th, 0.95, col.r, col.g, col.b) end
end

local KEYS = {}

function H.slotKey(hb, i, room)
    if XEG.Config.get("hotbarKeys") == false then return tostring(i) end
    local k = XEG.try(function() return hb:getKeyForIndex(i) end)
    if type(k) ~= "number" or k <= 0 then return tostring(i) end
    local name = KEYS[k]
    if not name then
        name = XEG.try(function() return Keyboard.getKeyName(k) end) or tostring(i)
        name = string.gsub(name, "^NUMPAD", "N")
        KEYS[k] = name
    end
    local tm = getTextManager()
    while #name > 1 and tm:MeasureStringX(XEG.FONT_S, name) > room do name = string.sub(name, 1, #name - 1) end
    return name
end

function H.slotAmmo(item)
    if XEG.Config.get("hotbarAmmo") == false or not instanceof(item, "HandWeapon") then return nil end
    if not ask(item, "isRanged") then return nil end
    local n = ask(item, "getCurrentAmmoCount") or 0
    if ask(item, "haveChamber") and ask(item, "isRoundChambered") then n = n + 1 end
    local jam = ask(item, "isJammed") == true
    return tostring(n), (jam or n == 0) and T.critical or OFFW
end

function H.slotLit(item)
    if XEG.Config.get("hotbarLit") == false then return false end
    return ask(item, "canBeActivated") == true and ask(item, "isActivated") == true
end

local SLOT_MS = 200

-- An item icon centred in a slot. Normal 32 px icons keep their size; bigger icons (such as the large gun
-- pictures of Escape From Zomboid Firearms) shrink to fit the slot, keeping their shape.
function H.drawFit(ui, tex, x, y, w, h, a)
    local tw, th = tex:getWidth(), tex:getHeight()
    if tw <= 0 or th <= 0 then return end
    local room = math.max(8, math.min(w, h) - 8)
    local k = math.min(1, room / tw, room / th)
    local dw, dh = floor(tw * k), floor(th * k)
    ui:drawTextureScaled(tex, x + floor((w - dw) / 2), y + floor((h - dh) / 2), dw, dh, a, 1, 1, 1)
end

function H.slotInfo(hb, i, item, room, now)
    local cache = hb.xegSlots
    if not cache then
        cache = {}
        hb.xegSlots = cache
    end
    local e = cache[i]
    if not e then
        e = {}
        cache[i] = e
    end
    now = now or XEG.now()
    if e.at and e.item == item and e.room == room and e.font == XEG.FONT_S and now >= e.at and now - e.at < SLOT_MS then return e end
    e.at, e.item, e.room, e.font = now, item, room, XEG.FONT_S
    e.key = H.slotKey(hb, i, room)
    if item then
        e.tex = item:getTexture()
        e.equipped = item:isEquipped()
        e.f, e.col = H.itemMeter(item)
        e.ammo, e.ammoCol = H.slotAmmo(item)
        e.ammoW = e.ammo and getTextManager():MeasureStringX(XEG.FONT_S, e.ammo) or 0
        e.lit = H.slotLit(item)
    else
        e.tex, e.equipped, e.f, e.col, e.ammo, e.ammoCol, e.ammoW, e.lit = nil, false, nil, nil, nil, nil, 0, false
    end
    return e
end

function H.slotBadges(hb, e, sx, sy, sw)
    local fh = XEG.fh(XEG.FONT_S)
    local rx = sx + sw - 4
    local ammo, col = e.ammo, e.ammoCol
    if ammo then
        local tw = e.ammoW
        hb:drawText(ammo, rx - tw + 1, sy + 3, 0, 0, 0, 0.6, XEG.FONT_S)
        hb:drawText(ammo, rx - tw, sy + 2, col.r, col.g, col.b, 0.95, XEG.FONT_S)
        rx = rx - tw - 4
    end
    if e.lit then
        local d = math.max(4, floor(fh * 0.4))
        local dy = sy + 2 + floor((fh - d) / 2)
        hb:drawRect(rx - d - 1, dy - 1, d + 2, d + 2, 0.5, 0, 0, 0)
        hb:drawRect(rx - d, dy, d, d, 0.95, T.accentHi.r, T.accentHi.g, T.accentHi.b)
    end
end

local nativeRender = ISHotbar.render

-- Slot reordering (Mod Options hotbarReorder): a slot is a body attachment point, so reordering swaps two
-- entries of the game's own slot list and the slot numbers on the items in them. Nothing is detached or
-- re-attached; the game saves the order in modData "hotbar" (savePosition) as it does for new slots.
function H.reorderOn(hb)
    if not H.enabled() or XEG.Config.get("hotbarReorder") == false then return false end
    if not hb or hb.playerNum ~= 0 then return false end
    if JoypadState and JoypadState.players and JoypadState.players[1] then return false end
    return true
end

-- Every hotbar item points at its own slot (index and slot type), the way the game's reloadIcons and
-- update read it. Swaps only start from, and must end in, this state.
function H.slotsConsistent(hb)
    for i, it in pairs(hb.attachedItems or {}) do
        local slot = hb.availableSlot[i]
        if not slot or it:getAttachedSlot() ~= i or it:getAttachedSlotType() ~= slot.slotType then return false end
    end
    return true
end

-- Whether slots a and b may swap, plus a short reason when not. Slot 1 is the game's Back slot, which the
-- game and other mods expect first, so it stays put. Nothing swaps while an action runs or the game is
-- about to rebuild the slots (clothing change).
-- Items being carried over the hotbar: the game's own drag, or an XEG drag from the item lists.
function H.carried()
    if ISMouseDrag and ISMouseDrag.dragging then
        return ISInventoryPane.getActualItems(ISMouseDrag.dragging)
    end
    local d = XEG.Drag and XEG.Drag.active
    if not d or XEG.Config.get("hotbarDrop") == false then return nil end
    return d.items
end

-- An XEG drag released on a slot attaches the first carried item that slot takes, the same way the
-- game does for its own drag (moved out of a bag first if needed, then the attach animation).
function H.dropOnSlot(hb, items, x, y)
    local i = hb:getSlotIndexAt(x, y)
    local slot = i ~= -1 and hb.availableSlot[i]
    if not slot then return false end
    for _, item in ipairs(items or {}) do
        if item ~= hb.attachedItems[i] and hb:canBeAttached(slot, item) then
            hb:attachItem(item, slot.def.attachments[item:getAttachmentType()], i, slot.def, true)
            return true
        end
    end
    return false
end

function H.canSwap(hb, a, b)
    local sa, sb = hb.availableSlot[a], hb.availableSlot[b]
    if a == b or not sa or not sb then return false end
    if a == 1 or b == 1 or sa.slotType == "Back" or sb.slotType == "Back" then return false, XEG.tr("The back slot stays first") end
    local q = ISTimedActionQueue and ISTimedActionQueue.queues and ISTimedActionQueue.queues[hb.chr]
    if (q and q.queue and #q.queue > 0) or hb.needsRefresh then return false, XEG.tr("Busy, try again") end
    if not H.slotsConsistent(hb) then return false, XEG.tr("Busy, try again") end
    return true
end

function H.swapSlots(hb, a, b)
    if not H.canSwap(hb, a, b) then return false end
    local sa, sb = hb.availableSlot[a], hb.availableSlot[b]
    local ia, ib = hb.attachedItems[a], hb.attachedItems[b]
    hb.availableSlot[a], hb.availableSlot[b] = sb, sa
    if ia then ia:setAttachedSlot(b) end
    if ib then ib:setAttachedSlot(a) end
    hb:reloadIcons()
    if not H.slotsConsistent(hb) then
        hb.availableSlot[a], hb.availableSlot[b] = sa, sb
        if ia then ia:setAttachedSlot(a) end
        if ib then ib:setAttachedSlot(b) end
        hb:reloadIcons()
        hb.xegSlots = nil
        print("[XEG] Hotbar swap undone: the slots did not match the game's state afterwards.")
        return false
    end
    hb:savePosition()
    hb.xegSlots = nil
    -- Same sync the game sends after attaching an item (ISAttachItemHotbar:perform); savePosition already
    -- sends the slot order (transmitModData) in multiplayer.
    if isClient and isClient() and syncItemFields then
        for _, it in ipairs({ ia or false, ib or false }) do
            if it then pcall(syncItemFields, hb.chr, it) end
        end
    end
    return true
end

function H.vertical(hb)
    if not H.enabled() or not hb or hb.playerNum ~= 0 then return false end
    if JoypadState and JoypadState.players and JoypadState.players[1] then return false end
    return XEG.Prefs.get().hotbarVertical == true
end

local nativeSlotAt = ISHotbar.getSlotIndexAt
function ISHotbar:getSlotIndexAt(x, y)
    if not H.vertical(self) then return nativeSlotAt(self, x, y) end
    if x >= 0 and x < self.width and y >= 0 and y < self.height then
        local index = math.floor((y - self.margins) / (self.slotHeight + self.slotPad)) + 1
        return math.min(math.max(index, 1), #self.availableSlot)
    end
    return -1
end
local OFF = XEG.themed({ r = 0.92, g = 0.90, b = 0.86 })
local SHADOW_A = { 0, 0.3, 0.5, 0.7 }

-- The hotbar draws a few hundred shapes a frame, so it talks to its Java element directly (the same calls
-- the game's drawRect/drawText make, minus one Lua call each). Offline tests have no Java element; there
-- the calls go through the Lua wrappers.
local SHIM = {}
function SHIM:DrawTextureScaledColor(_, x, y, w, h, r, g, b, a) SHIM.ui:drawRect(x, y, w, h, a, r, g, b) end
function SHIM:DrawText(font, text, x, y, r, g, b, a) SHIM.ui:drawText(text, x, y, r, g, b, a, font) end
local function jo(ui)
    local j = ui.javaObject
    if j then return j end
    SHIM.ui = ui
    return SHIM
end

local function corners(j, X, Y, w, h, len, th, r, g, b, a)
    if xegCorners and j ~= SHIM and xegCorners(j, X, Y, w, h, len, th, r, g, b, a) then return end -- PZ Butter: XEG-9
    j:DrawTextureScaledColor(nil, X, Y, len, th, r, g, b, a)
    j:DrawTextureScaledColor(nil, X, Y, th, len, r, g, b, a)
    j:DrawTextureScaledColor(nil, X + w - len, Y, len, th, r, g, b, a)
    j:DrawTextureScaledColor(nil, X + w - th, Y, th, len, r, g, b, a)
    j:DrawTextureScaledColor(nil, X, Y + h - th, len, th, r, g, b, a)
    j:DrawTextureScaledColor(nil, X, Y + h - len, th, len, r, g, b, a)
    j:DrawTextureScaledColor(nil, X + w - len, Y + h - th, len, th, r, g, b, a)
    j:DrawTextureScaledColor(nil, X + w - th, Y + h - len, th, len, r, g, b, a)
end
local function brackets(ui, x, y, w, h, len, th, c, a)
    local j = jo(ui)
    -- Resting slots (alpha 0.22) would get a shadow at 10 percent, which can't be seen over the plate shadow.
    if a >= 0.3 then corners(j, x + 1, y + 1, w, h, len, th, 0, 0, 0, a * 0.45) end
    corners(j, x, y, w, h, len, th, c.r, c.g, c.b, a)
end
local function shadowText(ui, txt, x, y, c, a, font)
    local j = jo(ui)
    j:DrawText(font, txt, x + 1, y + 1, 0, 0, 0, a * 0.6)
    j:DrawText(font, txt, x, y, c.r, c.g, c.b, a)
end

function ISHotbar:render()
    if not H.enabled() then
        if self.xegPad then self.slotPad, self.xegPad = self.xegPad, nil end
        if self.xegNoBg then
            self.background, self.xegNoBg = true, nil
            if self.xegBgA then self.backgroundColor.a, self.borderColor.a, self.xegBgA = self.xegBgA[1], self.xegBgA[2], nil end
        end
        return nativeRender(self)
    end
    local hm = H.metrics()
    local pad, mr = hm.slotPad, hm.r
    if self.slotPad ~= pad then
        self.xegPad = self.xegPad or self.slotPad
        self.slotPad = pad
    end
    if not self.xegNoBg then
        self.background, self.xegNoBg = false, true
        if self.backgroundColor and self.borderColor then
            self.xegBgA = { self.backgroundColor.a, self.borderColor.a }
            self.backgroundColor.a, self.borderColor.a = 0, 0
        end
    end
    if (self.playerNum > 0) or JoypadState.players[self.playerNum + 1] then
        self:setVisible(false)
    end
    local over = self:getSlotIndexAt(self:getMouseX(), self:getMouseY())
    local sd = self.xegSlotDrag
    if sd and not sd.active then sd = nil end
    local dragged = nil
    local carried = H.carried()
    if carried and over ~= -1 then
        local slot = self.availableSlot[over]
        for _, item in ipairs(carried) do
            if self:canBeAttached(slot, item) then dragged = item break end
        end
    end
    local m, sw, sh = self.margins, self.slotWidth, self.slotHeight
    local vert = H.vertical(self)
    local sx = m + 1
    local shadowA = SHADOW_A[XEG.Config.get("hotbarShadow") or 3] or 0.5
    local stex = shadowA > 0 and XEG.tex("hud_shadow")
    if stex then
        local n = 0
        for _ in pairs(self.availableSlot) do n = n + 1 end
        if n > 0 then
            local e = math.floor(16 * hm.s)
            local tw = n * (vert and sh or sw) + (n - 1) * self.slotPad
            if vert then
                self:drawTextureScaled(stex, sx - e, m + 1 - e, sw + 2 * e, tw + 2 * e, shadowA, 0, 0, 0)
            else
                self:drawTextureScaled(stex, sx - e, m + 1 - e, tw + 2 * e, sh + 2 * e, shadowA, 0, 0, 0)
            end
        end
    end
    local len = math.floor(sw * 0.16)
    local now = XEG.now()
    local leftSide = vert and (self:getX() + self.width / 2 > getCore():getScreenWidth() / 2)
    for i, slot in pairs(self.availableSlot) do
        local sy = m + 1
        if vert then sx, sy = m + 1, m + 1 + (i - 1) * (sh + self.slotPad) end
        local item = self.attachedItems[i]
        local c, a, th = OFF, 0.22, 1
        if sd then
            if i == sd.from then
                item = nil
            elseif i == over and H.canSwap(self, sd.from, over) then
                item = self.attachedItems[sd.from]
                c, a, th = T.accent, 0.95, 2
            elseif i == over then
                c, a = T.critical, 0.95
            end
        elseif i == over then
            if dragged then item = dragged end
            if carried and not dragged then c, a = T.critical, 0.95 else a = 0.85 end
            local name = getTextOrNull("IGUI_HotbarAttachment_" .. slot.slotType) or slot.name
            local hi = self.attachedItems[i]
            if hi then
                local f, _, kind = H.itemMeter(hi)
                name = (XEG.try(function() return hi:getDisplayName() end) or name)
                if f then name = name .. "  " .. XEG.DOT .. "  " .. kind .. " " .. floor(f * 100 + 0.5) .. "%" end
            end
            local tw = getTextManager():MeasureStringX(XEG.FONT_S, name)
            local fh = getTextManager():getFontHeight(XEG.FONT_S)
            if vert then
                local lx = leftSide and (-tw - 10) or (self.width + 10)
                local ly = sy + (sh - fh) / 2
                shadowText(self, name, lx, ly, OFF, 0.95, XEG.FONT_S)
                self:drawRect(lx, ly + fh + 2, tw, 1, 0.8, T.accent.r, T.accent.g, T.accent.b)
            else
                local lx = sx + (sw - tw) / 2
                shadowText(self, name, lx, -fh - 6, OFF, 0.95, XEG.FONT_S)
                self:drawRect(lx, -4, tw, 1, 0.8, T.accent.r, T.accent.g, T.accent.b)
            end
        elseif item == dragged then
            item = nil
        end
        local info = H.slotInfo(self, i, item, sw - 8, now)
        if item then
            local tex = info.tex
            if tex then H.drawFit(self, tex, sx, sy, sw, sh, 1) end
            if info.equipped and c == OFF then c, a, th = T.accentHi, 0.95, 2 end
            local f, col = info.f, info.col
            if f then
                local inset = math.max(4, floor(sw * 0.18))
                meter(self, sx + inset, sy + sh - math.max(4, floor(sh * 0.12)), sw - inset * 2, f, col, mr)
            end
        elseif slot.texture then
            self:drawTexture(slot.texture, sx + (sw - slot.texture:getWidth()) / 2, sy + (sh - slot.texture:getHeight()) / 2, i == over and 0.75 or 0.42, 1, 1, 1)
        end
        brackets(self, sx, sy, sw, sh, len, th, c, a)
        shadowText(self, info.key, sx + 4, sy + 2, OFF, item and 0.5 or 0.32, XEG.FONT_S)
        if item then H.slotBadges(self, info, sx, sy, sw) end
        sx = sx + sw + self.slotPad
    end
    -- Hover labels (only when the mouse is over a slot, so no helpers are built on other frames).
    if over ~= -1 then
        local fhS = getTextManager():getFontHeight(XEG.FONT_S)
        local function slotXY(i)
            if vert then return m + 1, m + 1 + (i - 1) * (sh + self.slotPad) end
            return m + 1 + (i - 1) * (sw + self.slotPad), m + 1
        end
        -- Labels sit outside the bar (never over a slot): above it, or below when the bar is at the top of
        -- the screen, and pulled in from the screen edges.
        local absX, absY = self:getAbsoluteX(), self:getAbsoluteY()
        local scrW, scrH = getCore():getScreenWidth(), getCore():getScreenHeight()
        local function fitX(lx, tw) return XEG.clamp(lx, 4 - absX, math.max(4 - absX, scrW - absX - tw - 4)) end
        local function outY(line)
            local up = -(fhS + 6) * line
            if absY + up >= 2 then return up end
            return self.height + 6 + (fhS + 6) * (line - 1)
        end
        local function above(i, text, col)
            local tx, ty = slotXY(i)
            local tw = getTextManager():MeasureStringX(XEG.FONT_S, text)
            if vert then
                local lx = leftSide and (-tw - 10) or (self.width + 10)
                shadowText(self, text, lx, ty + (sh - fhS) / 2, col, 0.95, XEG.FONT_S)
            else
                shadowText(self, text, fitX(tx + (sw - tw) / 2, tw), outY(1), col, 0.95, XEG.FONT_S)
            end
        end
        if sd and over ~= -1 and over ~= sd.from then
            local ok, why = H.canSwap(self, sd.from, over)
            if ok then above(over, XEG.tr("Swap with slot %s", H.slotKey(self, sd.from, 99)), T.accentHi)
            elseif why then above(over, why, T.critical) end
        elseif not sd and over ~= -1 and not carried and H.reorderOn(self) and XEG.Hints and XEG.Hints.on()
            and not XEG.Hints.seen("hotbar") then
            local tip = XEG.tr(XEG.Hints.HOTBAR)
            local tw = getTextManager():MeasureStringX(XEG.FONT_S, tip)
            if vert then
                local _, ty = slotXY(over)
                local lx = leftSide and (-tw - 10) or (self.width + 10)
                shadowText(self, tip, lx, ty + (sh - fhS) / 2 + fhS + 4, OFF, 0.7, XEG.FONT_S)
            else
                shadowText(self, tip, fitX((self.width - tw) / 2, tw), outY(2), OFF, 0.7, XEG.FONT_S)
            end
        end
    end
    if sd then
        local it = self.attachedItems[sd.from]
        local tex = it and XEG.try(function() return it:getTexture() end)
        local mx, my = self:getMouseX(), self:getMouseY()
        if tex then
            H.drawFit(self, tex, mx - sw / 2, my - sh / 2, sw, sh, 0.75)
        else
            brackets(self, mx - sw / 2, my - sh / 2, sw, sh, len, 1, T.accent, 0.6)
        end
    end
end

local PAD = 10
XEGHudPanel = XEGBase:derive("XEGHudPanel")

function XEGHudPanel:new(side)
    local o = XEGBase.new(self, -10000, 0, 10, 10)
    o.side = side
    o.at = -1e9
    return o
end

local function layoutId(side)
    if side == "left" then return "hud_needs" end
    if side == "held" then return "hud_held" end
    return "hud_weapon"
end

local function legacy(side)
    local d = XEG.Prefs.get()
    return d.hud and d.hud[side]
end

local function dropLegacy(side)
    local d = XEG.Prefs.get()
    if d.hud then d.hud[side] = nil end
end

function XEGHudPanel:savedPos(w, h)
    local L = XEG.Layout
    if not L then return nil end
    local id = layoutId(self.side)
    local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
    local old = legacy(self.side)
    if old and not L.entry(id) and type(old.fx) == "number" and type(old.fy) == "number" then
        L.migrate(id, old.fx * sw - w / 2, old.fy * sh - h / 2, w, h, self.s)
        dropLegacy(self.side)
        XEG.Prefs.save()
    end
    local e = L.entry(id)
    if not e then return nil end
    return XEG.clamp(floor(e.fx * math.max(0, sw - w) + 0.5), 0, math.max(0, sw - w)),
        XEG.clamp(floor(e.fy * math.max(0, sh - h) + 0.5), 0, math.max(0, sh - h))
end

function XEGHudPanel:onMouseDown(x, y)
    if XEG.Config.get("hudLocked") == true then return true end
    self.drag = { dx = getMouseX() - self:getAbsoluteX(), dy = getMouseY() - self:getAbsoluteY(), moved = false }
    self:setCapture(true)
    return true
end

function XEGHudPanel:dragTo()
    local d = self.drag
    if not d then return end
    local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
    local x = XEG.clamp(getMouseX() - d.dx, 0, sw - self.width)
    local y = XEG.clamp(getMouseY() - d.dy, 0, sh - self.height)
    if math.abs(x - self.x) + math.abs(y - self.y) > 2 then d.moved = true end
    if d.moved then self:setX(x) self:setY(y) end
end

function XEGHudPanel:onMove() if self.drag then self:dragTo() end end
function XEGHudPanel:onMoveOutside() if self.drag then self:dragTo() end end

function XEGHudPanel:onMouseUp()
    if self.drag then
        local moved = self.drag.moved
        self.drag = nil
        self:setCapture(false)
        if moved and XEG.Layout then
            XEG.Layout.commit(layoutId(self.side), self:getX(), self:getY(), self.width, self.height, self.s)
        end
    end
    return true
end
XEGHudPanel.onMouseUpOutside = XEGHudPanel.onMouseUp

local function forget(side)
    for _, panel in ipairs({ H.left, H.right, H.heldPanel }) do panel.pc = nil end
    dropLegacy(side)
    if XEG.Layout then XEG.Layout.reset(layoutId(side)) else XEG.Prefs.save() end
end

function XEGHudPanel:onRightMouseUp()
    local menu = ISContextMenu.get(0, getMouseX(), getMouseY())
    if not menu then return true end
    local panel = self
    local placed = (XEG.Layout and XEG.Layout.entry(layoutId(self.side))) or legacy(self.side)
    local opt = menu:addOption(XEG.tr("Reset position"), panel, function() forget(panel.side) end)
    if opt and not placed then opt.notAvailable = true end
    if XEG.MiniHealth then
        menu:addOption(XEG.MiniHealth.isShown() and XEG.tr("Hide mini health window") or XEG.tr("Show mini health window"), panel,
            function() XEG.MiniHealth.toggle() end)
    end
    if XEG.Compass and XEG.Compass.enabled() then
        menu:addOption(XEG.Compass.isShown() and XEG.tr("Hide compass") or XEG.tr("Show compass"), panel, function() XEG.Compass.toggle() end)
    end
    local hbOpt = menu:addOption(XEG.tr("Reset hotbar position"), panel, function() H.resetHotbar() end)
    if hbOpt and not (XEG.Layout and XEG.Layout.entry("hotbar")) then hbOpt.notAvailable = true end
    menu:addOption(XEG.tr("Reset all HUD panels"), panel, function() forget("left") forget("right") forget("held") H.resetHotbar() end)
    return true
end

local PLACE_MS = 200

function XEGHudPanel:place()
    local hb = getPlayerHotbar and getPlayerHotbar(0)
    local open = XEG.isOpen()
    local now = XEG.now()
    local c = self.pc
    if c and not self.drag and c.hb == hb and c.open == open and now >= c.at and now - c.at < PLACE_MS
        and (not hb or (c.hx == hb.x and c.hy == hb.y and c.hw == hb.width and c.hh == hb.height and c.vis == hb:getIsVisible())) then
        return c.p
    end
    if not c then
        c = {}
        self.pc = c
    end
    c.at, c.hb, c.open = now, hb, open
    if hb then c.hx, c.hy, c.hw, c.hh, c.vis = hb.x, hb.y, hb.width, hb.height, hb:getIsVisible() end
    c.p = self:placeNow()
    return c.p
end

function XEGHudPanel:placeNow()
    if self.side == "held" then return self:placeHeld() end
    local hb = getPlayerHotbar and getPlayerHotbar(0)
    local p = getSpecificPlayer(0)
    local part = XEG.Config.get(self.side == "left" and "hudNeeds" or "hudWeapon") ~= false
    if not H.enabled() or not part or not hb or not hb:getIsVisible() or not p or p:isDead() or XEG.isOpen() then
        if self.x ~= -10000 then self:setX(-10000) end
        return nil
    end
    local m = H.metrics()
    self.s, self.k, self.big, self.c = m.s, m.k, m.big, m.c
    local gap = floor(12 * self.s * m.c)
    local h = math.max(hb.slotHeight + 2, floor((hb.slotHeight + hb.margins * 2 + 2) * m.k * m.r))
    local top = hb.y + hb.margins + 1 + hb.slotHeight - h
    local w = self.side == "left" and floor(200 * self.s * m.c) or (self.needW or floor(240 * self.s * m.c))
    local x = self.side == "left" and (hb.x - gap - w) or (hb.x + hb.width + gap)
    if H.vertical(hb) then
        local onRight = hb.x + hb.width / 2 > getCore():getScreenWidth() / 2
        x = onRight and (hb.x - gap - w) or (hb.x + hb.width + gap)
        top = self.side == "left" and (hb.y + hb.height - h) or hb.y
    end
    if self.drag then return p end
    local sx, sy = self:savedPos(w, h)
    if sx then x, top = sx, sy end
    self.detached = sx ~= nil
    if self.x ~= x or self.y ~= top or self.width ~= w or self.height ~= h then
        self:setX(x) self:setY(top) self:setWidth(w) self:setHeight(h)
    end
    return p
end

function XEGHudPanel:placeHeld()
    local hb = getPlayerHotbar and getPlayerHotbar(0)
    local p = getSpecificPlayer(0)
    local function hide() if self.x ~= -10000 then self:setX(-10000) end return nil end
    if not H.enabled() or XEG.Config.get("hudHeld") == false or not hb or not hb:getIsVisible() or not p or p:isDead() or XEG.isOpen() then
        return hide()
    end
    local now = XEG.now()
    if now - self.at > 250 then
        self.at = now
        self.items = H.held(p)
    end
    local n = #(self.items or {})
    if n == 0 then return hide() end
    local m = H.metrics()
    self.s, self.k, self.big, self.c = m.s, m.k, m.big, m.c
    local s = self.s
    local pad = floor(PAD * s)
    self.rowH = math.max(floor(34 * s), XEG.fh(XEG.FONT_S) + floor(14 * s))
    self.rowGap = floor(6 * s)
    local w = floor(230 * s * m.c)
    local h = pad * 2 + n * self.rowH + (n - 1) * self.rowGap
    local gap = floor(8 * s * m.c)
    local x, y
    local R = H.right
    if R and R.x ~= -10000 and R.height > 0 then
        x, y = R.x + R.width - w, R.y - gap - h
    else
        local hgap = floor(12 * s * m.c)
        local top = hb.y + hb.margins + 1 + hb.slotHeight - math.max(hb.slotHeight + 2, floor((hb.slotHeight + hb.margins * 2 + 2) * m.k * m.r))
        x, y = hb.x + hb.width + hgap, top - gap - h
    end
    if self.drag then return p end
    local sx, sy = self:savedPos(w, h)
    if sx then x, y = sx, sy end
    local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
    x = XEG.clamp(x, 0, math.max(0, sw - w))
    y = XEG.clamp(y, 0, math.max(0, sh - h))
    if self.x ~= x or self.y ~= y or self.width ~= w or self.height ~= h then
        self:setX(x) self:setY(y) self:setWidth(w) self:setHeight(h)
    end
    return p
end

function XEGHudPanel:drawHeld()
    local s, w, h = self.s, self.width, self.height
    self:plate(w, h)
    local pad = floor(PAD * s)
    local S = XEG.FONT_S
    local rowH, rowGap = self.rowH, self.rowGap
    local ic = rowH - floor(4 * s)
    local my = self:getMouseY()
    for i, e in ipairs(self.items or {}) do
        local y = pad + (i - 1) * (rowH + rowGap)
        if e.tex then
            self:drawTextureScaledAspect(e.tex, pad + 1, y + 3, ic, ic, self:A(0.45), 0, 0, 0)
            self:drawTextureScaledAspect(e.tex, pad, y + 2, ic, ic, self:A(1), 1, 1, 1)
        end
        local tx = pad + ic + floor(10 * s)
        local cw = w - pad - tx
        -- Text sizes for this row, worked out once per refresh of the row (every 250 ms) and size change.
        local m = e.m
        if not m or m.s ~= s or m.w ~= w or m.font ~= S then
            m = { s = s, w = w, font = S }
            local valW = XEG.tw(S, e.value)
            m.valX = w - pad - valW
            m.name = XEG.fit(S, e.name, cw - valW - floor(8 * s))
            if e.sub then
                m.subT = e.kind == "fluid" and e.sub or XEG.tr(e.sub)
                m.subW = TY.width("meta", s, m.subT) + floor(8 * s)
            end
            e.m = m
        end
        local ty = y + floor((rowH - XEG.fh(S) - floor(8 * s)) / 2)
        local low = e.f <= 0.15
        self:textS(m.name, tx, ty, OFFW, S, 0.9)
        self:textS(e.value, m.valX, ty, low and T.critical or e.col, S, 0.95)
        local by = ty + XEG.fh(S) + floor(5 * s)
        local subW = 0
        if e.sub then
            subW = m.subW
            local on = e.sub == "On"
            self:typeC(m.subT, w - pad, by + 1, "meta", on and T.accentHi or OFFW, on and 1 or 0.55, "right")
        end
        self:hairline(tx, by, cw - subW, e.f, low and T.critical or e.col, 0.95)
        if self.inside and my >= y and my < y + rowH then
            local lines = { e.name, e.kind == "fluid" and XEG.tr("Contents: %s", e.value) or XEG.tr("Battery: %s", e.value) }
            if e.sub then lines[#lines + 1] = e.kind == "fluid" and e.sub or (e.sub == "On" and XEG.tr("Light on") or XEG.tr("Light off")) end
            XEG.setTip(nil, self:getAbsoluteX(), self:getAbsoluteY() - floor(4 * s), nil, { lines = lines, v2 = true })
        end
    end
end

function XEGHudPanel:prerender()
    local p = self:place()
    if not p then return end
    if self.side == "held" then self:drawHeld() return end
    local now = XEG.now()
    if now - self.at > 250 then
        self.at = now
        if self.side == "left" then
            local St = XEG.Status
            self.rows = { St.indicator(p, "health"), St.indicator(p, "thirst"), St.indicator(p, "hunger") }
        else

            local d = XEG.Weapon.read(p)
            local function weapon(e) return e and instanceof(e.item, "HandWeapon") and e or nil end
            self.wep = weapon(d.primary) or weapon(d.secondary)
            self.needW = self:weaponWidth()
        end
    end
    if self.side == "left" then self:drawNeeds() else self:drawWeapon() end
end

local ICON = { thirst = "hud_thirst", health = "hud_health", hunger = "hud_hunger" }

function XEGHudPanel:hairline(x, y, w, f, c, a, th)
    th = th or math.max(2, floor(2 * self.s))
    self:rect(x, y, w, th, T.void, 0.45)
    self:rect(x, y, w, th, OFFW, 0.16)
    if f > 0 then
        local fw = math.max(1, floor(w * f))
        self:rect(x + 1, y + 1, fw, th, T.void, 0.5)
        self:rect(x, y, fw, th, c, a or 0.95)
    end
end

local FADE_A = { 0.15, 0.55, 1, 1, 0.55, 0.15 }
local DIV_A = { 0.05, 0.16, 0.16, 0.05 }
local WHITE = { r = 1, g = 1, b = 1 }

function XEGHudPanel:fadeLine(x, y, w, c, a)
    local seg = floor(w / 6)
    for i = 1, 6 do self:rect(x + (i - 1) * seg, y, i == 6 and (w - 5 * seg) or seg, 1, c, a * FADE_A[i]) end
end

function XEGHudPanel:plate(w, h)
    local s = self.s
    local sh = XEG.tex("hud_shadow")
    if sh then
        local m = floor(16 * s)
        local sa = SHADOW_A[XEG.Config.get("hudShadow") or 3] or 0.5
        if sa > 0 then self:drawTextureScaled(sh, -m, -m, w + 2 * m, h + 2 * m, self:A(sa), 0, 0, 0) end
    end
    local L, ac = floor(10 * s), T.accent
    local x = self.side == "left" and 0 or (w - 1)
    local dx = self.side == "left" and 0 or -(L - 1)

    local y0, y1 = 0, h
    self:rect(x + dx, y0, L, 1, ac, 0.8) self:rect(x, y0, 1, L, ac, 0.8)
    self:rect(x + dx, y1 - 1, L, 1, ac, 0.8) self:rect(x, y1 - L, 1, L, ac, 0.8)
end

function XEGHudPanel:drawNeeds()
    local s, w, h = self.s, self.width, self.height
    self:plate(w, h)
    local pad = floor(PAD * s)
    local ih = h - 2 * pad
    local rowH = ih / 3
    local ic = math.min(floor(19 * s), floor(rowH * 0.85))
    local bx = pad + ic + floor(11 * s)
    local bw = w - pad - bx
    local mx, my = self:getMouseX(), self:getMouseY()
    for i, r in ipairs(self.rows or {}) do
        local y = pad + floor((i - 1) * rowH)
        local cy = pad + floor((i - 0.5) * rowH)
        local warn = r.level > 0
        local col = warn and XEG.Status.levelColor(r.level, false) or OFFW
        local tex = XEG.tex(ICON[r.id])
        if tex then
            self:drawTextureScaledAspect(tex, pad + 1, cy - floor(ic / 2) + 1, ic, ic, self:A(0.4), 0, 0, 0)
            self:drawTextureScaledAspect(tex, pad, cy - floor(ic / 2), ic, ic, self:A(warn and 1 or 0.92), col.r, col.g, col.b)
        end
        local bth = math.max(3, floor(3 * s))
        self:hairline(bx, cy - floor(bth / 2), bw, r.kind == "need" and (1 - (r.f or 0)) or (r.f or 0), warn and col or OFFW, warn and 1 or 0.97, bth)
        if self.inside and my >= y and my < y + rowH then
            XEG.setTip(nil, self:getAbsoluteX(), self:getAbsoluteY() - floor(4 * s), nil,
                { lines = { r.label .. ": " .. r.state .. (r.exact and ("  (" .. r.exact .. ")") or ""),
                    XEG.tr("Bar shows what's left.") }, v2 = true })
        end
    end
end

function XEGHudPanel:wLayout()
    local hb = getPlayerHotbar and getPlayerHotbar(0)
    local s, h = self.s, self.height > 10 and self.height or (hb and hb.height or 82)
    local lo = self.lo
    if lo and lo.h == h and lo.s == s and lo.big == self.big and lo.fs == XEG.FONT_S and lo.fm == XEG.FONT_M and lo.fl == XEG.FONT_L then return lo end
    local pad = floor(PAD * s)
    local stage = h - 2 * pad
    local tx = pad + stage + floor(12 * s)
    local S = self.big and XEG.FONT_M or XEG.FONT_S
    local A = self.big and XEG.FONT_L or XEG.FONT_M
    local th = math.max(2, floor(2 * s))
    local gap = floor(3 * s)
    local room = h - 2 * pad
    if XEG.fh(S) + XEG.fh(A) + th + 2 * gap > room then A = XEG.FONT_M end
    if XEG.fh(S) + XEG.fh(A) + th + 2 * gap > room then A = XEG.FONT_S end
    lo = { pad = pad, stage = stage, tx = tx, S = S, A = A, th = th, gap = gap,
        h = h, s = s, big = self.big, fs = XEG.FONT_S, fm = XEG.FONT_M, fl = XEG.FONT_L }
    self.lo = lo
    return lo
end

function XEGHudPanel:weaponWidth()
    local Lo = self:wLayout()
    local e = self.wep
    local name = e and e.name or XEG.tr("Unarmed")
    local pct = e and e.cond and (floor(e.cond * 100 + 0.5) .. "%") or ""
    local want = Lo.tx + XEG.tw(Lo.S, name) + floor(14 * self.s) + XEG.tw(Lo.S, pct) + Lo.pad
    local c = self.c or 1
    return math.max(floor(240 * self.s * c), math.min(want, floor(380 * self.s * c)))
end

function XEGHudPanel:part(txt, x, y, c, font, a)
    self:textS(txt, x, y, c, font, a)
    return x + XEG.tw(font, txt)
end

function XEGHudPanel:drawWeapon()
    local s, w, h = self.s, self.width, self.height
    local e = self.wep
    self:plate(w, h)
    local Lo = self:wLayout()
    local pad, st, tx = Lo.pad, Lo.stage, Lo.tx
    local cw = w - pad - tx

    local sx, sy = pad, pad
    if e and e.tex then
        local sz = floor(st * 0.86)
        local ix, iy = sx + floor((st - sz) / 2), sy + floor((st - sz) / 2) - floor(2 * s)
        self:rect(sx + floor(st * 0.2), sy + st - floor(3 * s), floor(st * 0.6), floor(3 * s), T.void, 0.35)
        self:drawTextureScaledAspect(e.tex, ix + 1, iy + 2, sz, sz, self:A(0.5), 0, 0, 0)
        local tint = e.broken and T.critical or WHITE
        self:drawTextureScaledAspect(e.tex, ix, iy, sz, sz, self:A(e.broken and 0.6 or 1), tint.r, tint.g, tint.b)
        self:fadeLine(sx, sy + st, st, T.accent, 0.9)
    else
        local L = floor(st * 0.2)
        self:rect(sx, sy, L, 1, OFFW, 0.25) self:rect(sx, sy, 1, L, OFFW, 0.25)
        self:rect(sx + st - L, sy + st - 1, L, 1, OFFW, 0.25) self:rect(sx + st - 1, sy + st - L, 1, L, OFFW, 0.25)
    end

    local dx = tx - floor(6 * s)
    for i, a in ipairs(DIV_A) do
        self:rect(dx, sy + (i - 1) * floor(st / 4), 1, floor(st / 4), OFFW, a)
    end

    local S, A, th, gap = Lo.S, Lo.A, Lo.th, Lo.gap
    local blockH = XEG.fh(S) + gap + XEG.fh(A) + gap + th
    local y0 = floor((h - blockH) / 2)
    local pct = e and e.cond and (floor(e.cond * 100 + 0.5) .. "%") or nil
    local pw = pct and (XEG.tw(S, pct) + floor(10 * s)) or 0
    self:textS(XEG.fit(S, e and e.name or XEG.tr("Unarmed"), cw - pw), tx, y0, OFFW, S, e and 0.9 or 0.42)
    if pct then
        self:textS(pct, w - pad - XEG.tw(S, pct), y0, e.cond and duraColor(e.cond) or OFFW, S, 0.7)
    end
    local ay = y0 + XEG.fh(S) + gap
    local by = ay + XEG.fh(A) + gap
    if not e then
        self:rect(tx, by, cw, th, OFFW, 0.10)
        return
    end
    local amid = ay + floor(XEG.fh(A) / 2)
    local x = tx
    if e.ranged then
        local note, col = nil, OFFW
        if e.jammed then note, col = XEG.tr("JAM"), T.critical
        elseif not e.hasMag then note, col = XEG.tr("NO MAG"), T.warning or T.fair
        elseif e.ammo == 0 then col = T.warning or T.fair end
        x = self:part(tostring(e.hasMag and e.ammo or 0), x, ay, col, A, 1)
        x = self:part(" / ", x, ay, OFFW, A, 0.32)
        x = self:part(tostring(e.maxAmmo), x, ay, OFFW, A, 0.6)
        if e.chambered then self:textS("+1", x + floor(4 * s), ay + XEG.fh(A) - XEG.fh(S) - floor(2 * s), T.accentHi, S, 0.95) end
        if note then self:typeC(note, w - pad, amid, "meta", col, 1, "right") end
    else
        local dw = floor(XEG.tw(A, "00") * 0.7)
        local dth = math.max(1, floor(2 * s))
        self:rect(x + 1, amid + 1, dw, dth, T.void, 0.4) self:rect(x, amid, dw, dth, OFFW, 0.45)
        x = x + dw
        x = self:part(" / ", x, ay, OFFW, A, 0.25)
        self:rect(x + 1, amid + 1, dw, dth, T.void, 0.4) self:rect(x, amid, dw, dth, OFFW, 0.45)
    end
    if e.cond then
        self:hairline(tx, by, cw, XEG.clamp(e.cond, 0, 1), duraColor(e.cond), 0.95)
        if self.inside then
            XEG.setTip(nil, self:getAbsoluteX(), self:getAbsoluteY() - floor(4 * s), nil,
                { lines = { e.name, e.broken and XEG.tr("Condition %s  (broken)", pct) or XEG.tr("Condition %s", pct) }, v2 = true })
        end
    else
        self:rect(tx, by, cw, th, OFFW, 0.10)
    end
end

local HOTBAR = "hotbar"

function H.hotbarMovable(hb)
    if not H.enabled() or XEG.Config.get("hotbarMove") == false then return false end
    if not hb or hb.playerNum ~= 0 then return false end
    if JoypadState and JoypadState.players and JoypadState.players[1] then return false end
    return true
end

local nativeSize = ISHotbar.setSizeAndPosition
function ISHotbar:setSizeAndPosition()
    nativeSize(self)
    if H.vertical(self) then
        local n = #self.availableSlot
        local w = self.slotWidth + self.margins * 2 + 2
        local h = n * self.slotHeight + math.max(0, n - 1) * self.slotPad + self.margins * 2 + 2
        if self.width ~= w then self:setWidth(w) end
        if self.height ~= h then self:setHeight(h) end
        local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
        self:setX(sw - w - floor(24 * H.metrics().s))
        self:setY(floor((sh - h) / 2))
    elseif self.xegVert then
        self:setHeight(self.slotHeight + self.margins * 2 + 2)
    end
    self.xegVert = H.vertical(self)
    if not H.hotbarMovable(self) then return end
    local m = self.xegMove
    if m and m.active then
        self:setX(m.x) self:setY(m.y)
        return
    end
    local L = XEG.Layout
    local e = L and L.entry(HOTBAR)
    if not e then return end
    local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
    self:setX(floor(e.fx * math.max(0, sw - self.width) + 0.5))
    self:setY(floor(e.fy * math.max(0, sh - self.height) + 0.5))
end

local nativeDown, nativeUp, nativeUpOut = ISHotbar.onMouseDown, ISHotbar.onMouseUp, ISHotbar.onMouseUpOutside
local nativeMove, nativeMoveOut = ISHotbar.onMouseMove, ISHotbar.onMouseMoveOutside

function ISHotbar:onMouseDown(x, y)
    self.xegMove = nil
    self.xegSlotDrag = nil
    local carrying = ISMouseDrag and ISMouseDrag.dragging
    local shift = isShiftKeyDown and isShiftKeyDown()
    local reorder = H.reorderOn(self)
    if reorder and not shift and not carrying then
        local i = self:getSlotIndexAt(x, y)
        if i ~= -1 and self.availableSlot[i] then
            self.xegSlotDrag = { from = i, mx = getMouseX(), my = getMouseY() }
        end
    elseif H.hotbarMovable(self) and XEG.Config.get("hudLocked") ~= true and not carrying then
        self.xegMove = { mx = getMouseX(), my = getMouseY(), ox = self:getX(), oy = self:getY() }
    end
    if nativeDown then return nativeDown(self, x, y) end
    return true
end

local function pinPanels()
    local L = XEG.Layout
    if not L then return end
    for _, p in ipairs({ H.left, H.right, H.heldPanel }) do
        if p and p.x ~= -10000 and p.width > 0 and p.height > 0 and not L.entry(layoutId(p.side)) and not legacy(p.side) then
            L.commit(layoutId(p.side), p:getX(), p:getY(), p.width, p.height, p.s or 1)
        end
    end
end

local function trackSlot(self)
    local d = self.xegSlotDrag
    if not d or d.active then return end
    local dx, dy = getMouseX() - d.mx, getMouseY() - d.my
    if dx * dx + dy * dy < 64 then return end
    d.active = true
    self:setCapture(true)
end

local function trackMove(self)
    trackSlot(self)
    local m = self.xegMove
    if not m then return end
    local dx, dy = getMouseX() - m.mx, getMouseY() - m.my
    if not m.active then
        if dx * dx + dy * dy < 64 then return end
        m.active = true
        pinPanels()
        self:setCapture(true)
    end
    local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
    m.x = XEG.clamp(m.ox + dx, 0, math.max(0, sw - self.width))
    m.y = XEG.clamp(m.oy + dy, 0, math.max(0, sh - self.height))
    self:setX(m.x) self:setY(m.y)
end

function ISHotbar:onMouseMove(dx, dy)
    trackMove(self)
    if nativeMove then return nativeMove(self, dx, dy) end
end

function ISHotbar:onMouseMoveOutside(dx, dy)
    trackMove(self)
    if nativeMoveOut then return nativeMoveOut(self, dx, dy) end
end

local function finishMove(self)
    local m = self.xegMove
    self.xegMove = nil
    if not (m and m.active) then return false end
    self:setCapture(false)
    if XEG.Layout then XEG.Layout.commit(HOTBAR, m.x, m.y, self.width, self.height, 1) end
    if XEG.Hints and H.reorderOn(self) then XEG.Hints.done("hotbar") end
    return true
end

-- A slot drag that moved never activates a slot: dropped on another slot it swaps, anywhere else it is
-- dropped. A press that didn't move is a normal click.
local function finishSlot(self, x, y, inside)
    local d = self.xegSlotDrag
    self.xegSlotDrag = nil
    if not (d and d.active) then return false end
    self:setCapture(false)
    if inside then
        local to = self:getSlotIndexAt(x, y)
        if to ~= -1 and to ~= d.from and H.swapSlots(self, d.from, to) and XEG.Hints then XEG.Hints.done("hotbar") end
    end
    return true
end

function ISHotbar:onMouseUp(x, y)
    local D = XEG.Drag
    if D and D.active then
        local items = D.active.items
        D.cancel()
        if XEG.Config.get("hotbarDrop") ~= false then
            local ok, r = pcall(H.dropOnSlot, self, items, x, y)
            if not ok then print("[XEG] drop on the hotbar failed: " .. tostring(r)) end
            XEG.markDirty()
        end
        return true
    end
    if finishSlot(self, x, y, true) then return true end
    if finishMove(self) then return true end
    return nativeUp(self, x, y)
end

function ISHotbar:onMouseUpOutside(x, y)
    if finishSlot(self, x, y, false) then return true end
    if finishMove(self) then return true end
    if nativeUpOut then return nativeUpOut(self, x, y) end
end

function H.resetHotbar()
    if XEG.Layout then XEG.Layout.reset(HOTBAR) end
end

function H.setVertical(on)
    pinPanels()
    if XEG.Layout then XEG.Layout.reset(HOTBAR) end
    XEG.Prefs.get().hotbarVertical = on and true or nil
    XEG.Prefs.save()
    local hb = getPlayerHotbar and getPlayerHotbar(0)
    if hb then hb:setSizeAndPosition() end
end

XEGHudMenuBtn = XEGBase:derive("XEGHudMenuBtn")

function XEGHudMenuBtn:new()
    local o = XEGBase.new(self, -10000, 0, 20, 20)
    o.show = 0
    o.linger = 0
    return o
end

local function hideBtn(self)
    self.show = 0
    if self.x ~= -10000 then self:setX(-10000) end
end

function XEGHudMenuBtn:prerender()
    local hb = getPlayerHotbar and getPlayerHotbar(0)
    local p = getSpecificPlayer(0)
    if not H.enabled() or not hb or not hb:getIsVisible() or not p or p:isDead() or XEG.isOpen()
        or (JoypadState and JoypadState.players and JoypadState.players[1]) then
        return hideBtn(self)
    end
    local s = H.metrics().s
    local sz = math.max(16, floor(17 * s))
    local x = hb.x + hb.width - sz - floor(4 * s)
    local y = math.max(0, hb.y - sz - floor(4 * s))
    local mx, my = getMouseX(), getMouseY()
    local overHb = mx >= hb.x and mx < hb.x + hb.width and my >= hb.y and my < hb.y + hb.height
    local overMe = self.x ~= -10000 and mx >= x and mx < x + sz and my >= y and my < y + sz
    local now = XEG.now()
    if overHb or overMe or self.menuOpen then self.linger = now + 900 end
    if self.menuOpen then
        local menu = self.menu
        if not menu or not XEG.try(function() return menu:getIsVisible() end) then self.menuOpen, self.menu = false, nil end
    end
    local want = now < self.linger and 1 or 0
    self.show = self.show + (want - self.show) * 0.3
    if want == 0 and self.show < 0.03 then return hideBtn(self) end
    if self.x ~= x or self.y ~= y or self.width ~= sz then
        self:setX(x) self:setY(y) self:setWidth(sz) self:setHeight(sz)
    end
    local k = self.show
    local hot = overMe or self.menuOpen
    self:rect(0, 0, sz, sz, T.void, 0.6 * k)
    self:border(0, 0, sz, sz, hot and T.accent or T.line, (hot and 0.8 or 0.4) * k)
    local tex = XEG.tex("nav_more")
    local pad = math.max(3, floor(3 * s))
    local c = hot and T.accentHi or T.text2
    if tex then self:drawTextureScaledAspect(tex, pad, pad, sz - pad * 2, sz - pad * 2, self:A(k), c.r, c.g, c.b) end
    if overMe and not self.menuOpen then
        XEG.setTip(XEG.tr("HUD positions"), self:getAbsoluteX() + sz, self:getAbsoluteY() - floor(4 * s), nil, { v2 = true, align = "above" })
    end
end

function XEGHudMenuBtn:onMouseDown() return true end

function XEGHudMenuBtn:onMouseUp()
    local menu = ISContextMenu.get(0, self:getAbsoluteX(), self:getAbsoluteY() + self.height)
    if not menu then return true end
    local L = XEG.Layout
    local function moved(side) return (L and L.entry(layoutId(side))) or legacy(side) end
    local function add(label, fn, enabled)
        local o = menu:addOption(label, nil, fn)
        if o and not enabled then o.notAvailable = true end
    end
    add(XEG.tr("Reset hotbar position"), function() H.resetHotbar() end, L and L.entry("hotbar") ~= nil)
    add(XEG.tr("Reset health, thirst and hunger bars"), function() forget("left") end, moved("left"))
    add(XEG.tr("Reset weapon panel"), function() forget("right") end, moved("right"))
    add(XEG.tr("Reset held item panel"), function() forget("held") end, moved("held"))
    if XEG.XpFeed and XEG.XpFeed.enabled() then
        add(XEG.tr("Move XP popups"), function() XEG.XpFeed.preview() end, true)
        add(XEG.tr("Reset XP popups"), function() XEG.XpFeed.resetPos() end, XEG.XpFeed.moved())
    end
    local QA = XEG.QuickAccess
    if QA and QA.enabled() then
        add(XEG.tr("Reset Quick Access bar"), function() QA.resetLayout() end, QA.moved() or QA.get().collapsed or QA.get().hidden)
    end
    add(XEG.tr("Reset all HUD positions"), function() forget("left") forget("right") forget("held") H.resetHotbar()
        if XEG.XpFeed then XEG.XpFeed.resetPos() end
        if QA then QA.resetLayout() end end, true)
    if XEG.Prefs.get().hotbarVertical then
        add(XEG.tr("Horizontal hotbar"), function() H.setVertical(false) end, true)
    else
        add(XEG.tr("Vertical hotbar"), function() H.setVertical(true) end, true)
    end
    if XEG.MiniHealth then
        add(XEG.MiniHealth.isShown() and XEG.tr("Hide mini health window") or XEG.tr("Show mini health window"), function() XEG.MiniHealth.toggle() end, true)
    end
    self.menu = menu
    self.menuOpen = true
    return true
end

function H.install()
    if H.left then return end
    H.left, H.right, H.heldPanel = XEGHudPanel:new("left"), XEGHudPanel:new("right"), XEGHudPanel:new("held")
    H.menuBtn = XEGHudMenuBtn:new()
    for _, p in ipairs({ H.left, H.right, H.heldPanel, H.menuBtn }) do p:initialise() p:addToUIManager() end
end
Events.OnGameStart.Add(H.install)
