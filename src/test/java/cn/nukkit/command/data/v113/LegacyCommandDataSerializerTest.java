package cn.nukkit.command.data.v113;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.command.data.*;
import cn.nukkit.network.protocol.AvailableCommandsPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.v113.ProtocolInfo_v113;
import cn.nukkit.utils.BinaryStream;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 1.1 客户端只认 JSON 命令表；字段名或参数类型写错，客户端会丢掉整条命令或错误补全。
 * 这里锁定 schema 与包体两段字符串的写法。
 * <p>
 * The 1.1 client only understands the JSON command table; a wrong field or parameter type
 * makes it drop a command or mis-complete it. These tests lock the schema and the packet layout.
 */
class LegacyCommandDataSerializerTest {

    @BeforeAll
    static void setUp() {
        MockServer.init();
        // 协议 < 137 的 DataPacket#reset() 需要 v113 包池；未映射的包类回退 0x6a，包 id 断言就能发现编错包类
        // Below protocol 137 DataPacket#reset() needs a v113 pool; unmapped classes fall back to 0x6a,
        // so the packet-id assertion exposes a wrong packet class.
        MockServer.installLegacyPacketPool(AvailableCommandsPacket.class, ProtocolInfo_v113.AVAILABLE_COMMANDS_PACKET);
    }

    @AfterAll
    static void cleanup() {
        MockServer.reset();
    }

    @Test
    void serializesModernCommandDataIntoLegacySchema() {
        JsonObject root = JsonParser.parseString(LegacyCommandDataSerializer.toJson(tpCommand())).getAsJsonObject();

        JsonObject command = root.getAsJsonObject("tp");
        JsonObject version = command.getAsJsonArray("versions").get(0).getAsJsonObject();

        // 命令名是 map key，aliases 只留真别名（generateCustomCommandData 会重复塞入命令名）
        // The name is the map key; aliases keeps only real aliases.
        assertEquals(List.of("teleport"), strings(version.getAsJsonArray("aliases")));
        assertEquals("Teleports a player", version.get("description").getAsString());
        assertEquals("any", version.get("permission").getAsString());

        JsonObject overload = version.getAsJsonObject("overloads").getAsJsonObject("default");
        // output 必带 format_strings，缺少时 1.1 可能解析失败
        // output always carries format_strings; missing it may break 1.1 parsing.
        assertTrue(overload.getAsJsonObject("output").getAsJsonArray("format_strings").isEmpty());

        JsonArray parameters = overload.getAsJsonObject("input").getAsJsonArray("parameters");
        assertEquals(4, parameters.size());
        assertEquals("target", parameters.get(0).getAsJsonObject().get("type").getAsString());
        // float 无确定类型名，退化成单 token string
        // float has no confirmed 1.1 type name and degrades to a single-token string.
        assertEquals("string", parameters.get(1).getAsJsonObject().get("type").getAsString());
        assertEquals("x", parameters.get(1).getAsJsonObject().get("name").getAsString());
        assertFalse(parameters.get(1).getAsJsonObject().get("optional").getAsBoolean());
    }

    @Test
    void nullAliasesSerializeAsEmptyArray() {
        CommandData data = new CommandData();
        CommandDataVersions versions = new CommandDataVersions();
        versions.versions.add(data);
        Map<String, CommandDataVersions> commands = new LinkedHashMap<>();
        commands.put("plain", versions);

        JsonObject version = JsonParser.parseString(LegacyCommandDataSerializer.toJson(commands))
                .getAsJsonObject().getAsJsonObject("plain").getAsJsonArray("versions").get(0).getAsJsonObject();

        assertTrue(version.getAsJsonArray("aliases").isEmpty());
    }

    @Test
    void encodeForLegacyProtocolWritesJsonAndEmptyString() {
        Map<String, CommandDataVersions> commands = tpCommand();

        AvailableCommandsPacket packet = new AvailableCommandsPacket();
        packet.protocol = ProtocolInfo.v1_1_0;
        packet.gameVersion = GameVersion.V1_1_0;
        packet.commands = commands;
        packet.encode();

        assertEquals(ProtocolInfo_v113.AVAILABLE_COMMANDS_PACKET, packet.getBuffer()[0]);

        BinaryStream expected = new BinaryStream();
        expected.putString(LegacyCommandDataSerializer.toJson(commands));
        expected.putString("");

        byte[] encoded = packet.getBuffer();
        assertArrayEquals(expected.getBuffer(), Arrays.copyOfRange(encoded, 1, encoded.length));
    }

    @Test
    void encodeWithoutCommandsProducesEmptyTable() {
        AvailableCommandsPacket packet = new AvailableCommandsPacket();
        packet.protocol = ProtocolInfo.v1_1_0;
        packet.gameVersion = GameVersion.V1_1_0;
        packet.encode();

        BinaryStream expected = new BinaryStream();
        expected.putString("{}");
        expected.putString("");

        byte[] encoded = packet.getBuffer();
        assertArrayEquals(expected.getBuffer(), Arrays.copyOfRange(encoded, 1, encoded.length));
    }

    @Test
    void positionAndJsonMapToTypesLegacyClientCanCollect() {
        CommandData data = new CommandData();
        CommandOverload overload = new CommandOverload();
        overload.input.parameters = new CommandParameter[]{
                new CommandParameter("destination", CommandParamType.POSITION, false),
                new CommandParameter("rawtext", CommandParamType.JSON, true)
        };
        data.overloads.put("default", overload);
        CommandDataVersions versions = new CommandDataVersions();
        versions.versions.add(data);
        Map<String, CommandDataVersions> commands = new LinkedHashMap<>();
        commands.put("tp", versions);

        JsonArray parameters = JsonParser.parseString(LegacyCommandDataSerializer.toJson(commands))
                .getAsJsonObject().getAsJsonObject("tp").getAsJsonArray("versions").get(0)
                .getAsJsonObject().getAsJsonObject("overloads").getAsJsonObject("default")
                .getAsJsonObject("input").getAsJsonArray("parameters");

        // blockpos 一次收 x y z；JSON 含空格，只能走末位 rawtext
        // blockpos collects x y z at once; a JSON payload contains spaces so it must be rawtext.
        assertEquals("blockpos", parameters.get(0).getAsJsonObject().get("type").getAsString());
        assertEquals("rawtext", parameters.get(1).getAsJsonObject().get("type").getAsString());
    }

    private static Map<String, CommandDataVersions> tpCommand() {
        CommandData data = new CommandData();
        data.aliases = new CommandEnum("tpAliases", List.of("tp", "teleport"));
        data.description = "Teleports a player";

        CommandOverload overload = new CommandOverload();
        overload.input.parameters = new CommandParameter[]{
                new CommandParameter("target", CommandParamType.TARGET, false),
                new CommandParameter("x", CommandParamType.FLOAT, false),
                new CommandParameter("y", CommandParamType.FLOAT, false),
                new CommandParameter("z", CommandParamType.FLOAT, false)
        };
        data.overloads.put("default", overload);

        CommandDataVersions versions = new CommandDataVersions();
        versions.versions.add(data);

        Map<String, CommandDataVersions> commands = new LinkedHashMap<>();
        commands.put("tp", versions);
        return commands;
    }

    private static List<String> strings(JsonArray array) {
        return array.asList().stream().map(element -> element.getAsString()).toList();
    }
}
