package cn.nukkit.command.defaults;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.command.Command;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.event.player.PlayerTeleportEvent;
import cn.nukkit.lang.TranslationContainer;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;

public class WorldCommand extends Command {

    public WorldCommand(String name) {
        super(name, "%nukkit.command.world.description", "%nukkit.command.world.usage");
        this.setPermission("nukkit.command.world");
        this.commandParameters.clear();
        this.commandParameters.put("default", new CommandParameter[]{
                new CommandParameter("world", CommandParamType.STRING, false)
        });
    }

    @Override
    public boolean execute(CommandSender sender, String commandLabel, String[] args) {
        if (!this.testPermission(sender)) {
            return true;
        }

        if (args.length == 0) {
            sender.sendMessage(new TranslationContainer("nukkit.command.world.list"));
            for (Level level : Server.getInstance().getLevels().values()) {
                sender.sendMessage(level.getName());
            }
            return true;
        }

        if (args.length == 2) {
            if (!sender.hasPermission("nukkit.command.world.others")) {
                return false;
            }

            Player player = Server.getInstance().getPlayer(args[1].replace("@s", sender.getName()));
            if (player == null) {
                sender.sendMessage(new TranslationContainer("nukkit.command.world.unknownPlayer"));
                return true;
            }
            return move(sender, player, args[0]);
        }

        if (!(sender instanceof Player)) {
            sender.sendMessage(new TranslationContainer("commands.generic.ingame"));
            return true;
        }

        return args.length == 1 && move(sender, (Player) sender, args[0]);
    }

    private static boolean move(CommandSender sender, Player player, String name) {
        Level target = Server.getInstance().getLevelByName(name);
        if (target == null) {
            sender.sendMessage(new TranslationContainer("nukkit.command.world.unknownLevel"));
            return true;
        }
        Level source = player.getLevel();
        Position spawn = target.getSafeSpawn();
        if (source == null || !source.isParallelTickEnabled() || source.isOwnThread()) {
            player.teleport(spawn, PlayerTeleportEvent.TeleportCause.COMMAND);
            return true;
        }
        // 命令方块可能正等主线程返回。把传送排回原世界，不能相互等待。
        // A command block may be waiting for this dispatch. Queue the move without waiting back on its level.
        return source.tryScheduleSyncTask(() -> {
            if (player.isOnline() && player.getLevel() == source && !player.isChangingLevel()) {
                player.teleport(spawn, PlayerTeleportEvent.TeleportCause.COMMAND);
            }
        });
    }
}
