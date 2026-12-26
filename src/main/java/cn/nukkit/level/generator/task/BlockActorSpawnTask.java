package cn.nukkit.level.generator.task;

import cn.nukkit.Server;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.Task;

public class BlockActorSpawnTask extends Task {
    private final Level level;
    private final CompoundTag nbt;

    public BlockActorSpawnTask(final Level level, final CompoundTag nbt) {
        this.level = level;
        this.nbt = nbt;
    }

    public CompoundTag getNbt() {
        return nbt;
    }

    /**
     * 主线程写入结构时同时创建方块实体，防止两次任务之间保存退出丢失容器内容。
     * <p>
     * Finish main-thread structure writes before a save can separate a container from its contents.
     */
    public static void place(Level level, CompoundTag nbt, int asyncDelay) {
        Server server = Server.getInstance();
        BlockActorSpawnTask task = new BlockActorSpawnTask(level, nbt);
        if (server.isPrimaryThread()) {
            task.onRun(server.getTick());
        } else if (asyncDelay == 0) {
            server.getScheduler().scheduleTask(InternalPlugin.INSTANCE, task);
        } else {
            server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, task, asyncDelay);
        }
    }

    @Override
    public final void onRun(final int currentTick) {
        final FullChunk chunk = level.getChunk(nbt.getInt("x") >> 4, nbt.getInt("z") >> 4);
        if (chunk == null) {
            return;
        }
        BlockEntity.createBlockEntity(nbt.getString("id"), chunk, nbt);
    }
}
