package cn.nukkit.level.tickingarea.manager;

import cn.nukkit.Server;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.tickingarea.TickingArea;
import cn.nukkit.level.tickingarea.storage.TickingAreaStorage;
import lombok.extern.log4j.Log4j2;

import javax.annotation.Nullable;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author PowerNukkitX Project Team
 */
@Log4j2
public class SimpleTickingAreaManager extends TickingAreaManager {

    protected Map<String, TickingArea> areaMap;

    public SimpleTickingAreaManager(TickingAreaStorage storage) {
        super(storage);
        areaMap = new ConcurrentHashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        // 旧存档可能超限，按名称稳定选取，保留磁盘上的原始记录。
        // Choose consistently by name when legacy saves exceed the limits. Leave the originals on disk.
        for (TickingArea area : new TreeMap<>(storage.readTickingArea()).values()) {
            if (area.isDisabledByLimit()) continue;
            String level = area.getLevelName();
            int count = counts.getOrDefault(level, 0);
            if (area.getChunks().size() > MAX_CHUNKS_PER_AREA || count >= MAX_AREAS_PER_LEVEL) {
                area.setDisabledByLimit(true);
                log.warn("Skipping ticking area '{}' in '{}': limit of {} chunks per area and {} areas per level",
                        area.getName(), level, MAX_CHUNKS_PER_AREA, MAX_AREAS_PER_LEVEL);
                continue;
            }
            areaMap.put(area.getName(), area);
            counts.put(level, count + 1);
        }
    }

    @Override
    public void addTickingArea(TickingArea area) {
        if (area.getChunks().size() > MAX_CHUNKS_PER_AREA) {
            throw new IllegalArgumentException("Ticking area exceeds " + MAX_CHUNKS_PER_AREA + " chunks");
        }
        synchronized (this) {
            TickingArea previous = areaMap.get(area.getName());
            if (previous == null && storage.containTickingArea(area.getName())) {
                throw new IllegalArgumentException("Ticking area name is reserved: " + area.getName());
            }
            if (previous != null && !previous.getLevelName().equals(area.getLevelName())) {
                throw new IllegalArgumentException("Ticking area already exists in " + previous.getLevelName());
            }
            if (previous == null && !canAddTickingArea(area.getLevelName())) {
                throw new IllegalStateException("Too many ticking areas in " + area.getLevelName());
            }
            area.setDisabledByLimit(false);
            storage.addTickingArea(area);
            areaMap.put(area.getName(), area);
        }
        refreshLevels(List.of(area));
    }

    @Override
    public void removeTickingArea(String name) {
        TickingArea removed;
        synchronized (this) {
            storage.removeTickingArea(name);
            removed = areaMap.remove(name);
        }
        if (removed != null) refreshLevels(List.of(removed));
    }

    @Override
    public void removeAllTickingArea() {
        Set<TickingArea> removed;
        RuntimeException failure = null;
        synchronized (this) {
            removed = getAllTickingArea();
            try {
                storage.removeAllTickingArea();
            } catch (RuntimeException e) {
                // 各世界分别落盘，删除失败的世界继续保留区块占用。
                // Worlds are saved independently. Keep failed worlds pinned.
                removed.removeIf(area -> storage.containTickingArea(area.getName()));
                failure = e;
            }
            for (TickingArea area : removed) areaMap.remove(area.getName());
        }
        refreshLevels(removed);
        if (failure != null) throw failure;
    }

    @Override
    public @Nullable TickingArea getTickingArea(String name) {
        return areaMap.get(name);
    }

    @Override
    public boolean containTickingArea(String name) {
        return areaMap.containsKey(name);
    }

    @Override
    public Set<TickingArea> getAllTickingArea() {
        return new HashSet<>(areaMap.values());
    }

    @Override
    public @Nullable TickingArea getTickingAreaByChunk(String levelName, TickingArea.ChunkPos chunkPos) {
        TickingArea matchedArea = null;
        for (var area : areaMap.values()) {
            boolean matched = area.getLevelName().equals(levelName) && area.getChunks().stream().anyMatch(pos -> pos.equals(chunkPos));
            if (matched) {
                matchedArea = area;
                break;
            }
        }
        return matchedArea;
    }

    @Override
    public TickingArea getTickingAreaByPos(Position pos) {
        if (!storage.supportsLevel(pos.getValidLevel())) return null;
        return getTickingAreaByChunk(pos.getLevelName(), new TickingArea.ChunkPos(pos.getChunkX(), pos.getChunkZ()));
    }

    @Override
    public void loadAllTickingArea() {
        for (Level level : Server.getInstance().getLevels().values()) {
            level.refreshTickingAreas(this);
        }
    }

    private void refreshLevels(Collection<TickingArea> changed) {
        Set<String> names = new HashSet<>();
        for (TickingArea area : changed) names.add(area.getLevelName());
        if (names.isEmpty()) return;

        for (Level level : Server.getInstance().getLevels().values()) {
            if (names.contains(level.getName())) level.refreshTickingAreas(this);
        }
    }
}
