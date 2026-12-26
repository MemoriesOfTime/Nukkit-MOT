package cn.nukkit.level.generator.task;

import cn.nukkit.Server;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.level.generator.SimpleChunkManager;
import cn.nukkit.scheduler.AsyncTask;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public class PopulationTask extends AsyncTask {

    private final long seed;
    private final Level level;
    private final int centerX;
    private final int centerZ;
    private boolean state;
    private BaseFullChunk centerChunk;
    private boolean isPopulated;

    public final BaseFullChunk[] chunks = new BaseFullChunk[9];

    public PopulationTask(Level level, BaseFullChunk chunk) {
        this.state = true;
        this.level = level;
        this.centerChunk = chunk;
        this.centerX = chunk.getX();
        this.centerZ = chunk.getZ();
        this.seed = level.getSeed();

        chunks[4] = chunk;

        int i = 0;
        for (int z = -1; z <= 1; z++) {
            for (int x = -1; x <= 1; x++, i++) {
                if (i == 4) continue;
                BaseFullChunk ck = level.getChunk(chunk.getX() + x, chunk.getZ() + z, true);
                this.chunks[i] = ck;
            }
        }
    }


    @Override
    public void onRun() {
        try {
            syncGen(0);
        } catch (Throwable failure) {
            this.state = false;
            Server server = Server.getInstance();
            if (server != null) {
                server.getLogger().error("Population task failed for chunk " + this.centerX + ", " + this.centerZ, failure);
            }
        }
    }

    private void syncGen(int i) {
        if (i == chunks.length) {
            BaseFullChunk.runNaturalUpdate(this::generationTask);
        } else {
            BaseFullChunk chunk = chunks[i];
            if (chunk != null) {
                synchronized (chunk) {
                    syncGen(i + 1);
                }
            }
        }
    }

    private void generationTask() {
        this.state = false;
        Generator generator = level.getGenerator();
        if (generator == null) {
            return;
        }

        SimpleChunkManager manager = (SimpleChunkManager) generator.getChunkManager();

        if (manager == null) {
            this.state = false;
            return;
        }

        synchronized (manager) {
            try {
                manager.cleanChunks(this.seed);
                BaseFullChunk centerChunk = this.centerChunk;

                if (centerChunk == null) {
                    return;
                }

                int index = 0;
                for (int x = -1; x < 2; x++) {
                    for (int z = -1; z < 2; z++, index++) {
                        BaseFullChunk ck = this.chunks[index];
                        if (ck == centerChunk) continue;
                        if (ck == null) {
                            this.chunks[index] = level.getProvider().getEmptyChunk(centerChunk.getX() + x, centerChunk.getZ() + z);
                        } else {
                            this.chunks[index] = ck;
                        }
                    }
                }

                for (BaseFullChunk chunk : this.chunks) {
                    manager.setChunk(chunk.getX(), chunk.getZ(), chunk);
                    if (!chunk.isGenerated()) {
                        generator.generateChunk(chunk.getX(), chunk.getZ());
                        BaseFullChunk newChunk = manager.getChunk(chunk.getX(), chunk.getZ());
                        newChunk.setGenerated();
                        if (newChunk != chunk) manager.setChunk(chunk.getX(), chunk.getZ(), newChunk);
                    }
                }

                isPopulated = centerChunk.isPopulated();
                if (!isPopulated) {
                    generator.populateChunk(centerChunk.getX(), centerChunk.getZ());
                    centerChunk = manager.getChunk(centerChunk.getX(), centerChunk.getZ());
                    // Published before the light phase for onCompletion's retry
                    this.centerChunk = centerChunk;
                    centerChunk.setPopulated();
                    centerChunk.recalculateHeightMap();
                    centerChunk.populateSkyLight();
                    centerChunk.populateBlockLight();
                    centerChunk.setLightPopulated();
                }

                manager.setChunk(centerChunk.getX(), centerChunk.getZ());

                index = 0;
                for (int x = -1; x < 2; x++) {
                    for (int z = -1; z < 2; z++, index++) {
                        chunks[index] = null;
                        BaseFullChunk newChunk = manager.getChunk(centerChunk.getX() + x, centerChunk.getZ() + z);
                        if (newChunk != null) {
                            if (newChunk.hasChanged()) {
                                chunks[index] = newChunk;
                            }
                        }
                    }
                }
                this.state = true;
            } finally {
                manager.cleanChunks(this.seed);
            }
        }
    }

    @Override
    public void onCompletion(Server server) {
        if (level != null) {
            if (!this.state) {
                BaseFullChunk centerChunk = this.centerChunk;
                // 失败收敛会改 population 记账/3×3 锁，与 populateChunk 一样须在世界线程执行
                // Failure settling mutates population bookkeeping and 3x3 locks; hop to the level thread like populateChunk
                level.runGenerationCallbacks(() -> this.settleFailedPopulation(level, centerChunk));
                return;
            }

            BaseFullChunk centerChunk = this.centerChunk;

            if (centerChunk == null) {
                return;
            }

            // 9 个回调捆绑为单任务投递：逐个投递时世界线程可在邻居与中心回调之间插入完整
            // tick，丢失 master 同线程连续执行的序列原子性
            // Bundle all callbacks into one task: offered one by one, the level thread can
            // run a full tick between neighbour and center callbacks, losing the sequence
            // atomicity master had on a single thread
            level.runGenerationCallbacks(() -> {
                for (BaseFullChunk chunk : this.chunks) {
                    if (chunk != null) {
                        level.generateChunkCallback(chunk.getX(), chunk.getZ(), chunk, true);
                    }
                }

                level.generateChunkCallback(centerChunk.getX(), centerChunk.getZ(), centerChunk, isPopulated);
            });
        }
    }

    private void settleFailedPopulation(Level level, BaseFullChunk centerChunk) {
        // Decorated but unlit: retry light only
        if (!this.isPopulated && centerChunk != null && centerChunk.isPopulated()
                && !centerChunk.isLightPopulated()) {
            level.scheduleChunkLightRetry(this.centerX, this.centerZ, centerChunk);
            return;
        }
        level.abandonChunkPopulation(this.centerX, this.centerZ);
    }
}
