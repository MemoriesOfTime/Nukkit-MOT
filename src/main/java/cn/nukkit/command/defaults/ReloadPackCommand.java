package cn.nukkit.command.defaults;

import cn.nukkit.command.CommandSender;
import cn.nukkit.lang.TranslationContainer;
import cn.nukkit.resourcepacks.ResourcePackManager;

/**
 * Reloads resource packs and behaviour packs from disk and plugin jars.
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

        if (!sender.getServer().getOnlinePlayers().isEmpty()) {
            sender.sendMessage(new TranslationContainer("nukkit.command.reloadpack.rejoin"));
        }

        return true;
    }
}
