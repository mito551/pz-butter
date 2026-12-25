package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.HashMap;
import zombie.FliesSound;
import zombie.SandboxOptions;
import zombie.characters.IsoPlayer;
import zombie.iso.CorpseCount;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkLevel;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.areas.IsoBuilding;
import zombie.scripting.objects.CharacterTrait;

/**
 * corpseFliesCap hot-path companion rewrites on CorpseCount and FliesSound$ChunkLevelData:
 * - CorpseCount.getCorpseCount: replaces the 25x25 = 625 IsoCell.getGridSquare calls (when zombieHealthImpact is on) with
 *   chunk-direct level array iteration (<= 16 chunk lookups, skipping chunks outside [minLevel, maxLevel] in O(1)) and hoists
 *   IsoCell + maxCorpseCount.
 * - FliesSound$ChunkLevelData.calcSoundPos: fetches chunk.squares[levelIdx] once instead of 64 chunk.getGridSquare calls.
 * - FliesSound$ChunkLevelData.update: skips CorpseCount.getCorpseCount entirely when the player has CharacterTrait.DEAF.
 */
public final class CorpseFliesFast {
    private CorpseFliesFast() {}

    static final String CORPSE_COUNT = "zombie/iso/CorpseCount";
    static final String FLIES_LEVEL = "zombie/FliesSound$ChunkLevelData";

    /** Loaded by the first call in the game, never by a rewrite: a game class loaded while a class is being patched misses its own patches. */
    private static final class H {
        static final VarHandle VH_SQUARES = Game.field(IsoChunk.class, "squares", IsoGridSquare[][].class);
        static final VarHandle VH_TEMP_SQ = Game.staticField(FliesSound.class, "tempSquares", IsoGridSquare[].class);
        static final VarHandle VH_LVL_CC = Game.field(IsoChunkLevel.class, "corpseCount", CorpseCount.ChunkLevelData.class);
    }

    public static int getCorpseCount(int cx, int cy, int cz, IsoBuilding building) {
        IsoCell cell = IsoWorld.instance.currentCell;
        if (cell == null) return 0;
        int max = CorpseCount.maxCorpseCount;
        int count = 0;

        // 3x3 chunk corpse count (exact stock order: dy = -1..1, dx = -1..1)
        for (int dy = -1; dy <= 1; dy++) {
            int wy = (cy + dy) << 3;
            for (int dx = -1; dx <= 1; dx++) {
                IsoChunk ch = cell.getChunkForGridSquare((cx + dx) << 3, wy, 0);
                if (ch == null || ch.corpseCount == null || cz < ch.minLevel || cz > ch.maxLevel) continue;
                IsoChunkLevel lvl = ch.getLevelData(cz);
                if (lvl == null) continue;
                CorpseCount.ChunkLevelData ld = (CorpseCount.ChunkLevelData) H.VH_LVL_CC.get(lvl);
                if (ld == null) continue;
                if (building == null) {
                    count += ld.corpseCount;
                } else {
                    HashMap<IsoBuilding, Integer> map = ld.buildingCorpseCount;
                    if (map != null) {
                        Integer v = map.get(building);
                        if (v != null) count += v;
                    }
                }
                if (count >= max) return count;
            }
        }

        // 25x25 live-zombie scan when zombieHealthImpact is enabled: iterate by chunk instead of 625 cell.getGridSquare calls
        if (SandboxOptions.instance.zombieHealthImpact.getValue()) {
            count = scanZombies25x25(cell, cx << 3, cy << 3, cz, building, count, max);
        }
        return count;
    }

    /** Chunk-direct 25x25 scan over [wx-12..wx+12] x [wy-12..wy+12]; package-private for direct benchmarking and testing. */
    static int scanZombies25x25(IsoCell cell, int wx, int wy, int cz, IsoBuilding building, int count, int max) {
        int xMin = wx - 12, xMax = wx + 12;
        int yMin = wy - 12, yMax = wy + 12;
        int cMinX = xMin >> 3, cMaxX = xMax >> 3;
        int cMinY = yMin >> 3, cMaxY = yMax >> 3;
        for (int ccy = cMinY; ccy <= cMaxY; ccy++) {
            int baseY = ccy << 3;
            int ly0 = yMin > baseY ? yMin - baseY : 0;
            int ly1 = yMax < baseY + 7 ? yMax - baseY : 7;
            for (int ccx = cMinX; ccx <= cMaxX; ccx++) {
                int baseX = ccx << 3;
                IsoChunk ch = cell.getChunkForGridSquare(baseX, baseY, 0);
                if (ch == null || !ch.loaded || cz < ch.minLevel || cz > ch.maxLevel) continue;
                int lidx = ch.squaresIndexOfLevel(cz);
                IsoGridSquare[][] all = (IsoGridSquare[][]) H.VH_SQUARES.get(ch);
                if (all == null || lidx < 0 || lidx >= all.length) continue;
                IsoGridSquare[] levelSqs = all[lidx];
                if (levelSqs == null) continue;
                int lx0 = xMin > baseX ? xMin - baseX : 0;
                int lx1 = xMax < baseX + 7 ? xMax - baseX : 7;
                for (int ly = ly0; ly <= ly1; ly++) {
                    int row = ly << 3;
                    for (int lx = lx0; lx <= lx1; lx++) {
                        IsoGridSquare sq = levelSqs[row + lx];
                        if (sq != null && building == sq.getBuilding()) {
                            count += sq.getZombieCount();
                            if (count >= max) return count;
                        }
                    }
                }
            }
        }
        return count;
    }

    /** Direct chunk-level array scan over a 5x5 grid of chunks (benchmark/test seam matching stock's chunk lookup). */
    static int scanZombies25x25Chunks(IsoChunk[] chunks, int gridW, int wx, int wy, int cz, IsoBuilding building, int count, int max) {
        int xMin = wx - 12, xMax = wx + 12;
        int yMin = wy - 12, yMax = wy + 12;
        int cMinX = xMin >> 3, cMaxX = xMax >> 3;
        int cMinY = yMin >> 3, cMaxY = yMax >> 3;
        for (int ccy = cMinY; ccy <= cMaxY; ccy++) {
            int baseY = ccy << 3;
            int ly0 = yMin > baseY ? yMin - baseY : 0;
            int ly1 = yMax < baseY + 7 ? yMax - baseY : 7;
            int cRow = ccy * gridW;
            for (int ccx = cMinX; ccx <= cMaxX; ccx++) {
                IsoChunk ch = chunks[cRow + ccx];
                if (ch == null || cz < ch.minLevel || cz > ch.maxLevel) continue;
                int lidx = ch.squaresIndexOfLevel(cz);
                IsoGridSquare[][] all = (IsoGridSquare[][]) H.VH_SQUARES.get(ch);
                if (all == null || lidx < 0 || lidx >= all.length) continue;
                IsoGridSquare[] levelSqs = all[lidx];
                if (levelSqs == null) continue;
                int baseX = ccx << 3;
                int lx0 = xMin > baseX ? xMin - baseX : 0;
                int lx1 = xMax < baseX + 7 ? xMax - baseX : 7;
                for (int ly = ly0; ly <= ly1; ly++) {
                    int row = ly << 3;
                    for (int lx = lx0; lx <= lx1; lx++) {
                        IsoGridSquare sq = levelSqs[row + lx];
                        if (sq != null && building == sq.getBuilding()) {
                            count += sq.getZombieCount();
                            if (count >= max) return count;
                        }
                    }
                }
            }
        }
        return count;
    }

    /** Fast FliesSound$ChunkLevelData.calcSoundPos: single level-array lookup instead of 64 chunk.getGridSquare calls. */
    public static IsoGridSquare calcSoundPos(int wx, int wy, int wz, IsoBuilding building) {
        IsoCell cell = IsoWorld.instance.currentCell;
        if (cell == null) return null;
        IsoChunk ch = cell.getChunkForGridSquare(wx << 3, wy << 3, wz);
        if (ch == null || wz < ch.minLevel || wz > ch.maxLevel) return null;
        int lidx = ch.squaresIndexOfLevel(wz);
        IsoGridSquare[][] all = (IsoGridSquare[][]) H.VH_SQUARES.get(ch);
        if (all == null || lidx < 0 || lidx >= all.length) return null;
        IsoGridSquare[] levelSqs = all[lidx];
        if (levelSqs == null) return null;
        IsoGridSquare[] temp = (IsoGridSquare[]) H.VH_TEMP_SQ.get();
        int count = 0;
        for (int i = 0; i < 64; i++) {
            IsoGridSquare sq = levelSqs[i];
            if (sq != null && !sq.getStaticMovingObjects().isEmpty() && sq.getBuilding() == building) {
                temp[count++] = sq;
            }
        }
        return count > 0 ? temp[count >>> 1] : null;
    }

    /** Deaf-first helper for FliesSound$ChunkLevelData.update: returns 0 without scanning chunks when the player is deaf. */
    public static int corpseCountForPlayer(int wx, int wy, int wz, IsoPlayer player) {
        if (player.hasTrait(CharacterTrait.DEAF)) return 0;
        return CorpseCount.instance.getCorpseCount(wx, wy, wz, player.getCurrentBuilding());
    }

    static byte[] rewriteCorpseCount(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CORPSE_COUNT)) return Miss.because("CorpseFliesFast.rewriteCorpseCount: wrong class");
        String desc = "(IIILzombie/iso/areas/IsoBuilding;)I";
        if (Rewrites.method(m, "getCorpseCount", desc) == null) return Miss.because("CorpseFliesFast.rewriteCorpseCount: method missing");
        ClassDesc self = ClassDesc.of("pzbutter.CorpseFliesFast");
        ClassDesc bld = ClassDesc.of("zombie.iso.areas.IsoBuilding");
        return FastTransform.replaceBody(m, loader, "getCorpseCount", desc, cb -> cb
            .iload(1).iload(2).iload(3).aload(4)
            .invokestatic(self, "getCorpseCount", MethodTypeDesc.of(ConstantDescs.CD_int,
                ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, bld))
            .ireturn());
    }

    static byte[] rewriteFliesLevel(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(FLIES_LEVEL)) return Miss.because("CorpseFliesFast.rewriteFliesLevel: wrong class");
        String calcDesc = "(IIILzombie/iso/areas/IsoBuilding;)Lzombie/iso/IsoGridSquare;";
        if (Rewrites.method(m, "calcSoundPos", calcDesc) == null) return Miss.because("CorpseFliesFast.rewriteFliesLevel: calcSoundPos missing");
        ClassDesc self = ClassDesc.of("pzbutter.CorpseFliesFast");
        ClassDesc bld = ClassDesc.of("zombie.iso.areas.IsoBuilding");
        ClassDesc sq = ClassDesc.of("zombie.iso.IsoGridSquare");
        ClassTransform ct = (cb, el) -> {
            if (el instanceof MethodModel mm && mm.methodName().equalsString("calcSoundPos") && mm.methodType().equalsString(calcDesc)) {
                cb.transformMethod(mm, MethodTransform.transformingCode(new CodeTransform() {
                    @Override public void atStart(CodeBuilder b) {
                        b.iload(1).iload(2).iload(3).aload(4)
                         .invokestatic(self, "calcSoundPos", MethodTypeDesc.of(sq,
                             ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, bld))
                         .areturn();
                    }
                    @Override public void accept(CodeBuilder b, CodeElement e) {}
                }));
                return;
            }
            cb.with(el);
        };
        return FastTransform.classFile(loader).transformClass(m, ct);
    }
}
