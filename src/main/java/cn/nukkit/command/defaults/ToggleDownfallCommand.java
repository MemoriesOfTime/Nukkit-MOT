package cn.nukkit.command.defaults;

import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.command.tree.ParamList;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.level.Level;

import java.util.Map;

/**
 * 翻转发送者所在世界的降水状态：晴天转为降雨，降雨或雷暴转为晴天。<br>
 * Flips precipitation in the sender's world: clear turns to rain, rain or thunder turns to clear.
 */
public class ToggleDownfallCommand extends VanillaCommand {

    public ToggleDownfallCommand(String name) {
        super(name, "commands.toggledownfall.description", "commands.toggledownfall.usage");
        this.setPermission("nukkit.command.toggledownfall");
        this.commandParameters.clear();
        this.commandParameters.put("default", new CommandParameter[0]);
        this.enableParamTree();
    }

    @Override
    public int execute(CommandSender sender, String commandLabel, Map.Entry<String, ParamList> result, CommandLogger log) {
        Level level = sender.getPosition().getLevel();
        if (level == null) {
            level = sender.getServer().getDefaultLevel();
        }
        if (level == null) {
            log.addError("commands.toggledownfall.failed").output();
            return 0;
        }

        if (level.isRaining()) {
            // isThundering() 依赖 raining，须在关雨前读取；未打雷时跳过 setThundering，避免派发虚假事件。
            // isThundering() depends on raining, so read it before stopping rain; skip setThundering when
            // there is no thunder, otherwise a spurious ThunderChangeEvent(false) would be dispatched.
            boolean hadThunder = level.isThundering();
            if (!level.setRaining(false) || (hadThunder && !level.setThundering(false))) {
                log.addError("commands.toggledownfall.failed").output();
                return 0;
            }
        } else {
            // 未降雨时 isThundering() 读作 false，但底层雷暴标志可能残留（停雨从不清理它），开雨后会立刻变成雷雨。
            // isThundering() reads false while it is not raining, yet the raw thunder flag may be stale
            // (stopping rain never clears it), which would turn the new rain into a thunderstorm.
            if (!level.setRaining(true)) {
                log.addError("commands.toggledownfall.failed").output();
                return 0;
            }
            // 开雨后判定才反映真实状态，此时清雷是一次真实变化，不会派发虚假事件。
            // After rain starts the check reflects real state, so clearing thunder is a genuine change.
            if (level.isThundering() && !level.setThundering(false)) {
                log.addError("commands.toggledownfall.failed").output();
                return 0;
            }
        }

        log.addSuccess("commands.downfall.success").output();
        return 1;
    }
}
