package cn.nukkit.network.process.processor.v113;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.PlayerHandle;
import cn.nukkit.command.Command;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.event.player.PlayerCommandPreprocessEvent;
import cn.nukkit.network.process.DataPacketProcessor;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.v113.CommandStepPacket_v113;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.NotNull;

/**
 * @author LT_Name
 */
public class CommandStepProcessor_v113 extends DataPacketProcessor<CommandStepPacket_v113> {

    public static final CommandStepProcessor_v113 INSTANCE = new CommandStepProcessor_v113();

    @Override
    public void handle(@NotNull PlayerHandle playerHandle, @NotNull CommandStepPacket_v113 pk) {
        Player player = playerHandle.player;
        if (!player.spawned || !player.isAlive()) {
            return;
        }
        player.resetLastActionTime();
        player.craftingType = Player.CRAFTING_SMALL;

        StringBuilder commandText = new StringBuilder(pk.command);
        Command command = player.getServer().getCommandMap().getCommand(commandText.toString());
        if (command != null) {
            if (pk.args != null && !pk.args.isEmpty()) {
                CommandParameter[] pars = command.getCommandParameters(pk.overload);
                if (pars != null) {
                    for (CommandParameter par : pars) {
                        appendArgument(commandText, par, pk.args.get(par.name));
                    }
                } else {
                    player.sendMessage(player.getServer().getLanguage().translateString(command.getUsage()));
                }
            }
        }

        PlayerCommandPreprocessEvent playerCommandPreprocessEvent = new PlayerCommandPreprocessEvent(player, "/" + commandText);
        player.getServer().getPluginManager().callEvent(playerCommandPreprocessEvent);
        if (playerCommandPreprocessEvent.isCancelled()) {
            return;
        }

        player.getServer().dispatchCommand(playerCommandPreprocessEvent.getPlayer(), playerCommandPreprocessEvent.getMessage().substring(1));
    }

    /**
     * 按 1.1 客户端回传的 JSON 形态（标量 / 目标对象 / 坐标对象）拼参数，不按参数类型猜：
     * 1.1 里很多类型只能声明成 string，回传的就是标量。
     * <p>
     * Append the argument by the JSON shape the 1.1 client sends (scalar, target object, coordinate
     * object) rather than by parameter type: many types are "string" for 1.1 and come back as scalars.
     */
    static void appendArgument(StringBuilder text, CommandParameter parameter, JsonElement value) {
        if (value == null || value.isJsonNull()) {
            return;
        }
        if (value.isJsonPrimitive()) {
            // 不用 toString：会带 JSON 引号，拼进命令就成了 /tp "Steve"
            // Not toString: JSON quotes would turn the command into /tp "Steve"
            text.append(' ').append(value.getAsString());
            return;
        }
        if (value.isJsonObject()) {
            JsonObject object = value.getAsJsonObject();
            if (parameter.type == CommandParamType.TARGET || parameter.type == CommandParamType.WILDCARD_TARGET) {
                appendTarget(text, object);
                return;
            }
            if (parameter.type == CommandParamType.BLOCK_POSITION || parameter.type == CommandParamType.POSITION) {
                text.append(' ').append(coordinate(object, "x"))
                        .append(' ').append(coordinate(object, "y"))
                        .append(' ').append(coordinate(object, "z"));
                return;
            }
        }
        text.append(' ').append(value);
    }

    private static void appendTarget(StringBuilder text, JsonObject object) {
        JsonElement selector = object.get("selector");
        if (selector != null && !selector.isJsonNull() && !selector.getAsString().isBlank()) {
            text.append(' ').append(selector.getAsString());
            return;
        }
        JsonElement rules = object.get("rules");
        if (rules != null && rules.isJsonArray()) {
            JsonArray array = rules.getAsJsonArray();
            if (!array.isEmpty() && array.get(0).isJsonObject()) {
                JsonElement first = array.get(0).getAsJsonObject().get("value");
                if (first != null && !first.isJsonNull()) {
                    text.append(' ').append(first.getAsString());
                }
            }
        }
    }

    /**
     * 直接取原文（可能带小数）；{@code xrelative} 等标志忽略，与旧 Nukkit 行为一致。
     * <p>
     * Pass the raw text through (may be decimal); {@code xrelative} flags are ignored, as in old Nukkit.
     */
    private static String coordinate(JsonObject object, String axis) {
        JsonElement value = object.get(axis);
        return value == null || value.isJsonNull() ? "0" : value.getAsString();
    }

    @Override
    public int getPacketId() {
        return ProtocolInfo.toNewProtocolID(CommandStepPacket_v113.NETWORK_ID);
    }

    @Override
    public Class<? extends DataPacket> getPacketClass() {
        return CommandStepPacket_v113.class;
    }

    @Override
    public boolean isSupported(GameVersion gameVersion) {
        return gameVersion.getProtocol() < ProtocolInfo.v1_2_0;
    }
}
