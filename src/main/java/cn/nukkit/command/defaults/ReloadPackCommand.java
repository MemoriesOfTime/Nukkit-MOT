package cn.nukkit.command.defaults;

import cn.nukkit.command.CommandSender;
import cn.nukkit.lang.TranslationContainer;
import cn.nukkit.resourcepacks.ResourcePackManager;

/**
 * 重新读取服务器数据目录中的资源包与行为包；插件提供的包保持现有实例，需 /reload 才会重读。
 * <p>
 * Reloads resource and behaviour packs from the server data directories; packs supplied by
 * plugins keep their current instances and are only re-read by /reload.
 */
public class ReloadPackCommand extends VanillaCommand {

    public ReloadPackCommand(String name) {
        super(name, "%nukkit.command.reloadpack.description", "%nukkit.command.reloadpack.usage");
        this.setPermission("nukkit.command.reloadpack");
        this.setAliases(new String[]{"reloadresourcepack", "reloadresourcepacks", "reloadrp"});
        this.commandParameters.clear();
    }

    @Override
    public boolean execute(CommandSender sender, String commandLabel, String[] args) {
        if (!this.testPermission(sender)) {
            return true;
        }

        sender.sendMessage(new TranslationContainer("nukkit.command.reloadpack.reloading"));

        ResourcePackManager manager = sender.getServer().getResourcePackManager();
        ResourcePackManager.ReloadResult result = manager.reloadPacksWithResult(false);

        sender.sendMessage(new TranslationContainer("nukkit.command.reloadpack.reloaded",
                String.valueOf(result.resourcePacks()),
                String.valueOf(result.behaviorPacks())));

        if (result.failedLoaders() > 0) {
            sender.sendMessage(new TranslationContainer("nukkit.command.reloadpack.failed",
                    String.valueOf(result.failedLoaders())));
        }

        if (!sender.getServer().getOnlinePlayers().isEmpty()) {
            sender.sendMessage(new TranslationContainer("nukkit.command.reloadpack.rejoin"));
        }

        return true;
    }
}
