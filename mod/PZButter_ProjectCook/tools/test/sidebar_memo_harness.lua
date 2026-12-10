-- harness for the PJCK_CookingUI sidebar memo override (run: lua tools/test/sidebar_memo_harness.lua)
local function loadInto(env, path)
    local f = assert(io.open(path, "r"))
    local text = f:read("*a")
    f:close()
    for k, v in pairs(_G) do
        if env[k] == nil then env[k] = v end
    end
    env._G = env
    assert(load(text, "@" .. path, "t", env))()
end

local base = "42/media/lua/client/Project_Cook"
local env = {}
local texCalls = 0
local setters = 0
local core = { size = 2, font = 100 }
env.getCore = function()
    return {
        getOptionSidebarSize = function() return core.size end,
        getOptionFontSizeReal = function() return core.font end,
        getGameMode = function() return "" end,
    }
end
env.getTexture = function(p)
    texCalls = texCalls + 1
    return { path = p }
end
local panels = {}
env.getPlayerData = function(n)
    return { equipped = panels[n] }
end
env.getTimestampMs = function() return 1000 end
env.getMouseX = function() return 0 end
env.getMouseY = function() return 0 end
env.require = function() end
env.ISEquippedItem = {}
local fired = {}
env.Events = setmetatable({}, { __index = function(t, k)
    local e
    if k == "OnGameStart" then
        e = { Add = function(f) fired[#fired + 1] = f end, Remove = function() end }
    else
        e = { Add = function() end, Remove = function() end }
    end
    rawset(t, k, e)
    return e
end })
env.ISPanel = { derive = function(_, n) return { name = n } end }
env.ISPanel = setmetatable({}, { __call = function(t, x) return {} end })
-- ISPanel:new is called as ISPanel:new(x) inside ISCraftingPopup:new stubs; keep simple
env.ISPanel = {
    setX = function() setters = setters + 1 end,
    setY = function() setters = setters + 1 end,
    setWidth = function() setters = setters + 1 end,
    setHeight = function() setters = setters + 1 end,
    addToUIManager = function() end,
    removeFromUIManager = function() end,
    setVisible = function() end,
    isMouseOver = function() return false end,
    getIsVisible = function() return false end,
    getAbsoluteX = function() return 0 end,
    getAbsoluteY = function() return 0 end,
    getWidth = function() return 0 end,
    getHeight = function() return 0 end,
    hideTooltip = function() end,
    initialise = function() end,
    new = function(_, x)
        return setmetatable({}, { __index = env.ISPanel })
    end,
    derive = function(_, n)
        return setmetatable({}, { __index = env.ISPanel })
    end,
}

loadInto(env, base .. "/PJCK_CookingUI.lua")

for _, f in ipairs(fired) do pcall(f) end -- OnGameStart: install the ISEquippedItem wraps

local IE = env.ISEquippedItem

local fails = 0
local function check(name, ok)
    if not ok then fails = fails + 1 print("FAIL: " .. name) else print("ok: " .. name) end
end

check("prerender replaced", type(IE.prerender) == "function")
check("checkSidebarSizeOption replaced", type(IE.checkSidebarSizeOption) == "function")

-- drive checkSidebarSizeOption with a panel: builds the popup + geometry
local panel = {
    playerNum = 0,
    chr = { getPlayerNum = function() return 0 end },
    craftingBtn = { getX = function() return 1 end, getY = function() return 2 end, isMouseOver = function() return false end },
    getAbsoluteX = function() return 10 end,
    getAbsoluteY = function() return 20 end,
    getPlayerNum = function() return 0 end,
    isMouseOver = function() return false end,
}
panels[0] = panel
IE.initialise(panel)
check("setters ran on first call", setters >= 4)
check("two textures built for width 64", texCalls == 2)

-- same options again: memo holds
IE.checkSidebarSizeOption(panel, panel, panel)
check("no new textures at same width", texCalls == 2)
check("setters ran again", setters >= 5)

-- option change 2 -> 3 (width 80): two new textures
core.size = 3
IE.checkSidebarSizeOption(panel, panel, panel)
check("new width builds two new textures", texCalls == 4)

-- same new width again: memo holds
IE.checkSidebarSizeOption(panel, panel, panel)
check("memo holds for new width", texCalls == 4)

-- absent panel: guard returns without error
IE.checkSidebarSizeOption(nil, nil, nil)
check("nil panel tolerated", texCalls == 4)

-- prerender replacement with nil PJCK_original_* tolerated
env.ISEquippedItem.PJCK_original_prerender = nil
local ok, err = pcall(IE.prerender, panel)
if not ok then print("prerender err: " .. tostring(err)) end
check("prerender without original tolerated", ok)

if fails == 0 then print("ALL OK") else os.exit(1) end
