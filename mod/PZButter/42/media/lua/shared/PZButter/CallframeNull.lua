-- With pz-luajit (LuaJIT in place of the game's Lua engine) getCurrentCoroutine() returns nil, and the game's
-- getCoroutineCallframeStack(nil, i) then throws a NullPointerException in Java. Skill Recovery Journal asks for the
-- calling file on every XP gain (Events.AddXP), so each gain logged a ~40 line stack trace; Starlit, zdk, error
-- magnifier and others make the same call. A nil coroutine now answers nil (no frame), which those callers already
-- handle. Every other call goes to the game's function unchanged.
local orig = getCoroutineCallframeStack
if type(orig) ~= "function" or _G.PZButterCallframeNull then return end
_G.PZButterCallframeNull = true

function getCoroutineCallframeStack(co, i)
    if co == nil then return nil end
    return orig(co, i)
end
