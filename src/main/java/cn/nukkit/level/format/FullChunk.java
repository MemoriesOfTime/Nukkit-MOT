package cn.nukkit.level.format;

import cn.nukkit.GameVersion;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockLayer;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityItem;
import cn.nukkit.entity.item.EntityXPOrb;
import cn.nukkit.entity.projectile.EntityArrow;
import cn.nukkit.entity.projectile.EntityThrownTrident;
import cn.nukkit.level.BlockLayerWriter;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.format.leveldb.structure.StateBlockStorage;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.network.protocol.ProtocolInfo;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.Map;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public interface FullChunk extends Cloneable, BlockLayerWriter {

    int getX();

    int getZ();

    default void setPosition(int x, int z) {
        setX(x);
        setZ(z);
    }

    void setX(int x);

    void setZ(int z);

    long getIndex();

    LevelProvider getProvider();

    void setProvider(LevelProvider provider);

    int getFullBlock(int x, int y, int z);

    int getFullBlock(int x, int y, int z, int layer);

    default int getFullBlock(int x, int y, int z, BlockLayer layer) {
        return getFullBlock(x, y, z, layer.ordinal());
    }

    @Deprecated
    default int getBlockRuntimeId(int protocolId, int x, int y, int z) {
        return this.getBlockRuntimeId(protocolId, x, y, z, 0);
    }

    @Deprecated
    default int getBlockRuntimeId(int protocolId, int x, int y, int z, int layer) {
        return getBlockRuntimeId(GameVersion.byProtocol(protocolId, Server.getInstance().onlyNetEaseMode), x, y, z, layer);
    }

    default int getBlockRuntimeId(GameVersion protocolId, int x, int y, int z) {
        return this.getBlockRuntimeId(protocolId, x, y, z, 0);
    }

    default int getBlockRuntimeId(GameVersion protocolId, int x, int y, int z, int layer) {
        int id = this.getBlockId(x, y, z, layer);
        if (id == Block.CHORUS_PLANT && layer == 0 && protocolId.getProtocol() >= ProtocolInfo.v1_26_60) {
            var snapshot = getBlockStateSnapshot(x, y, z);
            if (snapshot != null) {
                return StateBlockStorage.getNetworkId(GlobalBlockPalette.getPaletteByProtocol(protocolId),
                        GlobalBlockPalette.shouldUseHashedBlockNetworkIds(protocolId), snapshot);
            }
        }
        return GlobalBlockPalette.getOrCreateRuntimeId(protocolId, id, this.getBlockData(x, y, z, layer));
    }

    default int getBlockRuntimeId(GameVersion protocolId, int x, int y, int z, BlockLayer layer) {
        return getBlockRuntimeId(protocolId, x, y, z, layer.ordinal());
    }

    /** 主层的完整状态，旧格式只能从 ID 和数据值恢复。<p>Legacy formats reconstruct the main layer from ID and meta. */
    @Nullable
    default BlockStateSnapshot getBlockStateSnapshot(int x, int y, int z) {
        return BlockStateMapping.get().getBlockStateFromFullId(getFullBlock(x & 15, y, z & 15));
    }

    default int[] getBlockState(int x, int y, int z) {
        return getBlockState(x, y, z, 0);
    }

    default int[] getBlockState(int x, int y, int z, int layer) {
        int full = getFullBlock(x, y, z, layer);
        return new int[] { full >> Block.DATA_BITS, full & Block.DATA_MASK };
    }

    default int[] getBlockState(int x, int y, int z, BlockLayer layer) {
        return getBlockState(x, y, z, layer.ordinal());
    }

    Block getAndSetBlock(int x, int y, int z, Block block);

    Block getAndSetBlock(int x, int y, int z, int layer, Block block);

    default Block getAndSetBlock(int x, int y, int z, BlockLayer layer, Block block) {
        return getAndSetBlock(x, y, z, layer.ordinal(), block);
    }

    default boolean setFullBlockId(int x, int y, int z, int fullId) {
        return setFullBlockId(x, y, z, 0, fullId >> Block.DATA_BITS);
    }

    default boolean setFullBlockId(int x, int y, int z, int layer, int fullId) {
        return setBlockAtLayer(x, y, z, layer, fullId >> Block.DATA_BITS, fullId & Block.DATA_MASK);
    }

    default boolean setFullBlockId(int x, int y, int z, BlockLayer layer, int fullId) {
        return setFullBlockId(x, y, z, layer.ordinal(), fullId);
    }

    boolean setBlock(int x, int y, int z, int blockId);

    @Override
    boolean setBlockAtLayer(int x, int y, int z, int layer, int  blockId);

    boolean setBlock(int x, int y, int z, int  blockId, int  meta);

    @Override
    boolean setBlockAtLayer(int x, int y, int z, int layer, int blockId, int  meta);

    int getBlockId(int x, int y, int z);

    int getBlockId(int x, int y, int z, int layer);

    default int getBlockId(int x, int y, int z, BlockLayer layer) {
        return getBlockId(x, y, z, layer.ordinal());
    }

    void setBlockId(int x, int y, int z, int id);

    void setBlockId(int x, int y, int z, int layer, int id);

    default void setBlockId(int x, int y, int z, BlockLayer layer, int id) {
        setBlockId(x, y, z, layer.ordinal(), id);
    }

    int getBlockData(int x, int y, int z);

    int getBlockData(int x, int y, int z, int layer);

    default int getBlockData(int x, int y, int z, BlockLayer layer) {
        return getBlockData(x, y, z, layer.ordinal());
    }

    void setBlockData(int x, int y, int z, int data);

    void setBlockData(int x, int y, int z, int layer, int data);

    default void setBlockData(int x, int y, int z, BlockLayer layer, int data) {
        setBlockData(x, y, z, layer.ordinal(), data);
    }

    int getBlockExtraData(int x, int y, int z);

    void setBlockExtraData(int x, int y, int z, int data);

    int getBlockSkyLight(int x, int y, int z);

    void setBlockSkyLight(int x, int y, int z, int level);

    int getBlockLight(int x, int y, int z);

    void setBlockLight(int x, int y, int z, int level);

    int getHighestBlockAt(int x, int z);

    int getHighestBlockAt(int x, int z, boolean cache);

    int getHeightMap(int x, int z);

    void setHeightMap(int x, int z, int value);

    void recalculateHeightMap();

    int recalculateHeightMapColumn(int chunkX, int chunkZ);

    void populateSkyLight();

    void populateBlockLight();

    default public boolean has3dBiomes() {
        return false;
    }

    /** 参数为世界子区块 Y，可为负。<p>Takes a signed world section Y. */
    default PalettedBlockStorage getBiomeStorage(int y) {
        return null;
    }

    default int getBiomeId(int x, int y, int z) {
        return getBiomeId(x, z);
    }

    /** 兼容旧插件的地表群系。<p>Surface biome for legacy column callers. */
    int getBiomeId(int x, int z);

    @Deprecated
    default void setBiomeIdAndColor(int x, int z, int idAndColor) {

    }

    default void setBiomeId(int x, int y, int z, int biomeId) {
        this.setBiomeId(x, z, biomeId);
    }

    default void setBiomeId(int x, int z, int biomeId)  {
        setBiomeId(x, z, (byte) biomeId);
    }

    default void setBiomeId(int x, int y, int z, byte biomeId) {
        this.setBiomeId(x, z, biomeId);
    }

    void setBiomeId(int x, int z, byte biomeId);

    default void setBiome(int x, int y, int z, cn.nukkit.level.biome.Biome biome) {
        setBiomeId(x, z, biome.getId());
    }

    default void setBiome(int x, int z, cn.nukkit.level.biome.Biome biome) {
        setBiomeId(x, z, (byte) biome.getId());
    }

    int getBiomeColor(int x, int z);

    void setBiomeColor(int x, int z, int r, int g, int b);

    boolean isLightPopulated();

    void setLightPopulated();

    void setLightPopulated(boolean value);

    boolean isPopulated();

    void setPopulated();

    void setPopulated(boolean value);

    boolean isGenerated();

    void setGenerated();

    void setGenerated(boolean value);

    void addEntity(Entity entity);

    void removeEntity(Entity entity);

    void addBlockEntity(BlockEntity blockEntity);

    void removeBlockEntity(BlockEntity blockEntity);

    Map<Long, Entity> getEntities();

    /** Conservative fallback for chunk implementations without a pickup-presence index. */
    default boolean hasPickupEntities(boolean itemsOnly) {
        Map<Long, Entity> map = getEntities();
        if (map instanceof EntityPresenceIndex indexed) {
            return indexed.hasPickupEntities(itemsOnly);
        }
        for (Entity entity : map.values()) {
            if (isPickupEntity(entity, itemsOnly)) return true;
        }
        return false;
    }

    default boolean hasRideableEntities() {
        Map<Long, Entity> map = getEntities();
        if (map instanceof EntityPresenceIndex indexed) {
            return indexed.hasRideableEntities();
        }
        for (Entity entity : map.values()) {
            if (entity instanceof cn.nukkit.entity.EntityRideable) return true;
        }
        return false;
    }

    static boolean isPickupEntity(Entity entity, boolean itemsOnly) {
        return entity instanceof EntityItem || (!itemsOnly && (entity instanceof EntityXPOrb
                || entity instanceof EntityArrow || entity instanceof EntityThrownTrident));
    }

    Map<Long, BlockEntity> getBlockEntities();

    BlockEntity getTile(int x, int y, int z);

    boolean isLoaded();

    boolean load() throws IOException;

    boolean load(boolean generate) throws IOException;

    boolean unload() throws Exception;

    boolean unload(boolean save) throws Exception;

    boolean unload(boolean save, boolean safe) throws Exception;

    void initChunk();

    /**
     * 将一个 16×16×16 区段整体设为同一方块，供地形生成使用。
     * <p>
     * Sets a whole 16×16×16 section to one block. Meant for terrain generation.
     */
    default void fillSection(int sectionY, int blockId) {
        for (int i = 0; i < 4096; i++) {
            setBlockId(i >> 4 & 15, sectionY << 4 | i >> 8, i & 15, blockId);
        }
    }

    /**
     * 三维存档返回地表投影。修改请使用 setBiomeId 或 setBiomeIdArray。
     * <p>
     * 3D formats return a surface projection. Use setBiomeId or setBiomeIdArray to make changes.
     */
    byte[] getBiomeIdArray();

    void setBiomeIdArray(byte[] biomeIdArray);

    /**
     * 生成时以地表群系初始化整列。支持三维群系的存档可一次构造所有子区块的调色板。
     * <p>
     * Initializes whole columns for generation. 3D formats can build all section palettes in one pass.
     */
    default void initializeBiomeColumns(byte[] columns) {
        for (int i = 0; i < 256; i++) {
            setBiomeId(i >> 4, i & 15, columns[i] & 255);
        }
    }

    int[] getBiomeColorArray();

    short[] getHeightMapArray();

    byte[] getBlockIdArray(int layer);

    default byte[] getBlockIdArray() {
        return getBlockIdArray(0);
    }

    byte[] getBlockDataArray(int layer);

    default byte[] getBlockDataArray() {
        return getBlockDataArray(0);
    }

    Map<Integer, Integer> getBlockExtraDataArray();

    byte[] getBlockSkyLightArray();

    byte[] getBlockLightArray();

    byte[] toBinary();

    byte[] toFastBinary();

    boolean hasChanged();

    void setChanged();

    void setChanged(boolean changed);

    boolean compress();
}
