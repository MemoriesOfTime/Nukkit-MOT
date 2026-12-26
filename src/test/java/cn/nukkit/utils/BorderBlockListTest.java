package cn.nukkit.utils;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class BorderBlockListTest {

    @Test
    void listBuildsFromExistingBlocksAndTracksLaterWrites() throws Exception {
        CollisionGrowFixture fixture = new CollisionGrowFixture(false);
        LevelDBChunk chunk = fixture.chunk;

        // Existing world data is written straight to storage; the first encode scans it out.
        fixture.write(5, 60, 5, BlockID.BORDER_BLOCK);
        assertArrayEquals(new byte[]{1, (byte) ((5 << 4) | 5)}, encode(chunk));

        chunk.setBlockId(6, 60, 5, BlockID.BORDER_BLOCK);
        assertArrayEquals(new byte[]{2, (byte) ((5 << 4) | 5), (byte) ((5 << 4) | 6)}, encode(chunk));

        chunk.setBlockId(6, 60, 5, BlockID.STONE);
        assertArrayEquals(new byte[]{1, (byte) ((5 << 4) | 5)}, encode(chunk));

        chunk.setBlockId(5, 60, 5, BlockID.STONE);
        assertArrayEquals(new byte[]{0}, encode(chunk));
    }

    @Test
    void removingOneBlockKeepsTheColumnWhileAnotherRemains() throws Exception {
        CollisionGrowFixture fixture = new CollisionGrowFixture(false);
        LevelDBChunk chunk = fixture.chunk;
        encode(chunk);

        chunk.setBlockId(7, 60, 7, BlockID.BORDER_BLOCK);
        chunk.setBlockId(7, 62, 7, BlockID.BORDER_BLOCK);
        chunk.setBlockId(7, 60, 7, BlockID.STONE);
        assertArrayEquals(new byte[]{1, (byte) ((7 << 4) | 7)}, encode(chunk));

        chunk.setBlockId(7, 62, 7, BlockID.STONE);
        assertArrayEquals(new byte[]{0}, encode(chunk));
    }

    @Test
    void fullBlockIdWritesUpdateTheColumn() throws Exception {
        CollisionGrowFixture fixture = new CollisionGrowFixture(false);
        LevelDBChunk chunk = fixture.chunk;
        encode(chunk);

        chunk.setFullBlockId(9, 60, 9, BlockID.BORDER_BLOCK << Block.DATA_BITS);
        assertArrayEquals(new byte[]{1, (byte) ((9 << 4) | 9)}, encode(chunk));
    }

    @Test
    void sendingCloneKeepsTheSnapshotTakenOnTheMainThread() throws Exception {
        CollisionGrowFixture fixture = new CollisionGrowFixture(false);
        LevelDBChunk chunk = fixture.chunk;
        chunk.setBlockId(3, 60, 4, BlockID.BORDER_BLOCK);

        LevelDBChunk clone = chunk.cloneForChunkSending();
        chunk.setBlockId(3, 60, 4, BlockID.STONE);

        assertArrayEquals(new byte[]{1, (byte) ((4 << 4) | 3)}, encode(clone), "the async clone keeps its snapshot");
        assertArrayEquals(new byte[]{0}, encode(chunk), "later live writes do not leak into the clone");
    }

    private static byte[] encode(LevelDBChunk chunk) {
        BinaryStream stream = new BinaryStream();
        chunk.writeBorderBlocks(stream);
        return stream.getBuffer();
    }
}
