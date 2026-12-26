package cn.nukkit.block;

import cn.nukkit.MockServer;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class BlockLayerApiTest {

    @BeforeAll
    static void initialize() {
        MockServer.init();
        Block.init();
    }

    @Test
    void layerOrdinalsRemainStorageAndWireStable() {
        assertEquals(0, BlockLayer.NORMAL.ordinal());
        assertEquals(1, BlockLayer.WATERLOGGED.ordinal());
        assertSame(BlockLayer.NORMAL, Block.LAYER_NORMAL);
        assertSame(BlockLayer.WATERLOGGED, Block.LAYER_WATERLOGGED);
        assertEquals(BlockLayer.NORMAL, BlockLayer.fromOrdinal(0));
        assertEquals(BlockLayer.WATERLOGGED, BlockLayer.fromOrdinal(1));
        assertThrows(IllegalArgumentException.class, () -> BlockLayer.fromOrdinal(-1));
        assertThrows(IllegalArgumentException.class, () -> BlockLayer.fromOrdinal(2));
    }

    @Test
    void legacyLayerFieldAndEnumAccessorsStayInSync() {
        Block block = Block.get(Block.WATER);
        assertEquals(0, block.layer);
        assertEquals(BlockLayer.NORMAL, block.getLayer());

        block.setLayer(BlockLayer.WATERLOGGED);
        assertEquals(1, block.layer);
        assertEquals(BlockLayer.WATERLOGGED, block.getLayer());

        block.layer = 0;
        assertEquals(BlockLayer.NORMAL, block.getLayer());

        block.layer = 2;
        assertThrows(IllegalArgumentException.class, block::getLayer);
        assertEquals(2, block.layer);
    }

    @Test
    void blockLayerAndLegacyFactoriesProduceTheSameState() {
        Position pos = new Position(3, 64, -2);
        Block layerFactory = Block.get(Block.STONE, 2, pos, BlockLayer.WATERLOGGED);
        Block legacyFactory = Block.get(Block.STONE, 2, pos, 1);
        assertEquals(legacyFactory.getId(), layerFactory.getId());
        assertEquals(legacyFactory.getDamage(), layerFactory.getDamage());
        assertEquals(1, layerFactory.layer);
        assertEquals(BlockLayer.WATERLOGGED, layerFactory.getLayer());
        assertEquals(3, layerFactory.getFloorX());
        assertEquals(64, layerFactory.getFloorY());
        assertEquals(-2, layerFactory.getFloorZ());

        int fullId = (Block.STONE << Block.DATA_BITS) | 2;
        Block fullLayerFactory = Block.get(fullId, null, 3, 64, -2, BlockLayer.WATERLOGGED);
        assertEquals(Block.STONE, fullLayerFactory.getId());
        assertEquals(2, fullLayerFactory.getDamage());
        assertEquals(1, fullLayerFactory.layer);
        assertEquals(BlockLayer.WATERLOGGED, fullLayerFactory.getLayer());
    }

    @Test
    void explicitLayerIsKeptWithoutAPosition() {
        assertEquals(BlockLayer.WATERLOGGED, Block.get(Block.WATER, 0, null, BlockLayer.WATERLOGGED).getLayer());
        assertEquals(1, Block.get(Block.WATER, 0, null, 1).layer);
        assertEquals(0, Block.get(Block.WATER, 0, null).layer);
    }

    @Test
    void blockLayerSideOverloadsMatchLegacySideOverloads() {
        Block origin = Block.get(Block.STONE);
        origin.setComponents(10, 64, -5);

        Block enumSide = origin.getSideAtLayer(BlockLayer.WATERLOGGED, BlockFace.EAST);
        Block intSide = origin.getSideAtLayer(1, BlockFace.EAST);
        assertEquals(intSide.getId(), enumSide.getId());
        assertEquals(intSide.layer, enumSide.layer);
        assertEquals(11, enumSide.getFloorX());
        assertEquals(64, enumSide.getFloorY());
        assertEquals(-5, enumSide.getFloorZ());
        assertEquals(BlockLayer.WATERLOGGED, enumSide.getLayer());

        Block enumUp = origin.up(2, BlockLayer.WATERLOGGED);
        Block intUp = origin.up(2, 1);
        assertEquals(intUp.getFloorY(), enumUp.getFloorY());
        assertEquals(66, enumUp.getFloorY());
        assertEquals(BlockLayer.WATERLOGGED, enumUp.getLayer());
        assertEquals(BlockLayer.WATERLOGGED, origin.getSide(BlockLayer.WATERLOGGED, BlockFace.NORTH).getLayer());

        origin.setLayer(BlockLayer.WATERLOGGED);
        assertEquals(0, origin.getSideAtLayer(0, BlockFace.NORTH).layer);
        assertEquals(1, origin.getSide(BlockFace.NORTH).layer);
    }

    @Test
    void enumSideLookupRespectsLegacyBlockOverrides() {
        Block expected = Block.get(Block.WATER);
        Block origin = spy(new BlockStone());
        doReturn(expected).when(origin).getSideAtLayer(1, BlockFace.NORTH);

        assertSame(expected, origin.getSideAtLayer(BlockLayer.WATERLOGGED, BlockFace.NORTH));
        assertSame(expected, origin.getSide(BlockLayer.WATERLOGGED, BlockFace.NORTH));
    }

    @Test
    void defaultLayerCallsKeepTheirLegacyDispatch() {
        Level level = mock(Level.class);
        Vector3 pos = new Vector3(1, 64, 2);
        Block block = Block.get(Block.STONE);
        when(level.getBlock(pos)).thenCallRealMethod();
        when(level.getBlock(pos, 0)).thenReturn(block);
        when(level.setBlock(pos, block)).thenCallRealMethod();
        when(level.setBlock(pos, 0, block)).thenReturn(true);

        assertSame(block, level.getBlock(pos));
        assertTrue(level.setBlock(pos, block));
        verify(level, never()).getBlock(pos, BlockLayer.NORMAL);
        verify(level, never()).setBlock(pos, BlockLayer.NORMAL, block);
    }

    @Test
    void positionLayerAccessPreservesLegacyOverrides() {
        Level level = mock(Level.class);
        Position pos = spy(new Position(1, 64, 2, level));
        Block expected = Block.get(Block.WATER);
        when(level.getBlock(pos, 1)).thenReturn(expected);

        assertSame(expected, pos.getLevelBlock(BlockLayer.WATERLOGGED));
        verify(pos).getLevelBlockAtLayer(1);
        verify(level).getBlock(pos, 1);
    }

    @Test
    void levelBlockLayerOverloadDelegatesToLegacyOrdinalOverload() {
        Level level = mock(Level.class);
        doCallRealMethod().when(level).getBlock(any(Vector3.class), any(BlockLayer.class));
        Block expected = Block.get(Block.WATER);
        when(level.getBlock(any(Vector3.class), eq(1))).thenReturn(expected);

        assertSame(expected, level.getBlock(new Vector3(1, 64, 2), BlockLayer.WATERLOGGED));
        verify(level).getBlock(any(Vector3.class), eq(1));
    }
}
