-- Xen's Enhanced GUI : mini health window
require "XEG/XEG_Layout"
require "XEG/XEG_MedicalData"
require "XEG/XEG_Medical"

XEG.MiniHealth = XEG.MiniHealth or {}
local MH = XEG.MiniHealth
local L = XEG.Layout
local MD = XEG.MedData
local floor = math.floor
local T, TY, AL = XEG.T, XEG.Type, XEG.A
local SF = XEG.Surface

local ID = "bhs"
local OLD_ID = "minihealth"
local REGION_TYPE = {}
for t, r in pairs(MD.REGION) do REGION_TYPE[r] = t end
local TEX, TEX_EDGE = {}, {}
for _, r in ipairs(MD.REGIONS) do TEX[r] = "bodyB_" .. r TEX_EDGE[r] = "bodyB_" .. r .. "_edge" end

local function tone(t) return (t == "critical" and T.critical) or (t == "fair" and T.fair) or T.good end

XEGMiniHealth = XEGFloatWindow:derive("XEGMiniHealth")

function XEGMiniHealth:new()
    local o = XEGFloatWindow.new(self, ID, XEG.tr("HEALTH"))
    o.state = {}
    o.parts, o.byRegion = {}, {}
    o.at = -1e9
    o.show = 0
    o.headerH = math.max(floor(18 * o.s), TY.height("meta", o.s) + floor(6 * o.s))
    o.dragAnywhere = true
    o.buttons = { { id = "close", tex = "win_close", tip = XEG.tr("Hide") }, { id = "expand", tex = "win_expand", tip = XEG.tr("Open Medical") } }
    o.hits = {}
    for i, b in ipairs(o.buttons) do o.hits[i] = { id = b.id, x = 0, y = 0, w = 0, h = 0 } end
    return o
end

function XEGMiniHealth:player()
    local p = getSpecificPlayer(0)
    if p and not p:isDead() then return p end
    return nil
end

function XEGMiniHealth:refresh(p)
    local now = XEG.now()
    if now - self.at < MD.readMs() then return end
    self.at = now
    local ok, parts = pcall(MD.read, p, self.state, true)
    if not ok then
        if not self.warned then self.warned = true print("[XEG] Mini health: " .. tostring(parts)) end
        return
    end
    local by = {}
    for _, e in ipairs(parts) do if e.region then by[e.region] = e end end
    self.parts, self.byRegion = parts, by
    local MC = XEG.MedCompat
    self.limbRegions = MC and MC.regions(p) or nil
    local hp = p:getBodyDamage():getOverallBodyHealth()
    if hp ~= self.health then
        self.health = hp
        self.hpText = floor(hp + 0.5) .. "%"
    end
end

function XEGMiniHealth:figure()
    local s = self.s
    local x, y = floor(2 * s), self.headerH
    local w, h = self.width - floor(4 * s), self.height - self.headerH - floor(6 * s)
    local B = SF.body
    local fh_ = h
    local fw = fh_ * B.texW / B.texH
    if fw > w then fw = w fh_ = fw * B.texH / B.texW end
    return floor(x + (w - fw) / 2), floor(y + (h - fh_) / 2), floor(fw), floor(fh_)
end

function XEGMiniHealth:regionAt(mx, my)
    if my < self.headerH then return nil end
    local x0, y0, fw = self:figure()
    local k = fw / SF.body.texW
    return MD.hitTest(mx - x0, my - y0, k, math.max(4, floor(8 * self.s)))
end

function XEGMiniHealth:bodyWantsClick(x, y) return self:regionAt(x, y) ~= nil end

function XEGMiniHealth:drawControls(k)
    local s, w, h = self.s, self.width, self.height
    if k > 0.01 then
        self:rect(0, 0, w, h, T.void, 0.28 * k)
        self:border(0, 0, w, h, T.line, 0.35 * k)
    end
    local cy = floor(self.headerH / 2)
    local bs = math.max(10, floor(12 * s))
    local x = w - floor(4 * s) - bs
    for i, b in ipairs(self.buttons) do
        local by = cy - floor(bs / 2)
        local hx, hy, hw = x - floor(3 * s), by - floor(3 * s), bs + floor(6 * s)
        local hot = k > 0.5 and self:hovering(hx, hy, hw, hw)
        local tex = XEG.tex(b.tex)
        local c = hot and T.text or T.text2
        if tex and k > 0.01 then self:drawTextureScaledAspect(tex, x, by, bs, bs, self:A(k), c.r, c.g, c.b) end
        local hit = self.hits[i]
        hit.x, hit.y, hit.w, hit.h = hx, hy, hw, hw
        if hot and b.tip then XEG.setTip(b.tip, self:getAbsoluteX() + x, self:getAbsoluteY() + self.headerH + floor(2 * s), nil, { v2 = true }) end
        x = x - bs - floor(6 * s)
    end
    if k > 0.01 then
        local hp = self.health
        if hp then
            local f = XEG.clamp(hp / 100, 0, 1)
            self:typeFit(self.hpText, floor(5 * s), cy, "meta", f < 0.5 and XEG.rampT(f) or T.text, k, x + bs - floor(8 * s))
        end
        local g = floor(7 * s)
        local gx, gy = w - g - floor(2 * s), h - g - floor(2 * s)
        local gc = self.resizing and T.accent or T.line
        self:rect(gx + g - 1, gy, 1, g, gc, 0.6 * k)
        self:rect(gx, gy + g - 1, g, 1, gc, 0.6 * k)
    end
end

function XEGMiniHealth:prerender()
    local p = self:player()
    if not p then return end
    self:refresh(p)
    local s = self.s
    local want = (self.inside or self.moving or self.resizing) and 1 or 0
    self.show = self.show + (want - self.show) * 0.3
    if math.abs(self.show - want) < 0.02 then self.show = want end
    self:drawControls(self.show)

    local x0, y0, fw, fh_ = self:figure()
    local B = SF.body
    local k = fw / B.texW
    local mx, my = self:getMouseX(), self:getMouseY()
    local hov = self.inside and not self.moving and not self.resizing and self:regionAt(mx, my) or nil
    local sh = math.max(1, floor(1.5 * s))
    local shadow = XEG.tex("bodyB_shadow")
    if shadow then self:drawTextureScaled(shadow, x0 + sh, y0 + sh, fw, fh_, self:A(0.45), 0, 0, 0) end
    local limbs = self.limbRegions
    if shadow and not hov and #self.parts == 0 and not limbs then
        self:drawTextureScaled(shadow, x0, y0, fw, fh_, self:A(B.fill + 0.12), B.base.r, B.base.g, B.base.b)
    else
        -- PZB-XEG-2: one clean base draw stands in for the untinted per-region draws; only regions with an
        -- injury, a limb state or the hover get their own draw (fewer full-size draw calls every frame).
        if shadow then self:drawTextureScaled(shadow, x0, y0, fw, fh_, self:A(B.fill + 0.12), B.base.r, B.base.g, B.base.b) end
        for _, r in ipairs(MD.REGIONS) do
            local e = self.byRegion[r]
            local lc, la = MD.limbTone(limbs and limbs[r])
            if e or lc or hov == r then
                local tex = XEG.tex(TEX[r])
                if tex then
                    local col, a = B.base, B.fill + 0.12
                    if e then col, a = tone(e.worst), (e.worst == "good" and 0.42 or 0.68) end
                    if lc then col, a = lc, la end
                    if hov == r then a = a + 0.15 end
                    self:drawTextureScaled(tex, x0, y0, fw, fh_, self:A(math.min(1, a)), col.r, col.g, col.b)
                end
            end
        end
    end
    local lines = XEG.tex("bodyB_lines")
    if lines then self:drawTextureScaled(lines, x0, y0, fw, fh_, self:A(math.min(1, B.lines + 0.15)), B.base.r, B.base.g, B.base.b) end
    if hov then
        local e = XEG.tex(TEX_EDGE[hov])
        if e then self:drawTextureScaled(e, x0, y0, fw, fh_, self:A(0.9), T.accentHi.r, T.accentHi.g, T.accentHi.b) end
    end
    local d = math.max(4, floor(5 * s))
    for _, e in ipairs(self.parts) do
        local g = e.region and MD.GEO[e.region]
        if g and #e.conds > 0 then
            local cx, cy = x0 + floor(g[1] * k), y0 + floor(g[2] * k)
            local c = tone(e.worst)
            self:rect(cx - floor(d / 2) - 1, cy - floor(d / 2) - 1, d + 2, d + 2, T.void, 0.8)
            self:rect(cx - floor(d / 2), cy - floor(d / 2), d, d, c, 1)
        end
    end

    if hov and not XEG.Drag.active then
        local e = self.byRegion[hov]
        local t = REGION_TYPE[hov]
        local bt = t and BodyPartType.FromString(t)
        local lines_ = { (e and e.name) or (bt and BodyPartType.getDisplayName(bt)) or "" }
        local limbLine = MD.limbLine(limbs and limbs[hov])
        if limbLine then lines_[#lines_ + 1] = limbLine end
        if e and #e.conds > 0 then
            for _, c in ipairs(e.conds) do
                if c.label ~= limbLine then lines_[#lines_ + 1] = c.label .. (c.note and (" (" .. c.note .. ")") or "") end
            end
        elseif not limbLine then
            lines_[#lines_ + 1] = XEG.tr("No visible injury")
        end
        lines_[#lines_ + 1] = XEG.tr("Right-click: treat   Click: Medical")
        XEG.setTip(nil, self:getAbsoluteX() + mx + floor(14 * s), self:getAbsoluteY() + my + floor(10 * s), nil, { lines = lines_, v2 = true })
    end
end

function XEGMiniHealth:openMedical(region)
    local M = XEG.Medical
    if not M or not M.enabled() then return end
    if not XEG.isOpen("medical") then XEG.open("medical", 0) end
    local t = region and REGION_TYPE[region]
    if t and M.ctl then M.ctl.select(t) end
end

function XEGMiniHealth:onBodyClick(x, y)
    local r = self:regionAt(x, y)
    if r then self:openMedical(r) end
end

function XEGMiniHealth:onButton(id)
    if id == "close" then L.hide(ID) elseif id == "expand" then self:openMedical(nil) end
end

function XEGMiniHealth:partMenu(region)
    local p = self:player()
    if not p then return end
    local mx, my = getMouseX(), getMouseY()
    local menu
    local t = REGION_TYPE[region]
    local bt = t and BodyPartType.FromString(t)
    local bp = bt and XEG.try(function() return p:getBodyDamage():getBodyPart(bt) end)
    local MM = XEG.MedMenu
    if bp and MM and not MM.paused() then
        local get, pcm = ISContextMenu.get, getPlayerContextMenu
        ISContextMenu.get = function(...) menu = get(...) return menu end
        getPlayerContextMenu = function(...) menu = pcm(...) return menu end
        local ok, err = pcall(MM.open, p, bp, mx, my)
        ISContextMenu.get, getPlayerContextMenu = get, pcm
        if not ok then
            menu = nil
            if not self.menuWarned then self.menuWarned = true print("[XEG] Mini health: treatment menu unavailable: " .. tostring(err)) end
        end
    end
    if not menu then menu = ISContextMenu.get(0, mx, my) end
    if not menu then return end
    local win = self
    local add = menu.addOptionOnTop or menu.addOption
    add(menu, XEG.tr("Open in Medical"), win, function() win:openMedical(region) end)
    if not menu:getIsVisible() then menu:setVisible(true) end
end

function XEGMiniHealth:onRightMouseDown() return true end

function XEGMiniHealth:onRightMouseUp(x, y)
    local r = self:regionAt(x, y)
    if r then
        local ok, err = pcall(self.partMenu, self, r)
        if not ok then print("[XEG] Mini health: " .. tostring(err)) end
        return true
    end
    return XEGFloatWindow.onRightMouseUp(self, x, y)
end

function XEGMiniHealth:contextOptions(menu)
    local M = XEG.Medical
    if M and M.enabled() then menu:addOption(XEG.tr("Open Medical"), self, function() self:openMedical(nil) end) end
end

L.define(ID, {
    w = 150, h = 340, minW = 56, minH = 120, defaultVisible = true,
    place = function(sw, sh, w, h, s) return floor(16 * s), sh - h - floor(16 * s) end,
}, function() return XEGMiniHealth:new() end)

function MH.toggle() L.toggle(ID) end
function MH.isShown() return L.open[ID] ~= nil end

Events.OnGameStart.Add(function()
    local d = XEG.Prefs.get()
    if d.windows and d.windows[OLD_ID] then
        d.windows[OLD_ID] = nil
        XEG.Prefs.save()
    end
    if L.visible(ID) and not L.open[ID] then L.show(ID) end
end)

Events.OnPlayerDeath.Add(function()
    local win = L.open[ID]
    if win then win:setVisible(false) end
end)
Events.OnCreatePlayer.Add(function()
    local win = L.open[ID]
    if win then win:setVisible(true) elseif L.visible(ID) then L.show(ID) end
end)
