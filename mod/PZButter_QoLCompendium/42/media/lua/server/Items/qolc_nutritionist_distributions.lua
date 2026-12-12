-- PZB override (C-275, modopt-24 1.5): upstream QoLCompendium 1.6.9 (see upstream/server/Items/qolc_nutritionist_distributions.lua.sha256).
-- The handler walks every ProceduralDistributions room and, in each, every item pair twice (374 ms measured). Which rooms get the
-- magazine, and at what weight, depends only on the game version and the mods whose tables it walks, so the answer is recorded once
-- per (game version, mod list with versions, room count) in Zomboid/Lua/pzb_nutritionist_rooms.txt and replayed on later starts:
-- the same table.insert pairs, in the same rooms, without the scan. Any unreadable or different record runs the upstream scan
-- (and writes a new record). ponytail: a mod that edits a CookingMag weight without changing its id/version is not seen.
--// The Nutritionist Distributions
--// The Nutritionist, Workshop 1934095105 - Original idea
--// aspctt - 18.08.2026
--// Where the nutrition magazine spawns: beside the cooking magazines, which is where
--// the original put it and where a reader would look for it.
--//
--// The original walked every distribution table looking for an item whose name starts
--// with "CookingMag", then inserted itself at half that weight. That is kept, because
--// it means the magazine follows vanilla wherever cooking magazines are, rather than
--// naming a list of rooms that build 42 has since renamed. It is done from
--// OnPreDistributionMerge here rather than at file scope, so it runs after the game has
--// finished building the tables and after any other mod has added its own.
--//
--// Only before 42.23. That build put a nutrition magazine of its own into the same sort of
--// places, so from then on this one is left out of the tables and vanilla's is the one to
--// find. Copies already in the world still teach. The tables are rebuilt on every load, so
--// an existing save stops finding new ones as soon as the game updates.
--//
--// Server side, so the tables are built once and authoritatively. Switched from the
--// sandbox page rather than mod options, because loot balance has to match across a
--// multiplayer session.
--//
--// Beyond that the seeding is unconditional, and the switch is handed to qolc_loot_switch.
--// It has to be: the sandbox options are not read from the save until after all three
--// merge events have fired, so a test here reads our own declared default rather than
--// the player's answer. That file has the whole story.

require "Items/ProceduralDistributions"
require "qolc_loot_switch"

--// Tuning
local ITEM = "QolcNutritionistMag"

-- Vanilla's cooking magazines sit at 2 in every table that has them. Half of that keeps
-- this rarer than any one of them without making it a trophy, which is the original's
-- own ratio.
local SHARE = 0.5

-- The same floor and ceiling the original clamped to, so a table that weights cooking
-- magazines oddly cannot make this one absurd either way.
local MIN_WEIGHT, MAX_WEIGHT = 0.1, 2

--// Switch
QolcLootSwitch.Withhold("NutritionistMagEnabled", { "Base." .. ITEM })

--// Functions
local function Clamp(Weight)
	if Weight < MIN_WEIGHT then return MIN_WEIGHT end
	if Weight > MAX_WEIGHT then return MAX_WEIGHT end
	return Weight
end

-- An items list is a flat name, weight, name, weight sequence, so the weight belongs to
-- the entry before it.
local function AddBesideCookingMags(Items)
	if type(Items) ~= "table" then return false end

	for Index = 1, #Items - 1, 2 do
		local Name = Items[Index]

		if type(Name) == "string" and Name == ITEM then return false end
	end

	for Index = 1, #Items - 1, 2 do
		local Name = Items[Index]

		if type(Name) == "string" and string.sub(Name, 1, 10) == "CookingMag" then
			local Weight = tonumber(Items[Index + 1]) or 2
			table.insert(Items, ITEM)
			table.insert(Items, Clamp(Weight * SHARE))
			return true
		end
	end

	return false
end

--// Record and replay
local RECORD = "pzb_nutritionist_rooms.txt"

local function Fingerprint(List)
	local Parts = { "v1" }
	local Ok = pcall(function()
		Parts[#Parts + 1] = tostring(getCore():getVersionNumber())
		local Mods = getActivatedMods()
		local Ids = {}
		for I = 0, Mods:size() - 1 do Ids[#Ids + 1] = tostring(Mods:get(I)) end
		table.sort(Ids)
		for _, Id in ipairs(Ids) do
			local Info = getModInfoByID and getModInfoByID(Id)
			Parts[#Parts + 1] = Id .. "=" .. tostring(Info and Info:getModVersion() or "?")
		end
	end)
	if not Ok then return nil end
	local Rooms = 0
	for _ in pairs(List) do Rooms = Rooms + 1 end
	Parts[#Parts + 1] = "rooms=" .. Rooms
	return table.concat(Parts, "|")
end

local function Has(Items)
	for Index = 1, #Items - 1, 2 do
		if Items[Index] == ITEM then return true end
	end
	return false
end

local function ReadRecord(Key)
	local Ok, Rooms = pcall(function()
		local Reader = getFileReader(RECORD, false)
		if not Reader then return nil end
		local First = Reader:readLine()
		if First ~= Key then Reader:close() return nil end
		local Out = {}
		local Line = Reader:readLine()
		while Line do
			local Name, Weight = string.match(Line, "^(.*)\t([%d%.%-]+)$")
			if Name then Out[#Out + 1] = { Name, tonumber(Weight) } end
			Line = Reader:readLine()
		end
		Reader:close()
		return Out
	end)
	return Ok and Rooms or nil
end

local function WriteRecord(Key, Rooms)
	pcall(function()
		local Writer = getFileWriter(RECORD, true, false)
		if not Writer then return end
		Writer:write(Key .. "\n")
		for _, R in ipairs(Rooms) do Writer:write(R[1] .. "\t" .. tostring(R[2]) .. "\n") end
		Writer:close()
	end)
end

--// Connections
local function OnPreDistributionMerge()
	if not ProceduralDistributions or not ProceduralDistributions.list then return end

	-- Unlike the sandbox switch, this can be asked here: the item scripts are read while the
	-- game starts, long before a world is built
	if QolcVanillaTeachesNutrition() then return end
	local List = ProceduralDistributions.list

	local Key = Fingerprint(List)
	local Known = Key and ReadRecord(Key)
	if Known then
		for _, R in ipairs(Known) do
			local Room = List[R[1]]
			local Items = type(Room) == "table" and Room.items
			if type(Items) == "table" and R[2] and not Has(Items) then   -- upstream's own "already there" test, on the recorded rooms only
				table.insert(Items, ITEM)
				table.insert(Items, R[2])
			end
		end
		print("[PZButter_QoLCompendium] nutritionist distributions: replayed " .. #Known .. " rooms")
		return
	end

	local Made = {}
	for Name, Room in pairs(List) do
		if type(Room) == "table" then
			local Items = Room.items
			if AddBesideCookingMags(Items) then Made[#Made + 1] = { Name, Items[#Items] } end
		end
	end
	if Key then WriteRecord(Key, Made) end
end

Events.OnPreDistributionMerge.Add(OnPreDistributionMerge)
