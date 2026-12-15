# pz-horde code in Butter Smooth Frames

The crowd engine in this folder (`pzbutter.horde`) is adapted directly from
[pz-horde](https://github.com/holydrug/pz-horde) by holydrug, under the MIT
licence, and redistributed here under Butter Smooth Frames' GPLv3. The MIT
notice below is preserved and pz-horde is credited in the project README and
in the mod's description.

pz-horde ships as its own `-javaagent`; the code here runs through
ZombieBuddy's preload and Butter Smooth Frames' patch pipeline instead, and
its switches live in `Zomboid/PZButter.properties` and Options > Mods. The
agent, patcher and switch layers of the original are not ported.

## Licence

```
MIT License

Copyright (c) 2026 holydrug

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## File map

Every file carries the header `// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).`
The map below is filled in as the port's stages land.

| here | from pz-horde |
|---|---|
| ZState.java | core/Z.java |
| HordeCore.java | core/CoreHooks.java + core/World.java + core/Frame.java |
| HordeCorePatches.java | core/CoreModule.java (hooks; the raw field add is below) |
| HordeRewrites.java | core/CoreModule.java (the `horde$` field add, as a FastTransform rewrite) |
| Sched.java | sched/Sched.java |
| Tune.java | sched/Tune.java + core/Cfg.java |
| Fast.java | sched/Fast.java |
| HordeSchedPatches.java | sched/SchedModule.java |
| HordeSchedRewrites.java | sched/SchedModule.java (the getECSComponent call-site swap, as a FastTransform rewrite) |
| Bones.java | anim/Bones.java |
| Clips.java | anim/Clips.java |
| M.java | anim/M.java |
| Act.java | anim/Act.java |
| Prep.java | anim/Prep.java |
| Draw.java | anim/Draw.java |
| HordeAnimPatches.java | anim/AnimModule.java + Act.patch + Prep.patch |
| Crowd.java | render/Crowd.java |
| CrowdDrawer.java | render/CrowdDrawer.java |
| Atlas.java | render/Atlas.java |
| Page.java | render/Page.java |
| Slot.java | render/Slot.java |
| Job.java | render/Job.java |
| Lazy.java | render/Lazy.java |
| HordeRenderPatches.java | render/RenderModule.java |
| Events.java | perf/Events.java (the tick/cloth/loot/eyes/scan bits not ported; merged into LuaPatches' Trigger hook) |
| Filter.java, Known.java | perf/Filter.java, perf/Known.java |
| Ui.java | perf/Ui.java |
| Panels.java | perf/Panels.java |
| Cars.java | perf/Cars.java |
| Mask.java | perf/Mask.java |
| Blood.java | perf/Blood.java |
| Pack.java | perf/Pack.java |
| Dolls.java | perf/Dolls.java |
| Early.java | perf/Early.java |
| Tab.java | perf/Tab.java |
| HordePerfPatches.java | perf/PerfModule.java (holders) |
| HordePerfRewrites.java | perf/PerfModule.java (the call swaps) + Tab.patch |
| (not ported: Pool.java — pz-butter's FrameBatch pool runs the batches; Smooth/Diag/Why/Hid/Check/Slow — dev and diagnostics layers; Spike/Stat/Cloth/Loot/Scan/Eyes — the perf module's mod-specific throttles beyond the event filters) | |
