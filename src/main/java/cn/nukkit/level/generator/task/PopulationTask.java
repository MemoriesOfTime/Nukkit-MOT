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

        if (manager == null || centerChunk == null) {
            return;
        }

        synchronized (manager) {
            try {
                manager.cleanChunks(this.seed);
                long[] versions = new long[chunks.length];
                for (int i = 0; i < chunks.length; i++) {
                    versions[i] = chunks[i].getModificationVersion();
                }
                generateTerrain(generator, manager);
                populateCenter(generator, manager);
                collectChangedNeighbours(manager, versions);
                this.state = true;
            } finally {
                manager.cleanChunks(this.seed);
            }
        }
    }

    private void generateTerrain(Generator generator, SimpleChunkManager manager) {
        for (BaseFullChunk chunk : chunks) {
            manager.setChunk(chunk.getX(), chunk.getZ(), chunk);
            if (!chunk.isGenerated()) {
                generator.generateChunk(chunk.getX(), chunk.getZ());
                BaseFullChunk generated = manager.getChunk(chunk.getX(), chunk.getZ());
                generated.setGenerated();
                if (generated != chunk) manager.setChunk(chunk.getX(), chunk.getZ(), generated);
            }
        }
    }

    private void populateCenter(Generator generator, SimpleChunkManager manager) {
        isPopulated = centerChunk.isPopulated();
        if (isPopulated) return;

        generator.populateChunk(centerX, centerZ);
        // Publish the replacement before lighting so onCompletion can retry it.
        centerChunk = manager.getChunk(centerX, centerZ);
        centerChunk.setPopulated();
        centerChunk.recalculateHeightMap();
        centerChunk.populateSkyLight();
        centerChunk.populateBlockLight();
        centerChunk.setLightPopulated();
    }

    private void collectChangedNeighbours(SimpleChunkManager manager, long[] versions) {
        // 存盘标记可能来自之前的任务，也可能被异步保存清零。只回传本次修改或替换的邻区。
        // The save flag can predate this pass or be cleared by a save. Only publish edits and replacements.
        manager.setChunk(centerX, centerZ);
        for (int i = 0; i < chunks.length; i++) {
            BaseFullChunk original = chunks[i];
            BaseFullChunk current = manager.getChunk(original.getX(), original.getZ());
            chunks[i] = current == original && current.getModificationVersion() == versions[i] ? null : current;
        }
    }

    @Override
    public void onCompletion(Server server) {
        if (level != null) {
            if (!this.state) {
                BaseFullChunk centerChunk = this.centerChunk;
                // Decorated but unlit: retry light only
                if (!this.isPopulated && centerChunk != null && centerChunk.isPopulated()
                        && !centerChunk.isLightPopulated()) {
                    level.scheduleChunkLightRetry(this.centerX, this.centerZ, centerChunk);
                    return;
                }
                level.abandonChunkPopulation(this.centerX, this.centerZ);
                return;
            }

            BaseFullChunk centerChunk = this.centerChunk;

            if (centerChunk == null) {
                return;
            }

            for (BaseFullChunk chunk : this.chunks) {
                if (chunk != null) {
                    level.generateChunkCallback(chunk.getX(), chunk.getZ(), chunk);
                }
            }

            level.generateChunkCallback(centerChunk.getX(), centerChunk.getZ(), centerChunk, isPopulated);
        }
    }
}
