-- PZ Butter patch for Enhanced Weapons (modopt-24 3.1, 3.4): its floor-gun handler only looks at items on the
-- ground, so with PZ Butter present it runs only on squares that have one. Its body is not touched.
pcall(require, "PZButterSquares")   -- PZ Butter may load after this mod, or be absent
if not (PZButterSquares and PZButterSquares.route) then return end
if _G.PZBEnhancedWeaponsSquares then return end
_G.PZBEnhancedWeaponsSquares = true
PZButterSquares.route("PZButter_EnhancedWeapons", "media/lua/shared/EnhancedWeapons/WeaponParts.lua", PZButterSquares.MASK_WORLD_ITEMS)
