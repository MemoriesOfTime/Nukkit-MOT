package cn.nukkit.command.defaults;

import cn.nukkit.Player;
import cn.nukkit.command.Command;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandEnum;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.lang.TranslationContainer;
import cn.nukkit.level.Level;
import cn.nukkit.plugin.InternalPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Created on 2015/11/13 by xtypr.
 * Package cn.nukkit.command.defaults in project Nukkit .
 */
public class SaveCommand extends VanillaCommand {

    public SaveCommand(String name) {
        super(name, "%nukkit.command.save.description", "%commands.save.usage");
        this.setPermission("nukkit.command.save.perform");
        this.commandParameters.clear();
        this.commandParameters.put("default", new CommandParameter[]{
                CommandParameter.newEnum("mode", true, new CommandEnum("SaveMode", "on", "off", "hold", "resume"))
        });
    }

    @Override
    public boolean execute(CommandSender sender, String commandLabel, String[] args) {
        if (!this.testPermission(sender)) {
            return true;
        }

        if (args.length > 0) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "on":
                    sender.getServer().setAutoSave(true);
                    Command.broadcastCommandMessage(sender, new TranslationContainer("commands.save.enabled"));
                    return true;
                case "off":
                    sender.getServer().setAutoSave(false);
                    Command.broadcastCommandMessage(sender, new TranslationContainer("commands.save.disabled"));
                    return true;
                case "hold":
                    sender.getServer().holdWorldSave = true;
                    Command.broadcastCommandMessage(sender, new TranslationContainer("commands.save.hold-on"));
                    return true;
                case "resume":
                    sender.getServer().holdWorldSave = false;
                    Command.broadcastCommandMessage(sender, new TranslationContainer("commands.save.hold-off"));
                    return true;
                default:
                    sender.sendMessage(new TranslationContainer("commands.generic.usage", this.usageMessage));
                    return false;
            }
        }

        broadcastCommandMessage(sender, new TranslationContainer("commands.save.start"));

        List<CompletableFuture<Void>> saves = new ArrayList<>();
        for (Player player : sender.getServer().getOnlinePlayers().values()) {
            saves.add(player.saveOnOwner(false));
        }
        for (Level level : sender.getServer().getLevels().values()) {
            saves.add(level.scheduleSyncTaskAndWait(() -> {
                if (!level.save(true)) throw new IllegalStateException("Incomplete save of " + level.getName());
            }));
        }

        // 玩家可能转回主线程，等待过程中不能堵住任一所属线程。
        // A player can move back to the primary thread. Do not block any potential owner.
        CompletableFuture.allOf(saves.toArray(CompletableFuture[]::new))
                .orTimeout(60, TimeUnit.SECONDS)
                .whenComplete((ignored, error) -> {
                    if (sender.getServer().isPrimaryThread()) {
                        reportSave(sender, error);
                    } else {
                        sender.getServer().getScheduler().scheduleTask(InternalPlugin.INSTANCE,
                                () -> reportSave(sender, error));
                    }
                });
        return true;
    }

    private static void reportSave(CommandSender sender, Throwable error) {
        if (error == null) {
            broadcastCommandMessage(sender, new TranslationContainer("commands.save.success"));
            return;
        }
        sender.getServer().getLogger().error("Failed to save all players and worlds", error);
        broadcastCommandMessage(sender, "Save incomplete: a player or world save failed or timed out");
    }
}
