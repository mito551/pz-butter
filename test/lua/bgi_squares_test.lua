-- Plan 38 T32: Better Generator Info's LoadGridsquare handler goes through PZ Butter's shared square filter with the
-- special-objects bit (a generator is one of a square's special objects), and stays a plain event without the filter.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/bgi_squares_test.lua$", "")
if root == "" then root = "." end

-- anything the file touches at load time answers with a harmless stub
local stub
stub = setmetatable({}, {__index = function() return stub end, __call = function() return stub end})
local function load(withFilter)
    local added, plain = {}, {}
    local env = setmetatable({}, {__index = function(_, k) if k == "PZButterSquares" then return nil end return rawget(_G, k) or stub end})
    env.Events = setmetatable({LoadGridsquare = {Add = function(fn) plain[#plain + 1] = fn end}},
        {__index = function() return {Add = function() end} end})
    env.require = function() return stub end
    env.BGI_PowerRange = {}
    if withFilter then env.PZButterSquares = {MASK_SPECIAL = 16, add = function(mask, fn) added[#added + 1] = {mask, fn} end} end
    local chunk = assert(loadfile(root .. "/mod/PZButter_BetterGeneratorInfo/42/media/lua/client/BGI/BGI_PowerRange.lua"))
    setfenv(chunk, env)
    pcall(chunk)   -- the rest of the file may stop on a stub; the registration sits before anything that can
    return added, plain
end

local added, plain = load(true)
assert(#added == 1 and added[1][1] == 16 and type(added[1][2]) == "function", "registered through the filter with MASK_SPECIAL")
assert(#plain == 0, "not also as a plain event")
added, plain = load(false)
assert(#added == 0 and #plain == 1, "without PZ Butter's filter: the plain event, as the mod ships it")
print("bgi_squares_test: ok")
