-- F-018: the SMB QOL patch moves its generator-range LoadGridsquare handler behind the special-objects mask.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/smbqol_patch_test.lua$", "")
if root == "" then root = "." end
local FILE = root .. "/mod/PZButter/42/media/lua/client/PZButter/Mods/SMBQOL/PZB_SMBQOL_Squares.lua"

local function run(on)
    local routed = {}
    local env = setmetatable({}, {__index = _G})
    env.PZButter = on and {smooth = {smbqol = true}} or {smooth = {}}
    env.PZButterSquares = {MASK_SPECIAL = 16, route = function(label, file, mask) routed[#routed + 1] = {label, file, mask} end}
    env._G = env
    local chunk = assert(loadfile(FILE))
    setfenv(chunk, env)
    chunk()
    chunk() -- loaded twice: routes once
    return routed
end

assert(#run(false) == 0, "no switch: untouched")
local r = run(true)
assert(#r == 1 and r[1][2] == "SMB_QOL_GeneratorRange.lua" and r[1][3] == 16, "routed once with MASK_SPECIAL")
print("smbqol_patch_test: ok")
