package cn.nukkit.command.defaults;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandEnum;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.command.tree.ParamList;
import cn.nukkit.command.tree.node.PlayersNode;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.ShowStoreOfferPacket;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 原版 /sendshowstoreoffer：让目标客户端打开商店页面（市场、角色设计器或第三方服务器页），服务端只负责下发封包。
 * <p>
 * Vanilla /sendshowstoreoffer: asks the target clients to open a store page (marketplace, dressing room
 * or a third-party server page); the server only sends the packet.
 */
public class SendShowStoreOfferCommand extends VanillaCommand {

    private static final String SERVER_PAGE = "server";
    private static final UUID EMPTY_OFFER_ID = new UUID(0L, 0L);

    public SendShowStoreOfferCommand(String name) {
        super(name, "commands.sendshowstoreoffer.description", "commands.sendshowstoreoffer.usage");
        this.setPermission("nukkit.command.sendshowstoreoffer");
        this.commandParameters.clear();
        this.commandParameters.put("offer", new CommandParameter[]{
                CommandParameter.newType("player", CommandParamType.TARGET, new PlayersNode()),
                CommandParameter.newEnum("redirectType", new CommandEnum("MarketplaceRedirectLocation", "marketplace", "character")),
                CommandParameter.newType("offerId", CommandParamType.STRING)
        });
        this.commandParameters.put(SERVER_PAGE, new CommandParameter[]{
                CommandParameter.newType("player", CommandParamType.TARGET, new PlayersNode()),
                CommandParameter.newEnum("redirectType", new CommandEnum("3PServerOfferList", "server"))
        });
        this.enableParamTree();
    }

    @Override
    public int execute(CommandSender sender, String commandLabel, Map.Entry<String, ParamList> result, CommandLogger log) {
        ParamList list = result.getValue();
        List<Player> targets = list.getResult(0);
        if (targets.isEmpty()) {
            log.addNoTargetMatch().output();
            return 0;
        }

        boolean serverPage = SERVER_PAGE.equals(result.getKey());
        String offerId = serverPage ? "" : list.getResult(2);
        UUID offerUuid;
        if (serverPage) {
            offerUuid = EMPTY_OFFER_ID;
        } else if (targets.stream().anyMatch(target -> target.protocol >= ProtocolInfo.v1_21_120)) {
            // UUID 线格式容不下自由文本，原版对非法值的行为未知，这里明确报错而不是静默改成别的 id
            try {
                offerUuid = UUID.fromString(offerId);
            } catch (IllegalArgumentException e) {
                // 该键只在服务端语言包中，且 translateString 会对参数再做一次解析，故手工替换占位符：
                // 直接下发裸键会被客户端当翻译键，输入里含 %语言键 也会被展开。
                // The key exists only in the server language pack, and translateString parses arguments again,
                // so fill the placeholder by hand: a raw key would reach the client as a translation key.
                String message = Server.getInstance().getLanguage()
                        .translateString("commands.sendshowstoreoffer.invalidOfferId")
                        .replace("{%0}", offerId);
                log.addError(message).output();
                return 0;
            }
        } else {
            offerUuid = EMPTY_OFFER_ID;
        }

        ShowStoreOfferPacket packet = new ShowStoreOfferPacket();
        packet.offerId = offerId;
        packet.offerUuid = offerUuid;
        packet.redirectType = redirectType(list.getResult(1));
        for (Player target : targets) {
            // 原版在该版本之前没有这条命令，老客户端不发包
            if (target.protocol >= ProtocolInfo.v1_19_80) {
                target.dataPacket(packet);
            }
        }
        return 1;
    }

    private static byte redirectType(String name) {
        return switch (name) {
            case "marketplace" -> ShowStoreOfferPacket.REDIRECT_MARKETPLACE;
            case "character" -> ShowStoreOfferPacket.REDIRECT_DRESSING_ROOM;
            default -> ShowStoreOfferPacket.REDIRECT_SERVER_PAGE;
        };
    }
}
