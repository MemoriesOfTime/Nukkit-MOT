package cn.nukkit.level.format;

import cn.nukkit.GameVersion;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockLayer;
import cn.nukkit.level.BlockLayerWriter;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.BinaryStream;
import it.unimi.dsi.fastutil.ints.IntSet;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public interface ChunkSection extends BlockLayerWriter {

    int getY();

    int getBlockId(int x, int y, int z);

    int getBlockId(int x, int y, int z, int layer);

    default int getBlockId(int x, int y, int z, BlockLayer layer) {
        return getBlockId(x, y, z, layer.ordinal());
    }

    void setBlockId(int x, int y, int z, int id);

    boolean setFullBlockId(int x, int y, int z, int layer, int fullId);

    default boolean setFullBlockId(int x, int y, int z, BlockLayer layer, int fullId) {
        return setFullBlockId(x, y, z, layer.ordinal(), fullId);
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

    int getFullBlock(int x, int y, int z);

    default int[] getBlockState(int x, int y, int z) {
        return getBlockState(x, y, z, 0);
    }

    default int[] getBlockState(int x, int y, int z, int layer) {
        return new int[] {getBlockId(x, y, z, layer), getBlockData(x, y, z, layer)};
    }

    default int[] getBlockState(int x, int y, int z, BlockLayer layer) {
        return getBlockState(x, y, z, layer.ordinal());
    }

    Block getAndSetBlock(int x, int y, int z, int layer, Block block);

    default Block getAndSetBlock(int x, int y, int z, BlockLayer layer, Block block) {
        return getAndSetBlock(x, y, z, layer.ordinal(), block);
    }

    Block getAndSetBlock(int x, int y, int z, Block block);

    void setBlockId(int x, int y, int z, int layer, int id);

    default void setBlockId(int x, int y, int z, BlockLayer layer, int id) {
        setBlockId(x, y, z, layer.ordinal(), id);
    }

    boolean setFullBlockId(int x, int y, int z, int fullId);

    int getFullBlock(int x, int y, int z, int layer);

    default int getFullBlock(int x, int y, int z, BlockLayer layer) {
        return getFullBlock(x, y, z, layer.ordinal());
    }

    boolean setBlock(int x, int y, int z, int blockId);

    boolean setBlock(int x, int y, int z, int blockId, int meta);

    @Override
    boolean setBlockAtLayer(int x, int y, int z, int layer, int blockId);

    @Override
    boolean setBlockAtLayer(int x, int y, int z, int layer, int blockId, int meta);

    int getBlockSkyLight(int x, int y, int z);

    void setBlockSkyLight(int x, int y, int z, int level);

    int getBlockLight(int x, int y, int z);

    void setBlockLight(int x, int y, int z, int level);

    byte[] getIdExtraArray(int layer);

    byte[] getIdArray(int layer);

    byte[] getIdArray();

    byte[] getDataArray();

    byte[] getDataArray(int layer);
    
    default byte[] getDataExtraArray() {
        return getDataExtraArray(0);
    }
    
    byte[] getDataExtraArray(int layer);

    default byte[][] getHyperDataArray() {
        return getHyperDataArray(0);
    }

    default byte[][] getHyperDataArray(int layer) {
        return new byte[0][];
    }

    byte[] getSkyLightArray();

    byte[] getLightArray();

    boolean isEmpty();

    /** False only when layer zero cannot contain a block selected by Level's random ticks. */
    default boolean mayHaveRandomTickBlocks() {
        return true;
    }

    boolean hasLayer(int layer);

    @Deprecated
    default byte[] getBytes(int protocolId) {
        Server.mvw("ChunkSection#getBytes(int) is deprecated, please use ChunkSection#getBytes(GameVersion) instead.");
        return getBytes(GameVersion.byProtocol(protocolId, Server.getInstance().onlyNetEaseMode));
    }

    // for < 1.13 chunk format
    byte[] getBytes(GameVersion gameVersion);
    
    int getMaximumLayer();

    CompoundTag toNBT();

    @Deprecated
    default void writeTo(int protocol, BinaryStream stream) {
        writeTo(protocol, stream, false);
    }

    @Deprecated
    default void writeTo(int protocol, BinaryStream stream, boolean antiXray) {
        Server.mvw("ChunkSection#writeTo(int, BinaryStream, boolean) is deprecated, please use ChunkSection#writeTo(GameVersion, BinaryStream, boolean) instead.");
        writeTo(GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode), stream, antiXray);
    }

    // for >= 1.13 chunk format
    void writeTo(GameVersion gameVersion, BinaryStream stream, boolean antiXray);

    ChunkSection copy();

    default int getContentVersion() {
        return 0;
    }

    default boolean compress() {
        return false;
    }

    default boolean isDirty() {
        return true;
    }

    default void setDirty() {

    }

    /**
     * Conservative palette probe for the normal block layer. False excludes every cell;
     * providers without a palette stay on the existing position-by-position scan.
     */
    default boolean mayContainBlockIds(IntSet blockIds) {
        return true;
    }

    /**
     * Check if this section may contain light-emitting blocks.
     * This is a fast check that only looks at the palette, not every block position.
     * If this returns false, the section definitely has no light sources.
     * If this returns true, the section may have light sources (needs full scan).
     *
     * @return true if light sources may exist, false if definitely none
     */
    default boolean maybeHasLightSource() {
        return true; // Default: assume light sources may exist
    }
}
