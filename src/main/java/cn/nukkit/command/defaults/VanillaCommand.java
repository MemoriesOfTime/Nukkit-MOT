package cn.nukkit.command.defaults;

import cn.nukkit.command.Command;
import cn.nukkit.level.Level;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.NukkitMath;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public abstract class VanillaCommand extends Command {

    public VanillaCommand(String name) {
        super(name);
    }

    public VanillaCommand(String name, String description) {
        super(name, description);
    }

    public VanillaCommand(String name, String description, String usageMessage) {
        super(name, description, usageMessage);
    }

    public VanillaCommand(String name, String description, String usageMessage, String[] aliases) {
        super(name, description, usageMessage, aliases);
    }

    // 常加载区块可能还在生成。填充任务在回调挂载前就会设置 populated 标记。
    // A ticking area can contain unfinished chunks. Population sets its flag before the completion callback.
    static boolean isChunkReady(Level level, int x, int z) {
        var chunk = level.getChunkIfLoaded(x, z);
        return chunk != null && chunk.isGenerated() && chunk.isPopulated() && !level.isChunkPopulationBusy(x, z);
    }

    static boolean areChunksReady(Level level, AxisAlignedBB bounds) {
        int maxX = NukkitMath.floorDouble(bounds.getMaxX()) >> 4;
        int maxZ = NukkitMath.floorDouble(bounds.getMaxZ()) >> 4;
        for (int x = NukkitMath.floorDouble(bounds.getMinX()) >> 4; x <= maxX; x++) {
            for (int z = NukkitMath.floorDouble(bounds.getMinZ()) >> 4; z <= maxZ; z++) {
                if (!isChunkReady(level, x, z)) return false;
            }
        }
        return true;
    }
}
