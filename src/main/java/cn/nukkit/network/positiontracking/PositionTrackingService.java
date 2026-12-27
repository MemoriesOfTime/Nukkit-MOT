package cn.nukkit.network.positiontracking;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.level.Level;
import cn.nukkit.network.protocol.PositionTrackingDBServerBroadcastPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 磁石追踪记录存储与破坏广播。
 * <p>
 * Stores lodestone position-tracking records and broadcasts removals to players in the same world.
 */
public final class PositionTrackingService {

    private static final Logger log = LogManager.getLogger(PositionTrackingService.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public record TrackedPosition(String levelName, int x, int y, int z, int dimension) {
    }

    private record TrackingKey(String levelName, int handle) {
    }

    private final File file;
    private final Map<TrackingKey, TrackedPosition> positions = new HashMap<>();
    private int lastHandle;

    public PositionTrackingService(File file) {
        this.file = file;
        this.load();
    }

    public synchronized int addOrReusePosition(Level level, int x, int y, int z) {
        String levelName = level.getFolderName();
        int dimension = level.getDimension();
        for (Map.Entry<TrackingKey, TrackedPosition> entry : this.positions.entrySet()) {
            TrackedPosition position = entry.getValue();
            if (position.x() == x && position.y() == y && position.z() == z
                    && position.dimension() == dimension && position.levelName().equals(levelName)) {
                return entry.getKey().handle();
            }
        }

        if (this.lastHandle == Integer.MAX_VALUE) {
            throw new IllegalStateException("Position tracking handle space is exhausted");
        }
        int handle = this.lastHandle + 1;
        this.lastHandle = handle;
        this.positions.put(new TrackingKey(levelName, handle), new TrackedPosition(levelName, x, y, z, dimension));
        this.save();
        return handle;
    }

    public synchronized void registerExisting(int handle, Level level, int x, int y, int z) {
        if (handle <= 0) {
            return;
        }
        String levelName = level.getFolderName();
        TrackedPosition position = new TrackedPosition(levelName, x, y, z, level.getDimension());
        boolean changed = false;
        if (!position.equals(this.positions.put(new TrackingKey(levelName, handle), position))) {
            changed = true;
        }
        if (handle > this.lastHandle) {
            this.lastHandle = handle;
            changed = true;
        }
        if (changed) {
            this.save();
        }
    }

    public synchronized TrackedPosition getPosition(Level level, int handle) {
        return this.positions.get(new TrackingKey(level.getFolderName(), handle));
    }

    public void invalidate(Level level, int handle) {
        if (handle <= 0) {
            return;
        }
        boolean removed;
        synchronized (this) {
            removed = this.positions.remove(new TrackingKey(level.getFolderName(), handle)) != null;
            if (removed) {
                this.save();
            }
        }
        if (removed) {
            this.broadcastDestroy(level, handle);
        }
    }

    private void broadcastDestroy(Level level, int handle) {
        Server server = level.getServer();
        if (server == null || server.getOnlinePlayers().isEmpty()) {
            return;
        }
        PositionTrackingDBServerBroadcastPacket packet = new PositionTrackingDBServerBroadcastPacket();
        packet.setAction(PositionTrackingDBServerBroadcastPacket.Action.DESTROY);
        packet.setTrackingId(handle);
        packet.setPosition(0, 0, 0);
        packet.setStatus(2);
        packet.setDimension(0);
        String levelName = level.getFolderName();
        for (Player player : server.getOnlinePlayers().values()) {
            if (player != null && player.protocol >= ProtocolInfo.v1_16_0 && player.isConnected()
                    && player.getLevel() != null
                    && levelName.equals(player.getLevel().getFolderName())) {
                player.dataPacket(packet);
            }
        }
    }

    private void load() {
        if (!this.file.isFile()) {
            return;
        }
        try {
            SavedState state = GSON.fromJson(Files.readString(this.file.toPath(), StandardCharsets.UTF_8), SavedState.class);
            if (state == null) {
                return;
            }
            this.positions.clear();
            int maxHandle = Math.max(0, state.lastHandle);
            if (state.records != null) {
                for (SavedRecord record : state.records) {
                    if (record == null || record.handle <= 0 || record.level == null || record.level.isEmpty()) {
                        continue;
                    }
                    this.positions.put(new TrackingKey(record.level, record.handle),
                            new TrackedPosition(record.level, record.x, record.y, record.z, record.dimension));
                    maxHandle = Math.max(maxHandle, record.handle);
                }
            }
            this.lastHandle = maxHandle;
        } catch (Exception e) {
            log.warn("Failed to load position tracking data from {}", this.file, e);
        }
    }

    private void save() {
        SavedState state = new SavedState();
        state.lastHandle = this.lastHandle;
        for (Map.Entry<TrackingKey, TrackedPosition> entry : this.positions.entrySet()) {
            TrackedPosition position = entry.getValue();
            SavedRecord record = new SavedRecord();
            record.handle = entry.getKey().handle();
            record.level = position.levelName();
            record.x = position.x();
            record.y = position.y();
            record.z = position.z();
            record.dimension = position.dimension();
            state.records.add(record);
        }
        try {
            File parent = this.file.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            Files.writeString(this.file.toPath(), GSON.toJson(state), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("Failed to save position tracking data to {}", this.file, e);
        }
    }

    private static final class SavedState {
        private int lastHandle;
        private List<SavedRecord> records = new ArrayList<>();
    }

    private static final class SavedRecord {
        private int handle;
        private String level;
        private int x;
        private int y;
        private int z;
        private int dimension;
    }
}
