package cn.nukkit.level.generator.structure.data;

import cn.nukkit.math.BlockFace;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * 读取 {@code structures/jigsaw_connectors.json}：容器丢失的拼图方块朝向、名字、目标、池和最终状态。
 * <p>
 * Reads {@code structures/jigsaw_connectors.json}: the jigsaw orientation, name, target, pool and
 * final state the container lost.
 * <p>
 * 数据取自 Minecraft Java Edition 26.4 的 {@code data/minecraft/structure}：每个拼图方块实体的
 * {@code orientation}、{@code joint}、{@code name}、{@code target}、{@code pool}、{@code final_state}
 * 与优先级，按模板名和坐标记录。条目顺序为
 * {@code [x, y, z, front, top, joint, name, target, pool, final_state, placement_priority, selection_priority]}。
 * <p>
 * The data comes from Minecraft Java Edition 26.4's {@code data/minecraft/structure}: every jigsaw block
 * entity's orientation, joint, name, target, pool, final_state and priorities, keyed by template name and
 * connector position. Entries are
 * {@code [x, y, z, front, top, joint, name, target, pool, final_state, placement_priority, selection_priority]}.
 */
final class JigsawConnectorLoader {

    private static final String RESOURCE = "/structures/jigsaw_connectors.json";
    private static final int FIELD_COUNT = 12;

    private JigsawConnectorLoader() {
    }

    /**
     * 一个模板的全部连接点数据，顺序与文件一致。
     * <p>
     * All connector data of one template, in file order.
     */
    record Entry(int x, int y, int z, JigsawTemplate.JigsawOrientation orientation,
                 String name, String target, String pool, String finalState,
                 int placementPriority, int selectionPriority) {
    }

    static Map<String, List<Entry>> load() {
        try (InputStream stream = JigsawConnectorLoader.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("Missing jigsaw connector resource " + RESOURCE);
            }
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                Map<String, List<Entry>> result = new HashMap<>();
                for (Map.Entry<String, JsonElement> template : root.entrySet()) {
                    result.put(template.getKey(), readEntries(template.getKey(), template.getValue()));
                }
                return Map.copyOf(result);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to read " + RESOURCE, e);
        }
    }

    private static List<Entry> readEntries(String template, JsonElement value) {
        JsonArray array = value.getAsJsonArray();
        List<Entry> entries = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            JsonArray values = element.getAsJsonArray();
            if (values.size() != FIELD_COUNT) {
                throw new IllegalStateException("Template " + template + " has a connector with "
                        + values.size() + " fields instead of " + FIELD_COUNT);
            }
            boolean rollable = switch (values.get(5).getAsString()) {
                case "aligned" -> false;
                case "rollable" -> true;
                default -> throw new IllegalStateException("Template " + template
                        + " has unknown jigsaw joint " + values.get(5).getAsString());
            };
            entries.add(new Entry(values.get(0).getAsInt(), values.get(1).getAsInt(), values.get(2).getAsInt(),
                    new JigsawTemplate.JigsawOrientation(face(values.get(3).getAsString()),
                            face(values.get(4).getAsString()), rollable),
                    values.get(6).getAsString(), values.get(7).getAsString(), values.get(8).getAsString(),
                    values.get(9).getAsString(), values.get(10).getAsInt(), values.get(11).getAsInt()));
        }
        return List.copyOf(entries);
    }

    private static BlockFace face(String name) {
        return BlockFace.valueOf(name.toUpperCase(Locale.ROOT));
    }
}
