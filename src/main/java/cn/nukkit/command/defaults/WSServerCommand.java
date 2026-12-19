package cn.nukkit.command.defaults;

import cn.nukkit.Player;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.command.tree.ParamList;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.network.protocol.InitiateWebSocketConnectionPacket;

import java.util.Map;

/**
 * 原版只把 URI 下发给执行者，由客户端自行建立 WebSocket 连接并提示结果。
 * <p>
 * Vanilla only hands the URI to the executing player; the client opens the WebSocket and reports the result.
 */
public class WSServerCommand extends VanillaCommand {

    public WSServerCommand(String name) {
        super(name, "commands.wsserver.description", "commands.wsserver.usage", new String[]{"connect"});
        this.setPermission("nukkit.command.wsserver");
        this.commandParameters.clear();
        this.commandParameters.put("default", new CommandParameter[]{
                CommandParameter.newType("serverUri", CommandParamType.TEXT)
        });
        this.enableParamTree();
    }

    @Override
    public int execute(CommandSender sender, String commandLabel, Map.Entry<String, ParamList> result, CommandLogger log) {
        // 封包只能发给一个在线客户端，控制台与命令方块无法成为目标
        if (!sender.isPlayer()) {
            log.addError("commands.generic.ingame").output();
            return 0;
        }
        Player player = sender.asPlayer();
        InitiateWebSocketConnectionPacket packet = new InitiateWebSocketConnectionPacket();
        packet.serverUri = result.getValue().getResult(0);
        player.dataPacket(packet);
        // 连接结果由客户端回显（含请求被设置禁用的情况），服务端不报成功以免重复提示
        return 1;
    }
}
