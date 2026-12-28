package cn.nukkit.level.format;

import cn.nukkit.block.Block;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection;
import cn.nukkit.level.format.leveldb.structure.StateBlockStorage;
import cn.nukkit.utils.Zlib;
import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mockStatic;

class ChunkSectionLightTest {
    static Stream<ChunkSection> sections() {
        StateBlockStorage storage = new StateBlockStorage();
        storage.set(0, 0, 0, Block.STONE << Block.DATA_BITS);
        return Stream.of(new cn.nukkit.level.format.anvil.ChunkSection(0),
                new LevelDBChunkSection(0, new StateBlockStorage[]{storage}, false));
    }

    @ParameterizedTest
    @MethodSource("sections")
    void clearingLastBlockLightDoesNotEraseUnevenSkylight(ChunkSection section) {
        section.setBlockLight(1, 2, 3, 9);
        section.setBlockSkyLight(0, 2, 3, 7);
        section.setBlockSkyLight(1, 2, 3, 11);
        section.setBlockLight(1, 2, 3, 0);
        section.compress();

        assertEquals(7, section.getBlockSkyLight(0, 2, 3));
        assertEquals(11, section.getBlockSkyLight(1, 2, 3));
        assertEquals(0, section.getBlockSkyLight(2, 2, 3));
        assertEquals(0, section.getBlockLight(1, 2, 3));
    }

    @ParameterizedTest
    @MethodSource("sections")
    void skylightWrittenAfterBlockOnlyCompressionSurvivesInflation(ChunkSection section) {
        section.setBlockLight(0, 2, 3, 9);
        assertTrue(section.compress());

        section.setBlockSkyLight(1, 2, 3, 7);
        assertEquals(9, section.getBlockLight(0, 2, 3));
        assertEquals(7, section.getBlockSkyLight(1, 2, 3));

        assertTrue(section.compress());
        assertEquals(7, section.getBlockSkyLight(1, 2, 3));
        assertEquals(9, section.getBlockLight(0, 2, 3));
    }

    @ParameterizedTest
    @MethodSource("sections")
    void failedCompressionKeepsBothLightArraysForRetry(ChunkSection section) {
        section.setBlockLight(0, 2, 3, 9);
        section.setBlockSkyLight(1, 2, 3, 7);
        try (var zlib = mockStatic(Zlib.class)) {
            zlib.when(() -> Zlib.deflate(any(byte[].class), anyInt()))
                    .thenThrow(new IOException("Simulated light compression failure"));
            section.compress();
        }

        assertEquals(9, section.getBlockLight(0, 2, 3));
        assertEquals(7, section.getBlockSkyLight(1, 2, 3));
        assertTrue(section.compress());
        assertEquals(9, section.getBlockLight(0, 2, 3));
        assertEquals(7, section.getBlockSkyLight(1, 2, 3));
    }

    @Test
    void anvilScalarReadsAvoidCloningTheSkylightArrayPerBlock() {
        ThreadMXBean memory = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        assumeTrue(memory != null && memory.isThreadAllocatedMemorySupported() && memory.isThreadAllocatedMemoryEnabled());
        var section = new cn.nukkit.level.format.anvil.ChunkSection(0);
        section.setBlockSkyLight(0, 0, 0, 7);
        section.setBlockSkyLight(1, 0, 0, 11);
        section.getSkyLightArray()[0] = 0;

        long before = memory.getCurrentThreadAllocatedBytes();
        int sum = 0;
        for (int i = 0; i < 4096; i++) {
            sum += section.getBlockSkyLight(i & 15, i >> 8, (i >> 4) & 15);
        }
        long allocated = memory.getCurrentThreadAllocatedBytes() - before;
        assertEquals(18, sum);
        assertTrue(allocated < 512 * 1024, "A single section scan allocated " + allocated + " bytes");
    }
}
