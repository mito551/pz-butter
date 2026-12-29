-- Our node for Hands-On Interactions' backpack swing: taken before the mod's own, same clip, and the same bones move except the right arm.
local G = (os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600"))
local THEIRS = G .. "/3827791363/mods/HandsOnInteractionsVP/42/media/"
local function read(p) local f = io.open(p) if not f then return nil end local s = f:read("*a") f:close() return s end
local theirs, clip = read(THEIRS .. "AnimSets/player/actions/HO_Bag_Backpack_Intro.xml"), read(THEIRS .. "anims_X/Bob/Bob_HO_Bag_Backpack_Intro.x")
if not (theirs and clip) then print("xeg_backpack_node_test: skipped (original not installed)") return end
local ours = assert(read("mod/PZButter_XensEnhancedGUI/42/media/AnimSets/player/actions/PZB_HO_Bag_Backpack_Intro.xml"), "node missing")
ours, theirs = ours:gsub("<!%-%-.-%-%->", ""), theirs:gsub("<!%-%-.-%-%->", "")

local function tag(s, name) return s:match("<" .. name .. ">%s*(.-)%s*</" .. name .. ">") end
for _, name in ipairs({ "m_AnimName", "m_Looped", "m_BlendTime", "m_SpeedScale", "m_SyncTrackingEnabled" }) do
    assert(tag(ours, name) == tag(theirs, name), name .. " differs from the mod's own node")
end
local function conditions(s)
    local out = {}
    for c in s:gmatch("<m_Conditions>(.-)</m_Conditions>") do out[#out + 1] = tag(c, "m_Name") .. "=" .. tag(c, "m_Value") end
    table.sort(out)
    return table.concat(out, " ")
end
assert(conditions(ours) == conditions(theirs), "conditions: " .. conditions(ours))
assert(tonumber(tag(ours, "m_ConditionPriority")) > tonumber(tag(theirs, "m_ConditionPriority") or 0), "ours has to come first")

-- the skeleton from the clip, then the game's rule (AnimationTrack.initBoneWeights): the highest weight that names a bone or one above it
local parent, stack = {}, {}
for line in clip:sub(clip:find("\nFrame ") or 1):gmatch("[^\n]+") do
    local name = line:match("^%s*Frame%s+([%w_]+)%s*{")
    if name then parent[name] = stack[#stack] or false for i = #stack, 1, -1 do if stack[i] then parent[name] = stack[i] break end end end
    for c in line:gmatch("[{}]") do
        if c == "{" then stack[#stack + 1] = name or false name = nil else stack[#stack] = nil end
    end
    if line:find("AnimationSet") then break end
end
assert(parent.Bip01_R_Hand == "Bip01_R_Forearm" and parent.Bip01_R_Clavicle == "Bip01_Neck", "skeleton read")
local function weight(list, bone)
    local w = 0
    for _, b in ipairs(list) do
        local at = bone
        while at do
            if at == b[1] and (at == bone or b[3]) then w = math.max(w, b[2]) end
            at = parent[at]
        end
    end
    return w
end
local mine = {}
for b in ours:gmatch("<m_SubStateBoneWeights>(.-)</m_SubStateBoneWeights>") do
    mine[#mine + 1] = { tag(b, "boneName"), tonumber(tag(b, "weight") or 1), tag(b, "includeDescendants") ~= "false" }
end
assert(not theirs:find("m_SubStateBoneWeights"), "the mod's node now has its own bone list: look at it again")
local default = { { "Bip01_Spine1", 0.5, true }, { "Bip01_Neck", 1, true }, { "Bip01_BackPack", 1, true }, { "Bip01_Prop1", 1, true }, { "Bip01_Prop2", 1, true } }
local still = 0
for bone in pairs(parent) do
    local arm, at = false, bone
    while at do arm = arm or at == "Bip01_R_Clavicle" at = parent[at] end
    local want = arm and 0 or weight(default, bone)
    assert(weight(mine, bone) == want, bone .. ": " .. weight(mine, bone) .. " instead of " .. want)
    if arm then still = still + 1 end
end
assert(still >= 5, "the right arm: collar bone, upper arm, forearm, hand, fingers")
print("xeg_backpack_node_test ok: " .. still .. " bones of the right arm stay as they are")
