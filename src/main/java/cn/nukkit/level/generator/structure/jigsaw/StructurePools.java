package cn.nukkit.level.generator.structure.jigsaw;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 不可变命名池集合；四个结构实现各自构建一份。
 * <p>
 * Immutable named pool collection; each structure implementation builds its own instance.
 */
public final class StructurePools {

    private final Map<String, StructurePool> pools;

    private StructurePools(Map<String, StructurePool> pools) {
        this.pools = Collections.unmodifiableMap(pools);
    }

    public static StructurePools of(StructurePool... pools) {
        Builder builder = builder();
        for (StructurePool pool : pools) {
            builder.add(pool);
        }
        return builder.build();
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * 按名取池，不存在返回 {@code null}；名字可带 {@code minecraft:} 前缀。
     * <p>
     * Pool by name, or {@code null}; the {@code minecraft:} prefix is optional.
     */
    public StructurePool get(String name) {
        return name == null ? null : this.pools.get(Jigsaws.normalizeKey(name));
    }

    public boolean contains(String name) {
        return get(name) != null;
    }

    /**
     * 全部池名（字典序）。
     * <p>
     * All pool names in lexicographic order.
     */
    public Set<String> names() {
        return this.pools.keySet();
    }

    public static final class Builder {

        private final Map<String, StructurePool> pools = new TreeMap<>();

        private Builder() {
        }

        public Builder add(StructurePool pool) {
            if (pool == null) {
                throw new IllegalArgumentException("Pool must not be null");
            }
            if (this.pools.putIfAbsent(pool.name(), pool) != null) {
                throw new IllegalArgumentException("Duplicate structure pool " + pool.name());
            }
            return this;
        }

        public StructurePools build() {
            return new StructurePools(new TreeMap<>(this.pools));
        }
    }
}
