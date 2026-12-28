package cn.nukkit.level.generator.template;

import cn.nukkit.math.BlockVector3;
import cn.nukkit.nbt.tag.CompoundTag;

import java.util.Set;
import java.util.function.Consumer;

public class StructurePlaceSettings {
    public static final StructurePlaceSettings DEFAULT = new StructurePlaceSettings();

    private boolean ignoreEntities = true;
    private boolean ignoreAir;
    private int integrity = 100;
    private Consumer<CompoundTag> blockActorProcessor;
    private int collectedBlockId;
    private Set<BlockVector3> collectedBlocks;

    public boolean isIgnoreEntities() {
        return ignoreEntities;
    }

    public StructurePlaceSettings setIgnoreEntities(final boolean ignoreEntities) {
        this.ignoreEntities = ignoreEntities;
        return this;
    }

    public boolean isIgnoreAir() {
        return ignoreAir;
    }

    public StructurePlaceSettings setIgnoreAir(final boolean ignoreAir) {
        this.ignoreAir = ignoreAir;
        return this;
    }

    public int getIntegrity() {
        return integrity;
    }

    public StructurePlaceSettings setIntegrity(final int integrity) {
        this.integrity = integrity;
        return this;
    }

    public Consumer<CompoundTag> getBlockActorProcessor() {
        return blockActorProcessor;
    }

    public StructurePlaceSettings setBlockActorProcessor(final Consumer<CompoundTag> blockActorProcessor) {
        this.blockActorProcessor = blockActorProcessor;
        return this;
    }

    /**
     * 仅收集通过完整度筛选的模板方块，避免将原地形计入遗迹。
     * <p>
     * Collect only template blocks that survive the integrity roll, excluding the surrounding terrain.
     */
    public StructurePlaceSettings collectBlocks(int blockId, Set<BlockVector3> positions) {
        collectedBlockId = blockId;
        collectedBlocks = positions;
        return this;
    }

    void recordBlock(BlockVector3 pos, int blockId) {
        if (collectedBlocks != null && collectedBlockId == blockId) {
            collectedBlocks.add(pos);
        }
    }
}
