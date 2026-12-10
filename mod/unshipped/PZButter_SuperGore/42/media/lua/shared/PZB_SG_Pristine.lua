-- PZ Butter fix for Super Gore: the "pristine" stamp (SG-1, SG-2).
-- A zombie with no cut field and no saved entry stays that way until one of the things pristine() compares changes.
PZB_SG = PZB_SG or {}
local S = PZB_SG
if S.pristine then return end

S.gen = getTimestampMs()
S.d = nil

function S.refresh()
    local ok, d = pcall(ZombieDismemberment.getData)
    if ok and type(d) == "table" then S.d = d end
end

function S.pristine(md)
    local d = S.d
    return d ~= nil and md.ZD_pzbGen == S.gen and md.ZD_pzbRev == d.revision and md.ZD_pzbId == md.ZD_trueID
        and md.ZD_L == nil and md.ZD_R == nil and md.ZD_LegL == nil and md.ZD_LegR == nil and md.ZD_Head == nil
end

function S.stamp(md)
    local d, id = S.d, md.ZD_trueID
    if d == nil or id == nil then return end
    if md.ZD_L ~= nil or md.ZD_R ~= nil or md.ZD_LegL ~= nil or md.ZD_LegR ~= nil or md.ZD_Head ~= nil then return end
    if d.zombies[id] ~= nil then return end
    md.ZD_pzbGen, md.ZD_pzbRev, md.ZD_pzbId = S.gen, d.revision, id
end

-- Called once at OnGameStart, single player only.
function S.install()
    if S.installed then return end
    S.installed = true
    S.refresh()
    Events.OnTick.Add(S.refresh)
    local function bump() S.gen = S.gen + 1; S.refresh() end
    Events.OnReceiveGlobalModData.Add(bump)
    Events.OnInitGlobalModData.Add(bump)
end
