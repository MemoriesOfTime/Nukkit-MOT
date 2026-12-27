package cn.nukkit.ddui;

import cn.nukkit.Player;
import cn.nukkit.ddui.properties.DataDrivenProperty;
import cn.nukkit.network.protocol.ClientboundDataStorePacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.types.datastore.DataStoreChange;
import cn.nukkit.network.protocol.types.datastore.DataStoreUpdate;
import lombok.Getter;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A reactive value holder.  Subscribers are called whenever {@link #setValue}
 * is invoked, and may return a {@link DataDrivenProperty} to trigger a
 * live DataStore update for connected clients.
 *
 * @param <T> Value type — typically {@link String}, {@link Boolean}, or {@link Long}.
 *
 * @author xRookieFight
 * @since 06/03/2026
 */
public class Observable<T> {

    /**
     * Listener contract. Return the property that changed so that a
     * {@code DataStoreUpdate} packet can be dispatched; return {@code null} when no packet is needed
     */
    @FunctionalInterface
    public interface Listener<T> {
        DataDrivenProperty<?, ?> onValue(T value);
    }

    private final Set<Listener<T>> listeners = new LinkedHashSet<>();
    @Getter
    private T value;
    @Getter
    private final ObservableOptions options;
    private static final ThreadLocal<Integer> SUPPRESS_OUTBOUND = ThreadLocal.withInitial(() -> 0);

    public Observable(T value) {
        this(value, ObservableOptions.builder().build());
    }

    public Observable(T value, ObservableOptions options) {
        this.value = value;
        this.options = options;
    }

    /**
     * Updates the held value and notifies all subscribers.
     * For each subscriber that returns a non-null {@link DataDrivenProperty},
     * a {@code DataStoreUpdate} packet is dispatched to every viewer of the
     * owning screen.
     */
    public void setValue(T value) {
        this.value = value;

        List<DataDrivenProperty<?, ?>> propertiesToUpdate = new ArrayList<>();

        for (Listener<T> listener : listeners) {
            DataDrivenProperty<?, ?> element = listener.onValue(value);
            if (element != null) {
                propertiesToUpdate.add(element);
            }
        }

        if (SUPPRESS_OUTBOUND.get() > 0 || propertiesToUpdate.isEmpty()) {
            return;
        }

        for (DataDrivenProperty<?, ?> element : propertiesToUpdate) {
            DataDrivenScreen screen = element.getRootScreen();
            if (screen == null) continue;

            Object actualValue = element.getValue();

            for (Player viewer : screen.getAllViewers()) {
                if (viewer.protocol >= ProtocolInfo.v1_26_70) {
                    String variableName = screen.variableName(viewer, element.getPath());
                    if (variableName == null) continue;
                    DataStoreChange change = new DataStoreChange();
                    change.setVariableName(variableName);
                    change.setUpdateCount(screen.nextUpdateCount(variableName));
                    change.setNewValue(actualValue);
                    ClientboundDataStorePacket packet = new ClientboundDataStorePacket();
                    packet.setUpdates(List.of(change));
                    viewer.dataPacket(packet);
                } else {
                    DataStoreUpdate update = new DataStoreUpdate();
                    update.setDataStoreName(screen.getIdentifier().split(":")[0]);
                    update.setProperty(screen.getClientProperty(viewer));
                    update.setPath(element.getPath());
                    update.setType(element.getType());
                    update.setData(actualValue);
                    update.setPropertyUpdateCount(1);
                    update.setPathUpdateCount(1);

                    ClientboundDataStorePacket cbDataStore = new ClientboundDataStorePacket();
                    cbDataStore.setUpdates(List.of(update));
                    viewer.dataPacket(cbDataStore);
                }
            }
        }
    }

    public static void withOutboundSuppressed(Runnable runnable) {
        int depth = SUPPRESS_OUTBOUND.get();
        SUPPRESS_OUTBOUND.set(depth + 1);
        try {
            runnable.run();
        } finally {
            if (depth == 0) {
                SUPPRESS_OUTBOUND.remove();
            } else {
                SUPPRESS_OUTBOUND.set(depth);
            }
        }
    }

    public void subscribe(Listener<T> listener) {
        listeners.add(listener);
    }

    public void unsubscribe(Listener<T> listener) {
        listeners.remove(listener);
    }

    public boolean isClientWritable() {
        return this.options.isClientWritable();
    }
}
