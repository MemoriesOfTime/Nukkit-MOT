package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.type.PopulatorJigsawStructure;
import cn.nukkit.level.generator.structure.TrialChambersStructure;
import cn.nukkit.level.generator.structure.jigsaw.JigsawLayout;
import cn.nukkit.math.NukkitRandom;

/**
 * 试炼密室：34×34 区块区域内的线性散布候选，起始高度 {@code [-40, -20)}，整座结构只在候选区块生成一次。
 * <p>
 * Trial chambers: one linear-spread candidate per 34x34 chunk region, start height in
 * {@code [-40, -20)}, and the whole structure is generated once in its candidate chunk.
 * <p>
 * 与参考实现的差异：MOT 没有结构体积 AABB 缓存，因此不做起始区块周围 8×8 的包围盒预扫描，
 * 只在候选区块拼装一次。
 * <p>
 * Difference from the reference: MOT has no structure-volume AABB cache, so the 8x8 bounds
 * pre-scan around the start chunk is omitted and the structure is assembled once in its start chunk.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 * {@code TrialChambersPopulator}.
 */
public class PopulatorTrialChambers extends PopulatorJigsawStructure {

    public static final String NAME = "trial_chambers";

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        if (chunk == null || !TrialChambersStructure.isCandidateChunk(level.getSeed(), chunkX, chunkZ)) {
            return;
        }
        NukkitRandom structureRandom = TrialChambersStructure.structureRandom(level.getSeed(), chunkX, chunkZ);
        int y = TrialChambersStructure.startY(structureRandom);
        if (y < level.getMinBlockY() || PopulatorAncientCity.isDeepDarkStart(chunk, y)) {
            return;
        }
        JigsawLayout layout = TrialChambersStructure.layout(level, chunkX << 4, y, chunkZ << 4, structureRandom);
        if (layout.isEmpty()) {
            return;
        }
        this.whenChunksPopulated(new Start(chunk, 0), layout.bounds(),
                world -> TrialChambersStructure.place(level, layout));
    }
}
