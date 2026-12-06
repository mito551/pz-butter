if not (PZButter and PZButter.smooth and PZButter.smooth.shelfcontents3d) then return end
-- Shelf Contents 3D mod patch: tells the Java side a container changed, so the next shelf check runs.
if Events.OnContainerUpdate then
    Events.OnContainerUpdate.Add(function()
        if pzbShelfDirty then pzbShelfDirty() end
    end)
end
