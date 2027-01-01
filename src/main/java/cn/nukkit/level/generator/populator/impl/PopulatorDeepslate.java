package cn.nukkit.level.generator.populator.impl;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.ChunkRandom;
import cn.nukkit.level.generator.populator.type.Populator;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.utils.Hash;


public class PopulatorDeepslate extends Populator {
    private final int bedrockLayer;

    public PopulatorDeepslate(int bedrockLayer) {
        this.bedrockLayer = bedrockLayer;
    }

    @Override
    public void populate(ChunkManager level, int chunkX, int chunkZ, NukkitRandom random, FullChunk chunk) {
        for (int section = bedrockLayer >> 4; section < 0; section++) chunk.fillSection(section, DEEPSLATE);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                // 往上 8 格内石头与深板岩逐渐混杂。Deepslate thins out over the next eight blocks.
                for (int y = 0; y < 8; y++) {
                    long hash = ChunkRandom.mix(level.getSeed() ^ Hash.hashBlock(chunkX << 4 | x, y, chunkZ << 4 | z));
                    if ((hash & 7) >= y && chunk.getBlockId(x, y, z) == STONE) {
                        chunk.setBlockId(x, y, z, DEEPSLATE);
                    }
                }
            }
        }
    }
}
