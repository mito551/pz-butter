local ORIG = (os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600"))
    .. "/3819012597/mods/XensEnhancedGUI/42/media/lua/client/XEG/XEG_Hud.lua"
local OVER = "mod/PZButter_XensEnhancedGUI/42/media/lua/client/XEG/XEG_Hud.lua"

local probe = io.open(ORIG)
if not probe then print("xeg_hud_corners_test: skipped (original not installed)") return end
probe:close()

dofile("test/lua/stubs.lua")

-- corners is a file-local: cut it (and the SHIM table above it) out of the file text and run it alone
local function load_corners(path)
    local f = assert(io.open(path)); local s = f:read("*a"); f:close()
    local a = assert(s:find("local SHIM = {}", 1, true))
    local b = assert(s:find("\nend\n", assert(s:find("local function corners(", 1, true)), true))
    local fn = assert(loadstring(s:sub(a, b + 4) .. "\nreturn corners"))
    return fn()
end

local function run(corners, cornersGlobal)
    xegCorners = cornersGlobal
    local calls = {}
    local j = { DrawTextureScaledColor = function(self, ...) calls[#calls + 1] = { ... } end }
    corners(j, 11, 21, 40, 40, 6, 1, .1, .2, .3, .4)
    return calls
end

local base = run(load_corners(ORIG), nil)
assert(#base == 8)
local over = load_corners(OVER)

local jcalls
local function stub(ret) return function(...) jcalls = { ... } return ret end end

local n = run(over, nil)
assert(#n == 8, "no jar: 8 calls")
for i = 1, 8 do for k = 1, 9 do assert(n[i][k] == base[i][k], "same args " .. i .. "/" .. k) end end

assert(#run(over, stub(true)) == 0, "jar true: 0 Lua draws")
assert(jcalls[2] == 11 and jcalls[11] == .4, "jar got the arguments")
assert(#run(over, stub(false)) == 8, "jar false: Lua draws")
xegCorners = nil
Stubs.realPrint("ok")
