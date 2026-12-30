package cn.nukkit.level;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.PlayerBlockView;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.protocol.UpdateBlockPacket;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;
import it.unimi.dsi.fastutil.ints.IntSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.ref.SoftReference;
import java.util.BitSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 单个区块的变更超过上限或被回收后，必须整块重发。
 * <p>
 * A collected or over-limit change set must trigger a whole-chunk resend.
 *
 * @author LT_Name
 */
public class LevelBlockChangeFlushTest {

    private TickColdChunkReadTest.Fixture fixture;
    private BaseFullChunk chunk;
    private long index;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new TickColdChunkReadTest.Fixture();
        chunk = fixture.loadCenter();
        int x = chunk.getX();
        int z = chunk.getZ();
        index = Level.chunkHash(x, z);
        when(fixture.provider.getMaxBlockY()).thenReturn(255);
        doReturn(chunk).when(fixture.level).getChunk(x, z, true);
        doReturn(new ChunkLoader[0]).when(fixture.level).getChunkLoaders(x, z);
        ChunkLifecycleFixture.set(fixture.level, "temporalVector", new Vector3());
    }

    private void changeBlocks(int count) {
        int x = chunk.getX() << 4;
        int z = chunk.getZ() << 4;
        for (int i = 0; i < count; i++) {
            fixture.level.setBlockIdAt(x + (i & 15), i >> 8, z + ((i >> 4) & 15), Block.STONE);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancelledBroadcastKeepsTheFirstVisibleStateUntilTheNextSuccessfulSend(boolean parallel) throws Exception {
        var viewers = new Long2ObjectNonBlockingMap<Map<Integer, Player>>();
        viewers.put(index, Map.of(1, fixture.player));
        ChunkLifecycleFixture.set(fixture.level, "playerLoaders", viewers);
        var view = new PlayerBlockView(fixture.player);
        when(fixture.player.getBlockView()).thenReturn(view);
        when(fixture.player.hasClientChunk(index)).thenCallRealMethod();
        when(fixture.server.isPrimaryThread()).thenReturn(!parallel);
        if (parallel) {
            ChunkLifecycleFixture.set(fixture.level, "parallelTickEnabled", true);
            ChunkLifecycleFixture.set(fixture.level, "levelThread", Thread.currentThread());
        }
        assertTrue(fixture.level.isOwnThread());
        int x = chunk.getX() << 4;
        int z = chunk.getZ() << 4;
        var version = fixture.player.getGameVersion();
        int cake = GlobalBlockPalette.getOrCreateRuntimeId(version, Block.CANDLE_CAKE, 1);
        doReturn(chunk).when(fixture.level).getChunkIfLoaded(x >> 4, z >> 4);
        when(chunk.isGenerated()).thenReturn(true);
        when(chunk.getBlockState(0, 64, 0, 0)).thenReturn(new int[]{Block.STONE, 0}, new int[]{Block.AIR, 0});
        doReturn(cake).when(chunk).getBlockRuntimeId(version, 0, 64, 0, 0);
        doReturn(false).when(fixture.player).dataPacket(any(UpdateBlockPacket.class));

        fixture.level.setBlockIdAt(x, 64, z, Block.CANDLE_CAKE);
        fixture.level.setBlockDataAt(x, 64, z, 1);
        fixture.tick();
        verify(fixture.player, times(2)).dataPacket(any(UpdateBlockPacket.class));
        Block current = Block.get(Block.CANDLE_CAKE, 1, fixture.level, x, 64, z, 0);
        assertEquals(Block.STONE, view.forCollision(current).getId());
        var resend = new UpdateBlockPacket();
        resend.x = x;
        resend.y = 64;
        resend.z = z;
        resend.blockRuntimeId = cake;
        view.onPacketSent(resend);
        assertSame(current, view.forCollision(current));
        assertFalse(view.hasOverrides());
    }

    @Test
    void overflowKeepsTheChunkKeyButReleasesTheSetImmediately() {
        changeBlocks(Level.MAX_BLOCK_CACHE + 1);
        SoftReference<IntSet> changes = fixture.changed.get(index);
        assertNotNull(changes);
        assertNull(changes.get());

        changeBlocks(1);
        assertSame(changes, fixture.changed.get(index));
        assertNull(changes.get(), "later changes must not turn a whole resend into a partial update");
    }

    @Test
    public void collectedReferenceResendsWholeChunk() {
        changeBlocks(1);
        fixture.changed.get(index).clear();
        changeBlocks(2);

        fixture.tick();

        verify(fixture.player).onChunkChanged(chunk);
        assertTrue(fixture.packets.isEmpty());
    }

    @Test
    public void repeatedPositionAtLimitStillSendsEachBlockOncePerLayer() {
        changeBlocks(Level.MAX_BLOCK_CACHE);
        changeBlocks(1);

        fixture.tick();

        verify(fixture.player, never()).onChunkChanged(any());
        assertEquals(2 * Level.MAX_BLOCK_CACHE, fixture.packets.size());
        BitSet seen = new BitSet();
        for (var packet : fixture.packets) {
            assertEquals(index, Level.chunkHash(packet.x >> 4, packet.z >> 4));
            assertTrue(packet.dataLayer == 0 || packet.dataLayer == 1);
            int position = (packet.y << 8) | ((packet.z & 15) << 4) | (packet.x & 15);
            seen.set(2 * position + packet.dataLayer);
        }
        assertEquals(2 * Level.MAX_BLOCK_CACHE, seen.nextClearBit(0));
    }

    @Test
    void changesMadeByASendListenerReachTheNextTickOncePerLayer() {
        changeBlocks(1);
        int x = (chunk.getX() << 4) + 1;
        int z = chunk.getZ() << 4;
        doAnswer(call -> {
            fixture.packets.add(call.getArgument(0));
            if (fixture.packets.size() == 1) {
                fixture.level.setBlockIdAt(x, 1, z, Block.STONE);
                fixture.level.setBlockIdAt(x, 1, z, Block.STONE);
            }
            return true;
        }).when(fixture.player).dataPacket(any(UpdateBlockPacket.class));

        fixture.level.doTick(1);
        assertEquals(2, fixture.packets.size());
        fixture.level.doTick(2);

        assertEquals(4, fixture.packets.size());
        for (int layer = 0; layer < 2; layer++) {
            UpdateBlockPacket packet = fixture.packets.get(2 + layer);
            assertEquals(layer, packet.dataLayer);
            assertEquals(x, packet.x);
            assertEquals(1, packet.y);
            assertEquals(z, packet.z);
        }
        assertTrue(fixture.changed.isEmpty());
    }

    @Test
    public void overflowingChunkStillDeliversUpdates() {
        changeBlocks(Level.MAX_BLOCK_CACHE + 2);
        fixture.tick();
        verify(fixture.player).onChunkChanged(chunk);
        assertTrue(fixture.packets.isEmpty());

        changeBlocks(1);
        fixture.tick();
        verify(fixture.player, times(1)).onChunkChanged(chunk);
        assertEquals(2, fixture.packets.size(), "the next tick must resume individual updates");
    }
}
