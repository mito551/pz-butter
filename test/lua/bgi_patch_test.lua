-- C-316: the Better Generator Info patch in PZ Butter core: the square handler goes behind the special-objects mask, and the
-- hours-left consumption gets the GeneratorFuelConsumption factor once, only while the target still returns the raw value.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/bgi_patch_test.lua$", "")
if root == "" then root = "." end
local FILE = root .. "/mod/PZButter/42/media/lua/client/PZButter/Mods/BetterGeneratorInfo/PZB_BGI_Patch.lua"

local function run(opts)
    local routed, starts = {}, {}
    local env = setmetatable({}, {__index = _G})
    env.print = function() end
    env.Events = {OnGameStart = {Add = function(fn) starts[#starts + 1] = fn end}}
    env.PZButter = opts.on and {smooth = {bettergeneratorinfo = true}} or {smooth = {}}
    env.PZButterSquares = {MASK_SPECIAL = 16, route = function(label, file, mask) routed[#routed + 1] = {label, file, mask} end}
    env.getSandboxOptions = function()
        return {getOptionByName = function() return {getValue = function() return 0.25 end} end}
    end
    local H = {getLphOrPctPerHour = opts.fn}
    env.BGI = {Helpers = H}
    env._G = env
    local chunk = assert(loadfile(FILE))
    setfenv(chunk, env)
    chunk()
    for _, f in ipairs(starts) do f() end
    return routed, H, env
end

local raw = function(gen)
    local ok, v = pcall(function() return gen:getTotalPowerUsing() end)
    if not ok or type(v) ~= "number" or v <= 0 then return 0, "lph" end
    return v, "lph"
end

-- off without the target's switch: nothing happens
local routed, H = run({on = false, fn = raw})
assert(#routed == 0 and H.getLphOrPctPerHour == raw, "no switch: untouched")

-- on: routed by file name with the special mask; consumption times the sandbox factor
routed, H = run({on = true, fn = raw})
assert(#routed == 1 and routed[1][2] == "BGI_PowerRange.lua" and routed[1][3] == 16, "routed with MASK_SPECIAL")
local v, unit = H.getLphOrPctPerHour({getTotalPowerUsing = function() return 2 end})
assert(v == 0.5 and unit == "lph", "2 x 0.25 liters an hour, got " .. tostring(v))
v = H.getLphOrPctPerHour({getTotalPowerUsing = function() return 0 end})
assert(v == 0, "no consumption stays 0")

-- a target that already applies the factor (the probe does not come back raw) is left alone
local fixed = function(gen) return gen:getTotalPowerUsing() * 0.1, "lph" end
routed, H = run({on = true, fn = fixed})
assert(H.getLphOrPctPerHour == fixed, "already fixed upstream: not wrapped again")
print("bgi_patch_test: ok")
