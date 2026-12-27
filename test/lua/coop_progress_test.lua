-- Hosting a game while it downloads mods: the game's own handler (CoopOptionsScreen.lua) takes the second word of the count line as the
-- number; in several languages that word is text, and the next progress line divides by nil.
local here = debug.getinfo(1, "S").source:sub(2)
local root = here:gsub("[/\\]?test/lua/coop_progress_test.lua$", "")
if root == "" then root = "." end
local GAME = (os.getenv("PZ_GAME") or (os.getenv("HOME") .. "/.steam/steam/steamapps/common/ProjectZomboid")) .. "/media/lua/"
local function read(p) local f = io.open(p, "rb"); if not f then return nil end; local s = f:read("*a"); f:close(); return (s:gsub("\r", "")) end
local screen, utils = read(GAME .. "client/OptionScreens/CoopOptionsScreen.lua"), read(GAME .. "shared/luautils.lua")
if not screen then print("skipped (no game files)") return end

local function event()
    local l = {}
    return { Add = function(f) l[#l + 1] = f end,
        fire = function(...) local bad = 0; for _, f in ipairs(l) do if not pcall(f, ...) then bad = bad + 1 end end; return bad end }   -- as LuaEventManager: an error ends one listener only
end

local function host(count, progress)
    Events = { OnMainMenuEnter = event(), OnCoopServerMessage = event() }
    PZButter = {}
    luautils = {}
    assert(loadstring(utils:match("luautils%.stringStarts = function.-\nend\n") .. utils:match("function luautils%.split%(.-\nend\n")))()
    function getText(key, a, b)
        local t = key:find("_Count$") and count or key:find("_Progress$") and progress or key
        return (t:gsub("%%1", a or "%%1"):gsub("%%2", b or "%%2"))
    end
    CoopOptionsScreen = { instance = { workshopCount = 0, nextProgress = 0 } }
    assert(loadstring("local PROGRESS_BAR_STEP, PROGRESS_BAR_WORKSHOP_WEIGHT = 1/13, 1/4\n"
        .. screen:match("function CoopOptionsScreen%.onCoopServerMessage.-\nend")))()
    dofile(root .. "/mod/PZButter/42/media/lua/client/PZButter/CoopProgress.lua")
    Events.OnCoopServerMessage.Add(CoopOptionsScreen.onCoopServerMessage)   -- the screen is made in the game's own OnMainMenuEnter, before ours
    Events.OnMainMenuEnter.fire()
    Events.OnMainMenuEnter.fire()   -- back in the menu: added once
    return CoopOptionsScreen.instance
end

for lang, t in pairs {
    RU = { "Количество элементов мастерской %1", "Загружено %1 из %2" }, KO = { "창작마당 아이템 수 %1", "다운로드 중 %1 / %2" },
    ES = { "Cantidad de elementos del Workshop descargados: %1", "Descargados %1 de %2" }, EN = { "WorkshopItemsCount %1", "Downloaded %1 of %2" } } do
    local i = host(t[1], t[2])
    local function line(s, n) return (s:gsub("%%1", n):gsub("%%2", "12")) end
    Events.OnCoopServerMessage.fire("status", nil, line(t[1], "12"))
    assert(i.workshopCount == 12, lang .. ": " .. tostring(i.workshopCount))
    assert(Events.OnCoopServerMessage.fire("status", nil, line(t[2], "3")) == 0, lang .. ": the progress line fails")
    assert(math.abs(i.nextProgress - 1 / 4 / 12) < 1e-9, lang .. ": one item of twelve: " .. i.nextProgress)
end

local i = host("Itens da Oficina %1", "Baixados %1 de %2")
Events.OnCoopServerMessage.fire("status", nil, "Itens da Oficina ?")
assert(i.workshopCount == 1, "no number in the line: 1, never nil")
CoopOptionsScreen.instance = nil
assert(Events.OnCoopServerMessage.fire("status", nil, "Baixados 1 de 2") == 0, "no hosting screen: nothing happens")
print("coop_progress_test ok")
