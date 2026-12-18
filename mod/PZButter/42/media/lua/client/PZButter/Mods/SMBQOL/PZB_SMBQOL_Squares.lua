if not (PZButter and PZButter.smooth and PZButter.smooth.smbqol) then return end
-- PZ Butter patch for SMB QOL (F-018): its generator-range LoadGridsquare handler only asks a square for its generator,
-- a special object, so it is moved behind PZ Butter's shared square mask; its body is not touched.
if not (PZButterSquares and PZButterSquares.route) then return end
if _G.PZBSmbQolSquares then return end
_G.PZBSmbQolSquares = true
PZButterSquares.route("SMB_QOL", "SMB_QOL_GeneratorRange.lua", PZButterSquares.MASK_SPECIAL)
