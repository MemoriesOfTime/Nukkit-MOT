
package cn.nukkit.level.tickingarea;

import cn.nukkit.Server;
import cn.nukkit.level.Level;
import org.jetbrains.annotations.ApiStatus;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * @author PowerNukkitX Project Team
 */
public class TickingArea {

    protected String name;
    protected String levelName;
    protected Set<ChunkPos> chunks = new HashSet<>();
    // 仅在下次保存该世界时标记超限旧记录，正常区域保持原 JSON 格式。
    // Mark excess legacy records on the next world write. Regular areas keep their original JSON shape.
    private Boolean disabledByLimit;

    public TickingArea(String name, String levelName, ChunkPos... chunks) {
        if (!name.isEmpty()) this.name = name;
        else {
            String randomName = randomName();
            var manager = Server.getInstance().getTickingAreaManager();
            while (manager.isNameInUse(randomName))
                randomName = randomName();
            this.name = randomName;
        }
        this.levelName = levelName;
        for (ChunkPos chunk : chunks) {
            addChunk(chunk);
        }
    }

    public void addChunk(ChunkPos chunk) {
        this.chunks.add(chunk);
    }

    @ApiStatus.Internal
    public boolean isDisabledByLimit() {
        return Boolean.TRUE.equals(disabledByLimit);
    }

    @ApiStatus.Internal
    public void setDisabledByLimit(boolean disabled) {
        disabledByLimit = disabled ? Boolean.TRUE : null;
    }

    public boolean loadAllChunk() {
        Server server = Server.getInstance();
        if (!server.loadLevel(levelName)) return false;
        Level level = server.getLevelByName(levelName);
        if (level == null || !server.getTickingAreaManager().getStorage().supportsLevel(level)) return false;
        for (ChunkPos pos : chunks) {
            level.loadChunk(pos.x, pos.z);
        }
        return true;
    }

    //two entry [0] => min, [1] => max
    public List<ChunkPos> minAndMaxChunkPos() {
        ChunkPos min = new ChunkPos(Integer.MAX_VALUE, Integer.MAX_VALUE);
        ChunkPos max = new ChunkPos(Integer.MIN_VALUE, Integer.MIN_VALUE);
        for (ChunkPos pos : chunks) {
            if (pos.x < min.x) min.x = pos.x;
            if (pos.z < min.z) min.z = pos.z;
            if (pos.x > max.x) max.x = pos.x;
            if (pos.z > max.z) max.z = pos.z;
        }
        return List.of(min, max);
    }

    private String randomName() {
        return "Area" + ThreadLocalRandom.current().nextInt(0, Short.MAX_VALUE - Short.MIN_VALUE);
    }

    public String getName() {
        return name;
    }

    public String getLevelName() {
        return levelName;
    }

    public Set<ChunkPos> getChunks() {
        return chunks;
    }

    public static class ChunkPos {
        public int x;
        public int z;

        public ChunkPos(int x, int z) {
            this.x = x;
            this.z = z;
        }

        @Override
        public boolean equals(Object obj) {
            if (obj instanceof ChunkPos anotherChunkPos)
                return anotherChunkPos.x == this.x && anotherChunkPos.z == this.z;
            return false;
        }

        @Override
        public int hashCode() {
            return x ^ (z << 12);
        }
    }
}
