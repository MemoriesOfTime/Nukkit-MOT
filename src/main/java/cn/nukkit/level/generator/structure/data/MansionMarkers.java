package cn.nukkit.level.generator.structure.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 读取 {@code structures/mansion_markers.json}：林地府邸模板里结构方块的数据标记名。
 * <p>
 * Reads {@code structures/mansion_markers.json}: the data-marker names of the structure blocks in
 * woodland mansion templates.
 * <p>
 * 容器只保留方块 ID，丢失 {@code ChestSouth}/{@code Warrior} 等标记名；不恢复时箱子不会生成，
 * 箱子标记还会被误当成刷怪锚点。
 * <p>
 * The container keeps only block ids and loses marker names such as {@code ChestSouth}/{@code Warrior};
 * without them chests are never created and chest markers are mistaken for mob anchors.
 */
public final class MansionMarkers {

    private static final String RESOURCE = "/structures/mansion_markers.json";
    private static final Map<String, List<Marker>> MARKERS = load();

    private MansionMarkers() {
    }

    /**
     * 一个结构方块标记：模板本地坐标与元数据名。
     * <p>
     * One structure-block marker: template-local position and metadata name.
     */
    public record Marker(int x, int y, int z, String metadata) {
    }

    /**
     * 模板的全部标记；没有标记时返回空列表。
     * <p>
     * All markers of a template, or an empty list when it has none.
     */
    public static List<Marker> get(String templateName) {
        return MARKERS.getOrDefault(templateName, List.of());
    }

    private static Map<String, List<Marker>> load() {
        try (InputStream stream = MansionMarkers.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("Missing mansion marker resource " + RESOURCE);
            }
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                Map<String, List<Marker>> result = new HashMap<>();
                for (Map.Entry<String, JsonElement> template : root.entrySet()) {
                    result.put(template.getKey(), readMarkers(template.getKey(), template.getValue()));
                }
                return Map.copyOf(result);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to read " + RESOURCE, e);
        }
    }

    private static List<Marker> readMarkers(String template, JsonElement value) {
        JsonArray array = value.getAsJsonArray();
        List<Marker> markers = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            JsonArray values = element.getAsJsonArray();
            if (values.size() != 4) {
                throw new IllegalStateException("Template " + template + " has a marker with "
                        + values.size() + " fields instead of 4");
            }
            markers.add(new Marker(values.get(0).getAsInt(), values.get(1).getAsInt(),
                    values.get(2).getAsInt(), values.get(3).getAsString()));
        }
        return List.copyOf(markers);
    }
}
