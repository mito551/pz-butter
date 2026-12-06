-- Plan 35 Task 3: the PLLootG and Legendary Utility Loot patches move one handler behind the shared square mask.
dofile("test/lua/stubs.lua")
function require() end
local CASES = {
    { patch = "mod/PZButter_PLLootG/42/media/lua/client/PZB_PLLootG_Squares.lua", target = "PLLootG", mask = 72,
      file = "media/lua/server/items/pllootg_knowncompatibilityserver.lua" },
    { patch = "mod/PZButter/42/media/lua/client/PZButter/Mods/LegendaryUtilityLoot/PZB_LUL_Squares.lua", target = "Legendary Utility Loot", mask = 64,
      file = "media/lua/shared/lul_fridgebuild.lua" },
}
local function setup(c, opt)
    local env = { added = {}, routed = {}, lines = {} }
    local start
    Events.OnGameStart = { Add = function(f) start = f end }
    Events.LoadGridsquare = { Add = function(f) env.readded = f end }
    function isClient() return opt.mp == true end
    function isServer() return false end
    local handler = function() end
    env.handler = handler
    PZButter = { smooth = { legendaryutilityloot = true, pllootg = true }, Census = not opt.noCore and {
        finish = function() end,
        routeByFile = function(event, suffix)
            env.routed[#env.routed + 1] = event .. " " .. suffix:lower()
            if not opt.notFound then return handler end
        end } or nil }
    PZButterSquares = not opt.noSquares and { MASK_WORLD_ITEMS = 8, MASK_CONTAINER = not opt.oldCore and 64 or nil,
        add = function(mask, fn) env.added[#env.added + 1] = { mask = mask, fn = fn } return true end } or nil
    pzbSquareMask = function() return 0 end
    print = function(s) env.lines[#env.lines + 1] = s end
    dofile(c.patch)
    assert(start, "registers at OnGameStart")
    start()
    start()
    return env
end
for _, c in ipairs(CASES) do
    local e = setup(c, {})
    assert(#e.routed == 1 and e.routed[1] == "LoadGridsquare " .. c.file, "one takeover by file: " .. tostring(e.routed[1]))
    assert(#e.added == 1 and e.added[1].mask == c.mask and e.added[1].fn == e.handler, c.target .. " mask")
    assert(e.lines[1] == "[PZButter] " .. c.target .. ": square handler via PZButterSquares (mask " .. c.mask .. ")", e.lines[1])
    for _, opt in ipairs({ { mp = true }, { noCore = true }, { noSquares = true }, { oldCore = true }, { notFound = true } }) do
        local off = setup(c, opt)
        assert(#off.added == 0 and off.readded == nil, c.target .. " stays off")
        assert(off.lines[1] and off.lines[1]:find("squares off", 1, true), "off is logged")
        if not opt.notFound then assert(#off.routed == 0, "nothing is taken over") end
    end
end
Stubs.realPrint("ok")
