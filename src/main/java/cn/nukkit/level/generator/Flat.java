package cn.nukkit.level.generator;

import cn.nukkit.GameVersion;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.item.RuntimeItems;
import cn.nukkit.level.BlockPalette;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.object.ore.OreType;
import cn.nukkit.level.generator.populator.impl.PopulatorOre;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import com.google.gson.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public class Flat extends Generator {

    public static final String DEFAULT_PRESET = "2;7,2x3,2;1;";
    private static final Gson LAYER_JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private static final Pattern LEGACY_BLOCK = Pattern.compile("(?:(\\d{1,3})x)?(\\d{1,3})(?::(\\d{1,2}))?");

    private record Layer(int fullId, int count) {}

    @Override
    public int getId() {
        return TYPE_FLAT;
    }

    private ChunkManager level;

    private PopulatorOre ores;

    private final List<Layer> layers = new ArrayList<>();

    private final Map<String, Object> options;

    private int floorLevel;

    private int startY;

    private boolean prepared;

    private int biome;

    @Override
    public ChunkManager getChunkManager() {
        return level;
    }

    @Override
    public Map<String, Object> getSettings() {
        return this.options;
    }

    @Override
    public String getName() {
        return "flat";
    }

    public Flat() {
        this(new HashMap<>());
    }

    public Flat(Map<String, Object> options) {
        this.options = new HashMap<>(options);
    }

    private void prepareDecoration() {
        if (this.ores == null && this.options.containsKey("decoration")) {
            this.ores = new PopulatorOre(STONE, new OreType[]{
                    new OreType(Block.get(BlockID.COAL_ORE), 20, 17, 0, 128),
                    new OreType(Block.get(BlockID.IRON_ORE), 20, 9, 0, 64),
                    new OreType(Block.get(BlockID.REDSTONE_ORE), 8, 8, 0, 16),
                    new OreType(Block.get(BlockID.LAPIS_ORE), 1, 7, 0, 30),
                    new OreType(Block.get(BlockID.GOLD_ORE), 2, 9, 0, 32),
                    new OreType(Block.get(BlockID.DIAMOND_ORE), 1, 8, 0, 16),
                    new OreType(Block.get(BlockID.DIRT), 10, 33, 0, 128),
                    new OreType(Block.get(BlockID.GRAVEL), 8, 33, 0, 128)
            });
        }
    }

    private static int validateBiome(int id) {
        if (id < 0 || id >= Biome.MAX_BIOMES) {
            throw new IllegalArgumentException("Invalid flat biome ID " + id);
        }
        return id;
    }

    protected void parsePreset(String preset) {
        // 旧 MOT 只重复个位数 ID，且 Y=255 始终为空气。改变它会在旧区块边缘形成断层。
        // Old MOT repeated only single-digit IDs and left Y=255 empty. Preserve both at chunk borders.
        boolean legacy = !Integer.valueOf(TYPE_FLAT).equals(options.get("Generator"));
        int remaining = legacy ? 255 : Integer.MAX_VALUE;
        String[] parts = preset.split(";");
        this.biome = parts.length > 2 ? validateBiome(Integer.parseInt(parts[2])) : 1;
        String blocks = parts.length > 1 ? parts[1] : "";
        for (String block : blocks.split(",")) {
            Matcher matcher = LEGACY_BLOCK.matcher(block);
            if (!matcher.matches()) {
                continue;
            }
            if (legacy && matcher.group(1) != null && (matcher.group(2).length() > 1 || matcher.group(3) != null)) {
                continue;
            }
            int count = matcher.group(1) == null ? 1 : Integer.parseInt(matcher.group(1));
            count = Math.min(count, remaining);
            remaining -= count;
            int id = Integer.parseInt(matcher.group(2));
            int meta = matcher.group(3) == null ? 0 : Integer.parseInt(matcher.group(3));
            this.layers.add(new Layer(legacyFullId(id, meta), count));
        }
        if (!legacy && parts.length > 3) {
            parseOptions(parts[3]);
        }
    }

    private static int legacyFullId(int id, int meta) {
        // 旧原木用方向位 11 表示全树皮，两组木种现在共用 WOOD_BARK。
        // Legacy logs used axis bits 11 for bark on all sides. Both species groups now share WOOD_BARK.
        if (id == LOG && meta >= 12 && meta <= 15) {
            return (WOOD_BARK << Block.DATA_BITS) | (meta - 12);
        }
        if (id == LOG2 && (meta == 12 || meta == 13)) {
            return (WOOD_BARK << Block.DATA_BITS) | (4 + meta - 12);
        }
        return (id << Block.DATA_BITS) | meta;
    }

    private void parseOptions(String settings) {
        for (String option : settings.split(",")) {
            if (Pattern.matches("^[0-9a-z_]+$", option)) {
                this.options.put(option, true);
            } else if (Pattern.matches("^[0-9a-z_]+\\([0-9a-z_\\s=]+\\)$", option)) {
                String name = option.substring(0, option.indexOf('('));
                String extra = option.substring(option.indexOf('(') + 1, option.indexOf(')'));
                this.options.put(name, parseOptionValues(extra));
            }
        }
    }

    private static Map<String, Float> parseOptionValues(String extra) {
        Map<String, Float> values = new HashMap<>();
        for (String pair : extra.strip().split("\\s+")) {
            String[] parts = pair.split("=", -1);
            if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
                throw new IllegalArgumentException("Invalid flat preset option: " + pair);
            }
            values.put(parts[0], Float.valueOf(parts[1]));
        }
        return values;
    }

    /**
     * MOT 旧预设从 Y=0 起算，基岩版从维度底部起算。
     * <p>
     * Legacy MOT presets start at Y=0, while Bedrock counts from the dimension floor.
     */
    public static String toFlatWorldLayers(String preset) {
        Flat flat = new Flat();
        flat.options.put("Generator", TYPE_FLAT);
        flat.parsePreset(preset.isBlank() ? DEFAULT_PRESET : preset);
        BlockPalette palette = GlobalBlockPalette.getPaletteByProtocol(GameVersion.getFeatureVersion());
        JsonArray blocks = new JsonArray();
        int padding = -flat.getDimensionData().getMinHeight();
        if (padding > 0) {
            blocks.add(blockLayer("minecraft:air", padding));
        }
        for (Layer layer : flat.layers) {
            CompoundTag tag = palette.getBlockStateTag(layer.fullId);
            if (tag == null) {
                throw new IllegalArgumentException("Unknown flat block ID " + (layer.fullId >> Block.DATA_BITS));
            }
            String name = tag.getString("name");
            JsonObject block = blockLayer(name, layer.count);
            int meta = layer.fullId & Block.DATA_MASK;
            if (meta != 0 && !palette.matchesLegacyFullId(defaultFullId(palette, name), tag)) {
                block.addProperty("block_data", meta);
            }
            blocks.add(block);
        }
        JsonObject json = new JsonObject();
        json.addProperty("biome_id", flat.biome);
        json.add("block_layers", blocks);
        json.addProperty("encoding_version", 6);
        json.add("structure_options", null);
        json.addProperty("world_version", "version.post_1_18");
        return json.toString();
    }

    private static JsonObject blockLayer(String name, int count) {
        JsonObject layer = new JsonObject();
        layer.addProperty("block_name", name);
        layer.addProperty("count", count);
        return layer;
    }

    private void parseBedrockLayers(String source, int minY) {
        JsonObject json = LAYER_JSON.fromJson(source, JsonObject.class);
        this.biome = json.has("biome_id") ? validateBiome(json.get("biome_id").getAsBigDecimal().intValueExact()) : 1;
        int encoding = json.has("encoding_version") ? json.get("encoding_version").getAsInt() : 0;
        boolean pre118 = encoding > 0 && encoding < 6;
        BlockPalette palette = GlobalBlockPalette.getPaletteByProtocol(GameVersion.getFeatureVersion());
        if (!json.has("block_layers") && new JsonPrimitive("TheVoid").equals(json.get("preset_id"))) {
            json.add("block_layers", new JsonArray());
        }
        if (!json.has("block_layers") || !json.get("block_layers").isJsonArray()) {
            throw new IllegalArgumentException("Missing FlatWorldLayers.block_layers");
        }
        for (JsonElement element : json.getAsJsonArray("block_layers")) {
            JsonObject layer = element.getAsJsonObject();
            if (!layer.has("count")) {
                throw new IllegalArgumentException("Incomplete FlatWorldLayers entry " + layer);
            }
            if (encoding == 0 && layer.has("block_id")) {
                pre118 = true;
            }
            int fullId = resolveBlock(layer, encoding, palette);
            int count = layer.get("count").getAsBigDecimal().intValueExact();
            if (fullId < 0 || count < 0) {
                throw new IllegalArgumentException("Invalid FlatWorldLayers entry " + layer);
            }
            if (count > 0) {
                this.layers.add(new Layer(fullId, count));
            }
        }
        if (json.has("world_version")) {
            pre118 = "version.pre_1_18".equals(json.get("world_version").getAsString());
        }
        // 原版升级固定补了 64 格空气，与当前维度下限无关。
        // The vanilla upgrade inserted 64 blocks of air regardless of the current dimension floor.
        if (pre118 && encoding >= 6 && !layers.isEmpty() && layers.get(0).fullId == AIR && layers.get(0).count == 64) {
            layers.remove(0);
        }
        this.startY = pre118 ? Math.max(0, minY) : minY;
    }

    private static int resolveBlock(JsonObject layer, int encoding, BlockPalette palette) {
        int meta = layer.has("block_data") ? layer.get("block_data").getAsBigDecimal().intValueExact() : 0;
        if (meta < 0 || meta > Block.DATA_MASK) {
            return -1;
        }
        int fullId;
        if (encoding <= 4 && layer.has("block_id")) {
            int id = layer.get("block_id").getAsBigDecimal().intValueExact();
            if (id < 0 || id >= Block.MAX_BLOCK_ID) {
                return -1;
            }
            fullId = id << Block.DATA_BITS;
        } else if (layer.has("block_name")) {
            fullId = defaultFullId(palette, layer.get("block_name").getAsString());
        } else {
            return -1;
        }
        if (meta != 0) {
            fullId = legacyFullId(fullId >> Block.DATA_BITS, meta);
        }
        return palette.getBlockStateTag(fullId) == null ? -1 : fullId;
    }

    private static int defaultFullId(BlockPalette palette, String name) {
        // 旧调色板中 wood 和 light_block 还指向其他方块的非默认状态。
        // Old palettes also map wood and light_block to non-default states of other blocks.
        name = switch (name) {
            case "minecraft:grass" -> "minecraft:grass_block";
            case "minecraft:wood" -> "minecraft:oak_wood";
            case "minecraft:light_block" -> "minecraft:light_block_0";
            default -> name;
        };
        CompoundTag state = new CompoundTag().putString("name", name);
        int fullId = palette.getLegacyFullIdWithFallback(state);
        // 双层半砖和单层半砖共用物品 ID，需按改名前后的方块调色板区分。
        // Double and single slabs share an item ID. Use block palettes from before and after the rename.
        if (fullId < 0) {
            fullId = GlobalBlockPalette.getPaletteByProtocol(GameVersion.V1_17_40).getLegacyFullIdWithFallback(state);
        }
        if (fullId < 0) {
            fullId = GlobalBlockPalette.getPaletteByProtocol(GameVersion.V1_19_80).getLegacyFullIdWithFallback(state);
        }
        if (fullId >= 0) {
            return fullId;
        }
        int id = RuntimeItems.getLegacyIdFromLegacyString(name);
        return id >= 0 && id <= 255 ? id << Block.DATA_BITS : -1;
    }

    @Override
    public void init(ChunkManager level, NukkitRandom random) {
        this.level = level;
        this.prepared = false;
    }

    @Override
    public void populateStructure(final int chunkX, final int chunkZ) {
    }

    private void prepareLayers() {
        if (this.prepared) {
            return;
        }
        this.layers.clear();
        int minY = level == null ? getDimensionData().getMinHeight() : level.getMinBlockY();
        int maxY = level == null ? getDimensionData().getMaxHeight() : level.getMaxBlockY();
        String json = (String) options.getOrDefault("FlatWorldLayers", "");
        if (!json.isBlank() && !"null".equals(json.trim())) {
            try {
                parseBedrockLayers(json, minY);
            } catch (JsonParseException | IllegalStateException | UnsupportedOperationException | ArithmeticException e) {
                throw new IllegalArgumentException("Invalid FlatWorldLayers", e);
            }
        } else {
            this.startY = Math.max(0, minY);
            String preset = (String) options.getOrDefault("preset", "");
            parsePreset(preset.isBlank() ? DEFAULT_PRESET : preset);
        }
        this.floorLevel = startY;
        for (Layer layer : layers) {
            this.floorLevel += Math.min(layer.count, maxY + 1 - this.floorLevel);
        }
        prepareDecoration();
        this.prepared = true;
    }

    public boolean supportsLegacyHeight(int feetY) {
        prepareLayers();
        // 从零开始的 MOT 预设可刻意留空，旧客户端没有丢失任何地层。
        // MOT presets starting at zero may be intentionally empty. Legacy clients see every layer.
        if (startY >= 0) {
            return true;
        }
        int limit = Math.min(Math.min(feetY, 256), floorLevel);
        int y = startY;
        for (Layer layer : layers) {
            if (y >= limit) {
                break;
            }
            y += Math.min(layer.count, limit - y);
            if (y > 0 && Block.get(layer.fullId >> Block.DATA_BITS, layer.fullId & Block.DATA_MASK).isSolid()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void generateChunk(int chunkX, int chunkZ) {
        prepareLayers();
        FullChunk chunk = level.getChunk(chunkX, chunkZ);
        for (int z = 0; z < 16; ++z) {
            for (int x = 0; x < 16; ++x) {
                chunk.setBiomeId(x, z, biome);
            }
        }
        int y = startY;
        for (Layer layer : layers) {
            int end = y + Math.min(layer.count, floorLevel - y);
            if (layer.fullId != AIR) {
                for (int h = y; h < end; h++) {
                    fillLayer(chunk, h, layer.fullId);
                }
            }
            y = end;
        }
        chunk.setGenerated();
    }

    private static void fillLayer(FullChunk chunk, int y, int fullId) {
        for (int z = 0; z < 16; ++z) {
            for (int x = 0; x < 16; ++x) {
                chunk.setBlock(x, y, z, fullId >> Block.DATA_BITS, fullId & Block.DATA_MASK);
            }
        }
    }

    @Override
    public void populateChunk(int chunkX, int chunkZ) {
        prepareLayers();
        if (this.ores == null) {
            return;
        }
        this.ores.populate(this.level, chunkX, chunkZ, new ChunkRandom(this.level.getSeed(), chunkX, chunkZ),
                level.getChunk(chunkX, chunkZ));
    }

    @Override
    public Vector3 getSpawn() {
        prepareLayers();
        return new Vector3(0.5, this.floorLevel, 0.5);
    }
}
