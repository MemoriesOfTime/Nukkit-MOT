package cn.nukkit.ddui;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.ddui.element.LayoutElement;
import cn.nukkit.ddui.properties.DataDrivenProperty;
import cn.nukkit.ddui.properties.ObjectProperty;
import cn.nukkit.network.protocol.ClientboundDataDrivenUICloseScreenPacket;
import cn.nukkit.network.protocol.ClientboundDataDrivenUIShowScreenPacket;
import cn.nukkit.network.protocol.ClientboundDataStorePacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.types.datastore.DataStoreChange;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.TaskHandler;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Abstract base for all data-driven UI screens.
 */
public abstract class DataDrivenScreen extends ObjectProperty<Object> {

    private static final AtomicInteger DDUI_FORM_ID_COUNTER = new AtomicInteger(0);

    private static final Map<Player, Map<Integer, DataDrivenScreen>> PLAYER_DDUI_SCREENS =
            new ConcurrentHashMap<>();

    private static final Cache<Player, TaskHandler> PENDING_SHOW_TASKS = Caffeine.newBuilder()
            .expireAfterWrite(30, TimeUnit.SECONDS)
            .build();

    public abstract String getIdentifier();

    public abstract String getProperty();

    public String getClientProperty(Player player) {
        Integer formId = playerFormIds.get(player);
        if (formId == null) {
            return getProperty();
        }
        return getClientProperty(player.protocol, formId);
    }

    String getClientProperty(int protocol, int formId) {
        if (protocol >= ProtocolInfo.v1_26_20) {
            return getProperty() + "_" + formId;
        }
        return getProperty();
    }

    private final Set<Player> viewers = new CopyOnWriteArraySet<>();

    private final Map<Player, Integer> playerFormIds = new ConcurrentHashMap<>();
    private final Map<String, Integer> variableUpdateCounts = new ConcurrentHashMap<>();

    protected final LayoutElement layout;

    protected DataDrivenScreen() {
        super("");
        this.layout = new LayoutElement(this);
        this.setProperty(layout);
    }

    public void show(Player player) {
        if (player.protocol < ProtocolInfo.v1_26_0) return;

        // Cancel any pending delayed show for this player
        TaskHandler pending = PENDING_SHOW_TASKS.asMap().remove(player);
        if (pending != null) {
            pending.cancel();
        }

        Map<Integer, DataDrivenScreen> oldScreens = PLAYER_DDUI_SCREENS.remove(player);
        boolean hasExistingScreen = oldScreens != null && !oldScreens.isEmpty();

        if (hasExistingScreen) {
            for (DataDrivenScreen screen : oldScreens.values()) {
                Integer oldFormId = screen.playerFormIds.remove(player);
                if (oldFormId != null) {
                    ClientboundDataDrivenUICloseScreenPacket closePacket = new ClientboundDataDrivenUICloseScreenPacket();
                    closePacket.formId = oldFormId;
                    player.dataPacket(closePacket);
                }
                screen.viewers.remove(player);
            }
            // Delay the new screen to allow the client to fully process the close.
            // The Bedrock client rejects ShowScreen with USER_BUSY if it arrives
            // too soon after closing a DDUI screen.
            TaskHandler task = Server.getInstance().getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, () -> {
                PENDING_SHOW_TASKS.invalidate(player);
                doShow(player);
            }, 20);
            PENDING_SHOW_TASKS.put(player, task);
        } else {
            doShow(player);
        }
    }

    private void doShow(Player player) {
        if (!player.isConnected()) return;
        if (player.protocol < ProtocolInfo.v1_26_0) return;

        // Allocate a new unique formId for this screen on this player
        int formId = DDUI_FORM_ID_COUNTER.updateAndGet(v -> (v == Integer.MAX_VALUE) ? 0 : v + 1);

        if (player.protocol >= ProtocolInfo.v1_26_70) {
            sendVariableDefinitions(player, formId);
        } else {
            DataStoreChange change = new DataStoreChange();
            change.setDataStoreName(getIdentifier().split(":")[0]);
            change.setProperty(getClientProperty(player.protocol, formId));
            change.setUpdateCount(1);
            change.setNewValue(toChangeValue());

            ClientboundDataStorePacket data = new ClientboundDataStorePacket();
            data.setUpdates(List.of(change));
            player.dataPacket(data);
        }

        ClientboundDataDrivenUIShowScreenPacket show = new ClientboundDataDrivenUIShowScreenPacket();
        show.screenId = getIdentifier();
        show.formId = formId;
        if (player.protocol >= ProtocolInfo.v1_26_20) {
            show.dataInstanceId = formId;
        }

        // Send new screen packets
        player.dataPacket(show);

        // Update server-side tracking
        viewers.add(player);
        playerFormIds.put(player, formId);
        PLAYER_DDUI_SCREENS
                .computeIfAbsent(player, k -> new ConcurrentHashMap<>())
                .put(formId, this);
    }

    /**
     * v2259 起按变量逐个下发叶子定义。
     * <p>
     * Sends leaf variables individually starting from v2259.
     */
    private void sendVariableDefinitions(Player player, int formId) {
        List<DataStoreChange> variables = variableDefinitions(player.protocol, formId);
        for (int i = 0; i < variables.size(); i += 500) {
            List<DataStoreChange> batch = variables.subList(i, Math.min(i + 500, variables.size()));
            ClientboundDataStorePacket data = new ClientboundDataStorePacket();
            data.setUpdates(new ArrayList<>(batch));
            player.dataPacket(data);
        }
    }

    List<DataStoreChange> variableDefinitions(int protocol, int formId) {
        String prefix = getIdentifier().split(":")[0] + "." + getClientProperty(protocol, formId);
        List<DataStoreChange> changes = new ArrayList<>();
        collectVariables(this, prefix, changes);
        return changes;
    }

    private void collectVariables(ObjectProperty<?> container, String prefix, List<DataStoreChange> out) {
        for (DataDrivenProperty<?, ?> child : container.getValue().values()) {
            if (child instanceof ObjectProperty<?> obj) {
                collectVariables(obj, prefix, out);
            } else {
                out.add(variableChange(prefix + "." + child.getPath(), child.getValue()));
            }
        }
    }

    private DataStoreChange variableChange(String variableName, Object value) {
        DataStoreChange change = new DataStoreChange();
        change.setVariableName(variableName);
        change.setUpdateCount(nextUpdateCount(variableName));
        change.setNewValue(value);
        return change;
    }

    String variableName(Player player, String path) {
        Integer formId = playerFormIds.get(player);
        return formId == null ? null
                : getIdentifier().split(":")[0] + "." + getClientProperty(player.protocol, formId) + "." + path;
    }

    int nextUpdateCount(String variableName) {
        return variableUpdateCounts.merge(variableName, 1, Integer::sum);
    }

    /**
     * 记录客户端写入的变量计数。
     * <p>
     * Records the client's variable update count.
     */
    public void recordClientUpdateCount(String variableName, int updateCount) {
        if (variableName != null) {
            variableUpdateCounts.merge(variableName, updateCount, Math::max);
        }
    }

    public void close(Player player) {
        Integer formId = playerFormIds.get(player);
        if (formId == null) return;
        if (player.protocol < ProtocolInfo.v1_26_0) return;

        removeViewer(player);

        ClientboundDataDrivenUICloseScreenPacket packet = new ClientboundDataDrivenUICloseScreenPacket();
        packet.formId = formId;
        player.dataPacket(packet);
    }

    public List<Player> getAllViewers() {
        return new ArrayList<>(viewers);
    }

    public static DataDrivenScreen getActiveScreen(Player player) {
        Map<Integer, DataDrivenScreen> screens = PLAYER_DDUI_SCREENS.get(player);
        if (screens == null || screens.isEmpty()) return null;
        return screens.entrySet().stream()
                .max(Map.Entry.comparingByKey())
                .map(Map.Entry::getValue)
                .orElse(null);
    }

    public static DataDrivenScreen getScreenByFormId(Player player, int formId) {
        return PLAYER_DDUI_SCREENS.getOrDefault(player, Collections.emptyMap()).get(formId);
    }

    public void removeViewer(Player player) {
        Integer formId = playerFormIds.get(player);
        if (formId != null) {
            Map<Integer, DataDrivenScreen> screens = PLAYER_DDUI_SCREENS.get(player);
            if (screens != null) {
                screens.remove(formId);
                if (screens.isEmpty()) {
                    PLAYER_DDUI_SCREENS.remove(player);
                }
            }
            playerFormIds.remove(player);
        }
        viewers.remove(player);
    }

    public static void removeActiveScreen(Player player) {
        TaskHandler pending = PENDING_SHOW_TASKS.asMap().remove(player);
        if (pending != null) {
            pending.cancel();
        }
        DataDrivenScreen screen = getActiveScreen(player);
        if (screen != null) {
            screen.close(player);
        }
    }

    public DataDrivenProperty<?, ?> resolvePath(String path) {
        if (path == null || path.isEmpty()) {
            return this;
        }

        DataDrivenProperty<?, ?> current = this;
        int i = 0;
        while (i < path.length()) {
            char c = path.charAt(i);
            if (c == '.') {
                i++;
                continue;
            }
            String token;
            if (c == '[') {
                int end = path.indexOf(']', i + 1);
                if (end < 0) {
                    return null;
                }
                token = path.substring(i + 1, end);
                i = end + 1;
            } else {
                int end = i;
                while (end < path.length() && path.charAt(end) != '.' && path.charAt(end) != '[') {
                    end++;
                }
                token = path.substring(i, end);
                i = end;
            }

            if (!(current instanceof ObjectProperty<?> obj)) {
                return null;
            }
            current = obj.getProperty(token);
            if (current == null) {
                return null;
            }
        }

        return current;
    }

    @Override
    public DataDrivenScreen getRootScreen() {
        return this;
    }
}
