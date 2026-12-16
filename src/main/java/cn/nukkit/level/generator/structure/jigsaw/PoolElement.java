package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.level.generator.structure.data.JigsawTemplates;
import cn.nukkit.nbt.tag.CompoundTag;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 模板池里的一个加权条目：模板名、权重、投影、完整度、下一个池和连接点覆盖规则。
 * <p>
 * One weighted template-pool entry: template name, weight, projection, integrity, default next pool
 * and per-connector overrides. Empty template names ({@code empty}) are terminal: picking one stops
 * expansion of that connector.
 */
public final class PoolElement {

    private final String templateName;
    private final int weight;
    private final Projection projection;
    private final float integrity;
    private final String nextPool;
    private final Consumer<CompoundTag> blockActorProcessor;
    private final Map<Integer, ConnectorRule> connectorRules;

    private PoolElement(Builder builder) {
        this.templateName = Jigsaws.normalizeKey(builder.templateName);
        this.weight = builder.weight;
        this.projection = builder.projection;
        this.integrity = builder.integrity;
        this.nextPool = Jigsaws.normalizeKey(builder.nextPool);
        this.blockActorProcessor = builder.blockActorProcessor;
        this.connectorRules = Map.copyOf(builder.connectorRules);
    }

    public static Builder builder(String templateName, int weight) {
        return new Builder(templateName, weight);
    }

    /**
     * 模板名（容器路径，如 {@code ancient_city/walls/intact_horizontal_wall_1}）。
     * <p>
     * Template name (container path, e.g. {@code ancient_city/walls/intact_horizontal_wall_1}).
     */
    public String templateName() {
        return this.templateName;
    }

    /**
     * 选择权重；0 表示永不选中，但仍可作为池内容存在。
     * <p>
     * Selection weight; 0 means never selected.
     */
    public int weight() {
        return this.weight;
    }

    public Projection projection() {
        return this.projection;
    }

    /**
     * 逐格保留百分比 0..100（确定性筛选），100 表示全保留。
     * <p>
     * Deterministic per-cell keep percentage 0..100; 100 keeps everything.
     */
    public float integrity() {
        return this.integrity;
    }

    /**
     * 条目默认的下一个池名；空串表示未配置。
     * <p>
     * Default next pool of this element, empty when unset.
     */
    public String nextPool() {
        return this.nextPool;
    }

    /**
     * 方块实体 NBT 改写钩子（模板带方块实体时才会调用），可为 {@code null}。
     * <p>
     * Block-entity NBT hook (only invoked for templates that carry block entities), may be {@code null}.
     */
    public Consumer<CompoundTag> blockActorProcessor() {
        return this.blockActorProcessor;
    }

    /**
     * 指定下标的连接点覆盖规则；没有配置时返回 {@code null}。
     * <p>
     * Connector override for the given index, or {@code null} when absent.
     */
    public ConnectorRule connectorRule(int index) {
        return this.connectorRules.get(index);
    }

    /**
     * 是否为空条目（选中后终止该连接点的展开）。
     * <p>
     * Whether this is the terminal empty entry.
     */
    public boolean isTerminal() {
        return Jigsaws.isEmptyName(this.templateName);
    }

    /**
     * 取模板，缺失时抛 {@link IllegalArgumentException}（配置里的模板名拼错应尽快暴露）。
     * <p>
     * Resolves the template, throwing on a missing name so configuration typos surface early.
     */
    public JigsawTemplate requireTemplate() {
        return JigsawTemplates.require(this.templateName);
    }

    public static final class Builder {

        private final String templateName;
        private final int weight;
        private Projection projection = Projection.RIGID;
        private float integrity = 100f;
        private String nextPool = "";
        private Consumer<CompoundTag> blockActorProcessor;
        private final Map<Integer, ConnectorRule> connectorRules = new HashMap<>();

        private Builder(String templateName, int weight) {
            if (weight < 0) {
                throw new IllegalArgumentException("Pool element weight must be >= 0: " + weight);
            }
            this.templateName = templateName == null ? "" : templateName;
            this.weight = weight;
        }

        public Builder projection(Projection projection) {
            this.projection = projection == null ? Projection.RIGID : projection;
            return this;
        }

        public Builder integrity(float integrity) {
            this.integrity = Math.max(0f, Math.min(100f, integrity));
            return this;
        }

        /**
         * 本条目所有连接点默认使用的下一个池。
         * <p>
         * Default next pool for every connector of this element.
         */
        public Builder nextPool(String nextPool) {
            this.nextPool = nextPool;
            return this;
        }

        public Builder blockActorProcessor(Consumer<CompoundTag> processor) {
            this.blockActorProcessor = processor;
            return this;
        }

        /**
         * 覆盖第 {@code index} 个连接点（下标与 {@code JigsawTemplates.getJigsaws(name)} 顺序一致）。
         * <p>
         * Overrides connector {@code index}; indices follow {@code JigsawTemplates.getJigsaws(name)} order.
         */
        public Builder connector(int index, ConnectorRule rule) {
            if (index < 0 || rule == null) {
                throw new IllegalArgumentException("Invalid connector override " + index);
            }
            this.connectorRules.put(index, rule);
            return this;
        }

        public PoolElement build() {
            return new PoolElement(this);
        }
    }
}
