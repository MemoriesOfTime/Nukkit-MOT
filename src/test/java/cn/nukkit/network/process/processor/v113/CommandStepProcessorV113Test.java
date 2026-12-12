package cn.nukkit.network.process.processor.v113;

import cn.nukkit.command.data.CommandEnum;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.data.CommandParameter;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 1.1 客户端回传的 args 只有标量、目标对象、坐标对象三种形态；很多类型只能声明成 string，
 * 客户端回标量。按 JSON 原样 append 会带出双引号，拼成的命令服务端解析不了（如 /tp "Steve"）。
 * <p>
 * The 1.1 client sends arguments as a scalar, a target object, or a coordinate object. Many types
 * can only be "string" for 1.1 and come back as scalars; appending raw JSON keeps the quotes and
 * produces unparseable text (e.g. /tp "Steve").
 */
class CommandStepProcessorV113Test {

    @Test
    void scalarArgumentsLoseJsonQuotes() {
        assertAppended("creative", CommandParameter.newEnum("gameMode", CommandEnum.ENUM_GAMEMODE), "\"creative\"");
        assertAppended("64", CommandParameter.newType("count", CommandParamType.INT), "64");
        assertAppended("90", CommandParameter.newType("yRot", CommandParamType.VALUE), "\"90\"");
        assertAppended("diamond", CommandParameter.newType("item", CommandParamType.STRING), "\"diamond\"");
        assertAppended("hello world", CommandParameter.newType("message", CommandParamType.MESSAGE), "\"hello world\"");
    }

    @Test
    void targetArgumentsUseSelectorThenRuleValue() {
        assertAppended("@a[team=red]", CommandParameter.newType("player", CommandParamType.TARGET),
                "{\"selector\":\"@a[team=red]\",\"rules\":[{\"name\":\"team\",\"value\":\"red\"}]}");
        assertAppended("Steve", CommandParameter.newType("player", CommandParamType.TARGET),
                "{\"rules\":[{\"value\":\"Steve\"}],\"selector\":\"\"}");
        assertAppended("@p", CommandParameter.newType("player", CommandParamType.TARGET), "\"@p\"");
        assertAppended("@a", CommandParameter.newType("player", CommandParamType.WILDCARD_TARGET),
                "{\"selector\":\"@a\"}");
    }

    @Test
    void positionArgumentsExpandToThreeTokens() {
        assertAppended("100 64 -20", CommandParameter.newType("destination", CommandParamType.BLOCK_POSITION),
                "{\"x\":100,\"y\":64,\"z\":-20,\"xrelative\":false,\"yrelative\":false,\"zrelative\":false}");
        assertAppended("100.5 64 -20.5", CommandParameter.newType("destination", CommandParamType.POSITION),
                "{\"x\":100.5,\"y\":64,\"z\":-20.5}");
    }

    @Test
    void missingArgumentAddsNothing() {
        StringBuilder text = new StringBuilder("list");
        CommandStepProcessor_v113.appendArgument(text, CommandParameter.newType("player", CommandParamType.TARGET), null);
        assertEquals("list", text.toString());
    }

    private static void assertAppended(String expected, CommandParameter parameter, String json) {
        StringBuilder text = new StringBuilder("cmd");
        CommandStepProcessor_v113.appendArgument(text, parameter, JsonParser.parseString(json));
        assertEquals("cmd " + expected, text.toString());
    }
}
