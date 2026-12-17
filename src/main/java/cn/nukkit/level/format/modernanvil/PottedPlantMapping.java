package cn.nukkit.level.format.modernanvil;

import cn.nukkit.item.RuntimeItems;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockState;
import lombok.extern.log4j.Log4j2;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Translation between Java Edition's separate {@code potted_*} blocks and Bedrock's one
 * {@code flower_pot} block plus its item-carrying block entity.
 * <p>
 * Java 版把花盆和盆内植物合成了一个 {@code potted_*} 方块，Bedrock 则只有一个 {@code flower_pot} 方块，
 * 盆内植物记在 FlowerPot 方块实体里。本类保存双向对照表。
 * <p>
 * Known limits: the Bedrock interaction whitelist ({@code BlockFlowerPot#canPlaceIntoFlowerPot})
 * covers only the classic plants, so an imported azalea/bamboo/cherry/... sapling can be taken out
 * but not put back by a player. A potted name with no Bedrock item degrades to an empty pot so the
 * pot itself survives. The chunk synthesis is capped at
 * {@link Chunk#MAX_SYNTHESIZED_FLOWER_POTS} entities per chunk.
 * <p>
 * 已知限制：Bedrock 的放置白名单只覆盖经典植物，导入的杜鹃/竹/樱花等树苗能被取出但不能再放回；
 * 没有对应 Bedrock 物品的盆内植物降级为空盆，至少保住花盆本身；每区块合成的花盆实体数量受
 * {@link Chunk#MAX_SYNTHESIZED_FLOWER_POTS} 限制。
 */
@Log4j2
final class PottedPlantMapping {

    /** Bedrock item name that represents an empty pot in the decode-side map. */
    static final String EMPTY = "minecraft:air";

    private static final String POTTED_PREFIX = "minecraft:potted_";

    /** Bedrock kept the old spelling for these three plants, so they are not just the suffix. */
    private static final Map<String, String> ITEM_ALIASES = Map.of(
            "dead_bush", "deadbush",
            "azalea_bush", "azalea",
            "flowering_azalea_bush", "flowering_azalea");

    private static volatile Map<String, String> itemByPotted;
    private static volatile Map<Long, String> pottedByItem;
    private static final AtomicBoolean warnedUnavailable = new AtomicBoolean();

    private PottedPlantMapping() {
    }

    static boolean isPotted(String javaName) {
        return javaName != null && javaName.startsWith(POTTED_PREFIX);
    }

    /** Bedrock item inside the pot, or {@code null} when the name is not a known potted block. */
    static String toBedrockItem(String javaName) {
        ensureLoaded();
        Map<String, String> table = itemByPotted;
        return table == null ? null : table.get(javaName);
    }

    /**
     * {@code (legacyId, damage)} of a Bedrock item, preferring the flattened-name table and falling
     * back to the plain legacy-name table; {@code null} when the item is unknown.
     */
    static int[] toLegacyItem(String bedrockItem) {
        if (bedrockItem == null) {
            return null;
        }
        int[] flattened = RuntimeItems.getLegacyFromFlattenedId(bedrockItem);
        if (flattened != null) {
            return flattened;
        }
        int legacyId = RuntimeItems.getLegacyIdFromLegacyString(bedrockItem);
        return legacyId == -1 ? null : new int[]{legacyId, 0};
    }

    /**
     * Java potted block for a Bedrock item inside the pot; {@code null} for an empty pot (item id 0)
     * or an item with no Java potted form. An empty pot deliberately skips table loading.
     */
    static JeBlockState toJavaState(int itemId, int damage) {
        if (itemId == 0) {
            return null;
        }
        ensureLoaded();
        Map<Long, String> table = pottedByItem;
        if (table == null) {
            return null;
        }
        String name = table.get(((long) itemId << 32) | (damage & 0xFFFFFFFFL));
        return name == null ? null : new JeBlockState(name, Collections.emptyMap());
    }

    private static void ensureLoaded() {
        if (itemByPotted != null) {
            return;
        }
        synchronized (PottedPlantMapping.class) {
            if (itemByPotted != null) {
                return;
            }
            Map<String, String> forward = new HashMap<>();
            Map<Long, String> reverse = new HashMap<>();
            if (build(forward, reverse)) {
                // Publish the reverse table first: readers gate on the forward field.
                pottedByItem = reverse;
                itemByPotted = forward;
                return;
            }
            // RuntimeItems may not be initialized yet. Do not cache the empty result: the decode
            // path treats a mapping failure as an empty pot, and Chunk.fromFastBinary swallows
            // exceptions, so throwing or caching here would mark readable chunks unreadable.
            if (warnedUnavailable.compareAndSet(false, true)) {
                log.warn("[anvil] potted plant mapping is unavailable until runtime items are loaded");
            }
        }
    }

    /** @return whether at least one potted plant resolved, i.e. the table is safe to cache */
    private static boolean build(Map<String, String> forward, Map<Long, String> reverse) {
        for (String name : pottedNames()) {
            String suffix = name.substring(POTTED_PREFIX.length());
            String item = "minecraft:" + ITEM_ALIASES.getOrDefault(suffix, suffix);
            int[] legacy = toLegacyItem(item);
            if (legacy == null) {
                log.warn("[anvil] no Bedrock item for {}; the pot is kept but its plant is dropped", name);
                continue;
            }
            forward.put(name, item);
            reverse.put(((long) legacy[0] << 32) | (legacy[1] & 0xFFFFFFFFL), name);
        }
        return !forward.isEmpty();
    }

    /** {@code minecraft:potted_*} names from the same 26.4 registry file the palette mapper uses. */
    private static Set<String> pottedNames() {
        Set<String> names = new HashSet<>();
        try (InputStream in = PottedPlantMapping.class.getResourceAsStream("/modernanvil/je_26_4_blocks.txt")) {
            if (in == null) {
                log.warn("[anvil] missing modernanvil/je_26_4_blocks.txt");
                return names;
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (isPotted(line)) {
                    names.add(line);
                }
            }
        } catch (IOException e) {
            log.warn("[anvil] unable to read the Java block registry for potted plants", e);
        }
        return names;
    }
}
