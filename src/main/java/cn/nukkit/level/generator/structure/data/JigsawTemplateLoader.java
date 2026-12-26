package cn.nukkit.level.generator.structure.data;

import cn.nukkit.GameVersion;
import cn.nukkit.block.*;
import cn.nukkit.level.BlockPalette;
import cn.nukkit.level.structure.Structure;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.IntTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.Tag;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteOrder;
import java.util.*;
import java.util.zip.GZIPInputStream;

/**
 * 解析 {@code structures/structures.nbt}：目录树展平成“路径即名”的模板表，并把状态哈希换成旧版方块 ID。
 * 叶子为 {@code size/blocks/palette}，0 表示结构空位；迁移模板额外保存 {@code legacy_ids} 和
 * {@code legacy_order}，保留旧版方块别名及原始随机顺序。
 * <p>
 * Parses {@code structures/structures.nbt}: flattens the group tree into templates keyed by
 * their path and converts state hashes to legacy block ids. Leaves are
 * {@code {size:int[3], blocks:byte[], palette:list<int>}}; each palette int is the FNV-1a 32 state
 * hash of a little-endian {@code {name, states}} tag, and {@code blocks[k] = 0} is structure void.
 * Migrated legacy templates also carry {@code legacy_ids} and {@code legacy_order} to preserve aliases
 * such as chest meta 0 and the original random-processing order.
 * <p>
 * 容器包含 1149 个模板。化石、海底遗迹、沉船、掠夺者前哨站和雪屋保留旧版尺寸、方块 ID 与方块实体，
 * 以免统一资源存储改变世界生成；其余尚未接入的组（如 village）不应假设已被 populator 使用。
 * <p>
 * The container holds 1149 templates. Fossils, ocean ruins, shipwrecks, pillager outposts and igloos
 * retain their legacy dimensions, block ids and block entities so resource unification does not alter
 * world generation. Groups not wired into populators yet, such as village, must not be assumed to be used.
 */
final class JigsawTemplateLoader {

    private static final Logger LOG = LogManager.getLogger(JigsawTemplateLoader.class);

    private record ParsedPalette(List<CompoundTag> states, int[] legacyIds) {
    }

    /**
     * 状态哈希必须用 1.26.40 调色板解析：最新版调色板改过属性集，12784 个条目里会丢 2505 个。
     * <p>
     * State hashes must be resolved with the 1.26.40 palette: the newest palette changed state sets
     * and misses 2505 of the 12784 entries.
     */
    private static final GameVersion PALETTE_VERSION = GameVersion.V1_26_40;
    private static final String RESOURCE = "/structures/structures.nbt";
    private static final String JIGSAW_BLOCK = "minecraft:jigsaw";
    private static final Map<String, List<JigsawConnectorLoader.Entry>> CONNECTORS =
            JigsawConnectorLoader.load();

    /**
     * JE 与基岩版名字不同的方块；final_state 用 JE 名，查调色板前先换算。
     * <p>
     * Blocks whose JE name differs from Bedrock; final_state uses JE names and must be translated
     * before the palette lookup.
     */
    private static final Map<String, String> BEDROCK_NAMES = Map.of(
            "minecraft:dirt_path", "minecraft:grass_path",
            "minecraft:cobblestone_stairs", "minecraft:stone_stairs",
            "minecraft:snow_block", "minecraft:snow",
            "minecraft:waxed_copper_block", "minecraft:waxed_copper",
            "minecraft:oak_fence_gate", "minecraft:fence_gate",
            "minecraft:tripwire", "minecraft:trip_wire");

    private JigsawTemplateLoader() {
    }

    static Map<String, JigsawTemplate> load() {
        try (InputStream stream = JigsawTemplateLoader.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("Missing structure template resource " + RESOURCE);
            }
            CompoundTag root = (CompoundTag) NBTIO.readTag(new GZIPInputStream(stream), ByteOrder.BIG_ENDIAN, false);
            Map<String, JigsawTemplate> result = new TreeMap<>();
            BlockPalette palette = Palette.INSTANCE;
            collect("", root, palette, result);
            for (String name : CONNECTORS.keySet()) {
                if (!result.containsKey(name)) {
                    throw new IllegalStateException("Jigsaw connector data references missing template " + name);
                }
            }
            return Collections.unmodifiableMap(result);
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to read " + RESOURCE, e);
        }
    }

    /**
     * 容器是“分组目录 → 模板”的两三层嵌套，模板本身用 {@code size/blocks/palette} 判定。
     * <p>
     * The container nests templates one to three levels deep under group names; a template is
     * recognised by its {@code size/blocks/palette} keys.
     */
    private static void collect(String prefix, CompoundTag node, BlockPalette palette,
                                Map<String, JigsawTemplate> out) {
        for (Map.Entry<String, Tag> entry : node.getTags().entrySet()) {
            if (!(entry.getValue() instanceof CompoundTag child)) {
                continue;
            }
            String name = prefix.isEmpty() ? entry.getKey() : prefix + "/" + entry.getKey();
            if (isTemplate(child)) {
                out.put(name, parse(name, child, palette));
            } else {
                collect(name, child, palette, out);
            }
        }
    }

    private static boolean isTemplate(CompoundTag tag) {
        return tag.containsList("palette") && tag.contains("blocks") && tag.contains("size");
    }

    private static JigsawTemplate parse(String name, CompoundTag tag, BlockPalette palette) {
        int[] size = tag.getIntArray("size");
        if (size.length < 3) {
            throw new IllegalStateException("Template " + name + " has no size");
        }
        int sizeX = size[0];
        int sizeY = size[1];
        int sizeZ = size[2];
        int volume = Structure.volume(sizeX, sizeY, sizeZ);
        byte[] blocks = tag.getByteArray("blocks");
        if (blocks.length != volume) {
            throw new IllegalStateException("Template " + name + " has " + blocks.length
                    + " cells but size " + sizeX + "x" + sizeY + "x" + sizeZ);
        }

        ParsedPalette paletteData = readPalette(tag, name, palette);
        int paletteSize = paletteData.states().size();

        // 容器按 x 最快变化存放（blocks[x + sizeX * (y + sizeY * z)]），MOT 按 z 最快，加载时转置
        // The container stores x fastest, MOT stores z fastest, so transpose while copying
        int[] layer0 = new int[volume];
        int[] layer1 = new int[volume];
        Arrays.fill(layer1, Structure.VOID);
        for (int x = 0; x < sizeX; x++) {
            for (int y = 0; y < sizeY; y++) {
                for (int z = 0; z < sizeZ; z++) {
                    int paletteIndex = (blocks[x + sizeX * (y + sizeY * z)] & 0xff) - 1;
                    if (paletteIndex >= paletteSize) {
                        throw new IllegalStateException("Template " + name + " references palette entry "
                                + paletteIndex + " of " + paletteSize);
                    }
                    layer0[x * sizeY * sizeZ + y * sizeZ + z] = paletteIndex < 0 ? Structure.VOID : paletteIndex;
                }
            }
        }

        Structure structure = new Structure(sizeX, sizeY, sizeZ, paletteData.states(), paletteData.legacyIds(), layer0, layer1,
                readBlockEntities(tag, sizeX, sizeY, sizeZ), readEntities(tag), new BlockVector3(0, 0, 0));
        List<JigsawTemplate.Jigsaw> jigsaws = applyConnectors(name, readJigsaws(tag, structure), structure, palette);
        return new JigsawTemplate(name, structure, jigsaws, readLegacyOrder(tag, name, layer0));
    }

    /**
     * 把侧车的 name/target/pool/final_state 按坐标并入容器推导出的连接点；覆盖不完整视为数据错误。
     * <p>
     * Merges the sidecar's name/target/pool/final_state onto the container-derived connectors by
     * position; incomplete coverage is a data error.
     */
    private static List<JigsawTemplate.Jigsaw> applyConnectors(
            String name, List<JigsawTemplate.Jigsaw> jigsaws, Structure structure, BlockPalette palette) {
        List<JigsawConnectorLoader.Entry> entries = CONNECTORS.get(name);
        if (entries == null) {
            return jigsaws;
        }
        Map<BlockVector3, JigsawConnectorLoader.Entry> byPosition = new HashMap<>();
        for (JigsawConnectorLoader.Entry entry : entries) {
            byPosition.put(new BlockVector3(entry.x(), entry.y(), entry.z()), entry);
        }
        List<JigsawTemplate.Jigsaw> result = new ArrayList<>(jigsaws.size());
        for (JigsawTemplate.Jigsaw jigsaw : jigsaws) {
            JigsawConnectorLoader.Entry entry = byPosition.remove(
                    new BlockVector3(jigsaw.x(), jigsaw.y(), jigsaw.z()));
            if (entry == null) {
                throw new IllegalStateException("Template " + name + " has connector without data at "
                        + jigsaw.x() + "," + jigsaw.y() + "," + jigsaw.z());
            }
            result.add(new JigsawTemplate.Jigsaw(jigsaw.x(), jigsaw.y(), jigsaw.z(),
                    jigsaw.facingDirection(), normalizeKey(entry.name()), normalizeKey(entry.target()),
                    normalizeKey(entry.pool()), resolveFinalState(entry.finalState(), structure, palette),
                    entry.orientation(), entry.placementPriority(), entry.selectionPriority()));
        }
        if (!byPosition.isEmpty()) {
            throw new IllegalStateException("Template " + name + " has " + byPosition.size()
                    + " connector entries without a jigsaw block");
        }
        return List.copyOf(result);
    }

    /**
     * final_state 字符串 → 旧版完整 ID；结构空位返回 {@link JigsawTemplate#FINAL_STATE_SKIP}。
     * <p>
     * final_state string to a legacy full id; structure void maps to
     * {@link JigsawTemplate#FINAL_STATE_SKIP}. Properties inside {@code [...]} are translated to the
     * legacy metadata bits of the block family, so connector stairs/fence gates/fences/slabs/campfires
     * keep their vanilla orientation instead of an arbitrary palette state.
     */
    private static int resolveFinalState(String state, Structure structure, BlockPalette palette) {
        String name = state == null || state.isEmpty() ? "minecraft:air" : state;
        int bracket = name.indexOf('[');
        Map<String, String> properties = bracket < 0 ? Map.of() : parseProperties(name, bracket);
        if (bracket >= 0) {
            name = name.substring(0, bracket);
        }
        name = BEDROCK_NAMES.getOrDefault(name, name);
        if ("minecraft:structure_void".equals(name)) {
            return JigsawTemplate.FINAL_STATE_SKIP;
        }
        // 模板自身的调色板优先，属性方块能拿到该版本的实际状态
        // Prefer the template's own palette, so stateful blocks get the version's actual state
        int legacy = findPaletteBlock(structure, name);
        if (legacy < 0) {
            CompoundTag tag = new CompoundTag().putString("name", name).putCompound("states", new CompoundTag());
            legacy = palette.getLegacyFullIdWithFallback(tag);
        }
        if (legacy < 0) {
            return BlockID.AIR << Block.DATA_BITS;
        }
        if (properties.isEmpty()) {
            return legacy;
        }
        int id = legacy >> Block.DATA_BITS;
        int meta = legacyMeta(id, legacy & Block.DATA_MASK, properties);
        if (meta < 0) {
            LOG.warn("Unsupported final_state properties {} for {}; keeping the palette default state",
                    properties, name);
            return legacy;
        }
        return id << Block.DATA_BITS | meta;
    }

    /**
     * 解析 {@code name[prop=value,...]} 的方括号部分；值不合法时返回空表，由调用方保留调色板默认状态。
     * <p>
     * Parses the bracket part of {@code name[prop=value,...]}; malformed values yield an empty map so the
     * caller keeps the palette default state.
     */
    private static Map<String, String> parseProperties(String state, int bracket) {
        int close = state.indexOf(']', bracket + 1);
        String body = state.substring(bracket + 1, close < 0 ? state.length() : close);
        Map<String, String> properties = new HashMap<>();
        for (String entry : body.split(",")) {
            int separator = entry.indexOf('=');
            if (separator <= 0 || separator == entry.length() - 1) {
                return Map.of();
            }
            properties.put(entry.substring(0, separator).trim(), entry.substring(separator + 1).trim());
        }
        return Map.copyOf(properties);
    }

    /**
     * 按方块族把 JE 状态属性写回旧版 meta；无法映射时返回 {@code -1}。
     * <p>
     * Applies the JE state properties to the legacy metadata of the block family; returns {@code -1}
     * when the family or a property value is not mapped. Properties without a legacy bit (waterlogged,
     * powered, signal_fire) are ignored. Unmentioned bits keep the palette default.
     */
    private static int legacyMeta(int id, int baseMeta, Map<String, String> properties) {
        if (BlockTypes.isStairs(id)) {
            return stairsMeta(baseMeta, properties);
        }
        if (BlockTypes.isFenceGate(id)) {
            return fenceGateMeta(baseMeta, properties);
        }
        if (BlockTypes.isFence(id)) {
            return fenceMeta(baseMeta, properties);
        }
        if (BlockTypes.isSlab(id)) {
            return slabMeta(baseMeta, properties);
        }
        if (id == BlockID.CAMPFIRE_BLOCK || id == BlockID.SOUL_CAMPFIRE_BLOCK) {
            return campfireMeta(baseMeta, properties);
        }
        return -1;
    }

    /**
     * 楼梯：低 2 位 weirdo_direction（E/W/S/N）、bit2 倒置、bit3-5 corner，与 {@link BlockStairs} 一致。
     * <p>
     * Stairs: low two bits weirdo_direction (E/W/S/N), bit 2 upside-down, bits 3-5 corner, matching
     * {@link BlockStairs}.
     */
    private static int stairsMeta(int baseMeta, Map<String, String> properties) {
        int meta = baseMeta;
        String facing = properties.get("facing");
        if (facing != null) {
            int direction = horizontalFromJe(facing, true);
            if (direction < 0) {
                return -1;
            }
            meta = meta & ~0x03 | direction;
        }
        String half = properties.get("half");
        if (half != null) {
            if ("top".equals(half)) {
                meta |= 0x04;
            } else if ("bottom".equals(half)) {
                meta &= ~0x04;
            } else {
                return -1;
            }
        }
        String shape = properties.get("shape");
        if (shape != null) {
            int corner = switch (shape) {
                case "straight" -> BlockStairs.CORNER_NONE;
                case "inner_left" -> BlockStairs.CORNER_INNER_LEFT;
                case "inner_right" -> BlockStairs.CORNER_INNER_RIGHT;
                case "outer_left" -> BlockStairs.CORNER_OUTER_LEFT;
                case "outer_right" -> BlockStairs.CORNER_OUTER_RIGHT;
                default -> -1;
            };
            if (corner < 0) {
                return -1;
            }
            meta = meta & ~BlockStairs.CORNER_MASK | corner << BlockStairs.CORNER_SHIFT;
        }
        return meta;
    }

    /**
     * 栅栏门：低 2 位方向、0x4 开启、0x8 in_wall，与 {@link BlockFenceGate} 一致。
     * <p>
     * Fence gate: low two bits direction, 0x4 open, 0x8 in_wall, matching {@link BlockFenceGate}.
     */
    private static int fenceGateMeta(int baseMeta, Map<String, String> properties) {
        int meta = baseMeta;
        String facing = properties.get("facing");
        if (facing != null) {
            int direction = horizontalFromJe(facing, false);
            if (direction < 0) {
                return -1;
            }
            meta = meta & ~BlockFenceGate.DIRECTIO_BIT | direction;
        }
        for (Map.Entry<String, Integer> bit : Map.of("open", BlockFenceGate.OPEN_BIT,
                "in_wall", BlockFenceGate.IN_WALL_BIT).entrySet()) {
            String value = properties.get(bit.getKey());
            if (value == null) {
                continue;
            }
            if ("true".equals(value)) {
                meta |= bit.getValue();
            } else if ("false".equals(value)) {
                meta &= ~bit.getValue();
            } else {
                return -1;
            }
        }
        return meta;
    }

    /**
     * 栅栏：连接位在 meta 高 4 位，低 4 位木种等 legacy 数据保持不变。
     * <p>
     * Fence: connection bits live in the upper four meta bits; the lower four (wood type and other
     * legacy data) are preserved.
     */
    private static int fenceMeta(int baseMeta, Map<String, String> properties) {
        int meta = baseMeta;
        for (Map.Entry<String, Integer> flag : Map.of("north", BlockFence.FLAG_CONNECTION_NORTH,
                "east", BlockFence.FLAG_CONNECTION_EAST,
                "south", BlockFence.FLAG_CONNECTION_SOUTH,
                "west", BlockFence.FLAG_CONNECTION_WEST).entrySet()) {
            String value = properties.get(flag.getKey());
            if (value == null) {
                continue;
            }
            if ("true".equals(value)) {
                meta |= flag.getValue();
            } else if ("false".equals(value)) {
                meta &= ~flag.getValue();
            } else {
                return -1;
            }
        }
        return meta;
    }

    /**
     * 台阶：{@code type=top} 置最高位，{@code bottom} 清最高位；{@code double} 由独立方块 ID 表示，保留原状态。
     * <p>
     * Slab: {@code type=top} sets the top bit and {@code bottom} clears it; {@code double} is a separate
     * block id, so the palette state is kept.
     */
    private static int slabMeta(int baseMeta, Map<String, String> properties) {
        String type = properties.get("type");
        if (type == null || "double".equals(type)) {
            return baseMeta;
        }
        return switch (type) {
            case "top" -> baseMeta | BlockSlab.SLAB_TOP_BIT;
            case "bottom" -> baseMeta & ~BlockSlab.SLAB_TOP_BIT;
            default -> -1;
        };
    }

    /**
     * 营火：低 2 位方向、0x4 熄灭；{@code lit=true} 清除熄灭位。
     * <p>
     * Campfire: low two bits direction and 0x4 extinguished; {@code lit=true} clears the extinguished bit.
     */
    private static int campfireMeta(int baseMeta, Map<String, String> properties) {
        // JE 营火省略朝向时默认朝北，调色板的首个状态可能朝南。
        // JE campfires default to north when facing is omitted, regardless of palette order.
        int direction = horizontalFromJe(properties.getOrDefault("facing", "north"), false);
        if (direction < 0) {
            return -1;
        }
        int meta = baseMeta & ~0x03 | direction;
        String lit = properties.get("lit");
        if (lit != null) {
            if ("true".equals(lit)) {
                meta &= ~0x04;
            } else if ("false".equals(lit)) {
                meta |= 0x04;
            } else {
                return -1;
            }
        }
        return meta;
    }

    /**
     * JE 水平朝向 → 旧版方向位：楼梯用 E/W/S/N = 0/1/2/3，其余方块用 {@code HORIZONTALS} 的 S/W/N/E 顺序。
     * <p>
     * JE horizontal facing to legacy direction bits: stairs use E/W/S/N = 0/1/2/3, other blocks follow
     * the S/W/N/E order of {@code BlockFace.HORIZONTALS}.
     */
    private static int horizontalFromJe(String facing, boolean stairs) {
        if (stairs) {
            return switch (facing) {
                case "east" -> 0;
                case "west" -> 1;
                case "south" -> 2;
                case "north" -> 3;
                default -> -1;
            };
        }
        return switch (facing) {
            case "south" -> 0;
            case "west" -> 1;
            case "north" -> 2;
            case "east" -> 3;
            default -> -1;
        };
    }

    /**
     * 模板调色板里同名方块的首个条目；优先无属性状态。
     * <p>
     * First same-name palette entry of the template, preferring a stateless state.
     */
    private static int findPaletteBlock(Structure structure, String name) {
        int stateful = -1;
        for (int i = 0; i < structure.getPalette().size(); i++) {
            CompoundTag state = structure.getPalette().get(i);
            if (!name.equals(state.getString("name")) || structure.getLegacyId(i) < 0) {
                continue;
            }
            if (state.getCompound("states").isEmpty()) {
                return structure.getLegacyId(i);
            }
            if (stateful < 0) {
                stateful = structure.getLegacyId(i);
            }
        }
        return stateful;
    }

    /**
     * 资源名去掉命名空间，与 {@code Jigsaws.normalizeKey} 一致。
     * <p>
     * Strips the namespace, matching {@code Jigsaws.normalizeKey}.
     */
    private static String normalizeKey(String key) {
        if (key == null) {
            return "";
        }
        int separator = key.indexOf(':');
        return separator >= 0 ? key.substring(separator + 1) : key;
    }

    private static ParsedPalette readPalette(CompoundTag tag, String name, BlockPalette palette) {
        ListTag<IntTag> hashes = tag.getList("palette", IntTag.class);
        int paletteSize = hashes.size();
        List<CompoundTag> states = new ArrayList<>(paletteSize);
        boolean hasLegacyIds = tag.contains("legacy_ids");
        int[] legacyIds = hasLegacyIds ? tag.getIntArray("legacy_ids") : new int[paletteSize];
        if (legacyIds.length != paletteSize) {
            throw new IllegalStateException("Template " + name + " has " + legacyIds.length
                    + " legacy ids but " + paletteSize + " palette entries");
        }
        for (int i = 0; i < paletteSize; i++) {
            int legacyId = hasLegacyIds ? legacyIds[i] : palette.getLegacyFullIdFromHashId(hashes.get(i).getData());
            legacyIds[i] = legacyId;
            CompoundTag state = legacyId < 0 ? null : palette.getBlockStateTag(legacyId);
            states.add(state == null ? unknownState() : state.copy());
        }
        return new ParsedPalette(states, legacyIds);
    }

    private static int[] readLegacyOrder(CompoundTag tag, String name, int[] layer0) {
        if (!tag.contains("legacy_order")) {
            return new int[0];
        }
        int[] order = tag.getIntArray("legacy_order");
        boolean[] seen = new boolean[layer0.length];
        for (int index : order) {
            if (index < 0 || index >= layer0.length || layer0[index] < 0 || seen[index]) {
                throw new IllegalStateException("Template " + name + " has invalid legacy order index " + index);
            }
            seen[index] = true;
        }
        for (int index = 0; index < layer0.length; index++) {
            if (layer0[index] >= 0 && !seen[index]) {
                throw new IllegalStateException("Template " + name + " omits block " + index + " from legacy order");
            }
        }
        return order;
    }

    /**
     * 与 {@code StructureIO} 一致的未知状态占位：{@code minecraft:unknown} 的哈希是 -2，旧版 ID 为 -1，
     * 解析为 {@code minecraft:info_update}；放置路径会跳过该格并保留原地形。
     * <p>
     * Unknown-state placeholder matching {@code StructureIO}: {@code minecraft:unknown} hashes to -2,
     * resolves to no legacy id and therefore to {@code minecraft:info_update}; the placement path skips
     * such cells and keeps the existing terrain.
     */
    private static CompoundTag unknownState() {
        return new CompoundTag().putString("name", "minecraft:unknown").putCompound("states", new CompoundTag());
    }

    /**
     * 可选方块实体，条目形如 {@code {x, y, z, id, nbt}}；旧版迁移模板用它保留战利品和生成标记。
     * <p>
     * Optional block entities, entries shaped {@code {x, y, z, id, nbt}}; migrated legacy templates
     * use them to retain loot and generation markers.
     */
    private static Map<Integer, CompoundTag> readBlockEntities(CompoundTag tag, int sizeX, int sizeY, int sizeZ) {
        if (!tag.containsList("block_entities")) {
            return Map.of();
        }
        Map<Integer, CompoundTag> result = new HashMap<>();
        for (CompoundTag entry : tag.getList("block_entities", CompoundTag.class).getAll()) {
            int x = entry.getInt("x");
            int y = entry.getInt("y");
            int z = entry.getInt("z");
            if (x < 0 || x >= sizeX || y < 0 || y >= sizeY || z < 0 || z >= sizeZ) {
                continue;
            }
            CompoundTag data = entry.containsCompound("nbt") ? entry.getCompound("nbt").copy() : new CompoundTag();
            if (data.getString("id").isEmpty()) {
                data.putString("id", entry.getString("id"));
            }
            data.putInt("x", x).putInt("y", y).putInt("z", z);
            result.put(x * sizeY * sizeZ + y * sizeZ + z, new CompoundTag().putCompound("block_entity_data", data));
        }
        return result;
    }

    private static List<CompoundTag> readEntities(CompoundTag tag) {
        if (!tag.containsList("entities")) {
            return List.of();
        }
        List<CompoundTag> entities = new ArrayList<>();
        for (CompoundTag entity : tag.getList("entities", CompoundTag.class).getAll()) {
            entities.add(entity.copy());
        }
        return entities;
    }

    /**
     * 容器没有显式 {@code jigsaw} 列表时，用调色板里的 {@code minecraft:jigsaw} 方块推导连接点。
     * <p>
     * Without an explicit {@code jigsaw} list, connectors are derived from the palette's
     * {@code minecraft:jigsaw} blocks.
     */
    private static List<JigsawTemplate.Jigsaw> readJigsaws(CompoundTag tag, Structure structure) {
        List<JigsawTemplate.Jigsaw> explicit = readExplicitJigsaws(tag);
        if (!explicit.isEmpty()) {
            return explicit;
        }
        List<JigsawTemplate.Jigsaw> derived = new ArrayList<>();
        for (int x = 0; x < structure.getSizeX(); x++) {
            for (int y = 0; y < structure.getSizeY(); y++) {
                for (int z = 0; z < structure.getSizeZ(); z++) {
                    int paletteIndex = structure.getBlockIndex(0, structure.index(x, y, z));
                    if (paletteIndex < 0) {
                        continue;
                    }
                    CompoundTag state = structure.getPalette().get(paletteIndex);
                    if (!JIGSAW_BLOCK.equals(state.getString("name"))) {
                        continue;
                    }
                    int facing = state.getCompound("states").getInt("facing_direction");
                    derived.add(new JigsawTemplate.Jigsaw(x, y, z, facing));
                }
            }
        }
        return List.copyOf(derived);
    }

    private static List<JigsawTemplate.Jigsaw> readExplicitJigsaws(CompoundTag tag) {
        if (!tag.containsList("jigsaw")) {
            return List.of();
        }
        List<JigsawTemplate.Jigsaw> explicit = new ArrayList<>();
        for (CompoundTag entry : tag.getList("jigsaw", CompoundTag.class).getAll()) {
            int[] pos = entry.contains("pos") ? entry.getIntArray("pos")
                    : new int[]{entry.getInt("x"), entry.getInt("y"), entry.getInt("z")};
            if (pos.length < 3) {
                continue;
            }
            int facing = entry.contains("facing") ? entry.getInt("facing") : entry.getInt("facing_direction");
            explicit.add(new JigsawTemplate.Jigsaw(pos[0], pos[1], pos[2], facing, entry.getString("target")));
        }
        return List.copyOf(explicit);
    }

    /**
     * 只用 1.26.40 的调色板做哈希解析；不走 {@code GlobalBlockPalette}，因为它的静态初始化依赖 Server 实例。
     * <p>
     * Hash resolution uses the 1.26.40 palette alone; {@code GlobalBlockPalette} is avoided because its
     * static initializer requires a live Server instance.
     */
    private static final class Palette {
        private static final BlockPalette INSTANCE = new BlockPalette(PALETTE_VERSION);
    }
}
