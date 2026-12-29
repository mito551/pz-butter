-- Our two nodes for Hands-On Interactions' backpack swing play instead of the mod's own: one its clip without the right arm, one the right arm
-- alone, on its way into the mod's holding pose. Together they move the bones the mod's node moves, each bone by one of the two.
local G = (os.getenv("PZ_WORKSHOP") or ((os.getenv("HOME") or "") .. "/.steam/steam/steamapps/workshop/content/108600"))
local THEIRS = G .. "/3827791363/mods/HandsOnInteractionsVP/42/media/"
local function read(p) local f = io.open(p) if not f then return nil end local s = f:read("*a") f:close() return s end
local theirs, clip = read(THEIRS .. "AnimSets/player/actions/HO_Bag_Backpack_Intro.xml"), read(THEIRS .. "anims_X/Bob/Bob_HO_Bag_Backpack_Intro.x")
if not (theirs and clip) then print("xeg_backpack_node_test: skipped (original not installed)") return end
local OURS = "mod/PZButter_XensEnhancedGUI/42/media/AnimSets/player/actions/"
local ours = assert(read(OURS .. "PZB_HO_Bag_Backpack_Intro.xml"), "node missing")
local arm = assert(read(OURS .. "PZB_HO_Bag_Backpack_Intro_RightArm.xml"), "node of the right arm missing")
local hold = assert(read(THEIRS .. "AnimSets/player/actions/HO_Bag_Backpack_Loop.xml"))
local function plain(s) return (s:gsub("<!%-%-.-%-%->", "")) end
ours, arm, hold, theirs = plain(ours), plain(arm), plain(hold), plain(theirs)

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
-- the game plays nodes together only when priority and number of conditions are the same
assert(conditions(arm) == conditions(ours) and tag(arm, "m_ConditionPriority") == tag(ours, "m_ConditionPriority"), "both at the same time")
assert(tag(arm, "m_AnimName") == tag(hold, "m_AnimName") and tag(arm, "m_Looped") == "true", "the arm goes into the pose the mod holds afterwards")
local fade = tonumber(tag(arm, "m_BlendTime"))
assert(fade >= 0.6 and fade <= 0.9, "the hand is at the bag when the bag is in front, 0.9 s in")
assert(tag(arm, "m_BlendOutTime") == tag(ours, "m_BlendTime"), "closed early, both let go at the same speed")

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
local function bones(node)
    local out = {}
    for b in node:gmatch("<m_SubStateBoneWeights>(.-)</m_SubStateBoneWeights>") do
        out[#out + 1] = { tag(b, "boneName"), tonumber(tag(b, "weight") or 1), tag(b, "includeDescendants") ~= "false" }
    end
    return out
end
local rest, right = bones(ours), bones(arm)
assert(not theirs:find("m_SubStateBoneWeights"), "the mod's node now has its own bone list: look at it again")
local default = { { "Bip01_Spine1", 0.5, true }, { "Bip01_Neck", 1, true }, { "Bip01_BackPack", 1, true }, { "Bip01_Prop1", 1, true }, { "Bip01_Prop2", 1, true } }
local count = 0
for bone in pairs(parent) do
    local isArm, at = false, bone
    while at do isArm = isArm or at == "Bip01_R_Clavicle" at = parent[at] end
    local a, b, want = weight(rest, bone), weight(right, bone), weight(default, bone)
    assert(a == (isArm and 0 or want) and b == (isArm and want or 0), bone .. ": " .. a .. " and " .. b .. ", the mod's node " .. want)
    if isArm then count = count + 1 end
end
assert(count >= 5, "the right arm: collar bone, upper arm, forearm, hand, fingers")
print("xeg_backpack_node_test ok: " .. count .. " bones of the right arm go their own way")
