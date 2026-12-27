if not (PZButter and PZButter.smooth and PZButter.smooth.expandedstorage) then return end
-- PZ Butter patch for Expanded Storage (was the add-on PZButter_ExpandedStorage). For every loaded square the target walks all
-- objects to give its containers their size. Its handler is moved behind PZ Butter's shared square mask, so it runs only
-- on squares that hold one of its containers; its body and its list of containers stay in the target.
-- Done while the files load, not at game start, so the squares of the first world load are covered too. Client and server.
if _G.PZBExpandedStorage then return end
_G.PZBExpandedStorage = true

local FILE = "media/lua/shared/ExpandedStorage/ExpandedStorage.lua"
local function off(why) print("[PZButter_ExpandedStorage] squares off (" .. why .. ")") end

-- both files may come after this one
pcall(require, "PZButterSquares")
pcall(require, "ExpandedStorage/ExpandedStorage")

local C, S = PZButter.Census, PZButterSquares
if not (C and C.take and S and S.add and PZButter.findCallback and pzbSquareMask and pzbSquareSprites) then
    off("needs PZ Butter's handlerCensus and square mask")
    return
end
local init = PZButter.findCallback("OnGameStart", FILE)
if not init then off("start handler not found") return end
-- the old add-on replaces the target's file; its start handler works only once, so it must not be called here
local path = getFilenameOfClosure(init)
if type(path) == "string" and path:lower():find("pzbutter_expandedstorage", 1, true) then off("the old add-on is still on") return end

-- The container list is local to the target's file, but its start handler asks the sprite manager for each name on it.
-- It is called once here with a stand-in that notes the names and hands out no sprite, so nothing is set.
local names, count = {}, 0
local real = IsoSpriteManager
IsoSpriteManager = { instance = { getSprite = function(_, name)
    if type(name) == "string" and not names[name] then names[name] = true count = count + 1 end
end } }
pcall(init)
IsoSpriteManager = real

local bits = count > 0 and pzbSquareSprites("PZButter_ExpandedStorage", names)
if type(bits) ~= "number" or bits <= 0 then off("container list not found") return end
local handler, why = C.take("LoadGridsquare", FILE)
if not handler then off(tostring(why)) return end
S.add(bits, handler)
print("[PZButter_ExpandedStorage] squares on (" .. count .. " containers)")
