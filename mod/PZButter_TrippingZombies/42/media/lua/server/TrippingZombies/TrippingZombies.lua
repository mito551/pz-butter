--*****************************************************************************
-- Tripping Zombies - authoritative logic (single-player + MP server + coop host)
--
-- Remaster of Monkey's "Zombies Can Trip When Bumping Into Each Other".
-- Identical logic in the B42 (42/) and B41 (mod root) builds.
--
-- Lives under media/lua/server so it loads on a *dedicated server* too. The
-- original ran from media/lua/client gated by isServer()/isCoopHost(); client
-- Lua never executes on a dedicated server, so its MP path was effectively
-- dead there. server/ runs on the authority everywhere (SP, coop host and
-- dedicated server) and not on remote clients, which is exactly where zombie
-- state must be driven - zombies are server-authoritative and the engine
-- replicates knockDown()/bumps to clients for us.
--
-- No external dependency: the one MonkeysLib call the original used
-- (Monkey_Utils:IsSingleplayer) is a one-liner that we no longer need - this
-- file simply doesn't load off the authority.
--
--=============================================================================
-- COMPATIBILITY with the zombie-physics mods people run alongside this
--=============================================================================
-- Verified by reading each mod's source. None is a dependency, and nothing here
-- requires them to be installed.
--
-- Skully's Zombie Collision (id 3778511497) - gives zombies soft hitboxes and
-- pushes overlapping ones apart, with a bigger radius/force around falling ones.
--   * Complementary: we knock zombies down, it makes the crowd physically shove
--     away from the body. Pile-ups read far better with it on.
--   * No double-trigger risk: it moves zombies with setX/setY, which does NOT
--     raise OnCharacterCollide, so it cannot cause extra bump trips.
--   * It never pushes a zombie that is falling, on the floor or ragdolling, so it
--     never fights the get-up or the physics.
--   * BUT it shoves the STANDING zombies around a downed one, with setX/setY (see
--     the warning below - that is a teleport, not a push). Its GetZombieState()
--     tests isKnockedDown() before isOnFloor(), and knockedDown stays true until the
--     get-up's IsAlmostUp event, so a zombie LYING on the ground counts as "falling"
--     for as long as it lies there and repels everything within FallingRadius
--     (0.75) at FallingPushForce (0.24) x2.5 - up to ~0.6 tiles per push, every
--     other frame. Standing zombies near a body snap around; that is theirs, not
--     ours, and we knock far more zombies down than vanilla so it shows far more.
--     Players can tame it with Skully's own "Falling Zombie" sandbox options.
--   * DO expect fewer bump trips with it on: it keeps zombies further apart, so
--     the engine raises fewer zombie-vs-zombie overlaps for us to react to.
--     Raise the bump trip chances to compensate.
--   * With Project Real Limbs and the Real Limbs Bridge, the bodies Real Limbs
--     simulates are hidden from it and put back if it moves them (the bridge's
--     Skullys.java, wired in client TrippingZombiesBridge.lua): it keeps spacing
--     the upright zombies, Real Limbs alone moves its bodies.
--
-- Zombies Trippin' / StairRagdolls - ABSORBED. Its
-- stair falls and its shove / melee / firearm knockdowns now live in this file
-- (see "directional falls" and the stairs scan), rebuilt on the authority:
--   * It ran from media/lua/client with per-player Mod Options, so on a dedicated
--     server it never ran and in MP every client had its own chances. Here the
--     chances are sandbox options and the fall is applied on the authority. Hits
--     are decided on the attacker's client in MP (OnHitZombie never fires on the
--     server for player hits), so the client half only reports the hit and the
--     server rolls and applies it - see TrippingZombiesClient.lua.
--   * It always set fallOnFront(true) and never set a direction, so a zombie hit
--     from the front could fall backward and then get up as if it had landed on
--     its face; and its delayed knockdown fired on zombies the hit had ALREADY
--     floored, which is its own "floats back up and falls again" known issue.
--     Every fall here picks its side from where the push came from, and canFall()
--     refuses anything already down, getting up or ragdolling.
--   * Its per-zombie state table was keyed by zombie and never emptied; ours is
--     short-lived and pruned.
--   * If the original is still enabled alongside this one we stand our copy of
--     its features down (absorbedActive) rather than double-roll every hit.
--
-- Ragdolls in Multiplayer / RagdollsInMP (id 3775936786, needs ZombieBuddy 3619862853)
-- - a JAVA mod that lifts B42's two multiplayer ragdoll blocks by bytecode-patching
-- IsoGameCharacter.canRagdoll() and Core.getOptionUsePhysicsHitReaction(), then syncs
-- ragdolls host-authoritatively.
--   * This mod is what makes OUR Ragdoll Trip Chance work in multiplayer at all.
--     Everything here reads canRagdoll() rather than testing for singleplayer itself,
--     so the moment their patch returns true on the authority our ragdoll trips simply
--     start working in MP. Nothing to enable and no dependency either way.
--   * Their "Use Physics Hit Reactions" display setting stays the master off switch,
--     because their patch still honours it - so it gates our ragdoll trips too.
--   * We do NOT clear anything they own. usePhysicHitReaction is written only at the
--     instant we apply our own trip, and canTrip() refuses any zombie that is already
--     knocked down, staggering, hit-reacting, getting up, on the floor or ragdolling -
--     which is the whole window their sync operates in.
--   * Their RagdollSync is host-authoritative for POSITION - it snaps every client to
--     the authority's position on "start" and again on the settled pose. We never
--     move a zombie ourselves (the old forward carry is gone, see "directional
--     falls"), so nothing of ours fights that sync.
--   * A headless server also has no animation player and is scene-culled, so
--     ragdollSafe() declines there on its own - only a coop host or a client-simulated
--     ragdoll is ever a candidate. That is their design, and it matches ours.
--
-- Proper Ragdolls (id 3821280085, ModID: ProperRagdolls) - provides 272 custom
-- death and shot-knockdown animation clips and single-player corpse pose capture.
--   * FULL TWO-WAY COMPATIBILITY & SYNERGISTIC EXTENSION:
--     - When Proper Ragdolls is installed, Tripping Zombies acts as the behavioral
--       and logic engine for it: we calculate obstacle raycasting distance, sprinter
--       momentum, and kinetic weapon impact, and seamlessly feed Proper Ragdolls'
--       animation variables (prdWall, prdRun, prdWeapon, prdKD, prdKDWall).
--     - Proper Ragdolls has NO crowd tripping, NO stair stumbles, NO corpse tripping,
--       NO dogpile cascades, and NO sandbox options of its own. Tripping Zombies triggers
--       knockdowns and falls across all these scenarios and routes them through
--       Proper Ragdolls' custom animations!
--     - In multiplayer, Tripping Zombies synchronizes the fall orientation and
--       corpse side on the server so that Proper Ragdolls' animations match on all clients.
--     - Standalone, Tripping Zombies absorbs the "gimmies" (raymarching wall distance,
--       kinetic weapon classification, sprinter momentum preservation) so that
--       Tripping Zombies is dramatically improved on its own, avoiding wall clipping
--       and exploding ragdolls even without Proper Ragdolls installed.
--
-- Visceral (Viewpoint) (id 3820965001, ModID: VisceralViewpoint) - layered wounds,
-- dismemberment, insides, tendons, guts, and Bullet physics ragdoll constraint tuning.
--   * FULL SYNERGY: Tripping Zombies coordinates with Visceral's RagdollTuning
--     (arms hang, knees bend backward, damping). Tripping Zombies' sub-tile raymarching
--     guarantees that ragdolling zombies never clip into walls or world geometry,
--     keeping Visceral's high-poly gore, exposed bones, and cut chunks 100% stable
--     without erratic collision glitches.
--
-- Project Real Limbs (id 3827957976, ModID: RealLimbs, needs ZombieBuddy 3619862853) - a JAVA
-- mod that gives a hit zombie an XPBD physics body (stumbling steps, falls, getting up) and
-- switches the game's own ragdoll off for every zombie while it runs.
--   * Division of labour when it is on: WE decide WHEN a zombie goes down (trips, pile-ups,
--     corpses, stairs, shoulder charges, hit knockdowns), Real Limbs decides HOW its body
--     falls, and Proper Ragdolls (if on) plays the death where it has a clip for it.
--   * Trips: Real Limbs takes any zombie another mod knocks down (its "ownForeignHits") at the
--     end of that zombie's update, pushing it along getHitDir() with getHitForce() as the kick.
--     So every trip goes through knockDown() with the hit direction aimed the way the body
--     should travel (aimRealLimbsPush). The sprint tumble's bumped state is the one fall it
--     leaves to the game, so with it on sprinters get the knockDown route instead.
--   * Hit knockdowns: it reads the knock-down flag at the END of IsoZombie.Hit, and the game
--     rewrites that flag in hitConsequences, after OnHitZombie. So the roll happens in
--     OnHitZombie and sets setAlwaysKnockedDown(true), which hitConsequences turns into
--     knockedDown for this one hit (cleared again on the zombie's next update). Our delayed
--     knockdown would instead land on a body Real Limbs is already simulating.
--   * A zombie Real Limbs is holding (RealLimbs_info ~= "calm") is left alone: no trips, no
--     vehicle unstick nudges.
--   * Its own body-trips (feet catching a lying body's limbs, non-sprinters) stay on; they are
--     part of its physics. Lower its tripOnBodies or our corpse chance if trips feel doubled.
--   * Single player only: it never takes foreign knockdowns in multiplayer, and is off on a
--     dedicated server, so RealLimbs_status() reads "off" there and nothing here changes.
--   * Gunfire: Real Limbs never lets a round knock a zombie down (our firearm knockdown above
--     would be dropped) and barely moves one with a pistol round. Proper Ragdolls beating Real
--     Limbs on deaths needs Java too (Real Limbs grabs the body at the end of the hit, after every
--     Lua event). Both live in the separate submod TrippingZombiesRealLimbs (same Workshop item,
--     needs ZombieBuddy), so this mod stays plain Lua with no ZombieBuddy requirement:
--     every round reacts by its momentum (True Ballistics' when it is on), some stagger, rounds
--     whose hit knocks down floor the body, and Proper Ragdolls gets a death wherever it has a
--     clip for it. client/TrippingZombies/TrippingZombiesBridge.lua ticks the submod on in the mod
--     lists whenever Real Limbs is on, and off when it is not. We log a warning if Real Limbs is on
--     and the bridge did not load.
--
-- Melee Kill Ragdoll (id 3804389198, ModID: MeleeKillRagdollFixed, MeleeKillRagdollKnifeAnimsFixed)
-- - COMPLETELY SUPERSEDED & NEUTRALISED regardless of load order.
--   * Its crude 2.5s timer entity deletion (removeFromWorld / removeFromSquare)
--     broke corpse sync, reanimation, and loot containers. Tripping Zombies disarms
--     its TimerManager and replaces it with safe, native, wall-aware physics ragdoll deaths.
--
-- Impact and Ambush / Melee Ragdolls (id 3779997883, ModID: ImpactAndAmbush, Melee Ragdolls)
-- - COMPLETELY SUPERSEDED & NEUTRALISED regardless of load order.
--   * Tripping Zombies disarms its SandboxVars and unhooks/replaces its event handlers,
--     while natively absorbing and improving upon its strength scaling, stealth ambush
--     executions, and weapon category knockdown mechanics.
--*****************************************************************************

--=============================================================================
-- WARNING: NEVER write a zombie's x/y directly. Kept from the forward carry this
-- mod used to have (removed in 2.4.0), for anyone tempted to move a body again.
--=============================================================================
-- The carry first shipped using zombie:setX()/setY() and players reported zombies
-- "getting flung around really fast", "falling out of the sky" and "pushed through
-- walls", worst near the edge of the screen. The reason is in
-- IsoMovingObject.update(), which every single frame does:
--
--     float dx = this.getNextX() - this.getX();
--     ...
--     this.setX(this.getX() + dx);          <- integrator writes x from nextX
--     this.setCurrent(this.findCurrentGridSquare());
--     this.snapZToCurrentSquare();
--     this.ensureOnTile();
--
-- and setX() itself also calls setNextX(). So writing x/y from Lua fought the
-- integrator writing x/y in the same frame: our write clobbered the AI's movement
-- target, the AI reset it the next tick, and the resulting oscillation got scaled
-- by getGlobalMovementMod(). Worse, it skipped the collision and floor handling
-- that follows in that same block, which is where the walls and the falling came
-- from. Off-screen zombies run at a reduced simulation level, so the oscillation
-- had longer to build - hence "near the edge of the screen".
--
-- The fix is to bias the engine's movement TARGET and let it do the moving, which
-- is exactly what IsoMovingObject.separate() does to push zombies apart:
--     this.setNextX(this.getNextX() - diff.x);
-- Going through nextX means we inherit collision, square re-resolution, Z snapping
-- and ensureOnTile for free instead of defeating them.
--=============================================================================

-- IsoZombie:getSpeedType() values, same mapping as the vanilla "Speed" sandbox
-- option (1 Sprinters / 2 Fast Shamblers / 3 Shamblers / 4 Random per-zombie
-- resolves to one of the first three).
local SPRINTER, FAST_SHAMBLER, SHAMBLER = 1, 2, 3

-- Trip Effect sandbox enum.
local EFFECT_STUMBLE   = 1
local EFFECT_TRIP      = 2
local EFFECT_KNOCKDOWN = 3

local SB                       -- cached sandbox snapshot (rebuilt on load/refresh)
local TICK_MIN, TICK_MAX = 100, 150

-- within this many tiles of its target a chasing zombie is in the close-range
-- "lunge" (sped-up, arms outstretched). The lunge/attack states won't yield to
-- the soft bump-type animation, so we force a knockDown there. Squared to skip
-- the sqrt.
local LUNGE_RANGE_SQ = 4.0   -- ~2 tiles

-- There is no forward carry any more. It slid the body along by biasing nextX for a
-- few ticks so a ragdoll would "sprawl", but the physics never saw that movement:
-- RagdollController seeds the simulation only from the animated pose's MODEL-SPACE
-- bone velocities (getBoneTransformVelocitiesFromAnimation), never from where the body
-- is in the world. So it gave the ragdoll no momentum at all - it just made the body
-- skate on top of the fall clip's own root motion, which looks fake up close (Project
-- Viewpoint, first and third person). The staged falls below use clips that carry the
-- body forward themselves (Zombie_PushedFwd_FromBehind -> PushedFwdOver).

-- How hard did a bump actually land? Two zombies running shoulder to shoulder at
-- the same speed have almost no relative velocity between them - clipping arms
-- there should barely register, certainly not hard-brake both of them into a sack
-- of potatoes. A head-on, a T-bone, or running into a stationary zombie all carry
-- real impact.
--
-- Impact is scored from two terms, deliberately weighted towards SPEED DIFFERENCE
-- rather than angle. A tight pack all sprinting the same way is still precarious -
-- zombie speeds vary slightly by design (IsoZombie randomises speedMod per zombie),
-- so even a "synchronised" pack has a few percent of speed spread between
-- neighbours, and that is what should trip them. Angle only decides how bad it is.
--
--   speed term : |speedA - speedB| / faster, divided by BUMP_SPEED_REF. A speed
--                difference of BUMP_SPEED_REF alone is already a full-severity hit,
--                so small differentials matter a lot.
--   angle term : 0 when both run the same way, 1 when dead head-on, and it can only
--                ever contribute BUMP_ANGLE_WEIGHT of the total.
--
-- The floor is what a perfectly matched, same-direction shoulder brush keeps. It is
-- deliberately not near-zero: running flat out in a crowd should still put you on
-- the floor sometimes.
-- Non-sprinters take the SAME curve shape at half strength, so angle and relative
-- speed matter more to them, not less: a shambler has little momentum, so a glancing
-- shoulder should barely trouble it, and even a clean hit is a modest shove rather
-- than the wipe-out a sprinter suffers.
local BUMP_SPEED_REF    = 0.15  -- speed difference (as a fraction) for full severity
local BUMP_ANGLE_WEIGHT = 0.25  -- angle's maximum share of severity (was ~1.0)
local BUMP_FLOOR        = 0.35  -- fraction the most glancing bump keeps (sprinters)
local BUMP_OTHER_SCALE  = 0.25  -- everything slower: a QUARTER of the sprinter
                                -- multiplier at every severity, so it tops out at a
                                -- quarter even on a dead-clean hit into a stationary
                                -- zombie. Deliberately harsh - a packed horde was
                                -- producing far too many trips.
local BUMP_GLANCE_AT    = 0.40  -- below this multiplier, stagger instead of falling
                                -- (sprinters only - slower zombies always fall)

-- Pile-up and corpse trips depend on a TRANSIENT condition - a zombie is only over
-- a body for a fraction of a second - so they cannot share the slow random-trip
-- cadence. Sampling them once per 100-150 ticks missed almost every encounter,
-- which is why pile-ups felt inert no matter how the chance was set. They get their
-- own short cadence, and roll edge-triggered (once per encounter, as the body first
-- comes underfoot) so checking often doesn't turn a 40% chance into a certainty.
local SCAN_TICKS = 6

-- PZ Butter: TZ-1 - cadences as tick stamps, one parallel table per cadence. The four counters
-- this file used to write into every zombie's SAVED ModData on every tick become due-tick stamps:
-- no ModData is written while a cadence runs, and getModData leaves the per-tick path entirely. The stamps are in the
-- zombie's OWN updates (tzOwn), as the original's countdowns were: the game updates a zombie farther away only every 2nd to
-- 16th tick, and in game ticks such a zombie was scanned on every update and rolled up to 16 times as often. A missing
-- entry means every cadence is due - the same "or 0" the original used for a fresh or pooled zombie.
-- `tick` counts game ticks (OnTick), for the half second of tzNo.
local tick = 0
local tzOwn, tzStep = {}, 1   -- tzStep: updates per call, 6 while PZ Butter calls the handler once in 6 (zombieStride)
local tzCd, tzBump, tzScan, tzRoll, tzUnstickActive = {}, {}, {}, {}, {}
local tzNo = {}   -- TZ-6: collider refused by canTrip, not asked again until this tick
-- TZ-6: half a second in ticks. A tick is a frame on a client (measured once a second); a server ticks at its tick rate.
local refuseTicks, rateMs, rateTick = 6, nil, 0
local function onServer() return isServer ~= nil and isServer() end
local function updateRefuseTicks()
    if onServer() then
        local ok, rate = pcall(function() return getPerformance():getFramerate() end)
        refuseTicks = (ok and type(rate) == "number" and rate >= 2) and math.floor(rate / 2) or 5
        return
    end
    local now = getTimestampMs()
    if not rateMs then
        rateMs, rateTick = now, tick
    elseif now - rateMs >= 1000 then
        refuseTicks = math.max(1, math.floor((tick - rateTick) * 500 / (now - rateMs) + 0.5))
        rateMs, rateTick = now, tick
    end
end
-- PZ Butter: TZ-4 - tell PZ Butter (pzbZombieQuiet, core key zombieStride) that this zombie's OnCharacterCollide
-- handler returns at the stamp checks for the next `n` ticks, so it can skip the Lua call itself. Absent function = no skip.
local function tzQuiet(z, n)
    -- n own updates take n ticks or more. The Java side counts frames on a client and game ticks on a dedicated server
    if pzbZombieQuiet then pzbZombieQuiet(z, n) end
end
-- Sets a cadence stamp n of the zombie's updates ahead; the collide handler is quiet for as long
local function tzStamp(t, z, n)
    t[z] = (tzOwn[z] or 0) + n
    tzQuiet(z, n)
end
local function tzWaits(t, z)
    local due = t[z]
    return due ~= nil and (tzOwn[z] or 0) < due
end

-- TZ-2 far gate (D-046, user: "less tripping is acceptable"): zombies beyond the
-- radius (squares, SB.farTripRadius, default 30) from EVERY player skip the trip
-- simulation. Per-tick work ahead of the gate keeps running: rlKnockOnHit cleanup,
-- vehicle-unstick easing and staged falls, so a fall in progress always finishes
-- and no zombie is ever left alwaysKnockedDown. Player positions are cached here
-- once per tick; any error leaves the previous cache (hooks never throw).
local tzFarX, tzFarY, tzFarN = {}, {}, 0
Events.OnTick.Add(function()
    tick = tick + 1
    if tick % 60 == 1 then
        local set = pzbZombieHot and PZButter and PZButter.setting
        tzStep = set and set("luaBudget") and set("zombieStride") and 6 or 1
    end
    updateRefuseTicks()
    pcall(function()
        local n = 0
        local online = getOnlinePlayers and getOnlinePlayers() or nil
        if online then
            for i = 0, online:size() - 1 do
                local p = online:get(i)
                if p and not p:isDead() then
                    n = n + 1
                    tzFarX[n], tzFarY[n] = p:getX(), p:getY()
                end
            end
        end
        if n == 0 and getNumLocalPlayers and getNumLocalPlayers() > 0 then
            for i = 0, getNumLocalPlayers() - 1 do
                local p = getLocalPlayer(i)
                if p and not p:isDead() then
                    n = n + 1
                    tzFarX[n], tzFarY[n] = p:getX(), p:getY()
                end
            end
        end
        tzFarN = n
    end)
end)

-- PZ Butter: TZ-2 - with the core key zombieStride on, PZ Butter calls this file's OnZombieUpdate handler once in
-- N of a zombie's own updates (the rule TrippingZombies.lua|6|OnZombieUpdate|always) - except for a "hot" zombie,
-- which it calls every update. A zombie is hot while a staged fall is pending, a Real Limbs knockdown is armed, or an
-- unstick is easing; this file marks it (markHot) and the handler un-marks it once none holds. Without the core
-- function (pzbZombieHot) nothing is marked and every update runs, as before.
local tzHot = {}
local function markHot(z)
    if z and pzbZombieHot and not tzHot[z] then tzHot[z] = true; pzbZombieHot(z, true) end
end

local function tzFar(zombie)
    if not (SB and SB.farTrips) or tzFarN == 0 then return false end
    local r = SB.farRadius
    local r2 = r * r
    local x, y = zombie:getX(), zombie:getY()
    for i = 1, tzFarN do
        local dx, dy = x - tzFarX[i], y - tzFarY[i]
        if dx * dx + dy * dy <= r2 then return false end
    end
    return true
end

-- Shoulder-charging: flat chance to put a zombie down when the PLAYER runs into it.
-- Global across every speed type rather than reading the per-speed bump chances, and
-- not damped by angle or relative velocity - you chose to charge, that is the input.
--
-- Split by how fast you were actually going. isSprinting() and isRunning() are
-- independent input flags and CAN both be true, so sprint is always tested first.
-- Both already return false when you are exhausted (isRunning checks the endurance
-- moodle, isSprinting checks canSprint), so a knackered player can't body-check -
-- which is exactly right and costs us nothing to get.
-- The gap between these is deliberately huge. Flattening a zombie should cost you a
-- committed full-tilt sprint; at a jog it is an occasional lucky shoulder, not a way
-- to walk a crowd down.
local PLAYER_CHARGE_SPRINT = 75   -- full-tilt sprint
local PLAYER_CHARGE_RUN    = 10   -- ordinary jog

-- Stair trips roll ONCE per flight, a short random way onto it (counted in scans of
-- SCAN_TICKS), so a zombie goes down mid-flight rather than on the first step. The
-- original waited a flat 120 ticks, which a sprinter clears a whole flight inside -
-- runners almost never fell.
local STAIR_SCANS_MIN, STAIR_SCANS_MAX = 1, 4

-- Staged ragdolls (see "directional falls"): ticks in the stumble before the
-- knockdown, and how long to wait for the stumble state before giving up. The lead is
-- short on purpose. Knocking down switches the stagger to its fall node, and that node
-- starts its clip from the top (PushedFwdOver, or fromLeft_RAG/fromRight_RAG replaying
-- the stagger clip itself), so a long lead showed as a visible rewind. The fall clips
-- already contain the stumble; two ticks only lets the stagger state take hold.
local STAGGER_LEAD_TICKS    = 2
local STAGGER_TIMEOUT_TICKS = 6  -- reduced from 20 to 6 ticks to eliminate delayed ghost shoves

-- A pending fall is only honoured on the zombie it was queued for. Zombie objects are
-- pooled (VirtualZombieManager reuses the same instance for the next spawn), so a stale
-- entry is discarded by age and by how far the zombie is from where it was queued.
local PENDING_MAX_MS       = 5000
local PENDING_MAX_DRIFT_SQ = 16   -- 4 tiles

-- Vehicles. A zombie lying within 0.3 tiles of a car's hull counts as under it
-- (IsoGameCharacter.isUnderVehicle), and in single-player BOTH ways back up need that
-- to be false: onground / onground-ragdoll -> getup-fromOnFront/OnBack test
-- bUnderVehicle, and the become-a-crawler fallback in ZombieOnGroundState.execute waits
-- on it too. So a body that ends up against a parked car never gets up ("a bunch of
-- zombies get stuck near cars and don't get up ever", after 2.4.0). Our falls travel -
-- staged stumbles and ragdolls cover a tile or two, and a directional fall goes AWAY
-- from you, which beside a car is straight into it. So we never start a fall this close
-- to a vehicle, and a living zombie found stuck under a stationary one is eased out.
local VEHICLE_CLEAR_RADIUS = 1.5    -- tiles from the hull: none of our falls inside this
-- A staged stumble or a ragdoll travels - the stagger clips cover up to ~2 tiles and the
-- physics goes wherever it goes - so those keep further off still. Inside this a fall is
-- the plain animation, which drops about where the zombie stands.
local VEHICLE_RAGDOLL_RADIUS = 2.5
local UNSTICK_CHECK_TICKS  = 30     -- how often a zombie on the floor is checked
local UNSTICK_AFTER_CHECKS = 4      -- ~2 s stuck under a car before we step in
local UNSTICK_STEP         = 0.03   -- tiles per tick while easing it out
local UNSTICK_MAX_TICKS    = 90     -- then stop, rather than push into something forever

-- How far a reported hit can be from the reporting player (MP sanity check). Covers
-- long-range firearms with room to spare.
local HIT_REPORT_RANGE_SQ = 60 * 60

--=============================================================================
-- sandbox
--=============================================================================
local function num(v, default)
    if v == nil then return default end
    return v
end

local function clampPct(v, default)
    v = num(v, default)
    if v < 0 then return 0 elseif v > 100 then return 100 end
    return v
end

-- Is the original Zombies Trippin' still enabled? Mod IDs carry a leading backslash
-- in some B42 lists, so match on the tail.
local function absorbedModActive()
    if not getActivatedMods then return false end
    local mods = getActivatedMods()
    for i = 0, (mods and mods:size() or 0) - 1 do
        local id = tostring(mods:get(i))
        if id == "StairRagdolls" or string.sub(id, -14) == "\\StairRagdolls" then
            return true
        end
    end
    return false
end

local absorbedWarned = false

-- Is Proper Ragdolls (Mod ID: ProperRagdolls) active?
local function properRagdollsActive()
    if not getActivatedMods then return false end
    local mods = getActivatedMods()
    if not mods or not mods.size then return false end
    for i = 0, mods:size() - 1 do
        local id = tostring(mods:get(i))
        if id == "ProperRagdolls" or string.sub(id, -15) == "\\ProperRagdolls" then
            return true
        end
    end
    return false
end

local properRagdollsLogged = false

-- Is Visceral (Viewpoint) (Mod ID: VisceralViewpoint, Visceral, Viewpoint) active?
local function visceralActive()
    if Visceral ~= nil or RagdollTuning ~= nil then return true end
    if TrippingZombiesCompatibility and TrippingZombiesCompatibility.isVisceralActive then
        return TrippingZombiesCompatibility.isVisceralActive()
    end
    if not getActivatedMods then return false end
    local mods = getActivatedMods()
    if not mods or not mods.size then return false end
    for i = 0, mods:size() - 1 do
        local id = tostring(mods:get(i))
        if id == "VisceralViewpoint" or id == "Visceral" or id == "3820965001"
           or string.sub(id, -18) == "\\VisceralViewpoint"
           or string.sub(id, -10) == "\\Visceral" then
            return true
        end
    end
    return false
end

-- Is Viewpoint True Ballistics (Mod ID: ViewpointTrueBallistics, 3812864848) active?
local function trueBallisticsActive()
    if VTB and VTB.isAvailable and VTB.isAvailable() then return true end
    if VTB ~= nil or TrueBallisticsJ ~= nil or VTB_version ~= nil then return true end
    if TrippingZombiesCompatibility and TrippingZombiesCompatibility.isTrueBallisticsActive then
        return TrippingZombiesCompatibility.isTrueBallisticsActive()
    end
    if not getActivatedMods then return false end
    local mods = getActivatedMods()
    if not mods or not mods.size then return false end
    for i = 0, mods:size() - 1 do
        local id = tostring(mods:get(i))
        if id == "ViewpointTrueBallistics" or id == "3812864848"
           or string.sub(id, -23) == "\\ViewpointTrueBallistics"
           or string.sub(id, -10) == "\\3812864848" then
            return true
        end
    end
    return false
end

-- Is Viewpoint Rolling Hills (Mod ID: ViewpointRollingHills, 3815630947) active?
local function rollingHillsActive()
    if RollingHills and RollingHills.isEnabled and RollingHills.isEnabled() then return true end
    if RollingHills ~= nil or ViewpointRollingHillsOptions ~= nil then return true end
    if TrippingZombiesCompatibility and TrippingZombiesCompatibility.isRollingHillsActive then
        return TrippingZombiesCompatibility.isRollingHillsActive()
    end
    if not getActivatedMods then return false end
    local mods = getActivatedMods()
    if not mods or not mods.size then return false end
    for i = 0, mods:size() - 1 do
        local id = tostring(mods:get(i))
        if id == "ViewpointRollingHills" or id == "3815630947"
           or string.sub(id, -20) == "\\ViewpointRollingHills"
           or string.sub(id, -10) == "\\3815630947" then
            return true
        end
    end
    return false
end


local visceralLogged = false

-- Is Project Real Limbs (Mod ID: RealLimbs) simulating bodies right now? Its Java exposes
-- RealLimbs_status(), "Real Limbs v0.5.0 on, ..." when it runs and "... off (multiplayer)" /
-- "... OFF" when it doesn't (sandbox Bodies off, its safety switch tripped, a server).
-- Asked at most every RL_CHECK_MS, since it builds a string on the Java side.
local RL_CHECK_MS = 2000
local rlOn, rlCheckedAt = false, nil

local function realLimbsOn()
    if type(RealLimbs_status) ~= "function" then return false end
    local now = getTimestampMs()
    if rlCheckedAt == nil or now - rlCheckedAt >= RL_CHECK_MS then
        rlCheckedAt = now
        local ok, s = pcall(RealLimbs_status)
        rlOn = ok and type(s) == "string" and string.match(s, "^Real Limbs v%S+ on") ~= nil
    end
    return rlOn
end

-- Does Real Limbs hold this zombie (a body reacting, falling, lying or getting up)?
-- RealLimbs_info() answers "calm" for a zombie it has nothing on.
local function realLimbsHolds(zombie)
    if type(RealLimbs_info) ~= "function" then return false end
    local ok, s = pcall(RealLimbs_info, zombie)
    return ok and s ~= nil and s ~= "calm"
end

-- Aim the body Real Limbs makes from our knockDown(): it pushes along getHitDir(), so point
-- that the way the zombie should travel. (dx, dy) need not be normalised.
local function aimRealLimbsPush(zombie, dx, dy)
    if not realLimbsOn() then return end
    if dx == 0 and dy == 0 then return end
    local hd = zombie.getHitDir and zombie:getHitDir()
    if not (hd and hd.set) then return end
    hd:set(dx, dy)
    -- IsoZombie.setHitDir also re-derives hitDirEnum, for the clip if Real Limbs declines
    if zombie.setHitDir then zombie:setHitDir(hd) end
end

-- A trip pitches the body forward, the way the zombie faces.
local function aimRealLimbsForward(zombie)
    local fwd = zombie.getForwardDirection and zombie:getForwardDirection()
    if fwd then aimRealLimbsPush(zombie, fwd:getX(), fwd:getY()) end
end

local realLimbsWarned = false
local realLimbsNoted = false   -- bridge listed but its Lua status not exposed yet (said once)

-- "Extra NPC Tags": a free-text list of the tags other NPC mods put on their actors,
-- separated by commas, semicolons or spaces. A plain entry is an animation variable
-- (what Bandits & co. use); "md:Key" is a ModData field (what A-Life uses). Anything
-- else is ignored rather than erroring, since players type this by hand.
local function parseNpcTags(text)
    local vars, modData = {}, {}
    if type(text) ~= "string" then return vars, modData end
    for entry in string.gmatch(text, "[^,;%s]+") do
        local key = string.match(entry, "^[mM][dD]:(.+)$")
        if key then
            modData[#modData + 1] = key
        else
            vars[#vars + 1] = entry
        end
    end
    return vars, modData
end

-- Limb stabilization: zero out direct impulse & upward impulse forces on upper/lower arms and calves/legs
-- so extremities drop naturally under gravity instead of violently whipping or flailing, and apply high damping.
local function applyRagdollLimbStabilization(enable)
    if enable == nil then
        enable = (SB and SB.stabilizeRagdollLimbs ~= false)
    end
    -- 1. Zero out limb impulses in RagdollSettingsManager
    pcall(function()
        local rsm = RagdollSettingsManager and RagdollSettingsManager.getInstance and RagdollSettingsManager.getInstance()
        if rsm and rsm.getHitReactionSettingsCount then
            local count = rsm:getHitReactionSettingsCount()
            for i = 0, count - 1 do
                local s = rsm:getHitReactionSetting(i)
                if s and s.getName then
                    local name = tostring(s:getName() or "")
                    if name:find("Upper Arm") or name:find("Lower Arm") or name:find("Calf") or name:find("Thigh") then
                        if name:find("Impulse:") or name:find("UpImpulse:") then
                            if enable then
                                s:setEnableAdmin(true)
                                s:setAdminValue(0.0)
                            else
                                s:setEnableAdmin(false)
                            end
                            if s.calculate then s:calculate() end
                        end
                    end
                end
            end
        end
    end)
    -- 2. Damping on limbs in RagdollScript
    pcall(function()
        if RagdollScript and RagdollScript.getRagdollBodyDynamicsList then
            local list = RagdollScript.getRagdollBodyDynamicsList()
            if list then
                -- Defensive deduplication: if any external script or stale mod appended duplicate bodyparts
                -- (Bullet crashes with ACCESS_VIOLATION in PZBullet64.dll if list has > 11 entries), purge duplicates:
                if list.size and list.remove and list.get then
                    local seenParts = {}
                    local i = 0
                    while i < (tonumber(list:size()) or 0) do
                        local dyn = list:get(i)
                        local part = dyn and ((dyn.getPart and dyn:getPart()) or dyn.part)
                        if part and seenParts[part] then
                            list:remove(i)
                        else
                            if part then seenParts[part] = true end
                            i = i + 1
                        end
                    end
                end

                local size = (list.size and list:size()) or (type(list) == "table" and #list) or 0
                for i = 0, size - 1 do
                    local dyn = (list.get and list:get(i)) or list[i + 1]
                    if dyn then
                        local part = (dyn.getPart and dyn:getPart()) or dyn.part
                        -- 4: L Lower Leg, 6: R Lower Leg, 7: L Upper Arm, 8: L Lower Arm, 9: R Upper Arm, 10: R Lower Arm
                        if part == 4 or part == 6 or part == 7 or part == 8 or part == 9 or part == 10 then
                            if enable then
                                dyn.linearDamping = 0.85
                                dyn.angularDamping = 0.95
                            else
                                if dyn.defaultLinearDamping then
                                    dyn.linearDamping = dyn.defaultLinearDamping
                                    dyn.angularDamping = dyn.defaultAngularDamping
                                end
                            end
                        end
                    end
                end
                if RagdollScript.uploadBodyDynamics then
                    RagdollScript.uploadBodyDynamics(true)
                end
            end
        end
    end)
end

local function loadSandbox()
    local v = SandboxVars.TrippingZombies or {}

    SB = {
        enabled = (v.enableMod ~= false),   -- default ON, also covers a nil table
        -- "Compatibility Only": none of our own trips, hit knockdowns, executions, death
        -- ragdolls or under-vehicle nudges. Only the compatibility layer keeps running
        -- (TrippingZombiesCompatibility, the Real Limbs Bridge, limb stabilisation).
        compatibilityOnly = (v.compatibilityOnly == true),  -- default OFF

        collision = {
            [SPRINTER]      = clampPct(v.collisionTripChanceSprinters,     50),
            [FAST_SHAMBLER] = clampPct(v.collisionTripChanceFastShamblers, 10),
            [SHAMBLER]      = clampPct(v.collisionTripChanceShamblers,      4),
        },
        random = {
            [SPRINTER]      = clampPct(v.randomTripChanceSprinters,     7),
            [FAST_SHAMBLER] = clampPct(v.randomTripChanceFastShamblers, 4),
            [SHAMBLER]      = clampPct(v.randomTripChanceShamblers,      2),
        },

        pileUp = clampPct(v.pileUpTripChance, 30),   -- bump into a downed zombie
        corpse = clampPct(v.corpseTripChance, 23),   -- step onto a dead body

        effect            = num(v.tripEffect, EFFECT_TRIP),
        crawlerChance     = clampPct(v.crawlerChance, 0),
        noise             = num(v.tripNoise, 0),
        requireChasing    = (v.requireChasing == true),     -- default OFF (trip in any state)
        tripWhileFighting = (v.tripWhileFighting ~= false), -- default ON

        -- "Ragdoll Chance": % of falls (trips, stair falls and hit knockdowns) that
        -- become a real physics ragdoll - the zombie flops, settles, then picks
        -- itself back up. B42-only, and single-player unless Ragdolls in
        -- Multiplayer is installed. See ragdollSafe() / fall().
        ragdollChance     = clampPct(v.ragdollTripChance, 100), -- default 100 = always

        -- absorbed from Zombies Trippin'
        stairs            = clampPct(v.stairTripChance, 8),
        hitFall           = clampPct(v.hitFallChance, 8),       -- shove / melee (migrated default 20 -> 8)
        firearmFall       = clampPct(v.firearmFallChance, 22),  -- gunshot (migrated default 30 -> 22)
        hitDelay          = num(v.hitFallDelay, 2),             -- ticks before fall (migrated default 30 -> 2)

        -- absorbed and enhanced from ImpactAndAmbush & MeleeKillRagdoll
        enableMeleeDeaths = (v.enableMeleeDeaths ~= false), -- default true
        enableExecutions  = (v.enableExecutions == true),   -- default false (opt-in)
        strengthScaling   = (v.strengthScaling == true),    -- default false (opt-in)
        firearmScaling    = (v.firearmScaling == true or v.weaponCaliberScaling == true),     -- default false (opt-in)
        stabilizeRagdollLimbs = (v.stabilizeRagdollLimbs ~= false), -- default true

        -- TZ-2 far gate (D-046, user: "less tripping is acceptable"): zombies
        -- beyond farTripRadius squares (0 = off) from every player skip the trip
        -- simulation entirely; cleanup, unstick easing and staged falls keep
        -- running. SandboxVars override if a defs file ever adds the key.
        farTrips    = (v.farTrips ~= false),              -- default ON
        farRadius   = math.max(0, num(v.farTripRadius, 30)),
    }

    -- Auto-migration & permanent save override for existing save files where previous defaults were written:
    -- Directly overwrite SandboxVars.TrippingZombies so map_sand.bin never persists the problematic values:
    if SandboxVars and SandboxVars.TrippingZombies then
        local sv = SandboxVars.TrippingZombies
        if sv.hitFallChance == 20 then
            sv.hitFallChance = 8
            SB.hitFall = 8
        end
        if sv.firearmFallChance == 30 then
            sv.firearmFallChance = 22
            SB.firearmFall = 22
        end
        if sv.hitFallDelay == 30 or (sv.hitFallDelay and tonumber(sv.hitFallDelay) and tonumber(sv.hitFallDelay) > 10) then
            sv.hitFallDelay = 2
            SB.hitDelay = 2
        end
        if SB.hitDelay < 0 then
            SB.hitDelay = 0
            sv.hitFallDelay = 0
        end
    else
        if v.hitFallChance == 20 then SB.hitFall = 8 end
        if v.firearmFallChance == 30 then SB.firearmFall = 22 end
        if v.hitFallDelay == 30 or (v.hitFallDelay and tonumber(v.hitFallDelay) and tonumber(v.hitFallDelay) > 10) then SB.hitDelay = 2 end
        if SB.hitDelay < 0 then SB.hitDelay = 0 end
    end
    SB.npcVars, SB.npcModData = parseNpcTags(v.extraNpcTags)
    applyRagdollLimbStabilization(SB.stabilizeRagdollLimbs)

    -- original still enabled: let it keep its own features instead of doubling them
    SB.absorbedActive = absorbedModActive()
    if SB.absorbedActive and not absorbedWarned then
        absorbedWarned = true
        print("[TrippingZombies] Zombies Trippin' (StairRagdolls) is enabled - its stair and hit falls are now built into Tripping Zombies, so ours stay off while it is on. Disable it to use the built-in versions.")
    end

    SB.properRagdollsActive = properRagdollsActive()
    if SB.properRagdollsActive and not properRagdollsLogged then
        properRagdollsLogged = true
        print("[TrippingZombies] Proper Ragdolls detected: extending behavior with wall-aware raycasting, kinetic impacts, runner momentum, and synchronised animation variables.")
    end

    -- Real Limbs without the bridge submod: gunshots would barely move a zombie and never knock
    -- one down, and with Proper Ragdolls its death clips would never show. The bridge registers
    -- TrippingZombiesRealLimbs_status() once ZombieBuddy has loaded it - but only from the Lua
    -- reload AFTER the one that first loads its jar (ZombieBuddy exposes it late), while its patches
    -- are live at once. So in the mod list counts as loaded; only say how to check.
    local bridgeListed = TrippingZombiesCompatibility and TrippingZombiesCompatibility.isModActive
        and TrippingZombiesCompatibility.isModActive("TrippingZombiesRealLimbs")
    if realLimbsOn() and type(TrippingZombiesRealLimbs_status) ~= "function" then
        if bridgeListed then
            if not realLimbsNoted then
                realLimbsNoted = true
                print("[TrippingZombies] Real Limbs Bridge is enabled; its status shows from the next mod reload. If gunshots barely move zombies, allow TrippingZombiesRealLimbs in ZombieBuddy's Java prompt (hold Shift while the game loads to bring it back).")
            end
        elseif not realLimbsWarned then
            realLimbsWarned = true
            print("[TrippingZombies] Project Real Limbs is on, but the Real Limbs Bridge (TrippingZombiesRealLimbs) did not load, so gunshots will barely move zombies and never knock them down"
                .. (SB.properRagdollsActive and ", and Proper Ragdolls' death animations will not show" or "")
                .. ". Enable it in the mod list and allow it in ZombieBuddy's Java prompt (hold Shift while the game loads to bring the prompt back).")
        end
    end

    SB.visceralActive = visceralActive()
    if SB.visceralActive and not visceralLogged then
        visceralLogged = true
        print("[TrippingZombies] Visceral (Viewpoint) detected: coordinating ragdoll constraints, realistic joint damping, and kinetic gore synergy.")
    end

    SB.trueBallisticsActive = trueBallisticsActive()
    SB.rollingHillsActive = rollingHillsActive()

    if TrippingZombiesCompatibility and TrippingZombiesCompatibility.init then
        TrippingZombiesCompatibility.init()
    end

    local cmin = num(v.tripCooldownMin, 100)
    local cmax = num(v.tripCooldownMax, 150)
    if cmin < 1 then cmin = 1 end
    if cmax < cmin then cmax = cmin end
    TICK_MIN, TICK_MAX = cmin, cmax

    return SB
end

-- Resolve a zombie's speed type across builds:
--  * B42 exposes IsoZombie:getSpeedType() - use it.
--  * B41 has no such method. Every zombie matches the global Speed sandbox option
--    unless it is set to Random (4), so we read SandboxVars.Speed for a fixed
--    speed and only fall back to reflecting the per-zombie speedType field (the
--    index the original B41 mod used) for Random. We never call methods ON the
--    reflected Field - B41's Lua bridge throws when indexing a java Field object.
local speedField                  -- cached reflected Field (B41 Random path)
local speedFieldResolved = false

local function reflectSpeedType(zombie)
    if not speedFieldResolved then
        speedFieldResolved = true
        pcall(function() speedField = getClassField(zombie, 51) end)
    end
    if not speedField then return nil end
    local v
    pcall(function() v = getClassFieldVal(zombie, speedField) end)
    return v
end

local function rawSpeedType(zombie)
    if zombie.getSpeedType then
        return zombie:getSpeedType()                       -- B42
    end
    local sv = SandboxVars and SandboxVars.Speed           -- B41 fixed speed
    if sv == SPRINTER or sv == FAST_SHAMBLER or sv == SHAMBLER then
        return sv
    end
    return reflectSpeedType(zombie)                        -- B41 Random / unknown
end

-- map the result onto a known bucket so a stray/unknown value never errors
local function speedBucket(zombie)
    local s = rawSpeedType(zombie)
    if s == SPRINTER or s == FAST_SHAMBLER or s == SHAMBLER then return s end
    return SHAMBLER
end

--=============================================================================
-- the trip itself
--=============================================================================
-- NOTE: never set BumpDone / BumpFall / BumpFallType on a zombie. Those are the
-- PLAYER half of the bump system (zombies signal completion with
-- BumpAnimFinished instead), and BumpFall in particular is actively dangerous:
-- BumpedState.enter() does
--     if (owner.getVariableBoolean("BumpFall")) { ... ((IsoPlayer)owner).getParameterCharacterMovementSpeed() ... }
-- with an UNCHECKED cast, so a zombie carrying BumpFall=true throws
-- ClassCastException out of enter(). The transition aborts half-applied - exit()
-- never runs, so bumpType is never cleared - and the zombie snaps straight into
-- whatever state matches next, which next to a player is the attack. That was the
-- "push a zombie, it bugs out and instantly attacks" report (Steam, Aug 2026).
-- Vanilla's own zombie trip sets the bumpType and nothing else; so do we.

local function makeCrawler(zombie)
    -- setCrawler(boolean) is the real engine method (verified by decompile);
    -- absent on some builds, so feature-detect it
    if zombie.setCrawler then zombie:setCrawler(true) end
end

-- Some mods (notably Bandits by Slayer) reuse the IsoZombie class for human
-- NPCs, so those NPCs fire OnZombieUpdate / OnCharacterCollide and would trip
-- like any zombie. These mods tag their actors with an animation variable;
-- treat anything so tagged as "not a real zombie" and never trip it. Feature-
-- detected: getVariableBoolean is part of the anim-variable system in both B41
-- and B42, but guard the call so a stray build can never error. Community fix
-- from TheLurkiest, live-tested against the Bandits mod.
--   Bandit        - Bandits (Slayer)
--   SurvivorNPC   - survivor NPC mods
--   NotAloneBody  - Stay With Me (community request)
-- A-Life marks its NPC bodies in ModData instead (ProjectALifeOwned == true),
-- so that one is checked separately.
-- Any other NPC mod can be added without an update through the "Extra NPC Tags"
-- sandbox option (SB.npcVars / SB.npcModData, see parseNpcTags).
local MOD_NPC_TAGS = { "Bandit", "SurvivorNPC", "NotAloneBody" }

local function isModNpc(zombie)
    local extraVars = SB and SB.npcVars
    local extraMd   = SB and SB.npcModData
    if zombie.getVariableBoolean then
        for i = 1, #MOD_NPC_TAGS do
            if zombie:getVariableBoolean(MOD_NPC_TAGS[i]) then return true end
        end
        if extraVars then
            for i = 1, #extraVars do
                if zombie:getVariableBoolean(extraVars[i]) then return true end
            end
        end
    end
    if zombie.getModData then
        local md = zombie:getModData()
        if md then
            if md.ProjectALifeOwned == true then return true end
            if extraMd then
                for i = 1, #extraMd do
                    local val = md[extraMd[i]]
                    if val ~= nil and val ~= false then return true end
                end
            end
        end
    end
    return false
end

-- Force the fall to pitch FORWARD (face-down) - a trip is a stumble over your
-- own feet, never the backward "shot" recoil. Verified against the B42 anim
-- data: knockDown() routes through the "falldown" animstate (actiongroups/
-- zombie/*/to_falldown.xml, gated on !hashitreaction), whose two variants are
-- picked SOLELY by the "frombehind" anim variable, which is live-bound to
-- isHitFromBehind() - so setHitFromBehind(true) selects Zombie_DeathBehind,
-- the forward fall. FallOnFront is then set BY the animation's own event
-- (ZombieFallDownState.animEvent) so the resting pose matches; we pre-set it
-- for the bump-fall path, which doesn't go through those events.
local function faceForward(zombie)
    if zombie.setHitFromBehind then zombie:setHitFromBehind(true) end
    if zombie.setFallOnFront then zombie:setFallOnFront(true) end
end

-- Knock a zombie flat, working even in its arms-out combat stance.
--
-- While a zombie is attacking, its state machine is LOCKED (AttackState locks it;
-- only AttackState.exit unlocks). StateMachine.changeState() refuses to run while
-- locked, so a normal knockDown() sets the flags and fires "wasHit" but the fall
-- transition is silently swallowed and the zombie keeps attacking. The instant it
-- drops to a normal (unlocked) walk, the same knockDown works - which is exactly
-- why trips only landed at distance. Unlocking first lets the knockdown
-- transition through. (Verified by decompiling IsoZombie / AttackState /
-- StateMachine in build 42.)
local function knockFlatForward(zombie)
    -- ONLY the attack state locks the state machine, so only unlock when the
    -- zombie is genuinely attacking. Lunge/ragdoll/get-up states aren't locked;
    -- unlocking those (or another mod's state) was stranding zombies as stuck
    -- ragdolls when paired with movement mods like Wandering Zombies.
    if zombie:isAttacking() and zombie.setStateMachineLocked then
        zombie:setStateMachineLocked(false)
    end
    faceForward(zombie)             -- hit from behind -> pitches forward
    zombie:knockDown(true)
    aimRealLimbsForward(zombie)
end

-- close-range engagement: lunging/attacking at the target. Detected by distance
-- to the target rather than an internal flag, which is robust across builds.
local function isLungeRange(zombie)
    local tgt = zombie:getTarget()
    if not tgt then return false end
    local dx = zombie:getX() - tgt:getX()
    local dy = zombie:getY() - tgt:getY()
    return (dx * dx + dy * dy) <= LUNGE_RANGE_SQ
end

-- Will the engine turn this zombie into a ragdoll if we hand it the sprint tumble?
--
-- The "trippingFromSprint" bumpType has TWO animset variants, chosen by the
-- canRagdoll anim variable:
--     AnimSets/zombie/bumped/sprinterTripping.xml      (canRagdoll = false)
--     AnimSets/zombie/bumped/sprinterTripping_RAG.xml  (canRagdoll = true)
-- Only the non-ragdoll one is survivable. Its two End events set
-- SprinterTripped=TRUE and BumpAnimFinished=true, and EVERY exit from the bumped
-- state needs BumpAnimFinished (to_getup additionally needs SprinterTripped;
-- ZombieGetUpState.exit then clears it). The _RAG variant sets m_isRagdoll and
-- hands the body to physics at 0.26-0.5 of the clip, so the track never reaches
-- End, neither variable is ever set, and the zombie is stranded in bumped as a
-- live ragdoll - freed only by being hit or killed. That is the "sprinters
-- ragdoll and never get up" report (Steam, Aug 2026).
--
-- Vanilla never trips over this: IsoZombie.updateZombieTripping() only fires for
-- speedType==1 at roughly 1/750 per frame, so with B42's default shamblers the
-- whole path is dead code and the broken variant was never exercised.
--
-- canRagdoll() is the exact method the graph's "canRagdoll" variable is bound to,
-- so asking it here reads what the graph is about to read. It returns false
-- outright whenever GameClient.client or GameServer.server, so ragdolls are a
-- single-player concern only.
--
-- THE FIX for ragdoll trips: the bug is not ragdolls, it is the *bumped* state,
-- which was never wired for them - bumped has no to_*-ragdoll transition at all,
-- and every one of its exits needs BumpAnimFinished, which the ragdoll prevents
-- the animation from ever setting. The falldown chain, by contrast, is fully
-- wired and DOES recover:
--     knockDown(true) -> falldown
--       -> falldown-ragdoll        [canRagdoll AND usePhysicHitReaction]
--       -> onground-ragdoll        [bOnFloor]
--       -> getup-fromOnFront       [NOT isSimulationActive, AND fallOnFront]
-- isSimulationActive goes FALSE once the body settles (the engine's own words:
-- "Once they've settled down on the ground, this becomes FALSE"), which releases
-- the get-up. faceForward() already sets fallOnFront, so it picks the
-- front variant and the zombie pushes itself up off its face.
--
-- So we simply never send a ragdoll-capable zombie through bumped. Note none of
-- the falldown-ragdoll conditions require bDead, so this works on a live zombie.
-- RAW engine answer: would the ANIMATION GRAPH pick a ragdoll variant for this
-- zombie? The graph's "canRagdoll" variable is bound to this exact method, so this
-- is the one that decides whether bumped would hand us sprinterTripping_RAG - the
-- variant with no exit. Any decision about avoiding the bumped state must use this,
-- never the stricter ragdollSafe() below, or a zombie the graph WILL ragdoll could
-- still be routed into the trap.
local function engineCanRagdoll(zombie)
    if not zombie.canRagdoll then return false end
    return zombie:canRagdoll()
end

local MAX_RAGDOLL_DIST = 25.0
local MAX_RAGDOLL_DIST_SQ = MAX_RAGDOLL_DIST * MAX_RAGDOLL_DIST

-- Bidirectional line-of-sight check:
-- Tests whether an unobstructed geometric sightline exists between any local player
-- and this zombie within reasonable optimization distance (25 tiles), regardless of
-- which way either character is facing. Seamlessly supports Project Viewpoint
-- (first/third-person free cameras) and standard isometric cameras.
local function hasLineOfSightToAnyPlayer(zombie)
    local zSq = zombie:getCurrentSquare()
    if not zSq then return false end
    local zx, zy, zz = zombie:getX(), zombie:getY(), zombie:getZ()

    local foundPlayer = false
    for i = 0, 3 do
        local p = getSpecificPlayer and getSpecificPlayer(i)
        if p and p:getCurrentSquare() then
            foundPlayer = true
            local px, py, pz = p:getX(), p:getY(), p:getZ()
            local dx, dy = zx - px, zy - py
            local distSq = dx * dx + dy * dy

            if distSq <= MAX_RAGDOLL_DIST_SQ and math.abs(zz - pz) <= 1.5 then
                -- Close proximity (within 2.5 tiles) is always in view range
                if distSq <= 6.25 then
                    return true
                end

                local pn = p.getPlayerNum and p:getPlayerNum() or 0
                -- Only a square the player can actually SEE. isCouldSee is not enough:
                -- canSee is the stricter flag (LightingJNI only ever promotes couldSee to
                -- canSee), IsoWorld.sceneCullZombies keeps a model for any zombie on a
                -- couldSee square, and ragdolls there - in fog and behind trees, by the
                -- reports - were the black "zooming" silhouettes players saw after 2.6.0.
                if zSq.getCanSee and zSq:getCanSee(pn) then
                    return true
                end
                -- If tile visibility methods unavailable (mock/headless), allow within view range
                if not zSq.isCouldSee and not zSq.getCanSee then
                    return true
                end
            end
        end
    end

    -- If no local player exists (e.g. headless tests or server authority)
    if not foundPlayer then
        return true
    end

    return false
end

-- Should WE deliberately ragdoll this zombie? Stricter than the engine's answer.
local function ragdollSafe(zombie)
    if not engineCanRagdoll(zombie) then return false end

    -- A ragdoll needs a FULLY SIMULATED zombie. One that just spawned or is being
    -- streamed in near the edge of the screen has had releaseAnimationPlayer()
    -- called on it and is scene-culled (see IsoZombie.resetForReuse).
    if not zombie:getCurrentSquare() then return false end
    if zombie.hasAnimationPlayer and not zombie:hasAnimationPlayer() then return false end
    if zombie.isSceneCulled and zombie:isSceneCulled() then return false end
    if not hasLineOfSightToAnyPlayer(zombie) then return false end
    return true
end

-- Already mid-ragdoll: the physics own the body, so leave it completely alone.
-- Matters most with other ragdoll mods installed (see the compatibility notes in
-- the header) - re-tripping a settling ragdoll is what strands it.
local function isRagdolling(zombie)
    if not zombie.isRagdollSimulationActive then return false end
    return zombie:isRagdollSimulationActive()
end

-- This zombie's actual movement over the last frame - getX() - getLastX(), so a
-- true velocity vector with magnitude, not just a facing.
local function velocityOf(zombie)
    if not zombie.getMovementLastFrame then return 0, 0 end
    local v = zombie:getMovementLastFrame()
    if not v then return 0, 0 end
    return v:getX(), v:getY()
end

-- Returns a 0..1 multiplier for the configured bump chance, plus a "glancing" flag
-- telling the trip to stay a stagger instead of a full fall. See BUMP_* above.
local function bumpImpact(a, b, speedType)
    local scale = (speedType == SPRINTER) and 1.0 or BUMP_OTHER_SCALE

    local ax, ay = velocityOf(a)
    local bx, by = velocityOf(b)
    local sa = math.sqrt(ax * ax + ay * ay)
    local sb = math.sqrt(bx * bx + by * by)
    local fastest = (sa > sb) and sa or sb
    if fastest < 0.00001 then
        return BUMP_FLOOR * scale, (speedType == SPRINTER)      -- nobody moving
    end

    -- speed term: the dominant one. Normalised so it is speed-class independent.
    local speedTerm = (math.abs(sa - sb) / fastest) / BUMP_SPEED_REF
    if speedTerm > 1.0 then speedTerm = 1.0 end

    -- angle term: 0 same heading, 1 dead head-on. Needs both actually moving to
    -- mean anything, so fall back to 0 when one is essentially still (that case is
    -- already a big speed difference and scores through the term above).
    local angleTerm = 0.0
    if sa > 0.00001 and sb > 0.00001 then
        local dot = (ax / sa) * (bx / sb) + (ay / sa) * (by / sb)
        if dot < -1.0 then dot = -1.0 elseif dot > 1.0 then dot = 1.0 end
        angleTerm = (1.0 - dot) * 0.5
    end

    local severity = speedTerm + BUMP_ANGLE_WEIGHT * angleTerm
    if severity > 1.0 then severity = 1.0 end

    -- Build the sprinter curve, then scale it down for anything slower. Scaling the
    -- whole curve (rather than just raising its floor) is what makes angle and speed
    -- count for MORE on a slow zombie: it caps at BUMP_OTHER_SCALE even on a perfect
    -- hit, so every degree of sloppiness costs it proportionally more.
    local mult = (BUMP_FLOOR + (1.0 - BUMP_FLOOR) * severity) * scale

    -- Downgrading a fall to a stagger stays sprinter-only: a shambler that rolls a
    -- trip should just trip.
    return mult, (speedType == SPRINTER and mult < BUMP_GLANCE_AT)
end

-- Stairs are sprite objects on ordinary squares (stairsTN/MN/BN, TW/MW/BW); Z stays an
-- integer and the slope is only a render/surface height, so nothing in the square
-- grid knows a stair tile is a slope. Feature-detected for safety.
local function squareHasStairs(sq)
    if not sq or not sq.HasStairs then return false end
    return sq:HasStairs() or sq:HasStairsNorth() or sq:HasStairsWest()
end

--=============================================================================
-- directional falls
--=============================================================================
-- Every fall goes the way the push came from. All of this is read off the 42.21
-- zombie animation graph (actiongroups/zombie + AnimSets/zombie):
--
-- * Transitions out of a state are tried by conditionPriority, then by HOW MANY
--   conditions they have, most first (ActionState.transitionComparator). That is
--   what decides between the overlapping knockdown transitions below.
-- * playerattackposition is the side the push came FROM: FRONT / BEHIND / LEFT /
--   RIGHT, worked out exactly like IsoGameCharacter.testDotSideEnum (sideFrom).
--   knockDown(b) itself writes "BEHIND" or nil, so we write the side AFTER it.
--
-- What each side gets:
--   FRONT  -> staggerback-knockeddown(-ragdoll): Zombie_StaggerBackFall, a stagger
--             backward that topples over. Reachable straight from walking/lunging
--             (5 conditions, beats the 3-condition to_falldown).
--   BEHIND -> the forward fall. Straight from walking this can only be falldown,
--             whose ragdoll clip is Zombie_HitDeath_HeadLBehind - a headshot whip,
--             which is what made sprinters "jump and fall over". The good clip,
--             Zombie_PushedFwdOver_FromBehind, lives in staggerback-knockeddown-
--             ragdoll, but every walking-state transition into it tests the literal
--             "BACK", which the engine never produces (its anim nodes test "BEHIND").
--             From the STAGGER state, though, the transition has no side test at all.
--             So a forward ragdoll is staged: stumble first (staggerback plays
--             Zombie_PushedFwd_FromBehind for BEHIND), then knock down from inside
--             the stumble and the graph picks PushedFwdOver itself.
--   LEFT / RIGHT -> sideways ragdolls exist only as the staggerback state's own
--             fromLeft_RAG / fromRight_RAG nodes (need knockedDown + canRagdoll, and
--             usePhysicHitReaction OFF, or the graph leaves for the front/behind-only
--             state). Also staged. Without a ragdoll there is no sideways clip, so
--             they fall like vanilla does - a plain collapse.
--
-- Every path recovers on its own: staggerback-knockeddown-ragdoll exits on bOnFloor
-- or on its stateEventDelayTimer, falldown-ragdoll -> onground-ragdoll -> getup. And
-- while a body is fully ragdolling, RagdollController.calculateSimulationData()
-- re-derives fallOnFront from the shoulders/pelvis every frame, so the get-up always
-- matches how it actually landed - we only pre-set fallOnFront for the non-ragdoll
-- case, where the clip's own FallOnFront event agrees with it anyway.
local SIDE_FRONT, SIDE_BEHIND, SIDE_LEFT, SIDE_RIGHT = "FRONT", "BEHIND", "LEFT", "RIGHT"

local STAGE_HIT, STAGE_STAGGER = 1, 2

-- zombie -> pending fall. Short-lived (milliseconds to a couple of seconds) and
-- pruned, so strong keys are fine; see PENDING_MAX_MS for why entries are also
-- vetted on use.
local pendingFalls = {}

-- zombie -> when we set its alwaysKnockedDown for a Real Limbs hit knockdown (see
-- realLimbsHitFall). Cleared on the zombie's next update, pruned like pendingFalls.
local rlKnockOnHit = {}

-- Which side of the zombie is (ax, ay) on? Same thresholds as testDotSideEnum:
-- inside ~45 degrees of its facing is FRONT, beyond ~120 degrees is BEHIND, the rest
-- splits on the cross product.
local function sideFrom(zombie, ax, ay)
    local fwd = zombie.getForwardDirection and zombie:getForwardDirection()
    if not fwd then return SIDE_FRONT end
    local lx, ly = fwd:getX(), fwd:getY()
    local llen = math.sqrt(lx * lx + ly * ly)
    if llen < 0.00001 then return SIDE_FRONT end
    lx, ly = lx / llen, ly / llen

    local dx, dy = ax - zombie:getX(), ay - zombie:getY()
    local dlen = math.sqrt(dx * dx + dy * dy)
    if dlen < 0.00001 then return SIDE_FRONT end

    local dot = (dx * lx + dy * ly) / dlen
    if dot > 0.7 then return SIDE_FRONT end
    if dot < -0.5 then return SIDE_BEHIND end
    return (dx * ly - dy * lx > 0) and SIDE_RIGHT or SIDE_LEFT
end

local function inStagger(zombie)
    if not zombie then return false end
    if zombie.isStaggerBack and zombie:isStaggerBack() then return true end
    if zombie.getVariableBoolean and zombie:getVariableBoolean("bStaggerBack") then return true end
    return StaggerBackState ~= nil and StaggerBackState.instance ~= nil
        and zombie.getCurrentState ~= nil
        and zombie:getCurrentState() == StaggerBackState.instance()
end

-- Mid hit reaction: the knockdown transitions out of hitreaction need no side test
-- either, so it counts the same as being in the stagger.
local function inHitReaction(zombie)
    if not zombie.getHitReaction then return false end
    local hr = zombie:getHitReaction()
    return hr ~= nil and hr ~= ""
end

-- Is a vehicle's hull within `radius` tiles of this zombie? Feature-detected (B41/B42).
local function nearVehicle(zombie, radius)
    if not zombie then return false end
    if zombie.isUnderVehicleRadius then
        local under = zombie:isUnderVehicleRadius(radius)
        if under then return true end
    end
    if zombie.isUnderVehicle and zombie:isUnderVehicle() then
        return true
    end
    -- Robust fallback: check surrounding tiles for vehicles and vehicle containers
    local sq = zombie.getCurrentSquare and zombie:getCurrentSquare()
    if sq then
        local cell = sq.getCell and sq:getCell()
        if cell then
            local zx, zy, zz = zombie:getX(), zombie:getY(), math.floor(zombie:getZ())
            local radInt = math.max(1, math.ceil(radius))
            local rSq = radius * radius
            for ox = -radInt, radInt do
                for oy = -radInt, radInt do
                    local s2 = cell:getGridSquare(math.floor(zx) + ox, math.floor(zy) + oy, zz)
                    if s2 then
                        local v = (s2.getVehicleContainer and s2:getVehicleContainer())
                                  or (s2.getVehicle and s2:getVehicle())
                                  or (s2.hasVehicle and s2:hasVehicle() and s2:getVehicle())
                        if v then
                            local vx, vy = v:getX(), v:getY()
                            local distSq = (vx - zx) * (vx - zx) + (vy - zy) * (vy - zy)
                            if (ox * ox + oy * oy) <= rSq or distSq <= (radius + 2.5) * (radius + 2.5) then
                                return true
                            end
                        end
                    end
                end
            end
        end
    end
    return false
end

-- The way the body goes over for a push from `side`: away from the push. Unit vector,
-- or 0,0 when the zombie has no facing to measure from.
local function fallDirection(zombie, side)
    local fwd = zombie.getForwardDirection and zombie:getForwardDirection()
    if not fwd then return 0, 0 end
    local lx, ly = fwd:getX(), fwd:getY()
    local len = math.sqrt(lx * lx + ly * ly)
    if len < 0.00001 then return 0, 0 end
    lx, ly = lx / len, ly / len
    if side == SIDE_BEHIND then return lx, ly end
    if side == SIDE_FRONT then return -lx, -ly end
    -- sideFrom's RIGHT is the (ly, -lx) side, so a push from there goes the other way
    if side == SIDE_RIGHT then return -ly, lx end
    return ly, -lx
end

--=============================================================================
-- Obstacle raymarching & wall clearance (standalone polish + Proper Ragdolls sync)
--=============================================================================
-- Bullet physics pushes a body violently out of anything it STARTS inside (walls,
-- fences, furniture). We raymarch the trajectory in small discrete steps (0.1 tiles)
-- to accurately detect walls, closed doors, window frames, solid furniture, and cars.
-- If an obstacle is close (WALL_NEAR = 0.7), physics ragdoll is declined in favor of a
-- clean, glitch-free animated fall that crumples in place.
local WALL_NEAR     = 0.7   -- close obstacle: body crumples, physics avoided
local WALL_MID      = 1.5   -- moderate distance obstacle
local WALL_SHOTGUN  = 2.5   -- shotgun blast knockback clearance
local OBSTACLE_STEP = 0.1   -- raymarch step

local function isBlockedSquare(cell, ax, ay, bx, by, z, zombie)
    local a = cell:getGridSquare(ax, ay, z)
    if not a then return false end
    local b = cell:getGridSquare(bx, by, z)
    if not b then return false end

    local stepX = bx - ax
    local stepY = by - ay
    if a.testCollideAdjacent and a:testCollideAdjacent(zombie, stepX, stepY, 0) then return true end
    if a.isBlockedTo and a:isBlockedTo(b) then return true end
    if (b.isSolid and b:isSolid()) or (b.isSolidTrans and b:isSolidTrans()) then return true end
    if (b.getVehicleContainer and b:getVehicleContainer()) or (b.getVehicle and b:getVehicle()) or (b.hasVehicle and b:hasVehicle()) then return true end
    if b.hasFloor and not b:hasFloor() then
        if (b.isOutside and b:isOutside()) or ((SB and SB.rollingHillsActive) or (rollingHillsActive and rollingHillsActive())) then
            -- Natural terrain / countryside hill slopes outside: ground height handled by 3D terrain mesh
        else
            return true
        end
    end
    return false
end

local function obstacleDistance(zombie, dx, dy, maxd)
    if not zombie then return nil end
    local sq = zombie:getCurrentSquare()
    if not sq then return nil end
    local cell = sq:getCell()
    if not cell then return nil end

    local x, y, z = zombie:getX(), zombie:getY(), math.floor(zombie:getZ())
    local cx, cy = math.floor(x), math.floor(y)
    local d = OBSTACLE_STEP
    while d <= maxd + 1e-6 do
        local nx, ny = math.floor(x + dx * d), math.floor(y + dy * d)
        if nx ~= cx or ny ~= cy then
            local hit = false
            if nx ~= cx and ny ~= cy then
                hit = (isBlockedSquare(cell, cx, cy, nx, cy, z, zombie) or isBlockedSquare(cell, nx, cy, nx, ny, z, zombie))
                  and (isBlockedSquare(cell, cx, cy, cx, ny, z, zombie) or isBlockedSquare(cell, cx, ny, nx, ny, z, zombie))
            else
                hit = isBlockedSquare(cell, cx, cy, nx, ny, z, zombie)
            end
            if hit then return math.max(0, d - OBSTACLE_STEP * 0.5) end
            cx, cy = nx, ny
        end
        d = d + OBSTACLE_STEP
    end
    return nil
end

-- Low fences, and player-built low walls: what a zombie vaults. isBlockedTo() does NOT
-- count them (it covers walls, windows, doors and stairs) - they stop walking, but a
-- vault crosses them, and so does a falling body.
local function hoppableBetween(a, b)
    if not (a and b) then return false end
    if a.isHoppableTo and a:isHoppableTo(b) then return true end
    return a.getHoppableThumpableTo ~= nil and a:getHoppableThumpableTo(b) ~= nil
end

-- Is a low fence within dist tiles along (dx, dy)? A body falling that way can end up on
-- its far side - tumbling over it in physics, and with Project Real Limbs the zombie is
-- moved to where its body lands - and gets up next to the player using the fence, attacking
-- at once ("4 cases in 2 minutes of combat", Steam, Oct 2026). Same march as
-- obstacleDistance; fences are edges, so a diagonal step counts either way round.
local FENCE_FALL_CLEAR = 1.5   -- tiles: hips land about a body length out, plus the slide

local function fenceAlong(zombie, dx, dy, dist)
    local sq = zombie:getCurrentSquare()
    local cell = sq and sq:getCell()
    if not cell or (dx == 0 and dy == 0) then return false end
    local x, y, z = zombie:getX(), zombie:getY(), math.floor(zombie:getZ())
    local cx, cy = math.floor(x), math.floor(y)
    local d = OBSTACLE_STEP
    while d <= dist + 1e-6 do
        local nx, ny = math.floor(x + dx * d), math.floor(y + dy * d)
        if nx ~= cx or ny ~= cy then
            local from = cell:getGridSquare(cx, cy, z)
            local to = cell:getGridSquare(nx, ny, z)
            if nx ~= cx and ny ~= cy then
                local viaX, viaY = cell:getGridSquare(nx, cy, z), cell:getGridSquare(cx, ny, z)
                if hoppableBetween(from, viaX) or hoppableBetween(viaX, to)
                   or hoppableBetween(from, viaY) or hoppableBetween(viaY, to) then
                    return true
                end
            elseif hoppableBetween(from, to) then
                return true
            end
            cx, cy = nx, ny
        end
        d = d + OBSTACLE_STEP
    end
    return false
end

local function getWallContext(zombie, ahead, maxd)
    local fwd = zombie.getForwardDirection and zombie:getForwardDirection()
    if not fwd then return "" end
    local fx, fy = fwd:getX(), fwd:getY()
    local len = math.sqrt(fx * fx + fy * fy)
    if len < 0.00001 then return "" end
    fx, fy = fx / len, fy / len

    local s = ahead and 1 or -1
    local dist = obstacleDistance(zombie, fx * s, fy * s, maxd)
    if not dist then return "" end
    return (ahead and "front_" or "back_") .. (dist <= WALL_NEAR and "near" or "mid")
end

-- Weapon classification:
-- "shotgun"   : high-pellet or shotgun ammo, huge knockback, clears runner momentum
-- "heavy"     : axes, sledgehammers, two-handed heavy blunt weapons
-- "longblunt" : bats, pipes, crowbars
-- "smallblunt": nightsticks, hammers, wrenches
-- "knife"     : small blades, daggers, scalpels
-- "sharp"     : swords, spears, one-handed blades
-- "shove"     : bare hands push
-- "firearm"   : standard firearms (pistols, rifles)
-- "melee"     : light/generic melee
local function weaponClass(w, attacker, zombie)
    if w == nil and attacker and attacker.getPrimaryHandItem then
        local handW = attacker:getPrimaryHandItem()
        if handW and ((handW.isRanged and handW:isRanged()) or (handW.isAimedFirearm and handW:isAimedFirearm())) then
            w = handW
        end
    end
    if w == nil then
        if attacker and zombie and attacker.getX and zombie.getX then
            local dx = attacker:getX() - zombie:getX()
            local dy = attacker:getY() - zombie:getY()
            if (dx * dx + dy * dy) > 6.25 then
                return "firearm"
            end
        end
        if (SB and SB.trueBallisticsActive) or (trueBallisticsActive and trueBallisticsActive()) then
            if attacker and attacker.isAiming and attacker:isAiming() then
                return "firearm"
            end
        end
        return "shove"
    end

    local name = string.lower(tostring((w.getFullType and w:getFullType()) or ""))

    if (w.isRanged and w:isRanged()) or (w.isAimedFirearm and w:isAimedFirearm()) then
        local pc = tonumber(w.getProjectileCount and w:getProjectileCount()) or 1
        local ammo = string.lower(tostring((w.getAmmoType and w:getAmmoType()) or ""))
        if pc > 1 or string.find(name, "shotgun") or string.find(ammo, "shotgun") or string.find(ammo, "shell") then
            return "shotgun"
        end
        return "firearm"
    end

    local cats = ""
    if w.getCategories then
        local ok, c = pcall(function() return w:getCategories() end)
        if ok and c then
            if type(c) == "table" then
                if c.get and c.size then
                    local okSize, n = pcall(function() return c:size() end)
                    local count = tonumber(okSize and n) or 0
                    for i = 0, count - 1 do
                        local okG, val = pcall(function() return c:get(i) end)
                        if okG and val then cats = cats .. " " .. string.lower(tostring(val)) end
                    end
                else
                    for _, val in ipairs(c) do
                        cats = cats .. " " .. string.lower(tostring(val))
                    end
                end
            elseif c.get and c.size then
                local okSize, n = pcall(function() return c:size() end)
                local count = tonumber(okSize and n) or 0
                for i = 0, count - 1 do
                    local okG, val = pcall(function() return c:get(i) end)
                    if okG and val then cats = cats .. " " .. string.lower(tostring(val)) end
                end
            elseif c.iterator then
                local okIt, it = pcall(function() return c:iterator() end)
                if okIt and it and it.hasNext and it.next then
                    while true do
                        local okH, has = pcall(function() return it:hasNext() end)
                        if not okH or not has then break end
                        local okN, val = pcall(function() return it:next() end)
                        if okN and val then cats = cats .. " " .. string.lower(tostring(val)) else break end
                    end
                end
            end
        end
    end

    if w.getSubCategory then
        local ok, sc = pcall(function() return w:getSubCategory() end)
        if ok and sc then cats = cats .. " " .. string.lower(tostring(sc)) end
    end
    if w.getDamageCategory then
        local ok, dc = pcall(function() return w:getDamageCategory() end)
        if ok and dc then cats = cats .. " " .. string.lower(tostring(dc)) end
    end
    if w.getType then
        local ok, tp = pcall(function() return w:getType() end)
        if ok and tp then cats = cats .. " " .. string.lower(tostring(tp)) end
    end

    local swingAnim = string.lower(tostring((w.getSwingAnim and w:getSwingAnim()) or ""))
    local twoHanded = (w.isTwoHandWeapon and w:isTwoHandWeapon()) or (w.isRequiresEquippedBothHands and w:isRequiresEquippedBothHands())

    if string.find(name, "axe") or string.find(cats, "axe") or string.find(name, "sledge") or string.find(name, "pickaxe") or (twoHanded and swingAnim == "heavy") or (twoHanded and string.find(cats, "blunt") and not string.find(cats, "smallblunt")) then
        return "heavy"
    end
    if string.find(cats, "smallblunt") then
        return "smallblunt"
    end
    if string.find(cats, "blunt") then
        return "longblunt"
    end
    if string.find(cats, "smallblade") or string.find(name, "knife") or string.find(name, "dagger") or string.find(name, "scalpel") then
        return "knife"
    end
    if string.find(cats, "blade") or string.find(cats, "spear") then
        return "sharp"
    end
    if w.isBareHands and w:isBareHands() then
        return "shove"
    end
    return "melee"
end

-- Dynamic hit knockdown calculation (absorbed and improved from ImpactAndAmbush & Zombies Trippin')
-- Scales knockdown chance by weapon category, caliber, and player Strength.
local function calculateHitKnockdownChance(attacker, weapon, kind)
    if not SB then loadSandbox() end
    local isShot = (kind == "shotgun" or kind == "firearm")
    local baseChance = isShot and SB.firearmFall or SB.hitFall
    if baseChance <= 0 then return 0 end
    if baseChance >= 100 then return 100 end

    if isShot then
        -- Firearm Knockdown Scaling (derived entirely from weapon type, bullet caliber, and kinetic energy)
        if SB.firearmScaling ~= true then
            return baseChance
        end

        local fFactor = 1.0
        local w = weapon
        if w == nil and attacker and attacker.getPrimaryHandItem then
            local handW = attacker:getPrimaryHandItem()
            if handW and ((handW.isRanged and handW:isRanged()) or (handW.isAimedFirearm and handW:isAimedFirearm())) then
                w = handW
            end
        end

        local name = string.lower(tostring((w and w.getFullType and w:getFullType()) or ""))
        local ammo = string.lower(tostring((w and w.getAmmoType and w:getAmmoType()) or ""))
        local pc = tonumber((w and w.getProjectileCount and w:getProjectileCount()) or 1) or 1

        -- 1. Shotguns (12g / buckshot / multiple pellets): scales to 40% when base is 22% (factor = 40.0 / 22.0)
        if kind == "shotgun" or pc > 1 or string.find(name, "shotgun") or string.find(ammo, "shotgun") or string.find(ammo, "shell") or string.find(ammo, "12g") or string.find(name, "12g") then
            fFactor = 40.0 / 22.0
        -- 2. Full-power battle & hunting rifles (.308 / 7.62 / snipers / heavy kinetic): factor = 1.40 (yields ~30.8% at 22%)
        elseif string.find(ammo, "308") or string.find(name, "308") or string.find(ammo, "762") or string.find(name, "762") or string.find(name, "huntingrifle") or string.find(name, "sniper") or string.find(ammo, "50bmg") or string.find(ammo, "3006") or string.find(ammo, "7.62") then
            fFactor = 1.40
        -- 3. Standard / intermediate rifles (.223 / 5.56 / assault rifles): factor = 1.00 (baseline 22% at 22%)
        elseif string.find(ammo, "223") or string.find(name, "223") or string.find(ammo, "556") or string.find(name, "556") or string.find(name, "assaultrifle") or string.find(name, "m16") or string.find(ammo, "5.56") then
            fFactor = 1.00
        -- 4. Mid-caliber handguns & magnums (.45 ACP, .44 Magnum, .357, Desert Eagle): factor = 0.80 (yields ~17.6% at 22%)
        elseif string.find(ammo, "44") or string.find(name, "44") or string.find(ammo, "45") or string.find(name, "45") or string.find(ammo, "magnum") or string.find(name, "magnum") or string.find(name, "deagle") or string.find(ammo, "357") then
            fFactor = 0.80
        -- 5. Low-caliber handguns & varmint (.22, 9mm, .38 Spec, .380, small pistols): scales to 10% when base is 22% (factor = 10.0 / 22.0)
        elseif string.find(ammo, "9mm") or string.find(name, "9mm") or string.find(ammo, "38") or string.find(name, "38") or string.find(ammo, "22") or string.find(name, "22") or string.find(ammo, "380") or string.find(name, "varmint") or string.find(name, "pistol") or string.find(name, "revolver") then
            fFactor = 10.0 / 22.0
        else
            fFactor = 1.00
        end

        -- Viewpoint True Ballistics (VTB) profile / kinetic energy integration
        if w and (w.VTB_kineticEnergy or w.kineticEnergy) then
            local ke = tonumber(w.VTB_kineticEnergy or w.kineticEnergy) or 0
            if ke > 2500 then
                fFactor = math.max(fFactor, 1.40)
            elseif ke > 1500 then
                fFactor = math.max(fFactor, 1.00)
            elseif ke > 600 then
                fFactor = math.max(fFactor, 0.80)
            end
        end

        local chance = baseChance * fFactor
        local minChance = baseChance * (10.0 / 22.0)
        local maxChance = baseChance * (40.0 / 22.0)
        if chance < minChance then chance = minChance end
        if chance > maxChance then chance = maxChance end
        if chance < 0 then return 0 end
        if chance > 100 then return 100 end
        return chance
    end

    -- Melee & Shove Knockdown Scaling (toggled via strengthScaling)
    if SB.strengthScaling ~= true then
        return baseChance
    end

    -- Player Strength factor: Strength 0 = 0.50, Strength 5 = 1.00, Strength 10 = 1.50
    local strFactor = 1.0
    if attacker and instanceof(attacker, "IsoPlayer") then
        local str = 5
        if attacker.getPerkLevel then
            local perk = (Perks and Perks.Strength) or "Strength"
            str = tonumber(attacker:getPerkLevel(perk)) or 5
        end
        if str < 0 then str = 0 end
        if str > 10 then str = 10 end
        strFactor = 0.5 + (str / 10.0)
    end

    -- Weapon weight & category factor:
    local wpnFactor = 1.0
    if kind == "heavy" then
        wpnFactor = 2.50
    elseif kind == "longblunt" then
        wpnFactor = 1.35
    elseif kind == "smallblunt" then
        wpnFactor = 0.85
    elseif kind == "knife" or kind == "sharp" then
        wpnFactor = 0.75
    elseif kind == "shove" then
        wpnFactor = 1.00
    else
        wpnFactor = 1.00
    end

    -- If weapon has specific knockdown modifier (e.g. butter knife km = 0.2)
    if kind ~= "shove" and weapon and weapon.getKnockdownMod then
        local km = tonumber(weapon:getKnockdownMod())
        if km ~= nil then
            if km < 0.5 and (kind == "knife" or kind == "sharp") then
                wpnFactor = 0.75
            elseif km >= 1.5 and kind == "heavy" then
                wpnFactor = 2.50
            end
        end
    end

    local mult = strFactor * wpnFactor
    -- True range clamped strictly from 0.375 (3% at 8% base) to 3.750 (30% at 8% base)
    if mult < 0.375 then mult = 0.375 end
    if mult > 3.750 then mult = 3.750 end

    local chance = baseChance * mult
    if chance < 0 then return 0 end
    if chance > 100 then return 100 end
    return chance
end

-- Stealth ambush execution (absorbed and refined from ImpactAndAmbush)
local function tryStealthExecution(attacker, target, weapon, kind)
    if not (SB and SB.enableExecutions == true) or SB.compatibilityOnly then return false end
    if not attacker or not target or not weapon then return false end
    if kind == "shove" or (weapon.isBareHands and weapon:isBareHands()) then return false end
    if not (instanceof(attacker, "IsoPlayer") and instanceof(target, "IsoZombie")) then return false end
    if not attacker.isSneaking or not attacker:isSneaking() then return false end
    if not attacker.isBehind or not attacker:isBehind(target) then return false end
    if target:isDead() or target:isOnFloor() or target:isCrawling() or isRagdolling(target) then return false end
    if weapon.getCondition and weapon:getCondition() <= 0 then return false end

    -- Pair small blades with the behind-knife death reaction
    if kind == "knife" then
        if target.setKnifeDeath then target:setKnifeDeath(true) end
    end

    if attacker.setVariable then
        attacker:setVariable("IAExecutionAnimation", "true")
    end

    -- Trigger visceral blood splatter and sound feedback
    if target.addBlood then
        pcall(function() target:addBlood(nil, true, true, true) end)
    end
    local sq = target.getCurrentSquare and target:getCurrentSquare()
    if sq and sq.addBlood then
        pcall(function() sq:addBlood(5, true) end)
    end

    if target.Kill then
        target:Kill(attacker)
    end
    target:setHealth(0.0)
    return true
end

local RUN_STATES = {
    ["walktoward"] = true,
    ["walktoward-network"] = true,
    ["pathfind"] = true,
    ["lunge"] = true,
    ["lunge-network"] = true
}

local function isMovingFast(zombie)
    if not zombie then return false end
    if zombie.getVariableBoolean and zombie:getVariableBoolean("bMoving") then return true end
    if zombie.isMoving and zombie:isMoving() then return true end
    local st = tostring((zombie.getActionStateName and zombie:getActionStateName()) or "")
    if RUN_STATES[st] then return true end
    return false
end

local function isSprinterZombie(zombie)
    if not zombie then return false end
    if speedBucket(zombie) == SPRINTER then return true end
    if zombie.getVariableString then
        local wt = tostring(zombie:getVariableString("zombieWalkType") or "")
        if string.find(wt, "sprint") or wt == "1" then return true end
    end
    return false
end

-- Synchronize state with Proper Ragdolls (Mod ID: ProperRagdolls) when present.
-- Tripping Zombies computes the physical clearance, weapon kinetics, and runner momentum,
-- and feeds Proper Ragdolls' animation variables (prdWall, prdRun, prdWeapon, prdKD, prdKDWall)
-- so that its 272 custom fall animations trigger for trips, stairs, bumps, and knockdowns.
local function syncProperRagdolls(zombie, side, wpnClass, isShot)
    if not (SB and SB.properRagdollsActive) then return end
    if not zombie or not zombie.setVariable then return end

    local wpn = (wpnClass == "shotgun" and "shotgun") or (wpnClass == "heavy" and "heavy") or ""
    local running = isSprinterZombie(zombie) and isMovingFast(zombie)
    if wpn == "shotgun" then running = false end

    local ahead = running or (side == SIDE_BEHIND)
    local maxd = (wpn == "shotgun") and WALL_SHOTGUN or WALL_MID
    local wall = getWallContext(zombie, ahead, maxd)
    running = running and (wall == "")

    zombie:setVariable("prdWall", wall)
    zombie:setVariable("prdRun", running and "true" or "false")
    zombie:setVariable("prdWeapon", wpn)
    zombie:setVariable("prdKDWall", wall)

    if isServer() and zombie.setFallOnFront then
        local front
        if wall ~= "" then
            front = string.sub(wall, 1, 5) == "front"
        else
            front = running or (side == SIDE_BEHIND)
        end
        zombie:setFallOnFront(front == true)
    end
end

-- Physics ragdoll death handler (absorbed and fixed from MeleeKillRagdoll & ImpactAndAmbush)
-- Eliminates MeleeKillRagdoll's broken 2.5s timer and forced removeFromWorld() deletion,
-- instead leveraging B42's native Bullet physics with wall-clearance checks.
local function handleRagdollDeath(zombie, attacker, kind)
    if not (SB and SB.enableMeleeDeaths) or SB.compatibilityOnly then return end
    if not zombie or not zombie:getCurrentSquare() then return end
    if isClient() or isServer() then return end
    if not engineCanRagdoll(zombie) then return end
    if zombie.hasAnimationPlayer and not zombie:hasAnimationPlayer() then return end
    if zombie.isSceneCulled and zombie:isSceneCulled() then return end

    -- If a stealth knife execution is playing, preserve the knife death animation without ragdolling
    if zombie.isKnifeDeath and zombie:isKnifeDeath() then return end
    if zombie.getVariableBoolean and zombie:getVariableBoolean("bKnifeDeath") then return end

    -- Prevent physics ragdoll collapse directly against or into vehicle hulls (leaves clean vanilla death anim)
    if nearVehicle(zombie, VEHICLE_CLEAR_RADIUS) then return end

    -- Raycast obstacle clearance: if standing with a wall right behind/ahead, avoid ragdoll clipping
    local fwd = zombie.getForwardDirection and zombie:getForwardDirection()
    local dirX, dirY = 0, 1
    if fwd then dirX, dirY = fwd:getX(), fwd:getY() end
    if obstacleDistance(zombie, -dirX, -dirY, WALL_NEAR) ~= nil or obstacleDistance(zombie, dirX, dirY, WALL_NEAR) ~= nil then
        return
    end

    if SB and SB.properRagdollsActive then
        -- Proper Ragdolls owns death animations completely:
        -- Setting usePhysicHitReaction(false) allows Proper Ragdolls' onDead() remap()
        -- to route into HitSpearDeath1, capturing the dead pose at 90% clip via setRagdollFall(true)
        -- with ZERO physics glitched collisions or hybrid artifacts.
        if zombie.setUsePhysicHitReaction then
            zombie:setUsePhysicHitReaction(false)
        end
        syncProperRagdolls(zombie, SIDE_BEHIND, kind or "melee", false)
        return
    end

    if zombie.setUsePhysicHitReaction then
        zombie:setUsePhysicHitReaction(true)
    end
    syncProperRagdolls(zombie, SIDE_BEHIND, kind or "melee", false)
end

-- Is there room for a ragdoll? Bullet pushes a body out of anything it STARTS inside,
-- and hard: a ragdoll that begins with an arm through a wall, hanging over a drop, or
-- overlapping another body still being simulated is what "randomly explodes" or
-- spazzes. That is glaring up close (Project Viewpoint, first and third person). Such a
-- fall still happens - as the ordinary animation, which cannot blow up.
local RAGDOLL_CLEAR_DIST    = 0.9         -- tiles from the hips: about a body length
local RAGDOLL_CROWD_DIST_SQ = 0.8 * 0.8   -- another simulating body closer than this

local function ragdollHasRoom(zombie, dirX, dirY)
    local sq = zombie:getCurrentSquare()
    if not sq then return false end
    local x, y = zombie:getX(), zombie:getY()
    local sqX, sqY, sqZ = sq:getX(), sq:getY(), sq:getZ()
    local cell = sq:getCell()

    -- Raycast check along the fall vector: if an obstacle is within body clearance, refuse ragdoll
    if obstacleDistance(zombie, dirX, dirY, RAGDOLL_CLEAR_DIST) ~= nil then
        return false
    end

    -- the tile it lands in: no wall in the way, nothing solid, a floor under it
    local tx = math.floor(x + dirX * RAGDOLL_CLEAR_DIST)
    local ty = math.floor(y + dirY * RAGDOLL_CLEAR_DIST)
    if tx ~= sqX or ty ~= sqY then
        local stepX = (tx > sqX and 1) or (tx < sqX and -1) or 0
        local stepY = (ty > sqY and 1) or (ty < sqY and -1) or 0
        if stepX ~= 0 and sq.testCollideAdjacent and sq:testCollideAdjacent(zombie, stepX, 0, 0) then return false end
        if stepY ~= 0 and sq.testCollideAdjacent and sq:testCollideAdjacent(zombie, 0, stepY, 0) then return false end
        local tSq = cell and cell:getGridSquare(tx, ty, sqZ)
        if not tSq then return false end
        if tSq.isSolid and tSq:isSolid() then return false end
        if tSq.isSolidTrans and tSq:isSolidTrans() then return false end
        if tSq.hasFloor and not tSq:hasFloor() then
            if (tSq.isOutside and tSq:isOutside()) or ((SB and SB.rollingHillsActive) or (rollingHillsActive and rollingHillsActive())) then
                -- Natural sloped terrain outside: ground exists via 3D terrain mesh
            else
                return false
            end
        end
    end

    -- no other body mid-simulation right where this one lands
    for ox = -1, 1 do
        for oy = -1, 1 do
            local s2 = (ox == 0 and oy == 0) and sq or (cell and cell:getGridSquare(sqX + ox, sqY + oy, sqZ))
            local mos = s2 and s2:getMovingObjects()
            for i = 0, (mos and mos:size() or 0) - 1 do
                local mo = mos:get(i)
                if mo ~= zombie and instanceof(mo, "IsoZombie") and isRagdolling(mo) then
                    local ddx, ddy = mo:getX() - x, mo:getY() - y
                    if ddx * ddx + ddy * ddy < RAGDOLL_CROWD_DIST_SQ then return false end
                end
            end
        end
    end
    return true
end

-- Should this fall toward `side` be a ragdoll? The engine must be able to
-- (ragdollSafe) and the body must have room (ragdollHasRoom).
local function ragdollFits(zombie, side)
    if not ragdollSafe(zombie) then return false end
    if nearVehicle(zombie, VEHICLE_RAGDOLL_RADIUS) then return false end
    return ragdollHasRoom(zombie, fallDirection(zombie, side))
end

-- Can this zombie be put on the floor at all? The part of eligibility every fall
-- shares - trips add their own movement/cadence rules in canTrip().
-- ignoreRealLimbs: the hit-knockdown path, whose fall goes INTO Real Limbs' own handling
-- of that hit, so a body it is already simulating may still be floored by it.
-- Vaulting a fence or window, from the start of the climb to the end of the flop after it:
-- ClimbOverFenceState sets ClimbingFence on enter and clears it on exit; the state names
-- cover the window and wall climbs too.
local function inVault(zombie)
    if zombie.getVariableBoolean and zombie:getVariableBoolean("ClimbingFence") then return true end
    local s = zombie.getActionStateName and zombie:getActionStateName()
    return s ~= nil and string.find(string.lower(s), "climb", 1, true) ~= nil
end

local function canFall(zombie, ignoreRealLimbs)
    -- PZ Butter: modopt-24 3.9: the two cheap, common refusals first (isModNpc reads variables and ModData)
    if zombie:isDead() then return false end
    if zombie.isOnFloor and zombie:isOnFloor() then return false end
    if isModNpc(zombie) then return false end   -- Bandits / other human NPCs
    -- DEAD ZOMBIES ARE NOT TRIPPABLE. This gate was missing entirely, and a corpse
    -- being CARRIED or DRAGGED by a player moves with them - so isMoving() was true
    -- and the corpse satisfied every other check. The result: a trip fired on the
    -- body in your arms, which knocked it down, made it stand up, teleported it, and
    -- left the player's carry state invalid until they reconnected. (Steam reports
    -- from 3Cups and others, Aug 2026.)
    if zombie.isDeathDragDown and zombie:isDeathDragDown() then return false end
    if zombie:isCrawling() then return false end
    if zombie:shouldGetUpFromCrawl() then return false end
    if zombie:isKnockedDown() then return false end
    if zombie:isProne() then return false end
    if zombie:isFakeDead() then return false end
    -- Never re-act on a zombie that is already down or recovering. isProne()
    -- does NOT cover the ragdoll / fall-down / get-up states, and knockedDown
    -- briefly clears mid-recovery, so without these a zombie near the player
    -- gets knocked down again and again - it looks like it "ragdolls and stays
    -- there" (reported with the Wandering Zombies mod), or "floats back up and
    -- falls again" (Zombies Trippin's own known issue).
    if zombie.isGettingUp and zombie:isGettingUp() then return false end
    -- Mid-ragdoll: the physics simulation owns the body. Tripping it again is
    -- what strands a ragdoll. Also our main line of defence against other ragdoll
    -- mods (see the compatibility notes in the header) - whoever put this zombie
    -- into physics, we leave it alone until it has settled and stood up.
    if isRagdolling(zombie) then return false end
    -- Climbing a fence/window or held in a grapple: their own states own the body.
    if zombie.isClimbing and zombie:isClimbing() then return false end
    -- isClimbing() is only the sheet-rope flag: a fence or window vault never sets it. And
    -- ClimbOverFenceState rewrites knockedDown from its own animation every tick, so a fall
    -- there is erased and only the staggerBack survives - the zombie stumbles out of the vault
    -- on the player's side and attacks at once, skipping the vault's flop and get-up (Steam,
    -- Oct 2026). The whole vault, flop included, is the game's.
    if inVault(zombie) then return false end
    if zombie.isBeingGrappled and zombie:isBeingGrappled() then return false end
    -- Never touch the zombies dragging a player down. The drag-down is a paired death:
    -- the player plays EndDeath (hitReaction "EndDeath", deathDragDown) and
    -- IsoPlayer.updateDeathDragDown() keeps it going only while a living zombie that
    -- is NOT on the floor stands in the 3x3 around them. Flooring, staggering or
    -- ragdolling those zombies (an attacking zombie is exactly what we knock flat, and
    -- a packed horde is exactly where bumps fire) yanked that choreography out from
    -- under the player - "stun locked, stuttering frozen in place while getting
    -- pulled down".
    local tgt = zombie:getTarget()
    if tgt and instanceof(tgt, "IsoPlayer") then
        if tgt.isDeathDragDown and tgt:isDeathDragDown() then return false end
        if tgt.getHitReaction and tgt:getHitReaction() == "EndDeath" then return false end
    end
    -- Real Limbs has a body on it (reacting, falling, lying, getting up): its physics own
    -- the zombie, exactly like a ragdoll above.
    if not ignoreRealLimbs and realLimbsOn() and realLimbsHolds(zombie) then return false end
    -- Too close to a car: a body that lands against it can never get up (see
    -- VEHICLE_CLEAR_RADIUS). Last, because it is the one check that walks chunks.
    if nearVehicle(zombie, VEHICLE_CLEAR_RADIUS) then return false end
    return true
end

local function unlockIfAttacking(zombie)
    -- see knockFlatForward: only the attack state locks the state machine
    if zombie:isAttacking() and zombie.setStateMachineLocked then
        zombie:setStateMachineLocked(false)
    end
end

-- Knock the zombie down toward `side`, from whatever state it is in now. False: it
-- keeps its feet, because falling that way would carry it over a low fence (fenceAlong).
local function knockDownToward(zombie, side, ragdoll, wpnClass, isShot)
    local fx, fy = fallDirection(zombie, side)
    if fenceAlong(zombie, fx, fy, FENCE_FALL_CLEAR) then return false end
    unlockIfAttacking(zombie)
    syncProperRagdolls(zombie, side, wpnClass, isShot)
    local sideways = (side == SIDE_LEFT or side == SIDE_RIGHT)
    -- Sideways ragdolls are the stagger state's own _RAG nodes and need the physics
    -- flag OFF; anywhere else a sideways ragdoll is the generic falldown-ragdoll.
    local physic = ragdoll and not (sideways and inStagger(zombie))
    if zombie.setUsePhysicHitReaction then zombie:setUsePhysicHitReaction(physic) end

    local behind = (side == SIDE_BEHIND)
    if zombie.setHitFromBehind then zombie:setHitFromBehind(behind) end
    if zombie.setFallOnFront then zombie:setFallOnFront(behind) end

    zombie:knockDown(behind)
    -- knockDown wrote "BEHIND"/nil; the stagger nodes and the FRONT transitions need
    -- the real side
    if zombie.setPlayerAttackPosition then zombie:setPlayerAttackPosition(side) end
    aimRealLimbsPush(zombie, fallDirection(zombie, side))
    return true
end

-- Stage one of a staged ragdoll: a big stumble away from the push. usePhysicHitReaction
-- stays OFF here, or the stagger would take its own 2-condition to_staggerback-ragdoll
-- (a shove-stagger ragdoll with no side) before we get to choose.
local function beginStagger(zombie, side, wpnClass, isShot)
    unlockIfAttacking(zombie)
    syncProperRagdolls(zombie, side, wpnClass, isShot)
    if zombie.setUsePhysicHitReaction then zombie:setUsePhysicHitReaction(false) end
    if zombie.setHitFromBehind then zombie:setHitFromBehind(side == SIDE_BEHIND) end
    if zombie.setPlayerAttackPosition then zombie:setPlayerAttackPosition(side) end
    if zombie.setHitForce then zombie:setHitForce(1.0) end   -- > 0.4: the full stagger
    zombie:setStaggerBack(true)
end

-- Put the zombie on the floor toward `side`. A ragdoll that the graph can only reach
-- from a stumble is staged (see above); everything else falls now.
local function fall(zombie, side, ragdoll, wpnClass, isShot, isHit)
    -- toward a low fence: not even the stumble (knockDownToward would refuse its fall)
    local fx, fy = fallDirection(zombie, side)
    if fenceAlong(zombie, fx, fy, FENCE_FALL_CLEAR) then return end
    if ragdoll and side ~= SIDE_FRONT and zombie.setStaggerBack
            and not inStagger(zombie) and not inHitReaction(zombie) then
        beginStagger(zombie, side, wpnClass, isShot)
        markHot(zombie)   -- PZ Butter: TZ-2
        pendingFalls[zombie] = {
            stage = STAGE_STAGGER, side = side,
            lead = STAGGER_LEAD_TICKS, wait = STAGGER_TIMEOUT_TICKS,
            kind = wpnClass, isShot = isShot, isHit = isHit,
            t = getTimestampMs(), x = zombie:getX(), y = zombie:getY(),
        }
        return
    end
    knockDownToward(zombie, side, ragdoll, wpnClass, isShot)
end

-- Advance a pending fall. Returns true while this zombie is still mid-sequence, so the
-- trip rolls skip it this tick.
local function stepPending(zombie, p)
    local dx, dy = zombie:getX() - p.x, zombie:getY() - p.y
    if getTimestampMs() - p.t > PENDING_MAX_MS
            or dx * dx + dy * dy > PENDING_MAX_DRIFT_SQ then
        pendingFalls[zombie] = nil          -- stale, or a pooled instance reused
        return false
    end

    if p.stage == STAGE_HIT then
        -- let the hit's own reaction play before the fall
        p.wait = p.wait - 1
        if p.wait > 0 then return true end
        pendingFalls[zombie] = nil
        if not canFall(zombie) then return false end
        local ragdoll = SB.ragdollChance > 0 and ragdollFits(zombie, p.side)
                        and (SB.ragdollChance >= 100 or ZombRand(100) < SB.ragdollChance)
        fall(zombie, p.side, ragdoll, p.kind, p.isShot, true)
        -- PZ Butter: TZ-1 - stamp instead of ModData
        tzStamp(tzCd, zombie, TICK_MAX + ZombRand(TICK_MIN, TICK_MAX + 1))
        return true
    end

    -- STAGE_STAGGER: stumbling; fall once it has had a moment to lean into it
    if inStagger(zombie) then
        p.lead = p.lead - 1
        if p.lead > 0 then return true end
    else
        p.wait = p.wait - 1
        if p.wait > 0 then return true end
    end
    pendingFalls[zombie] = nil
    if not canFall(zombie) then return false end   -- something else floored it meanwhile

    if inStagger(zombie) then
        -- Re-checked here: the ragdoll budget may have filled, it may have walked
        -- off-screen, and the stumble has moved it - maybe up against a wall.
        local fell = knockDownToward(zombie, p.side, ragdollFits(zombie, p.side), p.kind, p.isShot)
        if fell and p.crawl then makeCrawler(zombie) end   -- deferred from trip(), see there
        return true
    elseif p.isHit then
        -- Combat hit: stumble never took (zombie recovered or animation was not interrupted).
        -- Purge the fall immediately - NEVER force a delayed fallback knockdown
        -- on an actively walking zombie, which causes the "ghost shove" bug.
        return false
    else
        -- Environmental trip (running trip / corpse / stairs / pileup):
        -- Even if the stumble node wasn't entered, complete the forward trip via
        -- plain animated fall.
        local fell = knockDownToward(zombie, p.side, false, p.kind, p.isShot)
        if fell and p.crawl then makeCrawler(zombie) end
        return true
    end
end

local function prunePending()
    local now = getTimestampMs()
    for z, p in pairs(pendingFalls) do
        if now - p.t > PENDING_MAX_MS then pendingFalls[z] = nil end
    end
    for z, t in pairs(rlKnockOnHit) do
        if now - t > PENDING_MAX_MS then
            rlKnockOnHit[z] = nil
            if z.setAlwaysKnockedDown then pcall(z.setAlwaysKnockedDown, z, false) end
        end
    end
end

local function trip(zombie, speedType, overObstacle, glancing)
    -- defence in depth: canTrip already rejects mod NPCs, but guard the trip
    -- itself too so any future trip trigger can't bypass it
    if isModNpc(zombie) then return end
    -- defence in depth: canTrip rejects corpses, but guard the trip itself too so no
    -- future trigger can ever act on a body being carried or dragged
    if zombie:isDead() then return end

    local effect = SB.effect

    -- A lunging or attacking zombie (close, sped-up, arms out) won't yield to the
    -- soft bump-type animation; only the forceful knockDown reliably interrupts
    -- it. So those always get knocked flat (still forward). The pretty sprint
    -- tumble is kept only for clean, normal-distance chase trips.
    local forceful = (effect == EFFECT_KNOCKDOWN) or zombie:isAttacking() or isLungeRange(zombie)

    -- Tripping OVER something (downed zombie / corpse) is a full fall by nature,
    -- and a real knockDown can't be blended away by the engine's own bump
    -- reaction to that same obstacle - the soft bump anim could, which read as
    -- "falls forward, snaps backward, falls forward again in one motion"
    -- (Steam report, Jul 2026). Stumble effect stays a light stagger.
    if overObstacle and effect ~= EFFECT_STUMBLE then forceful = true end

    -- Every trip pitches it forward except the glancing bump and the Stumble effect's
    -- stagger, which keep their feet. Not into a low fence it would end up over
    -- (fenceAlong): no trip at all, nothing written, and no cooldown, so it can trip
    -- once clear.
    if not glancing and (forceful or effect ~= EFFECT_STUMBLE) then
        local fx, fy = fallDirection(zombie, SIDE_BEHIND)
        if fenceAlong(zombie, fx, fy, FENCE_FALL_CLEAR) then return end
    end

    faceForward(zombie)

    -- Glancing contact - shoulders clipping while running the same way at the same
    -- speed. There is no real impact to fall from, so it never becomes a full flop
    -- whatever the Trip Effect is set to: break stride and carry on. No crawler
    -- roll and no noise either, because nothing actually hit the ground.
    if glancing then
        zombie:setBumpType(ZombRand(2) == 0 and "left" or "right")
        -- PZ Butter: TZ-1 - stamp instead of ModData
        tzStamp(tzCd, zombie, TICK_MAX + ZombRand(TICK_MIN, TICK_MAX + 1))
        return
    end

    -- Ragdoll roll, decided first because a ragdoll is a full physics fall and so
    -- replaces whatever the effect would otherwise have been. Skipped for Stumble,
    -- which is deliberately NOT a fall, and skipped whenever the engine can't
    -- ragdoll anyway (multiplayer, ragdolls disabled, ragdoll budget full,
    -- NO_RAGDOLL clothing).
    -- Ragdolls are NOT gated on speed. At 100% every eligible trip ragdolls, full
    -- stop. "Eligible" is ragdollFits(): the engine can ragdoll it (ragdollSafe needs
    -- a visible target, so any zombie that can see you qualifies) and the body has
    -- room to go over forward without starting inside a wall or another ragdoll.
    local ragdoll = effect ~= EFFECT_STUMBLE
                and SB.ragdollChance > 0
                and ragdollFits(zombie, SIDE_BEHIND)
                and (SB.ragdollChance >= 100 or ZombRand(100) < SB.ragdollChance)

    -- Set the flag to exactly what THIS trip wants, both ways. Writing false
    -- matters: the flag is sticky (nothing in the engine clears it, and other
    -- ragdoll mods leave it set), so without this a zombie that ragdolled once
    -- would ragdoll on every later trip and the percentage would creep to 100%.
    -- Clearing it here is safe for those mods because canTrip() already refuses
    -- any zombie that is knocked down, staggering, mid hit-reaction or ragdolling,
    -- which is the entire window they act in - we only ever write it at the
    -- instant we are the one causing the fall.
    if zombie.setUsePhysicHitReaction then
        zombie:setUsePhysicHitReaction(ragdoll)
    end

    syncProperRagdolls(zombie, SIDE_BEHIND, "", false)

    if ragdoll then
        -- Full physics ragdoll, falling FORWARD: a short stumble, then
        -- Zombie_PushedFwdOver_FromBehind hands the body to physics already
        -- pitching over its own feet. See "directional falls" for the route.
        --
        -- This replaces going straight into falldown, whose forward ragdoll clip is
        -- Zombie_HitDeath_HeadLBehind - a HEADSHOT death. RagdollController seeds
        -- the physics with the animation's per-bone velocity at hand-off
        -- (floats[i] = -velocityPos.x * 1.5f), and speedMod plays that clip faster
        -- for a sprinter, so sprinters "jumped and fell over". The old workaround
        -- gave sprinters the backward Zombie_Death collapse instead, which fixed the
        -- jump but made a tripping runner land on its back. If the stumble can't
        -- start, the fall is the plain forward animation instead (stepPending).
        fall(zombie, SIDE_BEHIND, true)
    elseif forceful then
        -- combat stance / lunge / knockdown effect: only a full hit reaction
        -- breaks them out of the attack state and drops them
        knockFlatForward(zombie)
    elseif effect == EFFECT_STUMBLE then
        -- Lightest: a brief stagger forward, no fall.
        --
        -- "stagger" is a PLAYER-only bumpType. AnimSets/zombie/bumped/ defines
        -- only left / right / trippingFromSprint, so setting "stagger" on a
        -- zombie drops it into BumpedState with no matching animNode at all.
        -- left/right are the shoulder-stagger anims, and because faceForward()
        -- above set frombehind they resolve to the *FromBehind variants
        -- (Zombie_ShotChestLBehind/RBehind) - a forward-leaning stagger, which
        -- is exactly what a trip should look like.
        zombie:setBumpType(ZombRand(2) == 0 and "left" or "right")
    elseif speedType == SPRINTER and (engineCanRagdoll(zombie) or realLimbsOn()) then
        -- Ragdoll-capable sprinter that did NOT win the ragdoll roll. Still must
        -- not go through the bumped state: sprinterTripping_RAG is selected on
        -- canRagdoll ALONE (it does not check usePhysicHitReaction), so bumped
        -- would strand this zombie even with ragdolls switched off. Plain
        -- knockdown instead - it always gets back up.
        -- Real Limbs leaves the bumped state to the game's clip, so with it on the
        -- sprinter takes the knockdown too and tumbles in its physics body.
        knockFlatForward(zombie)
    elseif speedType == SPRINTER then
        -- Sprinters tumble forward at speed (reliable only at chase distance).
        -- This is character-for-character what vanilla's own sprint trip does
        -- (IsoZombie.updateZombieTripping): set the bumpType and NOTHING else.
        -- Safe here: the branch above already took every ragdoll-capable zombie.
        zombie:setBumpType("trippingFromSprint")
    else
        -- following shambler at distance: a plain forward knockdown is enough
        zombie:knockDown(true)
        aimRealLimbsForward(zombie)
    end

    -- If a sprinter trips hard at speed, leave a minor asphalt impact mark (subtle visual feedback)
    if speedType == SPRINTER and not glancing then
        local sq = zombie.getSquare and (zombie:getSquare() or (zombie.getCurrentSquare and zombie:getCurrentSquare()))
        if sq and sq.addBlood then
            pcall(function() sq:addBlood(1, false) end)
        end
    end

    -- a nasty tumble can break an ankle - turn the zombie into a crawler. A staged
    -- fall is still upright and stumbling here, and a crawler can't fall (canFall),
    -- so making it one now cancelled the fall and it dropped straight from the
    -- stumble into a crawl. It breaks the ankle when it actually goes down instead.
    if SB.crawlerChance > 0 and ZombRand(100) < SB.crawlerChance then
        local p = pendingFalls[zombie]
        if p then p.crawl = true else makeCrawler(zombie) end
    end

    -- the crash draws nearby zombies (real sandbox noise, like a thump)
    if SB.noise > 0 then
        local sq = zombie:getSquare()
        if sq then
            pcall(function()
                getWorldSoundManager():addSound(zombie, sq:getX(), sq:getY(), sq:getZ(), SB.noise, SB.noise)
            end)
        end
    end

    -- Fresh, EXTENDED cooldown that outlasts the fall + get-up. The normal
    -- window keeps counting down while the zombie is on the floor, so it could
    -- stand and instantly re-trip over the same body - chaining a crowd into
    -- the endless dogpile loop players reported. One extra full window on top
    -- roughly covers the time spent down.
    -- PZ Butter: TZ-1 - stamp instead of ModData
    tzStamp(tzCd, zombie, TICK_MAX + ZombRand(TICK_MIN, TICK_MAX + 1))
end

--=============================================================================
-- eligibility
--=============================================================================
-- ignoreBumpType: for the player-shove path only. The engine sets the zombie's
-- bumpType inside the very collision we are reacting to (IsoMovingObject.separate
-- assigns it just before it fires OnCharacterCollide), so the usual
-- "already mid-bump, don't stack" gate would reject every single player bump.
local function canTrip(zombie, ignoreBumpType)
    if not canFall(zombie) then return false end
    -- already mid-stumble or waiting out a hit: that fall is coming
    if pendingFalls[zombie] then return false end
    if SB.requireChasing then
        if not zombie:getTarget() then return false end
        if not zombie:isTargetVisible() then return false end
    end
    -- Reacting to the player's shove/hit RIGHT NOW: let the engine's reaction
    -- finish first. A trip fired mid-reaction blends the backward push with our
    -- forward fall (the reported "pushed backwards, then trip animation
    -- forwards, all in one motion"), and the locked reaction state can swallow
    -- the knockDown - leaving a zombie that LOOKS down but is really still
    -- standing, free to bite. (Steam reports, Jul 2026.)
    if zombie.isStaggerBack and zombie:isStaggerBack() then return false end
    if zombie.getHitReaction then
        local hr = zombie:getHitReaction()
        if hr and hr ~= "" then return false end
    end
    if StaggerBackState and StaggerBackState.instance and zombie.getCurrentState
            and zombie:getCurrentState() == StaggerBackState.instance() then
        return false
    end
    -- already mid-bump/stagger/trip: don't stack another (this is the same
    -- empty-bumpType gate the engine's own sprint-trip uses)
    if zombie.getBumpType and not ignoreBumpType then
        local bt = zombie:getBumpType()
        if bt and bt ~= "" then return false end
    end

    -- the close-range lunge / "arms out, ready to fight" counts as attacking.
    -- With the option off, restore the original "never trip while fighting".
    local fighting = zombie:isAttacking() or isLungeRange(zombie)
    if not SB.tripWhileFighting and fighting then return false end

    -- must be engaged: walking toward the target, OR (if allowed) lunging at it -
    -- a lunging zombie is stationary / not "moving", so requiring isMoving()
    -- alone is what stopped lungers ever tripping. An idle zombie still doesn't.
    if not (zombie:isMoving() or (SB.tripWhileFighting and fighting)) then return false end

    return true
end

-- A wall, closed door or window, or a low fence between two adjacent squares.
local function edgeBetween(a, b)
    return hoppableBetween(a, b) or (a.isBlockedTo ~= nil and a:isBlockedTo(b))
end

-- The square the zombie is walking INTO, from its actual travel direction. You trip
-- as you reach an obstacle, not once you are standing in it, so every underfoot
-- check tests this as well as the current square. No closures here - these run on a
-- short cadence for every zombie.
local function aheadSquare(zombie, sq)
    local vx, vy = velocityOf(zombie)
    local dx = (vx > 0.0005 and 1) or (vx < -0.0005 and -1) or 0
    local dy = (vy > 0.0005 and 1) or (vy < -0.0005 and -1) or 0
    if dx == 0 and dy == 0 then return nil end
    local cell = sq:getCell()
    if not cell then return nil end
    local ahead = cell:getGridSquare(sq:getX() + dx, sq:getY() + dy, sq:getZ())
    if not ahead then return nil end
    -- Only a square it can step into is underfoot, not one beyond a wall or a low fence.
    -- Fence fighting leaves corpses and zombies flopped from the vault on the player's
    -- side, and the zombies queued behind the fence tripped over them through it (Steam,
    -- Oct 2026). A diagonal step needs one clear way round the corner.
    if dx ~= 0 and dy ~= 0 then
        local viaX = cell:getGridSquare(sq:getX() + dx, sq:getY(), sq:getZ())
        local viaY = cell:getGridSquare(sq:getX(), sq:getY() + dy, sq:getZ())
        local clearX = viaX and not edgeBetween(sq, viaX) and not edgeBetween(viaX, ahead)
        local clearY = viaY and not edgeBetween(sq, viaY) and not edgeBetween(viaY, ahead)
        if not (clearX or clearY) then return nil end
    elseif edgeBetween(sq, ahead) then
        return nil
    end
    return ahead
end

local function squareHasCorpse(sq)
    if not sq or not sq.getDeadBodys then return false end
    local bodies = sq:getDeadBodys()
    return bodies ~= nil and bodies:size() > 0
end

-- is there a dead body on the square the zombie is walking through or into?
local function corpsesUnderfoot(zombie)
    local sq = zombie:getCurrentSquare()
    if not sq then return false end
    if squareHasCorpse(sq) then return true end
    local ahead = aheadSquare(zombie, sq)
    return ahead ~= nil and squareHasCorpse(ahead)
end

-- Is this zombie a body on the floor - something to trip over?
--
-- isKnockedDown() alone is NOT enough, and testing only that is why pile-ups
-- barely fired. Both ZombieOnGroundState and ZombieGetUpState.enter() call
-- setKnockedDown(FALSE) while setting setOnFloor(true), so a zombie lying there or
-- pushing itself up - which is the great majority of the time it spends down -
-- reports isKnockedDown() == false. isOnFloor() is the flag that actually stays
-- true for the whole time it is on the ground.
local function isDownedBody(z)
    -- Pile-ups are about LIVING zombies that are down or ragdolling. Actual dead
    -- bodies are the separate "Trip Over Corpses" feature, and a dead zombie can
    -- still sit in a square's moving-object list for a while before it becomes a
    -- corpse, so without this the two features would double up on the same target.
    if z:isDead() then return false end
    if z.isOnFloor and z:isOnFloor() then return true end
    if z:isKnockedDown() then return true end
    if z:isProne() then return true end
    if z.isGettingUp and z:isGettingUp() then return true end
    if isRagdolling(z) then return true end
    return false
end

-- Is there a zombie sprawled on the ground in this zombie's path? A floored zombie
-- is the thing the others trip over, which is what makes a downed crowd dogpile.
-- Collisions don't fire against a prone body, so we scan squares directly (only on
-- the throttled roll, so it's cheap).
--
-- Checks the zombie's own square AND the one it is walking into - a body is a tile
-- wide and you trip as you reach it, not once you are standing in it. Own-square-
-- only was the other half of why pile-ups rarely landed.
local function squareHasDownedZombie(sq, self)
    if not sq then return false end
    local mos = sq:getMovingObjects()
    for i = 0, (mos and mos:size() or 0) - 1 do
        local mo = mos:get(i)
        if mo ~= self and instanceof(mo, "IsoZombie") and isDownedBody(mo) then
            return true
        end
    end
    return false
end

local function downedZombieUnderfoot(zombie)
    local sq = zombie:getCurrentSquare()
    if not sq then return false end
    if squareHasDownedZombie(sq, zombie) then return true end
    local ahead = aheadSquare(zombie, sq)
    return ahead ~= nil and squareHasDownedZombie(ahead, zombie)
end

--=============================================================================
-- stuck under a vehicle (see VEHICLE_CLEAR_RADIUS)
--=============================================================================
-- The vehicle this zombie is lying against: the nearest one occupying a square around it.
local function nearestVehicle(zombie)
    local sq = zombie:getCurrentSquare()
    if not sq or not sq.getVehicleContainer then return nil end
    local cell = sq:getCell()
    if not cell then return nil end
    local x, y = zombie:getX(), zombie:getY()
    local sqX, sqY, sqZ = sq:getX(), sq:getY(), sq:getZ()
    local best, bestD
    for ox = -2, 2 do
        for oy = -2, 2 do
            local s2 = cell:getGridSquare(sqX + ox, sqY + oy, sqZ)
            local v = s2 and s2:getVehicleContainer()
            if v then
                local dx, dy = v:getX() - x, v:getY() - y
                local d = dx * dx + dy * dy
                if not bestD or d < bestD then best, bestD = v, d end
            end
        end
    end
    return best
end

-- A living, non-crawling zombie lying on the floor, that nothing else owns right now.
local function downedAndIdle(zombie)
    if zombie:isDead() or not zombie:isOnFloor() then return false end
    if zombie:isCrawling() or zombie:isFakeDead() then return false end
    if isRagdolling(zombie) then return false end
    if realLimbsOn() and realLimbsHolds(zombie) then return false end   -- its body, its physics
    if zombie.isBeingGrappled and zombie:isBeingGrappled() then return false end
    if zombie.isReanimatedForGrappleOnly and zombie:isReanimatedForGrappleOnly() then return false end
    return true
end

local function stationary(vehicle)
    if not vehicle.getCurrentSpeedKmHour then return true end
    return math.abs(vehicle:getCurrentSpeedKmHour()) < 1
end

-- One step out from under `vehicle`, directly away from its centre. Moves through
-- nextX/nextY like everything else that moves a body (see the warning at the top), and
-- vets a tile crossing the same way ragdollHasRoom does. False = can't go that way.
local function stepAwayFrom(zombie, vehicle)
    local x, y = zombie:getX(), zombie:getY()
    local dx, dy = x - vehicle:getX(), y - vehicle:getY()
    local len = math.sqrt(dx * dx + dy * dy)
    if len < 0.00001 then return false end
    dx, dy = dx / len * UNSTICK_STEP, dy / len * UNSTICK_STEP

    local sq = zombie:getCurrentSquare()
    if not sq then return false end
    local tx, ty = math.floor(x + dx), math.floor(y + dy)
    local sqX, sqY, sqZ = sq:getX(), sq:getY(), sq:getZ()
    if tx ~= sqX or ty ~= sqY then
        local stepX = (tx > sqX and 1) or (tx < sqX and -1) or 0
        local stepY = (ty > sqY and 1) or (ty < sqY and -1) or 0
        if stepX ~= 0 and sq.testCollideAdjacent and sq:testCollideAdjacent(zombie, stepX, 0, 0) then return false end
        if stepY ~= 0 and sq.testCollideAdjacent and sq:testCollideAdjacent(zombie, 0, stepY, 0) then return false end
        local cell = sq:getCell()
        local tSq = cell and cell:getGridSquare(tx, ty, sqZ)
        if not tSq or (tSq.isSolid and tSq:isSolid()) or (tSq.isSolidTrans and tSq:isSolidTrans()) then return false end
        if tSq.hasFloor and not tSq:hasFloor() then
            if (tSq.isOutside and tSq:isOutside()) or ((SB and SB.rollingHillsActive) or (rollingHillsActive and rollingHillsActive())) then
                -- Natural sloped terrain outside: ground exists via 3D terrain mesh
            else
                return false
            end
        end
        if squareHasStairs(tSq) then return false end
    end
    zombie:setNextX(zombie:getNextX() + dx)
    zombie:setNextY(zombie:getNextY() + dy)
    return true
end

-- Runs every tick for every zombie, so it bails on one cheap check for anyone standing.
local function unstickFromVehicle(zombie, md, z)
    -- PZ Butter: TZ-1 - tzUnstickActive[z] is true while an easing is running, so
    -- onZombieUpdate keeps calling this every tick for that one zombie (the easing is
    -- per-tick motion); everyone else is checked on the scan cadence only
    if not zombie.isUnderVehicle or not zombie:isOnFloor() then
        if md.tzUnder ~= nil or md.tzUnstick ~= nil then
            md.tzUnder, md.tzUnstick, md.tzUnderCheck = nil, nil, nil
        end
        if z then tzUnstickActive[z] = nil end
        return
    end

    local t = md.tzUnstick
    if t then                                            -- easing it out
        local v = (t < UNSTICK_MAX_TICKS and downedAndIdle(zombie) and zombie:isUnderVehicle())
                  and nearestVehicle(zombie)
        if v and stationary(v) and stepAwayFrom(zombie, v) then
            md.tzUnstick = t + 1
            if z then tzUnstickActive[z] = true; markHot(z) end   -- PZ Butter: TZ-2
        else
            md.tzUnstick, md.tzUnder = nil, nil          -- free, blocked or gave up
            if z then tzUnstickActive[z] = nil end
        end
        return
    end
    if z then tzUnstickActive[z] = nil end

    local n = (md.tzUnderCheck or 0) - 1
    if n > 0 then md.tzUnderCheck = n; return end
    md.tzUnderCheck = UNSTICK_CHECK_TICKS / SCAN_TICKS   -- PZ Butter: asked on scans only, not on every update
    if downedAndIdle(zombie) and zombie:isUnderVehicle() then
        local v = nearestVehicle(zombie)
        if v and stationary(v) then
            md.tzUnder = (md.tzUnder or 0) + 1
            if md.tzUnder >= UNSTICK_AFTER_CHECKS then md.tzUnstick = 0 end
            return
        end
    end
    md.tzUnder = nil
end

--=============================================================================
-- events (fired on the authority)
--=============================================================================
local function onZombieUpdate(zombie)
    if not SB then loadSandbox() end

    -- the alwaysKnockedDown a Real Limbs hit knockdown set has done its job by now
    if rlKnockOnHit[zombie] then
        rlKnockOnHit[zombie] = nil
        if zombie.setAlwaysKnockedDown then zombie:setAlwaysKnockedDown(false) end
    end

    if not SB.enabled or SB.compatibilityOnly then return end
    local own = (tzOwn[zombie] or 0) + (tzHot[zombie] and 1 or tzStep)   -- PZ Butter: TZ-1 - this zombie's updates so far
    tzOwn[zombie] = own

    -- THREE separate counters, all ticked here because this is the only handler
    -- that runs every frame. Keeping them separate matters:
    --
    --   tzCooldown - post-trip refractory window. Set ONLY by trip(). Blocks BOTH
    --                trip paths so a zombie can't re-trip while it is still down.
    --   tzNextRoll - cadence for the random / corpse / pile-up roll below.
    --   tzNextBump - cadence for the bump roll in onCharacterCollide.
    --
    -- They used to be one shared counter, and that silently killed bump trips
    -- entirely: this handler re-armed the counter to TICK_MIN..TICK_MAX every time
    -- the window elapsed, so it was >= 1 on every tick forever, and
    -- onCharacterCollide's "cooldown still running?" check therefore ALWAYS bailed.
    -- Bump trips could not fire at any chance value, including 100%. (Steam report,
    -- Aug 2026: "set it to 100% and they wouldn't trip or stagger or nothing".)
    -- PZ Butter: TZ-1 - no getModData and no counter writes on the per-tick path; the cooldown
    -- reads as a remaining count from the parallel table, and the bump cadence needs no work here
    -- PZ Butter: TZ-2 - nothing pending any more: back to the stride
    if tzHot[zombie] and not (pendingFalls[zombie] or rlKnockOnHit[zombie] or tzUnstickActive[zombie]) then
        tzHot[zombie] = nil
        pzbZombieHot(zombie, false)
    end
    -- PZ Butter: TZ-1 - while an unstick is in progress it keeps running every tick as today (the
    -- easing is per-tick motion); otherwise the check rides the scan cadence below
    if tzUnstickActive[zombie] then
        unstickFromVehicle(zombie, zombie:getModData(), zombie)
    end

    -- a staged fall or a hit knockdown in progress owns this zombie until it lands
    local pend = pendingFalls[zombie]
    if pend and stepPending(zombie, pend) then return end

    -- TZ-2 far gate: rlKnockOnHit cleanup, unstick easing and staged falls already
    -- ran above; beyond every player, skip the whole roll/scan simulation (D-046:
    -- less tripping is acceptable)
    -- PZ Butter: TZ-4 - the cadence gates are plain stamp reads: when neither the scan nor the roll is due
    -- the rest of this handler does nothing, so the far check (2 Java calls) only runs when one is
    local scanDue, rollDue = tzScan[zombie], tzRoll[zombie]
    local scanNow = scanDue == nil or own >= scanDue
    if not scanNow and rollDue ~= nil and own < rollDue then return end
    if tzFar(zombie) then return end

    local cdDue = tzCd[zombie]
    local cd = (cdDue ~= nil) and math.max(0, cdDue - own) or 0

    -- Cheap gate: a zombie is mid-cadence ~99% of ticks, so for almost every call
    -- we do a few integer decrements and bail. The pricier eligibility checks
    -- (canTrip) and square scans only run when the roll window elapses.
    -- SPATIAL TRIGGERS, on their own short cadence. These need to be tested while
    -- the zombie is actually over the obstacle, which is far too brief a window for
    -- the slow random-roll cadence below to catch. Cheapest gates first, and
    -- canTrip() only runs once an obstacle is genuinely underfoot.
    -- PZ Butter: TZ-1 - the scan cadence is a stamp; the ModData read the scans need happens
    -- here, once per SCAN_TICKS, instead of every tick
    if scanNow then
        tzScan[zombie] = own + SCAN_TICKS
        local md = zombie:getModData()

        -- the forward carry is gone; drop its state from older saves and pooled zombies
        if md.tzDive ~= nil then md.tzDive, md.tzDiveX, md.tzDiveY = nil, nil, nil end
        -- PZ Butter: TZ-1 - the four counters now live in the stamp tables; drop them from saves too
        if md.tzCooldown ~= nil or md.tzNextBump ~= nil or md.tzNextScan ~= nil or md.tzNextRoll ~= nil then
            md.tzCooldown, md.tzNextBump, md.tzNextScan, md.tzNextRoll = nil, nil, nil, nil
        end

        unstickFromVehicle(zombie, md, zombie)

        -- Stairs (absorbed from Zombies Trippin'): one roll per flight, a few scans
        -- onto it. tzStairs is nil off the stairs, counts scans down on them, and
        -- sits at 0 once this flight has had its roll.
        -- When Proper Ragdolls is active, stairs trips still run!
        if SB.stairs > 0 and not SB.absorbedActive then
            if squareHasStairs(zombie:getCurrentSquare()) then
                local st = md.tzStairs
                if st == nil then
                    md.tzStairs = ZombRand(STAIR_SCANS_MIN, STAIR_SCANS_MAX + 1)
                elseif st > 0 then
                    md.tzStairs = st - 1
                    if st == 1 and cd <= 0 and canTrip(zombie)
                            and ZombRand(100) < SB.stairs then
                        -- overObstacle: always a real fall, never the soft bump anim
                        trip(zombie, speedBucket(zombie), true)
                        return
                    end
                end
            else
                md.tzStairs = nil
            end
        end


        if cd <= 0 and (SB.pileUp > 0 or SB.corpse > 0) then
            local overBody   = SB.pileUp > 0 and downedZombieUnderfoot(zombie)
            local overCorpse = (not overBody) and SB.corpse > 0 and corpsesUnderfoot(zombie)

            if overBody or overCorpse then
                -- edge-triggered: one roll per encounter, not one per check
                if not md.tzOverObstacle and canTrip(zombie) then
                    md.tzOverObstacle = true
                    local chance = overBody and SB.pileUp or SB.corpse
                    if ZombRand(100) < chance then
                        trip(zombie, speedBucket(zombie), true)
                        return
                    end
                end
            else
                md.tzOverObstacle = nil    -- clear of it: armed for the next body
            end
        end
    end

    -- PZ Butter: TZ-1 - the roll cadence is a stamp; no write while it runs
    if rollDue ~= nil and own < rollDue then return end

    -- window elapsed: set the next one now (so an ineligible zombie backs off and
    -- doesn't re-run the checks every tick), then test eligibility once
    tzRoll[zombie] = own + ZombRand(TICK_MIN, TICK_MAX + 1)
    if cd > 0 then return end            -- still recovering from its last trip
    if not canTrip(zombie) then return end

    -- Only the plain random stumble is left here; pile-ups and corpse trips are
    -- handled by the spatial scan above, on a cadence fast enough to actually catch
    -- the moment a zombie is over a body.
    local speedType = speedBucket(zombie)
    local randomChance = SB.random[speedType]
    if randomChance > 0 and ZombRand(100) < randomChance then
        trip(zombie, speedType)
    end
end

-- A PLAYER running headfirst into a zombie. The engine's own reaction to this is a
-- mutual stagger: it sets the zombie's bumpType and briefly stuns both. This turns
-- that into a real body-check, at a flat chance for every zombie speed type, scaled
-- by whether you were sprinting or merely jogging (see PLAYER_CHARGE_* above).
--
-- Two things make this path different from the zombie-on-zombie one:
--   * The engine has ALREADY set the zombie's bumpType by the time we are called,
--     so canTrip has to be told to ignore that gate (see canTrip).
--   * That same bumpType has the zombie entering the bumped state, which is a dead
--     end for falls - no ragdoll transitions at all, and to_falldown needs bDead.
--     So we clear it first, which replaces the engine's soft mutual stagger with
--     our fall. That is the whole point: you shoulder-charged it, it goes down.
local function onPlayerBump(player, zombie)
    -- Must actually be charging, and how hard sets the chance. OnCharacterCollide
    -- fires on ANY overlap, including standing still against a zombie, so without
    -- this every crowd would collapse around a stationary player. Walking into one
    -- does nothing at all - that is a nudge, not a body-check.
    local chance
    if player.isSprinting and player:isSprinting() then
        chance = PLAYER_CHARGE_SPRINT
    elseif player.isRunning and player:isRunning() then
        chance = PLAYER_CHARGE_RUN
    else
        return
    end

    if SB.strengthScaling ~= false and player.getPerkLevel then
        local perk = (Perks and Perks.Strength) or "Strength"
        local str = tonumber(player:getPerkLevel(perk)) or 5
        chance = chance + (str - 5) * 2.0
    end

    -- PZ Butter: TZ-1 - stamp reads instead of ModData
    if tzWaits(tzCd, zombie) or tzWaits(tzBump, zombie) then return end

    if not canTrip(zombie, true) then return end

    tzStamp(tzBump, zombie, ZombRand(TICK_MIN, TICK_MAX + 1))
    if ZombRand(100) >= chance then return end

    if zombie.setBumpType then zombie:setBumpType("") end
    trip(zombie, speedBucket(zombie), false, false)
end

local tzWhy -- exit path of the last collide event (dev counters below)
local function onCharacterCollide(collider, collidedWith)
    if not SB then loadSandbox() end
    if not SB.enabled or SB.compatibilityOnly then tzWhy = "off" return end


    -- PZ Butter: TZ-3 - stamp keys are zombies only, so a live stamp on the collider means every branch below
    -- would return: skip the instanceof/getX/getY crossings for the common crowd-contact event
    -- PZ Butter: TZ-1 - stamp reads instead of ModData
    local cdDue, bumpDue, own = tzCd[collider], tzBump[collider], tzOwn[collider] or 0
    if cdDue ~= nil and own < cdDue then tzWhy = "cooldown" return end   -- still recovering from a trip
    if bumpDue ~= nil and own < bumpDue then tzWhy = "waiting" return end   -- rolled too recently
    local noDue = tzNo[collider]
    if noDue ~= nil and tick < noDue then tzWhy = "refused" return end

    -- PZ Butter: TZ-3 - zombie-vs-zombie is the common pair, test it first (2 crossings instead of 4)
    if instanceof(collider, "IsoZombie") then
        if not instanceof(collidedWith, "IsoZombie") then tzWhy = "other" return end
    else
        -- player shoulder-charging a zombie
        if instanceof(collider, "IsoPlayer") and instanceof(collidedWith, "IsoZombie") then
            tzWhy = "player" return onPlayerBump(collider, collidedWith)
        end
        tzWhy = "other"
        return
    end

    -- TZ-2 far gate: collision rolls between zombies beyond every player are
    -- skipped (D-046); the player shoulder-charge above stays ungated - the player
    -- is by definition right there
    if tzFar(collider) then tzWhy = "far" return end

    -- Two overlapping zombies raise this every frame, so the bump roll needs its own
    -- cadence counter (tzNextBump) - without one, a zombie in a crowd would roll dozens
    -- of times a second and any non-zero chance would become a certainty. tzCooldown
    -- is the shared post-trip refractory window (both stamps are checked above).

    local speedType = speedBucket(collider)

    -- this fires when two zombies bump while upright. Tripping over a zombie
    -- that is already on the floor is handled by the pile-up scan in
    -- onZombieUpdate instead, because the engine doesn't raise a collision
    -- against a prone body.
    local chance = SB.collision[speedType]
    if chance <= 0 then tzWhy = "nochance" return end

    -- PZ Butter: TZ-6 - a refusal leaves no cadence stamp in the original, so a crowd re-ran canTrip (some 20 engine
    -- crossings, ~74 us) on every collision event: 96 % of this handler's time in a horde. Ask again after half a second.
    -- ponytail: a zombie becoming eligible can roll up to 0.5 s late, and a shorter brush refused at first gets no roll.
    if not canTrip(collider) then
        tzWhy = "cantrip"
        tzNo[collider] = tick + refuseTicks
        tzQuiet(collider, refuseTicks)
        return
    end

    -- Scale the configured chance by how hard the bump actually landed, so a horde
    -- all running the same way doesn't constantly faceplant off shoulder contact.
    -- The chance you set is the chance for a REAL collision; glancing contact keeps
    -- only a small fraction of it, and stays a stagger if it does fire.
    local mult, glancing = bumpImpact(collider, collidedWith, speedType)

    -- PZ Butter: TZ-1 - stamp write instead of ModData
    tzStamp(tzBump, collider, ZombRand(TICK_MIN, TICK_MAX + 1))
    tzWhy = "rolled"
    if ZombRand(100) < chance * mult then
        tzWhy = "tripped"
        trip(collider, speedType, false, glancing)
    end
end

-- PZ Butter: TZ-collide dev counters. With Zomboid/Lua/PZButter_tzpaths.on present, the handler is timed and every
-- 5000 events one line gives, per exit path, calls/total ms. getTimestampMs is whole ms: sums are unbiased.
local tzCollide = onCharacterCollide
do
    local ok, f = pcall(getFileReader, "PZButter_tzpaths.on", false)
    if ok and f then
        pcall(function() f:close() end)
        local n, cnt, ms = 0, {}, {}
        tzCollide = function(collider, collidedWith)
            tzWhy = "?"
            local t = getTimestampMs()
            onCharacterCollide(collider, collidedWith)
            local k = tzWhy
            cnt[k] = (cnt[k] or 0) + 1
            ms[k] = (ms[k] or 0) + (getTimestampMs() - t)
            n = n + 1
            if n % 5000 == 0 then
                local line = "[PZButter_TrippingZombies] tzpaths"
                for why, c in pairs(cnt) do line = line .. " " .. why .. " " .. c .. "/" .. ms[why] .. "ms" end
                print(line)
                cnt, ms = {}, {}
            end
        end
    end
end

--=============================================================================
-- hit knockdowns (absorbed from Zombies Trippin')
--=============================================================================
-- A shove or melee hit (one chance) or a firearm hit (another) can put the zombie
-- down. The roll happens on the hit; the fall waits hitDelay ticks so the hit's own
-- reaction plays first, then goes the way the blow came from (see fall()). A shove
-- arrives as a bare-hands HandWeapon, never nil, so a nil weapon is not a hit we know.
local function hitKind(weapon)
    return weaponClass(weapon)
end

local function queueHit(zombie, ax, ay, kind, attacker, weapon)
    if not SB then loadSandbox() end
    if not SB.enabled or SB.compatibilityOnly or SB.absorbedActive then return end

    local chance
    if attacker or weapon then
        chance = calculateHitKnockdownChance(attacker, weapon, kind)
    else
        local isShot = (kind == "shotgun" or kind == "firearm")
        chance = isShot and SB.firearmFall or SB.hitFall
    end

    if chance <= 0 then return end
    if pendingFalls[zombie] then return end
    -- vanilla may still floor it from this same hit; canFall() runs again on landing
    if not canFall(zombie) then return end
    if ZombRand(100) >= chance then return end
    -- The side is fixed NOW, against the zombie's facing as the blow lands. Working it
    -- out after the delay read whatever way the zombie had turned meanwhile, so a fall
    -- could go the wrong way.
    local isShot = (kind == "shotgun" or kind == "firearm")
    local side = sideFrom(zombie, ax, ay)


    markHot(zombie)   -- PZ Butter: TZ-2
    pendingFalls[zombie] = {
        stage = STAGE_HIT, wait = SB.hitDelay, side = side,
        kind = kind, isShot = isShot, isHit = true,
        t = getTimestampMs(), x = zombie:getX(), y = zombie:getY(),
    }
end

-- The hit knockdown with Real Limbs on. Same roll as queueHit, but made NOW, inside the
-- hit: setAlwaysKnockedDown(true) is what IsoZombie.hitConsequences turns into knockedDown
-- for this hit, and Real Limbs reads that when the hit ends and floors its body the way
-- the blow actually landed (part, direction, weapon). Nothing to stage and no delay - the
-- delayed fall would hit a body Real Limbs is already simulating.
local function realLimbsHitFall(zombie, kind, attacker, weapon)
    if not SB then loadSandbox() end
    if not SB.enabled or SB.compatibilityOnly or SB.absorbedActive then return end
    if not zombie.setAlwaysKnockedDown then return end
    local chance = calculateHitKnockdownChance(attacker, weapon, kind)
    if chance <= 0 then return end
    if not canFall(zombie, true) then return end
    -- Real Limbs throws the body along the hit, away from the attacker: not over a low fence
    if attacker then
        local ax, ay = zombie:getX() - attacker:getX(), zombie:getY() - attacker:getY()
        local len = math.sqrt(ax * ax + ay * ay)
        if len > 0.001 and fenceAlong(zombie, ax / len, ay / len, FENCE_FALL_CLEAR) then return end
    end
    if ZombRand(100) >= chance then return end
    -- already set by the game or another mod: it knocks down anyway, and it is not ours to clear
    if zombie.isAlwaysKnockedDown and zombie:isAlwaysKnockedDown() then return end
    zombie:setAlwaysKnockedDown(true)
    markHot(zombie)   -- PZ Butter: TZ-2
    rlKnockOnHit[zombie] = getTimestampMs()
end

-- Single-player only. In MP the hit is resolved on the attacker's client and this
-- event never fires here for it - the client reports it (TrippingZombiesClient.lua)
-- and onClientCommand picks it up. Skipping it on any MP process also means a hit can
-- never be counted twice.
local function onHitZombie(zombie, attacker, bodyPart, weapon)
    if isClient() or isServer() then return end
    if not zombie or not attacker then return end

    local wClass = weaponClass(weapon, attacker, zombie)

    -- Check stealth ambush execution first
    if tryStealthExecution(attacker, zombie, weapon, wClass) then
        return
    end

    if realLimbsOn() then
        realLimbsHitFall(zombie, wClass, attacker, weapon)
        return
    end

    queueHit(zombie, attacker:getX(), attacker:getY(), wClass, attacker, weapon)
end

local function onZombieDead(zombie)
    if not zombie then return end
    -- PZ Butter: TZ-1 - release the cadence stamps with the body
    tzOwn[zombie] = nil
    tzNo[zombie], tzCd[zombie], tzBump[zombie], tzScan[zombie], tzRoll[zombie], tzUnstickActive[zombie]
        = nil, nil, nil, nil, nil, nil
    if tzHot[zombie] then tzHot[zombie] = nil; pzbZombieHot(zombie, false) end   -- PZ Butter: TZ-2
    local killer = (zombie.getAttackedBy and zombie:getAttackedBy()) or nil
    local wpn = killer and killer.getPrimaryHandItem and killer:getPrimaryHandItem()
    local wClass = weaponClass(wpn, killer, zombie)
    local kind = (wClass == "shotgun" or wClass == "firearm") and "shotgun" or "melee"
    handleRagdollDeath(zombie, killer, kind)
end

-- The reported zombie by online ID, searched around where the client saw it.
local function findZombie(id, x, y, z)
    local cell = getCell()
    if not cell then return nil end
    for dx = -2, 2 do
        for dy = -2, 2 do
            local sq = cell:getGridSquare(x + dx, y + dy, z)
            local mos = sq and sq:getMovingObjects()
            for i = 0, (mos and mos:size() or 0) - 1 do
                local mo = mos:get(i)
                if instanceof(mo, "IsoZombie") and mo:getOnlineID() == id then
                    return mo
                end
            end
        end
    end
    return nil
end

local function onClientCommand(module, command, player, args)
    if module ~= "TrippingZombies" or command ~= "hit" then return end
    if not player or type(args) ~= "table" then return end
    local id, x, y, z = tonumber(args.id), tonumber(args.x), tonumber(args.y), tonumber(args.z)
    if not (id and x and y and z) then return end
    local kind = args.kind
    if kind ~= "shotgun" and kind ~= "firearm" and kind ~= "heavy" and kind ~= "melee"
       and kind ~= "longblunt" and kind ~= "smallblunt" and kind ~= "sharp" and kind ~= "knife" and kind ~= "shove" then
        kind = (args.kind == "firearm") and "firearm" or "melee"
    end

    local zombie = findZombie(id, math.floor(x), math.floor(y), math.floor(z))
    if not zombie then return end
    local dx, dy = zombie:getX() - player:getX(), zombie:getY() - player:getY()
    local maxDistSq = HIT_REPORT_RANGE_SQ
    if (SB and SB.trueBallisticsActive) or (trueBallisticsActive and trueBallisticsActive()) then
        maxDistSq = 260 * 260 -- accommodate VTB sniper & DMR ballistic flight ranges up to 250m
    end
    if dx * dx + dy * dy > maxDistSq then return end

    local wpn = player.getPrimaryHandItem and player:getPrimaryHandItem()
    if tryStealthExecution(player, zombie, wpn, kind) then
        return
    end

    queueHit(zombie, player:getX(), player:getY(), kind, player, wpn)
end

--=============================================================================
-- wiring
--=============================================================================
Events.OnGameStart.Add(loadSandbox)
Events.EveryHours.Add(loadSandbox)        -- pick up live sandbox edits
Events.EveryOneMinute.Add(prunePending)
Events.OnZombieUpdate.Add(onZombieUpdate)
Events.OnCharacterCollide.Add(tzCollide)
Events.OnHitZombie.Add(onHitZombie)
Events.OnZombieDead.Add(onZombieDead)
Events.OnClientCommand.Add(onClientCommand)

TrippingZombies = TrippingZombies or {}
TrippingZombies.calculateHitKnockdownChance = calculateHitKnockdownChance
TrippingZombies.applyRagdollLimbStabilization = applyRagdollLimbStabilization
TrippingZombies.loadSandbox = loadSandbox
TrippingZombies.getSandbox = function() return SB end
