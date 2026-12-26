package cn.nukkit.level.format.leveldb.structure;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.ChunkSection;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.format.leveldb.serializer.ChunkDataLoader;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.nbt.tag.CompoundTag;
import com.google.common.base.Preconditions;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.Getter;

import java.util.ArrayList;
import java.util.List;

public class ChunkBuilder {

    ChunkState state;
    @Getter
    int chunkZ;
    @Getter
    int chunkX;
    LevelDBProvider provider;
    ChunkSection[] sections;
    int[] heightMap;
    byte[] biome2d;
    PalettedBlockStorage[] biomes3d;
    boolean has3dBiomes;
    List<CompoundTag> entities;
    List<CompoundTag> blockEntities;
    CompoundTag extraData;

    private final List<ChunkDataLoader> chunkDataLoaders = new ObjectArrayList<>();

    private boolean dirty;

    private boolean needsLegacyConnectionFix;

    public ChunkBuilder(int chunkX, int chunkZ, LevelDBProvider levelDBProvider) {
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.provider = Preconditions.checkNotNull(levelDBProvider, "levelProvider");
    }

    public ChunkBuilder needsLegacyConnectionFix() {
        this.needsLegacyConnectionFix = true;
        return this;
    }

    public boolean isNeedsLegacyConnectionFix() {
        return this.needsLegacyConnectionFix;
    }

    public ChunkBuilder chunkX(int chunkX) {
        this.chunkX = chunkX;
        return this;
    }

    public ChunkBuilder chunkZ(int chunkZ) {
        this.chunkZ = chunkZ;
        return this;
    }

    public ChunkBuilder state(ChunkState state) {
        this.state = state;
        return this;
    }

    public ChunkBuilder dataLoader(ChunkDataLoader chunkDataLoader) {
        if (chunkDataLoader == null) throw new NullPointerException();
        this.chunkDataLoaders.add(chunkDataLoader);
        return this;
    }

    public ChunkBuilder dirty() {
        this.dirty = true;
        return this;
    }

    public ChunkBuilder levelProvider(LevelDBProvider levelProvider) {
        this.provider = levelProvider;
        return this;
    }

    public DimensionData getDimensionData() {
        Preconditions.checkNotNull(provider);
        Level levelTemp = provider.getLevel();
        return levelTemp == null ? DimensionData.LEGACY_DIMENSION : levelTemp.getDimensionData();
    }

    public ChunkBuilder sections(ChunkSection[] sections) {
        this.sections = sections;
        return this;
    }

    public ChunkSection[] getSections() {
        return sections;
    }

    public ChunkBuilder heightMap(int[] heightMap) {
        this.heightMap = heightMap;
        return this;
    }

    public ChunkBuilder biome2d(byte[] biome2d) {
        this.biome2d = biome2d;
        return this;
    }

    public ChunkBuilder biomes3d(PalettedBlockStorage[] biomeStorage) {
        this.biomes3d = biomeStorage;
        this.has3dBiomes = true;
        return this;
    }

    public boolean hasBiome3d() {
        return has3dBiomes;
    }

    public ChunkBuilder entities(List<CompoundTag> entities) {
        this.entities = entities;
        return this;
    }

    public ChunkBuilder blockEntities(List<CompoundTag> blockEntities) {
        this.blockEntities = blockEntities;
        return this;
    }

    public ChunkBuilder extraData(CompoundTag extraData) {
        this.extraData = extraData;
        return this;
    }

    public LevelDBChunk build() {
        Preconditions.checkNotNull(provider);
        if (state == null) state = ChunkState.NEW;
        if (sections == null) sections = new ChunkSection[this.getDimensionData().getHeight() >> 4];
        if (heightMap == null) heightMap = new int[256];
        if (entities == null) entities = new ArrayList<>();
        if (blockEntities == null) blockEntities = new ArrayList<>();
        if (extraData == null) extraData = new CompoundTag();
        if (state == null) state = ChunkState.NEW;

        LevelDBChunk levelDBChunk = new LevelDBChunk(
                provider,
                chunkX,
                chunkZ,
                sections,
                heightMap,
                biome2d,
                biomes3d,
                entities,
                blockEntities,
                state
        );

        normalizeAbsoluteHeights(levelDBChunk);
        this.chunkDataLoaders.forEach(loader -> loader.initChunk(levelDBChunk, this.provider));

        if (this.needsLegacyConnectionFix) {
            levelDBChunk.setNeedsLegacyConnectionFix(true);
        }

        if (this.dirty) {
            levelDBChunk.setAllSubChunksDirty();
            levelDBChunk.setChanged();
        }

        return levelDBChunk;
    }

    // 少数旧区块保存了绝对 Y。仅在全部列都与实际方块吻合时转为相对高度，读取本身不触发存盘。
    // Some older chunks stored absolute Y. Require every column to match the blocks and keep the loaded copy clean.
    private static void normalizeAbsoluteHeights(LevelDBChunk chunk) {
        if (chunk.getState() != ChunkState.FINISHED || !chunk.has3dBiomes()) return;
        DimensionData dimension = chunk.getChunkDimensionData();
        int minY = dimension.getMinHeight();
        if (minY >= 0) return;

        short[] heights = chunk.getHeightMapArray();
        for (int i = 0; i < heights.length; i++) {
            int y = heights[i] - 1;
            int x = i & 15, z = i >> 4;
            if (y < 0 || y > dimension.getMaxHeight() || chunk.getBlockId(x, y, z) == BlockID.AIR
                    || chunk.getHighestBlockAt(x, z, false) != y) return;
        }
        for (int i = 0; i < heights.length; i++) heights[i] -= minY;
    }

    public boolean has3dBiomes() {
        return this.has3dBiomes;
    }

    public String debugString() {
        return this.provider.getName() + "(x=" + this.chunkX + ", z=" + this.chunkZ + ")";
    }
}
