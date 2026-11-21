package zvffix;

import java.util.ArrayList;
import java.util.IdentityHashMap;

import se.krka.kahlua.integration.annotations.LuaMethod;

import zombie.characters.BaseCharacterSoundEmitter;
import zombie.characters.CharacterStat;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.Moodles.Moodles;
import zombie.characters.Stats;
import zombie.ai.states.ClimbOverFenceState;
import zombie.ai.states.ClimbThroughWindowState;
import zombie.core.Core;
import zombie.core.textures.ColorInfo;
import zombie.GameTime;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoDirections;
import zombie.iso.LosUtil;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.Vector2;
import zombie.iso.weather.ClimateManager;
import zombie.scripting.objects.CharacterTrait;
import zombie.scripting.objects.MoodleType;
import zombie.vehicles.BaseVehicle;

/**
 * The per-zombie decision, a statement port of ZombieVisibilityFix_init.lua lines 259-270
 * (OnPlayerUpdate), 356-372 (calculateLookDir), 415-510 (calculateCone caller), 593-656
 * (OnTick), 663-702 (onObjectAddedOrRemoved), 927-955 (checkCloseToStairs), 972-1026 (iSeeYou),
 * 1084-1288 (OnZombieUpdate), 1309-1357 (RenderOpaqueObjectsInWorld) and 1360-1371 (_cleancache).
 * The stagger timer itself stays in Lua; Lua passes the stagger value in and gets the new one back.
 */
public final class Vis {
    private Vis() {}

    // ---- self-repair (Design 7): after the third Throwable everything stops and Lua restores ----
    private static int fails = 0;
    private static boolean broken = false;

    private static void fail(Throwable t) {
        fails++;
        if (fails <= 3) {
            System.err.println("[PZButter_ZombieVisibilityFix] error " + fails + " of 3");
            t.printStackTrace();
        }
        if (fails >= 3) broken = true;
    }

    // ---- options (zvfOptions) ----
    private static boolean affectJumpscares, subtilePrecision, stairOVision, zombieDetection, hardMode;
    private static double targetAlphaSubtile, targetAlphaStairs, maxDistSq;   // maxDistSq 0 = no limit

    // ---- per-frame player state (null = the Lua's nil; reset by zvfPlayer) ----
    private static IsoPlayer player;
    private static IsoGridSquare plySqr;
    private static Double plyX, plyY, plyZUp, plyViewDist, plyDetectDist, plyLookX, plyLookY, plyCone, plyNumVisZoms;

    // not reset by zvfPlayer (line 269): ply_z and the remembered stair square
    private static double plyZ = Double.NEGATIVE_INFINITY;   // line 246: -math.huge
    private static double plyZWentDown = 0;                  // line 957
    private static IsoGridSquare plyStairSqr;
    private static IsoObjectType plyStair;
    private static Integer plyStairMinX, plyStairMinY, plyStairMaxX, plyStairMaxY;
    private static Integer plyStair2MinX, plyStair2MinY, plyStair2MaxX, plyStair2MaxY;

    // ---- time ----
    private static double tick = 0, time = 0, delta = 0.01;   // line 241
    private static double chunkClearCooldown = 0;               // line 578
    private static GameTime gameTime;                            // singleton_GameTime

    // ---- the stair fade list (lines 580-581): count 0 = the Lua's nil ----
    private static final ArrayList<IsoZombie> STAIR_ZOMS = new ArrayList<>();
    private static int stairCount = 0;
    private static Double stairTime = null;                      // stairZombiesTime
    private static final IdentityHashMap<IsoZombie, Double> FADE = new IdentityHashMap<>();

    // ---- singletons and helpers ----
    private static final Tiles TILES = new Tiles();
    private static IsoCell cell;                                // singleton_IsoCell
    private static final Vector2 OUT = new Vector2();           // outLookVec, line 354
    private static final ColorInfo DUMMY = new ColorInfo(1, 1, 1, 1);   // line 1307

    private static IsoCell cell() {
        if (cell == null) cell = IsoCell.getInstance();
        return cell;
    }

    /** Line 1019-1020 / 1170-1171: the count-indexed write (not an append; a timeout leaves the list dirty). */
    private static void stairAdd(IsoZombie zom) {
        stairCount++;
        if (STAIR_ZOMS.size() >= stairCount) STAIR_ZOMS.set(stairCount - 1, zom);
        else STAIR_ZOMS.add(zom);
    }

    /** The Lua's stair kind numbers: 0..5 = TN, MN, BN, TW, MW, BW. */
    private static int stairKind(IsoObjectType t) {
        if (t == IsoObjectType.stairsTN) return 0;
        if (t == IsoObjectType.stairsMN) return 1;
        if (t == IsoObjectType.stairsBN) return 2;
        if (t == IsoObjectType.stairsTW) return 3;
        if (t == IsoObjectType.stairsMW) return 4;
        return 5; // stairsBW
    }

    // ==================== entry points ====================

    @LuaMethod(name = "zvfOptions", global = true)
    public static void zvfOptions(boolean jumpscares, boolean subtile, boolean stairs, double alpha,
                                  double alphaStairs, double aMaxDistSq, boolean aZombieDetection,
                                  boolean aHardMode) {
        try {
            affectJumpscares = jumpscares;
            subtilePrecision = subtile;
            stairOVision = stairs;
            targetAlphaSubtile = alpha;
            targetAlphaStairs = alphaStairs;
            maxDistSq = aMaxDistSq;
            zombieDetection = aZombieDetection;
            hardMode = aHardMode;
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** Lines 259-270: remember player 0, forget the chunk map, unset the per-frame values. */
    @LuaMethod(name = "zvfPlayer", global = true)
    public static void zvfPlayer(Object aPlayer) {
        try {
            if (aPlayer != player) {
                if (((IsoPlayer) aPlayer).getIndex() != 0) return;
                player = (IsoPlayer) aPlayer;
                Tiles.clearChunkMap();
            }
            plyX = null; plyY = null; plyZUp = null; plyViewDist = null; plyDetectDist = null;
            plyLookX = null; plyLookY = null; plyCone = null; plySqr = null; plyNumVisZoms = null;
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** Lines 593-656. Returns the current time, or -1 once broken (Lua then restores the original). */
    @LuaMethod(name = "zvfTick", global = true)
    public static double zvfTick(double ticks, boolean chunksLoaded) {
        if (broken) return -1;
        try {
            tick = ticks;

            if (gameTime == null) gameTime = GameTime.getInstance();

            delta = gameTime.getRealworldSecondsSinceLastUpdate();

            time += delta;

            if (stairTime != null && time > stairTime + 0.6) {
                stairCount = 0;
                stairTime = null;
                // the lists are intentionally not wiped (lines 606-607)
            }

            if (!chunksLoaded) return time;

            if (time < chunkClearCooldown) return time;

            if (TILES.count() == 0 || !TILES.hasAdds()) return time;

            chunkClearCooldown = time + 3;

            TILES.noteTrim();

            TILES.trim(Tiles.chunkMap());

            return time;
        } catch (Throwable t) {
            fail(t);
            return broken ? -1 : time;
        }
    }

    /** Lines 1084-1288. Returns 0, or the new stagger value (-1, -2, -3, or stag unchanged). */
    @LuaMethod(name = "zvfZombie", global = true)
    public static double zvfZombie(Object zomObj, double stag) {
        try {
            IsoZombie zom = (IsoZombie) zomObj;

            if (!zom.isOnScreen()) return 0;   // line 1084

            if (plyZUp == null) plyZUp = plyZ + 1;   // line 1090

            double zomZ = zom.getZi();   // line 1094

            boolean upstairs = stairOVision && plyZUp == zomZ;   // line 1096

            if (upstairs) {
                if (plySqr == null) {
                    plySqr = player.getCurrentSquare();
                    if (plySqr == null) return 0;   // erm what the fauci
                }

                if (plySqr != plyStairSqr) {
                    plyStairSqr = plySqr;
                    plyStair = plySqr.getStairs();
                    plyStairMinX = null;

                    if (plyStair == IsoObjectType.MAX) {
                        plyStair = null;
                        return 0;   // not stairs
                    }
                } else if (plyStair == null) {
                    return 0;
                }
            } else if (plyZ != zomZ) {
                return 0;   // ignore if not on the same level
            } else if (stag == 0) {
                return 0;
            }

            IsoGridSquare zomSqr = zom.getCurrentSquare();   // line 1125

            if (zomSqr == null) return 0;

            if (!upstairs && zomSqr.isCouldSee(0)) {   // line 1131: already visible
                if (!stairOVision) return 0;

                if (plySqr == null) {
                    plySqr = player.getCurrentSquare();
                    if (plySqr == null) return 0;
                }

                if (plySqr != plyStairSqr) {
                    plyStairSqr = plySqr;
                    plyStair = plySqr.getStairs();
                    plyStairMinX = null;

                    if (plyStair == IsoObjectType.MAX) {
                        plyStair = null;
                        return 0;   // not stairs
                    }
                }

                if (plyStair == null) return 0;

                IsoObjectType stair = zomSqr.getStairs();   // line 1159

                if (stair == IsoObjectType.MAX
                    || (stair != IsoObjectType.stairsTN && stair != IsoObjectType.stairsTW)) {
                    return 0;
                }

                stairTime = time;   // line 1167

                if (!FADE.containsKey(zom)) {
                    stairAdd(zom);
                }

                FADE.put(zom, time);   // line 1174

                return -1;   // line 1165: don't fade this in
            }

            double zomX = zom.getX();   // line 1179
            double zomY = zom.getY();

            if (plyX == null) {
                plyX = (double) player.getX();
                plyY = (double) player.getY();
            }

            double dirX = zomX - plyX, dirY = zomY - plyY;
            double distSq = dirX * dirX + dirY * dirY;

            if (plyViewDist == null) {
                if (gameTime == null) gameTime = GameTime.getInstance();

                double vd = gameTime.getViewDist();
                vd = vd * vd;

                if (maxDistSq != 0 && vd > maxDistSq) vd = maxDistSq;

                plyViewDist = vd;
            }

            if (distSq > plyViewDist) return 0;   // line 1202

            if (plyDetectDist == null) {
                double dr = player.getDetectionRange();
                plyDetectDist = dr * dr;
            }

            if (distSq > plyDetectDist) {   // line 1211: outside of "hearing" radius
                if (plyLookX == null) lookDir();

                if (plyCone == null) {
                    double cone = (180 - coneValue()) * (1.0 / 180);
                    plyCone = cone * (cone < 0 ? -cone : cone);   // abs(ply_cone)
                }

                double dot = dirX * plyLookX + dirY * plyLookY;

                if (dot * (dot < 0 ? -dot : dot) < plyCone * distSq) return 0;   // not within player fov
            }

            double z = plyZ;   // line 1228

            if (upstairs) {
                if (!checkCloseToStairs(zom, zomX, zomY, zomSqr)) return 0;

                z = plyZUp;
            }

            if (stag < -1 && Num.luaMod(tick, 4) != 0) {   // line 1238
                iSeeYou(zom, zomSqr, distSq, upstairs, null, stag == -3);
                return stag;   // line 1241: staggerZombies[zom] = stag
            }

            if (LosUtil.TestResults.Blocked == LosUtil.lineClear(cell(), (int) (double) plyX, (int) (double) plyY, (int) z,
                (int) zomX, (int) zomY, (int) z, false)) {   // line 1263
                if (!subtilePrecision) return 0;

                if (hardMode) {
                    if (Rays.hardMode(plyX, plyY, zomX, zomY, (int) z, dirX, dirY, distSq, TILES)) return 0;
                } else if (!Double.isNaN(Rays.subtile(plyX, plyY, zomX, zomY, (int) z, TILES))) {
                    return 0;
                }

                iSeeYou(zom, zomSqr, distSq, upstairs, stag == -1, true);
                return -3;   // line 1281
            }

            iSeeYou(zom, zomSqr, distSq, upstairs, stag == -1, false);
            return -2;   // line 1286
        } catch (Throwable t) {
            fail(t);
            return 0;
        }
    }

    @LuaMethod(name = "zvfZombieCreate", global = true)
    public static void zvfZombieCreate(Object zomObj) {
        try {
            if (zomObj instanceof IsoZombie zom) FADE.remove(zom);   // stairZombiesFade[zom] = nil
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** Lines 1309-1357 for player 0. Returns ply_zWentDown. */
    @LuaMethod(name = "zvfRender", global = true)
    public static double zvfRender(double z) {
        try {
            if (plyZ != z && plyZ > z) {
                plyZWentDown = time + 0.2;   // don't fade stair zoms if player just went downstairs
            }

            plyZ = z;

            if (stairCount == 0) return plyZWentDown;

            for (int i = stairCount - 1; i >= 0; i--) {
                IsoZombie zom = STAIR_ZOMS.get(i);

                if (zom != null) {
                    double t = time - FADE.get(zom);

                    if (t < 0.5) {
                        if (zom.getZi() > z) {
                            double alpha;

                            if (t < 0) {
                                alpha = targetAlphaStairs * ((t + 0.25) * (1 / 0.25));
                            } else if (t < 0.1) {
                                alpha = targetAlphaStairs;
                            } else {
                                alpha = targetAlphaStairs * (1 - (t - 0.1) * (1 / 0.4));
                            }

                            zom.setAlpha((float) alpha);
                            zom.render(0f, 0f, 0f, DUMMY, false, false, null);
                        }
                    } else {
                        IsoZombie last = STAIR_ZOMS.get(stairCount - 1);
                        STAIR_ZOMS.set(i, last);
                        STAIR_ZOMS.remove(stairCount - 1);
                        stairCount = stairCount != 1 ? stairCount - 1 : 0;
                        FADE.remove(zom);
                    }
                }
            }

            return plyZWentDown;
        } catch (Throwable t) {
            fail(t);
            return plyZWentDown;
        }
    }

    /** Lines 550-569. */
    @LuaMethod(name = "zvfDoors", global = true)
    public static void zvfDoors() {
        try {
            TILES.doorsChanged();
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** Lines 663-702. */
    @LuaMethod(name = "zvfObject", global = true)
    public static void zvfObject(Object obj) {
        try {
            if (obj == null) return;

            plyStairSqr = null;

            IsoObject o = (IsoObject) obj;
            TILES.objectChanged(o.getSquare());
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** Lines 1360-1371, Java side. Resets nothing about broken. */
    @LuaMethod(name = "zvfClean", global = true)
    public static void zvfClean() {
        try {
            TILES.clear();
            stairCount = 0;
            stairTime = null;
            STAIR_ZOMS.clear();
            FADE.clear();
        } catch (Throwable t) {
            fail(t);
        }
    }

    // ==================== helpers ====================

    /** Lines 356-372. */
    private static void lookDir() {
        player.getLookVector(OUT);

        BaseVehicle veh = player.getVehicle();

        if (veh != null   // look direction is flipped while reversing a car
            && !player.isAiming()
            && !player.isLookingWhileInVehicle()
            && veh.isDriver(player)
            && veh.getCurrentSpeedKmHour() < -1) {
            plyLookX = -(double) OUT.getX();
            plyLookY = -(double) OUT.getY();
            return;
        }

        plyLookX = (double) OUT.getX();
        plyLookY = (double) OUT.getY();
    }

    /** Lines 379-391 (getLuma) and 415-510's reads: the cone caller. */
    private static double coneValue() {
        BaseVehicle veh = player.getVehicle();

        Stats stats = player.getStats();
        Moodles moods = player.getMoodles();

        double luma = 0;

        if (plySqr == null) {
            plySqr = player.getCurrentSquare();
        }

        if (plySqr != null) {
            double lumaCur = lumaOf(plySqr);
            double lumaAdj = lumaOf(plySqr.getAdjacentSquare(player.getDir()));

            luma = lumaCur > lumaAdj ? lumaCur : lumaAdj;
        }

        return Cone.cone(veh != null,
            stats.get(CharacterStat.FATIGUE),
            stats.isAtMaximum(CharacterStat.FATIGUE),
            moods.getMoodleLevel(MoodleType.DRUNK),
            stats.get(CharacterStat.INTOXICATION),
            moods.getMoodleLevel(MoodleType.PANIC),
            luma,
            player.isInARoom(),
            ClimateManager.getInstance().getDayLightStrength(),
            player.hasTrait(CharacterTrait.EAGLE_EYED),
            player.hasTrait(CharacterTrait.NIGHT_VISION),
            veh != null && veh.getHeadlightsOn() && veh.getHeadlightCanEmmitLight(),
            player.getWornItemsVisionMultiplier());
    }

    private static double lumaOf(IsoGridSquare sqr) {
        if (sqr == null) return 0;

        ColorInfo ci = sqr.getLightInfo(0);

        if (ci == null) return 0;

        return Cone.luma(ci.getR(), ci.getG(), ci.getB());
    }

    /** Lines 927-955. */
    private static boolean checkCloseToStairs(IsoZombie zom, double zomX, double zomY, IsoGridSquare zomSqr) {
        if (plyStairMinX == null) {
            final int kind = stairKind(plyStair);
            final IsoObjectType stair = plyStair;
            int[] out8 = new int[8];
            Rays.stairBounds(kind, (int) Math.floor(plyX), (int) Math.floor(plyY), (x, y) -> {
                IsoGridSquare adj = Tiles.chunkMap().getGridSquare(x, y, (int) plyZ);
                return adj != null && adj.getStairs() == stair;
            }, out8);
            plyStairMinX = out8[0]; plyStairMinY = out8[1]; plyStairMaxX = out8[2]; plyStairMaxY = out8[3];
            plyStair2MinX = out8[4]; plyStair2MinY = out8[5]; plyStair2MaxX = out8[6]; plyStair2MaxY = out8[7];
        }

        if (zomX >= plyStairMinX && zomX < plyStairMaxX
            && zomY >= plyStairMinY && zomY < plyStairMaxY) {
            return true;   // at stair landing
        }

        if (zom.isCurrentState(ClimbOverFenceState.instance())) {
            Object ex = zom.get(ClimbOverFenceState.END_X);
            if (ex == null) return false;
            double endX = ((Number) ex).doubleValue();
            Object ey = zom.get(ClimbOverFenceState.END_Y);
            double endY = ey == null ? Double.NaN : ((Number) ey).doubleValue();

            return endX >= plyStair2MinX && endX < plyStair2MaxX
                && endY >= plyStair2MinY && endY < plyStair2MaxY;
        }

        if (zom.isCurrentState(ClimbThroughWindowState.instance())) {
            double endX = zomSqr.getX(), endY = zomSqr.getY();

            return endX >= plyStair2MinX && endX < plyStair2MaxX
                && endY >= plyStair2MinY && endY < plyStair2MaxY;
        }

        return false;
    }

    /** Lines 972-1026. */
    private static void iSeeYou(IsoZombie zom, IsoGridSquare zomSqr, double distSq, boolean upstairs,
                               Boolean stairtop, boolean subtile) {
        if (zombieDetection
            && Num.luaMod(tick, (subtile ? 0.5 : 0.1) / delta) < 1
            && !(zom.getTarget() != null
                || (upstairs && zomSqr.isCouldSee(0))
                || zom.couldSeeHeadSquare(player))) {
            player.TestZombieSpotPlayer(zom);
        }

        if (affectJumpscares && distSq < (7 * 7)) {
            Stats stats = player.getStats();

            if (stats != null) {
                plyNumVisZoms = (plyNumVisZoms != null ? plyNumVisZoms : stats.getNumVisibleZombies()) + 1;

                player.setTicksSinceSeenZombie(0);
                stats.setNumVisibleZombies((int) (double) plyNumVisZoms);

                if (plyNumVisZoms == 1
                    && distSq < (subtile ? (2 * 2) : (3 * 3))
                    && player.getTimeSinceLastStab() > 600
                    && player.isAlive()) {
                    BaseCharacterSoundEmitter emit = player.getEmitter();
                    emit.setVolume(
                        emit.playSoundImpl("ZombieSurprisedPlayer", null),
                        (float) (Core.getInstance().getOptionJumpScareVolume() * 0.1));
                }

                player.setTimeSinceLastStab(0);
            }
        }

        if (upstairs) {
            stairTime = time;

            Double fade = FADE.get(zom);

            if (fade != null) {
                if (time > fade) {
                    FADE.put(zom, time);
                }
            } else {
                stairAdd(zom);
                boolean top = Boolean.TRUE.equals(stairtop) || time < plyZWentDown;
                FADE.put(zom, top ? time : time + 0.25);
            }
        }

        zom.setTargetAlpha(subtile ? (float) targetAlphaSubtile : 1f);
    }
}
