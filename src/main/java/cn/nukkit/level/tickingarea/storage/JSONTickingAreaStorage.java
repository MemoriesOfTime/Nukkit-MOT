package cn.nukkit.level.tickingarea.storage;

import cn.nukkit.level.Level;
import cn.nukkit.level.tickingarea.TickingArea;
import com.google.common.collect.HashBasedTable;
import com.google.common.collect.Table;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import lombok.extern.log4j.Log4j2;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

/**
 * @author PowerNukkitX Project Team
 */
@Log4j2
public class JSONTickingAreaStorage implements TickingAreaStorage {

    private static final Type type = new TypeToken<HashSet<TickingArea>>() {
    }.getType();

    protected static Gson gson = new Gson();

    /**
     * 存储常加载区域的根目录
     */
    protected Path filePath;
    //               row     column
    //            LevelName AreaName
    protected Table<String, String, TickingArea> areaMap = HashBasedTable.create();

    public JSONTickingAreaStorage(String path) {
        this.filePath = Paths.get(path).toAbsolutePath().normalize();
        try {
            if (!Files.exists(this.filePath)) {
                Files.createDirectories(this.filePath);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    @Override
    public boolean supportsLevel(Level level) {
        var provider = level.getProvider();
        if (provider == null) return false;
        Path world = filePath.resolve(level.getName()).normalize();
        if (!filePath.equals(world.getParent())) return false;
        try {
            return Files.isSameFile(world, Path.of(provider.getPath()));
        } catch (NoSuchFileException e) {
            return false;
        } catch (IOException e) {
            log.warn("Failed to identify ticking area directory {}", world, e);
            return false;
        }
    }

    @Override
    public void addTickingArea(TickingArea area) {
        checkWorld(area);
        String level = area.getLevelName();
        var updated = new HashMap<>(areaMap.row(level));
        updated.put(area.getName(), area);
        save(level, updated);
    }

    @Override
    public void addTickingArea(@NotNull TickingArea... areas) {
        Map<String, Map<String, TickingArea>> changed = new HashMap<>();
        Map<String, String> owners = new HashMap<>();
        for (TickingArea area : areas) {
            checkWorld(area);
            String previous = owners.put(area.getName(), area.getLevelName());
            if (previous != null && !previous.equals(area.getLevelName())) {
                throw new IllegalArgumentException("Ticking area already exists in " + previous);
            }
            var updated = changed.computeIfAbsent(area.getLevelName(), level -> new HashMap<>(areaMap.row(level)));
            updated.put(area.getName(), area);
        }
        changed.forEach(this::save);
    }

    // 超限记录不在管理器的活动列表中，仍占用原世界的名称。
    // An inactive legacy record still owns its name even when absent from the manager's active set.
    private void checkWorld(TickingArea area) {
        for (var saved : areaMap.column(area.getName()).entrySet()) {
            if (saved.getValue().isDisabledByLimit() || !saved.getKey().equals(area.getLevelName())) {
                throw new IllegalArgumentException("Ticking area already exists in " + saved.getKey());
            }
        }
    }

    @Override
    public Map<String, TickingArea> readTickingArea() {
        var rootDir = new File(filePath.toString());
        Table<String, String, TickingArea> loaded = HashBasedTable.create();
        for (var each : Objects.requireNonNull(rootDir.listFiles())) {
            var jsonFile = new File(each, "tickingarea.json");
            if (!jsonFile.exists()) continue;
            Set<TickingArea> areas;
            try (var fr = new FileReader(jsonFile)) {
                areas = gson.fromJson(fr, type);
            } catch (IOException e) {
                log.warn("Failed to read ticking areas from {}", jsonFile, e);
                continue;
            }
            // 世界目录改名后，存档中的旧名称不能再决定写入或删除的位置。
            // After a world is renamed, the stored name must not redirect writes or deletions.
            String level = each.getName();
            for (TickingArea area : areas) {
                if (!level.equals(area.getLevelName())) {
                    var renamed = new TickingArea(area.getName(), level, area.getChunks().toArray(TickingArea.ChunkPos[]::new));
                    renamed.setDisabledByLimit(area.isDisabledByLimit());
                    area = renamed;
                }
                // 首次保存前，磁盘上还没有超限标记。重读时按世界和名称保留停用状态。
                // Until the first save, carry pending limit decisions across reloads by world and name.
                TickingArea previous = areaMap.get(level, area.getName());
                if (previous != null && previous.isDisabledByLimit()) area.setDisabledByLimit(true);
                loaded.put(level, area.getName(), area);
            }
        }
        areaMap = loaded;
        // 复制世界可能带来重名区域，不能按目录遍历顺序决定归属。
        // World copies can share names. Directory order must not decide ownership.
        var unique = new HashMap<String, TickingArea>();
        var conflicts = new HashSet<String>();
        for (TickingArea area : loaded.values()) {
            if (unique.put(area.getName(), area) != null) conflicts.add(area.getName());
        }
        for (String name : conflicts) {
            unique.remove(name);
            log.warn("Skipping ambiguous ticking area '{}' in worlds {}", name, loaded.column(name).keySet());
        }
        return unique;
    }

    @Override
    public void removeTickingArea(String name) {
        var owners = areaMap.column(name).keySet();
        if (owners.isEmpty()) return;
        if (owners.size() > 1) throw new AmbiguousNameException(name);
        String level = owners.iterator().next();
        var updated = new HashMap<>(areaMap.row(level));
        updated.remove(name);
        save(level, updated);
    }

    @Override
    public void removeAllTickingArea() {
        UncheckedIOException failure = null;
        for (String level : Set.copyOf(areaMap.rowKeySet())) {
            try {
                save(level, Map.of());
            } catch (UncheckedIOException e) {
                if (failure == null) failure = e;
                else failure.addSuppressed(e);
            }
        }
        if (failure != null) throw failure;
    }

    @Override
    public boolean isEmpty() {
        return areaMap.isEmpty();
    }

    @Override
    public boolean containTickingArea(String name) {
        return areaMap.containsColumn(name);
    }

    // 未打开的世界也能删除区域。写入成功后再替换缓存，失败时可重试。
    // Unloaded worlds can lose areas too. Publish only after writing so failed changes can be retried.
    private void save(String level, Map<String, TickingArea> updated) {
        Path world = filePath.resolve(level).normalize();
        if (!filePath.equals(world.getParent())) {
            throw new IllegalArgumentException("Invalid world folder: " + level);
        }
        Path file = world.resolve("tickingarea.json");
        try {
            if (updated.isEmpty()) {
                Files.deleteIfExists(file);
            } else {
                Files.writeString(file, gson.toJson(updated.values().toArray()));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to save ticking areas in " + level, e);
        }
        areaMap.row(level).clear();
        areaMap.row(level).putAll(updated);
    }
}
