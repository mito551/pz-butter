if not (PZButter and PZButter.setFromUi and PZAPI and PZAPI.ModOptions) then return end
-- Butter Smooth Mods options page: one tick box per module. Same reject-and-revert handler as the core page
-- (copied, not shared: a shared helper would add a load-order dependency between two mods).
local KEYS = { "smoothDamnLib", "smoothKi5", "smoothTsarsLib" }

local opts = PZAPI.ModOptions:create("PZButter_Mods", "Butter Smooth Mods")
for _, key in ipairs(KEYS) do
	local option = opts:addTickBox(key, key, PZButter.setting and PZButter.setting(key) or false,
		"Applies at the next game start or mod-list change.")
	option.onChangeApply = function(self, v)
		local applied = PZButter.setFromUi(key, v and "true" or "false")   -- a boolean back from Java
		if applied ~= v and self.element ~= nil then
			self.element:setSelected(1, applied)   -- rejected: the tickbox goes back to the stored value
		end
	end
end
