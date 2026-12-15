package cn.nukkit.level.format.leveldb.updater;

import org.cloudburstmc.blockstateupdater.BlockStateUpdater;
import org.cloudburstmc.blockstateupdater.util.tagupdater.CompoundTagUpdaterContext;

/**
 * 1.26.60 方块状态迁移规则：火/紫颂植物补 connection_* 默认值，红石粉补 redstone_* 默认值。
 * <p>
 * Updater rules for block states introduced in 1.26.60: fire/chorus_plant get default
 * connection_* states, redstone_wire gets default redstone_* states.
 * <p>
 * Adapted from BlockStateUpdaters (<a href="https://github.com/CloudburstMC/BlockStateUpdaters">BlockStateUpdaters</a>).
 * Vendored until the library publishes 1.26.60; then revert to the dependency entry.
 */
public class BlockStateUpdater_1_26_60 implements BlockStateUpdater {

    public static final BlockStateUpdater INSTANCE = new BlockStateUpdater_1_26_60();

    @Override
    public void registerUpdaters(CompoundTagUpdaterContext ctx) {
        // 1.26.60 started storing horizontal connections and redstone wire links as states
        ctx.addUpdater(1, 26, 60, false, false)
                .match("name", "minecraft:fire")
                .visit("states")
                .tryAdd("minecraft:connection_up", (byte) 0)
                .tryAdd("minecraft:connection_north", (byte) 0)
                .tryAdd("minecraft:connection_east", (byte) 0)
                .tryAdd("minecraft:connection_south", (byte) 0)
                .tryAdd("minecraft:connection_west", (byte) 0);

        ctx.addUpdater(1, 26, 60, false, false)
                .match("name", "minecraft:chorus_plant")
                .visit("states")
                .tryAdd("minecraft:connection_up", (byte) 0)
                .tryAdd("minecraft:connection_down", (byte) 0)
                .tryAdd("minecraft:connection_north", (byte) 0)
                .tryAdd("minecraft:connection_east", (byte) 0)
                .tryAdd("minecraft:connection_south", (byte) 0)
                .tryAdd("minecraft:connection_west", (byte) 0);

        ctx.addUpdater(1, 26, 60, false, false)
                .match("name", "minecraft:redstone_wire")
                .visit("states")
                .tryAdd("redstone_north", "none")
                .tryAdd("redstone_east", "none")
                .tryAdd("redstone_south", "none")
                .tryAdd("redstone_west", "none");
    }
}
