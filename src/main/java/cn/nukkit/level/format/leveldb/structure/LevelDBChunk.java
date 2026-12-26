package cn.nukkit.level.format.leveldb.structure;

import cn.nukkit.block.Block;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.ChunkSection;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseChunk;
import cn.nukkit.level.format.generic.EmptyChunkSection;
import cn.nukkit.level.util.BitArrayVersion;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.ByteTag;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.utils.*;
import cn.nukkit.utils.nativeaccel.NukkitNative;
import cn.nukkit.utils.nativeaccel.NukkitNativeBackend;
import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.ByteOrder;
import java.util.*;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import static cn.nukkit.level.format.leveldb.LevelDBConstants.SUB_CHUNK_2D_SIZE;

public class LevelDBChunk extends BaseChunk {

    private ChunkState state;

    protected PalettedBlockStorage[] biomes3d;

    protected boolean subChunksDirty;
    protected boolean heightmapOrBiomesDirty;
    private LevelProvider storageSaveProvider;
    private int storageSaveX, storageSaveZ;
    private boolean preserveTerrainBlending;

    private final Lock writeLock = new ReentrantLock();

    private final DimensionData dimensionData;

    private List<PreservedEntityActor> preservedEntityActors = Collections.emptyList();

    public LevelDBChunk(@Nullable LevelProvider level, int chunkX, int chunkZ) {
        this(level, chunkX, chunkZ, new LevelDBChunkSection[0], new int[SUB_CHUNK_2D_SIZE], null, null, null, null, ChunkState.NEW);
    }

    public LevelDBChunk(@Nullable LevelProvider provider, int chunkX, int chunkZ, @NotNull ChunkSection[] sections,
                        @Nullable int[] heightmap, @Nullable byte[] biomes2d, @Nullable PalettedBlockStorage[] biomes3d,
                        @Nullable List<CompoundTag> entities, @Nullable List<CompoundTag> blockEntities, @NotNull ChunkState state) {
        this.provider = provider;
        this.setPosition(chunkX, chunkZ);
        this.storageSaveProvider = provider;
        this.storageSaveX = chunkX;
        this.storageSaveZ = chunkZ;

        this.dimensionData = super.getChunkDimensionData();
        int minSectionY = this.dimensionData.getMinSectionY();
        int maxSectionY = this.dimensionData.getMaxSectionY();
        this.sections = new ChunkSection[maxSectionY - minSectionY + 1];
        for (int i = minSectionY; i <= maxSectionY; i++) {
            int sectionsY = i + this.dimensionData.getSectionOffset();
            if (sectionsY >= sections.length || sections[sectionsY] == null) {
                // 缺失 sub-chunk 用共享空单例，首次写入经 BaseChunk 的 ChunkException 路径物化为真实 section
                // Missing sub-chunks share an empty singleton; first write materializes a real section via BaseChunk's ChunkException path
                this.sections[sectionsY] = EmptyChunkSection.bySectionY(i);
            } else {
                ChunkSection section = sections[sectionsY];
                if (section instanceof LevelDBChunkSection levelDBSection) {
                    levelDBSection.setParent(this);
                }
                this.sections[sectionsY] = section;
            }
        }

        this.heightMap = new short[SUB_CHUNK_2D_SIZE];
        if (heightmap != null && heightmap.length == SUB_CHUNK_2D_SIZE) {
            for (int i=0; i<heightmap.length; i++) {
                this.heightMap[i] = (short) heightmap[i];
            }
        } else {
            Arrays.fill(this.heightMap, (short) this.dimensionData.getMaxHeight());
        }

        if (biomes2d != null && biomes2d.length == SUB_CHUNK_2D_SIZE) {
            this.biomes = biomes2d;
        } else {
            this.biomes = new byte[SUB_CHUNK_2D_SIZE];
        }
        this.biomes3d = completeBiomeSections(biomes3d);

        this.NBTentities = entities;
        this.NBTtiles = blockEntities;

        this.state = state;
    }

    public void setNbtBlockEntities(List<CompoundTag> blockEntities) {
        this.NBTtiles = blockEntities;
    }

    public void setNbtEntities(List<CompoundTag> entities) {
        this.NBTentities = entities;
    }

    /**
     * Returns Bedrock actor records that were read from modern LevelDB entity storage but were not converted into
     * live Nukkit entities. These records are written back unchanged so unsupported addon/future entities are not
     * silently removed during a normal chunk save.
     *
     * @return immutable list of preserved raw actor records
     */
    public List<PreservedEntityActor> getPreservedEntityActors() {
        return this.preservedEntityActors;
    }

    /**
     * Stores raw Bedrock actor records that should survive the chunk lifecycle even though Nukkit cannot load them
     * as entities. The list is defensively copied to keep the chunk-owned preserve set stable until the next save.
     *
     * @param preservedEntityActors raw actor records to write back with the chunk, or {@code null} to clear them
     */
    public void setPreservedEntityActors(List<PreservedEntityActor> preservedEntityActors) {
        this.preservedEntityActors = preservedEntityActors == null ? Collections.emptyList() : List.copyOf(preservedEntityActors);
    }

    /**
     * Raw Bedrock actor payload that Nukkit cannot load yet but should not delete.
     */
    public static final class PreservedEntityActor {

        private final byte[] storageKey;
        private final byte[] rawNbt;

        public PreservedEntityActor(byte[] storageKey, byte[] rawNbt) {
            this.storageKey = Arrays.copyOf(storageKey, storageKey.length);
            this.rawNbt = Arrays.copyOf(rawNbt, rawNbt.length);
        }

        public byte[] getStorageKey() {
            return this.storageKey;
        }

        public byte[] getRawNbt() {
            return this.rawNbt;
        }
    }

    @Override
    public DimensionData getChunkDimensionData() {
        return this.dimensionData;
    }

    @Override
    public int getSectionOffset() {
        return this.dimensionData.getSectionOffset();
    }

    /** Whether the dimension captured by this chunk has a fixed section offset. */
    public boolean hasStableSectionOffset() {
        return this.dimensionData.getClass() == DimensionData.class
                || this.dimensionData == DimensionData.LEGACY_DIMENSION;
    }

    public void setState(@NotNull ChunkState state) {
        this.state = state;
    }

    public ChunkState getState() {
        return state;
    }

    @Override
    public boolean isGenerated() {
        return this.state.ordinal() >= ChunkState.GENERATED.ordinal();
    }

    @Override
    public void setGenerated() {
        this.setGenerated(true);
    }

    @Override
    public void setGenerated(boolean value) {
        if (this.isGenerated() == value) {
            return;
        }
        this.setChanged();

        if (value) {
            if (this.state.ordinal() < ChunkState.GENERATED.ordinal()) {
                this.setState(ChunkState.GENERATED);
            }
        } else if (this.state.ordinal() >= ChunkState.GENERATED.ordinal()) {
            this.setState(ChunkState.NEW);
        }
    }

    @Override
    public int[] getBiomeColorArray() {
        return new int[0];
    }

    @Override
    public boolean isPopulated() {
        return this.state.ordinal() >= ChunkState.POPULATED.ordinal();
    }

    @Override
    public void setPopulated() {
        this.setPopulated(true);
    }

    @Override
    public void setPopulated(boolean value) {
        if (this.isPopulated() == value) {
            return;
        }
        this.setChanged();

        if (value) {
            if (this.state.ordinal() < ChunkState.POPULATED.ordinal()) {
                this.setState(ChunkState.POPULATED);
            }
        } else if (this.state.ordinal() >= ChunkState.POPULATED.ordinal()) {
            this.setState(ChunkState.GENERATED);
        }
    }

    @Override
    public CompoundTag saveStructureState() {
        // Bedrock 的子区块记录不含方块光，重载 FINISHED 区块也不会再次补光。
        // Bedrock subchunks omit block light, and FINISHED chunks skip the initial light pass on load.
        CompoundTag state = super.saveStructureState();
        if (!isLightPopulated()) return state;
        CompoundTag lights = new CompoundTag();
        for (ChunkSection section : sections) {
            if (!(section instanceof LevelDBChunkSection)) continue;
            byte[] data = section.getLightArray();
            if (data != EmptyChunkSection.EMPTY_LIGHT_ARR && !Utils.isByteArrayEmpty(data)) {
                lights.putByteArray(Integer.toString(section.getY()), data.clone());
            }
        }
        if (!lights.isEmpty()) state.putCompound("BlockLight", lights);
        return state;
    }

    @Override
    public void loadStructureState(CompoundTag state) {
        super.loadStructureState(state);
        CompoundTag lights = state.getCompound("BlockLight");
        if (lights.isEmpty()) return;
        for (int i = 0; i < sections.length; i++) {
            int y = i - getSectionOffset();
            String key = Integer.toString(y);
            if (!lights.contains(key)) continue;
            byte[] data = lights.getByteArray(key);
            if (data.length != EmptyChunkSection.EMPTY_LIGHT_ARR.length) {
                throw new ChunkException("Invalid block light length for section " + y);
            }
            if (sections[i] instanceof EmptyChunkSection) {
                LevelDBChunkSection air = new LevelDBChunkSection(this, y);
                air.hasSkyLight = dimensionData.getDimensionId() == Level.DIMENSION_OVERWORLD;
                sections[i] = air;
            }
            LevelDBChunkSection section = (LevelDBChunkSection) sections[i];
            section.blockLight = data;
            section.hasBlockLight = true;
        }
    }

    @Override
    public boolean isLightPopulated() {
        return this.state == ChunkState.FINISHED;
    }

    @Override
    public void setLightPopulated(boolean value) {
        if (this.isLightPopulated() == value) {
            return;
        }
        this.setChanged();

        if (value) {
            this.setState(ChunkState.FINISHED);
        } else if (this.state == ChunkState.FINISHED) {
            this.setState(ChunkState.POPULATED);
        }
    }

    @Override
    public void setBiomeIdArray(byte[] biomeIdArray) {
        super.setBiomeIdArray(biomeIdArray);
        if (this.has3dBiomes()) {
            this.convertBiomesTo3d(biomeIdArray);
        }
        this.setHeightmapOrBiomesDirty();
    }

    @Override
    public void initializeBiomeColumns(byte[] columns) {
        if (getClass() != LevelDBChunk.class) {
            super.initializeBiomeColumns(columns);
            return;
        }
        super.setBiomeIdArray(columns);
        this.convertBiomesTo3d(columns);
        this.setHeightmapOrBiomesDirty();
    }

    @Override
    public boolean has3dBiomes() {
        return this.biomes3d != null && this.biomes3d.length > 0;
    }

    @Override
    public PalettedBlockStorage getBiomeStorage(int y) {
        if (!this.has3dBiomes()) {
            throw new IllegalStateException("Chunk does not have 3D biomes");
        }

        int index = Math.max(0, Math.min(y + this.getSectionOffset(), this.biomes3d.length - 1));
        return this.biomes3d[index];
    }

    @Override
    public int getBiomeId(int x, int y, int z) {
        if (this.has3dBiomes()) {
            y = Math.max(this.dimensionData.getMinHeight(), Math.min(y, this.dimensionData.getMaxHeight()));
            return this.getBiomeStorage(y >> 4).getBlock(x, y & 0xf, z);
        }
        return super.getBiomeId(x, z);
    }

    @Override
    public int getBiomeId(int x, int z) {
        if (!this.has3dBiomes()) return super.getBiomeId(x, z);
        int height = this.heightMap[(z << 4) | x] & 0xffff;
        // 未生成高度图时，最高层仍是地表群系，Y=0 则可能位于洞穴。
        // Before the heightmap exists, the top layer retains the surface biome even above caves.
        int y = height == 0 ? this.dimensionData.getMaxHeight() : this.dimensionData.getMinHeight() + height - 1;
        return this.getBiomeId(x, y, z);
    }

    @Override
    public void setBiomeId(int x, int y, int z, int biomeId) {
        if (y < this.dimensionData.getMinHeight() || y > this.dimensionData.getMaxHeight()) {
            return;
        }
        if (!this.has3dBiomes()) {
            this.convertBiomesTo3d(this.biomes);
        }
        this.getBiomeStorage(y >> 4).setBlock(x, y & 0xf, z, biomeId);
        this.setHeightmapOrBiomesDirty();
        this.setChanged();
    }

    @Override
    public void setBiomeId(int x, int z, int biomeId)  {
        // 旧插件可能只覆写单格写入。/ Legacy plugins may override only the single-cell setter.
        if (getClass() != LevelDBChunk.class) {
            for (int y = dimensionData.getMinHeight(); y <= dimensionData.getMaxHeight(); y++) {
                this.setBiomeId(x, y, z, biomeId);
            }
            return;
        }
        if (!this.has3dBiomes()) {
            this.convertBiomesTo3d(this.biomes);
        }
        super.setBiomeId(x, z, biomeId);
        this.setHeightmapOrBiomesDirty();
        for (int i = 0; i < this.biomes3d.length; i++) {
            PalettedBlockStorage storage = this.getBiomeStorage(i - this.getSectionOffset());
            for (int y = 0; y < 16; y++) {
                storage.setBlock(x, y, z, biomeId);
            }
        }
    }

    @Override
    public void setBiomeId(int x, int y, int z, byte biomeId) {
        this.setBiomeId(x, y, z, biomeId & 0xff);
    }

    @Override
    public void setBiomeId(int x, int z, byte biomeId) {
        this.setBiomeId(x, z, biomeId & 0xff);
    }

    @Override
    public void setBiome(int x, int y, int z, cn.nukkit.level.biome.Biome biome) {
        this.setBiomeId(x, y, z, biome.getId());
    }

    @Override
    public void setBiome(int x, int z, cn.nukkit.level.biome.Biome biome) {
        setBiomeId(x, z, biome.getId());
    }

    protected void convertBiomesTo3d(byte[] biomes) {
        this.biomes3d = completeBiomeSections(new PalettedBlockStorage[]{PalettedBlockStorage.fromBiomeColumns(biomes)});
    }

    // 插件可以省略或复用调色板。首次写入前就要隔离各段，避免读取顺序影响结果。
    // Resolve omitted or reused plugin palettes before the first edit so reads cannot depend on edit order.
    private PalettedBlockStorage[] completeBiomeSections(PalettedBlockStorage[] source) {
        if (source == null || source.length == 0) return source;
        PalettedBlockStorage[] result = Arrays.copyOf(source, this.sections.length);
        for (int i = 0; i < result.length; i++) {
            if (result[i] == null) {
                result[i] = i == 0 ? PalettedBlockStorage.createWithDefaultState(BitArrayVersion.V0, 0)
                        : result[i - 1].copy();
                continue;
            }
            for (int previous = 0; previous < i; previous++) {
                if (result[i] != result[previous]) continue;
                result[i] = result[i].copy();
                break;
            }
        }
        return result;
    }

    public void setBiomes3d(PalettedBlockStorage[] biomes3d) {
        if ((biomes3d == null || biomes3d.length == 0) && has3dBiomes()) {
            this.biomes = getBiomeIdArray();
        }
        this.biomes3d = completeBiomeSections(biomes3d);
        this.setHeightmapOrBiomesDirty();
        this.setChanged();
    }

    public void setBiomes3d(int y, PalettedBlockStorage biomes3d) {
        int index = y + this.getSectionOffset();
        if (index < 0 || index >= this.sections.length) return;
        if (!this.has3dBiomes()) {
            this.convertBiomesTo3d(this.biomes);
        }

        this.biomes3d[index] = biomes3d;
        setBiomes3d(this.biomes3d);
    }

    @Override
    public int getBlockSkyLight(int x, int y, int z) {
        ChunkSection section0 = this.getSection(y >> 4);
        if (!(section0 instanceof LevelDBChunkSection)) {
            // 共享空 section 无灯光数据：无天光维度为 0，主世界按高度图推导（地上 15）
            // Shared empty singleton holds no light: 0 in sky-less dimensions, heightmap-derived in the overworld
            if (this.dimensionData.getDimensionId() != Level.DIMENSION_OVERWORLD) {
                return 0;
            }
            int height = this.getHighestBlockAt(x, z);
            if (height < y) {
                return 15;
            }
            return height == y && Block.isBlockTransparentById(this.getBlockId(x, y, z)) ? 15 : 0;
        }

        LevelDBChunkSection section = (LevelDBChunkSection) section0;
        if (section.skyLight != null) {
            return section.getBlockSkyLight(x, y & 0x0f, z);
        } else if (!section.hasSkyLight) {
            return 0;
        } else {
            int height = this.getHighestBlockAt(x, z);
            if (height < y) {
                return 15;
            } else if (height == y) {
                return Block.isBlockTransparentById(this.getBlockId(x, y, z)) ? 15 : 0;
            } else {
                return section.getBlockSkyLight(x, y & 0x0f, z);
            }
        }
    }

    @Override
    public int getBlockLight(int x, int y, int z) {
        ChunkSection section0 = this.getSection(y >> 4);

        if (!(section0 instanceof LevelDBChunkSection section)) {
            return section0.getBlockLight(x, y & 0x0f, z);
        }

        if (section.blockLight != null) {
            return section.getBlockLight(x, y & 0x0f, z);
        } else if (!section.hasBlockLight) {
            return 0;
        } else {
            return section.getBlockLight(x, y & 0x0f, z);
        }

    }

    @Override
    public void setHeightMap(int x, int z, int value) {
        super.setHeightMap(x, z, value);

        this.setHeightmapOrBiomesDirty();
        this.setChanged();
    }

    public void onSubChunkBlockChanged(LevelDBChunkSection subChunk, int x, int y, int z, int layer, int previousId, int newId) {
        assert previousId != newId;

        this.subChunksDirty = true;

        /*if (layer != 0) {
            return;
        }

        int previousBlockId = previousId >> Block.DATA_BITS;
        int newBlockId = newId >> Block.DATA_MASK;
        if (previousBlockId == newBlockId) {
            return;
        }

        boolean lightBlocking = Block.lightBlocking[newBlockId];
        if (lightBlocking == Block.lightBlocking[previousBlockId]) {
            return;
        }

        if (lightBlocking) {
            int height = getHeightMap(x, z);
            int worldY = (subChunk.getY() << 4) | y;
            if (height <= worldY) {
                setHeightMap(x, z, worldY + 1);
            }
        } else {
            int subChunkY = subChunk.getY();
            int worldY = (subChunkY << 4) | y;
            int height = getHeightMap(x, z);
            if (height == (worldY + 1)) {
                for (int localY = y; localY >= 0; localY--) {
                    *//*if (!Block.lightBlocking[subChunk.getBlockId(0, x, localY, z)]) {
                        continue;
                    }*//*
                    this.setHeightMap(x, z, ((subChunkY << 4) | localY) + 1);
                    return;
                }

                // thread safe?
                boolean hasColumn = false;
                SUB_CHUNKS:
                for (int chunkY = subChunkY - 1; chunkY >= 0; chunkY--) {
                    ChunkSection section = this.getSection(chunkY);
                    for (int localY = 15; localY >= 0; localY--) {
                        *//*if (!Block.lightBlocking[section.getBlockId(0, x, localY, z)]) {
                            continue;
                        }*//*
                        this.setHeightMap(x, z, ((chunkY << 4) | localY) + 1);
                        hasColumn = true;
                        break SUB_CHUNKS;
                    }
                }

                if (!hasColumn) {
                    this.setHeightMap(x, z, 0);
                }
            }
        }*/
    }

    /** Main-thread save admission also detects relocation through final setX/setZ methods. */
    public void prepareStorageSave() {
        if (this.storageSaveProvider != this.provider || this.storageSaveX != this.getX() || this.storageSaveZ != this.getZ()) {
            this.setAllSubChunksDirty();
            this.setHeightmapOrBiomesDirty();
            this.preserveTerrainBlending = false;
            this.storageSaveProvider = this.provider;
            this.storageSaveX = this.getX();
            this.storageSaveZ = this.getZ();
        }
    }

    public void preserveTerrainBlending() {
        this.preserveTerrainBlending = true;
    }

    public boolean shouldPreserveTerrainBlending() {
        return this.preserveTerrainBlending;
    }

    public boolean isSubChunksDirty() {
        return this.subChunksDirty;
    }

    public void setAllSubChunksDirty() {
        this.subChunksDirty = true;

        for (ChunkSection chunkSection : this.sections) {
            if (chunkSection != null) {
                chunkSection.setDirty();
            }
        }
    }

    public boolean isHeightmapOrBiomesDirty() {
        return this.heightmapOrBiomesDirty;
    }

    public void setHeightmapOrBiomesDirty() {
        this.heightmapOrBiomesDirty = true;
    }

    @Override
    @Deprecated
    public byte[] toFastBinary() {
        CompoundTag chunk = chunkNBT();

        try {
            return NBTIO.write(chunk, ByteOrder.BIG_ENDIAN);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    @Deprecated
    public byte[] toBinary() {
        CompoundTag chunk = chunkNBT();

        try {
            return Zlib.deflate(NBTIO.write(chunk, ByteOrder.BIG_ENDIAN), 7);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private CompoundTag chunkNBT() {
        CompoundTag nbt = this.getNBT().copy();
        nbt.remove("BiomeColors");

        nbt.putInt("xPos", this.getX());
        nbt.putInt("zPos", this.getZ());

        ListTag<CompoundTag> sectionList = new ListTag<>("Sections");
        for (ChunkSection section : this.getSections()) {
            if (section instanceof EmptyChunkSection) {
                continue;
            }
            CompoundTag s = new CompoundTag();
            s.putByte("Y", (section.getY()));
            s.putByteArray("Blocks", section.getIdArray());
            s.putByteArray("Data", section.getDataArray());
            s.putByteArray("BlockLight", section.getLightArray());
            s.putByteArray("SkyLight", section.getSkyLightArray());
            sectionList.add(s);
        }
        nbt.putList(sectionList);

        nbt.putByteArray("Biomes", this.getBiomeIdArray());

        int[] heightInts = new int[256];
        short[] heightBytes = this.getHeightMapArray();
        for (int i = 0; i < heightInts.length; i++) {
            heightInts[i] = heightBytes[i] & 0xFF;
        }
        nbt.putIntArray("HeightMap", heightInts);

        ArrayList<CompoundTag> entities = new ArrayList<>();
        for (Entity entity : this.getEntities().values()) {
            if (entity.canBeSavedWithChunk() && !entity.closed) {
                entity.saveNBT();
                entities.add(entity.namedTag);
            }
        }

        ListTag<CompoundTag> entityListTag = new ListTag<>("Entities");
        entityListTag.setAll(entities);
        nbt.putList(entityListTag);

        ArrayList<CompoundTag> tiles = new ArrayList<>();
        for (BlockEntity blockEntity : this.getBlockEntities().values()) {
            if (blockEntity.canSaveToStorage()) {
                blockEntity.saveNBT();
                tiles.add(blockEntity.namedTag);
            }
        }
        tiles.addAll(this.getUnknownTiles()); // preserve unknown/unconstructable tiles verbatim
        ListTag<CompoundTag> tileListTag = new ListTag<>("TileEntities");
        tileListTag.setAll(tiles);
        nbt.putList(tileListTag);

        Set<BlockUpdateEntry> entries = this.provider.getLevel().getPendingBlockUpdates(this);
        if (entries != null) {
            ListTag<CompoundTag> tileTickTag = new ListTag<>("TileTicks");
            long totalTime = this.provider.getLevel().getCurrentTick();

            for (BlockUpdateEntry entry : entries) {
                CompoundTag entryNBT = new CompoundTag()
                        .putString("i", entry.block.getSaveId())
                        .putInt("x", entry.pos.getFloorX())
                        .putInt("y", entry.pos.getFloorY())
                        .putInt("z", entry.pos.getFloorZ())
                        .putInt("t", (int) (entry.delay - totalTime))
                        .putInt("p", entry.priority);
                tileTickTag.add(entryNBT);
            }

            nbt.putList(tileTickTag);
        }

        BinaryStream extraData = new BinaryStream();
        Map<Integer, Integer> extraDataArray = this.getBlockExtraDataArray();
        extraData.putInt(extraDataArray.size());
        for (Map.Entry<Integer, Integer> entry : extraDataArray.entrySet()) {
            extraData.putInt(entry.getKey());
            extraData.putShort(entry.getValue());
        }
        nbt.putByteArray("ExtraData", extraData.getBuffer());

        CompoundTag chunk = new CompoundTag("");
        chunk.putCompound("Level", nbt);
        return chunk;
    }

    private CompoundTag getNBT() {
        CompoundTag tag = new CompoundTag();
        tag.put("LightPopulated", new ByteTag("LightPopulated", (byte) (this.isLightPopulated() ? 1 : 0)));
        tag.put("V", new ByteTag("V", (byte) 1));
        tag.put("TerrainGenerated", new ByteTag("TerrainGenerated", (byte) (this.isGenerated() ? 1 : 0)));
        tag.put("TerrainPopulated", new ByteTag("TerrainPopulated", (byte) (this.isPopulated() ? 1 : 0)));
        return tag;
    }

    @Override
    public boolean compress() {
        boolean result = super.compress();
        for (ChunkSection section : this.getSections()) {
            if (section instanceof LevelDBChunkSection && !section.isEmpty()) {
                result |= section.compress();
            }
        }
        return result;
    }

    @Override
    public BaseChunk clone() {
        LevelDBChunk chunk = (LevelDBChunk) super.clone();

        for (int i = 0; i < chunk.sections.length; i++) {
            ChunkSection section = chunk.sections[i];
            if (section == null) {
                continue;
            }
            if (section instanceof LevelDBChunkSection levelDBSection) {
                levelDBSection.setParent(chunk);
            }
        }

        if (this.has3dBiomes()) {
            PalettedBlockStorage[] biomes = new PalettedBlockStorage[this.biomes3d.length];
            for (int i = 0; i < this.biomes3d.length; i++) {
                biomes[i] = this.biomes3d[i] == null ? null : this.biomes3d[i].copy();
            }
            chunk.biomes3d = biomes;
        }

        return chunk;
    }

    @Override
    public LevelDBChunk cloneForChunkSending() {
        LevelDBChunk chunk = (LevelDBChunk) super.cloneForChunkSending();

        for (int i = 0; i < chunk.sections.length; i++) {
            ChunkSection section = chunk.sections[i];
            if (section == null) {
                continue;
            }
            if (section instanceof LevelDBChunkSection levelDBSection) {
                levelDBSection.setParent(chunk);
            }
        }

        if (this.has3dBiomes()) {
            PalettedBlockStorage[] biomes = new PalettedBlockStorage[this.biomes3d.length];
            for (int i = 0; i < this.biomes3d.length; i++) {
                PalettedBlockStorage storage = this.biomes3d[i];
                if (storage != null) {
                    biomes[i] = storage.copy();
                }
            }
            chunk.biomes3d = biomes;
        }

        return chunk;
    }

    @SuppressWarnings("unused")
    public static LevelDBChunk getEmptyChunk(int chunkX, int chunkZ) {
        return getEmptyChunk(chunkX, chunkZ, null);
    }

    public static LevelDBChunk getEmptyChunk(int chunkX, int chunkZ, LevelProvider provider) {
        return new LevelDBChunk(provider, chunkX, chunkZ);
    }

    protected static int index2d(int x, int z) {
        int index = (z << 4) | x;
        if (index < 0 || index >= SUB_CHUNK_2D_SIZE) {
            throw new IllegalArgumentException("Invalid index: " + x + ", " + z );
        }
        return index;
    }

    @Override
    public boolean setSection(float fY, ChunkSection section) {
        // BaseChunk checks deprecated legacy arrays, which paletted sections always expose
        // as empty. Inspect the actual storages before binding a replacement instead.
        boolean changed;
        if (section instanceof LevelDBChunkSection) {
            this.setInternalSection(fY, section.isEmpty() ? EmptyChunkSection.bySectionY((int) fY) : section);
            changed = true;
        } else {
            changed = super.setSection(fY, section);
        }
        this.subChunksDirty = true;
        ChunkSection installed = this.getSection(fY);
        if (installed instanceof LevelDBChunkSection levelDBSection) {
            levelDBSection.setParent(this);
            levelDBSection.setDirty();
        }
        return changed;
    }

    @Override
    protected void setInternalSection(float fY, ChunkSection section) {
        if (section instanceof LevelDBChunkSection) {
            ((LevelDBChunkSection) section).setParent(this);
        }
        // Readers may write as soon as the section slot is visible. Its dirty
        // callback must already know the owning chunk before publication.
        super.setInternalSection(fY, section);
        this.subChunksDirty = true;
    }

    @Override
    protected ChunkSection materializeSection(int sectionY) {
        // 空 section 首写物化：无需 provider，天光语义与磁盘加载路径一致
        // Materialize on first write into an empty section: no provider needed,
        // sky-light semantics matching the disk-loaded path
        return new LevelDBChunkSection(sectionY, null, this.dimensionData.getDimensionId() == Level.DIMENSION_OVERWORLD);
    }

    public Lock writeLock() {
        return this.writeLock;
    }

    private static final class LightNativeScratch {
        boolean inUse;
        final byte[] palLut = new byte[4096];
        final byte[] lightIo = new byte[2048];
        final int[] top256 = new int[256];
        final int[] nextLight256 = new int[256];
        final int[] nextDecrease256 = new int[256];
        final int[] zeroTop256 = new int[256];
        final long[] unresolved4 = new long[4];
        final int[] heights256 = new int[256];
    }

    private static final ThreadLocal<LightNativeScratch> LIGHT_NATIVE_SCRATCH =
            ThreadLocal.withInitial(LightNativeScratch::new);

    @Override
    public void recalculateHeightMap() {
        if (!NukkitNative.isChunkEnabled() || getClass() != LevelDBChunk.class) {
            super.recalculateHeightMap();
            return;
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null) {
            super.recalculateHeightMap();
            return;
        }
        int minY = 0;
        int maxY = 255;
        LevelProvider providerTemp = this.provider;
        if (providerTemp != null) {
            Level levelTemp = providerTemp.getLevel();
            if (levelTemp != null) {
                minY = levelTemp.getMinBlockY();
                maxY = levelTemp.getMaxBlockY();
            }
        }
        int heightMapOffset = providerTemp == null ? 0 : providerTemp.getMinBlockY();
        int minSecY = minY >> 4;
        int maxSecY = maxY >> 4;
        LightNativeScratch tl = LIGHT_NATIVE_SCRATCH.get();
        boolean borrowed = !tl.inUse;
        LightNativeScratch sc = borrowed ? tl : new LightNativeScratch();
        if (borrowed) {
            sc.inUse = true;
        }
        try {
            Arrays.fill(sc.unresolved4, -1L);
            Arrays.fill(sc.heights256, minY);
            int remaining = 256;
            for (int secY = maxSecY; secY >= minSecY && remaining > 0; secY--) {
                ChunkSection sec = this.getSection(secY);
                if (sec == null || sec instanceof EmptyChunkSection) {
                    continue;
                }
                if (sec.getClass() != LevelDBChunkSection.class) {
                    super.recalculateHeightMap();
                    return;
                }
                int secBaseY = secY << 4;
                int loY = Math.max(0, minY - secBaseY);
                int hiY = Math.min(15, maxY - secBaseY);
                int nextRem = ((LevelDBChunkSection) sec).scanHeightMapSectionNative(
                        backend, secBaseY, loY, hiY, sc.palLut, sc.unresolved4, sc.heights256);
                if (nextRem < 0) {
                    super.recalculateHeightMap();
                    return;
                }
                remaining = nextRem;
            }
            for (int col = 0; col < 256; col++) {
                this.heightMap[col] = (short) (sc.heights256[col] - heightMapOffset);
            }
            this.setChanged();
        } finally {
            if (borrowed) {
                sc.inUse = false;
            }
        }
    }

    @Override
    public void populateSkyLight() {
        if (!NukkitNative.isChunkEnabled() || getClass() != LevelDBChunk.class) {
            super.populateSkyLight();
            return;
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null) {
            super.populateSkyLight();
            return;
        }
        LevelProvider providerTemp = this.getProvider();
        int minY = providerTemp == null ? 0 : providerTemp.getMinBlockY();
        int maxY = providerTemp == null ? 255 : providerTemp.getMaxBlockY();
        if (minY > maxY) {
            return;
        }
        int minSecY = minY >> 4;
        int maxSecY = maxY >> 4;
        int secCount = maxSecY - minSecY + 1;
        if (secCount <= 0 || secCount > 63) {
            super.populateSkyLight();
            return;
        }
        for (int secY = maxSecY; secY >= minSecY; secY--) {
            ChunkSection sec = this.getSection(secY);
            if (sec == null || sec.getClass() == EmptyChunkSection.class) {
                continue;
            }
            if (sec.getClass() != LevelDBChunkSection.class
                    || !((LevelDBChunkSection) sec).canPopulateSkyLightSectionNative()) {
                super.populateSkyLight();
                return;
            }
        }
        LightNativeScratch tl = LIGHT_NATIVE_SCRATCH.get();
        boolean borrowed = !tl.inUse;
        LightNativeScratch sc = borrowed ? tl : new LightNativeScratch();
        if (borrowed) {
            sc.inUse = true;
        }
        try {
            int[] top = sc.top256;
            for (int z = 0; z < 16; z++) {
                int row = z << 4;
                for (int x = 0; x < 16; x++) {
                    top[row | x] = this.getHeightMap(x, z) - 1;
                }
            }
            Arrays.fill(sc.nextLight256, 15);
            Arrays.fill(sc.nextDecrease256, 0);
            Arrays.fill(sc.zeroTop256, Integer.MIN_VALUE);
            byte[][] staged = new byte[secCount][];
            for (int secY = maxSecY; secY >= minSecY; secY--) {
                int secBottom = secY << 4;
                int localLo = Math.max(0, minY - secBottom);
                int localHi = Math.min(15, maxY - secBottom);
                if (localLo > localHi) {
                    continue;
                }
                ChunkSection sec = this.getSection(secY);
                int status;
                if (sec == null || sec.getClass() == EmptyChunkSection.class) {
                    sc.palLut[0] = LevelDBChunkSection.airSkyLightAttenuation();
                    Arrays.fill(sc.lightIo, (byte) 0xFF);
                    status = backend.chunkPopulateSkyLight(
                            null, 0, 0, 0,
                            true, true,
                            sc.palLut, 1,
                            top, secBottom, localLo, localHi,
                            sc.nextLight256, sc.nextDecrease256, sc.zeroTop256,
                            sc.lightIo);
                    if (status < 0 || (status & 1) != 0) {
                        super.populateSkyLight();
                        return;
                    }
                } else {
                    status = ((LevelDBChunkSection) sec).stageSkyLightSectionNative(
                            backend, sc.palLut, top,
                            secBottom, localLo, localHi,
                            sc.nextLight256, sc.nextDecrease256, sc.zeroTop256, sc.lightIo);
                    if (status < 0) {
                        super.populateSkyLight();
                        return;
                    }
                    if ((status & 2) != 0) {
                        staged[secY - minSecY] = sc.lightIo.clone();
                    }
                }
            }
            boolean modified = false;
            for (int secY = maxSecY; secY >= minSecY; secY--) {
                byte[] data = staged[secY - minSecY];
                if (data != null) {
                    ((LevelDBChunkSection) this.getSection(secY)).commitNativeSkyLight(data);
                    modified = true;
                }
            }
            int zeroColumns = 0;
            int maxZeroTopY = Integer.MIN_VALUE;
            int minZeroTopY = Integer.MAX_VALUE;
            int[] zt = sc.zeroTop256;
            for (int col = 0; col < 256; col++) {
                int y = zt[col];
                if (y != Integer.MIN_VALUE) {
                    zeroColumns++;
                    if (y > maxZeroTopY) maxZeroTopY = y;
                    if (y < minZeroTopY) minZeroTopY = y;
                }
            }
            if (zeroColumns > 0) {
                int topZeroSecY = maxZeroTopY >> 4;
                for (int secY = topZeroSecY; secY >= minSecY; --secY) {
                    int secBottom = secY << 4;
                    int localLow = Math.max(0, minY - secBottom);
                    int secTop = secBottom + 15;
                    ChunkSection sec = this.getSection(secY);
                    if (zeroColumns == 256 && minZeroTopY >= secTop && localLow == 0) {
                        if (sec != null && sec.getClass() == LevelDBChunkSection.class) {
                            LevelDBChunkSection ldbSec = (LevelDBChunkSection) sec;
                            if (ldbSec.isImplicitZeroSkyLight()) {
                                continue;
                            }
                            ldbSec.fillSkyLightZero();
                            modified = true;
                        } else if (sec == null || sec instanceof EmptyChunkSection) {
                            this.setBlockSkyLight(0, secBottom, 0, 0);
                            sec = this.getSection(secY);
                            if (sec != null && sec.getClass() == LevelDBChunkSection.class) {
                                ((LevelDBChunkSection) sec).fillSkyLightZero();
                            }
                            modified = true;
                        } else {
                            for (int lz = 0; lz < 16; lz++) {
                                for (int lx = 0; lx < 16; lx++) {
                                    for (int ly = 0; ly < 16; ly++) {
                                        sec.setBlockSkyLight(lx, ly, lz, 0);
                                    }
                                }
                            }
                            modified = true;
                        }
                    } else {
                        if (sec != null && sec.getClass() == LevelDBChunkSection.class) {
                            LevelDBChunkSection ldbSec = (LevelDBChunkSection) sec;
                            if (ldbSec.isImplicitZeroSkyLight()) {
                                continue;
                            }
                            ldbSec.fillSkyLightZeroColumns(zt, secBottom, localLow);
                            modified = true;
                        } else {
                            for (int lz = 0; lz < 16; lz++) {
                                int row = lz << 4;
                                for (int lx = 0; lx < 16; lx++) {
                                    int topZero = zt[row | lx];
                                    if (topZero < secBottom + localLow) {
                                        continue;
                                    }
                                    int localHigh = Math.min(15, topZero - secBottom);
                                    for (int ly = localHigh; ly >= localLow; --ly) {
                                        this.setBlockSkyLight(lx, secBottom + ly, lz, 0);
                                    }
                                    modified = true;
                                }
                            }
                        }
                    }
                }
            }
            if (modified) {
                this.setChanged();
            }
            NATIVE_SKYLIGHT_RUNS.incrementAndGet();
        } finally {
            if (borrowed) {
                sc.inUse = false;
            }
        }
    }

    private static final java.util.concurrent.atomic.AtomicLong NATIVE_SKYLIGHT_RUNS =
            new java.util.concurrent.atomic.AtomicLong();

    @org.jetbrains.annotations.ApiStatus.Internal
    public static long nativeSkyLightRunsForTest() {
        return NATIVE_SKYLIGHT_RUNS.get();
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public boolean canInstallGeneratedOverworldSections() {
        if (this.getClass() != LevelDBChunk.class || this.isPopulated() || !this.getBlockEntities().isEmpty()) {
            return false;
        }
        int offset = this.getSectionOffset();
        if (offset < 0 || offset + 16 > this.sections.length) {
            return false;
        }
        for (int secY = 0; secY < 16; secY++) {
            if (!(this.sections[offset + secY] instanceof EmptyChunkSection)) {
                return false;
            }
        }
        return true;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public void installGeneratedOverworldSections(int[] words4096, int[] secKinds16) {
        cn.nukkit.level.format.leveldb.BlockStateMapping mapping = cn.nukkit.level.format.leveldb.BlockStateMapping.get();
        BlockStateSnapshot airSnap = mapping.getState(cn.nukkit.block.BlockID.AIR, 0);
        BlockStateSnapshot stoneSnap = mapping.getState(cn.nukkit.block.BlockID.STONE, 0);
        BlockStateSnapshot waterSnap = mapping.getState(cn.nukkit.block.BlockID.STILL_WATER, 0);
        boolean hasSkyLight = this.getChunkDimensionData().getDimensionId() == Level.DIMENSION_OVERWORLD;
        for (int secY = 0; secY < 16; secY++) {
            int kind = secKinds16[secY];
            StateBlockStorage storage;
            switch (kind) {
                case NukkitNativeBackend.SEC_KIND_EMPTY_AIR -> {
                    continue;
                }
                case NukkitNativeBackend.SEC_KIND_UNIFORM_STONE ->
                        storage = StateBlockStorage.createFilled(stoneSnap);
                case NukkitNativeBackend.SEC_KIND_UNIFORM_WATER ->
                        storage = StateBlockStorage.createFilled(waterSnap);
                case NukkitNativeBackend.SEC_KIND_V1_AIR_STONE -> {
                    cn.nukkit.level.util.BitArray arr = cn.nukkit.level.util.BitArrayVersion.V1.createPalette(4096);
                    System.arraycopy(words4096, secY << 8, arr.getWords(), 0, 128);
                    storage = StateBlockStorage.createGeneratedOwned(arr, airSnap, stoneSnap, null);
                }
                case NukkitNativeBackend.SEC_KIND_V2_AIR_STONE_WATER -> {
                    cn.nukkit.level.util.BitArray arr = cn.nukkit.level.util.BitArrayVersion.V2.createPalette(4096);
                    System.arraycopy(words4096, secY << 8, arr.getWords(), 0, 256);
                    storage = StateBlockStorage.createGeneratedOwned(arr, airSnap, stoneSnap, waterSnap);
                }
                default -> {
                    continue;
                }
            }
            LevelDBChunkSection section = new LevelDBChunkSection(
                    this, secY, new StateBlockStorage[]{ storage }, null, null, null, false, hasSkyLight);
            section.setDirty();
            this.setInternalSection(secY, section);
        }
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public void installGeneratedOverworldBiomes3d(
            byte[] surface256, int[] secDesc, int[] allWords, int[] allPal) {
        super.setBiomeIdArray(surface256);
        int sectionCount = this.sections.length;
        cn.nukkit.level.util.PalettedBlockStorage[] storages = new cn.nukkit.level.util.PalettedBlockStorage[sectionCount];
        for (int s = 0; s < sectionCount; s++) {
            int bits = secDesc[s * 5];
            if (bits < 0) {
                storages[s] = null;
            } else {
                storages[s] = cn.nukkit.level.util.PalettedBlockStorage.createFromNativeWordsAndPalette(
                        bits,
                        allWords, secDesc[s * 5 + 1], secDesc[s * 5 + 2],
                        allPal, secDesc[s * 5 + 3], secDesc[s * 5 + 4]);
            }
        }
        if (sectionCount > 0 && storages[0] == null) {
            storages[0] = cn.nukkit.level.util.PalettedBlockStorage.fromBiomeColumns(surface256);
        }
        this.biomes3d = completeBiomeSections(storages);
        this.setHeightmapOrBiomesDirty();
        this.setChanged();
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public boolean canInstallGeneratedNetherSections() {
        if (this.getClass() != LevelDBChunk.class || this.isPopulated() || !this.getBlockEntities().isEmpty()) {
            return false;
        }
        int offset = this.getSectionOffset();
        if (offset < 0 || offset + 8 > this.sections.length) {
            return false;
        }
        for (int secY = 0; secY < 8; secY++) {
            if (!(this.sections[offset + secY] instanceof EmptyChunkSection)) {
                return false;
            }
        }
        return true;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public void installGeneratedNetherSections(
            byte[] biomes256, int[] secDesc40, int[] allWords4096, int[] allPal128,
            byte[] light6144, int lightSecMask) {
        cn.nukkit.level.format.leveldb.BlockStateMapping mapping = cn.nukkit.level.format.leveldb.BlockStateMapping.get();
        boolean hasSkyLight = this.getChunkDimensionData().getDimensionId() == Level.DIMENSION_OVERWORLD;
        for (int secY = 0; secY < 8; secY++) {
            int bits = secDesc40[secY * 5];
            int wOff = secDesc40[secY * 5 + 1];
            int wLen = secDesc40[secY * 5 + 2];
            int pOff = secDesc40[secY * 5 + 3];
            int pLen = secDesc40[secY * 5 + 4];
            boolean hasLight = secY < 3 && (lightSecMask & (1 << secY)) != 0;
            if ((bits == 0 || pLen <= 1) && (pLen <= 0 || allPal128[pOff] == cn.nukkit.block.BlockID.AIR) && !hasLight) {
                continue;
            }
            StateBlockStorage storage = StateBlockStorage.createGeneratedOwnedFromIds(
                    bits, allWords4096, wOff, wLen, allPal128, pOff, pLen, mapping);
            byte[] bl = null;
            if (hasLight) {
                bl = new byte[2048];
                System.arraycopy(light6144, secY * 2048, bl, 0, 2048);
            }
            LevelDBChunkSection section = new LevelDBChunkSection(
                    this, secY, new StateBlockStorage[]{ storage }, bl, null, null, hasLight, hasSkyLight);
            section.setDirty();
            this.setInternalSection(secY, section);
        }
        this.initializeBiomeColumns(biomes256);
    }

    private static final byte[] ZERO_LIGHT_2048 = new byte[2048];

    private static boolean isAllZero2048(byte[] buf, int off) {
        return Arrays.mismatch(buf, off, off + 2048, ZERO_LIGHT_2048, 0, 2048) < 0;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public boolean canCommitRuntimeBlockLightSlot(int secY, byte[] allBlIo, int off) {
        ChunkSection sec = this.getSection(secY);
        if (sec == null) {
            return isAllZero2048(allBlIo, off);
        }
        return sec.getClass() == EmptyChunkSection.class || sec.getClass() == LevelDBChunkSection.class;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public void commitRuntimeBlockLightSlot(int secY, byte[] allBlIo, int off) {
        ChunkSection sec = this.getSection(secY);
        if (sec == null || sec.getClass() == EmptyChunkSection.class) {
            if (isAllZero2048(allBlIo, off)) {
                return;
            }
            synchronized (this.sections) {
                if (this.getSection(secY) instanceof EmptyChunkSection) {
                    ChunkSection materialized = this.materializeSection(secY);
                    if (materialized != null) {
                        this.setInternalSection(secY, materialized);
                    }
                }
            }
            sec = this.getSection(secY);
        }
        if (sec != null && sec.getClass() == LevelDBChunkSection.class) {
            ((LevelDBChunkSection) sec).commitStagedBlockLight(allBlIo, off);
            this.subChunksDirty = true;
        }
    }
}
