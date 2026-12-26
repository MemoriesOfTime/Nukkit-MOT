package cn.nukkit.level.generator.structure.data;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.nbt.tag.CompoundTag;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 原版结构模板仓库：懒加载 {@code structures/structures.nbt}，提供查询与放置入口。
 * <p>
 * Repository of vanilla structure templates: lazily loads {@code structures/structures.nbt}
 * and exposes lookups and the placement entry point. The resource is read once per JVM.
 */
public final class JigsawTemplates {

    private static volatile Map<String, JigsawTemplate> templates;

    private JigsawTemplates() {
    }

    /**
     * 模板是否存在。
     * <p>
     * Whether a template name exists.
     */
    public static boolean contains(String name) {
        return name != null && templates().containsKey(name);
    }

    /**
     * 按名取模板，不存在时返回 {@code null}。
     * <p>
     * Template by name, or {@code null} when absent.
     */
    public static JigsawTemplate get(String name) {
        return name == null ? null : templates().get(name);
    }

    /**
     * 按名取模板，不存在时抛 {@link IllegalArgumentException}，用于生成器里的硬引用。
     * <p>
     * Template by name, throwing for missing names so generator code fails loudly.
     */
    public static JigsawTemplate require(String name) {
        JigsawTemplate template = get(name);
        if (template == null) {
            throw new IllegalArgumentException("Unknown structure template " + name);
        }
        return template;
    }

    /**
     * 全部模板名（字典序，含分组路径前缀）。
     * <p>
     * All template names in lexicographic order, including their group path prefix.
     */
    public static Set<String> names() {
        return Collections.unmodifiableSet(templates().keySet());
    }

    /**
     * 模板内的 jigsaw 连接点，不存在时返回空列表。
     * <p>
     * Jigsaw connectors of a template; empty when the name is unknown.
     */
    public static List<JigsawTemplate.Jigsaw> getJigsaws(String name) {
        JigsawTemplate template = get(name);
        return template == null ? List.of() : template.getJigsaws();
    }

    /**
     * 把模板放到 {@code (x, y, z)}，返回写入的方块数（含空气，空气用于挖空模板内部）。
     * <p>
     * Places a template at {@code (x, y, z)} and returns the number of written blocks (air included,
     * it carves the template interior). Cells whose chunk is missing from the chunk manager, whose Y is
     * outside the manager's range, or that are structure void are skipped. Rotation is clockwise quarter
     * turns; mirror uses the vanilla bitset (1 = X, 2 = Z) and is applied before rotation.
     *
     * @param rotation            顺时针 90° 次数 0..3 / clockwise quarter turns 0..3
     * @param mirror              镜像位 0..3（1=X，2=Z）/ mirror bits 0..3 (1 = X, 2 = Z)
     * @param integrity           保留百分比 0..100 / keep percentage 0..100
     * @param blockActorProcessor 方块实体 NBT 的改写钩子，可为 {@code null}
     *                            / hook to rewrite block entity NBT, may be {@code null}
     */
    public static int place(String name, ChunkManager level, int x, int y, int z,
                            int rotation, int mirror, float integrity, Consumer<CompoundTag> blockActorProcessor) {
        return JigsawTemplatePlacement.place(require(name), level,
                new JigsawTemplatePlacement.Placement(x, y, z, rotation, mirror, integrity, blockActorProcessor));
    }

    /**
     * 以 100% 完整度、不处理方块实体地放置模板。
     * <p>
     * Places a template at full integrity without a block entity hook.
     */
    public static int place(String name, ChunkManager level, int x, int y, int z, int rotation, int mirror) {
        return place(name, level, x, y, z, rotation, mirror, 100f, null);
    }

    private static Map<String, JigsawTemplate> templates() {
        Map<String, JigsawTemplate> loaded = templates;
        if (loaded == null) {
            synchronized (JigsawTemplates.class) {
                loaded = templates;
                if (loaded == null) {
                    loaded = JigsawTemplateLoader.load();
                    templates = loaded;
                }
            }
        }
        return loaded;
    }
}
