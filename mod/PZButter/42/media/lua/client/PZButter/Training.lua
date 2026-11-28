-- PZ Butter: aotTraining. Java (TrainingScene) calls these only after it has checked that the loaded world is the new one
-- the training run created. Items are given first: a new world has none.
if not PZButter then return end

-- An item on the ground changes the chunk, so the game's own hot save follows.
function PZButterTrainingDrop()
    getPlayer():getCurrentSquare():AddWorldInventoryItem("Base.Sheet", 0.5, 0.5, 0)
    print("[PZButter] aotTraining: dropped an item")
end

-- The game's bare-handed sheet recipe, started the way its own menus start a craft.
function PZButterTrainingCraft()
    local player = getPlayer()
    local sheet = player:getInventory():AddItem("Base.Sheet")
    local recipe = getScriptManager():getCraftRecipe("RipSheets")
    local logic = HandcraftLogic.new(player, nil, nil)
    logic:setContainers(ISInventoryPaneContextMenu.getContainers(player))
    logic:setRecipeFromContextClick(recipe, sheet)
    if logic:canPerformCurrentRecipe() then
        ISEntityUI.HandcraftStart(player, logic, false, true)
        print("[PZButter] aotTraining: crafting")
    else
        print("[PZButter] aotTraining: the craft cannot be performed")
    end
end
