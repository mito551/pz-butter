# Progress

- P0 recon: done (see 00-inventory.md)
- P1 per-feature scan: done (categories A–G; evidence in REPORT.md §3)
- P2 cross-feature matrix: done (see 02-matrix.md)
- P3 consolidation proposals: done (P-01…P-13, P-10 rejected)
- P4 gap fill (§7.3): done — UiRetain read end to end (F-014), BootFast 17 sections
  mapped (F-015), LuaPatches 8 sections/9 guards mapped (no finding), Rewrites bodies
  read (F-017, F-018). §7.3 now lists only Lua sources, fix-mod jars, bench/ and the
  weave internals as uncovered.
- P5 correction: P-02's proposed base class renamed `Window` -> `OwnerWindow` (pzbutter.Window already exists, Window.java).
- P5 note: symbol-frequency dead-method scans are unreliable in this tree (qualified calls, ::refs,
  GLSL-in-string). Result folded into §7.2 as a not-issue (~5 unused private helpers, no change).
