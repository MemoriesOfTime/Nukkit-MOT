package cn.nukkit;

import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.ItemStackResponsePacket;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.ItemStackRequest;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestAction;
import cn.nukkit.utils.DummyBossBar;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlayerCompatibilityTest {
    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @Test
    void usedChunksHasValueBasedEntriesAndStableHash() {
        Map<Long, Boolean> chunks = new TestPlayer().usedChunks;
        chunks.put(1L, true);
        chunks.put(2L, false);
        var copy = new HashMap<>(chunks);
        assertEquals(copy, chunks);
        assertEquals(chunks, copy);
        assertEquals(copy.hashCode(), chunks.hashCode());
        var pair = chunks.entrySet().iterator().next();
        assertEquals(pair, Map.entry(pair.getKey(), pair.getValue()));
    }

    @Test
    void bossBarsRetainInsertionOrder() {
        var bars = new TestPlayer().getDummyBossBars();
        var order = List.of(14L, 5L, 3L);
        order.forEach(key -> bars.put(key, mock(DummyBossBar.class)));
        assertIterableEquals(order, bars.keySet());
    }

    @Test
    void stackRequestIdsAreDeduplicatedWithinOneTickOnly() {
        var player = new TestPlayer();
        var request = new ItemStackRequest(101, new ItemStackRequestAction[0], new String[0]);
        var other = new ItemStackRequest(102, new ItemStackRequestAction[0], new String[0]);
        when(Server.getInstance().getTick()).thenReturn(11);
        player.handleItemStackRequests(List.of(request));
        player.handleItemStackRequests(List.of(request));
        assertEquals(1, player.responses);
        player.handleItemStackRequests(List.of(other));
        assertEquals(2, player.responses);
        when(Server.getInstance().getTick()).thenReturn(12);
        player.handleItemStackRequests(List.of(request));
        assertEquals(3, player.responses);
    }

    private static class TestPlayer extends Player {
        int responses;

        TestPlayer() {
            super(mock(SourceInterface.class), 1L, new InetSocketAddress("127.0.0.1", 1));
            spawned = true;
        }

        @Override public boolean isAlive() { return true; }

        @Override public boolean dataPacket(DataPacket packet) {
            if (packet instanceof ItemStackResponsePacket) responses++;
            return true;
        }
    }
}
