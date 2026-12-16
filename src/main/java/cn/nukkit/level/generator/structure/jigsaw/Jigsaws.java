package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.math.NukkitRandom;

import java.util.List;

/**
 * 框架内部的小工具：资源名规范化、确定性洗牌。
 * <p>
 * Internal helpers: resource-key normalization and deterministic shuffling.
 */
final class Jigsaws {

    private Jigsaws() {
    }

    /**
     * 去掉命名空间并处理 {@code null}；{@code "minecraft:empty"} 与 {@code "empty"} 等价。
     * <p>
     * Strips the namespace and nulls; {@code "minecraft:empty"} and {@code "empty"} compare equal.
     */
    static String normalizeKey(String key) {
        if (key == null) {
            return "";
        }
        int separator = key.indexOf(':');
        return separator >= 0 ? key.substring(separator + 1) : key;
    }

    /**
     * Fisher-Yates 洗牌，随机源固定时结果可复现。
     * <p>
     * Fisher-Yates shuffle, reproducible for a fixed random source.
     */
    static <T> void shuffle(List<T> list, NukkitRandom random) {
        random.shuffle(list);
    }

    /**
     * 池条目是否表示“到此为止”的空条目。
     * <p>
     * Whether a pool entry is the terminal empty entry.
     */
    static boolean isEmptyName(String name) {
        String normalized = normalizeKey(name);
        return normalized.isEmpty() || "empty".equals(normalized);
    }
}
