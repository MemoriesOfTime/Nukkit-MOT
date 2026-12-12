package cn.nukkit.command.data.v113;

import cn.nukkit.command.data.*;
import com.google.gson.Gson;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.1 客户端的命令表是 JSON（沿用旧 Nukkit 的 schema），1.2+ 才是二进制 AvailableCommandsPacket；
 * 本类把 {@link CommandData} 翻成 1.1 认的字段。枚举一律降级为 string：1.1 的内置表名与现代
 * CommandEnum 名不同（itemType/blockType vs Item/Block），发错会让整条命令不可用。
 * <p>
 * The 1.1 client takes its command list as JSON (old Nukkit's schema); 1.2+ uses the binary
 * AvailableCommandsPacket. This class converts {@link CommandData} into the fields 1.1 understands.
 * Enums degrade to "string": 1.1's built-in table names differ from modern CommandEnum names
 * (itemType/blockType vs Item/Block) and an unreadable table disables the whole command.
 */
public final class LegacyCommandDataSerializer {

    private static final Gson GSON = new Gson();

    private LegacyCommandDataSerializer() {
    }

    public static String toJson(Map<String, CommandDataVersions> commands) {
        Map<String, Object> root = new LinkedHashMap<>();
        for (Map.Entry<String, CommandDataVersions> entry : commands.entrySet()) {
            CommandDataVersions versions = entry.getValue();
            // 跳过 null，别让插件构造的半成品数据炸掉整张表（旧 Gson 输出也不报错）
            // Skip null entries so incomplete plugin data cannot break the whole table.
            if (versions == null || versions.versions.isEmpty()) {
                continue;
            }
            Map<String, Object> version = new LinkedHashMap<>();
            version.put("versions", List.of(toVersion(entry.getKey(), versions.versions.get(0))));
            root.put(entry.getKey(), version);
        }
        return GSON.toJson(root);
    }

    private static Map<String, Object> toVersion(String commandName, CommandData data) {
        Map<String, Object> version = new LinkedHashMap<>();
        // 旧实现只发命令的别名，命令名本身由 map key 表达；现代 generateCustomCommandData 会把命令名
        // 也塞进 aliases，这里剔掉，避免 1.1 客户端把同一条命令注册两次
        // Old Nukkit sent only the aliases (the name is the map key); modern generateCustomCommandData
        // also adds the name to aliases, so drop it to avoid registering the command twice on 1.1.
        List<String> aliases = data.aliases == null ? List.of() : data.aliases.getValues().stream()
                .filter(alias -> !commandName.equals(alias))
                .toList();
        version.put("aliases", aliases);
        version.put("description", data.description);
        version.put("overloads", toOverloads(data));
        version.put("permission", "any");
        return version;
    }

    private static Map<String, Object> toOverloads(CommandData data) {
        Map<String, Object> overloads = new LinkedHashMap<>();
        for (Map.Entry<String, CommandOverload> entry : data.overloads.entrySet()) {
            Map<String, Object> input = new LinkedHashMap<>();
            input.put("parameters", toParameters(entry.getValue().input.parameters));
            Map<String, Object> overload = new LinkedHashMap<>();
            overload.put("input", input);
            overload.put("output", toOutput(entry.getValue().output));
            overloads.put(entry.getKey(), overload);
        }
        return overloads;
    }

    private static Map<String, Object> toOutput(CommandOutput output) {
        // 1.1 的 schema 里 output 必带 format_strings，不能省
        // The 1.1 schema always carries format_strings in output; omitting it may break parsing.
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("format_strings", output == null || output.format_strings == null ? List.of() : output.format_strings);
        return json;
    }

    private static List<Map<String, Object>> toParameters(CommandParameter[] parameters) {
        List<Map<String, Object>> json = new ArrayList<>(parameters.length);
        for (CommandParameter parameter : parameters) {
            Map<String, Object> param = new LinkedHashMap<>();
            param.put("name", parameter.name);
            param.put("type", legacyType(parameter.type));
            param.put("optional", parameter.optional);
            json.add(param);
        }
        return json;
    }

    private static String legacyType(CommandParamType type) {
        if (type == null) {
            return "string";
        }
        return switch (type) {
            case INT, FULL_INTEGER_RANGE -> "int";
            case TARGET, WILDCARD_TARGET -> "target";
            // 1.1 的坐标参数要一次吃 x y z 三个 token，只有 blockpos 能收
            // Only blockpos consumes x y z as one argument in 1.1.
            case BLOCK_POSITION, POSITION -> "blockpos";
            case MESSAGE, RAWTEXT, TEXT -> "rawtext";
            // tellraw 的整段 JSON 含空格，声明成 string 只会收到第一个 token
            // The tellraw payload contains spaces, so "string" would only capture the first token.
            case JSON -> "rawtext";
            // 其余（float/path/operator 等）在 1.1 没有确定的类型名，按单 token 字符串发
            // The rest have no confirmed 1.1 type name; send a single-token string.
            default -> "string";
        };
    }
}
