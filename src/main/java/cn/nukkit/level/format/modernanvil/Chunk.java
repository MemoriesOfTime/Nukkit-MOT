package cn.nukkit.level.format.modernanvil;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBanner;
import cn.nukkit.blockentity.BlockEntityBed;
import cn.nukkit.blockentity.BlockEntityFlowerPot;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.Level;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.generic.EmptyChunkSection;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.format.modernanvil.mapping.JeBiomeMapping;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockMapper;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockState;
import cn.nukkit.level.format.modernanvil.util.BitStorage;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.DyeColor;
import cn.nukkit.utils.Zlib;
import lombok.extern.log4j.Log4j2;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteOrder;
import java.util.*;

/**
 * A chunk stored in the modern (1.18+) Java Edition anvil layout: root-level fields, per-section
 * {@code block_states} and {@code biomes} palettes, negative section coordinates.
 * <p>
 * 现代（1.18+）Java 版 anvil 区块：根级字段、每个 section 独立的 {@code block_states}/{@code biomes}
 * 调色板、支持负 section 坐标。
 * <p>
 * Nukkit-only data that this container cannot express (actor NBT in Nukkit's own shape, tile ticks,
 * the exact 2D biome array, extra block data) is preserved in a {@code NukkitData} sidecar compound.
 * Java Edition ignores unknown root tags, so the world stays loadable there, and Nukkit round-trips
 * its own data losslessly. This is a deliberate bootstrap: it is removed once native translations
 * exist for those subsystems.
 * <p>
 * Java Edition holds each potted plant in its own block, so a section decode remembers the pot
 * contents and the chunk synthesizes FlowerPot block entities (capped at
 * {@link #MAX_SYNTHESIZED_FLOWER_POTS}); on save the live block entities, or the decode map for an
 * uninitialized chunk, become {@code minecraft:potted_*} palette entries again. Plants outside
 * {@code BlockFlowerPot}'s placement whitelist can be taken out but not put back by a player.
 * <p>
 * Java 版把盆内植物做成独立方块：解码时记录盆内物品并由区块合成 FlowerPot 方块实体（上限
 * {@link #MAX_SYNTHESIZED_FLOWER_POTS}）；保存时活动方块实体（未初始化区块用解码表）还原成
 * {@code minecraft:potted_*} 调色板条目。白名单以外的植物能被取出，但玩家无法再放回。
 *
 * @author Nukkit-MOT
 */
@Log4j2
public class Chunk extends BaseChunk {

    public static final int DATA_VERSION = 5136; // Minecraft 26.4
    public static final String SIDECAR = "NukkitData";

    /**
     * Upper bound on flower pot block entities synthesized from one chunk's Java palette. Each one
     * becomes a live block entity on the next main-thread init, so a corrupted or hostile palette
     * must not be able to create unbounded tiles; beyond the cap the pot block is kept and the
     * plant name is dropped.
     * <p>
     * 每区块从 Java 调色板合成花盆方块实体的上限。实体在主线程初始化时创建，损坏或恶意的调色板
     * 不能无限产生实体；超过上限只保留花盆方块，丢弃盆内植物名。
     */
    static final int MAX_SYNTHESIZED_FLOWER_POTS = 1024;

    /**
     * Upper bound on bed block entities synthesized from Java bed names. A hostile palette could
     * name every cell a colored bed; beyond the cap the bed block is kept without its Bedrock color.
     * <p>
     * 从 Java 床名合成的床方块实体上限；损坏或恶意的调色板不能无限产生实体，超过上限只保留床方块。
     */
    static final int MAX_SYNTHESIZED_BEDS = 1024;

    /**
     * Upper bound on banner block entities synthesized from Java banner names. A hostile palette
     * could name every cell a colored banner; beyond the cap the banner block is kept without its
     * Bedrock color and patterns.
     * <p>
     * 从 Java 旗帜名合成的旗帜方块实体上限；损坏或恶意的调色板不能无限产生实体，超过上限只保留
     * 旗帜方块。
     */
    static final int MAX_SYNTHESIZED_BANNERS = 1024;

    /**
     * Upper bound on live containers imported from one chunk's raw Java block entities.
     * <p>
     * 单个区块从 Java 原始方块实体导入的活动容器上限。
     */
    static final int MAX_SYNTHESIZED_CONTAINERS = 1024;

    /** Bedrock wool color id by Java dye id, e.g. {@code light_blue → 3}. */
    private static final Map<String, Integer> BED_COLOR_DATA = new HashMap<>();

    static {
        for (DyeColor color : DyeColor.values()) {
            BED_COLOR_DATA.put(color.getName().toLowerCase(Locale.ROOT).replace(' ', '_'), color.getWoolData());
        }
    }

    /**
     * First data version with the 1.14 {@code stone_slab} semantics: the datafixer schema 1802
     * renames older slabs to {@code smooth_stone_slab}, so chunks at or above it keep the name.
     * <p>
     * 1.14 {@code stone_slab} 语义的首个数据版本：datafixer schema 1802 会把更早的台阶改名为
     * {@code smooth_stone_slab}，因此大于等于该版本的区块保留原名。
     */
    static final int SMOOTH_STONE_SLAB_RENAME_VERSION = 1802;

    private static final int HEIGHTMAP_BITS = 9;
    private static final int HEIGHTMAP_CELLS = 256;

    protected long inhabitedTime;
    protected boolean terrainPopulated;
    protected boolean terrainGenerated;
    /** Whether the stored light arrays are complete; Java recomputes them when this is false. */
    private boolean lightOn;
    private byte[] importedBiomes;

    private final boolean hasSkyLight;
    private final DimensionData dimension;

    /**
     * Raw Java Edition actor/block-entity/tick NBT read from a pre-1.18 world. Kept verbatim in the
     * {@code NukkitData} sidecar: the shapes are Java Edition's, so Nukkit cannot turn them into live
     * objects yet, but they must not be dropped when the chunk is upgraded on save.
     * <p>
     * 从 1.18 以前的存档读到的 Java 版实体/方块实体/计划刻原始 NBT，原样存入 {@code NukkitData}
     * 侧车：这些是 Java 版结构，Nukkit 暂时无法转成活对象，但升级保存时不能丢失。
     */
    private List<CompoundTag> legacyEntities;
    private List<CompoundTag> legacyTiles;
    private List<CompoundTag> legacyTicks;
    private List<CompoundTag> legacyLiquidTicks;
    /** Pre-1.18 {@code Level.Structures}; kept in the sidecar, not promoted under a newer DataVersion. */
    private CompoundTag legacyStructures;

    /**
     * Root-level Java Edition data kept verbatim: block entities, scheduled ticks, actors and
     * structure starts. Nukkit does not translate it yet, so it is mirrored into the
     * {@code NukkitData} sidecar on save and written back to the Java Edition root.
     * <p>
     * 原样保留的 Java 版根级数据：方块实体、计划刻、实体与结构。Nukkit 暂不翻译，保存时镜像到
     * {@code NukkitData} 侧车，并写回 Java 版根级。
     */
    private List<CompoundTag> jeBlockEntities;
    private List<CompoundTag> jeBlockTicks;
    private List<CompoundTag> jeFluidTicks;
    private List<CompoundTag> jeEntities;
    /** Whether this chunk already consumed its Java entity region (or the sidecar marked it done). */
    private boolean javaEntitiesHandled;
    private CompoundTag jeStructures;

    @Override
    public Chunk clone() {
        Chunk copy = (Chunk) super.clone();
        if (this.jeBlockEntities != null) {
            copy.jeBlockEntities = new ArrayList<>(this.jeBlockEntities);
        }
        return copy;
    }

    @Override
    public Chunk cloneForChunkSending() {
        return (Chunk) super.cloneForChunkSending();
    }

    public Chunk(LevelProvider level) {
        this(level, null);
    }

    public Chunk(Class<? extends LevelProvider> providerClass) {
        this((LevelProvider) null, null);
        this.providerClass = providerClass;
    }

    public Chunk(Class<? extends LevelProvider> providerClass, CompoundTag nbt) {
        this((LevelProvider) null, nbt);
        this.providerClass = providerClass;
    }

    public Chunk(LevelProvider level, CompoundTag nbt) {
        this.provider = level;
        if (level != null) {
            this.providerClass = level.getClass();
        }

        this.dimension = super.getChunkDimensionData();
        int sectionCount = dimension.getHeight() >> 4;
        int sectionOffset = dimension.getSectionOffset();
        this.hasSkyLight = dimension.getDimensionId() == 0;

        this.sections = new cn.nukkit.level.format.ChunkSection[sectionCount];
        for (int i = 0; i < sectionCount; i++) {
            this.sections[i] = EmptyChunkSection.bySectionY(i - sectionOffset);
        }
        this.biomes = new byte[256];
        this.heightMap = new short[HEIGHTMAP_CELLS];

        if (nbt == null) {
            return;
        }
        this.readNbt(nbt, sectionOffset);
    }

    @Override
    public DimensionData getChunkDimensionData() {
        return this.dimension;
    }

    public boolean hasSkyLight() {
        return this.hasSkyLight;
    }

    @Override
    public int getSectionOffset() {
        return this.dimension.getSectionOffset();
    }

    /** Whether the NukkitData sidecar already supplied entities for {@link #initChunk()}. */
    public boolean hasEntityNbtToLoad() {
        return this.NBTentities != null && !this.NBTentities.isEmpty();
    }

    /** Whether the Java entity region was already imported, so a later load must not duplicate it.
     * <p>
     * Java 实体区域是否已导入；后续加载不得重复生成。 */
    public boolean hasHandledJavaEntities() {
        return this.javaEntitiesHandled;
    }

    /**
     * Attaches converted Java Edition entities before {@link #initChunk()} creates them. Nukkit's own
     * sidecar is authoritative when present, so a previously saved Nukkit entity is never duplicated.
     * <p>
     * 在 {@link #initChunk()} 创建实体前挂载转换后的 Java 版实体；已有 Nukkit 侧车数据时以侧车为准，
     * 避免重复生成实体。
     */
    public void importJavaEntities(List<CompoundTag> entities) {
        if (this.NBTentities == null || this.NBTentities.isEmpty()) {
            this.NBTentities = new ArrayList<>(entities);
        }
        this.javaEntitiesHandled = true;
    }

    private void readNbt(CompoundTag nbt, int sectionOffset) {
        int dataVersion = nbt.getInt("DataVersion");
        if (nbt.get("Level") instanceof CompoundTag legacyLevel) {
            this.readLegacyNbt(legacyLevel, sectionOffset, dataVersion);
            this.loadStructureState(legacyLevel.getCompound("NukkitStructureState"));
            return;
        }
        this.setPosition(nbt.getInt("xPos"), nbt.getInt("zPos"));

        this.readSections(nbt, sectionOffset);
        CompoundTag sidecar = nbt.getCompound(SIDECAR);
        // Read the Java root first: a sidecar written by an older Nukkit, or one that survived an
        // external Java edit, must not hide newer root data. readSidecar overrides when it has data.
        this.jeBlockEntities = copyList(nbt.getList("block_entities", CompoundTag.class));
        this.jeBlockTicks = copyList(nbt.getList("block_ticks", CompoundTag.class));
        this.jeFluidTicks = copyList(nbt.getList("fluid_ticks", CompoundTag.class));
        this.jeEntities = copyList(nbt.getList("entities", CompoundTag.class));
        CompoundTag structures = nbt.getCompound("structures");
        this.jeStructures = structures.getTags().isEmpty() ? null : structures;
        this.lightOn = nbt.getByte("isLightOn") != 0;
        if (!sidecar.getTags().isEmpty()) {
            this.readSidecar(sidecar);
        } else {
            String status = chunkStatus(nbt);
            // Chunks below "terrain" have no blocks yet; Nukkit must generate them instead of
            // treating the protochunk as a finished one.
            this.terrainGenerated = hasTerrain(status);
            this.terrainPopulated = "full".equals(status);
            // Java Edition only sets isLightOn when the stored arrays are complete; trusting it
            // avoids relighting and rewriting every imported chunk on first load.
            this.lightPopulated = this.lightOn;
            this.restoreSkyLight();
        }
        this.loadStructureState(sidecar.getCompound("NukkitStructureState"));
        this.importedBiomes = this.biomes.clone();
        this.inhabitedTime = nbt.getLong("InhabitedTime");
        this.addFlowerPotTiles();
        this.addSynthesizedBedTiles();
        this.addSynthesizedBannerTiles();
        this.addJeContainerTiles();
    }

    private void readSections(CompoundTag nbt, int sectionOffset) {
        int dataVersion = nbt.getInt("DataVersion");
        ListTag<CompoundTag> sectionTags = nbt.getList("sections", CompoundTag.class);
        JeBlockMapper mapper = JeBlockMapper.get();
        int[] biomeCells = new int[ChunkSection.BIOME_CELLS];
        for (CompoundTag sectionTag : sectionTags.getAll()) {
            int sectionY = sectionTag.getByte("Y");
            int index = sectionY + sectionOffset;
            if (index < 0 || index >= this.sections.length) {
                continue;
            }
            ChunkSection section = ChunkSection.fromNbt(sectionTag, mapper, this.hasSkyLight, biomeCells,
                    dataVersion);
            this.sections[index] = section;
            if (!isNeedsLegacyConnectionFix() && section.hasDisconnectedChorus()) {
                setNeedsLegacyConnectionFix(true);
            }
        }

        this.heightMap = readHeightmap(nbt.getCompound("Heightmaps"));
        Arrays.fill(this.biomes, (byte) 1);
        this.readBiomes2d();
    }

    private void restoreSkyLight() {
        if (!this.hasSkyLight || !this.lightPopulated) {
            return;
        }
        byte[] above = null;
        int offset = this.getSectionOffset();
        for (int i = this.sections.length - 1; i >= 0; i--) {
            if (above == null && this.sections[i] instanceof EmptyChunkSection) {
                continue;
            }
            ChunkSection section = this.sectionForImport(i, offset);
            section.restoreSkyLight(above);
            above = section.skyLight;
            if (above != null && Arrays.equals(above, 0, 128, EmptyChunkSection.EMPTY_SKY_LIGHT_ARR, 0, 128)) {
                above = null;
            }
        }
    }

    private ChunkSection sectionForImport(int index, int offset) {
        if (this.sections[index] instanceof ChunkSection section) {
            return section;
        }
        ChunkSection section = new ChunkSection(index - offset, this.hasSkyLight);
        this.sections[index] = section;
        return section;
    }

    private static String chunkStatus(CompoundTag tag) {
        String status = tag.containsString("status") ? tag.getString("status") : tag.getString("Status");
        if (status.startsWith("minecraft:")) {
            status = status.substring("minecraft:".length());
        }
        return switch (status) {
            case "postprocessed", "fullchunk" -> "full";
            default -> status;
        };
    }

    private static boolean hasTerrain(String status) {
        return switch (status) {
            case "empty", "structure_starts", "structure_references", "noise_biomes", "biomes" -> false;
            default -> true;
        };
    }

    /**
     * Reads the pre-1.18 chunk layout: everything lives under a {@code Level} compound, sections are
     * {@code Palette}/{@code BlockStates}, biomes are a 1024-entry 3D array. The chunk is upgraded to
     * the root-level layout on the next save.
     * <p>
     * 读取 1.18 之前的区块结构：数据都在 {@code Level} 下，section 用 {@code Palette}/{@code BlockStates}，
     * 生物群系是 1024 项的三维数组；下次保存时升级为根级结构。
     */
    private void readLegacyNbt(CompoundTag level, int sectionOffset, int dataVersion) {
        this.setPosition(level.getInt("xPos"), level.getInt("zPos"));
        int minY = -sectionOffset << 4;
        boolean anySection = this.readLegacySections(level, sectionOffset, dataVersion);
        int[] legacyHeight = intArray(level.get("HeightMap"));
        this.heightMap = legacyHeight != null
                ? readLegacyHeightmap(legacyHeight, minY)
                // 1.14 replaced Level.HeightMap with Level.Heightmaps (9-bit long arrays).
                : readLegacyHeightmaps(level.getCompound("Heightmaps"), minY);
        Arrays.fill(this.biomes, (byte) 1);
        // 1.13+ writes a 1024-entry int array; older layouts used a 256-byte array.
        this.readLegacyBiomes(intArray(level.get("Biomes")), byteArray(level.get("Biomes")), minY);

        this.legacyEntities = copyList(level.getList("Entities", CompoundTag.class));
        this.legacyTiles = copyList(level.getList("TileEntities", CompoundTag.class));
        this.legacyTicks = copyList(level.getList("TileTicks", CompoundTag.class));
        this.legacyLiquidTicks = copyList(level.getList("LiquidTicks", CompoundTag.class));

        CompoundTag legacyStructures = level.getCompound("Structures");
        // Keep the pre-1.18 shape in the sidecar: its NBT schema is older than the DataVersion we
        // write, and publishing it as root structures would skip all 1.13→1.18 datafixers.
        this.legacyStructures = legacyStructures.getTags().isEmpty() ? null : legacyStructures;

        String status = chunkStatus(level);
        this.terrainGenerated = anySection && hasTerrain(status);
        this.terrainPopulated = "full".equals(status) || level.getBoolean("TerrainPopulated");
        this.lightPopulated = level.getBoolean("LightPopulated");
        this.restoreSkyLight();
        this.inhabitedTime = level.getLong("InhabitedTime");
        this.addFlowerPotTiles();
        this.addSynthesizedBedTiles();
        this.addSynthesizedBannerTiles();
        this.addJeContainerTiles();
    }

    private boolean readLegacySections(CompoundTag level, int sectionOffset, int dataVersion) {
        JeBlockMapper mapper = JeBlockMapper.get();

        int[] biomeCells = new int[ChunkSection.BIOME_CELLS];
        ListTag<CompoundTag> sectionTags = level.getList("Sections", CompoundTag.class);
        boolean anySection = false;
        for (CompoundTag sectionTag : sectionTags.getAll()) {
            if (sectionTag.contains("Blocks")) {
                throw new IllegalArgumentException("Unsupported pre-flattening Blocks array at chunk "
                        + this.getX() + "," + this.getZ());
            }
            int sectionY = sectionTag.getByte("Y");
            int index = sectionY + sectionOffset;
            if (index < 0 || index >= this.sections.length) {
                continue;
            }
            this.sections[index] = ChunkSection.fromLegacyNbt(sectionTag, mapper, this.hasSkyLight, biomeCells,
                    dataVersion);
            anySection = true;
        }
        return anySection;
    }

    private static int[] intArray(cn.nukkit.nbt.tag.Tag tag) {
        return tag instanceof cn.nukkit.nbt.tag.IntArrayTag array ? array.data : null;
    }

    private static byte[] byteArray(cn.nukkit.nbt.tag.Tag tag) {
        return tag instanceof cn.nukkit.nbt.tag.ByteArrayTag array ? array.data : null;
    }

    private static List<CompoundTag> copyList(ListTag<CompoundTag> list) {
        if (list == null || list.size() == 0) {
            return null;
        }
        return new ArrayList<>(list.getAll());
    }

    private static ListTag<CompoundTag> preservedList(String name, List<CompoundTag> source) {
        ListTag<CompoundTag> list = new ListTag<>(name);
        if (source != null) {
            list.setAll(source);
        }
        return list;
    }

    /**
     * Java Edition block entities whose position Nukkit resolved to air are left out of the root tag
     * because Java Edition discards them on load as well; the originals stay in the sidecar.
     * <p>
     * 位置解析为空气的 Java 版方块实体不写回根级（Java 版加载时同样会丢弃），原始数据仍留在侧车。
     * <p>
     * Only beds and banners are re-exported from live Nukkit state. Other live block entities are
     * persisted in the {@code NukkitData} sidecar instead of the Java root list, so the original
     * Java entry is kept: dropping it would permanently lose the Java-side contents of a container
     * as soon as a player opens it.
     * <p>
     * 只有床和旗帜会用 Nukkit 的实时状态重写；其他实时方块实体保存在 {@code NukkitData} 侧车，而不是
     * Java 根级列表。因此原 Java 条目会保留：若删除，玩家一打开容器就会永久丢失 Java 侧内容。
     */
    private ListTag<CompoundTag> collectBlockEntities(List<CompoundTag> source) {
        ListTag<CompoundTag> list = new ListTag<>("block_entities");
        int minY = dimension.getMinHeight();
        int maxY = dimension.getMaxHeight();
        Set<Long> livePositions = new HashSet<>();
        for (BlockEntity blockEntity : this.getBlockEntities().values()) {
            if (exportsToJava(blockEntity)) {
                livePositions.add(Level.blockHash(blockEntity.getFloorX(), blockEntity.getFloorY(), blockEntity.getFloorZ()));
            }
        }
        List<CompoundTag> kept = new ArrayList<>(source == null ? 0 : source.size());
        if (source != null) {
            for (CompoundTag tag : source) {
                if (!tag.containsInt("x") || !tag.containsInt("y") || !tag.containsInt("z")) {
                    continue;
                }
                int x = tag.getInt("x");
                int y = tag.getInt("y");
                int z = tag.getInt("z");
                // BaseChunk.getBlockId indexes sections directly, so negative y would throw instead of
                // clamping; block entities from another dimension must be dropped before the lookup.
                if (y < minY || y > maxY) {
                    continue;
                }
                if (livePositions.contains(Level.blockHash(x, y, z))) {
                    continue;
                }
                if (this.getBlockId(x & 15, y, z & 15) == 0) {
                    continue;
                }
                kept.add(tag);
            }
        }
        this.appendBannerEntities(kept, minY, maxY);
        list.setAll(kept);
        return list;
    }

    /**
     * Writes the live banners back as Java block entities, carrying the pattern layers that only
     * exist in Nukkit's block entity. Stored Java entries at these positions were filtered out
     * above, so this replaces them instead of duplicating them.
     * <p>
     * 把活动旗帜写回 Java 方块实体，并带上只存在于 Nukkit 方块实体里的图案层。上面已过滤掉这些
     * 位置上的原 Java 条目，所以这里是替换而不是重复。
     */
    private static boolean exportsToJava(BlockEntity blockEntity) {
        return blockEntity instanceof BlockEntityBanner || blockEntity instanceof BlockEntityBed;
    }

    private void appendBannerEntities(List<CompoundTag> kept, int minY, int maxY) {
        for (BlockEntity blockEntity : this.getBlockEntities().values()) {
            if (!(blockEntity instanceof BlockEntityBanner banner) || banner.closed) {
                continue;
            }
            int x = banner.getFloorX();
            int y = banner.getFloorY();
            int z = banner.getFloorZ();
            int blockId = y < minY || y > maxY ? 0 : this.getBlockId(x & 0x0f, y, z & 0x0f);
            if (blockId != BlockID.STANDING_BANNER && blockId != BlockID.WALL_BANNER) {
                continue;
            }
            CompoundTag entry = new CompoundTag()
                    .putString("id", "minecraft:banner")
                    .putInt("x", x)
                    .putInt("y", y)
                    .putInt("z", z);
            ListTag<CompoundTag> patterns = BannerMapping.toJavaPatterns(
                    banner.namedTag.getList("Patterns", CompoundTag.class));
            if (patterns.size() > 0) {
                entry.putList(patterns);
            }
            if (banner.namedTag.contains("CustomName")) {
                entry.put("CustomName", banner.namedTag.get("CustomName"));
            }
            kept.add(entry);
        }
    }

    /**
     * Pre-1.18 heightmaps store absolute {@code y + 1}; Nukkit stores the same value relative to the
     * dimension floor. Both index a column as {@code x + z * 16}.
     */
    static short[] readLegacyHeightmap(int[] legacy, int minY) {
        short[] map = new short[HEIGHTMAP_CELLS];
        if (legacy == null || legacy.length != HEIGHTMAP_CELLS) {
            return map;
        }
        for (int i = 0; i < HEIGHTMAP_CELLS; i++) {
            int value = legacy[i] - minY;
            map[i] = (short) Math.max(0, Math.min(65535, value));
        }
        return map;
    }

    /**
     * 1.14–1.17 heightmaps: 9-bit long arrays under {@code Level.Heightmaps}. 1.14/1.15 still span
     * long boundaries, 1.16/1.17 do not; the array length tells them apart.
     * <p>
     * 1.14–1.17 的高度图：{@code Level.Heightmaps} 下的 9 位 long 数组。1.14/1.15 跨 long，
     * 1.16/1.17 不跨，用数组长度区分。
     */
    static short[] readLegacyHeightmaps(CompoundTag heightmaps, int minY) {
        short[] map = new short[HEIGHTMAP_CELLS];
        if (heightmaps == null || heightmaps.getTags().isEmpty()) {
            return map;
        }
        long[] data = heightmaps.getLongArray("MOTION_BLOCKING");
        int packedLength = BitStorage.length(HEIGHTMAP_BITS, HEIGHTMAP_CELLS);
        int spannedLength = (HEIGHTMAP_CELLS * HEIGHTMAP_BITS + 63) / 64;
        if (data.length != packedLength && data.length != spannedLength) {
            data = heightmaps.getLongArray("WORLD_SURFACE");
        }
        BitStorage storage = data.length == packedLength
                ? new BitStorage(HEIGHTMAP_BITS, HEIGHTMAP_CELLS, data) : null;
        if (storage == null && data.length != spannedLength) {
            return map;
        }
        for (int i = 0; i < HEIGHTMAP_CELLS; i++) {
            int value = storage != null ? storage.get(i)
                    : BitStorage.unpackSpanned(data, HEIGHTMAP_BITS, i);
            map[i] = (short) Math.max(0, Math.min(65535, value - minY));
        }
        return map;
    }

    private void readLegacyBiomes(int[] biomes3d, byte[] biomes2d, int minY) {
        if (biomes3d != null && biomes3d.length == 1024) {
            this.retainLegacyBiomes(biomes3d);
            // 4x4x4 cells indexed (y << 4) | (z << 2) | x. Sample the cell at the column's surface
            // height instead of the world floor; the legacy biome array is y=0 based.
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    // Nukkit's heightMap and biomes arrays use different index orders: heightMap is
                    // (z << 4) | x, biomes is (x << 4) | z.
                    // Nukkit 的 heightMap 与 biomes 索引顺序不同：heightMap 是 (z << 4) | x，biomes 是 (x << 4) | z。
                    int height = (this.heightMap[(z << 4) | x] & 0xFFFF) + minY;
                    int cellY = Math.min(Math.max((height - 1) >> 2, 0), 63);
                    int cell = (cellY << 4) | ((z >> 2) << 2) | (x >> 2);
                    this.biomes[(x << 4) | z] = (byte) legacyBiomeId(biomes3d[cell]);
                }
            }
            this.importedBiomes = this.biomes.clone();
            return;
        }
        if (biomes3d != null && biomes3d.length == 256) {
            // 1.13 stores columns as (z << 4) | x; Nukkit indexes them as (x << 4) | z.
            for (int i = 0; i < 256; i++) {
                this.biomes[((i & 0x0f) << 4) | ((i >> 4) & 0x0f)] = (byte) legacyBiomeId(biomes3d[i]);
            }
            return;
        }
        if (biomes2d != null && biomes2d.length == 256) {
            for (int i = 0; i < 256; i++) {
                this.biomes[((i & 0x0f) << 4) | ((i >> 4) & 0x0f)] = (byte) legacyBiomeId(biomes2d[i] & 0xFF);
            }
        }
    }

    private void retainLegacyBiomes(int[] biomes) {
        int offset = this.getSectionOffset();
        int[] cells = new int[ChunkSection.BIOME_CELLS];
        for (int y = 0; y < 16 && y + offset < this.sections.length; y++) {
            ChunkSection section = this.sectionForImport(y + offset, offset);
            for (int i = 0; i < cells.length; i++) {
                cells[i] = legacyBiomeId(biomes[y * cells.length + i]);
            }
            section.setLegacyBiomes(cells);
        }
    }

    /** Java 1.13–1.17 numeric biome id to Nukkit's Bedrock id, plains when there is no equivalent. */
    private static int legacyBiomeId(int javaId) {
        int bedrockId = JeBiomeMapping.fromLegacyId(javaId);
        return bedrockId < 0 ? 1 : bedrockId;
    }

    private void readBiomes2d() {
        // 缺少高度图时取最高的有效群系层，避免把洞穴当成地表。
        // Without a heightmap, use the highest available layer to avoid projecting caves onto the surface.
        for (int i = this.sections.length - 1; i >= 0; i--) {
            if (!(this.sections[i] instanceof ChunkSection section) || !section.hasBiomeData()) continue;
            PalettedBlockStorage fallback = section.biomeStorage(this.biomes);
            for (int column = 0; column < 256; column++) {
                this.biomes[column] = (byte) fallback.getBlock(column >> 4, 15, column & 15);
            }
            this.biomes = getBiomeIdArray();
            return;
        }
    }

    private void readSidecar(CompoundTag sidecar) {
        byte[] storedBiomes = sidecar.getByteArray("Biomes");
        if (storedBiomes.length == 256) {
            this.biomes = storedBiomes.clone();
            if (!sidecar.getBoolean("Biomes3D")) {
                restoreLegacyBiomeColumns();
            }
        }
        this.extraData = null;
        byte[] extra = sidecar.getByteArray("ExtraData");
        if (extra.length > 0) {
            BinaryStream stream = new BinaryStream(extra);
            var map = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
            int count = stream.getInt();
            for (int i = 0; i < count; i++) {
                map.put(stream.getInt(), stream.getShort());
            }
            if (!map.isEmpty()) {
                this.extraData = map;
            }
        }
        ListTag<CompoundTag> entities = sidecar.getList("Entities", CompoundTag.class);
        this.NBTentities = entities.size() == 0 ? null : new ArrayList<>(entities.getAll());
        this.javaEntitiesHandled = sidecar.getBoolean("JeEntitiesHandled");
        ListTag<CompoundTag> tiles = sidecar.getList("TileEntities", CompoundTag.class);
        this.NBTtiles = tiles.size() == 0 ? null : new ArrayList<>(tiles.getAll());
        ListTag<CompoundTag> ticks = sidecar.getList("TileTicks", CompoundTag.class);
        if (ticks.size() > 0 && ticks.size() < 10000) {
            this.pendingBlockUpdates = parseTileTicks(ticks);
        }
        this.readPreservedJavaData(sidecar);
        this.restoreExtraLayers(sidecar);
        this.terrainPopulated = sidecar.getBoolean("TerrainPopulated");
        this.terrainGenerated = sidecar.getBoolean("TerrainGenerated");
        this.lightPopulated = sidecar.getBoolean("LightPopulated");
    }

    private void restoreLegacyBiomeColumns() {
        for (var entry : this.sections) {
            if (entry instanceof ChunkSection section) {
                section.restoreLegacyBiomeColumns(this.biomes);
            }
        }
    }

    private void readPreservedJavaData(CompoundTag sidecar) {
        this.legacyEntities = copyList(sidecar.getList("LegacyEntities", CompoundTag.class));
        this.legacyTiles = copyList(sidecar.getList("LegacyTiles", CompoundTag.class));
        this.legacyTicks = copyList(sidecar.getList("LegacyTicks", CompoundTag.class));
        this.legacyLiquidTicks = copyList(sidecar.getList("LegacyLiquidTicks", CompoundTag.class));
        CompoundTag sidecarLegacyStructures = sidecar.getCompound("LegacyStructures");
        if (!sidecarLegacyStructures.getTags().isEmpty()) {
            this.legacyStructures = sidecarLegacyStructures;
        }
        // Only override the Java root data when the sidecar actually carries it; an older sidecar
        // without these lists must not erase block entities read from the root.
        List<CompoundTag> sidecarBlockEntities = copyList(sidecar.getList("JeBlockEntities", CompoundTag.class));
        if (sidecarBlockEntities != null) {
            this.jeBlockEntities = sidecarBlockEntities;
        }
        List<CompoundTag> sidecarBlockTicks = copyList(sidecar.getList("JeBlockTicks", CompoundTag.class));
        if (sidecarBlockTicks != null) {
            this.jeBlockTicks = sidecarBlockTicks;
        }
        List<CompoundTag> sidecarFluidTicks = copyList(sidecar.getList("JeFluidTicks", CompoundTag.class));
        if (sidecarFluidTicks != null) {
            this.jeFluidTicks = sidecarFluidTicks;
        }
        List<CompoundTag> sidecarEntities = copyList(sidecar.getList("JeEntities", CompoundTag.class));
        if (sidecarEntities != null) {
            this.jeEntities = sidecarEntities;
        }
        CompoundTag sidecarStructures = sidecar.getCompound("JeStructures");
        if (!sidecarStructures.getTags().isEmpty()) {
            this.jeStructures = sidecarStructures;
        }
    }

    private void restoreExtraLayers(CompoundTag sidecar) {
        int offset = this.getSectionOffset();
        for (CompoundTag entry : sidecar.getList("ExtraLayers", CompoundTag.class).getAll()) {
            int index = entry.getByte("Y") + offset;
            if (index < 0 || index >= this.sections.length || !(this.sections[index] instanceof ChunkSection section)) {
                continue;
            }
            int[] base = entry.getIntArray("BaseCells");
            for (int i = 0; i + 1 < base.length; i += 2) {
                int cell = base[i];
                if (cell >= 0 && cell < 4096) {
                    section.setFullBlockId(cell >> 8, cell & 15, (cell >> 4) & 15, base[i + 1]);
                }
            }
            int[] cells = entry.getIntArray("Cells");
            for (int i = 0; i + 1 < cells.length; i += 2) {
                section.restoreSecondLayer(cells[i], cells[i + 1]);
            }
            section.restoreUnmappedBiomes(entry.getIntArray("BiomeRanges"), this.biomes);
        }
    }

    private static List<BaseFullChunk.PendingBlockUpdate> parseTileTicks(ListTag<CompoundTag> ticks) {
        List<BaseFullChunk.PendingBlockUpdate> pending = new ArrayList<>();
        for (CompoundTag entry : ticks.getAll()) {
            String name = entry.getString("i");
            Block block;
            try {
                Class<?> clazz = Class.forName("cn.nukkit.block." + name);
                block = (Block) clazz.getDeclaredConstructor().newInstance();
            } catch (Throwable e) {
                continue;
            }
            pending.add(new BaseFullChunk.PendingBlockUpdate(block, entry.getInt("x"), entry.getInt("y"),
                    entry.getInt("z"), 0, entry.getInt("t"), entry.getInt("p")));
        }
        return pending.isEmpty() ? null : pending;
    }

    static short[] readHeightmap(CompoundTag heightmaps) {
        short[] map = new short[HEIGHTMAP_CELLS];
        Arrays.fill(map, (short) 0);
        if (heightmaps == null || heightmaps.getTags().isEmpty()) {
            return map;
        }
        long[] data = heightmaps.getLongArray("MOTION_BLOCKING");
        if (data.length != BitStorage.length(HEIGHTMAP_BITS, HEIGHTMAP_CELLS)) {
            data = heightmaps.getLongArray("WORLD_SURFACE");
        }
        if (data.length != BitStorage.length(HEIGHTMAP_BITS, HEIGHTMAP_CELLS)) {
            return map;
        }
        // Both Java Edition and Nukkit index a column as x + z * 16, so no transposition is needed.
        BitStorage storage = new BitStorage(HEIGHTMAP_BITS, HEIGHTMAP_CELLS, data);
        for (int i = 0; i < HEIGHTMAP_CELLS; i++) {
            map[i] = (short) storage.get(i);
        }
        return map;
    }

    static long[] writeHeightmap(short[] heightMap) {
        BitStorage storage = new BitStorage(HEIGHTMAP_BITS, HEIGHTMAP_CELLS);
        for (int i = 0; i < HEIGHTMAP_CELLS; i++) {
            int value = heightMap[i] & 0xFFFF;
            if (value > 511) {
                value = 511;
            }
            storage.set(i, value);
        }
        return storage.getData();
    }

    @Override
    protected void setInternalSection(float fY, cn.nukkit.level.format.ChunkSection section) {
        super.setInternalSection(fY, section);
        if (section instanceof ChunkSection anvilSection) {
            anvilSection.hasSkyLight = this.hasSkyLight;
        }
    }

    @Override
    public boolean isPopulated() {
        return this.terrainPopulated;
    }

    @Override
    public void setPopulated() {
        this.setPopulated(true);
    }

    @Override
    public void setPopulated(boolean value) {
        if (value != this.terrainPopulated) {
            this.terrainPopulated = value;
            setChanged();
        }
    }

    @Override
    public boolean isGenerated() {
        return this.terrainGenerated || this.terrainPopulated;
    }

    @Override
    public void setGenerated() {
        this.setGenerated(true);
    }

    @Override
    public void setGenerated(boolean value) {
        if (this.terrainGenerated != value) {
            this.terrainGenerated = value;
            setChanged();
        }
    }

    @Override
    public boolean has3dBiomes() {
        return true;
    }

    @Override
    public PalettedBlockStorage getBiomeStorage(int sectionY) {
        int index = sectionY + getSectionOffset();
        if (index >= 0 && index < sections.length && sections[index] instanceof ChunkSection section) {
            return section.biomeStorage(this.biomes);
        }
        return PalettedBlockStorage.fromBiomeColumns(this.biomes);
    }

    @Override
    public int getBiomeId(int x, int z) {
        int height = this.heightMap[(z << 4) | x] & 0xffff;
        if (height == 0) return super.getBiomeId(x, z);
        return getBiomeId(x, height - 1 - (getSectionOffset() << 4), z);
    }

    @Override
    public int getBiomeId(int x, int y, int z) {
        int index = (y >> 4) + getSectionOffset();
        if (index >= 0 && index < sections.length && sections[index] instanceof ChunkSection section
                && section.hasBiomeData()) {
            return section.biomeStorage(this.biomes).getBlock(x, y & 15, z);
        }
        return super.getBiomeId(x, z);
    }

    @Override
    public void setBiomeId(int x, int y, int z, int biomeId) {
        int offset = getSectionOffset();
        int index = (y >> 4) + offset;
        if (index < 0 || index >= sections.length) return;
        ChunkSection section = sectionForImport(index, offset);
        section.setBiomeCell((x << 8) | (z << 4) | (y & 15), biomeId, this.biomes);
        setChanged();
    }

    @Override
    public void setBiomeId(int x, int y, int z, byte biomeId) {
        setBiomeId(x, y, z, biomeId & 255);
    }

    @Override
    public void setBiome(int x, int y, int z, Biome biome) {
        setBiomeId(x, y, z, biome.getId());
    }

    @Override
    public void setBiomeId(int x, int z, byte biomeId) {
        setBiomeId(x, z, biomeId & 255);
    }

    @Override
    public void setBiomeId(int x, int z, int biomeId) {
        super.setBiomeId(x, z, biomeId);
        int column = (x << 8) | (z << 4);
        for (var entry : sections) {
            if (!(entry instanceof ChunkSection section) || !section.hasBiomeData()) continue;
            for (int y = 0; y < 16; y++) {
                section.setBiomeCell(column | y, biomeId, this.biomes);
            }
        }
    }

    @Override
    public void setBiomeIdArray(byte[] columns) {
        super.setBiomeIdArray(columns);
        for (int column = 0; column < 256; column++) {
            setBiomeId(column >> 4, column & 15, columns[column]);
        }
    }

    @Override
    public int[] getBiomeColorArray() {
        return new int[0];
    }

    public CompoundTag getNBT() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("DataVersion", DATA_VERSION);
        tag.putInt("xPos", this.getX());
        tag.putInt("zPos", this.getZ());
        return tag;
    }

    public static Chunk fromBinary(byte[] data, LevelProvider provider) {
        try {
            CompoundTag chunk = NBTIO.read(new ByteArrayInputStream(Zlib.inflate(data)), ByteOrder.BIG_ENDIAN);
            if (chunk == null || chunk.getTags().isEmpty()) {
                return null;
            }
            return new Chunk(provider, chunk);
        } catch (Exception e) {
            Server.getInstance().getLogger().logException(e);
            return null;
        }
    }

    public static Chunk fromFastBinary(byte[] data, LevelProvider provider) {
        try {
            CompoundTag chunk = NBTIO.read(new DataInputStream(new ByteArrayInputStream(data)), ByteOrder.BIG_ENDIAN);
            if (chunk == null || chunk.getTags().isEmpty()) {
                return null;
            }
            return new Chunk(provider, chunk);
        } catch (Exception e) {
            log.error("Unable to decode modern anvil chunk", e);
            return null;
        }
    }

    @Override
    public byte[] toBinary() {
        try {
            return Zlib.deflate(NBTIO.write(this.buildNbt(), ByteOrder.BIG_ENDIAN),
                    Server.getInstance().chunkCompressionLevel);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public byte[] toFastBinary() {
        try {
            return NBTIO.write(this.buildNbt(), ByteOrder.BIG_ENDIAN);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private CompoundTag buildNbt() {
        CompoundTag root = new CompoundTag();
        root.putInt("DataVersion", DATA_VERSION);
        root.putInt("xPos", this.getX());
        root.putInt("zPos", this.getZ());
        int sectionOffset = this.getSectionOffset();
        int minSectionY = -sectionOffset;
        root.putInt("yPos", minSectionY);
        root.putString("status", this.isGenerated() ? "minecraft:full" : "minecraft:empty");
        root.putLong("LastUpdate", 0L);
        root.putLong("InhabitedTime", this.inhabitedTime);
        root.putByte("isLightOn", (byte) (this.lightOn ? 1 : 0));

        root.putList(this.writeSections(sectionOffset));

        CompoundTag heightmaps = new CompoundTag();
        long[] heightmap = writeHeightmap(this.heightMap);
        // Nukkit keeps one heightmap; publish it under both types Java Edition reads.
        heightmaps.putLongArray("MOTION_BLOCKING", heightmap);
        heightmaps.putLongArray("WORLD_SURFACE", heightmap);
        root.putCompound("Heightmaps", heightmaps);

        root.putList(preservedList("entities", this.jeEntities));
        root.putList(this.collectBlockEntities(this.jeBlockEntities));
        root.putList(preservedList("block_ticks", this.jeBlockTicks));
        root.putList(preservedList("fluid_ticks", this.jeFluidTicks));
        root.putList(new ListTag<CompoundTag>("PostProcessing"));
        if (this.jeStructures != null) {
            root.putCompound("structures", this.jeStructures);
        }

        root.putCompound(SIDECAR, this.buildSidecar());
        return root;
    }

    /**
     * Turns the pot contents read from Java palettes into FlowerPot block entity NBT. Only NBT is
     * built here, so this can stay on the chunk decode thread; the block entities themselves are
     * created by {@link BaseFullChunk#initChunk()} on the main thread.
     * <p>
     * 把从 Java 调色板读到的盆内植物转成 FlowerPot 方块实体 NBT。这里只构造 NBT，可以留在区块解码
     * 线程；方块实体本身由主线程的 {@link BaseFullChunk#initChunk()} 创建。
     */
    private void addFlowerPotTiles() {
        List<CompoundTag> synthesized = this.synthesizeFlowerPotTiles(dimension, this.occupiedTileHashes(dimension));
        if (synthesized.isEmpty()) {
            return;
        }
        if (this.NBTtiles == null) {
            this.NBTtiles = new ArrayList<>();
        }
        this.NBTtiles.addAll(synthesized);
    }

    /**
     * Turns raw Java container entries into Nukkit block entity NBT. Only container types whose
     * items survive conversion are instantiated; loot-table-only containers and unsupported types
     * stay in the raw list and keep their Java data.
     * <p>
     * 把 Java 容器条目转成 Nukkit 方块实体 NBT。只有物品能转换的容器类型会实例化；仅有战利品表或
     * 不支持的类型继续留在原始列表，Java 数据不丢。
     */
    private void addJeContainerTiles() {
        if (this.jeBlockEntities == null || this.jeBlockEntities.isEmpty()) {
            return;
        }
        Set<Long> occupied = this.occupiedTileHashes(dimension);
        int added = 0;
        for (CompoundTag raw : this.jeBlockEntities) {
            if (added >= MAX_SYNTHESIZED_CONTAINERS) {
                log.warn("[anvil] chunk {},{}: more than {} Java containers, keeping the rest raw",
                        this.getX(), this.getZ(), MAX_SYNTHESIZED_CONTAINERS);
                break;
            }
            CompoundTag tile = JeBlockEntityMapping.toNukkitContainer(raw);
            if (tile == null) {
                continue;
            }
            int x = tile.getInt("x");
            int y = tile.getInt("y");
            int z = tile.getInt("z");
            if ((x >> 4) != this.getX() || (z >> 4) != this.getZ()
                    || y < dimension.getMinHeight() || y > dimension.getMaxHeight()
                    || !JeBlockEntityMapping.matchesBlock(tile, this.getBlockId(x & 15, y, z & 15))
                    || !occupied.add(Level.blockHash(x, y, z, dimension))) {
                continue;
            }
            if (this.NBTtiles == null) {
                this.NBTtiles = new ArrayList<>();
            }
            this.NBTtiles.add(tile);
            added++;
        }
    }

    @Override
    public void removeBlockEntity(BlockEntity tile) {
        super.removeBlockEntity(tile);
        if (this.jeBlockEntities != null && this.isInitialized()) {
            // Both the Java root and the sidecar would otherwise re-import the removed inventory.
            this.jeBlockEntities.removeIf(raw -> JeBlockEntityMapping.matchesContainer(raw, tile));
        }
    }

    /** Positions already owned by a Nukkit tile, so a sidecar FlowerPot is never duplicated. */
    private Set<Long> occupiedTileHashes(DimensionData dimension) {
        Set<Long> occupied = new HashSet<>();
        if (this.NBTtiles == null) {
            return occupied;
        }
        for (CompoundTag tile : this.NBTtiles) {
            if (tile.containsInt("x") && tile.containsInt("y") && tile.containsInt("z")) {
                occupied.add(Level.blockHash(tile.getInt("x"), tile.getInt("y"), tile.getInt("z"), dimension));
            }
        }
        return occupied;
    }

    /** One FlowerPot tile per potted cell; empty or unknown plants keep item 0. */
    private List<CompoundTag> synthesizeFlowerPotTiles(DimensionData dimension, Set<Long> occupied) {
        List<CompoundTag> synthesized = new ArrayList<>();
        boolean warned = false;
        int sectionOffset = this.getSectionOffset();
        for (int i = 0; i < this.sections.length; i++) {
            if (!(this.sections[i] instanceof ChunkSection section)) {
                continue;
            }
            int sectionY = i - sectionOffset;
            for (Map.Entry<Integer, String> plant : section.getPottedPlants().entrySet()) {
                int cell = plant.getKey();
                int x = (this.getX() << 4) | ((cell >> 8) & 0x0f);
                int y = (sectionY << 4) | (cell & 0x0f);
                int z = (this.getZ() << 4) | ((cell >> 4) & 0x0f);
                // Four-argument hash: the deprecated three-argument overload rejects this dimension's y range.
                if (!occupied.add(Level.blockHash(x, y, z, dimension))) {
                    continue;
                }
                if (synthesized.size() >= MAX_SYNTHESIZED_FLOWER_POTS) {
                    warned = this.warnFlowerPotCap(warned);
                    continue;
                }
                synthesized.add(flowerPotTile(x, y, z, plant.getValue()));
            }
        }
        return synthesized;
    }

    private boolean warnFlowerPotCap(boolean warned) {
        if (!warned) {
            log.warn("[anvil] chunk {},{}: more than {} potted plants, keeping the pots only",
                    this.getX(), this.getZ(), MAX_SYNTHESIZED_FLOWER_POTS);
        }
        return true;
    }

    private static CompoundTag flowerPotTile(int x, int y, int z, String plant) {
        int[] legacy = PottedPlantMapping.EMPTY.equals(plant) ? null : PottedPlantMapping.toLegacyItem(plant);
        return new CompoundTag()
                .putString("id", BlockEntity.FLOWER_POT)
                .putInt("x", x)
                .putInt("y", y)
                .putInt("z", z)
                .putShort("item", legacy == null ? 0 : legacy[0])
                .putInt("data", legacy == null ? 0 : legacy[1]);
    }

    /**
     * Java potted states for one section. An initialized chunk reads its live FlowerPot block
     * entities; a chunk that was decoded but never initialized (the save path can reach one
     * through {@code RegionLoader.writeChunk}) still has only the decode map, which cannot be stale
     * because nothing has touched the chunk's blocks yet.
     * <p>
     * 某 section 的 Java 花盆状态。已初始化的区块读活动的 FlowerPot 方块实体；已解码但未初始化的
     * 区块（保存路径可能经 {@code RegionLoader.writeChunk} 到达）只有解码表，而它在区块尚未挂到
     * Level 前不可能过期。
     */
    private Map<Integer, JeBlockState> pottedPlantsOfSection(int sectionY) {
        if (!this.isInitialized()) {
            return this.decodedPottedPlants(sectionY);
        }
        Map<Integer, JeBlockState> plants = null;
        for (BlockEntity blockEntity : this.getBlockEntitiesOfSection(sectionY)) {
            if (!(blockEntity instanceof BlockEntityFlowerPot flowerPot)) {
                continue;
            }
            int x = flowerPot.getFloorX();
            int y = flowerPot.getFloorY();
            int z = flowerPot.getFloorZ();
            if (this.getBlockId(x & 0x0f, y, z & 0x0f) != BlockID.FLOWER_POT_BLOCK) {
                continue;
            }
            JeBlockState state = PottedPlantMapping.toJavaState(flowerPot.namedTag.getShort("item"),
                    flowerPot.namedTag.getInt("data"));
            if (state == null) {
                continue;
            }
            if (plants == null) {
                plants = new HashMap<>();
            }
            plants.put(ChunkSection.cellIndex(x & 0x0f, y & 0x0f, z & 0x0f), state);
        }
        return plants == null ? Collections.emptyMap() : plants;
    }

    /**
     * Potted states read at decode time; empty pots are written from the block itself.
     * <p>
     * 解码期读到的盆内植物状态；空盆由方块本身写出。
     */
    private Map<Integer, JeBlockState> decodedPottedPlants(int sectionY) {
        int index = sectionY + this.getSectionOffset();
        if (index < 0 || index >= this.sections.length
                || !(this.sections[index] instanceof ChunkSection section)) {
            return Collections.emptyMap();
        }
        Map<Integer, String> decoded = section.getPottedPlants();
        if (decoded.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Integer, JeBlockState> plants = new HashMap<>();
        for (Map.Entry<Integer, String> plant : decoded.entrySet()) {
            if (PottedPlantMapping.EMPTY.equals(plant.getValue())) {
                continue;
            }
            // The decode map holds Bedrock item names; the palette needs the Java potted_* block.
            int[] legacy = PottedPlantMapping.toLegacyItem(plant.getValue());
            JeBlockState state = legacy == null ? null
                    : PottedPlantMapping.toJavaState(legacy[0], legacy[1]);
            if (state != null) {
                plants.put(plant.getKey(), state);
            }
        }
        return plants.isEmpty() ? Collections.emptyMap() : plants;
    }

    /**
     * Turns colored bed names read from Java palettes into Bed block entity NBT, so the Bedrock
     * client renders the same color. The block itself is the shared {@code bed} block.
     * <p>
     * 把从 Java 调色板读到的彩色床名转成 Bed 方块实体 NBT，让 Bedrock 客户端渲染相同颜色。
     * 方块本身是共享的 {@code bed}。
     */
    private void addSynthesizedBedTiles() {
        Set<Long> occupied = this.occupiedTileHashes(dimension);
        List<CompoundTag> synthesized = new ArrayList<>();
        boolean warned = false;
        int sectionOffset = this.getSectionOffset();
        for (int i = 0; i < this.sections.length; i++) {
            if (!(this.sections[i] instanceof ChunkSection section)) {
                continue;
            }
            int sectionY = i - sectionOffset;
            for (Map.Entry<Integer, String> entry : section.getBedColors().entrySet()) {
                int cell = entry.getKey();
                int x = (this.getX() << 4) | ((cell >> 8) & 0x0f);
                int y = (sectionY << 4) | (cell & 0x0f);
                int z = (this.getZ() << 4) | ((cell >> 4) & 0x0f);
                if (!occupied.add(Level.blockHash(x, y, z, dimension))) {
                    continue;
                }
                if (synthesized.size() >= MAX_SYNTHESIZED_BEDS) {
                    warned = this.warnBedCap(warned);
                    continue;
                }
                CompoundTag tile = bedTile(x, y, z, entry.getValue());
                if (tile != null) {
                    synthesized.add(tile);
                }
            }
        }
        if (synthesized.isEmpty()) {
            return;
        }
        if (this.NBTtiles == null) {
            this.NBTtiles = new ArrayList<>();
        }
        this.NBTtiles.addAll(synthesized);
    }

    private boolean warnBedCap(boolean warned) {
        if (!warned) {
            log.warn("[anvil] chunk {},{}: more than {} colored beds, keeping the blocks only",
                    this.getX(), this.getZ(), MAX_SYNTHESIZED_BEDS);
        }
        return true;
    }

    private static CompoundTag bedTile(int x, int y, int z, String color) {
        int data = bedColorData(color);
        if (data < 0) {
            return null;
        }
        return new CompoundTag()
                .putString("id", BlockEntity.BED)
                .putInt("x", x)
                .putInt("y", y)
                .putInt("z", z)
                .putByte("color", data);
    }

    /** Java bed states for one section, read from live Bed block entities or the decode map. */
    private Map<Integer, JeBlockState> bedStatesOfSection(int sectionY) {
        if (!this.isInitialized()) {
            return this.decodedBedStates(sectionY);
        }
        JeBlockMapper mapper = JeBlockMapper.get();
        Map<Integer, JeBlockState> beds = null;
        for (BlockEntity blockEntity : this.getBlockEntitiesOfSection(sectionY)) {
            if (!(blockEntity instanceof BlockEntityBed bed)) {
                continue;
            }
            int x = bed.getFloorX();
            int y = bed.getFloorY();
            int z = bed.getFloorZ();
            if (this.getBlockId(x & 0x0f, y, z & 0x0f) != BlockID.BED_BLOCK) {
                continue;
            }
            JeBlockState state = bedJavaState(x, y, z, bedColorName(bed.color), mapper);
            if (state == null) {
                continue;
            }
            if (beds == null) {
                beds = new HashMap<>();
            }
            beds.put(ChunkSection.cellIndex(x & 0x0f, y & 0x0f, z & 0x0f), state);
        }
        return beds == null ? Collections.emptyMap() : beds;
    }

    private Map<Integer, JeBlockState> decodedBedStates(int sectionY) {
        int index = sectionY + this.getSectionOffset();
        if (index < 0 || index >= this.sections.length
                || !(this.sections[index] instanceof ChunkSection section)) {
            return Collections.emptyMap();
        }
        Map<Integer, String> decoded = section.getBedColors();
        if (decoded.isEmpty()) {
            return Collections.emptyMap();
        }
        JeBlockMapper mapper = JeBlockMapper.get();
        Map<Integer, JeBlockState> beds = new HashMap<>();
        for (Map.Entry<Integer, String> entry : decoded.entrySet()) {
            int cell = entry.getKey();
            int x = (this.getX() << 4) | ((cell >> 8) & 0x0f);
            int y = (sectionY << 4) | (cell & 0x0f);
            int z = (this.getZ() << 4) | ((cell >> 4) & 0x0f);
            JeBlockState state = bedJavaState(x, y, z, entry.getValue(), mapper);
            if (state != null) {
                beds.put(cell, state);
            }
        }
        return beds.isEmpty() ? Collections.emptyMap() : beds;
    }

    private JeBlockState bedJavaState(int x, int y, int z, String color, JeBlockMapper mapper) {
        if (color == null) {
            return null;
        }
        JeBlockState state = mapper.toJava(this.getFullBlock(x & 0x0f, y, z & 0x0f));
        // straw_bed is its own Bedrock block and must keep its name.
        // straw_bed 有自己的 Bedrock 方块，必须保留原名。
        if (!state.getName().endsWith("_bed") || "minecraft:straw_bed".equals(state.getName())) {
            return null;
        }
        return new JeBlockState("minecraft:" + color + "_bed", state.getProperties());
    }

    private static int bedColorData(String color) {
        return BED_COLOR_DATA.getOrDefault(color, -1);
    }

    private static String bedColorName(int woolData) {
        return DyeColor.getByWoolData(woolData).getName().toLowerCase(Locale.ROOT).replace(' ', '_');
    }

    /**
     * Turns colored banner names read from Java palettes into Banner block entity NBT, so the
     * Bedrock client renders the same color and keeps the Java pattern layers. The block itself is
     * the shared {@code standing_banner}/{@code wall_banner}.
     * <p>
     * 把从 Java 调色板读到的彩色旗帜名转成 Banner 方块实体 NBT，让 Bedrock 客户端渲染相同颜色并
     * 保留 Java 图案层。方块本身是共享的 {@code standing_banner}/{@code wall_banner}。
     */
    private void addSynthesizedBannerTiles() {
        Set<Long> occupied = this.occupiedTileHashes(dimension);
        List<CompoundTag> synthesized = new ArrayList<>();
        boolean warned = false;
        int sectionOffset = this.getSectionOffset();
        for (int i = 0; i < this.sections.length; i++) {
            if (!(this.sections[i] instanceof ChunkSection section)) {
                continue;
            }
            int sectionY = i - sectionOffset;
            for (Map.Entry<Integer, String> entry : section.getBannerColors().entrySet()) {
                int cell = entry.getKey();
                int x = (this.getX() << 4) | ((cell >> 8) & 0x0f);
                int y = (sectionY << 4) | (cell & 0x0f);
                int z = (this.getZ() << 4) | ((cell >> 4) & 0x0f);
                if (!occupied.add(Level.blockHash(x, y, z, dimension))) {
                    continue;
                }
                if (synthesized.size() >= MAX_SYNTHESIZED_BANNERS) {
                    warned = this.warnBannerCap(warned);
                    continue;
                }
                CompoundTag tile = new BannerCell(x, y, z, entry.getValue(),
                        this.storedBannerAt(x, y, z)).toTile();
                if (tile != null) {
                    synthesized.add(tile);
                }
            }
        }
        if (synthesized.isEmpty()) {
            return;
        }
        if (this.NBTtiles == null) {
            this.NBTtiles = new ArrayList<>();
        }
        this.NBTtiles.addAll(synthesized);
    }

    private boolean warnBannerCap(boolean warned) {
        if (!warned) {
            log.warn("[anvil] chunk {},{}: more than {} colored banners, keeping the blocks only",
                    this.getX(), this.getZ(), MAX_SYNTHESIZED_BANNERS);
        }
        return true;
    }

    /** One banner cell to synthesize: world position, dye color and stored Nukkit-shaped banner NBT. */
    private record BannerCell(int x, int y, int z, String color, CompoundTag stored) {

        CompoundTag toTile() {
            DyeColor dye = BannerMapping.dyeColor(this.color);
            if (dye == null) {
                return null;
            }
            CompoundTag tile = new CompoundTag()
                    .putString("id", BlockEntity.BANNER)
                    .putInt("x", this.x)
                    .putInt("y", this.y)
                    .putInt("z", this.z)
                    .putInt("Base", dye.getDyeData() & 0x0f)
                    .putByte("color", dye.getWoolData())
                    .putList(this.stored == null ? new ListTag<>("Patterns")
                            : this.stored.getList("Patterns", CompoundTag.class));
            // Nukkit does not model the banner name, but the tag survives in the block entity and is
            // copied back on save instead of being dropped.
            // Nukkit 不建模旗帜自定义名，但标签留在方块实体里，保存时原样写回而不是丢弃。
            if (this.stored != null && this.stored.contains("CustomName")) {
                tile.put("CustomName", this.stored.get("CustomName"));
            }
            return tile;
        }
    }

    /**
     * Stored banner data at this position in Nukkit's own shape, or null. Root-level Java entities
     * use the 1.20.5+ {@code patterns} schema, while pre-1.18 tiles already store Nukkit's
     * {@code Patterns} codes.
     * <p>
     * 该位置已存的旗帜数据，统一成 Nukkit 自己的格式；根级 Java 实体用 1.20.5+ 的
     * {@code patterns} 结构，1.18 以前的方块实体已经就是 Nukkit 的 {@code Patterns} 代码。
     */
    private CompoundTag storedBannerAt(int x, int y, int z) {
        long position = Level.blockHash(x, y, z, dimension);
        CompoundTag modern = findStoredBanner(this.jeBlockEntities, position, dimension);
        if (modern != null) {
            CompoundTag stored = new CompoundTag();
            // 1.20.5 renamed Patterns/Pattern to patterns/pattern and switched to namespaced ids;
            // older root-level chunks still carry Nukkit's short codes.
            ListTag<CompoundTag> modernPatterns = modern.getList("patterns", CompoundTag.class);
            ListTag<CompoundTag> patterns = modernPatterns.size() > 0
                    ? BannerMapping.toBedrockPatterns(modernPatterns)
                    : modern.getList("Patterns", CompoundTag.class);
            if (patterns.size() > 0) {
                stored.putList(patterns);
            }
            if (modern.contains("CustomName")) {
                stored.put("CustomName", modern.get("CustomName"));
            }
            return stored;
        }
        return findStoredBanner(this.legacyTiles, position, dimension);
    }

    private static CompoundTag findStoredBanner(List<CompoundTag> source, long position, DimensionData dimension) {
        if (source == null) {
            return null;
        }
        for (CompoundTag tag : source) {
            if ("minecraft:banner".equals(tag.getString("id"))
                    && Level.blockHash(tag.getInt("x"), tag.getInt("y"), tag.getInt("z"), dimension) == position) {
                return tag;
            }
        }
        return null;
    }

    /** Java banner states for one section, read from live Banner block entities or the decode map. */
    private Map<Integer, JeBlockState> bannerStatesOfSection(int sectionY) {
        if (!this.isInitialized()) {
            return this.decodedBannerStates(sectionY);
        }
        JeBlockMapper mapper = JeBlockMapper.get();
        Map<Integer, JeBlockState> banners = null;
        for (BlockEntity blockEntity : this.getBlockEntitiesOfSection(sectionY)) {
            if (!(blockEntity instanceof BlockEntityBanner banner)) {
                continue;
            }
            int x = banner.getFloorX();
            int y = banner.getFloorY();
            int z = banner.getFloorZ();
            int blockId = this.getBlockId(x & 0x0f, y, z & 0x0f);
            if (blockId != BlockID.STANDING_BANNER && blockId != BlockID.WALL_BANNER) {
                continue;
            }
            JeBlockState state = bannerJavaState(x, y, z, bannerColorName(banner), mapper);
            if (state == null) {
                continue;
            }
            if (banners == null) {
                banners = new HashMap<>();
            }
            banners.put(ChunkSection.cellIndex(x & 0x0f, y & 0x0f, z & 0x0f), state);
        }
        return banners == null ? Collections.emptyMap() : banners;
    }

    private Map<Integer, JeBlockState> decodedBannerStates(int sectionY) {
        int index = sectionY + this.getSectionOffset();
        if (index < 0 || index >= this.sections.length
                || !(this.sections[index] instanceof ChunkSection section)) {
            return Collections.emptyMap();
        }
        Map<Integer, String> decoded = section.getBannerColors();
        if (decoded.isEmpty()) {
            return Collections.emptyMap();
        }
        JeBlockMapper mapper = JeBlockMapper.get();
        Map<Integer, JeBlockState> banners = new HashMap<>();
        for (Map.Entry<Integer, String> entry : decoded.entrySet()) {
            int cell = entry.getKey();
            int x = (this.getX() << 4) | ((cell >> 8) & 0x0f);
            int y = (sectionY << 4) | (cell & 0x0f);
            int z = (this.getZ() << 4) | ((cell >> 4) & 0x0f);
            JeBlockState state = bannerJavaState(x, y, z, entry.getValue(), mapper);
            if (state != null) {
                banners.put(cell, state);
            }
        }
        return banners.isEmpty() ? Collections.emptyMap() : banners;
    }

    private JeBlockState bannerJavaState(int x, int y, int z, String color, JeBlockMapper mapper) {
        if (color == null) {
            return null;
        }
        JeBlockState state = mapper.toJava(this.getFullBlock(x & 0x0f, y, z & 0x0f));
        String name = state.getName();
        if (name.endsWith("_wall_banner")) {
            return new JeBlockState("minecraft:" + color + "_wall_banner", state.getProperties());
        }
        if (!name.endsWith("_banner")) {
            return null;
        }
        return new JeBlockState("minecraft:" + color + "_banner", state.getProperties());
    }

    /** Banner color from {@code Base} (dye data), falling back to the legacy {@code color} byte. */
    private static String bannerColorName(BlockEntityBanner banner) {
        DyeColor color = banner.namedTag.contains("Base")
                ? DyeColor.getByDyeData(banner.namedTag.getInt("Base") & 0x0f)
                : DyeColor.getByWoolData(banner.color);
        return color == null ? null : BannerMapping.colorName(color);
    }

    private ListTag<CompoundTag> writeSections(int sectionOffset) {
        ListTag<CompoundTag> sectionsTag = new ListTag<>("sections");
        String[] changes = ChunkSection.changedBiomes(this.biomes, this.importedBiomes);
        for (int i = 0; i < this.sections.length; i++) {
            if (!(this.sections[i] instanceof ChunkSection section)) {
                continue;
            }
            int sectionY = i - sectionOffset;
            Map<Integer, JeBlockState> overrides = this.pottedPlantsOfSection(sectionY);
            Map<Integer, JeBlockState> beds = this.bedStatesOfSection(sectionY);
            Map<Integer, JeBlockState> banners = this.bannerStatesOfSection(sectionY);
            if (!beds.isEmpty() || !banners.isEmpty()) {
                Map<Integer, JeBlockState> merged = new HashMap<>(overrides);
                merged.putAll(beds);
                merged.putAll(banners);
                overrides = merged;
            }
            CompoundTag tag = section.writeChunkSection(overrides);
            section.writeChunkBiomes(tag, this.biomes, changes);
            sectionsTag.add(tag);
        }
        return sectionsTag;
    }

    private void writeExtraLayers(CompoundTag sidecar) {
        ListTag<CompoundTag> layers = new ListTag<>("ExtraLayers");
        JeBlockMapper mapper = JeBlockMapper.get();
        for (var section : this.sections) {
            if (!(section instanceof ChunkSection anvilSection)) {
                continue;
            }
            int[] base = anvilSection.collectUnmappedFirstLayer(mapper);
            int[] second = anvilSection.collectUnmappedSecondLayer(mapper);
            int[] biomeRanges = anvilSection.collectUnmappedBiomes(this.biomes);
            if (base.length == 0 && second.length == 0 && biomeRanges.length == 0) {
                continue;
            }
            CompoundTag entry = new CompoundTag().putByte("Y", section.getY());
            if (base.length != 0) {
                entry.putIntArray("BaseCells", base);
            }
            if (second.length != 0) {
                entry.putIntArray("Cells", second);
            }
            if (biomeRanges.length != 0) {
                entry.putIntArray("BiomeRanges", biomeRanges);
            }
            layers.add(entry);
        }
        if (!layers.isEmpty()) {
            sidecar.putList(layers);
        }
    }

    private CompoundTag buildSidecar() {
        CompoundTag sidecar = new CompoundTag();
        // 单格地表修改只在对应 section 内，不能让无调色板的层继承该修改。
        // Keep the original columns for sections without palettes, independent of single-cell edits.
        sidecar.putByteArray("Biomes", this.biomes);
        sidecar.putBoolean("Biomes3D", true);
        sidecar.putBoolean("TerrainPopulated", this.terrainPopulated);
        sidecar.putBoolean("TerrainGenerated", this.terrainGenerated);
        sidecar.putBoolean("LightPopulated", this.lightPopulated);
        sidecar.putCompound("NukkitStructureState", this.saveStructureState());

        var extraData = this.getBlockExtraDataArray();
        if (!extraData.isEmpty()) {
            BinaryStream stream = new BinaryStream(4 + extraData.size() * 6);
            stream.putInt(extraData.size());
            for (var entry : extraData.entrySet()) {
                stream.putInt(entry.getKey());
                stream.putShort(entry.getValue());
            }
            sidecar.putByteArray("ExtraData", stream.getBuffer());
        }

        this.writeExtraLayers(sidecar);
        this.writeEntities(sidecar);
        this.writeTileTicks(sidecar);
        this.writePreservedJavaData(sidecar);
        return sidecar;
    }

    private void writeEntities(CompoundTag sidecar) {
        ListTag<CompoundTag> entities = new ListTag<>("Entities");
        for (Entity entity : this.getEntities().values()) {
            if (!(entity instanceof Player) && !entity.closed && entity.canBeSavedWithChunk()) {
                entity.saveNBT();
                entities.add(entity.namedTag);
            }
        }
        for (CompoundTag preserved : this.getPreservedEntityNbt()) {
            entities.add(preserved);
        }
        sidecar.putList(entities);
        if (this.javaEntitiesHandled) {
            // Marks an empty live list too: without it, a dead last mob would re-import the Java
            // entity on the next load and respawn.
            sidecar.putBoolean("JeEntitiesHandled", true);
        }

        ListTag<CompoundTag> tiles = new ListTag<>("TileEntities");
        tiles.setAll(getBlockEntityTagsForSave(tile -> !tile.closed));
        sidecar.putList(tiles);
    }

    private void writeTileTicks(CompoundTag sidecar) {
        ListTag<CompoundTag> tileTicks = new ListTag<>("TileTicks");
        cn.nukkit.level.Level level = this.provider == null ? null : this.provider.getLevel();
        if (level != null) {
            var entries = level.getPendingBlockUpdates(this);
            if (entries != null) {
                long now = level.getCurrentTick();
                for (var entry : entries) {
                    tileTicks.add(new CompoundTag()
                            .putString("i", entry.block.getSaveId())
                            .putInt("x", entry.pos.getFloorX())
                            .putInt("y", entry.pos.getFloorY())
                            .putInt("z", entry.pos.getFloorZ())
                            .putInt("t", (int) (entry.delay - now))
                            .putInt("p", entry.priority));
                }
            }
        }
        var deferred = this.getDeferredBlockUpdates();
        if (deferred != null) {
            for (var entry : deferred) {
                tileTicks.add(new CompoundTag()
                        .putString("i", entry.getBlock().getSaveId())
                        .putInt("x", entry.getX())
                        .putInt("y", entry.getY())
                        .putInt("z", entry.getZ())
                        .putInt("t", entry.getDelay())
                        .putInt("p", entry.getPriority()));
            }
        }
        sidecar.putList(tileTicks);
    }

    private void writePreservedJavaData(CompoundTag sidecar) {
        // Pre-1.18 actor NBT that has no Nukkit equivalent yet: preserve verbatim across save cycles.
        if (this.legacyEntities != null) {
            sidecar.putList(new ListTag<CompoundTag>("LegacyEntities", new ArrayList<>(this.legacyEntities)));
        }
        if (this.legacyTiles != null) {
            sidecar.putList(new ListTag<CompoundTag>("LegacyTiles", new ArrayList<>(this.legacyTiles)));
        }
        if (this.legacyTicks != null) {
            sidecar.putList(new ListTag<CompoundTag>("LegacyTicks", new ArrayList<>(this.legacyTicks)));
        }
        if (this.legacyLiquidTicks != null) {
            sidecar.putList(new ListTag<CompoundTag>("LegacyLiquidTicks", new ArrayList<>(this.legacyLiquidTicks)));
        }
        if (this.legacyStructures != null) {
            sidecar.putCompound("LegacyStructures", this.legacyStructures);
        }
        // Java Edition root-level data, kept apart from Nukkit's own entities/tiles/ticks above.
        if (this.jeBlockEntities != null) {
            sidecar.putList(preservedList("JeBlockEntities", this.jeBlockEntities));
        }
        if (this.jeBlockTicks != null) {
            sidecar.putList(preservedList("JeBlockTicks", this.jeBlockTicks));
        }
        if (this.jeFluidTicks != null) {
            sidecar.putList(preservedList("JeFluidTicks", this.jeFluidTicks));
        }
        if (this.jeEntities != null) {
            sidecar.putList(preservedList("JeEntities", this.jeEntities));
        }
        if (this.jeStructures != null) {
            sidecar.putCompound("JeStructures", this.jeStructures);
        }
    }

    @Override
    public boolean compress() {
        boolean result = super.compress();
        for (cn.nukkit.level.format.ChunkSection section : getSections()) {
            if (section instanceof ChunkSection anvilSection && !anvilSection.isEmpty()) {
                result |= anvilSection.compress();
            }
        }
        return result;
    }

    @Override
    @Nullable
    public BlockStateSnapshot getBlockStateSnapshot(int x, int y, int z) {
        return getSection(y >> 4) instanceof ChunkSection section ? section.getBlockStateSnapshot(x & 15, y & 15, z & 15) : null;
    }

    public static Chunk getEmptyChunk(int chunkX, int chunkZ) {
        return getEmptyChunk(chunkX, chunkZ, null);
    }

    public static Chunk getEmptyChunk(int chunkX, int chunkZ, LevelProvider provider) {
        try {
            Chunk chunk = provider != null ? new Chunk(provider, null) : new Chunk(ModernAnvil.class, null);
            chunk.setPosition(chunkX, chunkZ);
            chunk.inhabitedTime = 0;
            chunk.terrainGenerated = false;
            chunk.terrainPopulated = false;
            return chunk;
        } catch (Exception e) {
            return null;
        }
    }
}
