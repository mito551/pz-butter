if not (PZButter and PZButter.smooth and PZButter.smooth.convdoorlocks) then return end
-- PZ Butter patch for Convenience Door Locks (modopt-24 3.1): its square handler only looks for marked lockable doors.
-- The target's handler is moved behind PZ Butter's shared square mask; its body is not touched.
if not (PZButterSquares and PZButterSquares.route) then return end
if _G.PZBConvLocksSquares then return end
_G.PZBConvLocksSquares = true
PZButterSquares.route("PZButter_ConvenienceDoorLocks", "media/lua/server/ConvLocks_Server.lua", PZButterSquares.MASK_DOOR)
