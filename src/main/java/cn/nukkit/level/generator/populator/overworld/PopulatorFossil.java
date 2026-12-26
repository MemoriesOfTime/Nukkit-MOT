package cn.nukkit.level.generator.populator.overworld;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.biome.EnumBiome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.level.generator.structure.data.JigsawTemplates;
import cn.nukkit.level.generator.template.ReadOnlyLegacyStructureTemplate;
import cn.nukkit.level.generator.template.ReadableStructureTemplate;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;

public class PopulatorFossil extends Populator {
    protected static final ReadableStructureTemplate[] FOSSILS = {
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/spine_1")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/spine_2")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/spine_3")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/spine_4")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/skull_1")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/skull_2")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/skull_3")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/skull_4"))
    };

    protected static final ReadableStructureTemplate[] FOSSILS_COAL = {
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/spine_1_coal")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/spine_2_coal")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/spine_3_coal")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/spine_4_coal")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/skull_1_coal")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/skull_2_coal")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/skull_3_coal")),
        new ReadOnlyLegacyStructureTemplate().load(JigsawTemplates.require("fossil/skull_4_coal"))
    };

    @Override
    public void populate(final ChunkManager level, final int chunkX, final int chunkZ, final NukkitRandom random, final FullChunk chunk) {
        final int biome = chunk.getBiomeId(3, 3);
        if ((biome == EnumBiome.DESERT.id || biome == EnumBiome.BEACH.id || biome == EnumBiome.DESERT_HILLS.id || biome == EnumBiome.DESERT_M.id || biome == EnumBiome.SWAMP.id || biome == EnumBiome.SWAMPLAND_M.id) && random.nextBoundedInt(64) == (0x1211dfa1 & 63)) { //salted
            int y = Math.min(64, chunk.getHighestBlockAt(0, 0));

            int id = chunk.getBlockId(0, y, 0);
            while (id == BlockID.WATER || id == BlockID.STILL_WATER) {
                id = chunk.getBlockId(0, --y, 0);
            }

            final int index = random.nextBoundedInt(FOSSILS.length);
            final BlockVector3 vec = new BlockVector3(chunkX << 4, Math.max(10, y - 15 - random.nextBoundedInt(10)), chunkZ << 4);
            FOSSILS[index].placeInChunk(chunk, random, vec, 90, null);
            FOSSILS_COAL[index].placeInChunk(chunk, random, vec, 10, null);
        }
    }
}
