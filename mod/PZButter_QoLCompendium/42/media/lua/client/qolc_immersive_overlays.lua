--// Immersive Overlays
--// Stephanus van Zyl AKA Viceroy - Original
--// aspctt - 08.08.2026

--// Textures
local OverlayHyperthermia = getTexture("media/textures/GUI/qolc_hyperthermia.png")
local OverlayHypothermia = getTexture("media/textures/GUI/qolc_hypothermia.png")
local OverlayDamage = getTexture("media/textures/GUI/qolc_damage.png")
local OverlayTired = getTexture("media/textures/GUI/qolc_tired.png")
local OverlayPain = getTexture("media/textures/GUI/qolc_pain.png")

--// Tuning
-- Rate is how fast an overlay changes blend.
-- Moodle levels run 0-4, so that is what we normalise the blend against.
-- Strength is a percentage supplied by mod options, 100 being the original mod's opacity.
local MOODLE_LEVEL_MAX = 4

-- Every overlay is drawn at sixty percent of what its strength slider asks for. The
-- original mod's opacities were heavy enough to fight the game underneath them, and
-- pulling them back reads far better without touching the sliders: 100 percent still
-- means "as strong as this goes", it is just a gentler ceiling. Kept as one number so
-- the whole set moves together.
local ALPHA_SCALE = 0.6

local RATE_HYPERTHERMIA = 0.01
local RATE_HYPOTHERMIA = 0.003
local RATE_PAIN_FADE = 0.02
local RATE_HEALTH = 0.005
local RATE_TIRED = 0.01

--// Options
-- One shared category for the whole compendium, see qolc_bigger_avatar.lua.
-- This ID is the save key in Zomboid\Lua\ModOptions.ini. Never rename it or players
-- lose their settings.
local OPTIONS_ID = "QoLC"
local Options = {}

--// Variables
-- Current is merely used to blend smoothly.
local BlendHyperthermiaCurrent = 0
local BlendHypothermiaCurrent = 0
local BlendHealthCurrent = 0
local BlendTiredCurrent = 0
local BlendPainCurrent = 0
local BlendPainIdeal = 0
local BlendPainRate = 0.09
-- PZ Butter QoLC-3: countdown + idle flag + localized engine calls/enums; zero blend/alpha work when healthy.
local Idle = true
local Wait = 0
local ScreenX
local ScreenY
local ALPHA_FACTOR = ALPHA_SCALE / (MOODLE_LEVEL_MAX * 100)
local _getPlayer = getPlayer
local _drawTex
local MT_HYPER, MT_HYPO, MT_INJURED, MT_TIRED, MT_PAIN

--// Functions
-- Returns the alpha to draw an overlay at, or nil when it should be skipped.
local function GetAlpha(BlendCurrent, StrengthOption)
	local Strength = StrengthOption and StrengthOption:getValue() or 100
	if Strength <= 0 then return nil end
	return BlendCurrent * Strength * ALPHA_FACTOR
end

local function OnPreUIDraw()
	if Idle then
		if Wait > 0 then
			Wait = Wait - 1
			return
		end
		Wait = 9
	end
	local Player = _getPlayer()
	if not Player then return end

	local Moodles = Player:getMoodles()
	if not Moodles then return end

	if not MT_HYPER then
		MT_HYPER = MoodleType.HYPERTHERMIA
		MT_HYPO = MoodleType.HYPOTHERMIA
		MT_INJURED = MoodleType.INJURED
		MT_TIRED = MoodleType.TIRED
		MT_PAIN = MoodleType.PAIN
		_drawTex = UIManager.DrawTexture
	end

	--// Levels
	local HyperthermiaLevel = Moodles:getMoodleLevel(MT_HYPER)
	local HypothermiaLevel = Moodles:getMoodleLevel(MT_HYPO)
	local HealthLevel = Moodles:getMoodleLevel(MT_INJURED)
	local TiredLevel = Moodles:getMoodleLevel(MT_TIRED)
	local PainLevel = Moodles:getMoodleLevel(MT_PAIN)

	-- Fast exit when idle and every moodle is zero: skip all blend math and alpha checks.
	if Idle and HyperthermiaLevel == 0 and HypothermiaLevel == 0 and HealthLevel == 0 and TiredLevel == 0 and PainLevel == 0 then
		return
	end

	--// Pain Overlay
	local BlendPainUpper = PainLevel
	local BlendPainLower = 0

	if PainLevel > 0 then
		BlendPainRate = (PainLevel * 2) / 100
	else
		BlendPainRate = RATE_PAIN_FADE
	end

	if PainLevel >= 0 then
		if BlendPainCurrent > BlendPainUpper then
			BlendPainIdeal = BlendPainLower
		elseif BlendPainCurrent < BlendPainLower then
			BlendPainIdeal = BlendPainUpper
		end
	else
		if BlendPainCurrent >= 0 then
			BlendPainCurrent = BlendPainCurrent - BlendPainRate
		end
		if BlendPainCurrent < 0 then
			BlendPainCurrent = 0
		end
	end

	if BlendPainCurrent < 0 then
		BlendPainCurrent = 0
	end

	if BlendPainCurrent >= BlendPainIdeal then
		BlendPainCurrent = BlendPainCurrent - BlendPainRate
	elseif BlendPainCurrent <= BlendPainIdeal then
		BlendPainCurrent = BlendPainCurrent + BlendPainRate
	end

	--// Health Overlay
	if HealthLevel >= 0 then
		if BlendHealthCurrent >= HealthLevel then
			BlendHealthCurrent = BlendHealthCurrent - RATE_HEALTH
		elseif BlendHealthCurrent < HealthLevel then
			BlendHealthCurrent = BlendHealthCurrent + RATE_HEALTH
		end
	else
		if BlendHealthCurrent > 0 then
			BlendHealthCurrent = BlendHealthCurrent - RATE_HEALTH
		end
		if BlendHealthCurrent <= 0 then
			BlendHealthCurrent = 0
		end
	end

	--// Hyperthermia Overlay
	if HyperthermiaLevel >= 0 then
		if BlendHyperthermiaCurrent >= HyperthermiaLevel then
			BlendHyperthermiaCurrent = BlendHyperthermiaCurrent - RATE_HYPERTHERMIA
		elseif BlendHyperthermiaCurrent < HyperthermiaLevel then
			BlendHyperthermiaCurrent = BlendHyperthermiaCurrent + RATE_HYPERTHERMIA
		end
	else
		if BlendHyperthermiaCurrent > 0 then
			BlendHyperthermiaCurrent = BlendHyperthermiaCurrent - RATE_HYPERTHERMIA
		end
		if BlendHyperthermiaCurrent <= 0 then
			BlendHyperthermiaCurrent = 0
		end
	end

	--// Hypothermia Overlay
	if HypothermiaLevel >= 0 then
		if BlendHypothermiaCurrent >= HypothermiaLevel then
			BlendHypothermiaCurrent = BlendHypothermiaCurrent - RATE_HYPOTHERMIA
		elseif BlendHypothermiaCurrent < HypothermiaLevel then
			BlendHypothermiaCurrent = BlendHypothermiaCurrent + RATE_HYPOTHERMIA
		end
	else
		if BlendHypothermiaCurrent > 0 then
			BlendHypothermiaCurrent = BlendHypothermiaCurrent - RATE_HYPOTHERMIA
		end
		if BlendHypothermiaCurrent <= 0 then
			BlendHypothermiaCurrent = 0
		end
	end

	--// Tired Overlay
	if TiredLevel >= 0 then
		if BlendTiredCurrent >= TiredLevel then
			BlendTiredCurrent = BlendTiredCurrent - RATE_TIRED
		elseif BlendTiredCurrent < TiredLevel then
			BlendTiredCurrent = BlendTiredCurrent + RATE_TIRED
		end
	else
		if BlendTiredCurrent > 0 then
			BlendTiredCurrent = BlendTiredCurrent - RATE_TIRED
		end
		if BlendTiredCurrent <= 0 then
			BlendTiredCurrent = 0
		end
	end

	Idle = BlendHyperthermiaCurrent <= 0 and BlendHypothermiaCurrent <= 0
		and BlendHealthCurrent <= 0 and BlendTiredCurrent <= 0 and BlendPainCurrent <= 0
	if Idle then return end

	-- Check master toggle once per active frame instead of five times.
	if Options.Enabled and not Options.Enabled:getValue() then return end

	--// Draw Order (bottom to top)
	if BlendTiredCurrent > 0 then
		local Alpha = GetAlpha(BlendTiredCurrent, Options.TiredStrength)
		if Alpha then _drawTex(OverlayTired, 0, 0, ScreenX, ScreenY, Alpha) end
	end

	if BlendHyperthermiaCurrent > 0 then
		local Alpha = GetAlpha(BlendHyperthermiaCurrent, Options.HyperthermiaStrength)
		if Alpha then _drawTex(OverlayHyperthermia, 0, 0, ScreenX, ScreenY, Alpha) end
	end

	if BlendHypothermiaCurrent > 0 then
		local Alpha = GetAlpha(BlendHypothermiaCurrent, Options.HypothermiaStrength)
		if Alpha then _drawTex(OverlayHypothermia, 0, 0, ScreenX, ScreenY, Alpha) end
	end

	if BlendHealthCurrent > 0 then
		local Alpha = GetAlpha(BlendHealthCurrent, Options.DamageStrength)
		if Alpha then _drawTex(OverlayDamage, 0, 0, ScreenX, ScreenY, Alpha) end
	end

	if BlendPainCurrent > 0 then
		local Alpha = GetAlpha(BlendPainCurrent, Options.PainStrength)
		if Alpha then _drawTex(OverlayPain, 0, 0, ScreenX, ScreenY, Alpha) end
	end
end

local function OnGameBoot()
	ScreenX = getCore():getScreenWidth()
	ScreenY = getCore():getScreenHeight()
end

local function OnResolutionChange(_OldX, _OldY, NewX, NewY)
	ScreenX = NewX
	ScreenY = NewY
end

--// Mod Options
-- One shared category for the whole compendium. Each feature contributes an addTitle
-- block into it, so the options screen shows a single QoL Compendium heading instead of
-- one per absorbed mod.
local function CreateModOptions()
	if not PZAPI or not PZAPI.ModOptions then return end

	-- Get or create, so it does not matter which feature's file loads first
	local ModOptions = PZAPI.ModOptions:getOptions(OPTIONS_ID)
	if not ModOptions then
		ModOptions = PZAPI.ModOptions:create(OPTIONS_ID, "UI_options_QoLC")
	end

	ModOptions:addTitle("UI_options_QoLC_Overlays")
	ModOptions:addDescription("UI_options_QoLC_Overlays_Desc")

	-- One toggle for the whole feature, then a strength per overlay
	Options.Enabled = ModOptions:addTickBox("OverlaysEnabled", "UI_options_QoLC_Overlays_Enabled", true, "UI_options_QoLC_Overlays_Enabled_tooltip")

	Options.HyperthermiaStrength = ModOptions:addSlider("HyperthermiaStrength", "UI_options_QoLC_Overlays_HyperthermiaStrength", 0, 100, 5, 100)
	Options.HypothermiaStrength = ModOptions:addSlider("HypothermiaStrength", "UI_options_QoLC_Overlays_HypothermiaStrength", 0, 100, 5, 100)
	Options.DamageStrength = ModOptions:addSlider("DamageStrength", "UI_options_QoLC_Overlays_DamageStrength", 0, 100, 5, 100)
	Options.PainStrength = ModOptions:addSlider("PainStrength", "UI_options_QoLC_Overlays_PainStrength", 0, 100, 5, 100)

	-- Tired defaults lower, the vignette is heavy at full strength
	Options.TiredStrength = ModOptions:addSlider("TiredStrength", "UI_options_QoLC_Overlays_TiredStrength", 0, 100, 5, 50)
end

CreateModOptions()

--// Connections
Events.OnResolutionChange.Add(OnResolutionChange)
Events.OnPreUIDraw.Add(OnPreUIDraw)
Events.OnGameBoot.Add(OnGameBoot)
