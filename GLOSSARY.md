# PZ Butter

Butter Smooth Frames (PZ Butter) is a Project Zomboid performance mod that modifies game and third-party mod behaviour at runtime through bytecode rewrites, method hooks, and Lua companion mods.

## Core and Patching

**Patch Holder**:
A static declaration targeting a game or mod method whose entry, exit, or body is altered at runtime by the mod loader.
_Avoid_: hook class, advice wrapper

**Premain Rewrite**:
A bytecode transformation applied to a class during JVM startup before the game initializes.
_Avoid_: early patch, preload hack

**Guard**:
A runtime circuit breaker that controls whether a feature is active and trips off automatically after repeated failures so hooks never crash the game.
_Avoid_: flag, toggle, kill switch

**Frame End**:
The moment the game has finished a frame on its main thread, when every feature that signed up does its per-frame step.
_Avoid_: tick, frame hook

**World Exit**:
The moment the game has left a world and torn it down, when every feature that kept objects of that world lets go of them.
_Avoid_: world cleanup, exit hook, reset

**Key**:
A declared configuration entry defining a setting's name, type, default value, **Side** applicability, revision gate, and documentation.
_Avoid_: knob, prop, option

**Side**:
The execution role of the game process—client, single-player, or dedicated server—determining which **Keys** and **Targets** are active.
_Avoid_: environment, tier

**GL Shadow**:
The single tracked mirror of active OpenGL pipeline state used to answer driver queries and skip redundant uploads without stalling the GPU.
_Avoid_: bind cache, GL cache

**Minute Window**:
A periodic reporting interval that aggregates per-frame counters and timings into console summaries and frame logs.
_Avoid_: telemetry loop, stats ticker

## Mods and Add-ons

**Mod Patch**:
A companion optimization targeting a third-party Project Zomboid mod, activated automatically when its **Target** is enabled.
_Avoid_: fix-mod, fix mod, compat mod

**Target**:
A third-party mod supported by a **Mod Patch** or **Merged Add-on**, evaluated on every Lua reload.
_Avoid_: upstream mod, subject mod

**Merged Add-on**:
A Java **Mod Patch** compiled into PZ Butter itself rather than shipped as a separate jar, activated only when its **Target** is enabled.
_Avoid_: bundled fix, sub-mod

**Full-File Override**:
A Lua **Mod Patch** that shadows an upstream mod's file path directly and ships as a separate companion mod rather than inside Butter Smooth Mods.
_Avoid_: copy-patch, replacement mod

## Verification and Tooling

**Scene**:
A deterministic, scripted in-world activity (walking, driving, panning, UI, or training) driven automatically to capture repeatable frame logs.
_Avoid_: benchmark route, demo

**Run Directory**:
A self-contained output folder from one scripted game launch holding its frame timings, marks, console log, GC log, system monitor samples, and launch options.
_Avoid_: run folder, capture dir

**Test Setup**:
The files a script puts in place of the user's game files for a test (mod list, settings, launcher options, installed mods), together with the record of how to put the user's files back. Test Setups nest: a queue has one, and each run inside it has its own.
_Avoid_: profile swap, game file swap, pending restore

**Variant Round**:
A controlled A/B microbenchmark where independent low-probability implementations of a hot-path unit compete against the baseline before the winner is kept.
_Avoid_: optimization bake-off
