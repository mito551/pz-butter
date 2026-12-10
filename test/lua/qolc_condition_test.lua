dofile("test/lua/stubs.lua")
local TARGET = (os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600"))
    .. "/3781012462/mods/QoLCompendium/42/media/lua/client/qolc_weapon_condition.lua"
local PATCH = "mod/PZButter_QoLCompendium/42/media/lua/client/PZB_QoLC_Condition.lua"
function require() end

-- the target's global function, cut out of its file (the rest of the file needs the game)
local f = assert(io.open(TARGET)); local src = f:read("*a"); f:close()
local a = assert(src:find("function QolcConditionFraction(Item)", 1, true))
local b = assert(src:find("\nend\n", a, true))
assert(loadstring(src:sub(a, b + 4)))()
local orig = QolcConditionFraction

local function item(max, cond)
    local it = { reads = 0 }
    function it:getConditionMax() self.reads = self.reads + 1 return max end
    function it:getCondition() self.reads = self.reads + 1 return cond end
    return it
end
dofile(PATCH)
assert(QolcConditionFraction ~= orig, "patch installed")

local x = item(10, 4)
assert(QolcConditionFraction(x) == orig(item(10, 4)) and QolcConditionFraction(x) == 0.4, "sameAsOriginal")
assert(QolcConditionFraction(item(0, 0)) == nil and QolcConditionFraction({}) == nil and QolcConditionFraction(nil) == nil, "sameAsOriginal edge cases")
assert(QolcConditionFraction(item(10, 15)) == 1 and QolcConditionFraction(item(10, -3)) == 0, "clamps like the original")

local y = item(10, 5)
assert(QolcConditionFraction(y) == 0.5); local r1 = y.reads
y.getCondition = function(self) self.reads = self.reads + 1 return 9 end   -- condition changed
for i = 2, 8 do assert(QolcConditionFraction(y) == 0.5 and y.reads == r1, "eightCallsOneRead " .. i) end
assert(QolcConditionFraction(y) == 0.9 and y.reads > r1, "ninthReads")

local z = item(0, 0)
assert(QolcConditionFraction(z) == nil); local rz = z.reads
for _ = 2, 8 do assert(QolcConditionFraction(z) == nil) end
assert(z.reads == rz, "nilResultAlsoRemembered")

local p, q = item(10, 1), item(10, 9)
assert(QolcConditionFraction(p) == 0.1 and QolcConditionFraction(q) == 0.9 and QolcConditionFraction(p) == 0.1, "twoItemsSeparate")

local before = PZB_QoLC.memo
local w = item(10, 5)
for _ = 1, 4000 do QolcConditionFraction(w) end
assert(PZB_QoLC.memo ~= before, "memoCleared")
Stubs.realPrint("ok")
