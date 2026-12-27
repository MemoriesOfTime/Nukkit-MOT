package cn.nukkit.blockentity;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.positiontracking.PositionTrackingService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BlockEntityLodestoneTest {

    @BeforeAll
    static void registerProductionBlockEntities() {
        MockServer.init();
        BlockEntity.registerBlockEntity(BlockEntity.LODESTONE, BlockEntityLodestone.class);
    }

    private static FullChunk mockChunkWithBlock(int blockId) {
        Level level = mock(Level.class);
        lenient().when(level.getBlock(any(Vector3.class))).thenAnswer(invocation -> Block.get(blockId));
        lenient().when(level.getServer()).thenReturn(MockServer.get());

        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        lenient().when(provider.getLevel()).thenReturn(level);
        lenient().when(chunk.getProvider()).thenReturn(provider);
        return chunk;
    }

    private static FullChunk mockChunkWithService(Level level) {
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        lenient().when(provider.getLevel()).thenReturn(level);
        lenient().when(chunk.getProvider()).thenReturn(provider);
        return chunk;
    }

    private static CompoundTag lodestoneNbt() {
        return new CompoundTag()
                .putString("id", BlockEntity.LODESTONE)
                .putInt("x", 1)
                .putInt("y", 64)
                .putInt("z", 2)
                .putInt("trackingHandle", 7);
    }

    private static CompoundTag lodestoneNbtWithoutHandle() {
        return new CompoundTag()
                .putString("id", BlockEntity.LODESTONE)
                .putInt("x", 1)
                .putInt("y", 64)
                .putInt("z", 2);
    }

    @Test
    void chunkLoadResolvesLodestoneTile() {
        FullChunk chunk = mockChunkWithBlock(BlockID.LODESTONE);
        BlockEntity entity = BlockEntity.createBlockEntity(BlockEntity.LODESTONE, chunk, lodestoneNbt());

        assertInstanceOf(BlockEntityLodestone.class, entity);
        assertTrue(entity.isBlockEntityValid());
        assertEquals(BlockEntity.LODESTONE, entity.getSaveId());
        assertEquals(7, entity.namedTag.getInt("trackingHandle"));
    }

    @Test
    void lodestoneTileInvalidOnOtherBlocks() {
        BlockEntityLodestone entity = new BlockEntityLodestone(mockChunkWithBlock(BlockID.STONE), lodestoneNbt());

        assertFalse(entity.isBlockEntityValid());
    }

    @Test
    void requestTrackingHandlePersistsAndInvalidatesOnBreak(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Server server = mock(Server.class);
        lenient().when(server.getPositionTrackingService()).thenReturn(service);
        Level level = mock(Level.class);
        lenient().when(level.getServer()).thenReturn(server);
        lenient().when(level.getFolderName()).thenReturn("world");
        lenient().when(level.getDimension()).thenReturn(0);
        FullChunk chunk = mockChunkWithService(level);

        BlockEntityLodestone entity = new BlockEntityLodestone(chunk, lodestoneNbtWithoutHandle());
        int handle = entity.requestTrackingHandle();

        assertEquals(1, handle);
        assertEquals(handle, entity.getTrackingHandle());
        assertEquals(handle, entity.namedTag.getInt("trackingHandle"));
        assertEquals(new PositionTrackingService.TrackedPosition("world", 1, 64, 2, 0),
                service.getPosition(level, handle));

        entity.saveNBT();
        BlockEntityLodestone reloaded = new BlockEntityLodestone(chunk, entity.namedTag.clone());
        assertEquals(handle, reloaded.getTrackingHandle());

        reloaded.onBreak();
        assertNull(service.getPosition(level, handle));
        assertEquals(0, reloaded.getTrackingHandle());
    }

    @Test
    void invalidBlockEntityInvalidatesTrackingOutsidePlayerBreak(@TempDir Path dir) {
        PositionTrackingService service = new PositionTrackingService(dir.resolve("position-tracking.json").toFile());
        Server server = mock(Server.class);
        lenient().when(server.getPositionTrackingService()).thenReturn(service);
        Level level = mock(Level.class);
        lenient().when(level.getServer()).thenReturn(server);
        lenient().when(level.getFolderName()).thenReturn("world");
        lenient().when(level.getDimension()).thenReturn(0);
        FullChunk chunk = mockChunkWithService(level);
        BlockEntityLodestone entity = new BlockEntityLodestone(chunk, lodestoneNbtWithoutHandle());
        int handle = entity.requestTrackingHandle();

        lenient().when(level.getBlock(any(Vector3.class))).thenReturn(Block.get(BlockID.AIR));

        assertFalse(entity.isBlockEntityValid());
        assertNull(service.getPosition(level, handle));
        assertEquals(0, entity.getTrackingHandle());
    }
}
