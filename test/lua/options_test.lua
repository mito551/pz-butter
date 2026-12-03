-- R18S-B5, Plan 38 T7: every row of Options.lua's TEXT table names its key once. A duplicate Lua table key silently
-- replaces the first one, so the page would show the later title for both.
local root = arg[0]:match("^(.*)/test/lua/[^/]+$") or "."
local path = root .. "/mod/PZButter/42/media/lua/client/PZButter/Options.lua"
local seen, dup, rows = {}, {}, 0
for row in io.lines(path) do
    local key = row:match('^\t([%w_]+) = {')
    if key then
        rows = rows + 1
        if seen[key] then dup[#dup + 1] = key end
        seen[key] = true
    end
end
assert(rows > 50, "TEXT rows found: " .. rows)
assert(#dup == 0, "duplicate keys in Options.lua TEXT: " .. table.concat(dup, ", "))
print("options_test: ok")
