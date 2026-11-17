if not (PZButter and PZButter.setFromUi and PZButter.settingDefault and PZAPI and PZAPI.ModOptions) then return end
-- Butter Smooth Mods options page: one tick box per module. Same reject-and-revert handler as the core page
-- (copied, not shared: a shared helper would add a load-order dependency between two mods).
local KEYS = { "smoothDamnLib", "smoothKi5", "smoothTsarsLib" }

-- The name each tick box shows, and what it does. The default is added from Java (settingDefault).
local TEXT = {
	smoothDamnLib = { "DamnLib spawn index", "Keeps a square index for DamnLib's spawn check. Needs PZButter_Mods and DamnLib." },
	smoothKi5 = { "KI5 vehicle handler dispatch", "Runs the KI5 vehicle mods' per-frame handlers from one dispatcher. Needs PZButter_Mods and DamnLib." },
	smoothTsarsLib = { "TsarsLib poll removal", "Removes TsarsLib's per-tick poll outside multiplayer. Needs PZButter_Mods and TsarsLib. An enabled PZButter_TsarsLib also turns it on." },
}

local rows = {}
for _, key in ipairs(KEYS) do
	local t = TEXT[key] or { key, key }   -- a key without a name shows its own id
	local default = PZButter.settingDefault(key) and "on" or "off"
	rows[#rows + 1] = { key = key, label = t[1], tip = t[2] .. " Default: " .. default .. ". Applies at the next game start or mod-list change." }
end
table.sort(rows, function(a, b) return a.label < b.label end)

local opts = PZAPI.ModOptions:create("PZButter_Mods", "Butter Smooth Mods")
for _, row in ipairs(rows) do
	local key = row.key
	local option = opts:addTickBox(key, row.label, PZButter.setting(key), row.tip)
	option.onChangeApply = function(self, v)
		local applied = PZButter.setFromUi(key, v and "true" or "false")   -- a boolean back from Java
		if applied ~= v and self.element ~= nil then
			self.element:setSelected(1, applied)   -- rejected: the tickbox goes back to the stored value
		end
	end
end
