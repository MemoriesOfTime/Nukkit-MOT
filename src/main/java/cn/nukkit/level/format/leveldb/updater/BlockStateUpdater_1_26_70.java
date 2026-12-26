package cn.nukkit.level.format.leveldb.updater;

import org.cloudburstmc.blockstateupdater.BlockStateUpdater;
import org.cloudburstmc.blockstateupdater.util.tagupdater.CompoundTagUpdaterContext;

/**
 * 1.26.70 方块状态迁移规则：红石中继器补 locked 默认值，脚手架补 bottom 默认值。
 * <p>
 * Updater rules for block states introduced in 1.26.70: repeaters get a default locked state,
 * scaffolding gets a default bottom state.
 * <p>
 * Adapted from BlockStateUpdaters (<a href="https://github.com/CloudburstMC/BlockStateUpdaters">BlockStateUpdaters</a>).
 * Vendored until the library publishes 1.26.70; then revert to the dependency entry.
 */
public class BlockStateUpdater_1_26_70 implements BlockStateUpdater {

    public static final BlockStateUpdater INSTANCE = new BlockStateUpdater_1_26_70();

    @Override
    public void registerUpdaters(CompoundTagUpdaterContext ctx) {
        // 1.26.70 started storing repeater lock and scaffolding bottom as states
        ctx.addUpdater(1, 26, 70, false, false)
                .match("name", "minecraft:powered_repeater")
                .visit("states")
                .tryAdd("locked", (byte) 0);

        ctx.addUpdater(1, 26, 70, false, false)
                .match("name", "minecraft:unpowered_repeater")
                .visit("states")
                .tryAdd("locked", (byte) 0);

        ctx.addUpdater(1, 26, 70, false, false)
                .match("name", "minecraft:scaffolding")
                .visit("states")
                .tryAdd("bottom", (byte) 0);
    }
}
