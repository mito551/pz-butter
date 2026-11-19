-- golden_prelude.lua: the globals the extracted ZombieVisibilityFix lines read.
-- golden.sh appends lines 279-343, 415-510, 800-880, 885-917 of the target file
-- verbatim after this file, then the driver. Do not edit the extracted lines;
-- a name they use that is missing here makes luajit stop with
-- "attempt to call a nil value" and gets added here instead.

local mathx = math

-- lines 795-798 (init() locals the extracted bodies closed over)
floor = mathx.floor
INFINITY = mathx.huge

-- the stair-walk lines (279-343); kinds are the numbers 0-5 = TN, MN, BN, TW, MW, BW
singleton_ChunkMap = true
STAIRS_TN, STAIRS_MN, STAIRS_BN = 0, 1, 2
STAIRS_TW, STAIRS_MW, STAIRS_BW = 3, 4, 5
GRID = {}
_getGridSquare = function(_, x, y, z) return GRID[x .. "," .. y] end
_getStairs = function(sq) return sq end

-- the cone lines (415-510); P holds the plain values the helpers hand out
P = {}
singleton_ClimateManager = true

STAT_FATIGUE, STAT_INTOXICATION = "fatigue", "intoxication"
MOODLE_DRUNK, MOODLE_PANIC = "drunk", "panic"
TRAIT_EAGLE_EYED, TRAIT_NIGHT_VISION = "eagle", "night"

_getVehicle = function() return P.inVehicle and {} or nil end
_getPlayerStats = function() return P end
_getPlayerMoodles = function() return P end
_getStat = function(_, name) return P[name] end
_isStatAtMaximum = function(_, name) return P[name .. "AtMax"] end
_getMoodleLevel = function(_, name) return P[name] end
_isPlayerInARoom = function() return P.inRoom end
_getDayLightStrength = function() return P.dayStr end
_hasTrait = function(_, name) return P[name] end
_getWornItemsVisionMultiplier = function() return P.worn end
_getHeadlightsOn = function() return P.headlightsOn end
_getHeadlightCanEmitLight = function() return P.headlightCanEmit end

-- getLuma is the one extracted neighbour the cone reads: ply_sqr is P.luma itself
getLuma = function(sq) return sq end
ply_sqr = P.luma
_getCurrentSquare = function() return P.luma end
_getAdjacentSquare = function() return P.luma end
_getPlayerDir = function() return "N" end

-- the subtile walk (800-880) reads the tile cache and tileInfo
tileInfoCache = {}
function tileInfo() return nil end
