local ETW_CommonFunctions = require("ETW_CommonFunctions")
local ETW_CommonLogicChecks = require("ETW_CommonLogicChecks")
local ETW_PerfTick = require("ETW_PerfTick") -- PZ Butter: ETW-3 (plan 16): the minute lane

---@type EvolvingTraitsWorldSandboxVars
local SBvars = SandboxVars.EvolvingTraitsWorld
local gameMode = ETW_CommonFunctions.gameMode()

---@type fun(...: string)
local logETW = ETW_CommonFunctions.log

local FILENAME = "ETW_ByTimeClient.lua"
-- PZ Butter: ETW-2 (plan 16): the sum itself is used inside catEyes below; one install line per the fix-mod rules.
print(etwCatEyesSum and "[PZButter_EvolvingTraitsWorld] ETW-2 on" or "[PZButter_EvolvingTraitsWorld] ETW-2 off (ETWPerf.jar not loaded or outdated)")
if
	not ETW_CommonFunctions.gameModeSafeguard(
		FILENAME,
		{ ETW_CommonFunctions.GameMode.SP, ETW_CommonFunctions.GameMode.MP_CLIENT }
	)
then
	return
end

---@type fun(player?: IsoPlayer, isKill?: boolean)
local catEyes

---Samples the local player's movement state and forwards Olympian progress to the MP server.
---@param player IsoPlayer|nil
local function olympian(player)
	if gameMode ~= ETW_CommonFunctions.GameMode.MP_CLIENT or SBvars.DisableAllDynamicTraits == true then
		return
	end

	player = player or getPlayer()
	if not player or not ETW_CommonLogicChecks.OlympianShouldExecute(player) then
		return
	end

	local progressIncrease = 0
	if player:isSprinting() then
		progressIncrease = 2
	elseif player:isRunning() then
		progressIncrease = 1
	end
	if progressIncrease == 0 then
		return
	end

	sendClientCommand(player, "ETW", "olympianRecordProgress", { progressIncrease = progressIncrease })
end

---Applies Cat Eyes progress locally in SP or forwards it to the server in MP.
---@param player IsoPlayer
---@param progressIncrease number
---@param isKill boolean
local function applyCatEyesProgress(player, progressIncrease, isKill)
	if type(progressIncrease) ~= "number" or progressIncrease <= 0 then
		return
	end

	if gameMode == ETW_CommonFunctions.GameMode.MP_CLIENT then
		if isKill then
			logETW("ETW Logger | catEyes(): was triggered by a kill")
		end
		logETW(
			"ETW Logger | catEyes(): client sending player="
				.. tostring(player:getUsername())
				.. " progressIncrease="
				.. tostring(progressIncrease)
		)
		sendClientCommand(player, "ETW", "catEyesRecordProgress", {
			progressIncrease = progressIncrease,
			isKill = isKill,
		})
		return
	end

	local modData = ETW_CommonFunctions.getETWModData(player)
	if not modData then
		logETW("ETW Logger | applyCatEyesProgress(): modData is nil, returning early")
		return
	end

	modData.CatEyesCounter = modData.CatEyesCounter + progressIncrease
	if isKill then
		logETW("ETW Logger | applyCatEyesProgress(): was triggered by a kill")
	end
	logETW(
		"ETW Logger | applyCatEyesProgress(): progressIncrease="
			.. tostring(progressIncrease)
			.. ", CatEyesCounter="
			.. tostring(modData.CatEyesCounter)
	)

	if player:hasTrait(CharacterTrait.NIGHT_VISION) or modData.CatEyesCounter < SBvars.CatEyesCounter then
		return
	end

	if ETW_CommonFunctions.processTraitChange({
		modData = modData,
		trait = CharacterTrait.NIGHT_VISION,
		player = player,
		positiveTrait = true,
		gainingTrait = true,
	}) then
		ETW_PerfTick.unregisterMinute(catEyes) -- PZ Butter: ETW-3: off the minute lane it was registered on
	end
end

---Calculates Cat Eyes progress client-side and records it.
---@param player IsoPlayer|nil
---@param isKill boolean|nil
catEyes = function(player, isKill)
	player = player or getPlayer()
	if not player or not ETW_CommonLogicChecks.CatEyesShouldExecute(player) then
		return
	end

	isKill = isKill or false
	local nightStrength = getClimateManager():getNightStrength()
	if nightStrength <= 0 then
		return
	end

	local playerNum = player:getPlayerNum()
	local checkedSquares = 0
	local squaresVisible = 0
	local square
	local plX, plY, plZ = player:getX(), player:getY(), player:getZ()
	local radius = 30
	local playerIsInside = player:isInARoom()
	local hasEagleEyed = player:hasTrait(CharacterTrait.EAGLE_EYED)
	local progressIncrease = 0.0

	-- PZ Butter: ETW-2 (plan 16): the 61x61 walk runs in Java (etwCatEyesSum in ETWPerf.jar) when the
	-- jar is loaded; a nil result (jar missing or Java error) falls through to the original loop below,
	-- which is unchanged. The Java path keeps the log line exact: checkedSquares is the full grid count
	-- and squaresVisible comes back with the sum.
	local javaSum = etwCatEyesSum and etwCatEyesSum(player, radius, nightStrength, hasEagleEyed)
	if javaSum then
		progressIncrease = javaSum.sum
		squaresVisible = javaSum.visible
		checkedSquares = (radius * 2 + 1) * (radius * 2 + 1)
	else

	-- print(player:getDisplayName() .. " is checking for cat eyes with nightStrength: " .. tostring(nightStrength))
	-- print("Position: x=" .. tostring(plX) .. ", y=" .. tostring(plY) .. ", z=" .. tostring(plZ))

	for x = -radius, radius do
		for y = -radius, radius do
			square = getSquare(plX + x, plY + y, plZ)
			checkedSquares = checkedSquares + 1
			if square and square:isCanSee(playerNum) then
				-- print(
				-- 	"ETW catEyes debug | can see square at x="
				-- 		.. tostring(plX + x)
				-- 		.. ", y="
				-- 		.. tostring(plY + y)
				-- 		.. ", z="
				-- 		.. tostring(plZ)
				-- )
				local squareLightLevel = square:getLightLevel(playerNum)
				local squareLightPenalty = 1 - squareLightLevel
				local baseMultiplier = 0.01
				local squareInRoom = square:isInARoom()
				local roomMultiplier = (squareInRoom and playerIsInside and 2 or 1)
				local eagleEyedMultiplier = (hasEagleEyed and 2 or 1)
				local squareDarknessLevel = nightStrength
					* squareLightPenalty
					* baseMultiplier
					* roomMultiplier
					* eagleEyedMultiplier
				-- print(
				-- 	"ETW catEyes debug | nightStrength="
				-- 		.. tostring(nightStrength)
				-- 		.. ", playerNum="
				-- 		.. tostring(playerNum)
				-- 		.. ", squareLightLevel="
				-- 		.. tostring(squareLightLevel)
				-- 		.. ", squareLightPenalty="
				-- 		.. tostring(squareLightPenalty)
				-- 		.. ", baseMultiplier="
				-- 		.. tostring(baseMultiplier)
				-- 		.. ", squareInRoom="
				-- 		.. tostring(squareInRoom)
				-- 		.. ", playerIsInside="
				-- 		.. tostring(playerIsInside)
				-- 		.. ", roomMultiplier="
				-- 		.. tostring(roomMultiplier)
				-- 		.. ", hasEagleEyed="
				-- 		.. tostring(hasEagleEyed)
				-- 		.. ", eagleEyedMultiplier="
				-- 		.. tostring(eagleEyedMultiplier)
				-- 		.. ", squareDarknessLevel="
				-- 		.. tostring(squareDarknessLevel)
				-- )
				squaresVisible = squaresVisible + 1
				progressIncrease = progressIncrease + squareDarknessLevel
			end
		end
	end
	end -- PZ Butter: ETW-2: closes the javaSum else

	logETW(
		"ETW Logger | catEyes(): Checked squares: "
			.. checkedSquares
			.. ", visible squares: "
			.. squaresVisible
			.. " with total darkness level of "
			.. progressIncrease
	)
	applyCatEyesProgress(player, progressIncrease, isKill)
end

---Helper function to fire catEyes() on zombie kill.
---@param zombie IsoZombie
local function catEyesKill(zombie)
	local attacker = zombie:getAttackedBy()
	local player = getPlayer()
	if not player or attacker ~= player then
		return
	end
	catEyes(player, true)
end

---Sets up Cat Eyes tracking.
---@param playerIndex number
---@param player IsoPlayer
local function initializeEventsETW(playerIndex, player)
	-- PZ Butter: ETW-3 (plan 16): catEyes and olympian go through the minute lane (ETW_PerfTick),
	-- which spreads them over the ticks after the rollover; same registration lifecycle otherwise.
	ETW_PerfTick.unregisterMinute(catEyes)
	ETW_PerfTick.unregisterMinute(olympian)
	Events.OnZombieDead.Remove(catEyesKill)
	if ETW_CommonLogicChecks.CatEyesShouldExecute(player) then
		ETW_PerfTick.registerMinute(catEyes)
		Events.OnZombieDead.Add(catEyesKill)
	end
	if
		gameMode == ETW_CommonFunctions.GameMode.MP_CLIENT
		and SBvars.DisableAllDynamicTraits ~= true
		and ETW_CommonLogicChecks.OlympianShouldExecute(player)
	then
		ETW_PerfTick.registerMinute(olympian) -- PZ Butter: ETW-3: minute lane
	end
end

---@param character IsoPlayer
local function clearEventsETW(character)
	-- PZ Butter: ETW-3 (plan 16): the same removals, on the minute lane.
	ETW_PerfTick.unregisterMinute(catEyes)
	ETW_PerfTick.unregisterMinute(olympian)
	Events.OnZombieDead.Remove(catEyesKill)
	logETW("ETW Logger | System: clearEventsETW in " .. FILENAME)
end

Events.OnCreatePlayer.Remove(initializeEventsETW)
Events.OnCreatePlayer.Add(initializeEventsETW)
Events.OnPlayerDeath.Remove(clearEventsETW)
Events.OnPlayerDeath.Add(clearEventsETW)
