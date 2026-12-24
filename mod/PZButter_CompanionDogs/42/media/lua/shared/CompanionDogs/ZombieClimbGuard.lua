--[[
    CD_Perf build of Companion Dogs. Same behaviour, much less work per tick.
    Regenerate with tools/build_cd.py after every update of Companion Dogs.
]]
do
    local m = getModInfoByID and getModInfoByID("CompanionDogs")
    local v = m and m:getModVersion()
    if v and v ~= "0.9.2" then
        print("[CD_Perf] WARNING: Companion Dogs is " .. tostring(v) .. ", this override was built from 0.9.2; regenerate CD_Perf with tools/build_cd.py")
    end
end

CompanionDogs = CompanionDogs or {}
local CD = CompanionDogs

-- Zumbi que pula janela ou cerca baixa com um cao de alvo derrubava o jogo: no evento CheckAttack do
-- pulo a engine chama attackFromWindowsLunge no alvo, que le getMoodles() sem testar nulo, e animal
-- nasce sem Moodles. A troca de estado chega antes de qualquer evento de animacao do pulo, e sem alvo o
-- CheckAttack nao faz nada. Fica no shared porque roda onde o zumbi e simulado: SP, o client dono do
-- zumbi e o servidor.
local climbWindow = ClimbThroughWindowState.instance()
local climbFence = ClimbOverFenceState.instance()
-- O arremesso pela janela do agarrao tem a mesma chamada, mas a classe nao e exposta ao Lua: a
-- instancia e reconhecida pelo nome na primeira vez que um zumbi entra nele mirando um cao.
local thrownOut = nil
local other = {}  -- CD_Perf: states seen that are none of the three

---@param chr IsoGameCharacter
---@param cur any new AI state
local function dropDogTargetOnClimb(chr, cur)
    if cur == nil then return end
    local known = cur == climbWindow or cur == climbFence or cur == thrownOut
    if not known then
        if thrownOut ~= nil or other[cur] then return end
        if not string.find(tostring(cur), "GrappledThrownOutWindowState", 1, true) then
            other[cur] = true
            return
        end
    end
    if not instanceof(chr, "IsoZombie") then return end
    local t = chr:getTarget()
    if t == nil or not CD.isDog(t) then return end
    if not known then
        thrownOut = cur
    end
    chr:setTarget(nil)
    CD.perfCount("zclimb.drop")
end

CD.evAdd(Events.OnAIStateChange, dropDogTargetOnClimb, "evt.zclimb")
