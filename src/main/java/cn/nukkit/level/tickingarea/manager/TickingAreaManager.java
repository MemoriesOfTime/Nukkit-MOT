package cn.nukkit.level.tickingarea.manager;

import cn.nukkit.level.Position;
import cn.nukkit.level.tickingarea.TickingArea;
import cn.nukkit.level.tickingarea.storage.TickingAreaStorage;

import java.util.Set;

/**
 * @author PowerNukkitX Project Team
 */
public abstract class TickingAreaManager {

    public static final int MAX_CHUNKS_PER_AREA = 100;
    public static final int MAX_AREAS_PER_LEVEL = 10;

    protected TickingAreaStorage storage;

    public TickingAreaManager(TickingAreaStorage storage) {
        this.storage = storage;
    }

    /**
     * @throws IllegalArgumentException 区域超限或名称被停用区域或其他世界占用 / Too many chunks or a name reserved by a disabled area or another level.
     * @throws IllegalStateException 世界区域名额已满 / The level has no free area slots.
     */
    public abstract void addTickingArea(TickingArea area);

    public abstract void removeTickingArea(String name);

    public abstract void removeAllTickingArea();

    public abstract TickingArea getTickingArea(String name);

    public abstract boolean containTickingArea(String name);

    /**
     * 超限停用的区域也保留名称，直到显式删除。
     * <p>
     * Areas disabled by the limit retain their names until explicitly removed.
     */
    public synchronized boolean isNameInUse(String name) {
        return containTickingArea(name) || storage.containTickingArea(name);
    }

    public abstract Set<TickingArea> getAllTickingArea();

    public boolean canAddTickingArea(String levelName) {
        return getAllTickingArea().stream().filter(area -> levelName.equals(area.getLevelName()))
                .count() < MAX_AREAS_PER_LEVEL;
    }

    public abstract TickingArea getTickingAreaByChunk(String levelName, TickingArea.ChunkPos chunkPos);

    public abstract TickingArea getTickingAreaByPos(Position pos);

    public abstract void loadAllTickingArea();

    public TickingAreaStorage getStorage() {
        return storage;
    }
}
