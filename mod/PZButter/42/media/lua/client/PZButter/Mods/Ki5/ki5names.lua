if not (PZButter and PZButter.smooth and PZButter.smooth.ki5) then return end
-- Facts from KI5 Vehicle Performance Patch 1.0.0 (Workshop 3808100388): handler names and the vehicle script-name
-- substring each handler checks. Not code.
PZButter.Ki5PerfKnown = { ["92a85972f6c7c1386db39508ed231895d10e733423238ff2346c01e8f39ea369"] = true }
PZButter.Ki5Names = {
    {name="MST69.SyncRearWindows", owner="MST69", fn="SyncRearWindows", kind="sync", types={"69fordMustang"}, onFoot="none"},
    {name="RR91.SyncRearWindows", owner="RR91", fn="SyncRearWindows", kind="sync", types={"91range2"}, onFoot="none"},
    {name="DG70.SyncRearWindows", owner="DG70", fn="SyncRearWindows", kind="sync", types={"70dodge"}, onFoot="none"},
    {name="CAM69.SyncRearWindows", owner="CAM69", fn="SyncRearWindows", kind="sync", types={"69camaro"}, onFoot="none"},
    {name="CHR69.SyncRearWindows", owner="CHR69", fn="SyncRearWindows", kind="sync", types={"69charger"}, onFoot="none"},
    {name="GTR73.SyncRearWindows", owner="GTR73", fn="SyncRearWindows", kind="sync", types={"73nissanGTR"}, onFoot="none"},
    {name="CHE70.SyncRearWindows", owner="CHE70", fn="SyncRearWindows", kind="sync", types={"70chevelle"}, onFoot="none"},
    {name="JP82.DorothyAnemometer", owner="JP82", fn="DorothyAnemometer", kind="sync", types={"82jeepJ10t"}, onFoot="none"},
    {name="CNY76.PopupLights", owner="CNY76", fn="PopupLights", kind="sync", types={"76chryslerNewYorker"}, onFoot="none"},
    {name="CNY76.LiquorBeacon", owner="CNY76", fn="LiquorBeacon", kind="sync", types={"76chryslerNewYorkerTPB"}, onFoot="none"},
    {name="CHR69.PopupLights", owner="CHR69", fn="PopupLights", kind="sync", types={"69charger"}, onFoot="none"},
    {name="AE92.PopupLights", owner="AE92", fn="PopupLights", kind="sync", types={"87toyotaCorollaAE92trueno"}, onFoot="none"},
    {name="B700.stahp", owner="B700", fn="stahp", kind="sync", types={"87fordB700school"}, onFoot="none"},
    {name="DEF89.WindshieldVents", owner="DEF89", fn="WindshieldVents", kind="sync", types={"89defender"}, onFoot="none"},
    {name="STP85.SideVent", owner="STP85", fn="SideVent", kind="sync", types={"85chevyStepVan"}, onFoot="none"},
    {name="OLD84.pvFixFallback", owner="OLD84", fn="pvFixFallback", kind="sync", ms=250, types={"84oldsmobile98"}, onFoot="none"},
    {name="DEV84.pvFixFallback", owner="DEV84", fn="pvFixFallback", kind="sync", ms=250, types={"84cadillacDeVille"}, onFoot="none"},
    {name="ELE84.pvFixFallback", owner="ELE84", fn="pvFixFallback", kind="sync", ms=250, types={"84buickElectra"}, onFoot="none"},
}
