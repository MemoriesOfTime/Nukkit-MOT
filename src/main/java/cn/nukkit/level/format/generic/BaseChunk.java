package cn.nukkit.level.format.generic;

import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.level.format.Chunk;
import cn.nukkit.level.format.ChunkSection;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.ChunkException;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * @author MagicDroidX
 * Nukkit Project
 */

public abstract class BaseChunk extends BaseFullChunk implements Chunk {

    public static final int CONTENT_VERSION = 1;

    protected ChunkSection[] sections;

    /**
     * 256 位 border 列位图，索引 (x << 4) | z；null 表示尚未按当前方块数据构建。
     * <p>
     * 256-bit border column map indexed by (x << 4) | z; null until built from the current blocks.
     */
    private long[] borderBlockBits;

    private static final byte[] emptyIdArray = new byte[4096];
    private static final byte[] emptyDataArray = new byte[2048];

    @Override
    public BaseChunk clone() {
        BaseChunk chunk = (BaseChunk) super.clone();
        if (this.biomes != null) chunk.biomes = this.biomes.clone();
        chunk.heightMap = this.getHeightMapArray().clone();
        if (sections != null && sections[0] != null) {
            chunk.sections = new ChunkSection[sections.length];
            for (int i = 0; i < sections.length; i++) {
                chunk.sections[i] = sections[i].copy();
            }
        }
        if (this.borderBlockBits != null) {
            chunk.borderBlockBits = this.borderBlockBits.clone();
        }
        return chunk;
    }

    @Override
    public BaseChunk cloneForChunkSending() {
        BaseChunk chunk = (BaseChunk) super.cloneForChunkSending();
        if (sections != null && sections[0] != null) {
            chunk.sections = new ChunkSection[sections.length];
            for (int i = 0; i < sections.length; i++) {
                chunk.sections[i] = sections[i].copy();
            }
        }
        // Snapshot the border bits on the main thread; the clone is serialized asynchronously.
        chunk.borderBlockBits = this.getBorderBlockBits().clone();
        return chunk;
    }

    /**
     * 写入共享空 section 时物化真实 section 的工厂；默认走 provider 反射，子类可直接覆写避免反射。
     * <p>
     * Factory that materializes a real section when writing into a shared empty
     * section; defaults to provider reflection, subclasses may override directly.
     */
    protected ChunkSection materializeSection(int sectionY) {
        try {
            return (ChunkSection) this.providerClass.getMethod("createChunkSection", int.class).invoke(this.providerClass, sectionY);
        } catch (IllegalAccessException | InvocationTargetException | NoSuchMethodException e) {
            Server.getInstance().getLogger().logException(e);
            return null;
        }
    }

    /** Inspect nested extension points before choosing native assignment instead of virtual hooks. */
    public final boolean supportsNativeFallingCell(int x, int y, int z, int layer) {
        if (getClass() != cn.nukkit.level.format.leveldb.structure.LevelDBChunk.class
                && getClass() != cn.nukkit.level.format.anvil.Chunk.class) return false;
        var mapper = cn.nukkit.level.format.leveldb.BlockStateMapping.get().getLegacyMapper();
        if (mapper == null || mapper.getClass() != cn.nukkit.level.format.leveldb.NukkitLegacyMapper.class
                || !((cn.nukkit.level.format.leveldb.NukkitLegacyMapper) mapper).hasNativeFallingMapping()) return false;
        int sectionIndex = this.getSectionOffset() + (y >> 4);
        // Native expiration may transfer an actor below/above the terrain array to an item.
        if (sectionIndex < 0 || sectionIndex >= this.sections.length) return true;
        ChunkSection section = getSection(y >> 4);
        if (section instanceof EmptyChunkSection
                || section.getClass() == cn.nukkit.level.format.anvil.ChunkSection.class) return true;
        if (section.getClass() != cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection.class) return false;
        var nativeSection = (cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection) section;
        if (nativeSection.getParent() != this) return false;
        var storages = nativeSection.getStorages();
        for (var storage : storages) {
            if (storage != null && storage.getClass() != cn.nukkit.level.format.leveldb.structure.StateBlockStorage.class) return false;
        }
        return layer >= 0 && (layer >= storages.length || storages[layer] == null
                || storages[layer].supportsNativeFallingCell(x, y & 15, z));
    }

    /**
     * First writers can both fail on the same immutable empty section. Recheck
     * under the stable section-array monitor so a late fallback cannot replace
     * another writer's already-populated section. Existing-section access keeps
     * its normal fast path; this does not synchronize whole-chunk replacement.
     */
    private void materializeSectionIfEmpty(int sectionY) {
        synchronized (this.sections) {
            if (this.getSection(sectionY) instanceof EmptyChunkSection) {
                ChunkSection materialized = this.materializeSection(sectionY);
                if (materialized != null) {
                    this.setInternalSection(sectionY, materialized);
                }
            }
        }
    }

    /** Only native section implementations may participate in a callback-free falling write. */
    public final boolean prepareFallingCell(int x, int y, int z) {
        if (getClass() != cn.nukkit.level.format.leveldb.structure.LevelDBChunk.class
                && getClass() != cn.nukkit.level.format.anvil.Chunk.class) return false;
        if (getTile(x, y, z) != null || !supportsNativeFallingCell(x, y, z, 0)) return false;
        materializeSectionIfEmpty(y >> 4);
        ChunkSection section = getSection(y >> 4);
        return section.getClass() == cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection.class
                || section.getClass() == cn.nukkit.level.format.anvil.ChunkSection.class;
    }

    /** Used only after a native receipt was checked on the main thread. No lifecycle callbacks. */
    public final boolean writeFallingCell(int x, int y, int z, int layer, int fullId) {
        boolean changed = getSection(y >> 4).setFullBlockId(x, y & 15, z, layer, fullId);
        if (changed) {
            // Do not call a neighbouring section while committing the receipt.
            // Invalidate only a column that may have gained or lost a border.
            long[] bits = this.borderBlockBits;
            if (layer == 0 && bits != null) {
                int index = ((x & 15) << 4) | (z & 15);
                if ((fullId >> Block.DATA_BITS) == BlockID.BORDER_BLOCK
                        || (bits[index >>> 6] & (1L << (index & 63))) != 0) {
                    this.borderBlockBits = null;
                }
            }
            setChanged();
        }
        return changed;
    }

    public final void notifyFallingCell(int x, int y, int z) {
        removeInvalidTile(x, y, z);
    }
    private void removeInvalidTile(int x, int y, int z) {
        BlockEntity entity = getTile(x, y, z);
        if (entity != null && !entity.isBlockEntityValid()) {
            removeBlockEntity(entity);
        }
        // A retained unknown/modded tile NBT must also be dropped once the block here can no
        // longer host a block entity, otherwise it would be re-written (resurrected) on save.
        removeInvalidUnknownTile(x, y, z);
    }

    /**
     * 原生共享空 section 的空气写入是无操作；真实写入方负责物化和缓存失效。
     * <p>
     * Air writes to a native shared empty section are no-ops; real writers handle materialization and cache invalidation.
     */
    private boolean canSkipEmptyAirWrite(int sectionY) {
        if (getClass() != cn.nukkit.level.format.leveldb.structure.LevelDBChunk.class || !this.isInit
                || this.tiles != null || this.tileList != null || this.unknownTiles != null) {
            return false;
        }
        var chunk = (cn.nukkit.level.format.leveldb.structure.LevelDBChunk) this;
        if (!chunk.hasStableSectionOffset()) {
            return false;
        }
        ChunkSection[] sections = this.sections;
        // Match getSection(float), including its conversion before adding the offset.
        int index = (int) (chunk.getSectionOffset() + (float) sectionY);
        if (sections == null || index < 0 || index >= sections.length) {
            return false;
        }
        ChunkSection section = sections[index];
        return section != null && section.getClass() == EmptyChunkSection.class;
    }

    @Override
    public int getFullBlock(int x, int y, int z) {
        return getFullBlock(x, y, z, 0);
    }

    @Override
    public int getFullBlock(int x, int y, int z, int layer) {
        return this.getSection(y >> 4).getFullBlock(x, y & 0x0f, z, layer);
    }

    @Override
    public int[] getBlockState(int x, int y, int z, int layer) {
        return this.getSection(y >> 4).getBlockState(x, y & 0x0f, z, layer);
    }

    @Override
    public boolean setBlockAtLayer(int x, int y, int z, int layer, int blockId) {
        return this.setBlockAtLayer(x, y, z, layer, blockId, 0);
    }

    @Override
    public boolean setBlock(int x, int y, int z, int blockId) {
        return this.setBlock(x, y, z, blockId, 0);
    }

    @Override
    public Block getAndSetBlock(int x, int y, int z, Block block) {
        return getAndSetBlock(x, y, z, 0, block);
    }

    @Override
    public Block getAndSetBlock(int x, int y, int z, int layer, Block block) {
        int Y = y >> 4;
        try {
            setChanged();
            Block previous = this.getSection(Y).getAndSetBlock(x, y & 0x0f, z, layer, block);
            this.updateBorderBlockBits(x, y, z, layer, block.getId());
            return previous;
        } catch (ChunkException e) {
            this.materializeSectionIfEmpty(Y);
            Block previous = this.getSection(Y).getAndSetBlock(x, y & 0x0f, z, layer, block);
            this.updateBorderBlockBits(x, y, z, layer, block.getId());
            setChanged();
            return previous;
        } finally {
            removeInvalidTile(x, y, z);
        }
    }

    @Override
    public boolean setFullBlockId(int x, int y, int z, int fullId) {
        return this.setFullBlockId(x, y, z, 0, fullId);
    }

    @Override
    public boolean setFullBlockId(int x, int y, int z, int layer, int fullId) {
        int Y = y >> 4;
        try {
            if (fullId == 0 && canSkipEmptyAirWrite(Y)) return false;
            setChanged();
            boolean changed = this.getSection(Y).setFullBlockId(x, y & 0x0f, z, layer, fullId);
            this.updateBorderBlockBits(x, y, z, layer, fullId >> Block.DATA_BITS);
            return changed;
        } catch (ChunkException e) {
            this.materializeSectionIfEmpty(Y);
            boolean changed = this.getSection(Y).setFullBlockId(x, y & 0x0f, z, layer, fullId);
            this.updateBorderBlockBits(x, y, z, layer, fullId >> Block.DATA_BITS);
            setChanged();
            return changed;
        } finally {
            removeInvalidTile(x, y, z);
        }
    }

    @Override
    public boolean setBlock(int x, int y, int z, int blockId, int meta) {
        return this.setBlockAtLayer(x, y, z, 0, blockId, meta);
    }

    @Override
    public boolean setBlockAtLayer(int x, int y, int z, int layer, int blockId, int meta) {
        int Y = y >> 4;
        try {
            if (blockId == 0 && canSkipEmptyAirWrite(Y)) return false;
            setChanged();
            boolean changed = this.getSection(Y).setBlockAtLayer(x, y & 0x0f, z, layer, blockId, meta);
            this.updateBorderBlockBits(x, y, z, layer, blockId);
            return changed;
        } catch (ChunkException e) {
            this.materializeSectionIfEmpty(Y);
            boolean changed = this.getSection(Y).setBlockAtLayer(x, y & 0x0f, z, layer, blockId, meta);
            this.updateBorderBlockBits(x, y, z, layer, blockId);
            setChanged();
            return changed;
        } finally {
            removeInvalidTile(x, y, z);
        }
    }

    @Override
    public void setBlockId(int x, int y, int z, int id) {
        setBlockId(x, y, z, 0, id);
    }

    @Override
    public void setBlockId(int x, int y, int z, int layer, int id) {
        int Y = y >> 4;
        try {
            this.getSection(Y).setBlockId(x, y & 0x0f, z, layer, id);
            this.updateBorderBlockBits(x, y, z, layer, id);
            setChanged();
        } catch (ChunkException e) {
            this.materializeSectionIfEmpty(Y);
            this.getSection(Y).setBlockId(x, y & 0x0f, z, layer, id);
            this.updateBorderBlockBits(x, y, z, layer, id);
            setChanged();
        } finally {
            removeInvalidTile(x, y, z);
        }
    }

    @Override
    public int getBlockId(int x, int y, int z) {
        return getBlockId(x, y, z, 0);
    }

    @Override
    public int getBlockId(int x, int y, int z, int layer) {
        return this.getSection(y >> 4).getBlockId(x, y & 0x0f, z, layer);
    }

    @Override
    public int getBlockData(int x, int y, int z) {
        return getBlockData(x, y, z, 0);
    }

    @Override
    public int getBlockData(int x, int y, int z, int layer) {
        return this.getSection(y >> 4).getBlockData(x, y & 0x0f, z, layer);
    }

    @Override
    public void setBlockData(int x, int y, int z, int data) {
        setBlockData(x, y, z, 0, data);
    }

    @Override
    public void setBlockData(int x, int y, int z, int layer, int data) {
        int Y = y >> 4;
        try {
            this.getSection(Y).setBlockData(x, y & 0x0f, z, layer, data);
            setChanged();
        } catch (ChunkException e) {
            this.materializeSectionIfEmpty(Y);
            this.getSection(Y).setBlockData(x, y & 0x0f, z, layer, data);
            setChanged();
        } finally {
            removeInvalidTile(x, y, z);
        }
    }

    @Override
    public int getBlockSkyLight(int x, int y, int z) {
        return this.getSection(y >> 4).getBlockSkyLight(x, y & 0x0f, z);
    }

    @Override
    public void setBlockSkyLight(int x, int y, int z, int level) {
        int Y = y >> 4;
        boolean emptyFallbackEntered = false;
        try {
            ChunkSection section = this.getSection(Y);
            if (section != null && section.getClass() == EmptyChunkSection.class && level != 15) {
                emptyFallbackEntered = true;
                this.materializeSectionIfEmpty(Y);
                section = this.getSection(Y);
            }
            section.setBlockSkyLight(x, y & 0x0f, z, level);
            setChanged();
        } catch (ChunkException e) {
            if (emptyFallbackEntered) throw e;
            this.materializeSectionIfEmpty(Y);
            this.getSection(Y).setBlockSkyLight(x, y & 0x0f, z, level);
            setChanged();
        }
    }

    @Override
    public int getBlockLight(int x, int y, int z) {
        return this.getSection(y >> 4).getBlockLight(x, y & 0x0f, z);
    }

    @Override
    public void setBlockLight(int x, int y, int z, int level) {
        int Y = y >> 4;
        boolean emptyFallbackEntered = false;
        try {
            ChunkSection section = this.getSection(Y);
            if (section != null && section.getClass() == EmptyChunkSection.class && level != 0) {
                emptyFallbackEntered = true;
                this.materializeSectionIfEmpty(Y);
                section = this.getSection(Y);
            }
            section.setBlockLight(x, y & 0x0f, z, level);
            setChanged();
        } catch (ChunkException e) {
            if (emptyFallbackEntered) throw e;
            this.materializeSectionIfEmpty(Y);
            this.getSection(Y).setBlockLight(x, y & 0x0f, z, level);
            setChanged();
        }
    }

    @Override
    public void populateBlockLight() {
        LevelProvider providerTemp = this.getProvider();
        int minY = providerTemp == null ? 0 : providerTemp.getMinBlockY();
        int maxY = providerTemp == null ? 255 : providerTemp.getMaxBlockY();
        int sectionOffset = this.getSectionOffset();
        IntArrayFIFOQueue pending = new IntArrayFIFOQueue();
        for (int i = 0; i < this.sections.length; i++) {
            ChunkSection section = this.sections[i];
            if (section == null || section instanceof EmptyChunkSection) continue;
            int baseY = (i - sectionOffset) << 4;
            if (section.maybeHasLightSource()) {
                for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) for (int y = 0; y < 16; y++) {
                    if (baseY + y < minY || baseY + y > maxY) continue;
                    int light = Block.getBlockLight(section.getBlockId(x, y, z));
                    if (light > 0) section.setBlockLight(x, y, z, light);
                }
            }
            // A dark section has no wavefront. Keep saved cross-chunk light as seeds:
            // absence of a local emitter does not mean that the section is dark.
            byte[] lights = section.getLightArray();
            boolean lit = false;
            for (byte value : lights) {
                if (value != 0) { lit = true; break; }
            }
            if (!lit) continue;
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) for (int y = 0; y < 16; y++) {
                int worldY = baseY + y;
                if (worldY >= minY && worldY <= maxY && section.getBlockLight(x, y, z) > 1) {
                    pending.enqueue(((worldY - minY) << 8) | (z << 4) | x);
                }
            }
        }
        propagateBlockLight(pending, minY, maxY);
    }

    @Override
    public boolean isSectionEmpty(float fY) {
        return this.sections[this.getSectionOffset() + (int) fY] instanceof EmptyChunkSection;
    }

    @Override
    public ChunkSection getSection(float fY) {
        int y = (int) (this.getSectionOffset() + fY);
        if (y >= this.sections.length) {
            this.getProvider().getLevel().getServer().getLogger().logException(new ChunkException("Invalid section " + y + " in chunk " + this.getX() + ", " + this.getZ()));
            y = this.sections.length - 1;
        }
        return this.sections[y];
    }

    @Override
    public boolean setSection(float fY, ChunkSection section) {
        if (Arrays.equals(emptyIdArray, section.getIdArray()) && Arrays.equals(emptyDataArray, section.getDataArray())) {
            this.sections[this.getSectionOffset() + (int) fY] = EmptyChunkSection.bySectionY((int) fY);
        } else {
            this.sections[this.getSectionOffset() + (int) fY] = section;
        }
        this.borderBlockBits = null;
        setChanged();
        return true;
    }

    protected void setInternalSection(float fY, ChunkSection section) {
        this.sections[this.getSectionOffset() + (int) fY] = section;
        this.borderBlockBits = null;
        setChanged();
    }

    /**
     * 写入 LevelChunk 尾部的 border 列表：u8 数量 + 每列一字节，网络序 (z << 4) | x。
     * <p>
     * Writes the LevelChunk-tail border list: a u8 count then one (z << 4) | x byte per column.
     */
    public void writeBorderBlocks(BinaryStream stream) {
        long[] bits = this.getBorderBlockBits();
        int count = 0;
        for (long word : bits) {
            count += Long.bitCount(word);
        }
        if (count > 255) {
            count = 255;
        }
        stream.putByte((byte) count);
        int written = 0;
        for (int x = 0; x < 16 && written < count; x++) {
            for (int z = 0; z < 16 && written < count; z++) {
                int index = (x << 4) | z;
                if ((bits[index >>> 6] & (1L << (index & 63))) == 0) {
                    continue;
                }
                stream.putByte((byte) ((z << 4) | x));
                written++;
            }
        }
    }

    private long[] getBorderBlockBits() {
        long[] bits = this.borderBlockBits;
        if (bits == null) {
            bits = this.scanBorderBlockBits();
            this.borderBlockBits = bits;
        }
        return bits;
    }

    private long[] scanBorderBlockBits() {
        long[] bits = new long[4];
        ChunkSection[] sections = this.sections;
        if (sections == null) {
            return bits;
        }
        for (ChunkSection section : sections) {
            if (!mayContainBorderBlock(section)) {
                continue;
            }
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    int index = (x << 4) | z;
                    if ((bits[index >>> 6] & (1L << (index & 63))) != 0) {
                        continue;
                    }
                    for (int y = 0; y < 16; y++) {
                        if (section.getBlockId(x, y, z, 0) == BlockID.BORDER_BLOCK) {
                            bits[index >>> 6] |= 1L << (index & 63);
                            break;
                        }
                    }
                }
            }
        }
        return bits;
    }

    private boolean hasBorderBlockInColumn(int x, int z) {
        ChunkSection[] sections = this.sections;
        if (sections == null) {
            return false;
        }
        for (ChunkSection section : sections) {
            if (!mayContainBorderBlock(section)) {
                continue;
            }
            for (int y = 0; y < 16; y++) {
                if (section.getBlockId(x, y, z, 0) == BlockID.BORDER_BLOCK) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 位图未构建时忽略写入，已构建时按列维护。
     * <p>
     * Writes are ignored until the map is built, then applied per column.
     */
    private void updateBorderBlockBits(int x, int y, int z, int layer, int blockId) {
        if (layer != 0) {
            return;
        }
        long[] bits = this.borderBlockBits;
        if (bits == null) {
            return;
        }
        int index = ((x & 15) << 4) | (z & 15);
        int word = index >>> 6;
        long mask = 1L << (index & 63);
        if (blockId == BlockID.BORDER_BLOCK) {
            bits[word] |= mask;
        } else if ((bits[word] & mask) != 0 && !this.hasBorderBlockInColumn(x & 15, z & 15)) {
            bits[word] &= ~mask;
        }
    }

    private static boolean mayContainBorderBlock(ChunkSection section) {
        if (section == null || section.getClass() == EmptyChunkSection.class) {
            return false;
        }
        return !(section instanceof LevelDBChunkSection levelDbSection)
                || levelDbSection.mayContainBlockId(BlockID.BORDER_BLOCK);
    }

    @Override
    public boolean load() throws IOException {
        return this.load(true);
    }

    @Override
    public boolean load(boolean generate) throws IOException {
        return this.getProvider() != null && this.getProvider().getChunk(this.getX(), this.getZ(), true) != null;
    }

    @Override
    public byte[] getBlockIdArray(int layer) {
        ByteBuffer buffer = ByteBuffer.allocate(65536);
        for (int y = 0; y < SECTION_COUNT; y++) {
            buffer.put(this.getSection(y).getIdArray(layer));
        }
        return buffer.array();
    }

    @Override
    public byte[] getBlockDataArray(int layer) {
        ByteBuffer buffer = ByteBuffer.allocate(32768);
        for (int y = 0; y < SECTION_COUNT; y++) {
            buffer.put(this.getSection(y).getDataArray(layer));
        }
        return buffer.array();
    }

    @Override
    public byte[] getBlockSkyLightArray() {
        ByteBuffer buffer = ByteBuffer.allocate(32768);
        for (int y = 0; y < SECTION_COUNT; y++) {
            buffer.put(this.getSection(y).getSkyLightArray());
        }
        return buffer.array();
    }

    @Override
    public byte[] getBlockLightArray() {
        ByteBuffer buffer = ByteBuffer.allocate(32768);
        for (int y = 0; y < SECTION_COUNT; y++) {
            buffer.put(this.getSection(y).getLightArray());
        }
        return buffer.array();
    }

    @Override
    public ChunkSection[] getSections() {
        return sections;
    }

    @Override
    public short[] getHeightMapArray() {
        return this.heightMap;
    }

    @Override
    public LevelProvider getProvider() {
        return this.provider;
    }

    /*private boolean walk(ChunkSection section, Updater updater) {
        int offsetX = getX() << 4;
        int offsetZ = getZ() << 4;
        int offsetY = section.getY() << 4;
        boolean updated = false;
        for (int x = 0; x <= 0xF; x++) {
            for (int z = 0; z <= 0xF; z++) {
                for (int y = 0; y <= 0xF; y++) {
                    int[] state = section.getBlockState(x, y, z, 0);
                    updated |= updater.update(offsetX, offsetY, offsetZ, x, y, z, state[0], state[1]);
                }
            }
        }
        return updated;
    }


    @FunctionalInterface
    private interface Updater {
        boolean update(int offsetX, int offsetY, int offsetZ, int x, int y, int z, int blockId, int meta);
    }

    @RequiredArgsConstructor
    private class WallUpdater implements Updater {
        private final Level level;
        private final ChunkSection section;

        @Override
        public boolean update(int offsetX, int offsetY, int offsetZ, int x, int y, int z, int blockId, int meta) {
            if (blockId != BlockID.COBBLE_WALL) {
                return false;
            }

            //BlockWall blockWall = (BlockWall) Block.get(blockId, meta, level, offsetX + x, offsetY + y, offsetZ + z, 0); //layer check
            BlockWall blockWall = (BlockWall) Block.get(blockId, meta, level, offsetX + x, offsetY + y, offsetZ + z);
            if (blockWall.autoConfigureState()) {
                section.setBlockData(x, y, z, 0, blockWall.getDamage());
                return true;
            }

            return false;
        }
    }

    @RequiredArgsConstructor
    private class StemUpdater implements Updater {
        private final Level level;
        private final ChunkSection section;
        private final int stemId;
        private final int productId;

        @Override
        public boolean update(int offsetX, int offsetY, int offsetZ, int x, int y, int z, int blockId, int meta) {
            if (blockId != stemId) {
                return false;
            }

            for (BlockFace blockFace : BlockFace.Plane.HORIZONTAL) {
                int sideId = level.getBlockIdAt(
                        offsetX + x + blockFace.getXOffset(),
                        offsetY + y,
                        offsetZ + z + blockFace.getZOffset()
                );
                if (sideId == productId) {
                    Block blockStem = Block.get(blockId, meta, level, offsetX + x, offsetY + y, offsetZ + z, 0);
                    ((Faceable) blockStem).setBlockFace(blockFace);
                    section.setBlockData(x, y, z, 0, blockStem.getDamage());
                    return true;
                }
            }

            return false;
        }
    }

    private class GroupedUpdaters implements Updater {
        private final Updater[] updaters;

        public GroupedUpdaters(Updater... updaters) {
            this.updaters = updaters;
        }

        @Override
        public boolean update(int offsetX, int offsetY, int offsetZ, int x, int y, int z, int blockId, int meta) {
            for (Updater updater : updaters) {
                if (updater.update(offsetX, offsetY, offsetZ, x, y, z, blockId, meta)) {
                    return true;
                }
            }
            return false;
        }
    }*/
}
