package cn.nukkit.level.generator.task;

import cn.nukkit.level.GeneratedEdits;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.scheduler.AsyncTask;

import java.util.function.Consumer;

public class CallbackableChunkGenerationTask<T> extends AsyncTask {
    private final Level level;
    private final T structure;
    private final Consumer<T> callback;
    public boolean state = true;
    private BaseFullChunk chunk;

    public CallbackableChunkGenerationTask(final Level level, final BaseFullChunk chunk, final T structure, final Consumer<T> callback) {
        this.chunk = chunk;
        this.level = level;
        this.structure = structure;
        this.callback = callback;
    }

    @Override
    public void onRun() {
        state = false;

        final Generator generator = level.getGenerator();
        if (generator != null) {
            final PopChunkManager manager = (PopChunkManager) generator.getChunkManager();
            if (manager != null) {
                manager.cleanChunks(level.getSeed());
                try {
                    BaseFullChunk chunk = this.chunk;
                    if (chunk != null) {
                        // Level.getGenerator 按线程缓存 generator 及其 PopChunkManager，manager 窗口
                        // 线程私有，锁 manager 无法跨任务互斥；跨线程共享的是区块对象本身，沿用
                        // GenerationTask/PopulationTask 的区块锁语义。
                        // Level caches one generator (and its PopChunkManager) per thread, so the
                        // window is thread-confined and the manager lock excludes nothing; the chunk
                        // object is shared, so lock it like GenerationTask/PopulationTask do.
                        synchronized (chunk) {
                            if (!chunk.isGenerated()) {
                                manager.setChunk(chunk.getX(), chunk.getZ(), chunk);
                                generator.generateChunk(chunk.getX(), chunk.getZ());
                                chunk = manager.getChunk(chunk.getX(), chunk.getZ());
                                chunk.setGenerated();
                            }
                        }
                        this.chunk = chunk;
                        state = true;
                    }
                } finally {
                    manager.cleanChunks(level.getSeed());
                }
            }
        }

        if (state && chunk != null) {
            // 回调可能晚于周边区块的填充完成，此时矿井等结构的写入仍是自然生成。
            // A mineshaft or other structure can finish after nearby chunks are already populated.
            // 玩家可能已收到这些列，写入后须通知。
            // Players may already have received these columns, so the writes have to be announced.
            GeneratedEdits edits = new GeneratedEdits();
            try {
                BaseFullChunk.runGeneration(edits, () -> callback.accept(structure));
            } finally {
                edits.refreshHeights();
                level.announceGeneratedEdits(edits);
            }
        }
    }
}
