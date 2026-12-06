<!-- claude-reflect: learned rules (saved from the band; edit freely) -->
Where code lives and what connects to what: the floorplan map (`floorplan/` in the main checkout `~/Projects/coding/pz-butter`; query commands in its `CLAUDE.local.md`). Open work: `docs/TODO.md`. Old history and decisions up to 2026-11-07 only: `~/Projects/coding/pz-butter-docs-archive/MAP.md` (archived 2026-12-05, not kept current), next to the finished docs from before 2026-11-08 (same relative paths; `.superpowers/sdd/` → `sdd/`).

## Learned rules
- Implement features only from SPEC.md and the game's bytecode; never read or copy pzopt source code (clean-room requirement).
- Do not launch the game for smoke runs without asking first; only run it when the user confirms the PC is unattended.
- In the README, list every mod this project covers or is inspired by, and use the words "inspire" and "cover", not "(re-)implement".
- Enable a feature by default when it is a clear win (even ~2%); decide other features by testing FPS, load time, and stability tradeoffs.
- Treat pz-42.22 as the target branch; apply patches to pz-42.21 only by backporting or cherry-picking them from pz-42.22.
- Build pz-42.21 through GitHub Actions rather than locally, and autosign jars on build like the main pzbutter project.
- Include all mods in the Workshop item except those whose license explicitly forbids redistribution, and (for 1.0) fix mods whose A/B showed no gain; those stay in mod/UNSHIPPED until a refinery round measures a gain.
- Use the Proton version of the game for all testing from now on, including stock and PZO runs, and re-run earlier tests on it.
- Develop on the pz-42.22 branch, then carry changes to the 42.21 branch excluding 42.22-only changes; ship one version compatible with both.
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
  - the project constraints: clean room (SPEC.md and the game's bytecode only, never pzopt source), hooks never throw, `--release 25`, stdlib only.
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

<!-- agenttrail -->
## agenttrail plan convention
Maintain PLAN.md as the living plan. It is read by the project OWNER, not by you — write it for them.
- nodes are COMPONENTS of the system being built (`## Plain-language name {#id}`), not phases or sprints; keep the map at 5-9 components regardless of repo size — grow tasks, not cards, and split a component only when one agent could no longer own it for a session
- naming rule: titles are verb-led, plain-language, and CONCRETE — the owner can tell when it is done ("Read alerts out loud", "Watch the repo"). Never engineer-speak ("fs watcher + activity signal") and never vague vibes ("Decide what matters"); put the engineer phrasing on a `tech:` line under the heading
- tasks inside a component: `- [ ] Plain outcome {#id}`, optional indented `tech:` line beneath; mark a task `[~]` BEFORE you start it and save PLAN.md immediately — this drives the live in-progress view; flip it to `[x]` the moment it completes, `[!]` if stuck (clear once unblocked). Never batch plan updates for the end of the session
- when you mark a task `[~]`, add an indented `by: <your name>` line under it (claude, codex, cursor, …) and leave it there when done — it is the record of who did what
- edges under a component heading: `needs: [id, id]` = must come after those components; `links: [id, id]` = interconnected with / talks to
- `files: [src/audio/**, config.py]` under a component declares which paths it owns — keep it current; it is how the live view knows which component you are really working in, including when you revisit finished work
- `{#id}`s are stable — never rename, only add or remove nodes
- if a component's job is storing or distilling KNOWLEDGE (a vault, research notes, learnings) rather than producing the product itself, add an indented `kind: knowledge` line under its heading — the map renders it as a knowledge organ. If a component is a HUMAN step (a person must act — review, approve, post by hand), mark it `kind: human` instead — it renders dashed in its own color so the owner can spot where they enter the loop. A component whose output is an operable artifact (a local console, dashboard, generated page) may add an indented `url:` line — the card becomes clickable and opens it; omit kind:/url: for everything else
- open tasks carry an indented `from:` line naming their provenance — `from: agent` when YOU are declaring it as your own imminent build intent (the owner corrects these on sight if wrong), `from: roadmap` when it comes from planning documents (durable intent, backloggable); omit when neither
- new work NEVER creates a component by default: it lands as your session todos plus tasks under the component whose files it touches. Add a NEW component only when the system grows a durable new part. Durable is not a prediction — test it NOW: something else already depends on it (load-bearing), deleting it would change what the product does, you can name a plausible second task for it, and it owns files no component claims. Record the addition under `## decisions`. Time corrects mistakes cheaply: merge a card back into its neighbor if no second change ever comes; promote a task to a card when work keeps clustering in files its siblings never touch. Remove a component only when that part is deleted from the product
- before ending a session, graduate your plan-worthy completed todos into PLAN.md as `[x]` tasks (with `by:`) — housekeeping todos stay out of the plan
- record any plan-affecting decision under `## decisions` BEFORE implementing it
