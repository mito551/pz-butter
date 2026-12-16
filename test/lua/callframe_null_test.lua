-- getCoroutineCallframeStack(nil, i) answers nil instead of throwing; real coroutines reach the game's function.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/callframe_null_test.lua$", "")
if root == "" then root = "." end
local FILE = root .. "/mod/PZButter/42/media/lua/shared/PZButter/CallframeNull.lua"

local calls = {}
local function fresh()
    _G.PZButterCallframeNull = nil
    getCoroutineCallframeStack = function(co, i)
        calls[#calls + 1] = { co, i }
        if co == nil then error("NullPointerException: c is null") end
        return "frame" .. i
    end
    dofile(FILE)
end

fresh()
assert(getCoroutineCallframeStack(nil, 0) == nil, "nil coroutine must answer nil")
assert(#calls == 0, "nil coroutine must not reach the game's function")
local co = {}
assert(getCoroutineCallframeStack(co, 3) == "frame3", "a coroutine goes to the game's function")
assert(calls[1][1] == co and calls[1][2] == 3, "arguments unchanged")

local wrapped = getCoroutineCallframeStack
dofile(FILE)   -- a second load in the same env must not wrap twice
assert(getCoroutineCallframeStack == wrapped, "double wrap")

-- absent function (server without the call): nothing installed, no error
_G.PZButterCallframeNull = nil
getCoroutineCallframeStack = nil
dofile(FILE)
assert(getCoroutineCallframeStack == nil and _G.PZButterCallframeNull == nil, "must do nothing when the game lacks the function")
print("callframe_null_test: ok")
