<!-- claude-reflect: learned rules (saved from the band; edit freely) -->
Where code lives and what connects to what: the floorplan map (`floorplan/` in the main checkout `~/Projects/coding/pz-butter`; query commands in its `CLAUDE.local.md`). Open work: `docs/TODO.md`. Old history and decisions up to 2026-11-07 only: `~/Projects/coding/pz-butter-docs-archive/MAP.md` (archived 2026-12-05, not kept current), next to the finished docs from before 2026-11-08 (same relative paths; `.superpowers/sdd/` → `sdd/`).

## Learned rules
- Never read or copy pzopt source code (clean-room requirement); work from the game's bytecode.
- Do not launch the game for smoke runs without asking first; only run it when the user confirms the PC is unattended.
- In the README, list every mod this project covers or is inspired by, and use the words "inspire" and "cover", not "(re-)implement".
- Enable a feature by default when it is a clear win (even ~2%); decide other features by testing FPS, load time, and stability tradeoffs.
- Treat mono-42.22 as the target branch (since 2026-12-07, replacing pz-42.22: it holds everything from plan 39 and plan 40, tested); apply patches to pz-42.21 only by backporting or cherry-picking them from mono-42.22.
- Build pz-42.21 through GitHub Actions rather than locally, and autosign jars on build like the main pzbutter project.
- Include all mods in the Workshop item except those whose license explicitly forbids redistribution, and (for 1.0) fix mods whose A/B showed no gain; those stay in mod/UNSHIPPED until a refinery round measures a gain.
- Use the Proton version of the game for all testing from now on, including stock and PZO runs, and re-run earlier tests on it.
- Develop on the mono-42.22 branch, then carry changes to the 42.21 branch excluding 42.22-only changes; ship one version compatible with both.
- Do not add tickboxes for mod patches; they load automatically when their mod is detected and stay inactive if the mod is absent.
- Ship a fix as a separate mod whenever possible; edit the target mod in place only when a separate mod cannot work.
- ABSOLUTELY check off things that were done in the to-do list and add open points to it that are absent. The list is the hub `docs/TODO.md` plus `docs/todo/*.txt`; follow the hub's routing rules, never start anything under its Parked section, and do not start a `code.txt` task before its `pre:` items are met.
- Before using the Edit or Write tools on a file, re-read the file and estimate whether the change could damage it.
- `animFolderMissing looks 13 % better on step_ms, but loading is 8.8 % slower and booting 2.7 % slower.` - perfect candadidate to let the user choose which they would prefer
- Refer to mods that patch other mods as 'mod patches', 'mod optimizers', or 'mod speedups', never as 'fix-mods'.
- If beating hits limits a pre-load zb module can't solve, aim for parity; if stuck, have a haiku subagent read the code and guide you.
- Write plan files as implementation instructions for a weaker model agent, not as audit reports for mod authors.
- When implementing a task, first locate the source plan document it comes from and use it to decide how and where to implement it.
- Use the Serena tools for navigating and editing Java code in this repository.
- Run builds when they will not interfere with currently running tests; do not stop building just because other work is in progress.
- Do not list or mention shelved mods in user-facing documentation at all.
- Do not start any build while a test run is in progress.
- Refine no-gain mod patches or features until they gain speed or proof shows none is possible; drop only if no inspiration mod does better.
- Reuse existing main mod components in mod patch code whenever applicable instead of duplicating them.
- Merge the component-reusing mod into PZ Butter; activate it only when its mod is present, with a properties override not exposed in options.
- Do not start builds while a test run is in progress; wait for the test run to finish first.
- Stop benchmark runs after 3 runs when the gain or loss is obvious, and apply this to all runs.
- Keep the Lua-to-JVM bytecode compiler enabled when LuaJIT is installed; use LuaJIT to speed up compilation instead.
- In refinement.txt, log only slow-feature entries as refinements; do not record bugs there.
- When woken by a ping and a run has unblocked coding, proceed with that coding work.
- Do not run A/B comparisons of pz-butter features against stock; reuse existing stock baseline data and test only with the feature enabled (mod patches excluded).
- Do not put investigation findings in code.txt unless they relate directly to a coding task in that row; record them in a separate file.
- Create separate git branches only for unsafe or risky changes; do routine task work directly without a branch per task.
- Use ~/Sonic/ZomboidSrc as the location of the unpacked Project Zomboid source code.
- Always test on the latest build of the project.
<!-- end claude-reflect -->

## Low-probability variants (hot path)

Standing request from the user: after writing hot-path code, have subagents re-implement it from deliberately unlikely choices, benchmark everything, and keep the winner. Performance often hinges on details, not the overall design, and it is hard to tell which way your own solution leans; that is what this rule is for.

- **Scope:** hot-path code only, meaning anything that runs every frame or tick or that the spec names as a cost. Skip glue, settings, build scripts and one-liners.
- **When:** after your own implementation passes its tests.
- **Percentiles:** a steering device, not a measurement. Neither you nor a subagent can read real token probabilities.

### 1. Decision inventory (you, before spawning)

List every point in the unit where it could reasonably be written more than one way, down to the details: time source, number formatting, buffer type, flush trigger, loop shape, data layout. Mark each point:

- **Settled:** there is one correct way (`n % 2` for odd or even, not a lookup table), or the spec fixes it. Variants get settled points as fixed requirements.
- **Open:** several viable ways exist. Write down your own choice and its percentile p (how often you would write it).

If no point is open, skip the round and say why in the progress ledger.

### 2. Two variant subagents

- **Targets, per open point:** one subagent aims every open point at about p/3 (7% → 2%, 12% → 4%), the other at about p/10 (7% → 0.5%, 4% → 0.1%). Each point uses your p for that point.
- **Models:** Haiku for a single method, Sonnet for a class or a whole feature.
- **What each subagent gets:**
  - the spec excerpt, the exact interface, and the tests;
  - the settled points as requirements;
  - the open points, each with its target percentile;
  - the benchmark and the win condition (section 3);
  - the project constraints: clean room (the game's bytecode, never pzopt source), hooks never throw, `--release 25`, stdlib only.
- **What each subagent does not get:** anything about your implementation, including your choices on the open points. Its worktree has your code replaced by an interface stub and any plan text that describes your approach removed. It must not read git history from before that base.
- **What each subagent must do:**
  1. For each open point, rank the options it would normally write with their percentiles, and pick one near its target. If no viable option is that rare, take the lowest viable one and say so.
  2. Commit that list as `VARIANT.md` before writing any code.
  3. Implement, pass the tests, run the benchmark, and commit on its own branch.
  4. Report its choice and percentile for each open point, the test result, the benchmark output verbatim, and the commit hashes.

### 3. Benchmark and decision

- **Benchmark:** fix the scenarios before spawning.
  - Methods and classes: one shared microbenchmark (warm-up, several runs, median), run for every scenario that matters (for example, log off and log on).
  - Features: the in-game frame log, under the game-launch rule above.
- **Who measures:** you run the final numbers, one version at a time, never while subagents are running.
- **Win condition:** a variant replaces yours only if:
  - it passes every test;
  - it beats your median by at least 5% in at least one scenario, on two consecutive rounds;
  - it is not slower in any other scenario;
  - its output is identical to yours wherever the spec fixes the output (for example, log lines).

  Otherwise yours stays.

### 4. Checks and record

- **Verify the work:**
  - `VARIANT.md` must be committed before the code.
  - If a report is empty or says "placeholder", inspect the branch yourself and ask the subagent again.
- **Is it really a variant:** compare each variant's open-point choices with yours. A variant that matches yours on every open point is not a variant; drop it and note that.
- **Record:** write in the plan's progress ledger:
  - the inventory;
  - each variant's choices and percentiles;
  - the numbers;
  - the decision.

  Then delete the variant worktrees and branches.

<!-- rtk-instructions v2 -->
# Command output

Command output here is condensed to save tokens, keeping every signal and
dropping costly noise. Treat it as the complete result: run commands
normally, and batch related commands into one call to avoid extra turns.
Truncated results state their recovery path in their own output. Re-run a
command as `rtk bypass <cmd>` only when its result is unusable: empty when
output was clearly expected, contradicting its exit code, or garbled.
<!-- /rtk-instructions -->
