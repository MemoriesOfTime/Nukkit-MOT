package cn.nukkit.level.format.modernanvil.mapping;

import cn.nukkit.GameVersion;
import cn.nukkit.level.BlockPalette;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.nbt.tag.CompoundTag;
import lombok.extern.log4j.Log4j2;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bridges Nukkit's integer block model ({@code (id, meta)} packed into a legacy full id) and Java
 * Edition palette states.
 * <p>
 * Nukkit 的整数方块模型（{@code (id, meta)} 打包成 legacy full id）与 Java 版调色板状态之间的桥。
 * <p>
 * The Bedrock side is taken from the server's own palette ({@link BlockPalette#getBlockStateTag(int)}),
 * so no second copy of the Bedrock state table is kept here. The Java side is produced by
 * {@link JePropertyMapping}.
 */
@Log4j2
public final class JeBlockMapper {

    private static volatile JeBlockMapper instance;

    public static JeBlockMapper get() {
        JeBlockMapper mapper = instance;
        if (mapper == null) {
            synchronized (JeBlockMapper.class) {
                mapper = instance;
                if (mapper == null) {
                    mapper = new JeBlockMapper(GlobalBlockPalette.getPaletteByProtocol(GameVersion.getFeatureVersion()));
                    instance = mapper;
                }
            }
        }
        return mapper;
    }

    private final BlockPalette palette;
    /**
     * Chunks of different worlds load and save on different threads, so this cache must be safe
     * for concurrent readers and writers.
     * <p>
     * 不同世界的区块会在不同线程加载/保存，这个缓存必须支持并发读写。
     */
    private final Map<Integer, JeBlockState> toJava = new ConcurrentHashMap<>();
    private final Map<JeBlockState, Integer> toBedrock = new ConcurrentHashMap<>();
    private final Map<String, Boolean> warnedNames = new ConcurrentHashMap<>();

    public JeBlockMapper(BlockPalette palette) {
        this.palette = palette;
    }

    public JeBlockState toJava(int fullId) {
        if (fullId == 0) {
            return JeBlockState.AIR;
        }

        JeBlockState cached = this.toJava.get(fullId);
        if (cached != null) {
            return cached;
        }

        CompoundTag tag = this.palette.getBlockStateTag(fullId);
        if (tag == null) {
            this.warnOnce("full#" + fullId, "no Bedrock palette entry for full id " + fullId + ", writing air");
            this.toJava.put(fullId, JeBlockState.AIR);
            return JeBlockState.AIR;
        }

        JeBlockState state = JePropertyMapping.toJavaState(tag.getString("name"), tag.getCompound("states"));
        this.toJava.put(fullId, state);
        return state;
    }

    public int toFullId(JeBlockState state) {
        if (state == null || state.isAir()) {
            return 0;
        }
        Integer cached = this.toBedrock.get(state);
        if (cached != null) {
            return cached;
        }

        // 1.13–1.16 worlds use Java names that were renamed later; normalise before looking up.
        String javaName = JePropertyMapping.normalizeJavaName(state.getName());
        // A bare palette entry (26.3+ default state) has no properties; fill in the block's Java
        // defaults so the Bedrock lookup is not left with an arbitrary same-name state.
        Map<String, String> properties = state.getProperties();
        if (properties.isEmpty()) {
            properties = JePropertyMapping.defaultProperties(javaName);
        }
        int fullId = this.lookup(javaName, properties);
        if (fullId < 0 && !javaName.equals(state.getName())) {
            fullId = this.lookup(state.getName(), properties);
        }
        if (fullId < 0) {
            this.warnOnce(state.getName(), "no Bedrock block matches " + state + ", reading as air");
            fullId = 0;
        }
        this.toBedrock.put(state, fullId);
        return fullId;
    }

    /**
     * Tries the Bedrock alias of a Java name first, then the Java name itself: some Bedrock-only
     * legacy names (e.g. {@code grass_path}) exist, while others were already renamed in Bedrock
     * ({@code stone_bricks}), so a fixed one-way table cannot cover both.
     */
    private int lookup(String javaName, Map<String, String> properties) {
        if ("double".equals(properties.get("type")) && javaName.endsWith("_slab")) {
            // A double slab is its own Bedrock block, not a slab with a half.
            Map<String, String> withoutType = new LinkedHashMap<>(properties);
            withoutType.remove("type");
            String doubleName = doubleSlabName(JePropertyMapping.renameToBedrock(javaName));
            if (doubleName != null) {
                int doubleId = this.lookupTag(doubleName, javaName, withoutType);
                if (doubleId >= 0) {
                    return doubleId;
                }
            }
        }
        String bedrockName = JePropertyMapping.toBedrockName(javaName, properties);
        int fullId = this.lookupTag(bedrockName, javaName, properties);
        if (fullId < 0 && !bedrockName.equals(javaName)) {
            fullId = this.lookupTag(javaName, javaName, properties);
        }
        return fullId;
    }

    /**
     * Bedrock double-slab name for a Bedrock slab name. Copper slabs put {@code double_} before
     * {@code cut_copper}; every other slab takes a {@code _double_slab} suffix.
     * <p>
     * 由 Bedrock 台阶名推出双台阶名：铜台阶把 {@code double_} 插在 {@code cut_copper} 前，
     * 其余用 {@code _double_slab} 后缀。
     */
    private static String doubleSlabName(String bedrockSlab) {
        if (!bedrockSlab.startsWith("minecraft:") || !bedrockSlab.endsWith("_slab")) {
            return null;
        }
        String base = bedrockSlab.substring("minecraft:".length(),
                bedrockSlab.length() - "_slab".length());
        if (base.endsWith("cut_copper")) {
            return "minecraft:" + base.substring(0, base.length() - "cut_copper".length())
                    + "double_cut_copper_slab";
        }
        return "minecraft:" + base + "_double_slab";
    }

    /**
     * Tries every Bedrock spelling of the state (see {@link JePropertyMapping#toBedrockVariants}),
     * then lets the palette pick the closest state by name.
     */
    private int lookupTag(String bedrockName, String javaName, Map<String, String> properties) {
        CompoundTag fallback = null;
        for (CompoundTag states : JePropertyMapping.toBedrockVariants(javaName, properties)) {
            CompoundTag bedrockState = new CompoundTag()
                    .putString("name", bedrockName)
                    .putCompound("states", states);
            int fullId = this.palette.getLegacyFullId(bedrockState);
            // The palette key is a 32-bit hash; verify the hit so a collision cannot turn this
            // state into an unrelated block.
            if (fullId >= 0 && this.palette.matchesLegacyFullId(fullId, bedrockState)) {
                return fullId;
            }
            if (fallback == null) {
                fallback = bedrockState;
            }
        }
        return fallback == null ? -1 : this.palette.getLegacyFullIdWithFallback(fallback);
    }

    private void warnOnce(String key, String message) {
        if (this.warnedNames.putIfAbsent(key, Boolean.TRUE) == null) {
            log.warn("[anvil] {}", message);
        }
    }

    /** Cache size diagnostics; used by tests and the convert command. */
    public int cachedStates() {
        return this.toJava.size();
    }

    public void clearCache() {
        this.toJava.clear();
        this.toBedrock.clear();
        this.warnedNames.clear();
    }
}
