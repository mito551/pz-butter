-- TIYL journal handlers: every tick for BURST ticks after a character is created, then once a second.
local FILE = "media/lua/client/ThisIsYourLife/TIYLSurvivorJournal.lua"
local calls, order = { a = 0, b = 0, c = 0 }, {}
local function h(n) return function() calls[n] = calls[n] + 1; order[#order + 1] = n end end
local entries = {
    { fn = h("a"), file = "c:/x/" .. FILE:lower() }, { fn = h("b"), file = "c:/x/" .. FILE:lower() },
    { fn = function() error("other mod's handler must not be taken") end, file = "c:/x/other.lua" },
    { fn = h("c"), file = "c:/x/" .. FILE:lower() },
}
local on = {}
Events = setmetatable({}, { __index = function(t, n)
    local e = { Add = function(f) on[n] = on[n] or {}; table.insert(on[n], f) end }
    t[n] = e
    return e
end })
PZButter = { smooth = { thisisyourlife = true }, Census = {
    finish = function() end,
    route = function(event, match)
        assert(event == "OnTick")
        local found, at
        for i, e in ipairs(entries) do
            if match(e) then
                if found then return nil, "more than one match" end
                found, at = e, i
            end
        end
        if not found then return nil, "no match" end
        table.remove(entries, at)
        return found.fn
    end,
} }

local now = 0
getTimestampMs = function() return now end
dofile("mod/PZButter/42/media/lua/client/PZButter/Mods/ThisIsYourLife/PZB_TIYL_Journal.lua")
for _, f in ipairs(on.OnGameStart) do f() end
assert(#entries == 1, "three TIYL handlers taken, the other left")
assert(#on.OnTick == 1, "one dispatcher")
local function ticks(n, ms) for _ = 1, n do now = now + (ms or 33); on.OnTick[1]() end end
ticks(60)
assert(calls.a == 60 and calls.b == 60 and calls.c == 60, "burst: every tick")
assert(order[1] == "a" and order[2] == "b" and order[3] == "c", "registration order kept")
ticks(100, 100)   -- 10 s at 10 fps
assert(calls.a == 70 and calls.c == 70, "then once a second, got " .. calls.a)
ticks(1000, 10)   -- 10 s at 100 fps: the same ten runs
assert(calls.a == 80, "frame rate must not matter, got " .. calls.a)
for _, f in ipairs(on.OnCreatePlayer) do f() end
ticks(60)
assert(calls.a == 140, "a new character restarts the burst")
print("thisisyourlife_journal_test ok")
