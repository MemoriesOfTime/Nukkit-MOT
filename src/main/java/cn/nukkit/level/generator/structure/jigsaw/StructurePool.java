package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.math.NukkitRandom;

import java.util.ArrayList;
import java.util.List;

/**
 * 命名模板池：加权条目列表 + 可选兜底池 + 可选默认下一个池。
 * <p>
 * A named template pool: weighted entries, an optional fallback pool and an optional default next
 * pool. Selection mirrors vanilla: entries are expanded by weight, shuffled, and tried in order;
 * a terminal {@code empty} entry stops expansion of the connector.
 */
public final class StructurePool {

    private final String name;
    private final List<PoolElement> elements;
    private final String fallback;
    private final String defaultNextPool;

    private StructurePool(Builder builder) {
        this.name = builder.name;
        this.elements = List.copyOf(builder.elements);
        this.fallback = Jigsaws.normalizeKey(builder.fallback);
        this.defaultNextPool = Jigsaws.normalizeKey(builder.defaultNextPool);
    }

    public static Builder builder(String name) {
        return new Builder(name);
    }

    public String name() {
        return this.name;
    }

    public List<PoolElement> elements() {
        return this.elements;
    }

    /**
     * 兜底池名；空串表示没有兜底。主池条目全部失败后才尝试兜底池。
     * <p>
     * Fallback pool name, empty when absent; tried only after every primary entry failed.
     */
    public String fallback() {
        return this.fallback;
    }

    /**
     * 池级默认下一个池；条目自身没配置时使用。
     * <p>
     * Pool-level default next pool, used when the element does not declare one.
     */
    public String defaultNextPool() {
        return this.defaultNextPool;
    }

    public boolean isEmpty() {
        return this.elements.isEmpty();
    }

    /**
     * 按权重展开后洗牌；权重 0 的条目不参与。
     * <p>
     * Weighted expansion followed by a shuffle; zero-weight entries are omitted.
     */
    List<PoolElement> shuffledElements(NukkitRandom random) {
        List<PoolElement> expanded = new ArrayList<>();
        for (PoolElement element : this.elements) {
            for (int i = 0; i < element.weight(); i++) {
                expanded.add(element);
            }
        }
        Jigsaws.shuffle(expanded, random);
        return expanded;
    }

    /**
     * 单个加权随机条目，用于起始件选择。
     * <p>
     * One weighted random entry, used to choose the start piece.
     */
    PoolElement randomElement(NukkitRandom random) {
        int total = 0;
        for (PoolElement element : this.elements) {
            total += element.weight();
        }
        if (total <= 0) {
            return null;
        }
        int target = random.nextBoundedInt(total);
        for (PoolElement element : this.elements) {
            if (target < element.weight()) {
                return element;
            }
            target -= element.weight();
        }
        return this.elements.get(this.elements.size() - 1);
    }

    public static final class Builder {

        private final String name;
        private final List<PoolElement> elements = new ArrayList<>();
        private String fallback = "";
        private String defaultNextPool = "";

        private Builder(String name) {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("Pool name must not be blank");
            }
            this.name = Jigsaws.normalizeKey(name);
        }

        public Builder element(String templateName, int weight) {
            this.elements.add(PoolElement.builder(templateName, weight).build());
            return this;
        }

        /**
         * 便捷重载：模板、权重与默认下一个池。
         * <p>
         * Convenience overload: template, weight and default next pool.
         */
        public Builder element(String templateName, int weight, String nextPool) {
            this.elements.add(PoolElement.builder(templateName, weight).nextPool(nextPool).build());
            return this;
        }

        public Builder element(PoolElement element) {
            if (element == null) {
                throw new IllegalArgumentException("Pool element must not be null");
            }
            this.elements.add(element);
            return this;
        }

        public Builder fallback(String poolName) {
            this.fallback = poolName;
            return this;
        }

        public Builder defaultNextPool(String poolName) {
            this.defaultNextPool = poolName;
            return this;
        }

        public StructurePool build() {
            return new StructurePool(this);
        }
    }
}
