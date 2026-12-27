package cn.nukkit.level.generator.task;

import cn.nukkit.Server;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBrushableBlock;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseChunk;
import cn.nukkit.level.generator.loot.ArchaeologyLoot;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.Task;

public class BlockActorSpawnTask extends Task {
    private final Level level;
    private final CompoundTag nbt;
    private BaseChunk pendingChunk;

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
        new BlockActorSpawnTask(level, nbt).schedule(asyncDelay);
    }

    public static void placeBrushable(FullChunk chunk, CompoundTag nbt, int asyncDelay) {
        if (chunk == null || !chunk.isGenerated() || chunk.getProvider() == null) {
            return;
        }
        Level level = chunk.getProvider().getLevel();
        if (level == null) {
            return;
        }
        BlockActorSpawnTask task = new BlockActorSpawnTask(level, nbt);
        if (!Server.getInstance().isPrimaryThread() && chunk instanceof BaseChunk base) {
            base.trackPendingBrushable(nbt);
            task.pendingChunk = base;
        }
        task.schedule(asyncDelay);
    }

    private void schedule(int asyncDelay) {
        Server server = Server.getInstance();
        if (server.isPrimaryThread()) {
            onRun(server.getTick());
        } else if (asyncDelay == 0) {
            server.getScheduler().scheduleTask(InternalPlugin.INSTANCE, this);
        } else {
            server.getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, this, asyncDelay);
        }
    }

    @Override
    public final void onRun(final int currentTick) {
        int chunkX = nbt.getInt("x") >> 4;
        int chunkZ = nbt.getInt("z") >> 4;
        if (pendingChunk != null) {
            if (pendingChunk.takePendingBrushable(nbt) && level.getProvider() != null
                    && level.getChunkIfLoaded(chunkX, chunkZ) == pendingChunk) {
                spawnBrushable(pendingChunk);
            }
            return;
        }
        final FullChunk chunk = level.getChunk(chunkX, chunkZ);
        if (chunk == null) {
            return;
        }
        String id = nbt.getString("id");
        if (BlockEntity.BRUSHABLE_BLOCK.equals(id)) {
            spawnBrushable(chunk);
        } else {
            BlockEntity.createBlockEntity(id, chunk, nbt);
        }
    }

    private void spawnBrushable(FullChunk chunk) {
        // 异步生成完成后，其他结构或玩家可能已经替换了目标。
        int x = nbt.getInt("x") & 15;
        int y = nbt.getInt("y");
        int z = nbt.getInt("z") & 15;
        if (!chunk.isGenerated()) {
            return;
        }
        int block = chunk.getBlockId(x, y, z);
        if (block != BlockID.SUSPICIOUS_SAND && block != BlockID.SUSPICIOUS_GRAVEL) {
            return;
        }
        ArchaeologyLoot table = ArchaeologyLoot.byPath(nbt.getString("LootTable"));
        if (table != null && block != table.blockId()) {
            return;
        }
        BlockEntity existing = chunk.getTile(x, y, z);
        if (existing == null) {
            BlockEntity.createBlockEntity(BlockEntity.BRUSHABLE_BLOCK, chunk, nbt);
        } else if (table != null && existing instanceof BlockEntityBrushableBlock brushable) {
            brushable.applyPendingLoot(nbt);
        }
    }
}
